package cc.hrva.urlshortener.service.settings;

import lombok.Getter;

@Getter
public enum SettingKey {

    ANONYMOUS_LINKS(SettingGroup.ACCESS, "Links without an account",
            "Visitors can make short links without signing in.", null, false),
    NEW_SIGNUPS(SettingGroup.ACCESS, "New sign-ups",
            "New accounts can be created, with email or a sign-in provider.", null, false),
    ANONYMOUS_LINKS_PER_HOUR(SettingGroup.ACCESS, "Links without an account per network per hour",
            "Counted over a fixed hour.", ANONYMOUS_LINKS, 1, 100, "links"),
    CUSTOM_ALIASES(SettingGroup.LINKS, "Custom aliases",
            "Signed-in users choose their own short link on the web, the API and MCP. Links on a custom domain keep their aliases.", null, false),
    DESTINATION_CHANGES(SettingGroup.LINKS, "Destination changes",
            "Owners change where their links point, on the web and the API. Admins always can.", null, false),
    SAFE_BROWSING_CHECK(SettingGroup.SAFETY, "Google Safe Browsing check on new links",
            "New links, links turned back on and changed destinations are checked with Google Safe Browsing.", null, true),
    SAFE_BROWSING_FAIL_CLOSED(SettingGroup.SAFETY, "Refuse links when Google Safe Browsing is down",
            "Off lets links through while Google Safe Browsing can't be reached.", SAFE_BROWSING_CHECK, false),
    BLOCKLIST_CHECK(SettingGroup.SAFETY, "Blocklist check on new links and clicks",
            "The enabled blocklists and Spamhaus, on new links, clicks, the nightly recheck, redirect hops, Allow-rule restores, custom-domain "
                    + "applications and the nightly custom-domain check. Domain rules always apply.", null, true),
    SUSPICIOUS_LINK_CHECK(SettingGroup.SAFETY, "Suspicious-link check",
            "Lookalike brands, login lures and young domains, on new links, the nightly recheck, redirect hops, Allow-rule restores, "
                    + "custom-domain applications and the nightly custom-domain check. Risky endings and other shorteners only add to a reason "
                    + "found another way.", null, true),
    NIGHTLY_SAFE_BROWSING(SettingGroup.SAFETY, "Nightly Safe Browsing recheck",
            "The Safe Browsing part of the 04:30 recheck. The same run's Safe Browsing lookups on redirect hops still happen, and the other rechecks "
                    + "follow their own switches.", null, true),
    NIGHTLY_DESTINATION_CHECK(SettingGroup.SAFETY, "Nightly destination check",
            "The 02:00 check that finds dead destinations.", null, true),
    DNS_FILTER_CHECK(SettingGroup.SAFETY, "Security DNS filter check",
            "Checks link destinations against public security DNS filters. Never on a click.", null, true),
    DNS_FILTERS_TO_BLOCK(SettingGroup.SAFETY, "Security DNS filters: filters that must agree",
            "A link is blocked when this many filters block its destination. One filter alone sends it to review.", DNS_FILTER_CHECK, 2, 4, "filters"),
    DNS_FILTER_QUAD9(SettingGroup.SAFETY, "Security DNS filters: Quad9",
            "Asks Quad9's security filter.", DNS_FILTER_CHECK, false),
    DNS_FILTER_CLOUDFLARE(SettingGroup.SAFETY, "Security DNS filters: Cloudflare",
            "Asks Cloudflare's security filter.", DNS_FILTER_CHECK, false),
    DNS_FILTER_CLEANBROWSING(SettingGroup.SAFETY, "Security DNS filters: CleanBrowsing",
            "Asks CleanBrowsing's security filter.", DNS_FILTER_CHECK, false),
    DNS_FILTER_CONTROL_D(SettingGroup.SAFETY, "Security DNS filters: Control D",
            "Asks Control D's malware filter.", DNS_FILTER_CHECK, false),
    SAME_SHAPE_ALERT(SettingGroup.ALERTS, "Same-shape alert",
            "A Discord alert and a Campaigns row when links without an account share one URL shape across several domains, or go to one domain under "
                    + "30 days old. Off also stops holds.",
            null, true),
    CAMPAIGN_LINKS(SettingGroup.ALERTS, "Same-shape alert: links",
            "Links without an account that share one URL shape, or go to one domain under 30 days old.", SAME_SHAPE_ALERT, 2, 50, "links"),
    CAMPAIGN_DOMAINS(SettingGroup.ALERTS, "Same-shape alert: domains",
            "How many different domains links with one URL shape must use.", SAME_SHAPE_ALERT, 2, 50, "domains"),
    CAMPAIGN_WINDOW_HOURS(SettingGroup.ALERTS, "Same-shape alert: window",
            "Links are counted over this many hours.", SAME_SHAPE_ALERT, 1, 168, "hours"),
    CAMPAIGN_HOLD(SettingGroup.ALERTS, "Hold links with a campaign URL shape",
            "Holds the links of a same-shape alert, and new links to a domain under 30 days old after an admin blocks a link there. Off still sends "
                    + "the alert and lists the campaign.", SAME_SHAPE_ALERT, true),
    CAMPAIGN_HOLD_DAYS(SettingGroup.ALERTS, "Campaign hold: days",
            "New matching links are held for this many days after the last match.", CAMPAIGN_HOLD, 1, 90, "days"),
    TRAFFIC_ALERTS(SettingGroup.ALERTS, "Traffic alerts",
            "Discord alerts about busy links without an account.", null, false),
    TRAFFIC_LINK_CLICKS(SettingGroup.ALERTS, "Traffic alerts: clicks per link per day",
            "One link without an account reaching this many clicks in a day.", TRAFFIC_ALERTS, 5, 100_000, "clicks"),
    TRAFFIC_SHARE_PERCENT(SettingGroup.ALERTS, "Traffic alerts: share of the day's clicks",
            "Links without an account taking more than this share of the day's clicks.", TRAFFIC_ALERTS, 10, 99, "%"),
    TRAFFIC_MIN_ANONYMOUS_CLICKS(SettingGroup.ALERTS, "Traffic alerts: minimum clicks",
            "The share alert needs at least this many clicks on links without an account.", TRAFFIC_ALERTS, 10, 100_000, "clicks"),
    BURST_LINKS(SettingGroup.ALERTS, "Phishing wave alert: links",
            "New links to one domain, from at least 2 accounts or networks, within the window set in configuration.", null, 2, 50, "links"),
    WEEKLY_DIGEST(SettingGroup.DIGEST, "Weekly digest",
            "Monday's summary in Discord.", null, false),
    WEEKLY_DIGEST_EMAIL(SettingGroup.DIGEST, "Weekly digest by email",
            "Monday's summary by email to the admin.", null, false),
    SEND_EMAILS(SettingGroup.EMAILS, "Send emails",
            "Every email except account emails (verification, password reset, passkey added, account turned off).", null, false),
    EMAIL_LINK_BLOCKED(SettingGroup.EMAILS, "Link blocked",
            "Tells owners their link was blocked.", SEND_EMAILS, false),
    EMAIL_MALWARE_FOUND(SettingGroup.EMAILS, "Malware found",
            "Tells owners Google Safe Browsing flagged a destination.", SEND_EMAILS, false),
    EMAIL_DEAD_LINKS(SettingGroup.EMAILS, "Dead destinations",
            "Owners who opted in hear when a destination stops working.", SEND_EMAILS, false),
    EMAIL_LINK_EXPIRING(SettingGroup.EMAILS, "Link expiring",
            "Owners who opted in hear before a link expires.", SEND_EMAILS, false),
    EMAIL_WEEKLY_SUMMARY(SettingGroup.EMAILS, "Weekly link summary",
            "Owners who opted in get their week's clicks.", SEND_EMAILS, false),
    EMAIL_ADMIN_DAILY(SettingGroup.EMAILS, "Admin daily email",
            "The 09:00 email about reviews and automatic blocks.", SEND_EMAILS, false),
    EMAIL_NEW_USER_NOTICE(SettingGroup.EMAILS, "New user notice",
            "Emails the admin when someone signs up.", SEND_EMAILS, false),
    EMAIL_CUSTOM_DOMAIN(SettingGroup.EMAILS, "Custom domain updates",
            "Tells owners when their domain is approved, rejected, turned off or removed.", SEND_EMAILS, false),
    ABUSE_REPORTER_NAME(SettingGroup.ABUSE_REPORTS, SettingType.TEXT, "Abuse reports: your name",
            "Signs the report emails.", 1, 100),
    ABUSE_REPORTER_ADDRESS(SettingGroup.ABUSE_REPORTS, SettingType.ADDRESSES, "Abuse reports: your address",
            "Under your name in the report emails.", 1, 1),
    ABUSE_CC(SettingGroup.ABUSE_REPORTS, SettingType.ADDRESSES, "Abuse reports: Cc",
            "Copied on every report email.", 0, 5),
    ABUSE_RECHECK_DAYS(SettingGroup.ABUSE_REPORTS, "Abuse reports: recheck for",
            "Reported domains are looked up every day for this many days.", null, 1, 90, "days"),
    OPENAI_APPS_CHALLENGE(SettingGroup.APP_DIRECTORIES, SettingType.TEXT, "OpenAI apps challenge token",
            "Shown as plain text at hrva.cc/.well-known/openai-apps-challenge while OpenAI checks the domain. Empty answers 404.", 0, 200),
    GOOGLE_SIGN_IN(SettingGroup.ACCESS, "Sign in with Google",
            "The Google button on the sign-in and register pages. Off refuses every Google sign-in; accounts without a password or passkey "
                    + "need Forgot password meanwhile.", null, false),
    GITHUB_SIGN_IN(SettingGroup.ACCESS, "Sign in with GitHub",
            "The GitHub button on the sign-in and register pages. Off refuses every GitHub sign-in; accounts without a password or passkey "
                    + "need Forgot password meanwhile.", null, false),
    RANDOM_DOMAIN_REVIEW(SettingGroup.SAFETY, "Review random-looking domains",
            "Links without an account to machine-made-looking new domains go to the review queue. They stay live.", null, true),
    RANDOM_DOMAIN_MAX_AGE_DAYS(SettingGroup.SAFETY, "Random-looking domains: maximum age",
            "Only domains younger than this, or of unknown age, count. Also used for the warning page.", RANDOM_DOMAIN_REVIEW, 30, 3650, "days"),
    WARNING_PAGE(SettingGroup.SAFETY, "Warning page before risky links without an account",
            "Shows the destination first for young or random-looking domains, and for high-risk endings whose domain age lookup failed.", null, true),
    WARNING_PAGE_MAX_AGE_DAYS(SettingGroup.SAFETY, "Warning page: maximum domain age",
            "Domains with a known registration date younger than this get the page. Random-looking domains use the random-looking age.",
            WARNING_PAGE, 30, 3650, "days"),
    REVIEW_WARNING_PAGE(SettingGroup.SAFETY, "Warning page while a link without an account waits for review",
            "Links without an account show the warning page while their review is open. It goes away when the review is closed.", WARNING_PAGE, true),
    HUMAN_CHECK(SettingGroup.SAFETY, "Human check on links without an account",
            "A Cloudflare Turnstile check on the homepage, /qr, /utm and /share.", null, true),
    ANONYMOUS_EXPIRY_DAYS(SettingGroup.ACCESS, "Expiry for links without an account",
            "The latest end a link made without an account can have.", ANONYMOUS_LINKS, 1, 3650, "Never", "days"),
    ANONYMOUS_VISIT_LIMIT(SettingGroup.ACCESS, "Visit limit for links without an account",
            "The highest visit limit a link made without an account can have. While it's set, link previews (Slack, WhatsApp, X) and other bots "
                    + "can't open these links.", ANONYMOUS_LINKS, 1, 1_000_000, "Unlimited", "visits"),
    API_KEY_REQUESTS_PER_HOUR(SettingGroup.ACCESS, "API requests per key per hour",
            "How many requests one API key can make in an hour. A key over the limit gets a 429 with the time to wait.", null, 10, 100_000, "requests"),
    LINK_SCREENSHOTS(SettingGroup.SAFETY, "Screenshots of links in review",
            "Cloudflare opens each link that enters the review queue and takes one phone-sized screenshot. The nightly cleanup deletes "
                    + "a screenshot once it's 7 days old. Needs CLOUDFLARE_ACCOUNT_ID and CLOUDFLARE_BROWSER_API_TOKEN on the server.", null, true),
    VIRUSTOTAL_LOOKUPS(SettingGroup.SAFETY, "VirusTotal lookups for links in review",
            "Looks up VirusTotal's existing report for each link that enters the review queue. Never sends a link to VirusTotal on its own. "
                    + "Needs VIRUSTOTAL_API_KEY on the server.", null, true),
    SIGN_IN_FORM_ACCOUNT_LINKS(SettingGroup.SAFETY, "Sign-in form check on links from accounts",
            "Links from accounts are opened and checked for a sign-in form when they're made, repointed or turned back on. A new account's "
                    + "link is held for review; an older account's link stays live and gets a review notice. Forms on real sign-in pages and "
                    + "admins' links don't count.", null, true),
    SIGN_IN_FORM_NEW_ACCOUNT_DAYS(SettingGroup.SAFETY, "Sign-in form check: new account age",
            "Accounts younger than this count as new, and so do possible scammers. 0 counts only possible scammers.", SIGN_IN_FORM_ACCOUNT_LINKS, 0,
            365, "days"),
    SIGN_IN_FORM_TOP_SITES(SettingGroup.SAFETY, "Real sign-in pages: top sites",
            "How many of the most-visited hosts in Tranco's list with subdomains count as real sign-in pages. The next refresh of the "
                    + "Tranco source downloads that many.", null, 1000, 100_000, "sites"),
    BRAND_SITES_TOP_SITES(SettingGroup.SAFETY, "Brands' own sites: top sites",
            "How many of the most-visited hosts in Tranco's list with subdomains are searched for brands' own sites, such as njuskalo.hr or "
                    + "amazon.de. The next refresh of the Tranco brand sites source downloads that many. A smaller number makes more of brands' own sites read as imitations.", null, 1000, 1_000_000, "sites"),
    MCP_MODERN(SettingGroup.ACCESS, "AI apps on MCP 2026-07-28",
            "Off: AI apps use MCP 2025-11-25 only, as before v2.37. Turn it off only if an AI app can't call hrva.cc tools.", null, false);

