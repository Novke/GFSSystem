package tri.novica.gfssystem.rest.prijava;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tri.novica.gfssystem.entity.Student;
import tri.novica.gfssystem.entity.prijava.NacinPrijave;
import tri.novica.gfssystem.repository.StudentRepository;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.security.PrijavaTestUtil;
import tri.novica.gfssystem.security.RacunarSamoTestFilter;
import tri.novica.gfssystem.service.cas.CasPodaci;
import tri.novica.gfssystem.service.mejl.LazniMejlServis;
import tri.novica.gfssystem.service.prijava.NastavnikSesijaServis;
import tri.novica.gfssystem.service.prijava.PrijavaRacunaraService;
import tri.novica.gfssystem.service.prijava.StudentskaPrijava;
import tri.novica.gfssystem.service.prijava.TestStudenti;
import tri.novica.gfssystem.service.uzivo.TokenHash;
import tri.novica.gfssystem.utility.TokenGenerator;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Prijava na računaru u učionici (spec prijave na računaru, 7.1) kroz ceo bezbednosni lanac (MockMvc sa filterima) nad
 * pravom MySQL bazom, sa lažnim mejlom i satom koji test pomera ({@link Sat}, daleko u budućnosti, da se ne sretne sa
 * podacima drugih testova). {@code @BeforeEach} pomera sat 11 s, pa keš {@code test-u-toku} (10 s) istekne između testova.
 * Svaki test pravi svoje studente, pa ograničenje od 3 koda na sat po studentu ne smeta.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({PrijavaNaRacunaruIT.SatConfig.class, LazniMejlServis.class})
class PrijavaNaRacunaruIT {

    static final ZoneId ZONA = ZoneId.of("Europe/Belgrade");
    static final Pattern KOD = Pattern.compile("\\b(\\d{6})\\b");
    static final String TEST_U_TOKU = "/public/nalog/test-u-toku";

    /** Sat koji test pomera ručno (zona {@code Europe/Belgrade}, početak 2031-03-10 09:00). */
    static final class Sat extends Clock {
        private volatile Instant sada = LocalDateTime.of(2031, 3, 10, 9, 0).atZone(ZONA).toInstant();

        void pomeri(Duration d) {
            sada = sada.plus(d);
        }

        void postavi(LocalDateTime lokalno) {
            sada = lokalno.atZone(ZONA).toInstant();
        }

        @Override public ZoneId getZone() { return ZONA; }
        @Override public Clock withZone(ZoneId z) { return this; }
        @Override public Instant instant() { return sada; }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SatConfig {
        @Bean
        @Primary
        Sat sat() {
            return new Sat();
        }
    }

    @Autowired MockMvc mvc;
    @Autowired Sat sat;
    @Autowired JdbcTemplate jdbc;
    @Autowired LazniMejlServis mejl;
    @Autowired StudentRepository studentRepository;
    @Autowired NastavnikSesijaServis nastavnici;
    @Autowired StudentskaPrijava studentskaPrijava;

    CasPodaci podaci;
    Long grupaId;
    Long tipTestaId;
    TestStudenti studenti;
    final List<String> ipovi = new ArrayList<>();
    String ip;

    @BeforeEach
    void setUp() {
        sat.pomeri(Duration.ofSeconds(11));
        mejl.ocisti();
        studenti = new TestStudenti(studentRepository, jdbc);
        ip = noviIp();
        podaci = new CasPodaci(jdbc);
        grupaId = podaci.grupa(2031);
        String naziv = "Kolokvijum " + podaci.oznaka;
        jdbc.update("insert into tipovi_testa (aktivan, naziv, predmet_id) values (1, ?, ?)", naziv, podaci.predmetId);
        tipTestaId = jdbc.queryForObject("select id from tipovi_testa where naziv = ?", Long.class, naziv);
    }

