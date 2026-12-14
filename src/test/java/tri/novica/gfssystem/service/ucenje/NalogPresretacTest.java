package tri.novica.gfssystem.service.ucenje;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import tri.novica.gfssystem.entity.ucenje.VrstaDogadjaja;
import tri.novica.gfssystem.security.StudentAutentikacija;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Pravila presretača {@code NALOG} bez baze: granice putanja, prag po uređaju, čišćenje starih unosa i obrada koja je
 * završila izuzetkom.
 */
class NalogPresretacTest {

    private static final Instant T0 = Instant.parse("2030-03-04T10:00:00Z");

    private final DnevnikUcenja dnevnik = mock(DnevnikUcenja.class);
    private final NalogPresretac presretac = new NalogPresretac(dnevnik, Clock.fixed(T0, ZoneOffset.UTC));

    @AfterEach
    void ocistiKontekst() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void izuzetakUObradiNeBeleziNalog() {
        SecurityContextHolder.getContext().setAuthentication(new StudentAutentikacija(1L, 7L));
        MockHttpServletRequest zahtev = new MockHttpServletRequest("GET", "/public/nalog/ja");
        MockHttpServletResponse odgovor = new MockHttpServletResponse();   // status 200: odlučuje samo izuzetak

        presretac.afterCompletion(zahtev, odgovor, new Object(), new IllegalStateException("neobrađen izuzetak"));
        verify(dnevnik, never()).zabelezi(any(), any(), any());
        assertEquals(0, presretac.zapamceno(), "neuspela obrada ne troši prag uređaja");

        // kontrola: isti zahtev bez izuzetka beleži NALOG (i prag ga posle ne pušta ponovo)
        presretac.afterCompletion(zahtev, odgovor, new Object(), null);
        presretac.afterCompletion(zahtev, odgovor, new Object(), null);
        verify(dnevnik, times(1)).zabelezi(VrstaDogadjaja.NALOG, null, null);
    }

    @Test
    void granicePutanja() {
        assertTrue(NalogPresretac.racunaSe("/public/nalog/ja"));
        assertTrue(NalogPresretac.racunaSe("/public/nalog/predmeti"));
        assertTrue(NalogPresretac.racunaSe("/public/nalog/predmeti/5/testovi"), "testovi predmeta nisu online test");
        assertTrue(NalogPresretac.racunaSe("/public/nalog/casovi"), "/cas ne pokriva /casovi");
        assertTrue(NalogPresretac.racunaSe("/public/nalog/casovi/najavi"));
        assertTrue(NalogPresretac.racunaSe("/public/nalog/kodovi"), "/kod ne pokriva /kodovi");
        assertTrue(NalogPresretac.racunaSe("/public/nalog"));
        // merenje (sažetak posete, i onaj sa pagehide posle odlaska, i događaj sa fronta) nije poseta nalogu
        assertFalse(NalogPresretac.racunaSe("/public/nalog/poseta"));
        assertFalse(NalogPresretac.racunaSe("/public/nalog/dogadjaj"));
        assertTrue(NalogPresretac.racunaSe("/public/nalog/posetax"), "/poseta ne pokriva /posetax");
        assertTrue(NalogPresretac.racunaSe("/public/nalog/dogadjaji"), "/dogadjaj ne pokriva /dogadjaji");

        for (String izuzeto : NalogPresretac.IZUZETO) {
            assertFalse(NalogPresretac.racunaSe("/public/nalog" + izuzeto), izuzeto);
            assertFalse(NalogPresretac.racunaSe("/public/nalog" + izuzeto + "/"), izuzeto + "/");
            assertFalse(NalogPresretac.racunaSe("/public/nalog" + izuzeto + "/x/y"), izuzeto + "/x/y");
        }
        assertFalse(NalogPresretac.racunaSe("/public/nalogx/ja"));
        assertFalse(NalogPresretac.racunaSe("/public/uzivo/123456"));
        assertFalse(NalogPresretac.racunaSe(""));
        assertFalse(NalogPresretac.racunaSe(null));
    }

    @Test
    void pragPoUredjaju() {
        assertTrue(presretac.propusti(1L, T0));
        assertFalse(presretac.propusti(1L, T0.plusSeconds(5 * 60)), "5 min posle prvog");
        assertTrue(presretac.propusti(2L, T0.plusSeconds(5 * 60)), "drugi uređaj ima svoj prag");
        assertFalse(presretac.propusti(1L, T0.plusSeconds(10 * 60 - 1)));
        assertTrue(presretac.propusti(1L, T0.plusSeconds(10 * 60)), "tačno 10 min posle zabeleženog");
        // odbijeni zahtevi ne pomeraju prag: 10 min od poslednjeg ZABELEŽENOG (T0 + 10 min)
        assertFalse(presretac.propusti(1L, T0.plusSeconds(19 * 60)));
        assertTrue(presretac.propusti(1L, T0.plusSeconds(20 * 60)));
    }

    @Test
    void satUnazadZaViseOdPragaPonovoDozvoljava() {
        assertTrue(presretac.propusti(1L, T0));
        assertFalse(presretac.propusti(1L, T0.minusSeconds(60)));
        assertTrue(presretac.propusti(1L, T0.minusSeconds(11 * 60)));
    }

    @Test
    void stariUnosiSeBrisuUsput() {
        for (long u = 1; u <= 50; u++) {
            assertTrue(presretac.propusti(u, T0));
        }
        assertEquals(50, presretac.zapamceno());
        // pre isteka zadržavanja ništa se ne briše
        assertTrue(presretac.propusti(100L, T0.plusSeconds(30 * 60)));
        assertEquals(51, presretac.zapamceno());
        // posle sat vremena: 50 starih nestaje, ostaju 100 (30 min) i novi
        assertTrue(presretac.propusti(200L, T0.plusSeconds(61 * 60)));
        assertEquals(2, presretac.zapamceno());
        // uređaj čiji je unos obrisan posle isteka praga ponovo beleži (brisanje ne menja nijednu odluku)
        assertTrue(presretac.propusti(1L, T0.plusSeconds(62 * 60)));
    }
}
