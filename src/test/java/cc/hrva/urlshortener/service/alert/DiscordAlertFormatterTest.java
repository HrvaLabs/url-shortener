package cc.hrva.urlshortener.service.alert;

import cc.hrva.urlshortener.configuration.properties.AppProperties;
import cc.hrva.urlshortener.dto.WeeklyDigest;
import cc.hrva.urlshortener.dto.WeeklyDigest.Change;
import cc.hrva.urlshortener.dto.WeeklyDigest.TopLink;
import cc.hrva.urlshortener.dto.stats.CountEntry;
import cc.hrva.urlshortener.model.BioPage;
import cc.hrva.urlshortener.model.CustomDomain;
import cc.hrva.urlshortener.model.Url;
import cc.hrva.urlshortener.model.User;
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
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.LinkBlocked;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.ReviewOpened;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.DomainsSuspended;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.OwnHostBlocked;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.DomainHeld;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.ShapeHeld;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.SettingChanged;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.UserSignedUp;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.VisitorReported;
import cc.hrva.urlshortener.service.domain.ShortLinks;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class DiscordAlertFormatterTest {

    private static final String ARROW = Character.toString(0x2192);
    private static final AlertedLink ANONYMOUS_LINK = new AlertedLink(42L, "abc12", "example-login.top", null, null);
    private static final AlertedBioPage ANA = new AlertedBioPage(12L, "ana", 7L);
    private static final String BIO_REVIEW_PAGE = "<https://app.hrva.cc/admin/review?bio=12>";
    private static final String REVIEW_PAGE = "<https://app.hrva.cc/admin/review>";
    private static final LocalDate DIGEST_FROM = LocalDate.of(2026, 10, 19);
    private static final LocalDate DIGEST_TO = LocalDate.of(2026, 10, 25);

    private DiscordAlertFormatter formatter;

    @BeforeEach
    void setUp() {
        final var appProperties = new AppProperties();
        appProperties.setFrontendUrl("https://app.hrva.cc/");
        appProperties.setServerUrl("https://hrva.cc");
        formatter = new DiscordAlertFormatter(appProperties, new ShortLinks(appProperties));
    }

    @Test
    void everyMessageDisablesMentionsAndSuppressesEmbeds() {
        final var json = JsonMapper.builder().build().readTree(JsonMapper.builder().build().writeValueAsString(
                formatter.message(List.of(new ReviewOpened(ANONYMOUS_LINK, List.of("login or verification lure"))), 0)));

        assertThat(json.path("allowed_mentions").path("parse").isArray()).isTrue();
        assertThat(json.path("allowed_mentions").path("parse").isEmpty()).isTrue();
        assertThat(json.path("flags").asInt()).isEqualTo(4);
        assertThat(json.has("embeds")).isFalse();
        assertThat(json.path("content").asString()).startsWith("New review: ");
    }

    @Test
    void alertsShowTheDomainLink() {
        final var url = Url.builder().id(42L).shortUrl("menu").longUrl("https://example-login.top/a")
                .owner(User.builder().id(27L).build()).domain(CustomDomain.builder().id(7L).hostname("go.example.com").build()).build();
        final var onDomain = AlertedLink.of(url);

        final var content = formatter.message(List.of(
                new ReviewOpened(onDomain, List.of("imitates paypal")),
                new VisitorReported(onDomain, ReportCategory.PHISHING, null, false),
                new LinkBlocked(onDomain, BlockReason.ADMIN, null)), 0).content();

        assertThat(onDomain).isEqualTo(new AlertedLink(42L, "menu", "example-login.top", 27L, "go.example.com"));
        assertThat(content.lines()).hasSize(3).allSatisfy(line -> assertThat(line).contains("go.example.com/menu " + ARROW + " example-login.top"))
                .noneSatisfy(line -> assertThat(line).contains("hrva.cc/menu"));
        assertThat(formatter.weeklyDigest(busyWeek(List.of(new TopLink("menu", "example.com", 120, "go.example.com")))).content())
                .contains("1. go.example.com/menu " + ARROW + " example.com, 120 clicks");
    }

    @Test
    void aDomainThatStartsWithAnIpAddressIsNotScrubbed() {
        final var onDomain = new AlertedLink(42L, "my_menu", "203.0.113.7", 27L, "1.2.3.4.example.com");

        final var alert = formatter.message(List.of(new LinkBlocked(onDomain, BlockReason.ADMIN, null)), 0).content();
        final var digest = formatter.weeklyDigest(busyWeek(List.of(new TopLink("my_menu", "203.0.113.7", 3, "1.2.3.4.example.com")))).content();

        assertThat(alert).startsWith("Blocked: 1.2.3.4.example.com/my\\_menu " + ARROW + " an IP address").doesNotContain("IP removed");
        assertThat(digest).contains("1. 1.2.3.4.example.com/my\\_menu " + ARROW + " an IP address, 3 clicks").doesNotContain("IP removed");
    }

    @Test
    void markdownInALinksDomainIsEscapedInAlertsAndTheDigest() {
        final var onDomain = new AlertedLink(42L, "menu", "example.com", 27L, "go_*x.example.com");

        final var alert = formatter.message(List.of(new LinkBlocked(onDomain, BlockReason.ADMIN, null)), 0).content();
        final var digest = formatter.weeklyDigest(busyWeek(List.of(new TopLink("menu", "example.com", 3, "go_*x.example.com")))).content();

        assertThat(alert).startsWith("Blocked: go\\_\\*x.example.com/menu " + ARROW + " example.com");
        assertThat(digest).contains("1. go\\_\\*x.example.com/menu " + ARROW + " example.com, 3 clicks");
    }

    @Test
    void aNewReviewIsOneLineWithTheShortLinkTheHostTheReasonsAndTheReviewPage() {
        final var message = formatter.message(List.of(new ReviewOpened(ANONYMOUS_LINK,
                List.of("imitates paypal", "domain registered in the last 30 days"))), 0);

        assertThat(message.content()).isEqualTo("New review: hrva.cc/abc12 → example-login.top "
                + "(imitates paypal, domain registered in the last 30 days), no account, <https://app.hrva.cc/admin/review?entry=42>");
    }

    @Test
    void onlyTheHostOfTheDestinationIsShown() {
        final var url = Url.builder().id(42L).shortUrl("abc12")
                .longUrl("https://user:secret@Example-Login.top:8443/verify/account?email=alice@example.com#step2")
                .owner(User.builder().id(27L).email("alice@example.com").build())
                .build();

        final var content = formatter.message(List.of(new ReviewOpened(AlertedLink.of(url), List.of("login or verification lure"))), 0).content();

        assertThat(content).contains("hrva.cc/abc12 → example-login.top (login or verification lure), account #27");
        assertThat(content).doesNotContain("verify", "account?", "step2", "secret", "8443", "alice");
    }

    @Test
    void aDestinationThatIsAnIpAddressIsNeverShown() {
        final var ipv4 = Url.builder().id(1L).shortUrl("ip4").longUrl("http://203.0.113.7/login").build();
        final var ipv6 = Url.builder().id(2L).shortUrl("ip6").longUrl("http://[2001:db8::1]:8080/login").build();

        final var content = formatter.message(List.of(
                new ReviewOpened(AlertedLink.of(ipv4), List.of("IP address instead of a domain")),
                new LinkBlocked(AlertedLink.of(ipv6), BlockReason.SAFE_BROWSING, "MALWARE")), 0).content();

        assertThat(content).contains("hrva.cc/ip4 → an IP address", "hrva.cc/ip6 → an IP address");
        assertThat(content).doesNotContain("203.0.113.7", "2001:db8");
    }

    @Test
    void visitorReportDetailsLoseNewlinesCodeAndMaskedLinksAndAreShownInFull() {
        final var details = "@everyone see `code` [hrva.cc/admin](https://evil.example/phish)\n# fake heading\n> quote **bold** _it_ ||spoiler|| <@123> "
                + "x".repeat(400);

        final var content = formatter.message(List.of(new VisitorReported(ANONYMOUS_LINK, ReportCategory.PHISHING, details, false)), 0).content();

        assertThat(content).isEqualTo("Visitor report on an open review: hrva.cc/abc12 → example-login.top (phishing: \"@everyone see code hrva.cc/admin "
                + "<https://evil.example/phish> # fake heading quote \\*\\*bold\\*\\* \\_it\\_ \\|\\|spoiler\\|\\| @123 " + "x".repeat(400)
                + "\"), no account, <https://app.hrva.cc/admin/review?entry=42>");
        assertThat(content).doesNotContain("\n", "`", "[", "](", "<@", "…");
    }

    @Test
    void longAliasesHostsReasonsSourceNamesAndErrorsAreShownInFull() {
        final var alias = "a".repeat(60);
        final var host = "h".repeat(120) + ".example";
        final var reasons = List.of("r".repeat(150), "s".repeat(150));
        final var sourceName = "n".repeat(120);
        final var error = "e".repeat(300);

        final var lines = formatter.message(List.of(
                new ReviewOpened(new AlertedLink(1L, alias, host, null, null), reasons),
                new LinkBlocked(new AlertedLink(2L, alias, host, 9L, null), BlockReason.ADMIN, "d".repeat(200)),
                new BlocklistSourceFailed(sourceName, error, false),
                new UserSignedUp(3L, "p".repeat(60), null)), 0).content().lines().toList();

        assertThat(lines).containsExactly(
                "New review: hrva.cc/" + alias + " → " + host + " (" + "r".repeat(150) + ", " + "s".repeat(150) + "), no account, "
                        + "<https://app.hrva.cc/admin/review?entry=1>",
                "Blocked: hrva.cc/" + alias + " → " + host + " (by an admin: " + "d".repeat(200) + "), account #9, <https://app.hrva.cc/admin/urls>",
                sourceName + " failed to load: " + error + ", <https://app.hrva.cc/admin/blocklists>",
                "New user: account #3 signed up with " + "p".repeat(60) + ", <https://app.hrva.cc/admin>");
    }

    @Test
    void aVisitorReportThatOpensAReviewSaysSo() {
        final var content = formatter.message(List.of(new VisitorReported(
                new AlertedLink(42L, "abc12", "example.top", 27L, null), ReportCategory.MALWARE, null, true)), 0).content();

        assertThat(content).isEqualTo("New review from a visitor report: hrva.cc/abc12 → example.top (malware), account #27, "
                + "<https://app.hrva.cc/admin/review?entry=42>");
    }

    @Test
    void noEmailAddressOrIpAddressReachesTheMessage() {
        final var content = formatter.message(List.of(
                new VisitorReported(ANONYMOUS_LINK, ReportCategory.OTHER,
                        "mail victim@example.com, sent from 198.51.100.23 and 2001:db8::7, or [::ffff:192.0.2.9].", false),
                new ReviewOpened(ANONYMOUS_LINK, List.of("redirects to 192.0.2.1: IP address instead of a domain")),
                new LinkBlocked(ANONYMOUS_LINK, BlockReason.ADMIN, "reported by owner@example.org from 2001:db8:0:1::5"),
                new UserSignedUp(31L, "google", "newcomer@mail.test")), 0).content();

        assertThat(content).doesNotContain("@example", "198.51.100.23", "2001:db8", "192.0.2.9", "192.0.2.1", "newcomer@");
        assertThat(content).contains("n\\*\\*\\*@mail.test");
        assertThat(content).contains("mail (email removed), sent from (IP removed) and (IP removed), or (IP removed).");
        assertThat(content).contains("redirects to (IP removed): IP address instead of a domain");
        assertThat(content).contains("New user: account #31 (n\\*\\*\\*@mail.test) signed up with Google");
    }

    @Test
    void ordinaryNumbersAndTimesAreNotTakenForIpAddresses() {
        final var content = formatter.message(List.of(new VisitorReported(ANONYMOUS_LINK, ReportCategory.SPAM,
                "costs 9.99 at 12:30:45 on version 1.2.3", false)), 0).content();

        assertThat(content).contains("costs 9.99 at 12:30:45 on version 1.2.3");
    }

    @Test
    void markdownInAnAliasOrHostIsEscaped() {
        final var content = formatter.message(List.of(new ReviewOpened(new AlertedLink(7L, "_my_link", "evil_host.example", null, null),
                List.of("punycode domain"))), 0).content();

        assertThat(content).startsWith("New review: hrva.cc/\\_my\\_link → evil\\_host.example (punycode domain)");
    }

    @Test
    void bioPageReviewLine() {
        final var content = formatter.message(List.of(new BioPageReviewOpened(ANA, List.of("name imitates paypal"))), 0).content();

        assertThat(content).isEqualTo("New bio page review: hrva.cc/@ana (name imitates paypal), account #7, " + BIO_REVIEW_PAGE);
    }

    @Test
    void bioPageReportLines() {
        final var content = formatter.message(List.of(
                new BioPageReported(ANA, ReportCategory.SPAM, "fake shop", true),
                new BioPageReported(ANA, ReportCategory.SPAM, "fake shop", false),
                new BioPageReported(ANA, ReportCategory.PHISHING, null, false),
                new BioPageReported(ANA, null, " ", true)), 0).content();

        assertThat(content.lines().toList()).containsExactly(
                "New bio page review from a visitor report: hrva.cc/@ana (spam: \"fake shop\"), account #7, " + BIO_REVIEW_PAGE,
                "Visitor report on an open bio page review: hrva.cc/@ana (spam: \"fake shop\"), account #7, " + BIO_REVIEW_PAGE,
                "Visitor report on an open bio page review: hrva.cc/@ana (phishing), account #7, " + BIO_REVIEW_PAGE,
                "New bio page review from a visitor report: hrva.cc/@ana (other), account #7, " + BIO_REVIEW_PAGE);
    }

    @Test
    void impersonationReportsAreLabelledLikeTheOtherCategories() {
        final var content = formatter.message(List.of(
                new VisitorReported(new AlertedLink(42L, "abc12", "example.top", 27L, null), ReportCategory.IMPERSONATION, null, true),
                new BioPageReported(ANA, ReportCategory.IMPERSONATION, "uses my photos", false)), 0).content();

        assertThat(content.lines().toList()).containsExactly(
                "New review from a visitor report: hrva.cc/abc12 → example.top (impersonation), account #27, "
                        + "<https://app.hrva.cc/admin/review?entry=42>",
                "Visitor report on an open bio page review: hrva.cc/@ana (impersonation: \"uses my photos\"), account #7, " + BIO_REVIEW_PAGE);
    }

    @Test
    void aBioPageWithoutAHandleIsNamedById() {
        final var page = new AlertedBioPage(12L, null, 7L);

        final var content = formatter.message(List.of(
                new BioPageReviewOpened(page, List.of("name imitates paypal")),
                new BioPageReported(page, ReportCategory.OTHER, null, false)), 0).content();

        assertThat(content.lines().toList()).containsExactly(
                "New bio page review: a bio page without a handle (#12) (name imitates paypal), account #7, " + BIO_REVIEW_PAGE,
                "Visitor report on an open bio page review: a bio page without a handle (#12) (other), account #7, " + BIO_REVIEW_PAGE);
    }

    @Test
    void anAlertedBioPageNamesItsOwnerById() {
        final var owner = User.builder().id(7L).email("ana@example.com").build();

        final var page = AlertedBioPage.of(BioPage.builder().id(12L).handle("ana").displayName("Ana Horvat").owner(owner).build());

        assertThat(page).isEqualTo(ANA);
    }

    @Test
    void bioPageTextIsEscaped() {
        final var message = formatter.message(List.of(
                new BioPageReviewOpened(new AlertedBioPage(12L, "ana_b", 7L), List.of("name imitates @everyone [x](https://evil) <b>")),
                new BioPageReported(ANA, ReportCategory.SPAM, "@here `code` [shop](https://evil.example/x)\n**bold** mail ana@example.com", false)), 0);
        final var json = JsonMapper.builder().build().readTree(JsonMapper.builder().build().writeValueAsString(message));

        assertThat(json.path("allowed_mentions").path("parse").isEmpty()).isTrue();
        assertThat(message.content().lines().toList()).containsExactly(
                "New bio page review: hrva.cc/@ana\\_b (name imitates @everyone x <https://evil> b), account #7, " + BIO_REVIEW_PAGE,
                "Visitor report on an open bio page review: hrva.cc/@ana (spam: \"@here code shop <https://evil.example/x> \\*\\*bold\\*\\* mail "
                        + "(email removed)\"), account #7, " + BIO_REVIEW_PAGE);
        assertThat(message.content()).doesNotContain("[x](", "<b>", "`", "ana@example.com");
    }

    @Test
    void bioPageLinesShowEveryReasonAndTheDetailsInFull() {
        final var reasons = List.of("handle imitates paypal", "name imitates paypal", "name mixes Latin and Cyrillic letters",
                "name has a login or verification lure", "bio mixes Latin and Cyrillic letters", "bio has a login or verification lure",
                "a button title mixes Latin and Cyrillic letters", "a button title has a login or verification lure");
        final var details = "word ".repeat(99) + "last";

        final var content = formatter.message(List.of(
                new BioPageReviewOpened(ANA, reasons),
                new BioPageReported(ANA, ReportCategory.OTHER, details, false)), 0).content();

        assertThat(content.lines().toList()).containsExactly(
                "New bio page review: hrva.cc/@ana (" + String.join(", ", reasons) + "), account #7, " + BIO_REVIEW_PAGE,
                "Visitor report on an open bio page review: hrva.cc/@ana (other: \"" + details + "\"), account #7, " + BIO_REVIEW_PAGE);
        assertThat(content).doesNotContain("…");
    }

    @Test
    void dnsFilterBlockNamesTheFilters() {
        final var content = formatter.message(List.of(
                new LinkBlocked(new AlertedLink(7L, "abc12", "poshmark.id653655.shop", null, null), BlockReason.DNS_FILTERS, "Quad9, Cloudflare")), 0).content();

        assertThat(content.lines().toList()).containsExactly(
                "Blocked: hrva.cc/abc12 → poshmark.id653655.shop (DNS filters: Quad9, Cloudflare), no account, <https://app.hrva.cc/admin/urls>");
    }

    @Test
    void eachKindOfAlertHasItsOwnPlainLine() {
        final var content = formatter.message(List.of(
                new LinkBlocked(new AlertedLink(30L, "s30", "login-paypa1.top", null, null), BlockReason.BLOCKLIST, "HaGeZi TIF medium"),
                new LinkBlocked(new AlertedLink(31L, "s31", "example.org", 7L, null), BlockReason.SAFE_BROWSING, "https://malware.example/a"),
                new LinkBlocked(new AlertedLink(32L, "s32", "jofogas.cards", null, null), BlockReason.DOMAIN_RULE, "jofogas.cards"),
                new LinkBlocked(new AlertedLink(33L, "s33", "example.net", null, null), BlockReason.ADMIN, null),
                new UserSignedUp(31L, "local", null),
                new UserSignedUp(32L, "github", null),
                new BlocklistSourceFailed("HaGeZi TIF medium", "main: HTTP 503", true),
                new BlocklistSourceFailed("URLhaus", "HTTP 410", false),
                new BlocklistSourceRecovered("HaGeZi TIF medium")), 0).content();

        assertThat(content.lines().toList()).containsExactly(
                "Blocked: hrva.cc/s30 → login-paypa1.top (on HaGeZi TIF medium), no account, <https://app.hrva.cc/admin/urls>",
                "Blocked: hrva.cc/s31 → example.org (Safe Browsing: <https://malware.example/a>), account #7, <https://app.hrva.cc/admin/urls>",
                "Blocked: hrva.cc/s32 → jofogas.cards (domain rule: jofogas.cards), no account, <https://app.hrva.cc/admin/urls>",
                "Blocked: hrva.cc/s33 → example.net (by an admin), no account, <https://app.hrva.cc/admin/urls>",
                "New user: account #31 signed up with email, <https://app.hrva.cc/admin>",
                "New user: account #32 signed up with GitHub, <https://app.hrva.cc/admin>",
                "HaGeZi TIF medium failed to load: main: HTTP 503 (a fallback loaded), <https://app.hrva.cc/admin/blocklists>",
                "URLhaus failed to load: HTTP 410, <https://app.hrva.cc/admin/blocklists>",
                "HaGeZi TIF medium loads again");
    }

    @Test
    void moreThanTenAlertsShowTheFirstTenAndCountTheRest() {
        final var alerts = IntStream.range(0, 13)
                .<AdminAlertEvent>mapToObj(index -> new ReviewOpened(new AlertedLink(index, "s" + index, "example.top", null, null), List.of("high-risk domain ending .top")))
                .toList();

        final var lines = formatter.message(alerts, 0).content().lines().toList();

        assertThat(lines).hasSize(11);
        assertThat(lines.getFirst()).startsWith("New review: hrva.cc/s0 ");
        assertThat(lines.get(9)).startsWith("New review: hrva.cc/s9 ");
        assertThat(lines.getLast()).isEqualTo("and 3 more, see " + REVIEW_PAGE);
    }

    @Test
    void alertsDroppedFromAFullBufferCountTowardTheRest() {
        final var lines = formatter.message(List.of(new UserSignedUp(31L, "local", null), new BlocklistSourceRecovered("URLhaus")), 5)
                .content().lines().toList();

        assertThat(lines).hasSize(3);
        assertThat(lines.getLast()).isEqualTo("and 5 more, see " + REVIEW_PAGE);
    }

    @Test
    void aBatchOfLongLinesStopsBeforeTwoThousandCharactersAndCountsWhatDidNotFit() {
        final var details = "a_b_".repeat(60);
        final var alerts = IntStream.range(0, 10)
                .<AdminAlertEvent>mapToObj(index -> new VisitorReported(new AlertedLink(index, "s" + index, "example.top", null, null),
                        ReportCategory.PHISHING, details, false))
                .toList();

        final var content = formatter.message(alerts, 0).content();
        final var lines = content.lines().toList();

        assertThat(content.length()).isLessThanOrEqualTo(2000);
        assertThat(content).doesNotContain("…");
        assertThat(lines.size()).isBetween(2, 10);
        assertThat(lines.subList(0, lines.size() - 1)).allSatisfy(line -> assertThat(line).contains(details.replace("_", "\\_")));
        assertThat(lines.getLast()).isEqualTo("and %d more, see %s".formatted(10 - (lines.size() - 1), REVIEW_PAGE));
    }

    @Test
    void aBatchOfCampaignLinesPointsTheOverflowAtTheCampaigns() {
        final var alerts = IntStream.range(0, 8).<AdminAlertEvent>mapToObj(ignored -> longShapeHeld()).toList();

        final var content = formatter.message(alerts, 0).content();
        final var lines = content.lines().toList();

        assertThat(content.length()).isLessThanOrEqualTo(2000);
        assertThat(lines.size()).isBetween(2, 8);
        assertThat(lines.getLast()).isEqualTo("and %d more, see <https://app.hrva.cc/admin/campaigns>".formatted(8 - (lines.size() - 1)));
    }

    @Test
    void moreThanTenCampaignLinesPointTheOverflowAtTheCampaigns() {
        final var alerts = IntStream.range(0, 12).<AdminAlertEvent>mapToObj(index -> new ShapeHeld(index, "/p" + index + "?k", "/p" + index, 3, 3,
                Duration.ofHours(24), List.of(), true, 7)).toList();

        final var lines = formatter.message(alerts, 0).content().lines().toList();

        assertThat(lines.size()).isBetween(2, 11);
        assertThat(lines.getLast()).isEqualTo("and %d more, see <https://app.hrva.cc/admin/campaigns>".formatted(12 - (lines.size() - 1)));
    }

    @Test
    void aMixedBatchOrDroppedAlertsKeepTheReviewPageInTheOverflow() {
        final var mixed = new ArrayList<AdminAlertEvent>(IntStream.range(0, 7).mapToObj(ignored -> longShapeHeld()).toList());
        mixed.add(new UserSignedUp(31L, "local", null));

        final var mixedLines = formatter.message(mixed, 0).content().lines().toList();
        final var droppedLines = formatter.message(List.of(longShapeHeld()), 2).content().lines().toList();

        assertThat(mixedLines.getLast()).startsWith("and ").endsWith(" more, see " + REVIEW_PAGE);
        assertThat(droppedLines.getLast()).isEqualTo("and 2 more, see " + REVIEW_PAGE);
    }

    private static ShapeHeld longShapeHeld() {
        return new ShapeHeld(4L, "/secure-update-account-verification?id&token", "/secure-update-account-verification", 106, 105,
                Duration.ofHours(24), List.of("aaaaaaa", "bbbbbbb", "ccccccc"), true, 7);
    }

    @Test
    void aBatchOfExactly2000CharactersIsSentWholeAndOneMoreCharacterMovesTheLastAlertIntoAndOneMore() {
        final var exactLength = 2000 - formatter.message(batchWithLastDetailsOfLength(10), 0).content().length() + 10;

        final var fitting = formatter.message(batchWithLastDetailsOfLength(exactLength), 0).content();
        final var tooLong = formatter.message(batchWithLastDetailsOfLength(exactLength + 1), 0).content();

        assertThat(fitting).hasSize(2000).doesNotContain(" more", "…").endsWith("x".repeat(exactLength) + "\"), no account, <https://app.hrva.cc/admin/review?entry=3>");
        assertThat(tooLong.length()).isLessThanOrEqualTo(2000);
        assertThat(tooLong).doesNotContain("x".repeat(10), "…");
        assertThat(tooLong.lines().toList()).hasSize(4).last().isEqualTo("and 1 more, see " + REVIEW_PAGE);
    }

    @Test
    void theOverflowLineCountsTowardThe2000Characters() {
        final var exactLength = 2000 - formatter.message(batchWithLastDetailsOfLength(10), 1).content().length() + 10;

        final var fitting = formatter.message(batchWithLastDetailsOfLength(exactLength), 1).content();
        final var tooLong = formatter.message(batchWithLastDetailsOfLength(exactLength + 1), 1).content().lines().toList();

        assertThat(fitting).hasSize(2000).endsWith("x".repeat(exactLength) + "\"), no account, <https://app.hrva.cc/admin/review?entry=3>\n"
                + "and 1 more, see " + REVIEW_PAGE);
        assertThat(tooLong).hasSize(4).last().isEqualTo("and 2 more, see " + REVIEW_PAGE);
    }

    @Test
    void anAlertTooLongForOneMessageIsCountedNeverCut() {
        final var host = "h".repeat(1990) + ".example";

        final var content = formatter.message(List.of(
                new ReviewOpened(new AlertedLink(1L, "abc12", host, null, null), List.of("high-risk domain ending .example")),
                new UserSignedUp(31L, "local", null)), 0).content();

        assertThat(content).isEqualTo("New user: account #31 signed up with email, <https://app.hrva.cc/admin>\n"
                + "and 1 more, see " + REVIEW_PAGE);
    }

    @Test
    void anOverlongAlertInTheMiddleHidesOnlyItselfSoALaterBurstIsStillShown() {
        final var host = "h".repeat(1990) + ".example";

        final var lines = formatter.message(List.of(
                new UserSignedUp(31L, "local", null),
                new ReviewOpened(new AlertedLink(1L, "abc12", host, null, null), List.of("high-risk domain ending .example")),
                new BlocklistSourceRecovered("URLhaus"),
                new BurstDetected("evil-login.com", 5, 2, 4, Duration.ofHours(1))), 0).content().lines().toList();

        assertThat(lines).containsExactly(
                "New user: account #31 signed up with email, <https://app.hrva.cc/admin>",
                "URLhaus loads again",
                "Possible phishing wave: 5 new links to evil-login.com in the last hour, from 2 different accounts or networks. "
                        + "The domain was registered 4 days ago. Nothing was blocked. Review them: <https://app.hrva.cc/admin/urls?search=evil-login.com>",
                "and 1 more, see " + REVIEW_PAGE);
    }

    @Test
    void twoLongAlertsThatFillTheMessageStillLeaveRoomForEveryLaterLineThatFits() {
        final var details = "d".repeat(700);
        final var alerts = new ArrayList<AdminAlertEvent>();
        IntStream.rangeClosed(1, 3).forEach(index -> alerts.add(
                new VisitorReported(new AlertedLink(index, "s" + index, "example.top", null, null), ReportCategory.PHISHING, details, false)));
        alerts.add(new BurstDetected("evil-login.com", 5, 2, 4, Duration.ofHours(1)));

        final var content = formatter.message(alerts, 0).content();
        final var lines = content.lines().toList();

        assertThat(content.length()).isLessThanOrEqualTo(2000);
        assertThat(lines).hasSize(4);
        assertThat(lines.get(0)).contains("hrva.cc/s1 ", details);
        assertThat(lines.get(1)).contains("hrva.cc/s2 ", details);
        assertThat(lines.get(2)).startsWith("Possible phishing wave: 5 new links to evil-login.com ");
        assertThat(lines.get(3)).isEqualTo("and 1 more, see " + REVIEW_PAGE);
    }

    @Test
    void aBatchThatFitsHasNoOverflowLine() {
        final var content = formatter.message(List.of(new BlocklistSourceRecovered("URLhaus")), 0).content();

        assertThat(content).isEqualTo("URLhaus loads again");
    }

    @Test
    void aBurstShowsTheDomainCountsAgeAndTheLinksSearch() {
        final var content = formatter.message(List.of(new BurstDetected("evil-login.com", 6, 3, 4, Duration.ofHours(1))), 0).content();

        assertThat(content).isEqualTo("Possible phishing wave: 6 new links to evil-login.com in the last hour, from 3 different accounts or networks. "
                + "The domain was registered 4 days ago. Nothing was blocked. Review them: <https://app.hrva.cc/admin/urls?search=evil-login.com>");
    }

    @Test
    void aBurstWithAnUnknownAgeSaysSo() {
        final var content = formatter.message(List.of(new BurstDetected("evil-login.com", 5, 2, null, Duration.ofHours(1))), 0).content();

        assertThat(content).isEqualTo("Possible phishing wave: 5 new links to evil-login.com in the last hour, from 2 different accounts or networks. "
                + "The domain's age is unknown. Nothing was blocked. Review them: <https://app.hrva.cc/admin/urls?search=evil-login.com>");
    }

    @Test
    void aBurstSaysHowOldTheDomainIs() {
        final var lines = formatter.message(List.of(
                new BurstDetected("a.example", 5, 2, 1, Duration.ofHours(1)),
                new BurstDetected("b.example", 5, 2, 0, Duration.ofHours(1)),
                new BurstDetected("c.example", 5, 2, 29, Duration.ofHours(1))), 0).content().lines().toList();

        assertThat(lines).extracting(line -> StringUtils.substringBetween(line, "networks. ", " Nothing was blocked.")).containsExactly(
                "The domain was registered 1 day ago.", "The domain was registered today.", "The domain was registered 29 days ago.");
    }

    @Test
    void settingChangedKeepsTheAdminsAddress() {
        final var content = formatter.message(List.of(
                new SettingChanged("Links without an account", "turned off", "karlo@hrva.cc"),
                new SettingChanged("Same-shape alert: links", "changed from 3 to 5", "karlo@hrva.cc"),
                new SettingChanged("Weekly digest", "reset to its default (On)", "karlo@hrva.cc")), 0).content();

        assertThat(content.lines()).containsExactly(
                "Links without an account turned off by karlo@hrva.cc",
                "Same-shape alert: links changed from 3 to 5 by karlo@hrva.cc",
                "Weekly digest reset to its default (On) by karlo@hrva.cc");
    }

    @Test
    void settingChangedEscapesFormattingInTheLabelTheChangeAndTheAddress() {
        final var content = formatter.message(List.of(
                new SettingChanged("Links *without* an account", "turned `off`", "the_admin@hrva.cc <@123>")), 0).content();

        assertThat(content).isEqualTo("Links \\*without\\* an account turned off by the\\_admin@hrva.cc @123");
    }

    @Test
    void anAddressSettingShowsTheAddressesItWasChangedTo() {
        final var content = formatter.message(List.of(
                new SettingChanged("Abuse reports: Cc", "changed from reportphishing@apwg.org to cert@cert.pt, abuse_desk@x.hr", "karlo@hrva.cc", true),
                new SettingChanged("Abuse reports: your name", "changed from karlo@hrva.cc to Karlo", "karlo@hrva.cc", false)), 0).content();

        assertThat(content.lines()).containsExactly(
                "Abuse reports: Cc changed from reportphishing@apwg.org to cert@cert.pt, abuse\\_desk@x.hr by karlo@hrva.cc",
                "Abuse reports: your name changed from (email removed) to Karlo by karlo@hrva.cc");
    }

    @Test
    void ownHostBlockedLine() {
        final var content = formatter.message(List.of(new OwnHostBlocked("app.hrva.cc", List.of("Quad9"))), 0).content();

        assertThat(content).isEqualTo("DNS filters block our own host: app.hrva.cc (Quad9). Visitors who use them can't open it.");
    }

    @Test
    void domainsSuspendedLine() {
        final var content = formatter.message(List.of(new DomainsSuspended(List.of("omaehhm.com", "buokpky.com"))), 0).content();

        assertThat(content).isEqualTo("Suspended since reported: omaehhm.com, buokpky.com <https://app.hrva.cc/admin/campaigns>");
    }

    @Test
    void domainsSuspendedListsTwentyAndCountsTheRest() {
        final var domains = IntStream.rangeClosed(1, 21).mapToObj(index -> "d" + index + ".com").toList();

        final var content = formatter.message(List.of(new DomainsSuspended(domains)), 0).content();

        assertThat(content).isEqualTo("Suspended since reported: " + String.join(", ", domains.subList(0, 20))
                + " and 1 more <https://app.hrva.cc/admin/campaigns>");
    }

    @Test
    void shapeHeldLine() {
        final var content = formatter.message(List.of(new ShapeHeld(4L, "/wqamhcsom?r&t", "/wqamhcsom", 3, 3, Duration.ofHours(24),
                List.of("ccc", "bbb", "aaa"), true, 7)), 0).content();

        assertThat(content).isEqualTo("Campaign held: 3 links without an account on 3 domains share the URL shape /wqamhcsom?r&t in the last 24 hours. "
                + "Examples: hrva.cc/ccc, hrva.cc/bbb, hrva.cc/aaa. New links with this shape are held for 7 days after the last one. "
                + "Review: <https://app.hrva.cc/admin/campaigns?search=%2Fwqamhcsom>, links: <https://app.hrva.cc/admin/urls?search=%2Fwqamhcsom>");
    }

    @Test
    void domainHeldLine() {
        final var content = formatter.message(List.of(new DomainHeld(4L, "payreceive.shop", 3, false, Duration.ofHours(24),
                List.of("ccc", "bbb", "aaa"), true, 7)), 0).content();

        assertThat(content).isEqualTo("Campaign held: 3 links without an account to the new domain " + DiscordText.hostname("payreceive.shop")
                + " in the last 24 hours. Examples: hrva.cc/ccc, hrva.cc/bbb, hrva.cc/aaa. New links to it are held for 7 days after the last one. "
                + "Review: <https://app.hrva.cc/admin/campaigns?search=payreceive.shop>, links: <https://app.hrva.cc/admin/urls?search=payreceive.shop>");
    }

    @Test
    void domainHeldAfterAnAdminBlockLine() {
        final var content = formatter.message(List.of(new DomainHeld(4L, "usercontinue.help", 1, true, Duration.ofHours(24), List.of(), true, 1)), 0)
                .content();

        assertThat(content).isEqualTo("Campaign held: an admin blocked a link without an account to the new domain "
                + DiscordText.hostname("usercontinue.help") + ". New links to it are held for 1 day after the last one. "
                + "Review: <https://app.hrva.cc/admin/campaigns?search=usercontinue.help>, "
                + "links: <https://app.hrva.cc/admin/urls?search=usercontinue.help>");
    }

    @Test
    void domainHeldAlertOnlyLine() {
        final var content = formatter.message(List.of(new DomainHeld(4L, "payreceive.shop", 3, false, Duration.ofHours(24), List.of("ccc"), false, 7)),
                0).content();

        assertThat(content).isEqualTo("Links to a new domain: 3 links without an account to the new domain " + DiscordText.hostname("payreceive.shop")
                + " in the last 24 hours. Examples: hrva.cc/ccc. Nothing was held. "
                + "Review them: <https://app.hrva.cc/admin/urls?search=payreceive.shop> "
                + "Campaign: <https://app.hrva.cc/admin/campaigns?search=payreceive.shop>");
    }

    @Test
    void domainCampaignLinesPointTheOverflowAtTheCampaignsToo() {
        final var alerts = IntStream.range(0, 12).<AdminAlertEvent>mapToObj(index -> new DomainHeld(index, "d" + index + ".shop", 3, false,
                Duration.ofHours(24), List.of(), true, 7)).toList();

        assertThat(formatter.message(alerts, 0).content().lines().toList().getLast()).endsWith("see <https://app.hrva.cc/admin/campaigns>");
    }

    @Test
    void shapeHeldAlertOnlyLine() {
        final var content = formatter.message(List.of(new ShapeHeld(4L, "/wqamhcsom?r&t", "/wqamhcsom", 3, 3, Duration.ofHours(24),
                List.of("ccc", "bbb", "aaa"), false, 7)), 0).content();

        assertThat(content).isEqualTo("Same-shape links: 3 links without an account on 3 domains share the URL shape /wqamhcsom?r&t in the last 24 hours. "
                + "Examples: hrva.cc/ccc, hrva.cc/bbb, hrva.cc/aaa. Nothing was held. Review them: <https://app.hrva.cc/admin/urls?search=%2Fwqamhcsom> "
                + "Campaign: <https://app.hrva.cc/admin/campaigns?search=%2Fwqamhcsom>");
    }

    @Test
    void aRootShapeLineLinksOnlyTheCampaigns() {
        final var content = formatter.message(List.of(new ShapeHeld(5L, "/?a&b", "/", 3, 3, Duration.ofHours(24), List.of("ccc"), false, 7)), 0)
                .content();

        assertThat(content).isEqualTo("Same-shape links: 3 links without an account on 3 domains share the URL shape /?a&b in the last 24 hours. "
                + "Examples: hrva.cc/ccc. Nothing was held. Campaign: <https://app.hrva.cc/admin/campaigns>");
    }

    @Test
    void aOneDayHoldIsSingular() {
        final var content = formatter.message(List.of(new ShapeHeld(4L, "/wqamhcsom?r&t", "/wqamhcsom", 3, 3, Duration.ofHours(1), List.of(), true, 1)),
                0).content();

        assertThat(content).isEqualTo("Campaign held: 3 links without an account on 3 domains share the URL shape /wqamhcsom?r&t in the last hour. "
                + "New links with this shape are held for 1 day after the last one. "
                + "Review: <https://app.hrva.cc/admin/campaigns?search=%2Fwqamhcsom>, links: <https://app.hrva.cc/admin/urls?search=%2Fwqamhcsom>");
    }

    @Test
    void shapeHeldLineShowsAtMostThreeExamples() {
        final var content = formatter.message(List.of(new ShapeHeld(4L, "/wqamhcsom?r&t", "/wqamhcsom", 5, 4, Duration.ofHours(24),
                List.of("eee", "ddd", "ccc", "bbb"), true, 7)), 0).content();

        assertThat(content).contains("Examples: hrva.cc/eee, hrva.cc/ddd, hrva.cc/ccc. New links").doesNotContain("bbb");
    }

    @Test
    void shapeHeldLineWithoutExamplesLeavesThemOut() {
        final var content = formatter.message(List.of(new ShapeHeld(4L, "/wqamhcsom?r&t", "/wqamhcsom", 3, 3, Duration.ofHours(24), List.of(), false,
                7)), 0).content();

        assertThat(content).isEqualTo("Same-shape links: 3 links without an account on 3 domains share the URL shape /wqamhcsom?r&t in the last 24 hours. "
                + "Nothing was held. Review them: <https://app.hrva.cc/admin/urls?search=%2Fwqamhcsom> Campaign: <https://app.hrva.cc/admin/campaigns?search=%2Fwqamhcsom>");
    }

    @Test
    void shapeHeldLineEscapesTheShapeAndEncodesTheSearch() {
        final var content = formatter.message(List.of(new ShapeHeld(4L, "/log_in/`x`?a&user_id", "/log_in/`x`", 3, 3, Duration.ofHours(1),
                List.of("a_b"), true, 7)), 0).content();

        assertThat(content).contains("share the URL shape /log\\_in/x?a&user\\_id in the last hour. ", "Examples: hrva.cc/a\\_b. ",
                "<https://app.hrva.cc/admin/urls?search=%2Flog_in%2F%60x%60>", "Review: <https://app.hrva.cc/admin/campaigns?search=%2Flog_in%2F%60x%60>");
    }

    @Test
    void aCampaignBlockReadsCampaignHold() {
        final var content = formatter.message(List.of(
                new LinkBlocked(ANONYMOUS_LINK, BlockReason.CAMPAIGN, "/wqamhcsom?r&t"),
                new LinkBlocked(ANONYMOUS_LINK, BlockReason.CAMPAIGN, null)), 0).content();

        assertThat(content.lines()).containsExactly(
                "Blocked: hrva.cc/abc12 → example-login.top (campaign hold /wqamhcsom?r&t), no account, <https://app.hrva.cc/admin/urls>",
                "Blocked: hrva.cc/abc12 → example-login.top (campaign hold), no account, <https://app.hrva.cc/admin/urls>");
    }

    @Test
    void anonymousLinkBusyLine() {
        final var content = formatter.message(List.of(new AnonymousLinkBusy(ANONYMOUS_LINK, 31, "PT")), 0).content();

        assertThat(content).isEqualTo("Busy link without an account: hrva.cc/abc12 → example-login.top, 31 clicks today, most from Portugal. "
                + "<https://app.hrva.cc/admin/urls?search=abc12>");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"unknown", "tor", "XX"})
    void anUnknownCountryIsLeftOut(final String topCountry) {
        final var content = formatter.message(List.of(new AnonymousLinkBusy(ANONYMOUS_LINK, 25, topCountry)), 0).content();

        assertThat(content).isEqualTo("Busy link without an account: hrva.cc/abc12 → example-login.top, 25 clicks today. "
                + "<https://app.hrva.cc/admin/urls?search=abc12>");
    }

    @Test
    void anonymousLinkBusyLineEscapesTheAliasAndEncodesTheSearch() {
        final var content = formatter.message(List.of(new AnonymousLinkBusy(new AlertedLink(43L, "a_b c", "example.org", null, null), 40, "HR")), 0)
                .content();

        assertThat(content).contains("hrva.cc/a\\_b c → example.org, 40 clicks today, most from Croatia. ",
                "<https://app.hrva.cc/admin/urls?search=a_b+c>");
    }

    @Test
    void anonymousTrafficShareLine() {
        final var content = formatter.message(List.of(new AnonymousTrafficShare(100, 199)), 0).content();

        assertThat(content).isEqualTo("Links without an account have 100 of today's 199 clicks (50%). <https://app.hrva.cc/admin/urls>");
    }

    @Test
    void theTrafficShareRoundsDown() {
        final var content = formatter.message(List.of(new AnonymousTrafficShare(299, 300)), 0).content();

        assertThat(content).contains("have 299 of today's 300 clicks (99%).");
    }

    @Test
    void aBurstWindowInMinutes() {
        final var content = formatter.message(List.of(new BurstDetected("evil-login.com", 5, 2, null, Duration.ofMinutes(30))), 0).content();

        assertThat(content).contains(" in the last 30 minutes, from 2 different accounts or networks. ");
    }

    @Test
    void aBurstWindowIsWordedInWholeUnits() {
        final var lines = formatter.message(List.of(
                new BurstDetected("a.example", 5, 2, null, Duration.ofHours(2)),
                new BurstDetected("b.example", 5, 2, null, Duration.ofMinutes(1)),
                new BurstDetected("c.example", 5, 2, null, Duration.ofMinutes(90)),
                new BurstDetected("d.example", 5, 2, null, Duration.ofSeconds(90)),
                new BurstDetected("e.example", 5, 2, null, Duration.ofSeconds(1))), 0).content().lines().toList();

        assertThat(lines).extracting(line -> StringUtils.substringBetween(line, " in the last ", ", from "))
                .containsExactly("2 hours", "minute", "90 minutes", "90 seconds", "second");
    }

    @Test
    void aBurstDomainIsEscaped() {
        final var content = formatter.message(List.of(new BurstDetected("evil_login.com", 5, 2, 4, Duration.ofHours(1))), 0).content();

        assertThat(content).startsWith("Possible phishing wave: 5 new links to evil\\_login.com in the last hour, ")
                .endsWith("<https://app.hrva.cc/admin/urls?search=evil_login.com>");
    }

    @Test
    void aBurstDomainIsUrlEncodedInTheLinkSoItCannotChangeTheSearch() {
        final var content = formatter.message(List.of(new BurstDetected("evil.com&anonymous=true>x", 5, 2, 4, Duration.ofHours(1))), 0).content();

        assertThat(content).endsWith("<https://app.hrva.cc/admin/urls?search=evil.com%26anonymous%3Dtrue%3Ex>");
    }

    @Test
    void aLongBurstDomainIsShownInFull() {
        final var domain = "a".repeat(63) + "." + "b".repeat(63) + "." + "c".repeat(63) + ".example";

        final var content = formatter.message(List.of(new BurstDetected(domain, 5, 2, null, Duration.ofHours(1))), 0).content();

        assertThat(content).contains(" new links to " + domain + " in the last ").endsWith("?search=" + domain + ">").doesNotContain("…");
    }

    @Test
    void anIdnBurstShowsBothFormsAndSearchesTheReadableOne() {
        final var content = formatter.message(List.of(new BurstDetected("xn--okolada-i6a.hr", 5, 2, null, Duration.ofHours(1))), 0).content();

        assertThat(content).isEqualTo("Possible phishing wave: 5 new links to čokolada.hr (xn--okolada-i6a.hr) in the last hour, "
                + "from 2 different accounts or networks. The domain's age is unknown. Nothing was blocked. "
                + "Review them: <https://app.hrva.cc/admin/urls?search=%C4%8Dokolada.hr>");
    }

    @Test
    void anIdnBurstStaysMentionSafe() {
        final var message = formatter.message(List.of(new BurstDetected("xn--evil_login-ljb.com", 5, 2, 4, Duration.ofHours(1))), 0);

        assertThat(message.content()).startsWith("Possible phishing wave: 5 new links to čevil\\_login.com (xn--evil\\_login-ljb.com) in the last hour, ")
                .endsWith(" Review them: <https://app.hrva.cc/admin/urls?search=%C4%8Devil_login.com>");
        assertThat(message.allowedMentions().parse()).isEmpty();
        assertThat(message.flags()).isEqualTo(4);
    }

    @Test
    void anAsciiOrUndecodableBurstDomainIsShownOnce() {
        final var lines = formatter.message(List.of(
                new BurstDetected("evil-login.com", 5, 2, null, Duration.ofHours(1)),
                new BurstDetected("xn--zz.com", 5, 2, null, Duration.ofHours(1))), 0).content().lines().toList();

        assertThat(lines).extracting(line -> StringUtils.substringBetween(line, " new links to ", " in the last ")).containsExactly("evil-login.com", "xn--zz.com");
        assertThat(lines).extracting(line -> line.substring(line.lastIndexOf('<')))
                .containsExactly("<https://app.hrva.cc/admin/urls?search=evil-login.com>", "<https://app.hrva.cc/admin/urls?search=xn--zz.com>");
    }

    @Test
    void aDomainApplicationNamesTheHostnameTheAccountAndItsRow() {
        final var lines = formatter.message(List.of(
                new DomainApplied(12L, "go.example.com", 7L, List.of()),
                new DomainApplied(13L, "xn--g-1tb.example.com", 8L, List.of("International name (punycode): check it doesn't imitate another domain",
                        "Registered 3 days ago"))), 0).content().lines().toList();

        assertThat(lines).containsExactly(
                "New custom domain application: go.example.com, account #7, <https://app.hrva.cc/admin/domains?search=go.example.com&id=12>",
                "New custom domain application: xn--g-1tb.example.com (International name (punycode): check it doesn't imitate another domain, "
                        + "Registered 3 days ago), account #8, <https://app.hrva.cc/admin/domains?search=xn--g-1tb.example.com&id=13>");
    }

    @Test
    void aDomainLimitRequestNamesTheAccountTheTotalTheLimitAndTheRequestsRow() {
        final var lines = formatter.message(List.of(new DomainLimitRequested(31L, 7L, 1, 3)), 0).content().lines().toList();

        assertThat(lines).containsExactly(
                "New custom domain limit request: account #7 asks for 3 domains in total (limit 1), <https://app.hrva.cc/admin/domains/requests?id=31>");
    }

    @Test
    void aTurnedOffDomainSaysWhy() {
        final var lines = formatter.message(List.of(
                new DomainDisabled(12L, "go.example.com", DomainDisableReason.ADMIN, "Phishing kit"),
                new DomainDisabled(13L, "menu.example.org", DomainDisableReason.ADMIN, null),
                new DomainDisabled(14L, "a.example.net", DomainDisableReason.USER_BLOCKED, "Account blocked"),
                new DomainDisabled(15L, "b.example.net", DomainDisableReason.DOMAIN_RULE, "example.net"),
                new DomainDisabled(16L, "c.example.net", DomainDisableReason.BLOCKLIST, "HaGeZi TIF medium")), 0).content().lines().toList();

        assertThat(lines).containsExactly(
                "Custom domain turned off: go.example.com (by an admin: Phishing kit), <https://app.hrva.cc/admin/domains?search=go.example.com&id=12>",
                "Custom domain turned off: menu.example.org (by an admin), <https://app.hrva.cc/admin/domains?search=menu.example.org&id=13>",
                "Custom domain turned off: a.example.net (account blocked), <https://app.hrva.cc/admin/domains?search=a.example.net&id=14>",
                "Custom domain turned off: b.example.net (domain rule: example.net), <https://app.hrva.cc/admin/domains?search=b.example.net&id=15>",
                "Custom domain turned off: c.example.net (on HaGeZi TIF medium), <https://app.hrva.cc/admin/domains?search=c.example.net&id=16>");
    }

    @Test
    void aDomainThatNeedsAttentionSaysWhatHappened() {
        final var lines = formatter.message(List.of(
                new DomainNeedsAttention(12L, "go.example.com", DomainProblem.PROVISIONING_FAILED),
                new DomainNeedsAttention(13L, "menu.example.org", DomainProblem.CLOUDFLARE_BLOCKED),
                new DomainNeedsAttention(14L, "a.example.net", DomainProblem.CNAME_REMOVED),
                new DomainNeedsAttention(15L, "b.example.net", DomainProblem.CERTIFICATE_TIMED_OUT)), 0).content().lines().toList();

        assertThat(lines).containsExactly(
                "Custom domain needs attention: go.example.com (setting it up in Cloudflare failed), "
                        + "<https://app.hrva.cc/admin/domains?search=go.example.com&id=12>",
                "Custom domain needs attention: menu.example.org (Cloudflare blocked it), <https://app.hrva.cc/admin/domains?search=menu.example.org&id=13>",
                "Custom domain needs attention: a.example.net (its CNAME record is gone), <https://app.hrva.cc/admin/domains?search=a.example.net&id=14>",
                "Custom domain needs attention: b.example.net (the certificate timed out), <https://app.hrva.cc/admin/domains?search=b.example.net&id=15>");
    }

    @Test
    void everyDomainProblemHasWords() {
        final var lines = formatter.message(java.util.Arrays.stream(DomainProblem.values())
                .<AdminAlertEvent>map(problem -> new DomainNeedsAttention(1L, "go.example.com", problem)).toList(), 0).content().lines().toList();

        assertThat(lines).hasSize(DomainProblem.values().length).allSatisfy(line ->
                assertThat(StringUtils.substringBetween(line, "go.example.com (", "), <")).isNotBlank().doesNotContain("_"));
    }

    @Test
    void driftNamesTheUnknownAndTheMissingHostnames() {
        final var lines = formatter.message(List.of(
                new DomainDrift(List.of("a.example.com", "b.example.com"), List.of("x.example.org"), 5, 100),
                new DomainDrift(List.of("a.example.com"), List.of(), null, 100),
                new DomainDrift(List.of(), List.of("x.example.org", "y.example.org"), 1, 100)), 0).content().lines().toList();

        assertThat(lines).containsExactly(
                "Custom domain drift: Cloudflare has 2 hostnames hrva.cc doesn't know (a.example.com, b.example.com); 1 hrva.cc domain is missing in Cloudflare "
                        + "(x.example.org). Cloudflare has 5 custom hostnames and 100 are free, <https://app.hrva.cc/admin/domains>",
                "Custom domain drift: Cloudflare has 1 hostname hrva.cc doesn't know (a.example.com). Cloudflare's total is unknown, "
                        + "<https://app.hrva.cc/admin/domains>",
                "Custom domain drift: 2 hrva.cc domains are missing in Cloudflare (x.example.org, y.example.org). "
                        + "Cloudflare has 1 custom hostname and 100 are free, <https://app.hrva.cc/admin/domains>");
    }

    @Test
    void aDomainHostnameThatStartsLikeAnIpAddressIsShownAsItIsWhileFreeTextIsStillScrubbed() {
        final var lines = formatter.message(List.of(
                new DomainApplied(12L, "1.2.3.4.example.com", 7L, List.of("Seen at 10.0.0.1 by ana@example.com")),
                new DomainDisabled(13L, "10.20.30.40.example.org", DomainDisableReason.ADMIN, "Reported from 192.0.2.7"),
                new DomainNeedsAttention(14L, "192.168.1.1.example.net", DomainProblem.CNAME_REMOVED)), 0).content().lines().toList();

        assertThat(lines).containsExactly(
                "New custom domain application: 1.2.3.4.example.com (Seen at (IP removed) by (email removed)), account #7, "
                        + "<https://app.hrva.cc/admin/domains?search=1.2.3.4.example.com&id=12>",
                "Custom domain turned off: 10.20.30.40.example.org (by an admin: Reported from (IP removed)), "
                        + "<https://app.hrva.cc/admin/domains?search=10.20.30.40.example.org&id=13>",
                "Custom domain needs attention: 192.168.1.1.example.net (its CNAME record is gone), "
                        + "<https://app.hrva.cc/admin/domains?search=192.168.1.1.example.net&id=14>");
    }

    @Test
    void domainValuesDoNotFormat() {
        final var content = formatter.message(List.of(
                new DomainApplied(12L, "go_*x.example.com", 7L, List.of("*bold* _flag_ `code`")),
                new DomainDisabled(13L, "a_b.example.com", DomainDisableReason.ADMIN, "**phish** <@everyone>"),
                new DomainNeedsAttention(14L, "c*d.example.com", DomainProblem.CNAME_REMOVED),
                new DomainDrift(List.of("e_f.example.com"), List.of("g*h.example.com"), 2, 100)), 0).content();

        assertThat(content.lines().toList()).containsExactly(
                "New custom domain application: go\\_\\*x.example.com (\\*bold\\* \\_flag\\_ code), account #7, "
                        + "<https://app.hrva.cc/admin/domains?search=go_*x.example.com&id=12>",
                "Custom domain turned off: a\\_b.example.com (by an admin: \\*\\*phish\\*\\* @everyone), "
                        + "<https://app.hrva.cc/admin/domains?search=a_b.example.com&id=13>",
                "Custom domain needs attention: c\\*d.example.com (its CNAME record is gone), <https://app.hrva.cc/admin/domains?search=c*d.example.com&id=14>",
                "Custom domain drift: Cloudflare has 1 hostname hrva.cc doesn't know (e\\_f.example.com); 1 hrva.cc domain is missing in Cloudflare (g\\*h.example.com). "
                        + "Cloudflare has 2 custom hostnames and 100 are free, <https://app.hrva.cc/admin/domains>");
    }

    @Test
    void aDomainHostnameCannotChangeTheAdminSearch() {
        final var content = formatter.message(List.of(new DomainApplied(12L, "go.example.com&status=ACTIVE>x", 7L, List.of())), 0).content();

        assertThat(content).endsWith("<https://app.hrva.cc/admin/domains?search=go.example.com%26status%3DACTIVE%3Ex&id=12>");
    }

    @Test
    void theWeeklyDigestIsTheBoldTitleTheLinesTheReviewQueueAndTheStatsPage() {
        final var content = formatter.weeklyDigest(busyWeek(List.of(new TopLink("menu", "example.com", 120, null)))).content();

        assertThat(content).isEqualTo("""
                **hrva.cc weekly digest: 19–25 October 2026**
                Clicks: 1,204 (up 12% on the week before)
                Visitors: 950 (daily visitors per link, summed)
                Bots and link previews: 20.0% of all clicks
                New links: 40 (down 5% on the week before)
                How they were made: 30 website, 6 API key, 4 AI connector
                New users: 3 (none the week before)
                Active users: 12 signed in during the last 7 days
                Reviews: 5 opened, 4 resolved
                Review queue: 2 waiting <https://app.hrva.cc/admin/review>
                Automatic blocks: 2 blocklist, 1 Safe Browsing
                Top links by clicks:
                1. hrva.cc/menu → example.com, 120 clicks
                Stats (last 7 days): <https://app.hrva.cc/admin/dashboard?days=7>""");
    }

    @Test
    void anEmptyWeeklyDigestSaysSoAndStillLinksTheStatsPage() {
        final var empty = new WeeklyDigest(DIGEST_FROM, DIGEST_TO, new Change(0, 0), 0, 0, new Change(0, 0), List.of(), new Change(0, 0), 0, 0, 0, 0,
                List.of(), List.of());

        assertThat(formatter.weeklyDigest(empty).content()).isEqualTo("""
                **hrva.cc weekly digest: 19–25 October 2026**
                Clicks: 0 (same as the week before)
                Visitors: 0 (daily visitors per link, summed)
                Bots and link previews: no clicks
                New links: 0 (same as the week before)
                New users: 0 (same as the week before)
                Active users: 0 signed in during the last 7 days
                Reviews: 0 opened, 0 resolved
                Review queue: 0 waiting <https://app.hrva.cc/admin/review>
                Automatic blocks: none
                Top links by clicks: none this week
                Stats (last 7 days): <https://app.hrva.cc/admin/dashboard?days=7>""");
    }

    @Test
    void theWeeklyDigestIsOneMessageUnder2000Characters() {
        final var topLinks = IntStream.rangeClosed(1, 5)
                .mapToObj(rank -> new TopLink(rank + "a".repeat(39), "h".repeat(91) + rank + ".example", 1000L - rank, null))
                .toList();
        final var digest = new WeeklyDigest(DIGEST_FROM, DIGEST_TO, new Change(123_456, 120_000), 98_765, 4_321, new Change(1528, 1400),
                List.of(new CountEntry("WEB", 1500), new CountEntry("API_KEY", 12), new CountEntry("BULK", 6), new CountEntry("MCP", 4),
                        new CountEntry("ANONYMOUS_WEB", 3), new CountEntry("ANONYMOUS_MCP", 2), new CountEntry("unknown", 1)),
                new Change(30, 25), 1_200, 45, 44, 17,
                List.of(new CountEntry("SAFE_BROWSING", 4), new CountEntry("BLOCKLIST", 3), new CountEntry("DOMAIN_RULE", 2),
                        new CountEntry("SCAM_SIGNALS", 1), new CountEntry("unknown", 1)),
                topLinks);

        final var content = formatter.weeklyDigest(digest).content();

        assertThat(content.length()).isLessThan(2000);
        assertThat(content).startsWith("**hrva.cc weekly digest: 19–25 October 2026**\n");
        topLinks.forEach(link -> assertThat(content).contains("hrva.cc/" + link.shortUrl() + " → " + link.destinationHost() + ", "));
        assertThat(content).doesNotContain("…", " more");
        assertThat(content.lines().toList().getLast()).isEqualTo("Stats (last 7 days): <https://app.hrva.cc/admin/dashboard?days=7>");
    }

    @Test
    void theWeeklyDigestHasNoMentionsOrEmbeds() {
        final var json = JsonMapper.builder().build().readTree(JsonMapper.builder().build().writeValueAsString(
                formatter.weeklyDigest(busyWeek(List.of(new TopLink("menu", "example.com", 120, null))))));

        assertThat(json.path("allowed_mentions").path("parse").isArray()).isTrue();
        assertThat(json.path("allowed_mentions").path("parse").isEmpty()).isTrue();
        assertThat(json.path("flags").asInt()).isEqualTo(4);
        assertThat(json.has("embeds")).isFalse();
    }

    @Test
    void theWeeklyDigestEscapesAliasesAndHosts() {
        final var content = formatter.weeklyDigest(busyWeek(List.of(new TopLink("a_b", "my_shop.example", 3, null)))).content();

        assertThat(content).contains("\n1. hrva.cc/a\\_b → my\\_shop.example, 3 clicks\n");
    }

    @Test
    void theWeeklyDigestShowsNoIp() {
        final var content = formatter.weeklyDigest(busyWeek(List.of(
                new TopLink("ip", "203.0.113.7", 4, null), new TopLink("v6", "2001:db8::1", 3, null)))).content();

        assertThat(content).contains("1. hrva.cc/ip → an IP address, 4 clicks", "2. hrva.cc/v6 → an IP address, 3 clicks");
        assertThat(content).doesNotContain("203.0.113.7", "2001:db8");
    }

    @Test
    void longHostsAreShownInFullAndTheTopLinksEndWithAndNMoreWhenTheyDoNotFit() {
        final var host = "a_".repeat(120) + "example";
        final var topLinks = IntStream.rangeClosed(1, 5).mapToObj(rank -> new TopLink("s" + rank, rank + host, 10L - rank, null)).toList();
        final var escapedHost = host.replace("_", "\\_");

        final var content = formatter.weeklyDigest(busyWeek(topLinks)).content();
        final var lines = content.lines().toList();

        assertThat(content.length()).isLessThanOrEqualTo(2000);
        assertThat(content).doesNotContain("…");
        assertThat(lines.subList(lines.indexOf("Top links by clicks:") + 1, lines.size())).containsExactly(
                "1. hrva.cc/s1 → 1" + escapedHost + ", 9 clicks",
                "2. hrva.cc/s2 → 2" + escapedHost + ", 8 clicks",
                "3. hrva.cc/s3 → 3" + escapedHost + ", 7 clicks",
                "and 2 more",
                "Stats (last 7 days): <https://app.hrva.cc/admin/dashboard?days=7>");
    }

    @Test
    void aWeeklyDigestOfExactly2000CharactersKeepsEveryTopLinkAndOneMoreCharacterMovesTheLastIntoAndOneMore() {
        final var exactLength = 2000 - formatter.weeklyDigest(withLastHostOfLength(10)).content().length() + 10;

        final var fitting = formatter.weeklyDigest(withLastHostOfLength(exactLength)).content();
        final var tooLong = formatter.weeklyDigest(withLastHostOfLength(exactLength + 1)).content().lines().toList();

        assertThat(fitting).hasSize(2000).doesNotContain(" more").contains("5. hrva.cc/s5 → " + "x".repeat(exactLength - 8) + ".example, 1 click");
        assertThat(tooLong.subList(tooLong.size() - 3, tooLong.size())).containsExactly(
                "4. hrva.cc/s4 → s4.example, 2 clicks",
                "and 1 more",
                "Stats (last 7 days): <https://app.hrva.cc/admin/dashboard?days=7>");
    }

    private static List<AdminAlertEvent> batchWithLastDetailsOfLength(final int length) {
        final var alerts = new ArrayList<AdminAlertEvent>();
        IntStream.rangeClosed(0, 2).forEach(index -> alerts.add(
                new VisitorReported(new AlertedLink(index, "s" + index, "example.top", null, null), ReportCategory.PHISHING, "y".repeat(450), false)));
        alerts.add(new VisitorReported(new AlertedLink(3L, "s3", "example.top", null, null), ReportCategory.PHISHING, "x".repeat(length), false));
        return alerts;
    }

    private static WeeklyDigest withLastHostOfLength(final int length) {
        final var topLinks = new ArrayList<TopLink>();
        IntStream.rangeClosed(1, 4).forEach(rank -> topLinks.add(new TopLink("s" + rank, "s" + rank + ".example", 6L - rank, null)));
        topLinks.add(new TopLink("s5", "x".repeat(length - 8) + ".example", 1, null));
        return busyWeek(topLinks);
    }

    private static WeeklyDigest busyWeek(final List<TopLink> topLinks) {
        return new WeeklyDigest(
                DIGEST_FROM,
                DIGEST_TO,
                new Change(1204, 1075),
                950,
                301,
                new Change(40, 42),
                List.of(new CountEntry("WEB", 30), new CountEntry("API_KEY", 6), new CountEntry("MCP", 4)),
                new Change(3, 0),
                12,
                5,
                4,
                2,
                List.of(new CountEntry("BLOCKLIST", 2), new CountEntry("SAFE_BROWSING", 1)),
                topLinks);
    }


    @Test
    void newUserLineShowsTheMaskedAddress() {
        final var content = formatter.message(List.of(new UserSignedUp(31L, "google", "karlo@gmail.com")), 0).content();

        assertThat(content).isEqualTo("New user: account #31 (k\\*\\*\\*@gmail.com) signed up with Google, <https://app.hrva.cc/admin>");
    }

    @Test
    void newUserLineWithoutAnAddressIsUnchanged() {
        final var content = formatter.message(List.of(new UserSignedUp(31L, "local", null)), 0).content();

        assertThat(content).isEqualTo("New user: account #31 signed up with email, <https://app.hrva.cc/admin>");
    }

    @Test
    void maskedAddressIsEscaped() {
        final var content = formatter.message(List.of(new UserSignedUp(31L, "local", "*bold@example.com")), 0).content();

        assertThat(DiscordText.literal("****@example.com")).isNotEqualTo("****@example.com");
        assertThat(content).contains("(" + DiscordText.literal("****@example.com") + ")");
    }

    @Test
    void maskedAddressKeepsAWholeFirstCharacter() {
        final var content = formatter.message(List.of(new UserSignedUp(31L, "local", "\u017eana@example.hr")), 0).content();

        assertThat(content).contains("(\u017e\\*\\*\\*@example.hr)");
    }

    @Test
    void anAccountWithoutAnIdStillShowsTheAddress() {
        final var content = formatter.message(List.of(new UserSignedUp(null, "github", "a@b.test")), 0).content();

        assertThat(content).isEqualTo("New user: an account (a\\*\\*\\*@b.test) signed up with GitHub, <https://app.hrva.cc/admin>");
    }
}
