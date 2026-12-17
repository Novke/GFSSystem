package tri.novica.gfssystem.service.fajlovi;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tri.novica.gfssystem.dto.uzivo.PokreniCmd;
import tri.novica.gfssystem.entity.prijava.NacinPrijave;
import tri.novica.gfssystem.repository.uzivo.IzvodjenjeRepository;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.security.PrijavaTestUtil;
import tri.novica.gfssystem.service.cas.CasPodaci;
import tri.novica.gfssystem.service.mejl.LazniMejlServis;
import tri.novica.gfssystem.service.mejl.MejlPoruka;
import tri.novica.gfssystem.service.prijava.NastavnikSesijaServis;
import tri.novica.gfssystem.service.prijava.StudentskaPrijava;
import tri.novica.gfssystem.service.uzivo.IzvodjenjeService;
import tri.novica.gfssystem.service.uzivo.MedijService;
import tri.novica.gfssystem.service.uzivo.PrezentacijaService;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Nalog studenta i "Pošalji mi na mejl" za fajlove uz prezentaciju (spec fajlova, odeljci 5 i 9), kroz ceo bezbednosni
 * lanac nad pravom bazom: spisak po predmetu, {@code pregled} sa fajlovima, preuzimanje sa zaglavljima, mejl i njegovi limiti.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({PomerljivSatConfig.class, LazniMejlServis.class})
class NalogFajloviIT {

    @Autowired MockMvc mvc;
    @Autowired StudentskaPrijava studentskaPrijava;
    @Autowired IzvodjenjeService izvodjenjeService;
    @Autowired IzvodjenjeRepository izvodjenjeRepository;
    @Autowired KodoviFajlova kodovi;
    @Autowired PrezentacijaService prezentacijaService;
    @Autowired MedijService medijService;
    @Autowired LazniMejlServis mejl;
    @Autowired JdbcTemplate jdbc;
    @Autowired NastavnikSesijaServis nastavnici;

    CasPodaci d;
    FajloviPodaci p;
    Long g0, g1, g2;
    Long ana, bora, ponavlja, bezMejla;
    Long l1, prez, prez2, slajd1, slajd2, fBez, f1, f2, fDrugo, fHtml, fHtmlDrugo;

    @BeforeEach
    void setUp() {
        mejl.ocisti();
        jdbc.update("delete from pokusaji where vrsta = 'MEJL_FAJLA'");
        d = new CasPodaci(jdbc);
        p = new FajloviPodaci(jdbc, medijService, prezentacijaService, d.predmetId);
        g0 = d.grupa(2025);
        g1 = d.grupa(2026);
        g2 = d.grupa(2026);
        ana = d.student(g1, "Ana");
        bora = d.student(g2, "Bora");
        ponavlja = d.student(g0, "Ponavlja");
        bezMejla = d.student(g1, "Bez");
        l1 = d.predavanje(g1, LocalDate.now());
        d.aktivnost(l1, ponavlja, "PRISUSTVO");
        postaviMejl(ana, "ana.anic@example.test");
        postaviMejl(bora, "bora@example.test");
        postaviMejl(ponavlja, "ponavlja@example.test");

        prez = p.prezentacija("Vežbe A");
        slajd1 = p.slajd(prez, "Prikazan");
        slajd2 = p.slajd(prez, "Preskočen");
        fBez = p.fajl(prez, null, "Vežba č.docx");
        f1 = p.fajl(prez, slajd1, "uz-slajd-1.xlsx");
        f2 = p.fajl(prez, slajd2, "uz-slajd-2.docx");
        fHtml = p.fajl(prez, slajd2, "Kako se radi – Vežbe A.html", FajloviPodaci.HTML);
        prez2 = p.prezentacija("Vežbe B");
        fDrugo = p.fajl(prez2, null, "drugo.docx");
        fHtmlDrugo = p.fajl(prez2, null, "skripta.htm", FajloviPodaci.HTML);
    }

    @AfterEach
    void tearDown() {
        jdbc.update("delete from pokusaji where vrsta = 'MEJL_FAJLA'");
        d.obrisi();
        p.ocisti();
    }

    void postaviMejl(Long studentId, String adresa) {
        jdbc.update("update studenti set email = ? where id = ?", adresa, studentId);
    }

    Long pokreni(Long prezId, Long predavanjeId) {
        return izvodjenjeService.pokreni(prezId, new PokreniCmd(false, null, predavanjeId)).id();
    }

