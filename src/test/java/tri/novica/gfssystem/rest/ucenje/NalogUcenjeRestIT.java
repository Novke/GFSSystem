package tri.novica.gfssystem.rest.ucenje;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.dto.uzivo.PokreniCmd;
import tri.novica.gfssystem.entity.prijava.NacinPrijave;
import tri.novica.gfssystem.entity.push.VrstaStudentskogObavestenja;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.security.PrijavaTestUtil;
import tri.novica.gfssystem.service.cas.CasPodaci;
import tri.novica.gfssystem.service.fajlovi.FajloviPodaci;
import tri.novica.gfssystem.service.prijava.NastavnikSesijaServis;
import tri.novica.gfssystem.service.prijava.StudentskaPrijava;
import tri.novica.gfssystem.service.uzivo.IzvodjenjeService;
import tri.novica.gfssystem.service.uzivo.MedijService;
import tri.novica.gfssystem.service.uzivo.PrezentacijaService;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Putanje koje javlja front (spec podataka o učenju 4.1 i 4.2): {@code POST /public/nalog/dogadjaj} prima samo tri vrste koje
 * server ne vidi sam, {@code POST /public/nalog/poseta} prima sažetak posete. Ceo bezbednosni lanac nad pravom bazom: samo
 * student (nastavnik 403, sesija računara 403, bez prijave 401), neispravno telo 400 {@code Neispravan zahtev.}, sve ostalo
 * 204 i bez upisa kad nema otvaranja. Bez {@code @Transactional}: test čisti za sobom.
 */
@SpringBootTest
@AutoConfigureMockMvc
class NalogUcenjeRestIT {

    static final String UA_TELEFON = "Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/131.0.0.0 Mobile Safari/537.36";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;
    @Autowired StudentskaPrijava studentskaPrijava;
    @Autowired NastavnikSesijaServis nastavnici;
    @Autowired IzvodjenjeService izvodjenjeService;
    @Autowired PrezentacijaService prezentacijaService;
    @Autowired MedijService medijService;

    CasPodaci d;
    FajloviPodaci f;
    Long g1, ana, l1, prez, slajd, tudji;
    String ip, ipNastavnika;

    @BeforeEach
    void setUp() {
        ip = "10." + ThreadLocalRandom.current().nextInt(1, 250) + "." + ThreadLocalRandom.current().nextInt(1, 250) + "."
                + ThreadLocalRandom.current().nextInt(1, 250);
        d = new CasPodaci(jdbc);
        f = new FajloviPodaci(jdbc, medijService, prezentacijaService, d.predmetId);
        g1 = d.grupa(2026);
        ana = d.student(g1, "Ana");
        l1 = d.predavanje(g1, LocalDate.now());
        prez = f.prezentacija("Poseta " + d.oznaka);
        slajd = f.slajd(prez, "Uvod");
        tudji = f.slajd(f.prezentacija("Druga " + d.oznaka), "Tuđi");
    }

    @AfterEach
    void tearDown() {
        jdbc.update("delete from pokusaji where kljuc in (select concat('u:', id) from studentski_uredjaji where student_id = ?)", ana);
        jdbc.update("delete from pokusaji where kljuc = ?", ip);
        if (ipNastavnika != null) {
            jdbc.update("delete from nastavnicke_sesije where ip = ?", ipNastavnika);
            jdbc.update("delete from pokusaji where kljuc = ?", ipNastavnika);
        }
        d.obrisi();   // studenti -> dogadjaji_ucenja i posete_ucenja kaskadom
        f.ocisti();
    }

    // ---------------------------------------------------------------- pomoć

    Cookie kolacic(NacinPrijave nacin) {
        MockHttpServletResponse res = new MockHttpServletResponse();
        studentskaPrijava.prijavi(ana, nacin, new MockHttpServletRequest(), res);
        String h = res.getHeader("Set-Cookie");
        assertNotNull(h);
        return new Cookie(Kolacici.STUDENT, h.substring(h.indexOf('=') + 1, h.indexOf(';')));
    }

    Cookie kolacic() {
        return kolacic(NacinPrijave.KOD);
    }

