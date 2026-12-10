package tri.novica.gfssystem.service.test;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessException;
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
import tri.novica.gfssystem.security.PrijavaTestUtil;
import tri.novica.gfssystem.service.prijava.NastavnikSesijaServis;
import tri.novica.gfssystem.service.uzivo.TokenHash;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Detalji primerka za raširenu karticu nad pravom MySQL bazom (spec učionica 7.3, 11.1): događaji po vremenu pa po id-u, aktivni
 * uređaj sa naučenim mestom računara, 404 za tuđ i nepostojeći primerak, čitanje bez ključeva i bez obrade isteka, i JSON bez
 * oznake računara ili njenog heša. Sve kroz pravi lanac ({@code GET /test/{id}/online/primerci/{pid}/detalji} kao nastavnik). Bez
 * {@code @Transactional}: svaki poziv servisa se commit-uje, test čisti za sobom (testove, kaskadom primerke i događaje, i učionicu
 * koju je napravio, kaskadom računare; posađenu glavnu ne dira).
 */
@SpringBootTest
@AutoConfigureMockMvc
class DetaljiOnlineTestaDbTest {

    static final String SEMA = """
            [{"kljuc":"a","oznaka":"a)","tip":"BROJ","odstupanje":0,"odstupanjeTip":"APSOLUTNO"}]""";
    static final String OPIS = "Chrome na Windowsu";

    @Autowired OnlineTestService online;
    @Autowired PolaganjeOnlineTesta polaganje;
    @Autowired SablonTestaService sabloni;
    @Autowired NastavnikSesijaServis nastavnici;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transakcije;
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;

    long predmet, grupa, tip, koren, list, sablon;
    long ana, bora, ceca;
    /** Ana i Ceca imaju uređaj RACUNAR (4 h), Bora uređaj KOD (telefon, duga sesija od 365 dana). */
    long rA, kB, rC;
    long ucionica;
    final List<Long> studenti = new ArrayList<>();
    final List<String> mediji = new ArrayList<>();
    final List<Long> testovi = new ArrayList<>();
    final List<Long> napravljene = new ArrayList<>();
    String oznaka;
    String kolacic;

    @BeforeEach
    void setUp() {
        oznaka = UUID.randomUUID().toString().substring(0, 8);
        predmet = insert("predmeti", Map.of("naziv", "Detalji primerka DB " + oznaka));
        grupa = insert("grupe", Map.of("naziv", "DP " + oznaka, "godina_upisa", 2026));
        tip = insert("tipovi_testa", Map.of("naziv", "Kolokvijum " + oznaka, "predmet_id", predmet, "aktivan", true));
        for (String ime : List.of("Ana", "Bora", "Ceca")) {
            studenti.add(insert("studenti", Map.of("ime", ime, "prezime", "Detalji" + oznaka, "godina", 2026,
                    "indeks", "GD" + (100 + studenti.size()) + oznaka.substring(0, 3), "grupa_id", grupa)));
        }
        ana = studenti.get(0);
        bora = studenti.get(1);
        ceca = studenti.get(2);
        rA = uredjaj(ana, "RACUNAR");
        kB = uredjaj(bora, "KOD");
        rC = uredjaj(ceca, "RACUNAR");
        koren = grupa(null, "Koren", "[]");
        list = grupa(koren, "Sabiranje", SEMA);
        for (int n = 1; n <= 4; n++) varijanta(list, "V" + n, 10.0 * n);
        sablon = sabloni.kreiraj(new SablonCmd(predmet, tip, "Šablon " + oznaka, null, 45, RezimTesta.POJEDINACNO, 1, 5,
                List.of(new StavkaSablonaCmd("Zadatak 1", 10, 1, List.of(2), false, false, List.of(list))), null, null, null)).id();
        ucionica = ucionica("Glavna " + oznaka, 5, 3);
        kolacic = PrijavaTestUtil.nastavnickiKolacic(nastavnici);
    }

