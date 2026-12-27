package cc.hrva.urlshortener.service;

import cc.hrva.urlshortener.service.dnsfilter.DnsFilterCheckService;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.scheduling.TaskScheduler;
import tools.jackson.databind.ObjectMapper;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.DataException;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.AnnotationCacheOperationSource;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.cache.interceptor.CacheInterceptor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import cc.hrva.urlshortener.configuration.AsyncExecutorConfiguration;
import cc.hrva.urlshortener.configuration.properties.AppProperties;
import cc.hrva.urlshortener.controller.LinkUnavailableView;
import cc.hrva.urlshortener.controller.LinkWarningTemplates;
import cc.hrva.urlshortener.controller.LinkWarningView;
import cc.hrva.urlshortener.converter.CreateUrlToUrlConverter;
import cc.hrva.urlshortener.converter.UrlToPeekUrlConverter;
import cc.hrva.urlshortener.converter.UrlUpdateDtoToUrlConverter;
import cc.hrva.urlshortener.dto.ClickRequest;
import cc.hrva.urlshortener.dto.CreateUrlDto;
import cc.hrva.urlshortener.dto.DomainRef;
import cc.hrva.urlshortener.dto.LinkVerdict;
import cc.hrva.urlshortener.dto.LinkVerdict.Outcome;
import cc.hrva.urlshortener.dto.UrlResponse;
import cc.hrva.urlshortener.service.campaign.UrlShape;
import cc.hrva.urlshortener.service.campaign.UrlShapes;
import cc.hrva.urlshortener.service.linksignal.AnonymousLinkSignals;
import cc.hrva.urlshortener.service.linksignal.DomainAgeRetry;
import cc.hrva.urlshortener.service.linksignal.RandomLookingLabels;
import cc.hrva.urlshortener.dto.DestinationHealth;
import cc.hrva.urlshortener.dto.UrlSearchDto;
import cc.hrva.urlshortener.dto.UrlUpdateDto;
import cc.hrva.urlshortener.dto.stats.CacheStats;
import cc.hrva.urlshortener.exception.ApiException;
import cc.hrva.urlshortener.exception.ApiKeyNotFoundException;
import cc.hrva.urlshortener.exception.DestinationChangeRefusedException;
import cc.hrva.urlshortener.exception.FieldValidationException;
import cc.hrva.urlshortener.exception.HumanCheckUnavailableException;
import cc.hrva.urlshortener.exception.InvalidApiKeyException;
import cc.hrva.urlshortener.exception.InvalidSortException;
import cc.hrva.urlshortener.exception.NoAuthorizationException;
import cc.hrva.urlshortener.exception.RateLimitExceededException;
import cc.hrva.urlshortener.exception.ShortUrlAlreadyExistsException;
import cc.hrva.urlshortener.exception.UrlNotFoundException;
import cc.hrva.urlshortener.exception.UrlValidationException;
import cc.hrva.urlshortener.model.ApiKey;
import cc.hrva.urlshortener.model.CustomDomain;
import cc.hrva.urlshortener.model.PeekUrl;
import cc.hrva.urlshortener.model.Url;
import cc.hrva.urlshortener.model.User;
import cc.hrva.urlshortener.model.codebook.Authorities;
import cc.hrva.urlshortener.model.enums.BlockReason;
import cc.hrva.urlshortener.model.enums.CreatedVia;
import cc.hrva.urlshortener.model.enums.CustomDomainStatus;
import cc.hrva.urlshortener.model.enums.ReviewResolution;
import cc.hrva.urlshortener.repository.CustomDomainRepository;
import cc.hrva.urlshortener.repository.DestinationCheckRepository;
import cc.hrva.urlshortener.repository.UrlRepository;
import cc.hrva.urlshortener.service.blocklist.HostListing;
import cc.hrva.urlshortener.service.blocklist.HostListing.BrandSite;
import cc.hrva.urlshortener.service.blocklist.HostLists;
import cc.hrva.urlshortener.service.burst.CreatedLink;
import cc.hrva.urlshortener.service.domain.CustomDomainRegistry;
import cc.hrva.urlshortener.service.domain.DomainRoute;
import cc.hrva.urlshortener.service.domain.UrlCache;
import cc.hrva.urlshortener.service.alias.AliasRules;
import cc.hrva.urlshortener.service.impl.DefaultSettingsService;
import cc.hrva.urlshortener.service.impl.DefaultSignInFormCheckService;
import cc.hrva.urlshortener.service.impl.DefaultSuspiciousUrlService;
import cc.hrva.urlshortener.service.impl.DefaultUrlService;
import cc.hrva.urlshortener.service.inspection.LinkInspectionService;
import cc.hrva.urlshortener.service.ratelimit.RateLimiter;
import cc.hrva.urlshortener.service.ratelimit.RateLimiterUnavailableException;
import cc.hrva.urlshortener.exception.ServiceBusyException;
import cc.hrva.urlshortener.service.rdap.DomainAge;
import cc.hrva.urlshortener.service.settings.SettingKey;
import cc.hrva.urlshortener.service.settings.SettingsServiceFixtures;
import cc.hrva.urlshortener.service.signin.NewAccounts;
import cc.hrva.urlshortener.util.ReviewReasons;
import cc.hrva.urlshortener.validator.ApiKeyValidator;
import cc.hrva.urlshortener.validator.UrlValidator;
import cc.hrva.urlshortener.validator.impl.DefaultUrlValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.view.RedirectView;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UrlServiceTest {

    private static final String BLOCKLIST_REFUSAL = "This destination is on a blocklist and can't be shortened. If you think that's a mistake, write to support@hrva.cc.";
    private static final String OWN_LINK_REFUSAL = "Links to hrva.cc can't be shortened again. Use the final destination instead.";
    private static final List<String> YOUNG_DOMAIN = List.of("domain registered in the last 30 days");
    private static final String CAMPAIGN_LINK = "https://ll.omaehhm.com/wqamhcsom/?r=plfN8D&t=1793210826";
    private static final String FRONTEND = "https://hrva.cc";
    private static final String CLIENT_IP = "203.0.113.7";
    private static final ClickRequest CLICK = ClickRequest.of(CLIENT_IP, "UA", "https://t.co/x", "HR");
    private static final User OWNER = User.builder().id(42L).email("ana@hrva.cc").build();
    private static final String CREATE_LIMIT_REFUSAL = "You've created a lot of links in a short time. Try again in an hour.";
    private static final String BLOCKED_WHILE_EDITING = "This link was blocked while you were editing it. Reload and try again.";
    private static final DomainRoute GO = new DomainRoute(7L, "go.example.com", CustomDomainStatus.ACTIVE, true);
    private static final String DOMAIN_REFUSAL = "Choose one of your active domains, or leave it empty for hrva.cc.";
    private static final String DOMAIN_OFF = "This link's domain isn't active, so the link can't be turned on.";
    private static final String CUSTOM_ALIASES_OFF = "Custom aliases are turned off right now.";
    private static final String HUMAN_CHECK_TOKEN = "XXXX.DUMMY.TOKEN.XXXX";
    private static final String HUMAN_CHECK_REFUSAL = "Complete the check and try again.";
    private static final String HUMAN_CHECK_UNAVAILABLE = "We couldn't run the check. Try again in a minute.";
    private static final RandomLookingLabels RANDOM_LOOKING_LABELS = new RandomLookingLabels();
    private static final LocalDate REGISTERED_LONG_AGO = LocalDate.of(2010, 1, 1);
    private static final String RANDOM_LINK = "https://xdvqnxj.com/login";
    private static final String LIMITED_LINK = "https://example.com/limits";
    private static final String SHOP_LINK = "https://payreceive.shop/i-YmdSmJmBCOvR/";
    private static final String REAL_LINK = "https://www.jutarnji.hr/vijesti";
    private static final String RANDOM_LOOKING_DOMAIN = "Random-looking domain";

    private UrlService urlService;

    private final DefaultSettingsService settingsService = SettingsServiceFixtures.defaults(new AppProperties());

    private final PlatformTransactionManager withoutTransactions = org.mockito.Mockito.mock(PlatformTransactionManager.class);

    @Mock
    private UrlRepository urlRepository;

    @Mock
    private ApiKeyService apiKeyService;

    @Mock
    private UserService userService;

    @Mock
    private UrlValidator urlValidator;

    @Mock
    private ApiKeyValidator apiKeyValidator;

    @Mock
    private AppProperties appProperties;

    @Mock
    private UrlUpdateDtoToUrlConverter urlUpdateDtoToUrlConverter;

    @Mock
    private ClickAnalyticsService clickAnalyticsService;

    @Mock
    private CreateUrlToUrlConverter createUrlToUrlConverter;

    @Mock
    private UrlToPeekUrlConverter urlToPeekUrlConverter;

    @Mock
    private CacheManager cacheManager;

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private MeterRegistry meterRegistry;

    @Mock
    private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;

    @Mock
    private SafeBrowsingService safeBrowsingService;

    @Mock
    private SuspiciousUrlService suspiciousUrlService;

    @Mock
    private RateLimiter rateLimiter;

    @Mock
    private ReviewQueueService reviewQueueService;

    @Mock
    private LinkCheckService linkCheckService;

    @Mock
    private ClickCheckService clickCheckService;

    @Mock
    private ScammerSignalService scammerSignalService;

    @Mock
    private RedirectChainService redirectChainService;

    @Mock
    private DnsFilterCheckService dnsFilterCheckService;

    @Mock
    private ReservedAliasService reservedAliasService;

    @Mock
    private BurstAlertService burstAlertService;

    @Mock
    private DestinationCheckRepository destinationCheckRepository;

    @Mock
    private CustomDomainRegistry customDomainRegistry;

    @Mock
    private CustomDomainRepository customDomainRepository;

    @Mock
    private CampaignService campaignService;

    @Mock
    private DomainAgeService domainAgeService;

    @Mock
    private HumanCheckService humanCheckService;

    @Mock
    private SignInFormCheckService signInFormCheckService;

    @Mock
    private DestinationChangeService destinationChangeService;

    @Mock
    private LinkInspectionService linkInspectionService;

    @Mock
    private NewAccounts newAccounts;

    @Mock
    private ModerationService moderationService;

    @Mock
    private HostLists hostLists;

    @Mock
    private DomainAgeRetry domainAgeRetry;

    private AnonymousLinkSignals anonymousLinkSignals;

    private AliasRules aliasRules;

    private UrlCache urlCache;

    @BeforeEach
    void setUp() {
        urlCache = new UrlCache(cacheManager, mock(TaskScheduler.class), Clock.systemUTC());
        aliasRules = new AliasRules(settingsService, reservedAliasService, suspiciousUrlService, urlRepository);
        org.mockito.Mockito.lenient().when(rateLimiter.tryAcquire(any(), org.mockito.ArgumentMatchers.anyInt(), any())).thenReturn(true);
        org.mockito.Mockito.lenient().when(customDomainRepository.findStatusForUpdate(anyLong())).thenReturn(Optional.of("ACTIVE"));
        org.mockito.Mockito.lenient().when(urlValidator.checkIfLongUrlIsNotBlocklisted(any())).thenReturn(LinkVerdict.clean());
        org.mockito.Mockito.lenient().when(urlValidator.checkIfDestinationNotBlocked(any())).thenReturn(LinkVerdict.clean());
        org.mockito.Mockito.lenient().when(urlValidator.destinationVerdict(any())).thenReturn(LinkVerdict.clean());
        org.mockito.Mockito.lenient().when(clickCheckService.mayRedirect(org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn(true);
        org.mockito.Mockito.lenient().when(domainAgeService.age(any())).thenReturn(DomainAge.registered(REGISTERED_LONG_AGO));
        anonymousLinkSignals = new AnonymousLinkSignals(RANDOM_LOOKING_LABELS, domainAgeService, suspiciousUrlService, settingsService, Clock.systemUTC());
        this.urlService = new DefaultUrlService(
                userService,
                urlValidator,
                apiKeyService,
                urlRepository,
                appProperties,
                apiKeyValidator,
                clickAnalyticsService,
                urlToPeekUrlConverter,
                createUrlToUrlConverter,
                urlUpdateDtoToUrlConverter,
                urlCache,
                objectMapper,
                meterRegistry,
                passwordEncoder,
                suspiciousUrlService,
                rateLimiter,
                reviewQueueService,
                scammerSignalService,
                clickCheckService,
                redirectChainService,
                dnsFilterCheckService,
                TransactionOperations.withoutTransaction(),
                reservedAliasService,
                burstAlertService,
                destinationCheckRepository,
                customDomainRegistry,
                customDomainRepository,
                campaignService,
                settingsService,
                withoutTransactions,
                anonymousLinkSignals, domainAgeRetry, LinkWarningTemplates.engine(), humanCheckService, signInFormCheckService,
                destinationChangeService, linkInspectionService, newAccounts, moderationService, aliasRules);
    }

    @Test
    void generatedAliasesLeaveOutCharactersThatLookAlike() {
        final var aliases = IntStream.range(0, 2000).mapToObj(attempt -> urlService.generateShortUrl(8L)).toList();

        assertThat(aliases).allSatisfy(alias -> assertThat(alias).hasSize(8).matches("[A-HJ-NP-Za-km-z2-9]+"));
        assertThat(String.join("", aliases).chars().distinct().count()).isEqualTo(57);
    }

    @Test
    void csvHasADomainColumn() {
        final var owner = User.builder().id(1L).email("ana@example.com").build();
        final var created = LocalDateTime.of(2026, 10, 20, 9, 30);
        final var domain = CustomDomain.builder().id(7L).hostname("go.example.com").build();
        when(userService.getUserFromToken()).thenReturn(owner);
        when(urlRepository.findAllByOwner(owner, org.springframework.data.domain.Pageable.unpaged())).thenReturn(new PageImpl<>(List.of(
                Url.builder().shortUrl("menu").longUrl("https://example.com/menu,today").visits(3L).createDate(created).active(true).domain(domain).build(),
                Url.builder().shortUrl("shop").longUrl("https://example.com/shop").visits(0L).visitLimit(5L).createDate(created)
                        .expirationDate(LocalDateTime.of(2026, 12, 31, 23, 59, 59)).active(false).build())));

        final var csv = new String(urlService.exportMyUrlsAsCsv(null), java.nio.charset.StandardCharsets.UTF_8);

        assertThat(csv.lines()).containsExactly(
                "Short URL,Domain,Long URL,Visits,Visit Limit,Created,Expires,Active",
                "menu,go.example.com,\"https://example.com/menu,today\",3,0,2026-10-20T09:30:00Z,,true",
                "shop,,https://example.com/shop,0,5,2026-10-20T09:30:00Z,2026-12-31T23:59:59Z,false");
    }

    @Test
    void updateRefusesCallersWhoAreNeitherOwnerNorAdminBeforeChangingAnything() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com").build();
        final var update = UrlUpdateDto.builder().id(7L).password("locked").visitLimit(1L).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        org.mockito.Mockito.doThrow(new NoAuthorizationException("You don't have authorization for this action"))
                .when(urlValidator).verifyUserAdminOrOwner(url);

        assertThatThrownBy(() -> urlService.updateUrl(update, null))
                .isInstanceOf(NoAuthorizationException.class);

        verify(urlUpdateDtoToUrlConverter, never()).convert(any());
        verify(urlRepository, never()).save(any());
    }

    @Test
    void updateChecksOwnershipThenAppliesTheChanges() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).visitLimit(10L).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(url);
        when(urlRepository.save(url)).thenReturn(url);

        urlService.updateUrl(update, null);

        final var order = inOrder(urlValidator, urlUpdateDtoToUrlConverter);
        order.verify(urlValidator).verifyUserAdminOrOwner(url);
        order.verify(urlUpdateDtoToUrlConverter).convert(update);
    }

    @Test
    void aDestinationChangeTheEditorCantMakeIsRefusedBeforeAnyCheckOrCount() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://new.example").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://new.example").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        org.mockito.Mockito.doThrow(new DestinationChangeRefusedException("You can't change where this link points yet. Verify your email.", List.of()))
                .when(destinationChangeService).requireAllowed(eq(url), any());

        assertThatThrownBy(() -> urlService.updateUrl(update, null))
                .isInstanceOf(DestinationChangeRefusedException.class);

        verify(urlValidator, never()).checkIfLongUrlIsValid(any());
        verify(destinationChangeService, never()).countChange(any(), any());
        verify(urlRepository, never()).save(any());
        verify(destinationChangeService, never()).record(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void adminDestinationChangeIsValidatedLikeANewLink() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://new.example").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://new.example").visits(0L).active(true).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlRepository.save(url)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(admin());

        final var result = urlService.updateUrl(update, null);

        assertThat(result.longUrl()).isEqualTo("https://new.example");
        final var order = inOrder(urlValidator, destinationChangeService, urlRepository, burstAlertService);
        order.verify(destinationChangeService).requireAllowed(eq(url), any());
        order.verify(urlValidator).longUrlInUrl(changed);
        order.verify(urlValidator).checkIfLongUrlIsValid(changed);
        order.verify(urlValidator).checkIfLongUrlIsNotOwnLink(changed);
        order.verify(urlValidator).destinationVerdict(changed);
        order.verify(destinationChangeService).countChange(eq(url), any());
        order.verify(urlRepository).save(url);
        order.verify(destinationChangeService).record(eq(url), eq("https://old.example"), any(), eq(false));
        order.verify(burstAlertService).linkCreated(any());
        verify(reviewQueueService).resolveOpen(url, ReviewResolution.DESTINATION_CHANGED, "system");
        verify(reviewQueueService, never()).flag(any(), any());
    }

    @Test
    void editingTheDestinationClearsDeadState() {
        final var deadSince = LocalDateTime.of(2026, 10, 20, 2, 11);
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true)
                .destinationDeadSince(deadSince).destinationLastStatus("404").destinationFailStreak(4).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://new.example").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://new.example").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlRepository.save(url)).thenReturn(url);

        final var result = urlService.updateUrl(update, null);

        final var order = inOrder(urlRepository, destinationCheckRepository);
        order.verify(urlRepository).save(url);
        order.verify(destinationCheckRepository).reset(7L);
        assertThat(result.destinationHealth()).isNull();
    }

    @Test
    void repointingALinkDropsItsInspection() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://new.example").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://new.example").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlRepository.save(url)).thenReturn(url);

        urlService.updateUrl(update, null);

        final var order = inOrder(urlRepository, linkInspectionService, reviewQueueService);
        order.verify(urlRepository).save(url);
        order.verify(linkInspectionService).dropFor(7L);
        order.verify(reviewQueueService).resolveOpen(url, ReviewResolution.DESTINATION_CHANGED, "system");
    }

    @Test
    void anOwnerRepointingALinkInReviewGetsItInspectedAgain() {
        final var owner = User.builder().id(11L).build();
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).owner(owner).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://new.example").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://new.example").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(owner);
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlRepository.save(url)).thenReturn(url);

        urlService.updateUrl(update, null);

        final var order = inOrder(urlRepository, linkInspectionService, reviewQueueService);
        order.verify(urlRepository).save(url);
        order.verify(linkInspectionService).dropFor(7L);
        order.verify(reviewQueueService).inspectAgainIfOpen(url);
        verify(reviewQueueService, never()).resolveOpen(any(), any(), any());
    }

    @Test
    void anAdminRepointClosesTheReviewInsteadOfInspectingAgain() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://new.example").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://new.example").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlRepository.save(url)).thenReturn(url);

        urlService.updateUrl(update, null);

        verify(reviewQueueService, never()).inspectAgainIfOpen(any());
    }

    @Test
    void anEditThatKeepsTheDestinationKeepsItsInspection() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://same.example").visitLimit(5L).build();
        final var edited = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visitLimit(5L).visits(0L).active(true).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(edited);
        when(urlRepository.save(url)).thenReturn(url);

        urlService.updateUrl(update, null);

        verifyNoInteractions(linkInspectionService);
    }

    @Test
    void keepingTheDestinationKeepsItsDeadState() {
        final var deadSince = LocalDateTime.of(2026, 10, 20, 2, 11);
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).active(true)
                .destinationDeadSince(deadSince).destinationLastStatus("410").build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://same.example").visitLimit(5L).build();
        final var edited = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visitLimit(5L).visits(0L).active(true).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(edited);
        when(urlRepository.save(url)).thenReturn(url);

        final var result = urlService.updateUrl(update, null);

        verify(destinationCheckRepository, never()).reset(anyLong());
        assertThat(result.destinationHealth()).isEqualTo(new DestinationHealth(deadSince, "410"));
    }

    @Test
    void theAdminListFiltersDeadDestinationsOnlyWhenAsked() {
        final var pageable = PageRequest.of(0, 20);
        final var search = new UrlSearchDto();
        search.setDeadDestination(true);
        when(urlRepository.findAll(any(Specification.class), eq(newestFirst(pageable)))).thenReturn(new PageImpl<>(List.of()));

        urlService.getAllUrls(pageable, search);

        final var captor = ArgumentCaptor.forClass(Specification.class);
        verify(urlRepository).findAll(captor.capture(), eq(newestFirst(pageable)));
        final var root = mock(Root.class, RETURNS_DEEP_STUBS);
        final var builder = mock(CriteriaBuilder.class, RETURNS_DEEP_STUBS);
        captor.getValue().toPredicate(root, mock(CriteriaQuery.class), builder);
        verify(root).get("destinationDeadSince");
        verify(root).get("active");

        search.setDeadDestination(false);
        when(urlRepository.findAll(newestFirst(pageable))).thenReturn(new PageImpl<>(List.of()));
        urlService.getAllUrls(pageable, search);
        verify(urlRepository).findAll(newestFirst(pageable));
    }

    @Test
    void aFlaggedNewDestinationIsSavedAndQueuedForReview() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://findfavoritedate.life/?u=f6yp608").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://findfavoritedate.life/?u=f6yp608").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(changed)).thenReturn(new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        when(urlRepository.save(url)).thenReturn(url);

        urlService.updateUrl(update, null);

        final var order = inOrder(urlRepository, reviewQueueService);
        order.verify(urlRepository).save(url);
        order.verify(reviewQueueService).flag(url, YOUNG_DOMAIN);
        verify(reviewQueueService, never()).resolveOpen(any(), any(), any());
        assertThat(url.getLongUrl()).isEqualTo("https://findfavoritedate.life/?u=f6yp608");
    }

    @Test
    void anAdminIsShownWhyTheChecksWouldRefuseADestinationAndNothingIsSaved() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://njuskaio.cam/a/MAUB3").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://njuskaio.cam/a/MAUB3").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlValidator.destinationVerdict(changed)).thenReturn(new LinkVerdict(Outcome.BLOCK, List.of("On the phishing list"), BlockReason.BLOCKLIST, null));

        assertThatThrownBy(() -> urlService.updateUrl(update, null))
                .isInstanceOf(cc.hrva.urlshortener.exception.DestinationNeedsConfirmationException.class)
                .hasMessage("The link checks would block this destination: On the phishing list.");

        verify(urlRepository, never()).save(any());
        verify(destinationChangeService, never()).record(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void anAdminRepointsToAListedShortenerWithoutConfirming() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://bit.ly/abc").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://bit.ly/abc").visits(0L).active(true).build();
        when(appProperties.getServerUrl()).thenReturn("https://hrva.cc");
        lenient().when(hostLists.lookup("bit.ly")).thenReturn(new HostListing(true, false, BrandSite.NOT_LISTED));
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlRepository.save(url)).thenReturn(url);
        when(linkCheckService.check("https://bit.ly/abc")).thenReturn(LinkVerdict.clean());

        assertThat(urlServiceWithRealLongUrlHandling().updateUrl(update, null).longUrl()).isEqualTo("https://bit.ly/abc");

        verify(urlRepository).save(url);
        verify(destinationChangeService).record(eq(url), eq("https://old.example"), any(), eq(false));
    }

    @Test
    void anAdminWhoConfirmsSavesTheDestinationMarkedAsForcedAndUnqueued() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://young.example").force(true).build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://young.example").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlRepository.save(url)).thenReturn(url);
        when(urlValidator.destinationVerdict(changed)).thenReturn(new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));

        assertThat(urlService.updateUrl(update, null).longUrl()).isEqualTo("https://young.example");

        verify(destinationChangeService).record(eq(url), eq("https://old.example"), any(), eq(true));
        verify(reviewQueueService, never()).flag(any(), any());
    }

    @Test
    void forceMeansNothingForAnOwner() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://njuskaio.cam/a/MAUB3").force(true).build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://njuskaio.cam/a/MAUB3").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(changed)).thenThrow(new UrlValidationException(BLOCKLIST_REFUSAL));

        assertThatThrownBy(() -> urlService.updateUrl(update, null)).hasMessage(BLOCKLIST_REFUSAL);

        verify(urlRepository, never()).save(any());
    }

    @Test
    void anOwnerCannotPointALinkAtABlocklistedDestination() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://njuskaio.cam/a/MAUB3").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://njuskaio.cam/a/MAUB3").visits(0L).active(true).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(changed)).thenThrow(new UrlValidationException(BLOCKLIST_REFUSAL));

        assertThatThrownBy(() -> urlService.updateUrl(update, null))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(BLOCKLIST_REFUSAL);

        verify(urlValidator, never()).checkIfUrlSafe(any());
        verify(urlRepository, never()).save(any());
        verify(reviewQueueService, never()).resolveOpen(any(), any(), any());
        verify(reviewQueueService, never()).flag(any(), any());
    }

    @Test
    void keepingTheSameDestinationDoesNotNeedAnAdmin() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://same.example").visitLimit(5L).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(url);
        when(urlRepository.save(url)).thenReturn(url);

        urlService.updateUrl(update, null);

        verify(destinationChangeService, never()).requireAllowed(any(), any());
        verify(destinationChangeService, never()).countChange(any(), any());
        verify(urlValidator, never()).checkIfLongUrlIsNotBlocklisted(any());
        verify(urlValidator, never()).checkIfUrlSafe(any());
        verify(reviewQueueService, never()).resolveOpen(any(), any(), any());
        verify(reviewQueueService, never()).flag(any(), any());
    }

    @Test
    void aBlockThatLandsWhileAnEditIsCheckedIsNeverUndone() {
        final var loaded = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://example.com/menu").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/menu").visits(0L).active(true).build();
        final var blockedMeanwhile = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(false)
                .blockReason(BlockReason.DOMAIN_RULE).blockDetail("old.example").blockedAt(LocalDateTime.of(2026, 10, 22, 9, 0)).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(loaded), Optional.of(blockedMeanwhile));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);

        assertThatThrownBy(() -> urlService.updateUrl(update, null))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(BLOCKED_WHILE_EDITING);

        verify(urlRepository, never()).save(any());
        verify(reviewQueueService, never()).resolveOpen(any(), any(), any());
        verify(reviewQueueService, never()).flag(any(), any());
        verify(redirectChainService, never()).checkLater(org.mockito.ArgumentMatchers.anyLong());
        assertThat(blockedMeanwhile.getLongUrl()).isEqualTo("https://old.example");
        assertThat(blockedMeanwhile.isActive()).isFalse();
    }

    @Test
    void anEditLandsOnTheLinkAsItIsNowAndNotOnTheCopyLoadedBeforeTheChecks() {
        final var loaded = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).visitLimit(10L).tags(Set.of("work")).password("s3cret").build();
        final var edited = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).active(true)
                .visitLimit(10L).tags(Set.of("work")).passwordHash("hash").build();
        final var current = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(3L).active(false).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(loaded), Optional.of(current));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(edited);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));

        urlService.updateUrl(update, null);

        final var order = inOrder(urlRepository);
        order.verify(urlRepository, times(2)).findById(7L);
        order.verify(urlRepository).save(current);
        assertThat(current)
                .extracting(Url::getVisitLimit, Url::getTags, Url::getPasswordHash, Url::isActive, Url::getVisits)
                .containsExactly(10L, Set.of("work"), "hash", false, 3L);
    }

    @Test
    void anEditOfALinkThatWasAlreadyBlockedKeepsItsBlock() {
        final var blockedAt = LocalDateTime.of(2026, 10, 22, 9, 0);
        final var loaded = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).active(false)
                .blockReason(BlockReason.ADMIN).blockedAt(blockedAt).build();
        final var current = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).active(false)
                .blockReason(BlockReason.ADMIN).blockedAt(blockedAt).build();
        final var update = UrlUpdateDto.builder().id(7L).tags(Set.of("work")).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(loaded), Optional.of(current));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenAnswer(invocation -> {
            loaded.setTags(Set.of("work"));
            return loaded;
        });
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));

        urlService.updateUrl(update, null);

        verify(urlRepository).save(current);
        assertThat(current)
                .extracting(Url::getTags, Url::isActive, Url::getBlockReason, Url::getBlockedAt)
                .containsExactly(Set.of("work"), false, BlockReason.ADMIN, blockedAt);
    }

    @Test
    void aBlockThatLandsWhileALinkIsReactivatedIsNeverUndone() {
        final var loaded = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/menu").visits(0L).active(false).build();
        final var blockedMeanwhile = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/menu").visits(0L).active(false)
                .threatType(cc.hrva.urlshortener.model.enums.ThreatType.MALWARE).blockReason(BlockReason.SAFE_BROWSING)
                .blockDetail("MALWARE").blockedAt(LocalDateTime.of(2026, 10, 22, 4, 31)).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(loaded), Optional.of(blockedMeanwhile));

        assertThatThrownBy(() -> urlService.activateUrl(7L))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(BLOCKED_WHILE_EDITING);

        verify(urlRepository, never()).save(any());
        assertThat(blockedMeanwhile)
                .extracting(Url::isActive, Url::getBlockReason, Url::getThreatType)
                .containsExactly(false, BlockReason.SAFE_BROWSING, cc.hrva.urlshortener.model.enums.ThreatType.MALWARE);
    }

    @Test
    void anAdminCanStillReactivateALinkWhoseBlockIsUnchangedSinceTheChecks() {
        final var blockedAt = LocalDateTime.of(2026, 10, 20, 2, 0);
        final var loaded = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/menu").visits(0L).active(false)
                .blockReason(BlockReason.BLOCKLIST).blockDetail("HaGeZi TIF medium").blockedAt(blockedAt).build();
        final var current = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/menu").visits(0L).active(false)
                .blockReason(BlockReason.BLOCKLIST).blockDetail("HaGeZi TIF medium").blockedAt(blockedAt).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(loaded), Optional.of(current));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));

        final var result = urlService.activateUrl(7L);

        verify(urlRepository).save(current);
        assertThat(result.active()).isTrue();
        assertThat(current)
                .extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail, Url::getBlockedAt)
                .containsExactly(true, null, null, null);
    }

    @Test
    void expiredLinksAreSwitchedOffByIdWithoutWritingBackLoadedCopies() {
        when(urlRepository.findExpiredActiveIds(any(LocalDateTime.class))).thenReturn(List.of(3L, 4L));
        when(urlRepository.deactivateIfActive(List.of(3L, 4L))).thenReturn(2);

        urlService.deactivateExpiredUrls();

        verify(urlRepository).deactivateIfActive(List.of(3L, 4L));
        verify(urlRepository, never()).save(any());
        verify(urlRepository, never()).saveAll(any());
    }

    @Test
    void nothingIsUpdatedWhenNoLinkHasExpired() {
        when(urlRepository.findExpiredActiveIds(any(LocalDateTime.class))).thenReturn(List.of());

        urlService.deactivateExpiredUrls();

        verify(urlRepository, never()).deactivateIfActive(any());
    }

    @Test
    void createChecksTheDestinationAfterTheShortenerRefusalAndBeforeSafeBrowsing() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        final var url = Url.builder().longUrl("https://example.com/menu").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(url)).thenReturn(persisted(url));

        urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        final var order = inOrder(urlValidator, urlRepository);
        order.verify(urlValidator).longUrlInUrl(url);
        order.verify(urlValidator).checkIfLongUrlIsValid(url);
        order.verify(urlValidator).checkIfLongUrlIsNotOwnLink(url);
        order.verify(urlValidator).checkIfLongUrlIsNotBlocklisted(url);
        order.verify(urlValidator).checkIfUrlSafe(url);
        order.verify(urlValidator).checkIfUrlExpirationDateIsInThePast(url);
        order.verify(urlRepository).save(url);
        verify(reviewQueueService, never()).flag(any(), any());
    }

    @Test
    void anOverlongDestinationNeverReachesTheLinkChecks() {
        final var overlong = "https://example.com/" + "a".repeat(UrlValidator.MAX_LONG_URL_LENGTH);
        final var createUrlDto = CreateUrlDto.builder().longUrl(overlong).build();
        final var created = Url.builder().longUrl(overlong).build();
        final var existing = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl(overlong).build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl(overlong).visits(0L).active(true).build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(created);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(existing));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        org.mockito.Mockito.doThrow(new UrlValidationException(UrlValidator.LONG_URL_TOO_LONG))
                .when(urlValidator).checkIfLongUrlIsValid(any());

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(UrlValidator.LONG_URL_TOO_LONG);
        assertThatThrownBy(() -> urlService.updateUrl(update, null))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(UrlValidator.LONG_URL_TOO_LONG);

        verify(urlValidator).checkIfLongUrlIsValid(created);
        verify(urlValidator).checkIfLongUrlIsValid(changed);
        verify(urlValidator, never()).checkIfLongUrlIsNotOwnLink(any());
        verify(urlValidator, never()).checkIfLongUrlIsNotBlocklisted(any());
        verify(urlValidator, never()).checkIfUrlSafe(any());
        verify(urlRepository, never()).save(any());
    }

    @Test
    void aFlaggedLinkIsSavedAndQueuedForReview() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://findfavoritedate.life/?u=f6yp608").build();
        final var url = Url.builder().longUrl("https://findfavoritedate.life/?u=f6yp608").build();
        final var saved = Url.builder().id(9L).longUrl("https://findfavoritedate.life/?u=f6yp608").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(url)).thenReturn(new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(url)).thenReturn(saved);

        urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        verify(reviewQueueService).flag(saved, YOUNG_DOMAIN);
    }

    @Test
    void aFlaggedAnonymousLinkIsSavedAndQueuedForReview() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://findfavoritedate.life/?u=f6yp608").build();
        final var url = Url.builder().longUrl("https://findfavoritedate.life/?u=f6yp608").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(url)).thenReturn(new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(url)).thenReturn(persisted(url));

        urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        final var order = inOrder(urlRepository, reviewQueueService);
        order.verify(urlRepository).save(url);
        order.verify(reviewQueueService).flag(url, YOUNG_DOMAIN);
    }

    @Test
    void aFlaggedLinkMadeWithAnApiKeyIsSavedAndQueuedForReview() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://findfavoritedate.life/?u=f6yp608").build();
        final var url = Url.builder().longUrl("https://findfavoritedate.life/?u=f6yp608").build();
        final var apiKey = ApiKey.builder().owner(User.builder().id(1L).build()).build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(url)).thenReturn(new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(apiKey);
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(url)).thenReturn(persisted(url));

        urlService.saveUrlWithApiKey(createUrlDto, "apikey", CreatedVia.API_KEY);

        final var order = inOrder(urlValidator, urlRepository, reviewQueueService);
        order.verify(urlValidator).checkIfLongUrlIsNotOwnLink(url);
        order.verify(urlValidator).checkIfLongUrlIsNotBlocklisted(url);
        order.verify(urlValidator).checkIfUrlSafe(url);
        order.verify(urlRepository).save(url);
        order.verify(reviewQueueService).flag(url, YOUNG_DOMAIN);
    }

    @Test
    void anAllowedLinkSkipsTheReviewButStillGoesThroughSafeBrowsing() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://github.com/HrvaLabs").build();
        final var url = Url.builder().longUrl("https://github.com/HrvaLabs").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(url))
                .thenReturn(new LinkVerdict(Outcome.ALLOWED, List.of("allowed domain github.com"), null, null));
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(url)).thenReturn(persisted(url));

        urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        verify(urlValidator).checkIfUrlSafe(url);
        verify(reviewQueueService, never()).flag(any(), any());
    }

    @Test
    void aBlocklistedDestinationIsRefusedBeforeSafeBrowsingAndNeverSaved() {
        final var service = urlServiceWithRealLongUrlHandling();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://njuskaio.cam/a/MAUB3").build();
        when(linkCheckService.check("https://njuskaio.cam/a/MAUB3")).thenReturn(blocked());

        assertThatThrownBy(() -> service.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(BLOCKLIST_REFUSAL);

        verify(safeBrowsingService, never()).checkUrlsForThreats(anyString());
        verify(urlRepository, never()).save(any(Url.class));
        verify(reviewQueueService, never()).flag(any(), any());
    }

    @Test
    void aBlocklistedDestinationSentWithAnApiKeyIsRefusedWithoutUsingTheKey() {
        final var service = urlServiceWithRealLongUrlHandling();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://njuskaio.cam/a/MAUB3").build();
        when(linkCheckService.check("https://njuskaio.cam/a/MAUB3")).thenReturn(blocked());
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(User.builder().id(1L).build()).build());

        assertThatThrownBy(() -> service.saveUrlWithApiKey(createUrlDto, "apikey", CreatedVia.API_KEY))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(BLOCKLIST_REFUSAL);

        verify(apiKeyService, never()).requireActive(any());
        verify(safeBrowsingService, never()).checkUrlsForThreats(anyString());
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void theLinkCheckRunsBeforeTheTransactionThatSavesASignedInUsersLink() {
        final var checkedInTransaction = new AtomicReference<Boolean>();
        final var savedInTransaction = new AtomicReference<Boolean>();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        recordTransactionDuringCheck("https://example.com/menu", checkedInTransaction);
        recordTransactionDuringSave(savedInTransaction);

        transactionalUrlService().saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(checkedInTransaction).hasValue(false);
        assertThat(savedInTransaction).hasValue(true);
    }

    @Test
    void theLinkCheckRunsBeforeTheTransactionThatSavesAnAnonymousLink() {
        final var checkedInTransaction = new AtomicReference<Boolean>();
        final var savedInTransaction = new AtomicReference<Boolean>();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        recordTransactionDuringCheck("https://example.com/menu", checkedInTransaction);
        recordTransactionDuringSave(savedInTransaction);

        transactionalUrlService().saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(checkedInTransaction).hasValue(false);
        assertThat(savedInTransaction).hasValue(true);
    }

    @Test
    void theLinkCheckRunsBeforeTheTransactionThatSavesALinkMadeWithAnApiKey() {
        final var checkedInTransaction = new AtomicReference<Boolean>();
        final var savedInTransaction = new AtomicReference<Boolean>();
        final var keyUsedInTransaction = new AtomicReference<Boolean>();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(User.builder().id(1L).build()).build());
        org.mockito.Mockito.doAnswer(invocation -> {
            keyUsedInTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        }).when(apiKeyService).requireActive(any());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        recordTransactionDuringCheck("https://example.com/menu", checkedInTransaction);
        recordTransactionDuringSave(savedInTransaction);

        transactionalUrlService().saveUrlWithApiKey(createUrlDto, "apikey", CreatedVia.API_KEY);

        assertThat(checkedInTransaction).hasValue(false);
        assertThat(savedInTransaction).hasValue(true);
        assertThat(keyUsedInTransaction).hasValue(true);
    }

    @Test
    void theReviewIsQueuedInsideTheTransactionThatSavesTheLink() {
        final var queuedInTransaction = new AtomicReference<Boolean>();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://findfavoritedate.life/?u=f6yp608").build();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(linkCheckService.check("https://findfavoritedate.life/?u=f6yp608")).thenReturn(new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> persisted(invocation.getArgument(0)));
        org.mockito.Mockito.doAnswer(invocation -> {
            queuedInTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        }).when(reviewQueueService).flag(any(), any());

        transactionalUrlService().saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(queuedInTransaction).hasValue(true);
    }

    @Test
    void anOwnersNewDestinationIsQueuedInsideTheTransactionThatSavesItAndOpenReportsStayOpen() {
        final var queuedInTransaction = new AtomicReference<Boolean>();
        final var owner = User.builder().id(1L).build();
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").owner(owner).visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://findfavoritedate.life/?u=f6yp608").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://findfavoritedate.life/?u=f6yp608").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(owner);
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(linkCheckService.check("https://findfavoritedate.life/?u=f6yp608")).thenReturn(new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));
        org.mockito.Mockito.doAnswer(invocation -> {
            queuedInTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        }).when(reviewQueueService).flag(any(), any());

        transactionalUrlService().updateUrl(update, null);

        verify(reviewQueueService, never()).resolveOpen(any(), any(), any());
        assertThat(queuedInTransaction).hasValue(true);
    }

    @Test
    void aSignedInUsersNewLinkHasItsRedirectsCheckedInTheBackgroundOnceItIsCommitted() {
        final var checkedInTransaction = new AtomicReference<Boolean>();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> persisted(invocation.getArgument(0)));
        when(linkCheckService.check("https://example.com/menu")).thenReturn(LinkVerdict.clean());
        recordTransactionDuringChainCheck(1L, checkedInTransaction);

        transactionalUrlService().saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(checkedInTransaction).hasValue(false);
    }

    @Test
    void anAnonymousLinkHasItsRedirectsCheckedInTheBackgroundOnceItIsCommitted() {
        final var checkedInTransaction = new AtomicReference<Boolean>();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> persisted(invocation.getArgument(0)));
        when(linkCheckService.check("https://example.com/menu")).thenReturn(LinkVerdict.clean());
        recordTransactionDuringChainCheck(1L, checkedInTransaction);

        transactionalUrlService().saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(checkedInTransaction).hasValue(false);
    }

    @Test
    void aLinkMadeWithAnApiKeyHasItsRedirectsCheckedInTheBackgroundOnceItIsCommitted() {
        final var checkedInTransaction = new AtomicReference<Boolean>();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(User.builder().id(1L).build()).build());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> persisted(invocation.getArgument(0)));
        when(linkCheckService.check("https://example.com/menu")).thenReturn(LinkVerdict.clean());
        recordTransactionDuringChainCheck(1L, checkedInTransaction);

        transactionalUrlService().saveUrlWithApiKey(createUrlDto, "apikey", CreatedVia.API_KEY);

        assertThat(checkedInTransaction).hasValue(false);
    }

    @Test
    void aNewDestinationForgetsTheOldChainAndHasItsRedirectsCheckedOnceItIsCommitted() {
        final var checkedInTransaction = new AtomicReference<Boolean>();
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true)
                .finalUrl("https://old-landing.example/").redirectChain("https://old.example\nhttps://old-landing.example/")
                .chainCheckedAt(LocalDateTime.of(2026, 10, 20, 4, 30)).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://example.com/menu").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/menu").visits(0L).active(true)
                .finalUrl("https://old-landing.example/").redirectChain("https://old.example\nhttps://old-landing.example/")
                .chainCheckedAt(LocalDateTime.of(2026, 10, 20, 4, 30)).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(linkCheckService.check("https://example.com/menu")).thenReturn(LinkVerdict.clean());
        recordTransactionDuringChainCheck(7L, checkedInTransaction);

        transactionalUrlService().updateUrl(update, null);

        assertThat(checkedInTransaction).hasValue(false);
        assertThat(url.getLongUrl()).isEqualTo("https://example.com/menu");
        assertThat(url.getFinalUrl()).isNull();
        assertThat(url.getRedirectChain()).isNull();
        assertThat(url.getChainCheckedAt()).isNull();
    }

    @Test
    void aChangedDestinationClearsViaShortener() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://bit.ly/old").visits(0L).active(true).viaShortener(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://example.com/menu").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/menu").visits(0L).active(true).viaShortener(true).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));

        urlService.updateUrl(update, null);

        assertThat(url.isViaShortener()).isFalse();
    }

    @Test
    void keepingTheDestinationKeepsTheChainAndChecksNoRedirects() {
        final var checkedAt = LocalDateTime.of(2026, 10, 20, 4, 30);
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).active(true)
                .finalUrl("https://landing.example/").redirectChain("https://same.example\nhttps://landing.example/").chainCheckedAt(checkedAt).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://same.example").visitLimit(5L).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(url);
        when(urlRepository.save(url)).thenReturn(url);

        urlService.updateUrl(update, null);

        verify(redirectChainService, never()).checkLater(org.mockito.ArgumentMatchers.anyLong());
        assertThat(url.getFinalUrl()).isEqualTo("https://landing.example/");
        assertThat(url.getRedirectChain()).isEqualTo("https://same.example\nhttps://landing.example/");
        assertThat(url.getChainCheckedAt()).isEqualTo(checkedAt);
    }

    @Test
    void aRedirectCheckThatCannotBeScheduledNeverFailsTheCommittedLink() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        final var url = Url.builder().longUrl("https://example.com/menu").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(url)).thenReturn(persisted(url));
        org.mockito.Mockito.doThrow(new org.springframework.core.task.TaskRejectedException("executor is shutting down"))
                .when(redirectChainService).checkLater(1L);

        final var result = urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(result.id()).isEqualTo(1L);
    }

    @Test
    void aRefusedLinkHasNoRedirectsChecked() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://njuskaio.cam/a/MAUB3").build();
        final var url = Url.builder().longUrl("https://njuskaio.cam/a/MAUB3").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(url)).thenThrow(new UrlValidationException(BLOCKLIST_REFUSAL));

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB)).isInstanceOf(UrlValidationException.class);

        verify(redirectChainService, never()).checkLater(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void aSignedInLinkIsReportedToTheBurstCheck() {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(7L).build());

        urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB);

        verify(burstAlertService).linkCreated(new CreatedLink(1L, "https://example.com/0", "user:7", Outcome.CLEAN));
    }

    @Test
    void aSignedInLinkWithoutAClientIpIsReportedAsItsAccount() {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(7L).build());

        urlService.saveUrlRouting(link(0), null, CreatedVia.MCP);

        verify(burstAlertService).linkCreated(new CreatedLink(1L, "https://example.com/0", "user:7", Outcome.CLEAN));
    }

    @Test
    void anAnonymousLinkIsReportedWithItsHashedNetwork() {
        stubLinkCreation();

        urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB);

        final var reported = org.mockito.ArgumentCaptor.forClass(CreatedLink.class);
        verify(burstAlertService).linkCreated(reported.capture());
        assertThat(reported.getValue().creator()).startsWith("anonymous:").doesNotContain(CLIENT_IP)
                .isEqualTo(RateLimiter.clientKey("anonymous", CLIENT_IP));
        assertThat(reported.getValue()).isEqualTo(new CreatedLink(1L, "https://example.com/0", RateLimiter.clientKey("anonymous", CLIENT_IP), Outcome.CLEAN));
    }

    @Test
    void aReusedAnonymousLinkIsReportedWithItsOwnId() {
        final var createUrlDto = link(0);
        final var existing = Url.builder().id(12L).shortUrl("v0DB3").longUrl("https://example.com/0").active(true).build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/0").build());
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull("https://example.com/0")).thenReturn(List.of(existing));

        urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        verify(burstAlertService).linkCreated(new CreatedLink(12L, "https://example.com/0", RateLimiter.clientKey("anonymous", CLIENT_IP), Outcome.CLEAN));
    }

    @Test
    void anApiKeyLinkIsReportedAsItsOwner() {
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(User.builder().id(9L).build()).build());
        stubLinkCreation();

        urlService.saveUrlWithApiKey(link(0), "apikey", CreatedVia.API_KEY);

        verify(burstAlertService).linkCreated(new CreatedLink(1L, "https://example.com/0", "user:9", Outcome.CLEAN));
    }

    @Test
    void theVerdictTravelsWithTheLink() {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(7L).build());
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(any())).thenReturn(new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));

        urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB);

        verify(burstAlertService).linkCreated(new CreatedLink(1L, "https://example.com/0", "user:7", Outcome.FLAG));
    }

    @Test
    void eachLinkOfABulkRequestIsReported() {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(7L).build());

        List.of(link(0), link(1), link(2)).forEach(dto -> urlService.saveUrlRouting(dto, CLIENT_IP, CreatedVia.BULK));

        final var reported = org.mockito.ArgumentCaptor.forClass(CreatedLink.class);
        verify(burstAlertService, times(3)).linkCreated(reported.capture());
        assertThat(reported.getAllValues()).extracting(CreatedLink::longUrl)
                .containsExactly("https://example.com/0", "https://example.com/1", "https://example.com/2");
    }

    @Test
    void aRefusedLinkIsNeverReportedToTheBurstCheck() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://njuskaio.cam/a/MAUB3").build();
        final var url = Url.builder().longUrl("https://njuskaio.cam/a/MAUB3").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(url)).thenThrow(new UrlValidationException(BLOCKLIST_REFUSAL));

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB)).isInstanceOf(UrlValidationException.class);

        verifyNoInteractions(burstAlertService);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aFailingBurstCheckNeverFailsTheCreate(final CapturedOutput output) {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(7L).build());
        org.mockito.Mockito.doThrow(new org.springframework.core.task.TaskRejectedException("executor is shutting down"))
                .when(burstAlertService).linkCreated(any());

        final var result = urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB);

        assertThat(result.id()).isEqualTo(1L);
        assertThat(output).containsOnlyOnce("Could not schedule the burst check urlId=1 exception=org.springframework.core.task.TaskRejectedException");
    }

    @Test
    void aFailingBurstCheckNeverFailsAnApiKeyCreate() {
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(User.builder().id(9L).build()).build());
        stubLinkCreation();
        org.mockito.Mockito.doThrow(new IllegalStateException("unexpected")).when(burstAlertService).linkCreated(any());

        final var result = urlService.saveUrlWithApiKey(link(0), "apikey", CreatedVia.API_KEY);

        assertThat(result.id()).isEqualTo(1L);
    }

    @Test
    void anAnonymousCreateReportsTheLinkAfterCommit() {
        final var reportedInTransaction = new AtomicReference<Boolean>();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/wqamhcsom?r=1&t=2").build();
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> persisted(invocation.getArgument(0)));
        when(linkCheckService.check("https://example.com/wqamhcsom?r=1&t=2")).thenReturn(new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        org.mockito.Mockito.doAnswer(invocation -> {
            reportedInTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        }).when(campaignService).recordAnonymousLink(org.mockito.ArgumentMatchers.anyLong(), any(), any());

        transactionalUrlService().saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        verify(campaignService).recordAnonymousLink(1L, "https://example.com/wqamhcsom?r=1&t=2", Outcome.FLAG);
        assertThat(reportedInTransaction).hasValue(false);
    }

    @Test
    void aReusedAnonymousLinkIsReportedToTheCampaignCheckWithItsOwnId() {
        final var createUrlDto = link(0);
        final var existing = Url.builder().id(12L).shortUrl("v0DB3").longUrl("https://example.com/0").active(true).build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/0").build());
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull("https://example.com/0")).thenReturn(List.of(existing));

        urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        verify(campaignService).recordAnonymousLink(12L, "https://example.com/0", Outcome.CLEAN);
    }

    @Test
    void anonymousCreateChecksBeforeTheUrlChecks() {
        stubLinkCreation();

        urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB, HUMAN_CHECK_TOKEN);

        final var order = inOrder(rateLimiter, urlValidator, humanCheckService, urlRepository);
        order.verify(rateLimiter).tryAcquire(any(), org.mockito.ArgumentMatchers.anyInt(), any());
        order.verify(urlValidator).checkIfAnonymousUrlCreationEnabled();
        order.verify(humanCheckService).verify(HUMAN_CHECK_TOKEN);
        order.verify(urlValidator).checkIfLongUrlIsNotBlocklisted(any());
        order.verify(urlRepository).save(any(Url.class));
    }

    @Test
    void aRefusedHumanCheckStopsBeforeTheUrlChecksAndStillUsesTheHourlySlot() {
        when(createUrlToUrlConverter.convert(any(CreateUrlDto.class))).thenReturn(Url.builder().longUrl("https://example.com/0").build());
        org.mockito.Mockito.doThrow(new UrlValidationException(HUMAN_CHECK_REFUSAL)).when(humanCheckService).verify(null);

        assertThatThrownBy(() -> urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB, null))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(HUMAN_CHECK_REFUSAL);

        verify(rateLimiter).tryAcquire(any(), org.mockito.ArgumentMatchers.anyInt(), any());
        verify(urlValidator, never()).checkIfLongUrlIsNotBlocklisted(any());
        verify(urlRepository, never()).save(any(Url.class));
        verifyNoInteractions(campaignService, domainAgeService, burstAlertService);
    }

    @Test
    void aHumanCheckThatCannotRunRefusesTheCreate() {
        when(createUrlToUrlConverter.convert(any(CreateUrlDto.class))).thenReturn(Url.builder().longUrl("https://example.com/0").build());
        org.mockito.Mockito.doThrow(new HumanCheckUnavailableException(HUMAN_CHECK_UNAVAILABLE)).when(humanCheckService).verify(HUMAN_CHECK_TOKEN);

        assertThatThrownBy(() -> urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB, HUMAN_CHECK_TOKEN))
                .isInstanceOf(HumanCheckUnavailableException.class)
                .hasMessage(HUMAN_CHECK_UNAVAILABLE);

        verify(urlValidator, never()).checkIfLongUrlIsNotBlocklisted(any());
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void pausedOrRateLimitedCreatesAreRefusedBeforeTheHumanCheck() {
        when(createUrlToUrlConverter.convert(any(CreateUrlDto.class))).thenReturn(Url.builder().longUrl("https://example.com/0").build());
        org.mockito.Mockito.doThrow(new UrlValidationException("Making links without an account is paused right now."))
                .when(urlValidator).checkIfAnonymousUrlCreationEnabled();

        assertThatThrownBy(() -> urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB, HUMAN_CHECK_TOKEN))
                .isInstanceOf(UrlValidationException.class);

        when(rateLimiter.tryAcquire(any(), org.mockito.ArgumentMatchers.anyInt(), any())).thenReturn(false);

        assertThatThrownBy(() -> urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB, HUMAN_CHECK_TOKEN))
                .isInstanceOf(RateLimitExceededException.class);
        verifyNoInteractions(humanCheckService);
    }

    @Test
    void aSignedInCreateIsNeverChecked() {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(7L).build());

        urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB, null);
        urlService.saveUrlRouting(link(1), CLIENT_IP, CreatedVia.WEB, HUMAN_CHECK_TOKEN);
        urlService.saveUrlRouting(link(2), null, CreatedVia.MCP);

        verifyNoInteractions(humanCheckService);
    }

    @Test
    void anApiKeyCreateIsNeverChecked() {
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(User.builder().id(9L).build()).build());
        stubLinkCreation();

        urlService.saveUrlWithApiKey(link(0), "apikey", CreatedVia.API_KEY);
        urlService.saveUrlWithApiKey(link(1), "apikey", CreatedVia.BULK);

        verifyNoInteractions(humanCheckService);
    }

    @Test
    void theThreeArgumentCreateSendsNoToken() {
        stubLinkCreation();

        urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB);

        verify(humanCheckService).verify(null);
    }

    @Test
    void theHumanCheckRunsOutsideAnyTransactionThroughEitherForm() {
        final var inTransaction = new ArrayList<Boolean>();
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> persisted(invocation.getArgument(0)));
        when(linkCheckService.check(any())).thenReturn(LinkVerdict.clean());
        org.mockito.Mockito.doAnswer(invocation -> inTransaction.add(TransactionSynchronizationManager.isActualTransactionActive()))
                .when(humanCheckService).verify(any());
        final var service = transactionalUrlService();

        service.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB, HUMAN_CHECK_TOKEN);
        service.saveUrlRouting(link(1), CLIENT_IP, CreatedVia.WEB);

        assertThat(inTransaction).containsExactly(false, false);
    }

    @Test
    void aSignedInCreateIsNeverReported() {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(7L).build());

        urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB);

        verifyNoInteractions(campaignService);
    }

    @Test
    void anApiKeyCreateIsNeverReportedToTheCampaignCheck() {
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(User.builder().id(9L).build()).build());
        stubLinkCreation();

        urlService.saveUrlWithApiKey(link(0), "apikey", CreatedVia.API_KEY);

        verifyNoInteractions(campaignService);
    }

    @Test
    void aRefusedAnonymousLinkIsNeverReportedToTheCampaignCheck() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://njuskaio.cam/a/MAUB3").build();
        final var url = Url.builder().longUrl("https://njuskaio.cam/a/MAUB3").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(url)).thenThrow(new UrlValidationException(BLOCKLIST_REFUSAL));

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB)).isInstanceOf(UrlValidationException.class);

        verifyNoInteractions(campaignService);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aFailingReportDoesNotFailTheCreate(final CapturedOutput output) {
        stubLinkCreation();
        org.mockito.Mockito.doThrow(new org.springframework.core.task.TaskRejectedException("executor is shutting down"))
                .when(campaignService).recordAnonymousLink(org.mockito.ArgumentMatchers.anyLong(), any(), any());

        final var result = urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB);

        assertThat(result.id()).isEqualTo(1L);
        assertThat(output).containsOnlyOnce("Could not schedule the campaign check urlId=1 exception=org.springframework.core.task.TaskRejectedException");
    }

    @Test
    void aFailingBurstCheckStillReportsToTheCampaignCheck() {
        stubLinkCreation();
        org.mockito.Mockito.doThrow(new org.springframework.core.task.TaskRejectedException("executor is shutting down"))
                .when(burstAlertService).linkCreated(any());

        urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB);

        verify(campaignService).recordAnonymousLink(1L, "https://example.com/0", Outcome.CLEAN);
    }

    @Test
    void aNewAnonymousLinkWithAHeldShapeIsSavedHeld() {
        final var url = anonymousCreateOf(CAMPAIGN_LINK, new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        when(campaignService.holdingCampaignId(UrlShapes.of(CAMPAIGN_LINK).orElseThrow())).thenReturn(Optional.of(4L));
        when(campaignService.confirmHold(4L)).thenReturn(true);

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(CAMPAIGN_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(url.isActive()).isFalse();
        assertThat(url.getOwner()).isNull();
        assertThat(url.getShortUrl()).hasSize(5);
        assertThat(url.getBlockReason()).isEqualTo(BlockReason.CAMPAIGN);
        assertThat(url.getBlockDetail()).isEqualTo("/wqamhcsom?r&t");
        assertThat(url.getBlockedAt()).isNotNull();
        final var order = inOrder(urlRepository, campaignService);
        order.verify(campaignService).confirmHold(4L);
        order.verify(urlRepository).save(url);
        order.verify(campaignService).addHeldLink(4L, 1L, "omaehhm.com");
        verify(cacheManager, never()).getCache(any());
        verifyNoInteractions(reviewQueueService);
        assertThat(created).isEqualTo(UrlResponse.from(url).asCreated());
        assertThat(created.active()).isTrue();
        assertThat(created.status()).isEqualTo("ACTIVE");
        assertThat(created.blockReason()).isNull();
        url.setActive(true);
        url.setBlockReason(null);
        url.setBlockDetail(null);
        url.setBlockedAt(null);
        assertThat(created).isEqualTo(UrlResponse.from(url));
        verify(redirectChainService).checkLater(1L);
        verify(campaignService).recordAnonymousLink(1L, CAMPAIGN_LINK, Outcome.FLAG);
    }

    @Test
    void aHoldThatEndedOrWasAllowedMeanwhileSavesTheLinkActiveAndUnblocked() {
        final var url = anonymousCreateOf(CAMPAIGN_LINK, new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        when(campaignService.holdingCampaignId(any())).thenReturn(Optional.of(4L));
        when(campaignService.confirmHold(4L)).thenReturn(false);

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(CAMPAIGN_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(url).extracting(Url::getBlockReason, Url::getBlockDetail, Url::getBlockedAt).containsExactly(null, null, null);
        assertThat(created.blockReason()).isNull();
        verify(campaignService, never()).addHeldLink(anyLong(), anyLong(), any());
        verify(urlRepository).findByLongUrlAndActiveTrueAndOwnerIsNull(CAMPAIGN_LINK);
        verify(reviewQueueService).flag(url, YOUNG_DOMAIN);
        verify(campaignService).recordAnonymousLink(1L, CAMPAIGN_LINK, Outcome.FLAG);
    }

    @Test
    void aCreateWhoseCampaignWasAllowedMeanwhileStillGetsTheRandomDomainReviewAndTheWarningPage() {
        final var longUrl = "https://xdvqnxj.com/wqamhcsom/?r=plfN8D&t=1793210826";
        final var url = anonymousCreateOf(longUrl, LinkVerdict.clean());
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());
        when(campaignService.holdingCampaignId(any())).thenReturn(Optional.of(4L));
        when(campaignService.confirmHold(4L)).thenReturn(false);

        final var created = createAnonymously(longUrl);

        assertThat(url.getBlockReason()).isNull();
        assertThat(created.warningPage()).isTrue();
        assertThat(url.isWarningPage()).isTrue();
        verify(reviewQueueService).flag(url, List.of(RANDOM_LOOKING_DOMAIN));
        verify(campaignService, never()).addHeldLink(anyLong(), anyLong(), any());
        verify(signInFormCheckService).checkLater(created.id());
    }

    @Test
    void aHeldShapeIsNeverDeduplicated() {
        final var url = anonymousCreateOf(CAMPAIGN_LINK, LinkVerdict.clean());
        org.mockito.Mockito.lenient().when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(CAMPAIGN_LINK))
                .thenReturn(List.of(Url.builder().id(12L).shortUrl("v0DB3").longUrl(CAMPAIGN_LINK).active(true).build()));
        when(campaignService.holdingCampaignId(any())).thenReturn(Optional.of(4L));
        when(campaignService.confirmHold(4L)).thenReturn(true);

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(CAMPAIGN_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(created.id()).isEqualTo(1L);
        assertThat(url.getBlockReason()).isEqualTo(BlockReason.CAMPAIGN);
        verify(urlRepository, never()).findByLongUrlAndActiveTrueAndOwnerIsNull(any());
        verify(campaignService).addHeldLink(4L, 1L, "omaehhm.com");
    }

    @Test
    void anAllowedLinkWithAHeldShapeIsNotHeld() {
        final var url = anonymousCreateOf(CAMPAIGN_LINK, new LinkVerdict(Outcome.ALLOWED, List.of(), null, null));
        org.mockito.Mockito.lenient().when(campaignService.holdingCampaignId(any())).thenReturn(Optional.of(4L));

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(CAMPAIGN_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(url.getBlockReason()).isNull();
        assertThat(created.blockReason()).isNull();
        verify(campaignService, never()).holdingCampaignId(any());
        verify(campaignService, never()).addHeldLink(anyLong(), anyLong(), any());
        verify(urlRepository).findByLongUrlAndActiveTrueAndOwnerIsNull(CAMPAIGN_LINK);
    }

    @Test
    void anAnonymousLinkWithoutAHeldShapeIsSavedAsBefore() {
        final var url = anonymousCreateOf(CAMPAIGN_LINK, LinkVerdict.clean());

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(CAMPAIGN_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        verify(campaignService).holdingCampaignId(UrlShapes.of(CAMPAIGN_LINK).orElseThrow());
        verify(campaignService).holdingCampaignId(UrlShape.ofDomain("omaehhm.com"));
        verify(campaignService, never()).addHeldLink(anyLong(), anyLong(), any());
        assertThat(url.getBlockReason()).isNull();
    }

    @Test
    void anIpHostIsNeverLookedUp() {
        anonymousCreateOf("http://203.0.113.7/wqamhcsom?r=1&t=2", LinkVerdict.clean());

        createAnonymously("http://203.0.113.7/wqamhcsom?r=1&t=2");

        verify(campaignService, never()).holdingCampaignId(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://www.a.com/index.php?id=1", "https://a.com/"})
    void aGenericShapeIsLookedUpByItsDomainOnly(final String longUrl) {
        anonymousCreateOf(longUrl, LinkVerdict.clean());

        createAnonymously(longUrl);

        verify(campaignService).holdingCampaignId(UrlShape.ofDomain("a.com"));
        verify(campaignService, times(1)).holdingCampaignId(any());
    }

    @Test
    void aNewAnonymousLinkToAHeldDomainIsSavedHeld() {
        final var url = anonymousCreateOf(SHOP_LINK, new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        when(campaignService.holdingCampaignId(any())).thenReturn(Optional.empty());
        when(campaignService.holdingCampaignId(UrlShape.ofDomain("payreceive.shop"))).thenReturn(Optional.of(9L));
        when(campaignService.confirmHold(9L)).thenReturn(true);

        final var created = createAnonymously(SHOP_LINK);

        assertThat(url).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail)
                .containsExactly(false, BlockReason.CAMPAIGN, "payreceive.shop");
        assertThat(created.active()).isTrue();
        verify(campaignService).addHeldLink(9L, 1L, "payreceive.shop");
        verifyNoInteractions(reviewQueueService, domainAgeRetry);
    }

    @Test
    void aSignedInLinkIsNeverShaped() {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(7L).build());
        org.mockito.Mockito.lenient().when(campaignService.holdingCampaignId(any())).thenReturn(Optional.of(4L));

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(CAMPAIGN_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        verifyNoInteractions(campaignService);
    }

    @Test
    void theHeldCheckRunsBeforeTheCreateTransaction() {
        final var inTransaction = new AtomicReference<Boolean>();
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> persisted(invocation.getArgument(0)));
        when(linkCheckService.check(CAMPAIGN_LINK)).thenReturn(LinkVerdict.clean());
        when(campaignService.holdingCampaignId(any())).thenAnswer(invocation -> {
            inTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            return Optional.of(4L);
        });
        when(campaignService.confirmHold(4L)).thenReturn(true);

        final var created = transactionalUrlService().saveUrlRouting(CreateUrlDto.builder().longUrl(CAMPAIGN_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(inTransaction).hasValue(false);
        assertThat(created.active()).isTrue();
        verify(campaignService).addHeldLink(4L, 1L, "omaehhm.com");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aFailingHeldCheckSavesTheLinkAsBefore(final CapturedOutput output) {
        final var url = anonymousCreateOf(CAMPAIGN_LINK, LinkVerdict.clean());
        when(campaignService.holdingCampaignId(any())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("db.internal down"));

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(CAMPAIGN_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(created.id()).isEqualTo(1L);
        assertThat(url.getBlockReason()).isNull();
        verify(campaignService, never()).addHeldLink(anyLong(), anyLong(), any());
        assertThat(output).containsOnlyOnce("Campaign hold check skipped exception=org.springframework.dao.DataAccessResourceFailureException")
                .doesNotContain("db.internal", "omaehhm");
    }

    @Test
    void aRandomLookingAnonymousLinkGoesToReviewAndStaysLive() {
        final var url = anonymousCreateOf(RANDOM_LINK, new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        verify(reviewQueueService).flag(url, List.of("domain registered in the last 30 days", RANDOM_LOOKING_DOMAIN));
        org.mockito.Mockito.verifyNoMoreInteractions(reviewQueueService);
        assertThat(url.getBlockReason()).isNull();
        assertThat(url.getBlockedAt()).isNull();
        assertThat(created).isEqualTo(UrlResponse.from(url));
        verify(campaignService, never()).addHeldLink(anyLong(), anyLong(), any());
    }

    @Test
    void aCleanRandomLookingAnonymousLinkGoesToReviewWithThatReasonOnly() {
        final var url = anonymousCreateOf(RANDOM_LINK, LinkVerdict.clean());
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.registered(LocalDate.now(java.time.ZoneOffset.UTC).minusDays(5)));

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        verify(reviewQueueService).flag(url, List.of(RANDOM_LOOKING_DOMAIN));
        assertThat(url.getBlockReason()).isNull();
    }

    @Test
    void anOldRandomLookingDomainIsNotQueued() {
        anonymousCreateOf(RANDOM_LINK, LinkVerdict.clean());

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        verify(domainAgeService).age("xdvqnxj.com");
        verifyNoInteractions(reviewQueueService);
    }

    @Test
    void reviewOffQueuesNothing() {
        anonymousCreateOf(RANDOM_LINK, LinkVerdict.clean());
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.RANDOM_DOMAIN_REVIEW);

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        verifyNoInteractions(reviewQueueService);
    }

    @Test
    void reviewOffStillQueuesTheVerdictsOwnReasons() {
        final var url = anonymousCreateOf(RANDOM_LINK, new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.RANDOM_DOMAIN_REVIEW);

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        verify(reviewQueueService).flag(url, YOUNG_DOMAIN);
    }

    @Test
    void anAllowedVerdictIsNeverFlagged() {
        anonymousCreateOf(RANDOM_LINK, new LinkVerdict(Outcome.ALLOWED, List.of(), null, null));

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        verifyNoInteractions(reviewQueueService, domainAgeService);
    }

    @ParameterizedTest
    @CsvSource(value = {"NULL,NULL", "1825,0", "1825,7"}, nullValues = "NULL")
    void withNothingSetLinksKeepWhatTheyAsked(final Integer daysAhead, final Long visitLimit) {
        final var requested = daysAhead == null ? null : LocalDateTime.now().plusDays(daysAhead);
        final var url = anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());
        url.setExpirationDate(requested);
        url.setVisitLimit(visitLimit);

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(url.getExpirationDate()).isEqualTo(requested);
        assertThat(url.getVisitLimit()).isEqualTo(visitLimit);
        assertThat(created.expirationDate()).isEqualTo(requested);
        assertThat(created.visitLimit()).isEqualTo(visitLimit);
    }

    @Test
    void expiryDaysGiveANewLinkThatEnd() {
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_EXPIRY_DAYS, 30);
        final var url = anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());
        final var before = LocalDateTime.now();

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(url.getExpirationDate()).isBetween(before.plusDays(30), LocalDateTime.now().plusDays(30));
        assertThat(created.expirationDate()).isEqualTo(url.getExpirationDate());
        assertThat(url.getVisitLimit()).isNull();
    }

    @Test
    void anEarlierRequestedExpiryIsKept() {
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_EXPIRY_DAYS, 30);
        final var requested = LocalDateTime.now().plusDays(3);
        final var url = anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());
        url.setExpirationDate(requested);

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(url.getExpirationDate()).isEqualTo(requested);
        assertThat(created.expirationDate()).isEqualTo(requested);
    }

    @Test
    void aLaterRequestedExpiryIsCut() {
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_EXPIRY_DAYS, 30);
        final var url = anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());
        url.setExpirationDate(LocalDateTime.now().plusDays(90));
        final var before = LocalDateTime.now();

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(url.getExpirationDate()).isBetween(before.plusDays(30), LocalDateTime.now().plusDays(30));
        assertThat(created.expirationDate()).isEqualTo(url.getExpirationDate());
    }

    @ParameterizedTest
    @CsvSource({"500,100", "100,100", "40,40", "1,1"})
    void aVisitLimitIsAppliedAndALowerOneKept(final long requested, final long expected) {
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_VISIT_LIMIT, 100);
        final var url = anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());
        url.setVisitLimit(requested);

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(url.getVisitLimit()).isEqualTo(expected);
        assertThat(created.visitLimit()).isEqualTo(expected);
        assertThat(url.getExpirationDate()).isNull();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {0, -5})
    void zeroOrNoVisitLimitBecomesTheMaximum(final Long requested) {
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_VISIT_LIMIT, 100);
        final var url = anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());
        url.setVisitLimit(requested);

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(url.getVisitLimit()).isEqualTo(100L);
        assertThat(created.visitLimit()).isEqualTo(100L);
    }

    @Test
    void theMaximumsNeverReachASignedInUsersLink() {
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_EXPIRY_DAYS, 30);
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_VISIT_LIMIT, 100);
        final var requested = LocalDateTime.now().plusDays(400);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(7L).build());
        final var url = anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());
        url.setExpirationDate(requested);
        url.setVisitLimit(5_000L);

        createAnonymously(LIMITED_LINK);

        assertThat(url.getExpirationDate()).isEqualTo(requested);
        assertThat(url.getVisitLimit()).isEqualTo(5_000L);
    }

    @Test
    void existingLinksAreUntouched() {
        final var existing = Url.builder().id(12L).shortUrl("v0DB3").longUrl(LIMITED_LINK).active(true).visits(3L).build();
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(LIMITED_LINK)).thenReturn(List.of(existing));
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_EXPIRY_DAYS, 30);
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_VISIT_LIMIT, 100);
        final var url = anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(created.id()).isEqualTo(1L);
        assertThat(url.getVisitLimit()).isEqualTo(100L);
        assertThat(existing.getExpirationDate()).isNull();
        assertThat(existing.getVisitLimit()).isNull();
        verify(urlRepository).save(url);
        verify(urlRepository, never()).save(existing);
    }

    @Test
    void deduplicationNeedsTheSameExpiryLimitAndWarningFlag() {
        final var requested = LocalDateTime.of(2027, 3, 1, 12, 0);
        final var url = anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());
        url.setExpirationDate(requested);
        url.setVisitLimit(50L);
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(LIMITED_LINK)).thenReturn(List.of(
                candidate(12L, requested.plusSeconds(1), 50L, false),
                candidate(13L, null, 50L, false),
                candidate(14L, requested, 51L, false),
                candidate(15L, requested, null, false),
                candidate(16L, requested, 50L, true)));

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(created.id()).isEqualTo(1L);
        verify(urlRepository).save(url);
    }

    @Test
    void anEquivalentLinkIsReused() {
        final var requested = LocalDateTime.of(2027, 3, 1, 12, 0);
        final var url = Url.builder().longUrl(LIMITED_LINK).build();
        when(createUrlToUrlConverter.convert(any(CreateUrlDto.class))).thenReturn(url);
        url.setExpirationDate(requested);
        url.setVisitLimit(50L);
        final var equivalent = candidate(17L, requested, 50L, false);
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(LIMITED_LINK)).thenReturn(List.of(
                candidate(16L, requested, 50L, true), equivalent));

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(created.id()).isEqualTo(17L);
        assertThat(created).isEqualTo(UrlResponse.from(equivalent));
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void aFlaggedCreateNeverReusesALinkWithoutTheWarningPage() {
        final var url = anonymousCreateOf(RANDOM_LINK, LinkVerdict.clean());
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(RANDOM_LINK))
                .thenReturn(List.of(Url.builder().id(12L).shortUrl("v0DB3").longUrl(RANDOM_LINK).active(true).visits(0L).build()));

        final var created = createAnonymously(RANDOM_LINK);

        assertThat(created.id()).isEqualTo(1L);
        assertThat(created.warningPage()).isTrue();
        assertThat(url.isWarningPage()).isTrue();
    }

    @Test
    void anUnflaggedCreateNeverReusesALinkWithTheWarningPage() {
        anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(LIMITED_LINK)).thenReturn(List.of(candidate(12L, null, null, true)));

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(created.id()).isEqualTo(1L);
        assertThat(created.warningPage()).isNull();
    }

    @Test
    void aNewIdenticalLinkReusesALinkInReview() {
        reusingCreateOf(LIMITED_LINK);
        final var inReview = candidate(12L, null, null, true);
        inReview.setWarningPageForReview(true);
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(LIMITED_LINK)).thenReturn(List.of(inReview));

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(created.id()).isEqualTo(12L);
        assertThat(created.warningPageForReview()).isTrue();
        verify(urlRepository, never()).save(any(Url.class));
        verifyNoInteractions(signInFormCheckService);
    }

    @Test
    void aFlaggedIdenticalLinkReusesALinkInReviewToo() {
        reusingCreateOf(RANDOM_LINK);
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(RANDOM_LINK)).thenReturn(List.of(
                Url.builder().id(12L).shortUrl("v0DB3").longUrl(RANDOM_LINK).active(true).visits(0L).warningPage(true).warningPageForReview(true).build()));

        final var created = createAnonymously(RANDOM_LINK);

        assertThat(created.id()).isEqualTo(12L);
    }

    @Test
    void afterTheReviewClosesReuseFollowsTheWarningPageMatchAgain() {
        reusingCreateOf(LIMITED_LINK);
        final var reviewedFine = candidate(12L, null, null, false);
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(LIMITED_LINK)).thenReturn(List.of(reviewedFine));

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(created.id()).isEqualTo(12L);
        assertThat(created.warningPageForReview()).isNull();
    }

    @Test
    void aLinkAtItsVisitLimitIsNeverReused() {
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_VISIT_LIMIT, 5);
        final var used = candidate(12L, null, 5L, false);
        used.setOpens(5L);
        anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(LIMITED_LINK)).thenReturn(List.of(used));

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(created.id()).isEqualTo(1L);
        assertThat(created.visitLimit()).isEqualTo(5L);
    }

    @Test
    void aLinkUnderItsVisitLimitIsReused() {
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_VISIT_LIMIT, 5);
        final var existing = candidate(12L, null, 5L, false);
        existing.setVisits(4L);
        when(createUrlToUrlConverter.convert(any(CreateUrlDto.class))).thenReturn(Url.builder().longUrl(LIMITED_LINK).build());
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(LIMITED_LINK)).thenReturn(List.of(existing));

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(created.id()).isEqualTo(12L);
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void anExpiredLinkThatIsStillActiveIsNeverReused() {
        final var ended = LocalDateTime.now().minusMinutes(1);
        final var url = anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());
        url.setExpirationDate(ended);
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(LIMITED_LINK)).thenReturn(List.of(candidate(12L, ended, null, false)));

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(created.id()).isEqualTo(1L);
    }

    @Test
    void aSignedInUsersLinkIsNeverHandedToAnAnonymousCreator() {
        final var url = anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(created.id()).isEqualTo(1L);
        assertThat(created.ownerEmail()).isNull();
        verify(urlRepository).findByLongUrlAndActiveTrueAndOwnerIsNull(LIMITED_LINK);
        verify(urlRepository).save(url);
    }

    @Test
    void aHeldLinkGetsTheSameLimitsAsAnyOther() {
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_EXPIRY_DAYS, 30);
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_VISIT_LIMIT, 100);
        final var url = anonymousCreateOf(CAMPAIGN_LINK, LinkVerdict.clean());
        url.setVisitLimit(1_000L);
        when(campaignService.holdingCampaignId(any())).thenReturn(Optional.of(4L));
        when(campaignService.confirmHold(4L)).thenReturn(true);
        final var before = LocalDateTime.now();

        final var created = createAnonymously(CAMPAIGN_LINK);

        assertThat(url.getBlockReason()).isEqualTo(BlockReason.CAMPAIGN);
        assertThat(url.getExpirationDate()).isBetween(before.plusDays(30), LocalDateTime.now().plusDays(30));
        assertThat(url.getVisitLimit()).isEqualTo(100L);
        assertThat(created.expirationDate()).isEqualTo(url.getExpirationDate());
        assertThat(created.visitLimit()).isEqualTo(100L);
    }

    private UrlResponse createAnonymously(final String longUrl) {
        return urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(longUrl).build(), CLIENT_IP, CreatedVia.WEB);
    }

    private void reusingCreateOf(final String longUrl) {
        final var url = Url.builder().longUrl(longUrl).build();
        when(createUrlToUrlConverter.convert(any(CreateUrlDto.class))).thenReturn(url);
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(url)).thenReturn(LinkVerdict.clean());
    }

    private static Url candidate(final long id, final LocalDateTime expirationDate, final Long visitLimit, final boolean warningPage) {
        return Url.builder().id(id).shortUrl("c" + id).longUrl(LIMITED_LINK).active(true).visits(0L).expirationDate(expirationDate)
                .visitLimit(visitLimit).warningPage(warningPage).build();
    }

    @Test
    void aNewLinkWithTheWarningPageHasItsPageCheckedForASignInForm() {
        anonymousCreateOf(RANDOM_LINK, LinkVerdict.clean());
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());

        final var created = createAnonymously(RANDOM_LINK);

        assertThat(created.warningPage()).isTrue();
        verify(signInFormCheckService).checkLater(created.id());
    }

    @Test
    void aNewLinkThatOnlyItsReviewGaveTheWarningPageIsNeverFetched() {
        anonymousCreateOf(LIMITED_LINK, new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        doAnswer(invocation -> {
            final Url flagged = invocation.getArgument(0);
            flagged.setWarningPage(true);
            flagged.setWarningPageForReview(true);
            return null;
        }).when(reviewQueueService).flag(any(Url.class), anyList());

        final var created = createAnonymously(LIMITED_LINK);

        assertThat(created.warningPageForReview()).isTrue();
        verify(reviewQueueService).flag(any(Url.class), anyList());
        verifyNoInteractions(signInFormCheckService);
    }

    @Test
    void aLinkWithoutTheWarningPageIsNeverFetched() {
        anonymousCreateOf(LIMITED_LINK, LinkVerdict.clean());

        createAnonymously(LIMITED_LINK);

        verifyNoInteractions(signInFormCheckService);
    }

    @Test
    void aReusedLinkWithTheWarningPageIsNotFetchedAgain() {
        final var url = Url.builder().longUrl(RANDOM_LINK).build();
        when(createUrlToUrlConverter.convert(any(CreateUrlDto.class))).thenReturn(url);
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(url)).thenReturn(LinkVerdict.clean());
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(RANDOM_LINK))
                .thenReturn(List.of(Url.builder().id(12L).shortUrl("v0DB3").longUrl(RANDOM_LINK).active(true).warningPage(true).build()));
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());

        assertThat(createAnonymously(RANDOM_LINK).id()).isEqualTo(12L);

        verifyNoInteractions(signInFormCheckService);
    }

    @Test
    void aSignedInOrMcpCreateNeverGetsTheWarningPageCheck() {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(7L).build());

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB, null);
        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), null, CreatedVia.MCP);

        verify(signInFormCheckService, never()).checkLater(anyLong());
        verify(signInFormCheckService, times(2)).checkAccountLinkLater(1L);
    }

    @Test
    void aSignedInCreateSchedulesTheAccountCheck() {
        final var scheduledInTransaction = new AtomicReference<Boolean>();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(userService.getUserFromToken()).thenReturn(OWNER);
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> persisted(invocation.getArgument(0)));
        when(linkCheckService.check("https://example.com/menu")).thenReturn(LinkVerdict.clean());
        recordTransactionDuringAccountCheck(1L, scheduledInTransaction);

        final var created = transactionalUrlService().saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(created.id()).isEqualTo(1L);
        assertThat(scheduledInTransaction).hasValue(false);
        verify(signInFormCheckService, never()).checkLater(anyLong());
    }

    @Test
    void anApiKeyCreateSchedulesIt() {
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(OWNER).build());
        stubLinkCreation();

        urlService.saveUrlWithApiKey(link(0), "apikey", CreatedVia.API_KEY);
        urlService.saveUrlWithApiKey(link(1), "apikey", CreatedVia.BULK);

        verify(signInFormCheckService, times(2)).checkAccountLinkLater(1L);
        verify(signInFormCheckService, never()).checkLater(anyLong());
    }

    @Test
    void anAllowedVerdictSkipsIt() {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(OWNER);
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(OWNER).build());
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(any()))
                .thenReturn(new LinkVerdict(Outcome.ALLOWED, List.of("allowed domain github.com"), null, null));

        urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB);
        urlService.saveUrlWithApiKey(link(1), "apikey", CreatedVia.API_KEY);

        verifyNoInteractions(signInFormCheckService);
    }

    @Test
    void theSwitchOffSchedulesNoAccountCheck() {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(OWNER);
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.SIGN_IN_FORM_ACCOUNT_LINKS);

        urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB);

        verifyNoInteractions(signInFormCheckService, newAccounts, moderationService);
    }

    @Test
    void anAdminsCreateSchedulesNoAccountCheck() {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(admin());

        urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB);

        verifyNoInteractions(signInFormCheckService, newAccounts, moderationService);
    }

    @Test
    void anOwnersDestinationChangeSchedulesIt() {
        final var scheduledInTransaction = new AtomicReference<Boolean>();
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).owner(OWNER).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://example.com/menu").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/menu").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(OWNER);
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(linkCheckService.check("https://example.com/menu")).thenReturn(LinkVerdict.clean());
        recordTransactionDuringAccountCheck(7L, scheduledInTransaction);

        transactionalUrlService().updateUrl(update, null);

        assertThat(scheduledInTransaction).hasValue(false);
        assertThat(url.getLongUrl()).isEqualTo("https://example.com/menu");
    }

    @Test
    void anAllowedNewDestinationSkipsIt() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).owner(OWNER).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://github.com/HrvaLabs").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://github.com/HrvaLabs").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(OWNER);
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlRepository.save(url)).thenReturn(url);
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(changed))
                .thenReturn(new LinkVerdict(Outcome.ALLOWED, List.of("allowed domain github.com"), null, null));

        urlService.updateUrl(update, null);

        verifyNoInteractions(signInFormCheckService);
    }

    @Test
    void anAdminsChangeDoesNot() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).owner(OWNER).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://new.example").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://new.example").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        when(urlRepository.save(url)).thenReturn(url);

        urlService.updateUrl(update, null);

        verifyNoInteractions(signInFormCheckService);
    }

    @Test
    void anEditThatKeepsTheDestinationSchedulesNoAccountCheck() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).active(true).owner(OWNER).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://same.example").visitLimit(5L).build();
        final var edited = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visitLimit(5L).visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(OWNER);
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(edited);
        when(urlRepository.save(url)).thenReturn(url);

        urlService.updateUrl(update, null);

        verifyNoInteractions(signInFormCheckService);
    }

    @Test
    void aFullQueueHoldsANewAccountsLink() {
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(OWNER).build());
        stubLinkCreation();
        org.mockito.Mockito.doThrow(new TaskRejectedException("Executor did not accept the task"))
                .when(signInFormCheckService).checkAccountLinkLater(1L);
        when(newAccounts.isNew(OWNER)).thenReturn(true);
        when(moderationService.holdOwnedLinkForSignInForm(anyLong(), anyString(), anyString(), anyString())).thenReturn(true);

        final var created = urlService.saveUrlWithApiKey(link(0), "apikey", CreatedVia.BULK);

        assertThat(created.id()).isEqualTo(1L);
        verify(moderationService).holdOwnedLinkForSignInForm(1L, "https://example.com/0", "the check couldn't run",
                ReviewReasons.SIGN_IN_CHECK_COULD_NOT_RUN);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aFullQueueSkipsAnOlderAccountsLink(final CapturedOutput output) {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(OWNER);
        org.mockito.Mockito.doThrow(new TaskRejectedException("Executor did not accept the task"))
                .when(signInFormCheckService).checkAccountLinkLater(1L);
        when(newAccounts.isNew(OWNER)).thenReturn(false);

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl("https://example.com/secret-path?token=abc").build(), CLIENT_IP,
                CreatedVia.WEB);

        assertThat(created.id()).isEqualTo(1L);
        verifyNoInteractions(moderationService);
        assertThat(output).contains("urlId=1 domain=example.com").doesNotContain("secret-path").doesNotContain("token=abc");
    }

    @Test
    void anonymousChecksStillUseTheRedirectExecutor() throws NoSuchMethodException {
        anonymousCreateOf(RANDOM_LINK, LinkVerdict.clean());
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());

        final var created = createAnonymously(RANDOM_LINK);

        verify(signInFormCheckService).checkLater(created.id());
        verify(signInFormCheckService, never()).checkAccountLinkLater(anyLong());
        verifyNoInteractions(newAccounts, moderationService);
        assertThat(DefaultSignInFormCheckService.class.getMethod("checkLater", long.class).getAnnotation(Async.class).value())
                .isEqualTo(AsyncExecutorConfiguration.REDIRECT_CHECK_EXECUTOR);
    }

    @Test
    void anOwnersTurnOnSchedulesTheAccountCheck() {
        final var scheduledInTransaction = new AtomicReference<Boolean>();
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/menu").visits(0L).active(false).owner(OWNER).build();
        when(userService.getUserFromToken()).thenReturn(OWNER);
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(linkCheckService.check("https://example.com/menu")).thenReturn(LinkVerdict.clean());
        recordTransactionDuringAccountCheck(7L, scheduledInTransaction);

        final var result = transactionalUrlService().activateUrl(7L);

        assertThat(result.active()).isTrue();
        assertThat(scheduledInTransaction).hasValue(false);
        verify(signInFormCheckService, never()).checkLater(anyLong());
    }

    @Test
    void anEditThatTurnsALinkOnSchedulesIt() {
        final var off = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).active(false).owner(OWNER).build();
        final var edited = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).build();
        final var turnOn = UrlUpdateDto.builder().id(7L).active(true).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(off));
        when(urlRepository.save(off)).thenReturn(off);
        when(urlUpdateDtoToUrlConverter.convert(turnOn)).thenReturn(edited);
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(OWNER).build());

        urlService.updateUrl(turnOn, "apikey");
        off.setActive(false);
        when(userService.getUserFromToken()).thenReturn(OWNER);
        urlService.updateUrl(turnOn, null);

        final var order = inOrder(urlRepository, signInFormCheckService);
        order.verify(urlRepository).save(off);
        order.verify(signInFormCheckService).checkAccountLinkLater(7L);
        order.verify(urlRepository).save(off);
        order.verify(signInFormCheckService).checkAccountLinkLater(7L);
    }

    @Test
    void anAdminsTurnOnDoesNot() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).active(false).owner(OWNER).build();
        final var edited = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).build();
        final var turnOn = UrlUpdateDto.builder().id(7L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(urlUpdateDtoToUrlConverter.convert(turnOn)).thenReturn(edited);

        assertThat(urlService.activateUrl(7L).active()).isTrue();
        url.setActive(false);
        urlService.updateUrl(turnOn, null);

        verifyNoInteractions(signInFormCheckService, newAccounts, moderationService);
    }

    @Test
    void aFullQueueOnTurnOnHoldsANewAccountsLink() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/menu").visits(0L).active(false).owner(OWNER).build();
        when(userService.getUserFromToken()).thenReturn(OWNER);
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));
        org.mockito.Mockito.doThrow(new TaskRejectedException("Executor did not accept the task"))
                .when(signInFormCheckService).checkAccountLinkLater(7L);
        when(newAccounts.isNew(OWNER)).thenReturn(true);
        when(moderationService.holdOwnedLinkForSignInForm(anyLong(), anyString(), anyString(), anyString())).thenReturn(true);

        assertThat(urlService.activateUrl(7L).active()).isTrue();

        verify(moderationService).holdOwnedLinkForSignInForm(7L, "https://example.com/menu", "the check couldn't run",
                ReviewReasons.SIGN_IN_CHECK_COULD_NOT_RUN);
    }

    @Test
    void aLinkHeldForASignInFormAnswersThatItIsBeingChecked() {
        final var url = storedLink().active(false).warningPage(true).blockReason(BlockReason.SIGN_IN_FORM).blockDetail("a password field").build();

        assertUnavailable(viewOf(url), "abc", null, "checking");
    }

    @Test
    void aSignInFormHoldTheAdminBlockedAnswersBlocked() {
        final var url = storedLink().active(false).warningPage(true).blockReason(BlockReason.ADMIN).build();

        assertUnavailable(viewOf(url), "abc", null, "blocked");
    }

    @Test
    void aRandomLookingLinkThatIsDeduplicatedQueuesTheExistingLink() {
        final var url = Url.builder().longUrl(RANDOM_LINK).build();
        when(createUrlToUrlConverter.convert(any(CreateUrlDto.class))).thenReturn(url);
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(url)).thenReturn(LinkVerdict.clean());
        final var existing = Url.builder().id(12L).shortUrl("v0DB3").longUrl(RANDOM_LINK).active(true).warningPage(true).build();
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(RANDOM_LINK)).thenReturn(List.of(existing));
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(created.id()).isEqualTo(12L);
        verify(reviewQueueService).flag(existing, List.of(RANDOM_LOOKING_DOMAIN));
    }

    @Test
    void aHeldLinkIsNeverGivenSignals() {
        anonymousCreateOf("https://ll.xdvqnxj.com/wqamhcsom/?r=plfN8D&t=1793210826", new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        when(campaignService.holdingCampaignId(any())).thenReturn(Optional.of(4L));
        when(campaignService.confirmHold(4L)).thenReturn(true);

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl("https://ll.xdvqnxj.com/wqamhcsom/?r=plfN8D&t=1793210826").build(), CLIENT_IP,
                CreatedVia.WEB);

        verify(campaignService).addHeldLink(4L, 1L, "xdvqnxj.com");
        verifyNoInteractions(domainAgeService, reviewQueueService);
    }

    @Test
    void aSignedInLinkIsNeverGivenSignals() {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(7L).build());

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        verifyNoInteractions(domainAgeService, reviewQueueService);
    }

    @Test
    void aKnownYoungDomainGetsTheFlag() {
        final var url = anonymousCreateOf(REAL_LINK, LinkVerdict.clean());
        when(domainAgeService.age("www.jutarnji.hr")).thenReturn(DomainAge.registered(LocalDate.now(java.time.ZoneOffset.UTC).minusDays(10)));

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(REAL_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(url.isWarningPage()).isTrue();
        assertThat(created.warningPage()).isTrue();
        verifyNoInteractions(reviewQueueService);
    }

    @Test
    void aFailedAgeLookupOnAHighRiskEndingGetsTheReviewTheWarningPageAndASecondLookup() {
        final var url = anonymousCreateOf(SHOP_LINK, LinkVerdict.clean());
        failingAgeLookupOnShop();

        final var created = createAnonymously(SHOP_LINK);

        assertThat(url.isWarningPage()).isTrue();
        assertThat(created.warningPage()).isTrue();
        assertThat(url.getBlockReason()).isNull();
        verify(reviewQueueService).flag(url, List.of("domain age lookup failed", "high-risk domain ending .shop"));
        verify(domainAgeRetry).later(created.id());
        verify(signInFormCheckService).checkLater(created.id());
    }

    @Test
    void aFailedAgeLookupOnAReusedLinkIsLookedUpAgainToo() {
        final var url = Url.builder().longUrl(SHOP_LINK).build();
        when(createUrlToUrlConverter.convert(any(CreateUrlDto.class))).thenReturn(url);
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(url)).thenReturn(LinkVerdict.clean());
        failingAgeLookupOnShop();
        final var existing = Url.builder().id(12L).shortUrl("2Vfen").longUrl(SHOP_LINK).active(true).warningPage(true).build();
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(SHOP_LINK)).thenReturn(List.of(existing));

        createAnonymously(SHOP_LINK);

        verify(reviewQueueService).flag(existing, List.of("domain age lookup failed", "high-risk domain ending .shop"));
        verify(domainAgeRetry).later(12L);
        verifyNoInteractions(signInFormCheckService);
    }

    @Test
    void aKnownAgeIsNotLookedUpAgain() {
        anonymousCreateOf(REAL_LINK, LinkVerdict.clean());

        createAnonymously(REAL_LINK);

        verifyNoInteractions(domainAgeRetry);
    }

    private void failingAgeLookupOnShop() {
        when(domainAgeService.age("payreceive.shop")).thenReturn(DomainAge.failed());
        when(suspiciousUrlService.findReasons(SHOP_LINK)).thenReturn(List.of("high-risk domain ending .shop"));
    }

    @Test
    void anUnknownAgeAloneDoesNot() {
        final var url = anonymousCreateOf(REAL_LINK, LinkVerdict.clean());
        when(domainAgeService.age("www.jutarnji.hr")).thenReturn(DomainAge.unknown());

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(REAL_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(url.isWarningPage()).isFalse();
        assertThat(created.warningPage()).isNull();
    }

    @Test
    void aRandomLookingDomainDoes() {
        final var url = anonymousCreateOf(RANDOM_LINK, LinkVerdict.clean());
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.RANDOM_DOMAIN_REVIEW);

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(url.isWarningPage()).isTrue();
        assertThat(created.warningPage()).isTrue();
        verifyNoInteractions(reviewQueueService);
    }

    @Test
    void anAllowedVerdictNeverDoes() {
        final var url = anonymousCreateOf(RANDOM_LINK, new LinkVerdict(Outcome.ALLOWED, List.of(), null, null));

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(url.isWarningPage()).isFalse();
        verifyNoInteractions(domainAgeService);
    }

    @Test
    void aSignedInLinkNeverDoes() {
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(7L).build());
        final var saved = ArgumentCaptor.forClass(Url.class);

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        verify(urlRepository).save(saved.capture());
        assertThat(saved.getValue().isWarningPage()).isFalse();
        assertThat(created.warningPage()).isNull();
        verifyNoInteractions(domainAgeService);
    }

    @Test
    void theSwitchOffSetsNoFlag() {
        final var url = anonymousCreateOf(RANDOM_LINK, LinkVerdict.clean());
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.registered(LocalDate.now(java.time.ZoneOffset.UTC).minusDays(3)));
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.WARNING_PAGE);

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(url.isWarningPage()).isFalse();
        assertThat(created.warningPage()).isNull();
    }

    @Test
    void aHeldLinkNeverGetsTheFlag() {
        final var url = anonymousCreateOf("https://ll.xdvqnxj.com/wqamhcsom/?r=plfN8D&t=1793210826", LinkVerdict.clean());
        when(campaignService.holdingCampaignId(any())).thenReturn(Optional.of(4L));
        when(campaignService.confirmHold(4L)).thenReturn(true);

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl("https://ll.xdvqnxj.com/wqamhcsom/?r=plfN8D&t=1793210826").build(),
                CLIENT_IP, CreatedVia.WEB);

        assertThat(url.isWarningPage()).isFalse();
        assertThat(created.warningPage()).isNull();
    }

    @Test
    void theNewLinkIsCachedWithItsFlag() {
        final var cache = new org.springframework.cache.concurrent.ConcurrentMapCache("urls");
        when(cacheManager.getCache("urls")).thenReturn(cache);
        anonymousCreateOf(RANDOM_LINK, LinkVerdict.clean());
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());

        final var created = urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(((UrlResponse) cache.get(created.shortUrl()).get()).warningPage()).isTrue();
    }

    @Test
    void theSignalsAreComputedOutsideTheTransaction() {
        final var transactionOperations = mock(TransactionOperations.class);
        when(transactionOperations.execute(any())).thenAnswer(invocation ->
                invocation.<org.springframework.transaction.support.TransactionCallback<?>>getArgument(0).doInTransaction(null));
        final var url = anonymousCreateOf(RANDOM_LINK, LinkVerdict.clean());
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());

        urlServiceIn(transactionOperations).saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        final var order = inOrder(domainAgeService, transactionOperations, urlRepository, reviewQueueService);
        order.verify(domainAgeService).age("xdvqnxj.com");
        order.verify(transactionOperations).execute(any());
        order.verify(urlRepository).save(url);
        order.verify(reviewQueueService).flag(url, List.of(RANDOM_LOOKING_DOMAIN));
    }

    @Test
    void theSignalsRunWithNoTransactionOpen() {
        final var inTransaction = new AtomicReference<Boolean>();
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> persisted(invocation.getArgument(0)));
        when(linkCheckService.check(RANDOM_LINK)).thenReturn(LinkVerdict.clean());
        when(domainAgeService.age("xdvqnxj.com")).thenAnswer(invocation -> {
            inTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            return DomainAge.unknown();
        });

        transactionalUrlService().saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(inTransaction).hasValue(false);
        verify(reviewQueueService).flag(any(Url.class), org.mockito.ArgumentMatchers.eq(List.of(RANDOM_LOOKING_DOMAIN)));
    }

    private UrlService urlServiceIn(final TransactionOperations transactionOperations) {
        return new DefaultUrlService(userService, urlValidator, apiKeyService, urlRepository, appProperties, apiKeyValidator, clickAnalyticsService,
                urlToPeekUrlConverter, createUrlToUrlConverter, urlUpdateDtoToUrlConverter, urlCache, objectMapper, meterRegistry,
                passwordEncoder, suspiciousUrlService, rateLimiter, reviewQueueService, scammerSignalService, clickCheckService, redirectChainService,
                dnsFilterCheckService,
                transactionOperations, reservedAliasService, burstAlertService, destinationCheckRepository, customDomainRegistry, customDomainRepository,
                campaignService, settingsService, withoutTransactions, anonymousLinkSignals, domainAgeRetry, LinkWarningTemplates.engine(), humanCheckService, signInFormCheckService, destinationChangeService, linkInspectionService,
                newAccounts, moderationService, aliasRules);
    }

    private Url anonymousCreateOf(final String longUrl, final LinkVerdict verdict) {
        final var url = Url.builder().longUrl(longUrl).build();
        when(createUrlToUrlConverter.convert(any(CreateUrlDto.class))).thenReturn(url);
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(url)).thenReturn(verdict);
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(url)).thenReturn(persisted(url));
        return url;
    }

    @Test
    void aSignedInUsersNewLinkIsReportedToTheBurstCheckOnceItIsCommitted() {
        final var reportedInTransaction = new AtomicReference<Boolean>();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> persisted(invocation.getArgument(0)));
        when(linkCheckService.check("https://example.com/menu")).thenReturn(LinkVerdict.clean());
        recordTransactionDuringBurstCheck(reportedInTransaction);

        transactionalUrlService().saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(reportedInTransaction).hasValue(false);
    }

    @Test
    void aLinkMadeWithAnApiKeyIsReportedToTheBurstCheckOnceItIsCommitted() {
        final var reportedInTransaction = new AtomicReference<Boolean>();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(User.builder().id(1L).build()).build());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> persisted(invocation.getArgument(0)));
        when(linkCheckService.check("https://example.com/menu")).thenReturn(LinkVerdict.clean());
        recordTransactionDuringBurstCheck(reportedInTransaction);

        transactionalUrlService().saveUrlWithApiKey(createUrlDto, "apikey", CreatedVia.API_KEY);

        assertThat(reportedInTransaction).hasValue(false);
    }

    @Test
    void anUnknownApiKeyIsRefusedBeforeTheSlowLinkCheck() {
        final var service = urlServiceWithRealLongUrlHandling();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(apiKeyService.fetchApiKeyByKey("junk")).thenThrow(new ApiKeyNotFoundException("Sent API key doesn't exist"));

        assertThatThrownBy(() -> service.saveUrlWithApiKey(createUrlDto, "junk", CreatedVia.API_KEY))
                .isInstanceOf(ApiKeyNotFoundException.class);

        verify(linkCheckService, never()).check(anyString());
        verify(safeBrowsingService, never()).checkUrlsForThreats(anyString());
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void anInvalidApiKeyIsRefusedBeforeTheSlowLinkCheck() {
        final var service = urlServiceWithRealLongUrlHandling();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        org.mockito.Mockito.doThrow(new InvalidApiKeyException("API key has expired")).when(apiKeyValidator).apiKeyExistsByKeyAndIsValid("expired");

        assertThatThrownBy(() -> service.saveUrlWithApiKey(createUrlDto, "expired", CreatedVia.API_KEY))
                .isInstanceOf(InvalidApiKeyException.class)
                .hasMessage("API key has expired");

        verify(linkCheckService, never()).check(anyString());
        verify(safeBrowsingService, never()).checkUrlsForThreats(anyString());
        verify(apiKeyService, never()).requireActive(any());
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void anonymousCreationWhileItIsSwitchedOffIsRefusedBeforeTheSlowLinkCheck() {
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.ANONYMOUS_LINKS);
        final var service = urlServiceWithRealLongUrlHandling();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();

        assertThatThrownBy(() -> service.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(ApiException.class)
                .hasMessage("Sign in to create short URLs");

        verify(linkCheckService, never()).check(anyString());
        verify(safeBrowsingService, never()).checkUrlsForThreats(anyString());
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void anApiKeyCreateOverTheRateLimitIsRefusedBeforeTheSlowLinkCheck() {
        final var service = urlServiceWithRealLongUrlHandling();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(User.builder().id(1L).build()).build());
        when(rateLimiter.tryAcquire(eq("create:user:1"), anyInt(), any())).thenReturn(false);

        assertThatThrownBy(() -> service.saveUrlWithApiKey(createUrlDto, "apikey", CreatedVia.API_KEY))
                .isInstanceOf(RateLimitExceededException.class)
                .hasMessage(CREATE_LIMIT_REFUSAL);

        verify(linkCheckService, never()).check(anyString());
        verify(safeBrowsingService, never()).checkUrlsForThreats(anyString());
        verify(apiKeyService, never()).requireActive(any());
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void aCreateOverTheRateLimitWaitsOnlyUntilTheWindowResets() {
        final var service = urlServiceWithRealLongUrlHandling();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(User.builder().id(1L).build()).build());
        when(rateLimiter.tryAcquire(eq("create:user:1"), anyInt(), any())).thenReturn(false);
        when(rateLimiter.resetsIn("create:user:1")).thenReturn(Optional.of(Duration.ofMinutes(23)));

        assertThatThrownBy(() -> service.saveUrlWithApiKey(createUrlDto, "apikey", CreatedVia.API_KEY))
                .isInstanceOfSatisfying(RateLimitExceededException.class, refusal -> assertThat(refusal.getRetryAfter()).isEqualTo(Duration.ofMinutes(23)));
    }

    @Test
    void anAnonymousCreateOverTheRateLimitIsRefusedBeforeTheSlowLinkCheck() {
        final var service = urlServiceWithRealLongUrlHandling();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(rateLimiter.tryAcquire(startsWith("create:anon"), anyInt(), any())).thenReturn(false);

        assertThatThrownBy(() -> service.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(RateLimitExceededException.class)
                .hasMessage(CREATE_LIMIT_REFUSAL);

        verify(linkCheckService, never()).check(anyString());
        verify(safeBrowsingService, never()).checkUrlsForThreats(anyString());
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void anAnonymousCreateOverTheRateLimitWaitsOnlyUntilItsNetworksWindowResets() {
        final var service = urlServiceWithRealLongUrlHandling();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        final var networkKey = RateLimiter.clientKey("create:anon", CLIENT_IP);
        when(rateLimiter.tryAcquire(eq(networkKey), anyInt(), any())).thenReturn(false);
        when(rateLimiter.resetsIn(networkKey)).thenReturn(Optional.of(Duration.ofSeconds(5)));

        assertThatThrownBy(() -> service.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOfSatisfying(RateLimitExceededException.class, refusal -> assertThat(refusal.getRetryAfter()).isEqualTo(Duration.ofSeconds(5)));
    }

    @Test
    void aFlaggedDestinationThatReusesAnAnonymousLinkQueuesThatLink() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://findfavoritedate.life/?u=f6yp608").build();
        final var url = Url.builder().longUrl("https://findfavoritedate.life/?u=f6yp608").build();
        final var existing = Url.builder().id(12L).shortUrl("v0DB3").longUrl("https://findfavoritedate.life/?u=f6yp608").active(true).build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(urlValidator.checkIfLongUrlIsNotBlocklisted(url)).thenReturn(new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(url.getLongUrl())).thenReturn(List.of(existing));

        final var result = urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(result.shortUrl()).isEqualTo("v0DB3");
        verify(reviewQueueService).flag(existing, YOUNG_DOMAIN);
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void theLinkCheckRunsBeforeTheTransactionThatSavesANewDestination() {
        final var checkedInTransaction = new AtomicReference<Boolean>();
        final var savedInTransaction = new AtomicReference<Boolean>();
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://example.com/menu").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/menu").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);
        recordTransactionDuringCheck("https://example.com/menu", checkedInTransaction);
        recordTransactionDuringSave(savedInTransaction);

        transactionalUrlService().updateUrl(update, null);

        assertThat(checkedInTransaction).hasValue(false);
        assertThat(savedInTransaction).hasValue(true);
    }

    @Test
    void theLinkCheckRunsBeforeTheTransactionThatReactivatesALink() {
        final var checkedInTransaction = new AtomicReference<Boolean>();
        final var savedInTransaction = new AtomicReference<Boolean>();
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/menu").visits(0L)
                .blockReason(BlockReason.BLOCKLIST).blockDetail("HaGeZi TIF medium").active(false).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        recordTransactionDuringCheck("https://example.com/menu", checkedInTransaction);
        recordTransactionDuringSave(savedInTransaction);

        final var result = transactionalUrlService().activateUrl(7L);

        assertThat(checkedInTransaction).hasValue(false);
        assertThat(savedInTransaction).hasValue(true);
        assertThat(result.active()).isTrue();
        assertThat(url.getBlockReason()).isNull();
    }

    @Test
    void shouldSaveUrlRandomShortUrl() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("long").build();
        final var url = Url.builder().longUrl("long").build();

        when(appProperties.getShortUrlLength()).thenReturn(1L);
        when(urlRepository.save(url)).thenReturn(persisted(url));
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);

        final var result = urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);
        assertThat(result.longUrl()).isEqualTo("long");

        verify(reservedAliasService).isReserved(url.getShortUrl());
        verify(urlRepository).aliasTakenIgnoringCase(null, url.getShortUrl());
        verify(urlValidator).longUrlInUrl(url);
    }

    @Test
    void customAliasesOffRefusesAnAlias() {
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.CUSTOM_ALIASES);
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("promo").build();
        when(createUrlToUrlConverter.convert(createUrlDto))
                .thenAnswer(invocation -> Url.builder().longUrl("https://example.com/menu").shortUrl("promo").build());
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().id(4L).owner(User.builder().id(1L).build()).build());

        assertThatThrownBy(() -> urlService.saveUrlWithApiKey(createUrlDto, "apikey", CreatedVia.API_KEY))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(CUSTOM_ALIASES_OFF);
        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, null, CreatedVia.MCP))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(CUSTOM_ALIASES_OFF);
        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.BULK))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(CUSTOM_ALIASES_OFF);
        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(CUSTOM_ALIASES_OFF);

        verify(urlRepository, never()).save(any());
    }

    @Test
    void customAliasesOffStillGivesARandomAlias() {
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.CUSTOM_ALIASES);
        final var url = signedInCreate();

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl("https://example.com/menu").build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(url.getShortUrl()).hasSize(5);
        verify(urlRepository).save(url);
    }

    @Test
    void customAliasesOffKeepsTheAliasOfALinkOnACustomDomain() {
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.CUSTOM_ALIASES);
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("menu").domain("go.example.com").build();
        final var url = Url.builder().longUrl("https://example.com/menu").shortUrl("menu").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(customDomainRepository.findUsable("go.example.com", 1L)).thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)));
        when(urlRepository.save(url)).thenReturn(persisted(url));

        final var created = urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(created.shortUrl()).isEqualTo("menu");
        verify(urlRepository).aliasTakenIgnoringCase(7L, "menu");
    }

    @Test
    void anonymousLinksPerHourFollowTheSetting() {
        SettingsServiceFixtures.change(settingsService, SettingKey.ANONYMOUS_LINKS_PER_HOUR, 3);
        anonymousCreate();

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl("https://example.com/menu").build(), CLIENT_IP, CreatedVia.WEB);

        verify(rateLimiter).tryAcquire(RateLimiter.clientKey("create:anon", CLIENT_IP), 3, Duration.ofHours(1));
    }

    @Test
    void generatedAliasSkipsReservedWords() {
        final var url = signedInCreate();
        when(reservedAliasService.isReserved(anyString())).thenReturn(true, false);

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl("https://example.com/menu").build(), CLIENT_IP, CreatedVia.WEB);

        final var candidates = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(reservedAliasService, times(2)).isReserved(candidates.capture());
        assertThat(url.getShortUrl()).hasSize(5).isEqualTo(candidates.getAllValues().getLast());
        verify(urlRepository).aliasTakenIgnoringCase(null, url.getShortUrl());
        verify(urlRepository).save(url);
    }

    @Test
    void generatedAliasSkipsTakenOnes() {
        final var url = signedInCreate();
        when(urlRepository.aliasTakenIgnoringCase(isNull(), anyString())).thenReturn(true, false);

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl("https://example.com/menu").build(), CLIENT_IP, CreatedVia.WEB);

        final var candidates = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(urlRepository, times(2)).aliasTakenIgnoringCase(isNull(), candidates.capture());
        assertThat(url.getShortUrl()).hasSize(5).isEqualTo(candidates.getAllValues().getLast());
        verify(reservedAliasService, times(2)).isReserved(anyString());
        verify(urlRepository).save(url);
    }

    @Test
    void givesUpAfterTenUnusableCandidates() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/menu").build());
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(reservedAliasService.isReserved(anyString())).thenReturn(true);

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(ShortUrlAlreadyExistsException.class)
                .hasMessage("Couldn't pick a free short URL. Try again.");

        verify(reservedAliasService, times(10)).isReserved(anyString());
        verify(urlRepository, never()).aliasTakenIgnoringCase(isNull(), anyString());
        verify(urlRepository, never()).save(any());
    }

    @Test
    void anonymousGeneratedAliasSkipsReservedWords() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        final var url = Url.builder().longUrl("https://example.com/menu").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(null);
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(reservedAliasService.isReserved(anyString())).thenReturn(true, false);
        when(urlRepository.save(url)).thenReturn(persisted(url));

        urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        final var candidates = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(reservedAliasService, times(2)).isReserved(candidates.capture());
        assertThat(url.getShortUrl()).hasSize(5).isEqualTo(candidates.getAllValues().getLast());
        assertThat(url.getOwner()).isNull();
        verify(urlRepository).save(url);
    }

    @Test
    void createRefusesACaseVariant() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("Karlo-GitHub").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/menu").shortUrl("Karlo-GitHub").build());
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(urlRepository.aliasTakenIgnoringCase(null, "Karlo-GitHub")).thenReturn(true);

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(ShortUrlAlreadyExistsException.class)
                .hasMessage(UrlValidator.SHORT_URL_TAKEN);

        verify(urlRepository, never()).save(any());
    }

    @Test
    void createRefusesABrandNameForAUser() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("paypal-login").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/menu").shortUrl("paypal-login").build());
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(suspiciousUrlService.findBrandInHandle("paypal-login")).thenReturn(Optional.of("paypal"));

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(ShortUrlAlreadyExistsException.class)
                .hasMessage("This name contains the brand name paypal, so it can't be used on hrva.cc. Try another.");

        verify(urlRepository, never()).save(any());
    }

    @Test
    void createAllowsABrandNameForAnAdmin() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("paypal-login").build();
        final var url = Url.builder().longUrl("https://example.com/menu").shortUrl("paypal-login").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.save(url)).thenReturn(persisted(url));

        final var created = urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(created.shortUrl()).isEqualTo("paypal-login");
        verify(suspiciousUrlService, never()).findBrandInHandle(anyString());
    }

    @Test
    void createKeepsTheSameMessagesAsBefore() {
        final var taken = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("taken").build();
        final var reserved = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("login").build();
        final var off = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("promo").build();
        when(createUrlToUrlConverter.convert(taken)).thenReturn(Url.builder().longUrl("https://example.com/menu").shortUrl("taken").build());
        when(createUrlToUrlConverter.convert(reserved)).thenReturn(Url.builder().longUrl("https://example.com/menu").shortUrl("login").build());
        when(createUrlToUrlConverter.convert(off)).thenReturn(Url.builder().longUrl("https://example.com/menu").shortUrl("promo").build());
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(urlRepository.aliasTakenIgnoringCase(null, "taken")).thenReturn(true);
        when(reservedAliasService.isReserved(anyString())).thenAnswer(invocation -> "login".equals(invocation.getArgument(0)));

        assertThatThrownBy(() -> urlService.saveUrlRouting(taken, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(ShortUrlAlreadyExistsException.class).hasMessage("This short URL is already taken. Try another.");
        assertThatThrownBy(() -> urlService.saveUrlRouting(reserved, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(ShortUrlAlreadyExistsException.class).hasMessage("This short URL is reserved. Try another.");
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.CUSTOM_ALIASES);
        assertThatThrownBy(() -> urlService.saveUrlRouting(off, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(UrlValidationException.class).hasMessage("Custom aliases are turned off right now.");
    }

    @Test
    void customAliasStillGoesThroughTheReservedCheck() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("promo").build();
        final var url = Url.builder().longUrl("https://example.com/menu").shortUrl("promo").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(urlRepository.save(url)).thenReturn(persisted(url));

        urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        final var order = inOrder(reservedAliasService, urlRepository);
        order.verify(reservedAliasService).isReserved("promo");
        order.verify(urlRepository).aliasTakenIgnoringCase(null, "promo");
        order.verify(urlRepository).save(url);
        assertThat(url.getShortUrl()).isEqualTo("promo");
    }

    @Test
    void aCustomAliasLostToAConcurrentCreateIsTakenAndNeverCached() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("promo").build();
        final var url = Url.builder().longUrl("https://example.com/menu").shortUrl("promo").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(urlRepository.save(url)).thenReturn(persisted(url));
        org.mockito.Mockito.doThrow(shortUrlTakenMeanwhile()).when(urlRepository).flush();

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(ShortUrlAlreadyExistsException.class)
                .hasMessage("This short URL is already taken. Try another.");

        verify(cacheManager, never()).getCache(any());
        verify(redirectChainService, never()).checkLater(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void aGeneratedAliasLostToAConcurrentCreateIsTheNoFreeAliasRefusalAndNeverCached() {
        final var url = signedInCreate();
        org.mockito.Mockito.doThrow(shortUrlTakenMeanwhile()).when(urlRepository).flush();

        assertThatThrownBy(() -> urlService.saveUrlRouting(CreateUrlDto.builder().longUrl("https://example.com/menu").build(), CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(ShortUrlAlreadyExistsException.class)
                .hasMessage("Couldn't pick a free short URL. Try again.");

        verify(urlRepository).save(url);
        verify(cacheManager, never()).getCache(any());
    }

    @Test
    void anAnonymousGeneratedAliasLostToAConcurrentCreateIsTheNoFreeAliasRefusalAndNeverCached() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        final var url = Url.builder().longUrl("https://example.com/menu").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(null);
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(url)).thenReturn(persisted(url));
        org.mockito.Mockito.doThrow(shortUrlTakenMeanwhile()).when(urlRepository).flush();

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(ShortUrlAlreadyExistsException.class)
                .hasMessage("Couldn't pick a free short URL. Try again.");

        verify(cacheManager, never()).getCache(any());
    }

    @Test
    void anotherIntegrityViolationOnCreateIsNotReportedAsATakenAlias() {
        final var tooLong = new DataIntegrityViolationException("could not execute statement",
                new DataException("Value too long for column \"LONG_URL CHARACTER VARYING(255)\"", new SQLException("Value too long", "22001")));
        signedInCreate();
        org.mockito.Mockito.doThrow(tooLong).when(urlRepository).flush();

        assertThatThrownBy(() -> urlService.saveUrlRouting(CreateUrlDto.builder().longUrl("https://example.com/menu").build(), CLIENT_IP, CreatedVia.WEB))
                .isSameAs(tooLong);
    }

    @Test
    void aLinkIsCreatedOnTheCallersDomain() {
        final var url = signedInCreate();
        final var domain = goExampleCom(CustomDomainStatus.ACTIVE);
        final var cache = new org.springframework.cache.concurrent.ConcurrentMapCache("urls");
        when(cacheManager.getCache("urls")).thenReturn(cache);
        when(customDomainRepository.findUsable("go.example.com", 1L)).thenReturn(Optional.of(domain));

        final var created = urlService.saveUrlRouting(onTheDomain(" Go.Example.com. "), CLIENT_IP, CreatedVia.WEB);

        assertThat(created.domain()).isEqualTo(new DomainRef(7L, "go.example.com"));
        assertThat(url.getDomain()).isSameAs(domain);
        assertThat(cache.get("7/" + url.getShortUrl())).isNotNull();
        assertThat(cache.get(url.getShortUrl())).isNull();
    }

    @Test
    void aBlankDomainMeansHrvaAndLooksNothingUp() {
        final var url = signedInCreate();

        final var created = urlService.saveUrlRouting(onTheDomain("  "), CLIENT_IP, CreatedVia.WEB);

        assertThat(created.domain()).isNull();
        assertThat(url.getDomain()).isNull();
        verifyNoInteractions(customDomainRepository);
    }

    @Test
    void someoneElsesOrAPendingDomainIsRefused() {
        final var createUrlDto = onTheDomain("go.example.com");
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/menu").build());
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(customDomainRepository.findUsable("go.example.com", 1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOfSatisfying(FieldValidationException.class,
                        exception -> assertThat(exception.getFieldErrors()).containsExactly(entry("domain", DOMAIN_REFUSAL)));

        verify(urlRepository, never()).save(any());
        verifyNoInteractions(reservedAliasService);
    }

    @Test
    void anonymousCannotPickADomain() {
        final var createUrlDto = onTheDomain("go.example.com");
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/menu").build());
        when(userService.getUserFromToken()).thenReturn(null);

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOfSatisfying(FieldValidationException.class,
                        exception -> assertThat(exception.getFieldErrors()).containsExactly(entry("domain", DOMAIN_REFUSAL)));

        verifyNoInteractions(customDomainRepository);
        verify(urlValidator, never()).checkIfAnonymousUrlCreationEnabled();
        verify(urlValidator, never()).checkIfLongUrlIsNotBlocklisted(any());
        verify(urlRepository, never()).save(any());
    }

    @Test
    void theDomainIsLookedUpForTheSignedInAccountSoTheQueryDecidesWhetherItIsUsable() {
        final var createUrlDto = onTheDomain("go.example.com");
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/menu").build());
        when(userService.getUserFromToken()).thenReturn(User.builder().id(42L).active(false).build());

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(FieldValidationException.class);

        verify(customDomainRepository).findUsable("go.example.com", 42L);
    }

    @Test
    void apiKeyCreatesUseTheKeyOwnersDomains() {
        final var createUrlDto = onTheDomain("go.example.com");
        final var url = Url.builder().longUrl("https://example.com/menu").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(apiKeyService.fetchApiKeyByKey("k")).thenReturn(ApiKey.builder().id(3L).owner(User.builder().id(5L).build()).build());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(customDomainRepository.findUsable("go.example.com", 5L)).thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)));
        when(urlRepository.save(url)).thenReturn(persisted(url));

        final var created = urlService.saveUrlWithApiKey(createUrlDto, "k", CreatedVia.API_KEY);

        assertThat(created.domain()).isEqualTo(new DomainRef(7L, "go.example.com"));
        verify(userService, never()).getUserFromToken();
        verify(apiKeyService).requireActive(3L);
    }

    @Test
    void anApiKeyCreateOnADomainTheOwnerCantUseNeitherSavesNorCountsTheCall() {
        final var createUrlDto = onTheDomain("go.example.com");
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/menu").build());
        when(apiKeyService.fetchApiKeyByKey("k")).thenReturn(ApiKey.builder().id(3L).owner(User.builder().id(5L).build()).build());
        when(customDomainRepository.findUsable("go.example.com", 5L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> urlService.saveUrlWithApiKey(createUrlDto, "k", CreatedVia.API_KEY))
                .isInstanceOfSatisfying(FieldValidationException.class,
                        exception -> assertThat(exception.getFieldErrors()).containsExactly(entry("domain", DOMAIN_REFUSAL)));

        verify(apiKeyService, never()).requireActive(anyLong());
        verify(urlRepository, never()).save(any());
    }

    @Test
    void aDomainRemovedWhileTheLinkIsCreatedStopsTheCreateUnderTheRowLock() {
        final var createUrlDto = onTheDomain("go.example.com");
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/menu").build());
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(customDomainRepository.findUsable("go.example.com", 1L)).thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)));
        when(customDomainRepository.findStatusForUpdate(7L)).thenReturn(Optional.of("DELETED"));

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOfSatisfying(FieldValidationException.class,
                        exception -> assertThat(exception.getFieldErrors()).containsExactly(entry("domain", DOMAIN_REFUSAL)));

        verify(customDomainRepository, times(1)).findStatusForUpdate(7L);
        verify(urlRepository, never()).save(any());
    }

    @Test
    void anApiKeyCreateLocksTheDomainRowOnlyInsideItsWriteTransaction() {
        final var createUrlDto = onTheDomain("go.example.com");
        final var url = Url.builder().longUrl("https://example.com/menu").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(apiKeyService.fetchApiKeyByKey("k")).thenReturn(ApiKey.builder().id(3L).owner(User.builder().id(5L).build()).build());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(customDomainRepository.findUsable("go.example.com", 5L)).thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)));
        when(urlRepository.save(url)).thenReturn(persisted(url));

        urlService.saveUrlWithApiKey(createUrlDto, "k", CreatedVia.API_KEY);

        final var order = inOrder(customDomainRepository, apiKeyService);
        order.verify(customDomainRepository, times(2)).findUsable("go.example.com", 5L);
        order.verify(customDomainRepository).findStatusForUpdate(7L);
        order.verify(apiKeyService).requireActive(3L);
        verify(customDomainRepository, times(1)).findStatusForUpdate(7L);
    }

    @Test
    void aDomainTheCallerCantUseCostsNoCreateTokenAndNoLinkCheck() {
        final var createUrlDto = onTheDomain("go.example.com");
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/menu").build());
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(customDomainRepository.findUsable("go.example.com", 1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOfSatisfying(FieldValidationException.class,
                        exception -> assertThat(exception.getFieldErrors()).containsExactly(entry("domain", DOMAIN_REFUSAL)));

        verify(rateLimiter, never()).tryAcquire(startsWith("create:"), anyInt(), any());
        verifyNoInteractions(urlValidator);
        verify(urlRepository, never()).save(any());
    }

    @Test
    void anApiKeyCreateOnADomainTheOwnerCantUseCostsNoCreateTokenAndNoLinkCheck() {
        final var createUrlDto = onTheDomain("go.example.com");
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/menu").build());
        when(apiKeyService.fetchApiKeyByKey("k")).thenReturn(ApiKey.builder().id(3L).owner(User.builder().id(5L).build()).build());
        when(customDomainRepository.findUsable("go.example.com", 5L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> urlService.saveUrlWithApiKey(createUrlDto, "k", CreatedVia.API_KEY))
                .isInstanceOf(FieldValidationException.class);

        verify(apiKeyValidator).apiKeyExistsByKeyAndIsValid("k");
        verify(rateLimiter, never()).tryAcquire(startsWith("create:"), anyInt(), any());
        verifyNoInteractions(urlValidator);
    }

    @Test
    void aDomainTurnedOffDuringTheChecksStopsTheCreate() {
        final var createUrlDto = onTheDomain("go.example.com");
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/menu").build());
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(customDomainRepository.findUsable("go.example.com", 1L))
                .thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)), Optional.empty());

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(FieldValidationException.class);

        verify(urlValidator).checkIfLongUrlIsNotBlocklisted(any());
        verify(customDomainRepository, times(2)).findUsable("go.example.com", 1L);
        verify(urlRepository, never()).save(any());
    }

    @Test
    void bulkChecksEachItemsDomain() {
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(customDomainRepository.findUsable("go.example.com", 1L)).thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)));
        when(customDomainRepository.findUsable("other.example.com", 1L)).thenReturn(Optional.empty());
        final var links = List.of(
                CreateUrlDto.builder().longUrl("https://example.com/1").build(),
                CreateUrlDto.builder().longUrl("https://example.com/2").domain("go.example.com").build(),
                CreateUrlDto.builder().longUrl("https://example.com/3").domain("Other.Example.com").build());

        assertThatThrownBy(() -> urlService.requireUsableDomains(links, null))
                .isInstanceOfSatisfying(FieldValidationException.class,
                        exception -> assertThat(exception.getFieldErrors()).containsExactly(entry("domain", DOMAIN_REFUSAL)));

        verify(urlRepository, never()).save(any());
    }

    @Test
    void bulkWithAKeyChecksTheKeyOwnersDomains() {
        when(apiKeyService.fetchApiKeyByKey("k")).thenReturn(ApiKey.builder().id(3L).owner(User.builder().id(5L).build()).build());
        when(customDomainRepository.findUsable("go.example.com", 5L)).thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)));

        urlService.requireUsableDomains(List.of(onTheDomain("go.example.com"), onTheDomain("GO.example.com")), "k");

        verify(apiKeyValidator).apiKeyExistsByKeyAndIsValid("k");
        verify(customDomainRepository).findUsable("go.example.com", 5L);
        verify(userService, never()).getUserFromToken();
    }

    @Test
    void bulkWithoutDomainsLooksNothingUp() {
        urlService.requireUsableDomains(List.of(CreateUrlDto.builder().longUrl("https://example.com/1").build(), onTheDomain(" ")), "k");

        verifyNoInteractions(customDomainRepository, userService, apiKeyService, apiKeyValidator);
    }

    @Test
    void anonymousBulkWithADomainIsRefused() {
        when(userService.getUserFromToken()).thenReturn(null);

        assertThatThrownBy(() -> urlService.requireUsableDomains(List.of(onTheDomain("go.example.com")), null))
                .isInstanceOf(FieldValidationException.class);

        verifyNoInteractions(customDomainRepository);
    }

    @Test
    void theSameCustomAliasOnTwoDomainsIsFine() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("menu").domain("go.example.com").build();
        final var url = Url.builder().longUrl("https://example.com/menu").shortUrl("menu").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(customDomainRepository.findUsable("go.example.com", 1L)).thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)));
        when(urlRepository.save(url)).thenReturn(persisted(url));

        final var created = urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(created.shortUrl()).isEqualTo("menu");
        assertThat(created.domain()).isEqualTo(new DomainRef(7L, "go.example.com"));
        verify(urlRepository).aliasTakenIgnoringCase(7L, "menu");
        verify(urlRepository, never()).aliasTakenIgnoringCase(isNull(), anyString());
    }

    @Test
    void aTakenAliasOnTheSameDomainIs409() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("menu").domain("go.example.com").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/menu").shortUrl("menu").build());
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(customDomainRepository.findUsable("go.example.com", 1L)).thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)));
        when(urlRepository.aliasTakenIgnoringCase(7L, "menu")).thenReturn(true);

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(ShortUrlAlreadyExistsException.class)
                .hasMessage(UrlValidator.SHORT_URL_TAKEN);

        verify(urlRepository, never()).save(any());
    }

    @Test
    void aCustomAliasLostToAConcurrentCreateOnTheSameDomainIsTaken() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("menu").domain("go.example.com").build();
        final var url = Url.builder().longUrl("https://example.com/menu").shortUrl("menu").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(customDomainRepository.findUsable("go.example.com", 1L)).thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)));
        when(urlRepository.save(url)).thenReturn(persisted(url));
        org.mockito.Mockito.doThrow(shortUrlTakenMeanwhile()).when(urlRepository).flush();

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(ShortUrlAlreadyExistsException.class)
                .hasMessage(UrlValidator.SHORT_URL_TAKEN);
    }

    @Test
    void randomAliasesArePerDomain() {
        final var url = signedInCreate();
        when(customDomainRepository.findUsable("go.example.com", 1L)).thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)));
        org.mockito.Mockito.lenient().when(urlRepository.aliasTakenIgnoringCase(isNull(), anyString())).thenReturn(true);

        urlService.saveUrlRouting(onTheDomain("go.example.com"), CLIENT_IP, CreatedVia.WEB);

        verify(urlRepository).aliasTakenIgnoringCase(7L, url.getShortUrl());
        verify(urlRepository, never()).aliasTakenIgnoringCase(isNull(), anyString());
        verify(urlRepository).save(url);
    }

    @Test
    void aRandomAliasTakenOnTheDomainIsSkipped() {
        final var url = signedInCreate();
        when(customDomainRepository.findUsable("go.example.com", 1L)).thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)));
        when(urlRepository.aliasTakenIgnoringCase(eq(7L), anyString())).thenReturn(true, false);

        urlService.saveUrlRouting(onTheDomain("go.example.com"), CLIENT_IP, CreatedVia.WEB);

        final var candidates = ArgumentCaptor.forClass(String.class);
        verify(urlRepository, times(2)).aliasTakenIgnoringCase(eq(7L), candidates.capture());
        assertThat(url.getShortUrl()).isEqualTo(candidates.getAllValues().getLast());
    }

    @Test
    void reservedAliasesApplyOnEveryDomain() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").shortUrl("login").domain("go.example.com").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/menu").shortUrl("login").build());
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(customDomainRepository.findUsable("go.example.com", 1L)).thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)));
        when(reservedAliasService.isReserved("login")).thenReturn(true);

        assertThatThrownBy(() -> urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(ShortUrlAlreadyExistsException.class)
                .hasMessage("This short URL is reserved. Try another.");

        verify(urlRepository, never()).aliasTakenIgnoringCase(any(), anyString());
        verify(urlRepository, never()).save(any());
    }

    @Test
    void randomAliasesOnADomainSkipReservedWords() {
        final var url = signedInCreate();
        when(customDomainRepository.findUsable("go.example.com", 1L)).thenReturn(Optional.of(goExampleCom(CustomDomainStatus.ACTIVE)));
        when(reservedAliasService.isReserved(anyString())).thenReturn(true, false);

        urlService.saveUrlRouting(onTheDomain("go.example.com"), CLIENT_IP, CreatedVia.WEB);

        final var candidates = ArgumentCaptor.forClass(String.class);
        verify(reservedAliasService, times(2)).isReserved(candidates.capture());
        assertThat(url.getShortUrl()).isEqualTo(candidates.getAllValues().getLast());
        verify(urlRepository).aliasTakenIgnoringCase(7L, url.getShortUrl());
    }

    @Test
    void aFreeAliasIsDrawnForTheGivenDomain() {
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.aliasTakenIgnoringCase(isNull(), anyString())).thenReturn(true, false);

        final var alias = urlService.nextFreeShortUrl(null);

        final var candidates = ArgumentCaptor.forClass(String.class);
        verify(urlRepository, times(2)).aliasTakenIgnoringCase(isNull(), candidates.capture());
        assertThat(alias).hasSize(5).isEqualTo(candidates.getAllValues().getLast());
        verify(reservedAliasService, times(2)).isReserved(anyString());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = CustomDomainStatus.class, names = "ACTIVE", mode = org.junit.jupiter.params.provider.EnumSource.Mode.EXCLUDE)
    void aLinkOnARemovedDomainCannotBeReactivated(final CustomDomainStatus status) {
        final var url = Url.builder().id(1L).shortUrl("menu").longUrl("https://example.com").visits(0L).active(false)
                .domain(goExampleCom(status)).build();
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));

        assertThatThrownBy(() -> urlService.activateUrl(1L))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(DOMAIN_OFF);

        verify(urlValidator).verifyUserAdminOrOwner(url);
        verify(urlValidator, never()).checkIfShortUrlIsFreeToReactivate(any(), any());
        verify(urlValidator, never()).checkIfUrlSafe(any());
        verify(urlRepository, never()).save(any());
        assertThat(url.isActive()).isFalse();
    }

    @Test
    void aDomainTurnedOffWhileTheLinkIsReactivatedStopsIt() {
        final var loaded = Url.builder().id(1L).shortUrl("menu").longUrl("https://example.com").visits(0L).active(false)
                .domain(goExampleCom(CustomDomainStatus.ACTIVE)).build();
        final var current = Url.builder().id(1L).shortUrl("menu").longUrl("https://example.com").visits(0L).active(false)
                .domain(goExampleCom(CustomDomainStatus.DISABLED)).build();
        when(urlRepository.findById(1L)).thenReturn(Optional.of(loaded), Optional.of(current));

        assertThatThrownBy(() -> urlService.activateUrl(1L))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(DOMAIN_OFF);

        verify(urlRepository, never()).save(any());
        assertThat(current.isActive()).isFalse();
    }

    @Test
    void aLinkOnAnActiveDomainIsReactivatedWithItsAliasCheckedOnThatDomain() {
        final var url = Url.builder().id(1L).shortUrl("menu").longUrl("https://example.com").visits(0L).active(false)
                .domain(goExampleCom(CustomDomainStatus.ACTIVE)).build();
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));
        when(urlRepository.save(url)).thenReturn(url);

        final var result = urlService.activateUrl(1L);

        verify(urlValidator).checkIfShortUrlIsFreeToReactivate(7L, "menu");
        assertThat(result.active()).isTrue();
        assertThat(result.domain()).isEqualTo(new DomainRef(7L, "go.example.com"));
    }

    @Test
    void editingNeverChangesTheDomain() {
        final var domain = goExampleCom(CustomDomainStatus.ACTIVE);
        final var url = Url.builder().id(7L).shortUrl("menu").longUrl("https://example.com").visits(0L).active(true).domain(domain).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://example.com").visitLimit(10L).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(Url.builder().id(7L).longUrl("https://example.com").visitLimit(10L).build());
        when(urlRepository.save(url)).thenReturn(url);

        final var result = urlService.updateUrl(update, null);

        assertThat(url.getDomain()).isSameAs(domain);
        assertThat(url.getVisitLimit()).isEqualTo(10L);
        assertThat(result.domain()).isEqualTo(new DomainRef(7L, "go.example.com"));
    }

    private static CreateUrlDto onTheDomain(final String domain) {
        return CreateUrlDto.builder().longUrl("https://example.com/menu").domain(domain).build();
    }

    private static CustomDomain goExampleCom(final CustomDomainStatus status) {
        return CustomDomain.builder().id(7L).hostname("go.example.com").hostnameKey("go.example.com").status(status).build();
    }

    private static DataIntegrityViolationException shortUrlTakenMeanwhile() {
        return new DataIntegrityViolationException("could not execute statement", new ConstraintViolationException(
                "could not execute statement", new SQLException("duplicate key value violates unique constraint \"ux_url_domain_short_url\"", "23505"),
                "ux_url_domain_short_url"));
    }

    private Url signedInCreate() {
        final var url = Url.builder().longUrl("https://example.com/menu").build();
        when(createUrlToUrlConverter.convert(any(CreateUrlDto.class))).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(url)).thenReturn(persisted(url));
        return url;
    }

    private Url anonymousCreate() {
        final var url = Url.builder().longUrl("https://example.com/menu").build();
        when(createUrlToUrlConverter.convert(any(CreateUrlDto.class))).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(null);
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(url)).thenReturn(persisted(url));
        return url;
    }

    private Url savedLink() {
        final var saved = org.mockito.ArgumentCaptor.forClass(Url.class);
        verify(urlRepository).save(saved.capture());
        return saved.getValue();
    }

    @Test
    void shouldReturnSavedUrlRandomShortUrl() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("long").build();
        final var url = Url.builder().longUrl("long").build();
        final var existingLongUrl = Url.builder().id(12L).longUrl("long").active(true).build();

        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(null);
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(url.getLongUrl())).thenReturn(List.of(existingLongUrl));

        final var result = urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);
        assertThat(result.longUrl()).isEqualTo("long");
        assertThat(result.active()).isTrue();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void reusingAnAnonymousLinkLogsNoAliasOrDestination(final CapturedOutput output) {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://secret-destination.example/path").build();
        final var url = Url.builder().longUrl("https://secret-destination.example/path").build();
        final var existingLongUrl = Url.builder().id(12L).shortUrl("secret-alias").longUrl("https://secret-destination.example/path").active(true).build();

        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(null);
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull(url.getLongUrl())).thenReturn(List.of(existingLongUrl));

        final var result = urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(result.shortUrl()).isEqualTo("secret-alias");
        assertThat(output)
                .contains("Long url already exists in DB")
                .doesNotContain("secret-alias")
                .doesNotContain("secret-destination.example");
    }

    @Test
    void shouldSaveUrlWithApiKey() {
        final var createUrlDto = CreateUrlDto.builder().shortUrl("").build();
        final var url = Url.builder().shortUrl("").build();
        final var api = "apikey";
        final var owner = User.builder().id(1L).build();
        final var apiKey = ApiKey.builder().id(3L).owner(owner).build();

        when(urlRepository.save(url)).thenReturn(persisted(url));
        when(apiKeyService.fetchApiKeyByKey(api)).thenReturn(apiKey);
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(appProperties.getShortUrlLength()).thenReturn(1L);

        final var result = urlService.saveUrlWithApiKey(createUrlDto, api, CreatedVia.API_KEY);
        assertThat(result).isInstanceOf(UrlResponse.class);

        verify(apiKeyValidator).apiKeyExistsByKeyAndIsValid(api);
        final var order = inOrder(apiKeyService, urlRepository);
        order.verify(apiKeyService).requireActive(3L);
        order.verify(urlRepository).save(url);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void savingWithApiKeyLogsNoDestinationOrAlias(final CapturedOutput output) {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://secret-destination.example/path").build();
        final var url = Url.builder().longUrl("https://secret-destination.example/path").build();
        final var api = "apikey";
        final var apiKey = ApiKey.builder().owner(User.builder().id(1L).build()).build();

        when(urlRepository.save(url)).thenReturn(persisted(url));
        when(apiKeyService.fetchApiKeyByKey(api)).thenReturn(apiKey);
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(appProperties.getShortUrlLength()).thenReturn(24L);

        final var result = urlService.saveUrlWithApiKey(createUrlDto, api, CreatedVia.API_KEY);

        assertThat(output)
                .contains("Saving URL for owner id=1")
                .doesNotContain("secret-destination.example")
                .doesNotContain(result.shortUrl());
    }

    @Test
    void signedInWebLinkIsStoredAsWeb() {
        signedInCreate();

        urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB);

        assertThat(savedLink().getCreatedVia()).isEqualTo(CreatedVia.WEB);
    }

    @Test
    void anonymousWebLinkIsStoredAsAnonymousWeb() {
        anonymousCreate();

        urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB);

        assertThat(savedLink().getCreatedVia()).isEqualTo(CreatedVia.ANONYMOUS_WEB);
    }

    @Test
    void signedInMcpLinkIsStoredAsMcp() {
        signedInCreate();

        urlService.saveUrlRouting(link(0), null, CreatedVia.MCP);

        assertThat(savedLink().getCreatedVia()).isEqualTo(CreatedVia.MCP);
    }

    @Test
    void anonymousMcpLinkIsStoredAsAnonymousMcp() {
        anonymousCreate();

        urlService.saveUrlRouting(link(0), null, CreatedVia.MCP);

        assertThat(savedLink().getCreatedVia()).isEqualTo(CreatedVia.ANONYMOUS_MCP);
    }

    @Test
    void apiKeyLinkStoresTheGivenChannel() {
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(User.builder().id(1L).build()).build());
        stubLinkCreation();

        urlService.saveUrlWithApiKey(link(0), "apikey", CreatedVia.API_KEY);
        urlService.saveUrlWithApiKey(link(1), "apikey", CreatedVia.BULK);

        final var saved = org.mockito.ArgumentCaptor.forClass(Url.class);
        verify(urlRepository, times(2)).save(saved.capture());
        assertThat(saved.getAllValues())
                .extracting(Url::getCreatedVia)
                .containsExactly(CreatedVia.API_KEY, CreatedVia.BULK);
    }

    @Test
    void reusedAnonymousLinkKeepsItsChannel() {
        final var createUrlDto = link(0);
        final var existing = Url.builder().id(12L).shortUrl("v0DB3").longUrl("https://example.com/0").active(true).build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(Url.builder().longUrl("https://example.com/0").build());
        when(urlRepository.findByLongUrlAndActiveTrueAndOwnerIsNull("https://example.com/0")).thenReturn(List.of(existing));

        final var result = urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(result.id()).isEqualTo(12L);
        assertThat(existing.getCreatedVia()).isNull();
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void shouldFetchUrls() {
        final var apiKey = "apikey";
        final var user = User.builder().build();
        final var key = ApiKey.builder().owner(user).build();
        final var pageable = PageRequest.of(0, 20);
        final var url = Url.builder().build();
        final var urls = new PageImpl<>(Collections.singletonList(url));

        when(apiKeyService.fetchApiKeyByKey(apiKey)).thenReturn(key);
        when(urlRepository.findAll(any(Specification.class), eq(newestFirst(pageable)))).thenReturn(urls);

        final var result = urlService.getAllMyUrls(apiKey, pageable, new UrlSearchDto());
        assertThat(result).isNotNull();
        assertThat(result.getContent()).hasSize(1);
    }

    @Test
    void shouldFetchUrlsWithSearchFilter() {
        final var apiKey = "apikey";
        final var user = User.builder().build();
        final var key = ApiKey.builder().owner(user).build();
        final var pageable = PageRequest.of(0, 20);
        final var url = Url.builder().longUrl("https://example.com").build();
        final var urls = new PageImpl<>(Collections.singletonList(url));
        final var search = new UrlSearchDto();
        search.setSearch("example");

        when(apiKeyService.fetchApiKeyByKey(apiKey)).thenReturn(key);
        when(urlRepository.findAll(any(Specification.class), eq(newestFirst(pageable)))).thenReturn(urls);

        final var result = urlService.getAllMyUrls(apiKey, pageable, search);
        assertThat(result).isNotNull();
        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().getFirst().longUrl()).isEqualTo("https://example.com");
    }

    @Test
    void shouldFetchUrlsWithActiveFilter() {
        final var apiKey = "apikey";
        final var user = User.builder().build();
        final var key = ApiKey.builder().owner(user).build();
        final var pageable = PageRequest.of(0, 20);
        final var url = Url.builder().active(true).build();
        final var urls = new PageImpl<>(Collections.singletonList(url));
        final var search = new UrlSearchDto();
        search.setActive(true);

        when(apiKeyService.fetchApiKeyByKey(apiKey)).thenReturn(key);
        when(urlRepository.findAll(any(Specification.class), eq(newestFirst(pageable)))).thenReturn(urls);

        final var result = urlService.getAllMyUrls(apiKey, pageable, search);
        assertThat(result).isNotNull();
        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().getFirst().active()).isTrue();
    }

    @Test
    void shouldFetchUrlsWithExpiredFilter() {
        final var apiKey = "apikey";
        final var user = User.builder().build();
        final var key = ApiKey.builder().owner(user).build();
        final var pageable = PageRequest.of(0, 20);
        final var url = Url.builder().expirationDate(LocalDateTime.now().minusDays(1)).build();
        final var urls = new PageImpl<>(Collections.singletonList(url));
        final var search = new UrlSearchDto();
        search.setExpired(true);

        when(apiKeyService.fetchApiKeyByKey(apiKey)).thenReturn(key);
        when(urlRepository.findAll(any(Specification.class), eq(newestFirst(pageable)))).thenReturn(urls);

        final var result = urlService.getAllMyUrls(apiKey, pageable, search);
        assertThat(result).isNotNull();
        assertThat(result.getContent()).hasSize(1);
    }

    @Test
    void shouldFetchUrlsWithDateRangeFilter() {
        final var apiKey = "apikey";
        final var user = User.builder().build();
        final var key = ApiKey.builder().owner(user).build();
        final var pageable = PageRequest.of(0, 20);
        final var url = Url.builder().createDate(LocalDateTime.now()).build();
        final var urls = new PageImpl<>(Collections.singletonList(url));
        final var search = new UrlSearchDto();
        search.setDateFrom(LocalDateTime.now().minusDays(7));
        search.setDateTo(LocalDateTime.now().plusDays(1));

        when(apiKeyService.fetchApiKeyByKey(apiKey)).thenReturn(key);
        when(urlRepository.findAll(any(Specification.class), eq(newestFirst(pageable)))).thenReturn(urls);

        final var result = urlService.getAllMyUrls(apiKey, pageable, search);
        assertThat(result).isNotNull();
        assertThat(result.getContent()).hasSize(1);
    }

    @Test
    void shouldSaveUrlForLoggedInUserWithoutApiKey() {
        final var createUrlDto = CreateUrlDto.builder().shortUrl("").build();
        final var url = Url.builder().shortUrl("").build();
        final var user = User.builder().id(1L).build();

        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(user);
        when(urlRepository.save(url)).thenReturn(persisted(url));
        when(appProperties.getShortUrlLength()).thenReturn(1L);

        final var result = urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);
        assertThat(result).isInstanceOf(UrlResponse.class);

        verify(apiKeyValidator, org.mockito.Mockito.never()).apiKeyExistsByKeyAndIsValid(any());
        verify(apiKeyService, org.mockito.Mockito.never()).requireActive(any());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void savingForSignedInUserLogsNoDestinationOrAlias(final CapturedOutput output) {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://secret-destination.example/path").build();
        final var url = Url.builder().longUrl("https://secret-destination.example/path").build();
        final var user = User.builder().id(1L).build();

        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(user);
        when(urlRepository.save(url)).thenReturn(persisted(url));
        when(appProperties.getShortUrlLength()).thenReturn(24L);

        final var result = urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(output)
                .contains("Saving URL for owner id=1")
                .doesNotContain("secret-destination.example")
                .doesNotContain(result.shortUrl());
    }

    @Test
    void theEleventhAnonymousLinkFromOneNetworkWithinAnHourIsRefusedAndNotSaved() {
        final var limiter = new CountingRateLimiter();
        final var service = urlServiceLimitedBy(limiter);
        stubLinkCreation();

        IntStream.range(0, 10).forEach(index -> service.saveUrlRouting(link(index), CLIENT_IP, CreatedVia.WEB));

        assertThatThrownBy(() -> service.saveUrlRouting(link(10), CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(RateLimitExceededException.class)
                .hasMessage(CREATE_LIMIT_REFUSAL);
        verify(urlRepository, times(10)).save(any(Url.class));

        assertThat(service.saveUrlRouting(link(11), "198.51.100.4", CreatedVia.WEB).longUrl()).isEqualTo("https://example.com/11");
        assertThat(limiter.counts).containsOnlyKeys(
                RateLimiter.clientKey("create:anon", CLIENT_IP),
                RateLimiter.clientKey("create:anon", "198.51.100.4"));
        assertThat(limiter.windows).containsOnly(Duration.ofHours(1));
    }

    @Test
    void theSixtyFirstLinkByOneAccountWithinAnHourIsRefusedOnTheWebAndWithAnApiKey() {
        final var limiter = new CountingRateLimiter();
        final var service = urlServiceLimitedBy(limiter);
        final var owner = User.builder().id(1L).authorities(List.of(Authorities.builder().name("ROLE_USER").build())).build();
        final var apiKey = ApiKey.builder().id(3L).owner(owner).build();
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(owner);
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(apiKey);

        IntStream.range(0, 30).forEach(index -> service.saveUrlRouting(link(index), CLIENT_IP, CreatedVia.WEB));
        IntStream.range(30, 60).forEach(index -> service.saveUrlWithApiKey(link(index), "apikey", CreatedVia.API_KEY));

        assertThatThrownBy(() -> service.saveUrlWithApiKey(link(60), "apikey", CreatedVia.API_KEY))
                .isInstanceOf(RateLimitExceededException.class)
                .hasMessage(CREATE_LIMIT_REFUSAL);
        assertThatThrownBy(() -> service.saveUrlRouting(link(61), CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(RateLimitExceededException.class)
                .hasMessage(CREATE_LIMIT_REFUSAL);
        verify(urlRepository, times(60)).save(any(Url.class));
        verify(apiKeyService, times(30)).requireActive(3L);
        assertThat(limiter.counts).containsOnlyKeys("create:user:1");
        assertThat(limiter.windows).containsOnly(Duration.ofHours(1));
    }

    @Test
    void adminsAreNeverLimited() {
        final var limiter = new CountingRateLimiter();
        final var service = urlServiceLimitedBy(limiter);
        final var admin = User.builder().id(2L).authorities(List.of(Authorities.builder().name("ROLE_ADMIN").build())).build();
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(admin);
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(admin).build());

        IntStream.range(0, 61).forEach(index -> service.saveUrlRouting(link(index), CLIENT_IP, CreatedVia.WEB));
        IntStream.range(61, 122).forEach(index -> service.saveUrlWithApiKey(link(index), "apikey", CreatedVia.API_KEY));

        verify(urlRepository, times(122)).save(any(Url.class));
        assertThat(limiter.counts).isEmpty();
    }

    @Test
    void eachCreateCountsOnceSoABulkRequestCountsEveryLink() {
        final var limiter = new CountingRateLimiter();
        final var service = urlServiceLimitedBy(limiter);
        final var owner = User.builder().id(1L).build();
        stubLinkCreation();
        when(userService.getUserFromToken()).thenReturn(owner);

        List.of(link(0), link(1), link(2)).forEach(dto -> service.saveUrlRouting(dto, CLIENT_IP, CreatedVia.WEB));

        assertThat(limiter.counts).containsExactlyEntriesOf(Map.of("create:user:1", 3));
    }

    @Test
    void aSignedInCreateIsRefusedWithA503WhileTheRateLimiterIsDown() {
        when(createUrlToUrlConverter.convert(any())).thenReturn(Url.builder().longUrl("https://example.com/1").build());
        when(rateLimiter.tryAcquire(startsWith("create:"), anyInt(), any()))
                .thenThrow(new RateLimiterUnavailableException(new RuntimeException("down")));
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());

        assertThatThrownBy(() -> urlService.saveUrlRouting(link(1), CLIENT_IP, CreatedVia.WEB))
                .isInstanceOfSatisfying(ServiceBusyException.class, refusal -> {
                    assertThat(refusal).hasMessage("Links can't be made right now. Try again in a minute.");
                    assertThat(refusal.getRetryAfter()).isEqualTo(Duration.ofMinutes(1));
                });

        verify(rateLimiter).tryAcquire("create:user:1", 60, Duration.ofHours(1));
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void anAdminsCreateNeverAsksTheRateLimiterSoItWorksWhileTheLimiterIsDown() {
        stubLinkCreation();
        lenient().when(rateLimiter.tryAcquire(startsWith("create:"), anyInt(), any()))
                .thenThrow(new RateLimiterUnavailableException(new RuntimeException("down")));
        when(userService.getUserFromToken()).thenReturn(User.builder().id(2L).authorities(List.of(Authorities.builder().name("ROLE_ADMIN").build())).build());

        final var created = urlService.saveUrlRouting(link(1), CLIENT_IP, CreatedVia.WEB);

        assertThat(created.longUrl()).isEqualTo("https://example.com/1");
        verify(rateLimiter, never()).tryAcquire(anyString(), anyInt(), any());
        verify(urlRepository).save(any(Url.class));
    }

    @Test
    void anAnonymousCreateIsRefusedWithA503WhileTheRateLimiterIsDown() {
        when(createUrlToUrlConverter.convert(any())).thenReturn(Url.builder().longUrl("https://example.com/0").build());
        when(rateLimiter.tryAcquire(startsWith("create:"), anyInt(), any()))
                .thenThrow(new RateLimiterUnavailableException(new RuntimeException("down")));

        assertThatThrownBy(() -> urlService.saveUrlRouting(link(0), CLIENT_IP, CreatedVia.WEB, HUMAN_CHECK_TOKEN))
                .isInstanceOfSatisfying(ServiceBusyException.class, refusal -> {
                    assertThat(refusal).hasMessage("Links without an account can't be made right now. Try again in a minute, or sign in.");
                    assertThat(refusal.getRetryAfter()).isEqualTo(Duration.ofMinutes(1));
                });

        verify(rateLimiter).tryAcquire(RateLimiter.clientKey("create:anon", CLIENT_IP), 10, Duration.ofHours(1));
        verifyNoInteractions(humanCheckService);
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void anonymousLinksWithoutAClientIpAreLeftToTheCallersOwnLimit() {
        stubLinkCreation();

        urlService.saveUrlRouting(link(0), null, CreatedVia.WEB);

        verify(rateLimiter, never()).tryAcquire(startsWith("create:"), anyInt(), any());
        verify(urlRepository).save(any(Url.class));
    }

    @Test
    void reactivatingALinkFollowsItsRedirectChainAgainLikeANewLink() {
        final var url = Url.builder().id(1L).shortUrl("promo").longUrl("https://example.com").active(false).build();
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));

        urlService.activateUrl(1L);

        verify(redirectChainService).checkLater(1L);
    }

    @Test
    void reactivatingALinkChecksItAgainstTheDnsFilters() {
        final var url = Url.builder().id(1L).shortUrl("promo").longUrl("https://example.com").active(false).build();
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));

        urlService.activateUrl(1L);

        verify(dnsFilterCheckService).checkLater(1L);
    }

    @Test
    void anAdminCannotTurnOnALinkTheDnsFiltersStillBlock() {
        final var url = Url.builder().id(1L).shortUrl("promo").longUrl("https://poshmark.id653655.shop/1").active(false)
                .blockReason(BlockReason.DNS_FILTERS).blockDetail("Quad9, Cloudflare").blockedAt(java.time.LocalDateTime.now()).build();
        lenient().when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));
        when(dnsFilterCheckService.blockingFilters(url)).thenReturn(List.of("Quad9", "Cloudflare"));

        assertThatThrownBy(() -> urlService.activateUrl(1L))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage("This destination is still blocked: DNS filters Quad9, Cloudflare. An Allow rule for the domain keeps the link on.");

        verify(urlRepository, never()).save(any());
        verify(dnsFilterCheckService, never()).checkLater(anyLong());
        assertThat(url.getBlockReason()).isEqualTo(BlockReason.DNS_FILTERS);
    }

    @Test
    void anAdminTurnsOnADnsBlockedLinkOnceTheFiltersNoLongerBlockIt() {
        final var url = Url.builder().id(1L).shortUrl("promo").longUrl("https://example.com").active(false)
                .blockReason(BlockReason.DNS_FILTERS).blockDetail("Quad9, Cloudflare").blockedAt(java.time.LocalDateTime.now()).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(dnsFilterCheckService.blockingFilters(url)).thenReturn(List.of());

        assertThat(urlService.activateUrl(1L).active()).isTrue();

        verify(dnsFilterCheckService).blockingFilters(url);
        verify(dnsFilterCheckService).checkLater(1L);
        assertThat(url.getBlockReason()).isNull();
    }

    @Test
    void turningOnALinkBlockedForAnotherReasonDoesNotAskTheDnsFilters() {
        final var url = Url.builder().id(1L).shortUrl("promo").longUrl("https://example.com").active(false)
                .blockReason(BlockReason.SAFE_BROWSING).blockDetail("MALWARE").blockedAt(java.time.LocalDateTime.now()).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(urlService.activateUrl(1L).active()).isTrue();

        verify(dnsFilterCheckService, never()).blockingFilters(any());
    }

    @Test
    void creatingALinkChecksItAgainstTheDnsFiltersAndAFailingExecutorNeverFailsIt() {
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://example.com/menu").build();
        final var url = Url.builder().longUrl("https://example.com/menu").build();
        when(createUrlToUrlConverter.convert(createUrlDto)).thenReturn(url);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(appProperties.getShortUrlLength()).thenReturn(5L);
        when(urlRepository.save(url)).thenReturn(persisted(url));
        org.mockito.Mockito.doThrow(new org.springframework.core.task.TaskRejectedException("executor is shutting down"))
                .when(dnsFilterCheckService).checkLater(1L);

        final var result = urlService.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB);

        assertThat(result.id()).isEqualTo(1L);
        verify(dnsFilterCheckService).checkLater(1L);
    }

    @Test
    void repointingALinkChecksTheNewDestinationAgainstTheDnsFiltersAndAPlainEditDoesNot() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var plain = UrlUpdateDto.builder().id(7L).tags(java.util.Set.of("x")).build();
        final var unchanged = Url.builder().id(7L).shortUrl("abc").longUrl("https://old.example").visits(0L).active(true).build();
        final var update = UrlUpdateDto.builder().id(7L).longUrl("https://new.example").build();
        final var changed = Url.builder().id(7L).shortUrl("abc").longUrl("https://new.example").visits(0L).active(true).build();
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlRepository.findById(7L)).thenReturn(Optional.of(url));
        when(urlRepository.save(url)).thenReturn(url);
        when(urlUpdateDtoToUrlConverter.convert(plain)).thenReturn(unchanged);
        when(urlUpdateDtoToUrlConverter.convert(update)).thenReturn(changed);

        urlService.updateUrl(plain, null);
        verify(dnsFilterCheckService, never()).checkLater(anyLong());

        urlService.updateUrl(update, null);
        verify(dnsFilterCheckService).checkLater(7L);
    }

    @Test
    void turningALinkBackOnInAnEditFollowsItsRedirectChainAndAPlainEditDoesNot() {
        final var off = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).active(false).build();
        final var edited = Url.builder().id(7L).shortUrl("abc").longUrl("https://same.example").visits(0L).build();
        when(urlRepository.findById(7L)).thenReturn(Optional.of(off));
        when(urlRepository.save(off)).thenReturn(off);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());

        final var plain = UrlUpdateDto.builder().id(7L).tags(java.util.Set.of("x")).build();
        when(urlUpdateDtoToUrlConverter.convert(plain)).thenReturn(edited);
        urlService.updateUrl(plain, null);
        verify(redirectChainService, never()).checkLater(anyLong());

        final var turnOn = UrlUpdateDto.builder().id(7L).active(true).build();
        when(urlUpdateDtoToUrlConverter.convert(turnOn)).thenReturn(edited);
        urlService.updateUrl(turnOn, null);
        verify(redirectChainService).checkLater(7L);
        verify(urlValidator).checkIfDestinationNotBlocked(edited);
    }

    @Test
    void anExpiredLinkIsNotReactivatedUntilItsExpiryIsEdited() {
        final var url = Url.builder().id(1L).shortUrl("promo").longUrl("https://example.com")
                .expirationDate(java.time.LocalDateTime.now().minusMinutes(1)).active(false).build();
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));

        assertThatThrownBy(() -> urlService.activateUrl(1L))
                .isInstanceOf(cc.hrva.urlshortener.exception.LinkExpiredException.class)
                .hasMessage("This link has expired. Edit it to set a later expiry or remove it first.");

        verify(urlValidator, never()).checkIfDestinationNotBlocked(any());
        verify(urlRepository, never()).save(any());
    }

    @Test
    void reactivatingRefusesALinkToOurOwnHostLikeANewLink() {
        final var url = Url.builder().id(1L).shortUrl("promo").longUrl("https://hrva.cc/abc").active(false).build();
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));
        org.mockito.Mockito.doThrow(new UrlValidationException(OWN_LINK_REFUSAL)).when(urlValidator).checkIfLongUrlIsNotOwnLink(url);

        assertThatThrownBy(() -> urlService.activateUrl(1L))
                .isInstanceOf(UrlValidationException.class);

        verify(urlRepository, never()).save(any());
    }

    @Test
    void turningOnALinkToAListedShortenerIsAllowed() {
        final var owner = User.builder().id(1L).build();
        final var url = Url.builder().id(1L).shortUrl("promo").longUrl("https://bit.ly/abc").owner(owner).active(false).build();
        when(appProperties.getServerUrl()).thenReturn("https://hrva.cc");
        lenient().when(hostLists.lookup("bit.ly")).thenReturn(new HostListing(true, false, BrandSite.NOT_LISTED));
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userService.getUserFromToken()).thenReturn(owner);
        when(linkCheckService.check("https://bit.ly/abc")).thenReturn(LinkVerdict.clean());

        assertThat(urlServiceWithRealLongUrlHandling().activateUrl(1L).active()).isTrue();

        verify(urlRepository).save(url);
        verify(redirectChainService).checkLater(1L);
    }

    @Test
    void anOwnerReactivatingAFlaggedDestinationSendsItToReviewLikeANewLink() {
        final var url = Url.builder().id(1L).shortUrl("promo").longUrl("https://young.example").active(false).build();
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userService.getUserFromToken()).thenReturn(User.builder().id(1L).build());
        when(urlValidator.checkIfDestinationNotBlocked(url)).thenReturn(new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));

        urlService.activateUrl(1L);

        final var order = inOrder(urlRepository, reviewQueueService);
        order.verify(urlRepository).save(url);
        order.verify(reviewQueueService).flag(url, YOUNG_DOMAIN);
    }

    @Test
    void anAdminReactivatingAFlaggedDestinationDoesNotSendItBackToReview() {
        final var url = Url.builder().id(1L).shortUrl("promo").longUrl("https://young.example").active(false).build();
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userService.getUserFromToken()).thenReturn(admin());
        when(urlValidator.checkIfDestinationNotBlocked(url)).thenReturn(new LinkVerdict(Outcome.FLAG, YOUNG_DOMAIN, null, null));

        assertThat(urlService.activateUrl(1L).active()).isTrue();

        verify(reviewQueueService, never()).flag(any(), any());
    }

    @Test
    void reactivationChecksTheBlockTheAliasAndSafetyBeforeSaving() {
        final var url = Url.builder().id(1L).shortUrl("promo").longUrl("https://example.com")
                .threatType(cc.hrva.urlshortener.model.enums.ThreatType.MALWARE)
                .blockReason(cc.hrva.urlshortener.model.enums.BlockReason.SAFE_BROWSING).blockDetail("MALWARE")
                .blockedAt(java.time.LocalDateTime.now()).active(false).build();
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> invocation.getArgument(0));

        final var result = urlService.activateUrl(1L);

        final var order = inOrder(urlValidator, urlRepository);
        order.verify(urlValidator).verifyUserAdminOrOwner(url);
        order.verify(urlValidator).checkIfUrlNotBlocked(url);
        order.verify(urlValidator).checkIfShortUrlIsFreeToReactivate(null, "promo");
        order.verify(urlValidator).checkIfLongUrlIsNotOwnLink(url);
        order.verify(urlValidator).checkIfDestinationNotBlocked(url);
        order.verify(urlValidator).checkIfUrlSafe(url);
        order.verify(urlRepository).save(url);
        assertThat(result.active()).isTrue();
        assertThat(url.getThreatType()).isNull();
        assertThat(url.getBlockReason()).isNull();
        assertThat(url.getBlockDetail()).isNull();
        assertThat(url.getBlockedAt()).isNull();
    }

    @Test
    void shouldActivateUrl() {
        final var url = Url.builder().id(1L).active(false).build();
        final var activatedUrl = Url.builder().id(1L).active(true).build();
        when(urlRepository.findById(1L)).thenReturn(Optional.of(url));
        when(urlRepository.save(any(Url.class))).thenReturn(activatedUrl);

        final var result = urlService.activateUrl(1L);
        assertThat(result.active()).isTrue();
    }

    @Test
    void unlockStopsGuessingAfterTooManyAttempts() {
        when(rateLimiter.tryAcquire(org.mockito.ArgumentMatchers.startsWith("unlock:"), org.mockito.ArgumentMatchers.anyInt(), any())).thenReturn(false);

        assertThatThrownBy(() -> urlService.unlockUrl(null, "board", "guess", CLICK))
                .isInstanceOf(cc.hrva.urlshortener.exception.RateLimitExceededException.class)
                .hasMessage("Too many password attempts. Try again in a few minutes.");
        verify(passwordEncoder, never()).matches(any(), any());
    }

    @Test
    void unlockWaitsOnlyUntilTheLimitThatRefusedResets() {
        final var clientKey = RateLimiter.clientKey("unlock:board", CLICK.clientIp());
        when(rateLimiter.tryAcquire(eq(clientKey), anyInt(), any())).thenReturn(true);
        when(rateLimiter.tryAcquire(eq("unlock:board"), anyInt(), any())).thenReturn(false);
        when(rateLimiter.resetsIn("unlock:board")).thenReturn(Optional.of(Duration.ofSeconds(61)));

        assertThatThrownBy(() -> urlService.unlockUrl(null, "board", "guess", CLICK))
                .isInstanceOfSatisfying(RateLimitExceededException.class, refusal -> assertThat(refusal.getRetryAfter()).isEqualTo(Duration.ofSeconds(61)));
        verify(rateLimiter, never()).resetsIn(clientKey);
    }

    @Test
    void unlockWaitsForTheNetworksLimitWhenThatOneRefused() {
        final var clientKey = RateLimiter.clientKey("unlock:board", CLICK.clientIp());
        when(rateLimiter.tryAcquire(eq(clientKey), anyInt(), any())).thenReturn(false);
        when(rateLimiter.resetsIn(clientKey)).thenReturn(Optional.of(Duration.ofSeconds(8)));

        assertThatThrownBy(() -> urlService.unlockUrl(null, "board", "guess", CLICK))
                .isInstanceOfSatisfying(RateLimitExceededException.class, refusal -> assertThat(refusal.getRetryAfter()).isEqualTo(Duration.ofSeconds(8)));
        verify(rateLimiter, never()).tryAcquire(eq("unlock:board"), anyInt(), any());
    }

    @Test
    void unlockIsRefusedWithA503WhileTheRateLimiterIsDown() {
        when(rateLimiter.tryAcquire(any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                .thenThrow(new RateLimiterUnavailableException(new RuntimeException("down")));

        assertThatThrownBy(() -> urlService.unlockUrl(null, "a", "secret", CLICK))
                .isInstanceOfSatisfying(ServiceBusyException.class, refusal -> {
                    assertThat(refusal).hasMessage("Password checks are paused for a moment. Try again in a minute.");
                    assertThat(refusal.getRetryAfter()).isEqualTo(Duration.ofMinutes(1));
                });

        verifyNoInteractions(urlRepository, passwordEncoder, clickAnalyticsService);
    }

    @Test
    void shouldUnlockWithCorrectPassword() {
        final var url = Url.builder().id(1L).shortUrl("a").longUrl("https://a.com").active(true).passwordHash("hash").build();
        when(urlRepository.findActive(null, "a")).thenReturn(Optional.of(url));
        when(passwordEncoder.matches("pw", "hash")).thenReturn(true);

        final var result = urlService.unlockUrl(null, "a", "pw", CLICK);

        assertThat(result.longUrl()).isEqualTo("https://a.com");
    }

    @Test
    void shouldRejectUnlockWithWrongPassword() {
        final var url = Url.builder().id(1L).shortUrl("a").longUrl("https://a.com").active(true).passwordHash("hash").build();
        when(urlRepository.findActive(null, "a")).thenReturn(Optional.of(url));
        when(passwordEncoder.matches("nope", "hash")).thenReturn(false);

        assertThatThrownBy(() -> urlService.unlockUrl(null, "a", "nope", CLICK))
                .isInstanceOf(cc.hrva.urlshortener.exception.NoAuthorizationException.class);
    }

    @Test
    void shouldUnlockNonProtectedUrlWithoutPasswordCheck() {
        final var url = Url.builder().id(1L).shortUrl("a").longUrl("https://a.com").active(true).build();
        when(urlRepository.findActive(null, "a")).thenReturn(Optional.of(url));

        final var result = urlService.unlockUrl(null, "a", null, CLICK);

        assertThat(result.longUrl()).isEqualTo("https://a.com");
    }

    @Test
    void unlockRateLimitKeysOnTheClientOfTheClick() {
        final var url = Url.builder().id(7L).shortUrl("a").longUrl("https://a.com").active(true).passwordHash("hash").build();
        when(urlRepository.findActive(null, "a")).thenReturn(Optional.of(url));
        when(passwordEncoder.matches("pw", "hash")).thenReturn(true);

        urlService.unlockUrl(null, "a", "pw", CLICK);

        verify(rateLimiter).tryAcquire(RateLimiter.clientKey("unlock:a", CLIENT_IP), 10, Duration.ofMinutes(15));
        verify(rateLimiter).tryAcquire("unlock:a", 50, Duration.ofMinutes(15));
    }

    @Test
    void unlockRecordsTheClickWithAnUnknownReferrer() {
        final var url = Url.builder().id(7L).shortUrl("a").longUrl("https://a.com").active(true).passwordHash("hash").build();
        when(urlRepository.findActive(null, "a")).thenReturn(Optional.of(url));
        when(passwordEncoder.matches("pw", "hash")).thenReturn(true);

        assertThat(urlService.unlockUrl(null, "a", "pw", CLICK).longUrl()).isEqualTo("https://a.com");

        verify(clickAnalyticsService).recordClick(7L, CLICK.withUnknownReferrer());
    }

    @Test
    void unlockingALimitedLinkUsesAnOpen() {
        final var url = Url.builder().id(7L).shortUrl("a").longUrl("https://a.com").active(true).passwordHash("hash").visits(0L).visitLimit(2L).build();
        when(urlRepository.findActive(null, "a")).thenReturn(Optional.of(url));
        when(passwordEncoder.matches("pw", "hash")).thenReturn(true);
        when(urlRepository.consumeOpen(7L)).thenReturn(1);

        assertThat(urlService.unlockUrl(null, "a", "pw", CLICK).longUrl()).isEqualTo("https://a.com");

        verify(urlRepository).consumeOpen(7L);
        verify(clickAnalyticsService).recordClick(7L, CLICK.withUnknownReferrer());
    }

    @Test
    void unlockingALinkWithNoOpenLeftSendsTheVisitorToTheUnavailablePage() {
        final var url = Url.builder().id(7L).shortUrl("a").longUrl("https://a.com").active(true).passwordHash("hash").visits(0L).visitLimit(2L).build();
        when(urlRepository.findActive(null, "a")).thenReturn(Optional.of(url));
        when(passwordEncoder.matches("pw", "hash")).thenReturn(true);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(urlRepository.consumeOpen(7L)).thenReturn(0);

        assertThat(urlService.unlockUrl(null, "a", "pw", CLICK).longUrl()).isEqualTo(FRONTEND + "/unavailable?s=a&reason=limit");

        verify(clickAnalyticsService, never()).recordClick(any(), any());
    }

    @Test
    void unlockAnswersABotOnAVisitLimitedLinkAsMissing() {
        final var url = Url.builder().id(7L).shortUrl("a").longUrl("https://a.com").active(true).passwordHash("hash").visits(0L).visitLimit(1L).build();
        when(urlRepository.findActive(null, "a")).thenReturn(Optional.of(url));
        when(passwordEncoder.matches("pw", "hash")).thenReturn(true);
        when(clickAnalyticsService.isBot(CLICK)).thenReturn(true);

        assertThatThrownBy(() -> urlService.unlockUrl(null, "a", "pw", CLICK))
                .isInstanceOf(UrlNotFoundException.class)
                .hasMessage("URL doesn't exist");

        verify(clickAnalyticsService).recordClick(7L, CLICK.withUnknownReferrer());
        verify(clickCheckService, never()).mayRedirect(org.mockito.ArgumentMatchers.anyLong(), any());
    }

    @Test
    void shouldReturnMyDistinctTags() {
        final var user = User.builder().id(1L).email("u@example.com").build();
        when(userService.getUserFromToken()).thenReturn(user);
        when(urlRepository.findDistinctTagsByOwner(user)).thenReturn(java.util.List.of("work", "campaign"));

        final var tags = urlService.getMyTags(null);

        assertThat(tags).containsExactly("work", "campaign");
    }

    @Test
    void shouldRejectMalformedLongUrlWhenSavingUrl() {
        final var service = urlServiceWithRealLongUrlHandling();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https//wedding.hrva.cc").build();

        assertThatThrownBy(() -> service.saveUrlRouting(createUrlDto, CLIENT_IP, CreatedVia.WEB))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage("That doesn't look like a valid web address. Check the URL and try again.");

        verify(safeBrowsingService, never()).checkUrlsForThreats(anyString());
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void shouldRejectMalformedLongUrlWhenSavingUrlWithApiKey() {
        final var service = urlServiceWithRealLongUrlHandling();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https//wedding.hrva.cc").build();
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(User.builder().id(1L).build()).build());

        assertThatThrownBy(() -> service.saveUrlWithApiKey(createUrlDto, "apikey", CreatedVia.API_KEY))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage("That doesn't look like a valid web address. Check the URL and try again.");

        verify(safeBrowsingService, never()).checkUrlsForThreats(anyString());
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void shouldRejectLinksToOurOwnHostWhenSavingUrlWithApiKey() {
        when(appProperties.getServerUrl()).thenReturn("https://hrva.cc");
        final var service = urlServiceWithRealLongUrlHandling();
        final var createUrlDto = CreateUrlDto.builder().longUrl("https://hrva.cc/3abc").build();
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(User.builder().id(1L).build()).build());

        assertThatThrownBy(() -> service.saveUrlWithApiKey(createUrlDto, "apikey", CreatedVia.API_KEY))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(OWN_LINK_REFUSAL);

        verify(linkCheckService, never()).check(anyString());
        verify(safeBrowsingService, never()).checkUrlsForThreats(anyString());
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void theAdminListWithoutASortComesNewestFirstWithTheIdBreakingTies() {
        when(urlRepository.findAll(any(Pageable.class))).thenReturn(Page.empty());

        urlService.getAllUrls(PageRequest.of(1, 20), new UrlSearchDto());

        verify(urlRepository).findAll(PageRequest.of(1, 20, Sort.by(Sort.Order.desc("createDate"), Sort.Order.desc("id"))));
    }

    @Test
    void theAdminListSortsLinksWithoutAnOwnerLastAndBreaksTiesNewestFirst() {
        when(urlRepository.findAll(any(Pageable.class))).thenReturn(Page.empty());

        urlService.getAllUrls(PageRequest.of(0, 20, Sort.by(Sort.Order.desc("owner.email"))), new UrlSearchDto());

        verify(urlRepository).findAll(PageRequest.of(0, 20,
                Sort.by(Sort.Order.desc("owner.email").nullsLast(), Sort.Order.desc("createDate"), Sort.Order.desc("id"))));
    }

    @Test
    void theAdminListRefusesToSortByAFieldOffTheList() {
        assertThatThrownBy(() -> urlService.getAllUrls(PageRequest.of(0, 20, Sort.by("owner.password")), new UrlSearchDto()))
                .isInstanceOf(InvalidSortException.class)
                .hasMessage("Sort must be id, shortUrl, longUrl, createDate, lastAccessed, expirationDate, visits, visitLimit, active or owner.email");
        verifyNoInteractions(urlRepository);
    }

    @Test
    void myLinksWithoutASortComeNewestFirstAndRefuseAFieldOffTheList() {
        final var user = User.builder().id(5L).build();
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(user).build());
        when(urlRepository.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());

        urlService.getAllMyUrls("apikey", PageRequest.of(0, 20), new UrlSearchDto());

        verify(urlRepository).findAll(any(Specification.class), eq(PageRequest.of(0, 20, Sort.by(Sort.Order.desc("createDate"), Sort.Order.desc("id")))));
        assertThatThrownBy(() -> urlService.getAllMyUrls("apikey", PageRequest.of(0, 20, Sort.by("passwordHash")), new UrlSearchDto()))
                .isInstanceOf(InvalidSortException.class)
                .hasMessage("Sort must be id, shortUrl, longUrl, createDate, lastAccessed, expirationDate, visits, visitLimit or active");
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "lastAccessed", "visitLimit"})
    void myLinksStillSortByTheFieldsTheyTookBeforeTheWhitelist(final String field) {
        final var user = User.builder().id(5L).build();
        when(apiKeyService.fetchApiKeyByKey("apikey")).thenReturn(ApiKey.builder().owner(user).build());
        when(urlRepository.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());

        urlService.getAllMyUrls("apikey", PageRequest.of(0, 20, Sort.by(Sort.Order.asc(field))), new UrlSearchDto());

        verify(urlRepository).findAll(any(Specification.class), eq(PageRequest.of(0, 20, Sort.by(Sort.Order.asc(field))
                .and(field.equals("id") ? Sort.by(Sort.Order.desc("createDate")) : Sort.by(Sort.Order.desc("createDate"), Sort.Order.desc("id"))))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "lastAccessed", "visitLimit"})
    void theAdminListStillSortsByTheFieldsItTookBeforeTheWhitelist(final String field) {
        when(urlRepository.findAll(any(Pageable.class))).thenReturn(Page.empty());

        urlService.getAllUrls(PageRequest.of(0, 20, Sort.by(Sort.Order.desc(field))), new UrlSearchDto());

        final var captor = ArgumentCaptor.forClass(Pageable.class);
        verify(urlRepository).findAll(captor.capture());
        final var first = captor.getValue().getSort().iterator().next();
        assertThat(first.getProperty()).isEqualTo(field);
        assertThat(first.getDirection()).isEqualTo(Sort.Direction.DESC);
    }

    @Test
    void adminListFlagsSuspiciousLinks() {
        final var pageable = PageRequest.of(0, 20);
        final var url = Url.builder().id(287L).shortUrl("njuskaio_verify").longUrl("https://njuskaio.cam/a/MAUB3").build();
        when(urlRepository.findAll(newestFirst(pageable))).thenReturn(new PageImpl<>(List.of(url)));
        when(suspiciousUrlService.findReasons("https://njuskaio.cam/a/MAUB3")).thenReturn(List.of("imitates njuskalo"));

        final var result = urlService.getAllUrls(pageable, new UrlSearchDto());

        assertThat(result.getContent().getFirst().suspiciousReasons()).containsExactly("imitates njuskalo");
    }

    @Test
    void theAdminListHidesReasonsThatOnlySupport() {
        final var pageable = PageRequest.of(0, 20);
        final var shortened = Url.builder().id(287L).shortUrl("deal").longUrl("https://bit.ly/3abc").build();
        final var imitation = Url.builder().id(288L).shortUrl("pay").longUrl("https://bit.ly/paypal-login").build();
        when(urlRepository.findAll(newestFirst(pageable))).thenReturn(new PageImpl<>(List.of(shortened, imitation)));
        when(suspiciousUrlService.findReasons("https://bit.ly/3abc")).thenReturn(List.of(SuspiciousUrlService.SHORTENER_REASON));
        when(suspiciousUrlService.findReasons("https://bit.ly/paypal-login"))
                .thenReturn(List.of("imitates paypal", SuspiciousUrlService.SHORTENER_REASON));

        final var rows = urlService.getAllUrls(pageable, new UrlSearchDto()).getContent();

        assertThat(rows).extracting(UrlResponse::suspiciousReasons)
                .containsExactly(List.of(), List.of("imitates paypal", SuspiciousUrlService.SHORTENER_REASON));
    }

    @Test
    void adminListShowsWhyALinkIsBlockedItsOpenReviewItsOwnersScammerSignalAndWhereItEnds() {
        final var pageable = PageRequest.of(0, 20);
        final var scammer = User.builder().id(27L).email("rhea@gmail.com").build();
        final var honest = User.builder().id(28L).email("ana@example.com").build();
        final var blocked = Url.builder().id(287L).shortUrl("v0DB3").longUrl("https://findfavoritedate.life/?u=f6yp608").owner(scammer)
                .blockReason(BlockReason.BLOCKLIST).finalUrl("https://findfavoritedate.life/landing").build();
        final var inReview = Url.builder().id(288L).shortUrl("menu").longUrl("https://gableci.hrva.cc").owner(honest).active(true).build();
        final var anonymous = Url.builder().id(289L).shortUrl("anon").longUrl("https://example.org").active(true).build();
        when(urlRepository.findAll(newestFirst(pageable))).thenReturn(new PageImpl<>(List.of(blocked, inReview, anonymous)));
        when(reviewQueueService.openUrlIds(List.of(287L, 288L, 289L))).thenReturn(Set.of(288L));
        when(scammerSignalService.possibleScammerIds()).thenReturn(Set.of(27L));

        final var rows = urlService.getAllUrls(pageable, new UrlSearchDto()).getContent();

        assertThat(rows).extracting(UrlResponse::blockReason, UrlResponse::reviewOpen, UrlResponse::ownerPossibleScammer, UrlResponse::finalUrl)
                .containsExactly(
                        tuple(BlockReason.BLOCKLIST, false, true, "https://findfavoritedate.life/landing"),
                        tuple(null, true, false, null),
                        tuple(null, false, false, null));
        verify(reviewQueueService).openUrlIds(any());
        verify(scammerSignalService).possibleScammerIds();
    }

    @Test
    void adminListOfAnonymousLinksAsksNothingAboutScammers() {
        final var pageable = PageRequest.of(0, 20);
        final var anonymous = Url.builder().id(289L).shortUrl("anon").longUrl("https://example.org").active(true).build();
        when(urlRepository.findAll(newestFirst(pageable))).thenReturn(new PageImpl<>(List.of(anonymous)));

        final var rows = urlService.getAllUrls(pageable, new UrlSearchDto()).getContent();

        assertThat(rows).singleElement().extracting(UrlResponse::ownerPossibleScammer).isEqualTo(false);
        verifyNoInteractions(scammerSignalService);
    }

    @Test
    void publicLookupHidesTheOwnerAndTags() {
        final var owner = User.builder().email("owner@example.com").build();
        final var url = Url.builder().id(3L).shortUrl("menu").longUrl("https://gableci.hrva.cc").owner(owner).tags(java.util.Set.of("client-x")).active(true).build();
        when(urlRepository.findActive(null, "menu")).thenReturn(Optional.of(url));

        final var result = urlService.revealUrlAndRecordClick(null, "menu", CLICK);

        assertThat(result.longUrl()).isEqualTo("https://gableci.hrva.cc");
        assertThat(result.ownerEmail()).isNull();
        assertThat(result.tags()).isEmpty();
    }

    @Test
    void revealRecordsTheClickWithTheRequestDetails() {
        final var url = Url.builder().id(3L).shortUrl("menu").longUrl("https://gableci.hrva.cc").active(true).build();
        when(urlRepository.findActive(null, "menu")).thenReturn(Optional.of(url));

        urlService.revealUrlAndRecordClick(null, "menu", CLICK);

        verify(clickAnalyticsService).recordClick(3L, CLICK);
        verify(clickAnalyticsService, never()).isBot(any());
    }

    @Test
    void revealAnswersABotOnAVisitLimitedLinkAsMissing() {
        final var url = Url.builder().id(3L).shortUrl("menu").longUrl("https://gableci.hrva.cc").visits(0L).visitLimit(1L).active(true).build();
        when(urlRepository.findActive(null, "menu")).thenReturn(Optional.of(url));
        when(clickAnalyticsService.isBot(CLICK)).thenReturn(true);

        assertThatThrownBy(() -> urlService.revealUrlAndRecordClick(null, "menu", CLICK))
                .isInstanceOf(UrlNotFoundException.class)
                .hasMessage("URL doesn't exist");

        verify(clickAnalyticsService).recordClick(3L, CLICK);
    }

    @Test
    void revealingALimitedLinkUsesAnOpen() {
        final var url = Url.builder().id(3L).shortUrl("menu").longUrl("https://gableci.hrva.cc").visits(0L).visitLimit(2L).active(true).build();
        when(urlRepository.findActive(null, "menu")).thenReturn(Optional.of(url));
        when(urlRepository.consumeOpen(3L)).thenReturn(1);
        when(urlRepository.existsByIdAndActiveTrue(3L)).thenReturn(true);

        assertThat(urlService.revealUrlAndRecordClick(null, "menu", CLICK).longUrl()).isEqualTo("https://gableci.hrva.cc");

        verify(urlRepository).consumeOpen(3L);
        verify(clickAnalyticsService).recordClick(3L, CLICK);
    }

    @Test
    void revealingALinkWithNoOpenLeftIsNotFoundAndRecordsNoClick() {
        final var url = Url.builder().id(3L).shortUrl("menu").longUrl("https://gableci.hrva.cc").visits(0L).visitLimit(2L).active(true).build();
        when(urlRepository.findActive(null, "menu")).thenReturn(Optional.of(url));
        when(urlRepository.consumeOpen(3L)).thenReturn(0);

        assertThatThrownBy(() -> urlService.revealUrlAndRecordClick(null, "menu", CLICK))
                .isInstanceOf(UrlNotFoundException.class)
                .hasMessage("URL doesn't exist");

        verify(clickAnalyticsService, never()).recordClick(any(), any());
    }

    @Test
    void publicLookupOfALinkFoundOnABlocklistIsNotFoundAndRecordsNoClick() {
        final var url = Url.builder().id(3L).shortUrl("menu").longUrl("https://jofogas.cards/login").active(true).build();
        when(urlRepository.findActive(null, "menu")).thenReturn(Optional.of(url));
        when(clickCheckService.mayRedirect(3L, "https://jofogas.cards/login")).thenReturn(false);

        assertThatThrownBy(() -> urlService.revealUrlAndRecordClick(null, "menu", CLICK))
                .isInstanceOf(cc.hrva.urlshortener.exception.UrlNotFoundException.class)
                .hasMessage("URL doesn't exist");

        verifyNoInteractions(clickAnalyticsService);
    }

    @Test
    void peekingAtALinkFoundOnABlocklistIsNotFound() {
        final var url = Url.builder().id(3L).shortUrl("menu").longUrl("https://jofogas.cards/login").active(true).build();
        when(urlRepository.findActive(null, "menu")).thenReturn(Optional.of(url));
        when(clickCheckService.mayRedirect(3L, "https://jofogas.cards/login")).thenReturn(false);

        assertThatThrownBy(() -> urlService.peekUrlByShortUrl(null, "menu"))
                .isInstanceOf(cc.hrva.urlshortener.exception.UrlNotFoundException.class)
                .hasMessage("URL doesn't exist");

        verify(urlToPeekUrlConverter, never()).convert(any());
    }

    @Test
    void peekingAtALinkThatPassesTheClickCheckShowsIt() {
        final var url = Url.builder().id(3L).shortUrl("menu").longUrl("https://gableci.hrva.cc").active(true).build();
        final var peek = cc.hrva.urlshortener.model.PeekUrl.builder().shortUrl("menu").longUrl("https://gableci.hrva.cc").build();
        when(urlRepository.findActive(null, "menu")).thenReturn(Optional.of(url));
        when(urlToPeekUrlConverter.convert(url)).thenReturn(peek);

        assertThat(urlService.peekUrlByShortUrl(null, "menu")).isSameAs(peek);

        verify(clickCheckService).mayRedirect(3L, "https://gableci.hrva.cc");
    }

    @Test
    void lookingUpAPasswordProtectedLinkRevealsNothingSoSkipsTheClickCheck() {
        final var url = Url.builder().id(4L).shortUrl("board").longUrl("https://secret.example/board").passwordHash("$2a$10$hash").active(true).build();
        when(urlRepository.findActive(null, "board")).thenReturn(Optional.of(url));

        urlService.revealUrlAndRecordClick(null, "board", CLICK);
        urlService.peekUrlByShortUrl(null, "board");

        verify(clickCheckService, never()).mayRedirect(org.mockito.ArgumentMatchers.anyLong(), any());
    }

    @Test
    void passwordProtectedRevealRecordsNoClick() {
        final var url = Url.builder().id(4L).shortUrl("board").longUrl("https://secret.example/board").passwordHash("$2a$10$hash").visitLimit(1L).active(true).build();
        when(urlRepository.findActive(null, "board")).thenReturn(Optional.of(url));

        final var result = urlService.revealUrlAndRecordClick(null, "board", CLICK);

        assertThat(result.longUrl()).isNull();
        assertThat(result.passwordProtected()).isTrue();
        verify(clickAnalyticsService, never()).recordClick(any(), any());
        verify(clickAnalyticsService, never()).isBot(any());
    }

    @Test
    void adminListSortsAnonymousLinksLastWhenOrderingByOwner() {
        final var pageable = PageRequest.of(0, 20, Sort.by(Sort.Order.desc("owner.email"), Sort.Order.asc("visits")));
        final var sent = org.mockito.ArgumentCaptor.forClass(org.springframework.data.domain.Pageable.class);
        when(urlRepository.findAll(sent.capture())).thenReturn(new PageImpl<>(List.of()));

        urlService.getAllUrls(pageable, new UrlSearchDto());

        assertThat(sent.getValue().getSort().getOrderFor("owner.email").getNullHandling()).isEqualTo(Sort.NullHandling.NULLS_LAST);
        assertThat(sent.getValue().getSort().getOrderFor("owner.email").getDirection()).isEqualTo(Sort.Direction.DESC);
        assertThat(sent.getValue().getSort().getOrderFor("visits").getNullHandling()).isEqualTo(Sort.NullHandling.NATIVE);
    }

    @Test
    void redirectFallsBackToTheDatabaseWhenTheCacheIsDown() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        when(cache.get("abc")).thenThrow(new IllegalStateException("Redis is down"));
        org.mockito.Mockito.doThrow(new IllegalStateException("Redis is down")).when(cache).put(any(), any());
        final var url = Url.builder().id(5L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));

        final var redirect = urlServiceWithMeters().redirectResultUrl("abc", CLICK);

        assertThat(locationOf(redirect)).isEqualTo("https://example.com/a");
    }

    @Test
    void redirectRecordsTheClickWithTheRequestDetails() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo("https://example.com/a");

        verify(clickAnalyticsService).recordClick(7L, CLICK);
    }

    @Test
    void redirectFromTheCacheRecordsTheClickByIdWithoutReadingTheLink() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var cached = new UrlResponse(5L, "https://example.com/a", "abc", null, null, 0L, null, true, "ACTIVE", java.util.Set.of(), false, null);
        when(cache.get("abc")).thenReturn(() -> cached);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo("https://example.com/a");

        verify(clickAnalyticsService).recordClick(5L, CLICK);
        verifyNoInteractions(urlRepository);
    }

    @Test
    void aCachedLimitedLinkUsesAnOpenBeforeItRedirects() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var cached = new UrlResponse(5L, "https://example.com/a", "abc", null, null, 0L, 3L, true, "ACTIVE", java.util.Set.of(), false, null);
        when(cache.get("abc")).thenReturn(() -> cached);
        when(urlRepository.consumeOpen(5L)).thenReturn(1);
        when(urlRepository.existsByIdAndActiveTrue(5L)).thenReturn(true);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo("https://example.com/a");

        final var order = inOrder(urlRepository, clickAnalyticsService);
        order.verify(urlRepository).consumeOpen(5L);
        order.verify(clickAnalyticsService).recordClick(5L, CLICK);
        verify(cache, never()).evict(any());
    }

    @Test
    void theLastOpenStillRedirectsAndTakesTheLinkOutOfTheCache() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var cached = new UrlResponse(5L, "https://example.com/a", "abc", null, null, 0L, 3L, true, "ACTIVE", java.util.Set.of(), false, null);
        when(cache.get("abc")).thenReturn(() -> cached);
        when(urlRepository.consumeOpen(5L)).thenReturn(1);
        when(urlRepository.existsByIdAndActiveTrue(5L)).thenReturn(false);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo("https://example.com/a");

        verify(cache).evict("abc");
        verify(clickAnalyticsService).recordClick(5L, CLICK);
    }

    @Test
    void aCachedLinkWithNoOpenLeftIsGoneAndLeavesTheCache() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var cached = new UrlResponse(5L, "https://example.com/a", "abc", null, null, 0L, 3L, true, "ACTIVE", java.util.Set.of(), false, null);
        when(cache.get("abc")).thenReturn(() -> cached);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(urlRepository.consumeOpen(5L)).thenReturn(0);

        final var redirect = urlServiceWithMeters().redirectResultUrl("abc", CLICK);

        assertUnavailable(redirect, "abc", null, "limit");
        verify(cache).evict("abc");
        verify(clickAnalyticsService, never()).recordClick(any(), any());
    }

    @Test
    void aHeadRequestOnALimitedLinkUsesNoOpen() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var cached = new UrlResponse(5L, "https://example.com/a", "abc", null, null, 0L, 3L, true, "ACTIVE", java.util.Set.of(), false, null);
        when(cache.get("abc")).thenReturn(() -> cached);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK.asHead()))).isEqualTo("https://example.com/a");

        verify(urlRepository, never()).consumeOpen(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void theRedirectsDatabaseWorkGivesUpAfterThreeSeconds() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).visitLimit(2L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));
        when(urlRepository.consumeOpen(7L)).thenReturn(1);

        urlServiceWithMeters().redirectResultUrl("abc", CLICK);

        verify(withoutTransactions).getTransaction(org.mockito.ArgumentMatchers.argThat(definition -> definition != null
                && definition.isReadOnly() && definition.getTimeout() == 3));
        verify(withoutTransactions).getTransaction(org.mockito.ArgumentMatchers.argThat(definition -> definition != null
                && !definition.isReadOnly() && definition.getTimeout() == 3));
    }

    @Test
    void anUnreachableDatabaseOnTheRedirectAnswersTheLinksDownPage() {
        when(urlRepository.findServed(null, "abc")).thenThrow(new org.springframework.dao.QueryTimeoutException("hung"));

        assertThat(urlServiceWithMeters().redirectResultUrl("abc", CLICK)).isInstanceOfSatisfying(cc.hrva.urlshortener.controller.LinksDownView.class, page -> {
            assertThat(page.shortLink()).endsWith("/abc");
            assertThat(page.detail()).isEqualTo("hrva.cc can't reach its database right now. Try again in a minute.");
            assertThat(page.retryAfter()).isEqualTo(Duration.ofMinutes(1));
        });
    }

    @Test
    void aRedisFailureOnTheRedirectNeverShowsTheDatabaseText() {
        for (final var failure : java.util.List.<RuntimeException>of(
                new org.springframework.data.redis.RedisConnectionFailureException("Unable to connect", new io.lettuce.core.RedisConnectionException("refused")),
                new org.springframework.dao.QueryTimeoutException("Redis command timed out", new io.lettuce.core.RedisCommandTimeoutException("timed out")))) {
            org.mockito.Mockito.doThrow(failure).when(urlRepository).findServed(null, "abc");

            assertThat(urlServiceWithMeters().redirectResultUrl("abc", CLICK)).isInstanceOfSatisfying(cc.hrva.urlshortener.controller.LinksDownView.class, page -> {
                assertThat(page.detail()).isEqualTo("hrva.cc can't reach its cache right now. Try again in a minute.");
                assertThat(page.retryAfter()).isEqualTo(Duration.ofMinutes(1));
            });
        }
    }

    @Test
    void anyOtherFailureOnTheRedirectIsNotHidden() {
        when(urlRepository.findServed(null, "abc")).thenThrow(new IllegalStateException("bug"));

        assertThatThrownBy(() -> urlServiceWithMeters().redirectResultUrl("abc", CLICK)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aLimitedLinkFromTheDatabaseUsesAnOpenAfterItsReadAndBeforeItRedirects() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).visitLimit(2L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));
        when(urlRepository.consumeOpen(7L)).thenReturn(1);
        when(urlRepository.existsByIdAndActiveTrue(7L)).thenReturn(true);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo("https://example.com/a");

        final var order = inOrder(urlRepository, clickAnalyticsService);
        order.verify(urlRepository).findServed(null, "abc");
        order.verify(urlRepository).consumeOpen(7L);
        order.verify(clickAnalyticsService).recordClick(7L, CLICK);
    }

    @Test
    void aLinkWhoseOpensAreUsedUpIsGoneWithoutTryingAnother() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/a").visits(1L).opens(2L).visitLimit(2L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);

        assertUnavailable(urlServiceWithMeters().redirectResultUrl("abc", CLICK), "abc", null, "limit");

        verify(urlRepository, never()).consumeOpen(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void manyUniqueVisitorsBelowTheOpensLeftKeepALinkWorking() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/a").visits(9L).opens(1L).visitLimit(2L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));
        when(urlRepository.consumeOpen(7L)).thenReturn(1);
        when(urlRepository.existsByIdAndActiveTrue(7L)).thenReturn(false);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo("https://example.com/a");
    }

    @Test
    void redirectSendsABotOnAVisitLimitedLinkToTheMissingPage() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).visitLimit(1L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(clickAnalyticsService.isBot(CLICK)).thenReturn(true);

        final var redirect = urlServiceWithMeters().redirectResultUrl("abc", CLICK);

        assertUnavailable(redirect, "abc", null, "missing");
        verify(clickAnalyticsService).recordClick(7L, CLICK);
        verifyNoInteractions(clickCheckService);
        verify(cache, never()).put(any(), any());
    }

    @Test
    void redirectFromTheCacheSendsABotOnAVisitLimitedLinkToTheMissingPage() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var cached = new UrlResponse(5L, "https://example.com/a", "abc", null, null, 0L, 1L, true, "ACTIVE", java.util.Set.of(), false, null);
        when(cache.get("abc")).thenReturn(() -> cached);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(clickAnalyticsService.isBot(CLICK)).thenReturn(true);

        final var redirect = urlServiceWithMeters().redirectResultUrl("abc", CLICK);

        assertUnavailable(redirect, "abc", null, "missing");
        verify(clickAnalyticsService).recordClick(5L, CLICK);
        verifyNoInteractions(clickCheckService, urlRepository);
    }

    @Test
    void redirectSendsABotOnALinkWithoutALimitToTheDestination() {
        final var bot = ClickRequest.of(CLIENT_IP, "Discordbot/2.0", null, "HR");
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", bot))).isEqualTo("https://example.com/a");

        verify(clickAnalyticsService, never()).isBot(any());
        verify(clickAnalyticsService).recordClick(7L, bot);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void clickPathsNeverLogTheClientIp(final CapturedOutput output) {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));
        when(urlRepository.findActive(null, "abc")).thenReturn(Optional.of(url));

        urlServiceWithMeters().redirectResultUrl("abc", CLICK);
        urlService.revealUrlAndRecordClick(null, "abc", CLICK);
        urlService.unlockUrl(null, "abc", null, CLICK);

        assertThat(output)
                .contains("Redirect shortUrl=abc")
                .contains("URL access shortUrl=abc")
                .doesNotContain(CLIENT_IP);
    }

    @Test
    void aCachedLinkFoundOnABlocklistAtClickTimeGoesToTheUnavailablePageWithoutRecordingTheClick() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var cached = new UrlResponse(5L, "https://jofogas.cards/login", "abc", null, null, 0L, null, true, "ACTIVE", java.util.Set.of(), false, null);
        when(cache.get("abc")).thenReturn(() -> cached);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(clickCheckService.mayRedirect(5L, "https://jofogas.cards/login")).thenReturn(false);

        final var redirect = urlServiceWithMeters().redirectResultUrl("abc", CLICK);

        assertUnavailable(redirect, "abc", null, "blocked");
        verify(clickAnalyticsService, never()).recordClick(any(), any());
    }

    @Test
    void aDatabaseLinkFoundOnABlocklistAtClickTimeGoesToTheUnavailablePageAndIsNeverCached() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var url = Url.builder().id(5L).shortUrl("abc").longUrl("https://jofogas.cards/login").visits(0L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(clickCheckService.mayRedirect(5L, "https://jofogas.cards/login")).thenReturn(false);

        final var redirect = urlServiceWithMeters().redirectResultUrl("abc", CLICK);

        assertUnavailable(redirect, "abc", null, "blocked");
        verify(cache, never()).put(any(), any());
        verify(clickAnalyticsService, never()).recordClick(any(), any());
    }

    @Test
    void aDatabaseLinkThatPassesTheClickCheckIsCachedAndRecorded() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var url = Url.builder().id(5L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));

        final var redirect = urlServiceWithMeters().redirectResultUrl("abc", CLICK);

        assertThat(locationOf(redirect)).isEqualTo("https://example.com/a");
        verify(clickCheckService).mayRedirect(5L, "https://example.com/a");
        verify(cache).put(eq("abc"), any(UrlResponse.class));
        verify(clickAnalyticsService).recordClick(5L, CLICK);
    }

    @Test
    void aPasswordProtectedLinkGoesToItsGateWithoutTheClickCheck() {
        final var url = Url.builder().id(5L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).active(true).passwordHash("hash").build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);

        final var redirect = urlServiceWithMeters().redirectResultUrl("abc", CLICK);

        assertThat(locationOf(redirect)).isEqualTo(FRONTEND + "/protected/abc");
        verify(clickCheckService, never()).mayRedirect(org.mockito.ArgumentMatchers.anyLong(), any());
    }

    @Test
    void unlockingALinkFoundOnABlocklistAtClickTimeSendsTheVisitorToTheUnavailablePage() {
        final var url = Url.builder().id(1L).shortUrl("a").longUrl("https://a.com").active(true).passwordHash("hash").build();
        when(urlRepository.findActive(null, "a")).thenReturn(Optional.of(url));
        when(passwordEncoder.matches("pw", "hash")).thenReturn(true);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(clickCheckService.mayRedirect(1L, "https://a.com")).thenReturn(false);

        final var result = urlService.unlockUrl(null, "a", "pw", CLICK);

        assertThat(result.longUrl()).isEqualTo(FRONTEND + "/unavailable?s=a&reason=blocked");
        verify(clickAnalyticsService, never()).recordClick(any(), any());
    }

    @Test
    void aWrongPasswordNeverReachesTheClickCheck() {
        final var url = Url.builder().id(1L).shortUrl("a").longUrl("https://a.com").active(true).passwordHash("hash").build();
        when(urlRepository.findActive(null, "a")).thenReturn(Optional.of(url));
        when(passwordEncoder.matches("nope", "hash")).thenReturn(false);

        assertThatThrownBy(() -> urlService.unlockUrl(null, "a", "nope", CLICK))
                .isInstanceOf(NoAuthorizationException.class);

        verify(clickCheckService, never()).mayRedirect(org.mockito.ArgumentMatchers.anyLong(), any());
    }

    @Test
    void aBlockedLinkGoesToTheUnavailablePageSayingItWasBlocked() {
        final var url = storedLink().active(false).blockReason(BlockReason.BLOCKLIST).build();

        assertUnavailable(viewOf(url), "abc", null, "blocked");
    }

    @Test
    void aLinkSafeBrowsingFlaggedBeforeBlockReasonsExistedSaysBlocked() {
        final var url = storedLink().active(false).threatType(cc.hrva.urlshortener.model.enums.ThreatType.MALWARE).build();

        assertUnavailable(viewOf(url), "abc", null, "blocked");
    }

    @Test
    void anExpiredLinkSaysExpired() {
        final var url = storedLink().active(false).expirationDate(LocalDateTime.now().minusDays(1)).build();

        assertUnavailable(viewOf(url), "abc", null, "expired");
    }

    @Test
    void anExpiredLinkTheSchedulerHasNotSwitchedOffYetSaysExpiredAndIsNotCached() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var url = storedLink().active(true).expirationDate(LocalDateTime.now().minusSeconds(10)).build();

        assertUnavailable(viewOf(url), "abc", null, "expired");
        verify(cache, never()).put(any(), any());
        verify(clickCheckService, never()).mayRedirect(org.mockito.ArgumentMatchers.anyLong(), any());
    }

    @Test
    void aLinkThatReachedItsVisitLimitSaysLimit() {
        final var url = storedLink().active(false).visits(1L).opens(3L).visitLimit(3L).build();

        assertUnavailable(viewOf(url), "abc", null, "limit");
    }

    @Test
    void aLinkItsOwnerSwitchedOffSaysInactive() {
        final var url = storedLink().active(false).build();

        assertUnavailable(viewOf(url), "abc", null, "inactive");
    }

    @Test
    void anUnknownShortLinkSaysMissing() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);

        final var redirect = urlServiceWithMeters().redirectResultUrl("nope", CLICK);

        assertUnavailable(redirect, "nope", null, "missing");
    }

    @Test
    void anUnknownShortLinkCostsOneQuery() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);

        urlServiceWithMeters().redirectResultUrl("nope", CLICK);

        verify(urlRepository).findServed(null, "nope");
        org.mockito.Mockito.verifyNoMoreInteractions(urlRepository);
    }

    @Test
    void anActiveLinkCostsOneQueryEvenWithAnOlderInactiveDuplicate() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var url = Url.builder().id(5L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo("https://example.com/a");

        verify(urlRepository).findServed(null, "abc");
        org.mockito.Mockito.verifyNoMoreInteractions(urlRepository);
    }

    @Test
    void aRedirectServedFromTheCacheCountsAHit() {
        final var cache = new org.springframework.cache.concurrent.ConcurrentMapCache("urls");
        when(cacheManager.getCache("urls")).thenReturn(cache);
        cache.put("abc", new UrlResponse(5L, "https://example.com/a", "abc", null, null, 0L, null, true, "ACTIVE", java.util.Set.of(), false, null));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo("https://example.com/a");

        assertThat(urlCache.redirectStats()).isEqualTo(new CacheStats(1, 0, 100.0));
    }

    @Test
    void aRedirectOfAnExistingLinkReadFromTheDatabaseCountsAMiss() {
        final var cache = new org.springframework.cache.concurrent.ConcurrentMapCache("urls");
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var url = Url.builder().id(5L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo("https://example.com/a");

        assertThat(urlCache.redirectStats()).isEqualTo(new CacheStats(0, 1, 0.0));
    }

    @Test
    void aPasswordLinkReadFromTheDatabaseCountsAMiss() {
        final var cache = new org.springframework.cache.concurrent.ConcurrentMapCache("urls");
        when(cacheManager.getCache("urls")).thenReturn(cache);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        final var url = Url.builder().id(5L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).active(true).passwordHash("hash").build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));

        urlServiceWithMeters().redirectResultUrl("abc", CLICK);

        assertThat(urlCache.redirectStats()).isEqualTo(new CacheStats(0, 1, 0.0));
    }

    @Test
    void aMissingCodeCountsNeither() {
        final var cache = new org.springframework.cache.concurrent.ConcurrentMapCache("urls");
        when(cacheManager.getCache("urls")).thenReturn(cache);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);

        assertUnavailable(urlServiceWithMeters().redirectResultUrl("nope", CLICK), "nope", null, "missing");

        assertThat(urlCache.redirectStats()).isEqualTo(new CacheStats(0, 0, null));
    }

    @Test
    void anUnavailableLinkReadFromTheDatabaseCountsNeither() {
        final var cache = new org.springframework.cache.concurrent.ConcurrentMapCache("urls");
        when(cacheManager.getCache("urls")).thenReturn(cache);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        final var url = Url.builder().id(5L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).active(false).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));

        assertUnavailable(urlServiceWithMeters().redirectResultUrl("abc", CLICK), "abc", null, "inactive");

        assertThat(urlCache.redirectStats()).isEqualTo(new CacheStats(0, 0, null));
    }

    @Test
    void aStaleCachedLinkReadAgainFromTheDatabaseCountsOnlyAMiss() {
        final var cache = new org.springframework.cache.concurrent.ConcurrentMapCache("urls");
        when(cacheManager.getCache("urls")).thenReturn(cache);
        cache.put("abc", new UrlResponse(5L, "https://example.com/a", "abc", null, null, 0L, null, false, "INACTIVE", java.util.Set.of(), false, null));
        final var url = Url.builder().id(5L).shortUrl("abc").longUrl("https://example.com/a").visits(0L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo("https://example.com/a");

        assertThat(urlCache.redirectStats()).isEqualTo(new CacheStats(0, 1, 0.0));
    }

    @Test
    void aNewLinkPutInTheCacheCountsNeither() {
        final var cache = new org.springframework.cache.concurrent.ConcurrentMapCache("urls");
        when(cacheManager.getCache("urls")).thenReturn(cache);
        anonymousCreateOf(RANDOM_LINK, LinkVerdict.clean());
        when(domainAgeService.age("xdvqnxj.com")).thenReturn(DomainAge.unknown());

        urlService.saveUrlRouting(CreateUrlDto.builder().longUrl(RANDOM_LINK).build(), CLIENT_IP, CreatedVia.WEB);

        assertThat(urlCache.redirectStats()).isEqualTo(new CacheStats(0, 0, null));
    }

    @Test
    void aLongAbusivePathIsCutTo32CharactersOnTheUnavailablePage() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);

        final var redirect = urlServiceWithMeters().redirectResultUrl("a".repeat(31) + "é" + "b".repeat(8000), CLICK);

        assertUnavailable(redirect, "a".repeat(31) + "é", null, "missing");
    }

    @Test
    void theShortLinkIsUrlEncodedOnTheUnavailablePage() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);

        final var redirect = urlServiceWithMeters().redirectResultUrl("a b&c=d+é", CLICK);

        assertUnavailable(redirect, "a b&c=d+é", null, "missing");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("storedDestinations")
    void aDestinationFromTheDatabaseGoesOutAsAnAsciiLocation(final String stored, final String location) throws Exception {
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(storedLink().longUrl(stored).active(true).build()));

        final var redirect = urlServiceWithMeters().redirectResultUrl("abc", CLICK);

        assertThat(locationOf(redirect)).isEqualTo(location);
        verify(clickCheckService).mayRedirect(5L, stored);
        verify(clickAnalyticsService).recordClick(5L, CLICK);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("storedDestinations")
    void aCachedDestinationGoesOutAsAnAsciiLocation(final String stored, final String location) throws Exception {
        cached(stored);

        final var redirect = urlServiceWithMeters().redirectResultUrl("abc", CLICK);

        assertThat(locationOf(redirect)).isEqualTo(location);
        verify(clickCheckService).mayRedirect(5L, stored);
        verifyNoInteractions(urlRepository);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aDestinationFromTheDatabaseWhoseHostCannotBeConvertedIsSentAsStored(final CapturedOutput output) {
        final var stored = "https://" + "č".repeat(64) + ".hr/torta";
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(storedLink().longUrl(stored).active(true).build()));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo(stored);
        assertThat(output).contains("urlId=5");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aCachedDestinationWhoseHostCannotBeConvertedIsSentAsStored(final CapturedOutput output) {
        final var stored = "https://" + "č".repeat(64) + ".hr/torta";
        cached(stored);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo(stored);
        assertThat(output).contains("urlId=5");
    }

    @Test
    void aDestinationFromTheDatabaseSentAsStoredNeverHasItsBracesExpanded() throws Exception {
        final var stored = "https://" + "č".repeat(64) + ".hr/{x}";
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(storedLink().longUrl(stored).active(true).build()));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo(stored);
    }

    @Test
    void aCachedDestinationSentAsStoredNeverHasItsBracesExpanded() throws Exception {
        final var stored = "https://" + "č".repeat(64) + ".hr/{x}";
        cached(stored);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo(stored);
    }

    private static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> storedDestinations() {
        return java.util.stream.Stream.of(
                org.junit.jupiter.params.provider.Arguments.of("https://čokolada.hr/torta", "https://xn--okolada-i6a.hr/torta"),
                org.junit.jupiter.params.provider.Arguments.of("https://example.com/čokolada/torta?okus=višnja#recept",
                        "https://example.com/%C4%8Dokolada/torta?okus=vi%C5%A1nja#recept"),
                org.junit.jupiter.params.provider.Arguments.of("https://example.com/%C4%8Dokolada?okus=vi%C5%A1nja",
                        "https://example.com/%C4%8Dokolada?okus=vi%C5%A1nja"),
                org.junit.jupiter.params.provider.Arguments.of("https://example.com/menu?day=1&meal=lunch#today",
                        "https://example.com/menu?day=1&meal=lunch#today"),
                org.junit.jupiter.params.provider.Arguments.of("https://example.com/{x}/menu?day={y}", "https://example.com/%7Bx%7D/menu?day=%7By%7D"));
    }

    private void cached(final String longUrl) {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var cached = new UrlResponse(5L, longUrl, "abc", null, null, 0L, null, true, "ACTIVE", java.util.Set.of(), false, null);
        when(cache.get("abc")).thenReturn(() -> cached);
    }

    private static String locationOf(final org.springframework.web.servlet.View view) {
        assertThat(view).isInstanceOf(RedirectView.class);
        final var response = new org.springframework.mock.web.MockHttpServletResponse();
        try {
            view.render(Map.of(), new org.springframework.mock.web.MockHttpServletRequest(), response);
        } catch (final Exception exception) {
            throw new IllegalStateException(exception);
        }
        return response.getHeader(org.springframework.http.HttpHeaders.LOCATION);
    }

    @Test
    void cachedAndUncachedClicksBothShowTheWarningPage() {
        final var urls = new ConcurrentMapCacheManager("urls");
        final var service = urlServiceCachingIn(urls);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(storedLink().longUrl(RANDOM_LINK).active(true).warningPage(true).build()));

        final var fromTheDatabase = service.redirectResultUrl("abc", CLICK);

        assertThat(fromTheDatabase).isInstanceOfSatisfying(LinkWarningView.class, page -> {
            assertThat(page.destination()).isEqualTo(RANDOM_LINK);
            assertThat(page.location()).isEqualTo(RANDOM_LINK);
            assertThat(page.alias()).isEqualTo("abc");
            assertThat(page.frontendUrl()).isEqualTo(FRONTEND);
        });
        verify(clickAnalyticsService, times(1)).recordClick(5L, CLICK);
        assertThat(((UrlResponse) urls.getCache("urls").get("abc").get()).warningPage()).isTrue();

        final var fromTheCache = service.redirectResultUrl("abc", CLICK);

        assertThat(fromTheCache).isEqualTo(fromTheDatabase);
        verify(urlRepository, times(1)).findServed(null, "abc");
        verify(clickAnalyticsService, times(2)).recordClick(5L, CLICK);
        verify(clickCheckService, times(2)).mayRedirect(5L, RANDOM_LINK);
    }

    @Test
    void theWarningPageLinksToTheLocationTheRedirectWouldUse() {
        final var stored = "https://čokolada.hr/torta?okus=višnja";
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(storedLink().longUrl(stored).active(true).warningPage(true).build()));

        assertThat(urlServiceWithMeters().redirectResultUrl("abc", CLICK)).isInstanceOfSatisfying(LinkWarningView.class, page -> {
            assertThat(page.destination()).isEqualTo(stored);
            assertThat(page.location()).isEqualTo("https://xn--okolada-i6a.hr/torta?okus=vi%C5%A1nja");
        });
    }

    @Test
    void theWarningPageOfALinkWithoutAnAccountContinuesWithoutTheVisitorsQuery() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(storedLink().longUrl(RANDOM_LINK).active(true).warningPage(true).build()));

        assertThat(urlServiceWithMeters().redirectResultUrl("abc", CLICK.withQuery("ref=mail&next=https://evil.example&qr"))).isInstanceOfSatisfying(LinkWarningView.class, page -> {
            assertThat(page.destination()).isEqualTo(RANDOM_LINK);
            assertThat(page.location()).isEqualTo(RANDOM_LINK);
        });
        verify(clickCheckService, never()).anyBlocked(any());
    }

    @Test
    void aRedirectForwardsTheQueryAndTheDestinationKeepsItsOwnParametersAndFragment() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/a?id=7#top").visits(0L).active(true).owner(OWNER).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK.withQuery("utm_source=news&id=9&qr"))))
                .isEqualTo("https://example.com/a?id=7&utm_source=news#top");
    }

    @Test
    void aLinkWithoutAnAccountRedirectsToItsCheckedDestinationWithoutTheVisitorsQuery() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/a?id=7").visits(0L).active(true).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));
        final var service = urlServiceWithMeters();

        assertThat(locationOf(service.redirectResultUrl("abc", CLICK.withQuery("utm_source=news&url=https://evil.example"))))
                .isEqualTo("https://example.com/a?id=7");
        assertThat(locationOf(service.redirectResultUrl("abc", CLICK.asHead().withQuery("utm_source=news"))))
                .isEqualTo("https://example.com/a?id=7");
        verify(clickCheckService, never()).anyBlocked(any());
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aForwardedValueThatIsABlockedLinkDropsTheWholeForwardedQueryAndIsLoggedOncePerLink(final CapturedOutput output) {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/a?id=7#top").visits(0L).active(true).owner(OWNER).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));
        when(clickCheckService.anyBlocked(List.of("https://evil.example/login"))).thenReturn(true);
        final var service = urlServiceWithMeters();

        for (final var query : List.of("utm_source=news&next=https%3A%2F%2Fevil.example%2Flogin&qr", "redirect=https%253A%252F%252Fevil.example%252Flogin")) {
            assertThat(locationOf(service.redirectResultUrl("abc", CLICK.withQuery(query)))).isEqualTo("https://example.com/a?id=7#top");
        }
        assertThat(locationOf(service.redirectResultUrl("abc", CLICK.asHead().withQuery("q=HTTPS://evil.example/login"))))
                .isEqualTo("https://example.com/a?id=7#top");

        assertThat(output.getAll().lines().filter(line -> line.contains("Forwarded query dropped, it carries a blocked link urlId=7")).count()).isOne();
        assertThat(output.getAll()).doesNotContain("evil.example");
    }

    @Test
    void aForwardedLinkThatPassesTheChecksIsForwardedAndTheDestinationsOwnParameterStillWins() {
        final var url = Url.builder().id(7L).shortUrl("abc").longUrl("https://example.com/a?next=/home").visits(0L).active(true).owner(OWNER).build();
        when(urlRepository.findServed(null, "abc")).thenReturn(Optional.of(url));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK.withQuery("next=https://evil.example&url=https://shop.example/cart&qr"))))
                .isEqualTo("https://example.com/a?next=/home&url=https://shop.example/cart");
        verify(clickCheckService).anyBlocked(List.of("https://shop.example/cart"));
    }

    @Test
    void aCachedRedirectForwardsTheQueryToo() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var cached = new UrlResponse(5L, "https://example.com/a", "abc", null, null, 0L, null, true, "ACTIVE", java.util.Set.of(), false, OWNER.getEmail());
        when(cache.get("abc")).thenReturn(() -> cached);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK.withQuery("x=1&city=%C4%90akovo"))))
                .isEqualTo("https://example.com/a?x=1&city=%C4%90akovo");
    }

    @Test
    void aCachedLinkWithoutAnAccountForwardsNothing() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var cached = new UrlResponse(5L, "https://example.com/a", "abc", null, null, 0L, null, true, "ACTIVE", java.util.Set.of(), false, null);
        when(cache.get("abc")).thenReturn(() -> cached);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK.withQuery("x=1")))).isEqualTo("https://example.com/a");
    }

    @Test
    void aRedirectOnACustomDomainForwardsTheQuery() {
        final var url = Url.builder().id(7L).shortUrl("menu").longUrl("https://cafe.example/menu").visits(0L).active(true).owner(OWNER).build();
        when(urlRepository.findServed(7L, "menu")).thenReturn(Optional.of(url));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl(GO, "menu", CLICK.withQuery("table=4"))))
                .isEqualTo("https://cafe.example/menu?table=4");
    }

    @Test
    void aWarningPageForAHostThatCannotBeWrittenInAsciiLinksToTheStoredDestination() {
        final var stored = "https://" + "č".repeat(64) + ".hr/torta";
        cachedWithTheWarningPage(stored);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);

        assertThat(urlServiceWithMeters().redirectResultUrl("abc", CLICK))
                .isInstanceOfSatisfying(LinkWarningView.class, page -> assertThat(page.location()).isEqualTo(stored));
    }

    @Test
    void theSwitchOffSkipsTheWarningPage() {
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.WARNING_PAGE);
        cachedWithTheWarningPage(RANDOM_LINK);
        when(urlRepository.findServed(null, "stored"))
                .thenReturn(Optional.of(storedLink().shortUrl("stored").longUrl(RANDOM_LINK).active(true).warningPage(true).build()));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo(RANDOM_LINK);
        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("stored", CLICK))).isEqualTo(RANDOM_LINK);
        verify(clickAnalyticsService, times(2)).recordClick(5L, CLICK);
    }

    @Test
    void aReviewWarningShowsTheCheckingPageCachedAndUncached() {
        final var urls = new ConcurrentMapCacheManager("urls");
        final var service = urlServiceCachingIn(urls);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(urlRepository.findServed(null, "abc"))
                .thenReturn(Optional.of(storedLink().longUrl(RANDOM_LINK).active(true).warningPage(true).warningPageForReview(true).build()));

        final var fromTheDatabase = service.redirectResultUrl("abc", CLICK);
        final var fromTheCache = service.redirectResultUrl("abc", CLICK);

        assertThat(fromTheDatabase).isInstanceOfSatisfying(LinkWarningView.class, page -> assertThat(page.inReview()).isTrue());
        assertThat(fromTheCache).isEqualTo(fromTheDatabase);
        assertThat(((UrlResponse) urls.getCache("urls").get("abc").get()).warningPageForReview()).isTrue();
        verify(urlRepository, times(1)).findServed(null, "abc");
        verify(clickAnalyticsService, times(2)).recordClick(5L, CLICK);
    }

    @Test
    void aYoungDomainWarningIsNotTheCheckingPage() {
        cachedWithTheWarningPage(RANDOM_LINK);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);

        assertThat(urlServiceWithMeters().redirectResultUrl("abc", CLICK))
                .isInstanceOfSatisfying(LinkWarningView.class, page -> assertThat(page.inReview()).isFalse());
    }

    @Test
    void theReviewSwitchOffSkipsOnlyTheReviewWarning() {
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.REVIEW_WARNING_PAGE);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(urlRepository.findServed(null, "review"))
                .thenReturn(Optional.of(storedLink().shortUrl("review").longUrl(RANDOM_LINK).active(true).warningPage(true).warningPageForReview(true).build()));
        when(urlRepository.findServed(null, "young"))
                .thenReturn(Optional.of(storedLink().shortUrl("young").longUrl(RANDOM_LINK).active(true).warningPage(true).build()));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("review", CLICK))).isEqualTo(RANDOM_LINK);
        assertThat(urlServiceWithMeters().redirectResultUrl("young", CLICK)).isInstanceOf(LinkWarningView.class);
    }

    @Test
    void theWarningPageSwitchOffSkipsTheReviewWarningToo() {
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.WARNING_PAGE);
        when(urlRepository.findServed(null, "review"))
                .thenReturn(Optional.of(storedLink().shortUrl("review").longUrl(RANDOM_LINK).active(true).warningPage(true).warningPageForReview(true).build()));

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("review", CLICK))).isEqualTo(RANDOM_LINK);
    }

    @Test
    void aCachedEntryWithoutTheNewFieldStillRedirects() {
        final var json = JsonMapper.builder().build();
        when(objectMapper.convertValue(any(), eq(UrlResponse.class)))
                .thenAnswer(invocation -> json.convertValue(invocation.getArgument(0), UrlResponse.class));
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var plain = json.readValue("""
                {"id":5,"longUrl":"https://example.com/a","shortUrl":"abc","visits":0,"active":true,"status":"ACTIVE","tags":[],\
                "passwordProtected":false}""", LinkedHashMap.class);
        final var young = json.readValue("""
                {"id":5,"longUrl":"https://xdvqnxj.com/login","shortUrl":"young","visits":0,"active":true,"status":"ACTIVE","tags":[],\
                "passwordProtected":false,"warningPage":true}""", LinkedHashMap.class);
        when(cache.get("abc")).thenReturn(() -> plain);
        when(cache.get("young")).thenReturn(() -> young);
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo("https://example.com/a");
        assertThat(urlServiceWithMeters().redirectResultUrl("young", CLICK))
                .isInstanceOfSatisfying(LinkWarningView.class, page -> assertThat(page.inReview()).isFalse());
        verify(urlRepository, never()).findServed(any(), anyString());
    }

    @Test
    void aLinkCachedBeforeTheWarningPageExistedRedirects() {
        cached(RANDOM_LINK);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo(RANDOM_LINK);
    }

    @Test
    void aBotOnAVisitLimitedLinkIsStillRefusedFirst() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var cachedLink = UrlResponse.from(storedLink().longUrl(RANDOM_LINK).visitLimit(1L).active(true).warningPage(true).build());
        when(cache.get("abc")).thenReturn(() -> cachedLink);
        when(urlRepository.findServed(null, "stored"))
                .thenReturn(Optional.of(storedLink().shortUrl("stored").longUrl(RANDOM_LINK).visitLimit(1L).active(true).warningPage(true).build()));
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(clickAnalyticsService.isBot(CLICK)).thenReturn(true);

        assertUnavailable(urlServiceWithMeters().redirectResultUrl("abc", CLICK), "abc", null, "missing");
        assertUnavailable(urlServiceWithMeters().redirectResultUrl("stored", CLICK), "stored", null, "missing");
        verify(clickAnalyticsService, times(2)).recordClick(5L, CLICK);
        verifyNoInteractions(clickCheckService);
    }

    @Test
    void aBlocklistedClickIsStillRefusedFirst() {
        cachedWithTheWarningPage(RANDOM_LINK);
        when(urlRepository.findServed(null, "stored"))
                .thenReturn(Optional.of(storedLink().shortUrl("stored").longUrl(RANDOM_LINK).active(true).warningPage(true).build()));
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(clickCheckService.mayRedirect(5L, RANDOM_LINK)).thenReturn(false);

        assertUnavailable(urlServiceWithMeters().redirectResultUrl("abc", CLICK), "abc", null, "blocked");
        assertUnavailable(urlServiceWithMeters().redirectResultUrl("stored", CLICK), "stored", null, "blocked");
        verify(clickAnalyticsService, never()).recordClick(any(), any());
    }

    @Test
    void aPasswordGateStillComesFirst() {
        when(urlRepository.findServed(null, "abc"))
                .thenReturn(Optional.of(storedLink().longUrl(RANDOM_LINK).active(true).passwordHash("hash").warningPage(true).build()));
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl("abc", CLICK))).isEqualTo(FRONTEND + "/protected/abc");
        verify(clickAnalyticsService, never()).recordClick(any(), any());
    }

    @Test
    void aLinkOnACustomDomainNeverShowsTheWarningPage() {
        final var flagged = onGoExampleCom();
        flagged.setWarningPage(true);
        when(urlRepository.findServed(7L, "menu")).thenReturn(Optional.of(flagged));

        assertThat(urlOf(urlServiceWithMeters().redirectResultUrl(GO, "menu", CLICK))).isEqualTo("https://b.example/menu");
    }

    private void cachedWithTheWarningPage(final String longUrl) {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var cachedLink = UrlResponse.from(storedLink().longUrl(longUrl).active(true).warningPage(true).build());
        when(cache.get("abc")).thenReturn(() -> cachedLink);
    }

    @Test
    void theRootGoesToTheFrontendHomeWithItsSlash() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl(null, null))).isEqualTo(FRONTEND + "/");
    }

    @Test
    void theRootKeepsASingleSlashWhenTheFrontendUrlHasOne() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND + "/");

        assertThat(locationOf(urlServiceWithMeters().redirectResultUrl(null, null))).isEqualTo(FRONTEND + "/");
    }

    @Test
    void noRedirectPassesTheVisitorsQueryOn() {
        final var cache = org.mockito.Mockito.mock(org.springframework.cache.Cache.class);
        when(cacheManager.getCache("urls")).thenReturn(cache);
        final var cached = new UrlResponse(5L, "https://example.com/a", "cached", null, null, 0L, null, true, "ACTIVE", Set.of(), false, null);
        final var gated = new UrlResponse(6L, "https://example.com/b", "gated", null, null, 0L, null, true, "ACTIVE", Set.of(), true, null);
        when(cache.get("cached")).thenReturn(() -> cached);
        when(cache.get("gated")).thenReturn(() -> gated);
        when(urlRepository.findServed(null, "stored"))
                .thenReturn(Optional.of(storedLink().shortUrl("stored").longUrl("https://example.com/c").active(true).build()));
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        final var service = urlServiceWithMeters();
        final var scan = CLICK.withQrScan();

        final var redirects = Stream.of("cached", "gated", "stored", null)
                .map(shortUrl -> service.redirectResultUrl(shortUrl, scan))
                .map(RedirectView.class::cast)
                .toList();

        assertThat(redirects)
                .extracting(RedirectView::getUrl, RedirectView::isPropagateQueryProperties)
                .containsExactly(
                        tuple("https://example.com/a", false),
                        tuple(FRONTEND + "/protected/gated", false),
                        tuple("https://example.com/c", false),
                        tuple(FRONTEND + "/", false));
    }

    @Test
    void aBotProbeInCapitalsIsRecognisedUnderATurkishServerLocale() {
        final var serverLocale = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"));

            assertThat(urlServiceWithMeters().redirectResultUrl("FAVICON.ICO", CLICK)).isInstanceOfSatisfying(LinkUnavailableView.class, page ->
                    assertThat(page.pageOnly()).isTrue());
        } finally {
            java.util.Locale.setDefault(serverLocale);
        }

        org.mockito.Mockito.verifyNoInteractions(urlRepository);
    }

    @Test
    void botProbesGetTheNotFoundPageWhateverTheyAccept() {
        for (final var probe : List.of("robots.txt", "wp-login.php", ".env", "favicon.ico")) {
            assertThat(urlServiceWithMeters().redirectResultUrl(probe, CLICK)).as(probe).isInstanceOfSatisfying(LinkUnavailableView.class, page -> {
                assertThat(page.pageOnly()).isTrue();
                assertThat(page.status()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND);
                assertThat(page.shortLink()).endsWith("/" + probe);
            });
        }

        org.mockito.Mockito.verifyNoInteractions(urlRepository);
    }

    @Test
    void sameAliasOnTwoHostsRedirectsToEach() {
        final var urls = new ConcurrentMapCacheManager("urls");
        final var service = urlServiceCachingIn(urls);
        when(urlRepository.findServed(null, "menu")).thenReturn(Optional.of(onHrva()));
        when(urlRepository.findServed(7L, "menu")).thenReturn(Optional.of(onGoExampleCom()));

        assertThat(locationOf(service.redirectResultUrl("menu", CLICK))).isEqualTo("https://a.example/menu");
        assertThat(urlOf(service.redirectResultUrl(GO, "menu", CLICK))).isEqualTo("https://b.example/menu");
        assertThat(locationOf(service.redirectResultUrl("menu", CLICK))).isEqualTo("https://a.example/menu");
        assertThat(urlOf(service.redirectResultUrl(GO, "menu", CLICK))).isEqualTo("https://b.example/menu");

        verify(urlRepository).findServed(null, "menu");
        verify(urlRepository).findServed(7L, "menu");
        assertThat(((UrlResponse) urls.getCache("urls").get("menu").get()).id()).isEqualTo(1L);
        assertThat(((UrlResponse) urls.getCache("urls").get("7/menu").get()).id()).isEqualTo(2L);
        verify(clickAnalyticsService, times(2)).recordClick(1L, CLICK);
        verify(clickAnalyticsService, times(2)).recordClick(2L, CLICK);
    }

    @Test
    void evictingOneLeavesTheOther() {
        final var urls = new ConcurrentMapCacheManager("urls");
        final var service = withTheCacheAnnotations(urlServiceCachingIn(urls), urls);
        final var cache = urls.getCache("urls");
        final var onDomain = onGoExampleCom();
        cache.put("menu", UrlResponse.from(onHrva()));
        cache.put("7/menu", UrlResponse.from(onDomain));
        when(urlRepository.findById(2L)).thenReturn(Optional.of(onDomain));
        when(urlRepository.save(onDomain)).thenReturn(onDomain);

        service.revokeUrl(2L);

        assertThat(cache.get("7/menu")).isNull();
        assertThat(cache.get("menu")).isNotNull();
    }

    @Test
    void revokingTheHrvaLinkLeavesTheDomainLinkCached() {
        final var urls = new ConcurrentMapCacheManager("urls");
        final var service = withTheCacheAnnotations(urlServiceCachingIn(urls), urls);
        final var cache = urls.getCache("urls");
        final var onHrva = onHrva();
        cache.put("menu", UrlResponse.from(onHrva));
        cache.put("7/menu", UrlResponse.from(onGoExampleCom()));
        when(urlRepository.findById(1L)).thenReturn(Optional.of(onHrva));
        when(urlRepository.save(onHrva)).thenReturn(onHrva);

        service.revokeUrl(1L);

        assertThat(cache.get("menu")).isNull();
        assertThat(cache.get("7/menu")).isNotNull();
    }

    @Test
    void aNewDomainLinkIsCachedUnderItsDomainKey() {
        final var urls = new ConcurrentMapCacheManager("urls");
        final var link = onGoExampleCom();
        when(createUrlToUrlConverter.convert(any())).thenReturn(link);
        when(userService.getUserFromToken()).thenReturn(User.builder().id(5L).email("ana@example.com").build());
        when(customDomainRepository.findUsable("go.example.com", 5L)).thenReturn(Optional.of(link.getDomain()));
        when(urlRepository.save(link)).thenReturn(link);

        urlServiceCachingIn(urls).saveUrlRouting(CreateUrlDto.builder().longUrl("https://b.example/menu").shortUrl("menu").domain("go.example.com").build(),
                CLIENT_IP, CreatedVia.WEB);

        assertThat(urls.getCache("urls").get("7/menu")).isNotNull();
        assertThat(urls.getCache("urls").get("menu")).isNull();
    }

    @Test
    void aDisabledDomainBypassesTheCache() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        final var off = new DomainRoute(7L, "go.example.com", CustomDomainStatus.DISABLED, true);

        assertUnavailable(urlServiceWithMeters().redirectResultUrl(off, "menu", CLICK), "menu", "go.example.com", "domain");

        verify(cacheManager, never()).getCache(any());
        verifyNoInteractions(urlRepository, clickAnalyticsService, clickCheckService);
    }

    @Test
    void aDisabledDomainOfAnInactiveOwnerSaysTheDomainIsOff() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        final var off = new DomainRoute(7L, "go.example.com", CustomDomainStatus.DISABLED, false);

        assertUnavailable(urlServiceWithMeters().redirectResultUrl(off, "menu", CLICK), "menu", "go.example.com", "domain");
    }

    @Test
    void anInactiveOwnersDomainIsUnavailable() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        final var ofAnInactiveOwner = new DomainRoute(7L, "go.example.com", CustomDomainStatus.ACTIVE, false);

        assertUnavailable(urlServiceWithMeters().redirectResultUrl(ofAnInactiveOwner, "menu", CLICK), "menu", "go.example.com", "inactive");

        verify(cacheManager, never()).getCache(any());
        verifyNoInteractions(urlRepository, clickAnalyticsService);
    }

    @Test
    void aDomainLinkWhoseDomainWasTurnedOffSinceTheLastReloadIsUnavailable() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        final var link = onGoExampleCom();
        link.getDomain().setStatus(CustomDomainStatus.DISABLED);
        when(urlRepository.findServed(7L, "menu")).thenReturn(Optional.of(link));

        assertUnavailable(urlServiceWithMeters().redirectResultUrl(GO, "menu", CLICK), "menu", "go.example.com", "domain");

        verifyNoInteractions(clickAnalyticsService);
    }

    @Test
    void customUnavailableAndProtectedPagesCarryTheHost() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        final var service = urlServiceWithMeters();
        final var locked = onGoExampleCom();
        locked.setPasswordHash("hash");
        final var expired = onGoExampleCom();
        expired.setShortUrl("old");
        expired.setActive(false);
        expired.setExpirationDate(LocalDateTime.now().minusDays(1));
        when(urlRepository.findServed(7L, "menu")).thenReturn(Optional.of(locked));
        when(urlRepository.findServed(7L, "old")).thenReturn(Optional.of(expired));
        when(urlRepository.findServed(7L, "nope")).thenReturn(Optional.empty());

        assertUnavailable(service.redirectResultUrl(GO, "nope", CLICK), "nope", "go.example.com", "missing");
        assertUnavailable(service.redirectResultUrl(GO, "old", CLICK), "old", "go.example.com", "expired");
        assertThat(urlOf(service.redirectResultUrl(GO, "menu", CLICK))).isEqualTo(FRONTEND + "/protected/menu?domain=go.example.com");
    }

    @Test
    void aCachedProtectedDomainLinkGoesToTheProtectedPageWithItsHost() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        final var urls = new ConcurrentMapCacheManager("urls");
        final var locked = onGoExampleCom();
        locked.setPasswordHash("hash");
        urls.getCache("urls").put("7/menu", UrlResponse.from(locked));

        assertThat(urlOf(urlServiceCachingIn(urls).redirectResultUrl(GO, "menu", CLICK))).isEqualTo(FRONTEND + "/protected/menu?domain=go.example.com");

        verifyNoInteractions(urlRepository);
    }

    @Test
    void aDomainLinkTheClickCheckRefusesSaysBlockedWithItsHost() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(urlRepository.findServed(7L, "menu")).thenReturn(Optional.of(onGoExampleCom()));
        when(clickCheckService.mayRedirect(2L, "https://b.example/menu")).thenReturn(false);

        assertUnavailable(urlServiceWithMeters().redirectResultUrl(GO, "menu", CLICK), "menu", "go.example.com", "blocked");
    }

    @Test
    void botProbePathsStillShortCircuitOnACustomHost() {
        for (final var probe : List.of("favicon.ico", "ROBOTS.TXT", ".env", "wp-login.php")) {
            assertThatThrownBy(() -> urlServiceWithMeters().redirectResultUrl(GO, probe, CLICK)).as(probe)
                    .isInstanceOf(UrlNotFoundException.class);
        }

        verifyNoInteractions(urlRepository, clickAnalyticsService, cacheManager);
    }

    @Test
    void theLookupsReadTheDomainsOwnLink() {
        final var onDomain = onGoExampleCom();
        final var peek = PeekUrl.builder().shortUrl("menu").domain("go.example.com").build();
        when(customDomainRegistry.active("go.example.com")).thenReturn(Optional.of(GO));
        when(urlRepository.findActive(7L, "menu")).thenReturn(Optional.of(onDomain));
        when(urlRepository.findActive(null, "menu")).thenReturn(Optional.of(onHrva()));
        when(urlToPeekUrlConverter.convert(onDomain)).thenReturn(peek);

        assertThat(urlService.revealUrlAndRecordClick("go.example.com", "menu", CLICK).longUrl()).isEqualTo("https://b.example/menu");
        assertThat(urlService.revealUrlAndRecordClick(null, "menu", CLICK).longUrl()).isEqualTo("https://a.example/menu");
        assertThat(urlService.peekUrlByShortUrl("go.example.com", "menu")).isSameAs(peek);

        verify(clickAnalyticsService).recordClick(2L, CLICK);
        verify(clickAnalyticsService).recordClick(1L, CLICK);
    }

    @Test
    void theRevealOfADomainLinkKeepsItsDomain() {
        when(customDomainRegistry.active("go.example.com")).thenReturn(Optional.of(GO));
        when(urlRepository.findActive(7L, "menu")).thenReturn(Optional.of(onGoExampleCom()));

        assertThat(urlService.revealUrlAndRecordClick("go.example.com", "menu", CLICK).domain())
                .isEqualTo(new DomainRef(7L, "go.example.com"));
    }

    @Test
    void aBlankDomainMeansHrva() {
        when(urlRepository.findActive(null, "menu")).thenReturn(Optional.of(onHrva()));

        assertThat(urlService.revealUrlAndRecordClick("", "menu", CLICK).id()).isEqualTo(1L);
        assertThat(urlService.revealUrlAndRecordClick(" ", "menu", CLICK).id()).isEqualTo(1L);

        verifyNoInteractions(customDomainRegistry);
    }

    @Test
    void anUnknownOrTurnedOffDomainIsNotFound() {
        when(customDomainRegistry.active("off.example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> urlService.revealUrlAndRecordClick("off.example.com", "menu", CLICK))
                .isInstanceOf(UrlNotFoundException.class).hasMessage("URL doesn't exist");
        assertThatThrownBy(() -> urlService.peekUrlByShortUrl("off.example.com", "menu"))
                .isInstanceOf(UrlNotFoundException.class).hasMessage("URL doesn't exist");
        assertThatThrownBy(() -> urlService.unlockUrl("off.example.com", "menu", "pw", CLICK))
                .isInstanceOf(UrlNotFoundException.class).hasMessage("URL doesn't exist");

        verifyNoInteractions(urlRepository, clickAnalyticsService, rateLimiter);
    }

    @Test
    void unlockOnADomainLinkUsesItsLinkAndItsOwnRateLimitKeys() {
        final var locked = onGoExampleCom();
        locked.setPasswordHash("hash");
        when(customDomainRegistry.active("go.example.com")).thenReturn(Optional.of(GO));
        when(urlRepository.findActive(7L, "menu")).thenReturn(Optional.of(locked));
        when(passwordEncoder.matches("pw", "hash")).thenReturn(true);

        assertThat(urlService.unlockUrl("go.example.com", "menu", "pw", CLICK).longUrl()).isEqualTo("https://b.example/menu");

        verify(rateLimiter).tryAcquire(RateLimiter.clientKey("unlock:7/menu", CLIENT_IP), 10, Duration.ofMinutes(15));
        verify(rateLimiter).tryAcquire("unlock:7/menu", 50, Duration.ofMinutes(15));
        verify(rateLimiter, never()).tryAcquire(eq("unlock:menu"), anyInt(), any());
        verify(clickAnalyticsService).recordClick(2L, CLICK.withUnknownReferrer());
        verify(urlRepository, never()).findActive(isNull(), any());
    }

    @Test
    void aDomainLinkTheClickCheckRefusesAtUnlockSaysBlockedWithItsHost() {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(customDomainRegistry.active("go.example.com")).thenReturn(Optional.of(GO));
        when(urlRepository.findActive(7L, "menu")).thenReturn(Optional.of(onGoExampleCom()));
        when(clickCheckService.mayRedirect(2L, "https://b.example/menu")).thenReturn(false);

        assertThat(urlService.unlockUrl("go.example.com", "menu", null, CLICK).longUrl())
                .isEqualTo(FRONTEND + "/unavailable?s=menu&reason=blocked&d=go.example.com");
    }

    private static Url onHrva() {
        return Url.builder().id(1L).shortUrl("menu").longUrl("https://a.example/menu").visits(0L).active(true).build();
    }

    private static Url onGoExampleCom() {
        final var domain = CustomDomain.builder().id(7L).hostname("go.example.com").status(CustomDomainStatus.ACTIVE).build();
        return Url.builder().id(2L).shortUrl("menu").longUrl("https://b.example/menu").visits(0L).active(true).domain(domain).build();
    }

    private UrlService urlServiceCachingIn(final CacheManager urls) {
        return new DefaultUrlService(userService, urlValidator, apiKeyService, urlRepository, appProperties, apiKeyValidator, clickAnalyticsService,
                urlToPeekUrlConverter, createUrlToUrlConverter, urlUpdateDtoToUrlConverter, new UrlCache(urls, mock(TaskScheduler.class), Clock.systemUTC()), objectMapper,
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry(), passwordEncoder, suspiciousUrlService, rateLimiter,
                reviewQueueService, scammerSignalService, clickCheckService, redirectChainService, dnsFilterCheckService, TransactionOperations.withoutTransaction(),
                reservedAliasService, burstAlertService, destinationCheckRepository, customDomainRegistry, customDomainRepository, campaignService, settingsService,
                withoutTransactions, anonymousLinkSignals, domainAgeRetry, LinkWarningTemplates.engine(), humanCheckService, signInFormCheckService, destinationChangeService, linkInspectionService,
                newAccounts, moderationService, aliasRules);
    }

    private static UrlService withTheCacheAnnotations(final UrlService service, final CacheManager urls) {
        final var interceptor = new CacheInterceptor();
        interceptor.setCacheOperationSource(new AnnotationCacheOperationSource());
        interceptor.setCacheManager(urls);
        interceptor.afterPropertiesSet();
        interceptor.afterSingletonsInstantiated();
        final var proxyFactory = new ProxyFactory(service);
        proxyFactory.addAdvice(interceptor);
        return (UrlService) proxyFactory.getProxy();
    }

    private static Url.UrlBuilder storedLink() {
        return Url.builder().id(5L).shortUrl("abc").longUrl("https://example.com/a").visits(0L);
    }

    private org.springframework.web.servlet.View viewOf(final Url url) {
        when(appProperties.getFrontendUrl()).thenReturn(FRONTEND);
        when(urlRepository.findServed(null, url.getShortUrl())).thenReturn(Optional.of(url));
        return urlServiceWithMeters().redirectResultUrl(url.getShortUrl(), CLICK);
    }

    private static String urlOf(final org.springframework.web.servlet.View view) {
        assertThat(view).isInstanceOf(RedirectView.class);
        return ((RedirectView) view).getUrl();
    }

    private static void assertUnavailable(final org.springframework.web.servlet.View view, final String alias, final String hostname, final String reason) {
        assertThat(view).isInstanceOfSatisfying(cc.hrva.urlshortener.controller.LinkUnavailableView.class, page -> {
            if (hostname == null) {
                assertThat(page.shortLink()).endsWith("/" + alias);
            } else {
                assertThat(page.shortLink()).isEqualTo(hostname + "/" + alias);
            }
            assertThat(page.reason()).isEqualTo(reason);
        });
    }

    private UrlService urlServiceWithMeters() {
        return new DefaultUrlService(
                userService,
                urlValidator,
                apiKeyService,
                urlRepository,
                appProperties,
                apiKeyValidator,
                clickAnalyticsService,
                urlToPeekUrlConverter,
                createUrlToUrlConverter,
                urlUpdateDtoToUrlConverter,
                urlCache,
                objectMapper,
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry(),
                passwordEncoder,
                suspiciousUrlService,
                rateLimiter,
                reviewQueueService,
                scammerSignalService,
                clickCheckService,
                redirectChainService,
                dnsFilterCheckService,
                TransactionOperations.withoutTransaction(),
                reservedAliasService,
                burstAlertService,
                destinationCheckRepository,
                customDomainRegistry,
                customDomainRepository,
                campaignService,
                settingsService,
                withoutTransactions,
                anonymousLinkSignals, domainAgeRetry, LinkWarningTemplates.engine(), humanCheckService, signInFormCheckService,
                destinationChangeService, linkInspectionService, newAccounts, moderationService, aliasRules);
    }

    private void recordTransactionDuringCheck(final String longUrl, final AtomicReference<Boolean> transactionActive) {
        when(linkCheckService.check(longUrl)).thenAnswer(invocation -> {
            transactionActive.set(TransactionSynchronizationManager.isActualTransactionActive());
            return LinkVerdict.clean();
        });
    }

    private void recordTransactionDuringBurstCheck(final AtomicReference<Boolean> transactionActive) {
        org.mockito.Mockito.doAnswer(invocation -> {
            transactionActive.set(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        }).when(burstAlertService).linkCreated(any());
    }

    private void recordTransactionDuringChainCheck(final long urlId, final AtomicReference<Boolean> transactionActive) {
        org.mockito.Mockito.doAnswer(invocation -> {
            transactionActive.set(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        }).when(redirectChainService).checkLater(urlId);
    }

    private void recordTransactionDuringAccountCheck(final long urlId, final AtomicReference<Boolean> transactionActive) {
        org.mockito.Mockito.doAnswer(invocation -> {
            transactionActive.set(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        }).when(signInFormCheckService).checkAccountLinkLater(urlId);
    }

    private static Url persisted(final Url url) {
        if (url.getId() == null) {
            url.setId(1L);
        }
        return url;
    }

    private void recordTransactionDuringSave(final AtomicReference<Boolean> transactionActive) {
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> {
            transactionActive.set(TransactionSynchronizationManager.isActualTransactionActive());
            return persisted(invocation.getArgument(0));
        });
    }

    private static LinkVerdict blocked() {
        return new LinkVerdict(Outcome.BLOCK, List.of("on list HaGeZi TIF medium"), BlockReason.BLOCKLIST, "HaGeZi TIF medium");
    }

    private static User admin() {
        return User.builder().id(3L).twoStepEnabled(true).authorities(List.of(Authorities.builder().name("ROLE_ADMIN").build())).build();
    }

    private UrlService transactionalUrlService() {
        final var transactionManager = new DataSourceTransactionManager(new DriverManagerDataSource("jdbc:h2:mem:"));
        final var service = new DefaultUrlService(
                userService,
                new DefaultUrlValidator(userService, urlRepository, safeBrowsingService, new DefaultSuspiciousUrlService(appProperties, hostLists),
                        linkCheckService, settingsService),
                apiKeyService,
                urlRepository,
                appProperties,
                apiKeyValidator,
                clickAnalyticsService,
                urlToPeekUrlConverter,
                new CreateUrlToUrlConverter(),
                urlUpdateDtoToUrlConverter,
                urlCache,
                objectMapper,
                meterRegistry,
                passwordEncoder,
                suspiciousUrlService,
                rateLimiter,
                reviewQueueService,
                scammerSignalService,
                clickCheckService,
                redirectChainService,
                dnsFilterCheckService,
                new TransactionTemplate(transactionManager),
                reservedAliasService,
                burstAlertService,
                destinationCheckRepository,
                customDomainRegistry,
                customDomainRepository,
                campaignService,
                settingsService,
                transactionManager,
                anonymousLinkSignals, domainAgeRetry, LinkWarningTemplates.engine(), humanCheckService, signInFormCheckService,
                destinationChangeService, linkInspectionService, newAccounts, moderationService, aliasRules);
        final var proxyFactory = new ProxyFactory(service);
        proxyFactory.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        return (UrlService) proxyFactory.getProxy();
    }

    private UrlService urlServiceWithRealLongUrlHandling() {
        return new DefaultUrlService(
                userService,
                new DefaultUrlValidator(userService, urlRepository, safeBrowsingService, new DefaultSuspiciousUrlService(appProperties, hostLists),
                        linkCheckService, settingsService),
                apiKeyService,
                urlRepository,
                appProperties,
                apiKeyValidator,
                clickAnalyticsService,
                urlToPeekUrlConverter,
                new CreateUrlToUrlConverter(),
                urlUpdateDtoToUrlConverter,
                urlCache,
                objectMapper,
                meterRegistry,
                passwordEncoder,
                suspiciousUrlService,
                rateLimiter,
                reviewQueueService,
                scammerSignalService,
                clickCheckService,
                redirectChainService,
                dnsFilterCheckService,
                TransactionOperations.withoutTransaction(),
                reservedAliasService,
                burstAlertService,
                destinationCheckRepository,
                customDomainRegistry,
                customDomainRepository,
                campaignService,
                settingsService,
                withoutTransactions,
                anonymousLinkSignals, domainAgeRetry, LinkWarningTemplates.engine(), humanCheckService, signInFormCheckService,
                destinationChangeService, linkInspectionService, newAccounts, moderationService, aliasRules);
    }

    private UrlService urlServiceLimitedBy(final RateLimiter limiter) {
        return new DefaultUrlService(
                userService,
                urlValidator,
                apiKeyService,
                urlRepository,
                appProperties,
                apiKeyValidator,
                clickAnalyticsService,
                urlToPeekUrlConverter,
                createUrlToUrlConverter,
                urlUpdateDtoToUrlConverter,
                urlCache,
                objectMapper,
                meterRegistry,
                passwordEncoder,
                suspiciousUrlService,
                limiter,
                reviewQueueService,
                scammerSignalService,
                clickCheckService,
                redirectChainService,
                dnsFilterCheckService,
                TransactionOperations.withoutTransaction(),
                reservedAliasService,
                burstAlertService,
                destinationCheckRepository,
                customDomainRegistry,
                customDomainRepository,
                campaignService,
                settingsService,
                withoutTransactions,
                anonymousLinkSignals, domainAgeRetry, LinkWarningTemplates.engine(), humanCheckService, signInFormCheckService,
                destinationChangeService, linkInspectionService, newAccounts, moderationService, aliasRules);
    }

    private void stubLinkCreation() {
        when(appProperties.getShortUrlLength()).thenReturn(8L);
        when(createUrlToUrlConverter.convert(any(CreateUrlDto.class)))
                .thenAnswer(invocation -> Url.builder().longUrl(invocation.<CreateUrlDto>getArgument(0).getLongUrl()).build());
        when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> persisted(invocation.getArgument(0)));
    }

    private static CreateUrlDto link(final int index) {
        return CreateUrlDto.builder().longUrl("https://example.com/" + index).build();
    }

    private static final class CountingRateLimiter implements RateLimiter {

        private final Map<String, Integer> counts = new HashMap<>();
        private final Set<Duration> windows = new HashSet<>();

        @Override
        public long increment(final String key, final Duration window) {
            windows.add(window);
            return counts.merge(key, 1, Integer::sum);
        }

    }

    private static Pageable newestFirst(final Pageable pageable) {
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), Sort.by(Sort.Order.desc("createDate"), Sort.Order.desc("id")));
    }

}