    MockHttpServletRequestBuilder sa(MockHttpServletRequestBuilder b, Cookie... kolacici) {
        b.header("User-Agent", UA_TELEFON).header("Sec-Fetch-Site", "same-origin").with(r -> {
            r.setRemoteAddr(ip);
            return r;
        });
        if (kolacici.length > 0) b.cookie(kolacici);
        return b;
    }

    MockHttpServletRequestBuilder telo(String putanja, String sadrzaj, Cookie... kolacici) {
        return sa(post(putanja), kolacici).contentType(MediaType.APPLICATION_JSON).content(sadrzaj);
    }

    List<Map<String, Object>> dogadjaji(String vrsta) {
        return jdbc.queryForList("select vrsta, predmet_id, objekat_id, detalj, uredjaj from dogadjaji_ucenja "
                + "where student_id = ? and vrsta = ? order by id", ana, vrsta);
    }

    List<Map<String, Object>> posete() {
        return jdbc.queryForList("select * from posete_ucenja where student_id = ? order by id", ana);
    }

    String poseta(String id, Long objekat, String liste) {
        return "{\"poseta\":\"" + id + "\",\"vrsta\":\"PREZENTACIJA\",\"objekatId\":" + objekat
                + ",\"aktivnoSekundi\":12,\"ukupnoSekundi\":20,\"slajdovaUkupno\":1," + liste
                + "\"najdaljiSlajd\":1,\"rezim\":\"APLIKACIJA\"}";
    }

    void odrzi() {
        Long iz = izvodjenjeService.pokreni(prez, new PokreniCmd(false, null, l1)).id();
        jdbc.update("insert into prikazani_slajdovi (izvodjenje_id, slajd_id, grupa_id, prvi_put) values (?, ?, ?, ?)",
                iz, slajd, g1, LocalDateTime.now());
        f.zavrsiIzvodjenje(iz);
    }

