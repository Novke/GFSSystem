package tri.novica.gfssystem.rest.ucenje;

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
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.dto.uzivo.KomandaCmd;
import tri.novica.gfssystem.dto.uzivo.PokreniCmd;
import tri.novica.gfssystem.dto.uzivo.TipKomande;
import tri.novica.gfssystem.entity.prijava.NacinPrijave;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.security.PrijavaTestUtil;
import tri.novica.gfssystem.service.cas.CasPodaci;
import tri.novica.gfssystem.service.fajlovi.FajloviPodaci;
import tri.novica.gfssystem.service.mejl.LazniMejlServis;
import tri.novica.gfssystem.service.prijava.NastavnikSesijaServis;
import tri.novica.gfssystem.service.prijava.StudentskaPrijava;
import tri.novica.gfssystem.service.push.LazniUredjaj;
import tri.novica.gfssystem.service.ucenje.UpisUcenja;
import tri.novica.gfssystem.service.uzivo.IzvodjenjeService;
import tri.novica.gfssystem.service.uzivo.MedijService;
import tri.novica.gfssystem.service.uzivo.PrezentacijaService;

import java.nio.charset.StandardCharsets;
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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Događaji učenja na postojećim putanjama naloga i {@code NALOG} (spec podataka o učenju 4.1 i 5), kroz ceo bezbednosni
 * lanac nad pravom bazom: red nastaje tek posle uspešnog odgovora (404, 403 ne), tačno jednom po zahtevu, sa objektom i
 * predmetom; {@code REZULTAT_TESTA} samo uz {@code pregled=1}; {@code FAJL_KOD} samo uz prijavljenog studenta; {@code NALOG}
 * najviše jednom u 10 minuta po uređaju, ne za čas, ankete, obaveštenja, test, računar, prijavu ni sesiju računara; nastavnik
 * se ne beleži; pad upisa ne menja odgovor studentu (Review Focus 4). Bez {@code @Transactional}: test čisti za sobom.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({DogadjajiNalogaIT.SatConfig.class, LazniMejlServis.class})
class DogadjajiNalogaIT {

    static final String UA_TELEFON = "Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/131.0.0.0 Mobile Safari/537.36";
    static final byte[] HTML = ("<!doctype html>\n<html lang=\"sr\"><head><meta charset=\"utf-8\"><title>Korak po korak</title>"
            + "</head><body><h1>Konverzije</h1></body></html>\n").getBytes(StandardCharsets.UTF_8);

    /** Sat koji test postavlja ručno ({@code @Primary}; kontekst je ionako samo ovog testa zbog {@code @MockitoSpyBean}). */
    static final class PodesivSat extends Clock {
        private volatile Instant sada = Instant.now();
        void postavi(Instant i) { sada = i; }
        void pomeri(Duration d) { sada = sada.plus(d); }
        @Override public ZoneId getZone() { return ZoneId.systemDefault(); }
        @Override public Clock withZone(ZoneId z) { return this; }
        @Override public Instant instant() { return sada; }
    }

    @TestConfiguration
    static class SatConfig {
        @Bean @Primary PodesivSat podesivSatUcenja() { return new PodesivSat(); }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;
    @Autowired StudentskaPrijava studentskaPrijava;
    @Autowired NastavnikSesijaServis nastavnici;
    @Autowired IzvodjenjeService izvodjenjeService;
    @Autowired PrezentacijaService prezentacijaService;
    @Autowired MedijService medijService;
    @Autowired LazniMejlServis mejl;
    @Autowired PodesivSat sat;
    @MockitoSpyBean UpisUcenja upis;

    CasPodaci d;
    FajloviPodaci f;
    Long g1, g2, ana, bora, l1, prez, slajd, fajl, html;
    Long tipTesta, test;
    String ip, ipNastavnika;

