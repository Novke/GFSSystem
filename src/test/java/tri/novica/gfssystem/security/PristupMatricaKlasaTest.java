package tri.novica.gfssystem.security;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static tri.novica.gfssystem.security.KlasaPristupa.*;

/**
 * {@link PristupMatrica#klasa} prema spec-u, sekcija 3 (bez Spring konteksta). Test nad svim stvarnim endpointima je
 * {@code PristupMatricaTest}; ovde su redovi tabele, granice uzoraka i nepreklapanje klasa.
 */
class PristupMatricaKlasaTest {

    static final HttpMethod GET = HttpMethod.GET;
    static final HttpMethod POST = HttpMethod.POST;
    static final HttpMethod PUT = HttpMethod.PUT;
    static final HttpMethod DELETE = HttpMethod.DELETE;

    @Test
    void anonimnoPoSpecu() {
        assertEquals(ANONIMNO, PristupMatrica.klasa(GET, "/public/upis/abc"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(POST, "/public/upis/{token}"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(GET, "/public/uzivo/123456"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(GET, "/public/uzivo/{kod}/ja"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(POST, "/public/uzivo/{kod}/prijava"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(GET, "/public/mediji/{uuid}"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(GET, "/public/ws"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(POST, "/public/nalog/kod"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(POST, "/public/nalog/prijava"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(POST, "/public/nalog/pomoc"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(GET, "/public/nalog/stanje"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(GET, "/public/lti/prijava"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(POST, "/public/lti/prijava"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(POST, "/public/lti/start"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(GET, "/public/lti/jwks"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(POST, "/auth/prijava"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(GET, "/auth/ja"));
    }

    @Test
    void studentPoSpecu() {
        assertEquals(STUDENT, PristupMatrica.klasa(GET, "/public/nalog/ja"));
        assertEquals(STUDENT, PristupMatrica.klasa(POST, "/public/nalog/odjava"));
        assertEquals(STUDENT, PristupMatrica.klasa(POST, "/public/nalog/odjava-svuda"));
        assertEquals(STUDENT, PristupMatrica.klasa(POST, "/public/lti/povezi"));
    }

    @Test
    void onlineTestoviIPrijavaRacunara() {
        assertEquals(STUDENT, PristupMatrica.klasa(GET, "/public/nalog/testovi"));
        assertEquals(STUDENT, PristupMatrica.klasa(GET, "/public/nalog/testovi/5"));
        assertEquals(STUDENT, PristupMatrica.klasa(POST, "/public/nalog/testovi/5/ulaz"));
        assertEquals(STUDENT, PristupMatrica.klasa(PUT, "/public/nalog/testovi/5/zadaci/9"));
        assertEquals(STUDENT, PristupMatrica.klasa(POST, "/public/nalog/testovi/5/predaj"));
        assertEquals(STUDENT, PristupMatrica.klasa(GET, "/public/nalog/testovi/5/rezultat"));
        assertEquals(STUDENT, PristupMatrica.klasa(GET, "/public/nalog/predmeti/3/testovi"));
        // zahtev je ANONIMNO (računar), {token} je STUDENT (telefon) i izuzima tačno "zahtev"
        assertEquals(ANONIMNO, PristupMatrica.klasa(POST, "/public/nalog/racunar/zahtev"));
        assertEquals(ANONIMNO, PristupMatrica.klasa(GET, "/public/nalog/racunar/zahtev"));
        assertEquals(java.util.Set.of(ANONIMNO), PristupMatrica.pogodjene(GET, "/public/nalog/racunar/zahtev"));
        assertEquals(STUDENT, PristupMatrica.klasa(GET, "/public/nalog/racunar/abcDEF23456789abcDEF23456789abcd"));
        assertEquals(STUDENT, PristupMatrica.klasa(POST, "/public/nalog/racunar/zahtev/odobri"));
        assertEquals(ADMIN, PristupMatrica.klasa(PUT, "/public/nalog/racunar/zahtev"));
        // nastavnička strana je ADMIN
        assertEquals(ADMIN, PristupMatrica.klasa(POST, "/test/online"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/test/5/online/konzola"));
        assertEquals(ADMIN, PristupMatrica.klasa(POST, "/test/5/objava"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/sabloni-testa"));
    }

    @Test
    void mcpPoSpecu() {
        assertEquals(MCP, PristupMatrica.klasa(POST, "/mcp"));
        assertEquals(MCP, PristupMatrica.klasa(GET, "/mcp"));
        assertEquals(MCP, PristupMatrica.klasa(POST, "/mcp/prilozi"));
        assertEquals(MCP, PristupMatrica.klasa(POST, "/mcp/slike"));
        // svaka metoda na tačnim putanjama: lanac MCP-a ih hvata ceo, pa nastavnički lanac nikad ne odgovara 401 "Potrebna je prijava."
        assertEquals(MCP, PristupMatrica.klasa(GET, "/mcp/prilozi"));
        assertEquals(MCP, PristupMatrica.klasa(DELETE, "/mcp"));
    }

    @Test
    void mcpSamoTacnePutanjeBezPrefiksa() {
        // ključ MCP-a ne otvara ništa ispod /mcp osim tri tačne putanje (spec 3): ostalo je ADMIN
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/mcp/slike/{id}"));
        assertEquals(ADMIN, PristupMatrica.klasa(POST, "/mcp/nesto"));
        assertEquals(ADMIN, PristupMatrica.klasa(POST, "/mcp/prilozi/x"));
        assertEquals(ADMIN, PristupMatrica.klasa(POST, "/mcp/"));
        assertEquals(List.of("/mcp", "/mcp/prilozi", "/mcp/slike"),
                PristupMatrica.mcp().stream().map(PristupMatrica.Pravilo::uzorak).toList());
        assertTrue(PristupMatrica.mcp().stream().allMatch(p -> p.metod() == null));
    }

    @Test
    void sveOstaloJeAdmin() {
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/studenti"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/ws"));
        assertEquals(ADMIN, PristupMatrica.klasa(POST, "/mediji"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/banka/grupe/{id}"));
        assertEquals(ADMIN, PristupMatrica.klasa(PUT, "/predmeti/{id}/latex-preambula"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/obavestenja"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/lti/registracije"));
        assertEquals(ADMIN, PristupMatrica.klasa(DELETE, "/studenti/{id}/nalog/moodle"));
        assertEquals(ADMIN, PristupMatrica.klasa(POST, "/auth/odjava"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/auth/sesije"));
        assertEquals(ADMIN, PristupMatrica.klasa(DELETE, "/auth/sesije/{id}"));
        assertEquals(ADMIN, PristupMatrica.klasa(POST, "/auth/sesije/odjavi-sve"));
    }

    @Test
    void metodaIGraniceUzorka() {
        // pogrešna metoda na javnoj putanji nije javna
        assertEquals(ADMIN, PristupMatrica.klasa(DELETE, "/public/upis/abc"));
        assertEquals(ADMIN, PristupMatrica.klasa(PUT, "/public/mediji/{uuid}"));
        assertEquals(ADMIN, PristupMatrica.klasa(POST, "/public/nalog/stanje"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/public/lti/start"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/auth/prijava"));
        // bez trailing slash-a i bez dubljih putanja (kao Spring MVC)
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/public/upis/abc/"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/public/upis/abc/def"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/public/upis"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/public/ws/x"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/PUBLIC/upis/abc"));
        assertEquals(ADMIN, PristupMatrica.klasa(GET, "/mcpx"));
        // bez metode (null) samo uzorci koji važe za sve metode
        assertEquals(ANONIMNO, PristupMatrica.klasa(null, "/public/ws"));
        assertEquals(ADMIN, PristupMatrica.klasa(null, "/public/upis/abc"));
    }

    @Test
    void klaseSeNePreklapaju() {
        List<String> preklapanja = new ArrayList<>();
        proveri("ANONIMNO", PristupMatrica.anonimno(), preklapanja);
        proveri("STUDENT", PristupMatrica.student(), preklapanja);
        proveri("MCP", PristupMatrica.mcp(), preklapanja);
        assertTrue(preklapanja.isEmpty(), "uzorci pripadaju dvema klasama: " + preklapanja);
    }

    private static void proveri(String ime, List<PristupMatrica.Pravilo> pravila, List<String> preklapanja) {
        KlasaPristupa ocekivano = KlasaPristupa.valueOf(ime);
        for (PristupMatrica.Pravilo p : pravila) {
            List<HttpMethod> metode = p.metod() == null
                    ? List.of(GET, POST, PUT, DELETE, HttpMethod.PATCH) : List.of(p.metod());
            for (HttpMethod m : metode) {
                KlasaPristupa k = PristupMatrica.klasa(m, p.uzorak());
                if (k != ocekivano) preklapanja.add(m + " " + p.uzorak() + " -> " + k + " (očekivano " + ime + ")");
                if (PristupMatrica.pogodjene(m, p.uzorak()).size() != 1) {
                    preklapanja.add(m + " " + p.uzorak() + " pogađa " + PristupMatrica.pogodjene(m, p.uzorak()));
                }
            }
        }
    }

    @Test
    void nijedanJavniUzorakNijeAdminINijedanAdminNijeJavan() {
        for (PristupMatrica.Pravilo p : PristupMatrica.anonimno()) {
            assertTrue(p.uzorak().startsWith("/public/") || p.uzorak().startsWith("/auth/"), p.toString());
        }
        for (PristupMatrica.Pravilo p : PristupMatrica.student()) {
            assertTrue(p.uzorak().startsWith("/public/"), p.toString());
        }
    }

    /** Sesija RACUNAR (računar u učionici) vidi samo test (bezbednosna ispravka 9.12.2026). */
    @Test
    void racunarSmeSamoTest() {
        // test, rezultat, ostali testovi dana, ja, odjava, tok prijave računara
        assertTrue(PristupMatrica.racunarSme(GET, "/public/nalog/testovi"));
        assertTrue(PristupMatrica.racunarSme(GET, "/public/nalog/testovi/5"));
        assertTrue(PristupMatrica.racunarSme(POST, "/public/nalog/testovi/5/ulaz"));
        assertTrue(PristupMatrica.racunarSme(PUT, "/public/nalog/testovi/5/zadaci/9"));
        assertTrue(PristupMatrica.racunarSme(POST, "/public/nalog/testovi/5/predaj"));
        assertTrue(PristupMatrica.racunarSme(POST, "/public/nalog/testovi/5/dogadjaj"));
        assertTrue(PristupMatrica.racunarSme(GET, "/public/nalog/testovi/5/rezultat"));
        assertTrue(PristupMatrica.racunarSme(GET, "/public/nalog/predmeti/3/testovi"));
        assertTrue(PristupMatrica.racunarSme(GET, "/public/nalog/ja"));
        assertTrue(PristupMatrica.racunarSme(POST, "/public/nalog/odjava"));
        assertTrue(PristupMatrica.racunarSme(GET, "/public/nalog/stanje"));
        assertTrue(PristupMatrica.racunarSme(GET, "/public/nalog/test-u-toku"));
        assertTrue(PristupMatrica.racunarSme(POST, "/public/nalog/racunar/zahtev"));
        assertTrue(PristupMatrica.racunarSme(GET, "/public/nalog/racunar/zahtev"));
        // slike zadataka i ostalo ANONIMNO van naloga
        assertTrue(PristupMatrica.racunarSme(GET, "/public/mediji/abc"));
        assertTrue(PristupMatrica.racunarSme(GET, "/public/fajlovi/1234"));
        assertTrue(PristupMatrica.racunarSme(GET, "/public/uzivo/123456"));

        // materijali, Ispiti, fajlovi, vežbanje, prezentacije, prisustvo, ocena, časovi, obaveštenja, push, podešavanja,
        // Moodle, čekiranje, ankete
        for (String[] z : List.of(
                new String[] {"GET", "/public/nalog/predmeti"},
                new String[] {"GET", "/public/nalog/predmeti/3/prisustvo"},
                new String[] {"GET", "/public/nalog/predmeti/3/vezbanje"},
                new String[] {"GET", "/public/nalog/predmeti/3/moji-zadaci"},
                new String[] {"GET", "/public/nalog/predmeti/3/prezentacije"},
                new String[] {"GET", "/public/nalog/predmeti/3/ocena"},
                new String[] {"GET", "/public/nalog/predmeti/3/fajlovi"},
                new String[] {"GET", "/public/nalog/prezentacije/7"},
                new String[] {"GET", "/public/nalog/fajlovi/7"},
                new String[] {"GET", "/public/nalog/fajlovi/7/prikaz"},
                new String[] {"POST", "/public/nalog/fajlovi/7/mejl"},
                new String[] {"POST", "/public/nalog/vezbanje"},
                new String[] {"POST", "/public/nalog/vezbanje/4/provera"},
                new String[] {"POST", "/public/nalog/vezbanje/4/resenje"},
                new String[] {"GET", "/public/nalog/casovi"},
                new String[] {"POST", "/public/nalog/casovi/najavi"},
                new String[] {"GET", "/public/nalog/cas"},
                new String[] {"POST", "/public/nalog/cas/potvrdi"},
                new String[] {"POST", "/public/nalog/cas/skeniraj"},
                new String[] {"GET", "/public/nalog/obavestenja"},
                new String[] {"PUT", "/public/nalog/push"},
                new String[] {"GET", "/public/nalog/podesavanja"},
                new String[] {"GET", "/public/nalog/ankete"},
                new String[] {"POST", "/public/nalog/odjava-svuda"},
                new String[] {"POST", "/public/lti/povezi"},
                new String[] {"GET", "/public/lti/povezivanje"},
                new String[] {"GET", "/public/nalog/nesto-novo"},
                new String[] {"GET", "/predmeti"},
                new String[] {"GET", "/studenti/1"})) {
            assertFalse(PristupMatrica.racunarSme(HttpMethod.valueOf(z[0]), z[1]), z[0] + " " + z[1]);
        }
    }

    /** Svako RACUNAR pravilo je i ANONIMNO ili STUDENT pravilo (lista samo sužava, nikad ne otvara). */
    @Test
    void racunarListaSamoSuzava() {
        for (PristupMatrica.Pravilo p : PristupMatrica.racunar()) {
            KlasaPristupa k = PristupMatrica.klasa(p.metod(), p.uzorak());
            assertTrue(k == ANONIMNO || k == STUDENT, p + " je " + k);
        }
    }
}
