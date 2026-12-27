# Changelog

All notable changes to hrva.cc — the URL shortener.

---

## [v2.42] — 2026-12-28

Links to a new phishing domain are held sooner, a failed domain age lookup no longer lets a link through unchecked, and the Phishing.Database blocklist loads again.

### 🔧 Admin
- Links made without an account to one domain under 30 days old now count as a campaign, whatever their paths, once there are as many as Same-shape alert: links in Settings (3 unless changed). They are held, listed on the Campaigns page and announced once in Discord.
- After an admin blocks a link made without an account to a domain under 30 days old, the next links to that domain made without an account are held. Allow this shape on the Campaigns page stops it.
- When the age of a domain with a high-risk ending can't be looked up, a link made without an account to it shows the warning page and goes to the review queue. The lookup is tried again every 5 minutes, up to 3 times. If the domain turns out to be old and nothing else was found, the review closes and the warning page goes away.
- Allowing a campaign no longer restores links that another campaign still holds.
- The Phishing.Database blocklist downloads from its new address, https://phish.co.za, after its old one on GitHub stopped working on December 22.

---

## [v2.41] — 2026-11-24

Countries now show on a world map.

### 🔑 Improvements
- The Countries panel in your link analytics and on the dashboard shows a world map of where clicks come from, with every country, not only the top 10. Point at or tap a country to see its clicks.

### 🔧 Admin
- The Traffic tab's Countries panel has the same map.
- The Users list shows each account's links and visits instead of its API key slots, and can sort by them. Slots stay in Edit.

---

## [v2.40] — 2026-11-24

Admins can look up one account from the admin MCP connector.

### 🔧 Admin
- Two new tools on the admin MCP connector: account_overview shows an account's standing, links, custom domains, bio page and recent reviews, and account_links lists its links with filters, search and sorting. Both only read; emails stay masked.

---

## [v2.39.2] — 2026-11-24

Failed blocklist downloads are tried again sooner, and the own-host DNS filter alert no longer repeats every night.

### 🔧 Admin
- A blocklist that fails to download is tried again about every 2 hours for up to a day instead of waiting its whole refresh interval, and each download may take up to 3 minutes instead of 1.
- The Discord alert that DNS filters block one of hrva.cc's own hosts, custom domains included, comes when a filter starts blocking it and then about once a week while it stays blocked, instead of every night.

---

## [v2.39.1] — 2026-11-20

The privacy policy names Cloudflare Web Analytics.

### 🔒 Privacy
- The privacy policy now names Cloudflare Web Analytics, which counts visits to the few pages served at hrva.cc itself rather than by the app, such as the API reference, and says what its script sends. The app still loads no analytics scripts.

---

## [v2.39] — 2026-11-20

Links are also checked against security DNS filters.

### 🔑 Improvements
- Links are also checked against public security DNS filters, and blocked when several of them agree.

### 🔧 Admin
- New settings under Safety: the security DNS filter check, how many filters must agree and each filter on or off. The URL check and the MCP check_url tool show each filter's answer.

---

## [v2.38] — 2026-11-20

Admin alerts for new accounts move to Discord.

### 🔧 Admin
- The Discord alert for a new account now says enough to replace the New user email. You can turn off the New user notice, Admin daily email and Weekly digest by email in Site settings and keep these in Discord.

---

## [v2.37] — 2026-11-17

AI apps can connect with the newest MCP version.

### 🔑 Improvements
- AI apps can connect to hrva.cc with the newest MCP version, 2026-07-28. Apps that use the older version keep working as before.

### 🔧 Admin
- A new setting, AI apps on MCP 2026-07-28, in the Access group. Turn it off and AI apps use the older version only, as before this release. Turn it off only if an AI app can't call hrva.cc tools.

---

## [v2.36] — 2026-11-17

You stay signed in for 7 days.

### 🔑 Improvements
- You stay signed in for 7 days instead of 10 hours, and opening or returning to hrva.cc counts as using it. A sign-in still ends 30 days after you signed in, or when you choose Sign out everywhere in Settings.

---

## [v2.35.2] — 2026-11-17

The nightly scan stays within Google Safe Browsing's limits.

### 🔧 Admin
- The nightly scan no longer fails partway through when it reaches Google Safe Browsing's limit of 180 requests a minute. It now checks 20 links per request and spaces its requests half a second apart.
- Each night, the redirect checks follow up to 300 links due for their weekly check and up to 200 links that go through another shortener (was 500 and 500), so a night's checks stay well inside Google's limit of 1,000 requests a day.

---

## [v2.35.1] — 2026-11-11

Google Safe Browsing checks work again.

### 🐛 Fixes
- Google Safe Browsing checks work again. Since May, hrva.cc couldn't read Google's answers, so new links and the nightly scan went ahead without that check. The blocklists and the other link checks still ran. The first night after this update, every active link is checked against Safe Browsing again.

### 🔧 Admin
- When Google Safe Browsing can't be reached, the nightly scan now shows as failed on the Health page, and links are marked as checked only when Safe Browsing really answered for them.

---

## [v2.35] — 2026-11-10

Your links and analytics update every 10 seconds while you watch.

### 📊 Analytics
- URLs and Analytics now update by themselves every 10 seconds while the page is open, so a new click shows up without a reload, and a visit or click count that went up is highlighted for a moment. In a tab you aren't looking at, the updates pause and catch up when you come back.
- The Visits column in URLs counts daily unique visitors, so a second click from the same person on the same day doesn't change it. Clicks in Analytics counts every click except bots, which Bot clicks counts apart.
- If an update fails, the numbers stay on screen with a note that they may be out of date and a Retry button, instead of the page switching to an error.

### 🔧 Admin
- All URLs and the Stats tabs update every 10 seconds too. Where visits come from and Landing pages don't: Cloudflare's counts are read once an hour.

---

## [v2.34] — 2026-11-09

A page for short links on your own domain, a check for whether a custom name is free, and refusals that name the support address.

### 🌐 Site
- A new page, /custom-domain-url-shortener, explains short links on your own domain: you apply in Settings, an admin approves, you add one CNAME record, and the links are yours to name.
- A new page, /custom-short-links, checks whether a custom name is free. Type a name, or paste a short link like hrva.cc/karlo, and it says whether the name is free, taken, reserved or not allowed. Signed in, you go on to the dashboard with the name already filled in. Otherwise you go on to create an account. The check needs no account and is limited to 120 checks an hour.
- A new custom name now counts as taken whatever its capital letters. If karlo-github exists, Karlo-GitHub is refused. Links made earlier keep their names as they are.
- New custom names on hrva.cc can't contain a brand's name, such as paypal or booking, and the refusal says which one: "This name contains the brand name paypal, so it can't be used on hrva.cc. Try another." This applies to hrva.cc only. Short links on your own domain are not checked for brand names. If a domain you own is removed and its links move to hrva.cc, a link with a brand name in its alias gets a random one.
- Names that bots look for on every site, such as wp-admin, are reserved on hrva.cc.
- Names that look like hrva.cc's own pages, such as support or hrva-support, are refused for new links on hrva.cc.
- Every account is asked once how it found hrva.cc, in a card on the dashboard. You can answer or skip, and the card does not come back after either.
- Refusals of a destination now say "If you think that's a mistake, write to support@hrva.cc." The address is also on the About page.
- Two comparisons are published: /compare/bitly-alternative, re-checked on 2026-11-09 against Bitly's own pages, and /compare/free-custom-domain-shorteners. Their tables use ✓ and ✗ and give the source and the date for each cell.
- The Help page has a new section on choosing your own alias.
- robots.txt now allows AI crawlers on the public pages, except Bytespider.

### 🔒 Privacy
- hrva.cc now counts visits to its public pages by source and by page. The count is kept in Cloudflare Workers Analytics Engine. No IP address is kept, nothing is stored in your browser, and a counted page never includes the part of its address after a question mark. Not counted: the dashboard and admin pages, the pages that finish a sign-in or an AI-app connection, pages opened from an hrva.cc email link (verify, reset, unsubscribe), password-protected link pages, and pages opened from another hrva.cc page. The privacy page describes both counts in new sections.
- The answer to "how did you find hrva.cc" is kept on the account. It is optional, and you can ask for it to be removed by writing to privacy@hrvalabs.net or by deleting the account. It is part of your data export.

### ✨ AI Connector
- The AI connector at https://hrva.cc/mcp now lists three tools to everyone: link_stats, list_links and shorten_url. The moderation tools are no longer listed there.

### 🔧 Admin
- The Users tab of the stats page has two new tables, visit sources and landing pages, for 7, 30 or 90 days. Each shows the top 20 rows. They are read from Cloudflare and kept for an hour, and Cloudflare keeps the counts for 3 months, so a 365-day request is answered for 90 days. The tables need the new server environment variable CLOUDFLARE_ANALYTICS_API_TOKEN (a token with Account Analytics Read); without it the page says visit counts are not connected, and when Cloudflare can't be reached it says so instead of showing zeros.
- The Users tab also shows the sign-up answers: how many accounts answered each way or skipped. These counts cover all accounts, not just the days picked.
- The moderation tools for Claude and ChatGPT moved to https://hrva.cc/mcp/admin. Only admins with two-step sign-in can connect there, and it has its own connector, so add it as a second connector. A sign-in made for /mcp can't be used for /mcp/admin.
- Site settings has a new group, App directories, with the OpenAI challenge. Its text is served at /.well-known/openai-apps-challenge as plain text, and the address answers 404 while the setting is empty.

---

## [v2.33.1] — 2026-11-06

The hrva.cc icon no longer shows white corners on dark backgrounds.

### 🐛 Fixes
- The hrva.cc icon is now a full square. Apps and sites that show it on a dark background, such as link lists and search results, no longer show white corners around it. Some of them keep an old copy of the icon for a while before they pick up the new one.

---

## [v2.33] — 2026-11-06

Links to other URL shorteners are accepted. hrva.cc follows them to where they end, checks that page and checks them again every night.

