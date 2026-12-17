package tri.novica.gfssystem.rest.prijava;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.entity.Student;
import tri.novica.gfssystem.entity.prijava.NacinPrijave;
import tri.novica.gfssystem.repository.StudentRepository;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.security.PrijavaTestUtil;
import tri.novica.gfssystem.service.mejl.LazniMejlServis;
import tri.novica.gfssystem.service.mejl.MejlPoruka;
import tri.novica.gfssystem.service.prijava.NastavnikSesijaServis;
import tri.novica.gfssystem.service.prijava.StudentskaPrijava;
import tri.novica.gfssystem.service.prijava.TestStudenti;
import tri.novica.gfssystem.utility.TokenGenerator;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Mejl dobrodošlice kroz ceo bezbednosni lanac nad pravom MySQL bazom, sa lažnim mejlom: nastavnikov
 * {@code POST /studenti/{id}/nalog/dobrodoslica} (ADMIN) i studentov {@code POST /public/nalog/poziv} (ANONIMNO; troši
 * jednokratan token iz linka i prijavljuje uređaj kao kod, 365 dana).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(LazniMejlServis.class)
@ExtendWith(OutputCaptureExtension.class)
class DobrodoslicaRestIT {

    static final Pattern TOKEN = Pattern.compile("/student/dobrodoslica#([A-Za-z0-9]{32})");
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String ISTEKAO = "Link je istekao ili je već iskorišćen.";

    @Autowired MockMvc mvc;
    @Autowired LazniMejlServis mejl;
    @Autowired StudentRepository studentRepository;
    @Autowired NastavnikSesijaServis nastavnici;
    @Autowired StudentskaPrijava studentskaPrijava;
    @Autowired JdbcTemplate jdbc;

    TestStudenti studenti;
    String nastavnickiKolacic;
    RequestPostProcessor nastavnik;
    final List<String> ipovi = new ArrayList<>();
    String ip;

    @BeforeEach
    void setUp() {
        mejl.ocisti();
        jdbc.update("delete from pokusaji where vrsta = 'KOD_SA_KARTICE'");
        studenti = new TestStudenti(studentRepository, jdbc);
        nastavnickiKolacic = PrijavaTestUtil.nastavnickiKolacic(nastavnici);
        nastavnik = PrijavaTestUtil.kaoNastavnik(nastavnickiKolacic);
        ip = "2001:db8:dd::" + UUID.randomUUID().toString().substring(0, 4);
        ipovi.add(ip);
    }

    @AfterEach
    void ocisti() {
        mejl.ocisti();
        studenti.obrisi();
        jdbc.update("delete from pokusaji where vrsta = 'KOD_SA_KARTICE'");
        for (String i : ipovi) {
            jdbc.update("delete from pokusaji where kljuc = ?", i);
        }
        jdbc.update("delete from nastavnicke_sesije where ip = ?", PrijavaTestUtil.IP);
    }

    // ---------------------------------------------------------------- pomoćnici

    MockHttpServletRequestBuilder posaljiDobrodoslicu(Long id) {
        return post("/studenti/{id}/nalog/dobrodoslica", id).with(nastavnik);
    }

    MockHttpServletRequestBuilder poziv(String telo) {
        return post("/public/nalog/poziv").with(req -> {
                    req.setRemoteAddr(ip);
                    return req;
                }).header(HttpHeaders.ORIGIN, PrijavaTestUtil.ORIGIN)
                .contentType(MediaType.APPLICATION_JSON).content(telo);
    }

    MockHttpServletRequestBuilder poziv(String telo, Cookie... kolacici) {
        return poziv(telo).cookie(kolacici);
    }

    static String token(String t) {
        return "{\"token\":\"" + t + "\"}";
    }

    /** Pošalje dobrodošlicu sa kartice i vrati token iz linka u mejlu. */
    String linkZa(Student s) throws Exception {
        int pre = mejl.poslate().size();
        mvc.perform(posaljiDobrodoslicu(s.getId())).andExpect(status().isOk());
        MejlPoruka m = mejl.cekaj(pre + 1).get(pre);
        Matcher t = TOKEN.matcher(m.telo());
        assertTrue(t.find(), m.telo());
        return t.group(1);
    }

