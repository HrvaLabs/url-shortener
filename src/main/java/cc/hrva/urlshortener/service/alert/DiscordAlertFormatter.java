package cc.hrva.urlshortener.service.alert;

import cc.hrva.urlshortener.client.DiscordMessage;
import cc.hrva.urlshortener.configuration.properties.AppProperties;
import cc.hrva.urlshortener.dto.WeeklyDigest;
import cc.hrva.urlshortener.model.enums.BlockReason;
import cc.hrva.urlshortener.model.enums.DomainDisableReason;
import cc.hrva.urlshortener.model.enums.DomainProblem;
import cc.hrva.urlshortener.model.enums.ReportCategory;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.AnonymousLinkBusy;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.AnonymousTrafficShare;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.BioPageReported;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.BioPageReviewOpened;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.BlocklistSourceFailed;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.BlocklistSourceRecovered;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.BurstDetected;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.DomainApplied;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.DomainDisabled;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.DomainDrift;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.DomainLimitRequested;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.DomainNeedsAttention;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.DomainsSuspended;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.OwnHostBlocked;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.LinkBlocked;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.ReviewOpened;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.SettingChanged;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.DomainHeld;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.ShapeHeld;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.UserSignedUp;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.VisitorReported;
import cc.hrva.urlshortener.service.digest.WeeklyDigestText;
import cc.hrva.urlshortener.service.domain.ShortLinks;
import cc.hrva.urlshortener.util.DomainNames;
import cc.hrva.urlshortener.util.EmailAddresses;
import cc.hrva.urlshortener.util.SignUpMethods;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class DiscordAlertFormatter {

    private static final int MAX_LINES = 10;
    private static final int MAX_CONTENT_LENGTH = 2000;
    private static final String LINE_SEPARATOR = "\n";
    private static final String REVIEW_PAGE = "/admin/review";
    private static final String LINKS_PAGE = "/admin/urls";
    private static final String USERS_PAGE = "/admin";
    private static final String BLOCKLISTS_PAGE = "/admin/blocklists";
    private static final String STATS_PAGE = "/admin/dashboard?days=7";
    private static final String DOMAINS_PAGE = "/admin/domains";
    private static final String DOMAIN_REQUESTS_PAGE = "/admin/domains/requests";
    private static final String CAMPAIGNS_PAGE = "/admin/campaigns";
    private static final String ROOT_PATH = "/";
    private static final String IP_DESTINATION = "an IP address";
    private static final String UNREADABLE_DESTINATION = "an unreadable destination";
    private static final String ARROW = " " + Character.toString(0x2192) + " ";
    private static final int MAX_SAME_SHAPE_EXAMPLES = 3;
    private static final int MAX_SUSPENDED_DOMAINS = 20;
    private static final Pattern COUNTRY_CODE = Pattern.compile("[A-Z]{2}");

    private final AppProperties appProperties;
    private final ShortLinks shortLinks;

    public DiscordMessage message(final List<AdminAlertEvent> alerts, final int dropped) {
        final var lines = alerts.stream().limit(MAX_LINES).map(this::line).toList();
        final var onlyCampaigns = dropped == 0 && alerts.stream().allMatch(alert -> alert instanceof ShapeHeld || alert instanceof DomainHeld);
        final var overflowPage = frontendPage(onlyCampaigns ? CAMPAIGNS_PAGE : REVIEW_PAGE);
        return DiscordMessage.withoutMentionsOrEmbeds(everyLineThatFits(lines, alerts.size() - lines.size() + dropped,
                more -> "and %d more, see <%s>".formatted(more, overflowPage)));
    }

    public DiscordMessage weeklyDigest(final WeeklyDigest digest) {
        final var head = new ArrayList<String>();
        head.add("**" + WeeklyDigestText.title(digest) + "**");
        head.addAll(WeeklyDigestText.summaryLines(digest, frontendPage(REVIEW_PAGE), DiscordAlertFormatter::linked));
        final var topLinks = WeeklyDigestText.topLinkLines(digest, shortLinks, DiscordText::hostname, DiscordAlertFormatter::plain);
        final var statsLine = "Stats (last 7 days): " + linked(frontendPage(STATS_PAGE));
        return DiscordMessage.withoutMentionsOrEmbeds(withinLimit(head, topLinks, 0, more -> "and %d more".formatted(more), List.of(statsLine)));
    }

    private static String everyLineThatFits(final List<String> lines, final int alsoHidden, final IntFunction<String> overflow) {
        final var whole = joined(List.of(), lines, lines.size(), alsoHidden, overflow, List.of());
        if (whole.length() <= MAX_CONTENT_LENGTH) {
            return whole;
        }
        final var room = MAX_CONTENT_LENGTH - overflow.apply(lines.size() + alsoHidden).length();
        final var shown = new ArrayList<String>();
        var used = 0;
        for (final var line : lines) {
            if (used + line.length() + LINE_SEPARATOR.length() <= room) {
                shown.add(line);
                used += line.length() + LINE_SEPARATOR.length();
            }
        }
        shown.add(overflow.apply(lines.size() - shown.size() + alsoHidden));
        return String.join(LINE_SEPARATOR, shown);
    }

    private static String withinLimit(final List<String> head, final List<String> items, final int alsoHidden, final IntFunction<String> overflow,
            final List<String> tail) {
        var shown = items.size();
        var content = joined(head, items, shown, alsoHidden, overflow, tail);
        while (content.length() > MAX_CONTENT_LENGTH && shown > 0) {
            shown--;
            content = joined(head, items, shown, alsoHidden, overflow, tail);
        }
        return content;
    }

    private static String joined(final List<String> head, final List<String> items, final int shown, final int alsoHidden,
            final IntFunction<String> overflow, final List<String> tail) {
        final var lines = new ArrayList<>(head);
        lines.addAll(items.subList(0, shown));
        final var hidden = items.size() - shown + alsoHidden;
        if (hidden > 0) {
            lines.add(overflow.apply(hidden));
        }
        lines.addAll(tail);
        return String.join(LINE_SEPARATOR, lines);
    }

    private String line(final AdminAlertEvent alert) {
        return switch (alert) {
            case ReviewOpened opened -> "New review: %s (%s), %s, <%s>".formatted(
                    link(opened.link()), plain(String.join(", ", opened.reasons())),
                    owner(opened.link()), reviewPage(opened.link()));
            case VisitorReported reported -> "%s: %s (%s), %s, <%s>".formatted(
                    reported.reviewOpened() ? "New review from a visitor report" : "Visitor report on an open review",
                    link(reported.link()), report(reported.category(), reported.details()), owner(reported.link()), reviewPage(reported.link()));
            case LinkBlocked blocked -> "Blocked: %s (%s), %s, <%s>".formatted(
                    link(blocked.link()), blockReason(blocked), owner(blocked.link()), frontendPage(LINKS_PAGE));
            case UserSignedUp signedUp -> "New user: %s%s signed up with %s, <%s>".formatted(
                    signedUp.userId() == null ? "an account" : "account #" + signedUp.userId(), maskedAddress(signedUp.email()),
                    signUpMethod(signedUp.authProvider()), frontendPage(USERS_PAGE));
            case BlocklistSourceFailed failed -> "%s failed to load: %s%s, <%s>".formatted(
                    plain(failed.sourceName()), plain(failed.error()),
                    failed.fallbackLoaded() ? " (a fallback loaded)" : "", frontendPage(BLOCKLISTS_PAGE));
            case BlocklistSourceRecovered recovered -> "%s loads again".formatted(plain(recovered.sourceName()));
            case BurstDetected burst -> burstLine(burst);
            case ShapeHeld held -> shapeHeldLine(held);
            case DomainHeld held -> domainHeldLine(held);
            case AnonymousLinkBusy busy -> "Busy link without an account: %s, %d clicks today%s. %s".formatted(
                    link(busy.link()), busy.clicks(), countryName(busy.topCountry()).map(name -> ", most from " + name).orElse(""),
                    linked(frontendPage(LINKS_PAGE) + "?search=" + URLEncoder.encode(busy.link().shortUrl(), StandardCharsets.UTF_8)));
            case AnonymousTrafficShare share -> "Links without an account have %d of today's %d clicks (%d%%). %s".formatted(
                    share.anonymousClicks(), share.totalClicks(), share.anonymousClicks() * 100 / Math.max(1, share.totalClicks()),
                    linked(frontendPage(LINKS_PAGE)));
            case BioPageReviewOpened opened -> "New bio page review: %s (%s), %s, <%s>".formatted(
                    bioPage(opened.page()), plain(String.join(", ", opened.reasons())), owner(opened.page().ownerId()),
                    bioPageReviewPage(opened.page()));
            case BioPageReported reported -> "%s: %s (%s), %s, <%s>".formatted(
                    reported.reviewOpened() ? "New bio page review from a visitor report" : "Visitor report on an open bio page review",
                    bioPage(reported.page()), report(reported.category(), reported.details()), owner(reported.page().ownerId()),
                    bioPageReviewPage(reported.page()));
            case DomainApplied applied -> "New custom domain application: %s%s, %s, <%s>".formatted(
                    DiscordText.hostname(applied.hostname()), applied.flags().isEmpty() ? "" : " (" + plain(String.join(", ", applied.flags())) + ")",
                    owner(applied.userId()), domainPage(applied.domainId(), applied.hostname()));
            case DomainLimitRequested requested -> "New custom domain limit request: %s asks for %s in total (limit %d), <%s>".formatted(
                    owner(requested.userId()), count(requested.requestedTotal(), "domain"), requested.currentLimit(),
                    frontendPage(DOMAIN_REQUESTS_PAGE) + "?id=" + requested.requestId());
            case DomainDisabled disabled -> "Custom domain turned off: %s (%s), <%s>".formatted(
                    DiscordText.hostname(disabled.hostname()), disableReason(disabled), domainPage(disabled.domainId(), disabled.hostname()));
            case DomainNeedsAttention attention -> "Custom domain needs attention: %s (%s), <%s>".formatted(
                    DiscordText.hostname(attention.hostname()), problem(attention.problem()), domainPage(attention.domainId(), attention.hostname()));
            case DomainDrift drift -> driftLine(drift);
            case SettingChanged changed -> "%s %s by %s".formatted(plain(changed.label()),
                    changed.addresses() ? DiscordText.literal(changed.change()) : plain(changed.change()), DiscordText.literal(changed.changedBy()));
            case DomainsSuspended suspended -> suspendedLine(suspended);
            case OwnHostBlocked blocked -> "DNS filters block our own host: %s (%s). Visitors who use them can't open it.".formatted(
                    DiscordText.hostname(blocked.host()), plain(String.join(", ", blocked.filters())));
        };
    }

    private String suspendedLine(final DomainsSuspended suspended) {
        final var shown = suspended.domains().stream().limit(MAX_SUSPENDED_DOMAINS).map(DiscordText::hostname).toList();
        final var more = suspended.domains().size() - shown.size();
        return "Suspended since reported: %s%s %s".formatted(String.join(", ", shown), more > 0 ? " and " + more + " more" : "",
                linked(frontendPage(CAMPAIGNS_PAGE)));
    }

    private String driftLine(final DomainDrift drift) {
        final var parts = new ArrayList<String>();
        if (!drift.unknownHostnames().isEmpty()) {
            parts.add("Cloudflare has %s hrva.cc doesn't know (%s)".formatted(count(drift.unknownHostnames().size(), "hostname"),
                    plain(String.join(", ", drift.unknownHostnames()))));
        }
        if (!drift.missingHostnames().isEmpty()) {
            final var missing = drift.missingHostnames().size();
            parts.add("%s %s missing in Cloudflare (%s)".formatted(count(missing, "hrva.cc domain"), missing == 1 ? "is" : "are",
                    plain(String.join(", ", drift.missingHostnames()))));
        }
        final var total = drift.cloudflareTotal() == null
                ? "Cloudflare's total is unknown"
                : "Cloudflare has %s and %d are free".formatted(count(drift.cloudflareTotal(), "custom hostname"), drift.freeAllowance());
        return "Custom domain drift: %s. %s, <%s>".formatted(String.join("; ", parts), total, frontendPage(DOMAINS_PAGE));
    }

    private static String disableReason(final DomainDisabled disabled) {
        final var note = plain(disabled.note());
        final var reason = Objects.requireNonNullElse(disabled.reason(), DomainDisableReason.ADMIN);
        return switch (reason) {
            case ADMIN -> note.isEmpty() ? "by an admin" : "by an admin: " + note;
            case USER_BLOCKED -> "account blocked";
            case DOMAIN_RULE -> note.isEmpty() ? "domain rule" : "domain rule: " + note;
            case BLOCKLIST -> note.isEmpty() ? "on a blocklist" : "on " + note;
        };
    }

    private static String problem(final DomainProblem problem) {
        if (problem == null) {
            return "unknown problem";
        }
        return switch (problem) {
            case DNS_NOT_FOUND -> "no CNAME record yet";
            case CAA_BLOCKED -> "CAA records block the certificate";
            case CERTIFICATE_TIMED_OUT -> "the certificate timed out";
            case CNAME_REMOVED -> "its CNAME record is gone";
            case CLOUDFLARE_BLOCKED -> "Cloudflare blocked it";
            case PROVISIONING_FAILED -> "setting it up in Cloudflare failed";
            case DNS_TIMED_OUT -> "no CNAME record after 14 days";
        };
    }

    private String domainPage(final long domainId, final String hostname) {
        return frontendPage(DOMAINS_PAGE) + "?search=" + URLEncoder.encode(StringUtils.defaultString(hostname), StandardCharsets.UTF_8)
                + "&id=" + domainId;
    }

    private String burstLine(final BurstDetected burst) {
        final var readable = DomainNames.toUnicode(burst.domain());
        final var domain = readable.equals(burst.domain()) ? plain(readable) : "%s (%s)".formatted(plain(readable), plain(burst.domain()));
        return ("Possible phishing wave: %d new links to %s in the last %s, from %d different accounts or networks. %s Nothing was blocked. "
                + "Review them: %s").formatted(
                burst.links(), domain, window(burst.window()), burst.creators(), domainAge(burst.domainAgeDays()),
                linked(frontendPage(LINKS_PAGE) + "?search=" + URLEncoder.encode(readable, StandardCharsets.UTF_8)));
    }

    private String domainHeldLine(final DomainHeld held) {
        final var domain = DiscordText.hostname(held.domain());
        final var search = "?search=" + URLEncoder.encode(held.domain(), StandardCharsets.UTF_8);
        final var campaigns = linked(frontendPage(CAMPAIGNS_PAGE) + search);
        final var links = linked(frontendPage(LINKS_PAGE) + search);
        final var counted = "%s without an account to the new domain %s in the last %s. %s".formatted(count(held.links(), "link"), domain,
                window(held.window()), examples(held.exampleAliases()));
        if (!held.holding()) {
            return "Links to a new domain: %sNothing was held. Review them: %s Campaign: %s".formatted(counted, links, campaigns);
        }
        final var why = held.afterBlock() ? "an admin blocked a link without an account to the new domain %s. ".formatted(domain) : counted;
        return "Campaign held: %sNew links to it are held for %s after the last one. Review: %s, links: %s".formatted(why,
                count(held.holdDays(), "day"), campaigns, links);
    }

    private String examples(final List<String> aliases) {
        final var examples = aliases.stream().limit(MAX_SAME_SHAPE_EXAMPLES).map(alias -> shortLinks.display(null, plain(alias))).toList();
        return examples.isEmpty() ? "" : "Examples: " + String.join(", ", examples) + ". ";
    }

    private String shapeHeldLine(final ShapeHeld held) {
        final var shared = "%d links without an account on %d domains share the URL shape %s in the last %s. %s".formatted(held.links(), held.domains(),
                plain(held.shape()), window(held.window()), examples(held.exampleAliases()));
        final var rootPath = ROOT_PATH.equals(held.path());
        final var pathSearch = "?search=" + URLEncoder.encode(held.path(), StandardCharsets.UTF_8);
        final var campaigns = linked(frontendPage(CAMPAIGNS_PAGE) + (rootPath ? "" : pathSearch));
        final var links = rootPath ? Optional.<String>empty() : Optional.of(linked(frontendPage(LINKS_PAGE) + pathSearch));
        if (held.holding()) {
            return "Campaign held: %sNew links with this shape are held for %s after the last one. Review: %s%s".formatted(shared,
                    count(held.holdDays(), "day"), campaigns, links.map(search -> ", links: " + search).orElse(""));
        }
        return "Same-shape links: %sNothing was held. %sCampaign: %s".formatted(shared, links.map(search -> "Review them: " + search + " ").orElse(""),
                campaigns);
    }

    private static Optional<String> countryName(final String code) {
        if (code == null || !COUNTRY_CODE.matcher(code).matches()) {
            return Optional.empty();
        }
        final var name = Locale.of("", code).getDisplayCountry(Locale.ENGLISH);
        return StringUtils.isBlank(name) || name.equalsIgnoreCase(code) ? Optional.empty() : Optional.of(name);
    }

    private static String linked(final String url) {
        return "<" + url + ">";
    }

    private String link(final AlertedLink link) {
        return shortLinks.display(DiscordText.hostname(link.domain()), plain(link.shortUrl())) + ARROW + destination(link.destinationHost());
    }

    private static String destination(final String host) {
        if (StringUtils.isBlank(host)) {
            return UNREADABLE_DESTINATION;
        }
        return DomainNames.isIpLiteral(host) ? IP_DESTINATION : plain(host);
    }

    private String bioPage(final AlertedBioPage page) {
        return page.handle() == null
                ? "a bio page without a handle (#%d)".formatted(page.pageId())
                : "%s/@%s".formatted(shortLinks.host(null), plain(page.handle()));
    }

    private static String owner(final AlertedLink link) {
        return owner(link.ownerId());
    }

    private static String owner(final Long ownerId) {
        return ownerId == null ? "no account" : "account #" + ownerId;
    }

    private static String report(final ReportCategory reportCategory, final String details) {
        final var category = reportCategory == null ? "other" : reportCategory.name().toLowerCase(Locale.ROOT);
        return StringUtils.isBlank(details)
                ? category
                : "%s: \"%s\"".formatted(category, plain(details));
    }

    private static String blockReason(final LinkBlocked blocked) {
        final var detail = plain(blocked.detail());
        final var reason = Objects.requireNonNullElse(blocked.reason(), BlockReason.ADMIN);
        final var text = switch (reason) {
            case SAFE_BROWSING -> "Safe Browsing";
            case BLOCKLIST -> "on";
            case DOMAIN_RULE -> "domain rule:";
            case SCAM_SIGNALS -> "scam signals:";
            case DNS_FILTERS -> "DNS filters:";
            case ADMIN -> "by an admin:";
            case USER_BLOCKED -> "account blocked";
            case CAMPAIGN -> "campaign hold";
            case SIGN_IN_FORM -> "sign-in form hold";
        };
        if (detail.isEmpty()) {
            return StringUtils.removeEnd(text, ":");
        }
        return reason == BlockReason.SAFE_BROWSING ? text + ": " + detail : text + " " + detail;
    }

    private static String window(final Duration window) {
        if (window.toHours() > 0 && window.equals(Duration.ofHours(window.toHours()))) {
            return lastUnits(window.toHours(), "hour");
        }
        if (window.toMinutes() > 0 && window.equals(Duration.ofMinutes(window.toMinutes()))) {
            return lastUnits(window.toMinutes(), "minute");
        }
        return lastUnits(window.toSeconds(), "second");
    }

    private static String lastUnits(final long amount, final String unit) {
        return amount == 1 ? unit : count(amount, unit);
    }

    private static String domainAge(final Integer ageDays) {
        if (ageDays == null) {
            return "The domain's age is unknown.";
        }
        return ageDays == 0 ? "The domain was registered today." : "The domain was registered %s ago.".formatted(count(ageDays, "day"));
    }

    private static String count(final long amount, final String unit) {
        return amount == 1 ? "1 " + unit : amount + " " + unit + "s";
    }

    private static String maskedAddress(final String email) {
        return StringUtils.isBlank(email) ? "" : " (" + DiscordText.literal(EmailAddresses.masked(email)) + ")";
    }

    private static String signUpMethod(final String authProvider) {
        return plain(SignUpMethods.of(authProvider));
    }

    private String reviewPage(final AlertedLink link) {
        return frontendPage(REVIEW_PAGE) + "?entry=" + link.urlId();
    }

    private String bioPageReviewPage(final AlertedBioPage page) {
        return frontendPage(REVIEW_PAGE) + "?bio=" + page.pageId();
    }

    private String frontendPage(final String path) {
        return StringUtils.removeEnd(StringUtils.defaultString(appProperties.getFrontendUrl()), "/") + path;
    }

    private static String plain(final String text) {
        return DiscordText.plain(text);
    }

}
