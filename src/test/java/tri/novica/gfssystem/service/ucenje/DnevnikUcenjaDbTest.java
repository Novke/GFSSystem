package tri.novica.gfssystem.service.ucenje;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tri.novica.gfssystem.entity.prijava.NacinPrijave;
import tri.novica.gfssystem.entity.ucenje.VrstaDogadjaja;
import tri.novica.gfssystem.security.GfsAutentikacijaFilter;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.security.NastavnikAutentikacija;
import tri.novica.gfssystem.security.PrijavaTestUtil;
import tri.novica.gfssystem.security.StudentAutentikacija;
import tri.novica.gfssystem.service.cas.CasPodaci;
import tri.novica.gfssystem.service.fajlovi.FajloviPodaci;
import tri.novica.gfssystem.service.prijava.NastavnikSesijaServis;
import tri.novica.gfssystem.service.prijava.StudentskaPrijava;
import tri.novica.gfssystem.service.uzivo.MedijService;
import tri.novica.gfssystem.service.uzivo.PrezentacijaService;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Jedini put upisa u dnevnik učenja ({@link DnevnikUcenja}, spec podataka o učenju 4.1 i 5) nad pravom MySQL bazom. Bez
 * {@code @Transactional} na testu: upis ide u sopstvenoj transakciji ({@code REQUIRES_NEW}) i, kad pozivalac ima
 * transakciju, tek posle njenog commit-a; svaki test briše svoje redove. Upis nikad ne baca i ne menja odgovor studentu.
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class DnevnikUcenjaDbTest {

    static final String UA_TELEFON = "Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/131.0.0.0 Mobile Safari/537.36";

    /** Sat koji test postavlja ručno ({@code @Primary}, kontekst je ionako samo ovog testa zbog {@code @MockitoSpyBean}). */
    static final class PodesivSat extends Clock {
        private volatile Instant sada = Instant.now();
        void postavi(Instant i) { sada = i; }
        @Override public ZoneId getZone() { return ZoneId.systemDefault(); }
        @Override public Clock withZone(ZoneId z) { return this; }
        @Override public Instant instant() { return sada; }
    }

    @TestConfiguration
    static class SatConfig {
        @Bean @Primary PodesivSat podesivSat() { return new PodesivSat(); }
    }

    @Autowired DnevnikUcenja dnevnik;
    @MockitoSpyBean UpisUcenja upis;
    @Autowired UcenjeSvojstva svojstva;
    @Autowired PodesivSat sat;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager transakcije;
    @Autowired MedijService medijService;
    @Autowired PrezentacijaService prezentacijaService;
    @Autowired NastavnikSesijaServis nastavnici;
    @Autowired StudentskaPrijava studentskaPrijava;

    CasPodaci d;
    FajloviPodaci f;
    Long student;
    Long prezentacija;
    Long tipTesta;
    Long test;
    String ipNastavnika;

    @BeforeEach
    void setUp() {
        sat.postavi(Instant.now());
        d = new CasPodaci(jdbc);
        f = new FajloviPodaci(jdbc, medijService, prezentacijaService, d.predmetId);
        student = d.student(null, "Učenko");
        prezentacija = f.prezentacija("Dnevnik " + d.oznaka);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        jdbc.update("delete from dogadjaji_ucenja where student_id = ?", student);
        if (test != null) jdbc.update("delete from testovi where id = ?", test);
        if (tipTesta != null) jdbc.update("delete from tipovi_testa where id = ?", tipTesta);
        if (ipNastavnika != null) {
            jdbc.update("delete from nastavnicke_sesije where ip = ?", ipNastavnika);
            jdbc.update("delete from pokusaji where kljuc = ?", ipNastavnika);
        }
        d.obrisi();
        f.ocisti();
    }

    void kaoStudent() {
        SecurityContextHolder.getContext().setAuthentication(new StudentAutentikacija(student, 1L, false));
    }

    static MockHttpServletRequest zahtev(String userAgent) {
        MockHttpServletRequest r = new MockHttpServletRequest("GET", "/public/nalog/prezentacije/1");
        if (userAgent != null) r.addHeader("User-Agent", userAgent);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(r));
        return r;
    }

    List<Map<String, Object>> redovi() {
        return jdbc.queryForList("select vreme, vrsta, predmet_id, objekat_id, detalj, uredjaj from dogadjaji_ucenja "
                + "where student_id = ? order by id", student);
    }

    int brojRedova() {
        return jdbc.queryForObject("select count(*) from dogadjaji_ucenja where student_id = ?", Integer.class, student);
    }

    Long noviTest() {
        jdbc.update("insert into tipovi_testa (aktivan, naziv, predmet_id) values (1, ?, ?)", "Kol " + d.oznaka, d.predmetId);
        tipTesta = jdbc.queryForObject("select id from tipovi_testa where naziv = ?", Long.class, "Kol " + d.oznaka);
        Long grupa = d.grupa(2026);
        jdbc.update("insert into testovi (datum, grupa_id, predmet_id, tip_testa_id) values (?, ?, ?, ?)",
                LocalDate.of(2026, 12, 9), grupa, d.predmetId, tipTesta);
        test = jdbc.queryForObject("select id from testovi where tip_testa_id = ?", Long.class, tipTesta);
        return test;
    }

    @Test
    void zabeleziUpisujeRedSaPredmetom() {
        kaoStudent();
        zahtev(UA_TELEFON);
        // MySQL datetime(3) zaokružuje višak: .123987654 bi postalo .124; upis odseca na milisekunde
        Instant trenutak = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusNanos(123_987_654);
        sat.postavi(trenutak);

        dnevnik.zabelezi(VrstaDogadjaja.PREZENTACIJA, prezentacija, null);

        List<Map<String, Object>> r = redovi();
        assertEquals(1, r.size(), r.toString());
        Map<String, Object> red = r.get(0);
        assertEquals("PREZENTACIJA", red.get("vrsta"));
        assertEquals(d.predmetId, ((Number) red.get("predmet_id")).longValue());
        assertEquals(prezentacija, ((Number) red.get("objekat_id")).longValue());
        assertNull(red.get("detalj"));
        assertEquals("TELEFON", red.get("uredjaj"));
        LocalDateTime ocekivano = LocalDateTime.ofInstant(trenutak, ZoneId.systemDefault()).truncatedTo(ChronoUnit.MILLIS);
        assertEquals(ocekivano, jdbc.queryForObject("select vreme from dogadjaji_ucenja where student_id = ?",
                LocalDateTime.class, student));
    }

    @Test
    void predmetObjektaPoVrsti() {
        Long fajl = f.fajl(prezentacija, null, "vezba.docx");
        Long t = noviTest();
        assertEquals(d.predmetId, dnevnik.predmetObjekta(VrstaDogadjaja.PREZENTACIJA, prezentacija));
        assertEquals(d.predmetId, dnevnik.predmetObjekta(VrstaDogadjaja.REZULTAT_TESTA, t));
        for (VrstaDogadjaja v : List.of(VrstaDogadjaja.FAJL, VrstaDogadjaja.FAJL_MEJL, VrstaDogadjaja.FAJL_KOD, VrstaDogadjaja.HTML)) {
            assertEquals(d.predmetId, dnevnik.predmetObjekta(v, fajl), v.name());
        }
        for (VrstaDogadjaja v : List.of(VrstaDogadjaja.PREDMET, VrstaDogadjaja.MOJI_ZADACI, VrstaDogadjaja.OCENA)) {
            assertEquals(4242L, dnevnik.predmetObjekta(v, 4242L), v.name());
        }
        for (VrstaDogadjaja v : List.of(VrstaDogadjaja.NALOG, VrstaDogadjaja.PUSH_UKLJUCEN, VrstaDogadjaja.PUSH_ISKLJUCEN,
                VrstaDogadjaja.APLIKACIJA_INSTALIRANA, VrstaDogadjaja.APLIKACIJA, VrstaDogadjaja.OBAVESTENJE_DODIR)) {
            assertNull(dnevnik.predmetObjekta(v, 4242L), v.name());
        }
        // nepostojeći objekat i objekat bez id-ja: nema predmeta, ništa ne puca
        assertNull(dnevnik.predmetObjekta(VrstaDogadjaja.PREZENTACIJA, -1L));
        assertNull(dnevnik.predmetObjekta(VrstaDogadjaja.FAJL, -1L));
        assertNull(dnevnik.predmetObjekta(VrstaDogadjaja.REZULTAT_TESTA, -1L));
        assertNull(dnevnik.predmetObjekta(VrstaDogadjaja.PREDMET, null));
    }

    @Test
    void bezStudentaNistaNeUpisuje() {
        zahtev(UA_TELEFON);
        dnevnik.zabelezi(VrstaDogadjaja.PREDMET, d.predmetId, null);
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken("kljuc", "anonymousUser",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
        dnevnik.zabelezi(VrstaDogadjaja.PREDMET, d.predmetId, null);
        verify(upis, never()).upisi(any());
        assertEquals(0, brojRedova());
    }

    /**
     * Pravi lanac identiteta ({@link GfsAutentikacijaFilter}): isti pregledač nosi važeću sesiju nastavnika i važeći uređaj
     * studenta; nastavnik ima prednost, pa se ništa ne beleži. Kontrola: sa samo studentskim kolačićem isti poziv upisuje red.
     */
    @Test
    void nastavnikSeNeBelezi() throws Exception {
        ipNastavnika = "203.0.113." + ThreadLocalRandom.current().nextInt(1, 255);
        String nastavnik = nastavnici.prijavi(PrijavaTestUtil.KORISNIK, PrijavaTestUtil.LOZINKA, ipNastavnika, "JUnit");
        MockHttpServletResponse prijava = new MockHttpServletResponse();
        studentskaPrijava.prijavi(student, NacinPrijave.KOD, new MockHttpServletRequest(), prijava);
        String h = prijava.getHeader("Set-Cookie");
        String studentskiToken = h.substring((Kolacici.STUDENT + "=").length(), h.indexOf(';'));
        GfsAutentikacijaFilter filter = new GfsAutentikacijaFilter(nastavnici, studentskaPrijava, Clock.systemDefaultZone());

        MockHttpServletRequest oba = zahtev(UA_TELEFON);
        oba.setCookies(new Cookie(Kolacici.NASTAVNIK, nastavnik), new Cookie(Kolacici.STUDENT, studentskiToken));
        filter.doFilter(oba, new MockHttpServletResponse(), (req, res) -> {
            assertTrue(NastavnikAutentikacija.trenutna().isPresent(), "nastavnik ima prednost");
            assertTrue(StudentAutentikacija.trenutna().isEmpty());
            dnevnik.zabelezi(VrstaDogadjaja.PREDMET, d.predmetId, null);
        });
        verify(upis, never()).upisi(any());
        assertEquals(0, brojRedova());

        SecurityContextHolder.clearContext();
        MockHttpServletRequest samoStudent = zahtev(UA_TELEFON);
        samoStudent.setCookies(new Cookie(Kolacici.STUDENT, studentskiToken));
        filter.doFilter(samoStudent, new MockHttpServletResponse(), (req, res) ->
                dnevnik.zabelezi(VrstaDogadjaja.PREDMET, d.predmetId, null));
        assertEquals(1, brojRedova(), "kontrola: isti zahtev bez nastavnika se beleži");
    }

    @Test
    void svojstvaIzPodesavanja() {
        assertTrue(svojstva.belezi());
        assertEquals("-", svojstva.stanje().cron(), "testovi gase nedeljno stanje materijala");
    }

    @Test
    void iskljucenPrekidacNistaNeUpisuje() {
        kaoStudent();
        zahtev(UA_TELEFON);
        DnevnikUcenja iskljucen = new DnevnikUcenja(new UcenjeSvojstva(false, new UcenjeSvojstva.Stanje("-")), upis, jdbc, sat);
        iskljucen.zabelezi(VrstaDogadjaja.PREZENTACIJA, prezentacija, null);
        verify(upis, never()).upisi(any());
        assertEquals(0, brojRedova());
    }

    @Test
    void padUpisaNeBaca(CapturedOutput izlaz) {
        kaoStudent();
        zahtev(UA_TELEFON);
        // Poruke greške nose vrednosti (ovde id i ime studenta, kao što bi ih nosio SQL ili poruka drajvera): ne smeju u log.
        SQLException uzrok = new SQLException("Duplicate entry '" + student + "-Učenko'", "23000",
                new SQLException("veza pala: Učenko", "08S01"));
        doThrow(new DataAccessResourceFailureException("baza ne odgovara za studenta " + student, uzrok))
                .when(upis).upisi(any());

        assertDoesNotThrow(() -> dnevnik.zabelezi(VrstaDogadjaja.PREZENTACIJA, prezentacija, null));

        assertEquals(0, brojRedova());
        List<String> upozorenja = izlaz.getOut().lines().filter(l -> l.contains("nije upisan")).toList();
        assertEquals(1, upozorenja.size(), izlaz.getOut());
        String poruka = upozorenja.get(0).substring(upozorenja.get(0).indexOf("DnevnikUcenja"));
        assertTrue(upozorenja.get(0).contains("WARN"), upozorenja.get(0));
        assertTrue(poruka.contains("PREZENTACIJA"), poruka);
        assertTrue(poruka.contains("DataAccessResourceFailureException"), poruka);
        assertTrue(poruka.contains("(SQLState 08S01)"), "SQLState najdubljeg uzroka: " + poruka);
        assertFalse(poruka.contains("baza ne odgovara"), poruka);
        assertFalse(poruka.contains("Duplicate entry"), poruka);
        assertFalse(poruka.contains("veza pala"), poruka);
        assertFalse(Pattern.compile("\\b" + student + "\\b").matcher(poruka).find(), "id studenta u logu: " + poruka);
        assertFalse(poruka.contains("Učenko"), poruka);
    }

    @Test
    void padBezSqlUzrokaLogujeSamoVrstuIKlasu(CapturedOutput izlaz) {
        kaoStudent();
        zahtev(UA_TELEFON);
        doThrow(new IllegalStateException("tajna " + student)).when(upis).upisi(any());

        assertDoesNotThrow(() -> dnevnik.zabelezi(VrstaDogadjaja.PREZENTACIJA, prezentacija, null));

        List<String> upozorenja = izlaz.getOut().lines().filter(l -> l.contains("nije upisan")).toList();
        assertEquals(1, upozorenja.size(), izlaz.getOut());
        String poruka = upozorenja.get(0).substring(upozorenja.get(0).indexOf("DnevnikUcenja"));
        assertTrue(poruka.endsWith("Događaj učenja PREZENTACIJA nije upisan: IllegalStateException"), poruka);
    }

    @Test
    void sqlStateNajdubljegUzroka() {
        assertNull(DnevnikUcenja.sqlState(new IllegalStateException("x")));
        assertNull(DnevnikUcenja.sqlState(new RuntimeException(new SQLException("bez stanja"))));
        assertEquals("23000", DnevnikUcenja.sqlState(new RuntimeException(new SQLException("a", "23000"))));
        assertEquals("08S01", DnevnikUcenja.sqlState(new RuntimeException(
                new SQLException("a", "23000", new IllegalStateException(new SQLException("b", "08S01"))))));
        assertEquals("23000", DnevnikUcenja.sqlState(new RuntimeException(
                new SQLException("a", "23000", new SQLException("b bez stanja")))));
    }

    @Test
    void uTransakcijiPozivaocaUpisujeTekPosleCommita() {
        kaoStudent();
        zahtev(UA_TELEFON);
        new TransactionTemplate(transakcije).executeWithoutResult(status -> {
            dnevnik.zabelezi(VrstaDogadjaja.PREZENTACIJA, prezentacija, null);
            verify(upis, never()).upisi(any());
        });
        assertEquals(1, brojRedova());
    }

    @Test
    void vracenaTransakcijaPozivaocaNistaNeUpisuje() {
        kaoStudent();
        zahtev(UA_TELEFON);
        new TransactionTemplate(transakcije).executeWithoutResult(status -> {
            dnevnik.zabelezi(VrstaDogadjaja.PREZENTACIJA, prezentacija, null);
            status.setRollbackOnly();
        });
        assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transakcije).executeWithoutResult(status -> {
            dnevnik.zabelezi(VrstaDogadjaja.PREZENTACIJA, prezentacija, null);
            throw new IllegalStateException("posao pozivaoca nije uspeo");
        }));
        verify(upis, never()).upisi(any());
        assertEquals(0, brojRedova());
    }

    @Test
    void padUpisaPosleCommitaNeBaca() {
        kaoStudent();
        zahtev(UA_TELEFON);
        doThrow(new DataAccessResourceFailureException("baza ne odgovara")).when(upis).upisi(any());
        assertDoesNotThrow(() -> new TransactionTemplate(transakcije).executeWithoutResult(status ->
                dnevnik.zabelezi(VrstaDogadjaja.PREZENTACIJA, prezentacija, null)));
        verify(upis).upisi(any());
        assertEquals(0, brojRedova());
    }

    /** Spec, "Review Focus" 4: tabela zaključana dok student otvara prezentaciju; upis odustaje brzo, poziv se vraća normalno. */
    @Test
    void zakljucanaTabelaNeZadrzavaZahtev(CapturedOutput izlaz) throws Exception {
        try (Connection druga = dataSource.getConnection(); Statement s = druga.createStatement()) {
            s.execute("LOCK TABLES dogadjaji_ucenja WRITE");
            try {
                // Rok upisa je 2 s; 5 s je granica posle koje test pada umesto da visi. Telo radi u drugoj niti
                // (assertTimeoutPreemptively), pa student i zahtev moraju da se postave u njoj.
                assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
                    try {
                        kaoStudent();
                        zahtev(UA_TELEFON);
                        dnevnik.zabelezi(VrstaDogadjaja.PREZENTACIJA, prezentacija, null);
                    } finally {
                        SecurityContextHolder.clearContext();
                        RequestContextHolder.resetRequestAttributes();
                    }
                }, "upis je čekao zaključanu tabelu duže od 5 s");
            } finally {
                s.execute("UNLOCK TABLES");
            }
        }
        verify(upis).upisi(any());
        assertEquals(0, brojRedova());
        List<String> upozorenja = izlaz.getOut().lines().filter(l -> l.contains("nije upisan")).toList();
        assertEquals(1, upozorenja.size(), izlaz.getOut());
        assertTrue(upozorenja.get(0).contains("QueryTimeoutException"), upozorenja.get(0));
    }

    @Test
    void detaljJeSamoKratkaOznaka() {
        kaoStudent();
        zahtev(UA_TELEFON);
        dnevnik.zabelezi(VrstaDogadjaja.OBAVESTENJE_DODIR, null, "otkazan-123");
        dnevnik.zabelezi(VrstaDogadjaja.OBAVESTENJE_DODIR, null, "<b>");
        List<Map<String, Object>> r = redovi();
        assertEquals(2, r.size(), r.toString());
        assertEquals("otkazan", r.get(0).get("detalj"));
        assertNull(r.get(1).get("detalj"));
        assertNull(r.get(0).get("predmet_id"));
        assertNull(r.get(0).get("objekat_id"));
    }

    @Test
    void ocistiDetalj() {
        assertEquals("otkazan", DnevnikUcenja.ocistiDetalj("otkazan-123"));
        assertNull(DnevnikUcenja.ocistiDetalj("<b>"));
        assertEquals("cas", DnevnikUcenja.ocistiDetalj("cas-17-2026-12-10"));
        assertEquals("posle-casa", DnevnikUcenja.ocistiDetalj("posle-casa-2026-12-10"));
        assertEquals("anketa-cas", DnevnikUcenja.ocistiDetalj("anketa-cas"));
        assertEquals("ne_stize", DnevnikUcenja.ocistiDetalj("ne_stize"));
        assertEquals("proba", DnevnikUcenja.ocistiDetalj("proba"), "dodir probnog obaveštenja (vrsta PROBA)");
        assertNull(DnevnikUcenja.ocistiDetalj(null));
        assertNull(DnevnikUcenja.ocistiDetalj(""));
        assertNull(DnevnikUcenja.ocistiDetalj("123-456"), "samo cifre i crtice ne ostavljaju oznaku");
        assertNull(DnevnikUcenja.ocistiDetalj("Otkazan"), "velika slova nisu oznaka");
        assertNull(DnevnikUcenja.ocistiDetalj("otkazan cas"), "razmak je slobodan tekst");
        assertNull(DnevnikUcenja.ocistiDetalj("č"));
        assertEquals("a".repeat(40), DnevnikUcenja.ocistiDetalj("a".repeat(40)));
        assertNull(DnevnikUcenja.ocistiDetalj("a".repeat(41)));
    }
}
