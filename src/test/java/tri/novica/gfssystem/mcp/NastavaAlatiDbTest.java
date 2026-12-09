package tri.novica.gfssystem.mcp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tri.novica.gfssystem.dto.uzivo.CreatePrezentacijaCmd;
import tri.novica.gfssystem.service.cas.CasPodaci;
import tri.novica.gfssystem.service.uzivo.PrezentacijaService;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Alati nastave kroz pravi {@code /mcp} (spec "MCP: sve što i nastavnik" 4.2): predavanja i aktivnosti, raspored i termini,
 * pregled, obaveštenja, pretraga, vežbanje i izvođenje. Proverava i lične podatke: nijedan odgovor nema mejl ni telefon
 * studenta, {@code termini} bez {@code razlozi} nema razlog najave, a obaveštenje nema IP adresu.
 */
class NastavaAlatiDbTest extends McpDbTestOsnova {

    static final AtomicInteger KOD = new AtomicInteger((int) (Math.random() * 400_000) + 500_000);
    static final String MEJL = "tajna.adresa@example.com";
    static final String TELEFON = "+381641234567";
    static final String RAZLOG = "Razlog-koji-se-ne-vidi";
    static final String IP = "10.77.66.55";
    /** Ponedeljak daleko u budućnosti, da se termini ne sudare sa drugim podacima. */
    static final LocalDate PONEDELJAK = LocalDate.of(2031, 3, 3);

    @Autowired PrezentacijaService prezentacijaService;

    CasPodaci d;
    Long grupa;
    Long student;
    Long drugi;
    Long predavanje;
    String serija;
    final List<Long> rasporedi = new ArrayList<>();
    final List<Long> obavestenja = new ArrayList<>();

    @BeforeEach
    void setUp() {
        d = new CasPodaci(jdbc);
        grupa = d.grupa(2026);
        student = d.student(grupa, "Ana");
        drugi = d.student(grupa, "Bora");
        jdbc.update("update studenti set email = ?, broj_telefona = ? where id in (?, ?)", MEJL, TELEFON, student, drugi);
        predavanje = d.predavanje(grupa, LocalDate.now());
        serija = "nastava-" + UUID.randomUUID().toString().substring(0, 8);
    }

    @AfterEach
    void ocisti() {
        obavestenja.forEach(id -> jdbc.update("delete from obavestenja where id = ?", id));
        rasporedi.forEach(id -> jdbc.update("delete from rasporedi where id = ?", id));
        jdbc.update("delete from studentska_obavestenja where student_id in (?, ?)", student, drugi);
        jdbc.update("delete from otvorene_teme where grupa_id = ?", grupa);
        jdbc.update("update grupe_zadataka set roditelj_id = null where predmet_id = ?", d.predmetId);
        jdbc.update("delete from grupe_zadataka where predmet_id = ?", d.predmetId);
        // predavanja koja je napravio zapocni_predavanje (CasPodaci briše samo svoja), posle izvođenja koja ih vezuju
        jdbc.update("update izvodjenja set status = 'ZAVRSENO', aktivan_kod = null where prezentacija_id in "
                + "(select id from prezentacije where predmet_id = ?)", d.predmetId);
        jdbc.update("delete from izvodjenja where prezentacija_id in (select id from prezentacije where predmet_id = ?)",
                d.predmetId);
        List<Long> svaPredavanja = jdbc.queryForList("select id from predavanja where grupa_id = ? and id <> ?", Long.class,
                grupa, predavanje);
        for (Long id : svaPredavanja) {
            jdbc.update("delete from aktivnosti where predavanje_id = ?", id);
            jdbc.update("delete from predavanja where id = ?", id);
        }
        d.obrisi();
    }

