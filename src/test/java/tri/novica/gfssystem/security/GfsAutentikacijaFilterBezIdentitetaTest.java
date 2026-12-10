package tri.novica.gfssystem.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import tri.novica.gfssystem.service.prijava.NastavnikSesijaServis;
import tri.novica.gfssystem.service.prijava.StudentskaPrijava;
import tri.novica.gfssystem.utility.TokenGenerator;

import java.time.Clock;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Putanje bez identiteta ({@link GfsAutentikacijaFilter#BEZ_IDENTITETA}, nalaz 3 završnog pregleda prijave na računaru): na
 * tačno {@code GET /public/nalog/test-u-toku} filter ne čita kolačiće (nijedan servis se ne zove, nema {@code Set-Cookie}),
 * a svaka druga putanja, i ista sa kosom crtom na kraju, velikim slovima ili drugom metodom, ide kroz identitet kao i pre.
 * Bez Spring-a i baze.
 */
class GfsAutentikacijaFilterBezIdentitetaTest {

    private final NastavnikSesijaServis nastavnici = mock(NastavnikSesijaServis.class);
    private final StudentskaPrijava studenti = mock(StudentskaPrijava.class);
    private final GfsAutentikacijaFilter filter = new GfsAutentikacijaFilter(nastavnici, studenti, Clock.systemDefaultZone());

    @AfterEach
    void ocistiKontekst() {
        SecurityContextHolder.clearContext();
    }

    private static MockHttpServletRequest zahtev(String metod, String putanja) {
        MockHttpServletRequest req = new MockHttpServletRequest(metod, putanja);
        req.setCookies(new Cookie(Kolacici.STUDENT, new TokenGenerator().novi()),
                new Cookie(Kolacici.NASTAVNIK, new TokenGenerator().novi()));
        return req;
    }

    @Test
    void testUTokuNeCitaKolacice() throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain lanac = new MockFilterChain();
        filter.doFilter(zahtev("GET", "/public/nalog/test-u-toku"), res, lanac);
        assertNotNull(lanac.getRequest(), "zahtev ide dalje");
        verifyNoInteractions(nastavnici, studenti);
        assertNull(res.getHeader(HttpHeaders.SET_COOKIE));
        assertNull(SecurityContextHolder.getContext().getAuthentication(), "anoniman");
    }

    @Test
    void samoTacnaPutanjaIMetoda() {
        assertTrue(filter.shouldNotFilter(zahtev("GET", "/public/nalog/test-u-toku")));
        for (String[] mp : new String[][]{
                {"HEAD", "/public/nalog/test-u-toku"}, {"POST", "/public/nalog/test-u-toku"},
                {"GET", "/public/nalog/test-u-toku/"}, {"GET", "/public/nalog/TEST-U-TOKU"},
                {"GET", "/public/nalog/test-u-toku/x"}, {"GET", "/public/nalog/test-u-tokux"},
                {"GET", "/public/nalog/stanje"}, {"GET", "/public/nalog/ja"}, {"GET", "/public/nalog/cas"}}) {
            assertFalse(filter.shouldNotFilter(zahtev(mp[0], mp[1])), mp[0] + " " + mp[1]);
        }
    }

    @Test
    void drugaPutanjaIdeKrozIdentitet() throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(zahtev("GET", "/public/nalog/test-u-toku/"), res, new MockFilterChain());
        verify(nastavnici).potvrdi(anyString());
        verify(studenti).potvrdi(anyString());
    }

    @Test
    void bezIdentitetaSmeSamoTacnaAnonimnaPutanja() {
        assertDoesNotThrow(() -> GfsAutentikacijaFilter.proveriBezIdentiteta(GfsAutentikacijaFilter.BEZ_IDENTITETA));
        for (PristupMatrica.Pravilo p : List.of(
                new PristupMatrica.Pravilo(HttpMethod.GET, "/public/nalog/ja"),                  // STUDENT
                new PristupMatrica.Pravilo(HttpMethod.GET, "/studenti"),                         // ADMIN
                new PristupMatrica.Pravilo(null, "/public/nalog/test-u-toku"),                   // svaka metoda
                new PristupMatrica.Pravilo(HttpMethod.GET, "/public/nalog/stanje", "/x"))) {     // sa osim
            assertThrows(IllegalStateException.class, () -> GfsAutentikacijaFilter.proveriBezIdentiteta(List.of(p)),
                    p.toString());
        }
    }
}
