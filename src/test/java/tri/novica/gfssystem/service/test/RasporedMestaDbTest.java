package tri.novica.gfssystem.service.test;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.dto.test.online.*;
import tri.novica.gfssystem.entity.test.PrikazPoena;
import tri.novica.gfssystem.entity.test.RezimTesta;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.service.uzivo.TokenHash;
import tri.novica.gfssystem.utility.TokenGenerator;

import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Mesto studenta na online testu nad pravom MySQL bazom (spec učionica 5.1-5.3, 7.1): postavljanje sa prenosom na online testove
 * istog dana, zamena i izbacivanje po smeni, uklanjanje, provere tela i stanja, potvrda indeksa posle commit-a, učenje računara
 * (5.4: direktni i zamenski put), automatsko smeštanje posle ulaska sesijom računara (5.5, i kroz pravi lanac
 * {@code POST /public/nalog/testovi/{id}/ulaz}) i paralelni testovi redosleda ključeva (spec 5.2, 11.1: dve niti, kuka zadrži
 * jednu stranu posle prvog ključa, {@code cekajLockWait} umesto spavanja). Bez
 * {@code @Transactional}: svaki poziv servisa se commit-uje, test čisti za sobom (testove, kaskadom primerke i mesta, i učionice
 * koje je napravio; posađenu glavnu ne dira). Dve sopstvene učionice: „glavna” (5 × 3) i druga (3 × 3).
 */
@SpringBootTest
@AutoConfigureMockMvc
class RasporedMestaDbTest {

    static final String SEMA = """
            [{"kljuc":"a","oznaka":"a)","tip":"BROJ","odstupanje":0,"odstupanjeTip":"APSOLUTNO"}]""";

    @Autowired RasporedMesta raspored;
    @Autowired OnlineTestService online;
    @Autowired PolaganjeOnlineTesta polaganje;
    @Autowired SablonTestaService sabloni;
    @Autowired NadoknadaZastoja nadoknada;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transakcije;
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;

    long predmet, grupa, tip, koren, list, sablon;
    long ana, bora, ceca;
    /** Uređaji RACUNAR studenata („ušao” = ulaz sesijom računara). */
    long rA, rB, rC;
    long glavna, druga;
    final List<Long> studenti = new ArrayList<>();
    final List<String> mediji = new ArrayList<>();
    final List<Long> testovi = new ArrayList<>();
    final List<Long> napravljene = new ArrayList<>();
    String oznaka;

    @BeforeEach
    void setUp() {
        oznaka = UUID.randomUUID().toString().substring(0, 8);
        predmet = insert("predmeti", Map.of("naziv", "Raspored mesta DB " + oznaka));
        grupa = insert("grupe", Map.of("naziv", "RM " + oznaka, "godina_upisa", 2026));
        tip = insert("tipovi_testa", Map.of("naziv", "Kolokvijum " + oznaka, "predmet_id", predmet, "aktivan", true));
        for (String ime : List.of("Ana", "Bora", "Ceca")) {
            studenti.add(insert("studenti", Map.of("ime", ime, "prezime", "Mesto" + oznaka, "godina", 2026,
                    "indeks", "GD" + (100 + studenti.size()) + oznaka.substring(0, 3), "grupa_id", grupa)));
        }
        ana = studenti.get(0);
        bora = studenti.get(1);
        ceca = studenti.get(2);
        rA = uredjaj(ana, "RACUNAR");
        rB = uredjaj(bora, "RACUNAR");
        rC = uredjaj(ceca, "RACUNAR");
        koren = grupa(null, "Koren", "[]");
        list = grupa(koren, "Sabiranje", SEMA);
        for (int n = 1; n <= 4; n++) varijanta(list, "V" + n, 10.0 * n);
        sablon = sabloni.kreiraj(new SablonCmd(predmet, tip, "Šablon " + oznaka, null, 45, RezimTesta.POJEDINACNO, 1, 5,
                List.of(new StavkaSablonaCmd("Zadatak 1", 10, 1, List.of(2), false, false, List.of(list))), null, null, null)).id();
        glavna = ucionica("Glavna " + oznaka, 5, 3);
        druga = ucionica("Druga " + oznaka, 3, 3);
    }

    @AfterEach
    void tearDown() {
        raspored.kuka = k -> {};
        nadoknada.postaviAktivna(false);
        for (Long t : testovi) {
            jdbc.update("delete from polaganja where test_id = ?", t);
            jdbc.update("delete from testovi where id = ?", t);
        }
        if (!napravljene.isEmpty()) jdbc.update("delete from ucionice where id in (" + ids(napravljene) + ")");
        jdbc.update("delete from pokusaji where kljuc like 'primerak:%' and vreme > now() - interval 1 hour");
        jdbc.update("delete from sabloni_testa where predmet_id = ?", predmet);
        jdbc.update("delete from varijante where grupa_id in (select id from grupe_zadataka where predmet_id = ?)", predmet);
        jdbc.update("update grupe_zadataka set roditelj_id = null where predmet_id = ?", predmet);
        jdbc.update("delete from grupe_zadataka where predmet_id = ?", predmet);
        for (String m : mediji) jdbc.update("delete from mediji where id = ?", m);
        jdbc.update("delete from studenti where id in (" + ids(studenti) + ")");
        jdbc.update("delete from tipovi_testa where id = ?", tip);
        jdbc.update("delete from grupe where id = ?", grupa);
        jdbc.update("delete from predmeti where id = ?", predmet);
    }

    // ---------------------------------------------------------------- postavljanje i prenos (5.1)

    /** Ana je ušla u T1, a na T2 istog dana je još DODELJEN: jedno postavljanje upiše oba; test drugog datuma se ne dira. */
    @Test
    void postavljaIPrenosiNaTestIstogDana() {
        long t1 = test(LocalDate.now());
        long t2 = test(LocalDate.now());
        long sutra = test(LocalDate.now().plusDays(1));
        usao(t1, ana, rA);
        assertEquals("DODELJEN", stanje(t2, ana));

        PostavljenoMesto r = postavi(t1, ana, glavna, 2, 3);
        assertNull(r.potvrda());
        for (long t : List.of(t1, t2)) {
            Map<String, Object> m = mesto(primerak(t, ana)).orElseThrow(() -> new AssertionError("nema mesta na " + t));
            assertEquals(glavna, ((Number) m.get("ucionica_id")).longValue());
            assertEquals(2, ((Number) m.get("red")).intValue());
            assertEquals(3, ((Number) m.get("kolona")).intValue());
            assertEquals(MestaTesta.NASTAVNIK, m.get("postavio"));
            assertEquals(smenaId(t), ((Number) m.get("smena_id")).longValue());
        }
        assertTrue(mesto(primerak(sutra, ana)).isEmpty(), "test drugog datuma se ne dira");
    }

    /** Review Focus 4: četiri testa istog dana, jedno postavljanje, četiri reda; odgovor nosi konzolu ciljnog testa sa mestom. */
    @Test
    void cetiriTestaIstogDanaJednimPostavljanjem() {
        List<Long> t = new ArrayList<>();
        for (int i = 0; i < 4; i++) t.add(test(LocalDate.now()));
        usao(t.getFirst(), ana, rA);

        PostavljenoMesto r = postavi(t.getFirst(), ana, glavna, 4, 2);
        for (long id : t) {
            Map<String, Object> m = mesto(primerak(id, ana)).orElseThrow();
            assertEquals(4, ((Number) m.get("red")).intValue());
            assertEquals(2, ((Number) m.get("kolona")).intValue());
        }
        assertEquals(4, jdbc.queryForObject("select count(*) from mesta_na_testu m join test_primerci p on p.id = m.primerak_id "
                + "where p.student_id = ?", Integer.class, ana));
        assertEquals(t.getFirst(), r.konzola().testId());
        MestoInfo mesto = red(r.konzola(), ana).mesto();
        assertNotNull(mesto);
        assertEquals(new MestoInfo(glavna, "Glavna " + oznaka, 4, 2, MestaTesta.NASTAVNIK, mesto.postavljeno()), mesto);
        assertNull(red(r.konzola(), bora).mesto());
    }

    /** Termin 10:10 (Ana na T1/T2) i 11:40 (Bora na T3/T4) su različite smene: isto mesto bez sukoba (5.3). */
    @Test
    void dvaTerminaIstogDanaDeleMesto() {
        long t1 = test(LocalDate.now(), false, List.of(ana));
        long t2 = test(LocalDate.now(), false, List.of(ana));
        long t3 = test(LocalDate.now(), false, List.of(bora));
        long t4 = test(LocalDate.now(), false, List.of(bora));
        usao(t1, ana, rA);
        usao(t3, bora, rB);

        postavi(t1, ana, glavna, 1, 1);
        postavi(t3, bora, glavna, 1, 1);
        for (long[] par : new long[][]{{t1, ana}, {t2, ana}, {t3, bora}, {t4, bora}}) {
            Map<String, Object> m = mesto(primerak(par[0], par[1])).orElseThrow(() -> new AssertionError("nema mesta na " + par[0]));
            assertEquals(1, ((Number) m.get("red")).intValue());
            assertEquals(1, ((Number) m.get("kolona")).intValue());
        }
    }

    /** Ana (1, 1) → (1, 2) gde je Bora: Bora prelazi na (1, 1) i zadržava svoj „postavio” i vreme. */
    @Test
    void zamenaUIstojUcionici() {
        long t = test(LocalDate.now());
        LocalDateTime borino = LocalDateTime.now().minusHours(1).truncatedTo(ChronoUnit.MILLIS);
        mesto(t, ana, glavna, 1, 1, MestaTesta.NASTAVNIK, LocalDateTime.now().minusHours(2));
        mesto(t, bora, glavna, 1, 2, MestaTesta.RACUNAR, borino);

        postavi(t, ana, glavna, 1, 2);
        Map<String, Object> a = mesto(primerak(t, ana)).orElseThrow();
        assertEquals(List.of(1, 2), List.of(((Number) a.get("red")).intValue(), ((Number) a.get("kolona")).intValue()));
        assertEquals(MestaTesta.NASTAVNIK, a.get("postavio"));
        assertTrue(((LocalDateTime) a.get("postavljeno")).isAfter(LocalDateTime.now().minusMinutes(1)), "Anino vreme je sada");
        Map<String, Object> b = mesto(primerak(t, bora)).orElseThrow();
        assertEquals(List.of(1, 1), List.of(((Number) b.get("red")).intValue(), ((Number) b.get("kolona")).intValue()));
        assertEquals(MestaTesta.RACUNAR, b.get("postavio"), "zamena ne menja ko je postavio");
        assertEquals(borino, b.get("postavljeno"));
    }

    /** Ana bez mesta → (1, 2) gde je Bora: Bora ostaje bez mesta. */
    @Test
    void izbacivanjeKadNijeImaoMesto() {
        long t = test(LocalDate.now());
        mesto(t, bora, glavna, 1, 2, MestaTesta.NASTAVNIK, LocalDateTime.now().minusHours(1));

        postavi(t, ana, glavna, 1, 2);
        assertTrue(mesto(primerak(t, bora)).isEmpty(), "Bora izbačen");
        assertEquals(1, mestaNa(t));
    }

    /** Review Focus 3: Ana iz druge učionice na Borino mesto u glavnoj: nema zamene preko granice, Bora ostaje bez mesta. */
    @Test
    void zamenaPrekoGraniceUcioniceIzbacuje() {
        long t = test(LocalDate.now());
        mesto(t, ana, druga, 1, 1, MestaTesta.NASTAVNIK, LocalDateTime.now().minusHours(1));
        mesto(t, bora, glavna, 2, 2, MestaTesta.NASTAVNIK, LocalDateTime.now().minusHours(1));

        postavi(t, ana, glavna, 2, 2);
        assertTrue(mesto(primerak(t, bora)).isEmpty(), "Bora izbačen");
        Map<String, Object> a = mesto(primerak(t, ana)).orElseThrow();
        assertEquals(glavna, ((Number) a.get("ucionica_id")).longValue());
        assertEquals(0, jdbc.queryForObject("select count(*) from mesta_na_testu where ucionica_id = ?", Integer.class, druga),
                "Ana nema mesto u drugoj učionici");
    }

    /** Zatvorena smena, pregledan test i poništen primerak se ne diraju; ciljni pregledan ili poništen: 409. */
    @Test
    void zatvorenaSmenaIPregledanSeNeDiraju() {
        long t1 = test(LocalDate.now());
        long zatvoren = test(LocalDate.now());
        long pregledan = test(LocalDate.now());
        long ponisten = test(LocalDate.now());
        for (long t : List.of(zatvoren, pregledan, ponisten)) {
            mesto(t, ana, glavna, 3, 3, MestaTesta.NASTAVNIK, LocalDateTime.now().minusHours(1));
        }
        jdbc.update("update test_smene set zatvorena = now(6) where test_id = ?", zatvoren);
        jdbc.update("update testovi set pregledan = 1 where id = ?", pregledan);
        jdbc.update("update test_primerci set stanje = 'PONISTEN' where test_id = ? and student_id = ?", ponisten, ana);

        postavi(t1, ana, glavna, 1, 1);
        assertEquals(1, ((Number) mesto(primerak(t1, ana)).orElseThrow().get("red")).intValue());
        for (long t : List.of(zatvoren, pregledan, ponisten)) {
            assertEquals(3, ((Number) mesto(primerak(t, ana)).orElseThrow().get("red")).intValue(), "test " + t + " nepromenjen");
        }
        greska(409, "Evidentiranje je završeno.", () -> postavi(pregledan, ana, glavna, 2, 2));
        greska(409, "Primerak je poništen.", () -> postavi(ponisten, ana, glavna, 2, 2));
        assertEquals(1, ((Number) mesto(primerak(t1, ana)).orElseThrow().get("red")).intValue(), "odbijen zahtev ne menja ništa");
        // ciljni test sa zatvorenom smenom je dozvoljen (ispravka istorije tog testa)
        postavi(zatvoren, ana, glavna, 2, 1);
        assertEquals(2, ((Number) mesto(primerak(zatvoren, ana)).orElseThrow().get("red")).intValue());
        assertEquals(2, ((Number) mesto(primerak(t1, ana)).orElseThrow().get("red")).intValue(), "otvoren test istog dana prati");
    }

