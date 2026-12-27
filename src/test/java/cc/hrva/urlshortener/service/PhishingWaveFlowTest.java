package cc.hrva.urlshortener.service;

import cc.hrva.urlshortener.configuration.AppConfiguration;
import cc.hrva.urlshortener.configuration.ClockConfiguration;
import cc.hrva.urlshortener.configuration.JacksonConfiguration;
import cc.hrva.urlshortener.converter.CreateUrlToUrlConverter;
import cc.hrva.urlshortener.converter.UrlToPeekUrlConverter;
import cc.hrva.urlshortener.converter.UrlUpdateDtoToUrlConverter;
import cc.hrva.urlshortener.dto.CreateUrlDto;
import cc.hrva.urlshortener.dto.ReputationResult;
import cc.hrva.urlshortener.model.Url;
import cc.hrva.urlshortener.model.enums.BlockReason;
import cc.hrva.urlshortener.model.enums.CreatedVia;
import cc.hrva.urlshortener.model.enums.ReviewAction;
import cc.hrva.urlshortener.repository.BlocklistSourceRepository;
import cc.hrva.urlshortener.repository.CampaignLinkRepository;
import cc.hrva.urlshortener.repository.CampaignRepository;
import cc.hrva.urlshortener.repository.CustomDomainRepository;
import cc.hrva.urlshortener.repository.DestinationCheckRepository;
import cc.hrva.urlshortener.repository.DomainRuleRepository;
import cc.hrva.urlshortener.repository.LinkReviewRepository;
import cc.hrva.urlshortener.repository.LinkStatsRepository;
import cc.hrva.urlshortener.repository.ReportedDomainRepository;
import cc.hrva.urlshortener.repository.UrlRepository;
import cc.hrva.urlshortener.repository.UserRepository;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.DomainHeld;
import cc.hrva.urlshortener.service.alias.AliasRules;
import cc.hrva.urlshortener.service.analytics.AnalyticsDays;
import cc.hrva.urlshortener.service.blocklist.BlocklistStore;
import cc.hrva.urlshortener.service.burst.RedisBurstCounter;
import cc.hrva.urlshortener.service.dnsfilter.DnsFilterCheckService;
import cc.hrva.urlshortener.service.domain.CustomDomainModeration;
import cc.hrva.urlshortener.service.domain.CustomDomainRegistry;
import cc.hrva.urlshortener.service.domain.UrlCache;
import cc.hrva.urlshortener.service.impl.DefaultCampaignService;
import cc.hrva.urlshortener.service.impl.DefaultLinkCheckService;
import cc.hrva.urlshortener.service.impl.DefaultModerationService;
import cc.hrva.urlshortener.service.impl.DefaultReviewQueueService;
import cc.hrva.urlshortener.service.impl.DefaultUrlService;
import cc.hrva.urlshortener.service.inspection.LinkInspectionService;
import cc.hrva.urlshortener.service.linksignal.AnonymousLinkSignals;
import cc.hrva.urlshortener.service.linksignal.DomainAgeRetry;
import cc.hrva.urlshortener.service.linksignal.RandomLookingLabels;
import cc.hrva.urlshortener.service.moderation.ReviewWarningPage;
import cc.hrva.urlshortener.service.ratelimit.RateLimiter;
import cc.hrva.urlshortener.service.rdap.DomainAge;
import cc.hrva.urlshortener.service.settings.DefaultSettingsTestConfiguration;
import cc.hrva.urlshortener.validator.ApiKeyValidator;
import cc.hrva.urlshortener.validator.impl.DefaultUrlValidator;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@RecordApplicationEvents
@SpringBootTest(
        classes = PhishingWaveFlowTest.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.liquibase.enabled=true",
                "spring.datasource.url=jdbc:h2:mem:phishing-wave-flow;DB_CLOSE_DELAY=-1;NON_KEYWORDS=KEY,VALUE",
                "spring.security.oauth2.client.registration.google.client-id=test-google-client",
                "spring.security.oauth2.client.registration.google.client-secret=test-google-secret",
                "app.frontend-url=http://localhost:3000",
                "app.jwt-base64-secret=dGVzdC1vbmx5LXNlY3JldA==",
                "app.email-sender-address=no-reply@localhost",
                "app.contact-email=info@localhost",
                "app.mcp.signing-key=not-used-here",
                "app.anonymous-url-creation-enabled=true",
                "app.server-url=localhost"
        })
class PhishingWaveFlowTest {

    private static final String ADMIN = "karlo@hrva.cc";
    private static final String SHOP = "payreceive.shop";
    private static final String ROVER = "rover.usercontinue.help";

    private final Map<String, DomainAge> registry = new HashMap<>();
    private final Map<String, LinkedHashSet<String>> counted = new HashMap<>();
    private final List<Runnable> laterChecks = new ArrayList<>();

    @Autowired
    private UrlService urlService;