    void neispravno(String putanja, String sadrzaj, Cookie a) throws Exception {
        String odgovor = mvc.perform(telo(putanja, sadrzaj, a)).andExpect(status().isBadRequest()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        JsonNode n = json.readTree(odgovor);
        assertEquals("Neispravan zahtev.", n.get("reason").asString(), sadrzaj + " -> " + odgovor);
    }

    /** {@code broj} redova {@code dogadjaji_ucenja} Ane date vrste, pre {@code pre} od sada (kao da ih je upisao server). */
    void dogadjajiPre(String vrsta, int broj, Duration pre) {
        LocalDateTime t = LocalDateTime.now().minus(pre).truncatedTo(ChronoUnit.MILLIS);
        List<Object[]> redovi = new ArrayList<>();
        for (int i = 0; i < broj; i++) redovi.add(new Object[]{ana, t, vrsta});
        jdbc.batchUpdate("insert into dogadjaji_ucenja (student_id, vreme, vrsta, uredjaj) values (?, ?, ?, 'TELEFON')", redovi);
    }

    /** Redovi sa fronta (tri vrste {@code POST dogadjaj}) studenta Ane u poslednjih sat vremena. */
    int saFrontaZaSat() {
        return jdbc.queryForObject("select count(*) from dogadjaji_ucenja where student_id = ? and vreme > ? "
                + "and vrsta in ('APLIKACIJA_INSTALIRANA', 'APLIKACIJA', 'OBAVESTENJE_DODIR')", Integer.class, ana,
                LocalDateTime.now().minusHours(1));
    }

    /** Otvaranje prezentacije kakvo upisuje server, bez {@code GET} na nalog (taj bi upisao i {@code NALOG}). */
    void otvorenaPrezentacija() {
        jdbc.update("insert into dogadjaji_ucenja (student_id, vreme, vrsta, predmet_id, objekat_id, uredjaj) "
                + "values (?, ?, 'PREZENTACIJA', ?, ?, 'TELEFON')", ana, LocalDateTime.now().minusMinutes(1)
                .truncatedTo(ChronoUnit.MILLIS), d.predmetId, prez);
    }

    // ---------------------------------------------------------------- dogadjaj

    @Test
    void dogadjajPrimaSamoTriVrste() throws Exception {
        Cookie a = kolacic();
        mvc.perform(telo("/public/nalog/dogadjaj", "{\"vrsta\":\"APLIKACIJA_INSTALIRANA\"}", a)).andExpect(status().isNoContent());
        mvc.perform(telo("/public/nalog/dogadjaj", "{\"vrsta\":\"APLIKACIJA\",\"detalj\":\"pocetna\"}", a))
                .andExpect(status().isNoContent());
        mvc.perform(telo("/public/nalog/dogadjaj", "{\"vrsta\":\"OBAVESTENJE_DODIR\",\"detalj\":\"otkazan-123\"}", a))
                .andExpect(status().isNoContent());

        assertEquals(1, dogadjaji("APLIKACIJA_INSTALIRANA").size());
        Map<String, Object> app = dogadjaji("APLIKACIJA").getFirst();
        assertNull(app.get("detalj"), "detalj se čuva samo za dodir obaveštenja");
        assertNull(app.get("objekat_id"));
        assertNull(app.get("predmet_id"));
        assertEquals("TELEFON", app.get("uredjaj"));
        assertEquals("otkazan", dogadjaji("OBAVESTENJE_DODIR").getFirst().get("detalj"));

        for (String vrsta : List.of("PREZENTACIJA", "NALOG", "PUSH_UKLJUCEN", "REZULTAT_TESTA", "NEPOSTOJECA")) {
            neispravno("/public/nalog/dogadjaj", "{\"vrsta\":\"" + vrsta + "\"}", a);
        }
        neispravno("/public/nalog/dogadjaj", "{}", a);
        neispravno("/public/nalog/dogadjaj", "{\"vrsta\":null}", a);
        neispravno("/public/nalog/dogadjaj", "{\"vrsta\":", a);
        assertTrue(dogadjaji("PREZENTACIJA").isEmpty(), "vrstu koju beleži server front ne može da upiše");
        assertTrue(dogadjaji("PUSH_UKLJUCEN").isEmpty());
    }

    @Test
    void obavestenjeDodirCistiDetalj() throws Exception {
        Cookie a = kolacic();
        for (String detalj : List.of("cas-17-2026-12-10", "Otkazan", "neki tekst", "ana@example.test", "123",
                "x".repeat(41))) {
            mvc.perform(telo("/public/nalog/dogadjaj",
                    json.writeValueAsString(Map.of("vrsta", "OBAVESTENJE_DODIR", "detalj", detalj)), a))
                    .andExpect(status().isNoContent());
        }
        mvc.perform(telo("/public/nalog/dogadjaj", "{\"vrsta\":\"OBAVESTENJE_DODIR\"}", a)).andExpect(status().isNoContent());
        List<Object> detalji = dogadjaji("OBAVESTENJE_DODIR").stream().map(r -> r.get("detalj")).toList();
        assertEquals(java.util.Arrays.asList("cas", null, null, null, null, null, null), detalji,
                "samo kratka oznaka bez cifara; slobodan tekst, mejl i predugačko nikad");
    }

    /**
     * {@code detalj} dodira je vrsta reda zvona iz push poruke ({@code PushPoruka.vrsta} = ime enuma), koju service worker
     * šalje malim slovima ({@code data.vrsta.toLowerCase()}): čišćenje propušta samo {@code [a-z0-9_-]}, pa svaka vrsta
     * malim slovima ostaje tačno takva, a ime velikim slovima bi otpalo ({@code null}).
     */
    @Test
    void obavestenjeDodirNosiVrstuZvonaMalimSlovima() throws Exception {
        Cookie a = kolacic();
        List<String> ocekivano = new ArrayList<>();
        for (VrstaStudentskogObavestenja v : VrstaStudentskogObavestenja.values()) {
            String malim = v.name().toLowerCase(Locale.ROOT);
            for (String detalj : List.of(malim, v.name())) {
                mvc.perform(telo("/public/nalog/dogadjaj",
                        json.writeValueAsString(Map.of("vrsta", "OBAVESTENJE_DODIR", "detalj", detalj)), a))
                        .andExpect(status().isNoContent());
            }
            ocekivano.add(malim);
            ocekivano.add(null);
        }
        assertEquals(ocekivano, dogadjaji("OBAVESTENJE_DODIR").stream().map(r -> r.get("detalj")).toList());
    }

    /**
     * Najviše 60 redova sa fronta po studentu u poslednjih sat vremena, brojano iz tabele: do granice upis, preko nje 204 bez
     * upisa. Ne broje se redovi stariji od sata ni vrste koje beleži server.
     */
    @Test
    void dogadjajNajvise60NaSat() throws Exception {
        Cookie a = kolacic();
        dogadjajiPre("APLIKACIJA_INSTALIRANA", 20, Duration.ofMinutes(30));
        dogadjajiPre("APLIKACIJA", 20, Duration.ofMinutes(20));
        dogadjajiPre("OBAVESTENJE_DODIR", 19, Duration.ofMinutes(10));
        dogadjajiPre("APLIKACIJA", 30, Duration.ofMinutes(61));     // van prozora
        dogadjajiPre("NALOG", 30, Duration.ofMinutes(5));           // vrste servera se ne broje
        dogadjajiPre("PREZENTACIJA", 30, Duration.ofMinutes(5));
        assertEquals(59, saFrontaZaSat());

        mvc.perform(telo("/public/nalog/dogadjaj", "{\"vrsta\":\"APLIKACIJA\"}", a)).andExpect(status().isNoContent());
        assertEquals(60, saFrontaZaSat(), "šezdeseti red se upisuje");
        for (String vrsta : List.of("APLIKACIJA", "OBAVESTENJE_DODIR", "APLIKACIJA_INSTALIRANA")) {
            mvc.perform(telo("/public/nalog/dogadjaj", "{\"vrsta\":\"" + vrsta + "\",\"detalj\":\"ocene\"}", a))
                    .andExpect(status().isNoContent());
        }
        assertEquals(60, saFrontaZaSat(), "preko granice: 204 bez upisa");
    }

    /** Merenje nije poseta nalogu: ni uspešan sažetak posete ni događaj sa fronta ne upisuju {@code NALOG}. */
    @Test
    void posetaIDogadjajNeBelezeNalog() throws Exception {
        Cookie a = kolacic();   // nov uređaj: prag NALOG-a presretača je za njega prazan
        otvorenaPrezentacija();
        mvc.perform(telo("/public/nalog/poseta", poseta("tab-abcdef01", prez, ""), a)).andExpect(status().isNoContent());
        assertEquals(1, posete().size(), "sažetak je uspešan");
        mvc.perform(telo("/public/nalog/dogadjaj", "{\"vrsta\":\"APLIKACIJA\"}", a)).andExpect(status().isNoContent());
        assertEquals(1, dogadjaji("APLIKACIJA").size());
        assertTrue(dogadjaji("NALOG").isEmpty(), "poseta i dogadjaj ne prave NALOG");

        // kontrola: presretač radi i prag uređaja nije potrošen, pa prvi GET naloga upisuje NALOG
        mvc.perform(sa(get("/public/nalog/ja"), a)).andExpect(status().isOk());
        assertEquals(1, dogadjaji("NALOG").size());
    }

    // ---------------------------------------------------------------- poseta

    @Test
    void posetaPosleOtvaranjaPrezentacije() throws Exception {
        odrzi();
        Cookie a = kolacic();
        mvc.perform(telo("/public/nalog/poseta", poseta("tab-abcdef01", prez,
                "\"vidjeniSlajdovi\":[" + slajd + "," + tudji + "],\"otkriveniTacni\":[],"), a)).andExpect(status().isNoContent());
        assertTrue(posete().isEmpty(), "pre otvaranja (događaja PREZENTACIJA) nema posete");

        mvc.perform(sa(get("/public/nalog/prezentacije/{id}", prez), a)).andExpect(status().isOk());
        mvc.perform(telo("/public/nalog/poseta", poseta("tab-abcdef01", prez,
                "\"vidjeniSlajdovi\":[" + slajd + "," + tudji + "],\"otkriveniTacni\":[],"), a)).andExpect(status().isNoContent());
        List<Map<String, Object>> r = posete();
        assertEquals(1, r.size(), r.toString());
        Map<String, Object> red = r.getFirst();
        assertEquals("PREZENTACIJA", red.get("vrsta"));
        assertEquals(prez, ((Number) red.get("objekat_id")).longValue());
        assertEquals(d.predmetId, ((Number) red.get("predmet_id")).longValue());
        assertEquals("TELEFON", red.get("uredjaj"), "uređaj iz zahteva, ne iz tela");
        assertEquals("APLIKACIJA", red.get("rezim"));
        assertEquals(12, ((Number) red.get("aktivno_sekundi")).intValue());
        assertEquals(1, ((Number) red.get("slajdova_vidjeno")).intValue(), "slajd druge prezentacije otpada");
        assertEquals(List.of(slajd), json.readValue(red.get("vidjeni_slajdovi").toString(),
                new tools.jackson.core.type.TypeReference<List<Long>>() { }));
    }

    /** Najviše 120 novih poseta po studentu za sat: preko toga 204 bez novog reda, a postojeća poseta se i dalje spaja. */
    @Test
    void posetaNajvise120NovihNaSat() throws Exception {
        Cookie a = kolacic();
        otvorenaPrezentacija();
        LocalDateTime t = LocalDateTime.now().minusMinutes(10).truncatedTo(ChronoUnit.MILLIS);
        List<Object[]> redovi = new ArrayList<>();
        for (int i = 0; i < 119; i++) redovi.add(new Object[]{ana, "stara-" + (1000 + i), prez, t, t});
        jdbc.batchUpdate("insert into posete_ucenja (student_id, poseta, vrsta, objekat_id, pocetak, poslednji_signal) "
                + "values (?, ?, 'PREZENTACIJA', ?, ?, ?)", redovi);

        mvc.perform(telo("/public/nalog/poseta", poseta("tab-abcdef01", prez, ""), a)).andExpect(status().isNoContent());
        assertEquals(120, posete().size(), "sto dvadeseta nova poseta se upisuje");
        mvc.perform(telo("/public/nalog/poseta", poseta("tab-abcdef02", prez, ""), a)).andExpect(status().isNoContent());
        assertEquals(120, posete().size(), "preko granice: 204 bez novog reda");
        assertTrue(posete().stream().noneMatch(r -> "tab-abcdef02".equals(r.get("poseta"))));

        mvc.perform(telo("/public/nalog/poseta", poseta("tab-abcdef01", prez, "").replace("\"aktivnoSekundi\":12",
                "\"aktivnoSekundi\":15"), a)).andExpect(status().isNoContent());
        Map<String, Object> spojena = posete().stream().filter(r -> "tab-abcdef01".equals(r.get("poseta"))).findFirst()
                .orElseThrow();
        assertEquals(15, ((Number) spojena.get("aktivno_sekundi")).intValue(), "spajanje u postojeću posetu nema granicu");
    }

    @Test
    void neispravnoTelo400() throws Exception {
        Cookie a = kolacic();
        String dobro = "\"vrsta\":\"PREZENTACIJA\",\"objekatId\":" + prez;
        String dveStotineJedan = IntStream.rangeClosed(1, 201).mapToObj(Integer::toString).collect(Collectors.joining(","));
        for (String t : List.of(
                "{}",
                "{\"poseta\":\"tab-abcdef01\",\"objekatId\":" + prez + "}",
                "{\"poseta\":\"tab-abcdef01\",\"vrsta\":\"PREZENTACIJA\"}",
                "{" + dobro + "}",
                "{\"poseta\":\"kratko\"," + dobro + "}",
                "{\"poseta\":\"" + "a".repeat(41) + "\"," + dobro + "}",
                "{\"poseta\":\"tab abcdef01\"," + dobro + "}",
                "{\"poseta\":\"tab-šđčćž01\"," + dobro + "}",
                "{\"poseta\":\"tab-abcdef01\",\"vrsta\":\"FAJL\",\"objekatId\":" + prez + "}",
                "{\"poseta\":\"tab-abcdef01\",\"vrsta\":\"PREZENTACIJA\",\"objekatId\":-1}",
                "{\"poseta\":\"tab-abcdef01\",\"vrsta\":\"PREZENTACIJA\",\"objekatId\":\"abc\"}",
                "{\"poseta\":\"tab-abcdef01\"," + dobro + ",\"aktivnoSekundi\":-1}",
                "{\"poseta\":\"tab-abcdef01\"," + dobro + ",\"ukupnoSekundi\":-5}",
                "{\"poseta\":\"tab-abcdef01\"," + dobro + ",\"slajdovaUkupno\":-1}",
                "{\"poseta\":\"tab-abcdef01\"," + dobro + ",\"najdaljiSlajd\":-1}",
                "{\"poseta\":\"tab-abcdef01\"," + dobro + ",\"vidjeniSlajdovi\":[1,null]}",
                "{\"poseta\":\"tab-abcdef01\"," + dobro + ",\"otkriveniTacni\":[null]}",
                "{\"poseta\":\"tab-abcdef01\"," + dobro + ",\"vidjeniSlajdovi\":[" + dveStotineJedan + "]}",
                "{\"poseta\":\"tab-abcdef01\"," + dobro + ",\"otkriveniTacni\":[" + dveStotineJedan + "]}",
                "{\"poseta\":\"tab-abcdef01\"," + dobro + ",\"rezim\":\"NEPOZNAT\"}",
                "{\"poseta\":\"tab-abcdef01\"," + dobro + ",\"aktivnoSekundi\":99999999999}",
                "{\"poseta\":")) {
            neispravno("/public/nalog/poseta", t, a);
        }
        // kontrola granice: 200 id-jeva (najviše slajdova u prezentaciji) je ispravan oblik
        String dveStotine = IntStream.rangeClosed(1, 200).mapToObj(Integer::toString).collect(Collectors.joining(","));
        mvc.perform(telo("/public/nalog/poseta", "{\"poseta\":\"tab-abcdef01\"," + dobro + ",\"vidjeniSlajdovi\":["
                + dveStotine + "],\"otkriveniTacni\":[" + dveStotine + "]}", a)).andExpect(status().isNoContent());
        assertTrue(posete().isEmpty(), "bez otvaranja nema upisa");
    }

    @Test
    void nastavnik403() throws Exception {
        odrzi();
        Cookie a = kolacic();
        mvc.perform(sa(get("/public/nalog/prezentacije/{id}", prez), a)).andExpect(status().isOk());
        ipNastavnika = "203.0.113." + ThreadLocalRandom.current().nextInt(1, 255);
        Cookie nastavnik = new Cookie(Kolacici.NASTAVNIK,
                nastavnici.prijavi(PrijavaTestUtil.KORISNIK, PrijavaTestUtil.LOZINKA, ipNastavnika, "JUnit"));
        String p = poseta("tab-abcdef01", prez, "");
        mvc.perform(telo("/public/nalog/poseta", p, nastavnik, a)).andExpect(status().isForbidden());
        mvc.perform(telo("/public/nalog/dogadjaj", "{\"vrsta\":\"APLIKACIJA\"}", nastavnik, a)).andExpect(status().isForbidden());
        mvc.perform(telo("/public/nalog/poseta", p, nastavnik)).andExpect(status().isForbidden());
        assertTrue(posete().isEmpty());
        assertTrue(dogadjaji("APLIKACIJA").isEmpty());
        // kontrola: isti zahtev samo sa studentskim kolačićem prolazi
        mvc.perform(telo("/public/nalog/poseta", p, a)).andExpect(status().isNoContent());
        assertEquals(1, posete().size());
    }

    @Test
    void bezPrijave401IRacunar403() throws Exception {
        mvc.perform(telo("/public/nalog/poseta", poseta("tab-abcdef01", prez, ""))).andExpect(status().isUnauthorized());
        mvc.perform(telo("/public/nalog/dogadjaj", "{\"vrsta\":\"APLIKACIJA\"}")).andExpect(status().isUnauthorized());
        Cookie racunar = kolacic(NacinPrijave.RACUNAR);
        mvc.perform(telo("/public/nalog/poseta", poseta("tab-abcdef01", prez, ""), racunar)).andExpect(status().isForbidden());
        mvc.perform(telo("/public/nalog/dogadjaj", "{\"vrsta\":\"APLIKACIJA\"}", racunar)).andExpect(status().isForbidden());
        assertTrue(posete().isEmpty());
        assertTrue(dogadjaji("APLIKACIJA").isEmpty());
    }
}
