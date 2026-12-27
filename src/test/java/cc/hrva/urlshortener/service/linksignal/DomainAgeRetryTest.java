package cc.hrva.urlshortener.service.linksignal;

import cc.hrva.urlshortener.configuration.properties.AppProperties;
import cc.hrva.urlshortener.dto.LinkVerdict;
import cc.hrva.urlshortener.dto.LinkVerdict.Outcome;
import cc.hrva.urlshortener.model.Url;
import cc.hrva.urlshortener.model.User;
import cc.hrva.urlshortener.repository.UrlRepository;
import cc.hrva.urlshortener.service.CampaignService;
import cc.hrva.urlshortener.service.DomainAgeService;
import cc.hrva.urlshortener.service.LinkCheckService;
import cc.hrva.urlshortener.service.ModerationService;
import cc.hrva.urlshortener.service.ReviewQueueService;
import cc.hrva.urlshortener.service.SuspiciousUrlService;
import cc.hrva.urlshortener.service.impl.DefaultSettingsService;
import cc.hrva.urlshortener.service.rdap.DomainAge;
import cc.hrva.urlshortener.service.settings.SettingsServiceFixtures;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.scheduling.TaskScheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DomainAgeRetryTest {

    private static final Instant NOW = Instant.parse("2026-12-27T21:24:25Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 27);
    private static final long LINK = 905L;
    private static final String HOST = "payreceive.shop";
    private static final String LONG_URL = "https://payreceive.shop/i-YmdSmJmBCOvR/";
    private static final LinkVerdict YOUNG = new LinkVerdict(Outcome.FLAG,
            List.of("domain registered in the last 30 days", "high-risk domain ending .shop"), null, null);

    private final DefaultSettingsService settingsService = SettingsServiceFixtures.defaults(new AppProperties());
    private final Deque<Runnable> scheduled = new ArrayDeque<>();
    private final List<Instant> scheduledFor = new ArrayList<>();
    private final Url link = Url.builder().id(LINK).shortUrl("2Vfen").longUrl(LONG_URL).active(true).warningPage(true).build();

    @Mock
    private TaskScheduler taskScheduler;

    @Mock
    private UrlRepository urlRepository;

    @Mock
    private DomainAgeService domainAgeService;

    @Mock
    private SuspiciousUrlService suspiciousUrlService;

    @Mock
    private LinkCheckService linkCheckService;

    @Mock
    private ReviewQueueService reviewQueueService;

    @Mock
    private ModerationService moderationService;

    @Mock
    private CampaignService campaignService;

    private DomainAge cached = DomainAge.failed();
    private DomainAge atTheRegistry = DomainAge.failed();
    private DomainAgeRetry domainAgeRetry;

    @BeforeEach
    void setUp() {
        final var signals = new AnonymousLinkSignals(new RandomLookingLabels(), domainAgeService, suspiciousUrlService, settingsService, CLOCK);
        domainAgeRetry = new DomainAgeRetry(taskScheduler, CLOCK, urlRepository, domainAgeService, linkCheckService, signals, reviewQueueService,
                moderationService, campaignService);
        lenient().when(taskScheduler.schedule(any(Runnable.class), any(Instant.class))).thenAnswer(invocation -> {
            scheduled.add(invocation.getArgument(0));
            scheduledFor.add(invocation.getArgument(1));
            return null;
        });
        lenient().when(urlRepository.findById(LINK)).thenReturn(Optional.of(link));
        lenient().when(suspiciousUrlService.findReasons(LONG_URL)).thenReturn(List.of("high-risk domain ending .shop"));
        lenient().when(domainAgeService.age(HOST)).thenAnswer(invocation -> cached);
        lenient().when(domainAgeService.records(any(), anyBoolean())).thenAnswer(invocation -> {
            cached = atTheRegistry;
            return Map.of();
        });
        lenient().when(linkCheckService.check(LONG_URL)).thenAnswer(invocation -> cached.registeredOn()
                .filter(date -> date.isAfter(TODAY.minusDays(30)))
                .map(date -> YOUNG)
                .orElseGet(LinkVerdict::clean));
        lenient().when(reviewQueueService.openUrlIds(any())).thenReturn(Set.of());
    }

    @Test
    void theSecondLookupRunsFiveMinutesLater() {
        domainAgeRetry.later(LINK);

        assertThat(scheduledFor).containsExactly(Instant.parse("2026-12-27T21:29:25Z"));
        verifyNoInteractions(domainAgeService, urlRepository);
    }

    @Test
    void aYoungDomainKeepsTheReviewWithItsNewReasonAndTheWarningPage() {
        atTheRegistry = DomainAge.registered(TODAY);

        domainAgeRetry.later(LINK);
        runNext();

        verify(domainAgeService).records(List.of(HOST), true);
        verify(reviewQueueService).flag(link, YOUNG.reasons());
        verify(reviewQueueService, never()).resolveOpenWithOnlyAFailedAgeLookup(any());
        verify(campaignService).recordAnonymousLink(LINK, LONG_URL, Outcome.FLAG);
        verifyNoInteractions(moderationService);
        assertThat(scheduled).isEmpty();
    }

    @Test
    void anOldDomainClosesTheReviewAndLosesTheWarningPage() {
        atTheRegistry = DomainAge.registered(TODAY.minusYears(4));

        domainAgeRetry.later(LINK);
        runNext();

        verify(reviewQueueService).resolveOpenWithOnlyAFailedAgeLookup(link);
        verify(moderationService).clearWarningPage(LINK, "system");
        verify(campaignService).recordAnonymousLink(LINK, LONG_URL, Outcome.CLEAN);
        assertThat(scheduled).isEmpty();
    }

    @Test
    void anOldDomainStillInReviewForAnotherReasonKeepsTheWarningPage() {
        atTheRegistry = DomainAge.registered(TODAY.minusYears(4));
        when(reviewQueueService.openUrlIds(List.of(LINK))).thenReturn(Set.of(LINK));

        domainAgeRetry.later(LINK);
        runNext();

        verifyNoInteractions(moderationService);
    }

    @Test
    void anOldDomainWithoutAWarningPageHasNothingToClear() {
        atTheRegistry = DomainAge.registered(TODAY.minusYears(4));
        link.setWarningPage(false);

        domainAgeRetry.later(LINK);
        runNext();

        verify(reviewQueueService).resolveOpenWithOnlyAFailedAgeLookup(link);
        verifyNoInteractions(moderationService);
    }

    @Test
    void aLookupThatKeepsFailingIsTriedThreeTimesAndStaysInReview() {
        domainAgeRetry.later(LINK);
        runNext();
        runNext();
        runNext();

        assertThat(scheduled).isEmpty();
        verify(domainAgeService, times(3)).records(List.of(HOST), true);
        verifyNoInteractions(reviewQueueService, moderationService, campaignService);
    }

    @Test
    void aSecondLookupThatFailsIsFollowedByOneThatWorks() {
        domainAgeRetry.later(LINK);
        runNext();
        atTheRegistry = DomainAge.registered(TODAY);
        runNext();

        verify(reviewQueueService).flag(link, YOUNG.reasons());
        assertThat(scheduled).isEmpty();
    }

    @Test
    void anAgeAnotherLinkAlreadyFoundIsNotLookedUpAgain() {
        cached = DomainAge.registered(TODAY);

        domainAgeRetry.later(LINK);
        runNext();

        verify(domainAgeService, never()).records(any(), anyBoolean());
        verify(reviewQueueService).flag(link, YOUNG.reasons());
    }

    @Test
    void aLinkBlockedMeanwhileIsLeftAlone() {
        link.setActive(false);

        domainAgeRetry.later(LINK);
        runNext();

        verifyNoInteractions(domainAgeService, reviewQueueService, moderationService, campaignService);
        assertThat(scheduled).isEmpty();
    }

    @Test
    void aLinkAnAccountTookOverIsLeftAlone() {
        link.setOwner(User.builder().id(7L).build());

        domainAgeRetry.later(LINK);
        runNext();

        verifyNoInteractions(domainAgeService, reviewQueueService, moderationService, campaignService);
    }

    @Test
    void aLinkDeletedMeanwhileIsLeftAlone() {
        when(urlRepository.findById(LINK)).thenReturn(Optional.empty());

        domainAgeRetry.later(LINK);
        runNext();

        verifyNoInteractions(domainAgeService, reviewQueueService, moderationService, campaignService);
        assertThat(scheduled).isEmpty();
    }

    @Test
    void aDatabaseErrorIsTriedAgain() {
        atTheRegistry = DomainAge.registered(TODAY);
        when(urlRepository.findById(anyLong())).thenThrow(new DataAccessResourceFailureException("db.internal")).thenReturn(Optional.of(link));

        domainAgeRetry.later(LINK);
        runNext();
        runNext();

        verify(reviewQueueService).flag(link, YOUNG.reasons());
    }

    @Test
    void aSchedulerThatRefusesDoesNotFailTheCreate() {
        when(taskScheduler.schedule(any(Runnable.class), any(Instant.class))).thenThrow(new TaskRejectedException("shutting down"));

        assertThatCode(() -> domainAgeRetry.later(LINK)).doesNotThrowAnyException();
    }

    private void runNext() {
        scheduled.remove().run();
    }

}
