package tri.novica.gfssystem.service.ucenje;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.UrlPathHelper;
import tri.novica.gfssystem.entity.ucenje.VrstaDogadjaja;
import tri.novica.gfssystem.security.StudentAutentikacija;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Događaj {@link VrstaDogadjaja#NALOG} (spec podataka o učenju 4.1): student je otvorio svoj nalog. Presretač je registrovan
 * na {@code /public/nalog/**} ({@code UcenjeConfig}) i u {@link #afterCompletion} beleži jedan red, ali samo kad je sve
 * ovo tačno:
 * <ul>
 *   <li>odgovor je 2xx i obrada nije završila izuzetkom (404, 403, 409 ne beleže ništa);</li>
 *   <li>zahtev nosi studentsku sesiju koja nije računar u učionici ({@link StudentAutentikacija#racunar()}; nastavnik i
 *       anoniman zahtev nemaju studentsku sesiju);</li>
 *   <li>putanja nije pod nekim od {@link #IZUZETO}: polling (čas, ankete, zvono, stanje), online test i računar, prijava
 *       kodom, merenje ({@code /poseta}, {@code /dogadjaj}: sažetak posete stiže i sa {@code pagehide} posle odlaska, pa nije
 *       poseta nalogu). Granica je tačna: {@code /cas} izuzima {@code /cas} i {@code /cas/...}, ali ne {@code /casovi};</li>
 *   <li>isti uređaj nije pokušao upis {@code NALOG} u poslednjih {@link #PRAG} (prag po {@code uredjajId}, u memoriji jednog
 *       backend-a; restart ga briše, pa posle restarta može da dođe jedan red više).</li>
 * </ul>
 * Prag pamti vreme poslednjeg <i>pokušaja</i> upisa: vreme se upiše u mapu pre poziva {@link DnevnikUcenja#zabelezi}, pa i
 * pokušaj koji ne ostavi red (upis padne ili je {@code gfs.ucenje.belezi=false}) blokira uređaj narednih {@link #PRAG}.
 * Zahtevi odbijeni zbog praga ga ne pomeraju. Unosi stariji od
 * {@link #ZADRZAVANJE} se brišu usput (najviše jednom na {@link #PRAG}). Presretač nije Spring bean, jer {@code @WebMvcTest}
 * preseci učitavaju svaki {@code HandlerInterceptor} bean, a tamo {@link DnevnikUcenja} ne postoji. Upis ide preko
 * {@link DnevnikUcenja}, koji nikad ne baca; i pored toga ovde ništa ne sme da obori odgovor.
 */
@Slf4j
public final class NalogPresretac implements HandlerInterceptor {

    /** Najviše jedan {@code NALOG} po uređaju u ovom periodu. */
    static final Duration PRAG = Duration.ofMinutes(10);

    /** Unosi praga stariji od ovoga se brišu (mnogo duže od praga, pa brisanje ne menja nijednu odluku). */
    static final Duration ZADRZAVANJE = Duration.ofHours(1);

    static final String NALOG = "/public/nalog";

    /** Putanje pod {@value #NALOG} koje ne prave {@code NALOG} (spec 4.1): same ili sa bilo čim posle {@code /}. */
    static final List<String> IZUZETO = List.of(
            "/cas", "/ankete", "/obavestenja", "/testovi", "/racunar", "/kod", "/prijava", "/pomoc", "/stanje",
            "/poseta", "/dogadjaj");

    private final DnevnikUcenja dnevnik;
    private final Clock clock;
    private final ConcurrentHashMap<Long, Instant> poslednji = new ConcurrentHashMap<>();
    private final AtomicReference<Instant> poslednjeCiscenje = new AtomicReference<>(Instant.MIN);

    public NalogPresretac(DnevnikUcenja dnevnik, Clock clock) {
        this.dnevnik = Objects.requireNonNull(dnevnik, "dnevnik");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void afterCompletion(HttpServletRequest zahtev, HttpServletResponse odgovor, Object handler, Exception ex) {
        try {
            if (ex != null || odgovor.getStatus() < 200 || odgovor.getStatus() >= 300) {
                return;
            }
            Optional<StudentAutentikacija> s = StudentAutentikacija.trenutna();
            if (s.isEmpty() || s.get().racunar() || s.get().uredjajId() == null) {
                return;
            }
            if (!racunaSe(UrlPathHelper.defaultInstance.getPathWithinApplication(zahtev))) {
                return;
            }
            if (propusti(s.get().uredjajId(), clock.instant())) {
                dnevnik.zabelezi(VrstaDogadjaja.NALOG, null, null);
            }
        } catch (RuntimeException e) {
            // samo klasa: poruka može da nosi putanju ili id
            log.warn("NALOG nije zabeležen ({})", e.getClass().getSimpleName());
        }
    }

    /** Da li putanja (dekodirana, u okviru aplikacije) pravi {@code NALOG}: pod {@value #NALOG}, a nije pod {@link #IZUZETO}. */
    static boolean racunaSe(String put) {
        if (put == null || !pod(put, NALOG)) {
            return false;
        }
        for (String izuzeto : IZUZETO) {
            if (pod(put, NALOG + izuzeto)) {
                return false;
            }
        }
        return true;
    }

    /** {@code put} je tačno {@code prefiks} ili počinje sa {@code prefiks + "/"} ({@code /cas} ne pokriva {@code /casovi}). */
    private static boolean pod(String put, String prefiks) {
        return put.equals(prefiks) || put.startsWith(prefiks + "/");
    }

    /**
     * Prag po uređaju: {@code true} kad uređaj nije imao pokušaj upisa {@code NALOG} u poslednjih {@link #PRAG}; tada odmah
     * pamti {@code sada} kao vreme pokušaja (pre upisa, bez obzira na to da li će red nastati). Sat vraćen unazad za više od
     * praga ponovo dozvoljava upis.
     */
    boolean propusti(long uredjajId, Instant sada) {
        ocistiAkoTreba(sada);
        boolean[] upisi = {false};
        poslednji.compute(uredjajId, (k, pre) -> {
            if (pre != null && Duration.between(pre, sada).abs().compareTo(PRAG) < 0) {
                return pre;
            }
            upisi[0] = true;
            return sada;
        });
        return upisi[0];
    }

    /** Broj zapamćenih uređaja (za test čišćenja). */
    int zapamceno() {
        return poslednji.size();
    }

    private void ocistiAkoTreba(Instant sada) {
        Instant pre = poslednjeCiscenje.get();
        if (!pre.equals(Instant.MIN) && Duration.between(pre, sada).abs().compareTo(PRAG) < 0) {
            return;
        }
        if (!poslednjeCiscenje.compareAndSet(pre, sada)) {
            return;
        }
        Instant granica = sada.minus(ZADRZAVANJE);
        poslednji.values().removeIf(v -> v.isBefore(granica));
    }
}
