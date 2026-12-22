package tri.novica.gfssystem.service.test;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;
import jakarta.servlet.http.Cookie;
import tri.novica.gfssystem.dto.test.online.*;
import tri.novica.gfssystem.entity.test.PrikazPoena;
import tri.novica.gfssystem.entity.test.RezimTesta;
import tri.novica.gfssystem.entity.test.VrstaIspravke;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.security.RacunarSamoTestFilter;
import tri.novica.gfssystem.repository.PolaganjeRepository;
import tri.novica.gfssystem.service.TestService;
import tri.novica.gfssystem.service.banka.GrupaZadatakaService;
import tri.novica.gfssystem.service.banka.VarijantaService;
import tri.novica.gfssystem.service.prijava.PrijavaRacunaraService;
import tri.novica.gfssystem.service.uzivo.TokenHash;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Online test nad pravom MySQL bazom (Flyway, kao CI): šablon iz TEST banke, pravljenje, tok, polaganje studenta (ulazni kod,
 * jedan uređaj, rev, istek sa tolerancijom, dvostruka predaja), ocena u polaganje, ispravka ključa naspram ručnih poena,
 * objava i ključevi studentskog JSON-a, banka (korišćena varijanta) i prijava računara. Bez {@code @Transactional}: svaki
 * poziv servisa se commit-uje, test čisti za sobom.
 */
@SpringBootTest
@AutoConfigureMockMvc
class OnlineTestDbTest {

    static final String SEMA = """
            [{"kljuc":"a","oznaka":"a)","tip":"BROJ","odstupanje":0,"odstupanjeTip":"APSOLUTNO"}]""";
    static final String NEMA = "Nije pronađeno.";

    @Autowired OnlineTestService online;
    @Autowired PolaganjeOnlineTesta polaganje;
    @Autowired RezultatiOnlineTesta rezultati;
    @Autowired SablonTestaService sabloni;
    @Autowired TestService testService;
    @Autowired VarijantaService varijante;
    @Autowired GrupaZadatakaService grupe;
    @Autowired PrijavaRacunaraService racunar;
    @Autowired PolaganjeRepository polaganjeRepository;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired NamedParameterJdbcTemplate namedJdbc;
    @Autowired PlatformTransactionManager transakcije;
    @Autowired NadoknadaZastoja nadoknada;
    @Autowired tri.novica.gfssystem.repository.test.TestSmenaRepository smenaRepository;
    @Autowired MockMvc mvc;

    long predmet, grupa, tip, tipTeorija, koren, list;
    final List<Long> studenti = new ArrayList<>();
    final List<Long> varijanteIds = new ArrayList<>();
    final Map<Long, Double> tacno = new HashMap<>();
    final List<String> mediji = new ArrayList<>();
    final List<Long> testovi = new ArrayList<>();
    long sablon;
    String oznaka;
    /** Uređaji (KOD) studenata: aktivni uređaj primerka je FK na studentski_uredjaji. */
    long uA, uB, uB2, uC;
    /** Uređaji RACUNAR (dorada 4.12.: test se radi samo na računaru). */
    long rA, rA2, rB;

    @BeforeEach
    void setUp() {
        oznaka = UUID.randomUUID().toString().substring(0, 8);
        predmet = insert("predmeti", Map.of("naziv", "Online test DB " + oznaka));
        grupa = insert("grupe", Map.of("naziv", "OT " + oznaka, "godina_upisa", 2026));
        tip = insert("tipovi_testa", Map.of("naziv", "Kolokvijum " + oznaka, "predmet_id", predmet, "aktivan", true));
        tipTeorija = insert("tipovi_testa", Map.of("naziv", "Teorija " + oznaka, "predmet_id", predmet, "aktivan", true));
        for (String ime : List.of("Ana", "Bora", "Ceca")) {
            studenti.add(insert("studenti", Map.of("ime", ime, "prezime", "Online" + oznaka, "godina", 2026,
                    "indeks", "GD" + (100 + studenti.size()) + oznaka.substring(0, 3), "grupa_id", grupa)));
        }
        uA = uredjaj(studenti.get(0), "KOD");
        uB = uredjaj(studenti.get(1), "KOD");
        uB2 = uredjaj(studenti.get(1), "KOD");
        uC = uredjaj(studenti.get(2), "KOD");
        rA = uredjaj(studenti.get(0), "RACUNAR");
        rA2 = uredjaj(studenti.get(0), "RACUNAR");
        rB = uredjaj(studenti.get(1), "RACUNAR");
        koren = grupa(null, "Koren", "[]");
        list = grupa(koren, "Sabiranje", SEMA);
        for (int n = 1; n <= 4; n++) varijanta(list, "V" + n, 10.0 * n);
        sablon = sabloni.kreiraj(new SablonCmd(predmet, tip, "Šablon " + oznaka, null, 45, RezimTesta.POJEDINACNO, 1, 5,
                List.of(new StavkaSablonaCmd("Zadatak 1", 10, 1, List.of(2), false, false, List.of(list))), null, null, null)).id();
    }

    @AfterEach
    void tearDown() {
        nadoknada.postaviAktivna(false);
        jdbc.update("delete from prijave_racunara where student_id in (" + ids(studenti) + ") or student_id is null and kreirano > now() - interval 1 hour and ip = 'test-" + oznaka + "'");
        jdbc.update("delete from pokusaji where kljuc = ?", "ip:test-" + oznaka);
        for (Long t : testovi) {
            jdbc.update("delete from polaganja where test_id = ?", t);
            jdbc.update("delete from testovi where id = ?", t);
        }
        jdbc.update("delete from pokusaji where kljuc like 'primerak:%' and vreme > now() - interval 1 hour");
        jdbc.update("delete from sabloni_testa where predmet_id = ?", predmet);
        jdbc.update("delete from varijante where grupa_id in (select id from grupe_zadataka where predmet_id = ?)", predmet);
        jdbc.update("update grupe_zadataka set roditelj_id = null where predmet_id = ?", predmet);
        jdbc.update("delete from grupe_zadataka where predmet_id = ?", predmet);
        for (String m : mediji) jdbc.update("delete from mediji where id = ?", m);
        jdbc.update("delete from studenti where id in (" + ids(studenti) + ")");
        jdbc.update("delete from tipovi_testa where id in (?, ?)", tip, tipTeorija);
        jdbc.update("delete from grupe where id = ?", grupa);
        jdbc.update("delete from predmeti where id = ?", predmet);
    }

    // ---------------------------------------------------------------- tok

    @Test
    void tokOdPripremeDoObjave() throws Exception {
        OnlineTest t = napravi();
        assertEquals(StanjeOnline.PRIPREMA, t.stanje());
        assertEquals(10, t.maxPoena());
        assertEquals(3, t.studenti());
        long ana = studenti.get(0);
        // test u pripremi je za studenta isto što i nepostojeći
        greska(404, NEMA, () -> polaganje.ulaz(ana, uA, t.testId(), new UlazCmd(null, false), "1.1.1.1"));

        OnlineTest ulaz = online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(true));
        String kod = ulaz.smena().ulazniKod();
        assertNotNull(kod);
        assertEquals(1, polaganje.spisak(ana).size());
        greska(403, PolaganjeOnlineTesta.POGRESAN_KOD, () -> polaganje.ulaz(ana, uA, t.testId(), new UlazCmd("x", false), "1.1.1.1"));
        PolaganjeStudenta ceka = polaganje.ulaz(ana, uA, t.testId(), new UlazCmd(kod, false), "1.1.1.1");
        assertEquals(FazaTesta.CEKANJE, ceka.faza());
        assertNull(ceka.zadaci(), "zadaci tek posle Pokreni");

        online.pokreni(t.testId());
        PolaganjeStudenta radi = polaganje.stanje(ana, uA, t.testId());
        assertEquals(FazaTesta.U_TOKU, radi.faza());
        assertEquals(1, radi.zadaci().size());
        ZadatakTesta z = radi.zadaci().get(0);
        String telo = json.writeValueAsString(radi);
        for (String kljuc : List.of("\"odgovori\"", "\"resenjeSvgId\"", "\"tacno\"", "\"konacnoPriznajeKorake\"")) {
            assertFalse(telo.contains(kljuc), "student ne sme dobiti " + kljuc + ": " + telo);
        }
        double ocekivano = tacnoZa(t.testId(), ana);
        Sacuvano s = polaganje.sacuvaj(ana, uA, t.testId(), z.zadatakId(), new CuvanjeCmd(0, Map.of("a", broj(ocekivano))));
        assertEquals(1, s.rev());
        greska(409, PolaganjeOnlineTesta.ZASTARELA,
                () -> polaganje.sacuvaj(ana, uA, t.testId(), z.zadatakId(), new CuvanjeCmd(0, Map.of("a", "1"))));
        greska(400, "Neispravan format podataka.",
                () -> polaganje.sacuvaj(ana, uA, t.testId(), z.zadatakId(), new CuvanjeCmd(1, Map.of("b", "1"))));

        PolaganjeStudenta predato = polaganje.predaj(ana, uA, t.testId());
        assertEquals(FazaTesta.PREDATO, predato.faza());
        assertNull(predato.zadaci());
        greska(409, PolaganjeOnlineTesta.PREDAT, () -> polaganje.predaj(ana, uA, t.testId()));
        assertEquals(10.0, polaganjeRepository.findByTestIdAndStudentId(t.testId(), ana).orElseThrow().getOstvareniPoeni());
        // online test ulazi u ocenu tek kad je pregledan
        assertNull(polaganjeRepository.findMaxPoeniByStudentAndTipTesta(ana, tip));

        // zatvaranje smene predaje one koji rade; ko nije ni ušao ostaje bez rada i bez polaganja
        greska(409, OnlineTestPravila.NIJE_ZAVRSEN, () -> testService.zavrsiEvidentiranje(t.testId()));
        online.zavrsi(t.testId());
        KonzolaTesta k = online.konzola(t.testId());
        assertEquals(StanjeOnline.ZAVRSEN, k.stanje());
        assertEquals(1, k.predalo());
        assertEquals(3, k.ukupno());
        assertTrue(polaganjeRepository.findByTestIdAndStudentId(t.testId(), studenti.get(1)).isEmpty());
        // rezultat se ne vidi pre objave
        greska(404, NEMA, () -> polaganje.rezultat(ana, t.testId()));
        testService.zavrsiEvidentiranje(t.testId());
        assertEquals(10.0, polaganjeRepository.findMaxPoeniByStudentAndTipTesta(ana, tip));

