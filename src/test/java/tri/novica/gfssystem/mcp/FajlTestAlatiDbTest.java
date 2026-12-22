package tri.novica.gfssystem.mcp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.dto.test.online.OtvoriUlazCmd;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.TestService;
import tri.novica.gfssystem.service.fajltest.FajlDokument;
import tri.novica.gfssystem.service.fajltest.FajlZadatakService;
import tri.novica.gfssystem.service.fajltest.ProbniTest;
import tri.novica.gfssystem.service.test.FajlTestService;
import tri.novica.gfssystem.service.test.OnlineTestService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/** Test iz Worda preko MCP-a, bez pregledača: otpremanje, uvoz zadatka, tip testa, pravljenje, studenti i brisanje. */
class FajlTestAlatiDbTest extends McpDbTestOsnova {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String POTROSEN = "ne postoji, istekao je ili je već iskorišćen";

    @Autowired FajlZadatakService zadaci;
    @Autowired FajlTestService fajlTest;
    @Autowired OnlineTestService online;
    @Autowired TestService testService;
    @Value("${gfs.mediji.dir}") String medijiDir;

    String oznaka, serija;
    long predmet, grupa, drugaGrupa, ana, bora, tudj;

    @BeforeEach
    void setUp() {
        oznaka = UUID.randomUUID().toString().substring(0, 8);
        serija = "fajl-test-" + oznaka;
        predmet = noviPredmet("Fajl MCP " + oznaka).getId();
        grupa = insert("grupe", Map.of("naziv", "FM " + oznaka, "godina_upisa", 2026));
        drugaGrupa = insert("grupe", Map.of("naziv", "FD " + oznaka, "godina_upisa", 2026));
        ana = student("Ana", grupa);
        bora = student("Bora", grupa);
        tudj = student("Tudj", drugaGrupa);
    }

    @AfterEach
    void tearDown() {
        for (Long t : testovi()) {
            jdbc.update("delete from polaganja where test_id = ?", t);
            jdbc.update("update test_smene set zatvorena = now() where test_id = ?", t);
            testService.obrisi(t);
        }
        for (Long z : jdbc.queryForList("select id from fajl_zadaci where predmet_id = ?", Long.class, predmet)) zadaci.obrisi(z);
        jdbc.update("delete from tipovi_testa where predmet_id = ?", predmet);
        jdbc.update("delete from studenti where grupa_id in (?, ?)", grupa, drugaGrupa);
        jdbc.update("delete from grupe where id in (?, ?)", grupa, drugaGrupa);
    }

    // ---------------------------------------------------------------- otpremanje i tajnost

    @Test
    void otpremljenZadatakNijeMedijNiNaDisku() throws Exception {
        Set<Path> pre = disk();
        long redova = brojMedija();
        JsonNode m = otpremi(ProbniTest.resenje(), "resenje.docx");
        String id = m.path("medijId").asString();
        assertEquals("ZADATAK", m.path("vrsta").asString());
        assertTrue(m.hasNonNull("vaziDo"));

        assertEquals(redova, brojMedija());
        assertEquals(pre, disk(), "ispitni fajl ne ide na disk pre uvoza");
        assertEquals(404, mvc.perform(get("/public/mediji/" + id)).andReturn().getResponse().getStatus());
        // ne može ni uz prezentaciju, pa nikad ne dobija /f/<kod>
        long prezentacija = uspeh("napravi_prezentaciju", mapa("serija", serija, "predmetId", predmet, "naziv", "P " + oznaka))
                .path("id").asLong();
        greska("dodaj_fajl", mapa("serija", serija, "prezentacijaId", prezentacija, "medijId", id));
    }

    @Test
    void otpremanjePrimaSamoWord() throws Exception {
        MockHttpServletResponse o = posalji("nije zip".getBytes(StandardCharsets.UTF_8), "a.docx", McpTestKlijent.KLJUC);
        assertEquals(400, o.getStatus());
        assertEquals("Fajl nije Word dokument (.docx).", telo(o).path("reason").asString());
        assertEquals(401, posalji(ProbniTest.pocetni(), "a.docx", null).getStatus());
    }

    // ---------------------------------------------------------------- uvoz