    Cookie kolacic(Long studentId) {
        MockHttpServletResponse res = new MockHttpServletResponse();
        studentskaPrijava.prijavi(studentId, NacinPrijave.KOD, new MockHttpServletRequest(), res);
        String h = res.getHeader("Set-Cookie");
        assertNotNull(h);
        return new Cookie(Kolacici.STUDENT, h.substring(h.indexOf('=') + 1, h.indexOf(';')));
    }

    /** Završeno izvođenje prezentacije sa grupom predavanja l1 (nalog tada otvara prezentaciju). */
    void odrzi(Long prezId) {
        p.zavrsiIzvodjenje(pokreni(prezId, l1));
    }

    org.springframework.test.web.servlet.ResultActions mejlPost(Cookie c, Long fajlId) throws Exception {
        return mvc.perform(post("/public/nalog/fajlovi/{id}/mejl", fajlId).header("Sec-Fetch-Site", "same-origin").cookie(c));
    }

    // ---------------------------------------------------------------- spisak i pregled

    @Test
    void spisakPoPredmetuNosiSveFajloveOdrzanePrezentacijeIUkljucujeNeprikazanSlajd() throws Exception {
        odrzi(prez);
        mvc.perform(get("/public/nalog/predmeti/{id}/fajlovi", d.predmetId).cookie(kolacic(ana)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].prezentacijaId").value(prez))
                .andExpect(jsonPath("$[0].naziv").value("Vežbe A"))
                .andExpect(jsonPath("$[0].odrzana").exists())
                .andExpect(jsonPath("$[0].fajlovi.length()").value(4))   // i f2 (slajd nikad prikazan) i fBez
                .andExpect(jsonPath("$[0].fajlovi[0].id").value(fBez))
                .andExpect(jsonPath("$[0].fajlovi[0].vrsta").value("DOCX"))
                .andExpect(jsonPath("$[0].fajlovi[0].velicina").value(FajloviPodaci.PK.length))
                .andExpect(jsonPath("$[0].fajlovi[2].id").value(f2))
                .andExpect(jsonPath("$[0].fajlovi[3].id").value(fHtml))
                .andExpect(jsonPath("$[0].fajlovi[3].vrsta").value("HTML"));
    }

    @Test
    void izvodjenjeUTokuNeOtvaraSpisak() throws Exception {
        pokreni(prez, l1);
        mvc.perform(get("/public/nalog/predmeti/{id}/fajlovi", d.predmetId).cookie(kolacic(ana)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void dodatnaGrupaVidiSpisakATudjaGrupaDobija404() throws Exception {
        odrzi(prez);
        mvc.perform(get("/public/nalog/predmeti/{id}/fajlovi", d.predmetId).cookie(kolacic(ponavlja)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].fajlovi.length()").value(4));
        mvc.perform(get("/public/nalog/predmeti/{id}/fajlovi", d.predmetId).cookie(kolacic(bora)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("Nije pronađeno."));
    }

    @Test
    void bezSesije401() throws Exception {
        mvc.perform(get("/public/nalog/predmeti/{id}/fajlovi", d.predmetId)).andExpect(status().isUnauthorized());
        mvc.perform(get("/public/nalog/fajlovi/{id}", fBez)).andExpect(status().isUnauthorized());
        mvc.perform(post("/public/nalog/fajlovi/{id}/mejl", fBez).header("Sec-Fetch-Site", "same-origin"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void pregledNosiFajloveKadPraviloVazi() throws Exception {
        // slajd prikazan grupi: pregled prezentacije je dostupan; fajlovi se vide samo kad pravilo naloga važi
        Long iz = pokreni(prez, l1);
        jdbc.update("insert into prikazani_slajdovi (izvodjenje_id, slajd_id, grupa_id, prvi_put) values (?, ?, ?, ?)",
                iz, slajd1, g1, LocalDateTime.now());
        p.zavrsiIzvodjenje(iz);
        mvc.perform(get("/public/nalog/prezentacije/{id}", prez).cookie(kolacic(ana)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slajdovi.length()").value(1))     // pravilo slajdova nepromenjeno
                .andExpect(jsonPath("$.fajlovi.length()").value(4))
                .andExpect(jsonPath("$.fajlovi[0].naziv").value("Vežba č.docx"));
    }

    // ---------------------------------------------------------------- preuzimanje

    @Test
    void preuzimanjeSaZaglavljimaIFajlBezSlajdaIPrikazanogSlajda() throws Exception {
        odrzi(prez);
        MvcResult r = mvc.perform(get("/public/nalog/fajlovi/{id}", fBez).cookie(kolacic(ana)))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", "sandbox"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().longValue("Content-Length", FajloviPodaci.PK.length))
                .andReturn();
        String cd = r.getResponse().getHeader("Content-Disposition");
        assertTrue(cd.startsWith("attachment;"), cd);
        assertTrue(cd.contains("filename*=UTF-8''Ve%C5%BEba%20%C4%8D.docx"), cd);
        assertArrayEquals(FajloviPodaci.PK, r.getResponse().getContentAsByteArray());
        mvc.perform(get("/public/nalog/fajlovi/{id}", f2).cookie(kolacic(ana))).andExpect(status().isOk());
    }

    @Test
    void preuzimanje404KadNijedanoPravilo() throws Exception {
        mvc.perform(get("/public/nalog/fajlovi/{id}", fBez).cookie(kolacic(ana)))      // izvođenje još nije održano
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("Nije pronađeno."));
        odrzi(prez);
        mvc.perform(get("/public/nalog/fajlovi/{id}", fBez).cookie(kolacic(bora))).andExpect(status().isNotFound());
        mvc.perform(get("/public/nalog/fajlovi/{id}", fDrugo).cookie(kolacic(ana))).andExpect(status().isNotFound());
        mvc.perform(get("/public/nalog/fajlovi/{id}", 999_999_999L).cookie(kolacic(ana))).andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- prikaz HTML materijala (spec HTML materijala 4)

    static final String CSP_PRIKAZA = "sandbox allow-scripts; default-src 'none'; script-src 'unsafe-inline'; "
            + "style-src 'unsafe-inline'; img-src data:; font-src data:; media-src data:; base-uri 'none'; form-action 'none'; "
            + "frame-ancestors 'self'";

    @Test
    void prikazHtmlaUNalogu200SaZaglavljimaIzSpeca() throws Exception {
        odrzi(prez);
        MvcResult r = mvc.perform(get("/public/nalog/fajlovi/{id}/prikaz", fHtml).cookie(kolacic(ana)))
                .andExpect(status().isOk())
                .andExpect(content().contentType("text/html;charset=UTF-8"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", CSP_PRIKAZA))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(header().longValue("Content-Length", FajloviPodaci.HTML.length))
                .andReturn();
        String cd = r.getResponse().getHeader("Content-Disposition");
        assertEquals("inline; filename=\"Kako se radi _ Vezbe A.html\"; "
                + "filename*=UTF-8''Kako%20se%20radi%20%E2%80%93%20Ve%C5%BEbe%20A.html", cd);
        assertEquals(1, r.getResponse().getHeaders("Content-Security-Policy").size());
        assertArrayEquals(FajloviPodaci.HTML, r.getResponse().getContentAsByteArray());
        // dodatna grupa (stariji student na času mlađe grupe) vidi isto što i preuzima
        mvc.perform(get("/public/nalog/fajlovi/{id}/prikaz", fHtml).cookie(kolacic(ponavlja))).andExpect(status().isOk());
    }

    @Test
    void preuzimanjeHtmlaIDaljeAttachment() throws Exception {
        odrzi(prez);
        MvcResult r = mvc.perform(get("/public/nalog/fajlovi/{id}", fHtml).cookie(kolacic(ana)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", "sandbox"))
                .andReturn();
        assertTrue(r.getResponse().getHeader("Content-Disposition").startsWith("attachment;"));
    }

    @Test
    void prikaz404TudjeNeHtmlNepostojeceIIzvodjenjeUToku() throws Exception {
        Long iz = pokreni(prez, l1);   // izvođenje u toku: nalog još ne otvara prezentaciju
        mvc.perform(get("/public/nalog/fajlovi/{id}/prikaz", fHtml).cookie(kolacic(ana)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("Nije pronađeno."));
        p.zavrsiIzvodjenje(iz);
        mvc.perform(get("/public/nalog/fajlovi/{id}/prikaz", fHtml).cookie(kolacic(ana))).andExpect(status().isOk());
        // tuđa grupa, prezentacija koju grupa nije imala, fajl koji nije HTML, nepostojeći: isti 404
        mvc.perform(get("/public/nalog/fajlovi/{id}/prikaz", fHtml).cookie(kolacic(bora)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("Nije pronađeno."))
                .andExpect(header().doesNotExist("Content-Security-Policy"));
        mvc.perform(get("/public/nalog/fajlovi/{id}/prikaz", fHtmlDrugo).cookie(kolacic(ana)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("Nije pronađeno."));
        mvc.perform(get("/public/nalog/fajlovi/{id}/prikaz", fBez).cookie(kolacic(ana)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("Nije pronađeno."));
        mvc.perform(get("/public/nalog/fajlovi/{id}/prikaz", 999_999_999L).cookie(kolacic(ana)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("Nije pronađeno."));
    }

    @Test
    void prikazBezSesijeJe401() throws Exception {
        odrzi(prez);
        mvc.perform(get("/public/nalog/fajlovi/{id}/prikaz", fHtml))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Content-Security-Policy"));
    }

    @Test
    void nastavnikGledaHtmlPreCasaSaIstimZaglavljima() throws Exception {
        // pre ijednog izvođenja: nastavnik gleda pre nego što studenti vide
        String nastavnik = PrijavaTestUtil.nastavnickiKolacic(nastavnici);
        MvcResult r = mvc.perform(get("/fajlovi-prezentacije/{id}/prikaz", fHtml).with(PrijavaTestUtil.kaoNastavnik(nastavnik)))
                .andExpect(status().isOk())
                .andExpect(content().contentType("text/html;charset=UTF-8"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", CSP_PRIKAZA))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andReturn();
        assertTrue(r.getResponse().getHeader("Content-Disposition").startsWith("inline; filename=\"Kako se radi _ Vezbe A.html\""));
        assertArrayEquals(FajloviPodaci.HTML, r.getResponse().getContentAsByteArray());
        mvc.perform(get("/fajlovi-prezentacije/{id}/prikaz", fBez).with(PrijavaTestUtil.kaoNastavnik(nastavnik)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("Nije pronađeno."));
        mvc.perform(get("/fajlovi-prezentacije/{id}/prikaz", 999_999_999L).with(PrijavaTestUtil.kaoNastavnik(nastavnik)))
                .andExpect(status().isNotFound());
    }

    @Test
    void nastavnickiPrikazBezSesijeJe401AStudentuJe403() throws Exception {
        odrzi(prez);
        mvc.perform(get("/fajlovi-prezentacije/{id}/prikaz", fHtml))
                .andExpect(status().isUnauthorized()).andExpect(header().doesNotExist("Content-Security-Policy"));
        mvc.perform(get("/fajlovi-prezentacije/{id}/prikaz", fHtml).cookie(kolacic(ana)))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist("Content-Security-Policy"));
    }

    // ---------------------------------------------------------------- mejl

    @Test
    void mejlPoNalogu202SaMaskomIJednimPrilogem() throws Exception {
        odrzi(prez);
        mejlPost(kolacic(ana), fBez).andExpect(status().isAccepted()).andExpect(jsonPath("$.poslatoNa").value("a***@example.test"));
        List<MejlPoruka> poslate = mejl.cekaj(1);
        assertEquals(1, poslate.size());
        MejlPoruka m = poslate.get(0);
        assertEquals("ana.anic@example.test", m.za());
        assertEquals("Fajl sa časa", m.naslov());
        assertEquals(1, m.prilozi().size());
        assertEquals("Vežba č.docx", m.prilozi().get(0).naziv());
        assertArrayEquals(FajloviPodaci.PK, m.prilozi().get(0).sadrzaj());
        assertTrue(m.telo().contains("Vežba č.docx") && m.telo().contains("Vežbe A"));
        Thread.sleep(200);
        assertEquals(1, mejl.poslate().size());
    }

    @Test
    void pozdravUMejluFajlaJeVokativKadJeUpisanInaceIme() throws Exception {
        odrzi(prez);
        Long bez = d.student(g1, "Ivan");
        Long sa = d.student(g1, "Ivan");
        postaviMejl(bez, "ivan.bez@example.test");
        postaviMejl(sa, "ivan.sa@example.test");
        jdbc.update("update studenti set vokativ = 'Ivane' where id = ?", sa);

        mejlPost(kolacic(bez), fBez).andExpect(status().isAccepted());
        MejlPoruka m = mejl.cekaj(1).get(0);
        assertTrue(m.telo().startsWith("Zdravo, Ivan!"), m.telo());
        mejl.ocisti();
        mejlPost(kolacic(sa), fBez).andExpect(status().isAccepted());
        m = mejl.cekaj(1).get(0);
        assertTrue(m.telo().startsWith("Zdravo, Ivane!"), m.telo());
        assertTrue(m.html().contains("Zdravo, Ivane!"));
    }

    @Test
    void mejlUzivoNaVazecemKoduDozvoljenIakoIzvodjenjeNijeZavrseno() throws Exception {
        Long iz = pokreni(prez, l1);
        kodovi.obezbedi(izvodjenjeRepository.findSaVezama(iz).orElseThrow()).orElseThrow();
        mejlPost(kolacic(ana), fBez).andExpect(status().isAccepted());   // fajl bez slajda je na kodu od početka
        mejl.cekaj(1);
        mejlPost(kolacic(ana), f1).andExpect(status().isNotFound());       // slajd još nije prikazan, nalog ne važi
    }

    @Test
    void mejl404KadNijedanoPravilo() throws Exception {
        mejlPost(kolacic(ana), fBez).andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("Nije pronađeno."));
        odrzi(prez);
        mejlPost(kolacic(bora), fBez).andExpect(status().isNotFound());
        mejlPost(kolacic(ana), 999_999_999L).andExpect(status().isNotFound());
        assertEquals(0, mejl.poslate().size());
    }

    @Test
    void mejl409BezMejlaNeTrosiLimit() throws Exception {
        odrzi(prez);
        mejlPost(kolacic(bezMejla), fBez).andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("U GFS-u nemaš upisan mejl. Javi se nastavniku."));
        assertEquals(0, jdbc.queryForObject("select count(*) from pokusaji where vrsta = 'MEJL_FAJLA'", Integer.class));
    }

    @Test
    void mejl503KadSlanjeNijePodeseno() throws Exception {
        odrzi(prez);
        mejl.dostupan(false);
        mejlPost(kolacic(ana), fBez).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.reason").value("Slanje mejla trenutno ne radi."));
        assertEquals(0, jdbc.queryForObject("select count(*) from pokusaji where vrsta = 'MEJL_FAJLA'", Integer.class));
    }

    @Test
    void jedanaestiNaSatJe429() throws Exception {
        odrzi(prez);
        Cookie c = kolacic(ana);
        for (int i = 0; i < 10; i++) mejlPost(c, fBez).andExpect(status().isAccepted());
        mejlPost(c, fBez).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.reason").value("Već si poslao dosta fajlova. Pokušaj ponovo za sat."));
        mejlPost(kolacic(ponavlja), fBez).andExpect(status().isAccepted());   // limit je po studentu
        mejl.cekaj(11);
    }

    @Test
    void dvadeseti_dnevniLimitPoStudentu() throws Exception {
        odrzi(prez);
        ubaciPokusaje("s" + ana, 20, Duration.ofHours(5));   // 20 pre više od sat vremena: dnevni limit, ne satni
        mejlPost(kolacic(ana), fBez).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.reason").value("Već si poslao dosta fajlova. Pokušaj ponovo za sat."));
    }

    @Test
    void stoPedesetPrviDnevnoUkupnoJe429() throws Exception {
        odrzi(prez);
        ubaciPokusaje("*", 150, Duration.ofHours(2));
        mejlPost(kolacic(ana), fBez).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.reason").value("Danas je poslato previše fajlova mejlom. Preuzmi fajl na računaru."));
        assertEquals(0, mejl.poslate().size());
    }

    void ubaciPokusaje(String kljuc, int n, Duration pre) {
        List<Object[]> redovi = new ArrayList<>();
        LocalDateTime vreme = LocalDateTime.now().minus(pre);
        for (int i = 0; i < n; i++) redovi.add(new Object[]{"MEJL_FAJLA", kljuc, vreme});
        jdbc.batchUpdate("insert into pokusaji (vrsta, kljuc, vreme) values (?, ?, ?)", redovi);
    }

    // ---------------------------------------------------------------- priprema za ispit (pravilo b, spec materijala 5 i 6)

    @Test
    void pripremaZaIspitJeUSpiskuPreIzvodjenjaSaPoljimaIRedom() throws Exception {
        prezentacijaService.postaviVezbu(prez2, 3);
        prezentacijaService.postaviIspit(prez2, "1. kolokvijum", LocalDate.of(2026, 12, 9));
        mvc.perform(get("/public/nalog/predmeti/{id}/fajlovi", d.predmetId).cookie(kolacic(ana)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].prezentacijaId").value(prez2))
                .andExpect(jsonPath("$[0].odrzana").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$[0].vezba").value(3))
                .andExpect(jsonPath("$[0].ispit").value("1. kolokvijum"))
                .andExpect(jsonPath("$[0].ispitDatum").value("2026-12-09"))
                .andExpect(jsonPath("$[0].fajlovi.length()").value(2));
        // održana prezentacija ide pre neodržane pripreme; obična nema oznaku
        odrzi(prez);
        mvc.perform(get("/public/nalog/predmeti/{id}/fajlovi", d.predmetId).cookie(kolacic(ana)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].prezentacijaId").value(prez))
                .andExpect(jsonPath("$[0].odrzana").isNotEmpty())
                .andExpect(jsonPath("$[0].ispit").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$[1].prezentacijaId").value(prez2));
        // dodatna grupa po predmetu vidi pripremu; student koji predmet ne sluša i dalje 404
        mvc.perform(get("/public/nalog/predmeti/{id}/fajlovi", d.predmetId).cookie(kolacic(ponavlja)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get("/public/nalog/predmeti/{id}/fajlovi", d.predmetId).cookie(kolacic(bora)))
                .andExpect(status().isNotFound());
    }

    @Test
    void pripremaZaIspitPreuzimanjePrikazIMejlPaSkidanjeOznake() throws Exception {
        prezentacijaService.postaviIspit(prez2, "1. kolokvijum", null);
        Cookie a = kolacic(ana);
        mvc.perform(get("/public/nalog/fajlovi/{id}", fDrugo).cookie(a)).andExpect(status().isOk());
        mvc.perform(get("/public/nalog/fajlovi/{id}/prikaz", fHtmlDrugo).cookie(a))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", CSP_PRIKAZA));
        mejlPost(a, fDrugo).andExpect(status().isAccepted());
        assertEquals("drugo.docx", mejl.cekaj(1).get(0).prilozi().get(0).naziv());
        // student koji predmet ne sluša: ništa
        Cookie b = kolacic(bora);
        mvc.perform(get("/public/nalog/fajlovi/{id}", fDrugo).cookie(b)).andExpect(status().isNotFound());
        mvc.perform(get("/public/nalog/fajlovi/{id}/prikaz", fHtmlDrugo).cookie(b)).andExpect(status().isNotFound());
        mejlPost(b, fDrugo).andExpect(status().isNotFound());

        // skidanje oznake odmah vraća pravilo a
        prezentacijaService.postaviIspit(prez2, null, null);
        mvc.perform(get("/public/nalog/fajlovi/{id}", fDrugo).cookie(a)).andExpect(status().isNotFound());
        mvc.perform(get("/public/nalog/fajlovi/{id}/prikaz", fHtmlDrugo).cookie(a)).andExpect(status().isNotFound());
        mejlPost(a, fDrugo).andExpect(status().isNotFound());
        mvc.perform(get("/public/nalog/predmeti/{id}/fajlovi", d.predmetId).cookie(a))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        Thread.sleep(200);
        assertEquals(1, mejl.poslate().size());
    }

    @Test
    void pripremaZaIspitNeOtvaraSlajdove() throws Exception {
        prezentacijaService.postaviIspit(prez, "1. kolokvijum", LocalDate.of(2026, 12, 9));
        Cookie a = kolacic(ana);
        mvc.perform(get("/public/nalog/predmeti/{id}/prezentacije", d.predmetId).cookie(a))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/public/nalog/prezentacije/{id}", prez).cookie(a))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("Nije pronađeno."));

        // posle izvođenja sa grupom: slajd prikazan grupi se vidi, a red nosi vežbu i oznaku (front je stavlja pod Ispite)
        prezentacijaService.postaviVezbu(prez, 7);
        Long iz = pokreni(prez, l1);
        jdbc.update("insert into prikazani_slajdovi (izvodjenje_id, slajd_id, grupa_id, prvi_put) values (?, ?, ?, ?)",
                iz, slajd1, g1, LocalDateTime.now());
        p.zavrsiIzvodjenje(iz);
        mvc.perform(get("/public/nalog/predmeti/{id}/prezentacije", d.predmetId).cookie(a))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(prez))
                .andExpect(jsonPath("$[0].slajdova").value(1))
                .andExpect(jsonPath("$[0].vezba").value(7))
                .andExpect(jsonPath("$[0].ispit").value("1. kolokvijum"))
                .andExpect(jsonPath("$[0].ispitDatum").value("2026-12-09"));
        mvc.perform(get("/public/nalog/prezentacije/{id}", prez).cookie(a))
                .andExpect(status().isOk()).andExpect(jsonPath("$.slajdovi.length()").value(1));
    }
}
