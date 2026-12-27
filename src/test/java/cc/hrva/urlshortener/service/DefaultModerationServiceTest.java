package cc.hrva.urlshortener.service;

import cc.hrva.urlshortener.configuration.properties.AppProperties;
import cc.hrva.urlshortener.dto.DomainBlockPreviewResponse;
import cc.hrva.urlshortener.dto.DomainBulkBlockResponse;
import cc.hrva.urlshortener.dto.DomainRuleDto;
import cc.hrva.urlshortener.dto.DomainRuleResponse;
import cc.hrva.urlshortener.dto.LinkDestination;
import cc.hrva.urlshortener.dto.LinkVerdict;
import cc.hrva.urlshortener.dto.LinkVerdict.Outcome;
import cc.hrva.urlshortener.dto.ReviewBulkResolveResponse;
import cc.hrva.urlshortener.exception.BulkBlockIncompleteException;
import cc.hrva.urlshortener.exception.DomainRuleNotFoundException;
import cc.hrva.urlshortener.exception.InvalidSortException;
import cc.hrva.urlshortener.exception.UrlNotFoundException;
import cc.hrva.urlshortener.exception.UrlValidationException;
import cc.hrva.urlshortener.exception.UserNotFoundException;
import cc.hrva.urlshortener.model.Campaign;
import cc.hrva.urlshortener.model.CustomDomain;
import cc.hrva.urlshortener.model.DomainRule;
import cc.hrva.urlshortener.model.LinkReview;
import cc.hrva.urlshortener.model.Url;
import cc.hrva.urlshortener.model.User;
import cc.hrva.urlshortener.model.enums.AuditAction;
import cc.hrva.urlshortener.model.enums.BlockReason;
import cc.hrva.urlshortener.model.enums.CampaignStatus;
import cc.hrva.urlshortener.model.enums.CustomDomainStatus;
import cc.hrva.urlshortener.model.enums.DomainDisableReason;
import cc.hrva.urlshortener.model.enums.DomainRuleType;
import cc.hrva.urlshortener.model.enums.ReviewAction;
import cc.hrva.urlshortener.model.enums.ReviewResolution;
import cc.hrva.urlshortener.model.enums.ThreatType;
import cc.hrva.urlshortener.repository.CampaignRepository;
import cc.hrva.urlshortener.repository.CustomDomainRepository;
import cc.hrva.urlshortener.repository.DomainRuleRepository;
import cc.hrva.urlshortener.repository.LinkReviewRepository;
import cc.hrva.urlshortener.repository.UrlRepository;
import cc.hrva.urlshortener.repository.UserRepository;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent;
import cc.hrva.urlshortener.service.alert.AdminAlertEvent.DomainDisabled;
import cc.hrva.urlshortener.service.alert.AlertedLink;
import cc.hrva.urlshortener.service.blocklist.BlocklistConfigurationChangedEvent;
import cc.hrva.urlshortener.service.domain.CustomDomainChangedEvent;
import cc.hrva.urlshortener.service.domain.CustomDomainLifecycle;
import cc.hrva.urlshortener.service.domain.CustomDomainModeration;
import cc.hrva.urlshortener.service.domain.LifecycleOutcome;
import cc.hrva.urlshortener.service.domain.UrlCache;
import cc.hrva.urlshortener.service.impl.DefaultModerationService;
import cc.hrva.urlshortener.service.moderation.LinkBlockedByAdmin;
import cc.hrva.urlshortener.service.moderation.ReviewWarningPage;
import cc.hrva.urlshortener.service.settings.SettingsServiceFixtures;
import cc.hrva.urlshortener.util.ReviewReasons;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultModerationServiceTest {

    private static final String ADMIN = "admin@hrva.cc";
    private static final String NOT_A_DOMAIN = "Enter a domain such as example.com, not a top-level domain or an IP address.";
    private static final LocalDateTime BLOCKED_AT = LocalDateTime.of(2026, 10, 20, 2, 0);
    private static final long CAMPAIGN_ID = 7L;
    private static final LocalDateTime RULE_CREATED_AT = LocalDateTime.of(2026, 10, 1, 9, 0);
    private static final LinkVerdict ALLOWED = new LinkVerdict(Outcome.ALLOWED, List.of("allowed domain jofogas.cards"), null, null);

    @Mock
    private UrlRepository urlRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private DomainRuleRepository domainRuleRepository;

    @Mock
    private LinkCheckService linkCheckService;

    @Mock
    private ReviewQueueService reviewQueueService;

    @Mock
    private UserService userService;

    @Mock
    private SendingEmailService sendingEmailService;

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private CacheManager cacheManager;

    @Mock
    private Cache cache;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private ScammerSignalService scammerSignalService;

    @Mock
    private TaskScheduler taskScheduler;

    @Mock
    private CustomDomainRepository customDomainRepository;

    @Mock
    private CustomDomainLifecycle customDomainLifecycle;

    @Mock
    private CampaignRepository campaignRepository;

    @Mock
    private LinkReviewRepository linkReviewRepository;

    private final Map<Long, Url> links = new TreeMap<>();
    private final Map<String, DomainRule> rules = new HashMap<>();
    private final List<List<Long>> savedPerTransaction = new ArrayList<>();
    private final List<String> outOfPlace = new ArrayList<>();
    private boolean inTransaction;

    private ModerationService moderationService;

    @BeforeEach
    void setUp() {
        lenient().when(urlRepository.findById(anyLong())).thenAnswer(invocation -> Optional.ofNullable(links.get(invocation.<Long>getArgument(0))));
        lenient().when(urlRepository.save(any(Url.class))).thenAnswer(invocation -> {
            final Url url = invocation.getArgument(0);
            if (inTransaction) {
                savedPerTransaction.getLast().add(url.getId());
            } else {
                outOfPlace.add("link " + url.getId() + " saved outside a transaction");
            }
            return url;
        });
        lenient().when(urlRepository.findDestinationsByIdIn(anyCollection())).thenAnswer(invocation -> invocation.<Collection<Long>>getArgument(0).stream()
                .map(links::get)
                .filter(Objects::nonNull)
                .map(url -> new LinkDestination(url.getId(), url.getLongUrl()))
                .toList());
        lenient().when(urlRepository.aliasActive(isNull(), anyString())).thenAnswer(invocation ->
                links.values().stream().anyMatch(url -> url.isActive() && url.getShortUrl().equals(invocation.getArgument(1))));
        lenient().when(urlRepository.findActiveDestinationsAfter(anyLong(), any(Pageable.class)))
                .thenAnswer(invocation -> page(invocation.getArgument(0), invocation.getArgument(1), Url::isActive));
        lenient().when(urlRepository.findBlockedDestinationsAfter(anyCollection(), anyLong(), any(Pageable.class))).thenAnswer(invocation -> {
            final Collection<BlockReason> reasons = invocation.getArgument(0);
            return page(invocation.getArgument(1), invocation.getArgument(2), url -> !url.isActive() && reasons.contains(url.getBlockReason()));
        });
        lenient().when(urlRepository.findBlockedDestinationsByIdIn(anyCollection(), anyCollection())).thenAnswer(invocation -> {
            final Collection<BlockReason> reasons = invocation.getArgument(0);
            return invocation.<Collection<Long>>getArgument(1).stream()
                    .map(links::get)
                    .filter(Objects::nonNull)
                    .filter(url -> !url.isActive() && reasons.contains(url.getBlockReason()))
                    .map(url -> new LinkDestination(url.getId(), url.getLongUrl()))
                    .toList();
        });
        lenient().when(urlRepository.findWarningPageDestinationsAfter(anyLong(), any(Pageable.class)))
                .thenAnswer(invocation -> page(invocation.getArgument(0), invocation.getArgument(1), Url::isWarningPage));
        lenient().when(urlRepository.findActiveIdsByOwner(any(User.class)))
                .thenAnswer(invocation -> ids(url -> url.isActive() && ownedBy(url, invocation.getArgument(0))));
        lenient().when(urlRepository.findIdsByOwnerAndBlockReason(any(User.class), any(BlockReason.class)))
                .thenAnswer(invocation -> ids(url -> ownedBy(url, invocation.getArgument(0)) && url.getBlockReason() == invocation.getArgument(1)));
        lenient().when(domainRuleRepository.findByDomain(anyString())).thenAnswer(invocation -> Optional.ofNullable(rules.get(invocation.<String>getArgument(0))));
        lenient().when(domainRuleRepository.save(any(DomainRule.class))).thenAnswer(invocation -> {
            final DomainRule rule = invocation.getArgument(0);
            rules.put(rule.getDomain(), rule);
            return rule;
        });
        lenient().when(reviewQueueService.open(any(Pageable.class), isNull())).thenReturn(Page.empty());
        lenient().doAnswer(invocation -> {
            if (!inTransaction) {
                outOfPlace.add("review of link " + invocation.<Url>getArgument(0).getId() + " resolved outside a transaction");
            }
            return null;
        }).when(reviewQueueService).resolveOpen(any(Url.class), any(ReviewResolution.class), anyString());
        lenient().doAnswer(invocation -> {
            if (inTransaction) {
                outOfPlace.add("possible scammers refreshed before the change committed");
            }
            return null;
        }).when(scammerSignalService).invalidate();
        lenient().when(cacheManager.getCache("urls")).thenReturn(cache);
        lenient().doAnswer(invocation -> {
            if (inTransaction) {
                outOfPlace.add(invocation.getArgument(0) + " evicted before its transaction committed");
            }
            return null;
        }).when(cache).evict(any());
        final var transactions = recordingTransactions();
        lenient().when(campaignRepository.findForHold(CAMPAIGN_ID)).thenAnswer(invocation -> {
            if (!inTransaction) {
                outOfPlace.add("campaign read for a hold outside the hold's transaction");
            }
            return Optional.of(Campaign.builder().id(CAMPAIGN_ID).status(CampaignStatus.HOLDING).build());
        });
        lenient().when(linkCheckService.isBlockedByRule(anyString())).thenReturn(true);
        final var domainModeration = new CustomDomainModeration(customDomainRepository, customDomainLifecycle, linkCheckService, sendingEmailService, eventPublisher,
                transactions, Clock.fixed(Instant.parse("2026-10-29T09:00:00Z"), ZoneOffset.UTC));
        final var urlCache = new UrlCache(cacheManager, taskScheduler, Clock.systemUTC());
        final var reviewWarningPage = new ReviewWarningPage(urlRepository, SettingsServiceFixtures.defaults(new AppProperties()), urlCache, transactions);
        moderationService = new DefaultModerationService(urlRepository, userRepository, domainRuleRepository, linkCheckService,
                reviewQueueService, userService, sendingEmailService, auditLogService, urlCache, eventPublisher, transactions,
                scammerSignalService, domainModeration, campaignRepository, reviewWarningPage, linkReviewRepository);
    }

    @Test
    void blockingADomainBlocksItAndItsSubdomainsButNotAHostThatOnlyStartsWithIt() {
        final var alice = user(1L, "alice@example.com");
        final var bob = user(2L, "bob@example.com");
        final var apex = link(10L, "https://jofogas.cards/login", alice);
        final var www = link(11L, "https://www.jofogas.cards/item/7", bob);
        final var lookalike = link(12L, "https://jofogas.cards.example.com/", user(3L, "carol@example.com"));
        final var anonymous = link(13L, "https://JOFOGAS.cards:443/x", null);

        final var blocked = moderationService.blockDomain("jofogas.cards", "phishing wave", ADMIN, "admin", null);

        assertThat(blocked).isEqualTo(3);
        assertThat(List.of(apex, www, anonymous)).allSatisfy(url -> {
            assertThat(url.isActive()).isFalse();
            assertThat(url.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
            assertThat(url.getBlockDetail()).isEqualTo("jofogas.cards");
            assertThat(url.getBlockedAt()).isNotNull();
            verify(cache).evict(url.getShortUrl());
            verify(reviewQueueService).resolveOpen(url, ReviewResolution.DOMAIN_BLOCKED, ADMIN);
        });
        assertThat(lookalike.isActive()).isTrue();
        assertThat(lookalike.getBlockReason()).isNull();
        verify(cache, never()).evict("s12");
        verify(sendingEmailService).sendEmailUrlBlocked(alice, apex);
        verify(sendingEmailService).sendEmailUrlBlocked(bob, www);
        verifyNoMoreInteractions(sendingEmailService);
        assertThat(rules.get("jofogas.cards"))
                .extracting(DomainRule::getType, DomainRule::getReason, DomainRule::getCreatedBy)
                .containsExactly(DomainRuleType.BLOCK, "phishing wave", ADMIN);
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "jofogas.cards", "reason: phishing wave, links: 3, via: admin");
        verifyNoMoreInteractions(auditLogService);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void eachLinkIsBlockedInItsOwnTransaction() {
        link(10L, "https://jofogas.cards/a", null);
        link(11L, "https://jofogas.cards/b", null);
        link(12L, "https://www.jofogas.cards/c", null);

        moderationService.blockDomain("jofogas.cards", null, ADMIN, "admin", null);

        assertThat(savedPerTransaction).filteredOn(saved -> !saved.isEmpty())
                .containsExactly(List.of(10L), List.of(11L), List.of(12L));
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aBlockedLinkIsEvictedAgainTwoSecondsLaterSoARacingClickCannotKeepItCached() {
        link(12L, "https://example.org/", null);
        final var eviction = ArgumentCaptor.forClass(Runnable.class);
        final var evictAt = ArgumentCaptor.forClass(Instant.class);
        final var before = Instant.now();

        moderationService.blockLink(12L, BlockReason.ADMIN, null, ADMIN, "admin");

        verify(taskScheduler).schedule(eviction.capture(), evictAt.capture());
        assertThat(evictAt.getValue()).isBetween(before.plusSeconds(2), Instant.now().plusSeconds(2));
        verify(cache).evict("s12");
        eviction.getValue().run();
        verify(cache, times(2)).evict("s12");
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aBlockEvictsTheDomainKeyTwice() {
        final var url = link(12L, "https://example.org/", null);
        url.setShortUrl("menu");
        url.setDomain(CustomDomain.builder().id(7L).hostname("go.example.com").build());
        final var eviction = ArgumentCaptor.forClass(Runnable.class);

        moderationService.blockLink(12L, BlockReason.ADMIN, null, ADMIN, "admin");

        verify(taskScheduler).schedule(eviction.capture(), any(Instant.class));
        verify(cache).evict("7/menu");
        eviction.getValue().run();
        verify(cache, times(2)).evict("7/menu");
        verify(cache, never()).evict("menu");
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void deletingADomainLinkEvictsTheDomainKey() {
        final var url = link(80L, "https://example.org/x", user(1L, "alice@example.com"));
        url.setShortUrl("menu");
        url.setDomain(CustomDomain.builder().id(7L).hostname("go.example.com").build());

        moderationService.deleteLink(80L, ADMIN, "mcp");

        verify(cache).evict("7/menu");
        verify(cache, never()).evict("menu");
    }

    @Test
    void aDeletedLinkIsEvictedAfterItsTransactionCommitsAndAgainLater() {
        link(80L, "https://example.org/x", user(1L, "alice@example.com"));
        final var eviction = ArgumentCaptor.forClass(Runnable.class);

        moderationService.deleteLink(80L, ADMIN, "mcp");

        verify(cache).evict("s80");
        verify(taskScheduler).schedule(eviction.capture(), any(Instant.class));
        eviction.getValue().run();
        verify(cache, times(2)).evict("s80");
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aReactivatedLinkIsEvictedAgainTwoSecondsLater() {
        final var user = user(5L, "alice@example.com");
        user.setActive(false);
        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        blocked(13L, "https://a.example/", BlockReason.USER_BLOCKED, user);
        final var eviction = ArgumentCaptor.forClass(Runnable.class);
        final var evictAt = ArgumentCaptor.forClass(Instant.class);
        final var before = Instant.now();

        moderationService.reactivateUser(5L, ADMIN, "admin");

        verify(taskScheduler).schedule(eviction.capture(), evictAt.capture());
        assertThat(evictAt.getValue()).isBetween(before.plusSeconds(2), Instant.now().plusSeconds(2));
        eviction.getValue().run();
        verify(cache, times(2)).evict("s13");
    }

    @Test
    void aBlockStillGoesThroughWhenTheSecondEvictionCannotBeScheduled() {
        final var url = link(12L, "https://example.org/", null);
        when(taskScheduler.schedule(any(Runnable.class), any(Instant.class))).thenThrow(new TaskRejectedException("shutting down"));

        final var response = moderationService.blockLink(12L, BlockReason.ADMIN, null, ADMIN, "admin");

        assertThat(response.active()).isFalse();
        assertThat(url.getBlockReason()).isEqualTo(BlockReason.ADMIN);
        verify(cache).evict("s12");
    }

    @Test
    void blockingADomainTurnsItsAllowRuleIntoABlock() {
        final var existing = rule("jofogas.cards", DomainRuleType.ALLOW);

        moderationService.blockDomain("jofogas.cards", "it was a scam after all", ADMIN, "admin", null);

        assertThat(rules).containsOnlyKeys("jofogas.cards");
        assertThat(rules.get("jofogas.cards")).isSameAs(existing);
        assertThat(existing.getType()).isEqualTo(DomainRuleType.BLOCK);
        assertThat(existing.getReason()).isEqualTo("it was a scam after all");
    }

    @Test
    void aDomainBlockSparesLinksAMoreSpecificAllowStillTrusts() {
        rule("docs.google.com", DomainRuleType.ALLOW);
        rule("evil.docs.google.com", DomainRuleType.BLOCK);
        when(domainRuleRepository.findAll()).thenAnswer(invocation -> List.copyOf(rules.values()));
        final var trusted = link(10L, "https://docs.google.com/forms/d/x", null);
        final var underABlock = link(11L, "https://evil.docs.google.com/login", null);
        final var sites = link(12L, "https://sites.google.com/view/scam", null);
        final var apex = link(13L, "https://google.com/", null);

        final var blocked = moderationService.blockDomain("google.com", null, ADMIN, "mcp", 3);

        assertThat(blocked).isEqualTo(3);
        assertThat(trusted.isActive()).isTrue();
        assertThat(List.of(underABlock, sites, apex)).allSatisfy(url -> assertThat(url.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE));
    }

    @Test
    void aBlockFromTheReviewQueueKeepsTheRulesReasonAndWhoCreatedIt() {
        final var existing = rule("jofogas.cards", DomainRuleType.ALLOW);
        link(62L, "https://www.jofogas.cards/login", null);

        moderationService.resolveReview(62L, ReviewAction.BLOCK_DOMAIN, null, ADMIN, "admin");

        assertThat(existing.getType()).isEqualTo(DomainRuleType.BLOCK);
        assertThat(existing)
                .extracting(DomainRule::getReason, DomainRule::getCreatedBy, DomainRule::getCreatedAt)
                .containsExactly("seeded", "system", RULE_CREATED_AT);
    }

    @Test
    void aNewReasonReplacesTheOldOneButTheRuleKeepsItsCreator() {
        final var existing = rule("jofogas.cards", DomainRuleType.ALLOW);

        moderationService.blockDomain("jofogas.cards", "it was a scam after all", ADMIN, "admin", null);

        assertThat(existing)
                .extracting(DomainRule::getReason, DomainRule::getCreatedBy, DomainRule::getCreatedAt)
                .containsExactly("it was a scam after all", "system", RULE_CREATED_AT);
    }

    @Test
    void aCappedDomainBlockRefusesWithoutChangingAnythingWhenMoreLinksWouldBeAffected() {
        link(10L, "https://jofogas.cards/a", user(1L, "alice@example.com"));
        link(11L, "https://jofogas.cards/b", null);
        link(12L, "https://www.jofogas.cards/c", null);

        assertThatThrownBy(() -> moderationService.blockDomain("jofogas.cards", "phishing wave", ADMIN, "mcp", 2))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage("This would affect 3 links, more than the 2 allowed here. Use the dashboard.");

        assertThat(links.values()).allSatisfy(url -> assertThat(url.isActive()).isTrue());
        assertThat(rules).isEmpty();
        verify(domainRuleRepository, never()).save(any());
        verify(urlRepository, never()).save(any());
        verifyNoInteractions(sendingEmailService, auditLogService, reviewQueueService, cache);
    }

    @Test
    void aCappedDomainBlockGoesAheadAtExactlyTheCap() {
        link(10L, "https://jofogas.cards/a", null);
        link(11L, "https://jofogas.cards/b", null);

        assertThat(moderationService.blockDomain("jofogas.cards", null, ADMIN, "mcp", 2)).isEqualTo(2);
    }

    @Test
    void aDomainBlockSendsEachOwnerOneEmailListingTheirBlockedLinks() {
        final var alice = user(1L, "alice@example.com");
        final var bob = user(2L, "bob@example.com");
        final var aliceLinks = new ArrayList<Url>();
        final var bobLinks = new ArrayList<Url>();
        for (long id = 100; id < 189; id++) {
            final var owner = id % 3 == 0 ? bob : alice;
            final var url = link(id, "https://shop.example.net/item/" + id, owner);
            (owner == alice ? aliceLinks : bobLinks).add(url);
        }

        final var blocked = moderationService.blockDomain("shop.example.net", "fake shop", ADMIN, "admin", null);

        assertThat(blocked).isEqualTo(89);
        assertThat(aliceLinks).hasSize(60);
        assertThat(bobLinks).hasSize(29);
        verify(sendingEmailService).sendEmailUrlsBlocked(alice, aliceLinks);
        verify(sendingEmailService).sendEmailUrlsBlocked(bob, bobLinks);
        verifyNoMoreInteractions(sendingEmailService);
    }

    @Test
    void anOwnerWithOneLinkInADomainBlockGetsTheSingleLinkEmail() {
        final var alice = user(1L, "alice@example.com");
        final var bob = user(2L, "bob@example.com");
        final var aliceFirst = link(10L, "https://jofogas.cards/a", alice);
        final var aliceSecond = link(11L, "https://jofogas.cards/b", alice);
        final var bobOnly = link(12L, "https://jofogas.cards/c", bob);

        moderationService.blockDomain("jofogas.cards", null, ADMIN, "mcp", 50);

        verify(sendingEmailService).sendEmailUrlsBlocked(alice, List.of(aliceFirst, aliceSecond));
        verify(sendingEmailService).sendEmailUrlBlocked(bob, bobOnly);
        verifyNoMoreInteractions(sendingEmailService);
    }

    @Test
    void aFailedEmailToOneOwnerStillLetsTheOthersBeTold() {
        final var alice = user(1L, "alice@example.com");
        final var bob = user(2L, "bob@example.com");
        final var aliceLinks = List.of(link(10L, "https://jofogas.cards/a", alice), link(11L, "https://jofogas.cards/b", alice));
        final var bobLinks = List.of(link(12L, "https://jofogas.cards/c", bob), link(13L, "https://jofogas.cards/d", bob));
        doThrow(new IllegalStateException("template missing")).when(sendingEmailService).sendEmailUrlsBlocked(alice, aliceLinks);

        assertThat(moderationService.blockDomain("jofogas.cards", null, ADMIN, "admin", null)).isEqualTo(4);

        verify(sendingEmailService).sendEmailUrlsBlocked(bob, bobLinks);
    }

    @Test
    void blockingASingleLinkKeepsTheSingleLinkEmail() {
        final var alice = user(1L, "alice@example.com");
        final var url = link(10L, "https://jofogas.cards/a", alice);
        link(11L, "https://jofogas.cards/b", alice);

        moderationService.blockLink(10L, BlockReason.ADMIN, "phishing", ADMIN, "admin");

        verify(sendingEmailService).sendEmailUrlBlocked(alice, url);
        verifyNoMoreInteractions(sendingEmailService);
    }

    @Test
    void aLinkThatFailsToBlockIsLoggedAndTheRestAreStillBlocked() {
        final var owner = user(1L, "alice@example.com");
        link(10L, "https://jofogas.cards/a", owner);
        final var failing = link(11L, "https://jofogas.cards/b", owner);
        final var after = link(12L, "https://jofogas.cards/c", owner);
        doThrow(new DataAccessResourceFailureException("connection reset"))
                .when(urlRepository).save(argThat(url -> url != null && url.getId() == 11L));

        final var blocked = moderationService.blockDomain("jofogas.cards", null, ADMIN, "admin", null);

        assertThat(blocked).isEqualTo(2);
        assertThat(after.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
        verify(cache, never()).evict("s11");
        verify(sendingEmailService).sendEmailUrlsBlocked(owner, List.of(links.get(10L), after));
        verifyNoMoreInteractions(sendingEmailService);
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "jofogas.cards", "links: 2, via: admin");
    }

    @Test
    void aDomainBlockReadsTheActiveLinksInPagesOf500ById() {
        LongStream.rangeClosed(1, 1201).forEach(id ->
                link(id, id % 100 == 0 ? "https://jofogas.cards/" + id : "https://site" + id + ".example/", null));

        final var blocked = moderationService.blockDomain("jofogas.cards", null, ADMIN, "admin", null);

        assertThat(blocked).isEqualTo(12);
        final var pages = ArgumentCaptor.forClass(Pageable.class);
        verify(urlRepository, times(3)).findActiveDestinationsAfter(anyLong(), pages.capture());
        verify(urlRepository).findActiveDestinationsAfter(eq(0L), any(Pageable.class));
        verify(urlRepository).findActiveDestinationsAfter(eq(500L), any(Pageable.class));
        verify(urlRepository).findActiveDestinationsAfter(eq(1000L), any(Pageable.class));
        assertThat(pages.getAllValues()).allSatisfy(pageable -> assertThat(pageable.getPageSize()).isEqualTo(500));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"cards", "co.uk", "localhost", "203.0.113.7", "not a domain"})
    void aDomainRuleNeedsADomainBelowAPublicSuffix(final String domain) {
        link(10L, "https://jofogas.cards/a", null);

        assertThatThrownBy(() -> moderationService.blockDomain(domain, null, ADMIN, "admin", null))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(NOT_A_DOMAIN);
        assertThatThrownBy(() -> moderationService.allowDomain(domain, null, ADMIN, "admin"))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(NOT_A_DOMAIN);
        verify(domainRuleRepository, never()).save(any());
        verify(urlRepository, never()).save(any());
    }

    @Test
    void theDomainIsNormalisedBeforeTheRuleIsSaved() {
        final var url = link(10L, "https://www.jofogas.cards/a", null);

        moderationService.blockDomain("  JoFogas.Cards. ", null, ADMIN, "admin", null);

        assertThat(rules).containsOnlyKeys("jofogas.cards");
        assertThat(url.getBlockDetail()).isEqualTo("jofogas.cards");
    }

    @Test
    void trustingADomainReplacesItsBlockResolvesItsReviewsAndRestoresListAndRuleBlocks() {
        final var existing = rule("jofogas.cards", DomainRuleType.BLOCK);
        final var owner = user(1L, "alice@example.com");
        final var listed = blocked(20L, "https://jofogas.cards/a", BlockReason.BLOCKLIST, owner);
        final var scam = blocked(21L, "https://www.jofogas.cards/b", BlockReason.SCAM_SIGNALS, owner);
        final var ruled = blocked(22L, "https://m.jofogas.cards/c", BlockReason.DOMAIN_RULE, null);
        final var safeBrowsing = blocked(23L, "https://jofogas.cards/d", BlockReason.SAFE_BROWSING, owner);
        final var byAdmin = blocked(24L, "https://jofogas.cards/e", BlockReason.ADMIN, owner);
        final var userBlocked = blocked(25L, "https://jofogas.cards/f", BlockReason.USER_BLOCKED, owner);
        final var elsewhere = blocked(26L, "https://jofogas.cards.example.com/", BlockReason.BLOCKLIST, null);
        final var flagged = link(27L, "https://shop.jofogas.cards/", owner);
        final var flaggedElsewhere = link(28L, "https://example.org/", owner);
        when(reviewQueueService.open(any(Pageable.class), isNull())).thenReturn(new PageImpl<>(List.of(review(flagged), review(flaggedElsewhere))));
        when(linkCheckService.check(anyString())).thenReturn(ALLOWED);

        final var restored = moderationService.allowDomain("jofogas.cards", "false positive", ADMIN, "admin");

        assertThat(restored).isEqualTo(3);
        assertThat(rules.get("jofogas.cards")).isSameAs(existing);
        assertThat(existing.getType()).isEqualTo(DomainRuleType.ALLOW);
        assertThat(existing.getReason()).isEqualTo("false positive");
        assertThat(List.of(listed, scam, ruled)).allSatisfy(url -> {
            assertThat(url.isActive()).isTrue();
            assertThat(url.getBlockReason()).isNull();
            assertThat(url.getBlockDetail()).isNull();
            assertThat(url.getBlockedAt()).isNull();
            verify(cache).evict(url.getShortUrl());
        });
        assertThat(List.of(safeBrowsing, byAdmin, userBlocked, elsewhere)).allSatisfy(url -> {
            assertThat(url.isActive()).isFalse();
            assertThat(url.getBlockedAt()).isEqualTo(BLOCKED_AT);
            verify(linkCheckService, never()).check(url.getLongUrl());
            verify(cache, never()).evict(url.getShortUrl());
        });
        assertThat(safeBrowsing.getBlockReason()).isEqualTo(BlockReason.SAFE_BROWSING);
        assertThat(byAdmin.getBlockReason()).isEqualTo(BlockReason.ADMIN);
        verify(reviewQueueService).resolveOpen(flagged, ReviewResolution.DOMAIN_TRUSTED, ADMIN);
        verify(reviewQueueService, never()).resolveOpen(eq(flaggedElsewhere), any(), any());
        verify(auditLogService).log(ADMIN, AuditAction.ALLOW_DOMAIN, "Domain", "jofogas.cards", "reason: false positive, reviews: 1, links: 3, via: admin");
        verifyNoMoreInteractions(auditLogService);
        verifyNoInteractions(sendingEmailService);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aLinkTheCheckStillBlocksAfterTheAllowIsSavedStaysBlocked() {
        final var exactLink = blocked(20L, "https://jofogas.cards/phish", BlockReason.BLOCKLIST, null);
        final var restored = blocked(21L, "https://jofogas.cards/fine", BlockReason.BLOCKLIST, null);
        when(linkCheckService.check("https://jofogas.cards/phish")).thenReturn(new LinkVerdict(
                Outcome.BLOCK, List.of("allowed domain jofogas.cards", "on list URLhaus"), BlockReason.BLOCKLIST, "URLhaus"));
        when(linkCheckService.check("https://jofogas.cards/fine")).thenReturn(ALLOWED);

        moderationService.allowDomain("jofogas.cards", null, ADMIN, "admin");

        assertThat(exactLink.isActive()).isFalse();
        assertThat(exactLink.getBlockReason()).isEqualTo(BlockReason.BLOCKLIST);
        assertThat(exactLink.getBlockedAt()).isEqualTo(BLOCKED_AT);
        verify(cache, never()).evict("s20");
        assertThat(restored.isActive()).isTrue();
        final var order = inOrder(domainRuleRepository, linkCheckService);
        order.verify(domainRuleRepository).save(any(DomainRule.class));
        order.verify(linkCheckService).check("https://jofogas.cards/phish");
        verify(auditLogService).log(ADMIN, AuditAction.ALLOW_DOMAIN, "Domain", "jofogas.cards", "reviews: 0, links: 1, via: admin");
    }

    @Test
    void clearingTheFlagEvictsTheCacheAndAudits() {
        final var url = flaggedLink(40L, "https://xdvqnxj.com/login");
        final var eviction = ArgumentCaptor.forClass(Runnable.class);

        final var response = moderationService.clearWarningPage(40L, ADMIN);

        assertThat(url.isWarningPage()).isFalse();
        assertThat(response.id()).isEqualTo(40L);
        assertThat(response.warningPage()).isNull();
        assertThat(savedPerTransaction).filteredOn(saved -> !saved.isEmpty()).containsExactly(List.of(40L));
        verify(taskScheduler).schedule(eviction.capture(), any(Instant.class));
        verify(cache).evict("s40");
        eviction.getValue().run();
        verify(cache, times(2)).evict("s40");
        verify(auditLogService).log(ADMIN, AuditAction.CLEAR_WARNING_PAGE, "Url", "40", "shortUrl: s40, links: 1");
        verifyNoMoreInteractions(auditLogService);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void clearingALinkWithoutTheFlagWritesNothingButStillEvictsAStaleEntry() {
        link(41L, "https://example.org/", null);
        final var eviction = ArgumentCaptor.forClass(Runnable.class);

        final var response = moderationService.clearWarningPage(41L, ADMIN);

        assertThat(response.warningPage()).isNull();
        verify(urlRepository, never()).save(any(Url.class));
        verify(taskScheduler).schedule(eviction.capture(), any(Instant.class));
        eviction.getValue().run();
        verify(cache, times(2)).evict("s41");
        verify(auditLogService).log(ADMIN, AuditAction.CLEAR_WARNING_PAGE, "Url", "41", "shortUrl: s41, links: 0");
    }

    @Test
    void clearingAnUnknownLinkIsNotFound() {
        assertThatThrownBy(() -> moderationService.clearWarningPage(404L, ADMIN))
                .isInstanceOf(UrlNotFoundException.class)
                .hasMessage("Url doesn't exist");

        verifyNoInteractions(auditLogService, cache);
    }

    @Test
    void aNewAllowRuleClearsTheWarningPageOnItsDomainsLinks() {
        final var apex = flaggedLink(50L, "https://xdvqnxj.com/a");
        final var subdomain = flaggedLink(51L, "https://ll.xdvqnxj.com/b");
        final var elsewhere = flaggedLink(52L, "https://xdvqnxj.com.example.org/");
        final var restored = blocked(53L, "https://xdvqnxj.com/c", BlockReason.BLOCKLIST, null);
        restored.setWarningPage(true);
        final var unflagged = link(54L, "https://xdvqnxj.com/d", null);
        when(linkCheckService.check("https://xdvqnxj.com/c")).thenReturn(ALLOWED);
        final var evictions = ArgumentCaptor.forClass(Runnable.class);

        moderationService.allowDomain("xdvqnxj.com", null, ADMIN, "admin");

        assertThat(List.of(apex, subdomain, restored)).allSatisfy(url -> {
            assertThat(url.isWarningPage()).isFalse();
            verify(cache, times(url == restored ? 2 : 1)).evict(url.getShortUrl());
        });
        assertThat(restored.isActive()).isTrue();
        assertThat(elsewhere.isWarningPage()).isTrue();
        verify(cache, never()).evict("s52");
        verify(cache, never()).evict(unflagged.getShortUrl());
        verify(taskScheduler, times(4)).schedule(evictions.capture(), any(Instant.class));
        evictions.getAllValues().forEach(Runnable::run);
        verify(cache, times(2)).evict("s50");
        verify(cache, times(2)).evict("s51");
        assertThat(savedPerTransaction).filteredOn(saved -> !saved.isEmpty())
                .containsExactly(List.of(53L), List.of(50L), List.of(51L), List.of(53L));
        verify(auditLogService).log(ADMIN, AuditAction.ALLOW_DOMAIN, "Domain", "xdvqnxj.com", "reviews: 0, warning pages cleared: 3, links: 1, via: admin");
        verifyNoMoreInteractions(auditLogService);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void trustingADomainFromAReviewClearsItsWarningPagesToo() {
        final var url = flaggedLink(60L, "https://xdvqnxj.com/a");
        when(reviewQueueService.open(any(Pageable.class), isNull())).thenReturn(new PageImpl<>(List.of(review(url))));

        moderationService.resolveReview(60L, ReviewAction.TRUST_DOMAIN, null, ADMIN, "admin");

        assertThat(url.isWarningPage()).isFalse();
        verify(cache).evict("s60");
    }

    @Test
    void aSignInFormHoldOpensAReviewWhileTheLinkIsActiveThenTakesItOff() {
        final var url = flaggedLink(80L, "https://verniqindexone.com/cache-trash/");
        final var activeWhenFlagged = new ArrayList<Boolean>();
        doAnswer(invocation -> {
            activeWhenFlagged.add(invocation.<Url>getArgument(0).isActive() && inTransaction);
            return null;
        }).when(reviewQueueService).flag(any(Url.class), anyList());

        assertThat(moderationService.holdForSignInForm(80L, "https://verniqindexone.com/cache-trash/", "a sign-in field (identificacion)")).isTrue();

        verify(reviewQueueService).flag(url, List.of(ReviewReasons.SIGN_IN_FORM));
        assertThat(activeWhenFlagged).containsExactly(true);
        assertThat(url).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail, Url::isWarningPage)
                .containsExactly(false, BlockReason.SIGN_IN_FORM, "a sign-in field (identificacion)", true);
        assertThat(url.getBlockedAt()).isNotNull();
        verify(reviewQueueService, never()).resolveOpen(any(Url.class), any(ReviewResolution.class), anyString());
        verify(cache).evict("s80");
        verifyNoInteractions(sendingEmailService, auditLogService);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aSignInFormHoldSkipsAnOwnedLinkOneWithoutTheWarningPageOneThatIsOffOrOneThatWasRepointed() {
        final var owned = link(81L, "https://a.example/login", user(1L, "alice@example.com"));
        owned.setWarningPage(true);
        final var noWarningPage = link(82L, "https://b.example/login", null);
        final var off = flaggedLink(83L, "https://c.example/login");
        off.setActive(false);
        flaggedLink(84L, "https://d.example/new");

        assertThat(moderationService.holdForSignInForm(81L, "https://a.example/login", "a password field")).isFalse();
        assertThat(moderationService.holdForSignInForm(82L, "https://b.example/login", "a password field")).isFalse();
        assertThat(moderationService.holdForSignInForm(83L, "https://c.example/login", "a password field")).isFalse();
        assertThat(moderationService.holdForSignInForm(84L, "https://d.example/old", "a password field")).isFalse();
        assertThat(moderationService.holdForSignInForm(85L, "https://e.example/login", "a password field")).isFalse();

        verify(urlRepository, never()).save(any(Url.class));
        verifyNoInteractions(reviewQueueService, cache);
    }

    @Test
    void lookingFineRestoresALinkHeldForASignInFormWithItsWarningPage() {
        final var url = blocked(86L, "https://verniqindexone.com/cache-trash/", BlockReason.SIGN_IN_FORM, null);
        url.setWarningPage(true);

        moderationService.resolveReview(86L, ReviewAction.OK, null, ADMIN, "admin");

        assertThat(url).extracting(Url::isActive, Url::getBlockReason, Url::isWarningPage).containsExactly(true, null, true);
        verify(reviewQueueService).resolveOpen(url, ReviewResolution.OK, ADMIN);
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "86", "action: OK, links: 1, via: admin");
    }

    @Test
    void blockingALinkHeldForASignInFormMakesItTheAdminsBlock() {
        final var url = blocked(87L, "https://verniqindexone.com/cache-trash/", BlockReason.SIGN_IN_FORM, null);
        url.setWarningPage(true);

        moderationService.resolveReview(87L, ReviewAction.BLOCK_LINK, null, ADMIN, "admin");

        assertThat(url).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail).containsExactly(false, BlockReason.ADMIN, null);
        verify(reviewQueueService).resolveOpen(url, ReviewResolution.LINK_BLOCKED, ADMIN);
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "87", "action: BLOCK_LINK, links: 1, via: admin");
    }

    @Test
    void blockingTheDomainFromAReviewBlocksEveryHeldLinkOnItAndClosesTheirReviewsAsDomainBlocked() {
        final var reviewed = blocked(89L, "https://verniqindexone.com/cache-trash/", BlockReason.SIGN_IN_FORM, null);
        final var another = blocked(90L, "https://login.verniqindexone.com/acceso", BlockReason.SIGN_IN_FORM, null);
        final var campaign = held(91L, "https://verniqindexone.com/wqamhcsom/?r=1&t=2");
        final var elsewhere = blocked(92L, "https://other-bank.com/login", BlockReason.SIGN_IN_FORM, null);

        moderationService.resolveReview(89L, ReviewAction.BLOCK_DOMAIN, null, ADMIN, "admin");

        assertThat(List.of(reviewed, another, campaign)).allSatisfy(url -> assertThat(url)
                .extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail).containsExactly(false, BlockReason.DOMAIN_RULE, "verniqindexone.com"));
        assertThat(elsewhere.getBlockReason()).isEqualTo(BlockReason.SIGN_IN_FORM);
        verify(reviewQueueService, atLeastOnce()).resolveOpen(reviewed, ReviewResolution.DOMAIN_BLOCKED, ADMIN);
        verify(reviewQueueService).resolveOpen(another, ReviewResolution.DOMAIN_BLOCKED, ADMIN);
        verify(reviewQueueService).resolveOpen(campaign, ReviewResolution.DOMAIN_BLOCKED, ADMIN);
        verify(reviewQueueService, never()).resolveOpen(eq(elsewhere), any(), any());
    }

    @Test
    void trustingTheDomainRestoresALinkHeldForASignInForm() {
        final var url = blocked(88L, "https://login.verniqindexone.com/login", BlockReason.SIGN_IN_FORM, null);
        when(linkCheckService.check("https://login.verniqindexone.com/login")).thenReturn(ALLOWED);

        moderationService.resolveReview(88L, ReviewAction.TRUST_DOMAIN, null, ADMIN, "admin");

        assertThat(url).extracting(Url::isActive, Url::getBlockReason).containsExactly(true, null);
    }

    @Test
    void anOwnedLinkWithASignInFormIsHeldWithAnOpenReview() {
        final var alice = user(1L, "alice@example.com");
        final var url = link(100L, "https://verniqindexone.com/cache-trash/", alice);
        final var evidence = "a sign-in field (" + "identificacion".repeat(20) + ")";
        final var steps = new ArrayList<String>();
        doAnswer(invocation -> {
            steps.add("flag active=" + invocation.<Url>getArgument(0).isActive() + " transaction=" + (inTransaction ? savedPerTransaction.size() : 0));
            return null;
        }).when(reviewQueueService).flag(any(Url.class), anyList());
        when(linkReviewRepository.existsByUrl_IdAndResolvedAtIsNullAndSystemFlaggedTrueAndNoticeFalse(100L)).thenAnswer(invocation -> {
            steps.add("open review read transaction=" + (inTransaction ? savedPerTransaction.size() : 0));
            return true;
        });
        final var eviction = ArgumentCaptor.forClass(Runnable.class);

        assertThat(moderationService.holdOwnedLinkForSignInForm(100L, "https://verniqindexone.com/cache-trash/", evidence,
                ReviewReasons.SIGN_IN_FORM_NEW_ACCOUNT)).isTrue();

        verify(reviewQueueService).flag(url, List.of(ReviewReasons.SIGN_IN_FORM_NEW_ACCOUNT));
        assertThat(steps).containsExactly("flag active=true transaction=1", "open review read transaction=1");
        assertThat(url).extracting(Url::isActive, Url::getBlockReason, Url::isWarningPage).containsExactly(false, BlockReason.SIGN_IN_FORM, false);
        assertThat(url.getBlockDetail()).hasSize(255).startsWith("a sign-in field (identificacion").endsWith("...");
        assertThat(url.getBlockedAt()).isNotNull();
        assertThat(savedPerTransaction).filteredOn(saved -> !saved.isEmpty()).containsExactly(List.of(100L));
        verify(taskScheduler).schedule(eviction.capture(), any(Instant.class));
        verify(cache).evict("s100");
        eviction.getValue().run();
        verify(cache, times(2)).evict("s100");
        verify(userRepository, never()).recordLinkBlocked(anyLong(), any(LocalDateTime.class));
        verify(reviewQueueService, never()).resolveOpen(any(Url.class), any(ReviewResolution.class), anyString());
        verify(eventPublisher, never()).publishEvent(any(AdminAlertEvent.class));
        verifyNoInteractions(sendingEmailService, auditLogService);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void anOwnedLinkIsNotHeldWhenNoReviewOpens() {
        final var url = link(101L, "https://verniqindexone.com/cache-trash/", user(1L, "alice@example.com"));

        assertThat(moderationService.holdOwnedLinkForSignInForm(101L, "https://verniqindexone.com/cache-trash/", "a password field",
                ReviewReasons.SIGN_IN_FORM_NEW_ACCOUNT)).isFalse();

        verify(reviewQueueService).flag(url, List.of(ReviewReasons.SIGN_IN_FORM_NEW_ACCOUNT));
        verify(linkReviewRepository).existsByUrl_IdAndResolvedAtIsNullAndSystemFlaggedTrueAndNoticeFalse(101L);
        assertThat(url).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail, Url::getBlockedAt).containsExactly(true, null, null, null);
        verify(urlRepository, never()).save(any(Url.class));
        verifyNoInteractions(cache, taskScheduler);
    }

    @Test
    void aRepointedOwnedLinkIsNotHeld() {
        final var url = link(102L, "https://verniqindexone.com/new", user(1L, "alice@example.com"));

        assertThat(moderationService.holdOwnedLinkForSignInForm(102L, "https://verniqindexone.com/old", "a password field",
                ReviewReasons.SIGN_IN_FORM_NEW_ACCOUNT)).isFalse();

        assertThat(url).extracting(Url::isActive, Url::getBlockReason).containsExactly(true, null);
        verify(urlRepository, never()).save(any(Url.class));
        verifyNoInteractions(reviewQueueService, linkReviewRepository, cache);
    }

    @Test
    void anInactiveOrBlockedOwnedLinkIsNotHeld() {
        final var alice = user(1L, "alice@example.com");
        final var reason = ReviewReasons.SIGN_IN_FORM_NEW_ACCOUNT;
        link(103L, "https://a.example/login", alice).setActive(false);
        blocked(104L, "https://b.example/login", BlockReason.ADMIN, alice);
        blocked(105L, "https://c.example/login", BlockReason.SIGN_IN_FORM, alice);
        link(106L, "https://d.example/login", alice).setThreatType(ThreatType.MALWARE);

        assertThat(moderationService.holdOwnedLinkForSignInForm(103L, "https://a.example/login", "a password field", reason)).isFalse();
        assertThat(moderationService.holdOwnedLinkForSignInForm(104L, "https://b.example/login", "a password field", reason)).isFalse();
        assertThat(moderationService.holdOwnedLinkForSignInForm(105L, "https://c.example/login", "a password field", reason)).isFalse();
        assertThat(moderationService.holdOwnedLinkForSignInForm(106L, "https://d.example/login", "a password field", reason)).isFalse();
        assertThat(moderationService.holdOwnedLinkForSignInForm(107L, "https://e.example/login", "a password field", reason)).isFalse();

        assertThat(links.get(104L)).extracting(Url::getBlockReason, Url::getBlockDetail).containsExactly(BlockReason.ADMIN, "detail");
        assertThat(links.get(106L).isActive()).isTrue();
        verify(urlRepository, never()).save(any(Url.class));
        verifyNoInteractions(reviewQueueService, linkReviewRepository, cache);
    }

    @Test
    void aLinkWithoutAnOwnerIsNotHeldAsAnAccountsLink() {
        final var url = flaggedLink(108L, "https://verniqindexone.com/cache-trash/");

        assertThat(moderationService.holdOwnedLinkForSignInForm(108L, "https://verniqindexone.com/cache-trash/", "a password field",
                ReviewReasons.SIGN_IN_FORM_NEW_ACCOUNT)).isFalse();

        assertThat(url.isActive()).isTrue();
        verifyNoInteractions(reviewQueueService, linkReviewRepository, cache);
    }

    @Test
    void blockingAnOwnedHoldFromTheQueueEmailsTheOwnerOnce() {
        final var alice = user(1L, "alice@example.com");
        final var url = blocked(110L, "https://verniqindexone.com/cache-trash/", BlockReason.SIGN_IN_FORM, alice);

        moderationService.resolveReview(110L, ReviewAction.BLOCK_LINK, null, ADMIN, "admin");

        assertThat(url).extracting(Url::isActive, Url::getBlockReason).containsExactly(false, BlockReason.ADMIN);
        assertThat(url.getBlockedAt()).isAfter(BLOCKED_AT);
        verify(userRepository).recordLinkBlocked(1L, url.getBlockedAt());
        verify(sendingEmailService).sendEmailUrlBlocked(alice, url);
        verifyNoMoreInteractions(sendingEmailService);
        verify(reviewQueueService).resolveOpen(url, ReviewResolution.LINK_BLOCKED, ADMIN);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void blockingAnOwnedHoldInBulkWithTheOwnersOtherLinkSendsOneEmail() {
        final var alice = user(1L, "alice@example.com");
        final var active = link(111L, "https://example.org/a", alice);
        final var held = blocked(112L, "https://verniqindexone.com/cache-trash/", BlockReason.SIGN_IN_FORM, alice);
        openReviews(111L, 112L);

        final var result = moderationService.resolveReviews(List.of(111L, 112L), ReviewAction.BLOCK_LINK, ADMIN, "admin");

        assertThat(result.resolved()).containsExactly(111L, 112L);
        assertThat(held.getBlockReason()).isEqualTo(BlockReason.ADMIN);
        verify(sendingEmailService).sendEmailUrlsBlocked(alice, List.of(active, held));
        verifyNoMoreInteractions(sendingEmailService);
    }

    @Test
    void aPlainBlockOfAnOwnedHoldEmailsTheOwnerOnce() {
        final var alice = user(1L, "alice@example.com");
        final var url = blocked(113L, "https://verniqindexone.com/cache-trash/", BlockReason.SIGN_IN_FORM, alice);

        moderationService.blockLink(113L, BlockReason.ADMIN, "phishing", ADMIN, "mcp");

        assertThat(url).extracting(Url::getBlockReason, Url::getBlockDetail).containsExactly(BlockReason.ADMIN, "phishing");
        verify(userRepository).recordLinkBlocked(1L, url.getBlockedAt());
        verify(sendingEmailService).sendEmailUrlBlocked(alice, url);
        verifyNoMoreInteractions(sendingEmailService);
    }

    @Test
    void aDomainBlockConvertingAnOwnedHoldEmailsTheOwner() {
        final var alice = user(1L, "alice@example.com");
        final var bob = user(2L, "bob@example.com");
        final var aliceActive = link(120L, "https://verniqindexone.com/a", alice);
        final var aliceHeld = blocked(121L, "https://verniqindexone.com/cache-trash/", BlockReason.SIGN_IN_FORM, alice);
        final var bobHeld = blocked(122L, "https://login.verniqindexone.com/acceso", BlockReason.SIGN_IN_FORM, bob);
        final var anonymousHeld = blocked(123L, "https://verniqindexone.com/b", BlockReason.SIGN_IN_FORM, null);

        moderationService.resolveReview(121L, ReviewAction.BLOCK_DOMAIN, null, ADMIN, "admin");

        assertThat(List.of(aliceActive, aliceHeld, bobHeld, anonymousHeld))
                .allSatisfy(url -> assertThat(url.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE));
        verify(userRepository).recordLinkBlocked(2L, bobHeld.getBlockedAt());
        verify(sendingEmailService).sendEmailUrlsBlocked(alice, List.of(aliceActive, aliceHeld));
        verify(sendingEmailService).sendEmailUrlBlocked(bob, bobHeld);
        verifyNoMoreInteractions(sendingEmailService);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aBulkDomainBlockConvertingOwnedHoldsEmailsEachOwnerOnce() {
        final var alice = user(1L, "alice@example.com");
        final var bob = user(2L, "bob@example.com");
        final var aliceActive = link(130L, "https://omaehhm.com/a", alice);
        final var aliceHeld = blocked(131L, "https://qq.omaehhm.com/login", BlockReason.SIGN_IN_FORM, alice);
        final var aliceOtherHeld = blocked(132L, "https://fvvxctw.com/login", BlockReason.SIGN_IN_FORM, alice);
        final var bobHeld = blocked(133L, "https://fvvxctw.com/acceso", BlockReason.SIGN_IN_FORM, bob);

        final var result = moderationService.blockDomains(List.of("omaehhm.com", "fvvxctw.com"), "Phishing", ADMIN, "admin-bulk");

        assertThat(result).extracting(DomainBulkBlockResponse::linksDeactivated, DomainBulkBlockResponse::heldLinksConverted).containsExactly(1, 3);
        verify(userRepository).recordLinkBlocked(2L, bobHeld.getBlockedAt());
        verify(sendingEmailService).sendEmailUrlsBlocked(alice, List.of(aliceActive, aliceHeld, aliceOtherHeld));
        verify(sendingEmailService).sendEmailUrlBlocked(bob, bobHeld);
        verifyNoMoreInteractions(sendingEmailService);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void looksFineOnAnOwnedHoldReactivatesWithoutEmail() {
        final var url = blocked(140L, "https://verniqindexone.com/cache-trash/", BlockReason.SIGN_IN_FORM, user(1L, "alice@example.com"));

        moderationService.resolveReview(140L, ReviewAction.OK, null, ADMIN, "admin");

        assertThat(url).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail, Url::getBlockedAt).containsExactly(true, null, null, null);
        verify(reviewQueueService).resolveOpen(url, ReviewResolution.OK, ADMIN);
        verify(userRepository, never()).recordLinkBlocked(anyLong(), any(LocalDateTime.class));
        verifyNoInteractions(sendingEmailService);
    }

    @Test
    void holdingSendsNoDiscordLineAndNoEmail() {
        final var url = link(31L, "https://ll.omaehhm.com/wqamhcsom/?r=1&t=2", null);

        assertThat(moderationService.holdForCampaign(31L, CAMPAIGN_ID, "/wqamhcsom?r&t")).isTrue();

        assertThat(url.isActive()).isFalse();
        assertThat(url.getBlockReason()).isEqualTo(BlockReason.CAMPAIGN);
        assertThat(url.getBlockDetail()).isEqualTo("/wqamhcsom?r&t");
        assertThat(url.getBlockedAt()).isNotNull();
        verify(cache).evict("s31");
        verify(taskScheduler).schedule(any(Runnable.class), any(Instant.class));
        verify(reviewQueueService, never()).resolveOpen(any(Url.class), any(ReviewResolution.class), anyString());
        verifyNoInteractions(sendingEmailService, eventPublisher, auditLogService);
        verify(campaignRepository).findForHold(CAMPAIGN_ID);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aHeldLinkKeepsItsOpenReviewThroughTheHoldAndTheRestore() {
        final var url = link(37L, "https://ll.omaehhm.com/wqamhcsom/?r=1&t=2", null);
        when(linkCheckService.check("https://ll.omaehhm.com/wqamhcsom/?r=1&t=2")).thenReturn(ALLOWED);

        assertThat(moderationService.holdForCampaign(37L, CAMPAIGN_ID, "/wqamhcsom?r&t")).isTrue();
        assertThat(moderationService.restoreCampaignHolds(List.of(37L))).isEqualTo(1);

        assertThat(url).extracting(Url::isActive, Url::getBlockReason).containsExactly(true, null);
        verify(reviewQueueService, never()).resolveOpen(any(Url.class), any(ReviewResolution.class), anyString());
    }

    @Test
    void aHoldForAShapeThatWasJustAllowedHoldsNothing() {
        final var url = link(36L, "https://ll.omaehhm.com/wqamhcsom/?r=1&t=2", null);
        doAnswer(invocation -> {
            if (!inTransaction) {
                outOfPlace.add("campaign read for a hold outside the hold's transaction");
            }
            return Optional.of(Campaign.builder().id(CAMPAIGN_ID).status(CampaignStatus.ALLOWED).build());
        }).when(campaignRepository).findForHold(CAMPAIGN_ID);

        assertThat(moderationService.holdForCampaign(36L, CAMPAIGN_ID, "/wqamhcsom?r&t")).isFalse();
        assertThat(moderationService.holdForCampaign(36L, 99L, "/wqamhcsom?r&t")).isFalse();

        assertThat(url.isActive()).isTrue();
        assertThat(url.getBlockReason()).isNull();
        verify(urlRepository, never()).save(any(Url.class));
        verifyNoInteractions(cache, reviewQueueService);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void holdingSkipsAnAlreadyBlockedLink() {
        final var url = blocked(32L, "https://ll.omaehhm.com/wqamhcsom/?r=1&t=2", BlockReason.BLOCKLIST, null);
        url.setBlockDetail("HaGeZi TIF medium");

        assertThat(moderationService.holdForCampaign(32L, CAMPAIGN_ID, "/wqamhcsom?r&t")).isFalse();

        assertThat(url.getBlockReason()).isEqualTo(BlockReason.BLOCKLIST);
        assertThat(url.getBlockDetail()).isEqualTo("HaGeZi TIF medium");
        verify(urlRepository, never()).save(any(Url.class));
        verifyNoInteractions(cache, reviewQueueService, sendingEmailService, eventPublisher);
    }

    @Test
    void holdingSkipsALinkWithAnOwnerOrOneThatIsOff() {
        final var owned = link(33L, "https://ll.omaehhm.com/wqamhcsom/?r=1&t=2", user(1L, "alice@example.com"));
        final var off = link(34L, "https://ll.omaehhm.com/wqamhcsom/?r=2&t=2", null);
        off.setActive(false);

        assertThat(moderationService.holdForCampaign(33L, CAMPAIGN_ID, "/wqamhcsom?r&t")).isFalse();
        assertThat(moderationService.holdForCampaign(34L, CAMPAIGN_ID, "/wqamhcsom?r&t")).isFalse();
        assertThat(moderationService.holdForCampaign(35L, CAMPAIGN_ID, "/wqamhcsom?r&t")).isFalse();

        assertThat(owned.getBlockReason()).isNull();
        assertThat(off.getBlockReason()).isNull();
        verify(urlRepository, never()).save(any(Url.class));
    }

    @Test
    void blockingALinkDisablesItEvictsItTellsTheOwnerAndClosesItsReview() {
        final var owner = user(1L, "alice@example.com");
        final var url = link(30L, "https://example.org/x", owner);

        final var response = moderationService.blockLink(30L, BlockReason.ADMIN, "reported by a visitor", ADMIN, "admin");

        assertThat(response.status()).isEqualTo("BLOCKED");
        assertThat(response.active()).isFalse();
        assertThat(url.getBlockReason()).isEqualTo(BlockReason.ADMIN);
        assertThat(url.getBlockDetail()).isEqualTo("reported by a visitor");
        assertThat(url.getBlockedAt()).isNotNull();
        verify(cache).evict("s30");
        verify(reviewQueueService).resolveOpen(url, ReviewResolution.LINK_BLOCKED, ADMIN);
        verify(sendingEmailService).sendEmailUrlBlocked(owner, url);
        verifyNoMoreInteractions(sendingEmailService);
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_LINK, "Url", "30", "reason: ADMIN, detail: reported by a visitor, links: 1, via: admin");
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void blockingAnOwnedLinkRecordsWhenTheOwnersLinkWasLastBlocked() {
        final var url = link(30L, "https://example.org/x", user(1L, "alice@example.com"));

        moderationService.blockLink(30L, BlockReason.BLOCKLIST, "phishing list", "system", "nightly");

        verify(userRepository).recordLinkBlocked(1L, url.getBlockedAt());
    }

    @Test
    void blockingALinkWithoutAnAccountRecordsNoOwner() {
        link(30L, "https://example.org/x", null);

        moderationService.blockLink(30L, BlockReason.ADMIN, null, ADMIN, "admin");

        verify(userRepository, never()).recordLinkBlocked(anyLong(), any());
    }

    @Test
    void aBlockDetailLongerThanItsColumnIsShortenedSoTheBlockStillGoesThrough() {
        final var url = link(30L, "https://example.org/x", null);
        final var detail = "reported by a visitor: " + "x".repeat(300);

        final var response = moderationService.blockLink(30L, BlockReason.ADMIN, detail, ADMIN, "mcp");

        assertThat(response.active()).isFalse();
        assertThat(url.getBlockDetail()).hasSize(255).startsWith("reported by a visitor: xxx").endsWith("...");
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_LINK, "Url", "30", "reason: ADMIN, detail: " + detail + ", links: 1, via: mcp");
    }

    @Test
    void aRuleReasonLongerThanItsColumnIsShortenedSoTheRuleStillSaves() {
        final var reason = "phishing wave: " + "y".repeat(300);

        moderationService.blockDomain("jofogas.cards", reason, ADMIN, "mcp", null);
        moderationService.allowDomain("example.org", reason, ADMIN, "mcp");

        assertThat(rules.values()).allSatisfy(rule ->
                assertThat(rule.getReason()).hasSize(255).startsWith("phishing wave: yyy").endsWith("..."));
        assertThat(rules).containsOnlyKeys("jofogas.cards", "example.org");
    }

    @Test
    void aSafeBrowsingBlockTellsTheOwnerWithTheMalwareEmail() {
        final var owner = user(1L, "alice@example.com");
        final var url = link(30L, "https://example.org/x", owner);

        moderationService.blockLink(30L, BlockReason.SAFE_BROWSING, "SOCIAL_ENGINEERING", "system", "nightly");

        verify(sendingEmailService).sendEmailUrlMalwareDetected(owner, url, "SOCIAL_ENGINEERING");
        verifyNoMoreInteractions(sendingEmailService);
    }

    @Test
    void aSafeBrowsingBlockWithoutADetailNeverMakesUpAThreatTypeForTheOwner() {
        final var owner = user(1L, "alice@example.com");
        final var url = link(30L, "https://example.org/x", owner);

        moderationService.blockLink(30L, BlockReason.SAFE_BROWSING, null, "system", "nightly");

        verify(sendingEmailService).sendEmailUrlMalwareDetected(owner, url, null);
        verifyNoMoreInteractions(sendingEmailService);
    }

    @Test
    void aSafeBrowsingDetailTooLongForItsColumnKeepsWholeUrlsAndSaysHowManyMore() {
        final var url = link(30L, "https://example.org/x", user(1L, "alice@example.com"));
        final var threats = IntStream.range(0, 10).mapToObj(index -> "https://threat-" + index + ".example/" + "p".repeat(20)).toList();

        moderationService.blockLink(30L, BlockReason.SAFE_BROWSING, String.join(", ", threats), "system", "nightly");

        assertThat(url.getBlockDetail()).isEqualTo(String.join(", ", threats.subList(0, 5)) + ", and 5 more");
        verify(sendingEmailService).sendEmailUrlMalwareDetected(any(), eq(url), eq(url.getBlockDetail()));
    }

    @Test
    void aSingleSafeBrowsingUrlTooLongForItsColumnIsStoredAsItsHost() {
        final var url = link(30L, "https://example.org/x", user(1L, "alice@example.com"));

        moderationService.blockLink(30L, BlockReason.SAFE_BROWSING, "https://phish.example/" + "a".repeat(400), "system", "nightly");

        assertThat(url.getBlockDetail()).isEqualTo("phish.example");
    }

    @Test
    void aSafeBrowsingBlockMarksTheLinkAsMalwareInTheSameTransaction() {
        final var url = link(30L, "https://example.org/x", user(1L, "alice@example.com"));

        moderationService.blockLink(30L, BlockReason.SAFE_BROWSING, "https://example.org/x", "system", "nightly");

        assertThat(url.isActive()).isFalse();
        assertThat(url.getBlockReason()).isEqualTo(BlockReason.SAFE_BROWSING);
        assertThat(url.getThreatType()).isEqualTo(cc.hrva.urlshortener.model.enums.ThreatType.MALWARE);
        assertThat(url.getBlockDetail()).isEqualTo("https://example.org/x");
        assertThat(url.getBlockedAt()).isNotNull();
        assertThat(savedPerTransaction).filteredOn(saved -> !saved.isEmpty()).containsExactly(List.of(30L));
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void onlyASafeBrowsingBlockSetsAThreatType() {
        final var url = link(30L, "https://example.org/x", user(1L, "alice@example.com"));

        moderationService.blockLink(30L, BlockReason.BLOCKLIST, "URLhaus", "system", "nightly");

        assertThat(url.getBlockReason()).isEqualTo(BlockReason.BLOCKLIST);
        assertThat(url.getThreatType()).isNull();
    }

    @Test
    void blockingAnAlreadyBlockedLinkChangesNothingAndSendsNoSecondEmail() {
        final var owner = user(1L, "alice@example.com");
        final var url = blocked(30L, "https://example.org/x", BlockReason.BLOCKLIST, owner);

        final var response = moderationService.blockLink(30L, BlockReason.ADMIN, "again", ADMIN, "admin");

        assertThat(response.status()).isEqualTo("BLOCKED");
        assertThat(url.getBlockReason()).isEqualTo(BlockReason.BLOCKLIST);
        assertThat(url.getBlockDetail()).isEqualTo("URLhaus");
        assertThat(url.getBlockedAt()).isEqualTo(BLOCKED_AT);
        verify(urlRepository, never()).save(any());
        verifyNoInteractions(sendingEmailService, cache);
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_LINK, "Url", "30", "reason: ADMIN, detail: again, links: 0, via: admin");
    }

    @Test
    void aLinkBlockedAsMalwareBeforeBlockReasonsExistedCountsAsBlocked() {
        final var url = link(30L, "https://example.org/x", user(1L, "alice@example.com"));
        url.setActive(false);
        url.setThreatType(cc.hrva.urlshortener.model.enums.ThreatType.MALWARE);

        moderationService.blockLink(30L, BlockReason.BLOCKLIST, "URLhaus", "system", "click");

        assertThat(url.getBlockReason()).isNull();
        verify(urlRepository, never()).save(any());
        verifyNoInteractions(sendingEmailService);
    }

    @Test
    void blockingALinkTheOwnerSwitchedOffStillMarksItBlocked() {
        final var url = link(30L, "https://example.org/x", user(1L, "alice@example.com"));
        url.setActive(false);

        moderationService.blockLink(30L, BlockReason.ADMIN, null, ADMIN, "admin");

        assertThat(url.getBlockReason()).isEqualTo(BlockReason.ADMIN);
        assertThat(url.getBlockedAt()).isNotNull();
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_LINK, "Url", "30", "reason: ADMIN, links: 1, via: admin");
    }

    @Test
    void anAnonymousLinkIsBlockedWithoutAnEmail() {
        final var url = link(30L, "https://example.org/x", null);

        moderationService.blockLink(30L, BlockReason.BLOCKLIST, "URLhaus", "system", "click");

        assertThat(url.getBlockReason()).isEqualTo(BlockReason.BLOCKLIST);
        verifyNoInteractions(sendingEmailService);
    }

    @Test
    void anAutomaticBlockAlertsTheAdminWithTheDestinationHostAndTheReason() {
        link(30L, "https://login-paypa1.top/verify?account=alice@example.com", null);

        moderationService.blockLink(30L, BlockReason.BLOCKLIST, "HaGeZi TIF medium", "system", "click");

        verify(eventPublisher).publishEvent(new AdminAlertEvent.LinkBlocked(
                new AlertedLink(30L, "s30", "login-paypa1.top", null, null), BlockReason.BLOCKLIST, "HaGeZi TIF medium"));
    }

    @Test
    void anAutomaticBlockAlertNamesTheOwnerById() {
        link(30L, "https://example.org/x", user(7L, "alice@example.com"));

        moderationService.blockLink(30L, BlockReason.SAFE_BROWSING, "SOCIAL_ENGINEERING", "system", "nightly");

        verify(eventPublisher).publishEvent(new AdminAlertEvent.LinkBlocked(
                new AlertedLink(30L, "s30", "example.org", 7L, null), BlockReason.SAFE_BROWSING, "SOCIAL_ENGINEERING"));
    }

    @Test
    void anAdminBlockingALinkOrADomainFromTheDashboardOrMcpSendsNoAlert() {
        link(30L, "https://example.org/x", null);
        link(31L, "https://example.net/y", user(7L, "alice@example.com"));
        link(32L, "https://jofogas.cards/login", null);
        link(33L, "https://njuskaio.cam/login", null);

        moderationService.blockLink(30L, BlockReason.ADMIN, null, ADMIN, "admin");
        moderationService.blockLink(31L, BlockReason.ADMIN, "phishing", ADMIN, "mcp");
        moderationService.blockDomain("jofogas.cards", "phishing wave", ADMIN, "mcp", 50);
        moderationService.createDomainRule(new DomainRuleDto("njuskaio.cam", DomainRuleType.BLOCK, null), ADMIN, "admin");

        assertThat(links.values()).allSatisfy(url -> assertThat(url.isActive()).isFalse());
        verify(eventPublisher, never()).publishEvent(any(AdminAlertEvent.class));
    }

    @Test
    void anAdminBlockingTheLinkFromTheReviewQueueSendsNoAlert() {
        link(30L, "https://example.org/x", null);

        moderationService.resolveReview(30L, ReviewAction.BLOCK_LINK, null, ADMIN, "admin");

        assertThat(links.get(30L).getBlockReason()).isEqualTo(BlockReason.ADMIN);
        verify(eventPublisher, never()).publishEvent(any(AdminAlertEvent.class));
    }

    @Test
    void anAdminBlockingALinkWithoutAnAccountIsAnnounced() {
        link(906L, "https://rover.usercontinue.help/uJWcXPLSnB", null);
        link(907L, "https://rover.usercontinue.help/other", null);
        link(908L, "https://rover.usercontinue.help/bulk", null);
        openReviews(908L);

        moderationService.blockLink(906L, BlockReason.ADMIN, null, ADMIN, "admin");
        moderationService.resolveReview(907L, ReviewAction.BLOCK_LINK, null, ADMIN, "admin");
        moderationService.resolveReviews(List.of(908L), ReviewAction.BLOCK_LINK, ADMIN, "admin");

        verify(eventPublisher).publishEvent(new LinkBlockedByAdmin(906L, "https://rover.usercontinue.help/uJWcXPLSnB"));
        verify(eventPublisher).publishEvent(new LinkBlockedByAdmin(907L, "https://rover.usercontinue.help/other"));
        verify(eventPublisher).publishEvent(new LinkBlockedByAdmin(908L, "https://rover.usercontinue.help/bulk"));
    }

    @Test
    void anAdminBlockingAHeldLinkIsAnnounced() {
        held(906L, "https://rover.usercontinue.help/a");
        held(907L, "https://rover.usercontinue.help/b");

        moderationService.blockLink(906L, BlockReason.ADMIN, null, ADMIN, "admin");
        moderationService.resolveReview(907L, ReviewAction.BLOCK_LINK, null, ADMIN, "admin");

        verify(eventPublisher).publishEvent(new LinkBlockedByAdmin(906L, "https://rover.usercontinue.help/a"));
        verify(eventPublisher).publishEvent(new LinkBlockedByAdmin(907L, "https://rover.usercontinue.help/b"));
    }

    @Test
    void aBlockIsAuditedWhenItsAnnouncementIsRefused() {
        link(906L, "https://rover.usercontinue.help/a", null);
        doThrow(new TaskRejectedException("shutting down")).when(eventPublisher).publishEvent(any(LinkBlockedByAdmin.class));

        moderationService.blockLink(906L, BlockReason.ADMIN, null, ADMIN, "admin");

        verify(auditLogService).log(eq(ADMIN), eq(AuditAction.BLOCK_LINK), anyString(), eq("906"), anyString());
    }

    @Test
    void onlyAnAdminsOwnBlockOfALinkWithoutAnAccountIsAnnounced() {
        link(30L, "https://example.org/owned", user(7L, "alice@example.com"));
        link(31L, "https://example.org/automatic", null);
        link(32L, "https://jofogas.cards/login", null);
        blocked(33L, "https://example.org/already", BlockReason.BLOCKLIST, null);
        link(34L, "https://example.org/campaign", null);

        moderationService.blockLink(30L, BlockReason.ADMIN, null, ADMIN, "admin");
        moderationService.blockLink(31L, BlockReason.BLOCKLIST, "URLhaus", "system", "nightly");
        moderationService.blockDomain("jofogas.cards", "phishing wave", ADMIN, "admin", 50);
        moderationService.blockLink(33L, BlockReason.ADMIN, "again", ADMIN, "admin");
        moderationService.holdForCampaign(34L, CAMPAIGN_ID, "/wqamhcsom?r&t");

        verify(eventPublisher, never()).publishEvent(any(LinkBlockedByAdmin.class));
    }

    @Test
    void onlyTheAutomaticOfTwoBlocksAlerts() {
        link(30L, "https://login-paypa1.top/verify", null);
        link(31L, "https://example.org/x", null);

        moderationService.blockLink(30L, BlockReason.SAFE_BROWSING, "SOCIAL_ENGINEERING", "system", "nightly");
        moderationService.blockLink(31L, BlockReason.ADMIN, null, ADMIN, "admin");

        verify(eventPublisher).publishEvent(new AdminAlertEvent.LinkBlocked(
                new AlertedLink(30L, "s30", "login-paypa1.top", null, null), BlockReason.SAFE_BROWSING, "SOCIAL_ENGINEERING"));
        verify(eventPublisher, times(1)).publishEvent(any(AdminAlertEvent.class));
    }

    @Test
    void blockingAnAlreadyBlockedLinkSendsNoAlert() {
        blocked(30L, "https://example.org/x", BlockReason.BLOCKLIST, null);

        moderationService.blockLink(30L, BlockReason.ADMIN, "again", ADMIN, "admin");

        verify(eventPublisher, never()).publishEvent(any(AdminAlertEvent.class));
    }

    @Test
    void blockingAUserSendsNoAlertPerLink() {
        final var scammer = user(5L, "scammer@example.com");
        when(userRepository.findById(5L)).thenReturn(Optional.of(scammer));
        link(40L, "https://a.example/", scammer);

        moderationService.blockUser(5L, ADMIN, "admin", null);

        verify(eventPublisher, never()).publishEvent(any(AdminAlertEvent.class));
    }

    @Test
    void blockingAnUnknownLinkIsNotFound() {
        assertThatThrownBy(() -> moderationService.blockLink(404L, BlockReason.ADMIN, null, ADMIN, "admin"))
                .isInstanceOf(UrlNotFoundException.class);
        verifyNoInteractions(auditLogService);
    }

    @Test
    void blockingAUserDeactivatesTheAccountAndBlocksEveryActiveLinkItOwns() {
        final var scammer = user(5L, "scammer@example.com");
        when(userRepository.findById(5L)).thenReturn(Optional.of(scammer));
        final var first = link(40L, "https://a.example/", scammer);
        final var second = link(41L, "https://b.example/", scammer);
        final var switchedOff = link(42L, "https://c.example/", scammer);
        switchedOff.setActive(false);
        final var someoneElses = link(43L, "https://d.example/", user(6L, "bob@example.com"));

        final var blocked = moderationService.blockUser(5L, ADMIN, "admin", null);

        assertThat(blocked).isEqualTo(2);
        verify(userService).deactivate(scammer);
        assertThat(List.of(first, second)).allSatisfy(url -> {
            assertThat(url.isActive()).isFalse();
            assertThat(url.getBlockReason()).isEqualTo(BlockReason.USER_BLOCKED);
            assertThat(url.getBlockedAt()).isNotNull();
            verify(cache).evict(url.getShortUrl());
            verify(reviewQueueService).resolveOpen(url, ReviewResolution.USER_BLOCKED, ADMIN);
        });
        assertThat(switchedOff.getBlockReason()).isNull();
        assertThat(someoneElses.isActive()).isTrue();
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_USER, "User", "5", "links: 2, via: admin");
        verifyNoMoreInteractions(auditLogService);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void blockingAUserWithThreeLinksSendsOnlyTheAccountDeactivatedEmail() {
        final var scammer = user(5L, "scammer@example.com");
        when(userRepository.findById(5L)).thenReturn(Optional.of(scammer));
        doAnswer(invocation -> {
            sendingEmailService.sendEmailAccountDeactivated(invocation.getArgument(0));
            return null;
        }).when(userService).deactivate(scammer);
        link(40L, "https://a.example/", scammer);
        link(41L, "https://b.example/", scammer);
        link(42L, "https://c.example/", scammer);

        assertThat(moderationService.blockUser(5L, ADMIN, "admin", null)).isEqualTo(3);

        verify(sendingEmailService, times(1)).sendEmailAccountDeactivated(scammer);
        verifyNoMoreInteractions(sendingEmailService);
    }

    @Test
    void blockingAUserTurnsTheirSignInHoldIntoAnAdminBlock() {
        final var scammer = user(5L, "scammer@example.com");
        when(userRepository.findById(5L)).thenReturn(Optional.of(scammer));
        doAnswer(invocation -> {
            sendingEmailService.sendEmailAccountDeactivated(invocation.getArgument(0));
            return null;
        }).when(userService).deactivate(scammer);
        final var active = link(40L, "https://a.example/", scammer);
        final var held = blocked(41L, "https://verniqindexone.com/cache-trash/", BlockReason.SIGN_IN_FORM, scammer);
        final var someoneElsesHold = blocked(42L, "https://verniqindexone.com/acceso", BlockReason.SIGN_IN_FORM, user(6L, "bob@example.com"));
        final var evictions = ArgumentCaptor.forClass(Runnable.class);

        assertThat(moderationService.blockUser(5L, ADMIN, "admin", null)).isEqualTo(1);

        assertThat(active.getBlockReason()).isEqualTo(BlockReason.USER_BLOCKED);
        assertThat(held).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail).containsExactly(false, BlockReason.ADMIN, null);
        assertThat(held.getBlockedAt()).isAfter(BLOCKED_AT);
        verify(userRepository, atLeastOnce()).recordLinkBlocked(5L, held.getBlockedAt());
        verify(reviewQueueService).resolveOpen(held, ReviewResolution.USER_BLOCKED, ADMIN);
        verify(taskScheduler, times(2)).schedule(evictions.capture(), any(Instant.class));
        evictions.getAllValues().forEach(Runnable::run);
        verify(cache, times(2)).evict("s41");
        assertThat(someoneElsesHold.getBlockReason()).isEqualTo(BlockReason.SIGN_IN_FORM);
        verify(sendingEmailService).sendEmailAccountDeactivated(scammer);
        verifyNoMoreInteractions(sendingEmailService);
        verify(eventPublisher, never()).publishEvent(any(AdminAlertEvent.class));
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_USER, "User", "5", "held links: 1, links: 1, via: admin");
        assertThat(savedPerTransaction).filteredOn(saved -> !saved.isEmpty()).containsExactly(List.of(40L), List.of(41L));
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void unblockingTheUserDoesNotBringTheFormerHoldBack() {
        final var scammer = user(5L, "scammer@example.com");
        when(userRepository.findById(5L)).thenReturn(Optional.of(scammer));
        final var active = link(40L, "https://a.example/", scammer);
        final var held = blocked(41L, "https://verniqindexone.com/cache-trash/", BlockReason.SIGN_IN_FORM, scammer);

        moderationService.resolveReview(41L, ReviewAction.BLOCK_USER, null, ADMIN, "admin");
        moderationService.reactivateUser(5L, ADMIN, "admin");

        assertThat(active).extracting(Url::isActive, Url::getBlockReason).containsExactly(true, null);
        assertThat(held).extracting(Url::isActive, Url::getBlockReason).containsExactly(false, BlockReason.ADMIN);
        verify(reviewQueueService, atLeastOnce()).resolveOpen(held, ReviewResolution.USER_BLOCKED, ADMIN);
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "41", "action: BLOCK_USER, user: 5, held links: 1, links: 1, via: admin");
        verify(auditLogService).log(ADMIN, AuditAction.REACTIVATE_USER, "User", "5", "links: 1, via: admin");
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aUserBlockStillFinishesWhenTheirHeldLinksCannotBeRead() {
        final var scammer = user(5L, "scammer@example.com");
        when(userRepository.findById(5L)).thenReturn(Optional.of(scammer));
        final var active = link(40L, "https://a.example/", scammer);
        final var held = blocked(41L, "https://verniqindexone.com/cache-trash/", BlockReason.SIGN_IN_FORM, scammer);
        when(urlRepository.findIdsByOwnerAndBlockReason(scammer, BlockReason.SIGN_IN_FORM)).thenThrow(new DataAccessResourceFailureException("database down"));

        assertThat(moderationService.blockUser(5L, ADMIN, "admin", null)).isEqualTo(1);

        assertThat(active.getBlockReason()).isEqualTo(BlockReason.USER_BLOCKED);
        assertThat(held.getBlockReason()).isEqualTo(BlockReason.SIGN_IN_FORM);
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_USER, "User", "5", "links: 1, via: admin");
        verify(scammerSignalService).invalidate();
    }

    @Test
    void aCappedUserBlockRefusesWithoutChangingAnythingWhenMoreLinksWouldBeAffected() {
        final var scammer = user(5L, "scammer@example.com");
        when(userRepository.findById(5L)).thenReturn(Optional.of(scammer));
        link(40L, "https://a.example/", scammer);
        link(41L, "https://b.example/", scammer);

        assertThatThrownBy(() -> moderationService.blockUser(5L, ADMIN, "mcp", 1))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage("This would affect 2 links, more than the 1 allowed here. Use the dashboard.");

        verifyNoInteractions(userService, sendingEmailService, auditLogService, reviewQueueService, cache);
        verify(urlRepository, never()).save(any());
        assertThat(links.values()).allSatisfy(url -> assertThat(url.isActive()).isTrue());
    }

    @Test
    void blockingAnAccountThatIsAlreadyInactiveStillBlocksItsLinksWithoutDeactivatingItAgain() {
        final var dormant = user(5L, "dormant@example.com");
        dormant.setActive(false);
        when(userRepository.findById(5L)).thenReturn(Optional.of(dormant));
        final var url = link(40L, "https://a.example/", dormant);

        assertThat(moderationService.blockUser(5L, ADMIN, "admin", null)).isEqualTo(1);

        verify(userService, never()).deactivate(any());
        assertThat(url.getBlockReason()).isEqualTo(BlockReason.USER_BLOCKED);
    }

    @Test
    void blockingAUserRefreshesThePossibleScammersOnceTheBlockIsSaved() {
        final var user = user(5L, "rhea@gmail.com");
        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        link(40L, "https://a.example/", user);

        moderationService.blockUser(5L, ADMIN, "admin", null);

        final var order = inOrder(userService, urlRepository, scammerSignalService);
        order.verify(userService).deactivate(user);
        order.verify(urlRepository).save(argThat(url -> url.getId() == 40L));
        order.verify(scammerSignalService).invalidate();
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void blockingTheUserFromAReviewRefreshesThePossibleScammers() {
        final var user = user(5L, "rhea@gmail.com");
        link(40L, "https://a.example/", user);

        moderationService.resolveReview(40L, ReviewAction.BLOCK_USER, null, ADMIN, "admin");

        verify(scammerSignalService).invalidate();
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void reactivatingAUserRefreshesThePossibleScammersOnceTheAccountAndLinksAreSaved() {
        final var user = user(5L, "rhea@gmail.com");
        user.setActive(false);
        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        blocked(50L, "https://a.example/", BlockReason.USER_BLOCKED, user);

        moderationService.reactivateUser(5L, ADMIN, "admin");

        final var order = inOrder(userService, urlRepository, scammerSignalService);
        order.verify(userService).reactivate(5L);
        order.verify(urlRepository).save(argThat(url -> url.getId() == 50L));
        order.verify(scammerSignalService).invalidate();
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aRefusedUserBlockLeavesThePossibleScammersAlone() {
        final var admin = user(5L, ADMIN);
        when(userRepository.findById(5L)).thenReturn(Optional.of(admin));
        when(userRepository.existsByIdAndAuthoritiesName(5L, "ROLE_ADMIN")).thenReturn(true);

        assertThatThrownBy(() -> moderationService.blockUser(5L, ADMIN, "admin", null)).isInstanceOf(UrlValidationException.class);

        verifyNoInteractions(scammerSignalService);
    }

    @Test
    void blockingAnUnknownUserIsNotFound() {
        when(userRepository.findById(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> moderationService.blockUser(9L, ADMIN, "admin", null)).isInstanceOf(UserNotFoundException.class);
        assertThatThrownBy(() -> moderationService.reactivateUser(9L, ADMIN, "admin")).isInstanceOf(UserNotFoundException.class);
        verifyNoInteractions(auditLogService);
    }

    @Test
    void reactivatingAUserRestoresOnlyTheLinksBlockedWithTheAccount() {
        final var user = user(5L, "alice@example.com");
        user.setActive(false);
        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        final var first = blocked(50L, "https://a.example/", BlockReason.USER_BLOCKED, user);
        final var second = blocked(51L, "https://b.example/", BlockReason.USER_BLOCKED, user);
        final var byRule = blocked(52L, "https://jofogas.cards/", BlockReason.DOMAIN_RULE, user);

        final var restored = moderationService.reactivateUser(5L, ADMIN, "admin");

        assertThat(restored).isEqualTo(2);
        verify(userService).reactivate(5L);
        assertThat(List.of(first, second)).allSatisfy(url -> {
            assertThat(url.isActive()).isTrue();
            assertThat(url.getBlockReason()).isNull();
            assertThat(url.getBlockDetail()).isNull();
            assertThat(url.getBlockedAt()).isNull();
            verify(cache).evict(url.getShortUrl());
        });
        assertThat(byRule.isActive()).isFalse();
        assertThat(byRule.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
        verify(auditLogService).log(ADMIN, AuditAction.REACTIVATE_USER, "User", "5", "links: 2, via: admin");
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void anAdminAccountIsNotBlockedEvenUnderTheCap() {
        final var admin = user(5L, ADMIN);
        when(userRepository.findById(5L)).thenReturn(Optional.of(admin));
        when(userRepository.existsByIdAndAuthoritiesName(5L, "ROLE_ADMIN")).thenReturn(true);
        final var url = link(40L, "https://a.example/", admin);

        assertThatThrownBy(() -> moderationService.blockUser(5L, ADMIN, "mcp", 0))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage("Admin accounts can't be blocked here.");
        assertThatThrownBy(() -> moderationService.resolveReview(40L, ReviewAction.BLOCK_USER, null, ADMIN, "admin"))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage("Admin accounts can't be blocked here.");

        assertThat(url.isActive()).isTrue();
        verifyNoInteractions(userService, sendingEmailService, auditLogService, reviewQueueService);
        verify(urlRepository, never()).save(any());
    }

    @Test
    void reactivatingAUserLeavesALinkBlockedWhenAnotherActiveLinkHoldsItsAlias() {
        final var user = user(5L, "alice@example.com");
        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        final var clashing = blocked(50L, "https://a.example/", BlockReason.USER_BLOCKED, user);
        clashing.setShortUrl("promo");
        link(51L, "https://legacy.example/", null).setShortUrl("promo");
        final var free = blocked(52L, "https://b.example/", BlockReason.USER_BLOCKED, user);

        assertThat(moderationService.reactivateUser(5L, ADMIN, "admin")).isEqualTo(1);

        assertThat(clashing.isActive()).isFalse();
        assertThat(clashing.getBlockReason()).isEqualTo(BlockReason.USER_BLOCKED);
        verify(cache, never()).evict("promo");
        assertThat(free.isActive()).isTrue();
    }

    @Test
    void trustingADomainLeavesALinkBlockedWhenAnotherActiveLinkHoldsItsAlias() {
        final var clashing = blocked(20L, "https://jofogas.cards/a", BlockReason.BLOCKLIST, null);
        clashing.setShortUrl("promo");
        link(21L, "https://example.org/", null).setShortUrl("promo");
        when(linkCheckService.check(anyString())).thenReturn(ALLOWED);

        moderationService.allowDomain("jofogas.cards", null, ADMIN, "admin");

        assertThat(clashing.isActive()).isFalse();
        assertThat(clashing.getBlockReason()).isEqualTo(BlockReason.BLOCKLIST);
        verify(auditLogService).log(ADMIN, AuditAction.ALLOW_DOMAIN, "Domain", "jofogas.cards", "reviews: 0, links: 0, via: admin");
    }

    @Test
    void lookingFineResolvesTheReviewAsOk() {
        final var url = link(60L, "https://www.jofogas.cards/login", null);

        moderationService.resolveReview(60L, ReviewAction.OK, null, ADMIN, "admin");

        verify(reviewQueueService).resolveOpen(url, ReviewResolution.OK, ADMIN);
        assertThat(url.isActive()).isTrue();
        assertThat(rules).isEmpty();
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "60", "action: OK, links: 0, via: admin");
    }

    @Test
    void okRemovesAReviewWarning() {
        final var url = inReviewWithTheWarningPage(62L, "https://utn.pl/r");

        moderationService.resolveReview(62L, ReviewAction.OK, null, ADMIN, "admin");

        assertThat(url).extracting(Url::isActive, Url::isWarningPage, Url::isWarningPageForReview).containsExactly(true, false, false);
        verify(reviewQueueService).resolveOpen(url, ReviewResolution.OK, ADMIN);
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "62", "action: OK, warningPage: cleared, links: 0, via: admin");
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void okKeepsAYoungDomainWarning() {
        final var url = flaggedLink(63L, "https://xdvqnxj.com/login");

        moderationService.resolveReview(63L, ReviewAction.OK, null, ADMIN, "admin");

        assertThat(url).extracting(Url::isWarningPage, Url::isWarningPageForReview).containsExactly(true, false);
        verify(urlRepository, never()).save(any(Url.class));
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "63", "action: OK, links: 0, via: admin");
    }

    @Test
    void okEvictsTheCachedRedirect() {
        inReviewWithTheWarningPage(62L, "https://utn.pl/r");
        final var eviction = ArgumentCaptor.forClass(Runnable.class);

        moderationService.resolveReview(62L, ReviewAction.OK, null, ADMIN, "admin");

        verify(cache).evict("s62");
        verify(taskScheduler).schedule(eviction.capture(), any(Instant.class));
        eviction.getValue().run();
        verify(cache, times(2)).evict("s62");
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void clearWarningPageAndTrustDomainClearBothFlags() {
        final var cleared = inReviewWithTheWarningPage(65L, "https://utn.pl/c");
        final var trusted = inReviewWithTheWarningPage(66L, "https://radarkobiet.pl/t");
        when(reviewQueueService.open(any(Pageable.class), isNull())).thenReturn(new PageImpl<>(List.of(review(trusted))));

        moderationService.clearWarningPage(65L, ADMIN);
        moderationService.resolveReview(66L, ReviewAction.TRUST_DOMAIN, null, ADMIN, "admin");

        assertThat(cleared).extracting(Url::isWarningPage, Url::isWarningPageForReview).containsExactly(false, false);
        assertThat(trusted).extracting(Url::isWarningPage, Url::isWarningPageForReview).containsExactly(false, false);
        verify(auditLogService).log(ADMIN, AuditAction.CLEAR_WARNING_PAGE, "Url", "65", "shortUrl: s65, links: 1");
    }

    @Test
    void trustingFromAReviewTrustsTheExactHostByDefault() {
        final var url = link(61L, "https://docs.google.com/forms/d/x", null);

        moderationService.resolveReview(61L, ReviewAction.TRUST_DOMAIN, null, ADMIN, "admin");

        assertThat(rules).containsOnlyKeys("docs.google.com");
        assertThat(rules.get("docs.google.com").getType()).isEqualTo(DomainRuleType.ALLOW);
        verify(reviewQueueService).resolveOpen(url, ReviewResolution.DOMAIN_TRUSTED, ADMIN);
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "61", "action: TRUST_DOMAIN, domain: docs.google.com, reviews: 0, links: 0, via: admin");
    }

    @Test
    void trustingFromAReviewUsesThePassedDomain() {
        link(61L, "https://docs.google.com/forms/d/x", null);

        moderationService.resolveReview(61L, ReviewAction.TRUST_DOMAIN, "Google.com", ADMIN, "admin");

        assertThat(rules).containsOnlyKeys("google.com");
    }

    @Test
    void blockingADomainFromAReviewBlocksTheRegistrableDomainByDefault() {
        final var url = link(62L, "https://www.jofogas.cards/login", null);
        final var sibling = link(63L, "https://m.jofogas.cards/", null);

        moderationService.resolveReview(62L, ReviewAction.BLOCK_DOMAIN, null, ADMIN, "admin");

        assertThat(rules).containsOnlyKeys("jofogas.cards");
        assertThat(rules.get("jofogas.cards").getType()).isEqualTo(DomainRuleType.BLOCK);
        assertThat(url.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
        assertThat(sibling.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
        verify(reviewQueueService, atLeastOnce()).resolveOpen(url, ReviewResolution.DOMAIN_BLOCKED, ADMIN);
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "62", "action: BLOCK_DOMAIN, domain: jofogas.cards, links: 2, via: admin");
    }

    @Test
    void blockingADomainFromAReviewUsesThePassedDomain() {
        final var url = link(62L, "https://www.jofogas.cards/login", null);
        final var sibling = link(63L, "https://m.jofogas.cards/", null);

        moderationService.resolveReview(62L, ReviewAction.BLOCK_DOMAIN, "www.jofogas.cards", ADMIN, "admin");

        assertThat(rules).containsOnlyKeys("www.jofogas.cards");
        assertThat(url.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
        assertThat(sibling.isActive()).isTrue();
    }

    @Test
    void aPassedDomainMustCoverTheReviewedLink() {
        link(62L, "https://www.jofogas.cards/login", null);

        assertThatThrownBy(() -> moderationService.resolveReview(62L, ReviewAction.BLOCK_DOMAIN, "example.org", ADMIN, "admin"))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage("example.org doesn't cover this link's destination www.jofogas.cards.");
        assertThat(rules).isEmpty();
        verifyNoInteractions(auditLogService, reviewQueueService);
    }

    @Test
    void blockingTheLinkFromAReviewBlocksItAsAnAdminBlock() {
        final var url = link(64L, "https://example.org/x", null);

        moderationService.resolveReview(64L, ReviewAction.BLOCK_LINK, null, ADMIN, "admin");

        assertThat(url.getBlockReason()).isEqualTo(BlockReason.ADMIN);
        verify(reviewQueueService, atLeastOnce()).resolveOpen(url, ReviewResolution.LINK_BLOCKED, ADMIN);
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "64", "action: BLOCK_LINK, links: 1, via: admin");
    }

    @Test
    void blockingTheUserOfAnAnonymousLinkIsRefused() {
        final var url = link(65L, "https://example.org/x", null);

        assertThatThrownBy(() -> moderationService.resolveReview(65L, ReviewAction.BLOCK_USER, null, ADMIN, "admin"))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage("This link has no owner to block.");
        assertThat(url.isActive()).isTrue();
        verifyNoInteractions(userService, auditLogService, reviewQueueService);
    }

    @Test
    void blockingTheUserFromAReviewBlocksTheOwnerAndTheirLinks() {
        final var owner = user(5L, "scammer@example.com");
        final var url = link(66L, "https://example.org/x", owner);
        final var other = link(67L, "https://example.net/y", owner);

        moderationService.resolveReview(66L, ReviewAction.BLOCK_USER, null, ADMIN, "admin");

        verify(userService).deactivate(owner);
        assertThat(url.getBlockReason()).isEqualTo(BlockReason.USER_BLOCKED);
        assertThat(other.getBlockReason()).isEqualTo(BlockReason.USER_BLOCKED);
        verifyNoInteractions(sendingEmailService);
        verify(reviewQueueService, atLeastOnce()).resolveOpen(url, ReviewResolution.USER_BLOCKED, ADMIN);
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "66", "action: BLOCK_USER, user: 5, links: 2, via: admin");
    }

    @ParameterizedTest
    @EnumSource(ReviewAction.class)
    void resolvingAReviewWritesExactlyOneAuditEntry(final ReviewAction action) {
        link(70L, "https://www.jofogas.cards/login", user(5L, "scammer@example.com"));
        lenient().when(linkCheckService.check(anyString())).thenReturn(ALLOWED);

        moderationService.resolveReview(70L, action, null, ADMIN, "mcp");

        verify(auditLogService).log(eq(ADMIN), eq(AuditAction.RESOLVE_REVIEW), eq("Url"), eq("70"),
                argThat(details -> details.startsWith("action: " + action.name()) && details.endsWith("via: mcp")));
        verifyNoMoreInteractions(auditLogService);
    }

    @Test
    void addingABlockRuleBlocksTheDomainAndReturnsTheSavedRuleWithTheLinksBlocked() {
        link(10L, "https://jofogas.cards/login", user(1L, "alice@example.com"));
        link(11L, "https://www.jofogas.cards/item/7", null);
        link(12L, "https://example.org/", null);

        final var created = moderationService.createDomainRule(new DomainRuleDto(" JOFOGAS.cards ", DomainRuleType.BLOCK, "phishing wave"), ADMIN, "admin");

        assertThat(created.linksAffected()).isEqualTo(2);
        assertThat(created.rule())
                .extracting(DomainRuleResponse::domain, DomainRuleResponse::type, DomainRuleResponse::reason, DomainRuleResponse::createdBy)
                .containsExactly("jofogas.cards", DomainRuleType.BLOCK, "phishing wave", ADMIN);
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "jofogas.cards", "reason: phishing wave, links: 2, via: admin");
        verifyNoMoreInteractions(auditLogService);
    }

    @Test
    void addingABlockRuleBlocksEveryMatchingLinkWithoutACap() {
        LongStream.rangeClosed(1, 60).forEach(id -> link(id, "https://jofogas.cards/" + id, null));

        final var created = moderationService.createDomainRule(new DomainRuleDto("jofogas.cards", DomainRuleType.BLOCK, null), ADMIN, "admin");

        assertThat(created.linksAffected()).isEqualTo(60);
    }

    @Test
    void aBlockRuleDisablesMatchingDomains() {
        final var onTheRule = customDomain(70L, "go.example.com", CustomDomainStatus.ACTIVE, null);
        final var elsewhere = customDomain(71L, "go.example.org", CustomDomainStatus.ACTIVE, null);
        when(customDomainRepository.findByStatusIn(anyCollection())).thenReturn(List.of(onTheRule, elsewhere));
        when(customDomainRepository.findByIdForUpdate(70L)).thenReturn(Optional.of(onTheRule));
        when(customDomainRepository.markDisabled(eq(70L), eq(CustomDomainStatus.ACTIVE), eq(DomainDisableReason.DOMAIN_RULE),
                eq("example.com: phishing wave"), any())).thenReturn(1);

        final var created = moderationService.createDomainRule(new DomainRuleDto("example.com", DomainRuleType.BLOCK, "phishing wave"), ADMIN, "admin");

        assertThat(created.domainsDisabled()).isEqualTo(1);
        verify(customDomainRepository, never()).markDisabled(eq(71L), any(), any(), any(), any());
        verify(eventPublisher).publishEvent(new DomainDisabled(70L, "go.example.com", DomainDisableReason.DOMAIN_RULE, "example.com: phishing wave"));
        verify(eventPublisher).publishEvent(new CustomDomainChangedEvent(70L));
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "example.com",
                "reason: phishing wave, domains: 1, links: 0, via: admin");
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aDomainThatFailsToTurnOffLeavesTheOthersTurnedOff() {
        final var failing = customDomain(70L, "go.example.com", CustomDomainStatus.ACTIVE, null);
        final var next = customDomain(71L, "links.example.com", CustomDomainStatus.ACTIVE, null);
        when(customDomainRepository.findByStatusIn(anyCollection())).thenReturn(List.of(failing, next));
        when(customDomainRepository.findByIdForUpdate(70L)).thenThrow(new DataAccessResourceFailureException("lock timeout"));
        when(customDomainRepository.findByIdForUpdate(71L)).thenReturn(Optional.of(next));
        when(customDomainRepository.markDisabled(eq(71L), eq(CustomDomainStatus.ACTIVE), eq(DomainDisableReason.DOMAIN_RULE), eq("example.com"), any()))
                .thenReturn(1);

        final var created = moderationService.createDomainRule(new DomainRuleDto("example.com", DomainRuleType.BLOCK, null), ADMIN, "admin");

        assertThat(created.domainsDisabled()).isEqualTo(1);
    }

    @Test
    void aDomainAMoreSpecificAllowRuleStillTrustsStaysOn() {
        final var trusted = customDomain(70L, "go.example.com", CustomDomainStatus.ACTIVE, null);
        final var blocked = customDomain(71L, "links.example.com", CustomDomainStatus.ACTIVE, null);
        when(customDomainRepository.findByStatusIn(anyCollection())).thenReturn(List.of(trusted, blocked));
        when(linkCheckService.isBlockedByRule("https://go.example.com/")).thenReturn(false);
        when(customDomainRepository.findByIdForUpdate(71L)).thenReturn(Optional.of(blocked));
        when(customDomainRepository.markDisabled(eq(71L), eq(CustomDomainStatus.ACTIVE), eq(DomainDisableReason.DOMAIN_RULE), eq("example.com"), any()))
                .thenReturn(1);

        final var created = moderationService.createDomainRule(new DomainRuleDto("example.com", DomainRuleType.BLOCK, null), ADMIN, "admin");

        assertThat(created.domainsDisabled()).isEqualTo(1);
        verify(customDomainRepository, never()).findByIdForUpdate(70L);
    }

    @Test
    void anAllowRuleDisablesNoDomains() {
        final var created = moderationService.createDomainRule(new DomainRuleDto("example.com", DomainRuleType.ALLOW, null), ADMIN, "admin");

        assertThat(created.domainsDisabled()).isZero();
        verifyNoInteractions(customDomainRepository);
    }

    @Test
    void aDomainBlockFromTheReviewQueueAlsoDisablesMatchingDomains() {
        final var url = link(40L, "https://login.jofogas.cards/", user(1L, "alice@example.com"));
        final var onTheRule = customDomain(70L, "go.jofogas.cards", CustomDomainStatus.AWAITING_DNS, null);
        when(customDomainRepository.findByStatusIn(anyCollection())).thenReturn(List.of(onTheRule));
        when(customDomainRepository.findByIdForUpdate(70L)).thenReturn(Optional.of(onTheRule));
        when(customDomainRepository.markDisabled(eq(70L), eq(CustomDomainStatus.AWAITING_DNS), eq(DomainDisableReason.DOMAIN_RULE),
                eq("jofogas.cards"), any())).thenReturn(1);

        moderationService.resolveReview(url.getId(), ReviewAction.BLOCK_DOMAIN, null, ADMIN, "admin");

        verify(customDomainRepository).markDisabled(eq(70L), eq(CustomDomainStatus.AWAITING_DNS), eq(DomainDisableReason.DOMAIN_RULE),
                eq("jofogas.cards"), any());
    }

    @Test
    void blockingAUserDisablesTheirDomainsAndRejectsApplications() {
        final var scammer = user(5L, "scammer@example.com");
        when(userRepository.findById(5L)).thenReturn(Optional.of(scammer));
        link(40L, "https://a.example/", scammer);
        final var live = customDomain(70L, "go.example.com", CustomDomainStatus.ACTIVE, null);
        final var pending = customDomain(71L, "new.example.com", CustomDomainStatus.PENDING_REVIEW, null);
        when(customDomainRepository.findByOwnerIdOrderByCreatedAtDescIdDesc(5L)).thenReturn(List.of(live, pending));
        when(customDomainRepository.findByIdForUpdate(70L)).thenReturn(Optional.of(live));
        when(customDomainRepository.markDisabled(eq(70L), eq(CustomDomainStatus.ACTIVE), eq(DomainDisableReason.USER_BLOCKED), isNull(), any()))
                .thenReturn(1);
        when(customDomainRepository.markRejected(eq(71L), eq(ADMIN), eq("Account blocked"), any())).thenReturn(1);

        moderationService.blockUser(5L, ADMIN, "admin", null);

        final var order = inOrder(userService, customDomainRepository);
        order.verify(userService).deactivate(scammer);
        order.verify(customDomainRepository).markDisabled(eq(70L), eq(CustomDomainStatus.ACTIVE), eq(DomainDisableReason.USER_BLOCKED), isNull(),
                any());
        verify(customDomainRepository).markRejected(eq(71L), eq(ADMIN), eq("Account blocked"), any());
        verify(eventPublisher).publishEvent(new DomainDisabled(70L, "go.example.com", DomainDisableReason.USER_BLOCKED, null));
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_USER, "User", "5", "domains: 1, links: 1, via: admin");
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void unblockingEnablesOnlyWhatTheBlockDisabled() {
        final var user = user(5L, "alice@example.com");
        user.setActive(false);
        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        final var byTheBlock = customDomain(70L, "go.example.com", CustomDomainStatus.DISABLED, DomainDisableReason.USER_BLOCKED);
        final var byAnAdmin = customDomain(71L, "off.example.com", CustomDomainStatus.DISABLED, DomainDisableReason.ADMIN);
        when(customDomainRepository.findByOwnerIdOrderByCreatedAtDescIdDesc(5L)).thenReturn(List.of(byTheBlock, byAnAdmin));
        when(customDomainRepository.findByIdForUpdate(70L)).thenReturn(Optional.of(byTheBlock));
        when(customDomainRepository.markEnabled(eq(70L), any())).thenReturn(1);

        moderationService.reactivateUser(5L, ADMIN, "admin");

        verify(customDomainRepository).markEnabled(eq(70L), any());
        verify(customDomainRepository, never()).markEnabled(eq(71L), any());
        verify(customDomainRepository, never()).findByIdForUpdate(71L);
        verify(customDomainLifecycle).checkNow(70L);
        verify(customDomainLifecycle, never()).checkNow(71L);
        verify(auditLogService).log(ADMIN, AuditAction.REACTIVATE_USER, "User", "5", "domains: 1, links: 0, via: admin");
    }

    @Test
    void unblockingTurnsTheDomainOnBeforeItsLinksSoTheyComeBackWithIt() {
        final var user = user(5L, "alice@example.com");
        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        final var domain = customDomain(70L, "go.example.com", CustomDomainStatus.DISABLED, DomainDisableReason.USER_BLOCKED);
        when(customDomainRepository.findByOwnerIdOrderByCreatedAtDescIdDesc(5L)).thenReturn(List.of(domain));
        when(customDomainRepository.findByIdForUpdate(70L)).thenReturn(Optional.of(domain));
        when(customDomainRepository.markEnabled(eq(70L), any())).thenReturn(1);
        doAnswer(invocation -> {
            domain.setStatus(CustomDomainStatus.ACTIVE);
            return LifecycleOutcome.DONE;
        }).when(customDomainLifecycle).checkNow(70L);
        final var onTheDomain = blocked(50L, "https://a.example/", BlockReason.USER_BLOCKED, user);
        onTheDomain.setDomain(domain);

        assertThat(moderationService.reactivateUser(5L, ADMIN, "admin")).isEqualTo(1);

        assertThat(onTheDomain.isActive()).isTrue();
        assertThat(onTheDomain.getBlockReason()).isNull();
        verify(cache).evict("70/s50");
    }

    @Test
    void aRestoredLinkOnADomainThatIsOffComesBackOnButOneOnARemovedDomainStaysOff() {
        final var user = user(5L, "alice@example.com");
        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        final var onAnOffDomain = blocked(50L, "https://a.example/", BlockReason.USER_BLOCKED, user);
        onAnOffDomain.setDomain(customDomain(70L, "go.example.com", CustomDomainStatus.DISABLED, DomainDisableReason.ADMIN));
        final var onAWaitingDomain = blocked(51L, "https://b.example/", BlockReason.USER_BLOCKED, user);
        onAWaitingDomain.setDomain(customDomain(72L, "wait.example.com", CustomDomainStatus.AWAITING_DNS, null));
        final var removed = blocked(53L, "https://d.example/", BlockReason.USER_BLOCKED, user);
        removed.setDomain(customDomain(71L, "old.example.com", CustomDomainStatus.DELETED, null));
        final var onHrva = blocked(52L, "https://c.example/", BlockReason.USER_BLOCKED, user);

        final var restored = moderationService.reactivateUser(5L, ADMIN, "admin");

        assertThat(restored).isEqualTo(3);
        assertThat(List.of(onAnOffDomain, onAWaitingDomain, onHrva)).allSatisfy(url -> {
            assertThat(url.isActive()).isTrue();
            assertThat(url.getBlockReason()).isNull();
        });
        assertThat(removed.isActive()).isFalse();
        assertThat(removed.getBlockReason()).isNull();
        assertThat(removed.getBlockDetail()).isNull();
        assertThat(removed.getBlockedAt()).isNull();
        verify(urlRepository, never()).aliasActive(eq(71L), anyString());
        verify(urlRepository).aliasActive(eq(70L), anyString());
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void anAllowRuleRestoresALinkOnADomainThatIsOffButLeavesOneOnARemovedDomainOff() {
        rule("jofogas.cards", DomainRuleType.BLOCK);
        final var onAnOffDomain = blocked(20L, "https://jofogas.cards/a", BlockReason.BLOCKLIST, null);
        onAnOffDomain.setDomain(customDomain(70L, "go.example.com", CustomDomainStatus.DISABLED, DomainDisableReason.ADMIN));
        final var removed = blocked(22L, "https://jofogas.cards/c", BlockReason.BLOCKLIST, null);
        removed.setDomain(customDomain(71L, "old.example.com", CustomDomainStatus.DELETED, null));
        final var onHrva = blocked(21L, "https://jofogas.cards/b", BlockReason.BLOCKLIST, null);
        when(linkCheckService.check(anyString())).thenReturn(ALLOWED);

        final var trusted = moderationService.allowDomain("jofogas.cards", null, ADMIN, "admin");

        assertThat(trusted).isEqualTo(2);
        assertThat(onAnOffDomain.isActive()).isTrue();
        assertThat(onHrva.isActive()).isTrue();
        assertThat(removed.isActive()).isFalse();
        assertThat(removed.getBlockReason()).isNull();
    }

    @Test
    void addingAnAllowRuleTrustsTheDomainAndReturnsTheRestoredLinks() {
        final var existing = rule("jofogas.cards", DomainRuleType.BLOCK);
        blocked(20L, "https://jofogas.cards/a", BlockReason.BLOCKLIST, null);
        blocked(21L, "https://jofogas.cards/b", BlockReason.ADMIN, null);
        when(linkCheckService.check("https://jofogas.cards/a")).thenReturn(ALLOWED);

        final var created = moderationService.createDomainRule(new DomainRuleDto("jofogas.cards", DomainRuleType.ALLOW, null), ADMIN, "admin");

        assertThat(created.linksAffected()).isEqualTo(1);
        assertThat(created.rule())
                .extracting(DomainRuleResponse::id, DomainRuleResponse::domain, DomainRuleResponse::type, DomainRuleResponse::reason,
                        DomainRuleResponse::createdBy, DomainRuleResponse::createdAt)
                .containsExactly(existing.getId(), "jofogas.cards", DomainRuleType.ALLOW, "seeded", "system", RULE_CREATED_AT);
    }

    @Test
    void aRuleWithoutATypeIsRefusedBeforeAnythingChanges() {
        link(10L, "https://jofogas.cards/login", null);

        assertThatThrownBy(() -> moderationService.createDomainRule(new DomainRuleDto("jofogas.cards", null, "phishing wave"), ADMIN, "admin"))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage("Choose whether the rule blocks or allows the domain");

        assertThat(rules).isEmpty();
        assertThat(links.get(10L).isActive()).isTrue();
        verifyNoInteractions(auditLogService, eventPublisher);
    }

    @Test
    void aRuleForSomethingThatIsNotADomainIsRefused() {
        assertThatThrownBy(() -> moderationService.createDomainRule(new DomainRuleDto("com", DomainRuleType.BLOCK, null), ADMIN, "admin"))
                .isInstanceOf(UrlValidationException.class)
                .hasMessage(NOT_A_DOMAIN);

        assertThat(rules).isEmpty();
    }

    @Test
    void removingADomainRuleByIdRemovesThatRule() {
        rule("njuskaio.cam", DomainRuleType.BLOCK);
        final var existing = rule("jofogas.cards", DomainRuleType.ALLOW);
        when(domainRuleRepository.findById(existing.getId())).thenReturn(Optional.of(existing));

        moderationService.removeDomainRule(existing.getId(), ADMIN, "admin");

        verify(domainRuleRepository).delete(existing);
        verify(eventPublisher).publishEvent(any(BlocklistConfigurationChangedEvent.class));
        verify(auditLogService).log(ADMIN, AuditAction.REMOVE_DOMAIN_RULE, "Domain", "jofogas.cards", "type: ALLOW, links: 0, via: admin");
    }

    @Test
    void removingAnUnknownRuleByIdIsNotFound() {
        when(domainRuleRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> moderationService.removeDomainRule(99L, ADMIN, "admin"))
                .isInstanceOf(DomainRuleNotFoundException.class)
                .hasMessage("There is no rule with id 99.");
        verify(domainRuleRepository, never()).delete(any(DomainRule.class));
        verifyNoInteractions(auditLogService, eventPublisher);
    }

    @Test
    void domainRulesComeAsAPageOfResponsesWithEveryField() {
        final var newer = rule("njuskaio.cam", DomainRuleType.BLOCK);
        final var older = rule("jofogas.cards", DomainRuleType.BLOCK);
        when(domainRuleRepository.findAll(anySpecification(), any(Pageable.class)))
                .thenAnswer(invocation -> new PageImpl<>(List.of(newer, older), invocation.getArgument(1), 7));

        final var page = moderationService.domainRules(DomainRuleType.BLOCK, "phish", PageRequest.of(1, 2));

        assertThat(page.getContent()).containsExactly(
                new DomainRuleResponse(newer.getId(), "njuskaio.cam", DomainRuleType.BLOCK, "seeded", "system", RULE_CREATED_AT),
                new DomainRuleResponse(older.getId(), "jofogas.cards", DomainRuleType.BLOCK, "seeded", "system", RULE_CREATED_AT));
        assertThat(page.getTotalElements()).isEqualTo(7);
        assertThat(page.getNumber()).isEqualTo(1);
    }

    @Test
    void domainRulesWithoutASortComeNewestFirst() {
        when(domainRuleRepository.findAll(anySpecification(), any(Pageable.class))).thenReturn(Page.empty());

        moderationService.domainRules(null, null, PageRequest.of(2, 50));

        verify(domainRuleRepository).findAll(anySpecification(),
                eq(PageRequest.of(2, 50, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")))));
    }

    @Test
    void aChosenSortKeepsItsPageAndBreaksTiesNewestFirst() {
        when(domainRuleRepository.findAll(anySpecification(), any(Pageable.class))).thenReturn(Page.empty());

        moderationService.domainRules(null, null, PageRequest.of(1, 20, Sort.by(Sort.Order.asc("type"))));

        verify(domainRuleRepository).findAll(anySpecification(),
                eq(PageRequest.of(1, 20, Sort.by(Sort.Order.asc("type"), Sort.Order.desc("createdAt"), Sort.Order.desc("id")))));
    }

    @Test
    void sortingByDomainOrByAgeKeepsTheChosenDirection() {
        when(domainRuleRepository.findAll(anySpecification(), any(Pageable.class))).thenReturn(Page.empty());

        moderationService.domainRules(DomainRuleType.ALLOW, null, PageRequest.of(0, 20, Sort.by(Sort.Order.desc("domain"))));
        moderationService.domainRules(DomainRuleType.ALLOW, null, PageRequest.of(0, 20, Sort.by(Sort.Order.asc("createdAt"))));

        verify(domainRuleRepository).findAll(anySpecification(),
                eq(PageRequest.of(0, 20, Sort.by(Sort.Order.desc("domain"), Sort.Order.desc("createdAt"), Sort.Order.desc("id")))));
        verify(domainRuleRepository).findAll(anySpecification(),
                eq(PageRequest.of(0, 20, Sort.by(Sort.Order.asc("createdAt"), Sort.Order.desc("id")))));
    }

    @Test
    void sortingByAFieldThatIsNotOnTheListIsRefused() {
        assertThatThrownBy(() -> moderationService.domainRules(null, null, PageRequest.of(0, 20, Sort.by("createdBy"))))
                .isInstanceOf(InvalidSortException.class)
                .hasMessage("Sort must be domain, type or createdAt");
        assertThatThrownBy(() -> moderationService.domainRules(null, null, PageRequest.of(0, 20, Sort.by("domain", "owner.email"))))
                .isInstanceOf(InvalidSortException.class);
        verify(domainRuleRepository, never()).findAll(anySpecification(), any(Pageable.class));
    }

    @Test
    void removingADomainRuleDeletesItAndLogsIt() {
        final var existing = rule("jofogas.cards", DomainRuleType.BLOCK);

        moderationService.removeDomainRule("JOFOGAS.cards", ADMIN, "admin");

        verify(domainRuleRepository).delete(existing);
        verify(auditLogService).log(ADMIN, AuditAction.REMOVE_DOMAIN_RULE, "Domain", "jofogas.cards", "type: BLOCK, links: 0, via: admin");
    }

    @Test
    void everyDomainRuleChangeTellsTheClickCheckToReloadAfterTheRuleIsSaved() {
        moderationService.blockDomain("jofogas.cards", null, ADMIN, "admin", null);
        moderationService.allowDomain("njuskaio.cam", null, ADMIN, "admin");
        moderationService.removeDomainRule("jofogas.cards", ADMIN, "admin");

        final var order = inOrder(domainRuleRepository, eventPublisher);
        order.verify(domainRuleRepository).save(argThat(rule -> rule.getDomain().equals("jofogas.cards")));
        order.verify(eventPublisher).publishEvent(any(BlocklistConfigurationChangedEvent.class));
        order.verify(domainRuleRepository).save(argThat(rule -> rule.getDomain().equals("njuskaio.cam")));
        order.verify(eventPublisher).publishEvent(any(BlocklistConfigurationChangedEvent.class));
        order.verify(domainRuleRepository).delete(argThat((DomainRule rule) -> rule.getDomain().equals("jofogas.cards")));
        order.verify(eventPublisher).publishEvent(any(BlocklistConfigurationChangedEvent.class));
    }

    @Test
    void blockingOneLinkLeavesTheClickCheckAlone() {
        link(30L, "https://jofogas.cards/login", null);

        moderationService.blockLink(30L, BlockReason.ADMIN, null, ADMIN, "admin");

        verify(eventPublisher, never()).publishEvent(any(BlocklistConfigurationChangedEvent.class));
    }

    @Test
    void removingARuleThatDoesNotExistTellsTheClickCheckNothing() {
        assertThatThrownBy(() -> moderationService.removeDomainRule("example.org", ADMIN, "admin"))
                .isInstanceOf(DomainRuleNotFoundException.class);

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void removingARuleThatDoesNotExistIsNotFound() {
        assertThatThrownBy(() -> moderationService.removeDomainRule("example.org", ADMIN, "admin"))
                .isInstanceOf(DomainRuleNotFoundException.class)
                .hasMessage("There is no rule for example.org.");
        verify(domainRuleRepository, never()).delete(any(DomainRule.class));
        verifyNoInteractions(auditLogService);
    }

    @Test
    void deletingALinkDeletesItThenEvictsIt() {
        final var url = link(80L, "https://example.org/x", user(1L, "alice@example.com"));

        moderationService.deleteLink(80L, ADMIN, "mcp");

        final var order = inOrder(urlRepository, cache);
        order.verify(urlRepository).delete(url);
        order.verify(cache).evict("s80");
        verify(auditLogService).log(ADMIN, AuditAction.DELETE_LINK, "Url", "80", "shortUrl: s80, links: 1, via: mcp");
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void deletingAnUnknownLinkIsNotFound() {
        assertThatThrownBy(() -> moderationService.deleteLink(404L, ADMIN, "admin")).isInstanceOf(UrlNotFoundException.class);
        verify(urlRepository, never()).delete(any(Url.class));
        verifyNoInteractions(auditLogService);
    }

    @Test
    void resolvingSeveralReviewsResolvesEachOneAndListsTheFailuresWithoutStopping() {
        final var scammer = user(5L, "scammer@example.com");
        final var admin = user(6L, "other-admin@hrva.cc");
        when(userRepository.existsByIdAndAuthoritiesName(5L, "ROLE_ADMIN")).thenReturn(false);
        when(userRepository.existsByIdAndAuthoritiesName(6L, "ROLE_ADMIN")).thenReturn(true);
        final var owned = link(70L, "https://example.org/a", scammer);
        link(71L, "https://example.org/b", null);
        final var adminLink = link(72L, "https://example.org/c", admin);
        link(73L, "https://example.org/d", scammer);
        openReviews(70L, 71L, 72L, 404L);

        final var result = moderationService.resolveReviews(List.of(70L, 71L, 72L, 404L, 73L), ReviewAction.BLOCK_USER, ADMIN, "admin");

        assertThat(result.resolved()).containsExactly(70L);
        assertThat(result.failed()).containsExactly(
                new ReviewBulkResolveResponse.Failure(71L, "This link has no owner to block."),
                new ReviewBulkResolveResponse.Failure(72L, "Admin accounts can't be blocked here."),
                new ReviewBulkResolveResponse.Failure(404L, "Url doesn't exist"),
                new ReviewBulkResolveResponse.Failure(73L, "This link is no longer in the review queue."));
        assertThat(owned.getBlockReason()).isEqualTo(BlockReason.USER_BLOCKED);
        assertThat(adminLink.isActive()).isTrue();
        verify(userService).deactivate(scammer);
        verify(userService, never()).deactivate(admin);
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "70", "action: BLOCK_USER, user: 5, links: 2, via: admin");
        verifyNoMoreInteractions(auditLogService);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void eachResolvedLinkGetsTheSameAuditEntryAsASingleResolve() {
        link(70L, "https://example.org/a", null);
        link(71L, "https://example.net/b", null);
        openReviews(70L, 71L);

        moderationService.resolveReviews(List.of(70L, 71L), ReviewAction.BLOCK_LINK, ADMIN, "admin");

        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "70", "action: BLOCK_LINK, links: 1, via: admin");
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "71", "action: BLOCK_LINK, links: 1, via: admin");
        verifyNoMoreInteractions(auditLogService);
        assertThat(savedPerTransaction).filteredOn(saved -> !saved.isEmpty()).containsExactly(List.of(70L), List.of(71L));
    }

    @Test
    void blockingSeveralSelectedLinksEmailsEachOwnerOnceAfterAllOfThemAreBlocked() {
        final var alice = user(1L, "alice@example.com");
        final var bob = user(2L, "bob@example.com");
        final var aliceFirst = link(70L, "https://example.org/a", alice);
        final var aliceSecond = link(71L, "https://example.net/b", alice);
        final var bobOnly = link(72L, "https://example.org/c", bob);
        final var aliceThird = link(73L, "https://jofogas.cards/d", alice);
        final var aliceFourth = link(74L, "https://example.com/e", alice);
        openReviews(70L, 71L, 72L, 73L, 74L);

        final var result = moderationService.resolveReviews(List.of(70L, 71L, 72L, 73L, 74L), ReviewAction.BLOCK_LINK, ADMIN, "admin");

        assertThat(result.resolved()).containsExactly(70L, 71L, 72L, 73L, 74L);
        assertThat(links.values()).allSatisfy(url -> assertThat(url.getBlockReason()).isEqualTo(BlockReason.ADMIN));
        verify(sendingEmailService).sendEmailUrlsBlocked(alice, List.of(aliceFirst, aliceSecond, aliceThird, aliceFourth));
        verify(sendingEmailService).sendEmailUrlBlocked(bob, bobOnly);
        verifyNoMoreInteractions(sendingEmailService);
    }

    @Test
    void blockingTheLinkOfASingleReviewKeepsTheSingleLinkEmail() {
        final var alice = user(1L, "alice@example.com");
        final var url = link(30L, "https://example.org/x", alice);
        link(31L, "https://example.org/y", alice);

        moderationService.resolveReview(30L, ReviewAction.BLOCK_LINK, null, ADMIN, "admin");

        verify(sendingEmailService).sendEmailUrlBlocked(alice, url);
        verifyNoMoreInteractions(sendingEmailService);
    }

    @Test
    void aDomainSharedBySeveralSelectedLinksIsBlockedOnceAndTheirReviewsAreResolvedUnderIt() {
        final var alice = user(1L, "alice@example.com");
        final var first = link(62L, "https://www.jofogas.cards/login", alice);
        final var second = link(63L, "https://m.jofogas.cards/", alice);
        final var third = link(64L, "https://jofogas.cards/x", null);
        final var inactive = link(65L, "https://jofogas.cards/old", null);
        inactive.setActive(false);
        final var other = link(66L, "https://example.org/", null);
        openReviews(62L, 63L, 64L, 65L, 66L);

        final var result = moderationService.resolveReviews(List.of(62L, 63L, 64L, 65L, 66L), ReviewAction.BLOCK_DOMAIN, ADMIN, "admin");

        assertThat(result.resolved()).containsExactly(62L, 63L, 64L, 65L, 66L);
        assertThat(result.failed()).isEmpty();
        assertThat(rules).containsOnlyKeys("jofogas.cards", "example.org");
        verify(domainRuleRepository, times(2)).save(any(DomainRule.class));
        verify(eventPublisher, times(2)).publishEvent(any(BlocklistConfigurationChangedEvent.class));
        assertThat(List.of(first, second, third)).allSatisfy(url -> assertThat(url.getBlockDetail()).isEqualTo("jofogas.cards"));
        assertThat(other.getBlockDetail()).isEqualTo("example.org");
        verify(sendingEmailService).sendEmailUrlsBlocked(alice, List.of(first, second));
        verifyNoMoreInteractions(sendingEmailService);
        verify(reviewQueueService).resolveOpen(inactive, ReviewResolution.DOMAIN_BLOCKED, ADMIN);
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "62", "action: BLOCK_DOMAIN, domain: jofogas.cards, links: 3, via: admin");
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "63", "action: BLOCK_DOMAIN, domain: jofogas.cards, links: 0, via: admin");
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "64", "action: BLOCK_DOMAIN, domain: jofogas.cards, links: 0, via: admin");
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "65", "action: BLOCK_DOMAIN, domain: jofogas.cards, links: 0, via: admin");
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "66", "action: BLOCK_DOMAIN, domain: example.org, links: 1, via: admin");
        verifyNoMoreInteractions(auditLogService);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aHostSharedBySeveralSelectedLinksIsTrustedOnceAndAnotherHostOnItsOwn() {
        link(61L, "https://docs.google.com/forms/d/x", null);
        link(62L, "https://docs.google.com/forms/d/y", null);
        link(63L, "https://drive.google.com/file/z", null);
        openReviews(61L, 62L, 63L);

        final var result = moderationService.resolveReviews(List.of(61L, 62L, 63L), ReviewAction.TRUST_DOMAIN, ADMIN, "admin");

        assertThat(result.resolved()).containsExactly(61L, 62L, 63L);
        assertThat(rules).containsOnlyKeys("docs.google.com", "drive.google.com");
        assertThat(rules.values()).allSatisfy(rule -> assertThat(rule.getType()).isEqualTo(DomainRuleType.ALLOW));
        verify(domainRuleRepository, times(2)).save(any(DomainRule.class));
        verify(auditLogService).log(ADMIN, AuditAction.RESOLVE_REVIEW, "Url", "62", "action: TRUST_DOMAIN, domain: docs.google.com, links: 0, via: admin");
    }

    @Test
    void aLinkWithoutADomainFailsAloneInABulkDomainBlock() {
        link(62L, "https://jofogas.cards/login", null);
        link(63L, "http://203.0.113.7/login", null);
        openReviews(62L, 63L);

        final var result = moderationService.resolveReviews(List.of(63L, 62L), ReviewAction.BLOCK_DOMAIN, ADMIN, "admin");

        assertThat(result.resolved()).containsExactly(62L);
        assertThat(result.failed()).containsExactly(new ReviewBulkResolveResponse.Failure(63L, NOT_A_DOMAIN));
        assertThat(rules).containsOnlyKeys("jofogas.cards");
    }

    @Test
    void anUnexpectedFailureIsReportedWithoutItsInternalsAndTheRestGoOn() {
        final var broken = link(70L, "https://example.org/a", null);
        final var fine = link(71L, "https://example.org/b", null);
        openReviews(70L, 71L);
        doThrow(new DataAccessResourceFailureException("connection to 10.0.0.5:5432 refused"))
                .when(reviewQueueService).resolveOpen(broken, ReviewResolution.OK, ADMIN);

        final var result = moderationService.resolveReviews(List.of(70L, 71L), ReviewAction.OK, ADMIN, "admin");

        assertThat(result.resolved()).containsExactly(71L);
        assertThat(result.failed()).containsExactly(new ReviewBulkResolveResponse.Failure(70L, "Resolving this link failed. Try again."));
        verify(reviewQueueService).resolveOpen(fine, ReviewResolution.OK, ADMIN);
    }

    @Test
    void anAdminResolvingSeveralReviewsSendsNoAlert() {
        link(30L, "https://example.org/x", null);
        link(31L, "https://jofogas.cards/y", null);
        openReviews(30L, 31L);

        moderationService.resolveReviews(List.of(30L), ReviewAction.BLOCK_LINK, ADMIN, "admin");
        moderationService.resolveReviews(List.of(31L), ReviewAction.BLOCK_DOMAIN, ADMIN, "admin");

        assertThat(links.values()).allSatisfy(url -> assertThat(url.isActive()).isFalse());
        verify(eventPublisher, never()).publishEvent(any(AdminAlertEvent.class));
    }

    @Test
    void aBlockPreviewGroupsTheSelectedLinksByRegistrableDomainAndCountsEveryActiveLinkTheBlockWouldTurnOff() {
        link(10L, "https://ll.omaehhm.com/a", null);
        link(11L, "https://qq.omaehhm.com/b?r=zB3vpw", null);
        link(12L, "https://omaehhm.com/c", null);
        final var inactive = link(13L, "https://zz.omaehhm.com/d", null);
        inactive.setActive(false);
        link(14L, "https://padlet.com/x/scam", null);
        LongStream.rangeClosed(20, 24).forEach(id -> link(id, "https://padlet.com/board/" + id, null));
        link(30L, "https://example.org/", null);

        final var preview = moderationService.previewDomainBlocks(List.of(14L, 10L, 11L, 13L));

        assertThat(preview).containsExactly(
                new DomainBlockPreviewResponse("omaehhm.com", List.of("ll.omaehhm.com", "qq.omaehhm.com", "zz.omaehhm.com"), 3, 3, 0, null),
                new DomainBlockPreviewResponse("padlet.com", List.of("padlet.com"), 1, 6, 0, null));
        assertThat(links.values()).filteredOn(url -> url.getId() != 13L).allSatisfy(url -> assertThat(url.isActive()).isTrue());
        verifyNoInteractions(auditLogService, sendingEmailService, eventPublisher);
    }

    @Test
    void aBlockPreviewLeavesOutUnknownLinksAndDestinationsWithoutADomainARuleCouldName() {
        link(10L, "https://jofogas.cards/login", null);
        link(11L, "http://203.0.113.7/login", null);
        link(12L, "http://[2001:db8::1]/login", null);
        link(13L, "https://localhost/login", null);
        link(14L, "not a url at all", null);

        final var preview = moderationService.previewDomainBlocks(List.of(10L, 11L, 12L, 13L, 14L, 99L));

        assertThat(preview).containsExactly(new DomainBlockPreviewResponse("jofogas.cards", List.of("jofogas.cards"), 1, 1, 0, null));
    }

    @Test
    void aBlockPreviewNamesEachDomainsOwnRuleAndCountsLikeTheBlockAroundMoreSpecificAllows() {
        rule("jofogas.cards", DomainRuleType.ALLOW);
        rule("evil.cards", DomainRuleType.BLOCK);
        rule("docs.padlet.com", DomainRuleType.ALLOW);
        when(domainRuleRepository.findAll()).thenAnswer(invocation -> List.copyOf(rules.values()));
        link(10L, "https://jofogas.cards/a", null);
        link(11L, "https://www.evil.cards/", null);
        link(12L, "https://padlet.com/scam", null);
        link(13L, "https://docs.padlet.com/trusted", null);
        link(14L, "https://padlet.com/other", null);

        final var preview = moderationService.previewDomainBlocks(List.of(10L, 11L, 12L));

        assertThat(preview).containsExactly(
                new DomainBlockPreviewResponse("evil.cards", List.of("www.evil.cards"), 1, 1, 0, DomainRuleType.BLOCK),
                new DomainBlockPreviewResponse("jofogas.cards", List.of("jofogas.cards"), 1, 1, 0, DomainRuleType.ALLOW),
                new DomainBlockPreviewResponse("padlet.com", List.of("padlet.com"), 1, 2, 0, null));
        assertThat(moderationService.blockDomain("padlet.com", null, ADMIN, "admin", null)).isEqualTo(2);
    }

    @Test
    void aBlockPreviewReadsTheActiveLinksOnceForEveryDomain() {
        LongStream.rangeClosed(1, 40).forEach(id -> link(id, "https://x%d.domain%d.com/".formatted(id, id), null));

        final var preview = moderationService.previewDomainBlocks(LongStream.rangeClosed(1, 40).boxed().toList());

        assertThat(preview).hasSize(40).allSatisfy(row -> assertThat(row.activeLinks()).isEqualTo(1));
        verify(urlRepository, times(1)).findActiveDestinationsAfter(anyLong(), any(Pageable.class));
        verify(urlRepository, times(1)).findBlockedDestinationsAfter(eq(EnumSet.of(BlockReason.CAMPAIGN, BlockReason.SIGN_IN_FORM)), anyLong(), any(Pageable.class));
        verify(domainRuleRepository, times(1)).findAll();
    }

    @Test
    void previewCountsHeldLinksApartFromActiveOnes() {
        link(10L, "https://ll.omaehhm.com/a", null);
        held(11L, "https://qq.omaehhm.com/wqamhcsom?r=1&t=2");
        held(12L, "https://omaehhm.com/wqamhcsom?r=3&t=4");
        blocked(13L, "https://omaehhm.com/x", BlockReason.ADMIN, null);
        held(14L, "https://padlet.com/wqamhcsom?r=1&t=2");
        link(15L, "https://padlet.com/board", null);

        final var preview = moderationService.previewDomainBlocks(List.of(10L, 11L, 15L));

        assertThat(preview).containsExactly(
                new DomainBlockPreviewResponse("omaehhm.com", List.of("ll.omaehhm.com", "qq.omaehhm.com"), 2, 1, 2, null),
                new DomainBlockPreviewResponse("padlet.com", List.of("padlet.com"), 1, 1, 1, null));
        verifyNoInteractions(auditLogService, sendingEmailService, eventPublisher);
    }

    @Test
    void previewLeavesOutHeldLinksAMoreSpecificAllowStillTrusts() {
        rule("docs.padlet.com", DomainRuleType.ALLOW);
        when(domainRuleRepository.findAll()).thenAnswer(invocation -> List.copyOf(rules.values()));
        held(10L, "https://padlet.com/wqamhcsom?r=1&t=2");
        held(11L, "https://docs.padlet.com/wqamhcsom?r=1&t=2");

        assertThat(moderationService.previewDomainBlocks(List.of(10L)))
                .containsExactly(new DomainBlockPreviewResponse("padlet.com", List.of("padlet.com"), 1, 0, 1, null));
    }

    @Test
    void idsAreChunkedAt1000() {
        LongStream.rangeClosed(1, 1500).forEach(id -> link(id, "https://x%d.omaehhm.com/".formatted(id), null));
        @SuppressWarnings("unchecked")
        final ArgumentCaptor<Collection<Long>> chunks = ArgumentCaptor.forClass(Collection.class);

        final var preview = moderationService.previewDomainBlocks(LongStream.rangeClosed(1, 1500).boxed().toList());

        verify(urlRepository, times(2)).findDestinationsByIdIn(chunks.capture());
        assertThat(chunks.getAllValues()).extracting(Collection::size).containsExactly(1000, 500);
        assertThat(preview).singleElement().satisfies(row -> {
            assertThat(row.domain()).isEqualTo("omaehhm.com");
            assertThat(row.selectedLinks()).isEqualTo(1500);
            assertThat(row.hosts()).hasSize(1500);
            assertThat(row.activeLinks()).isEqualTo(1500);
            assertThat(row.heldLinks()).isZero();
        });
        verify(domainRuleRepository, times(1)).findAll();
        verify(urlRepository, times(1)).findBlockedDestinationsAfter(eq(EnumSet.of(BlockReason.CAMPAIGN, BlockReason.SIGN_IN_FORM)), eq(0L), any(Pageable.class));
        verify(urlRepository, times(1)).findActiveDestinationsAfter(eq(0L), any(Pageable.class));
    }

    @Test
    void aBulkBlockConvertsHeldLinksOnTheDomainToDomainRuleBlocks() {
        rule("docs.omaehhm.com", DomainRuleType.ALLOW);
        when(domainRuleRepository.findAll()).thenAnswer(invocation -> List.copyOf(rules.values()));
        final var active = link(10L, "https://ll.omaehhm.com/a", null);
        final var held = held(11L, "https://qq.omaehhm.com/wqamhcsom?r=1&t=2");
        final var trusted = held(12L, "https://docs.omaehhm.com/wqamhcsom?r=1&t=2");
        final var elsewhere = held(13L, "https://example.org/wqamhcsom?r=1&t=2");
        final var evictions = ArgumentCaptor.forClass(Runnable.class);

        final var result = moderationService.blockDomains(List.of("omaehhm.com"), "Phishing", ADMIN, "admin-bulk");

        assertThat(result).isEqualTo(new DomainBulkBlockResponse(List.of(new DomainBulkBlockResponse.Blocked("omaehhm.com", 1, 0, 1)), List.of(), 1, 1));
        assertThat(active.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
        assertThat(held).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail).containsExactly(false, BlockReason.DOMAIN_RULE, "omaehhm.com");
        assertThat(held.getBlockedAt()).isAfter(BLOCKED_AT);
        assertThat(List.of(trusted, elsewhere)).allSatisfy(url -> {
            assertThat(url.getBlockReason()).isEqualTo(BlockReason.CAMPAIGN);
            assertThat(url.getBlockDetail()).isEqualTo("/wqamhcsom?r&t");
        });
        verify(taskScheduler, times(2)).schedule(evictions.capture(), any(Instant.class));
        evictions.getAllValues().forEach(Runnable::run);
        verify(cache, times(2)).evict("s11");
        verify(reviewQueueService).resolveOpen(held, ReviewResolution.DOMAIN_BLOCKED, ADMIN);
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "omaehhm.com", "reason: Phishing, held links: 1, links: 1, via: admin-bulk");
        verifyNoMoreInteractions(auditLogService);
        verifyNoInteractions(sendingEmailService);
        verify(eventPublisher, never()).publishEvent(any(AdminAlertEvent.class));
        assertThat(savedPerTransaction).filteredOn(saved -> !saved.isEmpty()).containsExactly(List.of(10L), List.of(11L));
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aBulkBlockSumsTheConvertedHeldLinksOfEveryDomain() {
        held(11L, "https://qq.omaehhm.com/wqamhcsom?r=1&t=2");
        held(12L, "https://omaehhm.com/wqamhcsom?r=1&t=2");
        held(13L, "https://fvvxctw.com/wqamhcsom?r=1&t=2");

        final var result = moderationService.blockDomains(List.of("omaehhm.com", "fvvxctw.com"), null, ADMIN, "admin-bulk");

        assertThat(result).isEqualTo(new DomainBulkBlockResponse(List.of(new DomainBulkBlockResponse.Blocked("omaehhm.com", 0, 0, 2),
                new DomainBulkBlockResponse.Blocked("fvvxctw.com", 0, 0, 1)), List.of(), 0, 3));
        verify(urlRepository, times(1)).findBlockedDestinationsAfter(eq(EnumSet.of(BlockReason.CAMPAIGN, BlockReason.SIGN_IN_FORM)), eq(0L), any(Pageable.class));
    }

    @Test
    void aHeldLinkThatFailsToConvertIsSkippedAndTheRestAreConverted() {
        held(11L, "https://qq.omaehhm.com/wqamhcsom?r=1&t=2");
        final var converted = held(12L, "https://omaehhm.com/wqamhcsom?r=1&t=2");
        when(urlRepository.findById(11L)).thenThrow(new DataAccessResourceFailureException("database down"));

        final var result = moderationService.blockDomains(List.of("omaehhm.com"), null, ADMIN, "admin-bulk");

        assertThat(result.heldLinksConverted()).isEqualTo(1);
        assertThat(converted.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
        assertThat(links.get(11L).getBlockReason()).isEqualTo(BlockReason.CAMPAIGN);
    }

    @Test
    void aSingleBlockConvertsHeldLinksToo() {
        link(10L, "https://jofogas.cards/a", null);
        final var first = held(11L, "https://www.jofogas.cards/wqamhcsom?r=1&t=2");
        final var second = held(12L, "https://jofogas.cards/wqamhcsom?r=3&t=4");
        final var elsewhere = held(13L, "https://jofogas.cards.example.com/wqamhcsom?r=3&t=4");

        assertThat(moderationService.blockDomain("jofogas.cards", "phishing", ADMIN, "mcp", 1)).isEqualTo(1);

        assertThat(List.of(first, second)).allSatisfy(url -> {
            assertThat(url.isActive()).isFalse();
            assertThat(url.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
            assertThat(url.getBlockDetail()).isEqualTo("jofogas.cards");
            verify(cache).evict(url.getShortUrl());
        });
        assertThat(elsewhere.getBlockReason()).isEqualTo(BlockReason.CAMPAIGN);
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "jofogas.cards", "reason: phishing, held links: 2, links: 1, via: mcp");
        verifyNoInteractions(sendingEmailService);
        verify(eventPublisher, never()).publishEvent(any(AdminAlertEvent.class));
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aSingleBlockStillFinishesWhenTheHeldLinksCannotBeRead() {
        final var active = link(10L, "https://jofogas.cards/a", null);
        when(urlRepository.findBlockedDestinationsAfter(eq(EnumSet.of(BlockReason.CAMPAIGN, BlockReason.SIGN_IN_FORM)), anyLong(), any(Pageable.class)))
                .thenThrow(new DataAccessResourceFailureException("database down"));

        assertThat(moderationService.blockDomain("jofogas.cards", "phishing", ADMIN, "admin", null)).isEqualTo(1);

        assertThat(active.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "jofogas.cards", "reason: phishing, links: 1, via: admin");
    }

    @Test
    void aBlockFromTheReviewQueueConvertsHeldLinksOnTheDomain() {
        final var reviewed = link(10L, "https://jofogas.cards/a", null);
        final var held = held(11L, "https://jofogas.cards/wqamhcsom?r=1&t=2");

        moderationService.resolveReview(10L, ReviewAction.BLOCK_DOMAIN, "jofogas.cards", ADMIN, "admin");

        assertThat(reviewed.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
        assertThat(held.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
        verify(reviewQueueService).resolveOpen(held, ReviewResolution.DOMAIN_BLOCKED, ADMIN);
    }

    @Test
    void aNewAllowRuleRestoresHeldLinksUnlessStillBlocked() {
        final var restored = held(20L, "https://jofogas.cards/wqamhcsom?r=1&t=2");
        final var stillBlocked = held(21L, "https://jofogas.cards/wqamhcsom?r=3&t=4");
        when(linkCheckService.check("https://jofogas.cards/wqamhcsom?r=1&t=2")).thenReturn(ALLOWED);
        when(linkCheckService.check("https://jofogas.cards/wqamhcsom?r=3&t=4")).thenReturn(new LinkVerdict(
                Outcome.BLOCK, List.of("on list URLhaus"), BlockReason.BLOCKLIST, "URLhaus"));

        assertThat(moderationService.allowDomain("jofogas.cards", null, ADMIN, "admin")).isEqualTo(1);

        assertThat(restored).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail).containsExactly(true, null, null);
        assertThat(stillBlocked).extracting(Url::isActive, Url::getBlockReason).containsExactly(false, BlockReason.CAMPAIGN);
    }

    @Test
    void anAllowRuleRestoresADnsFilterBlockLikeAListedOne() {
        final var restored = blocked(20L, "https://jofogas.cards/a", BlockReason.DNS_FILTERS, null);
        when(linkCheckService.check("https://jofogas.cards/a")).thenReturn(ALLOWED);

        assertThat(moderationService.allowDomain("jofogas.cards", null, ADMIN, "admin")).isEqualTo(1);

        assertThat(restored).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail).containsExactly(true, null, null);
    }

    @Test
    void restoringCampaignHoldsReactivatesTheLinksStillHeldUnlessTheCheckBlocksThem() {
        final var restored = held(30L, "https://a.com/wqamhcsom?r=1&t=2");
        final var stillBlocked = held(31L, "https://b.com/wqamhcsom?r=1&t=2");
        final var converted = blocked(32L, "https://c.com/wqamhcsom?r=1&t=2", BlockReason.DOMAIN_RULE, null);
        link(33L, "https://d.com/wqamhcsom?r=1&t=2", null);
        when(linkCheckService.check("https://a.com/wqamhcsom?r=1&t=2")).thenReturn(ALLOWED);
        when(linkCheckService.check("https://b.com/wqamhcsom?r=1&t=2")).thenReturn(new LinkVerdict(
                Outcome.BLOCK, List.of("on list URLhaus"), BlockReason.BLOCKLIST, "URLhaus"));

        assertThat(moderationService.restoreCampaignHolds(List.of(30L, 31L, 32L, 33L, 99L))).isEqualTo(1);

        assertThat(restored).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail, Url::getBlockedAt)
                .containsExactly(true, null, null, null);
        assertThat(stillBlocked).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail).containsExactly(false, BlockReason.BLOCKLIST, "URLhaus");
        assertThat(stillBlocked.getBlockedAt()).isNotNull();
        verify(reviewQueueService).resolveOpen(stillBlocked, ReviewResolution.LINK_BLOCKED, "system");
        assertThat(converted).extracting(Url::isActive, Url::getBlockReason).containsExactly(false, BlockReason.DOMAIN_RULE);
        verify(linkCheckService, never()).check("https://c.com/wqamhcsom?r=1&t=2");
        verify(linkCheckService, never()).check("https://d.com/wqamhcsom?r=1&t=2");
        verify(cache).evict("s30");
        verifyNoInteractions(auditLogService, sendingEmailService);
        assertThat(moderationService.restoreCampaignHolds(List.of())).isZero();
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aHeldLinkStillBlockedByARuleIsReblockedByTheRuleWithoutAnEmailOrALine() {
        final var stillBlocked = held(30L, "https://jofogas.cards/wqamhcsom?r=1&t=2");
        when(linkCheckService.check("https://jofogas.cards/wqamhcsom?r=1&t=2")).thenReturn(new LinkVerdict(
                Outcome.BLOCK, List.of("domain rule jofogas.cards"), BlockReason.DOMAIN_RULE, "jofogas.cards"));

        assertThat(moderationService.restoreCampaignHolds(List.of(30L))).isZero();

        assertThat(stillBlocked).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail).containsExactly(false, BlockReason.DOMAIN_RULE,
                "jofogas.cards");
        verify(reviewQueueService).resolveOpen(stillBlocked, ReviewResolution.DOMAIN_BLOCKED, "system");
        verifyNoInteractions(sendingEmailService, eventPublisher, auditLogService);
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aHeldLinkThatFailsToRestoreIsSkippedAndTheRestAreRestored() {
        held(30L, "https://a.com/wqamhcsom?r=1&t=2");
        final var restored = held(31L, "https://b.com/wqamhcsom?r=1&t=2");
        when(linkCheckService.check(anyString())).thenReturn(ALLOWED);
        when(urlRepository.findById(30L)).thenThrow(new DataAccessResourceFailureException("database down"));

        assertThat(moderationService.restoreCampaignHolds(List.of(30L, 31L))).isEqualTo(1);

        assertThat(restored.isActive()).isTrue();
    }

    @Test
    void aConvertedLinkStaysOffWhenTheShapeIsAllowed() {
        final var held = held(40L, "https://qq.omaehhm.com/wqamhcsom?r=1&t=2");
        lenient().when(linkCheckService.check(anyString())).thenReturn(ALLOWED);
        moderationService.blockDomains(List.of("omaehhm.com"), "Phishing", ADMIN, "admin-bulk");

        assertThat(moderationService.restoreCampaignHolds(List.of(40L))).isZero();

        assertThat(held).extracting(Url::isActive, Url::getBlockReason, Url::getBlockDetail).containsExactly(false, BlockReason.DOMAIN_RULE, "omaehhm.com");
    }

    @Test
    void blockingSeveralDomainsBlocksEachOneLikeASingleBlockAndAuditsEachOne() {
        final var first = link(10L, "https://ll.omaehhm.com/a", null);
        final var second = link(11L, "https://omaehhm.com/b", null);
        final var third = link(12L, "https://qdbplibnsx.fvvxctw.com/wqamhcsom?r=zB3vpw&t=1793185791", null);
        final var other = link(13L, "https://example.org/", null);

        final var result = moderationService.blockDomains(List.of("omaehhm.com", " FVVXCTW.com "), "Phishing", ADMIN, "admin-bulk");

        assertThat(result).isEqualTo(new DomainBulkBlockResponse(
                List.of(new DomainBulkBlockResponse.Blocked("omaehhm.com", 2, 0, 0), new DomainBulkBlockResponse.Blocked("fvvxctw.com", 1, 0, 0)), List.of(), 3, 0));
        assertThat(List.of(first, second)).allSatisfy(url -> assertThat(url.getBlockDetail()).isEqualTo("omaehhm.com"));
        assertThat(third.getBlockDetail()).isEqualTo("fvvxctw.com");
        assertThat(List.of(first, second, third)).allSatisfy(url -> {
            assertThat(url.isActive()).isFalse();
            assertThat(url.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
            verify(cache).evict(url.getShortUrl());
            verify(reviewQueueService).resolveOpen(url, ReviewResolution.DOMAIN_BLOCKED, ADMIN);
        });
        assertThat(other.isActive()).isTrue();
        assertThat(rules.values())
                .extracting(DomainRule::getDomain, DomainRule::getType, DomainRule::getReason, DomainRule::getCreatedBy)
                .containsExactlyInAnyOrder(
                        tuple("omaehhm.com", DomainRuleType.BLOCK, "Phishing", ADMIN),
                        tuple("fvvxctw.com", DomainRuleType.BLOCK, "Phishing", ADMIN));
        verify(eventPublisher, times(2)).publishEvent(any(BlocklistConfigurationChangedEvent.class));
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "omaehhm.com", "reason: Phishing, links: 2, via: admin-bulk");
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "fvvxctw.com", "reason: Phishing, links: 1, via: admin-bulk");
        verifyNoMoreInteractions(auditLogService);
        verify(eventPublisher, never()).publishEvent(any(AdminAlertEvent.class));
        assertThat(savedPerTransaction).filteredOn(saved -> !saved.isEmpty()).containsExactly(List.of(10L), List.of(11L), List.of(12L));
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void blockingSeveralDomainsDisablesTheCustomDomainsOnEachRule() {
        final var onTheRule = customDomain(70L, "go.omaehhm.com", CustomDomainStatus.ACTIVE, null);
        final var elsewhere = customDomain(71L, "go.example.org", CustomDomainStatus.ACTIVE, null);
        when(customDomainRepository.findByStatusIn(anyCollection())).thenReturn(List.of(onTheRule, elsewhere));
        when(customDomainRepository.findByIdForUpdate(70L)).thenReturn(Optional.of(onTheRule));
        when(customDomainRepository.markDisabled(eq(70L), eq(CustomDomainStatus.ACTIVE), eq(DomainDisableReason.DOMAIN_RULE),
                eq("omaehhm.com: Phishing"), any())).thenReturn(1);

        final var result = moderationService.blockDomains(List.of("omaehhm.com", "fvvxctw.com"), "Phishing", ADMIN, "admin-bulk");

        assertThat(result.blocked()).containsExactly(new DomainBulkBlockResponse.Blocked("omaehhm.com", 0, 1, 0),
                new DomainBulkBlockResponse.Blocked("fvvxctw.com", 0, 0, 0));
        verify(customDomainRepository, never()).markDisabled(eq(71L), any(), any(), any(), any());
        verify(eventPublisher).publishEvent(new DomainDisabled(70L, "go.omaehhm.com", DomainDisableReason.DOMAIN_RULE, "omaehhm.com: Phishing"));
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "omaehhm.com", "reason: Phishing, domains: 1, links: 0, via: admin-bulk");
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "fvvxctw.com", "reason: Phishing, links: 0, via: admin-bulk");
        assertThat(outOfPlace).isEmpty();
    }

    @Test
    void aBulkBlockWhoseCustomDomainsCannotBeReadSaysSoInItsAuditEntry() {
        when(customDomainRepository.findByStatusIn(anyCollection())).thenThrow(new IllegalStateException("database down"));

        final var result = moderationService.blockDomains(List.of("omaehhm.com"), "Phishing", ADMIN, "admin-bulk");

        assertThat(result.blocked()).containsExactly(new DomainBulkBlockResponse.Blocked("omaehhm.com", 0, 0, 0));
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "omaehhm.com",
                "reason: Phishing, domains: failed to turn off, links: 0, via: admin-bulk");
    }

    @Test
    void blockingSeveralDomainsSendsEachOwnerOneEmailAfterEveryDomainIsBlocked() {
        final var alice = user(1L, "alice@example.com");
        final var bob = user(2L, "bob@example.com");
        final var aliceFirst = link(10L, "https://ll.omaehhm.com/a", alice);
        final var aliceSecond = link(11L, "https://qdbplibnsx.fvvxctw.com/b", alice);
        final var aliceThird = link(12L, "https://fvvxctw.com/c", alice);
        final var bobOnly = link(13L, "https://omaehhm.com/d", bob);
        link(14L, "https://padlet.com/anonymous", null);
        link(15L, "https://example.org/", alice);

        moderationService.blockDomains(List.of("omaehhm.com", "fvvxctw.com", "padlet.com"), "Phishing", ADMIN, "admin-bulk");

        final var order = inOrder(auditLogService, sendingEmailService);
        order.verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "padlet.com", "reason: Phishing, links: 1, via: admin-bulk");
        order.verify(sendingEmailService).sendEmailUrlsBlocked(alice, List.of(aliceFirst, aliceSecond, aliceThird));
        verify(sendingEmailService).sendEmailUrlBlocked(bob, bobOnly);
        verifyNoMoreInteractions(sendingEmailService);
    }

    @Test
    void blockingDomainsOneAtATimeStillEmailsTheOwnerRightAfterEachBlock() {
        final var alice = user(1L, "alice@example.com");
        final var first = link(10L, "https://ll.omaehhm.com/a", alice);
        final var second = link(11L, "https://fvvxctw.com/b", alice);

        moderationService.createDomainRule(new DomainRuleDto("omaehhm.com", DomainRuleType.BLOCK, "Phishing"), ADMIN, "admin");

        verify(sendingEmailService).sendEmailUrlBlocked(alice, first);
        verifyNoMoreInteractions(sendingEmailService);

        moderationService.createDomainRule(new DomainRuleDto("fvvxctw.com", DomainRuleType.BLOCK, "Phishing"), ADMIN, "admin");

        verify(sendingEmailService).sendEmailUrlBlocked(alice, second);
        verifyNoMoreInteractions(sendingEmailService);
    }

    @Test
    void blockingSeveralDomainsSkipsADomainAnAllowRuleTrustsAndLeavesTheRuleAlone() {
        final var trusted = rule("gableci.hrva.cc", DomainRuleType.ALLOW);
        final var kept = link(10L, "https://gableci.hrva.cc/menu", user(1L, "alice@example.com"));
        final var blocked = link(11L, "https://omaehhm.com/a", null);

        final var result = moderationService.blockDomains(List.of("gableci.hrva.cc", "omaehhm.com"), "Phishing", ADMIN, "admin-bulk");

        assertThat(result).isEqualTo(new DomainBulkBlockResponse(List.of(new DomainBulkBlockResponse.Blocked("omaehhm.com", 1, 0, 0)),
                List.of(new DomainBulkBlockResponse.Skipped("gableci.hrva.cc", "Allowed by a rule")), 1, 0));
        assertThat(trusted.getType()).isEqualTo(DomainRuleType.ALLOW);
        assertThat(trusted.getReason()).isEqualTo("seeded");
        assertThat(kept.isActive()).isTrue();
        assertThat(blocked.isActive()).isFalse();
        verify(auditLogService, never()).log(anyString(), any(), anyString(), eq("gableci.hrva.cc"), anyString());
        verifyNoInteractions(sendingEmailService);
    }

    @Test
    void blockingSeveralDomainsListsEachFailureWithItsReasonAndBlocksTheRest() {
        link(10L, "https://omaehhm.com/a", null);
        final var unsaved = link(11L, "https://fvvxctw.com/b", null);
        link(12L, "https://padlet.com/c", null);
        doThrow(new DataAccessResourceFailureException("connection to 10.0.0.5:5432 refused"))
                .when(domainRuleRepository).save(argThat((DomainRule rule) -> rule != null && "fvvxctw.com".equals(rule.getDomain())));

        final var result = moderationService.blockDomains(List.of("com", "omaehhm.com", "203.0.113.7", "fvvxctw.com", "padlet.com"),
                "Phishing", ADMIN, "admin-bulk");

        assertThat(result.blocked()).containsExactly(new DomainBulkBlockResponse.Blocked("omaehhm.com", 1, 0, 0),
                new DomainBulkBlockResponse.Blocked("padlet.com", 1, 0, 0));
        assertThat(result.skipped()).containsExactly(
                new DomainBulkBlockResponse.Skipped("com", NOT_A_DOMAIN),
                new DomainBulkBlockResponse.Skipped("203.0.113.7", NOT_A_DOMAIN),
                new DomainBulkBlockResponse.Skipped("fvvxctw.com", "Blocking this domain failed. Try again."));
        assertThat(result.linksDeactivated()).isEqualTo(2);
        assertThat(unsaved.isActive()).isTrue();
        assertThat(rules).containsOnlyKeys("omaehhm.com", "padlet.com");
    }

    @Test
    void blockingSeveralDomainsReblocksAnAlreadyBlockedDomainLikeASingleBlock() {
        final var existing = rule("omaehhm.com", DomainRuleType.BLOCK);
        final var reactivatedByHand = link(10L, "https://ll.omaehhm.com/a", null);

        final var result = moderationService.blockDomains(List.of("omaehhm.com"), "Phishing", ADMIN, "admin-bulk");

        assertThat(result.blocked()).containsExactly(new DomainBulkBlockResponse.Blocked("omaehhm.com", 1, 0, 0));
        assertThat(reactivatedByHand.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
        assertThat(existing)
                .extracting(DomainRule::getType, DomainRule::getReason, DomainRule::getCreatedBy, DomainRule::getCreatedAt)
                .containsExactly(DomainRuleType.BLOCK, "Phishing", "system", RULE_CREATED_AT);
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "omaehhm.com", "reason: Phishing, links: 1, via: admin-bulk");
    }

    @Test
    void aDomainSentTwiceInOneBulkBlockIsBlockedOnce() {
        link(10L, "https://omaehhm.com/a", null);

        final var result = moderationService.blockDomains(List.of("omaehhm.com", " OMAEHHM.com "), "Phishing", ADMIN, "admin-bulk");

        assertThat(result).isEqualTo(new DomainBulkBlockResponse(List.of(new DomainBulkBlockResponse.Blocked("omaehhm.com", 1, 0, 0)), List.of(), 1, 0));
        verify(domainRuleRepository, times(1)).save(any(DomainRule.class));
        verify(auditLogService, times(1)).log(anyString(), any(), anyString(), anyString(), anyString());
    }

    @Test
    void blockingSeveralDomainsReadsTheActiveLinksOnceForAllOfThem() {
        link(10L, "https://ll.omaehhm.com/a", null);
        link(11L, "https://fvvxctw.com/b", null);
        link(12L, "https://www.padlet.com/c", null);
        link(13L, "https://example.org/", null);

        final var result = moderationService.blockDomains(List.of("omaehhm.com", "fvvxctw.com", "padlet.com"), "Phishing", ADMIN, "admin-bulk");

        assertThat(result.blocked()).containsExactly(new DomainBulkBlockResponse.Blocked("omaehhm.com", 1, 0, 0),
                new DomainBulkBlockResponse.Blocked("fvvxctw.com", 1, 0, 0), new DomainBulkBlockResponse.Blocked("padlet.com", 1, 0, 0));
        verify(urlRepository, times(1)).findActiveDestinationsAfter(anyLong(), any(Pageable.class));
        verify(domainRuleRepository, times(1)).findAll();
        assertThat(links.get(13L).isActive()).isTrue();
    }

    @Test
    void aDomainWhoseAuditEntryFailsIsStillReportedAsBlockedAndTheRestGoOn() {
        final var alice = user(1L, "alice@example.com");
        final var first = link(10L, "https://omaehhm.com/a", alice);
        final var second = link(11L, "https://fvvxctw.com/b", alice);
        doThrow(new DataAccessResourceFailureException("connection to 10.0.0.5:5432 refused"))
                .when(auditLogService).log(eq(ADMIN), eq(AuditAction.BLOCK_DOMAIN), eq("Domain"), eq("omaehhm.com"), anyString());

        final var result = moderationService.blockDomains(List.of("omaehhm.com", "fvvxctw.com"), "Phishing", ADMIN, "admin-bulk");

        assertThat(result).isEqualTo(new DomainBulkBlockResponse(
                List.of(new DomainBulkBlockResponse.Blocked("omaehhm.com", 1, 0, 0), new DomainBulkBlockResponse.Blocked("fvvxctw.com", 1, 0, 0)), List.of(), 2, 0));
        assertThat(List.of(first, second)).allSatisfy(url -> assertThat(url.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE));
        verify(auditLogService).log(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", "fvvxctw.com", "reason: Phishing, links: 1, via: admin-bulk");
        verify(sendingEmailService).sendEmailUrlsBlocked(alice, List.of(first, second));
    }

    @Test
    void everyRuleIsSavedBeforeTheScanStarts() {
        link(10L, "https://ll.omaehhm.com/a", null);
        link(11L, "https://fvvxctw.com/b", null);
        link(12L, "https://padlet.com/c", null);

        moderationService.blockDomains(List.of("omaehhm.com", "fvvxctw.com", "padlet.com"), "Phishing", ADMIN, "admin-bulk");

        final var order = inOrder(domainRuleRepository, urlRepository);
        order.verify(domainRuleRepository, times(3)).save(any(DomainRule.class));
        order.verify(domainRuleRepository).findAll();
        order.verify(urlRepository).findActiveDestinationsAfter(anyLong(), any(Pageable.class));
    }

    @Test
    void aLinkCreatedWhileTheRulesAreSavedIsBlocked() {
        final var alice = user(1L, "alice@example.com");
        link(10L, "https://omaehhm.com/a", null);
        final var createdMeanwhile = new ArrayList<Url>();
        doAnswer(invocation -> {
            final DomainRule rule = invocation.getArgument(0);
            rules.put(rule.getDomain(), rule);
            if ("padlet.com".equals(rule.getDomain())) {
                createdMeanwhile.add(link(20L, "https://new.omaehhm.com/late", alice));
            }
            return rule;
        }).when(domainRuleRepository).save(any(DomainRule.class));

        final var result = moderationService.blockDomains(List.of("omaehhm.com", "fvvxctw.com", "padlet.com"), "Phishing", ADMIN, "admin-bulk");

        assertThat(createdMeanwhile).singleElement().satisfies(url -> {
            assertThat(url.isActive()).isFalse();
            assertThat(url.getBlockReason()).isEqualTo(BlockReason.DOMAIN_RULE);
            assertThat(url.getBlockDetail()).isEqualTo("omaehhm.com");
        });
        assertThat(result).isEqualTo(new DomainBulkBlockResponse(List.of(new DomainBulkBlockResponse.Blocked("omaehhm.com", 2, 0, 0),
                new DomainBulkBlockResponse.Blocked("fvvxctw.com", 0, 0, 0), new DomainBulkBlockResponse.Blocked("padlet.com", 0, 0, 0)), List.of(), 2, 0));
        verify(sendingEmailService).sendEmailUrlBlocked(alice, createdMeanwhile.getFirst());
    }

    @Test
    void aRuleThatFailsToSaveIsSkippedAndNotScanned() {
        link(10L, "https://omaehhm.com/a", null);
        final var unsaved = link(11L, "https://fvvxctw.com/b", null);
        link(12L, "https://padlet.com/c", null);
        doThrow(new DataAccessResourceFailureException("connection to 10.0.0.5:5432 refused"))
                .when(domainRuleRepository).save(argThat((DomainRule rule) -> rule != null && "fvvxctw.com".equals(rule.getDomain())));

        final var result = moderationService.blockDomains(List.of("omaehhm.com", "fvvxctw.com", "padlet.com"), "Phishing", ADMIN, "admin-bulk");

        assertThat(result).isEqualTo(new DomainBulkBlockResponse(
                List.of(new DomainBulkBlockResponse.Blocked("omaehhm.com", 1, 0, 0), new DomainBulkBlockResponse.Blocked("padlet.com", 1, 0, 0)),
                List.of(new DomainBulkBlockResponse.Skipped("fvvxctw.com", "Blocking this domain failed. Try again.")), 2, 0));
        assertThat(unsaved.isActive()).isTrue();
        assertThat(rules).containsOnlyKeys("omaehhm.com", "padlet.com");
        verify(urlRepository, never()).findById(11L);
        verify(auditLogService, never()).log(anyString(), any(), anyString(), eq("fvvxctw.com"), anyString());
        final var order = inOrder(domainRuleRepository, urlRepository);
        order.verify(domainRuleRepository, times(3)).save(any(DomainRule.class));
        order.verify(urlRepository).findActiveDestinationsAfter(anyLong(), any(Pageable.class));
    }

    @Test
    void aScanFailureAfterTheRulesAreSavedLogsEachDomainAndRefuses() {
        final var alice = user(1L, "alice@example.com");
        final var first = link(10L, "https://omaehhm.com/a", alice);
        when(urlRepository.findActiveDestinationsAfter(anyLong(), any(Pageable.class)))
                .thenThrow(new DataAccessResourceFailureException("connection to 10.0.0.5:5432 refused"));

        assertThatThrownBy(() -> moderationService.blockDomains(List.of("omaehhm.com", "fvvxctw.com", "padlet.com"), "Phishing", ADMIN,
                "admin-bulk"))
                .isInstanceOf(BulkBlockIncompleteException.class)
                .hasMessage("The domains are blocked, but turning off their links failed. Block the same domains again to finish.");

        assertThat(rules.values())
                .extracting(DomainRule::getDomain, DomainRule::getType)
                .containsExactlyInAnyOrder(
                        tuple("omaehhm.com", DomainRuleType.BLOCK),
                        tuple("fvvxctw.com", DomainRuleType.BLOCK),
                        tuple("padlet.com", DomainRuleType.BLOCK));
        List.of("omaehhm.com", "fvvxctw.com", "padlet.com").forEach(domain -> verify(auditLogService)
                .logFailure(ADMIN, AuditAction.BLOCK_DOMAIN, "Domain", domain, "reason: Phishing, via: admin-bulk, scan failed"));
        verify(auditLogService, never()).log(anyString(), any(), anyString(), anyString(), anyString());
        verifyNoMoreInteractions(auditLogService);
        verifyNoInteractions(sendingEmailService);
        assertThat(first.isActive()).isTrue();
    }

    @Test
    void aScanFailureStillRefusesWhenItsAuditEntriesFailToWrite() {
        when(urlRepository.findActiveDestinationsAfter(anyLong(), any(Pageable.class)))
                .thenThrow(new DataAccessResourceFailureException("connection to 10.0.0.5:5432 refused"));
        doThrow(new DataAccessResourceFailureException("connection to 10.0.0.5:5432 refused"))
                .when(auditLogService).logFailure(anyString(), any(), anyString(), anyString(), anyString());

        assertThatThrownBy(() -> moderationService.blockDomains(List.of("omaehhm.com", "fvvxctw.com"), "Phishing", ADMIN, "admin-bulk"))
                .isInstanceOf(BulkBlockIncompleteException.class);

        verify(auditLogService, times(2)).logFailure(anyString(), any(), anyString(), anyString(), anyString());
    }

    private TransactionOperations recordingTransactions() {
        return new TransactionOperations() {
            @Override
            public <T> T execute(final TransactionCallback<T> action) {
                savedPerTransaction.add(new ArrayList<>());
                inTransaction = true;
                try {
                    return action.doInTransaction(new SimpleTransactionStatus());
                } finally {
                    inTransaction = false;
                }
            }
        };
    }

    private void openReviews(final Long... urlIds) {
        when(reviewQueueService.openUrlIds(anyCollection())).thenReturn(Set.of(urlIds));
    }

    private List<LinkDestination> page(final long afterId, final Pageable pageable, final Predicate<Url> filter) {
        return links.values().stream()
                .filter(url -> url.getId() > afterId)
                .filter(filter)
                .limit(pageable.getPageSize())
                .map(url -> new LinkDestination(url.getId(), url.getLongUrl()))
                .toList();
    }

    private List<Long> ids(final Predicate<Url> filter) {
        return links.values().stream().filter(filter).map(Url::getId).toList();
    }

    private static boolean ownedBy(final Url url, final User user) {
        return url.getOwner() != null && Objects.equals(url.getOwner().getId(), user.getId());
    }

    private Url link(final long id, final String longUrl, final User owner) {
        final var url = Url.builder().id(id).shortUrl("s" + id).longUrl(longUrl).owner(owner).active(true).build();
        links.put(id, url);
        return url;
    }

    private Url inReviewWithTheWarningPage(final long id, final String longUrl) {
        final var url = flaggedLink(id, longUrl);
        url.setWarningPageForReview(true);
        return url;
    }

    private Url flaggedLink(final long id, final String longUrl) {
        final var url = link(id, longUrl, null);
        url.setWarningPage(true);
        return url;
    }

    private Url blocked(final long id, final String longUrl, final BlockReason reason, final User owner) {
        final var url = link(id, longUrl, owner);
        url.setActive(false);
        url.setBlockReason(reason);
        url.setBlockDetail(reason == BlockReason.BLOCKLIST ? "URLhaus" : "detail");
        url.setBlockedAt(BLOCKED_AT);
        return url;
    }

    private Url held(final long id, final String longUrl) {
        final var url = blocked(id, longUrl, BlockReason.CAMPAIGN, null);
        url.setBlockDetail("/wqamhcsom?r&t");
        return url;
    }

    @SuppressWarnings("unchecked")
    private static Specification<DomainRule> anySpecification() {
        return any(Specification.class);
    }

    private DomainRule rule(final String domain, final DomainRuleType type) {
        final var rule = DomainRule.builder().id((long) rules.size() + 1).domain(domain).type(type).reason("seeded").createdBy("system")
                .createdAt(RULE_CREATED_AT).build();
        rules.put(domain, rule);
        return rule;
    }

    private static LinkReview review(final Url url) {
        return LinkReview.builder().id(url.getId()).url(url).reasons("login or verification lure").flaggedAt(LocalDateTime.now()).build();
    }

    private static CustomDomain customDomain(final long id, final String hostname, final CustomDomainStatus status,
                                             final DomainDisableReason disabledReason) {
        return CustomDomain.builder().id(id).hostname(hostname).hostnameKey(hostname).status(status).cloudflareId("cf-" + id)
                .disabledReason(disabledReason).build();
    }

    private static User user(final long id, final String email) {
        return User.builder().id(id).email(email).active(true).build();
    }

}