    @Test
    void uvozVracaIzvestajIPrazniPrivremene() throws Exception {
        String pocetni = otpremi(ProbniTest.pocetni(), "pocetni.docx").path("medijId").asString();
        String resenje = otpremi(ProbniTest.resenje(), "resenje.docx").path("medijId").asString();
        JsonNode u = uspeh("uvezi_fajl_zadatak", uvoz(pocetni, resenje));

        long id = u.path("zadatakId").asLong();
        assertEquals(100, u.path("maxPoena").asInt());
        assertEquals(100, u.path("poeniResenja").asInt());
        assertTrue(u.path("poeniPocetnog").asDouble() <= 5);
        assertEquals(10, u.path("zahtevi").size());
        for (JsonNode z : u.path("zahtevi")) assertEquals(z.path("maxPoena").asDouble(), z.path("resenje").asDouble(), z.toString());
        assertTrue(u.path("link").asString().endsWith("/testovi/fajl-zadaci/" + id));

        JsonNode spisak = uspeh("fajl_zadaci", mapa("predmetId", predmet));
        assertEquals(1, spisak.size());
        assertEquals(id, spisak.get(0).path("id").asLong());
        JsonNode zadatak = uspeh("fajl_zadaci", mapa("zadatakId", id));
        assertEquals(10, zadatak.path("zahtevi").size());
        assertEquals("LISTA", zadatak.path("zahtevi").get(6).path("delovi").get(0).path("provera").asString());

        // rešenje se nigde ne čuva, početni samo u folderu zadatka
        assertTrue(greska("uvezi_fajl_zadatak", uvoz(resenje, null)).contains(POTROSEN));
        assertTrue(greska("uvezi_fajl_zadatak", uvoz(pocetni, null)).contains(POTROSEN));
        try (Stream<Path> s = Files.list(Path.of(medijiDir, "fajl-zadaci", String.valueOf(id)))) {
            assertEquals(1, s.count());
        }
    }

    @Test
    void neuspeoUvozBriseOtpremljeno() throws Exception {
        String pocetni = otpremi(ProbniTest.pocetni(), "pocetni.docx").path("medijId").asString();
        String resenje = otpremi(ProbniTest.resenje(), "resenje.docx").path("medijId").asString();
        Map<String, Object> los = uvoz(pocetni, resenje);
        los.put("definicija", "{\"naziv\": 1, \"nepoznato\": 2}");
        assertTrue(greska("uvezi_fajl_zadatak", los).startsWith("Definicija nije ispravan JSON"));
        assertTrue(greska("uvezi_fajl_zadatak", uvoz(pocetni, null)).contains(POTROSEN));
        assertTrue(greska("uvezi_fajl_zadatak", uvoz(resenje, null)).contains(POTROSEN));
        assertEquals(0, uspeh("fajl_zadaci", mapa("predmetId", predmet)).size());

        String opet = otpremi(ProbniTest.resenje(), "resenje.docx").path("medijId").asString();
        assertTrue(greska("uvezi_fajl_zadatak", uvoz(UUID.randomUUID().toString(), opet)).contains(POTROSEN));
        assertTrue(greska("uvezi_fajl_zadatak", uvoz(opet, null)).contains(POTROSEN), "nepostojeći početni briše i rešenje");
    }

    @Test
    void zamenjeniFajloviSeOdbijaju() throws Exception {
        Set<Path> pre = disk();
        String pocetni = otpremi(ProbniTest.pocetni(), "pocetni.docx").path("medijId").asString();
        String resenje = otpremi(ProbniTest.resenje(), "resenje.docx").path("medijId").asString();
        String poruka = greska("uvezi_fajl_zadatak", uvoz(resenje, pocetni));
        assertTrue(poruka.contains("verovatno zamenjeni"), poruka);
        String isti = otpremi(ProbniTest.resenje(), "a.docx").path("medijId").asString();
        assertTrue(greska("uvezi_fajl_zadatak", uvoz(isti, otpremi(ProbniTest.resenje(), "b.docx").path("medijId").asString()))
                .contains("verovatno zamenjeni"), "isti fajl dvaput");
        assertEquals(0, uspeh("fajl_zadaci", mapa("predmetId", predmet)).size());
        assertEquals(pre, disk());
    }

