package tri.novica.gfssystem.service.test;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import tri.novica.gfssystem.dto.test.online.*;
import tri.novica.gfssystem.entity.test.PrikazPoena;
import tri.novica.gfssystem.entity.test.RezimTesta;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.uzivo.TokenHash;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Mesto studenta na online testu nad pravom MySQL bazom (spec učionica 5.1-5.3, 7.1): postavljanje sa prenosom na online testove
 * istog dana, zamena i izbacivanje po smeni, uklanjanje, provere tela i stanja, potvrda indeksa posle commit-a, učenje računara
 * (5.4: direktni i zamenski put). Bez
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

    // ---------------------------------------------------------------- pomoćno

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