    @AfterEach
    void tearDown() {
        for (Long t : testovi) {
            jdbc.update("delete from polaganja where test_id = ?", t);
            jdbc.update("delete from testovi where id = ?", t);
        }
        if (!napravljene.isEmpty()) jdbc.update("delete from ucionice where id in (" + ids(napravljene) + ")");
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

    // ---------------------------------------------------------------- događaji

    /**
     * Svi događaji primerka po vremenu pa po id-u: dva upisana sa istim vremenom ostaju u redosledu upisa, a kasnije upisan događaj
     * sa ranijim vremenom ide prvi. {@code VRATIO} sa ekrana nosi trajanje u ms kao string.
     */
    @Test
    void dogadjajiPoVremenuPaId() throws Exception {
        long t = test(List.of(ana), true);
        usao(t, ana, rA);
        long pa = primerak(t, ana);
        polaganje.dogadjaj(ana, rA, t, new DogadjajCmd("NAPUSTIO", null));
        polaganje.dogadjaj(ana, rA, t, new DogadjajCmd("VRATIO", 4200L));
        LocalDateTime kasnije = LocalDateTime.now().plusHours(1).truncatedTo(ChronoUnit.MILLIS);
        LocalDateTime ranije = LocalDateTime.now().minusHours(1).truncatedTo(ChronoUnit.MILLIS);
        dogadjaj(pa, kasnije, "NAPUSTIO", null);
        dogadjaj(pa, kasnije, "VRATIO", "999");
        dogadjaj(pa, ranije, "PREUZEO", null);

        DetaljiPrimerka d = detalji(t, pa);
        assertEquals(List.of("PREUZEO", "USAO", "NAPUSTIO", "VRATIO", "NAPUSTIO", "VRATIO"),
                d.dogadjaji().stream().map(DogadjajTesta::vrsta).toList());
        assertEquals(new DogadjajTesta(ranije, "PREUZEO", null), d.dogadjaji().getFirst());
        assertEquals("4200", d.dogadjaji().get(3).detalj(), "VRATIO sa ekrana: ms kao string");
        assertEquals(List.of(new DogadjajTesta(kasnije, "NAPUSTIO", null), new DogadjajTesta(kasnije, "VRATIO", "999")),
                d.dogadjaji().subList(4, 6), "isto vreme: redosled upisa (id)");
        assertEquals(pa, d.primerakId());
        assertEquals(jdbc.queryForObject("select usao from test_primerci where id = ?", LocalDateTime.class, pa), d.usao());
        assertNull(d.predato());
        assertNull(d.nacinPredaje());
    }

    // ---------------------------------------------------------------- uređaj

    /** Aktivni uređaj RACUNAR sa oznakom računara koji je naučio mesto: učionica (id i naziv), red, kolona i opis uređaja. */
    @Test
    void uredjajRacunarSaMestom() throws Exception {
        long t = test(List.of(ana), true);
        usao(t, ana, rA);
        opis(rA, OPIS);
        String hes = hes();
        oznaka(rA, hes);
        racunar(hes, ucionica, 2, 3);

        DetaljiPrimerka d = detalji(t, primerak(t, ana));
        assertEquals(new UredjajPrimerka("RACUNAR", OPIS, new MestoRacunara(ucionica, "Glavna " + oznaka, 2, 3), false), d.uredjaj());
    }

    /** RACUNAR bez oznake, pa RACUNAR sa oznakom koju nijedan računar nije naučio: uređaj je tu, {@code racunar} je {@code null}. */
    @Test
    void uredjajRacunarBezOznakeIliBezReda() throws Exception {
        long t = test(List.of(ana), true);
        usao(t, ana, rA);
        opis(rA, OPIS);
        long pa = primerak(t, ana);

        assertEquals(new UredjajPrimerka("RACUNAR", OPIS, null, false), detalji(t, pa).uredjaj(), "bez oznake");
        oznaka(rA, hes());
        assertEquals(new UredjajPrimerka("RACUNAR", OPIS, null, false), detalji(t, pa).uredjaj(), "oznaka bez reda u racunari");
    }

    /**
     * Uređaj KOD (telefon): {@code racunar} je {@code null} i kad bi uređaj imao oznaku naučenog računara (pravilo je po načinu);
     * opis {@code null} ostaje {@code null}. Posle predaje: vreme predaje i način {@code STUDENT}.
     */
    @Test
    void uredjajKod() throws Exception {
        long t = test(List.of(bora), false);
        usao(t, bora, kB);
        String hes = hes();
        oznaka(kB, hes);
        racunar(hes, ucionica, 1, 1);
        long pb = primerak(t, bora);

        assertEquals(new UredjajPrimerka("KOD", null, null, false), detalji(t, pb).uredjaj(), "duga KOD sesija (telefon)");

        online.pokreni(t);
        polaganje.predaj(bora, kB, t);
        DetaljiPrimerka d = detalji(t, pb);
        assertEquals("STUDENT", d.nacinPredaje());
        assertEquals(jdbc.queryForObject("select predato from test_primerci where id = ?", LocalDateTime.class, pb), d.predato());
        assertNotNull(d.predato());
    }

    /**
     * {@code kratka} (nalaz 8 završnog pregleda): kratka KOD sesija (prijava kodom bez „Zapamti me”, kakva je na računaru u učionici)
     * je {@code KOD} čiji {@code istice} nije više od jednog dana posle {@code prvi_ulaz}, isto pravilo kao {@code StudentskaPrijava.kratka}
     * prijave na računaru. Duga KOD sesija (telefon), LTI (12 h) i RACUNAR (4 h) nisu kratke ni kad traju manje od dana.
     */
    @Test
    void uredjajKratkaKodSesija() throws Exception {
        long t = test(List.of(bora), false);
        usao(t, bora, kB);
        long pb = primerak(t, bora);
        long dan = TimeUnit.DAYS.toMillis(1);

        assertFalse(detalji(t, pb).uredjaj().kratka(), "duga KOD sesija (365 dana)");
        trajanje(kB, "KOD", TimeUnit.HOURS.toMillis(12));
        assertEquals(new UredjajPrimerka("KOD", null, null, true), detalji(t, pb).uredjaj(), "kratka KOD sesija (12 h)");
        trajanje(kB, "KOD", dan);
        assertTrue(detalji(t, pb).uredjaj().kratka(), "tačno jedan dan je još kratka");
        trajanje(kB, "KOD", dan + 1);
        assertFalse(detalji(t, pb).uredjaj().kratka(), "jedan dan i 1 ms nije kratka");
        trajanje(kB, "LTI", TimeUnit.HOURS.toMillis(12));
        assertEquals(new UredjajPrimerka("LTI", null, null, false), detalji(t, pb).uredjaj(), "LTI nikad nije kratka");
        trajanje(kB, "RACUNAR", TimeUnit.HOURS.toMillis(4));
        assertEquals(new UredjajPrimerka("RACUNAR", null, null, false), detalji(t, pb).uredjaj(), "RACUNAR nikad nije kratka");
    }

    /** Ceca još nije ušla: nema aktivnog uređaja ni ulaska, događaja nema. */
    @Test
    void bezAktivnogUredjaja() throws Exception {
        long t = test(List.of(ana, ceca), true);
        usao(t, ana, rA);
        DetaljiPrimerka d = detalji(t, primerak(t, ceca));
        assertNull(d.uredjaj());
        assertNull(d.usao());
        assertEquals(List.of(), d.dogadjaji());
    }

    // ---------------------------------------------------------------- 404

    /** Primerak drugog testa i primerak koji ne postoji: 404 {@code Primerak ne postoji.} */
    @Test
    void drugiTestINepostojeci404() throws Exception {
        long t1 = test(List.of(ana), true);
        long t2 = test(List.of(ana), true);
        long drugi = primerak(t2, ana);
        greska(t1, drugi, 404, OnlineTestService.NEMA_PRIMERKA);
        long nema = jdbc.queryForObject("select coalesce(max(id), 0) + 1000 from test_primerci", Long.class);
        greska(t1, nema, 404, OnlineTestService.NEMA_PRIMERKA);
        greska(nema, drugi, 404, OnlineTestService.NEMA_PRIMERKA);
    }

    // ---------------------------------------------------------------- bez ključeva i bez isteka

    /**
     * Druga nit drži {@code SELECT … FOR UPDATE} na testu i na primerku (kao {@code RasporedMesta} ili predaja); detalji se vrate
     * odmah (za manje od 2 s), dok ključ i dalje stoji.
     */
    @Test
    void neCekaKljuc() throws Exception {
        long t = test(List.of(ana), true);
        usao(t, ana, rA);
        long pa = primerak(t, ana);
        CountDownLatch drzi = new CountDownLatch(1);
        CountDownLatch pusti = new CountDownLatch(1);
        ExecutorService ex = Executors.newFixedThreadPool(2);
        try {
            Future<?> kljuc = ex.submit(() -> new TransactionTemplate(transakcije).executeWithoutResult(s -> {
                jdbc.queryForList("select id from testovi where id = ? for update", Long.class, t);
                jdbc.queryForList("select id from test_primerci where id = ? for update", Long.class, pa);
                drzi.countDown();
                cekaj(pusti);
            }));
            cekaj(drzi);
            assertTrue(zakljucan("testovi", t), "druga nit drži ključ na testu");

            long pre = System.nanoTime();
            Future<String> odgovor = ex.submit(() -> detaljiJson(t, pa));
            String telo;
            try {
                telo = odgovor.get(2, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                fail("detalji čekaju ključ na testu");
                return;
            }
            assertTrue(System.nanoTime() - pre < TimeUnit.SECONDS.toNanos(2));
            assertEquals(pa, json.readValue(telo, DetaljiPrimerka.class).primerakId());
            assertTrue(zakljucan("testovi", t), "ključ je stajao sve vreme");

            pusti.countDown();
            kljuc.get(15, TimeUnit.SECONDS);
        } finally {
            while (drzi.getCount() > 0) drzi.countDown();
            while (pusti.getCount() > 0) pusti.countDown();
            ex.shutdown();
            if (!ex.awaitTermination(30, TimeUnit.SECONDS)) ex.shutdownNow();
        }
    }

    /**
     * Rok je prošao (test traje 30 min, pokrenut pre 35), a niko još nije obradio istek: detalji ne predaju primerak i ne zatvaraju
     * smenu (vide se kao pre isteka). Kontrola: konzola, koja istek obrađuje, posle toga preda primerak (ISTEK).
     */
    @Test
    void neObradjujeIstek() throws Exception {
        long t = test(List.of(ana), true);
        usao(t, ana, rA);
        online.pokreni(t);
        unazad(t, 35);
        long pa = primerak(t, ana);

        DetaljiPrimerka d = detalji(t, pa);
        assertNull(d.predato());
        assertNull(d.nacinPredaje());
        assertEquals("U_TOKU", stanje(pa));
        assertNull(zatvorena(t), "smena otvorena");
        assertEquals(0, jdbc.queryForObject("select count(*) from polaganja where test_id = ?", Integer.class, t));

        online.konzola(t);
        assertEquals("PREDAT", stanje(pa), "kontrola: rok je stvarno prošao");
        assertEquals("ISTEK", detalji(t, pa).nacinPredaje());
    }

    // ---------------------------------------------------------------- JSON

    /** Ključevi redom kao u ugovoru; ni u jednom polju nema oznake računara, njenog heša ni heša tokena uređaja. */
    @Test
    void jsonBezOznake() throws Exception {
        long t = test(List.of(ana), true);
        usao(t, ana, rA);
        opis(rA, OPIS);
        String hes = hes();
        oznaka(rA, hes);
        racunar(hes, ucionica, 4, 2);
        polaganje.dogadjaj(ana, rA, t, new DogadjajCmd("NAPUSTIO", null));
        long pa = primerak(t, ana);

        String telo = detaljiJson(t, pa);
        assertFalse(telo.contains("oznaka"), telo);
        assertFalse(telo.contains("hes"), telo);
        assertFalse(telo.contains(hes), telo);
        assertFalse(telo.contains(hes.toUpperCase(Locale.ROOT)), telo);
        String token = jdbc.queryForObject("select token_hes from studentski_uredjaji where id = ?", String.class, rA);
        assertFalse(telo.contains(token), "heš tokena uređaja");

        @SuppressWarnings("unchecked")
        Map<String, Object> k = json.readValue(telo, LinkedHashMap.class);
        assertEquals(List.of("primerakId", "usao", "predato", "nacinPredaje", "uredjaj", "dogadjaji"), List.copyOf(k.keySet()));
        @SuppressWarnings("unchecked")
        Map<String, Object> u = (Map<String, Object>) k.get("uredjaj");
        assertEquals(List.of("nacin", "opis", "racunar", "kratka"), List.copyOf(u.keySet()));
        @SuppressWarnings("unchecked")
        Map<String, Object> r = (Map<String, Object>) u.get("racunar");
        assertEquals(List.of("ucionicaId", "ucionica", "red", "kolona"), List.copyOf(r.keySet()));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> dogadjaji = (List<Map<String, Object>>) k.get("dogadjaji");
        assertEquals(List.of("vreme", "vrsta", "detalj"), List.copyOf(dogadjaji.getFirst().keySet()));
    }

    // ---------------------------------------------------------------- pomoćno

    /** {@code GET /test/{id}/online/primerci/{pid}/detalji} kroz pravi lanac, kao nastavnik. */
    MvcResult zahtev(long testId, long primerakId) throws Exception {
        return mvc.perform(get("/test/" + testId + "/online/primerci/" + primerakId + "/detalji")
                .with(PrijavaTestUtil.kaoNastavnik(kolacic))).andReturn();
    }

    String detaljiJson(long testId, long primerakId) throws Exception {
        MvcResult r = zahtev(testId, primerakId);
        String telo = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(200, r.getResponse().getStatus(), telo);
        return telo;
    }

    DetaljiPrimerka detalji(long testId, long primerakId) throws Exception {
        return json.readValue(detaljiJson(testId, primerakId), DetaljiPrimerka.class);
    }

    void greska(long testId, long primerakId, int status, String poruka) throws Exception {
        MvcResult r = zahtev(testId, primerakId);
        String telo = r.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(status, r.getResponse().getStatus(), telo);
        assertEquals(poruka, json.readTree(telo).get("reason").asString(), telo);
    }

    /** Ključ na redu tabele iz tuđe transakcije ({@code NOWAIT} van transakcije: zaključan red je odmah greška 3572). */
    boolean zakljucan(String tabela, long id) {
        try {
            jdbc.queryForList("select id from " + tabela + " where id = ? for update nowait", Long.class, id);
            return false;
        } catch (DataAccessException e) {
            for (Throwable x = e; x != null; x = x.getCause()) {
                if (x instanceof SQLException s && s.getErrorCode() == 3572) return true;
            }
            throw e;
        }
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

    /** Online test danas za date studente, bez potvrde identiteta. */
    long test(List<Long> ko, boolean samoRacunar) {
        OnlineTest t = online.kreiraj(new NoviOnlineTestCmd(sablon, grupa, tip, LocalDate.now(), 30, null, null, ko,
                samoRacunar, false, PrikazPoena.NA_OBJAVI, true));
        testovi.add(t.testId());
        return t.testId();
    }

    /** Ulaz uređajem (ulaz testa se otvori ako nije). */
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

    String stanje(long primerakId) {
        return jdbc.queryForObject("select stanje from test_primerci where id = ?", String.class, primerakId);
    }

    LocalDateTime zatvorena(long testId) {
        return jdbc.queryForObject("select zatvorena from test_smene where test_id = ?", LocalDateTime.class, testId);
    }

    /** Događaj primerka sa zadatim vremenom (JDBC, kao da ga je upisao ekran). */
    void dogadjaj(long primerakId, LocalDateTime vreme, String vrsta, String detalj) {
        jdbc.update("insert into test_dogadjaji (primerak_id, vreme, vrsta, detalj) values (?, ?, ?, ?)",
                primerakId, vreme, vrsta, detalj);
    }

    /** Učionica JDBC-om; {@code tearDown} je briše (kaskadom računare). */
    long ucionica(String naziv, int redovi, int kolone) {
        long id = insert("ucionice", Map.of("naziv", naziv, "redovi", redovi, "kolone", kolone));
        napravljene.add(id);
        return id;
    }

    /** Nova oznaka računara (SHA-256 izmišljene vrednosti kolačića {@code gfs_uredjaj}). */
    static String hes() {
        return TokenHash.od(UUID.randomUUID().toString());
    }

    /** Veže uređaj (sesiju) za oznaku računara, kao korak 1 posle ulaska (5.5). */
    void oznaka(long uredjajId, String hes) {
        jdbc.update("update studentski_uredjaji set oznaka_racunara_hes = ? where id = ?", hes, uredjajId);
    }

    void opis(long uredjajId, String opis) {
        jdbc.update("update studentski_uredjaji set opis = ? where id = ?", opis, uredjajId);
    }

    /** Računar sa naučenim mestom (JDBC); nestaje sa učionicom u {@code tearDown}. */
    long racunar(String hes, long ucionica, int red, int kolona) {
        LocalDateTime ranije = LocalDateTime.now().minusDays(1).truncatedTo(ChronoUnit.MILLIS);
        return insert("racunari", Map.of("oznaka_hes", hes, "ucionica_id", ucionica, "red", red, "kolona", kolona,
                "naucio", ranije, "poslednji_put", ranije));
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

    /**
     * Uređaj sa trajanjem kao u pravoj prijavi, iz jednog trenutka (da granica kratke sesije ne zavisi od dva poziva {@code now()}):
     * RACUNAR 4 h, KOD 365 dana (telefon, „Zapamti me”), tako da ni jedan od njih nije kratka KOD sesija.
     */
    long uredjaj(long student, String nacin) {
        LocalDateTime sada = LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS);
        Map<String, Object> red = new HashMap<>();
        red.put("student_id", student);
        red.put("token_hes", TokenHash.od(UUID.randomUUID().toString()));
        red.put("nacin", nacin);
        red.put("prvi_ulaz", sada);
        red.put("poslednji_ulaz", sada);
        red.put("istice", "KOD".equals(nacin) ? sada.plusDays(365) : sada.plusHours(4));
        return insert("studentski_uredjaji", red);
    }

    /** {@code istice} = {@code prvi_ulaz} + {@code ms} (računa baza, tačno do milisekunde) i način uređaja. */
    void trajanje(long uredjajId, String nacin, long ms) {
        jdbc.update("update studentski_uredjaji set nacin = ?, istice = prvi_ulaz + interval ? microsecond where id = ?",
                nacin, ms * 1000, uredjajId);
    }

    static String ids(List<Long> l) {
        return l.isEmpty() ? "-1" : String.join(",", l.stream().map(String::valueOf).toList());
    }
}