    @BeforeEach
    void setUp() {
        sat.postavi(Instant.now());
        mejl.ocisti();
        ip = "10." + ThreadLocalRandom.current().nextInt(1, 250) + "." + ThreadLocalRandom.current().nextInt(1, 250) + "."
                + ThreadLocalRandom.current().nextInt(1, 250);
        d = new CasPodaci(jdbc);
        f = new FajloviPodaci(jdbc, medijService, prezentacijaService, d.predmetId);
        g1 = d.grupa(2026);
        g2 = d.grupa(2026);
        ana = d.student(g1, "Ana");
        bora = d.student(g2, "Bora");
        jdbc.update("update studenti set email = ? where id = ?", "ana.ucenje@example.test", ana);
        l1 = d.predavanje(g1, LocalDate.now());
        prez = f.prezentacija("Učenje " + d.oznaka);
        slajd = f.slajd(prez, "Uvod");
        fajl = f.fajl(prez, null, "vezba.docx");
        html = f.fajl(prez, null, "kako-se-radi.html", HTML);
    }

    @AfterEach
    void tearDown() {
        jdbc.update("delete from pokusaji where kljuc in (select concat('u:', id) from studentski_uredjaji where student_id in (?, ?))",
                ana, bora);
        jdbc.update("delete from pokusaji where vrsta = 'MEJL_FAJLA' and kljuc in (?, ?)", ana.toString(), bora.toString());
        jdbc.update("delete from pokusaji where kljuc = ?", ip);
        if (ipNastavnika != null) {
            jdbc.update("delete from nastavnicke_sesije where ip = ?", ipNastavnika);
            jdbc.update("delete from pokusaji where kljuc = ?", ipNastavnika);
        }
        if (test != null) {
            jdbc.update("delete from polaganja where test_id = ?", test);
            jdbc.update("delete from testovi where id = ?", test);
        }
        if (tipTesta != null) jdbc.update("delete from tipovi_testa where id = ?", tipTesta);
        d.obrisi();   // studenti -> dogadjaji_ucenja kaskadom
        f.ocisti();
    }

    // ---------------------------------------------------------------- pomoć

    Cookie kolacic(Long studentId, NacinPrijave nacin) {
        MockHttpServletResponse res = new MockHttpServletResponse();
        studentskaPrijava.prijavi(studentId, nacin, new MockHttpServletRequest(), res);
        String h = res.getHeader("Set-Cookie");
        assertNotNull(h);
        return new Cookie(Kolacici.STUDENT, h.substring(h.indexOf('=') + 1, h.indexOf(';')));
    }

    Cookie kolacic(Long studentId) {
        return kolacic(studentId, NacinPrijave.KOD);
    }

    /** Zahtev sa telefona, iz pregledača (same-origin), sa adrese ovog testa. */
    MockHttpServletRequestBuilder sa(MockHttpServletRequestBuilder b, Cookie... kolacici) {
        b.header("User-Agent", UA_TELEFON).header("Sec-Fetch-Site", "same-origin").with(adresa());
        if (kolacici.length > 0) b.cookie(kolacici);
        return b;
    }

    RequestPostProcessor adresa() {
        return r -> {
            r.setRemoteAddr(ip);
            return r;
        };
    }

    List<Map<String, Object>> redovi(Long studentId, String vrsta) {
        return jdbc.queryForList("select vreme, vrsta, predmet_id, objekat_id, detalj, uredjaj from dogadjaji_ucenja "
                + "where student_id = ? and vrsta = ? order by id", studentId, vrsta);
    }

    int broj(Long studentId, String vrsta) {
        return redovi(studentId, vrsta).size();
    }

    int sviRedovi(Long studentId) {
        return jdbc.queryForObject("select count(*) from dogadjaji_ucenja where student_id = ?", Integer.class, studentId);
    }