    /** Provere tela pre svega ostalog, pa primerak, učionica i veličina; nijedan odbijen zahtev ne upisuje mesto. */
    @Test
    void neispravnoTelo() {
        long t1 = test(LocalDate.now());
        long t2 = test(LocalDate.now());
        long pa = primerak(t1, ana);
        String obavezno = "Učionica, red i kolona su obavezni.";
        greska(400, obavezno, () -> raspored.postavi(t1, pa, null));
        greska(400, obavezno, () -> raspored.postavi(t1, pa, new MestoCmd(null, 1, 1, null, null)));
        greska(400, obavezno, () -> raspored.postavi(t1, pa, new MestoCmd(glavna, null, 1, null, null)));
        greska(400, obavezno, () -> raspored.postavi(t1, pa, new MestoCmd(glavna, 1, null, null, null)));
        // telo se proverava pre primerka
        greska(400, obavezno, () -> raspored.postavi(t1, -1L, new MestoCmd(glavna, null, 1, null, null)));
        greska(400, "Napomena je predugačka.", () -> raspored.postavi(-1L, -1L, new MestoCmd(glavna, 1, 1, true, "x".repeat(201))));
        greska(400, "Napomena je predugačka.", () -> raspored.postavi(t1, pa, new MestoCmd(glavna, 1, 1, true, "x".repeat(201))));

        greska(400, "Klupa 6 · 1 je van učionice „Glavna " + oznaka + "“ (5 × 3).",
                () -> raspored.postavi(t1, pa, new MestoCmd(glavna, 6, 1, null, null)));
        greska(400, "Klupa 1 · 4 je van učionice „Glavna " + oznaka + "“ (5 × 3).",
                () -> raspored.postavi(t1, pa, new MestoCmd(glavna, 1, 4, null, null)));
        greska(400, "Klupa 0 · 1 je van učionice „Glavna " + oznaka + "“ (5 × 3).",
                () -> raspored.postavi(t1, pa, new MestoCmd(glavna, 0, 1, null, null)));
        greska(400, "Klupa 4 · 1 je van učionice „Druga " + oznaka + "“ (3 × 3).",
                () -> raspored.postavi(t1, pa, new MestoCmd(druga, 4, 1, null, null)));
        long nema = jdbc.queryForObject("select max(id) + 1000 from ucionice", Long.class);
        greska(404, "Učionica ne postoji.", () -> raspored.postavi(t1, pa, new MestoCmd(nema, 1, 1, null, null)));
        greska(404, "Primerak ne postoji.", () -> raspored.postavi(t1, primerak(t2, ana), new MestoCmd(glavna, 1, 1, null, null)));
        greska(404, "Primerak ne postoji.", () -> raspored.postavi(t1, -1L, new MestoCmd(glavna, 1, 1, null, null)));
        greska(404, "Primerak ne postoji.", () -> raspored.ukloni(t1, primerak(t2, ana)));
        assertEquals(0, jdbc.queryForObject("select count(*) from mesta_na_testu m join test_primerci p on p.id = m.primerak_id "
                + "where p.student_id = ?", Integer.class, ana), "nijedan red");
    }

    /** Postavljanje ne predaje istekle i ne zatvara smenu (to radi sledeća konzola). */
    @Test
    void neZoveObradiIstek() {
        long t = test(LocalDate.now(), false, List.of(ana));
        usao(t, ana, rA);
        online.pokreni(t);
        unazad(t, 35);   // test traje 30 min: Anin rok je prošao

        postavi(t, ana, glavna, 1, 1);
        assertNull(jdbc.queryForObject("select zatvorena from test_smene where test_id = ?", LocalDateTime.class, t));
        assertEquals("U_TOKU", stanje(t, ana));
        // kontrola: konzola obavi istek
        online.konzola(t);
        assertEquals("PREDAT", stanje(t, ana));
        assertNotNull(jdbc.queryForObject("select zatvorena from test_smene where test_id = ?", LocalDateTime.class, t));
        assertTrue(mesto(primerak(t, ana)).isPresent());
    }

    // ---------------------------------------------------------------- potvrda indeksa posle commit-a (5.1 korak 10)

    /** Potvrda uspe: {@code potvrda == null}, konzola iz {@code identitet}; T2 (isti računar, isti dan) nasledi potvrdu (24.14). */
    @Test
    void potvrdaUspehINasledjivanje() {
        long t1 = test(LocalDate.now(), true, studenti);
        long t2 = test(LocalDate.now(), true, studenti);
        usao(t1, ana, rA);
        usao(t2, ana, rA);

        PostavljenoMesto r = raspored.postavi(t1, primerak(t1, ana), new MestoCmd(glavna, 1, 1, true, null));
        assertNull(r.potvrda());
        assertNotNull(red(r.konzola(), ana).identitetPotvrdjen());
        assertNotNull(red(r.konzola(), ana).mesto());
        assertNotNull(jdbc.queryForObject("select identitet_potvrdjen from test_primerci where id = ?", LocalDateTime.class,
                primerak(t1, ana)));
        assertNotNull(red(online.konzola(t2), ana).identitetPotvrdjen(), "nasleđena potvrda na T2");
        assertTrue(mesto(primerak(t2, ana)).isPresent());
    }

    @Test
    void potvrdaNaDodeljenom() {
        long t1 = test(LocalDate.now(), true, studenti);
        long t2 = test(LocalDate.now(), true, studenti);
        usao(t1, ana, rA);

        PostavljenoMesto r = raspored.postavi(t2, primerak(t2, ana), new MestoCmd(glavna, 2, 2, true, null));
        assertEquals(new PotvrdaMesta(OnlineTestService.NIJE_USAO), r.potvrda());
        assertNotNull(red(r.konzola(), ana).mesto(), "konzola iz transakcije mesta");
        assertTrue(mesto(primerak(t2, ana)).isPresent(), "mesto upisano");
        assertTrue(mesto(primerak(t1, ana)).isPresent());
        assertNull(jdbc.queryForObject("select identitet_potvrdjen from test_primerci where id = ?", LocalDateTime.class,
                primerak(t1, ana)));
    }

    /** Smena zatvorena posle Aninog ulaska: mesto se upisuje (ciljni test), potvrda bez napomene ne prolazi, sa napomenom prolazi. */
    @Test
    void potvrdaPosleZatvaranjaBezNapomene() {
        long t = test(LocalDate.now(), true, studenti);
        usao(t, ana, rA);
        online.pokreni(t);
        online.zavrsi(t);

        PostavljenoMesto r = raspored.postavi(t, primerak(t, ana), new MestoCmd(glavna, 3, 1, true, null));
        assertEquals(new PotvrdaMesta(OnlineTestService.POTVRDA_NAPOMENA), r.potvrda());
        assertEquals(3, ((Number) mesto(primerak(t, ana)).orElseThrow().get("red")).intValue());

        PostavljenoMesto sa = raspored.postavi(t, primerak(t, ana), new MestoCmd(glavna, 3, 2, true, "  proveren na izlazu "));
        assertNull(sa.potvrda());
        assertEquals("proveren na izlazu", jdbc.queryForObject("select identitet_napomena from test_primerci where id = ?",
                String.class, primerak(t, ana)));
    }

    /** Zastoj ili isteklo čekanje u potvrdi: mesto ostaje upisano, poruka „Indeks se upravo menja…”; ostalo je „Sistemska greška.”. */
    @Test
    void zastojUPotvrdi() {
        long t = test(LocalDate.now(), true, studenti);
        usao(t, ana, rA);
        raspored.kuka = k -> {
            if (k == RasporedMesta.Korak.PRE_POTVRDE) throw new CannotAcquireLockException("test");
        };
        PostavljenoMesto r = raspored.postavi(t, primerak(t, ana), new MestoCmd(glavna, 1, 3, true, null));
        assertEquals(new PotvrdaMesta(RasporedMesta.INDEKS_SE_MENJA), r.potvrda());
        assertEquals("Indeks se upravo menja; pokušaj ponovo.", RasporedMesta.INDEKS_SE_MENJA);
        assertNotNull(red(r.konzola(), ana).mesto());
        assertTrue(mesto(primerak(t, ana)).isPresent());
        assertNull(jdbc.queryForObject("select identitet_potvrdjen from test_primerci where id = ?", LocalDateTime.class,
                primerak(t, ana)));

        raspored.kuka = k -> {
            if (k == RasporedMesta.Korak.PRE_POTVRDE) throw new IllegalStateException("neočekivano");
        };
        PostavljenoMesto druga = raspored.postavi(t, primerak(t, ana), new MestoCmd(glavna, 2, 3, true, null));
        assertEquals(new PotvrdaMesta("Sistemska greška."), druga.potvrda());
        assertEquals(2, ((Number) mesto(primerak(t, ana)).orElseThrow().get("red")).intValue());
    }

    // ---------------------------------------------------------------- transakcija

    @Test
    void transakcijaMestaJeReadCommitted() {
        long t = test(LocalDate.now());
        AtomicReference<String> izolacija = new AtomicReference<>();
        raspored.kuka = k -> {
            if (k == RasporedMesta.Korak.POSLE_TESTOVA) {
                izolacija.set(jdbc.queryForObject("select @@transaction_isolation", String.class));
            }
        };
        postavi(t, ana, glavna, 1, 1);
        assertEquals("READ-COMMITTED", izolacija.get());
    }

    /**
     * Spec 11.1: student sa mestom u drugoj učionici se premešta, pa se ključ U uzima i na tu učionicu, ne samo na ciljnu.
     * Kontrola: treća učionica, koju zahtev ne dira, ostaje slobodna.
     */
    @Test
    void postaviZakljucavaIUcionicuTrenutnogMesta() throws Exception {
        long t = test(LocalDate.now());
        long treca = ucionica("Treća " + oznaka, 2, 2);
        mesto(t, ana, druga, 1, 1, MestaTesta.NASTAVNIK, LocalDateTime.now().minusHours(1));
        ExecutorService ex = Executors.newSingleThreadExecutor();
        AtomicReference<Map<Long, Boolean>> kljucevi = new AtomicReference<>();
        try {
            raspored.kuka = k -> {
                if (k == RasporedMesta.Korak.POSLE_UCIONICA) kljucevi.set(zakljucane(ex, druga, glavna, treca));
            };
            postavi(t, ana, glavna, 2, 2);
        } finally {
            ex.shutdownNow();
        }
        assertEquals(Map.of(druga, true, glavna, true, treca, false), kljucevi.get());
        assertEquals(glavna, ((Number) mesto(primerak(t, ana)).orElseThrow().get("ucionica_id")).longValue());
    }

    /** Uklanjanje mesta u drugoj učionici zaključava tu učionicu (ključ U samo na učionice trenutnih mesta studenta). */
    @Test
    void ukloniZakljucavaUcionicuTrenutnogMesta() throws Exception {
        long t1 = test(LocalDate.now());
        long t2 = test(LocalDate.now());
        mesto(t1, ana, druga, 3, 3, MestaTesta.NASTAVNIK, LocalDateTime.now());
        mesto(t2, ana, druga, 3, 3, MestaTesta.NASTAVNIK, LocalDateTime.now());
        ExecutorService ex = Executors.newSingleThreadExecutor();
        AtomicReference<Map<Long, Boolean>> kljucevi = new AtomicReference<>();
        try {
            raspored.kuka = k -> {
                if (k == RasporedMesta.Korak.POSLE_UCIONICA) kljucevi.set(zakljucane(ex, druga, glavna));
            };
            raspored.ukloni(t1, primerak(t1, ana));
        } finally {
            ex.shutdownNow();
        }
        assertEquals(Map.of(druga, true, glavna, false), kljucevi.get());
        assertTrue(mesto(primerak(t1, ana)).isEmpty());
        assertTrue(mesto(primerak(t2, ana)).isEmpty());
    }