    @Test
    void definicijaStizeKaoFajl() throws Exception {
        Set<Path> pre = disk();
        long redova = brojMedija();
        String definicija = otpremi(ProbniTest.definicijaJson(), "Definicija.JSON").path("medijId").asString();
        assertEquals(redova, brojMedija());
        assertEquals(pre, disk());
        Map<String, Object> a = uvoz(otpremi(ProbniTest.pocetni(), "p.docx").path("medijId").asString(), null);
        a.put("definicijaMedijId", definicija);
        assertTrue(greska("uvezi_fajl_zadatak", a).contains("tačno jedno"), "tekst i fajl zajedno");
        a.remove("definicija");
        long id = uspeh("uvezi_fajl_zadatak", a).path("zadatakId").asLong();
        assertEquals(ProbniTest.definicija().uputstvo(), zadaci.detalji(id).uputstvo());

        a.put("pocetniMedijId", otpremi(ProbniTest.pocetni(), "p.docx").path("medijId").asString());
        assertTrue(greska("uvezi_fajl_zadatak", a).contains(POTROSEN), "definicija važi jednom");
        a.remove("definicijaMedijId");
        assertTrue(greska("uvezi_fajl_zadatak", a).contains("tačno jedno"), "ni tekst ni fajl");

        MockHttpServletResponse o = posalji("{\"naziv\": 1}".getBytes(StandardCharsets.UTF_8), "d.json", McpTestKlijent.KLJUC);
        assertEquals(400, o.getStatus(), "neispravna definicija se odbija već pri otpremanju");
    }

    @Test
    void ponovljenUvozNePraviDuplikat() throws Exception {
        long id = uvezi();
        String poruka = greska("uvezi_fajl_zadatak", uvoz(otpremi(ProbniTest.pocetni(), "p.docx").path("medijId").asString(), null));
        assertTrue(poruka.contains("već postoji") && poruka.contains("id " + id), poruka);
        assertEquals(1, uspeh("fajl_zadaci", mapa("predmetId", predmet)).size());
    }

    // ---------------------------------------------------------------- tip testa

    @Test
    void tipTestaSePraviJednomICita() {
        JsonNode t = uspeh("napravi_tip_testa", mapa("serija", serija, "predmetId", predmet, "naziv", "  Test iz Worda "));
        assertEquals("Test iz Worda", t.path("naziv").asString());
        assertTrue(greska("napravi_tip_testa", mapa("serija", serija, "predmetId", predmet, "naziv", "test iz worda"))
                .contains("id " + t.path("id").asLong()));
        greska("napravi_tip_testa", mapa("serija", serija, "predmetId", predmet, "naziv", " "));
        JsonNode svi = uspeh("tipovi_testa", mapa("predmetId", predmet));
        assertEquals(1, svi.size());
        assertTrue(svi.get(0).path("aktivan").asBoolean());
    }

    // ---------------------------------------------------------------- test

    @Test
    void testSaPodrazumevanimVrednostimaEkrana() throws Exception {
        long zadatak = uvezi();
        long tip = tip();
        JsonNode o = uspeh("napravi_fajl_test", test(zadatak, tip));
        JsonNode t = o.path("test");
        long id = t.path("testId").asLong();
        assertTrue(o.path("link").asString().endsWith("/testovi/" + id));
        assertEquals("PRIPREMA", t.path("stanje").asString());
        assertEquals(2, t.path("studenti").asInt(), "bez studentIds: svi iz grupe");
        assertEquals("2026-12-23", t.path("datum").asString());
        assertEquals(zadaci.detalji(zadatak).trajanjeMin(), t.path("trajanjeMin").asInt());
        assertTrue(t.path("samoRacunar").asBoolean() && t.path("potvrdaIdentiteta").asBoolean() && t.path("prikazNetacnih").asBoolean());
        assertEquals("ODMAH", t.path("prikazPoena").asString());
        assertTrue(t.path("pragProlaza").isNull());
        assertEquals("PRIMI_SA_OZNAKOM", t.path("fajl").path("bezPecata").asString());

        JsonNode procitan = uspeh("online_test", mapa("testId", id, "deo", "TEST"));
        assertEquals(zadatak, procitan.path("fajl").path("zadatakId").asLong());
        assertEquals(10, procitan.path("fajl").path("zahtevi").size());
        assertEquals(2, uspeh("online_test", mapa("testId", id, "deo", "KONZOLA")).path("ukupno").asInt());
    }

