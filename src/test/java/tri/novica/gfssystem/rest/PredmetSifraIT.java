package tri.novica.gfssystem.rest;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.security.PrijavaTestUtil;
import tri.novica.gfssystem.service.prijava.NastavnikSesijaServis;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Šifra predmeta kroz ceo bezbednosni lanac nad pravom MySQL bazom (spec {@code 2026-12-07-sifra-predmeta-student-design.md}):
 * obavezna pri pravljenju, kanonska (velika slova), jedinstvena (409), rezervisane i loš oblik 400, {@code PATCH} menja,
 * ista šifra 200 bez izmene, nepoznat predmet 404, višak polja 400, bez nastavničke sesije 401.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PredmetSifraIT {

    @Autowired MockMvc mvc;
    @Autowired NastavnikSesijaServis nastavnici;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;

    RequestPostProcessor nastavnik;
    final List<Long> napravljeni = new ArrayList<>();

    @BeforeEach
    void setUp() {
        nastavnik = PrijavaTestUtil.kaoNastavnik(PrijavaTestUtil.nastavnickiKolacic(nastavnici));
    }

    @AfterEach
    void ocisti() {
        for (Long id : napravljeni) {
            jdbc.update("delete from predmeti where id = ?", id);
        }
    }

    /** Šifra koja se ne sudara sa drugim testovima: {@code ZT} + 4 cifre. */
    static String slucajnaSifra() {
        return "ZT" + ThreadLocalRandom.current().nextInt(1000, 10000);
    }

    long napravi(String naziv, String sifra) throws Exception {
        String telo = mvc.perform(post("/predmeti").with(nastavnik).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"naziv\":\"" + naziv + "\",\"sifra\":\"" + sifra + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode n = json.readTree(telo);
        long id = n.get("id").asLong();
        napravljeni.add(id);
        return id;
    }

    @Test
    void pravljenjeCuvaKanonskuSifru() throws Exception {
        String sifra = slucajnaSifra();
        long id = napravi("Predmet šifre", " " + sifra.toLowerCase() + " ");
        mvc.perform(get("/predmeti/" + id).with(nastavnik))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sifra", is(sifra)))
                .andExpect(jsonPath("$.naziv", is("Predmet šifre")));
    }

    @Test
    void pravljenjeBezSifreIliSaLosomJe400() throws Exception {
        mvc.perform(post("/predmeti").with(nastavnik).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"naziv\":\"Bez šifre\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason", is("Šifra je obavezna.")));
        mvc.perform(post("/predmeti").with(nastavnik).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"naziv\":\"Loša\",\"sifra\":\"UU PR\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason", is("Šifra ima 2 do 6 znakova: slova A-Z i cifre, bar jedno slovo.")));
        mvc.perform(post("/predmeti").with(nastavnik).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"naziv\":\"Rezervisana\",\"sifra\":\"cas\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason", is("Šifra CAS je rezervisana.")));
    }

    @Test
    void zauzetaSifraJe409() throws Exception {
        String sifra = slucajnaSifra();
        napravi("Prvi", sifra);
        mvc.perform(post("/predmeti").with(nastavnik).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"naziv\":\"Drugi\",\"sifra\":\"" + sifra.toLowerCase() + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason", is("Šifra " + sifra + " je zauzeta.")));
    }

    @Test
    void patchMenjaSifru() throws Exception {
        String prva = slucajnaSifra();
        String druga = prva.replace("ZT", "ZU");
        long id = napravi("Menja se", prva);

        mvc.perform(patch("/predmeti/" + id + "/sifra").with(nastavnik).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sifra\":\"" + druga.toLowerCase() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sifra", is(druga)));
        // Ista šifra: 200 bez izmene.
        mvc.perform(patch("/predmeti/" + id + "/sifra").with(nastavnik).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sifra\":\"" + druga + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sifra", is(druga)));
        // Stara šifra je opet slobodna.
        napravi("Uzima staru", prva);
    }

    @Test
    void patchGreske() throws Exception {
        String a = slucajnaSifra();
        String b = a.replace("ZT", "ZV");
        long idA = napravi("A", a);
        napravi("B", b);

        mvc.perform(patch("/predmeti/" + idA + "/sifra").with(nastavnik).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sifra\":\"" + b + "\"}"))
                .andExpect(status().isConflict());
        mvc.perform(patch("/predmeti/" + idA + "/sifra").with(nastavnik).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sifra\":\"moodle\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason", is("Šifra MOODLE je rezervisana.")));
        mvc.perform(patch("/predmeti/" + idA + "/sifra").with(nastavnik).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sifra\":null}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/predmeti/" + idA + "/sifra").with(nastavnik).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/predmeti/" + idA + "/sifra").with(nastavnik).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sifra\":\"ABC\",\"x\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/predmeti/999999999/sifra").with(nastavnik).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sifra\":\"" + slucajnaSifra() + "\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void bezNastavnikaJe401() throws Exception {
        mvc.perform(patch("/predmeti/1/sifra").contentType(MediaType.APPLICATION_JSON)
                        .header("Origin", PrijavaTestUtil.ORIGIN)
                        .content("{\"sifra\":\"ABC\"}"))
                .andExpect(status().isUnauthorized());
    }
}
