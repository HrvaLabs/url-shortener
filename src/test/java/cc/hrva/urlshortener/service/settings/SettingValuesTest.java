package cc.hrva.urlshortener.service.settings;

import cc.hrva.urlshortener.configuration.properties.AppProperties;
import cc.hrva.urlshortener.service.dnsfilter.DnsFilterProvider;
import cc.hrva.urlshortener.exception.FieldValidationException;
import cc.hrva.urlshortener.security.OAuthProviders;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.MissingNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SettingValuesTest {

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final String CAMPAIGN_RANGE = "Use a number from 2 to 50.";

    @ParameterizedTest
    @ValueSource(ints = {1, 51})
    void aNumberOutsideItsRangeNamesTheRange(final int links) {
        assertRefused(SettingKey.CAMPAIGN_LINKS, NODES.numberNode(links), CAMPAIGN_RANGE);
    }

    @Test
    void theRangeTextGroupsThousands() {
        assertRefused(SettingKey.TRAFFIC_LINK_CLICKS, NODES.numberNode(4), "Use a number from 5 to 100,000.");
    }

    @Test
    void aMissingNullTextOrFractionalNumberNamesTheRange() {
        assertRefused(SettingKey.CAMPAIGN_LINKS, null, CAMPAIGN_RANGE);
        assertRefused(SettingKey.CAMPAIGN_LINKS, MissingNode.getInstance(), CAMPAIGN_RANGE);
        assertRefused(SettingKey.CAMPAIGN_LINKS, NODES.nullNode(), CAMPAIGN_RANGE);
        assertRefused(SettingKey.CAMPAIGN_LINKS, NODES.stringNode("x"), CAMPAIGN_RANGE);
        assertRefused(SettingKey.CAMPAIGN_LINKS, NODES.stringNode("5"), CAMPAIGN_RANGE);
        assertRefused(SettingKey.CAMPAIGN_LINKS, NODES.numberNode(2.5), CAMPAIGN_RANGE);
        assertRefused(SettingKey.CAMPAIGN_LINKS, NODES.numberNode(10_000_000_000L), CAMPAIGN_RANGE);
    }

    @Test
    void aSwitchTakesOnlyABoolean() {
        assertRefused(SettingKey.ANONYMOUS_LINKS, NODES.stringNode("yes"), "Choose on or off.");
        assertRefused(SettingKey.ANONYMOUS_LINKS, NODES.numberNode(1), "Choose on or off.");
        assertRefused(SettingKey.ANONYMOUS_LINKS, NODES.nullNode(), "Choose on or off.");
    }

    @Test
    void validValuesParse() {
        assertThat(SettingValues.parse(SettingKey.ANONYMOUS_LINKS, NODES.booleanNode(false))).isEqualTo(false);
        assertThat(SettingValues.parse(SettingKey.CAMPAIGN_LINKS, NODES.numberNode(2))).isEqualTo(2);
        assertThat(SettingValues.parse(SettingKey.CAMPAIGN_LINKS, NODES.numberNode(50))).isEqualTo(50);
        assertThat(SettingValues.parse(SettingKey.TRAFFIC_LINK_CLICKS, NODES.numberNode(100_000))).isEqualTo(100_000);
    }

    @Test
    void valuesPrintAsOnOffAndGroupedNumbers() {
        assertThat(SettingValues.format(SettingKey.ANONYMOUS_LINKS, true)).isEqualTo("On");
        assertThat(SettingValues.format(SettingKey.ANONYMOUS_LINKS, false)).isEqualTo("Off");
        assertThat(SettingValues.format(SettingKey.TRAFFIC_LINK_CLICKS, 25_000)).isEqualTo("25,000 clicks");
    }

    @Test
    void aNumberPrintsItsUnitInTheSingularForOne() {
        assertThat(SettingValues.format(SettingKey.CAMPAIGN_HOLD_DAYS, 1)).isEqualTo("1 day");
        assertThat(SettingValues.format(SettingKey.CAMPAIGN_WINDOW_HOURS, 1)).isEqualTo("1 hour");
        assertThat(SettingValues.format(SettingKey.ANONYMOUS_VISIT_LIMIT, 1)).isEqualTo("1 visit");
        assertThat(SettingValues.format(SettingKey.CAMPAIGN_DOMAINS, 2)).isEqualTo("2 domains");
        assertThat(SettingValues.format(SettingKey.TRAFFIC_SHARE_PERCENT, 30)).isEqualTo("30%");
        assertThat(SettingValues.format(SettingKey.TRAFFIC_SHARE_PERCENT, 1)).isEqualTo("1%");
    }

    @Test
    void storedTextRoundTripsWithoutGrouping() {
        assertThat(SettingValues.stored(25_000)).isEqualTo("25000");
        assertThat(SettingValues.stored(true)).isEqualTo("true");
        assertThat(SettingValues.fromStored(SettingKey.TRAFFIC_LINK_CLICKS, "25000")).isEqualTo(25_000);
        assertThat(SettingValues.fromStored(SettingKey.ANONYMOUS_LINKS, "false")).isEqualTo(false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"99", "1", "abc", "2.5", "true", "\"5\"", ""})
    void storedTextThatNoLongerFitsIsRefused(final String stored) {
        assertThatThrownBy(() -> SettingValues.fromStored(SettingKey.CAMPAIGN_LINKS, stored)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aMissingStoredValueIsRefusedForAKeyThatCantBeNone() {
        assertThatThrownBy(() -> SettingValues.fromStored(SettingKey.CAMPAIGN_LINKS, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SettingValues.fromStored(SettingKey.ANONYMOUS_LINKS, "yes")).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @EnumSource(SettingKey.class)
    void everyKeyHasACatalogueRow(final SettingKey key) {
        assertThat(key.getGroup()).isNotNull();
        assertThat(key.getType()).isNotNull();
        assertThat(key.getLabel()).isNotBlank().doesNotEndWith(".");
        assertThat(key.getDescription()).isNotBlank().endsWith(".");
        Optional.ofNullable(key.getParent()).ifPresent(parent -> {
            assertThat(parent.getType()).isEqualTo(SettingType.SWITCH);
            assertThat(parent.ordinal()).isLessThan(key.ordinal());
        });
        if (key.getType() == SettingType.NUMBER) {
            assertThat(key.getMin()).isNotNull();
            assertThat(key.getMax()).isGreaterThan(key.getMin());
            assertThat(key.getUnit()).isNotBlank();
        } else {
            assertThat(key.getMin()).isNull();
            assertThat(key.getMax()).isNull();
        }
        if (key.getType() == SettingType.TEXT) {
            assertThat(key.getMinLength()).isNotNegative();
            assertThat(key.getMaxLength()).isGreaterThanOrEqualTo(key.getMinLength());
        } else {
            assertThat(key.getMinLength()).isNull();
            assertThat(key.getMaxLength()).isNull();
        }
        if (key.getType() == SettingType.ADDRESSES) {
            assertThat(key.getMinItems()).isNotNegative();
            assertThat(key.getMaxItems()).isGreaterThanOrEqualTo(key.getMinItems()).isPositive();
        } else {
            assertThat(key.getMinItems()).isNull();
            assertThat(key.getMaxItems()).isNull();
        }
        assertThat(key.isNullable()).isEqualTo(key.getNoneLabel() != null);
        final var appProperties = new AppProperties();
        appProperties.getTurnstile().setSiteKey("site");
        appProperties.getTurnstile().setSecretKey("secret");
        appProperties.getCloudflare().setAccountId("account");
        appProperties.getCloudflare().setBrowserApiToken("token");
        appProperties.getInspection().setVirusTotalApiKey("key");
        final var defaults = new SettingDefaults(appProperties, SettingsServiceFixtures.bothProviders());
        final var value = defaults.defaultOf(key);
        assertThat(SettingValues.fromStored(key, SettingValues.stored(value))).isEqualTo(value);
        assertThat(defaults.unavailableReason(key)).isEmpty();
    }

    @Test
    void theLinkCheckSwitchesNameEveryPlaceTheyReach() {
        assertThat(SettingKey.SAFE_BROWSING_CHECK.getDescription())
                .isEqualTo("New links, links turned back on and changed destinations are checked with Google Safe Browsing.");
        assertThat(SettingKey.BLOCKLIST_CHECK.getDescription()).isEqualTo("The enabled blocklists and Spamhaus, on new links, clicks, the nightly "
                + "recheck, redirect hops, Allow-rule restores, custom-domain applications and the nightly custom-domain check. Domain rules always apply.");
        assertThat(SettingKey.SUSPICIOUS_LINK_CHECK.getDescription()).isEqualTo("Lookalike brands, login lures and young domains, on new links, "
                + "the nightly recheck, redirect hops, Allow-rule restores, custom-domain applications and the nightly custom-domain check. "
                + "Risky endings and other shorteners only add to a reason found another way.");
    }

    @Test
    void customAliasesSaysCustomDomainsKeepTheirAliases() {
        assertThat(SettingKey.CUSTOM_ALIASES.getDescription())
                .isEqualTo("Signed-in users choose their own short link on the web, the API and MCP. Links on a custom domain keep their aliases.");
    }

    @Test
    void theNightlySafeBrowsingSwitchSaysTheRedirectHopLookupsStillRun() {
        assertThat(SettingKey.NIGHTLY_SAFE_BROWSING.getDescription()).isEqualTo("The Safe Browsing part of the 04:30 recheck. The same run's "
                + "Safe Browsing lookups on redirect hops still happen, and the other rechecks follow their own switches.");
    }

    @Test
    void theSameShapeAlertIsASafetySwitchThatAlsoStopsHolds() {
        assertThat(SettingKey.SAME_SHAPE_ALERT.isSafety()).isTrue();
        assertThat(SettingKey.SAME_SHAPE_ALERT.getDescription()).isEqualTo("A Discord alert and a Campaigns row when links without an account share "
                + "one URL shape across several domains, or go to one domain under 30 days old. Off also stops holds.");
    }

    @Test
    void theCampaignHoldRows() {
        assertThat(SettingKey.CAMPAIGN_HOLD).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::isSafety)
                .containsExactly(SettingGroup.ALERTS, SettingType.SWITCH, "Hold links with a campaign URL shape",
                        "Holds the links of a same-shape alert, and new links to a domain under 30 days old after an admin blocks a link there. "
                                + "Off still sends the alert and lists the campaign.", SettingKey.SAME_SHAPE_ALERT, true);
        assertThat(SettingKey.CAMPAIGN_HOLD_DAYS).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::isSafety, SettingKey::getMin, SettingKey::getMax, SettingKey::getUnit)
                .containsExactly(SettingGroup.ALERTS, SettingType.NUMBER, "Campaign hold: days",
                        "New matching links are held for this many days after the last match.", SettingKey.CAMPAIGN_HOLD, false, 1, 90, "days");
        assertThat(Arrays.asList(SettingKey.values()).subList(SettingKey.SAME_SHAPE_ALERT.ordinal(), SettingKey.SAME_SHAPE_ALERT.ordinal() + 6))
                .containsExactly(SettingKey.SAME_SHAPE_ALERT, SettingKey.CAMPAIGN_LINKS, SettingKey.CAMPAIGN_DOMAINS, SettingKey.CAMPAIGN_WINDOW_HOURS,
                        SettingKey.CAMPAIGN_HOLD, SettingKey.CAMPAIGN_HOLD_DAYS);
        final var defaults = new SettingDefaults(new AppProperties(), SettingsServiceFixtures.bothProviders());
        assertThat(defaults.defaultOf(SettingKey.CAMPAIGN_HOLD)).isEqualTo(true);
        assertThat(defaults.defaultOf(SettingKey.CAMPAIGN_HOLD_DAYS)).isEqualTo(7);
    }

    @Test
    void theSignInSwitchRows() {
        assertThat(SettingKey.GOOGLE_SIGN_IN).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::isSafety)
                .containsExactly(SettingGroup.ACCESS, SettingType.SWITCH, "Sign in with Google", "The Google button on the sign-in and register pages. "
                        + "Off refuses every Google sign-in; accounts without a password or passkey need Forgot password meanwhile.", null, false);
        assertThat(SettingKey.GITHUB_SIGN_IN).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::isSafety)
                .containsExactly(SettingGroup.ACCESS, SettingType.SWITCH, "Sign in with GitHub", "The GitHub button on the sign-in and register pages. "
                        + "Off refuses every GitHub sign-in; accounts without a password or passkey need Forgot password meanwhile.", null, false);
        final var appProperties = new AppProperties();
        final var defaults = new SettingDefaults(appProperties, SettingsServiceFixtures.bothProviders());
        assertThat(defaults.defaultOf(SettingKey.GOOGLE_SIGN_IN)).isEqualTo(true);
        assertThat(defaults.defaultOf(SettingKey.GITHUB_SIGN_IN)).isEqualTo(true);
        appProperties.getModeration().setGoogleSignIn(false);
        appProperties.getModeration().setGithubSignIn(false);
        assertThat(defaults.defaultOf(SettingKey.GOOGLE_SIGN_IN)).isEqualTo(false);
        assertThat(defaults.defaultOf(SettingKey.GITHUB_SIGN_IN)).isEqualTo(false);
    }

    @Test
    void theRandomDomainRows() {
        assertThat(SettingKey.RANDOM_DOMAIN_REVIEW).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::isSafety)
                .containsExactly(SettingGroup.SAFETY, SettingType.SWITCH, "Review random-looking domains", "Links without an account to "
                        + "machine-made-looking new domains go to the review queue. They stay live.", null, true);
        assertThat(SettingKey.RANDOM_DOMAIN_MAX_AGE_DAYS).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel,
                        SettingKey::getDescription, SettingKey::getParent, SettingKey::isSafety, SettingKey::getMin, SettingKey::getMax, SettingKey::getUnit,
                        SettingKey::isNullable)
                .containsExactly(SettingGroup.SAFETY, SettingType.NUMBER, "Random-looking domains: maximum age",
                        "Only domains younger than this, or of unknown age, count. Also used for the warning page.", SettingKey.RANDOM_DOMAIN_REVIEW, false, 30, 3650, "days", false);
        assertThat(Arrays.asList(SettingKey.values()).subList(SettingKey.GITHUB_SIGN_IN.ordinal() + 1, SettingKey.WARNING_PAGE.ordinal()))
                .containsExactly(SettingKey.RANDOM_DOMAIN_REVIEW, SettingKey.RANDOM_DOMAIN_MAX_AGE_DAYS);
        final var appProperties = new AppProperties();
        final var defaults = new SettingDefaults(appProperties, SettingsServiceFixtures.bothProviders());
        assertThat(defaults.defaultOf(SettingKey.RANDOM_DOMAIN_REVIEW)).isEqualTo(true);
        assertThat(defaults.defaultOf(SettingKey.RANDOM_DOMAIN_MAX_AGE_DAYS)).isEqualTo(365);
        appProperties.getModeration().setRandomDomainReview(false);
        appProperties.getModeration().setRandomDomainMaxAgeDays(90);
        assertThat(defaults.defaultOf(SettingKey.RANDOM_DOMAIN_REVIEW)).isEqualTo(false);
        assertThat(defaults.defaultOf(SettingKey.RANDOM_DOMAIN_MAX_AGE_DAYS)).isEqualTo(90);
    }

    @Test
    void theWarningPageRows() {
        assertThat(SettingKey.WARNING_PAGE).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::isSafety)
                .containsExactly(SettingGroup.SAFETY, SettingType.SWITCH, "Warning page before risky links without an account",
                        "Shows the destination first for young or random-looking domains, and for high-risk endings whose domain age lookup failed.",
                        null, true);
        assertThat(SettingKey.WARNING_PAGE_MAX_AGE_DAYS).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel,
                        SettingKey::getDescription, SettingKey::getParent, SettingKey::isSafety, SettingKey::getMin, SettingKey::getMax, SettingKey::getUnit,
                        SettingKey::isNullable)
                .containsExactly(SettingGroup.SAFETY, SettingType.NUMBER, "Warning page: maximum domain age",
                        "Domains with a known registration date younger than this get the page. Random-looking domains use the random-looking age.", SettingKey.WARNING_PAGE, false, 30, 3650, "days", false);
        assertThat(Arrays.asList(SettingKey.values()).subList(SettingKey.RANDOM_DOMAIN_MAX_AGE_DAYS.ordinal() + 1, SettingKey.HUMAN_CHECK.ordinal()))
                .containsExactly(SettingKey.WARNING_PAGE, SettingKey.WARNING_PAGE_MAX_AGE_DAYS, SettingKey.REVIEW_WARNING_PAGE);
        final var appProperties = new AppProperties();
        final var defaults = new SettingDefaults(appProperties, SettingsServiceFixtures.bothProviders());
        assertThat(defaults.defaultOf(SettingKey.WARNING_PAGE)).isEqualTo(true);
        assertThat(defaults.defaultOf(SettingKey.WARNING_PAGE_MAX_AGE_DAYS)).isEqualTo(365);
        appProperties.getModeration().setWarningPage(false);
        appProperties.getModeration().setWarningPageMaxAgeDays(60);
        assertThat(defaults.defaultOf(SettingKey.WARNING_PAGE)).isEqualTo(false);
        assertThat(defaults.defaultOf(SettingKey.WARNING_PAGE_MAX_AGE_DAYS)).isEqualTo(60);
    }

    @Test
    void theReviewWarningPageRow() {
        assertThat(SettingKey.REVIEW_WARNING_PAGE).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::isSafety)
                .containsExactly(SettingGroup.SAFETY, SettingType.SWITCH, "Warning page while a link without an account waits for review",
                        "Links without an account show the warning page while their review is open. It goes away when the review is closed.",
                        SettingKey.WARNING_PAGE, true);
        final var appProperties = new AppProperties();
        final var defaults = new SettingDefaults(appProperties, SettingsServiceFixtures.bothProviders());
        assertThat(defaults.defaultOf(SettingKey.REVIEW_WARNING_PAGE)).isEqualTo(true);
        appProperties.getModeration().setReviewWarningPage(false);
        assertThat(defaults.defaultOf(SettingKey.REVIEW_WARNING_PAGE)).isEqualTo(false);
    }

    @Test
    void theLinkScreenshotsRow() {
        assertThat(SettingKey.LINK_SCREENSHOTS).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::isSafety)
                .containsExactly(SettingGroup.SAFETY, SettingType.SWITCH, "Screenshots of links in review",
                        "Cloudflare opens each link that enters the review queue and takes one phone-sized screenshot. The nightly cleanup deletes "
                                + "a screenshot once it's 7 days old. Needs CLOUDFLARE_ACCOUNT_ID and CLOUDFLARE_BROWSER_API_TOKEN on the server.", null, true);
        assertThat(SettingKey.values()[SettingKey.values().length - 7]).isEqualTo(SettingKey.LINK_SCREENSHOTS);
        final var appProperties = new AppProperties();
        final var defaults = new SettingDefaults(appProperties, SettingsServiceFixtures.bothProviders());
        assertThat(defaults.defaultOf(SettingKey.LINK_SCREENSHOTS)).isEqualTo(true);
        assertThat(defaults.unavailableReason(SettingKey.LINK_SCREENSHOTS)).contains(
                "Cloudflare Browser Run isn't set up, so no screenshots are taken. Set CLOUDFLARE_ACCOUNT_ID and CLOUDFLARE_BROWSER_API_TOKEN.");
        appProperties.getCloudflare().setAccountId("account-1");
        assertThat(defaults.unavailableReason(SettingKey.LINK_SCREENSHOTS)).isPresent();
        appProperties.getCloudflare().setBrowserApiToken("token-1");
        assertThat(defaults.unavailableReason(SettingKey.LINK_SCREENSHOTS)).isEmpty();
        appProperties.getModeration().setLinkScreenshots(false);
        assertThat(defaults.defaultOf(SettingKey.LINK_SCREENSHOTS)).isEqualTo(false);
    }

    @Test
    void theVirusTotalLookupsRow() {
        assertThat(SettingKey.VIRUSTOTAL_LOOKUPS).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::isSafety)
                .containsExactly(SettingGroup.SAFETY, SettingType.SWITCH, "VirusTotal lookups for links in review",
                        "Looks up VirusTotal's existing report for each link that enters the review queue. Never sends a link to VirusTotal on its own. "
                                + "Needs VIRUSTOTAL_API_KEY on the server.", null, true);
        assertThat(SettingKey.values()[SettingKey.values().length - 6]).isEqualTo(SettingKey.VIRUSTOTAL_LOOKUPS);
        final var appProperties = new AppProperties();
        final var defaults = new SettingDefaults(appProperties, SettingsServiceFixtures.bothProviders());
        assertThat(defaults.defaultOf(SettingKey.VIRUSTOTAL_LOOKUPS)).isEqualTo(true);
        assertThat(defaults.unavailableReason(SettingKey.VIRUSTOTAL_LOOKUPS)).contains(
                "VirusTotal isn't set up, so no links are looked up. Set VIRUSTOTAL_API_KEY.");
        appProperties.getInspection().setVirusTotalApiKey(" ");
        assertThat(defaults.unavailableReason(SettingKey.VIRUSTOTAL_LOOKUPS)).isPresent();
        appProperties.getInspection().setVirusTotalApiKey("key-1");
        assertThat(defaults.unavailableReason(SettingKey.VIRUSTOTAL_LOOKUPS)).isEmpty();
        appProperties.getModeration().setVirusTotalLookups(false);
        assertThat(defaults.defaultOf(SettingKey.VIRUSTOTAL_LOOKUPS)).isEqualTo(false);
    }

    @Test
    void theAccountSignInFormRows() {
        assertThat(SettingKey.SIGN_IN_FORM_ACCOUNT_LINKS).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel,
                        SettingKey::getDescription, SettingKey::getParent, SettingKey::isSafety)
                .containsExactly(SettingGroup.SAFETY, SettingType.SWITCH, "Sign-in form check on links from accounts",
                        "Links from accounts are opened and checked for a sign-in form when they're made, repointed or turned back on. A new "
                                + "account's link is held for review; an older account's link stays live and gets a review notice. Forms on real sign-in "
                                + "pages and admins' links don't count.",
                        null, true);
        assertThat(SettingKey.SIGN_IN_FORM_NEW_ACCOUNT_DAYS).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel,
                        SettingKey::getDescription, SettingKey::getParent, SettingKey::isSafety, SettingKey::getMin, SettingKey::getMax, SettingKey::getUnit,
                        SettingKey::isNullable)
                .containsExactly(SettingGroup.SAFETY, SettingType.NUMBER, "Sign-in form check: new account age",
                        "Accounts younger than this count as new, and so do possible scammers. 0 counts only possible scammers.",
                        SettingKey.SIGN_IN_FORM_ACCOUNT_LINKS, false, 0, 365, "days", false);
        assertThat(Arrays.asList(SettingKey.values()).subList(SettingKey.VIRUSTOTAL_LOOKUPS.ordinal() + 1, SettingKey.SIGN_IN_FORM_TOP_SITES.ordinal()))
                .containsExactly(SettingKey.SIGN_IN_FORM_ACCOUNT_LINKS, SettingKey.SIGN_IN_FORM_NEW_ACCOUNT_DAYS);
        assertThat(SettingValues.format(SettingKey.SIGN_IN_FORM_NEW_ACCOUNT_DAYS, 30)).isEqualTo("30 days");
        assertThat(SettingValues.parse(SettingKey.SIGN_IN_FORM_NEW_ACCOUNT_DAYS, NODES.numberNode(0))).isEqualTo(0);
        assertRefused(SettingKey.SIGN_IN_FORM_NEW_ACCOUNT_DAYS, NODES.numberNode(366), "Use a number from 0 to 365.");
        final var appProperties = new AppProperties();
        final var defaults = new SettingDefaults(appProperties, SettingsServiceFixtures.bothProviders());
        assertThat(defaults.defaultOf(SettingKey.SIGN_IN_FORM_ACCOUNT_LINKS)).isEqualTo(true);
        assertThat(defaults.defaultOf(SettingKey.SIGN_IN_FORM_NEW_ACCOUNT_DAYS)).isEqualTo(30);
        appProperties.getModeration().setSignInFormAccountLinks(false);
        appProperties.getModeration().setSignInFormNewAccountDays(0);
        assertThat(defaults.defaultOf(SettingKey.SIGN_IN_FORM_ACCOUNT_LINKS)).isEqualTo(false);
        assertThat(defaults.defaultOf(SettingKey.SIGN_IN_FORM_NEW_ACCOUNT_DAYS)).isEqualTo(0);
    }

    @Test
    void theBrandSitesDepthRow() {
        assertThat(SettingKey.BRAND_SITES_TOP_SITES).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getParent, SettingKey::isSafety,
                        SettingKey::getMin, SettingKey::getMax, SettingKey::getUnit)
                .containsExactly(SettingGroup.SAFETY, SettingType.NUMBER, null, false, 1000, 1_000_000, "sites");
        assertThat(new SettingDefaults(new AppProperties(), SettingsServiceFixtures.bothProviders()).defaultOf(SettingKey.BRAND_SITES_TOP_SITES))
                .isEqualTo(150_000);
        assertRefused(SettingKey.BRAND_SITES_TOP_SITES, NODES.numberNode(1_000_001), "Use a number from 1,000 to 1,000,000.");
    }

    @Test
    void theTopSitesRow() {
        assertThat(SettingKey.SIGN_IN_FORM_TOP_SITES).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel,
                        SettingKey::getDescription, SettingKey::getParent, SettingKey::isSafety, SettingKey::getMin, SettingKey::getMax, SettingKey::getUnit,
                        SettingKey::isNullable)
                .containsExactly(SettingGroup.SAFETY, SettingType.NUMBER, "Real sign-in pages: top sites",
                        "How many of the most-visited hosts in Tranco's list with subdomains count as real sign-in pages. The next refresh of the "
                                + "Tranco source downloads that many.", null, false, 1000, 100_000, "sites", false);
        assertThat(SettingKey.values()[SettingKey.values().length - 3]).isEqualTo(SettingKey.SIGN_IN_FORM_TOP_SITES);
        assertThat(SettingValues.format(SettingKey.SIGN_IN_FORM_TOP_SITES, 20_000)).isEqualTo("20,000 sites");
        assertRefused(SettingKey.SIGN_IN_FORM_TOP_SITES, NODES.numberNode(999), "Use a number from 1,000 to 100,000.");
        final var appProperties = new AppProperties();
        final var defaults = new SettingDefaults(appProperties, SettingsServiceFixtures.bothProviders());
        assertThat(defaults.defaultOf(SettingKey.SIGN_IN_FORM_TOP_SITES)).isEqualTo(20_000);
        appProperties.getModeration().setSignInFormTopSites(50_000);
        assertThat(defaults.defaultOf(SettingKey.SIGN_IN_FORM_TOP_SITES)).isEqualTo(50_000);
    }

    @Test
    void theHumanCheckRow() {
        assertThat(SettingKey.HUMAN_CHECK).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::isSafety)
                .containsExactly(SettingGroup.SAFETY, SettingType.SWITCH, "Human check on links without an account",
                        "A Cloudflare Turnstile check on the homepage, /qr, /utm and /share.", null, true);
        assertThat(Arrays.asList(SettingKey.values()).subList(SettingKey.REVIEW_WARNING_PAGE.ordinal() + 1, SettingKey.ANONYMOUS_EXPIRY_DAYS.ordinal()))
                .containsExactly(SettingKey.HUMAN_CHECK);
        final var appProperties = new AppProperties();
        final var defaults = new SettingDefaults(appProperties, SettingsServiceFixtures.bothProviders());
        assertThat(defaults.defaultOf(SettingKey.HUMAN_CHECK)).isEqualTo(true);
        appProperties.getModeration().setHumanCheck(false);
        assertThat(defaults.defaultOf(SettingKey.HUMAN_CHECK)).isEqualTo(false);
    }

    @Test
    void theAnonymousLimitRows() {
        assertThat(SettingKey.ANONYMOUS_EXPIRY_DAYS).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel,
                        SettingKey::getDescription, SettingKey::getParent, SettingKey::isSafety, SettingKey::getMin, SettingKey::getMax, SettingKey::getUnit,
                        SettingKey::isNullable, SettingKey::getNoneLabel)
                .containsExactly(SettingGroup.ACCESS, SettingType.NUMBER, "Expiry for links without an account",
                        "The latest end a link made without an account can have.", SettingKey.ANONYMOUS_LINKS, false, 1, 3650, "days", true, "Never");
        assertThat(SettingKey.ANONYMOUS_VISIT_LIMIT).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel,
                        SettingKey::getDescription, SettingKey::getParent, SettingKey::isSafety, SettingKey::getMin, SettingKey::getMax, SettingKey::getUnit,
                        SettingKey::isNullable, SettingKey::getNoneLabel)
                .containsExactly(SettingGroup.ACCESS, SettingType.NUMBER, "Visit limit for links without an account",
                        "The highest visit limit a link made without an account can have. While it's set, link previews (Slack, WhatsApp, X) and other bots "
                                + "can't open these links.", SettingKey.ANONYMOUS_LINKS, false, 1, 1_000_000, "visits", true,
                        "Unlimited");
        assertThat(Arrays.asList(SettingKey.values()).subList(SettingKey.HUMAN_CHECK.ordinal() + 1, SettingKey.values().length))
                .containsExactly(SettingKey.ANONYMOUS_EXPIRY_DAYS, SettingKey.ANONYMOUS_VISIT_LIMIT, SettingKey.API_KEY_REQUESTS_PER_HOUR,
                        SettingKey.LINK_SCREENSHOTS, SettingKey.VIRUSTOTAL_LOOKUPS, SettingKey.SIGN_IN_FORM_ACCOUNT_LINKS,
                        SettingKey.SIGN_IN_FORM_NEW_ACCOUNT_DAYS, SettingKey.SIGN_IN_FORM_TOP_SITES, SettingKey.BRAND_SITES_TOP_SITES, SettingKey.MCP_MODERN);
        final var appProperties = new AppProperties();
        final var defaults = new SettingDefaults(appProperties, SettingsServiceFixtures.bothProviders());
        assertThat(defaults.defaultOf(SettingKey.ANONYMOUS_EXPIRY_DAYS)).isNull();
        assertThat(defaults.defaultOf(SettingKey.ANONYMOUS_VISIT_LIMIT)).isNull();
        appProperties.getModeration().setAnonymousExpiryDays(30);
        appProperties.getModeration().setAnonymousVisitLimit(500);
        assertThat(defaults.defaultOf(SettingKey.ANONYMOUS_EXPIRY_DAYS)).isEqualTo(30);
        assertThat(defaults.defaultOf(SettingKey.ANONYMOUS_VISIT_LIMIT)).isEqualTo(500);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 1_000_001})
    void theVisitLimitMaximumNamesItsRange(final int visits) {
        assertRefused(SettingKey.ANONYMOUS_VISIT_LIMIT, NODES.numberNode(visits), "Use a number from 1 to 1,000,000.");
    }

    @Test
    void theExpiryMaximumAcceptsNoneAndItsRange() {
        assertThat(SettingValues.parse(SettingKey.ANONYMOUS_EXPIRY_DAYS, NODES.nullNode())).isNull();
        assertThat(SettingValues.parse(SettingKey.ANONYMOUS_EXPIRY_DAYS, MissingNode.getInstance())).isNull();
        assertThat(SettingValues.parse(SettingKey.ANONYMOUS_EXPIRY_DAYS, null)).isNull();
        assertThat(SettingValues.parse(SettingKey.ANONYMOUS_EXPIRY_DAYS, NODES.numberNode(1))).isEqualTo(1);
        assertThat(SettingValues.parse(SettingKey.ANONYMOUS_EXPIRY_DAYS, NODES.numberNode(3650))).isEqualTo(3650);
        assertRefused(SettingKey.ANONYMOUS_EXPIRY_DAYS, NODES.numberNode(3651), "Use a number from 1 to 3,650.");
        assertThat(SettingValues.parse(SettingKey.ANONYMOUS_VISIT_LIMIT, NODES.nullNode())).isNull();
        assertThat(SettingValues.parse(SettingKey.ANONYMOUS_VISIT_LIMIT, NODES.numberNode(1_000_000))).isEqualTo(1_000_000);
        assertThat(SettingValues.fromStored(SettingKey.ANONYMOUS_EXPIRY_DAYS, null)).isNull();
    }

    @Test
    void noMaximumPrintsItsNoneLabel() {
        assertThat(SettingValues.format(SettingKey.ANONYMOUS_EXPIRY_DAYS, null)).isEqualTo("Never");
        assertThat(SettingValues.format(SettingKey.ANONYMOUS_VISIT_LIMIT, null)).isEqualTo("Unlimited");
        assertThat(SettingValues.format(SettingKey.ANONYMOUS_EXPIRY_DAYS, 30)).isEqualTo("30 days");
        assertThat(SettingValues.format(SettingKey.ANONYMOUS_VISIT_LIMIT, 25_000)).isEqualTo("25,000 visits");
    }

    @ParameterizedTest
    @CsvSource(value = {"NULL,NULL", "1x00000000000000000000AA,NULL", "NULL,1x0000000000000000000000000000000AA", "'  ',1x0000000000000000000000000000000AA",
            "1x00000000000000000000AA,''"}, nullValues = "NULL")
    void humanCheckIsUnavailableWithoutBothKeys(final String siteKey, final String secretKey) {
        final var appProperties = new AppProperties();
        appProperties.getTurnstile().setSiteKey(siteKey);
        appProperties.getTurnstile().setSecretKey(secretKey);
        final var defaults = new SettingDefaults(appProperties, SettingsServiceFixtures.bothProviders());

        assertThat(defaults.unavailableReason(SettingKey.HUMAN_CHECK)).contains("Turnstile keys aren't set, so no check runs. Set APP_TURNSTILE_SITE_KEY and APP_TURNSTILE_SECRET_KEY.");

        appProperties.getTurnstile().setSiteKey("1x00000000000000000000AA");
        appProperties.getTurnstile().setSecretKey("1x0000000000000000000000000000000AA");

        assertThat(defaults.unavailableReason(SettingKey.HUMAN_CHECK)).isEmpty();
    }

    @Test
    void gitHubIsUnavailableWithoutARegistration() {
        final var onlyGoogle = new OAuthProviders(new InMemoryClientRegistrationRepository(
                CommonOAuth2Provider.GOOGLE.getBuilder("google").clientId("test-google-client").clientSecret("test-google-secret").build()));
        final var defaults = new SettingDefaults(new AppProperties(), onlyGoogle);

        assertThat(defaults.unavailableReason(SettingKey.GITHUB_SIGN_IN)).contains("GitHub sign-in isn't configured.");
        assertThat(defaults.unavailableReason(SettingKey.GOOGLE_SIGN_IN)).isEmpty();
    }

    @Test
    void googleIsUnavailableWithoutARegistration() {
        final var defaults = new SettingDefaults(new AppProperties(), new OAuthProviders(registrationId -> null));

        assertThat(defaults.unavailableReason(SettingKey.GOOGLE_SIGN_IN)).contains("Google sign-in isn't configured.");
        assertThat(defaults.unavailableReason(SettingKey.GITHUB_SIGN_IN)).contains("GitHub sign-in isn't configured.");
        assertThat(defaults.unavailableReason(SettingKey.NEW_SIGNUPS)).isEmpty();
    }

    @Test
    void failClosedSafeBrowsingIsNotASafetySwitch() {
        assertThat(SettingKey.SAFE_BROWSING_FAIL_CLOSED.isSafety()).isFalse();
        assertThat(SettingKey.SAFE_BROWSING_FAIL_CLOSED.getParent()).isEqualTo(SettingKey.SAFE_BROWSING_CHECK);
    }

    @Test
    void groupsAreLabelledInOrderAndLabelsAreUnique() {
        final var keys = Arrays.asList(SettingKey.values());
        assertThat(keys).extracting(SettingKey::getLabel).doesNotHaveDuplicates();
        assertThat(Arrays.stream(SettingGroup.values()).map(SettingGroup::getLabel))
                .containsExactly("Access", "Links", "Safety", "Alerts", "Digest", "Emails", "Abuse reports", "App directories");
    }

    @Test
    void theAbuseReportRows() {
        assertThat(SettingKey.ABUSE_REPORTER_NAME).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::getMinLength, SettingKey::getMaxLength)
                .containsExactly(SettingGroup.ABUSE_REPORTS, SettingType.TEXT, "Abuse reports: your name", "Signs the report emails.", null, 1, 100);
        assertThat(SettingKey.ABUSE_REPORTER_ADDRESS).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getMinItems, SettingKey::getMaxItems)
                .containsExactly(SettingGroup.ABUSE_REPORTS, SettingType.ADDRESSES, "Abuse reports: your address", "Under your name in the report emails.", 1, 1);
        assertThat(SettingKey.ABUSE_CC).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getMinItems, SettingKey::getMaxItems)
                .containsExactly(SettingGroup.ABUSE_REPORTS, SettingType.ADDRESSES, "Abuse reports: Cc", "Copied on every report email.", 0, 5);
        assertThat(SettingKey.ABUSE_RECHECK_DAYS).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getMin, SettingKey::getMax, SettingKey::getUnit)
                .containsExactly(SettingGroup.ABUSE_REPORTS, SettingType.NUMBER, "Abuse reports: recheck for",
                        "Reported domains are looked up every day for this many days.", 1, 90, "days");
        final var defaults = new SettingDefaults(new AppProperties(), SettingsServiceFixtures.bothProviders());
        assertThat(defaults.defaultOf(SettingKey.ABUSE_REPORTER_NAME)).isEqualTo(new String(new int[] {'K', 'a', 'r', 'l', 'o', ' ', 'H', 'r', 'v', 'a', 0x10D, 'i', 0x107}, 0, 13));
        assertThat(defaults.defaultOf(SettingKey.ABUSE_REPORTER_ADDRESS)).isEqualTo(List.of("abuse@hrva.cc"));
        assertThat(defaults.defaultOf(SettingKey.ABUSE_CC)).isEqualTo(List.of("reportphishing@apwg.org"));
        assertThat(defaults.defaultOf(SettingKey.ABUSE_RECHECK_DAYS)).isEqualTo(30);
    }

    @Test
    void anEmptyValueIsAccepted() {
        assertThat(SettingValues.parse(SettingKey.OPENAI_APPS_CHALLENGE, NODES.stringNode(""))).isEqualTo("");
        assertThat(SettingValues.parse(SettingKey.OPENAI_APPS_CHALLENGE, NODES.stringNode("  token  "))).isEqualTo("token");
        assertThat(SettingValues.fromStored(SettingKey.OPENAI_APPS_CHALLENGE, "\"\"")).isEqualTo("");
        assertRefused(SettingKey.OPENAI_APPS_CHALLENGE, NODES.stringNode("x".repeat(201)), "Use 0 to 200 characters.");
        assertRefused(SettingKey.OPENAI_APPS_CHALLENGE, NODES.nullNode(), "Use 0 to 200 characters.");
    }

    @Test
    void theOpenAiChallengeRow() {
        assertThat(SettingKey.OPENAI_APPS_CHALLENGE).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::getMinLength, SettingKey::getMaxLength)
                .containsExactly(SettingGroup.APP_DIRECTORIES, SettingType.TEXT, "OpenAI apps challenge token",
                        "Shown as plain text at hrva.cc/.well-known/openai-apps-challenge while OpenAI checks the domain. Empty answers 404.", null, 0, 200);
        assertThat(SettingGroup.APP_DIRECTORIES.getLabel()).isEqualTo("App directories");
        assertThat(new SettingDefaults(new AppProperties(), SettingsServiceFixtures.bothProviders()).defaultOf(SettingKey.OPENAI_APPS_CHALLENGE)).isEqualTo("");
    }

    @Test
    void theMcpModernRow() {
        assertThat(SettingKey.MCP_MODERN).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::isSafety)
                .containsExactly(SettingGroup.ACCESS, SettingType.SWITCH, "AI apps on MCP 2026-07-28", "Off: AI apps use MCP 2025-11-25 only, as before "
                        + "v2.37. Turn it off only if an AI app can't call hrva.cc tools.", null, false);
        assertThat(SettingKey.values()[SettingKey.values().length - 1]).isEqualTo(SettingKey.MCP_MODERN);
        assertThat(new SettingDefaults(new AppProperties(), SettingsServiceFixtures.bothProviders()).defaultOf(SettingKey.MCP_MODERN)).isEqualTo(true);
    }

    @Test
    void theDnsFilterRows() {
        assertThat(Arrays.asList(SettingKey.values()).subList(SettingKey.NIGHTLY_DESTINATION_CHECK.ordinal() + 1, SettingKey.SAME_SHAPE_ALERT.ordinal()))
                .containsExactly(SettingKey.DNS_FILTER_CHECK, SettingKey.DNS_FILTERS_TO_BLOCK, SettingKey.DNS_FILTER_QUAD9, SettingKey.DNS_FILTER_CLOUDFLARE,
                        SettingKey.DNS_FILTER_CLEANBROWSING, SettingKey.DNS_FILTER_CONTROL_D);
        assertThat(SettingKey.DNS_FILTER_CHECK).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getLabel, SettingKey::getDescription,
                        SettingKey::getParent, SettingKey::isSafety)
                .containsExactly(SettingGroup.SAFETY, SettingType.SWITCH, "Security DNS filter check",
                        "Checks link destinations against public security DNS filters. Never on a click.", null, true);
        assertThat(SettingKey.DNS_FILTERS_TO_BLOCK).extracting(SettingKey::getGroup, SettingKey::getType, SettingKey::getParent, SettingKey::isSafety,
                        SettingKey::getMin, SettingKey::getMax, SettingKey::getUnit)
                .containsExactly(SettingGroup.SAFETY, SettingType.NUMBER, SettingKey.DNS_FILTER_CHECK, false, 2, 4, "filters");
        for (final var provider : DnsFilterProvider.values()) {
            assertThat(provider.settingKey()).extracting(SettingKey::getType, SettingKey::getParent, SettingKey::isSafety)
                    .containsExactly(SettingType.SWITCH, SettingKey.DNS_FILTER_CHECK, false);
        }
        final var defaults = new SettingDefaults(new AppProperties(), SettingsServiceFixtures.bothProviders());
        assertThat(defaults.defaultOf(SettingKey.DNS_FILTER_CHECK)).isEqualTo(true);
        assertThat(defaults.defaultOf(SettingKey.DNS_FILTERS_TO_BLOCK)).isEqualTo(2);
        assertThat(Arrays.stream(DnsFilterProvider.values()).map(provider -> defaults.defaultOf(provider.settingKey()))).containsOnly(true);
        assertThat(SettingValues.parse(SettingKey.DNS_FILTERS_TO_BLOCK, NODES.numberNode(4))).isEqualTo(4);
        assertRefused(SettingKey.DNS_FILTERS_TO_BLOCK, NODES.numberNode(1), "Use a number from 2 to 4.");
        assertRefused(SettingKey.DNS_FILTERS_TO_BLOCK, NODES.numberNode(5), "Use a number from 2 to 4.");
    }

    @Test
    void aTextIsStrippedAndHoldsOneTo100Characters() {
        assertThat(SettingValues.parse(SettingKey.ABUSE_REPORTER_NAME, NODES.stringNode("  Karlo  "))).isEqualTo("Karlo");
        assertThat(SettingValues.parse(SettingKey.ABUSE_REPORTER_NAME, NODES.stringNode("x".repeat(100)))).isEqualTo("x".repeat(100));
        assertThat(SettingValues.parse(SettingKey.ABUSE_REPORTER_NAME, NODES.stringNode(Character.toString(0x1F600).repeat(100))))
                .isEqualTo(Character.toString(0x1F600).repeat(100));
        for (final var refused : List.<JsonNode>of(NODES.stringNode(""), NODES.stringNode("   "), NODES.stringNode("x".repeat(101)), NODES.numberNode(5),
                NODES.nullNode(), MissingNode.getInstance(), NODES.arrayNode().add("Karlo"))) {
            assertRefused(SettingKey.ABUSE_REPORTER_NAME, refused, "Use 1 to 100 characters.");
        }
    }

    @Test
    void theReporterAddressIsExactlyOneEmailAddress() {
        assertThat(SettingValues.parse(SettingKey.ABUSE_REPORTER_ADDRESS, addresses(" abuse@hrva.cc "))).isEqualTo(List.of("abuse@hrva.cc"));
        for (final var refused : List.<JsonNode>of(addresses(), addresses("a@hrva.cc", "b@hrva.cc"), addresses("not-an-address"), NODES.stringNode("abuse@hrva.cc"),
                NODES.nullNode(), MissingNode.getInstance(), NODES.arrayNode().add(5))) {
            assertRefused(SettingKey.ABUSE_REPORTER_ADDRESS, refused, "Enter one email address.");
        }
    }

    @Test
    void theCcTakesUpToFiveEmailAddressesAndNamesTheFirstBadOne() {
        assertThat(SettingValues.parse(SettingKey.ABUSE_CC, addresses())).isEqualTo(List.of());
        assertThat(SettingValues.parse(SettingKey.ABUSE_CC, addresses("a@apwg.org", "b@cert.pt", "c@incibe-cert.es", "d@x.hr", "e@y.hr")))
                .isEqualTo(List.of("a@apwg.org", "b@cert.pt", "c@incibe-cert.es", "d@x.hr", "e@y.hr"));
        assertRefused(SettingKey.ABUSE_CC, addresses("a@x.hr", "b@x.hr", "c@x.hr", "d@x.hr", "e@x.hr", "f@x.hr"), "Enter up to 5 email addresses.");
        assertRefused(SettingKey.ABUSE_CC, NODES.stringNode("a@x.hr"), "Enter up to 5 email addresses.");
        assertRefused(SettingKey.ABUSE_CC, NODES.nullNode(), "Enter up to 5 email addresses.");
        assertRefused(SettingKey.ABUSE_CC, addresses("a@x.hr", "abuse at x.hr", "nope"), "abuse at x.hr isn't an email address.");
        for (final var bad : List.of("a@x", "@x.hr", "a@", "a b@x.hr", "a@x..hr", "a,b@x.hr", "<a@x.hr>", "a@-x.hr")) {
            assertRefused(SettingKey.ABUSE_CC, addresses(bad), bad + " isn't an email address.");
        }
    }

    @Test
    void blankAddressEntriesAreLeftOut() {
        assertThat(SettingValues.parse(SettingKey.ABUSE_CC, addresses("", "  "))).isEqualTo(List.of());
        assertThat(SettingValues.parse(SettingKey.ABUSE_CC, addresses("a@x.hr", " ", "b@x.hr"))).isEqualTo(List.of("a@x.hr", "b@x.hr"));
        assertThat(SettingValues.parse(SettingKey.ABUSE_REPORTER_ADDRESS, addresses(" ", "abuse@hrva.cc"))).isEqualTo(List.of("abuse@hrva.cc"));
        assertRefused(SettingKey.ABUSE_REPORTER_ADDRESS, addresses(""), "Enter one email address.");
        assertRefused(SettingKey.ABUSE_CC, addresses("a@x.hr", "", "b@x.hr", "c@x.hr", "d@x.hr", "e@x.hr", "f@x.hr"), "Enter up to 5 email addresses.");
    }

    @Test
    void aLongBadEntryIsShortenedInTheText() {
        final var bad = "x".repeat(100);

        assertRefused(SettingKey.ABUSE_CC, addresses(bad), "x".repeat(63) + Character.toString(0x2026) + " isn't an email address.");
        assertRefused(SettingKey.ABUSE_CC, addresses("y".repeat(64)), "y".repeat(64) + " isn't an email address.");
    }

    @Test
    void anAddressGivenTwiceIsRefused() {
        assertRefused(SettingKey.ABUSE_CC, addresses("cert@cert.pt", "a@x.hr", "CERT@cert.pt"), "Enter each email address only once.");
    }

    @Test
    void addressesRoundTripAndPrintJoined() {
        assertThat(SettingValues.stored(List.of("a@x.hr", "b@x.hr"))).isEqualTo("[\"a@x.hr\",\"b@x.hr\"]");
        assertThat(SettingValues.fromStored(SettingKey.ABUSE_CC, "[\"a@x.hr\",\"b@x.hr\"]")).isEqualTo(List.of("a@x.hr", "b@x.hr"));
        assertThat(SettingValues.fromStored(SettingKey.ABUSE_REPORTER_NAME, "\"Karlo\"")).isEqualTo("Karlo");
        assertThat(SettingValues.format(SettingKey.ABUSE_CC, List.of("a@x.hr", "b@x.hr"))).isEqualTo("a@x.hr, b@x.hr");
        assertThat(SettingValues.format(SettingKey.ABUSE_CC, List.of())).isEqualTo("");
        assertThatThrownBy(() -> SettingValues.fromStored(SettingKey.ABUSE_REPORTER_ADDRESS, "[]")).isInstanceOf(IllegalArgumentException.class);
    }

    private static JsonNode addresses(final String... values) {
        final var array = NODES.arrayNode();
        for (final var value : values) {
            array.add(value);
        }
        return array;
    }

    private static void assertRefused(final SettingKey key, final JsonNode value, final String text) {
        assertThatThrownBy(() -> SettingValues.parse(key, value))
                .isInstanceOfSatisfying(FieldValidationException.class, refusal -> assertThat(refusal.getFieldErrors()).isEqualTo(Map.of("value", text)));
    }

}
