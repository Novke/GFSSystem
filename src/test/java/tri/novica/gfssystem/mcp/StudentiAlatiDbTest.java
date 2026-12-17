package tri.novica.gfssystem.mcp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Alati za studente i grupe (spec "MCP: sve što i nastavnik" 4.1) nad pravom bazom: čitanja nikad ne nose kontakt podatke
 * ni token upisa (samo {@code student_licno}), izmena je delimična, upis i kod za diktiranje rade kroz postojeće servise.
 */
class StudentiAlatiDbTest extends McpDbTestOsnova {

    private static final String MEJL = "ana.mcp.proba@primer.rs";
    private static final String TELEFON = "+381641112233";
    private static final String DATUM = "2005-03-14";
    private static final String OPSTINA = "Kanjiža-MCP";
    private static final String TOKEN = "mcpTokenUpisa0000000000000000001";
    private static final String SERIJA = "proba-studenti";

    private final List<Long> grupe = new ArrayList<>();
    private Long grupa;
    private Long ana;
    private Long predmet;
    private Long sesija;
    private Long prijava;

    @BeforeEach
    void podaci() {
        predmet = noviPredmet("MCP studenti predmet").getId();
        grupa = novaGrupa("MCP-GD-2031", 2031);
        ana = noviStudent(grupa, "Ana", "Mcpović", "GD901", 2031);
        jdbc.update("insert into onboarding_sesije (aktivna, istice, kreirano, max_prijava, token, grupa_id) "
                + "values (1, now(6) + interval 1 day, now(6), 50, ?, ?)", TOKEN, grupa);
        sesija = jdbc.queryForObject("select id from onboarding_sesije where token = ?", Long.class, TOKEN);
        prijava = novaPrijava("Bojan", "GD902");
    }

    @AfterEach
    void ocisti() {
        for (Long g : grupe) {
            String studentiGrupe = "(select id from studenti where grupa_id = ?)";
            jdbc.update("delete from prijave where sesija_id in (select id from onboarding_sesije where grupa_id = ?)", g);
            jdbc.update("delete from onboarding_sesije where grupa_id = ?", g);
            jdbc.update("delete from kodovi_za_prijavu where student_id in " + studentiGrupe, g);
            jdbc.update("delete from beleske where student_id in " + studentiGrupe, g);
            jdbc.update("delete from studenti where grupa_id = ?", g);
            jdbc.update("delete from grupe where id = ?", g);
        }
        jdbc.update("delete from pokusaji where vrsta = 'KOD_DIKTIRAN'");
        grupe.clear();
    }

    private Long novaGrupa(String naziv, int godina) {
        jdbc.update("insert into grupe (naziv, godina_upisa) values (?, ?)", naziv, godina);
        Long id = jdbc.queryForObject("select max(id) from grupe where naziv = ?", Long.class, naziv);
        grupe.add(id);
        return id;
    }

    private Long noviStudent(Long grupaId, String ime, String prezime, String indeks, int godina) {
        jdbc.update("insert into studenti (ime, prezime, indeks, godina, grupa_id, email, broj_telefona, datum_rodjenja, "
                + "opstina, stariji) values (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)", ime, prezime, indeks, godina, grupaId, MEJL,
                TELEFON, DATUM, OPSTINA);
        return jdbc.queryForObject("select max(id) from studenti where grupa_id = ?", Long.class, grupaId);
    }

    private Long novaPrijava(String ime, String indeks) {
        jdbc.update("insert into prijave (broj_telefona, email, godina, ime, indeks, podneto, prezime, status, sesija_id, "
                + "datum_rodjenja, opstina) values (?, ?, 2031, ?, ?, now(6), 'Prijavić', 'NA_CEKANJU', ?, ?, ?)",
                TELEFON, MEJL, ime, indeks, sesija, DATUM, OPSTINA);
        return jdbc.queryForObject("select max(id) from prijave where sesija_id = ?", Long.class, sesija);
    }

    private JsonNode ok(String alat, Map<String, Object> argumenti) {
        JsonNode r = mcp.pozovi(alat, argumenti);
        assertFalse(McpTestKlijent.greska(r), () -> alat + ": " + McpTestKlijent.tekst(r));
        return r;
    }

