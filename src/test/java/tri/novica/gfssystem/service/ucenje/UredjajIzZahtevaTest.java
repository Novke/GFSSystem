package tri.novica.gfssystem.service.ucenje;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import tri.novica.gfssystem.entity.ucenje.UredjajUcenja;
import tri.novica.gfssystem.security.StudentAutentikacija;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Grubo određivanje uređaja (spec podataka o učenju 4.1): sesija računara u učionici je {@code UCIONICA} bez obzira na
 * zaglavlja; {@code Sec-CH-UA-Mobile: ?1} ili "Mobi" u User-Agent-u je telefon; svako drugo prisutno zaglavlje je računar;
 * bez oba zaglavlja uređaj se ne zna ({@code null}).
 */
class UredjajIzZahtevaTest {

    static final String UA_ANDROID = "Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/131.0.0.0 Mobile Safari/537.36";
    static final String UA_IPHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 "
            + "(KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1";
    static final String UA_WINDOWS = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/131.0.0.0 Safari/537.36";

    static final StudentAutentikacija TELEFON_ILI_RACUNAR = new StudentAutentikacija(7L, 70L, false);
    static final StudentAutentikacija SESIJA_RACUNARA = new StudentAutentikacija(7L, 71L, true);

    static MockHttpServletRequest zahtev(String userAgent, String mobile) {
        MockHttpServletRequest r = new MockHttpServletRequest("GET", "/public/nalog/predmeti/1");
        if (userAgent != null) r.addHeader("User-Agent", userAgent);
        if (mobile != null) r.addHeader("Sec-CH-UA-Mobile", mobile);
        return r;
    }

    @Test
    void sesijaRacunaraJeUcionicaIKadZaglavljaKazuTelefon() {
        assertEquals(UredjajUcenja.UCIONICA, UredjajIzZahteva.odredi(zahtev(UA_WINDOWS, "?0"), SESIJA_RACUNARA));
        assertEquals(UredjajUcenja.UCIONICA, UredjajIzZahteva.odredi(zahtev(UA_ANDROID, "?1"), SESIJA_RACUNARA));
        assertEquals(UredjajUcenja.UCIONICA, UredjajIzZahteva.odredi(zahtev(null, null), SESIJA_RACUNARA));
    }

    @Test
    void mobilniKlijentskiNagovestajIliMobiJeTelefon() {
        assertEquals(UredjajUcenja.TELEFON, UredjajIzZahteva.odredi(zahtev(UA_ANDROID, "?1"), TELEFON_ILI_RACUNAR));
        assertEquals(UredjajUcenja.TELEFON, UredjajIzZahteva.odredi(zahtev(null, "?1"), TELEFON_ILI_RACUNAR));
        // Safari ne šalje klijentske nagoveštaje: ostaje "Mobi" u User-Agent-u
        assertEquals(UredjajUcenja.TELEFON, UredjajIzZahteva.odredi(zahtev(UA_IPHONE, null), TELEFON_ILI_RACUNAR));
        assertEquals(UredjajUcenja.TELEFON, UredjajIzZahteva.odredi(zahtev(UA_ANDROID, null), TELEFON_ILI_RACUNAR));
    }

    @Test
    void ostaloSaZaglavljemJeRacunar() {
        assertEquals(UredjajUcenja.RACUNAR, UredjajIzZahteva.odredi(zahtev(UA_WINDOWS, "?0"), TELEFON_ILI_RACUNAR));
        assertEquals(UredjajUcenja.RACUNAR, UredjajIzZahteva.odredi(zahtev(UA_WINDOWS, null), TELEFON_ILI_RACUNAR));
        assertEquals(UredjajUcenja.RACUNAR, UredjajIzZahteva.odredi(zahtev(null, "?0"), TELEFON_ILI_RACUNAR));
    }

    @Test
    void bezZaglavljaUredjajSeNeZna() {
        assertNull(UredjajIzZahteva.odredi(zahtev(null, null), TELEFON_ILI_RACUNAR));
        assertNull(UredjajIzZahteva.odredi(zahtev("", " "), TELEFON_ILI_RACUNAR));
        assertNull(UredjajIzZahteva.odredi(null, TELEFON_ILI_RACUNAR));
        assertNull(UredjajIzZahteva.odredi(null, null));
    }
}