    /** Test napravljen između pripremnog čitanja i ključa: 409 i ništa upisano. */
    @Test
    void promenjenSkupCiljnihTestova409() throws Exception {
        long t = test(LocalDate.now());
        ExecutorService ex = Executors.newSingleThreadExecutor();
        try {
            raspored.kuka = k -> {
                if (k == RasporedMesta.Korak.POSLE_PRIPREME) {
                    try {
                        ex.submit(() -> test(LocalDate.now())).get(30, TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }
            };
            greska(409, RasporedMesta.MESTO_SE_MENJA, () -> postavi(t, ana, glavna, 1, 1));
            assertEquals("Mesto se upravo menja; pokušaj ponovo.", RasporedMesta.MESTO_SE_MENJA);
            greska(409, RasporedMesta.MESTO_SE_MENJA, () -> raspored.ukloni(t, primerak(t, ana)));
        } finally {
            ex.shutdownNow();
        }
        assertEquals(3, testovi.size(), "kuka je napravila dva testa");
        assertEquals(0, jdbc.queryForObject("select count(*) from mesta_na_testu m join test_primerci p on p.id = m.primerak_id "
                + "where p.student_id = ?", Integer.class, ana), "nijedan red");
    }

    // ---------------------------------------------------------------- uklanjanje

    /** Uklanjanje briše mesto ciljnog testa i ista mesta na otvorenim testovima istog dana; drugo mesto i zatvorena smena ostaju. */
    @Test
    void ukloniPrenosiSamoNaIstoMesto() {
        long t1 = test(LocalDate.now());
        long t2 = test(LocalDate.now());
        long zatvoren = test(LocalDate.now());
        mesto(t1, ana, glavna, 1, 1, MestaTesta.NASTAVNIK, LocalDateTime.now());
        mesto(t2, ana, glavna, 2, 2, MestaTesta.NASTAVNIK, LocalDateTime.now());
        mesto(t1, bora, glavna, 1, 2, MestaTesta.NASTAVNIK, LocalDateTime.now());

        KonzolaTesta k = raspored.ukloni(t1, primerak(t1, ana));
        assertEquals(t1, k.testId());
        assertNull(red(k, ana).mesto());
        assertNotNull(red(k, bora).mesto(), "Bora ostaje");
        assertTrue(mesto(primerak(t1, ana)).isEmpty());
        assertTrue(mesto(primerak(t2, ana)).isPresent(), "drugo mesto na T2 ostaje");

        // ista mesta: brišu se na oba, ali ne na zatvorenoj smeni
        mesto(t1, ana, glavna, 2, 2, MestaTesta.NASTAVNIK, LocalDateTime.now());
        mesto(zatvoren, ana, glavna, 2, 2, MestaTesta.NASTAVNIK, LocalDateTime.now());
        jdbc.update("update test_smene set zatvorena = now(6) where test_id = ?", zatvoren);
        raspored.ukloni(t1, primerak(t1, ana));
        assertTrue(mesto(primerak(t1, ana)).isEmpty());
        assertTrue(mesto(primerak(t2, ana)).isEmpty());
        assertTrue(mesto(primerak(zatvoren, ana)).isPresent(), "zatvorena smena je istorija");

        // mesto u drugoj učionici
        mesto(t1, ana, druga, 3, 3, MestaTesta.RACUNAR, LocalDateTime.now());
        mesto(t2, ana, druga, 3, 3, MestaTesta.NASTAVNIK, LocalDateTime.now());
        raspored.ukloni(t2, primerak(t2, ana));
        assertTrue(mesto(primerak(t1, ana)).isEmpty());
        assertTrue(mesto(primerak(t2, ana)).isEmpty());
        assertEquals(2, ((Number) mesto(primerak(t1, bora)).orElseThrow().get("kolona")).intValue(), "Bora (1, 2) netaknut");
    }

    @Test
    void ukloniBezMesta200() {
        long t1 = test(LocalDate.now());
        long t2 = test(LocalDate.now());
        mesto(t2, ana, glavna, 1, 1, MestaTesta.NASTAVNIK, LocalDateTime.now());
        KonzolaTesta k = raspored.ukloni(t1, primerak(t1, ana));
        assertEquals(t1, k.testId());
        assertNull(red(k, ana).mesto());
        assertTrue(mesto(primerak(t2, ana)).isPresent(), "bez mesta na ciljnom ništa se ne briše");
        jdbc.update("update testovi set pregledan = 1 where id = ?", t1);
        greska(409, "Evidentiranje je završeno.", () -> raspored.ukloni(t1, primerak(t1, ana)));
    }

    // ---------------------------------------------------------------- učenje računara, direktni put (5.4)

    /** Ana radi T na računaru sa oznakom koji još nema mesto: postavljanje ga nauči (opis iz uređaja, naučio = poslednji put). */
    @Test
    void direktnoNoviRacunar() {
        long t = test(LocalDate.now());
        String hes = hes();
        oznaka(rA, hes);
        jdbc.update("update studentski_uredjaji set opis = 'Chrome na Windowsu' where id = ?", rA);
        usao(t, ana, rA);
        LocalDateTime pre = LocalDateTime.now().minusSeconds(1);

        postavi(t, ana, glavna, 2, 3);
        Map<String, Object> r = racunar(hes).orElseThrow(() -> new AssertionError("računar nije naučio mesto"));
        assertEquals(List.of(glavna, 2L, 3L), polozaj(r));
        assertEquals("Chrome na Windowsu", r.get("opis"));
        assertEquals(r.get("naucio"), r.get("poslednji_put"));
        assertTrue(((LocalDateTime) r.get("naucio")).isAfter(pre));
        assertEquals(1, racunari().size());
    }

    /**
     * Review Focus 3: Anin računar je naučen u drugoj učionici, a nastavnik je postavi u glavnu: ključ U se uzima i na učionicu
     * računara, a računar (isti red) prelazi u glavnu.
     */
    @Test
    void direktnoPomeranjeIzDrugeUcionice() throws Exception {
        long t = test(LocalDate.now());
        String hes = hes();
        oznaka(rA, hes);
        long id = racunar(hes, druga, 1, 1);
        usao(t, ana, rA);
        ExecutorService ex = Executors.newSingleThreadExecutor();
        AtomicReference<Map<Long, Boolean>> kljucevi = new AtomicReference<>();
        try {
            raspored.kuka = k -> {
                if (k == RasporedMesta.Korak.POSLE_UCIONICA) kljucevi.set(zakljucane(ex, druga, glavna));
            };
            postavi(t, ana, glavna, 2, 2);
        } finally {
            ex.shutdownNow();
        }
        assertEquals(Map.of(druga, true, glavna, true), kljucevi.get(), "zaključana i učionica računara");
        Map<String, Object> r = racunar(hes).orElseThrow();
        assertEquals(id, ((Number) r.get("id")).longValue(), "isti računar");
        assertEquals(List.of(glavna, 2L, 2L), polozaj(r));
        assertEquals(0, jdbc.queryForObject("select count(*) from racunari where ucionica_id = ?", Integer.class, druga));
    }

    /** Jedan računar po mestu: drugi računar na S se briše, a Anin se pomera sa svog starog mesta na S. */
    @Test
    void jedanRacunarPoMestu() {
        long t = test(LocalDate.now());
        String hes = hes();
        String tudj = hes();
        oznaka(rA, hes);
        racunar(tudj, glavna, 2, 3);
        long id = racunar(hes, glavna, 1, 1);
        usao(t, ana, rA);

        postavi(t, ana, glavna, 2, 3);
        assertTrue(racunar(tudj).isEmpty(), "drugi računar na tom mestu je obrisan");
        Map<String, Object> r = racunar(hes).orElseThrow();
        assertEquals(id, ((Number) r.get("id")).longValue());
        assertEquals(List.of(glavna, 2L, 3L), polozaj(r));
        assertEquals(1, racunari().size());
    }

    /** Ana (1, 1) → (1, 2) gde je Bora: Bora zamenom prelazi na (1, 1), ali njegov računar ništa ne uči i ostaje gde je bio. */
    @Test
    void zamenjeniStudentNeUci() {
        long t = test(LocalDate.now());
        String hesA = hes();
        String hesB = hes();
        oznaka(rA, hesA);
        oznaka(rB, hesB);
        usao(t, ana, rA);
        usao(t, bora, rB);
        racunar(hesB, glavna, 3, 3);
        mesto(t, ana, glavna, 1, 1, MestaTesta.NASTAVNIK, LocalDateTime.now().minusHours(1));
        mesto(t, bora, glavna, 1, 2, MestaTesta.NASTAVNIK, LocalDateTime.now().minusHours(1));

        postavi(t, ana, glavna, 1, 2);
        assertEquals(1, ((Number) mesto(primerak(t, bora)).orElseThrow().get("kolona")).intValue(), "Bora zamenom na (1, 1)");
        assertEquals(List.of(glavna, 1L, 2L), polozaj(racunar(hesA).orElseThrow()));
        assertEquals(List.of(glavna, 3L, 3L), polozaj(racunar(hesB).orElseThrow()), "Borin računar ostaje gde je bio");
        assertEquals(2, racunari().size(), "na (1, 1) nema računara");
    }

    /** Uređaj KOD (telefon) ne uči, i kad nosi oznaku; nema ni zamenskog puta (poslednji ušao je baš taj primerak). */
    @Test
    void kodUredjajNeUci() {
        long t = test(LocalDate.now(), false, studenti, false);
        long kod = uredjaj(ana, "KOD");
        oznaka(kod, hes());
        usao(t, ana, kod);

        postavi(t, ana, glavna, 2, 2);
        assertTrue(mesto(primerak(t, ana)).isPresent());
        assertEquals(List.of(), racunari());
    }

    /**
     * Review Focus 2: pregledač je očišćen, isti računar sada ima novu oznaku; nastavnik postavi Anu na isto mesto: stari red se
     * briše, ostaje jedan računar sa novom oznakom.
     */
    @Test
    void novaOznakaNaIstomMestuBriseStariRacunar() {
        long t = test(LocalDate.now());
        String stara = hes();
        String nova = hes();
        racunar(stara, glavna, 2, 3);
        oznaka(rA, nova);
        usao(t, ana, rA);

        postavi(t, ana, glavna, 2, 3);
        assertTrue(racunar(stara).isEmpty());
        assertEquals(List.of(glavna, 2L, 3L), polozaj(racunar(nova).orElseThrow()));
        assertEquals(1, racunari().size());
    }

    /**
     * Računar je posle izbora uređaja (pre ključa R) premešten u učionicu koju zahtev nije zaključao: direktni put vraća 409, a
     * transakcija mesta se poništava (Anino mesto ostaje staro).
     */
    @Test
    void direktnoRacunarUNezakljucanojUcionici409() throws Exception {
        long t = test(LocalDate.now());
        long treca = ucionica("Treća " + oznaka, 2, 2);
        String hes = hes();
        oznaka(rA, hes);
        racunar(hes, druga, 1, 1);
        usao(t, ana, rA);
        mesto(t, ana, glavna, 3, 3, MestaTesta.NASTAVNIK, LocalDateTime.now().minusHours(1));
        ExecutorService ex = Executors.newSingleThreadExecutor();
        try {
            raspored.kuka = k -> {
                if (k == RasporedMesta.Korak.POSLE_UCIONICA) {
                    try {
                        ex.submit(() -> jdbc.update("update racunari set ucionica_id = ?, red = 1, kolona = 1 where oznaka_hes = ?",
                                treca, hes)).get(30, TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }
            };
            greska(409, RasporedMesta.MESTO_SE_MENJA, () -> postavi(t, ana, glavna, 2, 2));
        } finally {
            ex.shutdownNow();
        }
        Map<String, Object> m = mesto(primerak(t, ana)).orElseThrow();
        assertEquals(List.of(glavna, 3L, 3L), List.of(((Number) m.get("ucionica_id")).longValue(),
                ((Number) m.get("red")).longValue(), ((Number) m.get("kolona")).longValue()), "mesto nepromenjeno");
        assertEquals(List.of(treca, 1L, 1L), polozaj(racunar(hes).orElseThrow()), "računar ostaje gde ga je druga nit stavila");
    }

    // ---------------------------------------------------------------- učenje računara, zamenski put (5.4)

    /**
     * Ana je ušla u T1 pa u T3 (drugim računarom); na T2 je još DODELJEN. Postavljanje na T2 nauči računar primerka koji je poslednji
     * ušao (T3), na mesto bez računara.
     */
    @Test
    void zamenskiPutUciRacunarPoslednjeUslog() {
        long t1 = test(LocalDate.now());
        long t2 = test(LocalDate.now());
        long t3 = test(LocalDate.now());
        long rA2 = uredjaj(ana, "RACUNAR");
        String hes1 = hes();
        String hes3 = hes();
        oznaka(rA, hes1);
        oznaka(rA2, hes3);
        jdbc.update("update studentski_uredjaji set opis = 'Edge na Windowsu' where id = ?", rA2);
        usao(t1, ana, rA);
        usao(t3, ana, rA2);
        jdbc.update("update test_primerci set usao = usao - interval 5 minute where id = ?", primerak(t1, ana));
        assertEquals("DODELJEN", stanje(t2, ana));

        postavi(t2, ana, glavna, 2, 2);
        assertTrue(racunar(hes1).isEmpty(), "računar ranijeg ulaska ne uči");
        Map<String, Object> r = racunar(hes3).orElseThrow(() -> new AssertionError("zamenski put nije naučio"));
        assertEquals(List.of(glavna, 2L, 2L), polozaj(r));
        assertEquals("Edge na Windowsu", r.get("opis"));
        assertEquals(r.get("naucio"), r.get("poslednji_put"));
    }

    @Test
    void zamenskiOpozvan() {
        zamenskiNista(t1 -> jdbc.update("update studentski_uredjaji set opozvan = now(6) where id = ?", rA));
    }

    @Test
    void zamenskiIstekao() {
        zamenskiNista(t1 -> jdbc.update("update studentski_uredjaji set istice = now(6) - interval 1 second where id = ?", rA));
    }

    @Test
    void zamenskiZatvorenaSmena() {
        zamenskiNista(t1 -> jdbc.update("update test_smene set zatvorena = now(6) where test_id = ?", t1));
    }

    @Test
    void zamenskiUlazStariji12h() {
        zamenskiNista(t1 -> jdbc.update("update test_smene set ulaz_otvoren = now(6) - interval 13 hour where test_id = ?", t1));
    }

    @Test
    void zamenskiMestoImaDrugiRacunar() {
        zamenskiNista(t1 -> racunar(hes(), glavna, 2, 2));
    }

    @Test
    void zamenskiRacunarNaucenIstaUcionica() {
        zamenskiNista(t1 -> racunar(oznakaRacunara(rA), glavna, 1, 1));
    }

    @Test
    void zamenskiRacunarNaucenDrugaUcionica() {
        zamenskiNista(t1 -> racunar(oznakaRacunara(rA), druga, 1, 1));
    }

    /**
     * Zamenski put i računar u nezaključanoj učionici: Anin računar sa T1 je naučen u drugoj učionici, a druga nit ga posle ključa U
     * premesti u treću i potvrdi. Učenje tada vraća {@code NEZAKLJUCANA}, ali zamenski put ne uči ništa i ne poništava mesto
     * (za razliku od {@link #direktnoRacunarUNezakljucanojUcionici409}): postavljanje na DODELJEN T2 uspe, a računar ostaje u trećoj.
     */
    @Test
    void zamenskiRacunarUNezakljucanojUcioniciNista() throws Exception {
        long t1 = test(LocalDate.now());
        long t2 = test(LocalDate.now());
        long treca = ucionica("Treća " + oznaka, 2, 2);
        String hes = hes();
        oznaka(rA, hes);
        long id = racunar(hes, druga, 1, 1);
        usao(t1, ana, rA);
        assertEquals("DODELJEN", stanje(t2, ana));
        Object naucio = racunar(hes).orElseThrow().get("naucio");
        ExecutorService ex = Executors.newSingleThreadExecutor();
        AtomicInteger pomereno = new AtomicInteger();
        try {
            raspored.kuka = k -> {
                if (k == RasporedMesta.Korak.POSLE_UCIONICA) {
                    try {
                        pomereno.set(ex.submit(() -> jdbc.update("update racunari set ucionica_id = ?, red = 1, kolona = 1 "
                                + "where oznaka_hes = ?", treca, hes)).get(30, TimeUnit.SECONDS));
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }
            };
            postavi(t2, ana, glavna, 2, 2);
        } finally {
            ex.shutdownNow();
        }
        assertEquals(1, pomereno.get(), "druga nit je premestila računar pre učenja");
        Map<String, Object> m = mesto(primerak(t2, ana)).orElseThrow(() -> new AssertionError("mesto na T2 nije upisano"));
        assertEquals(List.of(glavna, 2L, 2L), List.of(((Number) m.get("ucionica_id")).longValue(),
                ((Number) m.get("red")).longValue(), ((Number) m.get("kolona")).longValue()));
        assertTrue(mesto(primerak(t1, ana)).isPresent(), "prenos na T1 istog dana");
        Map<String, Object> r = racunar(hes).orElseThrow();
        assertEquals(id, ((Number) r.get("id")).longValue(), "isti računar");
        assertEquals(List.of(treca, 1L, 1L), polozaj(r), "računar ostaje gde ga je druga nit stavila");
        assertEquals(naucio, r.get("naucio"), "zamenski put ništa ne uči");
        assertEquals(1, racunari().size(), "na mestu (2, 2) u glavnoj nema računara");
    }

    /** Ana nije ušla ni u jedan test istog dana: nema čiji bi računar učio. */
    @Test
    void zamenskiNemaUslogPrimerka() {
        long t1 = test(LocalDate.now());
        long t2 = test(LocalDate.now());
        oznaka(rA, hes());
        online.otvoriUlaz(t1, new OtvoriUlazCmd(false));

        postavi(t2, ana, glavna, 2, 2);
        assertTrue(mesto(primerak(t1, ana)).isPresent() && mesto(primerak(t2, ana)).isPresent());
        assertEquals(List.of(), racunari());
    }

    /**
     * Zajednički tok odbijanja zamenskog puta: Ana je ušla u T1 računarom sa oznakom, T2 istog dana je DODELJEN; {@code priprema}
     * pokvari jedan uslov, pa postavljanje na T2 upiše mesto, a {@code racunari} ostaje nepromenjen.
     */
    void zamenskiNista(java.util.function.LongConsumer priprema) {
        long t1 = test(LocalDate.now());
        long t2 = test(LocalDate.now());
        oznaka(rA, hes());
        usao(t1, ana, rA);
        priprema.accept(t1);
        List<Map<String, Object>> pre = racunari();

        postavi(t2, ana, glavna, 2, 2);
        assertEquals(2, ((Number) mesto(primerak(t2, ana)).orElseThrow().get("red")).intValue(), "mesto upisano");
        assertEquals(pre, racunari(), "racunari nepromenjen");
    }

    // ---------------------------------------------------------------- automatsko smeštanje posle ulaska (5.5)

    /**
     * Kroz ceo lanac ({@code POST /public/nalog/testovi/{id}/ulaz} sesijom RACUNAR i kolačićem {@code gfs_uredjaj}): uređaj dobije
     * oznaku, poznat računar je viđen ({@code poslednji_put}), kolačić se obnovi na 400 dana (spec 11.1 „ulaz sesijom RACUNAR
     * obnavlja oznaku”) i student sedne na mesto računara.
     */
    @Test
    void posleUlazaVezeUredjajIOsveziPoslednjiPut() throws Exception {
        long t = test(LocalDate.now());
        online.otvoriUlaz(t, new OtvoriUlazCmd(false));
        Sesija s = sesija(ana, "RACUNAR");
        String vrednost = new TokenGenerator().novi();
        String hes = TokenHash.od(vrednost);
        long id = racunar(hes, glavna, 2, 3);
        LocalDateTime pocetak = LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS);

        MvcResult r = ulaz(t, s, new Cookie(Kolacici.UREDJAJ, vrednost), 200);
        assertEquals(hes, oznakaRacunara(s.uredjajId()), "uređaj je vezan za računar");
        Map<String, Object> rac = racunar(hes).orElseThrow();
        assertEquals(id, ((Number) rac.get("id")).longValue());
        assertFalse(((LocalDateTime) rac.get("poslednji_put")).isBefore(pocetak), "računar je viđen");
        assertTrue(((LocalDateTime) rac.get("naucio")).isBefore(pocetak), "viđen računar ne uči");
        String kolacic = kolacicUredjaja(r);
        assertNotNull(kolacic, "ulaz sesijom RACUNAR obnavlja oznaku");
        assertTrue(kolacic.contains("Max-Age=34560000"), kolacic);
        assertTrue(kolacic.contains("HttpOnly") && kolacic.contains("SameSite=Lax") && kolacic.contains("Path=/"), kolacic);
        assertEquals(vrednost, kolacic.substring(kolacic.indexOf('=') + 1, kolacic.indexOf(';')), "ista oznaka");
        Map<String, Object> m = mesto(primerak(t, ana)).orElseThrow(() -> new AssertionError("student nije smešten"));
        assertEquals(List.of(glavna, 2L, 3L), List.of(((Number) m.get("ucionica_id")).longValue(),
                ((Number) m.get("red")).longValue(), ((Number) m.get("kolona")).longValue()));
        assertEquals(MestaTesta.RACUNAR, m.get("postavio"));
        assertFalse(r.getResponse().getContentAsString().contains(hes), "heš ne izlazi u odgovoru");
    }

    /**
     * Računar naučen na (1, 2): Ana uđe u T1 i sedne tamo samo na T1 ({@code RACUNAR}); T2 istog dana ostaje bez mesta dok ne uđe
     * i u njega.
     */
    @Test
    void smestaSamoNaTestUKojiJeUsao() {
        long t1 = test(LocalDate.now());
        long t2 = test(LocalDate.now());
        String hes = hes();
        racunar(hes, glavna, 1, 2);

        udji(t1, ana, rA, hes);
        Map<String, Object> m1 = mesto(primerak(t1, ana)).orElseThrow(() -> new AssertionError("nema mesta na T1"));
        assertEquals(List.of(glavna, 1L, 2L), polozajMesta(m1));
        assertEquals(MestaTesta.RACUNAR, m1.get("postavio"));
        assertTrue(((LocalDateTime) m1.get("postavljeno")).isAfter(LocalDateTime.now().minusMinutes(1)));
        assertTrue(mesto(primerak(t2, ana)).isEmpty(), "ostali testovi istog dana se ne diraju");

        udji(t2, ana, rA, hes);
        Map<String, Object> m2 = mesto(primerak(t2, ana)).orElseThrow(() -> new AssertionError("nema mesta na T2"));
        assertEquals(List.of(glavna, 1L, 2L), polozajMesta(m2));
        assertEquals(MestaTesta.RACUNAR, m2.get("postavio"));
    }

    /**
     * Smeštanje drži ključ samo testa u koji je student ušao: dok stoji posle ključa T1, druga nit (čekanje ključa najviše 2 s)
     * zaključa T2 istog dana bez greške, a T1 je zauzet.
     */
    @Test
    void drziKljucSamoSvogTesta() throws Exception {
        long t1 = test(LocalDate.now());
        long t2 = test(LocalDate.now());
        String hes = hes();
        racunar(hes, glavna, 1, 2);
        usao(t1, ana, rA);
        ExecutorService ex = Executors.newSingleThreadExecutor();
        AtomicReference<String> t2Kljuc = new AtomicReference<>();
        AtomicReference<Boolean> t1Zakljucan = new AtomicReference<>();
        try {
            raspored.kuka = k -> {
                if (k != RasporedMesta.Korak.SMESTANJE_POSLE_TESTA) return;
                try {
                    t2Kljuc.set(ex.submit(() -> zakljucajTest(t2)).get(30, TimeUnit.SECONDS));
                    t1Zakljucan.set(ex.submit(() -> testZakljucan(t1)).get(30, TimeUnit.SECONDS));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            };
            raspored.posleUlaza(ana, rA, t1, hes);
        } finally {
            ex.shutdownNow();
        }
        assertEquals("ok", t2Kljuc.get(), "T2 se zaključa bez čekanja");
        assertEquals(Boolean.TRUE, t1Zakljucan.get(), "T1 drži smeštanje");
        assertTrue(mesto(primerak(t1, ana)).isPresent(), "smeštanje je posle toga završeno");
    }

    /** Mesto računara u ovoj smeni zauzima Bora: Ana ostaje bez mesta, niko nije izbačen. */
    @Test
    void zauzetoMestoNista() {
        long t = test(LocalDate.now());
        String hes = hes();
        racunar(hes, glavna, 1, 2);
        LocalDateTime borino = LocalDateTime.now().minusHours(1).truncatedTo(ChronoUnit.MILLIS);
        mesto(t, bora, glavna, 1, 2, MestaTesta.NASTAVNIK, borino);

        udji(t, ana, rA, hes);
        assertTrue(mesto(primerak(t, ana)).isEmpty(), "Ana bez mesta");
        Map<String, Object> b = mesto(primerak(t, bora)).orElseThrow(() -> new AssertionError("Bora izbačen"));
        assertEquals(List.of(glavna, 1L, 2L), polozajMesta(b));
        assertEquals(MestaTesta.NASTAVNIK, b.get("postavio"));
        assertEquals(borino, b.get("postavljeno"));
    }

    /** Ana ima mesto koje je postavio nastavnik (i u drugoj učionici): računar ga nikad ne pomera. */
    @Test
    void nastavnikovoMestoSeNePomera() {
        long t1 = test(LocalDate.now());
        long t2 = test(LocalDate.now());
        String hes = hes();
        racunar(hes, glavna, 1, 2);
        LocalDateTime ranije = LocalDateTime.now().minusHours(1).truncatedTo(ChronoUnit.MILLIS);
        mesto(t1, ana, glavna, 3, 3, MestaTesta.NASTAVNIK, ranije);
        mesto(t2, ana, druga, 2, 2, MestaTesta.NASTAVNIK, ranije);

        udji(t1, ana, rA, hes);
        udji(t2, ana, rA, hes);
        Map<String, Object> m1 = mesto(primerak(t1, ana)).orElseThrow();
        assertEquals(List.of(glavna, 3L, 3L), polozajMesta(m1));
        assertEquals(MestaTesta.NASTAVNIK, m1.get("postavio"));
        assertEquals(ranije, m1.get("postavljeno"));
        assertEquals(List.of(druga, 2L, 2L), polozajMesta(mesto(primerak(t2, ana)).orElseThrow()));
    }

    /**
     * Preuzimanje: Ana radi T1 na računaru sa mestom (1, 1) koje je postavio računar, pa „Nastavi ovde” na drugom računaru naučenom
     * na (2, 2): na T1 se seli na (2, 2); T2 istog dana, gde je takođe na (1, 1), ostaje.
     */
    @Test
    void racunarovoMestoSeSeli() {
        long t1 = test(LocalDate.now());
        long t2 = test(LocalDate.now());
        String hes1 = hes();
        String hes2 = hes();
        racunar(hes1, glavna, 1, 1);
        racunar(hes2, glavna, 2, 2);
        udji(t1, ana, rA, hes1);
        udji(t2, ana, rA, hes1);
        assertEquals(List.of(glavna, 1L, 1L), polozajMesta(mesto(primerak(t1, ana)).orElseThrow()));
        long rA2 = uredjaj(ana, "RACUNAR");

        polaganje.ulaz(ana, rA2, t1, new UlazCmd(null, true), "1.1.1.1");
        raspored.posleUlaza(ana, rA2, t1, hes2);
        Map<String, Object> m1 = mesto(primerak(t1, ana)).orElseThrow();
        assertEquals(List.of(glavna, 2L, 2L), polozajMesta(m1));
        assertEquals(MestaTesta.RACUNAR, m1.get("postavio"));
        assertEquals(List.of(glavna, 1L, 1L), polozajMesta(mesto(primerak(t2, ana)).orElseThrow()), "samo na tom testu");
        assertEquals(1, mestaNa(t1));
    }

    /**
     * 5.5 korak 4, preuzimanje: posle Aninog ulaska sa rA primerak preuzme rA2 („Nastavi ovde”), pa zakasnelo smeštanje za rA ne
     * upisuje ništa; kontrola: isto smeštanje za rA2 smešta.
     */
    @Test
    void primerakNaDrugomUredjajuNista() {
        long t = test(LocalDate.now());
        String hes = hes();
        racunar(hes, glavna, 1, 2);
        usao(t, ana, rA);
        long rA2 = uredjaj(ana, "RACUNAR");
        polaganje.ulaz(ana, rA2, t, new UlazCmd(null, true), "1.1.1.1");

        raspored.posleUlaza(ana, rA, t, hes);
        assertTrue(mesto(primerak(t, ana)).isEmpty(), "primerak je na drugom uređaju");
        raspored.posleUlaza(ana, rA2, t, hes);
        assertEquals(List.of(glavna, 1L, 2L), polozajMesta(mesto(primerak(t, ana)).orElseThrow()), "kontrola: aktivni uređaj smešta");
    }

    /** 5.5 korak 4: poništen primerak (nastavnik ga je poništio posle ulaska) se ne smešta. */
    @Test
    void ponistenPrimerakNista() {
        korak4Nista(t -> online.ponisti(t, primerak(t, ana), null),
                t -> jdbc.update("update test_primerci set stanje = 'U_TOKU' where id = ?", primerak(t, ana)));
    }

    /** 5.5 korak 4: u zatvorenoj smeni se ne smešta. */
    @Test
    void zatvorenaSmenaNista() {
        korak4Nista(t -> jdbc.update("update test_smene set zatvorena = now(6) where test_id = ?", t),
                t -> jdbc.update("update test_smene set zatvorena = null where test_id = ?", t));
    }

    /** 5.5 korak 4: na pregledanom testu se ne smešta. */
    @Test
    void pregledanTestNista() {
        korak4Nista(t -> jdbc.update("update testovi set pregledan = 1 where id = ?", t),
                t -> jdbc.update("update testovi set pregledan = 0 where id = ?", t));
    }

    /**
     * Ana je ušla sa rA na računaru naučenom na (1, 2); dok važi {@code uslov}, smeštanje ne upiše ništa. Kontrola: posle
     * {@code vrati} isti poziv smesti, pa je baš taj uslov bio razlog.
     */
    void korak4Nista(java.util.function.LongConsumer uslov, java.util.function.LongConsumer vrati) {
        long t = test(LocalDate.now());
        String hes = hes();
        racunar(hes, glavna, 1, 2);
        usao(t, ana, rA);
        uslov.accept(t);

        raspored.posleUlaza(ana, rA, t, hes);
        assertTrue(mesto(primerak(t, ana)).isEmpty(), "nema reda");
        vrati.accept(t);
        raspored.posleUlaza(ana, rA, t, hes);
        assertEquals(List.of(glavna, 1L, 2L), polozajMesta(mesto(primerak(t, ana)).orElseThrow()), "kontrola: bez uslova smešta");
    }

    /** Smeštanje ne potvrđuje indeks (ni na testu sa potvrdom) i ništa ne uči: računar ostaje isti osim „viđen”. */
    @Test
    void nePotvrdjujeINeUci() {
        long t = test(LocalDate.now(), true, studenti);
        String hes = hes();
        racunar(hes, glavna, 1, 2);
        List<Map<String, Object>> pre = racunariBezVidjenja();

        udji(t, ana, rA, hes);
        assertEquals(List.of(glavna, 1L, 2L), polozajMesta(mesto(primerak(t, ana)).orElseThrow()));
        assertNull(jdbc.queryForObject("select identitet_potvrdjen from test_primerci where id = ?", LocalDateTime.class,
                primerak(t, ana)), "indeks nije potvrđen");
        assertNull(red(online.konzola(t), ana).identitetPotvrdjen());
        assertEquals(pre, racunariBezVidjenja(), "ništa se ne uči");
    }

    /** Review Focus 2: oznaka bez naučenog mesta (pregledač očišćen): uređaj se veže, ali niko ne sedne i nijedan računar ne nastaje. */
    @Test
    void nepoznataOznakaNistaNeSmesta() {
        long t = test(LocalDate.now());
        String stara = hes();
        racunar(stara, glavna, 1, 2);
        String nova = hes();
        List<Map<String, Object>> pre = racunari();

        udji(t, ana, rA, nova);
        assertEquals(nova, oznakaRacunara(rA), "korak 1 je upisan");
        assertTrue(mesto(primerak(t, ana)).isEmpty(), "nema mesta");
        assertEquals(pre, racunari(), "računari nepromenjeni");
        assertEquals(0, jdbc.queryForObject("select count(*) from racunari where oznaka_hes = ?", Integer.class, nova));
    }

    /**
     * Računar pomeren između koraka 2 i 6 (kuka pre poslednje naredbe; druga nit ga premesti u učionicu koju smeštanje ne drži, jer
     * izmena mesta u učionici koju drži čeka njen ključ): transakcija se poništava, mesta nema.
     */
    @Test
    void racunarPomerenIzmedjuKoraka() throws Exception {
        long treca = ucionica("Treća " + oznaka, 2, 2);
        racunarPromenjenIzmedjuKoraka(hes -> jdbc.update("update racunari set ucionica_id = ?, red = 1, kolona = 1 "
                + "where oznaka_hes = ?", treca, hes));
        assertEquals(List.of(treca, 1L, 1L), polozaj(racunari().getFirst()));
    }

    /** Isto kad je računar između koraka 2 i 6 zaboravljen (red obrisan): ništa upisano. */
    @Test
    void racunarZaboravljenIzmedjuKoraka() throws Exception {
        racunarPromenjenIzmedjuKoraka(hes -> jdbc.update("delete from racunari where oznaka_hes = ?", hes));
        assertEquals(List.of(), racunari());
    }

    void racunarPromenjenIzmedjuKoraka(java.util.function.ToIntFunction<String> promena) throws Exception {
        long t = test(LocalDate.now());
        String hes = hes();
        racunar(hes, glavna, 1, 2);
        usao(t, ana, rA);
        ExecutorService ex = Executors.newSingleThreadExecutor();
        AtomicInteger promenjeno = new AtomicInteger();
        AtomicInteger pozvana = new AtomicInteger();
        try {
            raspored.kuka = k -> {
                if (k != RasporedMesta.Korak.SMESTANJE_PRE_RACUNARA) return;
                pozvana.incrementAndGet();
                try {
                    promenjeno.set(ex.submit(() -> promena.applyAsInt(hes)).get(30, TimeUnit.SECONDS));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            };
            raspored.posleUlaza(ana, rA, t, hes);
        } finally {
            ex.shutdownNow();
        }
        assertEquals(1, pozvana.get(), "smeštanje je stiglo do koraka 6");
        assertEquals(1, promenjeno.get(), "druga nit je promenila računar bez čekanja");
        assertTrue(mesto(primerak(t, ana)).isEmpty(), "ništa upisano");
        assertEquals(hes, oznakaRacunara(rA), "korak 1 ostaje");
    }

    /**
     * Zastoj u smeštanju (kuka posle ključa T baca kao InnoDB 1213): odgovor ulaza je 200 kao bez greške, koraci 1 i 2 su upisani,
     * mesta nema.
     */
    @Test
    void greskaUSmestanjuNeObaraUlaz() throws Exception {
        long t = test(LocalDate.now());
        online.otvoriUlaz(t, new OtvoriUlazCmd(false));
        Sesija s = sesija(ana, "RACUNAR");
        String vrednost = new TokenGenerator().novi();
        String hes = TokenHash.od(vrednost);
        racunar(hes, glavna, 2, 3);
        LocalDateTime pocetak = LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS);
        AtomicInteger pozvana = new AtomicInteger();
        raspored.kuka = k -> {
            if (k == RasporedMesta.Korak.SMESTANJE_POSLE_TESTA) {
                pozvana.incrementAndGet();
                throw new DeadlockLoserDataAccessException("test", new SQLException("Deadlock found", "40001", 1213));
            }
        };

        MvcResult r = ulaz(t, s, new Cookie(Kolacici.UREDJAJ, vrednost), 200);
        assertEquals(1, pozvana.get(), "smeštanje je stiglo do ključa T");
        PolaganjeStudenta p = json.readValue(r.getResponse().getContentAsString(), PolaganjeStudenta.class);
        assertEquals(t, p.testId());
        assertTrue(p.racunar());
        assertEquals("U_TOKU", stanje(t, ana), "ulazak je upisan");
        assertEquals(hes, oznakaRacunara(s.uredjajId()), "korak 1 upisan");
        assertFalse(((LocalDateTime) racunar(hes).orElseThrow().get("poslednji_put")).isBefore(pocetak), "korak 2 upisan");
        assertTrue(mesto(primerak(t, ana)).isEmpty(), "nema reda");
        assertNotNull(kolacicUredjaja(r));
    }

    /**
     * Greška u koraku 2 (kuka posle {@code osvezi} baca kao InnoDB 1205) izlazi iz {@code posleUlaza}, a kontroler je hvata: odgovor
     * ulaza je 200 sa svojim telom i obnovljenom oznakom, korak 1 ostaje upisan, korak 2 je poništen, mesta nema.
     */
    @Test
    void greskaUKoraku2NeObaraUlaz() throws Exception {
        long t = test(LocalDate.now());
        online.otvoriUlaz(t, new OtvoriUlazCmd(false));
        Sesija s = sesija(ana, "RACUNAR");
        String vrednost = new TokenGenerator().novi();
        String hes = TokenHash.od(vrednost);
        racunar(hes, glavna, 2, 3);
        Object vidjen = racunar(hes).orElseThrow().get("poslednji_put");
        AtomicInteger pozvana = new AtomicInteger();
        raspored.kuka = k -> {
            if (k == RasporedMesta.Korak.RACUNAR_VIDJEN) {
                pozvana.incrementAndGet();
                throw new CannotAcquireLockException("test", new SQLException("Lock wait timeout exceeded", "HY000", 1205));
            }
        };

        MvcResult r = ulaz(t, s, new Cookie(Kolacici.UREDJAJ, vrednost), 200);
        assertEquals(1, pozvana.get(), "greška je nastala u koraku 2");
        PolaganjeStudenta p = json.readValue(r.getResponse().getContentAsString(), PolaganjeStudenta.class);
        assertEquals(t, p.testId());
        assertTrue(p.racunar());
        assertEquals("U_TOKU", stanje(t, ana), "ulazak je upisan");
        assertNotNull(kolacicUredjaja(r), "oznaka je obnovljena");
        assertEquals(hes, oznakaRacunara(s.uredjajId()), "korak 1 upisan");
        assertEquals(vidjen, racunar(hes).orElseThrow().get("poslednji_put"), "korak 2 poništen");
        assertTrue(mesto(primerak(t, ana)).isEmpty(), "nema reda");
    }

    /** Sesija KOD (telefon): nema oznake na uređaju, nema obnove {@code gfs_uredjaj}, nema mesta. */
    @Test
    void kodSesijaNista() throws Exception {
        long t = test(LocalDate.now(), false, studenti, false);
        online.otvoriUlaz(t, new OtvoriUlazCmd(false));
        Sesija s = sesija(ana, "KOD");
        String vrednost = new TokenGenerator().novi();
        racunar(TokenHash.od(vrednost), glavna, 2, 3);
        List<Map<String, Object>> pre = racunari();

        MvcResult r = ulaz(t, s, new Cookie(Kolacici.UREDJAJ, vrednost), 200);
        assertEquals("U_TOKU", stanje(t, ana));
        assertNull(oznakaRacunara(s.uredjajId()));
        assertNull(kolacicUredjaja(r), "telefon ne dobija oznaku");
        assertTrue(mesto(primerak(t, ana)).isEmpty());
        assertEquals(pre, racunari(), "računar nije ni viđen");
    }

    // ---------------------------------------------------------------- paralelno (spec 5.2, 11.1)

    /**
     * {@code postavi} prvi: drži ključ T posle prvog ključa dok konzola istog testa ({@code obradiIstek}) ne čeka na njega. Obe strane
     * se završe (bez 1213 i bez isteka čekanja); postavljanje vidi otvorenu smenu, konzola posle njega preda istekle i zatvori smenu,
     * a mesto ostaje upisano.
     */
    @Test
    void postaviNaspramKonzolePostaviPrvi() throws Exception {
        long t = istekaoTest();
        CountDownLatch aDrzi = new CountDownLatch(1);
        CountDownLatch pustiA = new CountDownLatch(1);
        raspored.kuka = k -> {
            if (k == RasporedMesta.Korak.POSLE_TESTOVA) {
                aDrzi.countDown();
                cekaj(pustiA);
            }
        };
        ExecutorService ex = Executors.newFixedThreadPool(2);
        try {
            Future<PostavljenoMesto> a = ex.submit(() -> postavi(t, ana, glavna, 1, 1));
            cekaj(aDrzi);
            Future<KonzolaTesta> b = ex.submit(() -> online.konzola(t));
            cekajLockWait();
            pustiA.countDown();

            KonzolaTesta ka = uspeh(a).konzola();
            KonzolaTesta kb = uspeh(b);
            assertNull(ka.smena().zatvorena(), "postavljanje je prvo: smena je još otvorena");
            assertEquals(StanjePrimerkaKonzole.RADI, red(ka, ana).stanje());
            assertEquals(List.of(glavna, 1L, 1L), polozajInfo(red(ka, ana).mesto()));
            assertNotNull(kb.smena().zatvorena(), "konzola posle postavljanja zatvori smenu");
            for (long st : List.of(ana, bora)) {
                assertEquals(StanjePrimerkaKonzole.PREDAO, red(kb, st).stanje());
                assertEquals("ISTEK", red(kb, st).nacinPredaje());
            }
            assertEquals(List.of(glavna, 1L, 1L), polozajInfo(red(kb, ana).mesto()), "konzola vidi upisano mesto");
        } finally {
            zavrsi(ex, aDrzi, pustiA);
        }
        istekPredatIMestoUpisano(t);
    }

    /**
     * Konzola prva: u svojoj transakciji zaključa test ({@code online.zakljucaj}), sačeka da {@code postavi} stane na ključ T, pa obradi
     * istek i napravi konzolu. Obe strane se završe; postavljanje posle nje vidi zatvorenu smenu i predat primerak, a mesto ipak upiše
     * (ciljni primerak se smešta i u zatvorenoj smeni).
     */
    @Test
    void postaviNaspramKonzoleKonzolaPrva() throws Exception {
        long t = istekaoTest();
        CountDownLatch bDrzi = new CountDownLatch(1);
        CountDownLatch pustiB = new CountDownLatch(1);
        ExecutorService ex = Executors.newFixedThreadPool(2);
        try {
            Future<KonzolaTesta> b = ex.submit(() -> new TransactionTemplate(transakcije).execute(st -> {
                var test = online.zakljucaj(t);
                bDrzi.countDown();
                cekaj(pustiB);
                var smena = online.smena(test);
                online.obradiIstek(test, smena);
                return online.konzola(test, smena);
            }));
            cekaj(bDrzi);
            Future<PostavljenoMesto> a = ex.submit(() -> postavi(t, ana, glavna, 1, 1));
            cekajLockWait();
            pustiB.countDown();

            KonzolaTesta kb = uspeh(b);
            KonzolaTesta ka = uspeh(a).konzola();
            assertNotNull(kb.smena().zatvorena(), "konzola je prva zatvorila smenu");
            assertNull(red(kb, ana).mesto(), "konzola je prva: mesta još nema");
            assertNotNull(ka.smena().zatvorena(), "postavljanje vidi zatvorenu smenu");
            assertEquals(StanjePrimerkaKonzole.PREDAO, red(ka, ana).stanje());
            assertEquals(List.of(glavna, 1L, 1L), polozajInfo(red(ka, ana).mesto()));
        } finally {
            zavrsi(ex, bDrzi, pustiB);
        }
        istekPredatIMestoUpisano(t);
    }

    /**
     * Predaja drži svoj primerak (P) pa traži deljeni ključ testa (FK upisa u {@code polaganja}), a {@code postavi} drži T pa traži P:
     * InnoDB prekine tačno jednu stranu (1213), niko ne čeka do isteka (1205). Prekinut {@code postavi}: izuzetak koji
     * {@code OnlineTestRest} pretvara u 409, mesta nema, predaja je upisana. Prekinuta predaja: primerak je i dalje {@code U_TOKU} bez
     * polaganja, mesto je upisano, a ponovna predaja uspe. Ni na jednoj strani nema pola izmene. Ovde {@code postavi} do zastoja još
     * ništa nije upisao, pa je lakša strana i InnoDB po pravilu prekida baš njega; granu „prekinuta predaja” sigurno prolazi
     * {@link #postaviNaspramPredajePostaviTezi()}.
     */
    @Test
    void postaviNaspramPredaje() throws Exception {
        postaviNaspramPredaje(false);
    }

    /**
     * Isti zastoj, ali je {@code postavi} teža strana: kuka {@code POSLE_TESTOVA} radi u njegovoj niti i transakciji (ista veza) i tu
     * upiše {@value #TEZINA_POSTAVI} redova u {@code pokusaji} (tabela bez stranog ključa, pa ne traži P; redove briše {@code tearDown}).
     * InnoDB zato prekida predaju, i test zahteva baš tu granu (spec 11.1): primerak {@code U_TOKU} bez {@code predato} i bez
     * polaganja, mesto upisano, ponovna predaja uspe.
     */
    @Test
    void postaviNaspramPredajePostaviTezi() throws Exception {
        postaviNaspramPredaje(true);
    }

    /** Redova koje teži {@code postavi} upiše pre zastoja (predaja do zastoja menja nekoliko redova). */
    static final int TEZINA_POSTAVI = 50;

    void postaviNaspramPredaje(boolean postaviTezi) throws Exception {
        long t = test(LocalDate.now(), false, List.of(ana));
        usao(t, ana, rA);
        online.pokreni(t);
        long pa = primerak(t, ana);
        CountDownLatch sDrzi = new CountDownLatch(1);
        CountDownLatch pustiS = new CountDownLatch(1);
        CountDownLatch aDrzi = new CountDownLatch(1);
        CountDownLatch pustiA = new CountDownLatch(1);
        raspored.kuka = k -> {
            if (k == RasporedMesta.Korak.POSLE_TESTOVA) {
                for (int i = 0; postaviTezi && i < TEZINA_POSTAVI; i++) {
                    jdbc.update("insert into pokusaji (vrsta, kljuc, vreme) values ('TEST_ULAZNI_KOD', ?, now(3))",
                            "primerak:zastoj-" + oznaka);
                }
                aDrzi.countDown();
                cekaj(pustiA);
            }
        };
        ExecutorService ex = Executors.newFixedThreadPool(2);
        Throwable gA;
        Throwable gS;
        try {
            Future<PolaganjeStudenta> s = ex.submit(() -> new TransactionTemplate(transakcije).execute(st -> {
                zakljucajPrimerak(pa);
                sDrzi.countDown();
                cekaj(pustiS);
                return polaganje.predaj(ana, rA, t);
            }));
            cekaj(sDrzi);
            Future<PostavljenoMesto> a = ex.submit(() -> postavi(t, ana, glavna, 1, 1));
            cekaj(aDrzi);
            pustiS.countDown();
            cekajLockWait();
            pustiA.countDown();
            gA = ishod(a);
            gS = ishod(s);
        } finally {
            zavrsi(ex, sDrzi, pustiS, aDrzi, pustiA);
        }

        assertTrue((gA == null) != (gS == null), "tačno jedna strana je prekinuta: postavi=" + gA + ", predaja=" + gS);
        if (postaviTezi) assertNotNull(gS, "postavi je teži, pa InnoDB prekida predaju: postavi=" + gA);
        Throwable g = gA != null ? gA : gS;
        assertTrue(sqlKodovi(g).contains(1213), "zastoj (1213): " + g);
        assertFalse(sqlKodovi(g).contains(1205), "bez isteka čekanja: " + g);
        if (gA != null) {
            assertTrue(u409(gA), "OnlineTestRest ga pretvara u 409: " + gA);
            assertTrue(mesto(pa).isEmpty(), "mesta nema");
            assertEquals("PREDAT", stanje(t, ana), "predaja je upisana");
            assertEquals(1, polaganja(t));
        } else {
            assertEquals(List.of(glavna, 1L, 1L), polozajMesta(mesto(pa).orElseThrow(() -> new AssertionError("mesto nije upisano"))));
            assertEquals("U_TOKU", stanje(t, ana), "predaja poništena");
            assertNull(jdbc.queryForObject("select predato from test_primerci where id = ?", LocalDateTime.class, pa));
            assertEquals(0, polaganja(t), "bez polaganja");
            polaganje.predaj(ana, rA, t);
            assertEquals("PREDAT", stanje(t, ana), "ponovna predaja uspe");
            assertEquals(1, polaganja(t));
            assertEquals(List.of(glavna, 1L, 1L), polozajMesta(mesto(pa).orElseThrow()), "mesto ostaje");
        }
    }

    /**
     * Smeštanje posle ulaska (pravi lanac {@code POST …/ulaz}) naspram {@code postavi} istog studenta i istog računara, u oba
     * redosleda: obe strane se završe bez isteka čekanja. Smeštanje prvo: student sedne na računar ({@code RACUNAR}), pa ga
     * postavljanje premesti i ostaje nastavnikovo mesto. Postavljanje prvo: smeštanje vidi {@code NASTAVNIK} i ništa ne radi.
     * Odgovor ulaza je uvek 200 sa upisanim koracima 1 i 2. Korak 2 se proverava kukom, a ne po {@code poslednji_put} posle oba
     * poziva ({@code postavi} uči računar i sam ga upiše): {@code RACUNAR_VIDJEN} tačno jednom, sa novim {@code poslednji_put} u
     * transakciji koraka 2, i smeštanje stiže do ključa T, što biva tek posle commit-a koraka 2. Drugi krug: drugi student, test i
     * učionica, da se krugovi ne dodiruju.
     */
    @Test
    void smestanjeNaspramPostavi() throws Exception {
        smestanjeNaspramPostavi(true, ana, glavna);
        smestanjeNaspramPostavi(false, bora, druga);
    }

    void smestanjeNaspramPostavi(boolean smestanjePrvo, long student, long ucionica) throws Exception {
        long t = test(LocalDate.now(), false, List.of(student));
        online.otvoriUlaz(t, new OtvoriUlazCmd(false));
        Sesija s = sesija(student, "RACUNAR");
        String vrednost = new TokenGenerator().novi();
        String hes = TokenHash.od(vrednost);
        racunar(hes, ucionica, 1, 2);
        LocalDateTime pocetak = LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS);
        RasporedMesta.Korak prvi = smestanjePrvo ? RasporedMesta.Korak.SMESTANJE_POSLE_TESTA : RasporedMesta.Korak.POSLE_TESTOVA;
        CountDownLatch prviDrzi = new CountDownLatch(1);
        CountDownLatch pustiPrvog = new CountDownLatch(1);
        AtomicReference<Map<String, Object>> mestoPrePostavljanja = new AtomicReference<>();
        AtomicInteger smesten = new AtomicInteger();
        AtomicInteger vidjen = new AtomicInteger();
        AtomicReference<LocalDateTime> vidjenU = new AtomicReference<>();
        AtomicInteger doKljucaT = new AtomicInteger();
        raspored.kuka = k -> {
            if (k == RasporedMesta.Korak.RACUNAR_VIDJEN) {
                vidjen.incrementAndGet();
                // nit i transakcija koraka 2 (ista veza): vidi sopstveni upis iz osvezi, pre nego što ga postavi prepiše
                vidjenU.set((LocalDateTime) racunar(hes).orElseThrow().get("poslednji_put"));
            }
            if (k == RasporedMesta.Korak.SMESTANJE_POSLE_TESTA) doKljucaT.incrementAndGet();
            if (k == prvi) {
                prviDrzi.countDown();
                cekaj(pustiPrvog);
            } else if (k == RasporedMesta.Korak.POSLE_TESTOVA) {
                mestoPrePostavljanja.set(mesto(primerak(t, student)).orElse(null));
            }
            if (k == RasporedMesta.Korak.SMESTANJE_PRE_RACUNARA) smesten.incrementAndGet();
        };
        Callable<MvcResult> smestanje = () -> ulaz(t, s, new Cookie(Kolacici.UREDJAJ, vrednost), 200);
        Callable<PostavljenoMesto> postavljanje = () -> postavi(t, student, ucionica, 3, 3);
        ExecutorService ex = Executors.newFixedThreadPool(2);
        MvcResult r;
        PostavljenoMesto pm;
        try {
            Future<MvcResult> x;
            Future<PostavljenoMesto> a;
            if (smestanjePrvo) {
                x = ex.submit(smestanje);
                cekaj(prviDrzi);
                a = ex.submit(postavljanje);
            } else {
                a = ex.submit(postavljanje);
                cekaj(prviDrzi);
                x = ex.submit(smestanje);
            }
            cekajLockWait();
            pustiPrvog.countDown();
            r = uspeh(x);
            pm = uspeh(a);
        } finally {
            zavrsi(ex, prviDrzi, pustiPrvog);
        }

        String krug = smestanjePrvo ? "smeštanje prvo: " : "postavljanje prvo: ";
        PolaganjeStudenta p = json.readValue(r.getResponse().getContentAsString(), PolaganjeStudenta.class);
        assertEquals(t, p.testId());
        assertTrue(p.racunar());
        assertEquals("U_TOKU", stanje(t, student), krug + "ulazak je upisan");
        assertEquals(hes, oznakaRacunara(s.uredjajId()), krug + "korak 1 upisan");
        assertEquals(1, vidjen.get(), krug + "korak 2 izvršen (računar viđen jednom)");
        assertNotNull(vidjenU.get(), krug + "korak 2 je pročitao računar");
        assertFalse(vidjenU.get().isBefore(pocetak), krug + "korak 2 je upisao poslednji_put");
        assertEquals(1, doKljucaT.get(), krug + "korak 2 upisan: smeštanje je posle njega stiglo do ključa T");
        if (smestanjePrvo) {
            Map<String, Object> pre = mestoPrePostavljanja.get();
            assertNotNull(pre, krug + "postavljanje vidi mesto koje je smeštanje upisalo");
            assertEquals(List.of(ucionica, 1L, 2L), polozajMesta(pre));
            assertEquals(MestaTesta.RACUNAR, pre.get("postavio"));
            assertEquals(1, smesten.get(), krug + "smeštanje je upisalo mesto");
        } else {
            assertEquals(0, smesten.get(), krug + "smeštanje vidi NASTAVNIK i ništa ne radi");
        }
        Map<String, Object> m = mesto(primerak(t, student)).orElseThrow(() -> new AssertionError(krug + "nema mesta"));
        assertEquals(List.of(ucionica, 3L, 3L), polozajMesta(m), krug + "ostaje nastavnikovo mesto");
        assertEquals(MestaTesta.NASTAVNIK, m.get("postavio"));
        assertEquals(red(pm.konzola(), student).mesto().postavljeno(), m.get("postavljeno"), krug + "red je onaj iz postavljanja");
        assertEquals(1, mestaNa(t));
        assertEquals(List.of(ucionica, 3L, 3L), polozaj(racunar(hes).orElseThrow()), krug + "računar je naučen na mestu nastavnika");
    }

    /**
     * Review Focus 1: Ana i Bora se u isto vreme postavljaju na (1, 1) iste smene. Prva drži ključ T; druga čeka na njemu, pa uspe
     * (Ana je izbačena, jer Bora nema staro mesto) ili dobije 409. U bazi je na (1, 1) uvek tačno jedan red i nijedno mesto smene nema
     * dva studenta.
     */
    @Test
    void dvaPostavljanjaNaIstoMesto() throws Exception {
        long t = test(LocalDate.now());
        usao(t, ana, rA);
        usao(t, bora, rB);
        AtomicBoolean zadrzan = new AtomicBoolean();
        CountDownLatch prviDrzi = new CountDownLatch(1);
        CountDownLatch pustiPrvog = new CountDownLatch(1);
        raspored.kuka = k -> {
            if (k == RasporedMesta.Korak.POSLE_TESTOVA && zadrzan.compareAndSet(false, true)) {
                prviDrzi.countDown();
                cekaj(pustiPrvog);
            }
        };
        ExecutorService ex = Executors.newFixedThreadPool(2);
        PostavljenoMesto prvo;
        Future<PostavljenoMesto> b;
        Throwable gB;
        try {
            Future<PostavljenoMesto> a = ex.submit(() -> postavi(t, ana, glavna, 1, 1));
            cekaj(prviDrzi);
            b = ex.submit(() -> postavi(t, bora, glavna, 1, 1));
            cekajLockWait();
            pustiPrvog.countDown();
            prvo = uspeh(a);
            gB = ishod(b);
        } finally {
            zavrsi(ex, prviDrzi, pustiPrvog);
        }

        assertEquals(List.of(glavna, 1L, 1L), polozajInfo(red(prvo.konzola(), ana).mesto()), "prvo postavljanje je uspelo");
        assertEquals(1, jdbc.queryForObject("select count(*) from mesta_na_testu where smena_id = ? and ucionica_id = ? "
                + "and red = 1 and kolona = 1", Integer.class, smenaId(t), glavna), "na (1, 1) je tačno jedan red");
        assertEquals(0, jdbc.queryForObject("select count(*) from (select 1 from mesta_na_testu where smena_id = ? "
                + "group by ucionica_id, red, kolona having count(*) > 1) x", Integer.class, smenaId(t)), "nijedno mesto sa dva studenta");
        if (gB == null) {
            KonzolaTesta drugo = uspeh(b).konzola();
            assertEquals(List.of(glavna, 1L, 1L), polozajMesta(mesto(primerak(t, bora)).orElseThrow()), "Bora je na (1, 1)");
            assertTrue(mesto(primerak(t, ana)).isEmpty(), "Ana je izbačena");
            assertNull(red(drugo, ana).mesto());
            assertEquals(List.of(glavna, 1L, 1L), polozajInfo(red(drugo, bora).mesto()));
        } else {
            assertTrue(u409(gB) || gB instanceof SystemException se && se.getCode() == 409, "drugo dobije 409: " + gB);
            assertFalse(sqlKodovi(gB).contains(1205), "bez isteka čekanja: " + gB);
            assertEquals(List.of(glavna, 1L, 1L), polozajMesta(mesto(primerak(t, ana)).orElseThrow()), "Ana ostaje na (1, 1)");
            assertTrue(mesto(primerak(t, bora)).isEmpty());
        }
    }

    /**
     * Spec 11.1 (ulaz 5.5) „1213 kad InnoDB prekine baš smeštanje”, pravim zastojem: smeštanje drži T i traži P, a predaja istog
     * studenta drži P i traži deljeni ključ T (FK upisa u {@code polaganja}). Predaja je teža (30 događaja pre predaje), pa InnoDB po
     * pravilu žrtvuje smeštanje: odgovor ulaza je i dalje 200, koraci 1 i 2 su upisani, mesta nema, predaja prolazi. Ako ipak prekine
     * predaju: student je smešten, primerak {@code U_TOKU}, ponovna predaja uspe. Niko ne čeka do isteka.
     */
    @Test
    void smestanjeNaspramPredaje() throws Exception {
        long t = test(LocalDate.now(), false, List.of(ana));
        online.otvoriUlaz(t, new OtvoriUlazCmd(false));
        online.pokreni(t);
        Sesija s = sesija(ana, "RACUNAR");
        String vrednost = new TokenGenerator().novi();
        String hes = TokenHash.od(vrednost);
        racunar(hes, glavna, 2, 3);
        LocalDateTime pocetak = LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS);
        long zastojaPre = zastoja();
        CountDownLatch xDrzi = new CountDownLatch(1);
        CountDownLatch pustiX = new CountDownLatch(1);
        AtomicInteger smesten = new AtomicInteger();
        raspored.kuka = k -> {
            if (k == RasporedMesta.Korak.SMESTANJE_POSLE_TESTA) {
                xDrzi.countDown();
                cekaj(pustiX);
            }
            if (k == RasporedMesta.Korak.SMESTANJE_PRE_RACUNARA) smesten.incrementAndGet();
        };
        ExecutorService ex = Executors.newFixedThreadPool(2);
        long pa = primerak(t, ana);
        MvcResult r;
        Throwable gS;
        try {
            Future<MvcResult> x = ex.submit(() -> ulaz(t, s, new Cookie(Kolacici.UREDJAJ, vrednost), 200));
            cekaj(xDrzi);
            Future<PolaganjeStudenta> predaja = ex.submit(() -> new TransactionTemplate(transakcije).execute(st -> {
                zakljucajPrimerak(pa);
                for (int i = 0; i < 30; i++) {
                    jdbc.update("insert into test_dogadjaji (primerak_id, vreme, vrsta) values (?, now(6), 'NAPUSTIO')", pa);
                }
                return polaganje.predaj(ana, s.uredjajId(), t);
            }));
            cekajLockWait();
            pustiX.countDown();
            r = uspeh(x);
            gS = ishod(predaja);
        } finally {
            zavrsi(ex, xDrzi, pustiX);
        }

        assertTrue(zastoja() > zastojaPre, "InnoDB je prijavio zastoj");
        PolaganjeStudenta p = json.readValue(r.getResponse().getContentAsString(), PolaganjeStudenta.class);
        assertEquals(t, p.testId());
        assertTrue(p.racunar());
        assertNotNull(kolacicUredjaja(r), "oznaka je obnovljena");
        assertEquals(hes, oznakaRacunara(s.uredjajId()), "korak 1 upisan");
        assertFalse(((LocalDateTime) racunar(hes).orElseThrow().get("poslednji_put")).isBefore(pocetak), "korak 2 upisan");
        if (gS == null) {
            assertEquals(0, smesten.get(), "smeštanje je prekinuto pre upisa");
            assertTrue(mesto(pa).isEmpty(), "mesta nema");
            assertEquals("PREDAT", stanje(t, ana), "predaja je prošla");
            assertEquals(1, polaganja(t));
        } else {
            assertTrue(sqlKodovi(gS).contains(1213), "zastoj (1213): " + gS);
            assertFalse(sqlKodovi(gS).contains(1205), "bez isteka čekanja: " + gS);
            assertEquals(List.of(glavna, 2L, 3L), polozajMesta(mesto(pa).orElseThrow(() -> new AssertionError("nije smešten"))));
            assertEquals("U_TOKU", stanje(t, ana), "predaja poništena");
            assertEquals(0, polaganja(t));
            polaganje.predaj(ana, s.uredjajId(), t);
            assertEquals("PREDAT", stanje(t, ana), "ponovna predaja uspe");
        }
    }

    // ---------------------------------------------------------------- pomoćno

    /**
     * Čeka da bar jedna veza ove baze stoji na ključu, najviše 5 s, umesto spavanja. Izvor je
     * {@code performance_schema.data_lock_waits}, a ne {@code information_schema.innodb_trx} iz plana: MySQL 8.0 u {@code innodb_trx}
     * ne prikazuje transakciju koja je do tada samo zaključavala čitanjem (još nema svoj id), pa baš ta čekanja (ključ T pre
     * prvog upisa) tamo ne bi bila vidljiva. MySQL na 3307 dele i druge trake, pa se broje samo veze ove baze.
     */
    void cekajLockWait() {
        long kraj = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < kraj) {
            Integer n = jdbc.queryForObject("""
                    select count(*) from performance_schema.data_lock_waits w
                    join performance_schema.threads t on t.thread_id = w.requesting_thread_id
                    where t.processlist_db = database()""", Integer.class);
            if (n != null && n >= 1) return;
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        fail("posle 5 s nijedna veza ove baze ne čeka ključ");
    }

    /** Čekanje na drugu nit u testu (najviše 15 s). */
    static void cekaj(CountDownLatch brana) {
        try {
            if (!brana.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("druga strana nije stigla za 15 s");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Pusti sve brane (i posle pada testa, da nijedna nit ne drži ključ dok {@code tearDown} briše) i sačeka niti. */
    static void zavrsi(ExecutorService ex, CountDownLatch... brane) throws InterruptedException {
        for (CountDownLatch b : brane) {
            while (b.getCount() > 0) b.countDown();
        }
        ex.shutdown();
        if (!ex.awaitTermination(30, TimeUnit.SECONDS)) ex.shutdownNow();
    }

    /** Rezultat strane koja mora da uspe za najviše 15 s (bez isteka čekanja). */
    static <T> T uspeh(Future<T> f) {
        try {
            return f.get(15, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw new AssertionError("strana nije uspela: " + e.getCause(), e.getCause());
        } catch (TimeoutException e) {
            throw new AssertionError("strana se nije završila za 15 s (čeka ključ do isteka?)", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    /** Izuzetak strane ili {@code null} kad je uspela; mora da se završi za najviše 15 s. */
    static Throwable ishod(Future<?> f) {
        try {
            f.get(15, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException e) {
            return e.getCause();
        } catch (TimeoutException e) {
            throw new AssertionError("strana se nije završila za 15 s (čeka ključ do isteka?)", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    /** MySQL kodovi grešaka u lancu uzroka (1213 zastoj, 1205 isteklo čekanje). */
    static Set<Integer> sqlKodovi(Throwable g) {
        Set<Integer> r = new TreeSet<>();
        for (Throwable x = g; x != null; x = x.getCause() == x ? null : x.getCause()) {
            if (x instanceof SQLException s) r.add(s.getErrorCode());
        }
        return r;
    }

    /** Isti spisak kao {@code OnlineTestRest.postaviMesto}: ti izuzeci postaju 409 {@code MESTO_SE_MENJA}. */
    static boolean u409(Throwable g) {
        return g instanceof PessimisticLockingFailureException || g instanceof jakarta.persistence.PessimisticLockException
                || g instanceof jakarta.persistence.LockTimeoutException || g instanceof DuplicateKeyException;
    }

    /** Ključ P iz tekuće transakcije (JDBC deli vezu sa JPA transakcijom). */
    void zakljucajPrimerak(long primerakId) {
        jdbc.queryForList("select id from test_primerci where id = ? for update", Long.class, primerakId);
    }

    /** Brojač zastoja servera ({@code innodb_metrics.lock_deadlocks}); druge trake ga samo povećavaju. */
    long zastoja() {
        return jdbc.queryForObject("select count from information_schema.innodb_metrics where name = 'lock_deadlocks'", Long.class);
    }

    int polaganja(long testId) {
        return jdbc.queryForObject("select count(*) from polaganja where test_id = ?", Integer.class, testId);
    }

    /** Ana i Bora su ušle, test je pokrenut i pomeren 35 min unazad (traje 30): obema je rok prošao, smena još nije zatvorena. */
    long istekaoTest() {
        long t = test(LocalDate.now(), false, List.of(ana, bora));
        usao(t, ana, rA);
        usao(t, bora, rB);
        online.pokreni(t);
        unazad(t, 35);
        return t;
    }

    /** Posle postavljanja i konzole, u bilo kom redosledu: smena zatvorena, obe predate (ISTEK, sa polaganjem), Anino mesto upisano. */
    void istekPredatIMestoUpisano(long t) {
        assertNotNull(jdbc.queryForObject("select zatvorena from test_smene where test_id = ?", LocalDateTime.class, t), "smena zatvorena");
        for (long st : List.of(ana, bora)) {
            assertEquals("PREDAT", stanje(t, st));
            assertEquals("ISTEK", jdbc.queryForObject("select nacin_predaje from test_primerci where test_id = ? and student_id = ?",
                    String.class, t, st));
        }
        assertEquals(2, polaganja(t), "obe predaje su upisale polaganje");
        Map<String, Object> m = mesto(primerak(t, ana)).orElseThrow(() -> new AssertionError("mesto nije upisano"));
        assertEquals(List.of(glavna, 1L, 1L), polozajMesta(m));
        assertEquals(MestaTesta.NASTAVNIK, m.get("postavio"));
        assertEquals(1, mestaNa(t));
    }

    static List<Long> polozajInfo(MestoInfo m) {
        assertNotNull(m, "nema mesta");
        return List.of(m.ucionicaId(), (long) m.red(), (long) m.kolona());
    }

    /** Uređaj sa poznatim tokenom kolačića {@code gfs_student} (sesija za pravi lanac). */
    record Sesija(Cookie kolacic, long uredjajId) {
    }

    Sesija sesija(long student, String nacin) {
        String token = new TokenGenerator().novi();
        Map<String, Object> red = new HashMap<>();
        red.put("student_id", student);
        red.put("token_hes", TokenHash.od(token));
        red.put("nacin", nacin);
        red.put("prvi_ulaz", LocalDateTime.now());
        red.put("poslednji_ulaz", LocalDateTime.now());
        red.put("istice", LocalDateTime.now().plusHours(4));
        return new Sesija(new Cookie(Kolacici.STUDENT, token), insert("studentski_uredjaji", red));
    }

    /** {@code POST /public/nalog/testovi/{id}/ulaz} kroz pravi lanac (isto poreklo) sa sesijom i oznakom pregledača. */
    MvcResult ulaz(long testId, Sesija s, Cookie uredjaj, int status) throws Exception {
        MvcResult r = mvc.perform(post("/public/nalog/testovi/" + testId + "/ulaz").contentType(MediaType.APPLICATION_JSON)
                .content("{\"kod\":null,\"preuzmi\":false}").cookie(s.kolacic(), uredjaj)
                .header("Sec-Fetch-Site", "same-origin")).andReturn();
        assertEquals(status, r.getResponse().getStatus(), r.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return r;
    }

    /** Zaglavlje {@code Set-Cookie} oznake {@code gfs_uredjaj} ili {@code null}. */
    static String kolacicUredjaja(MvcResult r) {
        return r.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(h -> h.startsWith(Kolacici.UREDJAJ + "=")).findFirst().orElse(null);
    }

    /** Ulaz sesijom računara pa smeštanje sa tom oznakom (kao {@code NalogTestoviRest.ulaz}). */
    void udji(long testId, long studentId, long uredjaj, String hes) {
        usao(testId, studentId, uredjaj);
        raspored.posleUlaza(studentId, uredjaj, testId, hes);
    }

    static List<Long> polozajMesta(Map<String, Object> m) {
        return List.of(((Number) m.get("ucionica_id")).longValue(), ((Number) m.get("red")).longValue(),
                ((Number) m.get("kolona")).longValue());
    }

    /** Računari bez {@code poslednji_put} (koji smeštanje sme da osveži: korak 2). */
    List<Map<String, Object>> racunariBezVidjenja() {
        return jdbc.queryForList("select id, oznaka_hes, ucionica_id, red, kolona, opis, naucio from racunari "
                + "where ucionica_id in (" + ids(napravljene) + ") order by id");
    }

    /** Ključ na testu iz sopstvene veze, sa čekanjem najviše 2 s (isteklo čekanje = greška 1205); vraća „ok”. */
    String zakljucajTest(long testId) {
        return jdbc.execute((ConnectionCallback<String>) c -> {
            try (Statement st = c.createStatement()) {
                st.execute("set session innodb_lock_wait_timeout = 2");
                try (PreparedStatement ps = c.prepareStatement("select id from testovi where id = ? for update")) {
                    ps.setLong(1, testId);
                    ps.executeQuery().close();
                }
                return "ok";
            } finally {
                try (Statement st = c.createStatement()) {
                    st.execute("set session innodb_lock_wait_timeout = default");
                }
            }
        });
    }

    /** Da li je red testa upravo zaključan tuđom transakcijom ({@code NOWAIT}: zaključan red je odmah greška 3572). */
    boolean testZakljucan(long testId) {
        try {
            jdbc.queryForList("select id from testovi where id = ? for update nowait", Long.class, testId);
            return false;
        } catch (DataAccessException e) {
            for (Throwable x = e; x != null; x = x.getCause()) {
                if (x instanceof SQLException s && s.getErrorCode() == 3572) return true;
            }
            throw e;
        }
    }

    PostavljenoMesto postavi(long testId, long studentId, long ucionica, int red, int kolona) {
        return raspored.postavi(testId, primerak(testId, studentId), new MestoCmd(ucionica, red, kolona, null, null));
    }

    /** Online test sa sva tri studenta, bez potvrde identiteta (računar obavezan; svi ulasci su sesijom računara). */
    long test(LocalDate datum) {
        return test(datum, false, studenti);
    }

    long test(LocalDate datum, boolean potvrda, List<Long> ko) {
        return test(datum, potvrda, ko, true);
    }

    long test(LocalDate datum, boolean potvrda, List<Long> ko, boolean samoRacunar) {
        OnlineTest t = online.kreiraj(new NoviOnlineTestCmd(sablon, grupa, tip, datum, 30, null, null, ko,
                samoRacunar, potvrda, PrikazPoena.NA_OBJAVI, true));
        synchronized (testovi) {
            testovi.add(t.testId());
        }
        return t.testId();
    }

    /** Ulaz sesijom računara (ulaz testa se otvori ako nije). */
    void usao(long testId, long studentId, long uredjaj) {
        if (jdbc.queryForObject("select ulaz_otvoren from test_smene where test_id = ?", LocalDateTime.class, testId) == null) {
            online.otvoriUlaz(testId, new OtvoriUlazCmd(false));
        }
        polaganje.ulaz(studentId, uredjaj, testId, new UlazCmd(null, false), "1.1.1.1");
    }

    void unazad(long testId, int min) {
        jdbc.update("update test_smene set pokrenuta = pokrenuta - interval ? minute, rok = rok - interval ? minute, "
                + "otkucaj = otkucaj - interval ? minute, ulaz_otvoren = ulaz_otvoren - interval ? minute where test_id = ?",
                min, min, min, min, testId);
        jdbc.update("update test_primerci set usao = usao - interval ? minute where test_id = ? and usao is not null", min, testId);
    }

    long primerak(long testId, long studentId) {
        return jdbc.queryForObject("select id from test_primerci where test_id = ? and student_id = ?", Long.class, testId, studentId);
    }

    String stanje(long testId, long studentId) {
        return jdbc.queryForObject("select stanje from test_primerci where test_id = ? and student_id = ?", String.class,
                testId, studentId);
    }

    long smenaId(long testId) {
        return jdbc.queryForObject("select id from test_smene where test_id = ?", Long.class, testId);
    }

    /** Mesto primerka (JDBC, kao da ga je neko već postavio). */
    void mesto(long testId, long studentId, long ucionica, int red, int kolona, String postavio, LocalDateTime postavljeno) {
        jdbc.update("insert into mesta_na_testu (primerak_id, smena_id, ucionica_id, red, kolona, postavio, postavljeno) "
                + "values (?, ?, ?, ?, ?, ?, ?)", primerak(testId, studentId), smenaId(testId), ucionica, red, kolona, postavio,
                postavljeno);
    }

    /** Red {@code mesta_na_testu} primerka ili prazno. */
    Optional<Map<String, Object>> mesto(long primerakId) {
        return jdbc.queryForList("select * from mesta_na_testu where primerak_id = ?", primerakId).stream().findFirst();
    }

    int mestaNa(long testId) {
        return jdbc.queryForObject("select count(*) from mesta_na_testu m join test_primerci p on p.id = m.primerak_id "
                + "where p.test_id = ?", Integer.class, testId);
    }

    /** Učionica JDBC-om; {@code tearDown} je briše (kaskadom računare i mesta). */
    long ucionica(String naziv, int redovi, int kolone) {
        long id = insert("ucionice", Map.of("naziv", naziv, "redovi", redovi, "kolone", kolone));
        napravljene.add(id);
        return id;
    }

    /** Nova oznaka računara (SHA-256 izmišljene vrednosti kolačića {@code gfs_uredjaj}). */
    static String hes() {
        return TokenHash.od(UUID.randomUUID().toString());
    }

    /** Veže RACUNAR uređaj (sesiju) za računar, kao korak 1 posle ulaska (5.5). */
    void oznaka(long uredjajId, String hes) {
        jdbc.update("update studentski_uredjaji set oznaka_racunara_hes = ? where id = ?", hes, uredjajId);
    }

    String oznakaRacunara(long uredjajId) {
        return jdbc.queryForObject("select oznaka_racunara_hes from studentski_uredjaji where id = ?", String.class, uredjajId);
    }

    /** Računar sa naučenim mestom (JDBC); nestaje sa učionicom u {@code tearDown}. */
    long racunar(String hes, long ucionica, int red, int kolona) {
        LocalDateTime ranije = LocalDateTime.now().minusDays(1).truncatedTo(ChronoUnit.MILLIS);
        return insert("racunari", Map.of("oznaka_hes", hes, "ucionica_id", ucionica, "red", red, "kolona", kolona,
                "naucio", ranije, "poslednji_put", ranije));
    }

    /** Red {@code racunari} sa tom oznakom ili prazno. */
    Optional<Map<String, Object>> racunar(String hes) {
        return jdbc.queryForList("select * from racunari where oznaka_hes = ?", hes).stream().findFirst();
    }

    /** Svi računari u učionicama ovog testa, po id-u (snimak za poređenje „nepromenjen”). */
    List<Map<String, Object>> racunari() {
        return jdbc.queryForList("select id, oznaka_hes, ucionica_id, red, kolona, opis, naucio, poslednji_put from racunari "
                + "where ucionica_id in (" + ids(napravljene) + ") order by id");
    }

    static List<Long> polozaj(Map<String, Object> racunar) {
        return List.of(((Number) racunar.get("ucionica_id")).longValue(), ((Number) racunar.get("red")).longValue(),
                ((Number) racunar.get("kolona")).longValue());
    }

    /** Za svaku učionicu: da li je njen red upravo zaključan tuđom transakcijom (proba iz druge niti, svojom vezom). */
    Map<Long, Boolean> zakljucane(ExecutorService ex, long... ucionice) {
        Map<Long, Boolean> r = new HashMap<>();
        for (long u : ucionice) {
            try {
                r.put(u, ex.submit(() -> zakljucana(u)).get(30, TimeUnit.SECONDS));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        return r;
    }

    /**
     * {@code FOR UPDATE NOWAIT} van transakcije (autocommit, ključ se odmah pušta): slobodan red prolazi, a zaključan MySQL odmah
     * odbija greškom 3572 umesto da čeka; svaka druga greška ide dalje.
     */
    boolean zakljucana(long ucionica) {
        try {
            jdbc.queryForList("select id from ucionice where id = ? for update nowait", Long.class, ucionica);
            return false;
        } catch (DataAccessException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof SQLException s && s.getErrorCode() == 3572) return true;
            }
            throw e;
        }
    }

    static StudentKonzole red(KonzolaTesta k, long studentId) {
        return k.studenti().stream().filter(x -> x.studentId() == studentId).findFirst().orElseThrow();
    }

    /** Samo zadate kolone: bez {@code usingColumns} SimpleJdbcInsert šalje NULL za ostale, a CI MySQL tada ne primenjuje DEFAULT. */
    long insert(String tabela, Map<String, Object> red) {
        return new SimpleJdbcInsert(jdbc).withTableName(tabela).usingColumns(red.keySet().toArray(String[]::new))
                .usingGeneratedKeyColumns("id").executeAndReturnKey(red).longValue();
    }

    long grupa(Long roditelj, String naziv, String polja) {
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

    void varijanta(long g, String naziv, double odgovor) {
        String svgId = UUID.randomUUID().toString();
        String resenje = UUID.randomUUID().toString();
        for (String id : List.of(svgId, resenje)) {
            jdbc.update("insert into mediji (id, naziv, mime, velicina, vrsta, kreirano) "
                    + "values (?, 'render.svg', 'image/svg+xml', 10, 'RENDER_SVG', now(6))", id);
            mediji.add(id);
        }
        Map<String, Object> red = new HashMap<>();
        red.put("grupa_id", g);
        red.put("rb", (int) (odgovor / 10));
        red.put("naziv", naziv);
        red.put("tekst", "Koliko je " + naziv);
        red.put("odgovori", "{\"a\":{\"broj\":" + odgovor + "}}");
        red.put("status", "AKTIVNA");
        red.put("izvor", "RUCNO");
        red.put("ikad_odobrena", true);
        red.put("render_status", "OK");
        red.put("render_svg_id", svgId);
        red.put("render_resenje_svg_id", resenje);
        red.put("kreirano", LocalDateTime.now());
        red.put("izmenjeno", LocalDateTime.now());
        red.put("nivo", 2);
        insert("varijante", red);
    }

    long uredjaj(long student, String nacin) {
        Map<String, Object> red = new HashMap<>();
        red.put("student_id", student);
        red.put("token_hes", TokenHash.od(UUID.randomUUID().toString()));
        red.put("nacin", nacin);
        red.put("prvi_ulaz", LocalDateTime.now());
        red.put("poslednji_ulaz", LocalDateTime.now());
        red.put("istice", LocalDateTime.now().plusDays(1));
        return insert("studentski_uredjaji", red);
    }

    static String ids(List<Long> l) {
        return l.isEmpty() ? "-1" : String.join(",", l.stream().map(String::valueOf).toList());
    }

    static void greska(int kod, String poruka, Executable poziv) {
        SystemException e = assertThrows(SystemException.class, poziv);
        assertEquals(kod, e.getCode(), e.getMessage());
        if (poruka != null) assertEquals(poruka, e.getMessage());
    }
}
