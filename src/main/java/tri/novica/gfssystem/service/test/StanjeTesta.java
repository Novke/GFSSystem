package tri.novica.gfssystem.service.test;

import tri.novica.gfssystem.dto.test.online.FazaTesta;
import tri.novica.gfssystem.dto.test.online.StanjeOnline;
import tri.novica.gfssystem.dto.test.online.StanjePrimerkaKonzole;
import tri.novica.gfssystem.entity.test.StanjePrimerka;
import tri.novica.gfssystem.entity.test.TestPrimerak;
import tri.novica.gfssystem.entity.test.TestSmena;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** Stanja online testa i primerka izvedena iz smene i primerka (plan 4.3 i 5); čiste funkcije. */
public final class StanjeTesta {

    /** Izmena stigla do ovoliko posle roka se još prima (spec 12). */
    public static final int TOLERANCIJA_SEKUNDI = 10;

    private StanjeTesta() {}

    public static StanjeOnline stanje(TestSmena s) {
        if (s == null || s.getUlazOtvoren() == null) return StanjeOnline.PRIPREMA;
        if (s.getZatvorena() != null) return StanjeOnline.ZAVRSEN;
        if (s.getPokrenuta() != null) return StanjeOnline.U_TOKU;
        return StanjeOnline.ULAZ;
    }

    /**
     * Neušli student drži smenu otvorenom (ne zatvara se sama) najviše ovoliko posle svog osnovnog roka
     * ({@link #krajCekanja}); posle toga, kad su svi ušli gotovi, smena se zatvara.
     */
    public static final Duration CEKANJE_NEUSLIH = Duration.ofHours(2);

    /**
     * Osnovni rok smene ({@code test_smene.rok}): rok studenta koji je ušao do „Pokreni“, bez produženja, tj. „Pokreni“ +
     * trajanje + nadoknada svih zastoja servera ({@link NadoknadaZastoja} pomera baš ovu kolonu). {@code null} pre „Pokreni“.
     */
    public static LocalDateTime osnovniRok(TestSmena s) {
        return s == null ? null : s.getRok();
    }

    /**
     * Individualno vreme (odluka 8.12.2026): vreme za rad teče svakom studentu od njegovog ulaska, a ko je ušao pre „Pokreni“,
     * od „Pokreni“. Kašnjenje = {@code max(0, usao - pokrenuta)}; {@code 0} pre „Pokreni“ i bez ulaska.
     */
    public static Duration kasnjenje(TestSmena s, TestPrimerak p) {
        if (s == null || s.getPokrenuta() == null || p == null || p.getUsao() == null || !p.getUsao().isAfter(s.getPokrenuta())) {
            return Duration.ZERO;
        }
        return Duration.between(s.getPokrenuta(), p.getUsao());
    }

    /**
     * Rok primerka: {@code max(usao, pokrenuta) + trajanje + produženje + nadoknada zastoja}, računato kao osnovni rok smene
     * + kašnjenje ulaska + produženje (osnovni rok već nosi „Pokreni“, trajanje i nadoknadu). {@code null} pre „Pokreni“ i
     * za primerak koji još nije ušao (njemu vreme još ne teče; vidi {@link #krajCekanja}). Bez primerka: osnovni rok.
     */
    public static LocalDateTime rok(TestSmena s, TestPrimerak p) {
        LocalDateTime osnovni = osnovniRok(s);
        if (osnovni == null) return null;
        if (p == null) return osnovni;
        if (!usao(p)) return null;
        return osnovni.plus(kasnjenje(s, p)).plusMinutes(p.getProduzenjeMin());
    }

    /** Student je ušao u test (čekaonica ili rad); predat primerak bez {@code usao} (stari podaci) se računa kao ušao. */
    public static boolean usao(TestPrimerak p) {
        return p.getUsao() != null || p.getStanje() == StanjePrimerka.U_TOKU || p.getStanje() == StanjePrimerka.PREDAT;
    }

    /**
     * Dokle neušli student drži smenu otvorenom: njegov rok da je ušao na „Pokreni“ ({@code osnovni rok + produženje}) plus
     * {@link #CEKANJE_NEUSLIH}. Do tada smena čeka zakasnele i one koji rade drugi test istog dana; „Završi“ je kraj za sve.
     */
    public static LocalDateTime krajCekanja(TestSmena s, TestPrimerak p) {
        LocalDateTime osnovni = osnovniRok(s);
        if (osnovni == null) return null;
        return osnovni.plusMinutes(p.getProduzenjeMin()).plus(CEKANJE_NEUSLIH);
    }

    /** Da li je primerak prošao rok uz toleranciju (posle toga se zaključava sa onim što je sačuvano). */
    public static boolean istekao(TestSmena s, TestPrimerak p, LocalDateTime sada) {
        LocalDateTime rok = rok(s, p);
        return rok != null && sada.isAfter(rok.plusSeconds(TOLERANCIJA_SEKUNDI));
    }

    public static boolean otvoren(TestPrimerak p) {
        return p.getStanje() == StanjePrimerka.DODELJEN || p.getStanje() == StanjePrimerka.U_TOKU;
    }

    public static StanjePrimerkaKonzole konzola(TestSmena s, TestPrimerak p) {
        return switch (p.getStanje()) {
            case DODELJEN -> StanjePrimerkaKonzole.NIJE_USAO;
            case U_TOKU -> s != null && s.getPokrenuta() != null ? StanjePrimerkaKonzole.RADI : StanjePrimerkaKonzole.CEKA;
            case PREDAT -> StanjePrimerkaKonzole.PREDAO;
            case PONISTEN -> StanjePrimerkaKonzole.PONISTEN;
        };
    }

    public static FazaTesta faza(TestSmena s, TestPrimerak p) {
        if (p.getStanje() == StanjePrimerka.PREDAT || p.getStanje() == StanjePrimerka.PONISTEN) return FazaTesta.PREDATO;
        if (s.getZatvorena() != null) return FazaTesta.ZAVRSEN;
        if (p.getStanje() == StanjePrimerka.U_TOKU) {
            return s.getPokrenuta() != null ? FazaTesta.U_TOKU : FazaTesta.CEKANJE;
        }
        return FazaTesta.ULAZ;
    }

    public static Long ms(LocalDateTime t, Clock clock) {
        return t == null ? null : t.atZone(clock.getZone() == null ? ZoneId.systemDefault() : clock.getZone()).toInstant().toEpochMilli();
    }
}