    @AfterEach
    void ocisti() {
        jdbc.update("delete from test_smene where test_id in (select id from testovi where predmet_id = ?)", podaci.predmetId);
        jdbc.update("delete from testovi where predmet_id = ?", podaci.predmetId);
        jdbc.update("delete from tipovi_testa where predmet_id = ?", podaci.predmetId);
        podaci.obrisi();
        studenti.obrisi();
        mejl.ocisti();
        for (String i : ipovi) {
            jdbc.update("delete from pokusaji where kljuc in (?, ?)", i, "ip:" + i);
            jdbc.update("delete from prijave_racunara where ip = ?", i);
        }
    }

    LocalDateTime sada() {
        return LocalDateTime.now(sat);
    }

    /** Test predmeta sa jednom smenom ({@code rb = 1}); vraća id smene. */
    Long smena(String nacin, boolean samoRacunar, LocalDateTime ulazOtvoren, LocalDateTime pokrenuta, LocalDateTime zatvorena) {
        KeyHolder test = new GeneratedKeyHolder();
        jdbc.update(c -> {
            PreparedStatement ps = c.prepareStatement("insert into testovi (datum, grupa_id, predmet_id, tip_testa_id, nacin, "
                    + "samo_racunar) values (?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS);
            ps.setObject(1, sada().toLocalDate());
            ps.setLong(2, grupaId);
            ps.setLong(3, podaci.predmetId);
            ps.setLong(4, tipTestaId);
            ps.setString(5, nacin);
            ps.setBoolean(6, samoRacunar);
            return ps;
        }, test);
        KeyHolder smena = new GeneratedKeyHolder();
        jdbc.update(c -> {
            PreparedStatement ps = c.prepareStatement("insert into test_smene (test_id, rb, ulaz_otvoren, pokrenuta, zatvorena) "
                    + "values (?, 1, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, test.getKey().longValue());
            ps.setObject(2, ulazOtvoren);
            ps.setObject(3, pokrenuta);
            ps.setObject(4, zatvorena);
            return ps;
        }, smena);
        return smena.getKey().longValue();
    }

    ResultActions testUToku(RequestPostProcessor... sa) throws Exception {
        MockHttpServletRequestBuilder r = get(TEST_U_TOKU).with(saIp());
        for (RequestPostProcessor p : sa) r = r.with(p);
        return mvc.perform(r);
    }

    boolean naRacunaru() throws Exception {
        String telo = testUToku().andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        if (telo.equals("{\"naRacunaru\":true}")) return true;
        assertEquals("{\"naRacunaru\":false}", telo);
        return false;
    }

    String noviIp() {
        String i = "2001:db8::" + UUID.randomUUID().toString().substring(0, 4);
        ipovi.add(i);
        return i;
    }

    RequestPostProcessor saIp() {
        return req -> {
            req.setRemoteAddr(ip);
            return req;
        };
    }

    MockHttpServletRequestBuilder javniPost(String putanja, String telo) {
        return post(putanja).with(saIp()).header(HttpHeaders.ORIGIN, PrijavaTestUtil.ORIGIN)
                .contentType(MediaType.APPLICATION_JSON).content(telo);
    }

    /** Kod -> prijava sa datim dodatkom tela (npr. {@code ,"racunar":true}); vraća odgovor prijave (204). */
    MvcResult prijava(Student s, String dodatak) throws Exception {
        int pre = mejl.poslate().size();
        mvc.perform(javniPost("/public/nalog/kod", "{\"indeks\":\"" + s.getIndeks() + "\"}")).andExpect(status().isOk());
        Matcher m = KOD.matcher(mejl.cekaj(pre + 1).get(pre).telo());
        assertTrue(m.find());
        return mvc.perform(javniPost("/public/nalog/prijava",
                        "{\"indeks\":\"" + s.getIndeks() + "\",\"kod\":\"" + m.group(1) + "\"" + dodatak + "}"))
                .andExpect(status().isNoContent()).andReturn();
    }

    /** Kao {@link #prijava}, ali vraća vrednost kolačića {@code gfs_student}. */
    String prijaviSe(Student s, String dodatak) throws Exception {
        MockHttpServletResponse r = prijava(s, dodatak).getResponse();
        List<String> h = r.getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(c -> c.startsWith(Kolacici.STUDENT + "=") && !c.contains("Max-Age=0")).toList();
        assertEquals(1, h.size(), "Set-Cookie: " + r.getHeaders(HttpHeaders.SET_COOKIE));
        return vrednost(h.getFirst());
    }

    /** Samo {@code Set-Cookie} redovi kolačića {@code gfs_student}. */
    static List<String> kolaciStudenta(MvcResult r) {
        return r.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(c -> c.startsWith(Kolacici.STUDENT + "=")).toList();
    }

    /** Vrednost kolačića iz {@code Set-Cookie} reda. */
    static String vrednost(String setCookie) {
        return setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
    }

    ResultActions ja(String token) throws Exception {
        return mvc.perform(get("/public/nalog/ja").with(saIp()).with(kolacic(Kolacici.STUDENT, token)));
    }

    LocalDateTime isticeUredjaja(Student s) {
        return jdbc.queryForObject("select istice from studentski_uredjaji where student_id = ?", LocalDateTime.class, s.getId());
    }

    static void bezMaxAgeIExpires(String setCookie) {
        assertFalse(setCookie.contains("Max-Age"), setCookie);
        assertFalse(setCookie.contains("Expires"), setCookie);
    }

    static RequestPostProcessor kolacic(String ime, String vrednost) {
        return req -> {
            req.setCookies(new Cookie(ime, vrednost));
            return req;
        };
    }

    // ---- GET /public/nalog/test-u-toku ----

    @Test
    void testUTokuAnonimnoFalseBezTesta() throws Exception {
        testUToku()
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(content().json("{\"naRacunaru\":false}", JsonCompareMode.STRICT));
    }

    @Test
    void testUTokuTrueZaOnlineSamoRacunarSaOtvorenimUlazom() throws Exception {
        Long id = smena("ONLINE", true, sada().minusHours(11).minusMinutes(59), null, null);
        testUToku()
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(content().json("{\"naRacunaru\":true}", JsonCompareMode.STRICT));

        // i posle „Pokreni”
        jdbc.update("update test_smene set pokrenuta = ? where id = ?", sada(), id);
        sat.pomeri(Duration.ofSeconds(11));
        assertTrue(naRacunaru());
    }

    @Test
    void testUTokuFalseZaOstalo() throws Exception {
        smena("ONLINE", false, sada().minusMinutes(5), null, null);
        assertFalse(naRacunaru(), "samoRacunar = false");

        sat.pomeri(Duration.ofSeconds(11));
        smena("PAPIR", true, sada().minusMinutes(5), null, null);
        assertFalse(naRacunaru(), "PAPIR");

        sat.pomeri(Duration.ofSeconds(11));
        smena("ONLINE", true, sada().minusMinutes(50), sada().minusMinutes(45), sada().minusMinutes(1));
        assertFalse(naRacunaru(), "zatvorena smena");

        sat.pomeri(Duration.ofSeconds(11));
        smena("ONLINE", true, sada().minusHours(12).minusMinutes(1), null, null);
        assertFalse(naRacunaru(), "ulaz otvoren pre 12 h + 1 min");

        sat.pomeri(Duration.ofSeconds(11));
        smena("ONLINE", true, null, null, null);
        assertFalse(naRacunaru(), "ulaz nije otvoren");
    }

    @Test
    void testUTokuKes10s() throws Exception {
        assertFalse(naRacunaru());
        smena("ONLINE", true, sada(), null, null);
        sat.pomeri(Duration.ofSeconds(9));
        assertFalse(naRacunaru(), "keš važi 10 s");
        sat.pomeri(Duration.ofSeconds(2));
        assertTrue(naRacunaru(), "posle 10 s nov upit");
    }

    @Test
    void testUTokuSaRacunarSesijom200() throws Exception {
        Student s = studenti.napravi("racunar.test@example.test");
        String token = prijaviSe(s, ",\"racunar\":true");
        mvc.perform(get("/public/nalog/ja").with(saIp()).with(kolacic(Kolacici.STUDENT, token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nacin").value("RACUNAR"));
        // RACUNAR sesija van liste dobija 403 (provera da je sesija zaista RACUNAR i da lanac radi)
        mvc.perform(get("/public/nalog/predmeti").with(saIp()).with(kolacic(Kolacici.STUDENT, token)))
                .andExpect(status().isForbidden());

        testUToku(kolacic(Kolacici.STUDENT, token))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().json("{\"naRacunaru\":false}", JsonCompareMode.STRICT));
    }

    @Test
    void testUTokuSaNastavnikom200() throws Exception {
        smena("ONLINE", true, sada().minusMinutes(1), null, null);
        testUToku(PrijavaTestUtil.kaoNastavnik(PrijavaTestUtil.nastavnickiKolacic(nastavnici)))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"naRacunaru\":true}", JsonCompareMode.STRICT));
    }

    /**
     * Kartica testa pita {@code test-u-toku} na 30 s i sa {@code /prijava} i sa koraka {@code /nalog}, pa zaostao kolačić tu
     * ne sme da se potvrdi ni produži (nalaz 3 završnog pregleda): LTI uređaj (klizno 12 h, deljen računar) inače nikad ne bi
     * istekao dok je tab otvoren. Ni nastavnička sesija se ne produžava, i odgovor nikad nema {@code Set-Cookie}.
     */
    @Test
    void testUTokuNePotvrdjujeNiProduzavaSesije() throws Exception {
        Student s = studenti.napravi("lti@example.test");
        MockHttpServletResponse prijavaLti = new MockHttpServletResponse();
        studentskaPrijava.prijavi(s.getId(), NacinPrijave.LTI, new MockHttpServletRequest(), prijavaLti);
        String lti = prijavaLti.getCookie(Kolacici.STUDENT).getValue();
        String nastavnik = PrijavaTestUtil.nastavnickiKolacic(nastavnici);
        String nastavnikToken = nastavnik.substring(nastavnik.indexOf('=') + 1);
        Map<String, Object> uredjajPre = uredjajIstice(s);
        Map<String, Object> sesijaPre = sesijaIstice(nastavnikToken);

        sat.pomeri(Duration.ofMinutes(11));
        for (RequestPostProcessor sa : List.of(kolacic(Kolacici.STUDENT, lti), PrijavaTestUtil.kaoNastavnik(nastavnik),
                // nevažeći kolačić se ovde ni ne briše: obrisaće ga sledeći običan zahtev
                kolacic(Kolacici.STUDENT, new TokenGenerator().novi()),
                kolacic(Kolacici.NASTAVNIK, new TokenGenerator().novi()))) {
            testUToku(sa)
                    .andExpect(status().isOk())
                    .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                    .andExpect(content().json("{\"naRacunaru\":false}", JsonCompareMode.STRICT));
        }
        assertEquals(uredjajPre, uredjajIstice(s), "LTI uređaj: ni poslednji_ulaz ni istice se ne pomeraju");
        assertEquals(sesijaPre, sesijaIstice(nastavnikToken), "nastavnička sesija se ne produžava");

        // kontrola: isti kolačić na običnoj putanji naloga posle 11 min produžava uređaj (12 h) i obnavlja kolačić
        MvcResult r = ja(lti).andExpect(status().isOk()).andExpect(jsonPath("$.nacin").value("LTI")).andReturn();
        assertEquals(sada().plusHours(12), isticeUredjaja(s));
        assertEquals(1, kolaciStudenta(r).size(), kolaciStudenta(r).toString());
    }

    /**
     * Izuzetak iz {@code GfsAutentikacijaFilter}-a važi samo za tačno {@code GET /public/nalog/test-u-toku}: kosa crta na
     * kraju, velika slova i druga metoda idu kroz identitet i pravila kao i pre (sesija RACUNAR tu dobija 403 iz lanca,
     * anonimno 401), a {@code ;} odbija firewall pre svih filtera.
     */
    @Test
    void testUTokuIzuzetakSamoZaTacnuPutanju() throws Exception {
        Student s = studenti.napravi("racunar.putanja@example.test");
        String racunar = prijaviSe(s, ",\"racunar\":true");
        testUToku(kolacic(Kolacici.STUDENT, racunar)).andExpect(status().isOk());
        for (String putanja : List.of(TEST_U_TOKU + "/", "/public/nalog/TEST-U-TOKU")) {
            mvc.perform(get(putanja).with(saIp()).with(kolacic(Kolacici.STUDENT, racunar)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.reason").value(RacunarSamoTestFilter.SAMO_TEST));
            mvc.perform(get(putanja).with(saIp()))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.reason").value("Potrebna je prijava."));
        }
        mvc.perform(javniPost(TEST_U_TOKU, "{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/").with(saIp()).with(req -> {
                    req.setRequestURI(TEST_U_TOKU + ";x=1");
                    req.setServletPath("");
                    req.setPathInfo(null);
                    return req;
                }).with(kolacic(Kolacici.STUDENT, racunar)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("Neispravan zahtev."))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
    }

    Map<String, Object> uredjajIstice(Student s) {
        return jdbc.queryForMap("select poslednji_ulaz, istice from studentski_uredjaji where student_id = ?", s.getId());
    }

    Map<String, Object> sesijaIstice(String token) {
        return jdbc.queryForMap("select poslednji_ulaz, istice from nastavnicke_sesije where token_hes = ?",
                TokenHash.od(token));
    }

    // ---- GET /public/nalog/stanje: nastavnik (nalaz 13 završnog pregleda) ----

    /**
     * {@code nastavnik} je {@code true} samo uz važeću nastavničku sesiju (front na koraku „telefon” strane {@code /test}
     * tada nudi link „Testovi”); nastavnik ima prednost, pa uz oba kolačića {@code prijavljen} ostaje {@code false}.
     */
    @Test
    void stanjeNosiNastavnika() throws Exception {
        mvc.perform(get("/public/nalog/stanje").with(saIp()))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"prijavljen\":false,\"nastavnik\":false}", JsonCompareMode.STRICT));

        Student s = studenti.napravi("stanje@example.test");
        String student = prijaviSe(s, "");
        mvc.perform(get("/public/nalog/stanje").with(saIp()).with(kolacic(Kolacici.STUDENT, student)))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"prijavljen\":true,\"nastavnik\":false}", JsonCompareMode.STRICT));

        String nastavnik = PrijavaTestUtil.nastavnickiKolacic(nastavnici);
        mvc.perform(get("/public/nalog/stanje").with(saIp()).with(PrijavaTestUtil.kaoNastavnik(nastavnik)))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"prijavljen\":false,\"nastavnik\":true}", JsonCompareMode.STRICT));
        mvc.perform(get("/public/nalog/stanje").with(saIp()).with(kolacic(Kolacici.STUDENT, student))
                        .with(PrijavaTestUtil.kaoNastavnik(nastavnik)))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"prijavljen\":false,\"nastavnik\":true}", JsonCompareMode.STRICT));

        // nevažeća nastavnička sesija nije nastavnik
        nastavnici.odjavi(nastavnik.substring(nastavnik.indexOf('=') + 1));
        mvc.perform(get("/public/nalog/stanje").with(saIp()).with(PrijavaTestUtil.kaoNastavnik(nastavnik)))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"prijavljen\":false,\"nastavnik\":false}", JsonCompareMode.STRICT));
    }

    // ---- POST /public/nalog/prijava: zapamti (spec 3 i 4.1) ----

    @Test
    void bezZapamtiIZapamtiTrueDugKod() throws Exception {
        for (String dodatak : List.of("", ",\"zapamti\":true")) {
            Student s = studenti.napravi("dug@example.test");
            List<String> k = kolaciStudenta(prijava(s, dodatak));
            assertEquals(1, k.size(), dodatak + ": " + k);
            assertTrue(k.getFirst().contains("Max-Age=31536000"), dodatak + ": " + k.getFirst());
            ja(vrednost(k.getFirst()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nacin").value("KOD"))
                    .andExpect(jsonPath("$.kratkaSesija").value(false))
                    .andExpect(jsonPath("$.uredjaji", hasSize(1)))
                    .andExpect(jsonPath("$.uredjaji[0].kratka").value(false));
        }
    }

    @Test
    void zapamtiFalseDajeKratkuSesiju() throws Exception {
        Student s = studenti.napravi("kratka@example.test");
        LocalDateTime prijava = sada();
        List<String> k = kolaciStudenta(prijava(s, ",\"zapamti\":false"));
        assertEquals(1, k.size(), k.toString());
        String c = k.getFirst();
        assertTrue(c.contains("HttpOnly"), c);
        assertTrue(c.contains("SameSite=Lax"), c);
        assertTrue(c.contains("Path=/"), c);
        bezMaxAgeIExpires(c);
        assertEquals(43200L, jdbc.queryForObject(
                "select timestampdiff(SECOND, prvi_ulaz, istice) from studentski_uredjaji where student_id = ?",
                Long.class, s.getId()));
        ja(vrednost(c))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nacin").value("KOD"))
                .andExpect(jsonPath("$.kratkaSesija").value(true))
                .andExpect(jsonPath("$.uredjaji", hasSize(1)))
                .andExpect(jsonPath("$.uredjaji[0].kratka").value(true))
                .andExpect(jsonPath("$.uredjaji[0].istice",
                        startsWith(prijava.plusHours(12).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")))));
    }

    @Test
    void kratakSeNeProduzavaIIsticeZa12h() throws Exception {
        Student s = studenti.napravi("kratka@example.test");
        LocalDateTime prijava = sada();
        String token = prijaviSe(s, ",\"zapamti\":false");
        LocalDateTime istice = isticeUredjaja(s);
        assertEquals(prijava.plusHours(12), istice);

        sat.pomeri(Duration.ofMinutes(11));
        MvcResult r = ja(token).andExpect(status().isOk()).andReturn();
        assertEquals(istice, isticeUredjaja(s), "kratak uređaj se ne produžava");
        List<String> k = kolaciStudenta(r);
        assertFalse(k.isEmpty(), "posle 10 min filter obnavlja kolačić");
        k.forEach(PrijavaNaRacunaruIT::bezMaxAgeIExpires);

        sat.postavi(prijava.plusHours(12).plusSeconds(1));
        ja(token).andExpect(status().isUnauthorized());
    }

    @Test
    void dugKodSeProduzava() throws Exception {
        Student s = studenti.napravi("dug@example.test");
        String token = prijaviSe(s, "");
        sat.pomeri(Duration.ofMinutes(11));
        MvcResult r = ja(token).andExpect(status().isOk()).andReturn();
        assertEquals(sada().plusDays(365), isticeUredjaja(s));
        List<String> k = kolaciStudenta(r);
        assertEquals(1, k.size(), k.toString());
        assertTrue(k.getFirst().contains("Max-Age=31536000"), k.getFirst());
    }

    @Test
    void racunarImaPrednost() throws Exception {
        for (String zapamti : List.of("false", "true")) {
            Student s = studenti.napravi("racunar@example.test");
            List<String> k = kolaciStudenta(prijava(s, ",\"racunar\":true,\"zapamti\":" + zapamti));
            assertEquals(1, k.size(), zapamti + ": " + k);
            assertTrue(k.getFirst().contains("Max-Age=14400"), zapamti + ": " + k.getFirst());
            ja(vrednost(k.getFirst()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nacin").value("RACUNAR"))
                    .andExpect(jsonPath("$.kratkaSesija").value(false));
        }
    }

    @Test
    void kratakTelefonOdobravaRacunar() throws Exception {
        Student s = studenti.napravi("telefon@example.test");
        String telefon = prijaviSe(s, ",\"zapamti\":false");
        ja(telefon)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nacin").value("KOD"))
                .andExpect(jsonPath("$.kratkaSesija").value(true));

        // anonimni računar na /test
        MvcResult zahtev = mvc.perform(post("/public/nalog/racunar/zahtev").with(saIp())
                        .header(HttpHeaders.ORIGIN, PrijavaTestUtil.ORIGIN))
                .andExpect(status().isOk()).andReturn();
        String qr = JsonPath.read(zahtev.getResponse().getContentAsString(), "$.token");
        Cookie tajna = zahtev.getResponse().getCookie(PrijavaRacunaraService.KOLACIC);
        assertNotNull(tajna);

        // telefon sa kratkom sesijom (KOD) odobrava
        mvc.perform(get("/public/nalog/racunar/{token}", qr).with(saIp()).with(kolacic(Kolacici.STUDENT, telefon)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.indeks").value(s.getIndeks()));
        mvc.perform(post("/public/nalog/racunar/{token}/odobri", qr).with(saIp())
                        .header(HttpHeaders.ORIGIN, PrijavaTestUtil.ORIGIN).with(kolacic(Kolacici.STUDENT, telefon)))
                .andExpect(status().isNoContent());

        // računar preuzima sesiju RACUNAR
        MvcResult stanje = mvc.perform(get("/public/nalog/racunar/zahtev").with(saIp()).cookie(tajna))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stanje").value("ODOBREN"))
                .andReturn();
        List<String> k = kolaciStudenta(stanje);
        assertEquals(1, k.size(), k.toString());
        assertTrue(k.getFirst().contains("Max-Age=14400"), k.getFirst());
        ja(vrednost(k.getFirst()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nacin").value("RACUNAR"));
    }

    @Test
    void kartonNastavnikaVidiKratkaIIstice() throws Exception {
        Student s = studenti.napravi("karton@example.test");
        prijaviSe(s, "");
        prijaviSe(s, ",\"zapamti\":false");
        mvc.perform(get("/studenti/{id}/nalog", s.getId())
                        .with(PrijavaTestUtil.kaoNastavnik(PrijavaTestUtil.nastavnickiKolacic(nastavnici))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uredjaji", hasSize(2)))
                .andExpect(jsonPath("$.uredjaji[*].kratka", containsInAnyOrder(true, false)))
                .andExpect(jsonPath("$.uredjaji[0].istice").isString())
                .andExpect(jsonPath("$.uredjaji[1].istice").isString());
    }

    @Test
    void zapamtiPogresanTip400() throws Exception {
        Student s = studenti.napravi("tip@example.test");
        int pre = mejl.poslate().size();
        mvc.perform(javniPost("/public/nalog/kod", "{\"indeks\":\"" + s.getIndeks() + "\"}")).andExpect(status().isOk());
        Matcher m = KOD.matcher(mejl.cekaj(pre + 1).get(pre).telo());
        assertTrue(m.find());
        mvc.perform(javniPost("/public/nalog/prijava",
                        "{\"indeks\":\"" + s.getIndeks() + "\",\"kod\":\"" + m.group(1) + "\",\"zapamti\":\"da\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("Neispravan format podataka."))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
    }
}