    /** {@code Set-Cookie} koji postavlja (ne briše) kolačić datog imena, ili null. */
    static String postavljen(MockHttpServletResponse r, String ime) {
        List<String> h = r.getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(c -> c.startsWith(ime + "=") && !c.contains("Max-Age=0")).toList();
        assertTrue(h.size() <= 1, h.toString());
        return h.isEmpty() ? null : h.getFirst();
    }

    static String vrednost(String setCookie) {
        return setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
    }

    static Cookie student(String token) {
        return new Cookie(Kolacici.STUDENT, token);
    }

    Cookie nastavnickiKolacic() {
        int i = nastavnickiKolacic.indexOf('=');
        return new Cookie(nastavnickiKolacic.substring(0, i), nastavnickiKolacic.substring(i + 1));
    }

    // ---------------------------------------------------------------- slanje sa kartice

    @Test
    void nastavnikSaljeDobrodoslicuIDobijaSamoMaskuIRok(CapturedOutput izlaz) throws Exception {
        Student s = studenti.napravi("ana@example.test");
        String telo = mvc.perform(posaljiDobrodoslicu(s.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mejl").value("a***@example.test"))
                .andExpect(jsonPath("$.istice").isString())
                .andReturn().getResponse().getContentAsString();
        JsonNode o = JSON.readTree(telo);
        assertEquals(Set.of("mejl", "istice"), o.propertyNames().stream().collect(Collectors.toSet()));

        MejlPoruka m = mejl.cekaj(1).getFirst();
        assertEquals("ana@example.test", m.za());
        assertEquals("Dobrodošlica u GFS", m.naslov());
        Matcher t = TOKEN.matcher(m.telo());
        assertTrue(t.find());
        assertTrue(m.telo().contains("http://localhost:4200/student/dobrodoslica#" + t.group(1)), m.telo());
        assertFalse(telo.contains(t.group(1)), "token ne ide nastavniku");
        assertFalse(izlaz.getAll().contains(t.group(1)), "token u logu");
        assertFalse(izlaz.getAll().contains("ana@example.test"), "mejl u logu");
    }

    @Test
    void dobrodoslicaJeSamoZaNastavnika() throws Exception {
        Student s = studenti.napravi("ana@example.test");
        mvc.perform(post("/studenti/{id}/nalog/dobrodoslica", s.getId()).header(HttpHeaders.ORIGIN, PrijavaTestUtil.ORIGIN))
                .andExpect(status().isUnauthorized());
        MockHttpServletResponse prijava = new MockHttpServletResponse();
        studentskaPrijava.prijavi(s.getId(), NacinPrijave.KOD, new MockHttpServletRequest(), prijava);
        String kolacic = vrednost(postavljen(prijava, Kolacici.STUDENT));
        mvc.perform(post("/studenti/{id}/nalog/dobrodoslica", s.getId()).header(HttpHeaders.ORIGIN, PrijavaTestUtil.ORIGIN)
                        .cookie(student(kolacic)))
                .andExpect(status().is4xxClientError());
        mvc.perform(posaljiDobrodoslicu(s.getId()).header(HttpHeaders.ORIGIN, "https://evil.example.test"))
                .andExpect(status().isForbidden());
        assertTrue(mejl.poslate().isEmpty());
    }

    @Test
    void greskeSlanja() throws Exception {
        mvc.perform(posaljiDobrodoslicu(-5L))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("Ne postoji."));
        Student bezMejla = studenti.napravi(null);
        mvc.perform(posaljiDobrodoslicu(bezMejla.getId()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("Student nema mejl."));

        mejl.dostupan(false);
        mvc.perform(posaljiDobrodoslicu(-5L)).andExpect(status().isNotFound());
        Student s = studenti.napravi("ana@example.test");
        mvc.perform(posaljiDobrodoslicu(s.getId()))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.reason").value("Slanje mejla trenutno ne radi."));
        assertTrue(mejl.poslate().isEmpty());
    }

    // ---------------------------------------------------------------- prijava linkom

    @Test
    void linkPrijavljujeUredjajKaoKodIRadiJednom() throws Exception {
        Student s = studenti.napravi("ana@example.test");
        String token = linkZa(s);

        MockHttpServletResponse r = mvc.perform(poziv(token(token)))
                .andExpect(status().isNoContent()).andExpect(content().string("")).andReturn().getResponse();
        String setCookie = postavljen(r, Kolacici.STUDENT);
        assertNotNull(setCookie, r.getHeaders(HttpHeaders.SET_COOKIE).toString());
        assertTrue(setCookie.contains("Max-Age=31536000"), setCookie);
        assertTrue(setCookie.contains("HttpOnly"), setCookie);
        assertTrue(setCookie.contains("SameSite=Lax"), setCookie);
        String kolacic = vrednost(setCookie);
        assertTrue(TokenGenerator.FORMAT.matcher(kolacic).matches());

        mvc.perform(get("/public/nalog/ja").cookie(student(kolacic)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.indeks").value(s.getIndeks()))
                .andExpect(jsonPath("$.uredjaji", hasSize(1)))
                .andExpect(jsonPath("$.uredjaji[0].nacin").value("KOD"))
                .andExpect(jsonPath("$.uredjaji[0].trenutni").value(true));

        MockHttpServletResponse drugi = mvc.perform(poziv(token(token)))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.reason").value(ISTEKAO))
                .andReturn().getResponse();
        assertNull(postavljen(drugi, Kolacici.STUDENT));
    }

    @Test
    void nepoznatPrazanIBezOriginaNePrijavljuju() throws Exception {
        mvc.perform(poziv(token(new TokenGenerator().novi())))
                .andExpect(status().isGone()).andExpect(jsonPath("$.reason").value(ISTEKAO));
        mvc.perform(poziv(token("nije-token")))
                .andExpect(status().isGone()).andExpect(jsonPath("$.reason").value(ISTEKAO));
        mvc.perform(poziv(token(" "))).andExpect(status().isBadRequest());
        mvc.perform(poziv("{}")).andExpect(status().isBadRequest());

        Student s = studenti.napravi("ana@example.test");
        String token = linkZa(s);
        // provera porekla važi i za poziv (nije izuzet kao LTI)
        mvc.perform(post("/public/nalog/poziv").contentType(MediaType.APPLICATION_JSON).content(token(token))
                        .header(HttpHeaders.ORIGIN, "https://evil.example.test"))
                .andExpect(status().isForbidden());
        // token je i dalje važeći
        mvc.perform(poziv(token(token))).andExpect(status().isNoContent());
    }

    @Test
    void saNastavnickomSesijomJe409ITokenISesijaOstaju() throws Exception {
        Student s = studenti.napravi("ana@example.test");
        String token = linkZa(s);
        Cookie n = nastavnickiKolacic();

        mvc.perform(poziv(token(token), n))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("Odjavi se kao nastavnik."))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        mvc.perform(get("/auth/ja").cookie(n)).andExpect(status().isOk());
        assertEquals(0, jdbc.queryForObject("select count(*) from studentski_uredjaji where student_id = ?",
                Integer.class, s.getId()));

        // bez nastavničke sesije isti link radi
        mvc.perform(poziv(token(token))).andExpect(status().isNoContent());
    }

    @Test
    void prijavaLinkomOdjavljujeUredjajKojimJePregledacBioPrijavljen() throws Exception {
        Student ana = studenti.napravi("ana@example.test");
        Student bojan = studenti.napravi("bojan@example.test");
        MockHttpServletResponse prijava = new MockHttpServletResponse();
        studentskaPrijava.prijavi(bojan.getId(), NacinPrijave.KOD, new MockHttpServletRequest(), prijava);
        String stari = vrednost(postavljen(prijava, Kolacici.STUDENT));
        String token = linkZa(ana);

        MockHttpServletResponse r = mvc.perform(poziv(token(token), student(stari)))
                .andExpect(status().isNoContent()).andReturn().getResponse();
        String novi = vrednost(postavljen(r, Kolacici.STUDENT));

        mvc.perform(get("/public/nalog/ja").cookie(student(stari))).andExpect(status().isUnauthorized());
        mvc.perform(get("/public/nalog/ja").cookie(student(novi)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.indeks").value(ana.getIndeks()));
    }
}
