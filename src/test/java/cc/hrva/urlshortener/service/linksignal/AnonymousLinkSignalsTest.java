package cc.hrva.urlshortener.service.linksignal;

import cc.hrva.urlshortener.configuration.properties.AppProperties;
import cc.hrva.urlshortener.dto.LinkVerdict.Outcome;
import cc.hrva.urlshortener.service.DomainAgeService;
import cc.hrva.urlshortener.service.SuspiciousUrlService;
import cc.hrva.urlshortener.service.impl.DefaultSettingsService;
import cc.hrva.urlshortener.service.linksignal.AnonymousLinkSignals.Signals;
import cc.hrva.urlshortener.service.rdap.DomainAge;
import cc.hrva.urlshortener.service.settings.SettingKey;
import cc.hrva.urlshortener.service.settings.SettingsServiceFixtures;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AnonymousLinkSignalsTest {

    private static final RandomLookingLabels LABELS = new RandomLookingLabels();
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 30);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-30T10:00:00Z"), ZoneOffset.UTC);
    private static final String RANDOM_LINK = "https://ll.xdvqnxj.com/wqamhcsom/?r=plfN8D";
    private static final String RANDOM_HOST = "ll.xdvqnxj.com";
    private static final String SHOP_LINK = "https://payreceive.shop/i-YmdSmJmBCOvR/";

    private final DefaultSettingsService settingsService = SettingsServiceFixtures.defaults(new AppProperties());

    @Mock
    private DomainAgeService domainAgeService;

    @Mock
    private SuspiciousUrlService suspiciousUrlService;

    private AnonymousLinkSignals anonymousLinkSignals;

    @BeforeEach
    void setUp() {
        anonymousLinkSignals = new AnonymousLinkSignals(LABELS, domainAgeService, suspiciousUrlService, settingsService, CLOCK);
        lenient().when(domainAgeService.age(any())).thenReturn(DomainAge.unknown());
    }

    @Test
    void randomAndYoungIsFlagged() {
        when(domainAgeService.age(RANDOM_HOST)).thenReturn(DomainAge.registered(TODAY.minusDays(10)));

        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.CLEAN)).isEqualTo(new Signals(true, Optional.of(TODAY.minusDays(10)), true, List.of()));
    }

    @Test
    void randomAndUnknownAgeIsFlagged() {
        when(domainAgeService.age(RANDOM_HOST)).thenReturn(DomainAge.unknown());

        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.FLAG)).isEqualTo(new Signals(true, Optional.empty(), true, List.of()));
    }

    @Test
    void randomButOldIsNot() {
        when(domainAgeService.age(RANDOM_HOST)).thenReturn(DomainAge.registered(TODAY.minusDays(400)));

        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.CLEAN)).isEqualTo(new Signals(false, Optional.of(TODAY.minusDays(400)), false, List.of()));
    }

    @Test
    void aDomainExactlyAsOldAsTheMaximumNoLongerCounts() {
        when(domainAgeService.age(RANDOM_HOST)).thenReturn(DomainAge.registered(TODAY.minusDays(365)), DomainAge.registered(TODAY.minusDays(364)));

        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.CLEAN).randomLooking()).isFalse();
        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.CLEAN).randomLooking()).isTrue();
    }

    @Test
    void theMaximumAgeComesFromSettings() {
        when(domainAgeService.age(RANDOM_HOST)).thenReturn(DomainAge.registered(TODAY.minusDays(40)));
        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.CLEAN).randomLooking()).isTrue();

        SettingsServiceFixtures.change(settingsService, SettingKey.RANDOM_DOMAIN_MAX_AGE_DAYS, 30);

        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.CLEAN).randomLooking()).isFalse();
    }

    @Test
    void theReviewSwitchDoesNotChangeTheSignal() {
        when(domainAgeService.age(RANDOM_HOST)).thenReturn(DomainAge.unknown());
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.RANDOM_DOMAIN_REVIEW);

        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.CLEAN).randomLooking()).isTrue();
    }

    @Test
    void aRealLookingYoungDomainIsNotRandomButKeepsItsAge() {
        when(domainAgeService.age("www.jutarnji.hr")).thenReturn(DomainAge.registered(TODAY.minusDays(3)));

        assertThat(anonymousLinkSignals.signalsFor("https://www.jutarnji.hr/vijesti", Outcome.CLEAN))
                .isEqualTo(new Signals(false, Optional.of(TODAY.minusDays(3)), true, List.of()));
    }

    @Test
    void aKnownYoungDomainGetsTheWarningPage() {
        when(domainAgeService.age("www.jutarnji.hr")).thenReturn(DomainAge.registered(TODAY.minusDays(364)), DomainAge.registered(TODAY.minusDays(365)));

        assertThat(anonymousLinkSignals.signalsFor("https://www.jutarnji.hr/vijesti", Outcome.CLEAN).warningPage()).isTrue();
        assertThat(anonymousLinkSignals.signalsFor("https://www.jutarnji.hr/vijesti", Outcome.CLEAN).warningPage()).isFalse();
    }

    @Test
    void anUnknownAgeAloneGivesNoWarningPage() {
        when(domainAgeService.age("www.jutarnji.hr")).thenReturn(DomainAge.unknown());

        assertThat(anonymousLinkSignals.signalsFor("https://www.jutarnji.hr/vijesti", Outcome.FLAG))
                .isEqualTo(new Signals(false, Optional.empty(), false, List.of()));
    }

    @Test
    void aRandomLookingDomainGetsTheWarningPageEvenWithReviewOff() {
        when(domainAgeService.age(RANDOM_HOST)).thenReturn(DomainAge.unknown());
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.RANDOM_DOMAIN_REVIEW);

        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.CLEAN).warningPage()).isTrue();
    }

    @Test
    void theWarningPageMaximumAgeComesFromSettings() {
        when(domainAgeService.age("www.jutarnji.hr")).thenReturn(DomainAge.registered(TODAY.minusDays(40)));
        assertThat(anonymousLinkSignals.signalsFor("https://www.jutarnji.hr/vijesti", Outcome.CLEAN).warningPage()).isTrue();

        SettingsServiceFixtures.change(settingsService, SettingKey.WARNING_PAGE_MAX_AGE_DAYS, 30);

        assertThat(anonymousLinkSignals.signalsFor("https://www.jutarnji.hr/vijesti", Outcome.CLEAN).warningPage()).isFalse();
    }

    @Test
    void theWarningSwitchOffGivesNoWarningPageButKeepsTheOtherSignals() {
        when(domainAgeService.age(RANDOM_HOST)).thenReturn(DomainAge.registered(TODAY.minusDays(10)));
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.WARNING_PAGE);

        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.CLEAN)).isEqualTo(new Signals(true, Optional.of(TODAY.minusDays(10)), false, List.of()));
    }

    @Test
    void everySwitchOffGivesNoSignalsAndNoLookup() {
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.SUSPICIOUS_LINK_CHECK);
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.RANDOM_DOMAIN_REVIEW);
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.WARNING_PAGE);

        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.CLEAN)).isEqualTo(Signals.none());
        verifyNoInteractions(domainAgeService);
    }

    @Test
    void theReviewSwitchAloneKeepsTheLookup() {
        when(domainAgeService.age(RANDOM_HOST)).thenReturn(DomainAge.unknown());
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.WARNING_PAGE);

        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.CLEAN)).isEqualTo(new Signals(true, Optional.empty(), false, List.of()));
        verify(domainAgeService).age(RANDOM_HOST);
    }

    @Test
    void aFailedLookupOnAHighRiskEndingGetsTheWarningPageAndAReview() {
        when(domainAgeService.age("payreceive.shop")).thenReturn(DomainAge.failed());
        when(suspiciousUrlService.findReasons(SHOP_LINK)).thenReturn(List.of("high-risk domain ending .shop"));

        assertThat(anonymousLinkSignals.signalsFor(SHOP_LINK, Outcome.CLEAN)).isEqualTo(new Signals(false, Optional.empty(), true,
                List.of("domain age lookup failed", "high-risk domain ending .shop")));
    }

    @Test
    void aFailedLookupOnAnOrdinaryEndingChangesNothing() {
        when(domainAgeService.age("www.jutarnji.hr")).thenReturn(DomainAge.failed());
        when(suspiciousUrlService.findReasons("https://www.jutarnji.hr/vijesti")).thenReturn(List.of("link shortener"));

        assertThat(anonymousLinkSignals.signalsFor("https://www.jutarnji.hr/vijesti", Outcome.CLEAN))
                .isEqualTo(new Signals(false, Optional.empty(), false, List.of()));
    }

    @Test
    void aRegistryWithoutDatesOnAHighRiskEndingChangesNothing() {
        lenient().when(suspiciousUrlService.findReasons(SHOP_LINK)).thenReturn(List.of("high-risk domain ending .shop"));

        assertThat(anonymousLinkSignals.signalsFor(SHOP_LINK, Outcome.CLEAN)).isEqualTo(new Signals(false, Optional.empty(), false, List.of()));
    }

    @Test
    void aFailedLookupKeepsTheReviewWhileTheWarningPageIsOff() {
        when(domainAgeService.age("payreceive.shop")).thenReturn(DomainAge.failed());
        when(suspiciousUrlService.findReasons(SHOP_LINK)).thenReturn(List.of("high-risk domain ending .shop"));
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.WARNING_PAGE);
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.RANDOM_DOMAIN_REVIEW);

        assertThat(anonymousLinkSignals.signalsFor(SHOP_LINK, Outcome.CLEAN)).isEqualTo(new Signals(false, Optional.empty(), false,
                List.of("domain age lookup failed", "high-risk domain ending .shop")));
    }

    @Test
    void theSuspiciousLinkCheckOffIgnoresAFailedLookup() {
        when(domainAgeService.age("payreceive.shop")).thenReturn(DomainAge.failed());
        SettingsServiceFixtures.turnOff(settingsService, SettingKey.SUSPICIOUS_LINK_CHECK);

        assertThat(anonymousLinkSignals.signalsFor(SHOP_LINK, Outcome.CLEAN)).isEqualTo(new Signals(false, Optional.empty(), false, List.of()));
    }

    @Test
    void anAllowedVerdictGivesNoSignals() {
        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.ALLOWED)).isEqualTo(Signals.none());
        verifyNoInteractions(domainAgeService);
    }

    @ParameterizedTest
    @EnumSource(value = Outcome.class, names = {"CLEAN", "FLAG"})
    void everyOtherVerdictLooksTheDomainUp(final Outcome outcome) {
        anonymousLinkSignals.signalsFor(RANDOM_LINK, outcome);

        verify(domainAgeService).age(RANDOM_HOST);
    }

    @Test
    void anIpAddressOrNoHostGivesNoSignals() {
        assertThat(anonymousLinkSignals.signalsFor("http://203.0.113.7/xdvqnxj", Outcome.CLEAN)).isEqualTo(Signals.none());
        assertThat(anonymousLinkSignals.signalsFor("http://[2001:db8::1]/xdvqnxj", Outcome.CLEAN)).isEqualTo(Signals.none());
        assertThat(anonymousLinkSignals.signalsFor("not a url", Outcome.CLEAN)).isEqualTo(Signals.none());
        verifyNoInteractions(domainAgeService);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aFailingAgeLookupCountsAsUnknownAge(final CapturedOutput output) {
        when(domainAgeService.age(any())).thenThrow(new IllegalStateException("rdap.example down"));

        assertThat(anonymousLinkSignals.signalsFor(RANDOM_LINK, Outcome.CLEAN)).isEqualTo(new Signals(true, Optional.empty(), true, List.of()));
        assertThat(output).containsOnlyOnce("Domain age lookup for the link signals failed exception=java.lang.IllegalStateException")
                .doesNotContain("rdap.example", "xdvqnxj");
    }

    @Test
    void noSignalsAreNotRandomAndHaveNoAge() {
        assertThat(Signals.none()).isEqualTo(new Signals(false, Optional.empty(), false, List.of()));
        assertThat(AnonymousLinkSignals.RANDOM_LOOKING_DOMAIN).isEqualTo("Random-looking domain");
    }

}