    private final SettingGroup group;
    private final SettingType type;
    private final String label;
    private final String description;
    private final SettingKey parent;
    private final boolean safety;
    private final Integer min;
    private final Integer max;
    private final boolean nullable;
    private final String noneLabel;
    private final String unit;
    private final Integer minItems;
    private final Integer maxItems;
    private final Integer minLength;
    private final Integer maxLength;

    SettingKey(final SettingGroup group, final String label, final String description, final SettingKey parent, final boolean safety) {
        this(group, SettingType.SWITCH, label, description, parent, safety, null, null, false, null, null, null, null, null, null);
    }

    SettingKey(final SettingGroup group, final String label, final String description, final SettingKey parent, final int min, final int max,
            final String unit) {
        this(group, SettingType.NUMBER, label, description, parent, false, min, max, false, null, unit, null, null, null, null);
    }

    SettingKey(final SettingGroup group, final SettingType type, final String label, final String description, final int minimum, final int maximum) {
        this(group, type, label, description, null, false, null, null, false, null, null,
                type == SettingType.ADDRESSES ? minimum : null, type == SettingType.ADDRESSES ? maximum : null,
                type == SettingType.TEXT ? minimum : null, type == SettingType.TEXT ? maximum : null);
    }

    SettingKey(final SettingGroup group, final String label, final String description, final SettingKey parent, final int min, final int max,
            final String noneLabel, final String unit) {
        this(group, SettingType.NUMBER, label, description, parent, false, min, max, true, noneLabel, unit, null, null, null, null);
    }

    SettingKey(final SettingGroup group, final SettingType type, final String label, final String description, final SettingKey parent,
            final boolean safety, final Integer min, final Integer max, final boolean nullable, final String noneLabel, final String unit,
            final Integer minItems, final Integer maxItems, final Integer minLength, final Integer maxLength) {
        this.group = group;
        this.type = type;
        this.label = label;
        this.description = description;
        this.parent = parent;
        this.safety = safety;
        this.min = min;
        this.max = max;
        this.nullable = nullable;
        this.noneLabel = noneLabel;
        this.unit = unit;
        this.minItems = minItems;
        this.maxItems = maxItems;
        this.minLength = minLength;
        this.maxLength = maxLength;
    }

}