    @Autowired
    private ModerationService moderationService;

    @Autowired
    private CampaignService campaignService;

    @Autowired
    private UrlRepository urlRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationEvents events;

    @MockitoBean
    private DomainAgeService domainAgeService;

    @MockitoBean
    private RedisBurstCounter redisBurstCounter;

    @MockitoBean
    private TaskScheduler taskScheduler;

    @MockitoBean
    private SuspiciousUrlService suspiciousUrlService;

    @MockitoBean
    private RateLimiter rateLimiter;

    @MockitoBean
    private BlocklistStore blocklistStore;

    @MockitoBean
    private DomainReputationService domainReputationService;

    @MockitoBean
    private SafeBrowsingService safeBrowsingService;

    @MockitoBean
    private UserService userService;

    @MockitoBean
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private ApiKeyService apiKeyService;

    @MockitoBean
    private ApiKeyValidator apiKeyValidator;

    @MockitoBean
    private ClickAnalyticsService clickAnalyticsService;

    @MockitoBean
    private ClickCheckService clickCheckService;

    @MockitoBean
    private ScammerSignalService scammerSignalService;

    @MockitoBean
    private RedirectChainService redirectChainService;

    @MockitoBean
    private DnsFilterCheckService dnsFilterCheckService;

    @MockitoBean
    private ReservedAliasService reservedAliasService;

    @MockitoBean
    private BurstAlertService burstAlertService;

    @MockitoBean
    private DestinationChangeService destinationChangeService;

    @MockitoBean
    private LinkInspectionService linkInspectionService;

    @MockitoBean
    private CustomDomainRegistry customDomainRegistry;

    @MockitoBean
    private CustomDomainModeration customDomainModeration;

    @MockitoBean
    private SendingEmailService sendingEmailService;

    @MockitoBean
    private AuditLogService auditLogService;

    @MockitoBean
    private LinkStatsRepository linkStatsRepository;