    void jedanRed(Long studentId, String vrsta, Long objekat, Long predmet) {
        List<Map<String, Object>> r = redovi(studentId, vrsta);
        assertEquals(1, r.size(), vrsta + ": " + r);
        assertEquals(objekat, r.getFirst().get("objekat_id") == null ? null : ((Number) r.getFirst().get("objekat_id")).longValue());
        assertEquals(predmet, r.getFirst().get("predmet_id") == null ? null : ((Number) r.getFirst().get("predmet_id")).longValue());
        assertNull(r.getFirst().get("detalj"));
        assertEquals("TELEFON", r.getFirst().get("uredjaj"));
    }

    /** Završeno izvođenje prezentacije sa grupom predavanja l1, slajd prikazan: nalog tada otvara prezentaciju i fajlove. */
    void odrzi() {
        Long iz = izvodjenjeService.pokreni(prez, new PokreniCmd(false, null, l1)).id();
        jdbc.update("insert into prikazani_slajdovi (izvodjenje_id, slajd_id, grupa_id, prvi_put) values (?, ?, ?, ?)",
                iz, slajd, g1, LocalDateTime.now());
        f.zavrsiIzvodjenje(iz);
    }

    /** Izvođenje na predavanju l1 u toku, prvi slajd na tabli: važeći kod za {@code /f/<kod>}. */
    String kodCasa() {
        Long iz = izvodjenjeService.pokreni(prez, new PokreniCmd(false, null, l1)).id();
        izvodjenjeService.komanda(iz, new KomandaCmd(TipKomande.IDI_NA, 0));
        return jdbc.queryForObject("select aktivan_kod from kodovi_fajlova where predavanje_id = ?", String.class, l1);
    }

    /** Objavljen papirni test grupe g1 sa poenima studenta Ana. */
    void objavljenTest() {
        jdbc.update("insert into tipovi_testa (aktivan, naziv, predmet_id) values (1, ?, ?)", "Kol " + d.oznaka, d.predmetId);
        tipTesta = jdbc.queryForObject("select id from tipovi_testa where naziv = ?", Long.class, "Kol " + d.oznaka);
        jdbc.update("insert into testovi (datum, grupa_id, predmet_id, tip_testa_id, max_poena, objavljeno) values (?, ?, ?, ?, ?, ?)",
                LocalDate.now(), g1, d.predmetId, tipTesta, 20, LocalDateTime.now());
        test = jdbc.queryForObject("select id from testovi where tip_testa_id = ?", Long.class, tipTesta);
        jdbc.update("insert into polaganja (test_id, student_id, ostvareni_poeni) values (?, ?, ?)", test, ana, 15.0);
    }

    // ---------------------------------------------------------------- prezentacija, predmet, ocena, moji zadaci

    @Test
    void pregledPrezentacijeBeleziJednom() throws Exception {
        odrzi();
        Instant sada = sat.instant();
        mvc.perform(sa(get("/public/nalog/prezentacije/{id}", prez), kolacic(ana))).andExpect(status().isOk());
        jedanRed(ana, "PREZENTACIJA", prez, d.predmetId);
        assertEquals(LocalDateTime.ofInstant(sada, ZoneId.systemDefault()).truncatedTo(ChronoUnit.MILLIS),
                redovi(ana, "PREZENTACIJA").getFirst().get("vreme"), "vreme iz Clock bean-a");
    }

    @Test
    void tudjaPrezentacija404NeBelezi() throws Exception {
        odrzi();
        mvc.perform(sa(get("/public/nalog/prezentacije/{id}", prez), kolacic(bora))).andExpect(status().isNotFound());
        mvc.perform(sa(get("/public/nalog/prezentacije/{id}", 999_999_999L), kolacic(ana))).andExpect(status().isNotFound());
        assertEquals(0, sviRedovi(bora), "404 ne ostavlja nijedan red, ni NALOG");
        assertEquals(0, sviRedovi(ana));
    }