### 🛡️ Link Safety
- Links to other URL shorteners, such as bit.ly, are no longer refused. hrva.cc follows them to where they end and checks that page like any other destination, and it checks them again every night, because a shortener's target can change after the link is made. A bad final page is still blocked or sent to review.
- Links to hrva.cc itself are still refused. The message is "Links to hrva.cc can't be shortened again. Use the final destination instead." It applies when you create a link, change its destination or turn a link back on.
- A link that goes through another shortener, or whose domain ends in a high-risk ending such as .top, no longer goes to review for that alone. Both only add a reason to a link that was already flagged or blocked for another one. They never show on their own. An older domain on such an ending with nothing else wrong is no longer flagged.
- Reviews that were open only because the link went through another shortener, was on a risky ending or was on a free dynamic DNS host were closed as fine, and the warning page for such a link without an account is gone. Dynamic DNS hosts on the HaGeZi DynDNS list are still sent to review.
- hrva.cc no longer keeps its own list of tunnel and free-hosting hosts, such as ngrok. Such hosts are judged by the maintained lists like any other.

### 🔧 Admin
- The lists of shorteners, risky domain endings and brands' own sites come from maintained online lists: HaGeZi URL shorteners, HaGeZi risky endings (every 24 hours) and Tranco brand sites (every 24 hours). The brand names stay in the code, because no maintained list says which brands phishers copy.
- Blocklists has three new kinds, Shorteners, Domain endings and Brand sites, and a new action, Adds a reason. Shorteners and Domain endings lists go only with Adds a reason, Brand sites lists only with Brands' own sites, and the form offers just the actions that fit the kind. HaGeZi URL shorteners was changed to a Shorteners list and no longer flags links.
- Site settings has a new setting under Safety, "Brands' own sites: top sites" (150,000 by default, 1,000 to 1,000,000). A new number takes effect at the next refresh of Tranco brand sites or with Refresh now.
- While the Tranco brand sites list has no good copy, is off or can't be read, a site named after a brand on a normal ending still counts as that brand's own, so it isn't flagged as an imitation.
- Every night, after the nightly batch of 500 links due their weekly re-check, up to 500 links that go through another shortener whose last redirect check is over a day old are followed again, oldest first. If more are due, the rest wait for the next night. Links made before this update join that nightly re-check after their next regular check, within a week.

---

## [v2.32] — 2026-11-05

Links made, repointed or turned back on from an account are checked for sign-in and card forms, and a link on hold shows Being checked.

### 🛡️ Link Safety
- Links from accounts are now checked for pages that ask for a password, a username or ID number, or a card number, as some links made without an account already were. hrva.cc's server opens the destination page once when a link is made (on the website, with an API key, in bulk or through the AI connector), gets a new destination or is turned back on. If the page asks for one of these, an admin checks the link, and the link can be put on hold until then. If the page can't be read, the link stays as it is.
- On links from accounts, a sign-in page on one of the most-visited sites, such as Google's or Microsoft's own sign-in after a link to a private document, doesn't count. hrva.cc tells them apart with the Tranco list of the most-visited sites, which it downloads once a day.
- A link on hold shows Being checked in My URLs, and visitors are told it is being checked. The bio page editor shows its button as Waiting for review. You can't turn it back on or change where it points until the check is done; the edit form says "This link is being checked. It comes back on its own if it looks fine." If the admin finds it fine, it comes back on by itself. The help page on short links and the security page say so.
- When an admin blocks a link that was on hold, you get the email about a blocked link, as for any other block, unless your whole account is blocked. Nothing is emailed when a link is put on hold or comes back on.

### 🔒 Privacy
- The privacy policy says the hrva.cc server also opens the destination page of links made, repointed or turned back on from an account, to see whether it asks for sign-in or card details. The destination's server sees a request from hrva.cc, never from you or your visitors.