    @MockitoBean
    private CacheManager cacheManager;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("delete from campaign_link");
        jdbcTemplate.update("delete from campaign");
        jdbcTemplate.update("delete from link_review");
        jdbcTemplate.update("delete from url");
        jdbcTemplate.update("delete from domain_rule");
        when(rateLimiter.tryAcquire(anyString(), anyInt(), any())).thenReturn(true);
        when(domainReputationService.lookup(anyString())).thenReturn(ReputationResult.none());
        when(domainAgeService.age(anyString())).thenAnswer(invocation -> ageOf(invocation.getArgument(0)));
        when(domainAgeService.registeredOn(anyString())).thenAnswer(invocation -> ageOf(invocation.getArgument(0)).registeredOn());
        when(domainAgeService.isYoung(anyString())).thenAnswer(invocation -> ageOf(invocation.getArgument(0)).registeredOn()
                .filter(date -> date.isAfter(today().minusDays(30))).isPresent());
        when(domainAgeService.records(any(), anyBoolean())).thenReturn(Map.of());
        when(suspiciousUrlService.findReasons(anyString())).thenAnswer(invocation -> invocation.<String>getArgument(0).contains(".shop/")
                ? List.of("high-risk domain ending .shop")
                : List.of());
        when(redisBurstCounter.recordUnderKey(anyString(), anyString(), any(), any())).thenAnswer(invocation -> {
            final var members = counted.computeIfAbsent(invocation.getArgument(0), key -> new LinkedHashSet<>());
            members.add(invocation.getArgument(1));
            return List.copyOf(members);
        });
        when(taskScheduler.schedule(any(Runnable.class), any(Instant.class))).thenAnswer(invocation -> {
            if (invocation.<Instant>getArgument(1).isAfter(Instant.now().plusSeconds(240))) {
                laterChecks.add(invocation.getArgument(0));
            }
            return null;
        });
    }

    @Test
    void theWaveOf27DecemberIsHeldFromTheFirstAdminBlockOn() {
        registry.put(SHOP, DomainAge.failed());
        registry.put(ROVER, DomainAge.registered(today().minusDays(5)));

        final var link905 = create("https://payreceive.shop/i-YmdSmJmBCOvR/");
        assertThat(link(link905)).extracting(Url::isActive, Url::isWarningPage).containsExactly(true, true);
        assertThat(openReasons(link905)).isEqualTo("domain age lookup failed\nhigh-risk domain ending .shop");

        final var link906 = create("https://rover.usercontinue.help/uJWcXPLSnB");
        assertThat(link(link906)).extracting(Url::isActive, Url::isWarningPage).containsExactly(true, true);
        moderationService.resolveReview(link906, ReviewAction.BLOCK_LINK, null, ADMIN, "admin");

        final var link907 = create("https://rover.usercontinue.help/kQmZ81");
        assertThat(link(link907)).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail)
                .containsExactly(false, BlockReason.CAMPAIGN, "usercontinue.help");
        final var link908 = create("https://rover.usercontinue.help/pl2/verify?id=7");
        assertThat(link(link908)).extracting(Url::isActive, Url::getBlockReason).containsExactly(false, BlockReason.CAMPAIGN);
        assertThat(events.stream(DomainHeld.class)).singleElement()
                .extracting(DomainHeld::domain, DomainHeld::afterBlock, DomainHeld::holding).containsExactly("usercontinue.help", true, true);

        registry.put(SHOP, DomainAge.registered(today()));
        runLaterChecks();
        assertThat(openReasons(link905)).contains("domain registered in the last 30 days");
        final var link909 = create("https://payreceive.shop/other");
        assertThat(link(link909)).extracting(Url::isActive, Url::isWarningPage).containsExactly(true, true);
        assertThat(openReasons(link909)).contains("domain registered in the last 30 days");
    }

    @Test
    void theThirdLinkToANewDomainHoldsItsEarlierLinksToo() {
        registry.put(SHOP, DomainAge.registered(today()));

        final var first = create("https://payreceive.shop/a");
        final var second = create("https://payreceive.shop/b");
        assertThat(link(first).isActive()).isTrue();
        final var third = create("https://payreceive.shop/c");
        final var fourth = create("https://payreceive.shop/d");

        assertThat(List.of(first, second, third, fourth)).allSatisfy(id ->
                assertThat(link(id)).extracting(Url::isActive, Url::getBlockReason).containsExactly(false, BlockReason.CAMPAIGN));
    }

    @Test
    void allowingTheDomainRestoresItsLinksAndHoldsNoMore() {
        registry.put(SHOP, DomainAge.registered(today()));
        final var held = List.of(create("https://payreceive.shop/a"), create("https://payreceive.shop/b"), create("https://payreceive.shop/c"));
        final var campaignId = jdbcTemplate.queryForObject("select id from campaign where path = ?", Long.class, SHOP);

        assertThat(campaignService.allow(campaignId, ADMIN)).isEqualTo(3);
        final var next = create("https://payreceive.shop/d");

        assertThat(held).allSatisfy(id -> assertThat(link(id).isActive()).isTrue());
        assertThat(link(next).isActive()).isTrue();
    }

    @Test
    void anOldDomainWhoseLookupFailedLosesTheWarningPageOnceItsAgeIsFound() {
        registry.put(SHOP, DomainAge.failed());
        final var link = create("https://payreceive.shop/catalogue");
        assertThat(link(link).isWarningPage()).isTrue();

        registry.put(SHOP, DomainAge.registered(today().minusYears(6)));
        runLaterChecks();

        assertThat(link(link)).extracting(Url::isActive, Url::isWarningPage).containsExactly(true, false);
        assertThat(jdbcTemplate.queryForObject("select count(*) from link_review where resolved_at is null", Long.class)).isZero();
    }

    private long create(final String longUrl) {
        return urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(longUrl).build(), "203.0.113.7", CreatedVia.WEB).id();
    }

    private Url link(final long id) {
        return urlRepository.findById(id).orElseThrow();
    }

    private String openReasons(final long urlId) {
        return jdbcTemplate.queryForObject("select reasons from link_review where url_id = ? and resolved_at is null", String.class, urlId);
    }

    private void runLaterChecks() {
        final var due = List.copyOf(laterChecks);
        laterChecks.clear();
        due.forEach(Runnable::run);
    }

    private DomainAge ageOf(final String host) {
        return registry.getOrDefault(host, DomainAge.unknown());
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = Url.class)
    @EnableJpaRepositories(
            basePackageClasses = UrlRepository.class,
            includeFilters = @ComponentScan.Filter(
                    type = FilterType.ASSIGNABLE_TYPE,
                    classes = {UrlRepository.class, UserRepository.class, CustomDomainRepository.class, DomainRuleRepository.class,
                            BlocklistSourceRepository.class, LinkReviewRepository.class, CampaignRepository.class, CampaignLinkRepository.class,
                            ReportedDomainRepository.class}))
    @Import({
            DefaultSettingsTestConfiguration.class,
            HumanCheckTestConfiguration.class,
            SignInFormCheckTestConfiguration.class,
            AppConfiguration.class,
            JacksonConfiguration.class,
            ClockConfiguration.class,
            AnalyticsDays.class,
            DefaultUrlService.class,
            DefaultUrlValidator.class,
            DefaultLinkCheckService.class,
            DefaultCampaignService.class,
            DefaultModerationService.class,
            DefaultReviewQueueService.class,
            ReviewWarningPage.class,
            AnonymousLinkSignals.class,
            RandomLookingLabels.class,
            DomainAgeRetry.class,
            AliasRules.class,
            UrlCache.class,
            DestinationCheckRepository.class,
            CreateUrlToUrlConverter.class,
            UrlToPeekUrlConverter.class,
            UrlUpdateDtoToUrlConverter.class
    })
    static class TestApplication {
    }

}