    @Test
    void predmetSaPrezentacijama() throws Exception {
        Cookie a = kolacic(ana);
        mvc.perform(sa(get("/public/nalog/predmeti/{id}/prisustvo", d.predmetId), a)).andExpect(status().isOk());
        mvc.perform(sa(get("/public/nalog/predmeti/{id}/vezbanje", d.predmetId), a)).andExpect(status().isOk());
        assertEquals(0, broj(ana, "PREDMET"), "strana predmeta je kartica Materijali (prezentacije), ne ostale kartice");
        mvc.perform(sa(get("/public/nalog/predmeti/{id}/prezentacije", d.predmetId), a)).andExpect(status().isOk());
        jedanRed(ana, "PREDMET", d.predmetId, d.predmetId);
        mvc.perform(sa(get("/public/nalog/predmeti/{id}/prezentacije", d.predmetId), kolacic(bora)))
                .andExpect(status().isNotFound());
        assertEquals(0, sviRedovi(bora));
    }

    @Test
    void ocenaIMojiZadaci() throws Exception {
        Cookie a = kolacic(ana);
        mvc.perform(sa(get("/public/nalog/predmeti/{id}/ocena", d.predmetId), a)).andExpect(status().isOk());
        jedanRed(ana, "OCENA", d.predmetId, d.predmetId);
        mvc.perform(sa(get("/public/nalog/predmeti/{id}/moji-zadaci", d.predmetId), a)).andExpect(status().isOk());
        jedanRed(ana, "MOJI_ZADACI", d.predmetId, d.predmetId);
        Cookie b = kolacic(bora);
        mvc.perform(sa(get("/public/nalog/predmeti/{id}/ocena", d.predmetId), b)).andExpect(status().isNotFound());
        mvc.perform(sa(get("/public/nalog/predmeti/{id}/moji-zadaci", d.predmetId), b)).andExpect(status().isNotFound());
        assertEquals(0, sviRedovi(bora));
    }

    // ---------------------------------------------------------------- rezultat testa

    @Test
    void rezultatBezPregledaNeBelezi() throws Exception {
        objavljenTest();
        Cookie a = kolacic(ana);
        mvc.perform(sa(get("/public/nalog/testovi/{id}/rezultat", test), a)).andExpect(status().isOk());
        mvc.perform(sa(get("/public/nalog/testovi/{id}/rezultat", test).param("pregled", "0"), a)).andExpect(status().isOk());
        mvc.perform(sa(get("/public/nalog/testovi/{id}/rezultat", test).param("pregled", "false"), a)).andExpect(status().isOk());
        assertEquals(0, broj(ana, "REZULTAT_TESTA"), "prikaz posle predaje i čitanje na tajmer se ne računaju");
    }

    @Test
    void rezultatSaPregledomBelezi() throws Exception {
        objavljenTest();
        mvc.perform(sa(get("/public/nalog/testovi/{id}/rezultat", test).param("pregled", "1"), kolacic(ana)))
                .andExpect(status().isOk());
        jedanRed(ana, "REZULTAT_TESTA", test, d.predmetId);
        mvc.perform(sa(get("/public/nalog/testovi/{id}/rezultat", test).param("pregled", "1"), kolacic(bora)))
                .andExpect(status().isNotFound());
        assertEquals(0, sviRedovi(bora), "tuđ rezultat (404) se ne beleži");
    }

    // ---------------------------------------------------------------- fajlovi

