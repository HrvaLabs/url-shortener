package cc.hrva.urlshortener.service.rdap;

import java.time.LocalDate;
import java.util.Optional;

public record DomainAge(Optional<LocalDate> registeredOn, boolean lookupFailed) {

    public static DomainAge registered(final LocalDate date) {
        return new DomainAge(Optional.of(date), false);
    }

    public static DomainAge unknown() {
        return new DomainAge(Optional.empty(), false);
    }

    public static DomainAge failed() {
        return new DomainAge(Optional.empty(), true);
    }

}
