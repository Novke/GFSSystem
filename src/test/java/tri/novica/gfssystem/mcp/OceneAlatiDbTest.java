package tri.novica.gfssystem.mcp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import tools.jackson.databind.JsonNode;
import tri.novica.gfssystem.dto.test.online.NoviOnlineTestCmd;
import tri.novica.gfssystem.dto.test.online.OnlineTest;
import tri.novica.gfssystem.dto.test.online.SablonCmd;
import tri.novica.gfssystem.dto.test.online.StavkaSablonaCmd;
import tri.novica.gfssystem.entity.test.PrikazPoena;
import tri.novica.gfssystem.entity.test.RezimTesta;
import tri.novica.gfssystem.service.test.OnlineTestService;
import tri.novica.gfssystem.service.test.SablonTestaService;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MCP alati domaćih, testova i ocena (spec "MCP: sve što i nastavnik" 4.3) kroz pravi {@code /mcp}: srećne putanje za
 * čitanje i upis, online test i šabloni nad testom iz TEST banke, i da nijedan odgovor ne nosi mejl, telefon, datum
 * rođenja ni opštinu studenta, niti id SVG-a (javni URL rešenja). Sve se briše JDBC-om po redu stranih ključeva.
 */
class OceneAlatiDbTest extends McpDbTestOsnova {

    static final String SEMA = """
            [{"kljuc":"a","oznaka":"Zbir","tip":"BROJ","odstupanje":0,"odstupanjeTip":"APSOLUTNO"}]""";

    @Autowired SablonTestaService sabloni;
    @Autowired OnlineTestService online;

    String oznaka;
    String serija;
    long predmet, grupa, tip, ana, bora, domaci, test;
    final List<Long> studenti = new ArrayList<>();
    final List<String> svgovi = new ArrayList<>();
    /** Lični podaci Ane: ne smeju se pojaviti ni u jednom odgovoru. */
    List<String> licni;

    @BeforeEach
    void setUp() {
        oznaka = UUID.randomUUID().toString().substring(0, 8);
        serija = "ocene-" + oznaka;
        predmet = noviPredmet("Ocene MCP " + oznaka).getId();
        grupa = insert("grupe", Map.of("naziv", "OC " + oznaka, "godina_upisa", 2026));
        tip = insert("tipovi_testa", Map.of("naziv", "Kolokvijum " + oznaka, "predmet_id", predmet, "aktivan", true));
        String mejl = "ana." + oznaka + "@primer.rs";
        String telefon = "+38160" + Math.abs(oznaka.hashCode() % 10_000_000);
        String opstina = "Opstina" + oznaka;
        licni = List.of(mejl, telefon, opstina, "1999-07-13");
        Map<String, Object> a = new HashMap<>(Map.of("ime", "Ana", "prezime", "Ocena" + oznaka, "godina", 2026,
                "indeks", "GD7" + oznaka.substring(0, 2), "grupa_id", grupa));
        a.put("email", mejl);
        a.put("broj_telefona", telefon);
        a.put("opstina", opstina);
        a.put("datum_rodjenja", LocalDate.of(1999, 7, 13));
        ana = insert("studenti", a);
        bora = insert("studenti", Map.of("ime", "Bora", "prezime", "Ocena" + oznaka, "godina", 2026,
                "indeks", "GD8" + oznaka.substring(0, 2), "grupa_id", grupa));
        studenti.addAll(List.of(ana, bora));
        domaci = insert("domaci", Map.of("predmet_id", predmet, "grupa_id", grupa, "naslov", "Domaći " + oznaka,
                "text", "Uradi zadatak", "datum", LocalDate.now(), "pregledan", false));
        test = insert("testovi", Map.of("predmet_id", predmet, "grupa_id", grupa, "tip_testa_id", tip, "datum", LocalDate.now(),
                "grupe", "A", "max_poena", 20, "pregledan", false, "nacin", "PAPIR"));
    }