    @Test
    void fajlIzNalogaBelezi() throws Exception {
        odrzi();
        Cookie a = kolacic(ana);
        mvc.perform(sa(get("/public/nalog/fajlovi/{id}", fajl), a)).andExpect(status().isOk());
        jedanRed(ana, "FAJL", fajl, d.predmetId);
        mvc.perform(sa(get("/public/nalog/fajlovi/{id}/prikaz", html), a)).andExpect(status().isOk());
        mvc.perform(sa(get("/public/nalog/fajlovi/{id}/prikaz", fajl), a)).andExpect(status().isNotFound());
        jedanRed(ana, "HTML", html, d.predmetId);
        mvc.perform(sa(post("/public/nalog/fajlovi/{id}/mejl", fajl), a)).andExpect(status().isAccepted());
        mejl.cekaj(1);
        jedanRed(ana, "FAJL_MEJL", fajl, d.predmetId);
        assertEquals(1, broj(ana, "FAJL"), "prikaz HTML-a nije preuzimanje");

        Cookie b = kolacic(bora);
        mvc.perform(sa(get("/public/nalog/fajlovi/{id}", fajl), b)).andExpect(status().isNotFound());
        mvc.perform(sa(get("/public/nalog/fajlovi/{id}/prikaz", html), b)).andExpect(status().isNotFound());
        mvc.perform(sa(post("/public/nalog/fajlovi/{id}/mejl", fajl), b)).andExpect(status().isNotFound());
        assertEquals(0, sviRedovi(bora));
    }

    @Test
    void fajlSaTableBeleziSamoPrijavljenog() throws Exception {
        String kod = kodCasa();
        mvc.perform(sa(get("/public/fajlovi/{kod}/{f}", kod, fajl))).andExpect(status().isOk());
        assertEquals(0, jdbc.queryForObject("select count(*) from dogadjaji_ucenja where vrsta = 'FAJL_KOD' and objekat_id = ?",
                Integer.class, fajl), "bez prijavljenog studenta preuzimanje sa table ostaje bezimeno");
        Cookie a = kolacic(ana);
        mvc.perform(sa(get("/public/fajlovi/{kod}", kod), a)).andExpect(status().isOk());
        assertEquals(0, sviRedovi(ana), "spisak sa table nije događaj (ni NALOG: putanja je van naloga)");
        mvc.perform(sa(get("/public/fajlovi/{kod}/{f}", kod, fajl), a)).andExpect(status().isOk());
        jedanRed(ana, "FAJL_KOD", fajl, d.predmetId);
        mvc.perform(sa(get("/public/fajlovi/{kod}/{f}", "0000", fajl), a)).andExpect(status().isNotFound());
        assertEquals(1, sviRedovi(ana), "pogrešan kod se ne beleži, a /f nikad ne daje NALOG");
    }

    // ---------------------------------------------------------------- push

    @Test
    void pushUkljucenIIskljucen() throws Exception {
        Cookie a = kolacic(ana);
        String telo = json.writeValueAsString(new LazniUredjaj().cmd());
        mvc.perform(sa(put("/public/nalog/push"), a).contentType(MediaType.APPLICATION_JSON)
                .content("{\"endpoint\":\"https://evil.example.com/x\",\"p256dh\":\"AAAA\",\"auth\":\"kratko\"}"))
                .andExpect(status().isBadRequest());
        assertEquals(0, broj(ana, "PUSH_UKLJUCEN"), "neispravna pretplata se ne beleži");
        mvc.perform(sa(put("/public/nalog/push"), a).contentType(MediaType.APPLICATION_JSON).content(telo))
                .andExpect(status().isNoContent());
        jedanRed(ana, "PUSH_UKLJUCEN", null, null);
        mvc.perform(sa(delete("/public/nalog/push"), a)).andExpect(status().isNoContent());
        jedanRed(ana, "PUSH_ISKLJUCEN", null, null);
    }

