package cc.hrva.urlshortener.service.linksignal;

import cc.hrva.urlshortener.dto.LinkVerdict;
import cc.hrva.urlshortener.model.Url;
import cc.hrva.urlshortener.repository.UrlRepository;
import cc.hrva.urlshortener.service.CampaignService;
import cc.hrva.urlshortener.service.DomainAgeService;
import cc.hrva.urlshortener.service.LinkCheckService;
import cc.hrva.urlshortener.service.ModerationService;
import cc.hrva.urlshortener.service.ReviewQueueService;
import cc.hrva.urlshortener.util.DomainNames;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class DomainAgeRetry {

    private static final Duration DELAY = Duration.ofMinutes(5);
    private static final int MAX_ATTEMPTS = 3;
    private static final String SYSTEM = "system";

    private final TaskScheduler taskScheduler;
    private final Clock clock;
    private final UrlRepository urlRepository;
    private final DomainAgeService domainAgeService;
    private final LinkCheckService linkCheckService;
    private final AnonymousLinkSignals anonymousLinkSignals;
    private final ReviewQueueService reviewQueueService;
    private final ModerationService moderationService;
    private final CampaignService campaignService;

    public void later(final long urlId) {
        schedule(urlId, 1);
    }

    private void schedule(final long urlId, final int attempt) {
        try {
            taskScheduler.schedule(() -> run(urlId, attempt), clock.instant().plus(DELAY));
        } catch (final RuntimeException exception) {
            log.warn("Could not schedule another domain age lookup urlId={} exception={}", urlId, exception.getClass().getName());
        }
    }

    private void run(final long urlId, final int attempt) {
        if (settled(urlId)) {
            return;
        }
        if (attempt == MAX_ATTEMPTS) {
            log.info("Domain age still unknown, the link stays in review urlId={} attempts={}", urlId, attempt);
            return;
        }
        schedule(urlId, attempt + 1);
    }

    private boolean settled(final long urlId) {
        try {
            final var link = urlRepository.findById(urlId).filter(url -> url.isActive() && url.getOwner() == null);
            if (link.isEmpty()) {
                return true;
            }
            if (!ageIsKnown(link.get().getLongUrl())) {
                return false;
            }
            checkAgain(link.get());
            return true;
        } catch (final RuntimeException exception) {
            log.warn("Domain age retry failed urlId={} exception={}", urlId, exception.getClass().getName());
            return false;
        }
    }

    private boolean ageIsKnown(final String longUrl) {
        final var host = DomainNames.hostOf(longUrl);
        if (host.isEmpty() || !domainAgeService.age(host.get()).lookupFailed()) {
            return true;
        }
        domainAgeService.records(List.of(host.get()), true);
        return !domainAgeService.age(host.get()).lookupFailed();
    }

    private void checkAgain(final Url url) {
        final var verdict = linkCheckService.check(url.getLongUrl());
        final var signals = anonymousLinkSignals.signalsFor(url.getLongUrl(), verdict.outcome());
        log.info("Domain age found on a later lookup urlId={} outcome={}", url.getId(), verdict.outcome());
        if (verdict.outcome() == LinkVerdict.Outcome.FLAG || verdict.outcome() == LinkVerdict.Outcome.BLOCK) {
            reviewQueueService.flag(url, verdict.reasons());
        } else {
            reviewQueueService.resolveOpenWithOnlyAFailedAgeLookup(url);
        }
        if (url.isWarningPage() && !signals.warningPage() && reviewQueueService.openUrlIds(List.of(url.getId())).isEmpty()) {
            moderationService.clearWarningPage(url.getId(), SYSTEM);
        }
        campaignService.recordAnonymousLink(url.getId(), url.getLongUrl(), verdict.outcome());
    }

}