    @Test
    void testSaSvimPoljima() throws Exception {
        Map<String, Object> a = test(uvezi(), tip());
        a.putAll(mapa("predmetId", predmet, "trajanjeMin", 60, "studentIds", List.of(ana), "pragProlaza", 50, "samoRacunar", false,
                "potvrdaIdentiteta", false, "prikazPoena", "NA_OBJAVI", "prikazNetacnih", false, "bezPecata", "ODBIJ"));
        JsonNode t = uspeh("napravi_fajl_test", a).path("test");
        assertEquals(1, t.path("studenti").asInt());
        assertEquals(60, t.path("trajanjeMin").asInt());
        assertEquals(50, t.path("pragProlaza").asInt());
        assertFalse(t.path("samoRacunar").asBoolean() || t.path("potvrdaIdentiteta").asBoolean() || t.path("prikazNetacnih").asBoolean());
        assertEquals("NA_OBJAVI", t.path("prikazPoena").asString());
        assertEquals("ODBIJ", t.path("fajl").path("bezPecata").asString());
    }

    @Test
    void ponovljenTestSamoIzricito() throws Exception {
        Map<String, Object> a = test(uvezi(), tip());
        a.put("studentIds", List.of(ana));
        long prvi = uspeh("napravi_fajl_test", a).path("test").path("testId").asLong();
        String poruka = greska("napravi_fajl_test", a);
        assertTrue(poruka.contains("već postoji") && poruka.contains("id " + prvi), poruka);
        assertEquals(List.of(prvi), testovi());

        a.putAll(mapa("studentIds", List.of(bora), "iPoredPostojeceg", true));   // druga smena istog dana
        uspeh("napravi_fajl_test", a);
        assertEquals(2, testovi().size());
    }

    @Test
    void neispravanTestSeNePravi() throws Exception {
        Map<String, Object> a = test(uvezi(), tip());
        a.put("studentIds", List.of(ana, tudj));
        assertTrue(greska("napravi_fajl_test", a).contains("ne pripada grupi"));
        a.put("studentIds", List.of());
        assertEquals("Test polaže od 1 do 300 studenata.", greska("napravi_fajl_test", a));
        a = test(-1, tip());
        assertEquals("Zadatak ne postoji.", greska("napravi_fajl_test", a));
        a.put("datum", "23.12.2026");
        assertTrue(greska("napravi_fajl_test", a).contains("2026-12-08"));
        assertEquals(List.of(), testovi());
    }

    // ---------------------------------------------------------------- studenti i brisanje

    @Test
    void studentSeDodajeIUTokuAUklanjaSamoUPripremi() throws Exception {
        long id = napravi(ana);
        assertEquals(2, student(id, bora, "DODAJ").path("studenti").asInt());
        assertEquals("Student je već na testu.", greska("student_na_online_testu", studentArg(id, bora, "DODAJ")));
        assertTrue(greska("student_na_online_testu", studentArg(id, tudj, "DODAJ")).contains("ne pripada grupi"));
        assertEquals(1, student(id, bora, "UKLONI").path("studenti").asInt());

        online.otvoriUlaz(id, new OtvoriUlazCmd(false));
        online.pokreni(id);
        assertEquals(2, student(id, bora, "DODAJ").path("studenti").asInt());
        assertEquals(OnlineTestService.SAMO_PRIPREMA, greska("student_na_online_testu", studentArg(id, bora, "UKLONI")));
    }

    @Test
    void studentSaOtpremljenimFajlomSeNeUklanja() throws Exception {
        long id = napravi(ana, bora);
        long primerak = jdbc.queryForObject("select id from test_primerci where test_id = ? and student_id = ?", Long.class, id, ana);
        fajlTest.otpremi(id, primerak, new FajlDokument("rad.docx", ProbniTest.resenje()));
        assertEquals(OnlineTestService.IMA_FAJL, greska("student_na_online_testu", studentArg(id, ana, "UKLONI")));
        assertEquals(409, assertThrows(SystemException.class, () -> online.ukloniStudenta(id, ana), "isto na ekranu").getCode());
        assertEquals(1, jdbc.queryForObject("select count(*) from test_predati_fajlovi where primerak_id = ?", Integer.class, primerak));
        assertEquals(1, student(id, bora, "UKLONI").path("studenti").asInt());
    }