    @AfterEach
    void tearDown() {
        String st = ids(studenti);
        jdbc.update("delete from studentska_obavestenja where student_id in (" + st + ")");
        jdbc.update("delete from objave_ocena where predmet_id = ?", predmet);
        jdbc.update("delete from polaganja where test_id in (select id from testovi where predmet_id = ?)", predmet);
        jdbc.update("delete from testovi where predmet_id = ?", predmet);
        jdbc.update("delete from sabloni_testa where predmet_id = ?", predmet);
        jdbc.update("delete from varijante where grupa_id in (select id from grupe_zadataka where predmet_id = ?)", predmet);
        jdbc.update("update grupe_zadataka set roditelj_id = null where predmet_id = ?", predmet);
        jdbc.update("delete from grupe_zadataka where predmet_id = ?", predmet);
        svgovi.forEach(id -> jdbc.update("delete from mediji where id = ?", id));
        jdbc.update("delete from uradjeni_domaci where domaci_id in (select id from domaci where predmet_id = ?)", predmet);
        jdbc.update("delete from domaci where predmet_id = ?", predmet);
        jdbc.update("delete from koeficijenti_tip_testa where koeficijenti_id in "
                + "(select id from koeficijenti_ocenjivanja where predmet_id = ?)", predmet);
        jdbc.update("delete from koeficijenti_ocenjivanja where predmet_id = ?", predmet);
        jdbc.update("delete from studenti where id in (" + st + ")");
        jdbc.update("delete from tipovi_testa where id = ?", tip);
        jdbc.update("delete from grupe where id = ?", grupa);
        // predmet briše McpDbTestOsnova posle ovoga
    }

    // ---------------------------------------------------------------- domaći

    @Test
    void domaciPretragaDetaljiIUpis() {
        JsonNode lista = uspeh("domaci", mapa("predmetId", predmet));
        assertEquals(1, lista.path("ukupno").asInt());
        assertEquals(domaci, lista.path("stavke").get(0).path("id").asLong());

        JsonNode d = uspeh("evidentiraj_domaci", mapa("serija", serija, "domaciId", domaci, "studentId", ana, "bodovi", 7,
                "napomene", "dobro"));
        JsonNode red = student(d.path("studenti"), ana);
        assertEquals(7, red.path("bodovi").asInt());

        JsonNode detalji = uspeh("domaci", mapa("domaciId", domaci));
        assertEquals(2, detalji.path("studenti").size());
        assertEquals(7, student(detalji.path("studenti"), ana).path("bodovi").asInt());
        assertTrue(greska("evidentiraj_domaci", mapa("serija", serija, "domaciId", domaci, "studentId", ana, "bodovi", 11))
                .contains("Max 10"));
    }

    // ---------------------------------------------------------------- testovi na papiru

    @Test
    void testoviUpisIPrag() {
        JsonNode lista = uspeh("testovi", mapa("predmetId", predmet));
        assertEquals(1, lista.path("ukupno").asInt());

        // Ana još nije na testu: alat je prvo dodaje, grupa je jedina grupa testa
        JsonNode t = uspeh("evidentiraj_test", mapa("serija", serija, "testId", test, "studentId", ana, "poeni", 14.5,
                "prepisivao", false));
        JsonNode p = polaganje(t, ana);
        assertEquals(14.5, p.path("ostvareniPoeni").asDouble());
        assertEquals("A", p.path("grupa").asString());
        // ponovljen upis menja isto polaganje
        t = uspeh("evidentiraj_test", mapa("serija", serija, "testId", test, "studentId", ana, "poeni", 16.0));
        assertEquals(1, t.path("polaganja").size());
        assertEquals(16.0, polaganje(t, ana).path("ostvareniPoeni").asDouble());

        assertEquals(10, uspeh("prag_prolaza", mapa("serija", serija, "testId", test, "pragProlaza", 10))
                .path("pragProlaza").asInt());
        assertEquals(10, uspeh("testovi", mapa("testId", test)).path("pragProlaza").asInt());
        assertTrue(uspeh("prag_prolaza", mapa("serija", serija, "testId", test, "bezPraga", true)).path("pragProlaza").isNull());
        assertTrue(greska("prag_prolaza", mapa("serija", serija, "testId", test)).contains("bezPraga"));
    }

    // ---------------------------------------------------------------- ocene

