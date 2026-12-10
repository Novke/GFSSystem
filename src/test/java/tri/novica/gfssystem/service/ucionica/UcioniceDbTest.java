package tri.novica.gfssystem.service.ucionica;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.dto.test.online.*;
import tri.novica.gfssystem.dto.ucionica.RacunarInfo;
import tri.novica.gfssystem.dto.ucionica.UcionicaCmd;
import tri.novica.gfssystem.dto.ucionica.UcionicaInfo;
import tri.novica.gfssystem.entity.test.PrikazPoena;
import tri.novica.gfssystem.entity.test.RezimTesta;
import tri.novica.gfssystem.entity.ucionica.Ucionica;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.ucionica.UcionicaRepository;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.security.PrijavaTestUtil;
import tri.novica.gfssystem.service.prijava.NastavnikSesijaServis;
import tri.novica.gfssystem.service.test.OnlineTestService;
import tri.novica.gfssystem.service.test.SablonTestaService;
import tri.novica.gfssystem.service.uzivo.TokenHash;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Učionice i računari nad pravom MySQL bazom (Flyway, kao CI; spec učionica 4., 5.6 i 7.2). Bez {@code @Transactional}: svaki poziv
 * servisa se commit-uje, test čisti za sobom (učionice koje je napravio, sa njima kaskadom računare i mesta; glavnu ne dira). Pre
 * svakog testa {@code setUp} briše ostatke prekinutih pokretanja ({@link #obrisiOstatkeTestova}), pa nijedan test ne zavisi od njih
 * ni od redosleda metoda (ograničenje od 20 učionica servis proverava pre naziva i veličine).
 */
@SpringBootTest
@AutoConfigureMockMvc
class UcioniceDbTest {

    static final String SEMA = """
            [{"kljuc":"a","oznaka":"a)","tip":"BROJ","odstupanje":0,"odstupanjeTip":"APSOLUTNO"}]""";

    @Autowired UcionicaService service;
    @Autowired UcionicaRepository ucionice;
    @Autowired OnlineTestService online;
    @Autowired SablonTestaService sabloni;
    @Autowired NastavnikSesijaServis nastavnici;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transakcije;
    @Autowired JsonMapper json;
    @Autowired MockMvc mvc;

    long predmet, grupa, tip, koren, list, sablon;
    final List<Long> studenti = new ArrayList<>();
    final List<String> mediji = new ArrayList<>();
    final List<Long> testovi = new ArrayList<>();
    /** Učionice koje je test napravio (JDBC ili servisom); {@code tearDown} ih briše, kaskadom i njihove računare i mesta. */
    final List<Long> napravljene = new ArrayList<>();
    String oznaka;

    @BeforeEach
    void setUp() {
        obrisiOstatkeTestova();
        oznaka = UUID.randomUUID().toString().substring(0, 8);
        predmet = insert("predmeti", Map.of("naziv", "Učionice DB " + oznaka));
        grupa = insert("grupe", Map.of("naziv", "UC " + oznaka, "godina_upisa", 2026));
        tip = insert("tipovi_testa", Map.of("naziv", "Kolokvijum " + oznaka, "predmet_id", predmet, "aktivan", true));
        for (String ime : List.of("Ana", "Bora", "Ceca")) {
            studenti.add(insert("studenti", Map.of("ime", ime, "prezime", "Ucionica" + oznaka, "godina", 2026,
                    "indeks", "GD" + (100 + studenti.size()) + oznaka.substring(0, 3), "grupa_id", grupa)));
        }
        koren = grupa(null, "Koren", "[]");
        list = grupa(koren, "Sabiranje", SEMA);
        for (int n = 1; n <= 4; n++) varijanta(list, "V" + n, 10.0 * n);
        sablon = sabloni.kreiraj(new SablonCmd(predmet, tip, "Šablon " + oznaka, null, 45, RezimTesta.POJEDINACNO, 1, 5,
                List.of(new StavkaSablonaCmd("Zadatak 1", 10, 1, List.of(2), false, false, List.of(list))), null, null, null)).id();
    }

    @AfterEach
    void tearDown() {
        service.posleProvereNaziva = () -> {};
        if (!napravljene.isEmpty()) jdbc.update("delete from ucionice where id in (" + ids(napravljene) + ")");
        for (Long t : testovi) {
            jdbc.update("delete from polaganja where test_id = ?", t);
            jdbc.update("delete from testovi where id = ?", t);
        }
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

    /** V34 posadi glavnu učionicu (5 × 3) i doda kolonu oznake računara uređaju; entitet i zaključavanje čitaju isti red. */
    @Test
    void posadjenaGlavnaUcionica() {
        Map<String, Object> prva = jdbc.queryForMap("select id, naziv, redovi, kolone from ucionice order by id limit 1");
        assertEquals("Glavna učionica", prva.get("naziv"));
        assertEquals(5, ((Number) prva.get("redovi")).intValue());
        assertEquals(3, ((Number) prva.get("kolone")).intValue());

        Map<String, Object> kolona = jdbc.queryForMap("""
                select column_type, is_nullable from information_schema.columns
                where table_schema = database() and table_name = 'studentski_uredjaji' and column_name = 'oznaka_racunara_hes'""");
        assertEquals("char(64)", kolona.get("column_type"));
        assertEquals("YES", kolona.get("is_nullable"));

        long id = ((Number) prva.get("id")).longValue();
        Ucionica zakljucana = new TransactionTemplate(transakcije).execute(s -> ucionice.findByIdForUpdate(id).orElseThrow());
        assertEquals("Glavna učionica", zakljucana.getNaziv());
        assertEquals(5, zakljucana.getRedovi());
        assertEquals(3, zakljucana.getKolone());
        Ucionica prvaZakljucana = new TransactionTemplate(transakcije).execute(s -> ucionice.findAllForUpdate().getFirst());
        assertEquals(id, prvaZakljucana.getId());
    }

    // ---------------------------------------------------------------- naziv i veličina

    /** Naziv je jedinstven u kolaciji {@code utf8mb4_0900_ai_ci}: „glavna ucionica” je isto što i „Glavna učionica” (i pri izmeni). */
    @Test
    void nazivJedinstvenBezVelikihSlovaIDijakritika() {
        greska(409, "Učionica „glavna ucionica“ već postoji.", () -> service.napravi(new UcionicaCmd("  glavna ucionica ", 5, 3)));
        UcionicaInfo nova = napravi("Laboratorija " + oznaka, 4, 4);
        assertEquals("Laboratorija " + oznaka, nova.naziv());
        assertFalse(nova.glavna());
        assertEquals(0, nova.racunara());
        greska(409, "Učionica „GLAVNA UČIONICA“ već postoji.",
                () -> service.izmeni(nova.id(), new UcionicaCmd("GLAVNA UČIONICA", 4, 4)));
        // sopstveni naziv sa drugim velikim slovima nije sukob
        UcionicaInfo ista = service.izmeni(nova.id(), new UcionicaCmd("LABORATORIJA " + oznaka, 4, 4));
        assertEquals("LABORATORIJA " + oznaka, ista.naziv());
        assertEquals(1, jdbc.queryForObject("select count(*) from ucionice where naziv = ?", Integer.class, "Glavna učionica"));
    }

    @Test
    void prazanIPredugacakNaziv400() {
        int pre = brojUcionica();
        greska(400, "Naziv učionice je obavezan.", () -> service.napravi(new UcionicaCmd(null, 5, 3)));
        greska(400, "Naziv učionice je obavezan.", () -> service.napravi(new UcionicaCmd(" \t ", 5, 3)));
        greska(400, "Naziv učionice je obavezan.", () -> service.napravi(null));
        greska(400, "Naziv je predugačak (najviše 60 znakova).", () -> service.napravi(new UcionicaCmd("č".repeat(61), 5, 3)));
        // 60 znakova posle strip je dozvoljeno (i sa dijakritikom)
        UcionicaInfo u = napravi("  " + "č".repeat(52) + oznaka + "  ", 5, 3);
        assertEquals("č".repeat(52) + oznaka, u.naziv());
        greska(400, "Naziv učionice je obavezan.", () -> service.izmeni(u.id(), new UcionicaCmd("", 5, 3)));
        greska(400, "Naziv je predugačak (najviše 60 znakova).", () -> service.izmeni(u.id(), new UcionicaCmd("x".repeat(61), 5, 3)));
        assertEquals(pre + 1, brojUcionica());
    }

    @Test
    void granice1do10() {
        int pre = brojUcionica();
        for (Integer losa : Arrays.asList(0, 11, null)) {
            greska(400, "Broj klupa i računara u redu je od 1 do 10.", () -> service.napravi(new UcionicaCmd("Granice " + oznaka, losa, 3)));
            greska(400, "Broj klupa i računara u redu je od 1 do 10.", () -> service.napravi(new UcionicaCmd("Granice " + oznaka, 3, losa)));
        }
        assertEquals(pre, brojUcionica());
        UcionicaInfo mala = napravi("Granice " + oznaka, 1, 1);
        assertEquals(1, mala.redovi());
        assertEquals(1, mala.kolone());
        UcionicaInfo velika = service.izmeni(mala.id(), new UcionicaCmd("Granice " + oznaka, 10, 10));
        assertEquals(10, velika.redovi());
        assertEquals(10, velika.kolone());
        greska(400, "Broj klupa i računara u redu je od 1 do 10.", () -> service.izmeni(mala.id(), new UcionicaCmd("Granice " + oznaka, 11, 10)));
        greska(400, "Broj klupa i računara u redu je od 1 do 10.", () -> service.izmeni(mala.id(), new UcionicaCmd("Granice " + oznaka, 10, 0)));
        greska(404, "Učionica ne postoji.", () -> service.izmeni(-1L, new UcionicaCmd("Granice " + oznaka, 3, 3)));
    }

    @Test
    void najvise20() {
        int pre = brojUcionica();
        assertTrue(pre < 20, "pre testa već postoji " + pre + " učionica");
        for (int i = pre; i < 20; i++) napravi("Učionica " + i + " " + oznaka, 2, 2);
        assertEquals(20, brojUcionica());
        greska(409, "Najviše 20 učionica.", () -> service.napravi(new UcionicaCmd("Dvadeset prva " + oznaka, 2, 2)));
        assertEquals(20, brojUcionica());
    }

    /**
     * Ne-poslednja se briše; poslednja (ovde glavna, kad ostane sama) ne. Pravilo traži da glavna bude sama: ostatke prekinutih
     * pokretanja je već obrisao {@code setUp} ({@link #obrisiOstatkeTestova}), a provera ispod imenuje sve što nije ostatak testa.
     */
    @Test
    void poslednjaSeNeBrise() {
        long glavna = glavna();
        assertEquals(List.of(glavna), jdbc.queryForList("select id from ucionice order by id", Long.class),
                "pre testa postoji samo glavna učionica; ostale nisu ostaci testova: " + jdbc.queryForList(
                        "select naziv from ucionice where id <> ? order by id", String.class, glavna));
        UcionicaInfo druga = napravi("Druga " + oznaka, 2, 2);
        service.obrisi(druga.id());
        assertEquals(0, jdbc.queryForObject("select count(*) from ucionice where id = ?", Integer.class, druga.id()));
        greska(409, "Mora da postoji bar jedna učionica.", () -> service.obrisi(glavna));
        assertEquals(1, brojUcionica());
        greska(404, "Učionica ne postoji.", () -> service.obrisi(druga.id()));
    }

    // ---------------------------------------------------------------- smena u toku

    /**
     * Smena u toku (ulaz otvoren pre manje od 12 sati, nije zatvorena), i na testu bez obaveze računara: brisanje i smanjenje su
     * 409, poruka smanjenja navodi prvo mesto van nove veličine. Preimenovanje i povećanje i tada prolaze.
     */
    @Test
    void smenaUTokuBlokiraBrisanjeISmanjenje() {
        long u = ucionica("U toku " + oznaka, 7, 3);
        long t = test();
        assertEquals(0, jdbc.queryForObject("select samo_racunar + 0 from testovi where id = ?", Integer.class, t));
        online.otvoriUlaz(t, new OtvoriUlazCmd(false));
        jdbc.update("update test_smene set ulaz_otvoren = ? where test_id = ?", LocalDateTime.now().minusHours(1), t);
        mesto(t, studenti.get(0), u, 6, 1);
        mesto(t, studenti.get(1), u, 7, 2);
        mesto(t, studenti.get(2), u, 2, 2);

        greska(409, "Van nove veličine sedi student na testu koji je u toku (Klupa 6 · 1). Prvo ga premesti.",
                () -> service.izmeni(u, new UcionicaCmd("U toku " + oznaka, 5, 3)));
        greska(409, "U ovoj učionici sedi student na testu koji je u toku.", () -> service.obrisi(u));
        assertEquals(3, mestaU(u));
        Map<String, Object> red = jdbc.queryForMap("select naziv, redovi, kolone from ucionice where id = ?", u);
        assertEquals(7, ((Number) red.get("redovi")).intValue());

        // preimenovanje i povećanje su uvek dozvoljeni; smanjenje koje ne dira mesto u toku takođe
        UcionicaInfo veca = service.izmeni(u, new UcionicaCmd("Preimenovana " + oznaka, 8, 4));
        assertEquals("Preimenovana " + oznaka, veca.naziv());
        assertEquals(8, veca.redovi());
        service.izmeni(u, new UcionicaCmd("Preimenovana " + oznaka, 7, 3));
        assertEquals(3, mestaU(u));
    }

    /** Zatvorena smena i smena otvorena pre više od 12 sati (zaboravljen test) ne blokiraju: brisanje kaskadom briše mesta i računare. */
    @Test
    void zatvorenaIZaboravljenaSmenaNeBlokiraju() {
        long u = ucionica("Bez toka " + oznaka, 7, 3);
        long zatvoren = test();
        long zaboravljen = test();
        online.otvoriUlaz(zatvoren, new OtvoriUlazCmd(false));
        online.otvoriUlaz(zaboravljen, new OtvoriUlazCmd(false));
        jdbc.update("update test_smene set ulaz_otvoren = ?, zatvorena = ? where test_id = ?",
                LocalDateTime.now().minusHours(1), LocalDateTime.now().minusMinutes(5), zatvoren);
        jdbc.update("update test_smene set ulaz_otvoren = ? where test_id = ?", LocalDateTime.now().minusHours(13), zaboravljen);
        mesto(zatvoren, studenti.get(0), u, 6, 1);
        mesto(zaboravljen, studenti.get(0), u, 6, 1);
        racunar(TokenHash.od("rac-" + oznaka), u, 1, 1);
        long primerak = primerak(zatvoren, studenti.get(0));

        service.obrisi(u);

        assertEquals(0, jdbc.queryForObject("select count(*) from ucionice where id = ?", Integer.class, u));
        assertEquals(0, mestaU(u));
        assertEquals(0, jdbc.queryForObject("select count(*) from racunari where ucionica_id = ?", Integer.class, u));
        assertEquals(1, jdbc.queryForObject("select count(*) from test_primerci where id = ?", Integer.class, primerak),
                "primerak ostaje, nestaje samo mesto");
    }

    /**
     * Smanjenje briše mesta van nove veličine na smenama koje nisu u toku (zatvorena, zaboravljena, test u pripremi) i računare van
     * nje; mesta i računari unutar veličine i mesta u drugoj učionici ostaju.
     */
    @Test
    void smanjenjeBriseVanVelicine() {
        long u = ucionica("Smanjenje " + oznaka, 7, 4);
        long druga = ucionica("Druga " + oznaka, 7, 3);
        long zatvoren = test();
        long zaboravljen = test();
        long priprema = test();
        online.otvoriUlaz(zatvoren, new OtvoriUlazCmd(false));
        online.otvoriUlaz(zaboravljen, new OtvoriUlazCmd(false));
        jdbc.update("update test_smene set zatvorena = ? where test_id = ?", LocalDateTime.now(), zatvoren);
        jdbc.update("update test_smene set ulaz_otvoren = ? where test_id = ?", LocalDateTime.now().minusHours(13), zaboravljen);
        long ana = studenti.get(0), bora = studenti.get(1), ceca = studenti.get(2);
        mesto(zatvoren, ana, u, 6, 1);       // van (red)
        mesto(zatvoren, bora, u, 1, 1);      // unutar
        mesto(zatvoren, ceca, druga, 7, 1);  // druga učionica
        mesto(zaboravljen, ana, u, 7, 2);    // van (red)
        mesto(priprema, ana, u, 6, 3);       // van (red)
        mesto(priprema, bora, u, 2, 2);      // unutar
        mesto(priprema, ceca, u, 1, 4);      // van (kolona)
        racunar(TokenHash.od("van-" + oznaka), u, 6, 2);
        racunar(TokenHash.od("unutar-" + oznaka), u, 1, 1);
        racunar(TokenHash.od("kolona-" + oznaka), u, 2, 4);
        racunar(TokenHash.od("druga-" + oznaka), druga, 7, 3);

        UcionicaInfo manja = service.izmeni(u, new UcionicaCmd("Smanjenje " + oznaka, 5, 3));

        assertEquals(5, manja.redovi());
        assertEquals(3, manja.kolone());
        assertEquals(1, manja.racunara());
        assertTrue(mesto(primerak(zatvoren, ana)).isEmpty());
        assertTrue(mesto(primerak(zaboravljen, ana)).isEmpty());
        assertTrue(mesto(primerak(priprema, ana)).isEmpty());
        assertTrue(mesto(primerak(priprema, ceca)).isEmpty());
        assertEquals(1, ((Number) mesto(primerak(zatvoren, bora)).orElseThrow().get("red")).intValue());
        assertEquals(2, ((Number) mesto(primerak(priprema, bora)).orElseThrow().get("red")).intValue());
        assertEquals(7, ((Number) mesto(primerak(zatvoren, ceca)).orElseThrow().get("red")).intValue());
        assertEquals(List.of("1-1"), jdbc.queryForList(
                "select concat(red, '-', kolona) from racunari where ucionica_id = ? order by red, kolona", String.class, u));
        assertEquals(1, jdbc.queryForObject("select count(*) from racunari where ucionica_id = ?", Integer.class, druga));
    }

    /**
     * Istovremeno preimenovanje: nit A proveri naziv „Q<OZNAKA>” i stane posle provere; nit B preimenuje drugu učionicu u „q<oznaka>”
     * i potvrdi; A nastavi i jedinstveni ključ je odbije, a servis to vrati kao 409 sa nazivom A. Nazivi nose oznaku testa (sudar je i
     * dalje samo po velikim i malim slovima), da učionica koju ostavi prekinuto pokretanje ne obori sledeće.
     */
    @Test
    void istovremenoPreimenovanje409() throws Exception {
        long u1 = ucionica("Prva " + oznaka, 3, 3);
        long u2 = ucionica("Druga " + oznaka, 3, 3);
        String veliko = "Q" + oznaka.toUpperCase(Locale.ROOT);
        String malo = "q" + oznaka;
        CountDownLatch stigao = new CountDownLatch(1);
        CountDownLatch nastavi = new CountDownLatch(1);
        AtomicBoolean prvi = new AtomicBoolean(true);
        service.posleProvereNaziva = () -> {
            if (prvi.getAndSet(false)) {
                stigao.countDown();
                try {
                    if (!nastavi.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("nit A nije puštena");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
        };
        ExecutorService nit = Executors.newSingleThreadExecutor();
        try {
            Future<UcionicaInfo> a = nit.submit(() -> service.izmeni(u1, new UcionicaCmd(veliko, 3, 3)));
            assertTrue(stigao.await(20, TimeUnit.SECONDS), "nit A nije stigla do provere naziva");
            UcionicaInfo b = service.izmeni(u2, new UcionicaCmd(malo, 3, 3));
            assertEquals(malo, b.naziv());
            nastavi.countDown();
            ExecutionException e = assertThrows(ExecutionException.class, () -> a.get(30, TimeUnit.SECONDS));
            SystemException se = assertInstanceOf(SystemException.class, e.getCause());
            assertEquals(409, se.getCode());
            assertEquals("Učionica „" + veliko + "“ već postoji.", se.getMessage());
        } finally {
            nastavi.countDown();
            nit.shutdownNow();
        }
        assertEquals("Prva " + oznaka, jdbc.queryForObject("select naziv from ucionice where id = ?", String.class, u1));
        assertEquals(malo, jdbc.queryForObject("select naziv from ucionice where id = ?", String.class, u2));
    }

    // ---------------------------------------------------------------- računari

    @Test
    void zaboraviIzDrugeUcionice404() {
        long u1 = ucionica("Prva " + oznaka, 3, 3);
        long u2 = ucionica("Druga " + oznaka, 3, 3);
        long r = racunar(TokenHash.od("r-" + oznaka), u2, 2, 2);
        greska(404, "Računar ne postoji.", () -> service.zaboravi(u1, r));
        assertEquals(1, jdbc.queryForObject("select count(*) from racunari where id = ?", Integer.class, r));
        greska(404, "Učionica ne postoji.", () -> service.zaboravi(-1L, r));
        service.zaboravi(u2, r);
        assertEquals(0, jdbc.queryForObject("select count(*) from racunari where id = ?", Integer.class, r));
        greska(404, "Računar ne postoji.", () -> service.zaboravi(u2, r));
    }

    /** Spisak po {@code id}: glavna je samo prva, broj računara po učionici; računari učionice po (red, kolona) sa opisom i vremenima. */
    @Test
    void spisakSaGlavnomIBrojemRacunara() {
        long u1 = ucionica("Prva " + oznaka, 3, 3);
        long u2 = ucionica("Druga " + oznaka, 4, 2);
        LocalDateTime naucio = LocalDateTime.now().minusDays(3).truncatedTo(ChronoUnit.MILLIS);
        LocalDateTime vidjen = LocalDateTime.now().minusHours(2).truncatedTo(ChronoUnit.MILLIS);
        long r2 = racunar(TokenHash.od("b-" + oznaka), u1, 2, 1);
        long r1 = racunar(TokenHash.od("a-" + oznaka), u1, 1, 3);
        jdbc.update("update racunari set opis = 'Chrome na Windowsu', naucio = ?, poslednji_put = ? where id = ?", naucio, vidjen, r1);

        List<UcionicaInfo> spisak = service.spisak();
        assertEquals(jdbc.queryForList("select id from ucionice order by id", Long.class), spisak.stream().map(UcionicaInfo::id).toList());
        assertTrue(spisak.getFirst().glavna());
        assertEquals(1, spisak.stream().filter(UcionicaInfo::glavna).count());
        UcionicaInfo prva = spisak.stream().filter(x -> x.id() == u1).findFirst().orElseThrow();
        UcionicaInfo druga = spisak.stream().filter(x -> x.id() == u2).findFirst().orElseThrow();
        assertEquals(new UcionicaInfo(u1, "Prva " + oznaka, 3, 3, false, 2), prva);
        assertEquals(new UcionicaInfo(u2, "Druga " + oznaka, 4, 2, false, 0), druga);

        List<RacunarInfo> racunari = service.racunari(u1);
        assertEquals(List.of(r1, r2), racunari.stream().map(RacunarInfo::id).toList());
        assertEquals(new RacunarInfo(r1, 1, 3, "Chrome na Windowsu", naucio, vidjen), racunari.getFirst());
        assertNull(racunari.get(1).opis());
        assertEquals(List.of(), service.racunari(u2));
        greska(404, "Učionica ne postoji.", () -> service.racunari(-1L));
    }

    // ---------------------------------------------------------------- pristup (pravi lanac)

    /** Sve putanje učionica su ADMIN: bez sesije 401, student (i sesija računara) 403; nastavnik dobija JSON bez oznake i heša. */
    @Test
    void pristupStudentIAnonimni() throws Exception {
        long u = ucionica("Pristup " + oznaka, 3, 3);
        long r = racunar(TokenHash.od("p-" + oznaka), u, 1, 1);
        assertEquals(401, mvc.perform(get("/ucionice")).andReturn().getResponse().getStatus());
        Cookie telefon = sesija(studenti.get(0), "KOD");
        Cookie racunarSesija = sesija(studenti.get(0), "RACUNAR");
        for (Cookie c : List.of(telefon, racunarSesija)) {
            posalji(get("/ucionice"), c, 403);
            posalji(get("/ucionice/" + u + "/racunari"), c, 403);
            posalji(post("/ucionice").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"naziv\":\"Upad " + oznaka + "\",\"redovi\":2,\"kolone\":2}"), c, 403);
            posalji(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/ucionice/" + u + "/racunari/" + r), c, 403);
        }
        assertEquals(0, jdbc.queryForObject("select count(*) from ucionice where naziv = ?", Integer.class, "Upad " + oznaka));
        assertEquals(1, jdbc.queryForObject("select count(*) from racunari where id = ?", Integer.class, r));

        String kolacic = PrijavaTestUtil.nastavnickiKolacic(nastavnici);
        MvcResult spisak = mvc.perform(get("/ucionice").with(PrijavaTestUtil.kaoNastavnik(kolacic))).andReturn();
        String telo = spisak.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(200, spisak.getResponse().getStatus(), telo);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> redovi = json.readValue(telo, List.class);
        assertEquals(List.of("id", "naziv", "redovi", "kolone", "glavna", "racunara"), new ArrayList<>(redovi.getFirst().keySet()));
        MvcResult rac = mvc.perform(get("/ucionice/" + u + "/racunari").with(PrijavaTestUtil.kaoNastavnik(kolacic))).andReturn();
        String racTelo = rac.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(200, rac.getResponse().getStatus(), racTelo);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> racunari = json.readValue(racTelo, List.class);
        assertEquals(List.of("id", "red", "kolona", "opis", "naucio", "poslednjiPut"), new ArrayList<>(racunari.getFirst().keySet()));
        assertFalse(racTelo.contains("oznaka") || racTelo.contains("hes") || racTelo.contains(TokenHash.od("p-" + oznaka)), racTelo);
    }

    // ---------------------------------------------------------------- pomoćno

    UcionicaInfo napravi(String naziv, int redovi, int kolone) {
        UcionicaInfo u = service.napravi(new UcionicaCmd(naziv, redovi, kolone));
        napravljene.add(u.id());
        return u;
    }

    /** Učionica JDBC-om (bez servisa), za fiksture. */
    long ucionica(String naziv, int redovi, int kolone) {
        long id = insert("ucionice", Map.of("naziv", naziv, "redovi", redovi, "kolone", kolone));
        napravljene.add(id);
        return id;
    }

    /** Računar sa naučenim mestom (JDBC); naučio i viđen pre sat vremena. */
    long racunar(String hes, long ucionica, int red, int kolona) {
        LocalDateTime pre = LocalDateTime.now().minusHours(1);
        return insert("racunari", Map.of("oznaka_hes", hes, "ucionica_id", ucionica, "red", red, "kolona", kolona,
                "naucio", pre, "poslednji_put", pre));
    }

    /** Mesto studentovog primerka na testu (JDBC, kao da ga je postavio nastavnik). */
    void mesto(long testId, long studentId, long ucionica, int red, int kolona) {
        jdbc.update("insert into mesta_na_testu (primerak_id, smena_id, ucionica_id, red, kolona, postavio, postavljeno) "
                + "values (?, (select id from test_smene where test_id = ?), ?, ?, ?, 'NASTAVNIK', now(6))",
                primerak(testId, studentId), testId, ucionica, red, kolona);
    }

    /** Red {@code mesta_na_testu} primerka ili prazno. */
    Optional<Map<String, Object>> mesto(long primerakId) {
        return jdbc.queryForList("select * from mesta_na_testu where primerak_id = ?", primerakId).stream().findFirst();
    }

    int mestaU(long ucionica) {
        return jdbc.queryForObject("select count(*) from mesta_na_testu where ucionica_id = ?", Integer.class, ucionica);
    }

    long primerak(long testId, long studentId) {
        return jdbc.queryForObject("select id from test_primerci where test_id = ? and student_id = ?", Long.class, testId, studentId);
    }

    /** Online test danas za sva tri studenta, bez obaveze računara ({@code samo_racunar = 0}); vraća id testa. */
    long test() {
        OnlineTest t = online.kreiraj(new NoviOnlineTestCmd(sablon, grupa, tip, LocalDate.now(), 30, null, null, studenti,
                false, false, PrikazPoena.NA_OBJAVI, true));
        testovi.add(t.testId());
        return t.testId();
    }

    long glavna() {
        return jdbc.queryForObject("select min(id) from ucionice", Long.class);
    }

    int brojUcionica() {
        return jdbc.queryForObject("select count(*) from ucionice", Integer.class);
    }

    /**
     * Briše ostatke prekinutih pokretanja (spot, earlyoom, Ctrl+C usred klase): sve učionice osim glavne čiji naziv završava sa 8 heks
     * znakova (oznaka testa, i „T9-” + 12 heks iz {@code CiscenjePrijaveIT}), i „x” iz starije verzije {@link #istovremenoPreimenovanje409}.
     * Kaskadom nestaju i njihovi računari i mesta. Zove se iz {@code setUp} pre svakog testa (jedan DELETE), ne samo pred testovima koji
     * broje učionice: i test koji pravi učionicu kroz servis padne na ograničenje od 20 ako ostataka ima dovoljno.
     */
    void obrisiOstatkeTestova() {
        jdbc.update("delete from ucionice where id <> ? and (regexp_like(naziv, '[0-9a-f]{8}$', 'i') or naziv = 'x')", glavna());
    }

    /** Uređaj sa poznatim tokenom (kolačić {@code gfs_student}) za studenta; briše se sa studentom (CASCADE). */
    Cookie sesija(long student, String nacin) {
        String token = UUID.randomUUID().toString().replace("-", "");
        Map<String, Object> red = new HashMap<>();
        red.put("student_id", student);
        red.put("token_hes", TokenHash.od(token));
        red.put("nacin", nacin);
        red.put("prvi_ulaz", LocalDateTime.now());
        red.put("poslednji_ulaz", LocalDateTime.now());
        red.put("istice", LocalDateTime.now().plusHours(4));
        insert("studentski_uredjaji", red);
        return new Cookie(Kolacici.STUDENT, token);
    }

    /** Zahtev kroz lanac sa kolačićem studenta (isto poreklo). */
    MvcResult posalji(MockHttpServletRequestBuilder b, Cookie kolacic, int status) throws Exception {
        MvcResult r = mvc.perform(b.cookie(kolacic).header("Sec-Fetch-Site", "same-origin")).andReturn();
        assertEquals(status, r.getResponse().getStatus(), r.getRequest().getMethod() + " " + r.getRequest().getRequestURI() + ": "
                + r.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return r;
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

    static String ids(List<Long> l) {
        return l.isEmpty() ? "-1" : String.join(",", l.stream().map(String::valueOf).toList());
    }

    static void greska(int kod, String poruka, Executable poziv) {
        SystemException e = assertThrows(SystemException.class, poziv);
        assertEquals(kod, e.getCode(), e.getMessage());
        assertEquals(poruka, e.getMessage());
    }
}