    @Test
    void upozoravaNaDrugiTestIstogDatuma() throws Exception {
        Map<String, Object> a = test(uvezi(), tip());
        a.put("studentIds", List.of(ana));
        JsonNode prvi = uspeh("napravi_fajl_test", a);
        assertEquals(0, prvi.path("upozorenja").size());
        long prviId = prvi.path("test").path("testId").asLong();

        a.putAll(mapa("studentIds", List.of(ana, bora), "iPoredPostojeceg", true));
        JsonNode drugi = uspeh("napravi_fajl_test", a);
        assertEquals(1, drugi.path("upozorenja").size(), drugi.path("upozorenja").toString());
        String u = drugi.path("upozorenja").get(0).asString();
        assertTrue(u.contains("id " + prviId) && u.contains("Ana") && !u.contains("Bora"), u);

        JsonNode dodat = student(prviId, bora, "DODAJ");
        assertEquals(1, dodat.path("upozorenja").size());
        u = dodat.path("upozorenja").get(0).asString();
        assertTrue(u.contains("id " + drugi.path("test").path("testId").asLong()) && u.contains("Bora") && !u.contains("Ana"),
                "samo dodati student: " + u);

        a.put("datum", "2026-12-24");
        a.remove("iPoredPostojeceg");
        assertEquals(0, uspeh("napravi_fajl_test", a).path("upozorenja").size(), "drugi dan");
    }

    @Test
    void briseSeSamoTestKojiNijePoceo() throws Exception {
        long id = napravi(ana, bora);
        long zadatak = uspeh("online_test", mapa("testId", id, "deo", "TEST")).path("fajl").path("zadatakId").asLong();
        uspeh("obrisi_fajl_test", mapa("serija", serija, "testId", id));
        assertEquals(List.of(), testovi());

        long poceo = uspeh("napravi_fajl_test", test(zadatak, tip())).path("test").path("testId").asLong();
        online.otvoriUlaz(poceo, new OtvoriUlazCmd(false));
        assertEquals(OnlineTestService.SAMO_PRIPREMA, greska("obrisi_fajl_test", mapa("serija", serija, "testId", poceo)));
        online.pokreni(poceo);
        online.zavrsi(poceo);
        assertEquals(OnlineTestService.SAMO_PRIPREMA, greska("obrisi_fajl_test", mapa("serija", serija, "testId", poceo)),
                "završen test bi aplikacija obrisala, Klod ne");

        long papir = insert("testovi", Map.of("predmet_id", predmet, "grupa_id", grupa, "tip_testa_id", tip(), "datum",
                java.time.LocalDate.now(), "grupe", "A", "max_poena", 20, "pregledan", false, "nacin", "PAPIR"));
        greska("obrisi_fajl_test", mapa("serija", serija, "testId", papir));
        assertEquals(2, testovi().size());
        jdbc.update("delete from testovi where id = ?", papir);
    }

    @Test
    void testUPripremiSaPredatimFajlomSeNeBrise() throws Exception {
        long id = napravi(ana);
        long primerak = jdbc.queryForObject("select id from test_primerci where test_id = ?", Long.class, id);
        fajlTest.otpremi(id, primerak, new FajlDokument("rad.docx", ProbniTest.resenje()));
        assertTrue(greska("obrisi_fajl_test", mapa("serija", serija, "testId", id)).contains("fajl"));
        assertEquals(List.of(id), testovi());
    }

    @Test
    void zadatakSeBriseIliArhivira() throws Exception {
        long id = uvezi();
        assertEquals("OBRISAN", uspeh("obrisi_fajl_zadatak", mapa("serija", serija, "zadatakId", id)).path("ishod").asString());
        assertEquals("Zadatak ne postoji.", greska("fajl_zadaci", mapa("zadatakId", id)));

        long koriscen = uvezi();
        uspeh("napravi_fajl_test", test(koriscen, tip()));
        assertEquals("ARHIVIRAN", uspeh("obrisi_fajl_zadatak", mapa("serija", serija, "zadatakId", koriscen)).path("ishod").asString());
        assertTrue(uspeh("fajl_zadaci", mapa("zadatakId", koriscen)).path("arhiviran").asBoolean());
    }

