package tri.novica.gfssystem.service.ucenje;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Podešavanja podataka o učenju ({@code gfs.ucenje.*}, spec podataka o učenju 5): {@code belezi} je kočnica za sav upis
 * (događaji i posete; podrazumevano {@code true}), {@code stanje.cron} je raspored nedeljnog stanja materijala
 * (podrazumevano ponedeljkom u 4:30, {@code -} gasi; testovi ga gase).
 */
@ConfigurationProperties("gfs.ucenje")
public record UcenjeSvojstva(@DefaultValue("true") boolean belezi, @DefaultValue Stanje stanje) {

    public record Stanje(@DefaultValue(PODRAZUMEVANI_CRON) String cron) {}

    public static final String PODRAZUMEVANI_CRON = "0 30 4 * * MON";

    public UcenjeSvojstva {
        stanje = stanje == null ? new Stanje(PODRAZUMEVANI_CRON) : stanje;
    }
}
