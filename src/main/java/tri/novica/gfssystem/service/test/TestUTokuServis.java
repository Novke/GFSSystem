package tri.novica.gfssystem.service.test;

import org.springframework.stereotype.Service;
import tri.novica.gfssystem.dto.test.online.TestUTokuInfo;
import tri.novica.gfssystem.repository.test.TestSmenaRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;

/**
 * Da li je negde u toku online test koji se radi samo na računaru (spec prijave na računaru 4.2, anonimni
 * {@code GET /public/nalog/test-u-toku}). Jedan upit ({@link TestSmenaRepository#postojiOtvorenUlazSamoRacunar}) sa
 * granicom {@link #PROZOR} unazad, i keš u memoriji {@link #KES}: odgovor važi za {@code [od, od + KES)} po {@code Clock}-u
 * (sat pomeren unazad pre trenutka keša pita ponovo), pa je trošak najviše jedan upit na 10 s bez obzira na broj računara.
 * Bez Spring keša i bez {@code @Transactional} (repozitorijum ima svoju transakciju, OSIV je isključen za
 * {@code /public/nalog/**}); osvežavanje je pod bravom, da istek keša pod naletom zahteva pošalje jedan upit, ne više.
 */
@Service
public class TestUTokuServis {

    /** Koliko dugo važi jednom izračunat odgovor. */
    public static final Duration KES = Duration.ofSeconds(10);
    /** Ulaz otvoren pre više od ovoga se ne računa (zaboravljen otvoren ulaz ne drži karticu danima). */
    public static final Duration PROZOR = Duration.ofHours(12);

    private final TestSmenaRepository smene;
    private final Clock clock;
    private final Object brava = new Object();

    /** Poslednji odgovor i trenutak kad je izračunat ({@code null} dok nije pitano). */
    private volatile Kes kes;

    private record Kes(Instant od, TestUTokuInfo stanje) {
        boolean vazi(Instant sada) {
            return !sada.isBefore(od) && sada.isBefore(od.plus(KES));
        }
    }

    public TestUTokuServis(TestSmenaRepository smene, Clock clock) {
        this.smene = smene;
        this.clock = clock;
    }

    public TestUTokuInfo stanje() {
        Kes k = kes;
        if (k != null && k.vazi(clock.instant())) return k.stanje();
        synchronized (brava) {
            Instant sada = clock.instant();
            k = kes;
            if (k != null && k.vazi(sada)) return k.stanje();
            LocalDateTime od = LocalDateTime.ofInstant(sada, clock.getZone()).minus(PROZOR);
            TestUTokuInfo stanje = new TestUTokuInfo(smene.postojiOtvorenUlazSamoRacunar(od));
            kes = new Kes(sada, stanje);
            return stanje;
        }
    }
}