    // ---------------------------------------------------------------- pomoćno

    MockHttpServletResponse posalji(byte[] sadrzaj, String ime, String kljuc) throws Exception {
        var z = multipart("/mcp/prilozi").file(new MockMultipartFile("fajl", ime, "application/octet-stream", sadrzaj));
        z.param("serija", serija).param("namena", "zadatak");
        if (kljuc != null) z.header("Authorization", "Bearer " + kljuc);
        return mvc.perform(z).andReturn().getResponse();
    }

    static JsonNode telo(MockHttpServletResponse o) throws Exception {
        return JSON.readTree(o.getContentAsString(StandardCharsets.UTF_8));
    }

    JsonNode otpremi(byte[] sadrzaj, String ime) throws Exception {
        MockHttpServletResponse o = posalji(sadrzaj, ime, McpTestKlijent.KLJUC);
        assertEquals(201, o.getStatus(), o.getContentAsString());
        return telo(o);
    }

    Map<String, Object> uvoz(String pocetni, String resenje) {
        Map<String, Object> m = mapa("serija", serija, "predmetId", predmet,
                "definicija", new String(ProbniTest.definicijaJson(), StandardCharsets.UTF_8), "pocetniMedijId", pocetni);
        if (resenje != null) m.put("resenjeMedijId", resenje);
        return m;
    }

    long uvezi() throws Exception {
        return uspeh("uvezi_fajl_zadatak", uvoz(otpremi(ProbniTest.pocetni(), "p.docx").path("medijId").asString(), null))
                .path("zadatakId").asLong();
    }

    long tip() {
        return insert("tipovi_testa", Map.of("naziv", "Word " + UUID.randomUUID(), "predmet_id", predmet, "aktivan", true));
    }

    Map<String, Object> test(long zadatak, long tip) {
        return mapa("serija", serija, "zadatakId", zadatak, "grupaId", grupa, "tipTestaId", tip, "datum", "2026-12-23");
    }

    long napravi(Long... studenti) throws Exception {
        Map<String, Object> a = test(uvezi(), tip());
        a.put("studentIds", List.of(studenti));
        return uspeh("napravi_fajl_test", a).path("test").path("testId").asLong();
    }

    Map<String, Object> studentArg(long test, long student, String radnja) {
        return mapa("serija", serija, "testId", test, "studentId", student, "radnja", radnja);
    }

    JsonNode student(long test, long student, String radnja) {
        return uspeh("student_na_online_testu", studentArg(test, student, radnja));
    }

    List<Long> testovi() {
        return jdbc.queryForList("select id from testovi where predmet_id = ? order by id", Long.class, predmet);
    }

    long brojMedija() {
        return jdbc.queryForObject("select count(*) from mediji", Long.class);
    }

    Set<Path> disk() throws IOException {
        Path koren = Path.of(medijiDir);
        if (!Files.exists(koren)) return Set.of();
        try (Stream<Path> s = Files.walk(koren)) {
            return new HashSet<>(s.filter(Files::isRegularFile).toList());
        }
    }

    JsonNode uspeh(String alat, Map<String, Object> argumenti) {
        JsonNode r = mcp.pozovi(alat, argumenti);
        assertFalse(McpTestKlijent.greska(r), alat + ": " + McpTestKlijent.tekst(r));
        return McpTestKlijent.json(r);
    }

    String greska(String alat, Map<String, Object> argumenti) {
        JsonNode r = mcp.pozovi(alat, argumenti);
        String tekst = McpTestKlijent.tekst(r);
        assertTrue(McpTestKlijent.greska(r), alat + ": " + tekst);
        assertNotEquals(McpGreske.SISTEMSKA, tekst);
        return tekst;
    }

    static Map<String, Object> mapa(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    long student(String ime, long g) {
        return insert("studenti", Map.of("ime", ime, "prezime", "Fajl" + oznaka, "godina", 2026,
                "indeks", ime.charAt(0) + "9" + oznaka.substring(0, 4), "grupa_id", g));
    }

    long insert(String tabela, Map<String, Object> red) {
        return new SimpleJdbcInsert(jdbc).withTableName(tabela).usingColumns(red.keySet().toArray(String[]::new))
                .usingGeneratedKeyColumns("id").executeAndReturnKey(red).longValue();
    }
}
