package tri.novica.gfssystem.service.test;

import org.junit.jupiter.api.Test;
import tri.novica.gfssystem.entity.test.StanjePrimerka;
import tri.novica.gfssystem.entity.test.TestPrimerak;
import tri.novica.gfssystem.entity.test.TestSmena;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/** Individualno vreme online testa (odluka 8.12.2026): rok primerka teče od ulaska, a pre „Pokreni“ od „Pokreni“. */
class StanjeTestaTest {

    static final LocalDateTime POKRENUTA = LocalDateTime.of(2026, 12, 9, 10, 0);
    /** Osnovni rok: „Pokreni“ + 45 min (bez zastoja). */
    static final LocalDateTime OSNOVNI = POKRENUTA.plusMinutes(45);

    static TestSmena smena(LocalDateTime pokrenuta, LocalDateTime rok) {
        TestSmena s = new TestSmena();
        s.setUlazOtvoren(POKRENUTA.minusMinutes(10));
        s.setPokrenuta(pokrenuta);
        s.setRok(rok);
        return s;
    }

    static TestPrimerak primerak(StanjePrimerka stanje, LocalDateTime usao, int produzenje) {
        TestPrimerak p = new TestPrimerak();
        p.setStanje(stanje);
        p.setUsao(usao);
        p.setProduzenjeMin(produzenje);
        return p;
    }

    @Test
    void ulazPrePokreniPocinjeNaPokreni() {
        TestSmena s = smena(POKRENUTA, OSNOVNI);
        TestPrimerak p = primerak(StanjePrimerka.U_TOKU, POKRENUTA.minusMinutes(7), 0);
        assertEquals(Duration.ZERO, StanjeTesta.kasnjenje(s, p));
        assertEquals(OSNOVNI, StanjeTesta.rok(s, p));
    }

    @Test
    void kasniUlazDobijaPunoVremeOdUlaska() {
        TestSmena s = smena(POKRENUTA, OSNOVNI);
        TestPrimerak p = primerak(StanjePrimerka.U_TOKU, POKRENUTA.plusMinutes(5).plusSeconds(12), 0);
        assertEquals(POKRENUTA.plusMinutes(5).plusSeconds(12).plusMinutes(45), StanjeTesta.rok(s, p));
    }

    @Test
    void produzenjeINadoknadaSeSabiraju() {
        // osnovni rok nosi nadoknadu zastoja od 3 min (NadoknadaZastoja pomera test_smene.rok)
        TestSmena s = smena(POKRENUTA, OSNOVNI.plusMinutes(3));
        TestPrimerak rano = primerak(StanjePrimerka.U_TOKU, POKRENUTA.minusMinutes(1), 10);
        TestPrimerak kasno = primerak(StanjePrimerka.U_TOKU, POKRENUTA.plusMinutes(20), 10);
        assertEquals(OSNOVNI.plusMinutes(13), StanjeTesta.rok(s, rano));
        assertEquals(POKRENUTA.plusMinutes(20 + 45 + 3 + 10), StanjeTesta.rok(s, kasno));
    }

    @Test
    void istekPoRokuPrimerkaSaTolerancijom() {
        TestSmena s = smena(POKRENUTA, OSNOVNI);
        TestPrimerak rano = primerak(StanjePrimerka.U_TOKU, POKRENUTA, 0);
        TestPrimerak kasno = primerak(StanjePrimerka.U_TOKU, POKRENUTA.plusMinutes(15), 0);
        LocalDateTime sada = OSNOVNI.plusSeconds(StanjeTesta.TOLERANCIJA_SEKUNDI + 1);
        assertTrue(StanjeTesta.istekao(s, rano, sada));
        assertFalse(StanjeTesta.istekao(s, kasno, sada), "kasni ulaz ima još 15 min");
        assertFalse(StanjeTesta.istekao(s, rano, OSNOVNI.plusSeconds(StanjeTesta.TOLERANCIJA_SEKUNDI)));
    }

    @Test
    void neusliNemaRokNegoKrajCekanja() {
        TestSmena s = smena(POKRENUTA, OSNOVNI);
        TestPrimerak p = primerak(StanjePrimerka.DODELJEN, null, 5);
        assertFalse(StanjeTesta.usao(p));
        assertNull(StanjeTesta.rok(s, p));
        assertFalse(StanjeTesta.istekao(s, p, OSNOVNI.plusHours(5)));
        assertEquals(OSNOVNI.plusMinutes(5).plus(StanjeTesta.CEKANJE_NEUSLIH), StanjeTesta.krajCekanja(s, p));
    }

    @Test
    void prePokreniNemaRoka() {
        TestSmena s = smena(null, null);
        TestPrimerak p = primerak(StanjePrimerka.U_TOKU, POKRENUTA.minusMinutes(3), 0);
        assertNull(StanjeTesta.rok(s, p));
        assertNull(StanjeTesta.krajCekanja(s, p));
        assertEquals(Duration.ZERO, StanjeTesta.kasnjenje(s, p));
    }

    @Test
    void bezPrimerkaOsnovniRok() {
        TestSmena s = smena(POKRENUTA, OSNOVNI);
        assertEquals(OSNOVNI, StanjeTesta.rok(s, null));
        // predat primerak bez usao (stari podaci) se računa kao ušao od „Pokreni“
        assertEquals(OSNOVNI, StanjeTesta.rok(s, primerak(StanjePrimerka.PREDAT, null, 0)));
    }
}