    /** Tiho usklađivanje fronta sa pretplatom pregledača ({@code sinhronizacija=1}) se beleži, ali sa oznakom. */
    @Test
    void pushSinhronizacijaNosiOznaku() throws Exception {
        Cookie a = kolacic(ana);
        String telo = json.writeValueAsString(new LazniUredjaj().cmd());
        mvc.perform(sa(put("/public/nalog/push").param("sinhronizacija", "1"), a).contentType(MediaType.APPLICATION_JSON)
                .content(telo)).andExpect(status().isNoContent());
        mvc.perform(sa(put("/public/nalog/push"), a).contentType(MediaType.APPLICATION_JSON).content(telo))
                .andExpect(status().isNoContent());
        mvc.perform(sa(delete("/public/nalog/push").param("sinhronizacija", "1"), a)).andExpect(status().isNoContent());
        mvc.perform(sa(delete("/public/nalog/push").param("sinhronizacija", "false"), a)).andExpect(status().isNoContent());

        List<Map<String, Object>> ukljucen = redovi(ana, "PUSH_UKLJUCEN");
        assertEquals(2, ukljucen.size(), ukljucen.toString());
        assertEquals("sinhronizacija", ukljucen.get(0).get("detalj"), "usklađivanje fronta");
        assertNull(ukljucen.get(1).get("detalj"), "studentova radnja: bez parametra kao pre");
        List<Map<String, Object>> iskljucen = redovi(ana, "PUSH_ISKLJUCEN");
        assertEquals(2, iskljucen.size(), iskljucen.toString());
        assertEquals("sinhronizacija", iskljucen.get(0).get("detalj"));
        assertNull(iskljucen.get(1).get("detalj"), "sinhronizacija=false je studentova radnja");
        for (Map<String, Object> r : List.of(ukljucen.get(0), ukljucen.get(1), iskljucen.get(0), iskljucen.get(1))) {
            assertNull(r.get("objekat_id"));
            assertNull(r.get("predmet_id"));
            assertEquals("TELEFON", r.get("uredjaj"));
        }
    }

    // ---------------------------------------------------------------- NALOG

    @Test
    void nalogNajviseJednomU10Minuta() throws Exception {
        Cookie a = kolacic(ana);
        Instant t0 = sat.instant();
        mvc.perform(sa(get("/public/nalog/ja"), a)).andExpect(status().isOk());
        jedanRed(ana, "NALOG", null, null);
        sat.pomeri(Duration.ofMinutes(5));
        mvc.perform(sa(get("/public/nalog/predmeti"), a)).andExpect(status().isOk());
        assertEquals(1, broj(ana, "NALOG"), "5 minuta posle: isti uređaj se ne beleži ponovo");
        sat.pomeri(Duration.ofMinutes(6));
        mvc.perform(sa(get("/public/nalog/ja"), a)).andExpect(status().isOk());
        List<Map<String, Object>> r = redovi(ana, "NALOG");
        assertEquals(2, r.size(), "11 minuta posle prvog upisa: nov red");
        assertEquals(LocalDateTime.ofInstant(t0.plus(Duration.ofMinutes(11)), ZoneId.systemDefault()).truncatedTo(ChronoUnit.MILLIS),
                r.get(1).get("vreme"));

        // prag je po uređaju: drugi uređaj istog studenta odmah dobija svoj red
        mvc.perform(sa(get("/public/nalog/ja"), kolacic(ana))).andExpect(status().isOk());
        assertEquals(3, broj(ana, "NALOG"));
    }

    @Test
    void casIAnketeNePraveNalog() throws Exception {
        Cookie a = kolacic(ana);
        for (String put : List.of("/public/nalog/cas", "/public/nalog/ankete", "/public/nalog/obavestenja",
                "/public/nalog/testovi", "/public/nalog/stanje")) {
            mvc.perform(sa(get(put), a)).andExpect(status().is2xxSuccessful());
        }
        assertEquals(0, broj(ana, "NALOG"), "automatske provere na času i testu i prijava ne računaju se kao nalog");
        mvc.perform(sa(get("/public/nalog/ja"), a)).andExpect(status().isOk());
        assertEquals(1, broj(ana, "NALOG"), "kontrola: obična putanja naloga se beleži (izuzete nisu potrošile prag)");
    }

    @Test
    void casoviNijeIzuzet() throws Exception {
        mvc.perform(sa(get("/public/nalog/casovi"), kolacic(ana))).andExpect(status().isOk());
        jedanRed(ana, "NALOG", null, null);
    }

