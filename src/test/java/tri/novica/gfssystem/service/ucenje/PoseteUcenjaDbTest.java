package tri.novica.gfssystem.service.ucenje;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.dto.ucenje.PosetaCmd;
import tri.novica.gfssystem.entity.ucenje.RezimPosete;
import tri.novica.gfssystem.entity.ucenje.UredjajUcenja;
import tri.novica.gfssystem.entity.ucenje.VrstaPosete;
import tri.novica.gfssystem.repository.banka.GrupaZadatakaRepository;
import tri.novica.gfssystem.repository.portal.VezbanjeRepository;
import tri.novica.gfssystem.repository.ucenje.DogadjajUcenjaRepository;
import tri.novica.gfssystem.repository.ucenje.PosetaUcenjaRepository;
import tri.novica.gfssystem.repository.uzivo.SlajdRepository;
import tri.novica.gfssystem.service.cas.CasPodaci;
import tri.novica.gfssystem.service.fajlovi.FajloviPodaci;
import tri.novica.gfssystem.service.uzivo.MedijService;
import tri.novica.gfssystem.service.uzivo.PrezentacijaService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Sažetak posete ({@link PoseteUcenja}, spec podataka o učenju 4.2) nad pravom MySQL bazom: poseta se prihvata samo uz
 * otvaranje istog studenta u poslednja 24 h (za {@code VEZBANJE} izvlačenje tog tipa), sažeci se spajaju ({@code GREATEST},
 * unija lista), granice vremena i lista važe i za lažan sažetak (Review Focus 5). Servis se pravi ručno sa podesivim satom,
 * pa test deli kontekst sa ostalima; bez {@code @Transactional}: upis ide u sopstvenoj transakciji, test briše za sobom.
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class PoseteUcenjaDbTest {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final TypeReference<List<Long>> LISTA = new TypeReference<>() { };

    /** Sat koji test pomera ručno. */
    static final class PodesivSat extends Clock {
        private volatile Instant sada = Instant.now();
        void pomeri(Duration d) { sada = sada.plus(d); }
        @Override public ZoneId getZone() { return ZoneId.systemDefault(); }
        @Override public Clock withZone(ZoneId z) { return this; }
        @Override public Instant instant() { return sada; }
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transakcije;
    @Autowired PosetaUcenjaRepository poseteRepo;
    @Autowired DogadjajUcenjaRepository dogadjajiRepo;
    @Autowired VezbanjeRepository vezbanjaRepo;
    @Autowired GrupaZadatakaRepository grupeRepo;
    @Autowired SlajdRepository slajdoviRepo;
    @Autowired UcenjeSvojstva svojstva;
    @Autowired MedijService medijService;
    @Autowired PrezentacijaService prezentacijaService;

    PodesivSat sat;
    PoseteUcenja posete;
    CasPodaci d;
    FajloviPodaci f;
    Long ana, bora, prez, s1, s2, s3, druga, t1;
    Long tip;

    @BeforeEach
    void setUp() {
        sat = new PodesivSat();
        posete = poseteSa(svojstva, poseteRepo);
        d = new CasPodaci(jdbc);
        f = new FajloviPodaci(jdbc, medijService, prezentacijaService, d.predmetId);
        Long g = d.grupa(2026);
        ana = d.student(g, "Ana");
        bora = d.student(g, "Bora");
        prez = f.prezentacija("Poseta " + d.oznaka);
        s1 = f.slajd(prez, "Prvi");
        s2 = f.slajd(prez, "Drugi");
        s3 = f.slajd(prez, "Treći");
        druga = f.prezentacija("Druga " + d.oznaka);
        t1 = f.slajd(druga, "Tuđi");
    }

    @AfterEach
    void tearDown() {
        jdbc.update("delete from vezbanja where student_id in (?, ?)", ana, bora);
        if (tip != null) {
            jdbc.update("delete from varijante where grupa_id = ?", tip);
            jdbc.update("delete from grupe_zadataka where id = ?", tip);
        }
        d.obrisi();   // studenti -> dogadjaji_ucenja i posete_ucenja kaskadom
        f.ocisti();
    }

    // ---------------------------------------------------------------- pomoć

    PoseteUcenja poseteSa(UcenjeSvojstva s, PosetaUcenjaRepository repo) {
        return new PoseteUcenja(s, repo, dogadjajiRepo, vezbanjaRepo, grupeRepo, slajdoviRepo, transakcije, sat);
    }

    LocalDateTime sada() {
        return LocalDateTime.now(sat).truncatedTo(ChronoUnit.MILLIS);
    }

    /** Događaj otvaranja kakav upisuje server ({@code DnevnikUcenja}), pre {@code pre} od sada. */
    void otvori(Long student, String vrsta, Long objekat, Long predmet, Duration pre) {
        jdbc.update("insert into dogadjaji_ucenja (student_id, vreme, vrsta, predmet_id, objekat_id, uredjaj) values (?, ?, ?, ?, ?, ?)",
                student, sada().minus(pre), vrsta, predmet, objekat, "TELEFON");
    }

    static PosetaCmd prezentacija(String poseta, Long prez, Integer aktivno, Integer ukupno, Integer slajdova, List<Long> vidjeni,
                                  Integer najdalji, List<Long> otkriveni) {
        return new PosetaCmd(poseta, VrstaPosete.PREZENTACIJA, prez, aktivno, ukupno, slajdova, vidjeni, najdalji, otkriveni,
                RezimPosete.PREGLEDAC);
    }

    static PosetaCmd vreme(String poseta, VrstaPosete vrsta, Long objekat, Integer aktivno, Integer ukupno) {
        return new PosetaCmd(poseta, vrsta, objekat, aktivno, ukupno, null, null, null, null, null);
    }

    List<Map<String, Object>> redovi(Long student) {
        return jdbc.queryForList("select * from posete_ucenja where student_id = ? order by id", student);
    }

    Map<String, Object> jedini(Long student) {
        List<Map<String, Object>> r = redovi(student);
        assertEquals(1, r.size(), r.toString());
        return r.getFirst();
    }

    static Integer broj(Map<String, Object> red, String kolona) {
        Object v = red.get(kolona);
        return v == null ? null : ((Number) v).intValue();
    }

    static Long dug(Map<String, Object> red, String kolona) {
        Object v = red.get(kolona);
        return v == null ? null : ((Number) v).longValue();
    }

    /** JSON lista iz baze (MySQL je normalizuje, pa se parsira, ne poredi kao tekst). */
    static List<Long> lista(Map<String, Object> red, String kolona) {
        Object v = red.get(kolona);
        return v == null ? null : JSON.readValue(v.toString(), LISTA);
    }

    /** Tip vežbanja (list PREDAVANJE banke predmeta) sa jednom varijantom; vraća id varijante. */
    Long tipSaVarijantom() {
        LocalDateTime t = sada();
        jdbc.update("insert into grupe_zadataka (predmet_id, namena, naziv, rb, tezina, polja, kreirano, izmenjeno) "
                + "values (?, 'PREDAVANJE', ?, 1, 3, '[]', ?, ?)", d.predmetId, "Tip " + d.oznaka, t, t);
        tip = jdbc.queryForObject("select id from grupe_zadataka where predmet_id = ?", Long.class, d.predmetId);
        jdbc.update("insert into varijante (grupa_id, rb, naziv, tekst, odgovori, status, izvor, render_status, kreirano, izmenjeno) "
                + "values (?, 1, 'A', 'Zadatak', '{}', 'AKTIVNA', 'RUCNO', 'OK', ?, ?)", tip, t, t);
        return jdbc.queryForObject("select id from varijante where grupa_id = ?", Long.class, tip);
    }

    void izvukao(Long student, Long varijanta, Duration pre) {
        jdbc.update("insert into vezbanja (student_id, varijanta_id, grupa_zadataka_id, izvuceno, broj_provera, resenje_prikazano) "
                + "values (?, ?, ?, ?, 0, 0)", student, varijanta, tip, sada().minus(pre));
    }

    // ---------------------------------------------------------------- spajanje

    @Test
    void prvaIDrugaPosetaSeSpajaju() {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(5));
        LocalDateTime t0 = sada();
        posete.primi(ana, UredjajUcenja.TELEFON, prezentacija("poseta-0001", prez, 30, 40, 3, List.of(s1, s2), 2, List.of(s1)));
        sat.pomeri(Duration.ofSeconds(60));
        posete.primi(ana, UredjajUcenja.TELEFON, new PosetaCmd("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 20, 100, 3,
                List.of(s2, s3), 3, List.of(s2), null));

        Map<String, Object> r = jedini(ana);
        assertEquals("poseta-0001", r.get("poseta"));
        assertEquals("PREZENTACIJA", r.get("vrsta"));
        assertEquals(prez, dug(r, "objekat_id"));
        assertEquals(d.predmetId, dug(r, "predmet_id"), "predmet iz događaja otvaranja, ne iz zahteva");
        assertEquals(30, broj(r, "aktivno_sekundi"), "GREATEST: 30 pa 20 ostaje 30");
        assertEquals(100, broj(r, "ukupno_sekundi"));
        assertEquals(List.of(s1, s2, s3), lista(r, "vidjeni_slajdovi"), "unija [1,2] i [2,3]");
        assertEquals(3, broj(r, "slajdova_vidjeno"));
        assertEquals(3, broj(r, "slajdova_ukupno"));
        assertEquals(3, broj(r, "najdalji_slajd"));
        assertEquals(List.of(s1, s2), lista(r, "otkriveni_tacni"));
        assertEquals(2, broj(r, "tacnih_otkriveno"));
        assertEquals(t0, r.get("pocetak"), "početak = prvi sažetak");
        assertEquals(t0.plusSeconds(60), r.get("poslednji_signal"));
        assertEquals("PREGLEDAC", r.get("rezim"), "režim prvog sažetka ostaje kad drugi ne javi");
        assertEquals("TELEFON", r.get("uredjaj"));

        // isti (zakasneo) sažetak još jednom: ništa se ne menja osim signala
        sat.pomeri(Duration.ofSeconds(5));
        posete.primi(ana, UredjajUcenja.TELEFON, prezentacija("poseta-0001", prez, 30, 40, 3, List.of(s1, s2), 2, List.of(s1)));
        Map<String, Object> r2 = jedini(ana);
        assertEquals(30, broj(r2, "aktivno_sekundi"));
        assertEquals(100, broj(r2, "ukupno_sekundi"));
        assertEquals(List.of(s1, s2, s3), lista(r2, "vidjeni_slajdovi"));
        assertEquals(3, broj(r2, "najdalji_slajd"));
    }

    @Test
    void novaPosetaJeNovRed() {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 10, 10));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("POSETA-0001", VrstaPosete.PREZENTACIJA, prez, 10, 10));
        posete.primi(ana, UredjajUcenja.RACUNAR, vreme("poseta-0002", VrstaPosete.PREZENTACIJA, prez, 10, 10));
        List<Map<String, Object>> r = redovi(ana);
        assertEquals(List.of("poseta-0001", "POSETA-0001", "poseta-0002"), r.stream().map(x -> x.get("poseta")).toList(),
                "id posete se poredi bajt po bajt");
        assertEquals("RACUNAR", r.get(2).get("uredjaj"));
    }

    // ---------------------------------------------------------------- otvaranje u 24 h

    @Test
    void bezOtvaranja24hNistaNeUpisuje() {
        PosetaCmd c = vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 10, 10);
        posete.primi(ana, UredjajUcenja.TELEFON, c);
        assertTrue(redovi(ana).isEmpty(), "bez ikakvog otvaranja");

        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofHours(24).plusSeconds(1));
        otvori(bora, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        otvori(ana, "PREZENTACIJA", druga, d.predmetId, Duration.ofMinutes(1));
        otvori(ana, "HTML", prez, d.predmetId, Duration.ofMinutes(1));
        posete.primi(ana, UredjajUcenja.TELEFON, c);
        assertTrue(redovi(ana).isEmpty(), "starije od 24 h, tuđe otvaranje, drugi objekat i druga vrsta ne važe");

        otvori(ana, "PREZENTACIJA", prez, null, Duration.ofHours(23).plusMinutes(59));
        posete.primi(ana, UredjajUcenja.TELEFON, c);
        Map<String, Object> r = jedini(ana);
        assertNull(r.get("predmet_id"), "predmet iz najnovijeg odgovarajućeg događaja (ovde ga nije bilo)");

        // otvaranje ispada posle 2 min, lanac (poseta bez predmeta) ostaje: nova poseta se prima, predmet i dalje nepoznat
        sat.pomeri(Duration.ofMinutes(2));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0002", VrstaPosete.PREZENTACIJA, prez, 10, 10));
        List<Map<String, Object>> sve = redovi(ana);
        assertEquals(2, sve.size(), "lanac bez predmeta važi kao i lanac sa predmetom");
        assertNull(sve.get(1).get("predmet_id"));
    }

    // ---------------------------------------------------------------- lanac poseta (stranica otvorena duže od 24 h)

    /**
     * Otvaranje u T, prvi sažetak u T + 1 min, sat u T + 24 h + 1 min: otvaranje je ispalo iz 24 h, a poslednji sažetak je star
     * tačno 24 h (granica je uključiva, kao za otvaranje). (i) Sažetak iste posete se spaja, (ii) nova poseta istog objekta se
     * prima i nasleđuje predmet iz lanca.
     */
    @Test
    void lanacPosetaVaziPosle24hOdOtvaranja() {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ZERO);
        otvori(bora, "PREZENTACIJA", prez, d.predmetId, Duration.ZERO);
        sat.pomeri(Duration.ofMinutes(1));
        LocalDateTime prvi = sada();
        posete.primi(ana, UredjajUcenja.TELEFON, prezentacija("poseta-0001", prez, 10, 20, 3, List.of(s1), 1, List.of()));
        posete.primi(bora, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 10, 20));
        sat.pomeri(Duration.ofHours(24));

        // (i) spajanje u istu posetu
        posete.primi(ana, UredjajUcenja.TELEFON, prezentacija("poseta-0001", prez, 300, 400, 3, List.of(s2), 2, List.of(s2)));
        Map<String, Object> r = jedini(ana);
        assertEquals(300, broj(r, "aktivno_sekundi"), "sažetak posle 24 h od otvaranja se spaja");
        assertEquals(400, broj(r, "ukupno_sekundi"));
        assertEquals(List.of(s1, s2), lista(r, "vidjeni_slajdovi"));
        assertEquals(List.of(s2), lista(r, "otkriveni_tacni"));
        assertEquals(prvi, r.get("pocetak"));
        assertEquals(sada(), r.get("poslednji_signal"), "signal se pomera, lanac se produžava");

        // (ii) nova poseta istog objekta, samo uz lanac
        posete.primi(bora, UredjajUcenja.TELEFON, vreme("poseta-0002", VrstaPosete.PREZENTACIJA, prez, 5, 5));
        List<Map<String, Object>> b = redovi(bora);
        assertEquals(List.of("poseta-0001", "poseta-0002"), b.stream().map(x -> x.get("poseta")).toList());
        assertEquals(5, broj(b.get(1), "aktivno_sekundi"));
        assertEquals(d.predmetId, dug(b.get(1), "predmet_id"), "predmet iz posete u lancu");
        assertEquals(sada(), b.get(1).get("pocetak"));
    }

    /** (iii) Lanac prekinut duže od 24 h (bez sažetka 24 h + 1 min, bez novog otvaranja): ni spajanje ni nova poseta. */
    @Test
    void prekinutLanacSeOdbacuje() {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ZERO);
        sat.pomeri(Duration.ofMinutes(1));
        LocalDateTime prvi = sada();
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 10, 20));
        sat.pomeri(Duration.ofHours(24).plusMinutes(1));

        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 300, 400));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0002", VrstaPosete.PREZENTACIJA, prez, 5, 5));
        Map<String, Object> r = jedini(ana);
        assertEquals(10, broj(r, "aktivno_sekundi"), "prekinut lanac: sažetak se ne spaja");
        assertEquals(20, broj(r, "ukupno_sekundi"));
        assertEquals(prvi, r.get("poslednji_signal"), "ni signal se ne pomera");

        // novo otvaranje ponovo otvara vrata
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ZERO);
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0002", VrstaPosete.PREZENTACIJA, prez, 5, 5));
        assertEquals(2, redovi(ana).size());
    }

    /** (iv) Lanac drugog studenta, drugog objekta ili druge vrste ne pomaže; tuđi objekat i dalje ne ostavlja trag. */
    @Test
    void tudjLanacNePomaze() {
        otvori(bora, "PREZENTACIJA", prez, d.predmetId, Duration.ZERO);
        otvori(ana, "PREZENTACIJA", druga, d.predmetId, Duration.ZERO);
        otvori(ana, "HTML", prez, d.predmetId, Duration.ZERO);
        sat.pomeri(Duration.ofMinutes(1));
        posete.primi(bora, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 10, 10));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, druga, 10, 10));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0002", VrstaPosete.HTML, prez, 10, 10));
        assertEquals(1, redovi(bora).size());
        assertEquals(2, redovi(ana).size());

        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0003", VrstaPosete.PREZENTACIJA, prez, 10, 10));
        sat.pomeri(Duration.ofHours(24));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0004", VrstaPosete.PREZENTACIJA, prez, 10, 10));
        assertEquals(List.of("poseta-0001", "poseta-0002"), redovi(ana).stream().map(x -> x.get("poseta")).toList(),
                "Borin lanac, Anin lanac druge prezentacije i HTML-a istog id-ja ne otvaraju prezentaciju Ani");
    }

    /** Vežbanje: izvlačenje u T, sažetak u T + 1 min; posle 24 h od izvlačenja lanac nosi, prekinut lanac ne. */
    @Test
    void vezbanjeLanac() {
        Long varijanta = tipSaVarijantom();
        izvukao(ana, varijanta, Duration.ZERO);
        sat.pomeri(Duration.ofMinutes(1));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("vezbanje-01", VrstaPosete.VEZBANJE, tip, 10, 10));
        sat.pomeri(Duration.ofHours(24));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("vezbanje-02", VrstaPosete.VEZBANJE, tip, 20, 20));
        List<Map<String, Object>> r = redovi(ana);
        assertEquals(2, r.size(), "izvlačenje je starije od 24 h, lanac nosi novu posetu");
        assertEquals(d.predmetId, dug(r.get(1), "predmet_id"));

        sat.pomeri(Duration.ofHours(24).plusMinutes(1));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("vezbanje-03", VrstaPosete.VEZBANJE, tip, 20, 20));
        assertEquals(2, redovi(ana).size(), "prekinut lanac ne nosi");
    }

    @Test
    void htmlIRezultatTestaBezLista() {
        Long fajl = 880_001L;
        Long test = 880_002L;
        otvori(ana, "HTML", fajl, null, Duration.ofHours(2));
        otvori(ana, "HTML", fajl, d.predmetId, Duration.ofMinutes(2));
        otvori(ana, "REZULTAT_TESTA", test, d.predmetId, Duration.ofMinutes(1));
        posete.primi(ana, UredjajUcenja.TELEFON, new PosetaCmd("html-0001", VrstaPosete.HTML, fajl, 5, 5, 3, List.of(s1), 2,
                List.of(s1), RezimPosete.APLIKACIJA));
        posete.primi(ana, UredjajUcenja.TELEFON, new PosetaCmd("rezultat-01", VrstaPosete.REZULTAT_TESTA, test, 5, 5, 3,
                List.of(s1), 2, List.of(s1), null));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("rezultat-02", VrstaPosete.REZULTAT_TESTA, fajl, 5, 5));

        List<Map<String, Object>> r = redovi(ana);
        assertEquals(2, r.size(), "REZULTAT_TESTA traži događaj REZULTAT_TESTA za taj test, ne HTML");
        for (Map<String, Object> red : r) {
            assertEquals(d.predmetId, dug(red, "predmet_id"), "predmet iz najnovijeg događaja");
            for (String k : List.of("slajdova_ukupno", "slajdova_vidjeno", "najdalji_slajd", "vidjeni_slajdovi",
                    "tacnih_otkriveno", "otkriveni_tacni")) {
                assertNull(red.get(k), red.get("vrsta") + " ne čuva " + k);
            }
            assertEquals(5, broj(red, "aktivno_sekundi"));
        }
        assertEquals("APLIKACIJA", r.get(0).get("rezim"));
        assertNull(r.get(1).get("rezim"), "režim se ne izmišlja");
    }

    @Test
    void vezbanjeTrazIzvlacenje() {
        Long varijanta = tipSaVarijantom();
        PosetaCmd c = new PosetaCmd("vezbanje-01", VrstaPosete.VEZBANJE, tip, 40, 50, 3, List.of(s1), 1, List.of(s1), null);
        izvukao(ana, varijanta, Duration.ofHours(25));
        posete.primi(ana, UredjajUcenja.TELEFON, c);
        assertTrue(redovi(ana).isEmpty(), "izvlačenje starije od 24 h");
        izvukao(bora, varijanta, Duration.ofMinutes(1));
        otvori(ana, "PREZENTACIJA", tip, d.predmetId, Duration.ofMinutes(1));
        posete.primi(ana, UredjajUcenja.TELEFON, c);
        assertTrue(redovi(ana).isEmpty(), "tuđe izvlačenje i događaj druge vrste ne važe");

        izvukao(ana, varijanta, Duration.ofMinutes(10));
        posete.primi(ana, UredjajUcenja.TELEFON, c);
        Map<String, Object> r = jedini(ana);
        assertEquals("VEZBANJE", r.get("vrsta"));
        assertEquals(tip, dug(r, "objekat_id"));
        assertEquals(d.predmetId, dug(r, "predmet_id"), "predmet tipa iz banke");
        assertEquals(40, broj(r, "aktivno_sekundi"));
        assertEquals(50, broj(r, "ukupno_sekundi"));
        assertNull(r.get("vidjeni_slajdovi"));
        assertNull(r.get("slajdova_ukupno"));
        assertNull(r.get("otkriveni_tacni"));
    }

    @Test
    void drugaVrstaIliObjekatIstogIdaSeNeMenja() {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        otvori(ana, "PREZENTACIJA", druga, d.predmetId, Duration.ofMinutes(1));
        otvori(ana, "HTML", 880_003L, d.predmetId, Duration.ofMinutes(1));
        posete.primi(ana, UredjajUcenja.TELEFON, prezentacija("poseta-0001", prez, 10, 10, 3, List.of(s1), 1, List.of()));
        sat.pomeri(Duration.ofSeconds(30));
        posete.primi(ana, UredjajUcenja.TELEFON, prezentacija("poseta-0001", druga, 50, 50, 1, List.of(t1), 1, List.of(t1)));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.HTML, 880_003L, 50, 50));

        Map<String, Object> r = jedini(ana);
        assertEquals("PREZENTACIJA", r.get("vrsta"));
        assertEquals(prez, dug(r, "objekat_id"));
        assertEquals(10, broj(r, "aktivno_sekundi"), "poseta ne skače na drugi objekat");
        assertEquals(List.of(s1), lista(r, "vidjeni_slajdovi"));
        assertEquals(r.get("pocetak"), r.get("poslednji_signal"), "odbijen sažetak ne pomera ni signal");
    }

    // ---------------------------------------------------------------- lažan sažetak (Review Focus 5)

    @Test
    void tudjiSlajdoviSeOdbacuju() {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        posete.primi(ana, UredjajUcenja.TELEFON, prezentacija("poseta-0001", prez, 10, 10, 3,
                List.of(s1, t1, 999_999_999L, s1), 1, List.of(t1)));
        Map<String, Object> r = jedini(ana);
        assertEquals(List.of(s1), lista(r, "vidjeni_slajdovi"), "slajd druge prezentacije, nepostojeći i duplikat otpadaju");
        assertEquals(1, broj(r, "slajdova_vidjeno"));
        assertEquals(List.of(), lista(r, "otkriveni_tacni"));
        assertEquals(0, broj(r, "tacnih_otkriveno"));
    }

    @Test
    void listeNajvise200ISlajdoviOgraniceni() {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        for (int i = 0; i < 205; i++) {
            jdbc.update("insert into slajdovi (prezentacija_id, rb, tip, naslov, postepeno) values (?, ?, 'INFO', ?, 0)",
                    prez, 100 + i, "S" + i);
        }
        List<Long> svi = jdbc.queryForList("select id from slajdovi where prezentacija_id = ? and rb >= 100 order by rb",
                Long.class, prez);
        assertEquals(205, svi.size());
        posete.primi(ana, UredjajUcenja.TELEFON, prezentacija("poseta-0001", prez, 10, 10, 30_000,
                svi.subList(0, 150), 50_000, svi.subList(0, 150)));
        posete.primi(ana, UredjajUcenja.TELEFON, prezentacija("poseta-0001", prez, 10, 10, 30_000,
                svi.subList(100, 205), 50_000, svi));

        Map<String, Object> r = jedini(ana);
        assertEquals(svi.subList(0, 200), lista(r, "vidjeni_slajdovi"), "unija do 200, sačuvani prvi");
        assertEquals(200, broj(r, "slajdova_vidjeno"));
        assertEquals(200, lista(r, "otkriveni_tacni").size());
        assertEquals(200, broj(r, "tacnih_otkriveno"));
        assertEquals(200, broj(r, "slajdova_ukupno"));
        assertEquals(200, broj(r, "najdalji_slajd"));
    }

    @Test
    void najdaljiNeVeciOdUkupnog() {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        posete.primi(ana, UredjajUcenja.TELEFON, prezentacija("poseta-0001", prez, 10, 10, 3, List.of(), 9, List.of()));
        assertEquals(3, broj(jedini(ana), "najdalji_slajd"));
        posete.primi(ana, UredjajUcenja.TELEFON, prezentacija("poseta-0001", prez, 10, 10, 2, List.of(), 1, List.of()));
        Map<String, Object> r = jedini(ana);
        assertEquals(3, broj(r, "slajdova_ukupno"), "GREATEST");
        assertEquals(3, broj(r, "najdalji_slajd"));
    }

    /**
     * Broj slajdova i najdalji slajd ne prelaze stvaran broj slajdova te prezentacije (ovde 3), ni kad sažetak ne javi broj
     * slajdova; najdalji ni sačuvan broj slajdova kad je poznat.
     */
    @Test
    void slajdoviOgraniceniStvarnimBrojemSlajdova() {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        posete.primi(ana, UredjajUcenja.TELEFON, prezentacija("poseta-0001", prez, 10, 10, null, List.of(), 200, List.of()));
        Map<String, Object> r = jedini(ana);
        assertNull(broj(r, "slajdova_ukupno"));
        assertTrue(broj(r, "najdalji_slajd") <= 3, r.toString());
        assertEquals(3, broj(r, "najdalji_slajd"));

        posete.primi(ana, UredjajUcenja.TELEFON, prezentacija("poseta-0001", prez, 10, 10, 200, List.of(), 200, List.of()));
        r = jedini(ana);
        assertEquals(3, broj(r, "slajdova_ukupno"), "200 slajdova u prezentaciji od 3");
        assertEquals(3, broj(r, "najdalji_slajd"));

        otvori(bora, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        posete.primi(bora, UredjajUcenja.TELEFON, prezentacija("poseta-0002", prez, 10, 10, 2, List.of(), 3, List.of()));
        assertEquals(2, broj(jedini(bora), "najdalji_slajd"), "najdalji ne prelazi poznat broj slajdova");
    }

    @Test
    void ukupnoOdsecenoNaStvarnoVreme() {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 10, 10_000));
        Map<String, Object> r = jedini(ana);
        assertEquals(90, broj(r, "ukupno_sekundi"), "prvi sažetak: najviše 0 + 90 s");
        assertEquals(10, broj(r, "aktivno_sekundi"));

        sat.pomeri(Duration.ofMinutes(1));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 10_000, 10_000));
        r = jedini(ana);
        assertTrue(broj(r, "ukupno_sekundi") <= 150, "minut posle prvog sažetka: najviše 60 + 90 s");
        assertEquals(150, broj(r, "ukupno_sekundi"));
        assertEquals(150, broj(r, "aktivno_sekundi"));

        // telefon zaključan preko noći (Review Focus 3): stara poseta ne prelazi 6 h ni stvarno vreme
        sat.pomeri(Duration.ofHours(10));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 50_000, 50_000));
        r = jedini(ana);
        assertEquals(21_600, broj(r, "ukupno_sekundi"));
        assertEquals(21_600, broj(r, "aktivno_sekundi"));
    }

    @Test
    void aktivnoNeVeceOdUkupnog() {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 80, 50));
        Map<String, Object> r = jedini(ana);
        assertEquals(50, broj(r, "ukupno_sekundi"));
        assertEquals(50, broj(r, "aktivno_sekundi"));
        sat.pomeri(Duration.ofSeconds(30));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 200, 60));
        r = jedini(ana);
        assertEquals(60, broj(r, "ukupno_sekundi"));
        assertEquals(60, broj(r, "aktivno_sekundi"));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, null, null));
        r = jedini(ana);
        assertEquals(60, broj(r, "ukupno_sekundi"), "sažetak bez brojeva ne briše sačuvane");
        assertEquals(60, broj(r, "aktivno_sekundi"));
    }

    // ---------------------------------------------------------------- granica novih poseta

    /** {@code broj} poseta studenta sa početkom pre {@code pre} od sada (vrsta i objekat nebitni za granicu). */
    void stareposete(Long student, int broj, Duration pre) {
        LocalDateTime t = sada().minus(pre);
        List<Object[]> redovi = new ArrayList<>();
        for (int i = 0; i < broj; i++) redovi.add(new Object[]{student, "stara-" + pre.toMinutes() + "-" + i, t, t});
        jdbc.batchUpdate("insert into posete_ucenja (student_id, poseta, vrsta, objekat_id, pocetak, poslednji_signal) "
                + "values (?, ?, 'HTML', 1, ?, ?)", redovi);
    }

    /**
     * Najviše 120 novih poseta po studentu u poslednjih sat vremena (redovi sa {@code pocetak} u tom satu): 120. se upisuje,
     * 121. ne, spajanje u postojeću posetu se nikad ne ograničava, stariji redovi i drugi student se ne broje.
     */
    @Test
    void najvise120NovihPosetaNaSat() {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        otvori(bora, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        stareposete(ana, 50, Duration.ofMinutes(61));   // van prozora
        stareposete(ana, 118, Duration.ofMinutes(59));
        stareposete(bora, 120, Duration.ofMinutes(30));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 10, 10));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0002", VrstaPosete.PREZENTACIJA, prez, 10, 10));
        assertEquals(50 + 120, redovi(ana).size(), "do granice (120 u satu) se upisuje");

        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0003", VrstaPosete.PREZENTACIJA, prez, 10, 10));
        assertEquals(50 + 120, redovi(ana).size(), "121. nova poseta u satu se ne upisuje");
        assertTrue(redovi(ana).stream().noneMatch(r -> "poseta-0003".equals(r.get("poseta"))));

        sat.pomeri(Duration.ofSeconds(30));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0002", VrstaPosete.PREZENTACIJA, prez, 25, 25));
        Map<String, Object> spojena = redovi(ana).stream().filter(r -> "poseta-0002".equals(r.get("poseta"))).findFirst()
                .orElseThrow();
        assertEquals(25, broj(spojena, "aktivno_sekundi"), "spajanje u postojeću posetu nema granicu");

        posete.primi(bora, UredjajUcenja.TELEFON, vreme("poseta-0004", VrstaPosete.PREZENTACIJA, prez, 10, 10));
        assertEquals(120, redovi(bora).size(), "granica je po studentu: Bora je već na 120");

        // prozor klizi: posle 2 minuta 118 starih (59 min) ispada iz sata, pa Ana opet može
        sat.pomeri(Duration.ofMinutes(2));
        posete.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0003", VrstaPosete.PREZENTACIJA, prez, 10, 10));
        assertTrue(redovi(ana).stream().anyMatch(r -> "poseta-0003".equals(r.get("poseta"))));
    }

    // ---------------------------------------------------------------- prekidač, pad upisa, trka

    @Test
    void iskljucenoBelezenjeNistaNeUpisuje() {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        PoseteUcenja iskljucene = poseteSa(new UcenjeSvojstva(false, new UcenjeSvojstva.Stanje("-")), poseteRepo);
        iskljucene.primi(ana, UredjajUcenja.TELEFON, vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 10, 10));
        assertTrue(redovi(ana).isEmpty());
    }

    @Test
    void padUpisaSeSamoZapisuje(CapturedOutput izlaz) {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        PosetaUcenjaRepository pada = mock(PosetaUcenjaRepository.class);
        when(pada.obezbedi(anyLong(), anyString(), anyString(), anyLong(), any()))
                .thenThrow(new DataAccessResourceFailureException("tabela zaključana " + ana));
        assertDoesNotThrow(() -> poseteSa(svojstva, pada).primi(ana, UredjajUcenja.TELEFON,
                vreme("poseta-0001", VrstaPosete.PREZENTACIJA, prez, 10, 10)));
        assertTrue(izlaz.getOut().contains("Poseta učenja PREZENTACIJA nije upisana: DataAccessResourceFailureException"),
                izlaz.getOut());
        assertFalse(izlaz.getOut().contains("tabela zaključana"), "poruka greške ne ide u log");
    }

    /**
     * Dva prva sažetka iste posete u istom trenutku (dva taba, ili 60-sekundni sažetak i {@code pagehide}): jedan red sa
     * spojenim vrednostima, bez greške (red se pravi sa {@code INSERT ... ON DUPLICATE KEY UPDATE}, pa zaključava).
     */
    @Test
    void trkaPrvihSazetakaDajeJedanRed(CapturedOutput izlaz) throws Exception {
        otvori(ana, "PREZENTACIJA", prez, d.predmetId, Duration.ofMinutes(1));
        ExecutorService niti = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 10; i++) {
                String id = "trka-" + d.oznaka + "-" + i;
                CyclicBarrier start = new CyclicBarrier(2);
                List<Future<?>> f = new ArrayList<>();
                f.add(niti.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    posete.primi(ana, UredjajUcenja.TELEFON, prezentacija(id, prez, 10, 20, 3, List.of(s1), 1, List.of(s1)));
                    return null;
                }));
                f.add(niti.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    posete.primi(ana, UredjajUcenja.TELEFON, prezentacija(id, prez, 15, 18, 3, List.of(s2), 2, List.of()));
                    return null;
                }));
                for (Future<?> x : f) x.get(20, TimeUnit.SECONDS);
            }
        } finally {
            niti.shutdownNow();
        }
        List<Map<String, Object>> r = redovi(ana);
        assertEquals(10, r.size(), "jedan red po poseti");
        for (Map<String, Object> red : r) {
            assertEquals(20, broj(red, "ukupno_sekundi"), red.toString());
            assertEquals(15, broj(red, "aktivno_sekundi"), red.toString());
            assertEquals(List.of(s1, s2), lista(red, "vidjeni_slajdovi").stream().sorted().toList(), red.toString());
            assertEquals(2, broj(red, "najdalji_slajd"));
        }
        assertFalse(izlaz.getOut().contains("nije upisana"), "nijedan sažetak nije izgubljen: " + izlaz.getOut());
    }

    @Test
    void slajdoviPrezentacijeJednimUpitom() {
        // kontrola za pomoćnu metodu repozitorijuma: svi slajdovi date prezentacije (skup za liste i njihov broj za granice)
        assertEquals(List.of(s1, s2, s3), slajdoviRepo.idsPrezentacije(prez).stream().sorted().toList());
        assertEquals(List.of(t1), slajdoviRepo.idsPrezentacije(druga));
        assertEquals(List.of(), slajdoviRepo.idsPrezentacije(999_999_999L));
    }
}