### 🔧 Admin
- A sign-in or card form on a link from an account opens a review. A link from a new account is held, with the reason "Sign-in form on a link from a new account". A link from an older account stays live, with the reason "Sign-in form on a link from an account", and the review queue marks it "Notice: the link stays live". Links made by admins aren't checked, and neither are links to a domain an Allow rule trusts.
- A notice doesn't hide the link's button from its bio page, doesn't pause the account's destination changes on hrva.cc or on a custom domain, and doesn't count toward the possible scammer mark unless the link is then blocked.
- Looks fine on a sign-in form review covers only the destination the link had when the review was closed. A sign-in form found after the owner points the link elsewhere opens a new review. Reviews closed before this release cover no destination for sign-in forms. A link is held only together with an open review, so a link already found fine for its destination isn't held again.
- Block link and Block domain on a held link from an account email its owner like any other block; a domain block or a bulk Block link sends each owner one email for all their links. Block user turns the account's held links into admin blocks and closes their reviews. They stay off when the account is unblocked, and the audit log says held links: N.
- When the sign-in form check can't keep up, a link from a new account is held with the reason "Sign-in form check couldn't run on a link from a new account". A link from an older account is left as it is.
- On All URLs, a link on hold, for a campaign or for a sign-in form, shows Being checked instead of Blocked. Visitors to a campaign link on hold still see that it's blocked.
- Blocklists has a new kind, Top sites, and a new action, Real sign-in pages. The new source Tranco top sites (https://tranco-list.eu/api/lists/date/latest?subdomains=true) refreshes every 24 hours. Such a list never blocks or flags a link and isn't counted on hrva.cc in numbers. Saving a top sites list with another action, or another kind of list as Real sign-in pages, is refused.
- Site settings has three new settings under Safety: "Sign-in form check on links from accounts" (on by default), "Sign-in form check: new account age" and "Real sign-in pages: top sites". A new number of top sites takes effect at the next refresh of the Tranco source, or with Refresh now.

### 🔑 API
- Links on hold have the status CHECKING. Turning one on with active: true, or with PATCH /api/v1/urls/{id}/activate, answers 400 with "This link is being checked. It comes back on its own if it looks fine." A new longUrl answers 403 with the missing code LINK_NOT_BEING_CHECKED, on any domain. The AI connector's list_links shows the same status. The API quickstart says so.
- Review queue entries have notice: true for a link that stays live while an admin checks it.

---

## [v2.31] — 2026-11-04

You stay signed in while you use hrva.cc, signed-in pages say so when the database is down instead of sending you to sign in, and the Health page explains each problem in plain words, with local times.

### 🛡️ Accounts & Security
- You stay signed in while you use hrva.cc: a sign-in ends after 10 hours without activity, and after 30 days at most. Before, it ended 10 hours after you signed in, even in the middle of using the site.

### 🐛 Fixes
- When hrva.cc can't reach its database, a page you open while signed in says so and tries again every 30 seconds, instead of loading for about two minutes and then showing the sign-in form. You aren't signed out because of it. "Reconnecting…" now shows only while hrva.cc restarts.
- During a restart longer than two minutes, each page you open still waits and retries for its own two minutes, and pages that couldn't load reload by themselves when hrva.cc is back. Two minutes after hrva.cc stopped answering, "Reconnecting…" turns into "Can't reach hrva.cc right now. Still trying…", and it stays up while pages still retry.
- A request that accepts only HTML at an address that answers JSON, such as /actuator/health, gets 406 Not Acceptable instead of a server error. Other malformed requests, such as one without a required header, get their 4xx answer too. None of them count as server errors any more.
- When Redis, the cache hrva.cc keeps links and limits in, fails in a way a request can't work around, the answer and the short link page say "hrva.cc can't reach its cache right now." instead of saying the database is unreachable.

### 🔧 Admin
- The Health page shows the times in its problem list in your own time zone and format, like the rest of the page. Each problem starts with the name of its card, such as Cache (Redis), and says in a second sentence what stops working or why it failed.
- Opened while the database is down, the Health page says "hrva.cc can't reach its database right now." within seconds, and loads by itself when the database is back.
- An open Health page that can't refresh for more than two minutes shows "Can't reach hrva.cc right now" instead of the last numbers.
- The server errors problem says how many errors came in the last 5 minutes, or that there were none and the errors have stopped. The Server errors card says the same.
- Each background job shows how often it runs and, for hourly, daily and weekly jobs, when it runs next, so "No run yet" on a daily job reads as expected. A failed job gives the reason in plain words, such as "The database wasn't reachable.", above the full error.
- The jobs that keep the server's copies of settings and lists, and its metrics, up to date are listed apart, under Internal jobs. "Read the inspection numbers for Prometheus" now fails when it can't read them, instead of always showing OK.
- Screenshots and VirusTotal that aren't set up name what to set: CLOUDFLARE_ACCOUNT_ID and CLOUDFLARE_BROWSER_API_TOKEN, or VIRUSTOTAL_API_KEY.
- The Garbage collection card no longer sits alone on its row on wide screens.
- Prometheus: hrva_job_last_outcome and hrva_job_last_run_timestamp_seconds name each job by class and method in job, such as DefaultDiscordAlertService.flush instead of flush. Prometheus shows that label as exported_job, because it renames job. A new label, label, holds the readable name, such as Post Discord alerts.
- An error answer for an outage carries "outage": "database" or "outage": "cache", so the web app can tell an outage from a restart.
- New setting for self-hosters: APP_JWT_SESSION_MAX_SECONDS, the longest a sign-in can last, counted from the sign-in (2592000, 30 days, by default).

---

## [v2.30] — 2026-11-04

The Health page shows live system status, the app starts about a third faster after an update, addresses that can't be links get a quick answer, and the daily click summary arrives at 08:00.

### 🔔 Notifications
- The daily click summary arrives at 08:00 Croatian time instead of 01:15. It still covers yesterday. The weekly summary stays on Monday at 09:00.

### ⚡ Performance
- The app starts about a third faster after an update, so the gap while hrva.cc restarts is shorter.
- An address that can't be a link, such as /.env, /wp-login.php or /config.php.bak, gets the small "This link doesn't exist" page right away, without a database lookup. Links saved with letters outside A to Z open as before.
- The public health check no longer waits for the mail server.
- Every response has a Server-Timing header with the time the server spent on it.

### 🔧 Admin
- The Health page shows live system status and refreshes every 30 seconds. At the top, one line lists anything that is wrong, in plain sentences. Below it are traffic and response times for the last 60 minutes, the database and Redis (up or down, response time), email (when the last one was sent, failures in the last 24 hours), screenshots and VirusTotal (today's use against the daily limit, the queue, and pauses longer than 5 minutes), blocklists (lists that are out of date), the server (version, uptime, startup time, memory) and the last run and outcome of each scheduled job. When the database goes down while the page is open, the page says so at the next refresh instead of showing the last numbers.
- /actuator/prometheus serves Prometheus metrics, only with the header Authorization: Bearer <APP_METRICS_TOKEN>. A wrong or missing token gets 401. Without APP_METRICS_TOKEN set on the server the endpoint doesn't exist and answers 404, for admins too.
- New settings for self-hosters: APP_METRICS_TOKEN, and APP_INSPECTION_BROWSER_SECONDS_DAILY_LIMIT, the Browser Run seconds per day the Health page compares today's use with (600 by default).

---

## [v2.29] — 2026-11-03

Screenshots, redirect chains and VirusTotal verdicts for links in the review queue, the warning page on links without an account while they wait for review, a plain-text part in every email, and a round of fixes.

### 🛡️ Link Safety
- A link made without an account that the checks flag, or that a visitor reports, shows the warning page while its review is open, with the note "hrva.cc is checking this link. Continue only if this is the address you expected." The page goes away when the review is closed, whatever the outcome. A warning page the link has because its site is new or its name looks machine-made stays. The help page on links without an account says so.
- Making an identical link without an account while one is in review gives you that link, with its warning page, instead of a new one.
- When a link you make without an account goes to review as it is made, the note under the new link reads "This link is being checked. People who open it see its address first until the check is done." instead of the note about a new site.

### ✉️ Emails
- Every email has a plain-text part as well as the HTML, with the full address behind every link and button.
- When an app connected to your account sent you to an address with letters outside A to Z, the email about it also gives the plain spelling, such as xn--okolada-i6a.hr.

### ⚡ Performance
- Links stay in the redirect cache for 24 hours instead of one, so repeat visits are answered without the database for longer. A changed, turned off or deleted link leaves the cache right after the change is saved, and again 2 seconds later. When the cache can't be reached, removing the link is tried again 30 seconds later and then 5 minutes after that.

### 🔒 Privacy
- When a link enters the review queue, its destination changes while it's in review, or an admin takes a screenshot from Inspect, Cloudflare receives the link's destination address to take the screenshot. When a link enters the review queue, its destination changes while it's in review, or an admin uses Look up on VirusTotal, VirusTotal receives a fingerprint (SHA-256) of the address, never the address itself. Only an admin's Send to VirusTotal sends the address, and VirusTotal then shows it to its paying users. The privacy page says so.

### 🔧 Admin
- Each link that enters the review queue gets a screenshot: Cloudflare Browser Run opens the link's destination at phone size. The nightly cleanup deletes a screenshot once it's 7 days old. The queue shows it in a new column. Select it, or Inspect, to open it with the page's title and status.
- Inspect, in the review queue and on All URLs, has Take screenshot, or Take again once there is one. A screenshot an admin asks for is taken even when the link is blocked. One the queue asked for is not taken when the link was blocked first.
- Screenshots pause until midnight UTC when the day's Browser Run time is used up, for as long as Cloudflare asks when it limits requests, and for an hour when Cloudflare refuses the API token. The link stays queued, and Inspect says why.
- Each link that enters the review queue is looked up on VirusTotal by the SHA-256 fingerprint of its address, so only a report VirusTotal already has can match. The destination is looked up first, then the same address with a slash after a bare host name, then where its redirects end, then that address with the slash. The lookup waits for the link's redirect check, for up to 2 minutes, so it knows where the redirects end. Inspect shows how many scanners flag it and links to the report.
- When VirusTotal has no report, Send to VirusTotal in Inspect sends the address to be scanned, after a confirmation that VirusTotal then shows the link to its paying users. The verdict is looked up a minute later, first by the id VirusTotal gave the scanned address, then by the fingerprints. Every send is in the audit log.
- Look up on VirusTotal in Inspect starts a new lookup by fingerprint. It sends VirusTotal only the fingerprint, never the address, so it can retry a lookup that failed or found no report without publishing the link.
- VirusTotal lookups make at most one call every 15 seconds and stop at a daily cap, 480 by default, until midnight UTC. When VirusTotal doesn't answer, answers with an error or limits requests, the lookup keeps waiting and tries again a minute later. A refused API key pauses lookups for an hour.
- When the owner changes the destination of a link in review, the link gets a new screenshot and a new VirusTotal lookup. An admin's change still closes the review.
- Every hop of a link's redirect chain is kept in full, and Inspect lists them under Where it goes. A link checked before this release shows its chain after its next redirect check.
- Site settings has three new switches under Safety, all on by default: "Warning page while a link without an account waits for review", under the warning page switch, "Screenshots of links in review" and "VirusTotal lookups for links in review". The last two do nothing, and say so, until CLOUDFLARE_ACCOUNT_ID and CLOUDFLARE_BROWSER_API_TOKEN, or VIRUSTOTAL_API_KEY, are set on the server.
- A review closed with Looks fine that removed the warning page says warningPage: cleared in the audit log.
- The link cache hit ratio on Stats › System and the Health page counts only redirects of links that exist.
- Owner and Created in the review queue are their own columns only where the table has room beside the screenshot, and show inside the Short link cell otherwise.

### 🔑 API
- GET /api/v1/admin/urls/{urlId}/inspection answers a link's redirect chain, screenshot state and VirusTotal verdict. GET /api/v1/admin/urls/{urlId}/inspection/screenshot answers the image, POST /api/v1/admin/urls/{urlId}/inspection/screenshot queues a new one and answers 202, POST /api/v1/admin/urls/{urlId}/inspection/virustotal sends the link to VirusTotal, and POST /api/v1/admin/urls/{urlId}/inspection/virustotal/lookup starts a new lookup by fingerprint and answers 202. All five are for admins.
- Review queue entries have redirectChain, screenshot and virusTotal.
- Link responses have warningPageForReview: true while the warning page shows because the link waits for review, and left out otherwise.

### 🐛 Fixes
- A "Reconnecting…" notice shows at the top of the page while hrva.cc restarts, and goes away once it answers.
- Password managers no longer take the custom domain name box on Settings, or the box for asking for more domains, for a sign-in code field. The name box was why Proton Pass still offered a two-step code there.
- A build that hangs stops after 30 minutes instead of running for up to 6 hours, a hung test run stops after 20, and Redis host names are looked up with Java's own resolver, which removes a cause of those hangs.

---

## [v2.28] — 2026-11-02

Use a removed custom domain again, analytics breakdowns across all your links, emails and chat messages that name hrva.cc and say what happened, and a round of fixes.

### 🌐 Custom Domains
- A custom domain you removed stays on the Custom domains card in Settings for 30 days, in a closed Removed domains section, newest first. Select Use again next to it to add the domain as a new one, with no links on it.
- A domain you removed yourself after it was active is set up again without a review. A check that flags the domain, or no room for new domains right now, still sends it to review.
- A domain goes back to review, as when you first applied, when an admin removed it, when an admin or a blocklist rule turned it off before you removed it, when it never became active, when its name is international (an xn-- name), when an admin block rule matches its name, or when your account has been flagged as a possible scammer. A name the link check blocks is refused with "This domain can't be used on hrva.cc." The card says before you select Use again whether the domain is reviewed again.
- Use again isn't offered when another domain, yours or someone else's, holds the name, and the removed domain then shows with no button. While Cloudflare is still removing a domain, the card says to check back in a few minutes.
- A domain you use again counts toward your domain limit and toward the 5 applications a day, like any other application. At the limit, Use again is refused until you remove or withdraw another domain. Removed domains don't count.
- Domains removed before this release are treated the same way: one hrva.cc turned off and you then removed, and one an admin removed, go back to review.
- Admin Domains no longer lists removed domains with the others. They are in a closed Removed domains section, newest removal first, and can be sorted by when they were removed. Domains removed without a recorded date come last.

### 📊 Analytics
- The analytics overview breaks clicks down across all your links, for the range you pick: QR scans and other clicks, referrers, countries, devices, browsers and operating systems. Each list shows the 10 with the most clicks and adds the rest together as Other. The Statistics help page explains it.

### ✉️ Emails
- Emails come from "hrva.cc" instead of a bare address.
- Email subjects changed to name hrva.cc and say what happened, so a mail filter on an old subject stops matching. The new subjects are Reset your hrva.cc password, Verify your email for hrva.cc, Your hrva.cc account was deactivated, Your hrva.cc account will be deactivated on 29 November 2026, Someone tried to sign up to hrva.cc with your email, A passkey was added to your hrva.cc account, Your link was blocked as unsafe, and Your link hrva.cc/abc expires on 3 November 2026.
- "Best regards" is removed from every email. Each one greets you with Hi and your email address, and says "blocked" for a blocked link.
- The email about a link blocked as unsafe names the flagged address instead of "malware".
- The expiry email shows the date and time in UTC, and its button opens your dashboard.
- The inactivity warning gives the time without use in whole years when it is a whole number of years, and the new-sign-up email to admins says what the account signed up with.
- The email asking you to verify your address says verify throughout.
- The decisions email to admins is sent when a possible scammer is waiting.

### 🔔 Notifications
- A Discord channel you add shows a destination that is an IP address, or a name that looks like an email address, as it is, like the other channel types.
- The daily summary lists up to 20 links and then says "and N more", counting the links left out.
- ntfy messages with a title that has a non-ASCII character, such as the dash in the weekly summary, now arrive.
- Titles and wording were made consistent: hrva.cc: 1 of your links looks broken, hrva.cc: your week of 19–25 October 2026, and a test message that reads "This channel works" followed by the channel's name.
- The webhook bodies for the daily and weekly summaries gain moreLinks, moreDeadLinks and moreEndingSoon, the number of links left out of a list. No existing field changed. The /help/notifications page now describes the body of every event.

### 🛡️ Link Safety
- The addresses Google Safe Browsing flagged for a blocked link are never cut off. Whole addresses are kept, and an address too long to keep is shown as its host. This holds for links blocked after a redirect too.

### 🔒 Security
- An authenticator entry you add from now on is labelled "hrva.cc" instead of "hrva.cc Url Shortener". Entries you added earlier keep their label, and their codes keep working.

### 🔧 Admin
- The sidebar badges count only their own queue: Review counts links and bio pages, and Domains counts domain applications and limit requests.
- Every audit log row names what it acted on: the domain and its owner, the account, or the link and its destination. A limit request shows the old and new limit.
- A link on a custom domain is named by that domain in audit rows.
- Admin Discord alerts say "no account" for a link made without one, and write a domain rule's reason after a colon.

### 🔑 API
- POST /api/v1/users/me/domains/{id}/use-again uses a removed custom domain again and answers 201 with the new domain. Custom domain responses have a useAgain field: SKIPS_REVIEW, NEEDS_REVIEW or CLOUDFLARE_REMOVAL_PENDING on a removed domain, and null on any other domain, when another domain, yours or someone else's, holds the name, or when the name no longer passes the hostname check.
- GET /api/v1/admin/domains leaves removed domains out unless status=DELETED is given, which lists only them, newest removal first, and can be sorted by deletedAt.
- GET /api/v1/analytics/overview has a breakdowns object, in the same shape as a link's analytics.
- The webhook summaries have the new moreLinks, moreDeadLinks and moreEndingSoon fields.

### ✨ AI Connector
- The MCP Registry listing shows the hrva.cc icon, and the server version is 2.28.0.

### 🐛 Fixes
- Status tags on admin All URLs show in full, and the status and owner columns appear only where the table has room beside the Actions column.
- Every dropdown has space before its arrow.
- The passkey sign-in method on Settings has a Manage passkeys button that takes you to your passkeys.
- Proton Pass no longer offers a two-step code on Settings.
- While hrva.cc restarts, pages keep trying for two minutes instead of showing an error, and the session check keeps loading.
- Pages keep their own tab title when opened directly, and the sign-in, account and egg pages show the same title as in the page source.
- Recent UTM tags are remembered on this device, the last five for each field, with a Clear button under the fields to forget them. The privacy page says so.
- A late reply to the session check can no longer sign you back in after you sign out.

---

## [v2.27] — 2026-11-01

Edit a link from the dashboard, turn expired and used-up links back on and change where a link points, ask for more custom domains, and see where an app will send you before you allow it.

### 🔗 Links
- Each link in the dashboard has an Edit action. Change or remove its visit limit and expiry, add, change or remove its password, and change its tags.
- An expired or used-up link opens in the same form. Set a later expiry or a higher visit limit, and the same save can turn it back on. Turning a link back on checks its destination again, like a new link.
- You can change where a link points. A link on hrva.cc needs an account in good standing: two-step sign-in on, the account at least 30 days old, a verified email or sign-in with Google or GitHub, and none of your links blocked, being checked, or blocked in the last 90 days. A link on your own custom domain can change without these. A link made without an account can't change.
- When a destination can't change yet, the Edit form lists what is missing, such as "Turn on two-step sign-in" or the date it becomes available.
- An admin can set an account to Always allowed or Never allowed for destination changes, from the account's admin page. Never allowed also covers links on your own domain, and the Edit form then says that an admin turned off destination changes for your account.
- A link's destination can change 5 times a day.
- Activating a link that used all its clicks or has expired says to edit it first, and the help pages and the bio page hint point to Edit.

### 🌐 Custom Domains
- An account at its custom domain limit can ask for more from the Custom domains card in Settings: say how many in total, up to 20, and what for. An admin approves or declines it, and you get an email either way. One request can wait at a time, and you can withdraw it while it waits.

### 🛡️ Link Safety
- A new destination gets the same checks as a new link. A destination that would be refused for a new link is refused, and one that would be sent to review is saved and sent to review.
- Admins can turn destination changes off for everyone in Site settings.
- Admins can edit every field of any link. When an admin's new destination would be blocked or sent to review, the admin is shown why and has to save it again to confirm, and the change is marked as confirmed in the link's history.
- A link made without an account no longer passes the visitor's query string on: it opens its destination exactly as it was checked.
- When a value passed on in a short link's query is a web address hrva.cc would block, the query isn't passed on, and the link opens its destination as saved.

### 🔒 Security
- The screen where you allow an AI app to use your account now shows where the app will send you, and warns when an app uses the name of a well-known app but sends you somewhere else.
- You now get an email when an app is connected to your account for the first time, with a link to disconnect it.
- A Google or GitHub sign-in can now only be finished in the browser that started it.
- While hrva.cc's request counters are unavailable, it now pauses what could be abused instead of letting it through: API key requests, making links, account emails, link previews, bio page changes, custom domain applications and retries, requests for more custom domains and destination changes answer "try again in a minute". Short links keep working.

### 🔑 API
- PUT /api/v1/urls/{id} works with an API key for your own links, under the same rules as the dashboard. It takes active to turn a link back on or off, and answers 429 with Retry-After on the sixth destination change of the day.
- GET /api/v1/urls/{id}/destination-change says whether a link's destination can change and lists what is missing, and a refused change answers 403 with the same list. The developers page documents both.

### ✨ AI Connector
- MCP tool descriptions say when to use each tool and what happens when a call is refused.

### 🔒 Privacy
- Every destination change is kept with its link: the old and new destination, when, and which account made it. Admins can read it, and the audit log records it too. The privacy and security pages say so.
- Your account export now includes the destination history of your links, when one of your links was last blocked, and an admin's setting for your account's destination changes.
- Requests for more custom domains are in your account export, and are deleted with your account.

### 🔧 Admin
- Admin Domains has a Limit requests page to approve or decline requests for more custom domains, paged, sorted and searchable, and the review count includes waiting requests.

---

## [v2.26] — 2026-11-01

The blog posts from May rewritten to match what hrva.cc does today, and a plain heading on the blog.

### 🌐 Site
- The twelve blog posts from May are rewritten so each one matches hrva.cc as it is now: the guides on why to use a URL shortener, link analytics, expiration dates and visit limits, and best practices, and the posts on database migrations, background work, caching, Google Safe Browsing, the audit log, the Angular rewrite, the interface and open source. Each shows the date it was updated, and eight have new titles that say what they cover.
- The blog's heading is now simply Blog.

---

## [v2.25] — 2026-11-01

A security page that lists what hrva.cc checks and protects and how to report a vulnerability, security blog posts rewritten for today, and emails signed off with hrva.cc.

### 🔒 Security
- A new Security page at app.hrva.cc/security lists what hrva.cc checks before a short link sends someone on, how accounts, API keys and connected apps are protected, how the site itself is protected, and how to report a vulnerability. It is linked from the footer, the homepage and the help.
- security.txt now points to the Security page.

### 🌐 Site
- "Why Safe Browsing Matters for Link Sharing" and "How hrva.cc Handles Security, Speed, Reliability, and Migration" are rewritten to match what hrva.cc does today, and "How hrva.cc stops phishing links" now covers the warning page and links held for a sign-in form. A rewritten post shows the date it was updated.
- Emails end with "Best regards, hrva.cc".

### 🔒 Privacy
- The privacy page says exactly what is kept about signing in: the audit log records admin actions and changes to sign-in methods, not sign-ins. An account keeps when it last signed in and when each passkey or sign-in method was last used, and failed attempts are short-lived counters.

### 🐛 Fixes
- A tab left open across an update reloads itself once when it can't load part of the site, instead of showing an error such as "Couldn't load these stats".

---

## [v2.24] — 2026-11-01

Retry-After that gives the seconds left, the hrva.cc icon and a small not-found page for addresses on hrva.cc that aren't short links, an error status on the unavailable page, links to Revolut's and PayPal's privacy terms, and dependency and security updates.

### 🔗 Links
- An address on hrva.cc that isn't a short link, such as hrva.cc/robots.txt or hrva.cc/a/b, answers 404 with the small not-found page instead of an error in JSON. Short links and the API answer as before.
- hrva.cc/favicon.ico is the hrva.cc icon, so the not-found and unavailable pages on hrva.cc show it in the browser tab.
- The unavailable page a password-protected link can lead to answers with an error status, 404 or 410 like the short link itself, instead of 200. Its text stays the same.

### 🔑 API
- Retry-After on a 429 is the number of seconds until that limit resets, not the length of its whole window. This applies to every limit, from creating links to reports and connected app registration.

### 🔒 Privacy
- The privacy page explains the donation buttons: each one is a hrva.cc short link, so the click is counted like any other short-link visit, then your browser goes to Revolut or PayPal. hrva.cc sends them nothing beyond that redirect. It links to each company's own privacy terms.

### 🐛 Fixes
- Updated dependencies, and fixed a pattern that a very long link could make slow.

---

## [v2.23] — 2026-11-01

Visit limits that count every click and can't be passed at once, query strings passed on to the destination, 201 Created with the full short link, an API closed unless a route is public, final API key revokes, admin pages that need two-step sign-in, password reset links that work once for an hour, sign-up that never shows whether an email is taken, API keys as Bearer tokens, stricter checks of the pages hrva.cc fetches, and quick 503 answers when Redis or the database can't answer.

### 🛡️ Accounts & Security
- You get an email 30 days before an account is deactivated for 5 years without use. Signing in, using an API key or using a connected MCP app keeps it active.
- If the sign-in counters can't be reached, signing in with a password pauses for a minute instead of going unlimited. The message says when to try again.
- A password reset link works once and for 1 hour, and only a hash of it is stored. Links sent before this release no longer work; ask for a new one.
- Setting a new password from a reset link no longer asks for your email. The link already names the account.
- Asking for a password reset or a new verification email is limited per network and per email address, so nobody can flood an inbox. The answer never says whether an account uses the address.
- Signing up with an email that already has an account answers the same as a new sign-up. The account gets an email saying someone tried, with links to sign in and reset the password.
- Revoking an API key is final. A revoked or expired key can't be turned back on, only deleted; make a new key instead. The Activate buttons are gone.

### 🛡️ Link Safety
- When hrva.cc fetches a destination to follow its redirects, see whether it still works or read its preview, it connects only to the address it checked, and checks again on every redirect.
- For some links made without an account that open the warning page, hrva.cc reads the destination page once after the link is made. A page with a sign-in or card form puts the link on hold until an admin checks it. Until then, visitors are told the link is being checked.
- Links to a well-known brand's name on a domain ending the brand doesn't use, such as amazon.xyz, are flagged for review.

### 🔗 Links
- A visit limit now counts every click, not counting bots, so a link limited to 5 opens 5 times, even for the same visitor. The count is checked before the redirect, so clicks at the same moment can't go past the limit. Links with a limit keep the visits they had used. Unique visitors in your stats count as before.
- A short link passes its query string on: hrva.cc/abc?ref=mail opens the destination with ref=mail added. The destination's own parameters win when both have the same name, hrva.cc's qr marker isn't passed on, and the destination's #fragment stays.
- New random aliases leave out 0, O, 1, l and I, so they're easier to read out and type. Aliases stay case-sensitive, and existing ones don't change.
- Link previews are kept for 10 minutes. A network can ask for 30 previews a minute, and a link's page is fetched at most 10 times in 10 minutes. Over the limit, or while 8 previews are already being fetched, the answer says when to try again.
- While the rate limiter is down, links without an account aren't made and the link-password check waits: both answer 503 with Retry-After instead of letting requests through. Signed-in, API-key and AI connector links are made as usual.
- When the database doesn't answer, a short link that isn't cached answers 503 within a few seconds instead of waiting, and cached links keep working.

### 🔑 API
- Creating a link answers 201 Created with a Location header and the full short link in shortLink, with or without an API key or an account. Bulk creates answer 200 as before, each link with its shortLink.
- The API answers without a sign-in only on a listed set of public routes, such as short links, link lookups, creating a link and signing in. Anything else, including a wrong method or an unknown path, is a 401 until you sign in.
- POST /api/v1/auth/register answers 202 with a JSON body, the same for a new and a taken address. POST /api/v1/auth/password-reset/confirm answers 204 with no body.
- An API key also works as Authorization: Bearer <key>, besides X-Api-Key. A Bearer value that starts with hrva_ is read as a key, anything else as a sign-in.

### 🔒 Privacy
- Email addresses are masked in every server log line.
- Counters for password reset and verification emails keep a hash of the network or email address for an hour, never the address itself.

### 🔧 Admin
- Admin pages and the MCP moderation tools need two-step sign-in on the admin's account. Until it's on, they answer "Turn on two-step sign-in to use admin pages." and the dashboard opens the two-step settings. Your own account pages keep working.
- The Health page lists each blocklist with its last refresh, its errors in a row and whether it is stale. A list that misses two refreshes sends the owner one email.
- A held link that gets its final block closes its review with the reason of that block, the same as any other block: a domain block as "domain blocked", its own blocklist hit as "link blocked".
- A link without an account whose same-shape hold was lifted while it was being made still gets the warning page and the random-domain review when its domain calls for them.

---

## [v2.22] — 2026-11-01

Sign out everywhere, a one-time code instead of any token in the address bar, sign-in limits per account and per network, standard API errors and UTC dates, real statuses for dead links, and a content security policy for the dashboard.

### 🛡️ Accounts & Security
- Sign out everywhere in Settings signs out every other browser and device. The one you use stays signed in. API keys and connected apps keep working.
- Changing your password, removing it, or turning off Google or GitHub sign-in signs out your other devices. Resetting a forgotten password signs out every device.
- Signing in with Google or GitHub no longer puts a token of any kind in the address bar, with two-step verification on too. The sign-in page swaps a one-time code for it.
- Passwords can be up to 72 bytes; accented letters count as two. A longer one shows a message under the field instead of an error.
- After too many wrong passwords for one account, or from one network, sign-in pauses for up to 15 minutes or an hour. The message says how long to wait. Signing into a different account in between resets neither count.
- A role taken away from an account stops working on its next request, not when its sign-in expires.
- The dashboard sends a content security policy, so pages load scripts only from hrva.cc and Cloudflare Turnstile and can't be framed by other sites.

### 🔗 Links
- A link that doesn't exist answers 404, and one that is blocked, expired, used up or turned off answers 410, with a short page that says why. Before, they redirected to a page that answered 200.
- A HEAD request to a short link answers like a visit but counts no click and uses no visit, so link checkers and uptime monitors don't use up a visit limit.
- A short link with a slash at the end, like hrva.cc/abc/, opens the same link.

### 🔑 API
- API errors use the standard problem details format (RFC 9457).
- Every date and time in the API is in UTC with a Z, like 2026-10-30T19:02:13Z. Dates you send without an offset are still read as UTC.
- A request that needs a signed-in account answers 401 when nobody is signed in, and 403 only when the account isn't allowed. Every 429 says how long to wait in a Retry-After header.

### 🔒 Privacy
- Sign-in attempt counters keep a hash of the network or email address, never the address itself.

### 🔧 Admin
- Login rate limits in Stats › System show counters per network and per account. They survive restarts, and you can search them by IP address or email.

### 🌐 Site
- The developers page covers dates, error answers, status codes and what a short link answers.

---

## [v2.21] — 2026-11-01

An hourly rate limit for API keys instead of a lifetime cap, a key expiry you choose, and keys stored hashed.

### 🔑 API Keys
- API keys no longer stop working after a fixed number of calls. Each key can make 600 requests an hour, and a key over the limit is told when to try again.
- You choose when a new API key expires, or that it never does.
- API keys are stored hashed: the full key is shown once when you make it.

### 🔧 Admin
- Site settings sets how many requests an API key can make in an hour.

---

## [v2.20] — 2026-10-30

A human check and a warning page for links made without an account, limits on those links, and sign-in switches.

### 🛡️ Link Safety
- Some links made without an account open a short warning page first. It shows the full destination, with Continue and Report this link.
- Making a link without an account runs a quick Cloudflare Turnstile check on the homepage, /qr, /utm and /share. Signed-in users, API keys and MCP are never checked.
- Links made without an account can have an end date or a visit limit set by hrva.cc. The form says so when they do.

### 🔒 Privacy
- The Turnstile check processes browser and network signals for that check only. hrva.cc stores nothing from it.

### 🌐 Site
- The help page for links made without an account now covers limits, the human check and the warning page.

### 🔧 Admin
- Links made without an account to random-looking new domains go to the review queue.
- The warning page can be cleared on a link in All URLs.
- Sign in with Google and Sign in with GitHub can each be turned off in Settings.

---

## [v2.19] — 2026-10-30

Campaign holds and abuse reports.

### 🔧 Admin
- Links made without an account that share one URL shape across several domains are now held, with one Discord alert per campaign.
- A new Campaigns page lists each held URL shape with its links, domains, clicks and report status, with Block all domains, Report all and Allow this shape.
- Report domains prepares one abuse email per registrar for the ticked links' domains, to open in your mail app or copy. Reported domains are checked daily and marked when they are suspended.
- Settings has new values for campaign holds (on or off, and how many days a hold lasts) and for abuse reports (your name and address, the Cc and how many days reported domains are rechecked).

---

## [v2.18] — 2026-10-30

An admin Settings page: turn features on or off and change their numbers without a redeploy, emails included.

### 🔗 Links
- When making links without an account is paused, the homepage, /qr and /utm say so before you type. When new sign-ups are paused, the register page says so.

### 🛡️ Security
- You can turn off Google or GitHub sign-in, or remove your password, in Settings. The last way you sign in can't be removed.

### 🔧 Admin
- A new Settings page: turn features on or off and change their numbers without a redeploy. Every change is logged and posted to Discord, and a safety check that is off shows a warning on Settings and Stats.
- Emails can be turned off all at once or one kind at a time. Account emails always go out, and an email a switch stopped shows as Not sent in the email log.

### 🌐 Site
- A new help page explains links made without an account and when making them is paused.

---

## [v2.17] — 2026-10-30

Discord alerts when links made without an account share one URL shape or get busy, every way you've signed in listed in Settings, and admin lists searched, sorted and paged on the server.

### 🔗 Links
- Searching your links waits until you stop typing, and stays in the address.
- Your API keys are listed newest first, and expired or revoked keys a page at a time.

### 🛡️ Security
- Settings lists every way you've signed in, with when you last used it.

### 🔧 Admin
- Discord alerts when links made without an account share one URL shape across several domains.
- Discord alerts when a link made without an account gets many clicks in a day, or when such links take most of the day's clicks. The daily email lists yesterday's busiest links made without an account.
- Blocking many domains at once saves every block rule first, and asks you to try again if it stops halfway.
- Every admin list can be searched and sorted, page by page.
- Domain rules are listed page by page, with a search box and a choice of order.
- Custom domains can be sorted by name, status or date added.
- Users shows every sign-in method an account has used.

---

## [v2.16] — 2026-10-30

Custom domains: apply for your own subdomain, like go.example.com, and make short links on it.

### 🔗 Links
- Apply for a custom domain in Settings, under Custom domains. Once it's approved, add one CNAME record and hrva.cc sets up the certificate for you.
- Pick your domain when you shorten a link. Aliases on your domain are your own: go.example.com/menu and hrva.cc/menu can both exist.
- Short links on your domain work like any other: stats, visit limits, passwords and expiry dates.

### 🔒 Privacy
- Visitors to your domain get the same privacy as visitors to hrva.cc. Cloudflare receives your domain's name to issue its certificate.

### 🔧 Admin
- A new Domains page: review applications, see every domain with its owner, links and clicks, turn domains off, retry, or remove them with their links moved or turned off.
- Cloudflare custom hostnames are created and deleted automatically after approval, never beyond the cap of 90, and checked against Cloudflare every night.
- Pending applications count in the review badge, and the stats page shows domains against the cap.

### 🌐 Site
- A new help page explains custom domains, with the exact DNS record for common providers.

---

## [v2.15.3] — 2026-10-29

Sign in with GitHub, verified email addresses for Google and GitHub sign-ins, and hrva.cc as an installable app.

### 🛡️ Security
- Sign in with GitHub. hrva.cc uses your GitHub account's verified primary email.
- Signing in with Google now needs a verified email address.
- When new sign-ups are paused, Google and GitHub can't create accounts either.
- Signing in with Google or GitHub to an account whose email address was never confirmed confirms it and turns off the password it was created with.
- If signing in with Google or GitHub fails, you come back to hrva.cc with a message instead of a bare error page.

### 🌐 Site
- hrva.cc can be installed as an app. On Android you can share a link to it from any app to shorten it.
- A Support section on the About page.

---

## [v2.15.2] — 2026-10-29

Admins can block the domains of several links at once.

### 🔧 Admin
- Block domains on All URLs blocks the domains of the ticked links at once, after showing how many active links on the site each one turns off.

---

## [v2.15.1] — 2026-10-29

Notification settings that are easier to find and fix, and faster bio pages.

### 🔔 Notifications
- Adding or editing a channel shows every problem at once instead of one at a time.
- Notifications now sits right below your profile and password in Settings, and a link marked "Destination looks dead" offers "Get an email when this happens" while dead-link emails are off.

### 🔗 Links
- Bio pages and their share images load faster: they're kept for up to 5 minutes, so saved changes can take up to 5 minutes to show, and your old handle can keep working for up to 5 minutes after you change it or delete your page. View page in the editor always shows the saved version.

---

## [v2.15] — 2026-10-29

Emails that match the site, and new pages: about, developers, a free QR code generator and UTM builder.

### 🌐 Site
- Emails have a new look that matches the site, easier to read on phones and in dark mode.
- New About page: who runs hrva.cc, how it is paid for and how to reach it.
- New page on how hrva.cc counts visits without tracking, with what it keeps, what it never stores and the source code to check.
- New developers page with an API quickstart in curl, JavaScript and Python, the request fields, errors and limits. The MCP page now has example prompts and says what your assistant can see.
- Free QR code generator at /qr: no account, PNG and SVG download, and an optional short link to count scans.
- Free UTM builder at /utm: tag any link without an account, copy it or shorten it.
- New link in bio page explaining bio pages, linked from the header and from the bottom of every bio page.
- The homepage API example now shows the real response code, 200 OK.

---

## [v2.14.1] — 2026-10-29

Clearer notification channel messages: a deleted Discord or Slack webhook says so, saved secrets keep a visible note, and a channel with no events ticked says it gets nothing.

### 🔔 Notifications
- If Discord or Slack no longer knows a channel's webhook, Send test and the channel say it may have been deleted and ask you to copy the webhook URL again.
- When you edit a channel, the note that a saved address or token is kept if you leave the field empty stays visible while you type.
- The channel dialog says when no event is ticked, so the channel won't get any messages yet.
- Pasting an ntfy topic URL into a webhook channel now calls it an ntfy topic URL.

---

## [v2.14] — 2026-10-29

Notifications you choose: dead-link checks, a weekly summary, and alerts to Discord, Slack, Telegram, ntfy, a webhook or email.

### 🔗 Links
- hrva.cc now checks every active link's destination each night. If it fails three different nights, with no working answer in between (the page is gone, or the website no longer exists), the link is marked "Destination looks dead" on your dashboard and in its stats.

### 🔔 Notifications
- New Notifications settings: get an email when a link stops working, a weekly summary every Monday, or a reminder before a link expires. Everything is off until you turn it on.
- Add channels for Discord, Slack, Telegram, ntfy or your own webhook (signed JSON), and pick which events each gets: a link stopped working, a link works again, a daily click summary or the weekly summary. Each channel has Send test and shows its last delivery.
- Expiry reminders are now opt-in. If you want them, turn on Expiry reminders in Settings, under Notifications.
- Every notification email has a one-click unsubscribe link.

### 🔒 Privacy
- Notifications carry counts, short links and destination hosts only, never visitors' IP addresses, browsers or referrers. Channel URLs and tokens are encrypted. After you save them, URLs and bot tokens are shown masked, and other tokens are never shown again.
- We no longer send a welcome email after you verify your address.

### 🔧 Admin
- All URLs can show only links whose destination looks dead, and the stats page counts them, plus notification opt-ins and channels per type.

### 🌐 Site
- A new help page explains notifications, channels and webhook signatures step by step.

---

## [v2.13.1] — 2026-10-27

Admins can delete expired and revoked API keys, logs are no longer kept forever, pages load faster, and three API key fixes.

### 🔑 API Keys
- Admins can delete expired and revoked API keys from All API keys.

### 🔒 Privacy
- Email logs are deleted after 90 days and the admin audit log after 12 months.

### 🐛 Fixes
- Deleting an API key that was already removed says so instead of asking you to revoke it.
- Keyboard focus stays in the API keys table after you revoke a key.
- Creating a link with an API key no longer undoes a revoke made at the same moment, and links created at once with one key all count.
- Pages load faster and no longer fail when many people visit at once.

---

## [v2.13] — 2026-10-27

A tidier header and footer, expired and revoked API keys you can delete, and short links guaranteed unique.

### 🌐 Site
- The header now has Bio pages, Developers, Help and Check a link; Blog and Changelog moved to the footer, and the stats page is listed as Public stats.

### 🔑 API Keys
- Expired and revoked API keys can be deleted, one at a time or all at once, and they're tucked away below your active keys.

### 🐛 Fixes
- Short links are now guaranteed unique in the database.
- On the report page, sending keeps keyboard focus on the Send button even after a double click.

---

## [v2.12] — 2026-10-27

Bio pages: one page with all your links, for your Instagram, TikTok or any other bio.

### 🔗 Links
- Bio pages: make a page at hrva.cc/@yourname with your name, a short bio, an emoji or initials avatar and a button for each of your short links. Pick a colour and a light, dark or automatic theme, reorder buttons by dragging or with the keyboard, hide one without deleting it, and see a live preview as you edit.
- Your bio keeps its line breaks, up to five lines, so each detail can go on its own line.
- If your bio page changed in another tab or window, saving an older copy doesn't overwrite it: the editor loads the latest version, keeps your unsaved changes and asks you to check them and save again.
- Every button is one of your own short links, so each click gets the same safety checks as any other link. A link that stops working, is blocked or is waiting for review disappears from your page, and the editor shows why.
- Share your page with a copy-link button or a QR code from the Bio page screen.
- When you share your page in a chat or on social media, its preview image shows your name, your @handle and your initials in your colour.

### 📊 Analytics
- A Bio page view on the Analytics page shows views per day and, for each button, clicks that came from hrva.cc pages and all clicks on its link.

### 🔒 Privacy
- Bio page views are counted once per visitor per day with the same daily-changing one-way hash as link statistics. No IP address or browser details are stored, and the page loads no third-party scripts, fonts or trackers.
- Search engines are asked not to list your page unless you turn on "Allow search engines to index this page".

### 🛡️ Link Safety
- Anyone can report a bio page with "Report this page" at the bottom of it, or on the Report a link page with hrva.cc/@name.
- Reports have a new category, "Pretends to be someone", for a link or bio page that impersonates a person or a business.

### 🔧 Admin
- Bio pages: search pages by handle, name or owner, hide a page with a reason, and change or revoke a handle. A revoked handle is added to the reserved aliases.
- Reports, and text that looks like impersonation or phishing, put a bio page in the review queue with Looks fine and Hide page. Discord hears about new bio page reviews and reports, and the daily decisions email counts them.
- The stats page shows how many bio pages there are and how many views they had.

### 🌐 Site
- A new help page explains bio pages step by step, linked from the Bio page screen and the Help center.

---

## [v2.11] — 2026-10-26

QR scans in link analytics, a public page with hrva.cc in numbers, a weekly summary and phishing-wave alerts for the admin, and the AI connector is sign-in only.

### 📊 Analytics
- QR codes made by hrva.cc now count their scans: link analytics and the admin stats split clicks into QR scans and other clicks. Codes made before this release count as other clicks, so download a new code to count scans from it.

### 🌐 Site
- hrva.cc in numbers: a public page with site-wide totals for the last 30 days, such as active links, clicks per day, harmful links blocked and how fast reports are reviewed. It never shows anything about a single link or person.
- A new help page explains the public numbers and QR scans, linked from both and from the Help page.

### ✨ AI Connector
- The AI connector without an account (hrva.cc/mcp/anon) is gone. Connect hrva.cc/mcp and sign in instead.

### 🔧 Admin
- Weekly summary: every Monday morning, Discord and email get last week's clicks, visitors, bot share, new links and users, reviews and automatic blocks, the top 5 links, and how many reviews are waiting right now. Clicks, new links and new users are compared with the week before. Discord and email can be turned off separately.
- Phishing-wave alert: Discord warns when 5 or more new links to the same new or unknown domain appear within an hour from at least 2 different accounts or networks, with a link to those links. Nothing is blocked automatically.
- All URLs opens with a search from its address, so the alert's link lands on the matching links.

### 🔒 Privacy
- The public numbers page stores nothing about you beyond a rate-limit counter for your network, which expires after an hour. QR scans are a daily count per link, like the other link statistics.

### 🐛 Fixes
- Discord alerts for the admin show links, domains, reasons and visitor details in full instead of cutting them off with "…". Alerts that don't fit in one message are counted as "and N more".
- Searching links, users or the review queue for % or _ now finds those characters instead of matching everything.
- Searching links for a domain finds it in either spelling, such as čokolada.hr and xn--okolada-i6a.hr.
- A web address whose domain name is longer than 253 characters, the most a domain name can have, is now refused as not a valid web address.
- Signing in again from an admin page brings you back to the page you opened.
- The report and unavailable pages no longer show the footer twice.
- Password managers no longer offer to fill your username into a passkey's name.

---

## [v2.10] — 2026-10-26

Passkeys and security keys, and two-step verification for every sign-in method.

### 🛡️ Security
- Sign in with a passkey: your fingerprint, face or screen lock, a password manager such as Bitwarden, Proton Pass or 1Password, or a security key such as a YubiKey. No password to type.
- Add as many passkeys and security keys as you like in Settings, and rename or remove them there. You get an email whenever one is added.
- Two-step verification can use a passkey or security key instead of a code, and can be turned on with passkeys only.
- Google and GitHub sign-ins now ask for your second step when two-step verification is on, and accounts that use Google or GitHub can turn it on.
- Recovery and authenticator codes work however you type them, with or without spaces, dashes or capitals.
- Sign-in messages now say how many tries are left and when you can try again.
- Deleting an account that signs in with Google or GitHub needs a sign-in within the last 15 minutes, as adding or removing a passkey does.

### 🔒 Privacy
- Passkeys store only a public key and a few details, such as the name you give it, when it was added and last used, and whether it's synced. Your fingerprint, face and PIN never leave your device.

### 🌐 Site
- A new help page explains passkeys and security keys step by step, linked from Settings and the footer.

---

## [v2.9] — 2026-10-26

Campaign tracking tags for your links, a full statistics page and reserved short link names for the admin, and a simpler admin menu.

### 🔗 Links
- Campaign tracking (UTM): when you create or edit a link, add Source, Medium and Campaign tags in a few clicks, with a preview of the final link. Your analytics tool reads them; hrva.cc doesn't.

### 📊 Analytics
- Link analytics shows the full destination's campaign tags (UTM) when the link has them.

### 🔧 Admin
- Stats: one page with Traffic, Links, Users, Safety and System tabs for the last 7, 30, 90 or 365 days. It shows clicks and visitors across all links, top links and referrers, links created per day and how they were made, sign-ups, the review queue and blocks, and the server's health.
- Long values are shown in full and wrap, instead of being cut off with "…".
- The stats are totals only. Unique visitors are counted per link per day and added up, and nothing identifies a visitor.
- Reserved aliases: keep short link names back, each with a reason. Nobody can create a link with one, random links never pick one, and links that already use one keep working.
- New links remember how they were made: on the website, with an API key, in bulk or through the AI connector, with or without an account.
- The admin pages have their own sidebar, grouped into Overview, Moderation, Content and Logs, in place of one long menu.
- The dashboard's redirect timing, request count, cache hit ratio, app version and database and Redis status now show real values.

### 🐛 Fixes
- Admin pages show times in your own time zone.
- Removing a reserved alias or a domain rule keeps keyboard focus on the list.
- Look-alike links that mix alphabets, such as a Cyrillic letter in a well-known brand, are now caught and sent for review.
- If an admin blocks a whole domain or several links at once, each owner now gets one email listing their blocked links instead of one email per link.
- Sign-up refuses an email address that's too long before sending any email.

---

## [v2.8.3] — 2026-10-26

Fixes for reactivating links, addresses with accented letters, admin link edits and blocklist refreshes.

### 🐛 Fixes
- Reactivating a link works again, including when an admin unblocks a blocked link.
- Links to addresses with accented letters, such as čokolada.hr, now redirect.
- Older links whose address contains curly braces now redirect instead of showing an error.
- When an admin changes a link's destination, the old destination's redirect details no longer come back, and a block made at the same moment is kept.
- A refused link edit, such as an expiry date in the past, is no longer saved anyway.
- Refreshing a blocklist source no longer undoes a change another admin made during the download, such as turning it off.

---

## [v2.8.2] — 2026-10-25

Fixes for long links and for two people picking the same short link name.

### 🐛 Fixes
- Links whose destination is longer than 255 characters no longer fail. Destinations can be up to 2048 characters, and longer ones get a clear message.
- If two people pick the same custom short link name at the same moment, the second now gets "This short URL is already taken. Try another." instead of an error.
- Bulk creation now answers an invalid link with a clear message instead of a server error.

---

## [v2.8.1] — 2026-10-25

Small fixes: header links when signed in, an accurate AI connector page and an up-to-date changelog.

### 🐛 Fixes
- The Features and API links in the header now work when you're signed in: the home page shows those sections below your shorten form.
- The AI connector page no longer lists the no-account server, which can't create links while anonymous link creation is turned off.
- This changelog covers everything since May again.

### 🌐 Site
- Blog posts and the privacy and terms pages link to the author's site, karlo.cc.

---

## [v2.8] — 2026-10-24

Privacy-first link analytics with referrers, countries and devices, plus Discord alerts and bulk review for the admin.

### 📊 Analytics
- Rebuilt analytics for each link: clicks per day, daily unique visitors and bot clicks, with its top referrers, countries, devices, browsers and operating systems.
- Rebuilt analytics overview across all your links, with a daily trend and your top 10 links by clicks.
- Pick a range of 7, 30, 90 or 365 days. Times are shown in your own time zone.
- Bots, link previews and crawlers, including the check Outlook runs before it opens a link, are counted separately and never as clicks or visits.
- Bots and link previews can no longer use up a visit-limited link: they aren't sent to its destination.
- A link's visit count now counts each person once per day and leaves bots out.
- Daily statistics start on 24 October 2026. Earlier clicks are included only in a link's all-time visit count.

### 🔒 Privacy
- Link statistics are daily totals per link. Nothing is recorded about an individual click, and IP addresses are never stored for link statistics.
- To count unique visitors, the IP address and browser identifier are combined with the link and a random key that changes every day into a one-way hash. The hashes and the key are kept only in Redis, never in the database, and expire a few hours after the day ends, so a visitor can't be followed across days or links.
- The country comes from Cloudflare, which carries hrva.cc's traffic; hrva.cc doesn't look up locations itself.
- The old visit records, which held a hashed IP address for each visitor, have been deleted.
- The privacy policy and the home page describe the new daily statistics.

### ✨ AI Connector
- link_stats now takes a range of 7, 30, 90 or 365 days and shows a link's top referrers, countries and devices, next to its clicks, daily unique visitors and bot clicks.

### 🔧 Admin
- Discord alerts: hrva.cc posts to the admin's Discord channel when a link is flagged for review or reported by a visitor, when a link is blocked automatically, when someone signs up, and when a blocklist fails to load or loads again. Alerts are sent together every 30 seconds and never include email or IP addresses.
- Review queue: select up to 100 entries and resolve them in one go. A domain they share is blocked or trusted once for all of them.
- Audit log: every entry has a readable action name, failed actions are marked, and the log can be filtered by action.

---

## [v2.7] — 2026-10-22

Layered checks against phishing and malware, a page for reporting links, and a review queue for doubtful ones.

### 🛡️ Link Safety
hrva.cc now checks where links lead when they're created, every night, and on every click.

- New links are checked against public blocklists of harmful domains and exact links (HaGeZi, OpenPhish, PhishTank, URLhaus and Phishing.Database). hrva.cc downloads the lists to its own server and refreshes them regularly, so checking a link against them sends it nowhere.
- hrva.cc also checks how old a destination's domain is, looks it up in the Spamhaus domain blocklist, and watches for names that imitate well-known brands or pose as login pages.
- A destination known to be harmful can't be shortened. A doubtful one is saved and sent to a person for review instead of being blocked.
- After a link is created, hrva.cc follows its redirects in the background and checks every address along the way.
- Every night, all active links are checked again against Google Safe Browsing and the latest lists.
- Every click is checked against the blocking lists first. A link whose destination has been listed since it was created stops working on that click.
- If one of your links is blocked, you get an email. If a whole account is blocked, its owner gets a single email.

### 🌐 Reports & Unavailable Links
- Anyone can report a hrva.cc link for phishing, malware, spam or other abuse on the new Report a link page. Reports go to a person for review and never block a link on their own.
- A short link that doesn't work now opens a page saying why: it was disabled for leading to a harmful site, it expired, it reached its visit limit, its owner turned it off, or it doesn't exist. The page has a button to report the link.
- hrva.cc publishes its abuse contact, abuse@hrva.cc, at hrva.cc/.well-known/security.txt.

### 🔒 Blog & Policies
- New blog post: How hrva.cc stops phishing links. It covers the scam links found in September, what hrva.cc checks now, and what it still can't catch.
- The privacy policy and terms of use have new sections on how links are checked, reported and moderated, and on which services see a destination's domain or URL.

### 🔧 Admin
- Blocklists page: add, edit and refresh list sources, each with fallback mirrors and its own refresh interval; see each list's size and last error; manage Block and Allow rules for domains; and test any URL to see every check that matches it.
- Review queue for flagged and reported links, with Looks fine, Trust domain, Block link, Block domain and Block user. The admin menu shows how many entries are waiting.
- Blocking a domain switches off every active link to it and its subdomains at once. Trusting a domain clears its reviews and, after checking them again, restores its links that a blocklist, scam signals or a domain rule had blocked.
- Blocking a user deactivates the account and blocks its links; unblocking restores both, after a confirmation that names the user.
- All URLs shows why a link was blocked, and domains and users can be blocked straight from the table.
- Accounts that behave like typical scam accounts are marked as possible scammers, with a filter on the Users page. The marker never blocks anything by itself.
- The daily admin email became a decisions email: it's sent only when something needs a decision and lists open reviews, automatic blocks, possible scammers and failing lists, without the text visitors wrote.
- Admins can moderate from Claude or ChatGPT through the AI connector: read the review queue and possible scammers, check a URL, block links, domains and users, and delete links. These tools can't unblock or trust anything and won't change more than 50 links at once. Deleting a link, blocking a domain or blocking a user needs a flag or block from the automatic checks first, since a visitor report alone isn't enough. Users appear only as masked email addresses.

---

## [v2.6] — 2026-10-21

Fixes from a security scan, working email sign-up, an hourly limit on new links, and admin tools for spotting abuse.

### 🛡️ Security
- Account details returned by the API, including the response to a password reset, no longer include the password hash.
- Previews, QR codes and other public lookups of a short link no longer show the owner's email or tags, and keep a password-protected link's destination hidden until it's unlocked.
- Wrong passwords on protected links are rate limited, and wrong two-factor codes count against the account.
- Setting up two-factor authentication again no longer switches off the one that's already active.
- A custom alias stays taken after its link expires or is turned off, so nobody else can claim it.
- Link previews never fetch private or internal network addresses, on any redirect.
- New passwords need at least 8 characters.
- Link passwords are no longer written to the admin audit log, and older entries were cleaned up.

### 🔗 Links
- Each account can create up to 60 links an hour, across the website, API keys and AI apps. Every link in a bulk upload counts.
- Links to other URL shorteners, or back to hrva.cc, are refused. Share links such as t.co, lnkd.in and Google's share links still work.
- You can reactivate links you turned off yourself.
- The nightly Safe Browsing check no longer skips links, and a link it blocks can't be reactivated by its owner.
- Reactivating a link checks it with Safe Browsing again and makes sure no other link holds its alias.
- Short links keep working when the cache is down, and a link stops as soon as it reaches its visit limit.

### 🐛 Fixes
- Signing up with email and password works again. The form now confirms the sign-up and shows what to fix in each field instead of "Request failed".
- Reminder emails for links that are about to expire are sent again.
- Signing in or out clears data left over from the previous session, and a network error no longer signs you out.
- Deleting the last link on the last page goes back a page, and selecting links for a bulk action only picks the ones on the page you see.
- Check a link says when a link is password protected instead of showing an empty destination.
- Settings shows your sign-in email as read-only, instead of an email form that couldn't save.

### 🔧 Admin
- Resend failed emails from the email log. Emails stuck sending for 10 minutes are marked failed, and stored email content is deleted once it's sent, or after 7 days if sending failed.
- All URLs: search by owner email or a pasted hrva.cc/abc link, show anonymous links only, sort by owner, and see a Suspicious marker with its reasons. The delete button works again.
- Suspicious-link flags for lookalike brand names, login lures, high-risk domain endings, dynamic DNS hosts, raw IP addresses, punycode and chained shorteners. They only flag; nothing is switched off automatically.
- A daily email lists new links from accounts younger than a week and links flagged as suspicious.
- Audit log entries list only the fields that were sent, show a password as changed or removed, and label failed actions clearly.
- Editing an API key's limits works again, and the health page reports email delivery from the latest email.

---

## [v2.5] — 2026-10-20

Connect Claude, ChatGPT and other AI apps to your hrva.cc account.

### ✨ AI Connector (MCP)
hrva.cc now has an MCP server at hrva.cc/mcp.

- Connect Claude (web, desktop and phone), Claude Code, ChatGPT, Cursor, VS Code or another MCP app that supports remote servers with sign-in, and it can shorten links into your account, list them and check their visits.
- The app signs in through hrva.cc: you log in as usual, with your password and two-factor code or with Google, then allow or deny the app on a consent page.
- Links an AI app creates are tagged "ai".
- Settings → Connected apps lists each connected app with when it was first connected and last used. Disconnecting an app cuts off its access at once.
- New MCP server page with setup steps for each app.
- The privacy policy explains what is stored for connected apps and for how long.

### 🔗 Links & Sign-in
- A destination must be a real web address: http or https with a proper domain name. Anything else gets a clear error instead of becoming a broken link. A bare domain such as example.com still gets https:// added.
- Signing in takes you back to the page you were trying to open.

### 🛡️ Security
- Fixed a gap that let a signed-in user edit a link they didn't own. Only a link's owner or an admin can edit it now.

### 🔧 Admin
- Admins can change where a short link points. The new destination is checked with Google Safe Browsing first.

---

## [v2.4] — 2026-10-19

A new look, a new logo, and privacy and terms pages.

### 🎨 Redesign
- A fresh, modern design across the site, with a new logo and a cleaner light theme. Dark mode is still there and follows your system setting.
- Every public page now shares the same header and footer.
- The dashboard, admin pages, blog and changelog were restyled to match.

### 🔒 Privacy & Terms
- New Privacy Policy and Terms of Use pages, linked from the footer.
- hrva.cc is a non-commercial hobby project of HrvaLabs, and the footer, privacy policy and terms link to the HrvaLabs website.

### 🐛 Fixes
- The home page fits on narrow phones, and the footer links wrap onto a new line instead of running off the screen.

---

## [v2.3] — 2026-05-31

### ✨ Added
- **Email verification** — new registrations must confirm their email before login; resend supported. Existing users grandfathered as verified; Google accounts auto-verified.
- **Two-factor authentication (TOTP)** — enroll an authenticator app (QR), confirm a code, receive one-time recovery codes. Login gains a second step. Local accounts only.
- **Account self-service** — delete your account (password-confirmed) along with all your URLs and API keys; download all your data as JSON (GDPR).
- **Password-protected links** — lock a short URL behind a password (registered users); visitors enter it before redirect.
- **URL tags** — tag links, filter by tag, manage tags on create/edit.
- **Click analytics** — per-URL and overview analytics (visits, unique recent visitors, 30-day new-visitor trend).
- **Customizable QR codes** — choose colors, size, and error-correction level; download as PNG or SVG.
- **Admin signup email + stats** — admin notified on new registrations; dashboard shows new-user counts (7d / 30d).

### 🔒 Security
- `active` flag now enforced at login (password + OAuth) and per-request; deactivating a user revokes their API keys.
- API keys are valid only while both the key and its owner are active.
- Admin-only endpoints hidden from the public API docs.

### 🎨 Improved
- URL and API-key status now reflects the real reason (Active / Expired / Limit reached / Revoked / Deactivated / Blocked) instead of a generic "Revoked".
- Fixed Google sign-in requiring two attempts; fixed the admin user deactivate-toggle 500.

### 🧪 Testing
- Backend test suite expanded to cover verification, 2FA, analytics, tags, self-delete, and status logic.

---

## [v2.1] — 2026-05-17

### ✨ Added
- **URL & User search/filtering** — Dashboard and admin pages now have search inputs, status filters (Active/Inactive/All), "Expired only" checkbox, and date range filters. Backend uses JPA Specifications for dynamic queries.
- **Pagination improvements** — "Showing X–Y of Z" count is always visible along with page size selector and prev/next buttons, even on single-page results.
- **Status page link** — Added `status.hrva.cc` link back to the footer (was lost in the rewrite).
- **More test coverage** — 6 new unit tests for URL and User filtering logic (now 146 total, all passing).

### 🎨 Improved UX
- **Footer now sticks to bottom** — Fixed double scrollbar issue. Footer stays at the bottom regardless of content height.
- **Logged-in shorten form** — Custom alias, visit limit, and expiration date are always visible (no need to click "Show advanced options").
- **Public landing page** — Removed advanced options that silently didn't work for anonymous users. Added subtle upsell ("Sign up free for custom aliases & analytics") in the hero text and after shortening a link.
- **Deactivate toggle icon** — Changed from `ToggleLeft` (ambiguous) to `ToggleRight` (clearly shows the URL is active and can be turned off).
- **URL count accuracy** — Fixed stats counter to use `totalElements` from API instead of page content length.

### 🔧 Changed
- Refactored backend filter params into `UrlSearchDto` / `UserSearchDto` instead of scattered `@RequestParam` annotations.

### 🧪 Testing
- Backend: 146 unit tests (JUnit 5 + Mockito), all passing.
- Frontend: Build clean with no errors.

---

## [v2.0] — React Rewrite

Complete rewrite of the frontend from Angular to React (Next.js). Full feature parity plus new capabilities.

### ✨ Features
- **URL shortening** — Create short links with optional custom alias, visit limit, and expiration date.
- **Anonymous shortening** — Shorten URLs without an account.
- **User accounts** — Register, login, password reset, JWT-based auth.
- **Dashboard** — View, search, sort, and manage all your URLs in one place.
- **URL analytics** — Per-link visit tracking, QR codes, link previews.
- **API keys** — Generate and manage API keys for programmatic access.
- **Bulk URL creation** — Create multiple URLs at once.
- **CSV export** — Download your URLs as a CSV file.
- **Admin panel** — User management (edit, activate/deactivate, delete), system stats.
- **OAuth2 login** — Sign in with Google or GitHub.
- **Dark/light theme** — System-aware theme with manual toggle.
- **Responsive design** — Full mobile support.

### 🛡️ Security
- Google Safe Browsing integration — every URL is checked before shortening.
- JWT stateless auth with configurable expiry.
- Rate limiting on login attempts.
- Account deactivation after inactivity.

### ⚡ Performance
- Redis caching for URL lookups with graceful degradation.
- Read-only transactions on service layer.
- Optimized Docker builds with multi-arch support.

### 🧪 Testing
- 140+ unit tests covering controllers, services, validators, converters, and models.

---

## [v1.0] — Angular Frontend + Spring Boot Backend

Initial release of hrva.cc.

### ✨ Features
- URL shortening with custom aliases
- Visit limits and expiration dates
- Link analytics dashboard
- API key management
- User authentication (email/password)
- Password reset flow
- QR code generation
- Admin user management
- Docker deployment
- Swagger API documentation

---

## v0.x — Prototype & Development

Early development phase with Spring Boot backend and Angular frontend. Core functionality established:
- URL CRUD operations
- Visit tracking
- User registration and authentication
- Basic admin capabilities

---

*hrva.cc — Short links, shaped by you.*