    @Test
    void ucionicaNePraviNalog() throws Exception {
        objavljenTest();
        Cookie racunar = kolacic(ana, NacinPrijave.RACUNAR);
        mvc.perform(sa(get("/public/nalog/ja"), racunar)).andExpect(status().isOk());
        mvc.perform(sa(get("/public/nalog/predmeti/{id}/testovi", d.predmetId), racunar)).andExpect(status().isOk());
        assertEquals(0, broj(ana, "NALOG"), "sesija računara u učionici nije rad u nalogu");
        mvc.perform(sa(get("/public/nalog/ja"), kolacic(ana))).andExpect(status().isOk());
        jedanRed(ana, "NALOG", null, null);
    }

    // ---------------------------------------------------------------- nastavnik

    @Test
    void nastavnikNistaNeBelezi() throws Exception {
        odrzi();
        String kod = kodCasa();
        ipNastavnika = "203.0.113." + ThreadLocalRandom.current().nextInt(1, 255);
        Cookie nastavnik = new Cookie(Kolacici.NASTAVNIK,
                nastavnici.prijavi(PrijavaTestUtil.KORISNIK, PrijavaTestUtil.LOZINKA, ipNastavnika, "JUnit"));
        Cookie a = kolacic(ana);
        // isti pregledač: nastavnik ima prednost, studentske putanje daju 403, javne rade, ništa se ne beleži
        mvc.perform(sa(get("/public/fajlovi/{kod}/{f}", kod, fajl), nastavnik, a)).andExpect(status().isOk());
        mvc.perform(sa(get("/public/nalog/prezentacije/{id}", prez), nastavnik, a)).andExpect(status().isForbidden());
        mvc.perform(sa(get("/public/nalog/ja"), nastavnik, a)).andExpect(status().isForbidden());
        mvc.perform(sa(get("/public/nalog/stanje"), nastavnik, a)).andExpect(status().isOk());
        assertEquals(0, sviRedovi(ana));
        assertEquals(0, jdbc.queryForObject("select count(*) from dogadjaji_ucenja where objekat_id in (?, ?) "
                + "and vrsta in ('FAJL_KOD', 'PREZENTACIJA')", Integer.class, fajl, prez));
        // kontrola: isti zahtev samo sa studentskim kolačićem se beleži
        mvc.perform(sa(get("/public/fajlovi/{kod}/{f}", kod, fajl), a)).andExpect(status().isOk());
        jedanRed(ana, "FAJL_KOD", fajl, d.predmetId);
    }

    // ---------------------------------------------------------------- pad upisa (Review Focus 4)

    @Test
    void padUpisaNeMenjaOdgovor() throws Exception {
        odrzi();
        MvcResult normalno = mvc.perform(sa(get("/public/nalog/prezentacije/{id}", prez), kolacic(ana))).andReturn();
        assertEquals(200, normalno.getResponse().getStatus());
        assertEquals(1, broj(ana, "PREZENTACIJA"));
        assertEquals(1, broj(ana, "NALOG"));

        doThrow(new DataAccessResourceFailureException("tabela zaključana")).when(upis).upisi(any());
        // nov uređaj: i NALOG pokušava upis (prag ga ne preskače) i pada
        MvcResult palo = mvc.perform(sa(get("/public/nalog/prezentacije/{id}", prez), kolacic(ana))).andReturn();
        assertEquals(normalno.getResponse().getStatus(), palo.getResponse().getStatus());
        assertEquals(normalno.getResponse().getContentAsString(StandardCharsets.UTF_8),
                palo.getResponse().getContentAsString(StandardCharsets.UTF_8), "isto telo i kad upis padne");
        verify(upis, times(4)).upisi(any());   // 2 uspešna + 2 pala (PREZENTACIJA i NALOG)
        assertEquals(1, broj(ana, "PREZENTACIJA"));
        assertEquals(1, broj(ana, "NALOG"));
    }
}