    static Map<String, Object> mapa(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    /** Uspešan poziv; tekst svakog odgovora (čitanja i upisa) bez testnog mejla i telefona studenta. */
    JsonNode uspeh(String alat, Map<String, Object> argumenti) {
        JsonNode r = mcp.pozovi(alat, argumenti);
        assertFalse(McpTestKlijent.greska(r), r.toString());
        String tekst = McpTestKlijent.tekst(r);
        assertFalse(tekst.contains(MEJL), alat + ": " + tekst);
        assertFalse(tekst.contains(TELEFON), alat + ": " + tekst);
        for (String polje : List.of("\"email\"", "\"brojTelefona\"", "\"datumRodjenja\"", "\"opstina\"", "\"token\"")) {
            assertFalse(tekst.contains(polje), alat + " nosi " + polje + ": " + tekst);
        }
        return McpTestKlijent.json(r);
    }

    String greska(String alat, Map<String, Object> argumenti) {
        JsonNode r = mcp.pozovi(alat, argumenti);
        assertTrue(McpTestKlijent.greska(r), r.toString());
        return McpTestKlijent.tekst(r);
    }

    static void bezLicnih(JsonNode json) {
        String s = json.toString();
        assertFalse(s.contains(MEJL), s);
        assertFalse(s.contains(TELEFON), s);
    }

    // ---------------------------------------------------------------- predavanja

    @Test
    void predavanjaIDetaljiBezMejlaITelefona() {
        d.aktivnost(predavanje, student, "PRISUSTVO");

        JsonNode lista = uspeh("predavanja", mapa("predmetId", d.predmetId, "grupaId", grupa));
        assertEquals(1, lista.path("ukupno").asInt());
        assertEquals(predavanje, lista.path("stavke").get(0).path("id").asLong());

        JsonNode det = uspeh("predavanje", mapa("predavanjeId", predavanje));
        assertEquals(predavanje, det.path("id").asLong());
        assertEquals(1, det.path("aktivnosti").size());
        assertEquals("Ana", det.path("aktivnosti").get(0).path("student").path("ime").asString());
        bezLicnih(det);

        JsonNode rang = uspeh("predavanje", mapa("predavanjeId", predavanje, "deo", "RANG"));
        assertEquals(predavanje, rang.path("predavanjeId").asLong());
    }

    @Test
    void zapocniIZavrsiPredavanje() {
        JsonNode p = uspeh("zapocni_predavanje", mapa("serija", serija, "predmetId", d.predmetId, "grupaId", grupa));
        long id = p.path("id").asLong();
        assertNotEquals(predavanje, id);
        assertFalse(p.path("zavrseno").asBoolean());

        JsonNode z = uspeh("zavrsi_predavanje", mapa("serija", serija, "predavanjeId", id));
        assertTrue(z.path("zavrseno").asBoolean());
        assertEquals(1, jdbc.queryForObject("select zavrseno from predavanja where id = ?", Integer.class, id));
    }

    @Test
    void aktivnostKaoPlocicaUAplikaciji() {
        // zvezdica odsutnom: prvo prisustvo, pa zadatak sa zvezdicom
        uspeh("aktivnost_na_predavanju", mapa("serija", serija, "predavanjeId", predavanje, "studentId", student,
                "vrsta", "ZVEZDICA"));
        assertEquals(List.of("SA_ZVEZDICOM"), d.aktivnosti(predavanje, student));

        assertEquals("Student nema zadatak na ovom predavanju.", greska("aktivnost_na_predavanju", mapa("serija", serija,
                "predavanjeId", predavanje, "studentId", student, "vrsta", "ZADATAK", "ukloni", true)));
        assertEquals(List.of("SA_ZVEZDICOM"), d.aktivnosti(predavanje, student));

        JsonNode det = uspeh("aktivnost_na_predavanju", mapa("serija", serija, "predavanjeId", predavanje,
                "studentId", student, "vrsta", "ZVEZDICA", "ukloni", true));
        assertEquals(List.of("PRISUSTVO"), d.aktivnosti(predavanje, student));
        bezLicnih(det);

        uspeh("aktivnost_na_predavanju", mapa("serija", serija, "predavanjeId", predavanje, "studentId", student,
                "vrsta", "PRISUSTVO", "ukloni", true));
        assertEquals(List.of(), d.aktivnosti(predavanje, student));

        uspeh("aktivnost_na_predavanju", mapa("serija", serija, "predavanjeId", predavanje, "studentId", drugi,
                "vrsta", "ZADATAK"));
        assertEquals(List.of("ZADATAK"), d.aktivnosti(predavanje, drugi));
    }

    // ---------------------------------------------------------------- raspored i termini

    Map<String, Object> raspored(String naziv) {
        return mapa("naziv", naziv, "vaziOd", PONEDELJAK.toString(), "vaziDo", PONEDELJAK.plusDays(27).toString(),
                "pragNajava", 5, "stavke", List.of(mapa("predmetId", d.predmetId, "grupaId", grupa, "dan", 1,
                        "pocetak", "10:00", "kraj", "12:00")));
    }

    @Test
    void rasporedTerminiIRazloziSamoNaZahtev() {
        JsonNode r = uspeh("sacuvaj_raspored", mapa("serija", serija, "raspored", raspored("Raspored " + d.oznaka)));
        long rasporedId = r.path("id").asLong();
        rasporedi.add(rasporedId);
        long stavkaId = r.path("stavke").get(0).path("id").asLong();

        // izmena celog perioda: novi naziv, stavka zadržava id
        Map<String, Object> izmena = raspored("Izmenjen " + d.oznaka);
        @SuppressWarnings("unchecked")
        Map<String, Object> stavka = (Map<String, Object>) ((List<?>) izmena.get("stavke")).get(0);
        stavka.put("id", stavkaId);
        JsonNode r2 = uspeh("sacuvaj_raspored", mapa("serija", serija, "id", rasporedId, "raspored", izmena));
        assertEquals("Izmenjen " + d.oznaka, r2.path("naziv").asString());
        assertEquals(stavkaId, r2.path("stavke").get(0).path("id").asLong());

        assertTrue(uspeh("rasporedi", mapa()).toString().contains("Izmenjen " + d.oznaka));
        assertEquals(rasporedId, uspeh("rasporedi", mapa("id", rasporedId)).path("id").asLong());

        jdbc.update("insert into najave_odsustva (stavka_id, datum, student_id, razlog, vreme) values (?, ?, ?, ?, now(6))",
                stavkaId, PONEDELJAK, student, RAZLOG);

        JsonNode bez = uspeh("termini", mapa("od", PONEDELJAK.toString(), "dana", 7));
        JsonNode termin = mojTermin(bez, stavkaId);
        assertEquals(1, termin.path("najave").size());
        assertEquals("Ana", termin.path("najave").get(0).path("ime").asString());
        assertFalse(bez.toString().contains(RAZLOG), bez.toString());
        bezLicnih(bez);

        JsonNode sa = uspeh("termini", mapa("od", PONEDELJAK.toString(), "dana", 7, "razlozi", true));
        assertEquals(RAZLOG, mojTermin(sa, stavkaId).path("najave").get(0).path("razlog").asString());
        bezLicnih(sa);

        assertEquals("Neispravan parametar: od (datum, npr. 2026-12-08).",
                greska("termini", mapa("od", "sutra")));
    }

    @Test
    void promeniTerminOtkazujeIVraca() {
        JsonNode r = uspeh("sacuvaj_raspored", mapa("serija", serija, "raspored", raspored("Termini " + d.oznaka)));
        rasporedi.add(r.path("id").asLong());
        long stavkaId = r.path("stavke").get(0).path("id").asLong();
        jdbc.update("insert into najave_odsustva (stavka_id, datum, student_id, razlog, vreme) values (?, ?, ?, ?, now(6))",
                stavkaId, PONEDELJAK, student, RAZLOG);

        JsonNode o = uspeh("promeni_termin", mapa("serija", serija, "radnja", "OTKAZI", "stavkaId", stavkaId,
                "datum", PONEDELJAK.toString(), "napomena", "Bolovanje", "posaljiMejl", false));
        assertTrue(o.path("termin").path("otkazan").asBoolean());
        assertFalse(o.toString().contains(RAZLOG), o.toString());
        bezLicnih(o);
        assertEquals(1, jdbc.queryForObject("select count(*) from otkazani_termini where stavka_id = ? and datum = ?",
                Integer.class, stavkaId, PONEDELJAK));

        uspeh("promeni_termin", mapa("serija", serija, "radnja", "VRATI", "stavkaId", stavkaId,
                "datum", PONEDELJAK.toString(), "posaljiMejl", false));
        assertEquals(0, jdbc.queryForObject("select count(*) from otkazani_termini where stavka_id = ?",
                Integer.class, stavkaId));
    }

    static JsonNode mojTermin(JsonNode strana, long stavkaId) {
        for (JsonNode t : strana.path("stavke")) {
            if (t.path("stavkaId").asLong() == stavkaId) {
                return t;
            }
        }
        fail("Nema termina stavke " + stavkaId + ": " + strana);
        return null;
    }

    // ---------------------------------------------------------------- pregled, pretraga, obaveštenja

    @Test
    void pregledPretragaIObavestenjeBezIp() {
        JsonNode tabla = uspeh("pregled_nastave", mapa());
        assertTrue(tabla.isObject(), tabla.toString());

        jdbc.update("insert into obavestenja (vrsta, student_id, podaci, kreirano) values ('NE_STIZE_KOD', ?, ?, now(3))",
                student, "{\"indeks\":\"X1\",\"imaMejl\":true,\"ip\":\"" + IP + "\",\"uredjaj\":\"NEPOZNAT\"}");
        Long id = jdbc.queryForObject("select max(id) from obavestenja where student_id = ?", Long.class, student);
        obavestenja.add(id);

        JsonNode lista = uspeh("pregled_nastave", mapa("deo", "OBAVESTENJA"));
        assertTrue(lista.toString().contains("\"id\":" + id), lista.toString());
        assertFalse(lista.toString().contains(IP), lista.toString());

        JsonNode o = uspeh("obavestenje", mapa("serija", serija, "id", id, "radnja", "RESENO"));
        assertEquals("RESENO", o.path("radnja").asString());
        assertNotNull(jdbc.queryForObject("select reseno from obavestenja where id = ?", Object.class, id));
        uspeh("obavestenje", mapa("serija", serija, "id", id, "radnja", "PROCITANO"));

        JsonNode p = uspeh("pretraga_aplikacije", mapa("q", "C" + d.oznaka));
        assertTrue(p.path("studenti").size() >= 1, p.toString());
        bezLicnih(p);
    }

    // ---------------------------------------------------------------- vežbanje i izvođenje

    @Test
    void vezbanjeOtvaranjeIStatistika() {
        jdbc.update("insert into grupe_zadataka (predmet_id, namena, naziv, rb, tezina, polja, kreirano, izmenjeno) "
                + "values (?, 'PREDAVANJE', 'Konverzije', 1, 2, '[]', now(6), now(6))", d.predmetId);
        Long tema = jdbc.queryForObject("select id from grupe_zadataka where predmet_id = ?", Long.class, d.predmetId);

        assertTrue(greska("vezbanje", mapa()).startsWith("Pošalji tačno jedno"));
        assertTrue(greska("vezbanje", mapa("predmetId", d.predmetId, "grupaZadatakaId", tema)).startsWith("Pošalji tačno"));

        uspeh("otvori_za_vezbanje", mapa("serija", serija, "grupaZadatakaId", tema, "grupaStudenataId", grupa,
                "otvori", true));
        assertEquals(1, jdbc.queryForObject("select count(*) from otvorene_teme where grupa_id = ? and grupa_zadataka_id = ?",
                Integer.class, grupa, tema));
        JsonNode stanje = uspeh("vezbanje", mapa("grupaZadatakaId", tema));
        assertTrue(stanje.toString().contains("OTVORENO"), stanje.toString());

        uspeh("otvori_za_vezbanje", mapa("serija", serija, "grupaZadatakaId", tema, "grupaStudenataId", grupa,
                "otvori", false));
        assertEquals(0, jdbc.queryForObject("select count(*) from otvorene_teme where grupa_id = ?", Integer.class, grupa));

        JsonNode stat = uspeh("vezbanje", mapa("predmetId", d.predmetId, "grupaId", grupa, "od", "2026-01-01"));
        assertTrue(stat.isArray(), stat.toString());
    }

    @Test
    void izvodjenjeRezultatiIRang() {
        Long prezentacija = prezentacijaService.kreiraj(new CreatePrezentacijaCmd(d.predmetId, "Vežbe 1", null, null)).id();
        String kod = String.valueOf(KOD.incrementAndGet());
        jdbc.update("""
                insert into izvodjenja (prezentacija_id, predavanje_id, kod, aktivan_kod, cuvanje, status, pocetak, prikaz,
                  korak, rezultati_prikazani, tacan_prikazan, rang_lista_prikazana, ekran, qr_prikazan, telefon_prikaz,
                  detalji_dozvoljeni, takmicenje, verzija)
                values (?, ?, ?, null, 1, 'ZAVRSENO', now(6), 'PRIJAVA', 0, 0, 0, 0, 'NORMALAN', 0, 'DUGMAD', 1, 0, 1)""",
                prezentacija, predavanje, kod);
        Long izvodjenje = jdbc.queryForObject("select id from izvodjenja where kod = ?", Long.class, kod);

        JsonNode rez = uspeh("izvodjenje", mapa("izvodjenjeId", izvodjenje));
        assertEquals(izvodjenje, rez.path("izvodjenje").path("id").asLong());
        assertEquals(1, rez.path("pitanja").path("strana").asInt());
        assertEquals(0, rez.path("pitanja").path("ukupno").asInt());

        JsonNode rang = uspeh("izvodjenje", mapa("izvodjenjeId", izvodjenje, "deo", "RANG"));
        assertTrue(rang.isArray(), rang.toString());

        assertEquals("Neispravan parametar: strana.", greska("izvodjenje", mapa("izvodjenjeId", izvodjenje, "strana", 0)));
    }
}