        rezultati.objavi(t.testId(), new ObjavaCmd(false));
        RezultatTestaStudenta bez = polaganje.rezultat(ana, t.testId());
        assertEquals(10.0, bez.poeni());
        assertFalse(bez.tacniPrikazani());
        assertNull(bez.zadaci().get(0).resenjeSvgId());
        assertNull(bez.zadaci().get(0).polja().get(0).tacno());
        String telo2 = json.writeValueAsString(bez);
        assertFalse(telo2.contains("\"odgovori\""), telo2);
        rezultati.objavi(t.testId(), new ObjavaCmd(true));
        RezultatTestaStudenta sa = polaganje.rezultat(ana, t.testId());
        assertEquals(ocekivano, sa.zadaci().get(0).polja().get(0).tacno().broj());
        List<RezultatTestaKratko> kratko = polaganje.rezultatiPredmeta(ana, predmet);
        assertEquals(1, kratko.size());
        assertTrue(kratko.get(0).racunaSe());
        // tuđ rezultat i nepostojeći test
        greska(404, NEMA, () -> polaganje.rezultat(ana, 999_999_999L));
        // paper endpointi su zatvoreni za online test; završen test se briše sa primercima i polaganjima
        greska(409, OnlineTestPravila.SAMO_PAPIR, () -> testService.dodajIspitanika(t.testId(), ana));
        testService.obrisi(t.testId());
        polaganjeRepository.flush();
        assertTrue(polaganjeRepository.findByTestIdAndStudentId(t.testId(), ana).isEmpty());
    }

    @Test
    void dvaUredjajaIPreuzimanje() {
        OnlineTest t = napravi();
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        long bora = studenti.get(1);
        polaganje.ulaz(bora, uB, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(t.testId());
        greska(409, PolaganjeOnlineTesta.DRUGI_UREDJAJ, () -> polaganje.stanje(bora, uB2, t.testId()));
        greska(409, PolaganjeOnlineTesta.DRUGI_UREDJAJ, () -> polaganje.ulaz(bora, uB2, t.testId(), new UlazCmd(null, false), "2.2.2.2"));
        PolaganjeStudenta drugi = polaganje.ulaz(bora, uB2, t.testId(), new UlazCmd(null, true), "2.2.2.2");
        Long z = drugi.zadaci().get(0).zadatakId();
        greska(409, PolaganjeOnlineTesta.DRUGI_UREDJAJ,
                () -> polaganje.sacuvaj(bora, uB, t.testId(), z, new CuvanjeCmd(0, Map.of("a", "1"))));
        polaganje.sacuvaj(bora, uB2, t.testId(), z, new CuvanjeCmd(0, Map.of("a", "1")));
        KonzolaTesta k = online.konzola(t.testId());
        StudentKonzole sk = k.studenti().stream().filter(x -> x.studentId() == bora).findFirst().orElseThrow();
        assertEquals(1, sk.promenaUredjaja());
        assertFalse(sk.drugaMreza(), "znak druge mreže tek uz bar pet učesnika sa adresom");
        // tuđ zadatak: student koji nije na testu
        long tudji = insert("studenti", Map.of("ime", "Dejan", "prezime", "Online" + oznaka, "godina", 2026,
                "indeks", "GD9" + oznaka.substring(0, 3), "grupa_id", grupa));
        studenti.add(tudji);
        greska(404, NEMA, () -> polaganje.stanje(tudji, uA, t.testId()));
        greska(404, NEMA, () -> polaganje.sacuvaj(tudji, uA, t.testId(), z, new CuvanjeCmd(0, Map.of())));
    }

    @Test
    void istekSaTolerancijomIDvostrukaPredaja() throws Exception {
        OnlineTest t = napravi();
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        long ana = studenti.get(0);
        long ceca = studenti.get(2);
        polaganje.ulaz(ana, uA, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        polaganje.ulaz(ceca, uC, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(t.testId());
        Long z = polaganje.stanje(ana, uA, t.testId()).zadaci().get(0).zadatakId();
        Long zc = polaganje.stanje(ceca, uC, t.testId()).zadaci().get(0).zadatakId();

        // rok prošao pre 5 s: unutar 10 s tolerancije se još čuva
        jdbc.update("update test_smene set rok = ? where test_id = ?", LocalDateTime.now().minusSeconds(5), t.testId());
        polaganje.sacuvaj(ana, uA, t.testId(), z, new CuvanjeCmd(0, Map.of("a", broj(tacnoZa(t.testId(), ana)))));
        // pre 20 s: odbijeno, a sledeće čitanje zaključava primerak sa sačuvanim (ISTEK)
        jdbc.update("update test_smene set rok = ? where test_id = ?", LocalDateTime.now().minusSeconds(20), t.testId());
        greska(409, PolaganjeOnlineTesta.ISTEKLO,
                () -> polaganje.sacuvaj(ana, uA, t.testId(), z, new CuvanjeCmd(1, Map.of("a", "0"))));
        assertEquals(FazaTesta.PREDATO, polaganje.stanje(ana, uA, t.testId()).faza());
        assertEquals(10.0, polaganjeRepository.findByTestIdAndStudentId(t.testId(), ana).orElseThrow().getOstvareniPoeni());

        // dvostruka predaja u isto vreme: tačno jedna prolazi
        jdbc.update("update test_smene set rok = ? where test_id = ?", LocalDateTime.now().plusMinutes(10), t.testId());
        polaganje.sacuvaj(ceca, uC, t.testId(), zc, new CuvanjeCmd(0, Map.of("a", "1")));
        ExecutorService ex = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<String>> f = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                f.add(ex.submit(() -> {
                    start.await();
                    try {
                        polaganje.predaj(ceca, uC, t.testId());
                        return "ok";
                    } catch (SystemException e) {
                        return e.getMessage();
                    }
                }));
            }
            start.countDown();
            List<String> ishodi = new ArrayList<>();
            for (Future<String> x : f) ishodi.add(x.get(30, TimeUnit.SECONDS));
            assertEquals(1, ishodi.stream().filter("ok"::equals).count(), ishodi.toString());
            assertTrue(ishodi.contains(PolaganjeOnlineTesta.PREDAT), ishodi.toString());
        } finally {
            ex.shutdownNow();
        }
        assertEquals(1, jdbc.queryForObject("select count(*) from polaganja where test_id = ? and student_id = ?",
                Integer.class, t.testId(), ceca));
    }

    @Test
    void ispravkaKljucaIRucniPoeniIVracanje() {
        OnlineTest t = napravi();
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        long ana = studenti.get(0);
        polaganje.ulaz(ana, uA, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(t.testId());
        Long z = polaganje.stanje(ana, uA, t.testId()).zadaci().get(0).zadatakId();
        polaganje.sacuvaj(ana, uA, t.testId(), z, new CuvanjeCmd(0, Map.of("a", "7")));
        polaganje.predaj(ana, uA, t.testId());
        assertEquals(0.0, poeni(t.testId(), ana));
        Long varijanta = jdbc.queryForObject("select varijanta_id from test_primerak_zadaci where id = ?", Long.class, z);

        OdgovoriTesta o = rezultati.ispravi(t.testId(), new IspravkaCmd(varijanta, "a", VrstaIspravke.KLJUC, "{\"broj\":7}"));
        assertEquals(10.0, poeni(t.testId(), ana));
        Long ispravka = o.ispravke().get(o.ispravke().size() - 1).id();
        // ručni poeni pobeđuju automatske, i posle nove ispravke
        rezultati.rucniPoeni(t.testId(), z, new RucniPoeniCmd(4.5, "delimično"));
        assertEquals(4.5, poeni(t.testId(), ana));
        rezultati.vratiIspravku(t.testId(), ispravka);
        assertEquals(4.5, poeni(t.testId(), ana));
        greska(409, "Ispravka je već vraćena.", () -> rezultati.vratiIspravku(t.testId(), ispravka));
        rezultati.rucniPoeni(t.testId(), z, new RucniPoeniCmd(null, null));
        assertEquals(0.0, poeni(t.testId(), ana));
        greska(400, null, () -> rezultati.rucniPoeni(t.testId(), z, new RucniPoeniCmd(11.0, null)));
    }

    // ---------------------------------------------------------------- dorada 4.12. (spec 24.2-24.4, 24.14)

    @Test
    void samoRacunar() {
        OnlineTest t = napraviPodrazumevano(LocalDate.now());
        assertTrue(t.samoRacunar());
        assertTrue(t.potvrdaIdentiteta());
        assertEquals(PrikazPoena.ODMAH, t.prikazPoena());
        assertTrue(t.prikazNetacnih());
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        long ana = studenti.get(0);
        assertTrue(polaganje.spisak(ana).get(0).samoRacunar());
        // iz sesije KOD (telefon): ulaz, zadaci, čuvanje i predaja su 403
        greska(403, PolaganjeOnlineTesta.SAMO_RACUNAR, () -> polaganje.ulaz(ana, uA, t.testId(), new UlazCmd(null, false), "1.1.1.1"));
        polaganje.ulaz(ana, rA, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(t.testId());
        greska(403, PolaganjeOnlineTesta.SAMO_RACUNAR, () -> polaganje.stanje(ana, uA, t.testId()));
        Long z = polaganje.stanje(ana, rA, t.testId()).zadaci().get(0).zadatakId();
        greska(403, PolaganjeOnlineTesta.SAMO_RACUNAR,
                () -> polaganje.sacuvaj(ana, uA, t.testId(), z, new CuvanjeCmd(0, Map.of("a", "1"))));
        greska(403, PolaganjeOnlineTesta.SAMO_RACUNAR, () -> polaganje.predaj(ana, uA, t.testId()));
        polaganje.sacuvaj(ana, rA, t.testId(), z, new CuvanjeCmd(0, Map.of("a", "1")));
        // nastavnik isključi „samo računar“ (izlaz u nuždi): telefon prolazi
        OnlineTest bez = online.podesavanja(t.testId(), new PodesavanjaTestaCmd(false, null, null, null));
        assertFalse(bez.samoRacunar());
        assertTrue(bez.potvrdaIdentiteta(), "ostala podešavanja se ne menjaju");
        PolaganjeStudenta telefon = polaganje.ulaz(ana, uA, t.testId(), new UlazCmd(null, true), "1.1.1.1");
        assertEquals(FazaTesta.U_TOKU, telefon.faza());
        assertFalse(telefon.racunar());
    }

    @Test
    void potvrdaIdentitetaPolaganjeIRezultatPreObjave() throws Exception {
        OnlineTest t = napraviPodrazumevano(LocalDate.now());
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        long ana = studenti.get(0);
        StudentKonzole pre = red(online.konzola(t.testId()), ana);
        greska(409, OnlineTestService.NIJE_USAO, () -> online.identitet(t.testId(), pre.primerakId(), new IdentitetCmd(true, null)));
        polaganje.ulaz(ana, rA, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(t.testId());
        KonzolaTesta k = online.konzola(t.testId());
        assertTrue(k.potvrdaIdentiteta());
        assertEquals(1, k.cekajuPotvrdu());
        Long z = polaganje.stanje(ana, rA, t.testId()).zadaci().get(0).zadatakId();
        polaganje.sacuvaj(ana, rA, t.testId(), z, new CuvanjeCmd(0, Map.of("a", broj(tacnoZa(t.testId(), ana)))));
        PolaganjeStudenta predato = polaganje.predaj(ana, rA, t.testId());
        assertEquals(FazaTesta.PREDATO, predato.faza());
        assertTrue(predato.potvrdaIdentiteta());
        assertFalse(predato.identitetPotvrdjen());
        assertFalse(predato.rezultatDostupan());
        assertNull(predato.sledeci());
        // bez potvrde: ocenjeno, ali nema polaganja ni rezultata
        assertTrue(polaganjeRepository.findByTestIdAndStudentId(t.testId(), ana).isEmpty());
        greska(404, NEMA, () -> polaganje.rezultat(ana, t.testId()));
        // predmet bez predavanja i bez rezultata je za studenta tuđ
        greska(404, NEMA, () -> polaganje.rezultatiPredmeta(ana, predmet));

        long pid = red(k, ana).primerakId();
        KonzolaTesta potvrdjeno = online.identitet(t.testId(), pid, new IdentitetCmd(true, null));
        assertNotNull(red(potvrdjeno, ana).identitetPotvrdjen());
        assertEquals(0, potvrdjeno.cekajuPotvrdu());
        assertEquals(10.0, poeni(t.testId(), ana));
        // rezultat se čita iz svake sesije (i telefona), zbir odmah, privremeno; detalji tek kad se smena zatvori
        PolaganjeStudenta telefon = polaganje.stanje(ana, uA, t.testId());
        assertTrue(telefon.identitetPotvrdjen());
        assertTrue(telefon.rezultatDostupan());
        RezultatTestaStudenta r = polaganje.rezultat(ana, t.testId());
        assertEquals(10.0, r.poeni());
        assertTrue(r.privremeno());
        assertFalse(r.detaljiVidljivi());
        assertTrue(r.zadaci().isEmpty());
        assertNull(r.polozio());
        kljuceviBezTacnih(r);
        List<RezultatTestaKratko> kratko = polaganje.rezultatiPredmeta(ana, predmet);
        assertEquals(1, kratko.size());
        assertTrue(kratko.get(0).privremeno());
        assertFalse(kratko.get(0).racunaSe());

        // povlačenje briše polaganje i rezultat
        online.identitet(t.testId(), pid, new IdentitetCmd(false, null));
        assertTrue(polaganjeRepository.findByTestIdAndStudentId(t.testId(), ana).isEmpty());
        greska(404, NEMA, () -> polaganje.rezultat(ana, t.testId()));

        // posle zatvaranja smene: potvrda traži napomenu, „Završi evidentiranje“ čeka potvrde; bez drugog testa istog dana
        // sesija računara se gasi 5 minuta posle zatvaranja
        online.zavrsi(t.testId());
        assertTrue(jdbc.queryForObject("select istice from studentski_uredjaji where id = ?", LocalDateTime.class, rA)
                .isBefore(LocalDateTime.now().plusMinutes(6)));
        greska(409, "1 predat primerak nema potvrđen identitet: potvrdi ih ili poništi.",
                () -> testService.zavrsiEvidentiranje(t.testId()));
        greska(400, OnlineTestService.POTVRDA_NAPOMENA, () -> online.identitet(t.testId(), pid, new IdentitetCmd(true, " ")));
        online.identitet(t.testId(), pid, new IdentitetCmd(true, "otišao pre provere, indeks pokazao posle"));
        RezultatTestaStudenta detalji = polaganje.rezultat(ana, t.testId());
        assertTrue(detalji.detaljiVidljivi());
        assertEquals(1, detalji.zadaci().size());
        assertEquals(1.0, detalji.zadaci().get(0).polja().get(0).udeo());
        assertNotNull(detalji.zadaci().get(0).polja().get(0).uneto());
        kljuceviBezTacnih(detalji);
        // bez „vidi netačno“ samo zbir
        online.podesavanja(t.testId(), new PodesavanjaTestaCmd(null, null, null, false));
        assertTrue(polaganje.rezultat(ana, t.testId()).zadaci().isEmpty());
        // NA_OBJAVI: ništa do objave
        online.podesavanja(t.testId(), new PodesavanjaTestaCmd(null, null, PrikazPoena.NA_OBJAVI, true));
        greska(404, NEMA, () -> polaganje.rezultat(ana, t.testId()));
        testService.zavrsiEvidentiranje(t.testId());
        greska(409, "Evidentiranje je završeno.", () -> online.identitet(t.testId(), pid, new IdentitetCmd(false, null)));
        rezultati.objavi(t.testId(), new ObjavaCmd(false));
        RezultatTestaStudenta objavljeno = polaganje.rezultat(ana, t.testId());
        assertFalse(objavljeno.privremeno());
        kljuceviBezTacnih(objavljeno);
        rezultati.objavi(t.testId(), new ObjavaCmd(true));
        String telo = json.writeValueAsString(polaganje.rezultat(ana, t.testId()));
        assertTrue(telo.contains("\"tacno\"") && telo.contains("\"resenjeSvgId\""), telo);
    }

    @Test
    void nastavnikPrijavljujeRacunar() {
        OnlineTest t = napraviPodrazumevano(LocalDate.now());
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        long ana = studenti.get(0);
        greska(404, PrijavaRacunaraService.NEMA_RACUNARA,
                () -> online.racunar(t.testId(), new RacunarCmd(ana, "0000", true)));
        greska(400, null, () -> online.racunar(t.testId(), new RacunarCmd(ana, "12a4", true)));
        // dva računara sa istim brojem
        ZahtevRacunara prvi = racunar.zahtev("test-" + oznaka, new MockHttpServletRequest(), new MockHttpServletResponse());
        MockHttpServletResponse res = new MockHttpServletResponse();
        ZahtevRacunara drugi = racunar.zahtev("test-" + oznaka, new MockHttpServletRequest(), res);
        String broj = "4321";
        jdbc.update("update prijave_racunara set broj = ? where token_hes in (?, ?)", broj, TokenHash.od(prvi.token()),
                TokenHash.od(drugi.token()));
        greska(409, PrijavaRacunaraService.DVA_RACUNARA, () -> online.racunar(t.testId(), new RacunarCmd(ana, broj, true)));
        jdbc.update("update prijave_racunara set broj = '9998' where token_hes = ?", TokenHash.od(prvi.token()));
        // student koji nije na testu
        long tudji = insert("studenti", Map.of("ime", "Dejan", "prezime", "Online" + oznaka, "godina", 2026,
                "indeks", "GD9" + oznaka.substring(0, 3), "grupa_id", grupa));
        studenti.add(tudji);
        greska(404, "Student nije na testu.", () -> online.racunar(t.testId(), new RacunarCmd(tudji, broj, true)));

        KonzolaTesta k = online.racunar(t.testId(), new RacunarCmd(ana, broj, true));
        assertNotNull(red(k, ana).identitetPotvrdjen(), "„Indeks proveren“ odmah potvrđuje identitet");
        // računar pri sledećem čitanju dobija sesiju RACUNAR tog studenta
        MockHttpServletRequest citaj = new MockHttpServletRequest();
        citaj.setCookies(res.getCookie(PrijavaRacunaraService.KOLACIC));
        MockHttpServletResponse preuzeto = new MockHttpServletResponse();
        assertEquals("ODOBREN", racunar.stanje(null, citaj, preuzeto).stanje());
        assertNotNull(preuzeto.getCookie("gfs_student"));
        assertEquals("RACUNAR", jdbc.queryForObject(
                "select nacin from studentski_uredjaji where student_id = ? order by id desc limit 1", String.class, ana));
        assertEquals(1, jdbc.queryForObject("select count(*) from test_dogadjaji d join test_primerci p on p.id = d.primerak_id "
                + "where p.test_id = ? and d.vrsta = 'RACUNAR_OD_NASTAVNIKA'", Integer.class, t.testId()));
        // potrošen zahtev se više ne nalazi
        greska(404, PrijavaRacunaraService.NEMA_RACUNARA, () -> online.racunar(t.testId(), new RacunarCmd(ana, broj, true)));
    }

    /**
     * Bezbednosna ispravka 9.12.2026, kroz pravi bezbednosni lanac (MockMvc): sesija RACUNAR prolazi ceo tok testa (spisak,
     * ulaz, stanje, čuvanje, meki znak, predaja, rezultat, ostali testovi predmeta), a nalog van testa joj je 403; ista
     * stvar iz obične sesije (KOD) radi kao pre.
     */
    @Test
    void racunarKrozLanacVidiSamoTest() throws Exception {
        OnlineTest t = napraviPodrazumevano(LocalDate.now());   // samo računar, poeni odmah, potvrda identiteta
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        long ana = studenti.get(0);
        Cookie racunar = sesija(ana, "RACUNAR");
        Cookie telefon = sesija(ana, "KOD");
        String test = "/public/nalog/testovi/" + t.testId();

        MvcResult spisak = posalji(get("/public/nalog/testovi"), racunar, 200);
        assertTrue(spisak.getResponse().getContentAsString().contains("\"testId\":" + t.testId()));
        posalji(post(test + "/ulaz").contentType(MediaType.APPLICATION_JSON).content("{\"kod\":null,\"preuzmi\":false}"), racunar, 200);
        online.pokreni(t.testId());
        PolaganjeStudenta radi = json.readValue(posalji(get(test), racunar, 200).getResponse().getContentAsString(),
                PolaganjeStudenta.class);
        assertEquals(FazaTesta.U_TOKU, radi.faza());
        assertTrue(radi.racunar());
        ZadatakTesta z = radi.zadaci().get(0);
        posalji(put(test + "/zadaci/" + z.zadatakId()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"rev\":0,\"uneto\":{\"a\":\"" + broj(tacnoZa(t.testId(), ana)) + "\"}}"), racunar, 200);
        posalji(post(test + "/dogadjaj").contentType(MediaType.APPLICATION_JSON)
                .content("{\"vrsta\":\"NAPUSTIO\",\"trajanjeMs\":null}"), racunar, 204);
        posalji(post(test + "/predaj"), racunar, 200);
        online.identitet(t.testId(), red(online.konzola(t.testId()), ana).primerakId(), new IdentitetCmd(true, null));
        RezultatTestaStudenta r = json.readValue(posalji(get(test + "/rezultat"), racunar, 200).getResponse().getContentAsString(),
                RezultatTestaStudenta.class);
        assertEquals(10.0, r.poeni());
        assertEquals(predmet, r.predmetId(), "predmet testa je u rezultatu (kartica ostalih testova dana bez GET predmeti)");
        posalji(get("/public/nalog/predmeti/" + predmet + "/testovi"), racunar, 200);
        posalji(get("/public/nalog/ja"), racunar, 200);

        // ostatak naloga: 403 za računar, radi za telefon
        for (String putanja : List.of("/public/nalog/predmeti", "/public/nalog/predmeti/" + predmet + "/prezentacije",
                "/public/nalog/predmeti/" + predmet + "/fajlovi", "/public/nalog/predmeti/" + predmet + "/vezbanje",
                "/public/nalog/predmeti/" + predmet + "/prisustvo", "/public/nalog/predmeti/" + predmet + "/ocena",
                "/public/nalog/casovi", "/public/nalog/obavestenja", "/public/nalog/podesavanja")) {
            MvcResult odbijen = posalji(get(putanja), racunar, 403);
            assertTrue(odbijen.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                    .contains(RacunarSamoTestFilter.SAMO_TEST), putanja);
            assertNotEquals(403, posalji(get(putanja), telefon, null).getResponse().getStatus(), "telefon: " + putanja);
        }
        posalji(get("/public/nalog/fajlovi/1/prikaz"), racunar, 403);
        posalji(post("/public/nalog/vezbanje").contentType(MediaType.APPLICATION_JSON).content("{}"), racunar, 403);
        posalji(get("/public/nalog/prezentacije/1"), racunar, 403);

        // odjava sa računara radi; posle nje je kolačić nevažeći
        posalji(post("/public/nalog/odjava"), racunar, null);
        posalji(get("/public/nalog/testovi"), racunar, 401);
    }

    /** Zahtev kroz lanac sa kolačićem studenta (isto poreklo); {@code status == null}: bilo koji. */
    MvcResult posalji(MockHttpServletRequestBuilder b, Cookie kolacic, Integer status) throws Exception {
        MvcResult r = mvc.perform(b.cookie(kolacic).header("Sec-Fetch-Site", "same-origin")).andReturn();
        if (status != null) {
            assertEquals(status.intValue(), r.getResponse().getStatus(),
                    r.getRequest().getMethod() + " " + r.getRequest().getRequestURI() + ": "
                            + r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        }
        return r;
    }

    /** Uređaj sa poznatim tokenom (kolačić {@code gfs_student}) za studenta. */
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

    @Test
    void dvaTestaZaredom() {
        LocalDate danas = LocalDate.now();
        OnlineTest prvi = napraviPodrazumevano(danas);
        OnlineTest drugi = napraviPodrazumevano(danas, tipTeorija);
        long ana = studenti.get(0);
        long bora = studenti.get(1);
        online.otvoriUlaz(prvi.testId(), new OtvoriUlazCmd(false));
        polaganje.ulaz(ana, rA, prvi.testId(), new UlazCmd(null, false), "1.1.1.1");
        polaganje.ulaz(bora, rB, prvi.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(prvi.testId());
        PolaganjeStudenta predato = polaganje.predaj(ana, rA, prvi.testId());
        // „Sledi: …“ posle predaje, ulaz drugog još nije otvoren
        assertNotNull(predato.sledeci());
        assertEquals(drugi.testId(), predato.sledeci().testId());
        assertFalse(predato.sledeci().ulazOtvoren());
        long pid = red(online.konzola(prvi.testId()), ana).primerakId();
        online.identitet(prvi.testId(), pid, new IdentitetCmd(true, null));

        // zatvaranje prvog ne skraćuje sesiju računara dok drugi čeka
        online.zavrsi(prvi.testId());
        assertTrue(jdbc.queryForObject("select istice from studentski_uredjaji where id = ?", LocalDateTime.class, rA)
                .isAfter(LocalDateTime.now().plusHours(12)), "sesija računara preživi prvi test");
        online.otvoriUlaz(drugi.testId(), new OtvoriUlazCmd(false));
        assertTrue(polaganje.stanje(ana, rA, prvi.testId()).sledeci().ulazOtvoren());

        // potvrda se prenosi uz isti uređaj i isti dan, već u odgovoru na ulaz (strana ne čeka sledeće osvežavanje)
        assertTrue(polaganje.ulaz(ana, rA, drugi.testId(), new UlazCmd(null, false), "1.1.1.1").identitetPotvrdjen());
        polaganje.ulaz(bora, rB, drugi.testId(), new UlazCmd(null, false), "1.1.1.1");
        KonzolaTesta k2 = online.konzola(drugi.testId());
        assertNotNull(red(k2, ana).identitetPotvrdjen(), "Ana je već „Indeks proveren“");
        assertNull(red(k2, bora).identitetPotvrdjen(), "Bora nije potvrđen na prvom");
        assertEquals(1, k2.cekajuPotvrdu());
        online.pokreni(drugi.testId());
        PolaganjeStudenta drugoPredato = polaganje.predaj(ana, rA, drugi.testId());
        assertTrue(drugoPredato.identitetPotvrdjen());
        assertTrue(drugoPredato.rezultatDostupan());
        assertNull(drugoPredato.sledeci());
        assertTrue(polaganjeRepository.findByTestIdAndStudentId(drugi.testId(), ana).isPresent());

        // povlačenje na drugom važi i za prvi
        online.identitet(drugi.testId(), red(online.konzola(drugi.testId()), ana).primerakId(), new IdentitetCmd(false, null));
        assertTrue(polaganjeRepository.findByTestIdAndStudentId(prvi.testId(), ana).isEmpty());
        assertTrue(polaganjeRepository.findByTestIdAndStudentId(drugi.testId(), ana).isEmpty());
        // potvrda na prvom (posle zatvaranja, sa napomenom) vraća polaganje i drugom
        online.identitet(prvi.testId(), pid, new IdentitetCmd(true, "provereno na kraju"));
        assertTrue(polaganjeRepository.findByTestIdAndStudentId(drugi.testId(), ana).isPresent());
    }

    /**
     * Stejdžing 9.12.2026 (Ana na računaru): zadaci predati, teorija otvorena i pokrenuta, a ekran je pisao „Sledi: Teorija.
     * Sačekaj da nastavnik otvori ulaz.“ jer je istog dana postojala i teorija koju nastavnik nikad nije otvorio, sa manjim
     * id-jem. Teoriju je Ana pre toga otvorila sa drugog računara; svaka nova prijava računara je nov uređaj, pa stanje
     * vraća 409, a jedini izlaz je ulaz sa {@code preuzmi} (nastavnik vidi promenu uređaja).
     */
    @Test
    void drugiTestPosleOdjaveIPrijaveNaDrugomRacunaru() {
        LocalDate danas = LocalDate.now();
        OnlineTest zadaci = napraviPodrazumevano(danas);
        OnlineTest zaboravljena = napraviPodrazumevano(danas, tipTeorija);
        OnlineTest teorija = napraviPodrazumevano(danas, tipTeorija);
        long ana = studenti.get(0);
        long rA3 = uredjaj(ana, "RACUNAR");
        online.otvoriUlaz(zadaci.testId(), new OtvoriUlazCmd(false));
        online.otvoriUlaz(teorija.testId(), new OtvoriUlazCmd(false));
        polaganje.ulaz(ana, rA, zadaci.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(zadaci.testId());
        PolaganjeStudenta predato = polaganje.predaj(ana, rA, zadaci.testId());
        assertEquals(teorija.testId(), predato.sledeci().testId(), "otvoren ulaz ima prednost nad manjim id-jem bez ulaza");
        assertTrue(predato.sledeci().ulazOtvoren());

        // teoriju otvara sa drugog računara (rA2), pa se tamo odjavi; nastavnik pokreće teoriju
        polaganje.ulaz(ana, rA2, teorija.testId(), new UlazCmd(null, false), "2.2.2.2");
        online.pokreni(teorija.testId());
        // nova prijava (rA3): izbor testa vidi teoriju u toku, „Sledi“ na predatim zadacima je teorija, ulaz otvoren
        assertEquals(FazaTesta.U_TOKU, polaganje.spisak(ana).stream().filter(x -> x.testId().equals(teorija.testId()))
                .findFirst().orElseThrow().faza());
        PolaganjeStudenta zadaciSaNovog = polaganje.stanje(ana, rA3, zadaci.testId());
        assertEquals(FazaTesta.PREDATO, zadaciSaNovog.faza());
        assertEquals(teorija.testId(), zadaciSaNovog.sledeci().testId());
        assertTrue(zadaciSaNovog.sledeci().ulazOtvoren());
        greska(409, PolaganjeOnlineTesta.DRUGI_UREDJAJ, () -> polaganje.stanje(ana, rA3, teorija.testId()));
        greska(409, PolaganjeOnlineTesta.DRUGI_UREDJAJ,
                () -> polaganje.ulaz(ana, rA3, teorija.testId(), new UlazCmd(null, false), "3.3.3.3"));
        // „Nastavi na ovom računaru“
        PolaganjeStudenta ovde = polaganje.ulaz(ana, rA3, teorija.testId(), new UlazCmd(null, true), "3.3.3.3");
        assertEquals(FazaTesta.U_TOKU, ovde.faza());
        assertNotNull(ovde.zadaci());
        assertEquals(FazaTesta.U_TOKU, polaganje.stanje(ana, rA3, teorija.testId()).faza());
        greska(409, PolaganjeOnlineTesta.DRUGI_UREDJAJ, () -> polaganje.stanje(ana, rA2, teorija.testId()));
        assertEquals(1, red(online.konzola(teorija.testId()), ana).promenaUredjaja());
        polaganje.sacuvaj(ana, rA3, teorija.testId(), ovde.zadaci().get(0).zadatakId(), new CuvanjeCmd(0, Map.of("a", "1")));

        // posle teorije ostaje samo zaboravljena teorija (ulaz zatvoren, isti tip kao predata): ne nudi se, nema na šta da čeka
        PolaganjeStudenta kraj = polaganje.predaj(ana, rA3, teorija.testId());
        assertNull(kraj.sledeci());
        // kad nastavnik ipak otvori ulaz, nudi se
        online.otvoriUlaz(zaboravljena.testId(), new OtvoriUlazCmd(false));
        assertEquals(zaboravljena.testId(), polaganje.stanje(ana, rA3, teorija.testId()).sledeci().testId());
    }

    /**
     * Stejdžing 9.12.2026: Ana predala zadatke i teoriju svog termina, a na spisku je i zadataka drugog termina (u pripremi).
     * Ekran nije smeo da kaže „Sledi: zadaci. Sačekaj da nastavnik otvori ulaz.“: isti tip je već predat danas.
     */
    @Test
    void drugiTerminIstogTipaSeNeNudiPosleOba() {
        LocalDate danas = LocalDate.now();
        OnlineTest zadaci = napraviPodrazumevano(danas);
        OnlineTest teorija = napraviPodrazumevano(danas, tipTeorija);
        OnlineTest zadaciDrugiTermin = napraviPodrazumevano(danas);
        long ana = studenti.get(0);
        for (OnlineTest t : List.of(zadaci, teorija)) online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        polaganje.ulaz(ana, rA, zadaci.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(zadaci.testId());
        PolaganjeStudenta posleZadataka = polaganje.predaj(ana, rA, zadaci.testId());
        assertEquals(teorija.testId(), posleZadataka.sledeci().testId());
        polaganje.ulaz(ana, rA, teorija.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(teorija.testId());
        assertNull(polaganje.predaj(ana, rA, teorija.testId()).sledeci(), "zadaci drugog termina se ne nude");
        assertNull(polaganje.stanje(ana, rA, zadaci.testId()).sledeci());
        assertNotNull(zadaciDrugiTermin);
    }

    @Test
    void potvrdaSeNePrenosiSaDrugogUredjajaNiDana() {
        LocalDate danas = LocalDate.now();
        OnlineTest prvi = napraviPodrazumevano(danas);
        OnlineTest drugi = napraviPodrazumevano(danas);
        OnlineTest sutra = napraviPodrazumevano(danas.plusDays(1));
        long ana = studenti.get(0);
        for (OnlineTest t : List.of(prvi, drugi, sutra)) online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        polaganje.ulaz(ana, rA, prvi.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.identitet(prvi.testId(), red(online.konzola(prvi.testId()), ana).primerakId(), new IdentitetCmd(true, null));
        // drugi računar (nova prijava) traži novu potvrdu
        polaganje.ulaz(ana, rA2, drugi.testId(), new UlazCmd(null, false), "1.1.1.1");
        assertNull(red(online.konzola(drugi.testId()), ana).identitetPotvrdjen());
        // isti računar, drugi dan: nova potvrda
        polaganje.ulaz(ana, rA, sutra.testId(), new UlazCmd(null, false), "1.1.1.1");
        assertNull(red(online.konzola(sutra.testId()), ana).identitetPotvrdjen());
    }

    void kljuceviBezTacnih(RezultatTestaStudenta r) throws Exception {
        String telo = json.writeValueAsString(r);
        for (String kljuc : List.of("\"tacno\"", "\"resenjeSvgId\"", "\"odgovori\"")) {
            assertFalse(telo.contains(kljuc), "pre objave sa tačnim odgovorima student ne sme dobiti " + kljuc + ": " + telo);
        }
    }

    static StudentKonzole red(KonzolaTesta k, long studentId) {
        return k.studenti().stream().filter(x -> x.studentId() == studentId).findFirst().orElseThrow();
    }

    // ---------------------------------------------------------------- banka

    @Test
    void varijantaIGrupaSaTestaSeNeBrisu() {
        OnlineTest t = napravi();
        Long naTestu = jdbc.queryForObject("select min(varijanta_id) from test_primerak_zadaci z join test_primerci p on p.id = z.primerak_id "
                + "where p.test_id = ?", Long.class, t.testId());
        greska(409, GrupaZadatakaService.KORISCENO_NA_TESTU, () -> varijante.obrisi(naTestu));
        greska(409, GrupaZadatakaService.KORISCENO_NA_TESTU, () -> grupe.obrisi(list));
    }

    // ---------------------------------------------------------------- prijava računara

    @Test
    void prijavaRacunara() {
        long ana = studenti.get(0);
        long kodUredjaj = uredjaj(ana, "KOD");
        long racunarUredjaj = uredjaj(ana, "RACUNAR");
        MockHttpServletRequest req = new MockHttpServletRequest();
        MockHttpServletResponse res = new MockHttpServletResponse();
        ZahtevRacunara z = racunar.zahtev("test-" + oznaka, req, res);
        assertEquals(4, z.broj().length());
        Cookie tajna = res.getCookie(PrijavaRacunaraService.KOLACIC);
        assertNotNull(tajna);
        assertEquals(1, jdbc.queryForObject("select count(*) from prijave_racunara where token_hes = ?", Integer.class,
                TokenHash.od(z.token())), "u bazi samo heš tokena");

        MockHttpServletRequest citaj = new MockHttpServletRequest();
        citaj.setCookies(tajna);
        assertEquals("CEKA", racunar.stanje(null, citaj, new MockHttpServletResponse()).stanje());

        assertEquals(z.broj(), racunar.zaOdobrenje(ana, z.token()).broj());
        greska(403, PrijavaRacunaraService.SA_TELEFONA, () -> racunar.odobri(ana, racunarUredjaj, z.token()));
        racunar.odobri(ana, kodUredjaj, z.token());

        MockHttpServletResponse preuzeto = new MockHttpServletResponse();
        assertEquals("ODOBREN", racunar.stanje(null, citaj, preuzeto).stanje());
        assertNotNull(preuzeto.getCookie("gfs_student"));
        Map<String, Object> novi = jdbc.queryForMap(
                "select nacin, timestampdiff(minute, prvi_ulaz, istice) m from studentski_uredjaji where student_id = ? order by id desc limit 1", ana);
        assertEquals("RACUNAR", novi.get("nacin"));
        assertEquals(240L, ((Number) novi.get("m")).longValue());
        // jednokratno
        assertEquals("ISTEKAO", racunar.stanje(null, citaj, new MockHttpServletResponse()).stanje());
        greska(410, PrijavaRacunaraService.ISTEKLA, () -> racunar.odobri(ana, kodUredjaj, z.token()));
        greska(410, PrijavaRacunaraService.ISTEKLA, () -> racunar.zaOdobrenje(ana, "nepostojeci"));
    }

    // ---------------------------------------------------------------- nadoknada zastoja (V33)

    /** Sat koji test pomera (hibernacija: zid sata skoči, memorija instance ostaje). */
    static final class PomerljivSat extends Clock {
        volatile Instant sada;

        PomerljivSat(Instant sada) {
            this.sada = sada;
        }

        @Override public ZoneId getZone() { return ZoneId.systemDefault(); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return sada; }

        void pomeri(long sekundi) {
            sada = sada.plusSeconds(sekundi);
        }

        LocalDateTime lokalno() {
            return LocalDateTime.ofInstant(sada, getZone()).truncatedTo(ChronoUnit.MICROS);
        }
    }

    /** Nova instanca (prazna memorija, kao posle hladnog starta) sa sopstvenim satom i uključenim zakazanim poslom. */
    NadoknadaZastoja instanca(Clock sat) {
        return new NadoknadaZastoja(namedJdbc, transakcije, sat, "*/15 * * * * *", true);
    }

    /** Pokrenut test: Ana i Ceca su ušle, Bora nije. */
    OnlineTest pokrenut() {
        OnlineTest t = napravi();
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        polaganje.ulaz(studenti.get(0), uA, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        polaganje.ulaz(studenti.get(2), uC, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(t.testId());
        return t;
    }

    void smena(long testId, LocalDateTime rok, LocalDateTime otkucaj) {
        jdbc.update("update test_smene set rok = ?, otkucaj = ? where test_id = ?", rok, otkucaj, testId);
    }

    LocalDateTime rokSmene(long testId) {
        return jdbc.queryForObject("select rok from test_smene where test_id = ?", LocalDateTime.class, testId);
    }

    LocalDateTime otkucaj(long testId) {
        return jdbc.queryForObject("select otkucaj from test_smene where test_id = ?", LocalDateTime.class, testId);
    }

    int zastoji(long testId) {
        return jdbc.queryForObject("select count(*) from test_dogadjaji d join test_primerci p on p.id = d.primerak_id "
                + "where p.test_id = ? and d.vrsta = 'ZASTOJ'", Integer.class, testId);
    }

    @Test
    void pokreniPostavljaOtkucaj() {
        OnlineTest t = pokrenut();
        assertNotNull(otkucaj(t.testId()));
        assertFalse(nadoknada.aktivna(), "testovi gase zakazani posao, pa i nadoknadu");
    }

    @Test
    void nadoknadaIspodPragaSamoOsvezavaOtkucaj() {
        OnlineTest t = pokrenut();
        PomerljivSat sat = new PomerljivSat(Instant.now());
        LocalDateTime rok = sat.lokalno().plusMinutes(20);
        smena(t.testId(), rok, sat.lokalno().minusSeconds(44));
        instanca(sat).proveri(t.testId());
        assertEquals(rok, rokSmene(t.testId()));
        assertEquals(sat.lokalno(), otkucaj(t.testId()), "otkucaj stariji od 10 s se osvežava");
        assertEquals(0, zastoji(t.testId()));
        // otkucaj mlađi od 10 s se ne piše
        smena(t.testId(), rok, sat.lokalno().minusSeconds(5));
        instanca(sat).proveri(t.testId());
        assertEquals(sat.lokalno().minusSeconds(5), otkucaj(t.testId()));
    }

    @Test
    void nadoknadaIznadPragaPomeraRokJednom() {
        OnlineTest t = pokrenut();
        PomerljivSat sat = new PomerljivSat(Instant.now());
        LocalDateTime rok = sat.lokalno().plusMinutes(20);
        NadoknadaZastoja n = instanca(sat);
        smena(t.testId(), rok, sat.lokalno());
        n.proveri(t.testId());
        // hibernacija 5 min: JVM i memorija preživljavaju, sat skoči
        sat.pomeri(300);
        n.proveri(t.testId());
        assertEquals(rok.plusSeconds(300), rokSmene(t.testId()));
        assertEquals(sat.lokalno(), otkucaj(t.testId()));
        assertEquals(2, zastoji(t.testId()), "događaj ZASTOJ primercima koji rade (Ana, Ceca), ne Bori");
        assertEquals("+5 min (server nije radio)", jdbc.queryForObject("select d.detalj from test_dogadjaji d join test_primerci p "
                + "on p.id = d.primerak_id where p.test_id = ? and d.vrsta = 'ZASTOJ' limit 1", String.class, t.testId()));
        // drugi put (ista instanca, nova instanca, zakazani posao) ništa
        n.proveri(t.testId());
        instanca(sat).proveri(t.testId());
        sat.pomeri(11);
        instanca(sat).proveriSve();
        assertEquals(rok.plusSeconds(300), rokSmene(t.testId()));
        assertEquals(2, zastoji(t.testId()));
        // konzola nastavnika prikazuje događaj
        KonzolaTesta k = online.konzola(t.testId());
        assertEquals(StanjeOnline.U_TOKU, k.stanje());
    }

    @Test
    void nadoknadaUTrciJednom() throws Exception {
        OnlineTest t = pokrenut();
        PomerljivSat sat = new PomerljivSat(Instant.now());
        LocalDateTime rok = sat.lokalno().plusMinutes(20);
        smena(t.testId(), rok, sat.lokalno().minusSeconds(120));
        ExecutorService ex = Executors.newFixedThreadPool(6);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> f = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                NadoknadaZastoja n = instanca(sat);
                boolean posao = i % 3 == 0;
                f.add(ex.submit(() -> {
                    start.await();
                    if (posao) n.proveriSve();
                    else n.proveri(t.testId());
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> x : f) x.get(30, TimeUnit.SECONDS);
        } finally {
            ex.shutdownNow();
        }
        assertEquals(rok.plusSeconds(120), rokSmene(t.testId()));
        assertEquals(2, zastoji(t.testId()));
    }

    @Test
    void hladanStartCitaOtkucajIzBaze() {
        OnlineTest t = pokrenut();
        PomerljivSat sat = new PomerljivSat(Instant.now());
        LocalDateTime rok = sat.lokalno().plusMinutes(20);
        smena(t.testId(), rok, null);
        NadoknadaZastoja pre = instanca(sat);
        pre.proveri(t.testId());
        assertEquals(sat.lokalno(), otkucaj(t.testId()), "smena bez otkucaja (pokrenuta pre V33) dobija ga bez nadoknade");
        assertEquals(rok, rokSmene(t.testId()));
        // mašina stala 20 min, novi JVM bez memorije
        sat.pomeri(1200);
        instanca(sat).proveri(t.testId());
        assertEquals(rok.plusSeconds(1200), rokSmene(t.testId()));
        // stara instanca (njena memorija je stara) vidi svež otkucaj u bazi i ništa ne radi
        pre.proveri(t.testId());
        assertEquals(rok.plusSeconds(1200), rokSmene(t.testId()));
    }

    @Test
    void bezZakazanogPoslaNemaNadoknade() {
        OnlineTest t = pokrenut();
        PomerljivSat sat = new PomerljivSat(Instant.now());
        LocalDateTime rok = sat.lokalno().plusMinutes(20);
        LocalDateTime staro = sat.lokalno().minusMinutes(10);
        smena(t.testId(), rok, staro);
        NadoknadaZastoja n = new NadoknadaZastoja(namedJdbc, transakcije, sat, "-", true);
        assertFalse(n.aktivna());
        n.proveri(t.testId());
        n.proveriSve();
        new NadoknadaZastoja(namedJdbc, transakcije, sat, "*/15 * * * * *", false).proveri(t.testId());
        assertEquals(rok, rokSmene(t.testId()));
        assertEquals(staro, otkucaj(t.testId()));
        assertFalse(n.zastoj(smenaRepository.findFirstByTestIdOrderByRb(t.testId()).orElseThrow(), sat.lokalno()));
    }

    @Test
    void nadoknadaSamoZaPokrenutuNezatvorenuSmenu() {
        OnlineTest t = napravi();
        PomerljivSat sat = new PomerljivSat(Instant.now());
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        smena(t.testId(), null, sat.lokalno().minusMinutes(10));
        instanca(sat).proveri(t.testId());
        assertNull(rokSmene(t.testId()), "nije pokrenuta");
        online.pokreni(t.testId());
        online.zavrsi(t.testId());
        LocalDateTime rok = rokSmene(t.testId());
        smena(t.testId(), rok, sat.lokalno().minusMinutes(10));
        instanca(sat).proveriSve();
        instanca(sat).proveri(t.testId());
        assertEquals(rok, rokSmene(t.testId()), "zatvorena smena se ne dira");
    }

    /**
     * Zastoj preko roka: rok je prošao dok server nije radio. Zahtev zamrznut usred transakcije (smena pročitana pre
     * zastoja) ne zaključava ništa; posle nadoknade se čuvanje prima, predati primerak se ne otvara, a student predaje sam.
     */
    @Test
    void zastojPrekoRokaNeZakljucavaIPrimaOdgovore() throws Exception {
        OnlineTest t = pokrenut();
        long ana = studenti.get(0);
        long ceca = studenti.get(2);
        Long z = polaganje.stanje(ana, uA, t.testId()).zadaci().get(0).zadatakId();
        Long zc = polaganje.stanje(ceca, uC, t.testId()).zadaci().get(0).zadatakId();
        polaganje.predaj(ceca, uC, t.testId());
        nadoknada.postaviAktivna(true);
        // poslednji znak života pre 10 min, rok prošao pre 2 min (server nije radio 10 min)
        LocalDateTime sada = LocalDateTime.now();
        smena(t.testId(), sada.minusMinutes(2), sada.minusMinutes(10));

        // pre nadoknade (zamrznut zahtev): istek se ne proglašava, ni studentu ni nastavniku ni zakazanom poslu
        polaganje.sacuvaj(ana, uA, t.testId(), z, new CuvanjeCmd(0, Map.of("a", "1")));
        assertEquals(FazaTesta.U_TOKU, polaganje.stanje(ana, uA, t.testId()).faza());
        online.obradiIstekTesta(t.testId());
        assertEquals(StanjeOnline.U_TOKU, online.konzola(t.testId()).stanje());
        assertEquals("U_TOKU", jdbc.queryForObject("select stanje from test_primerci where test_id = ? and student_id = ?",
                String.class, t.testId(), ana));

        // zakazani posao posle buđenja: prvo nadoknada, pa istek (ništa ne ističe)
        new IstekTestova(smenaRepository, online, nadoknada, Clock.systemDefaultZone()).obradi();
        LocalDateTime rok = rokSmene(t.testId());
        assertTrue(rok.isAfter(sada.plusMinutes(7)), "rok pomeren za ~10 min: " + rok);
        assertEquals(0, ChronoUnit.SECONDS.between(sada, otkucaj(t.testId())) / 5, "otkucaj svež");
        assertEquals(1, zastoji(t.testId()), "samo Ana radi; Cecin predati primerak se ne otvara");
        assertEquals("PREDAT", jdbc.queryForObject("select stanje from test_primerci where test_id = ? and student_id = ?",
                String.class, t.testId(), ceca));
        greska(409, PolaganjeOnlineTesta.PREDAT,
                () -> polaganje.sacuvaj(ceca, uC, t.testId(), zc, new CuvanjeCmd(0, Map.of("a", "2"))));

        // odgovor otkucan za vreme zastoja stiže posle buđenja i prima se; predaja je studentova
        polaganje.sacuvaj(ana, uA, t.testId(), z, new CuvanjeCmd(1, Map.of("a", broj(tacnoZa(t.testId(), ana)))));
        PolaganjeStudenta p = polaganje.predaj(ana, uA, t.testId());
        assertEquals(FazaTesta.PREDATO, p.faza());
        assertEquals("STUDENT", jdbc.queryForObject("select nacin_predaje from test_primerci where test_id = ? and student_id = ?",
                String.class, t.testId(), ana));
        assertEquals(10.0, poeni(t.testId(), ana));
    }

    @Test
    void presretacCitaIdTestaIzPutanje() {
        MockHttpServletRequest z = new MockHttpServletRequest();
        z.setAttribute(org.springframework.web.servlet.HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", "42"));
        assertEquals(42L, tri.novica.gfssystem.config.NadoknadaZastojaConfigTestPristup.testId(z));
        z.setAttribute(org.springframework.web.servlet.HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE,
                Map.of("testId", "7", "zadatakId", "9"));
        assertEquals(7L, tri.novica.gfssystem.config.NadoknadaZastojaConfigTestPristup.testId(z));
        z.setAttribute(org.springframework.web.servlet.HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", "online"));
        assertNull(tri.novica.gfssystem.config.NadoknadaZastojaConfigTestPristup.testId(z));
        z.removeAttribute(org.springframework.web.servlet.HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        assertNull(tri.novica.gfssystem.config.NadoknadaZastojaConfigTestPristup.testId(z));
    }

    // ---------------------------------------------------------------- individualno vreme (odluka 8.12.2026)

    /** Kao da je sve počelo {@code min} minuta ranije: „Pokreni“, osnovni rok, otkucaj i ulasci idu unazad. */
    void unazad(long testId, int min) {
        jdbc.update("update test_smene set pokrenuta = pokrenuta - interval ? minute, rok = rok - interval ? minute, "
                + "otkucaj = otkucaj - interval ? minute, ulaz_otvoren = ulaz_otvoren - interval ? minute where test_id = ?",
                min, min, min, min, testId);
        jdbc.update("update test_primerci set usao = usao - interval ? minute where test_id = ? and usao is not null", min, testId);
    }

    static long msZa(LocalDateTime t) {
        return t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    /** Rok u ms je u okviru 5 s od očekivanog (zahtevi u testu traju). */
    static void oko(LocalDateTime ocekivano, Long rokMs, String poruka) {
        assertNotNull(rokMs, poruka);
        assertTrue(Math.abs(rokMs - msZa(ocekivano)) < 5_000, poruka + ": razlika " + (rokMs - msZa(ocekivano)) + " ms");
    }

    String stanjePrimerka(long testId, long studentId) {
        return jdbc.queryForObject("select concat(stanje, ':', coalesce(nacin_predaje, '-')) from test_primerci "
                + "where test_id = ? and student_id = ?", String.class, testId, studentId);
    }

    @Test
    void kasniUlazDobijaPunoVremeOdUlaska() {
        OnlineTest t = napravi();   // 30 min
        long ana = studenti.get(0);
        long bora = studenti.get(1);
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        polaganje.ulaz(ana, uA, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(t.testId());
        unazad(t.testId(), 12);

        // Bora ulazi 12 min posle „Pokreni“ i dobija punih 30 min od ulaska
        LocalDateTime sada = LocalDateTime.now();
        PolaganjeStudenta b = polaganje.ulaz(bora, uB, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        assertEquals(FazaTesta.U_TOKU, b.faza());
        assertNotNull(b.zadaci(), "„Pokreni“ je prošao, zadaci se vide odmah");
        oko(sada.plusMinutes(30), b.rokMs(), "Borin rok");
        // Ana je ušla pre „Pokreni“: njen rok je osnovni (od „Pokreni“)
        oko(sada.plusMinutes(18), polaganje.stanje(ana, uA, t.testId()).rokMs(), "Anin rok");

        KonzolaTesta k = online.konzola(t.testId());
        oko(sada.plusMinutes(30), red(k, bora).rokMs(), "Borin rok u konzoli");
        oko(sada.plusMinutes(18), red(k, ana).rokMs(), "Anin rok u konzoli");
        assertEquals(red(k, ana).rokMs(), k.smena().rokMs(), "smena.rokMs = osnovni rok");
        assertEquals(red(k, bora).rokMs(), k.najkasnijiRokMs());
        assertEquals(30, k.trajanjeMin());
        assertNull(red(k, studenti.get(2)).rokMs(), "neušli nema rok");
    }

    @Test
    void istekPoPrimerkuIZatvaranjeKadSuSviGotovi() {
        OnlineTest t = napravi();   // 30 min
        long ana = studenti.get(0);
        long bora = studenti.get(1);
        long ceca = studenti.get(2);
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        polaganje.ulaz(ana, uA, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(t.testId());
        unazad(t.testId(), 20);
        polaganje.ulaz(bora, uB, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        // još 15 min: Anin rok (osnovni) prošao pre 5 min, Bori ostaje 15 min, Ceca nije ušla
        unazad(t.testId(), 15);
        new IstekTestova(smenaRepository, online, nadoknada, Clock.systemDefaultZone()).obradi();
        assertEquals("PREDAT:ISTEK", stanjePrimerka(t.testId(), ana));
        assertEquals("U_TOKU:-", stanjePrimerka(t.testId(), bora));
        assertEquals(StanjeOnline.U_TOKU, online.konzola(t.testId()).stanje());
        Long zb = polaganje.stanje(bora, uB, t.testId()).zadaci().get(0).zadatakId();
        polaganje.sacuvaj(bora, uB, t.testId(), zb, new CuvanjeCmd(0, Map.of("a", "1")));

        // Borin rok prošao: zaključan; smena čeka Cecu (nije ušla), ne zatvara se
        unazad(t.testId(), 16);
        new IstekTestova(smenaRepository, online, nadoknada, Clock.systemDefaultZone()).obradi();
        assertEquals("PREDAT:ISTEK", stanjePrimerka(t.testId(), bora));
        KonzolaTesta k = online.konzola(t.testId());
        assertEquals(StanjeOnline.U_TOKU, k.stanje());
        assertNull(k.najkasnijiRokMs(), "niko ne radi");

        // Ceca ulazi kasno i dobija punih 30 min; smena se zatvara tek kad i ona završi
        LocalDateTime sada = LocalDateTime.now();
        PolaganjeStudenta c = polaganje.ulaz(ceca, uC, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        assertEquals(FazaTesta.U_TOKU, c.faza());
        oko(sada.plusMinutes(30), c.rokMs(), "Cecin rok");
        polaganje.predaj(ceca, uC, t.testId());
        online.obradiIstekTesta(t.testId());
        assertEquals(StanjeOnline.ZAVRSEN, online.konzola(t.testId()).stanje());
        assertEquals("PREDAT:STUDENT", stanjePrimerka(t.testId(), ceca));
    }

    @Test
    void neusliCekaNajvisePropisanoAProduziSvimaProduzavaCekanje() {
        OnlineTest t = napravi();   // 30 min
        long ana = studenti.get(0);
        long bora = studenti.get(1);
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        polaganje.ulaz(ana, uA, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(t.testId());
        polaganje.predaj(ana, uA, t.testId());
        // osnovni rok prošao pre 60 min: Bora i Ceca (nisu ušli) još drže smenu
        unazad(t.testId(), 90);
        online.obradiIstekTesta(t.testId());
        assertEquals(StanjeOnline.U_TOKU, online.konzola(t.testId()).stanje());
        // dva minuta pre kraja čekanja „Produži svima“ +5 pomera i kraj čekanja neušlih
        unazad(t.testId(), 58);
        online.produzi(t.testId(), new ProduziCmd(5, null));
        unazad(t.testId(), 4);
        online.obradiIstekTesta(t.testId());
        assertEquals(StanjeOnline.U_TOKU, online.konzola(t.testId()).stanje(), "kraj čekanja pomeren za 5 min");
        unazad(t.testId(), 4);
        online.obradiIstekTesta(t.testId());
        assertEquals(StanjeOnline.ZAVRSEN, online.konzola(t.testId()).stanje(), "ne čeka zauvek");
        assertEquals("DODELJEN:-", stanjePrimerka(t.testId(), bora));
        assertEquals(FazaTesta.ZAVRSEN, polaganje.ulaz(bora, uB, t.testId(), new UlazCmd(null, false), "1.1.1.1").faza());
    }

    @Test
    void zavrsiJeKrajZaSveIIndividualniRok() {
        OnlineTest t = napravi();
        long ana = studenti.get(0);
        long bora = studenti.get(1);
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        polaganje.ulaz(ana, uA, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(t.testId());
        unazad(t.testId(), 35);
        polaganje.ulaz(bora, uB, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.zavrsi(t.testId());
        assertEquals("PREDAT:ISTEK", stanjePrimerka(t.testId(), ana), "Anin rok je prošao pre 5 min");
        assertEquals("PREDAT:NASTAVNIK", stanjePrimerka(t.testId(), bora), "Bora je još imao vremena");
        assertEquals(StanjeOnline.ZAVRSEN, online.konzola(t.testId()).stanje());
    }

    @Test
    void produziIVratiPoIndividualnomRoku() {
        OnlineTest t = napravi();   // 30 min
        long ana = studenti.get(0);
        long bora = studenti.get(1);
        online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        polaganje.ulaz(ana, uA, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(t.testId());
        unazad(t.testId(), 25);
        LocalDateTime sada = LocalDateTime.now();
        polaganje.ulaz(bora, uB, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        long pb = red(online.konzola(t.testId()), bora).primerakId();

        KonzolaTesta k = online.produzi(t.testId(), new ProduziCmd(10, pb));
        oko(sada.plusMinutes(40), red(k, bora).rokMs(), "Bora +10");
        oko(sada.plusMinutes(5), red(k, ana).rokMs(), "Ana bez produženja");
        k = online.produzi(t.testId(), new ProduziCmd(2, null));
        oko(sada.plusMinutes(42), red(k, bora).rokMs(), "Bora +10 +2");
        oko(sada.plusMinutes(7), red(k, ana).rokMs(), "Ana +2");
        oko(sada.plusMinutes(42), k.najkasnijiRokMs(), "najkasniji");

        // „Vrati“: vraćeni primerak radi do svog (individualnog) roka
        polaganje.predaj(bora, uB, t.testId());
        k = online.vrati(t.testId(), pb);
        assertEquals(StanjePrimerkaKonzole.RADI, red(k, bora).stanje());
        oko(sada.plusMinutes(42), red(k, bora).rokMs(), "vraćen do svog roka");
        Long zb = polaganje.stanje(bora, uB, t.testId()).zadaci().get(0).zadatakId();
        polaganje.sacuvaj(bora, uB, t.testId(), zb, new CuvanjeCmd(0, Map.of("a", "3")));
    }

    @Test
    void nadoknadaZastojaDajeVremeSvimaKojiRade() {
        OnlineTest t = pokrenut();   // Ana i Ceca ušle pre „Pokreni“, Bora nije
        long ana = studenti.get(0);
        long bora = studenti.get(1);
        unazad(t.testId(), 10);
        polaganje.ulaz(bora, uB, t.testId(), new UlazCmd(null, false), "1.1.1.1");
        KonzolaTesta pre = online.konzola(t.testId());

        PomerljivSat sat = new PomerljivSat(Instant.now());
        NadoknadaZastoja n = instanca(sat);
        jdbc.update("update test_smene set otkucaj = ? where test_id = ?", sat.lokalno(), t.testId());
        n.proveri(t.testId());
        sat.pomeri(300);
        n.proveri(t.testId());

        KonzolaTesta posle = online.konzola(t.testId());
        assertEquals(300_000L, red(posle, ana).rokMs() - red(pre, ana).rokMs(), "Ana +5 min");
        assertEquals(300_000L, red(posle, bora).rokMs() - red(pre, bora).rokMs(), "Bora (kasni ulaz) +5 min");
        assertEquals(300_000L, posle.smena().rokMs() - pre.smena().rokMs(), "osnovni rok +5 min");
        assertEquals(3, zastoji(t.testId()), "ZASTOJ svima koji rade (Ana, Bora, Ceca)");
        oko(LocalDateTime.now().plusMinutes(30 + 5), red(posle, bora).rokMs(), "Bora: 30 min od ulaska + 5 min zastoja");
    }

    /** Teorija (10 min) i zadaci (30 min) pokrenuti zajedno: ko prvo radi zadatke ne gubi vreme na teoriji. */
    @Test
    void dvaTestaIstovremeno() {
        LocalDate danas = LocalDate.now();
        OnlineTest teorija = online.kreiraj(new NoviOnlineTestCmd(sablon, grupa, tip, danas, 10, null, null, studenti.subList(0, 3),
                false, false, PrikazPoena.NA_OBJAVI, true));
        testovi.add(teorija.testId());
        OnlineTest zadaci = napravi();
        long ana = studenti.get(0);
        long bora = studenti.get(1);
        long ceca = studenti.get(2);
        for (OnlineTest t : List.of(teorija, zadaci)) {
            online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
            online.pokreni(t.testId());
        }
        polaganje.ulaz(ana, uA, teorija.testId(), new UlazCmd(null, false), "1.1.1.1");
        polaganje.ulaz(bora, uB, teorija.testId(), new UlazCmd(null, false), "1.1.1.1");
        polaganje.ulaz(ceca, uC, zadaci.testId(), new UlazCmd(null, false), "1.1.1.1");
        // 25 min kasnije: teorija je istekla Ani i Bori, ali čeka Cecu, koja je radila zadatke
        unazad(teorija.testId(), 25);
        unazad(zadaci.testId(), 25);
        new IstekTestova(smenaRepository, online, nadoknada, Clock.systemDefaultZone()).obradi();
        assertEquals("PREDAT:ISTEK", stanjePrimerka(teorija.testId(), ana));
        assertEquals("PREDAT:ISTEK", stanjePrimerka(teorija.testId(), bora));
        assertEquals(StanjeOnline.U_TOKU, online.konzola(teorija.testId()).stanje());
        PolaganjeStudenta posleZadataka = polaganje.predaj(ceca, uC, zadaci.testId());
        assertEquals(teorija.testId(), posleZadataka.sledeci().testId(), "„Sledi: teorija“");

        LocalDateTime sada = LocalDateTime.now();
        PolaganjeStudenta c = polaganje.ulaz(ceca, uC, teorija.testId(), new UlazCmd(null, false), "1.1.1.1");
        assertEquals(FazaTesta.U_TOKU, c.faza());
        oko(sada.plusMinutes(10), c.rokMs(), "Ceca ima punih 10 min teorije");
    }

    // ---------------------------------------------------------------- više otvorenih testova: student bira (22.12.2026)

    /** Dva testa sa otvorenim ulazom; {@code pokrenut}: koji od njih je nastavnik pokrenuo. */
    record Dva(long cekaonica, long pokrenut) {}

    /** Stari test čeka početak, nov je pokrenut (redosled id-jeva po izboru: ulaz ne sme da zavisi od njega). */
    Dva cekaIPokrenut(boolean pokrenutPrvi) {
        OnlineTest a = napraviPodrazumevano(LocalDate.now());
        OnlineTest b = napraviPodrazumevano(LocalDate.now(), tipTeorija);
        for (OnlineTest t : List.of(a, b)) online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        Dva d = pokrenutPrvi ? new Dva(b.testId(), a.testId()) : new Dva(a.testId(), b.testId());
        online.pokreni(d.pokrenut());
        return d;
    }

    PolaganjeStudenta udji(long student, long uredjaj, long test) {
        return polaganje.ulaz(student, uredjaj, test, new UlazCmd(null, false), "1.1.1.1");
    }

    TestNaNalogu naSpisku(long student, long test) {
        return polaganje.spisak(student).stream().filter(x -> x.testId() == test).findFirst().orElseThrow();
    }

    String dogadjaji(long test, long student) {
        return String.join(",", jdbc.queryForList("select d.vrsta from test_dogadjaji d join test_primerci p on p.id = d.primerak_id "
                + "where p.test_id = ? and p.student_id = ? order by d.id", String.class, test, student));
    }

    @Test
    void spisakRazlikujeOtvorenUlazIPokrenutTest() {
        Dva d = cekaIPokrenut(false);
        long ana = studenti.get(0);
        assertEquals(FazaTesta.ULAZ, naSpisku(ana, d.cekaonica()).faza());
        assertFalse(naSpisku(ana, d.cekaonica()).pokrenut());
        assertEquals(FazaTesta.ULAZ, naSpisku(ana, d.pokrenut()).faza());
        assertTrue(naSpisku(ana, d.pokrenut()).pokrenut());
        online.pokreni(d.cekaonica());
        assertTrue(naSpisku(ana, d.cekaonica()).pokrenut());
    }

    @Test
    void prelazakIzCekaoniceOslobadjaPrviTest() {
        for (boolean pokrenutPrvi : new boolean[]{false, true}) {
            Dva d = cekaIPokrenut(pokrenutPrvi);
            long ana = studenti.get(0);
            assertEquals(FazaTesta.CEKANJE, udji(ana, rA, d.cekaonica()).faza());
            assertEquals(FazaTesta.U_TOKU, udji(ana, rA, d.pokrenut()).faza());
            assertEquals("DODELJEN:-", stanjePrimerka(d.cekaonica(), ana));
            assertEquals(FazaTesta.ULAZ, polaganje.stanje(ana, rA, d.cekaonica()).faza());
            assertEquals("USAO,PRESAO", dogadjaji(d.cekaonica(), ana));
            StudentKonzole red = red(online.konzola(d.cekaonica()), ana);
            assertEquals(StanjePrimerkaKonzole.NIJE_USAO, red.stanje());
            assertFalse(red.racunar());

            // „Pokreni“ prvog: sat Ani ne kreće, a dok radi drugi u prvi ne može
            online.pokreni(d.cekaonica());
            assertNull(red(online.konzola(d.cekaonica()), ana).rokMs());
            greska(409, PolaganjeOnlineTesta.radiDrugiTest(naSpisku(ana, d.pokrenut()).naziv()), () -> udji(ana, rA, d.cekaonica()));
            assertEquals("DODELJEN:-", stanjePrimerka(d.cekaonica(), ana));

            // posle predaje drugog, 20 min posle „Pokreni“: punih 30 min od ulaska
            unazad(d.cekaonica(), 20);
            polaganje.predaj(ana, rA, d.pokrenut());
            LocalDateTime sada = LocalDateTime.now();
            PolaganjeStudenta prvi = udji(ana, rA, d.cekaonica());
            assertEquals(FazaTesta.U_TOKU, prvi.faza());
            oko(sada.plusMinutes(30), prvi.rokMs(), "puno vreme od ulaska");
            polaganje.predaj(ana, rA, d.cekaonica());
        }
    }

    @Test
    void drugaCekaonicaOslobadjaPrvu() {
        OnlineTest a = napraviPodrazumevano(LocalDate.now());
        OnlineTest b = napraviPodrazumevano(LocalDate.now(), tipTeorija);
        for (OnlineTest t : List.of(a, b)) online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        long ana = studenti.get(0);
        long bora = studenti.get(1);
        udji(ana, rA, a.testId());
        udji(bora, rB, a.testId());
        udji(ana, rA, b.testId());
        assertEquals("DODELJEN:-", stanjePrimerka(a.testId(), ana));
        assertEquals("U_TOKU:-", stanjePrimerka(b.testId(), ana));
        assertEquals("U_TOKU:-", stanjePrimerka(a.testId(), bora), "tuđa čekaonica se ne dira");
        // ponovljen ulaz u isti test ne menja ništa
        udji(ana, rA, b.testId());
        assertEquals("USAO", dogadjaji(b.testId(), ana));
    }

    @Test
    void odbijenUlazNeOslobadjaCekaonicu() {
        OnlineTest a = napraviPodrazumevano(LocalDate.now());
        OnlineTest b = napraviPodrazumevano(LocalDate.now(), tipTeorija);
        online.otvoriUlaz(a.testId(), new OtvoriUlazCmd(false));
        online.otvoriUlaz(b.testId(), new OtvoriUlazCmd(true));
        long ana = studenti.get(0);
        udji(ana, rA, a.testId());
        greska(403, PolaganjeOnlineTesta.POGRESAN_KOD, () -> udji(ana, rA, b.testId()));
        assertEquals("U_TOKU:-", stanjePrimerka(a.testId(), ana));
    }

    /** Potvrđen indeks u čekaonici važi i na testu na koji je prešao, i posle povratka; povlačenje važi za oba. */
    @Test
    void potvrdaIndeksaPrezivljavaPrelazak() {
        Dva d = cekaIPokrenut(false);
        long ana = studenti.get(0);
        udji(ana, rA, d.cekaonica());
        online.identitet(d.cekaonica(), red(online.konzola(d.cekaonica()), ana).primerakId(), new IdentitetCmd(true, null));
        assertTrue(udji(ana, rA, d.pokrenut()).identitetPotvrdjen());
        polaganje.predaj(ana, rA, d.pokrenut());
        assertTrue(udji(ana, rA, d.cekaonica()).identitetPotvrdjen());
        assertEquals("USAO,IDENTITET_POTVRDJEN,PRESAO,USAO", dogadjaji(d.cekaonica(), ana));
        online.identitet(d.pokrenut(), red(online.konzola(d.pokrenut()), ana).primerakId(), new IdentitetCmd(false, null));
        assertNull(red(online.konzola(d.cekaonica()), ana).identitetPotvrdjen());
    }

    @Test
    void povratakSaDrugogRacunaraJePromenaUredjaja() {
        Dva d = cekaIPokrenut(false);
        long ana = studenti.get(0);
        udji(ana, rA, d.cekaonica());
        udji(ana, rA, d.pokrenut());
        polaganje.predaj(ana, rA, d.pokrenut());
        udji(ana, rA2, d.cekaonica());
        assertEquals(1, red(online.konzola(d.cekaonica()), ana).promenaUredjaja());
    }

    @Test
    void istekaoTestNeBraniDrugi() {
        Dva d = cekaIPokrenut(false);
        online.pokreni(d.cekaonica());
        long ana = studenti.get(0);
        udji(ana, rA, d.pokrenut());
        unazad(d.pokrenut(), 31);
        assertEquals(FazaTesta.U_TOKU, udji(ana, rA, d.cekaonica()).faza());
        assertEquals("PREDAT:ISTEK", stanjePrimerka(d.pokrenut(), ana));
    }

    /** Test je predat greškom i računar je već u čekaonici sledećeg: „Vrati“ prvog oslobađa čekaonicu, da ne teku dva sata. */
    @Test
    void vracenTestOslobadjaCekaonicu() {
        Dva d = cekaIPokrenut(true);
        long ana = studenti.get(0);
        udji(ana, rA, d.pokrenut());
        polaganje.predaj(ana, rA, d.pokrenut());
        udji(ana, rA, d.cekaonica());
        online.vrati(d.pokrenut(), red(online.konzola(d.pokrenut()), ana).primerakId());
        assertEquals("U_TOKU:-", stanjePrimerka(d.pokrenut(), ana));
        assertEquals("DODELJEN:-", stanjePrimerka(d.cekaonica(), ana));
        assertEquals(FazaTesta.U_TOKU, polaganje.stanje(ana, rA, d.pokrenut()).faza());
    }

    /** Dva računara istog studenta u isto vreme u dva testa, dok nastavnik potvrđuje indeks: bez deadlock-a, uvek u jednom testu. */
    @Test
    void istovremeniUlaziUDvaTesta() throws Exception {
        OnlineTest a = napraviPodrazumevano(LocalDate.now());
        OnlineTest b = napraviPodrazumevano(LocalDate.now(), tipTeorija);
        for (OnlineTest t : List.of(a, b)) {
            online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
            online.pokreni(t.testId());
        }
        long ana = studenti.get(0);
        long pb = red(online.konzola(b.testId()), ana).primerakId();
        ExecutorService ex = Executors.newFixedThreadPool(3);
        try {
            for (int krug = 0; krug < 25; krug++) {
                jdbc.update("update test_primerci set stanje = 'DODELJEN', usao = null, aktivni_uredjaj_id = ? where student_id = ?", rA, ana);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<String>> f = new ArrayList<>();
                for (long test : List.of(a.testId(), b.testId())) f.add(ex.submit(() -> {
                    start.await();
                    try {
                        return udji(ana, rA, test).faza().name();
                    } catch (SystemException e) {
                        return String.valueOf(e.getCode());
                    }
                }));
                f.add(ex.submit(() -> {
                    start.await();
                    online.identitet(b.testId(), pb, new IdentitetCmd(false, null));
                    return "potvrda";
                }));
                start.countDown();
                List<String> ishodi = new ArrayList<>();
                for (Future<String> x : f) ishodi.add(x.get(30, TimeUnit.SECONDS));
                Collections.sort(ishodi);
                assertEquals(List.of("409", "U_TOKU", "potvrda"), ishodi, "krug " + krug);
                assertEquals(1, jdbc.queryForObject("select count(*) from test_primerci where student_id = ? and stanje = 'U_TOKU'",
                        Integer.class, ana));
            }
        } finally {
            ex.shutdownNow();
        }
    }

    LocalDateTime istice(long uredjaj) {
        return jdbc.queryForObject("select istice from studentski_uredjaji where id = ?", LocalDateTime.class, uredjaj);
    }

    /**
     * Stejdžing 22.12.2026: nastavnik je završio stari test (drugi datum), a studentu se usred novog testa ugasila sesija računara.
     * Sesija se ne skraćuje dok student ima bilo koji nepredat test sa otvorenim ulazom; test drugog dana u pripremi je ne drži.
     */
    @Test
    void zavrsetakStarogTestaNeGasiRacunarUsredDrugog() {
        LocalDate danas = LocalDate.now();
        OnlineTest stari = napraviPodrazumevano(danas.minusDays(13));
        OnlineTest nov = napraviPodrazumevano(danas, tipTeorija);
        napraviPodrazumevano(danas.plusDays(7));   // u pripremi, drugi datum
        for (OnlineTest t : List.of(stari, nov)) online.otvoriUlaz(t.testId(), new OtvoriUlazCmd(false));
        long ana = studenti.get(0);
        long bora = studenti.get(1);
        online.pokreni(nov.testId());
        udji(ana, rA, nov.testId());
        udji(bora, rB, nov.testId());
        polaganje.predaj(bora, rB, nov.testId());
        LocalDateTime uskoro = LocalDateTime.now().plusHours(1);

        online.zavrsi(stari.testId());
        assertTrue(istice(rA).isAfter(uskoro), "Ana radi nov test");
        assertTrue(istice(rB).isBefore(uskoro), "Bora je sve predao: računar se gasi");
        online.zavrsi(nov.testId());
        assertTrue(istice(rA).isBefore(uskoro), "posle poslednjeg testa računar se gasi");
    }

    @Test
    void konzolaVidiKoJeNaRacunaruIBiraTest() {
        Dva d = cekaIPokrenut(false);
        long ana = studenti.get(0);
        long bora = studenti.get(1);
        long ceca = studenti.get(2);
        KonzolaTesta k = online.konzola(d.pokrenut());
        assertTrue(red(k, ana).biraTest());
        assertEquals(StanjePrimerkaKonzole.NIJE_USAO, red(k, ana).stanje());
        assertTrue(red(k, bora).biraTest());
        assertFalse(red(k, ceca).biraTest(), "Ceca ima samo telefon");
        udji(ana, rA, d.pokrenut());
        assertFalse(red(online.konzola(d.pokrenut()), ana).biraTest());
        assertFalse(red(online.konzola(d.cekaonica()), ana).biraTest(), "radi drugi test, ne bira");
        // predao prvi, na računaru bira sledeći
        polaganje.predaj(ana, rA, d.pokrenut());
        assertFalse(red(online.konzola(d.pokrenut()), ana).biraTest(), "ovaj test je predao");
        assertTrue(red(online.konzola(d.cekaonica()), ana).biraTest());
        // odjava i napušten računar
        jdbc.update("update studentski_uredjaji set opozvan = now(6) where student_id = ?", ana);
        jdbc.update("update studentski_uredjaji set poslednji_ulaz = now(6) - interval 20 minute where student_id = ?", bora);
        k = online.konzola(d.cekaonica());
        assertFalse(red(k, ana).biraTest());
        assertFalse(red(k, bora).biraTest());
    }

    // ---------------------------------------------------------------- pomoćno

    /**
     * Test kao u planu faza 1 i 2 (pre dorade 4.12.): i telefon, bez potvrde identiteta, poeni tek uz objavu. Testovi toka
     * koji su postojali pre dorade rade nad njim; dorada ima svoje testove nad podrazumevanim podešavanjima.
     */
    OnlineTest napravi() {
        OnlineTest t = online.kreiraj(new NoviOnlineTestCmd(sablon, grupa, tip, LocalDate.now(), 30, null, null, studenti.subList(0, 3),
                false, false, PrikazPoena.NA_OBJAVI, true));
        testovi.add(t.testId());
        return t;
    }

    /** Test sa podrazumevanim podešavanjima (samo računar, potvrda identiteta, poeni odmah, vidi netačno). */
    OnlineTest napraviPodrazumevano(LocalDate datum) {
        return napraviPodrazumevano(datum, tip);
    }

    OnlineTest napraviPodrazumevano(LocalDate datum, long tipTesta) {
        OnlineTest t = online.kreiraj(new NoviOnlineTestCmd(sablon, grupa, tipTesta, datum, 30, null, null, studenti.subList(0, 3),
                null, null, null, null));
        testovi.add(t.testId());
        return t;
    }

    double tacnoZa(long testId, long studentId) {
        Long v = jdbc.queryForObject("select z.varijanta_id from test_primerak_zadaci z join test_primerci p on p.id = z.primerak_id "
                + "where p.test_id = ? and p.student_id = ?", Long.class, testId, studentId);
        return tacno.get(v);
    }

    Double poeni(long testId, long studentId) {
        return polaganjeRepository.findByTestIdAndStudentId(testId, studentId).orElseThrow().getOstvareniPoeni();
    }

    static String broj(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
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
        red.put("rb", varijanteIds.size() + 1);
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
        long id = insert("varijante", red);
        varijanteIds.add(id);
        tacno.put(id, odgovor);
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
