package cc.hrva.urlshortener.service.linksignal;

import cc.hrva.urlshortener.service.DomainAgeService;
import cc.hrva.urlshortener.service.SettingsService;
import cc.hrva.urlshortener.service.SuspiciousUrlService;
import cc.hrva.urlshortener.service.rdap.DomainAge;
import java.time.Clock;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration(proxyBeanMethods = false)
public class AnonymousLinkSignalsTestConfiguration {

    @Bean
    AnonymousLinkSignals anonymousLinkSignals(final SettingsService settingsService) {
        final var domainAgeService = Mockito.mock(DomainAgeService.class);
        Mockito.when(domainAgeService.age(ArgumentMatchers.any())).thenReturn(DomainAge.unknown());
        return new AnonymousLinkSignals(new RandomLookingLabels(), domainAgeService, Mockito.mock(SuspiciousUrlService.class), settingsService,
                Clock.systemUTC());
    }

    @Bean
    DomainAgeRetry domainAgeRetry() {
        return Mockito.mock(DomainAgeRetry.class);
    }

}