    private static Map<String, Object> arg(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private static void bezLicnog(String alat, JsonNode r) {
        String t = McpTestKlijent.tekst(r);
        for (String tajno : List.of(MEJL, TELEFON, DATUM, OPSTINA, TOKEN)) {
            assertFalse(t.contains(tajno), () -> alat + " nosi lični podatak ili token: " + t);
        }
    }

    @Test
    void citanjaNikadNeNoseKontakteNiToken() {
        JsonNode g = ok("grupe_studenata", arg("godina", 2031));
        assertTrue(McpTestKlijent.tekst(g).contains("MCP-GD-2031"));
        bezLicnog("grupe_studenata", g);

        JsonNode spisak = ok("grupa_studenata", arg("grupaId", grupa));
        assertTrue(McpTestKlijent.tekst(spisak).contains("Mcpović"));
        bezLicnog("grupa_studenata", spisak);
        bezLicnog("grupa_studenata PREGLED", ok("grupa_studenata", arg("grupaId", grupa, "deo", "PREGLED", "predmetId", predmet)));
        bezLicnog("grupa_studenata PRISUSTVO",
                ok("grupa_studenata", arg("grupaId", grupa, "deo", "PRISUSTVO", "predmetId", predmet)));
        bezLicnog("grupa_studenata UZIVO", ok("grupa_studenata", arg("grupaId", grupa, "deo", "UZIVO", "predmetId", predmet)));

        JsonNode pretraga = ok("studenti", arg("q", "Mcpović"));
        assertEquals(ana, McpTestKlijent.json(pretraga).get("stavke").get(0).get("id").asLong());
        bezLicnog("studenti", pretraga);

        for (String deo : List.of("PREGLED", "PREDMETI", "UZIVO", "NALOG")) {
            bezLicnog("student " + deo, ok("student", arg("studentId", ana, "deo", deo)));
        }
        bezLicnog("student PREDMET", ok("student", arg("studentId", ana, "deo", "PREDMET", "predmetId", predmet)));

        bezLicnog("upisi grupe", ok("upisi", arg("grupaId", grupa)));
        JsonNode jedna = ok("upisi", arg("sesijaId", sesija));
        assertTrue(McpTestKlijent.tekst(jedna).contains("GD902"));
        bezLicnog("upisi sesije", jedna);
    }

    @Test
    void licnoDajeKontakteBeleskeIOznake() {
        jdbc.update("insert into beleske (student_id, tekst, kreirano) values (?, 'Sedi u prvom redu.', now(6))", ana);
        JsonNode l = McpTestKlijent.json(ok("student_licno", arg("studentId", ana)));
        assertEquals(MEJL, l.get("email").asString());
        assertEquals(TELEFON, l.get("brojTelefona").asString());
        assertEquals(DATUM, l.get("datumRodjenja").asString());
        assertEquals("Sedi u prvom redu.", l.get("beleske").get(0).get("tekst").asString());
        assertTrue(l.get("oznakePonasanja").isArray());
    }

    @Test
    void dodajIDelimicnaIzmena() {
        JsonNode novi = McpTestKlijent.json(ok("dodaj_studenta", arg("serija", SERIJA, "grupaId", grupa, "ime", "Ceca",
                "prezime", "Nova", "indeks", "GD 07/2031", "godina", 2031, "email", "ceca.mcp@primer.rs",
                "datumRodjenja", "2006-01-02")));
        Long id = novi.get("id").asLong();
        assertEquals("GD7", novi.get("indeks").asString());
        assertFalse(novi.has("email"));
        assertEquals("2006-01-02", jdbc.queryForObject("select datum_rodjenja from studenti where id = ?", String.class, id));

        JsonNode dupli = mcp.pozovi("dodaj_studenta", arg("serija", SERIJA, "grupaId", grupa, "ime", "Ceca",
                "prezime", "Nova", "indeks", "GD7", "godina", 2031));
        assertTrue(McpTestKlijent.greska(dupli));

        ok("izmeni_studenta", arg("serija", SERIJA, "studentId", ana, "opstina", "Senta", "stariji", true));
        Map<String, Object> red = jdbc.queryForMap("select ime, email, broj_telefona, datum_rodjenja, opstina, stariji, "
                + "grupa_id from studenti where id = ?", ana);
        assertEquals("Ana", red.get("ime"));
        assertEquals(MEJL, red.get("email"));
        assertEquals(TELEFON, red.get("broj_telefona"));
        assertEquals("Senta", red.get("opstina"));
        assertEquals(true, red.get("stariji"));
        assertEquals(grupa, ((Number) red.get("grupa_id")).longValue());

        ok("izmeni_studenta", arg("serija", SERIJA, "studentId", ana, "email", "", "datumRodjenja", ""));
        assertNull(jdbc.queryForObject("select email from studenti where id = ?", String.class, ana));
        assertNull(jdbc.queryForObject("select datum_rodjenja from studenti where id = ?", String.class, ana));

        JsonNode los = mcp.pozovi("izmeni_studenta", arg("serija", SERIJA, "studentId", ana, "datumRodjenja", "14.3.2005"));
        assertTrue(McpTestKlijent.tekst(los).contains("datumRodjenja"));
    }

    /**
     * Vokativ za pozdrav: {@code dodaj_studenta} ga prima, {@code student} i {@code studenti} ga vraćaju sirov
     * ({@code null} kad nije upisan), {@code izmeni_studenta} bez njega ga ostavlja, a prazan tekst ga briše.
     */
    @Test
    void vokativKrozAlate() {
        Long id = McpTestKlijent.json(ok("dodaj_studenta", arg("serija", SERIJA, "grupaId", grupa, "ime", "Ivan",
                "prezime", "Vokativić", "indeks", "GD908", "godina", 2031, "vokativ", " Ivane "))).get("id").asLong();
        assertEquals("Ivane", jdbc.queryForObject("select vokativ from studenti where id = ?", String.class, id));
        assertEquals("Ivane", McpTestKlijent.json(ok("student", arg("studentId", id))).get("vokativ").asString());
        assertEquals("Ivane", McpTestKlijent.json(ok("studenti", arg("q", "Vokativić"))).get("stavke").get(0)
                .get("vokativ").asString());
        assertTrue(McpTestKlijent.json(ok("student", arg("studentId", ana))).get("vokativ").isNull());

        ok("izmeni_studenta", arg("serija", SERIJA, "studentId", id, "opstina", "Senta"));
        assertEquals("Ivane", jdbc.queryForObject("select vokativ from studenti where id = ?", String.class, id));
        ok("izmeni_studenta", arg("serija", SERIJA, "studentId", ana, "vokativ", "Ano"));
        assertEquals("Ano", jdbc.queryForObject("select vokativ from studenti where id = ?", String.class, ana));
        ok("izmeni_studenta", arg("serija", SERIJA, "studentId", id, "vokativ", ""));
        assertNull(jdbc.queryForObject("select vokativ from studenti where id = ?", String.class, id));

        JsonNode dug = mcp.pozovi("izmeni_studenta", arg("serija", SERIJA, "studentId", ana,
                "vokativ", "a".repeat(41)));
        String poruka = McpTestKlijent.tekst(dug);
        assertTrue(McpTestKlijent.greska(dug) && poruka.contains("Vokativ može imati najviše 40 znakova."), poruka);
    }

    @Test
    void beleskaIWaLink() {
        Long b = McpTestKlijent.json(ok("beleska_o_studentu", arg("serija", SERIJA, "studentId", ana, "tekst", "Prva.")))
                .get("id").asLong();
        ok("beleska_o_studentu", arg("serija", SERIJA, "id", b, "tekst", "Druga."));
        assertEquals("Druga.", jdbc.queryForObject("select tekst from beleske where id = ?", String.class, b));
        ok("beleska_o_studentu", arg("serija", SERIJA, "id", b, "obrisi", true));
        assertEquals(0, jdbc.queryForObject("select count(*) from beleske where id = ?", Integer.class, b));

        ok("wa_link_grupe", arg("serija", SERIJA, "grupaId", grupa, "waLink", "chat.whatsapp.com/AbCdEfGhIj12345"));
        assertEquals("https://chat.whatsapp.com/AbCdEfGhIj12345",
                jdbc.queryForObject("select wa_link from grupe where id = ?", String.class, grupa));
        ok("wa_link_grupe", arg("serija", SERIJA, "grupaId", grupa));
        assertNull(jdbc.queryForObject("select wa_link from grupe where id = ?", String.class, grupa));
    }

    @Test
    void odlukaOUpisuPraviStudentaIOdbija() {
        Long druga = novaPrijava("Vesna", "GD903");
        JsonNode r = ok("odluci_o_upisu", arg("serija", SERIJA, "sesijaId", sesija, "odluka", "PRIHVATI", "prijavaId", prijava));
        bezLicnog("odluci_o_upisu", r);
        assertEquals(1, jdbc.queryForObject("select count(*) from studenti where grupa_id = ? and indeks = 'GD902'",
                Integer.class, grupa));
        ok("odluci_o_upisu", arg("serija", SERIJA, "sesijaId", sesija, "odluka", "ODBIJ", "prijavaId", druga,
                "napomena", "Već upisan."));
        assertEquals("ODBIJENA", jdbc.queryForObject("select status from prijave where id = ?", String.class, druga));
        assertTrue(McpTestKlijent.greska(mcp.pozovi("odluci_o_upisu", arg("serija", SERIJA, "sesijaId", sesija,
                "odluka", "PRIHVATI"))));
    }

    @Test
    void kodZaDiktiranjeINalog() {
        JsonNode k = McpTestKlijent.json(ok("kod_za_diktiranje", arg("serija", SERIJA, "studentId", ana)));
        assertTrue(k.get("kod").asString().matches("\\d{6}"));
        assertEquals("GD901", k.get("indeks").asString());
        assertEquals("NASTAVNIK", jdbc.queryForObject("select nacin from kodovi_za_prijavu where student_id = ? "
                + "order by id desc limit 1", String.class, ana));

        JsonNode o = McpTestKlijent.json(ok("nalog_studenta", arg("serija", SERIJA, "studentId", ana,
                "radnja", "OPOZOVI_UREDJAJE")));
        assertEquals(0, o.get("opozvano").asInt());
        assertTrue(McpTestKlijent.greska(mcp.pozovi("kod_za_diktiranje", arg("serija", SERIJA, "studentId", 999_999_999L))));
    }

    /**
     * {@code POSALJI_DOBRODOSLICU} stiže do {@code DobrodosliceServis} kroz {@code StudentNalogServis}: ovaj kontekst nema
     * SMTP, pa je to poruka 503 (uspeh sa maskom i rokom pokrivaju {@code McpStudentiNalogTest} i {@code DobrodoslicaRestIT});
     * nepostojeći student je 404 pre toga. Ništa se ne upisuje.
     */
    @Test
    void dobrodoslicaKrozAlat() {
        JsonNode r = mcp.pozovi("nalog_studenta", arg("serija", SERIJA, "studentId", ana, "radnja", "POSALJI_DOBRODOSLICU"));
        assertTrue(McpTestKlijent.greska(r));
        assertTrue(McpTestKlijent.tekst(r).contains("Slanje mejla trenutno ne radi."), McpTestKlijent.tekst(r));
        JsonNode nema = mcp.pozovi("nalog_studenta", arg("serija", SERIJA, "studentId", 999_999_999L,
                "radnja", "POSALJI_DOBRODOSLICU"));
        assertTrue(McpTestKlijent.tekst(nema).contains("Ne postoji."), McpTestKlijent.tekst(nema));
        assertTrue(McpTestKlijent.greska(mcp.pozovi("nalog_studenta", arg("serija", SERIJA, "studentId", ana,
                "radnja", "NEPOSTOJECA"))));
        assertEquals(0, jdbc.queryForObject("select count(*) from pozivi_studenata where student_id = ?", Integer.class, ana));
    }

    @Test
    void upisBezSerijeNeRadiNista() {
        JsonNode r = mcp.pozovi("kod_za_diktiranje", arg("serija", "X", "studentId", ana));
        assertTrue(McpTestKlijent.tekst(r).contains("Serija"));
        assertEquals(0, jdbc.queryForObject("select count(*) from kodovi_za_prijavu where student_id = ?", Integer.class, ana));
    }
}