    @Test
    void koeficijentiPredloziIObjava() {
        JsonNode k = uspeh("ocene", mapa("predmetId", predmet, "deo", "KOEFICIJENTI"));
        assertEquals(predmet, k.path("predmetId").asLong());

        JsonNode novi = uspeh("koeficijenti_ocenjivanja", mapa("serija", serija, "predmetId", predmet,
                "koefPrisustvo", 1.0, "koefZadatak", 2.0, "koefZvezdica", 3.0, "domaciFlat", 4.0, "domaciVarijansa", 6.0,
                "koristiMaxRezultat", true, "prikaziZbirno", false, "maxDomaci", 10.0,
                "koeficijentiTipova", List.of(mapa("tipTestaId", tip, "maxPoena", 20.0))));
        assertEquals(3.0, novi.path("koefZvezdica").asDouble());
        assertEquals(10.0, novi.path("maxDomaci").asDouble());
        assertEquals(1, novi.path("koeficijentiTipova").size());
        assertEquals(3.0, uspeh("ocene", mapa("predmetId", predmet, "deo", "KOEFICIJENTI")).path("koefZvezdica").asDouble());

        uspeh("evidentiraj_test", mapa("serija", serija, "testId", test, "studentId", ana, "poeni", 12.0));
        JsonNode predlozi = uspeh("ocene", mapa("predmetId", predmet, "deo", "PREDLOZI", "grupaId", grupa));
        assertEquals(2, predlozi.path("ukupno").asInt());
        assertEquals(ana, predlozi.path("deo").get(0).path("studentId").asLong(), "po indeksu: GD7 pre GD8");
        assertTrue(predlozi.path("deo").get(0).has("predlogOcene"));

        assertTrue(uspeh("ocene", mapa("predmetId", predmet, "deo", "OBJAVA", "grupaId", grupa)).path("objavljeno").isNull());
        JsonNode objava = uspeh("objava_ocena", mapa("serija", serija, "predmetId", predmet, "grupaId", grupa, "objavi", true));
        assertEquals(2, objava.path("studenata").asInt());
        JsonNode stanje = uspeh("ocene", mapa("predmetId", predmet, "deo", "OBJAVA", "grupaId", grupa));
        assertFalse(stanje.path("objavljeno").isNull());
        assertEquals(2, stanje.path("studenata").asInt());
        uspeh("objava_ocena", mapa("serija", serija, "predmetId", predmet, "grupaId", grupa, "objavi", false));
        assertTrue(uspeh("ocene", mapa("predmetId", predmet, "deo", "OBJAVA", "grupaId", grupa)).path("objavljeno").isNull());
        assertTrue(greska("ocene", mapa("predmetId", predmet, "deo", "PREDLOZI")).contains("grupaId"));
    }

    // ---------------------------------------------------------------- online test

    @Test
    void sabloniIOnlineTest() {
        long sablon = sablonSaBankom();
        JsonNode spisak = uspeh("sabloni_testa", mapa("predmetId", predmet));
        assertEquals(1, spisak.size());
        assertEquals(sablon, spisak.get(0).path("id").asLong());
        assertEquals(sablon, uspeh("sabloni_testa", mapa("sablonId", sablon)).path("id").asLong());

        OnlineTest ot = online.kreiraj(new NoviOnlineTestCmd(sablon, grupa, tip, LocalDate.now(), 30, null, null,
                List.of(ana, bora), false, false, PrikazPoena.NA_OBJAVI, true));
        JsonNode t = uspeh("online_test", mapa("testId", ot.testId(), "deo", "TEST"));
        assertEquals(ot.testId(), t.path("testId").asLong());
        JsonNode konzola = uspeh("online_test", mapa("testId", ot.testId(), "deo", "KONZOLA"));
        assertEquals(2, konzola.path("ukupno").asInt());
        assertTrue(greska("online_test", mapa("testId", ot.testId(), "deo", "PRIMERAK")).contains("primerakId"));
    }

    // ---------------------------------------------------------------- lični podaci

    @Test
    void nijedanOdgovorNemaLicnePodatke() {
        uspeh("evidentiraj_test", mapa("serija", serija, "testId", test, "studentId", ana, "poeni", 9.0));
        uspeh("testovi", mapa("testId", test));
        uspeh("domaci", mapa("domaciId", domaci));
        uspeh("ocene", mapa("predmetId", predmet, "deo", "PREDLOZI", "grupaId", grupa));
        long sablon = sablonSaBankom();
        OnlineTest ot = online.kreiraj(new NoviOnlineTestCmd(sablon, grupa, tip, LocalDate.now(), 30, null, null,
                List.of(ana), false, false, PrikazPoena.NA_OBJAVI, true));
        for (String deo : List.of("TEST", "KONZOLA", "REZULTATI", "ODGOVORI")) {
            uspeh("online_test", mapa("testId", ot.testId(), "deo", deo));
        }
    }

    // ---------------------------------------------------------------- pomoćno

