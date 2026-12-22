package tri.novica.gfssystem.mcp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tri.novica.gfssystem.service.cas.CasPodaci;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Alati zakazivanja ispita kroz pravi {@code /mcp}: ceo tok do objave rasporeda, bez kontakata studenata u odgovorima. */
class IspitiAlatiDbTest extends McpDbTestOsnova {

    static final String SERIJA = "ispit-proba";
    static final String MEJL = "tajna.adresa@example.com";

    CasPodaci d;
    Long grupa, ana, bora, tip;

    @BeforeEach
    void setUp() {
        d = new CasPodaci(jdbc);
        grupa = d.grupa(2026);
        ana = d.student(grupa, "Ana");
        bora = d.student(grupa, "Bora");
        jdbc.update("update studenti set email = ? where id in (?, ?)", MEJL, ana, bora);
        jdbc.update("insert into tipovi_testa (naziv, predmet_id, aktivan) values ('Zadaci', ?, 1)", d.predmetId);
        tip = jdbc.queryForObject("select id from tipovi_testa where predmet_id = ?", Long.class, d.predmetId);
    }

    @AfterEach
    void ocisti() {
        jdbc.update("delete from studentska_obavestenja where student_id in (?, ?)", ana, bora);
        jdbc.update("delete from ispiti where predmet_id = ?", d.predmetId);
        jdbc.update("delete from tipovi_testa where predmet_id = ?", d.predmetId);
        d.obrisi();
    }

    JsonNode uspeh(String alat, Map<String, Object> argumenti) {
        JsonNode r = mcp.pozovi(alat, argumenti);
        assertFalse(McpTestKlijent.greska(r), r.toString());
        assertFalse(McpTestKlijent.tekst(r).contains(MEJL), alat);
        return McpTestKlijent.json(r);
    }

    Map<String, Object> ispit(String naziv) {
        return Map.of("predmetId", d.predmetId, "grupaId", grupa, "naziv", naziv, "datum", "2032-05-12", "prijava", false,
                "testovi", List.of(Map.of("tipTestaId", tip)),
                "smene", List.of(Map.of("pocetak", "10:10"), Map.of("pocetak", "11:40")));
    }

    @Test
    void odNacrtaDoObjaveRasporeda() {
        JsonNode nov = uspeh("sacuvaj_ispit", Map.of("serija", SERIJA, "ispit", ispit("Kolokvijum")));
        long id = nov.path("id").asLong();
        assertEquals("NACRT", nov.path("stanje").asString());
        assertEquals(id, uspeh("ispiti", Map.of("predmetId", d.predmetId)).get(0).path("id").asLong());

        assertEquals("NAJAVLJEN", uspeh("najavi_ispit", Map.of("serija", SERIJA, "ispitId", id, "posaljiMejl", false))
                .path("stanje").asString());
        uspeh("rasporedi_ispit", Map.of("serija", SERIJA, "ispitId", id));
        JsonNode sa = uspeh("ispiti", Map.of("ispitId", id));
        assertEquals(2, sa.path("studenti").size());
        long druga = sa.path("ispit").path("smene").get(1).path("id").asLong();
        long test = sa.path("ispit").path("testovi").get(0).path("id").asLong();
        uspeh("premesti_na_ispitu", Map.of("serija", SERIJA, "ispitId", id, "studentId", ana, "smenaId", druga, "posaljiMejl", false));
        JsonNode posle = uspeh("premesti_na_ispitu", Map.of("serija", SERIJA, "ispitId", id, "studentId", ana,
                "testIds", List.of(test), "posaljiMejl", false));
        for (JsonNode s : posle.path("studenti")) {
            if (s.path("studentId").asLong() == ana) assertEquals(druga, s.path("smenaId").asLong(), "bez smenaId smena ostaje");
        }
        uspeh("objavi_raspored_ispita", Map.of("serija", SERIJA, "ispitId", id, "posaljiMejl", false));
        assertEquals("RASPORED_OBJAVLJEN", uspeh("ispiti", Map.of("ispitId", id)).path("ispit").path("stanje").asString());
    }

    @Test
    void neispravniArgumenti() {
        JsonNode bezNaziva = mcp.pozovi("sacuvaj_ispit", Map.of("serija", SERIJA, "ispit", ispit(" ")));
        assertTrue(McpTestKlijent.greska(bezNaziva));
        assertEquals("Naziv ispita je obavezan (do 80 znakova).", McpTestKlijent.tekst(bezNaziva));
        assertTrue(McpTestKlijent.greska(mcp.pozovi("premesti_na_ispitu", Map.of("serija", SERIJA, "ispitId", 1, "studentId", ana))));
        assertTrue(McpTestKlijent.greska(mcp.pozovi("ispiti", Map.of("ispitId", 999_999_999))));
        assertEquals(0, jdbc.queryForObject("select count(*) from ispiti where predmet_id = ?", Integer.class, d.predmetId));
    }
}