    /** Poziv koji uspeva; tekst odgovora ne sme nositi lične podatke Ane ni id render SVG-a. */
    JsonNode uspeh(String alat, Map<String, Object> argumenti) {
        JsonNode r = mcp.pozovi(alat, argumenti);
        assertFalse(McpTestKlijent.greska(r), alat + ": " + r);
        String tekst = McpTestKlijent.tekst(r);
        for (String zabranjeno : licni) {
            assertFalse(tekst.contains(zabranjeno), alat + ": lični podatak u " + tekst);
        }
        for (String kljuc : List.of("email", "brojTelefona", "datumRodjenja", "opstina", "token")) {
            assertFalse(tekst.contains("\"" + kljuc + "\""), alat + ": ključ " + kljuc + " u " + tekst);
        }
        for (String svg : svgovi) {
            assertFalse(tekst.contains(svg), alat + ": id SVG-a u " + tekst);
        }
        return McpTestKlijent.json(r);
    }

    String greska(String alat, Map<String, Object> argumenti) {
        JsonNode r = mcp.pozovi(alat, argumenti);
        assertTrue(McpTestKlijent.greska(r), alat + ": " + r);
        return McpTestKlijent.tekst(r);
    }

    static JsonNode student(JsonNode studenti, long id) {
        for (JsonNode s : studenti) {
            if (s.path("studentId").asLong() == id) return s;
        }
        throw new AssertionError("nema studenta " + id + " u " + studenti);
    }

    static JsonNode polaganje(JsonNode test, long studentId) {
        for (JsonNode p : test.path("polaganja")) {
            if (p.path("student").path("id").asLong() == studentId) return p;
        }
        throw new AssertionError("nema polaganja " + studentId + " u " + test);
    }

    /** List TEST banke sa dve aktivne varijante (sa render SVG-ovima) i šablon sa jednom stavkom iz njega. */
    long sablonSaBankom() {
        long koren = grupaZadataka(null, "Koren", "[]");
        long list = grupaZadataka(koren, "Sabiranje", SEMA);
        for (int n = 1; n <= 2; n++) varijanta(list, n);
        return sabloni.kreiraj(new SablonCmd(predmet, tip, "Šablon " + oznaka, null, 45, RezimTesta.POJEDINACNO, 1, 5,
                List.of(new StavkaSablonaCmd("Zadatak 1", 10, 1, List.of(2), false, false, List.of(list))), null, null, null)).id();
    }

    long grupaZadataka(Long roditelj, String naziv, String polja) {
        Map<String, Object> red = new HashMap<>();
        red.put("predmet_id", predmet);
        red.put("roditelj_id", roditelj);
        red.put("namena", "TEST");
        red.put("naziv", naziv);
        red.put("rb", 1);
        red.put("tezina", roditelj == null ? null : 3);
        red.put("polja", polja);
        red.put("izvor", "RUCNO");
        red.put("kreirano", LocalDateTime.now());
        red.put("izmenjeno", LocalDateTime.now());
        return insert("grupe_zadataka", red);
    }

    void varijanta(long g, int n) {
        String svg = UUID.randomUUID().toString();
        String resenje = UUID.randomUUID().toString();
        for (String id : List.of(svg, resenje)) {
            jdbc.update("insert into mediji (id, naziv, mime, velicina, vrsta, kreirano) "
                    + "values (?, 'render.svg', 'image/svg+xml', 10, 'RENDER_SVG', now(6))", id);
            svgovi.add(id);
        }
        Map<String, Object> red = new HashMap<>();
        red.put("grupa_id", g);
        red.put("rb", n);
        red.put("naziv", "V" + n);
        red.put("tekst", "Koliko je " + n + " + " + n);
        red.put("odgovori", "{\"a\":{\"broj\":" + (2 * n) + "}}");
        red.put("status", "AKTIVNA");
        red.put("izvor", "RUCNO");
        red.put("ikad_odobrena", true);
        red.put("render_status", "OK");
        red.put("render_svg_id", svg);
        red.put("render_resenje_svg_id", resenje);
        red.put("kreirano", LocalDateTime.now());
        red.put("izmenjeno", LocalDateTime.now());
        red.put("nivo", 2);
        insert("varijante", red);
    }

    long insert(String tabela, Map<String, Object> red) {
        return new SimpleJdbcInsert(jdbc).withTableName(tabela).usingColumns(red.keySet().toArray(String[]::new))
                .usingGeneratedKeyColumns("id").executeAndReturnKey(red).longValue();
    }

    static String ids(List<Long> l) {
        return l.isEmpty() ? "-1" : String.join(",", l.stream().map(String::valueOf).toList());
    }

    static Map<String, Object> mapa(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
