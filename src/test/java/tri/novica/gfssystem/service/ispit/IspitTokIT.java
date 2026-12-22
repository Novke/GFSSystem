package tri.novica.gfssystem.service.ispit;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tri.novica.gfssystem.dto.fajlovi.FajloviPrezentacije;
import tri.novica.gfssystem.dto.ispit.*;
import tri.novica.gfssystem.dto.ispit.SacuvajIspitCmd.SmenaIspitaCmd;
import tri.novica.gfssystem.dto.ispit.SacuvajIspitCmd.TestIspitaCmd;
import tri.novica.gfssystem.dto.portal.PrezentacijaStudenta;
import tri.novica.gfssystem.dto.test.online.NoviOnlineTestCmd;
import tri.novica.gfssystem.dto.test.online.SablonCmd;
import tri.novica.gfssystem.dto.test.online.StanjeOnline;
import tri.novica.gfssystem.dto.test.online.StavkaSablonaCmd;
import tri.novica.gfssystem.dto.test.online.StudentIdCmd;
import tri.novica.gfssystem.dto.test.online.UlazCmd;
import tri.novica.gfssystem.dto.uzivo.PrezentacijaInfo;
import tri.novica.gfssystem.entity.ispit.IzvorNaIspitu;
import tri.novica.gfssystem.entity.ispit.StanjeZahteva;
import tri.novica.gfssystem.entity.test.RezimTesta;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.ispit.IspitRepository;
import tri.novica.gfssystem.repository.uzivo.PrezentacijaRepository;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.service.PregledService;
import tri.novica.gfssystem.service.fajlovi.NalogFajlovi;
import tri.novica.gfssystem.service.fajlovi.PristupFajlovima.IspitPripreme;
import tri.novica.gfssystem.service.fajlovi.PristupFajlovima;
import tri.novica.gfssystem.service.mejl.LazniMejlServis;
import tri.novica.gfssystem.service.mejl.MejlPoruka;
import tri.novica.gfssystem.service.portal.IstorijaStudenta;
import tri.novica.gfssystem.service.prijava.CiscenjePrijave;
import tri.novica.gfssystem.service.prijava.ObavestenjeServis;
import tri.novica.gfssystem.service.push.LazniPushTransport;
import tri.novica.gfssystem.service.push.PodsetnikPosao;
import tri.novica.gfssystem.service.raspored.RasporedSatConfig;
import tri.novica.gfssystem.service.test.OnlineTestService;
import tri.novica.gfssystem.service.test.PolaganjeOnlineTesta;
import tri.novica.gfssystem.service.test.SablonTestaService;
import tri.novica.gfssystem.service.uzivo.PrezentacijaService;
import tri.novica.gfssystem.service.uzivo.TokenHash;
import tri.novica.gfssystem.utility.Promena;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Zakazivanje ispita nad pravom bazom: najava → raspored → objava → priprema → otvaranje ulaza → zahtev → „Pusti” / „Odbij”,
 * prijava sa rokom, spisak i ulaz kroz pravi lanac (telefon i računar u učionici), čišćenje, podsetnik, vidljivost pripreme za
 * ispit i sadržaj obaveštenja. Bez {@code @Transactional}; datumi u 2032. da poslovi ne vide tuđe podatke.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({RasporedSatConfig.class, LazniMejlServis.class, LazniPushTransport.class})
class IspitTokIT {

    static final LocalDate DAN = LocalDate.of(2032, 5, 12);
    static final LocalDateTime RANIJE = LocalDateTime.of(2032, 5, 3, 9, 0);
    static final Duration ROK = Duration.ofSeconds(10);

    @Autowired IspitService ispiti;
    @Autowired IspitZahteviService zahtevi;
    @Autowired IspitStudentService nalog;
    @Autowired IspitRepository ispitRepository;
    @Autowired OnlineTestService online;
    @Autowired PolaganjeOnlineTesta polaganje;
    @Autowired SablonTestaService sabloni;
    @Autowired PodsetnikPosao podsetnik;
    @Autowired CiscenjePrijave ciscenje;
    @Autowired PristupFajlovima pristup;
    @Autowired NalogFajlovi nalogFajlovi;
    @Autowired IstorijaStudenta istorija;
    @Autowired ObavestenjeServis obavestenja;
    @Autowired PrezentacijaRepository prezentacije;
    @Autowired PrezentacijaService prezentacijaServis;
    @Autowired PregledService pregled;
    @Autowired LazniMejlServis mejl;
    @Autowired RasporedSatConfig.Sat sat;
    @Autowired PlatformTransactionManager transakcije;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    final String oznaka = UUID.randomUUID().toString().substring(0, 8);
    final List<Long> studenti = new ArrayList<>();
    final List<String> mediji = new ArrayList<>();
    Long drugiPredmet;
    long predmet, grupa, starijaGrupa, drugaGrupa, tipZadaci, tipTeorija, sablonZadaci, sablonTeorija;
    long ana, bora, ceca, dana, stariji, stranac;

    @BeforeEach
    void setUp() {
        sat.postavi(RANIJE);
        mejl.ocisti();
        predmet = insert("predmeti", Map.of("naziv", "Ispiti " + oznaka));
        grupa = insert("grupe", Map.of("naziv", "I " + oznaka, "godina_upisa", 2031));
        starijaGrupa = insert("grupe", Map.of("naziv", "IS " + oznaka, "godina_upisa", 2030));
        drugaGrupa = insert("grupe", Map.of("naziv", "ID " + oznaka, "godina_upisa", 2031));
        tipZadaci = insert("tipovi_testa", Map.of("naziv", "Zadaci", "predmet_id", predmet, "aktivan", true));
        tipTeorija = insert("tipovi_testa", Map.of("naziv", "Teorija", "predmet_id", predmet, "aktivan", true));
        ana = student("Ana", grupa, false);
        bora = student("Bora", grupa, false);
        ceca = student("Ceca", grupa, false);
        dana = student("Dana", grupa, false);
        stariji = student("Stojan", starijaGrupa, true);
        stranac = student("Strahinja", drugaGrupa, false);
        long koren = grupaZadataka(null, "Koren");
        long list = grupaZadataka(koren, "Sabiranje");
        for (int n = 1; n <= 12; n++) varijanta(list, n);
        sablonZadaci = sablon(tipZadaci, list);
        sablonTeorija = sablon(tipTeorija, list);
    }

    @AfterEach
    void tearDown() {
        jdbc.update("delete from obavestenja where student_id in (" + ids() + ")");
        for (Long t : jdbc.queryForList("select id from testovi where predmet_id = ?", Long.class, predmet)) {
            jdbc.update("delete from polaganja where test_id = ?", t);
            jdbc.update("delete from testovi where id = ?", t);
        }
        jdbc.update("delete from ispiti where predmet_id = ?", predmet);
        jdbc.update("delete from fajlovi_prezentacije where prezentacija_id in (select id from prezentacije where predmet_id = ?)",
                predmet);
        jdbc.update("delete from prezentacije where predmet_id = ?", predmet);
        jdbc.update("delete from aktivnosti where student_id in (" + ids() + ")");
        jdbc.update("delete from predavanja where predmet_id = ?", predmet);
        jdbc.update("delete from sabloni_testa where predmet_id = ?", predmet);
        jdbc.update("delete from varijante where grupa_id in (select id from grupe_zadataka where predmet_id = ?)", predmet);
        jdbc.update("update grupe_zadataka set roditelj_id = null where predmet_id = ?", predmet);
        jdbc.update("delete from grupe_zadataka where predmet_id = ?", predmet);
        for (String m : mediji) jdbc.update("delete from mediji where id = ?", m);
        jdbc.update("delete from studenti where id in (" + ids() + ")");
        jdbc.update("delete from tipovi_testa where predmet_id = ?", predmet);
        jdbc.update("delete from grupe where id in (?, ?, ?)", grupa, starijaGrupa, drugaGrupa);
        jdbc.update("delete from predmeti where id = ?", predmet);
        if (drugiPredmet != null) {
            jdbc.update("delete from tipovi_testa where predmet_id = ?", drugiPredmet);
            jdbc.update("delete from predmeti where id = ?", drugiPredmet);
        }
        mejl.ocisti();
    }

    // ================================================================ ceo tok

    @Test
    void odNajaveDoOtvaranjaUlaza() {
        IspitDetails i = ispiti.kreiraj(cmd(false, null, "10:10", "11:40"));
        assertEquals(StanjeIspita.NACRT, i.stanje());
        assertTrue(nalog.lista(ana).isEmpty(), "nacrt student ne vidi");
        greska(409, IspitPravila.NIJE_NAJAVLJEN, () -> ispiti.objaviRaspored(i.id(), false));

        IspitDetails najavljen = ispiti.najavi(i.id(), true);
        assertEquals(4, najavljen.obavesteno());
        assertEquals(0, najavljen.neposlato());
        assertEquals(4, najavljen.brojStudenata(), "cela grupa, bez starijeg i bez druge grupe");
        assertEquals(4, mejl.cekaj(4, ROK).size());
        greska(409, IspitPravila.VEC_NAJAVLJEN, () -> ispiti.najavi(i.id(), true));
        greska(409, IspitPravila.NAJAVLJEN_SE_NE_BRISE, () -> ispiti.obrisi(i.id()));
        greska(409, "4 studenata nema smenu.", () -> ispiti.objaviRaspored(i.id(), true));
        greska(409, "4 studenata nema smenu.", () -> ispiti.pripremiTestove(i.id()));

        SpisakIspita s = ispiti.rasporedi(i.id());
        assertEquals(List.of(2L, 2L), s.smene().stream().map(IspitSmenaInfo::brojStudenata).toList());
        assertNull(nalog.lista(ana).getFirst().smena(), "smena se ne vidi pre objave");
        SpisakIspita objavljen = ispiti.objaviRaspored(i.id(), false);
        assertNull(objavljen.obavesteno(), "bez mejla");
        assertNotNull(nalog.lista(ana).getFirst().smena());
        greska(409, IspitPravila.RASPORED_OBJAVLJEN, () -> ispiti.rasporedi(i.id()));

        PripremaTestova p = ispiti.pripremiTestove(i.id());
        assertEquals(4, p.napravljeno(), "2 smene × 2 testa");
        assertEquals(StanjeIspita.TESTOVI_PRIPREMLJENI, p.ispit().stanje());
        assertEquals(0, ispiti.pripremiTestove(i.id()).napravljeno(), "ponovljena priprema ne pravi ništa");
        assertEquals("Zadaci · smena 1 (10:10)", p.ispit().napravljeniTestovi().getFirst().opis());
        for (IspitStudentInfo r : ispiti.spisak(i.id()).studenti()) assertEquals(2, r.primerci().size());

        sat.postavi(DAN.atTime(10, 0));
        DanIspita dan = ispiti.otvoriUlaz(i.id(), smena(i.id(), 0), new OtvoriUlazSmeneCmd(false));
        assertTrue(dan.smene().get(0).trenutna());
        assertTrue(dan.smene().get(0).testovi().stream().allMatch(t -> t.stanje() == StanjeOnline.ULAZ));
        greska(409, IspitPravila.NEMA_TESTOVA_SMENE, () -> ispiti.otvoriUlaz(i.id(), smena(i.id(), 0), null));
        greska(409, IspitPravila.POCELI_NE_OTKAZUJE, () -> ispiti.otkazi(i.id(), false));
        assertEquals(List.of(i.id()), pregled.kontrolnaTabla().raspored().ispiti().stream()
                .map(tri.novica.gfssystem.dto.pregled.IspitTablaInfo::id).filter(x -> x.equals(i.id())).toList());
    }

    // ================================================================ ulaz van smene

    @Test
    void zahtevPaPustiPremestaPrimerke() {
        long id = pripremljen();
        long prva = smena(id, 0), druga = smena(id, 1);
        assertTrue(zahtevi.ulaz(bora).isEmpty(), "nijedna smena ne prima");
        otvori(id, prva, 10, 0);
        assertTrue(zahtevi.ulaz(ana).isEmpty(), "njegova smena");
        assertTrue(zahtevi.ulaz(stranac).isEmpty(), "ne sme na ispit");
        assertEquals(new UlazIspita(id, "Kolokvijum", "Sala 2", "11:40", "10:10", StanjeUlaza.DRUGA_SMENA),
                zahtevi.ulaz(bora).orElseThrow());
        zahtevi.ulaz(bora);
        assertEquals(StanjeUlaza.NIJE_NA_SPISKU, zahtevi.ulaz(stariji).orElseThrow().stanje());
        List<ZahtevUlaza> z = moji(id);
        assertEquals(List.of(bora, stariji), z.stream().map(ZahtevUlaza::studentId).toList(), "jedan po studentu");
        assertEquals("11:40", z.getFirst().smenaStudenta());
        assertEquals(1, otvorenaObavestenja(z.getFirst().id()));

        ZahtevUlaza pusten = zahtevi.pusti(z.getFirst().id(), null);
        assertEquals(StanjeZahteva.PUSTEN, pusten.stanje());
        assertEquals(0, otvorenaObavestenja(pusten.id()));
        assertEquals(prva, red(id, bora).smenaId());
        assertEquals(testoviSmene(id, prva), primerci(id, bora), "primerci druge smene su uklonjeni");
        assertTrue(zahtevi.ulaz(bora).isEmpty());
        greska(409, IspitPravila.ZAHTEV_RESEN, () -> zahtevi.pusti(pusten.id(), null));

        // van spiska: ulazi na spisak sa izabranim testom
        long teorija = ispiti.detalji(id).testovi().get(1).id();
        zahtevi.pusti(z.get(1).id(), new PustiCmd(List.of(teorija)));
        IspitStudentInfo novi = red(id, stariji);
        assertEquals(IzvorNaIspitu.NASTAVNIK, novi.izvor());
        assertEquals(List.of(teorija), novi.testIds());
        assertEquals(1, novi.primerci().size());
    }

    @Test
    void odbijenCekaDvaMinutaDoNovogZahteva() {
        long id = pripremljen();
        otvori(id, smena(id, 0), 10, 0);
        zahtevi.ulaz(bora);
        Long prvi = moji(id).getFirst().id();
        assertEquals(StanjeZahteva.ODBIJEN, zahtevi.odbij(prvi).stanje());
        assertEquals(0, otvorenaObavestenja(prvi));
        assertEquals(StanjeUlaza.ODBIJEN, zahtevi.ulaz(bora).orElseThrow().stanje());
        assertTrue(moji(id).isEmpty());
        sat.postavi(DAN.atTime(10, 2, 1));
        assertEquals(StanjeUlaza.DRUGA_SMENA, zahtevi.ulaz(bora).orElseThrow().stanje());
        assertNotEquals(prvi, moji(id).getFirst().id());
    }

    /** Ispravka iz pregleda 1: ko čeka preko smene smena ulazi u onu koja sada prima. */
    @Test
    void zahtevPratiTrenutnuSmenu() {
        long id = pripremljen();
        long prva = smena(id, 0), druga = smena(id, 1);
        otvori(id, prva, 10, 0);
        zahtevi.ulaz(stariji);
        Long zahtev = moji(id).getFirst().id();
        testoviSmene(id, prva).forEach(this::zavrsi);
        greska(409, IspitPravila.ULAZ_ZATVOREN, () -> zahtevi.pusti(zahtev, null));

        otvori(id, druga, 11, 40);
        // „Pusti” pre nego što je računar studenta ponovo pitao
        ZahtevUlaza p = zahtevi.pusti(zahtev, null);
        assertEquals(druga, p.trenutnaSmenaId());
        assertEquals(druga, red(id, stariji).smenaId());
        assertEquals(testoviSmene(id, druga), primerci(id, stariji));
    }

    @Test
    void cekanjeUpisujeNovuSmenuIZatvaraSeKadNemaStaDaCeka() {
        long id = pripremljen();
        long prva = smena(id, 0), druga = smena(id, 1);
        otvori(id, prva, 10, 0);
        zahtevi.ulaz(bora);
        zahtevi.ulaz(stariji);
        Long borin = moji(id).getFirst().id();
        Long starijeg = moji(id).get(1).id();
        testoviSmene(id, prva).forEach(this::zavrsi);
        assertTrue(zahtevi.ulaz(bora).isEmpty(), "pauza između smena: nema šta da vidi, zahtev čeka");
        assertEquals("CEKA", stanje(borin));

        otvori(id, druga, 11, 40);
        assertEquals("11:40", zahtevi.ulaz(stariji).orElseThrow().trenutnaSmena());
        assertEquals(druga, moji(id).stream().filter(z -> z.id().equals(starijeg)).findFirst().orElseThrow().trenutnaSmenaId());
        assertTrue(zahtevi.ulaz(bora).isEmpty(), "sada je njegova smena");
        assertEquals("ZATVOREN", stanje(borin));
        assertEquals(0, otvorenaObavestenja(borin));
        assertEquals(1, otvorenaObavestenja(starijeg));
    }

    /** Ispravka iz pregleda 2: „Pusti” prođe između provere računara i brave ispita. */
    @Test
    void pustiIzmedjuProvereIBraveNePraviNovZahtev() throws Exception {
        long id = pripremljen();
        otvori(id, smena(id, 0), 10, 0);
        zahtevi.ulaz(bora);
        Long zahtev = moji(id).getFirst().id();
        ExecutorService ex = Executors.newSingleThreadExecutor();
        try {
            TransactionTemplate tx = new TransactionTemplate(transakcije);
            tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            Future<Optional<UlazIspita>> racunar = tx.execute(s -> {
                ispitRepository.findByIdForUpdate(id).orElseThrow();
                Future<Optional<UlazIspita>> f = ex.submit(() -> zahtevi.ulaz(bora));
                cekajNaBravu();
                assertFalse(f.isDone(), "računar čeka bravu ispita");
                zahtevi.pusti(zahtev, null);
                return f;
            });
            assertTrue(racunar.get(20, TimeUnit.SECONDS).isEmpty());
        } finally {
            ex.shutdownNow();
        }
        assertEquals(1, jdbc.queryForObject("select count(*) from ispit_zahtevi where ispit_id = ?", Integer.class, id));
        assertEquals("PUSTEN", stanje(zahtev));
    }

    /** Ispravka iz pregleda 4: izmene spiska zatvaraju zahtev koji više nema šta da čeka. */
    @Test
    void premestanjeUklanjanjeIOtkazivanjeZatvarajuZahtev() {
        long id = pripremljen();
        long prva = smena(id, 0), druga = smena(id, 1);
        otvori(id, prva, 10, 0);
        zahtevi.ulaz(bora);
        zahtevi.ulaz(dana);
        Long borin = moji(id).getFirst().id();
        Long danin = moji(id).get(1).id();
        ispiti.izmeniStudenta(id, bora, new IzmenaNaIspituCmd(prva, null, false));
        assertEquals("ZATVOREN", stanje(borin));
        assertEquals(0, otvorenaObavestenja(borin));

        // sa spiska uklonjena studentkinja grupe i dalje sme na ispit: zahtev ostaje, sada bez njene smene
        ispiti.ukloniStudenta(id, dana);
        assertEquals("CEKA", stanje(danin));
        assertNull(moji(id).getFirst().smenaStudenta());
        assertFalse(moji(id).getFirst().naSpisku());
        ispiti.dodajStudenta(id, new DodajNaIspitCmd(dana, null));
        ispiti.izmeniStudenta(id, dana, new IzmenaNaIspituCmd(druga, null, false));
        assertEquals("CEKA", stanje(danin), "druga smena: i dalje čeka");
        // ko više ne sme na ispit nema šta da čeka
        jdbc.update("update studenti set grupa_id = ? where id = ?", drugaGrupa, dana);
        ispiti.ukloniStudenta(id, dana);
        assertEquals("ZATVOREN", stanje(danin));
        jdbc.update("update studenti set grupa_id = ? where id = ?", grupa, dana);

        long drugi = pripremljen();
        Long z = zahtevUBazi(drugi, ana, smena(drugi, 0), DAN.atTime(9, 0));
        ispiti.otkazi(drugi, false);
        assertEquals("ZATVOREN", stanje(z));
    }

    @Test
    void posleUlaskaNemaPremestanja() {
        long id = pripremljen();
        long prva = smena(id, 0), druga = smena(id, 1);
        Long test = testoviSmene(id, prva).stream().sorted().findFirst().orElseThrow();
        greska(409, OnlineTestService.DEO_ISPITA, () -> online.dodajStudenta(test, new StudentIdCmd(stariji)));
        greska(409, OnlineTestService.DEO_ISPITA, () -> online.ukloniStudenta(test, ana));
        ispiti.izmeniStudenta(id, ana, new IzmenaNaIspituCmd(druga, null, false));
        ispiti.izmeniStudenta(id, ana, new IzmenaNaIspituCmd(prva, null, false));

        otvori(id, prva, 10, 0);
        polaganje.ulaz(ana, uredjaj(ana, "RACUNAR", UUID.randomUUID().toString()), test, new UlazCmd(null, false), "1.1.1.1");
        greska(409, OnlineTestService.VEC_RADIO, () -> ispiti.izmeniStudenta(id, ana, new IzmenaNaIspituCmd(druga, null, false)));
        greska(409, OnlineTestService.VEC_RADIO, () -> ispiti.ukloniStudenta(id, ana));
        assertEquals(prva, red(id, ana).smenaId());
        Long z = zahtevUBazi(id, ana, prva, DAN.atTime(9, 0));
        greska(409, OnlineTestService.VEC_RADIO, () -> zahtevi.pusti(z, null));
        assertTrue(zahtevi.ulaz(ana).isEmpty());
        assertEquals("ZATVOREN", stanje(z));
    }

    // ================================================================ izmena posle najave

    /** Ispravka iz pregleda 3. */
    @Test
    void izmenaTestovaPosleNajave() {
        IspitDetails i = ispiti.kreiraj(cmd(false, null, List.of(new TestIspitaCmd(null, tipZadaci, sablonZadaci, null)), "10:10"));
        ispiti.najavi(i.id(), false);
        Long zadaci = i.testovi().getFirst().id();
        IspitDetails sa = ispiti.izmeni(i.id(), izmena(i, false, List.of(new TestIspitaCmd(zadaci, tipZadaci, sablonZadaci, null),
                new TestIspitaCmd(null, tipTeorija, sablonTeorija, null))));
        Long teorija = sa.testovi().get(1).id();
        for (IspitStudentInfo r : ispiti.spisak(i.id()).studenti()) {
            assertEquals(Set.of(zadaci, teorija), new HashSet<>(r.testIds()), "nov test polaže ceo spisak");
        }
        ispiti.izmeniStudenta(i.id(), ana, new IzmenaNaIspituCmd(null, List.of(zadaci), false));
        greska(409, IspitPravila.POLAZU_SAMO_TAJ_TEST, () -> ispiti.izmeni(i.id(), izmena(sa, false,
                List.of(new TestIspitaCmd(teorija, tipTeorija, sablonTeorija, null)))));
        assertEquals(2, ispiti.detalji(i.id()).testovi().size(), "odbijena izmena ništa ne menja");
        ispiti.izmeniStudenta(i.id(), ana, new IzmenaNaIspituCmd(null, List.of(teorija), false));
        ispiti.izmeni(i.id(), izmena(sa, false, List.of(new TestIspitaCmd(teorija, tipTeorija, sablonTeorija, null))));
        for (IspitStudentInfo r : ispiti.spisak(i.id()).studenti()) assertEquals(List.of(teorija), r.testIds());
    }

    @Test
    void uzPrijavuNovTestStudentBiraSam() {
        IspitDetails i = ispiti.kreiraj(cmd(true, RANIJE.plusDays(3), List.of(new TestIspitaCmd(null, tipZadaci, null, null)), "10:10"));
        ispiti.najavi(i.id(), false);
        Long zadaci = i.testovi().getFirst().id();
        nalog.prijavi(ana, i.id(), new PrijavaNaIspitCmd(List.of(zadaci)));
        ispiti.izmeni(i.id(), izmena(i, true, List.of(new TestIspitaCmd(zadaci, tipZadaci, null, null),
                new TestIspitaCmd(null, tipTeorija, null, null))));
        assertEquals(List.of(zadaci), red(i.id(), ana).testIds());
    }

    @Test
    void promenaDatumaISmeneObavestava() {
        long id = pripremljen();
        mejl.ocisti();
        IspitDetails i = ispiti.detalji(id);
        List<SmenaIspitaCmd> iste = i.smene().stream().map(s -> new SmenaIspitaCmd(s.id(), s.pocetak(), s.kapacitet(), s.mesto())).toList();
        List<TestIspitaCmd> t = i.testovi().stream()
                .map(x -> new TestIspitaCmd(x.id(), x.tipTesta().id(), x.sablon().id(), x.trajanjeMin())).toList();
        IspitDetails o = ispiti.izmeni(id, new SacuvajIspitCmd(predmet, grupa, "Kolokvijum", DAN.plusDays(1), "Sala 1", null,
                false, null, t, iste, true));
        assertEquals(4, o.obavesteno(), "ceo spisak");
        assertEquals(Set.of(DAN.plusDays(1)), new HashSet<>(jdbc.queryForList("select datum from testovi where predmet_id = ?",
                LocalDate.class, predmet)), "i testovi u pripremi");
        List<SmenaIspitaCmd> mesto = List.of(iste.get(0), new SmenaIspitaCmd(iste.get(1).id(), "11:40", null, "Sala 9"));
        o = ispiti.izmeni(id, new SacuvajIspitCmd(predmet, grupa, "Kolokvijum", DAN.plusDays(1), "Sala 1", null, false, null, t,
                mesto, true));
        assertEquals(2, o.obavesteno(), "samo studenti te smene");
        assertEquals("Sala 9", nalog.lista(bora).getFirst().mesto());
        assertEquals("Sala 1", nalog.lista(ana).getFirst().mesto());
        greska(409, IspitPravila.TESTOVI_PRIPREMLJENI, () -> ispiti.izmeni(id, new SacuvajIspitCmd(predmet, grupa, "Kolokvijum",
                DAN.plusDays(1), "Sala 1", null, false, null, t, List.of(iste.get(0)), true)));
        greska(409, IspitPravila.GRUPA_PREDMET_POSLE_NAJAVE, () -> ispiti.izmeni(id, new SacuvajIspitCmd(predmet, drugaGrupa,
                "Kolokvijum", DAN, null, null, false, null, t, iste, true)));
    }

    @Test
    void smenaSaStudentimaSeNeBrise() {
        IspitDetails i = ispiti.kreiraj(cmd(false, null, "10:10", "11:40"));
        ispiti.najavi(i.id(), false);
        ispiti.rasporedi(i.id());
        IspitSmenaInfo prva = i.smene().getFirst();
        SacuvajIspitCmd bezDruge = new SacuvajIspitCmd(predmet, grupa, "Kolokvijum", DAN, null, null, false, null,
                i.testovi().stream().map(x -> new TestIspitaCmd(x.id(), x.tipTesta().id(), x.sablon().id(), null)).toList(),
                List.of(new SmenaIspitaCmd(prva.id(), prva.pocetak(), null, null)), false);
        greska(409, IspitPravila.SMENA_IMA_STUDENTE, () -> ispiti.izmeni(i.id(), bezDruge));
    }

    // ================================================================ prijava

    @Test
    void prijavaIOdjavaSaRokom() {
        LocalDateTime rok = RANIJE.plusDays(3);
        IspitDetails i = ispiti.kreiraj(cmd(true, rok, "10:10"));
        Long zadaci = i.testovi().get(0).id(), teorija = i.testovi().get(1).id();
        greska(404, IspitPravila.NIJE_PRONADJENO, () -> nalog.prijavi(ana, i.id(), new PrijavaNaIspitCmd(List.of(zadaci))));
        IspitDetails najavljen = ispiti.najavi(i.id(), true);
        assertEquals(4, najavljen.obavesteno(), "grupa; oznaka „stariji” daje pravo na prijavu, ali ne i mejl");
        assertEquals(0, najavljen.brojStudenata());

        greska(400, IspitPravila.IZABERI_TEST, () -> nalog.prijavi(ana, i.id(), new PrijavaNaIspitCmd(List.of())));
        greska(404, IspitPravila.NIJE_PRONADJENO, () -> nalog.prijavi(stranac, i.id(), new PrijavaNaIspitCmd(List.of(zadaci))));
        assertTrue(nalog.lista(stranac).isEmpty());
        IspitStudenta s = nalog.prijavi(ana, i.id(), new PrijavaNaIspitCmd(List.of(teorija)));
        assertEquals(List.of(teorija), s.mojiTestovi());
        assertEquals(IspitStudenta.NAPOMENA_PRIJAVE, s.napomenaPrijave());
        assertEquals(List.of(zadaci, teorija), nalog.prijavi(ana, i.id(), new PrijavaNaIspitCmd(List.of(teorija, zadaci))).mojiTestovi());
        nalog.prijavi(stariji, i.id(), new PrijavaNaIspitCmd(List.of(zadaci)));
        nalog.odjavi(ana, i.id());
        nalog.odjavi(ana, i.id());
        assertEquals(List.of(stariji), ispiti.spisak(i.id()).studenti().stream().map(IspitStudentInfo::studentId).toList());
        assertEquals(Set.of(ana, bora, ceca, dana),
                ispiti.kandidati(i.id()).stream().map(KandidatIspita::studentId).collect(Collectors.toSet()));

        sat.postavi(rok.plusSeconds(1));
        greska(409, IspitPravila.PRIJAVA_ZATVORENA, () -> nalog.prijavi(ana, i.id(), new PrijavaNaIspitCmd(List.of(zadaci))));
        greska(409, IspitPravila.PRIJAVA_ZATVORENA, () -> nalog.odjavi(stariji, i.id()));
        assertFalse(nalog.lista(stariji).getFirst().prijava().otvorena());
    }

    @Test
    void najavaPromenaIOtkazivanjeIduPubliciDokJePrijavaOtvorena() {
        long slusao = slusalac("Slavko");
        student("Pera", starijaGrupa, false);
        LocalDateTime rok = RANIJE.plusDays(3);
        IspitDetails i = ispiti.kreiraj(cmd(true, rok, "10:10"));
        assertEquals(5, ispiti.najavi(i.id(), true).obavesteno(), "grupa i stariji koji je bio na času");
        Set<Long> publika = Set.of(ana, bora, ceca, dana, slusao);
        assertEquals(publika, zvono(i.id(), "ISPIT_NAJAVA"));
        assertFalse(nalog.lista(stariji).isEmpty(), "oznaka „stariji”: vidi ispit i sme da se prijavi");
        nalog.prijavi(stariji, i.id(), new PrijavaNaIspitCmd(List.of(i.testovi().getFirst().id())));

        List<TestIspitaCmd> t = i.testovi().stream()
                .map(x -> new TestIspitaCmd(x.id(), x.tipTesta().id(), x.sablon().id(), x.trajanjeMin())).toList();
        ispiti.izmeni(i.id(), pomeren(i, DAN.plusDays(1), rok, t));
        Set<Long> unija = new HashSet<>(publika);
        unija.add(stariji);
        assertEquals(unija, zvono(i.id(), "ISPIT_PROMENA"), "publika i prijavljeni");

        // posle roka samo spisak
        sat.postavi(rok.plusMinutes(1));
        assertEquals(1, ispiti.izmeni(i.id(), pomeren(i, DAN.plusDays(2), rok, t)).obavesteno());
        assertEquals(1, ispiti.otkazi(i.id(), true).obavesteno());
        assertEquals(Set.of(stariji), zvono(i.id(), "ISPIT_OTKAZAN"));

        IspitDetails drugi = ispiti.kreiraj(cmd(true, rok.plusDays(3), "10:10"));
        ispiti.najavi(drugi.id(), false);
        ispiti.otkazi(drugi.id(), false);
        assertEquals(publika, zvono(drugi.id(), "ISPIT_OTKAZAN"), "prijava je još otvorena");
    }

    @Test
    void kogaJeDodaoNastavnikNeOdjavljujeSe() {
        IspitDetails i = ispiti.kreiraj(cmd(true, RANIJE.plusDays(3), "10:10"));
        ispiti.najavi(i.id(), false);
        ispiti.dodajStudenta(i.id(), new DodajNaIspitCmd(ana, null));
        greska(409, "Na spisak te je dodao nastavnik; javi se njemu.", () -> nalog.odjavi(ana, i.id()));
        nalog.prijavi(ana, i.id(), new PrijavaNaIspitCmd(List.of(i.testovi().getFirst().id())));
        greska(409, IspitPravila.DODAO_NASTAVNIK, () -> nalog.odjavi(ana, i.id()));
        assertEquals(1, red(i.id(), ana).testIds().size(), "testove i dalje bira sam");
    }

    // ================================================================ ponovac i svoj otvoren test

    @Test
    void ponovacBezOznakeNaSpisakINaUlaz() {
        long pera = student("Pera", starijaGrupa, false);
        IspitDetails saPrijavom = ispiti.kreiraj(cmd(true, RANIJE.plusDays(3), "10:10"));
        ispiti.najavi(saPrijavom.id(), false);
        assertTrue(nalog.lista(pera).isEmpty(), "sam ne može da se prijavi");
        greska(404, IspitPravila.NIJE_PRONADJENO, () -> nalog.prijavi(pera, saPrijavom.id(),
                new PrijavaNaIspitCmd(List.of(saPrijavom.testovi().getFirst().id()))));
        Set<Long> kandidati = ispiti.kandidati(saPrijavom.id()).stream().map(KandidatIspita::studentId).collect(Collectors.toSet());
        assertTrue(kandidati.containsAll(Set.of(ana, pera, stariji)));
        assertFalse(kandidati.contains(stranac));
        ispiti.dodajStudenta(saPrijavom.id(), new DodajNaIspitCmd(pera, null));
        assertEquals(IzvorNaIspitu.NASTAVNIK, red(saPrijavom.id(), pera).izvor());
        greska(400, IspitPravila.NE_SME, () -> ispiti.dodajStudenta(saPrijavom.id(), new DodajNaIspitCmd(stranac, null)));

        long id = pripremljen();
        otvori(id, smena(id, 0), 10, 0);
        assertEquals(StanjeUlaza.NIJE_NA_SPISKU, zahtevi.ulaz(pera).orElseThrow().stanje());
        zahtevi.pusti(moji(id).getFirst().id(), null);
        assertEquals(testoviSmene(id, smena(id, 0)), primerci(id, pera));
    }

    @Test
    void ponovacNaIspituSvojeGeneracijeNeCekaMladje() {
        long pera = student("Pera", starijaGrupa, false);
        long mladji = pripremljen();
        SacuvajIspitCmd c = cmd(false, null, "10:10");
        long svoj = ispiti.kreiraj(new SacuvajIspitCmd(predmet, starijaGrupa, "Ispit starijih", DAN, "Sala 3", null, false, null,
                c.testovi(), c.smene(), null)).id();
        ispiti.najavi(svoj, false);
        ispiti.rasporedi(svoj);
        ispiti.objaviRaspored(svoj, false);
        ispiti.pripremiTestove(svoj);
        otvori(mladji, smena(mladji, 0), 10, 0);
        assertTrue(zahtevi.ulaz(pera).isPresent(), "njegov ulaz još nije otvoren: čeka");

        otvori(svoj, smena(svoj, 0), 10, 5);
        assertTrue(zahtevi.ulaz(pera).isEmpty(), "ima svoj otvoren test (DODELJEN)");
        assertTrue(moji(mladji).isEmpty(), "ranije napravljen zahtev je zatvoren");
        Long test = testoviSmene(svoj, smena(svoj, 0)).stream().sorted().findFirst().orElseThrow();
        Long racunar = uredjaj(pera, "RACUNAR", UUID.randomUUID().toString());
        polaganje.ulaz(pera, racunar, test, new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(test);
        assertTrue(zahtevi.ulaz(pera).isEmpty(), "piše svoj test (U_TOKU)");
        polaganje.predaj(pera, racunar, test);
        assertTrue(zahtevi.ulaz(pera).isEmpty(), "predao, a test još traje: vidi rezultat, ne čekanje");
        assertTrue(moji(mladji).isEmpty());
    }

    /** Test koji studentu teče ima prednost nad čekanjem smene i kad mu je datum drugi; samo otvoren test drugog dana nema. */
    @Test
    void testUTokuDrugogDatumaNeCekaSmenu() {
        long pera = student("Pera", starijaGrupa, false);
        long mladji = pripremljen();
        long test = online.kreiraj(new NoviOnlineTestCmd(sablonZadaci, starijaGrupa, tipZadaci, DAN.minusDays(13), 45, null, null,
                List.of(pera), null, null, null, null)).testId();
        otvori(mladji, smena(mladji, 0), 10, 0);
        online.otvoriUlaz(test, null);
        Long racunar = uredjaj(pera, "RACUNAR", UUID.randomUUID().toString());
        polaganje.ulaz(pera, racunar, test, new UlazCmd(null, false), "1.1.1.1");
        assertTrue(zahtevi.ulaz(pera).isPresent(), "u čekaonici starog testa: čeka smenu");
        online.pokreni(test);
        assertTrue(zahtevi.ulaz(pera).isEmpty(), "test mu teče");
        assertTrue(moji(mladji).isEmpty());
    }

    @Test
    void svojaSmenaJosOtvorenaNeCekaSledecu() {
        long id = pripremljen();
        otvori(id, smena(id, 0), 10, 0);
        otvori(id, smena(id, 1), 11, 45);
        assertEquals("11:40", zahtevi.ulaz(stariji).orElseThrow().trenutnaSmena(), "sada prima druga smena");
        assertTrue(zahtevi.ulaz(ana).isEmpty(), "njena prva smena još prima");
        assertEquals(List.of(stariji), moji(id).stream().map(ZahtevUlaza::studentId).toList());
        testoviSmene(id, smena(id, 0)).forEach(this::zavrsi);
        assertEquals(StanjeUlaza.DRUGA_SMENA, zahtevi.ulaz(ana).orElseThrow().stanje(), "nije ušla, a njena smena je zatvorena");
    }

    @Test
    void obavestenjeOUlazuPratiZahtev() {
        long id = pripremljen();
        otvori(id, smena(id, 0), 10, 0);
        zahtevi.ulaz(stariji);
        Long z = moji(id).getFirst().id();
        obavestenja.resiZaStudenta(stariji);
        assertEquals(1, otvorenaObavestenja(z), "slanje koda ne zatvara zahtev koji čeka");
        jdbc.update("update obavestenja set procitano = ? where kljuc = ?", DAN.atTime(10, 1), "ULAZ_VAN_SMENE:" + z);
        assertTrue(podaciObavestenja(z).contains("\"trenutnaSmena\":\"10:10\""), podaciObavestenja(z));

        testoviSmene(id, smena(id, 0)).forEach(this::zavrsi);
        otvori(id, smena(id, 1), 11, 40);
        zahtevi.ulaz(stariji);
        String p = podaciObavestenja(z);
        assertTrue(p.contains("\"trenutnaSmena\":\"11:40\"") && p.contains("\"ispit\":\"Kolokvijum\"")
                && p.contains("\"zahtevId\":" + z), p);
        assertEquals(1, jdbc.queryForObject("select count(*) from obavestenja where student_id = ?", Integer.class, stariji));
        assertNotNull(jdbc.queryForObject("select procitano from obavestenja where kljuc = ?", LocalDateTime.class,
                "ULAZ_VAN_SMENE:" + z), "osvežavanje nije nova vest");
        zahtevi.pusti(z, null);
        assertEquals(0, otvorenaObavestenja(z));
    }

    @Test
    void zrebSePonavljaIzSemena() {
        long id = ispiti.kreiraj(cmd(false, null, "10:10", "11:40")).id();
        ispiti.najavi(id, false);
        Set<Long> semena = new HashSet<>();
        for (int k = 0; k < 3; k++) {
            ispiti.rasporedi(id);
            long seme = jdbc.queryForObject("select seme from ispiti where id = ?", Long.class, id);
            semena.add(seme);
            Map<Long, Long> upisan = new HashMap<>();
            jdbc.query("select id, smena_id from ispit_studenti where ispit_id = ?", rs -> {
                upisan.put(rs.getLong(1), rs.getLong(2));
            }, id);
            List<IspitPravila.MestoSmene> sm = ispiti.detalji(id).smene().stream()
                    .map(x -> new IspitPravila.MestoSmene(x.id(), x.kapacitet())).toList();
            assertEquals(upisan, IspitPravila.rasporedi(upisan.keySet().stream().sorted().toList(), sm, new Random(seme)));
        }
        assertEquals(3, semena.size(), "svako mešanje je nov žreb");
    }

    // ================================================================ sadržaj i pristup

    @Test
    void mejlOSmeniKazeStaJeNovoIPozdravljaVokativom() {
        jdbc.update("update studenti set vokativ = 'Anice' where id = ?", ana);
        long id = ispiti.kreiraj(cmd(false, null, "10:10", "11:40")).id();
        ispiti.najavi(id, false);
        for (long x : List.of(ana, bora, ceca, dana)) ispiti.izmeniStudenta(id, x, new IzmenaNaIspituCmd(smena(id, 0), null, false));
        ispiti.objaviRaspored(id, true);
        MejlPoruka m = zaStudenta(4, ana);
        assertTrue(m.telo().contains("Zdravo, Anice!") && m.telo().contains("Objavljena je tvoja smena"), m.telo());

        mejl.ocisti();
        ispiti.izmeniStudenta(id, ana, new IzmenaNaIspituCmd(smena(id, 1), null, true));
        m = zaStudenta(1, ana);
        assertTrue(m.telo().contains("Promenjena je tvoja smena") && m.telo().contains("11:40"), m.telo());
        assertTrue(m.naslov().startsWith("Promenjena smena: Kolokvijum"), m.naslov());

        mejl.ocisti();
        IspitDetails i = ispiti.detalji(id);
        ispiti.izmeni(id, new SacuvajIspitCmd(predmet, grupa, i.naziv(), i.datum(), i.mesto(), i.napomena(), false, null,
                i.testovi().stream().map(x -> new TestIspitaCmd(x.id(), x.tipTesta().id(), x.sablon().id(), x.trajanjeMin())).toList(),
                List.of(new SmenaIspitaCmd(smena(id, 0), "10:10", null, null), new SmenaIspitaCmd(smena(id, 1), "12:00", null, null)),
                true));
        m = zaStudenta(1, ana);
        assertTrue(m.telo().contains("Promenjena je tvoja smena") && m.telo().contains("12:00"), m.telo());

        mejl.ocisti();
        ispiti.dodajStudenta(id, new DodajNaIspitCmd(stariji, null));
        ispiti.izmeniStudenta(id, stariji, new IzmenaNaIspituCmd(smena(id, 0), null, true));
        assertTrue(zaStudenta(1, stariji).telo().contains("Određena je tvoja smena"), "ranije nije imao smenu");
    }

    @Test
    void obavestenjaBezGrupeTestaITudjihImena() {
        long id = pripremljen();
        ispiti.izmeniStudenta(id, ana, new IzmenaNaIspituCmd(smena(id, 1), null, true));
        List<Map<String, Object>> zvono = jdbc.queryForList(
                "select student_id, vrsta, kljuc, naslov, tekst, putanja from studentska_obavestenja where student_id in (" + ids()
                        + ") order by id");
        assertEquals(List.of("ISPIT_NAJAVA:" + id + ":1", "ISPIT_SMENA:" + id + ":2", "ISPIT_SMENA:" + id + ":3"),
                zvono.stream().filter(r -> r.get("student_id").equals(ana)).map(r -> r.get("kljuc")).toList(),
                "svaka vest je nov red");
        assertTrue(zvono.stream().filter(r -> r.get("student_id").equals(bora)).count() == 2, "premeštanje samo tom studentu");
        String poslednje = zvono.stream().filter(r -> r.get("student_id").equals(ana)).reduce((a, b) -> b).orElseThrow().toString();
        assertTrue(poslednje.contains("11:40") && poslednje.contains("Sala 2"), poslednje);
        for (Map<String, Object> r : zvono) bezTudjeg(r.get("naslov") + " " + r.get("tekst"), (Long) r.get("student_id"));
        List<MejlPoruka> m = mejl.cekaj(5, ROK);
        assertEquals(5, m.size(), "najava četvoro i premeštena studentkinja; raspored je objavljen bez mejla");
        for (MejlPoruka p : m) {
            long kome = Long.parseLong(p.za().substring(1, p.za().indexOf('@')));
            bezTudjeg(p.naslov() + " " + p.telo() + " " + p.html(), kome);
        }
    }

    void bezTudjeg(String tekst, long studentId) {
        assertFalse(tekst.contains("I " + oznaka), "grupa: " + tekst);
        for (var e : Map.of(ana, "Ana", bora, "Bora", ceca, "Ceca", dana, "Dana").entrySet()) {
            if (e.getKey() != studentId) assertFalse(tekst.contains(e.getValue()), tekst);
        }
    }

    @Test
    void spisakIUlazKrozSesijeStudentaIRacunara() throws Exception {
        long id = pripremljen();
        otvori(id, smena(id, 0), 10, 0);
        Cookie telefon = sesija(bora, "KOD");
        Cookie racunar = sesija(bora, "RACUNAR");
        MvcResult lista = mvc.perform(get("/public/nalog/ispiti").cookie(telefon)).andReturn();
        assertEquals(200, lista.getResponse().getStatus());
        String telo = lista.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(telo.contains("\"smena\":\"11:40\""), telo);
        for (String kljuc : List.of("grupa", "brojStudenata", "studenti", "Ana", "I " + oznaka, "kapacitet")) {
            assertFalse(telo.contains(kljuc), "student ne sme dobiti " + kljuc + ": " + telo);
        }
        assertEquals(403, mvc.perform(get("/public/nalog/ispiti").cookie(racunar)).andReturn().getResponse().getStatus());
        MvcResult ulaz = mvc.perform(get("/public/nalog/ispiti/ulaz").cookie(racunar)).andReturn();
        assertEquals(200, ulaz.getResponse().getStatus());
        assertTrue(ulaz.getResponse().getContentAsString().contains("DRUGA_SMENA"));
        assertEquals(204, mvc.perform(get("/public/nalog/ispiti/ulaz").cookie(sesija(ana, "RACUNAR"))).andReturn()
                .getResponse().getStatus());
        assertEquals(401, mvc.perform(get("/public/nalog/ispiti/ulaz")).andReturn().getResponse().getStatus());
        assertEquals(403, mvc.perform(get("/ispiti/zahtevi").cookie(telefon)).andReturn().getResponse().getStatus());
    }

    // ================================================================ poslovi

    @Test
    void ciscenjeZahteva() {
        long id = pripremljen();
        long prva = smena(id, 0);
        sat.postavi(DAN.atTime(23, 0));
        Long juce = zahtevUBazi(id, bora, prva, DAN.minusDays(1).atTime(10, 0));
        Long danas = zahtevUBazi(id, dana, prva, DAN.atTime(10, 0));
        Long star = zahtevUBazi(id, ceca, prva, DAN.minusDays(181).atTime(10, 0));
        jdbc.update("update ispit_zahtevi set stanje = 'PUSTEN' where id = ?", star);
        jdbc.update("insert into obavestenja (vrsta, student_id, kljuc, podaci, kreirano) values ('ULAZ_VAN_SMENE', ?, ?, '{}', ?)",
                bora, "ULAZ_VAN_SMENE:" + juce, DAN.minusDays(1).atTime(10, 0));
        ciscenje.ocisti();
        assertEquals("ZATVOREN", stanje(juce), "niko ga nije odbio");
        assertEquals(0, otvorenaObavestenja(juce));
        assertEquals("CEKA", stanje(danas));
        assertEquals(0, jdbc.queryForObject("select count(*) from ispit_zahtevi where id = ?", Integer.class, star));
    }

    @Test
    void podsetnikDanPreIspita() {
        long id = pripremljen();
        sat.postavi(DAN.minusDays(1).atTime(17, 55));
        podsetnik.posalji();
        assertTrue(podsetnici(ana).isEmpty(), "pre 18:00");
        sat.postavi(DAN.minusDays(1).atTime(18, 0));
        podsetnik.posalji();
        podsetnik.posalji();
        assertEquals(1, podsetnici(ana).size());
        assertTrue(podsetnici(ana).getFirst().contains("10:10") && podsetnici(ana).getFirst().contains("Kolokvijum"),
                podsetnici(ana).getFirst());
        assertTrue(podsetnici(bora).getFirst().contains("11:40"));
        assertTrue(podsetnici(stranac).isEmpty());
        assertNotNull(ispiti.detalji(id));
    }

    @Test
    void pripremaZaIspitSeVidiKadJeIspitZakazan() {
        // predmet na nalogu ima samo grupa koja ga sluša
        for (long g : List.of(grupa, drugaGrupa)) {
            insert("predavanja", Map.of("predmet_id", predmet, "grupa_id", g, "datum", RANIJE.toLocalDate(), "zavrseno", true));
        }
        long sa = prezentacija("Priprema zadaci", tipZadaci);
        prezentacija("Priprema bez tipa", null);
        assertEquals(1, pristup.zaNalog(ana, predmet).size(), "samo priprema bez tipa testa");
        IspitDetails i = ispiti.kreiraj(cmd(false, null, "10:10"));
        assertEquals(1, pristup.zaNalog(ana, predmet).size(), "nacrt ne otkriva ništa");
        ispiti.najavi(i.id(), false);
        assertEquals(2, pristup.zaNalog(ana, predmet).size());
        assertEquals(1, pristup.zaNalog(stranac, predmet).size(), "ispit druge grupe");
        assertEquals(new IspitPripreme("Kolokvijum", DAN), pristup.ispitPripreme(ana, prezentacije.findById(sa).orElseThrow()));
        sat.postavi(DAN.plusDays(30).atTime(9, 0));
        assertEquals(2, pristup.zaNalog(ana, predmet).size(), "ostaje i posle ispita");
        ispiti.otkazi(i.id(), false);
        assertEquals(1, pristup.zaNalog(ana, predmet).size(), "jedini ispit je otkazan");
    }

    /** Naziv i datum pripreme idu iz istog ispita: najbliži budući, pa bez datuma, inače poslednji; ručni unos dok ispita nema. */
    @Test
    void pripremaNosiNazivIDatumZakazanogIspita() {
        insert("predavanja", Map.of("predmet_id", predmet, "grupa_id", grupa, "datum", RANIJE.toLocalDate(), "zavrseno", true));
        long bezTipa = prezentacija("Bez tipa", null);
        jdbc.update("update prezentacije set ispit = 'Ručno 1', ispit_datum = ? where id = ?", DAN.plusDays(5), bezTipa);
        long sa = prezentacija("Sa tipom", tipZadaci);
        jdbc.update("update prezentacije set ispit = 'Ručno 2', ispit_datum = ? where id = ?", DAN.plusDays(90), sa);
        odrzana(sa);
        assertEquals(new IspitPripreme("Ručno 2", DAN.plusDays(90)), ispitNaOba(sa), "nijedan ispit nije zakazan");

        zakazan("Prvi", DAN);
        zakazan("Drugi", DAN.plusDays(20));
        assertEquals(new IspitPripreme("Prvi", DAN), ispitNaOba(sa));
        sat.postavi(DAN.plusDays(1).atTime(9, 0));
        assertEquals(new IspitPripreme("Drugi", DAN.plusDays(20)), ispitNaOba(sa));
        sat.postavi(DAN.plusDays(40).atTime(9, 0));
        assertEquals(new IspitPripreme("Drugi", DAN.plusDays(20)), ispitNaOba(sa), "poslednji održan");
        zakazan("Popravni", null);
        assertEquals(new IspitPripreme("Popravni", null), ispitNaOba(sa), "zakazan, datum još nije upisan");
        assertEquals(new IspitPripreme("Ručno 1", DAN.plusDays(5)),
                pristup.ispitPripreme(ana, prezentacije.findById(bezTipa).orElseThrow()));
    }

    /** Neodržane pripreme su po datumu koji student vidi, ne po ručno unetom. */
    @Test
    void redosledPripremaPoZakazanomIspitu() {
        insert("predavanja", Map.of("predmet_id", predmet, "grupa_id", grupa, "datum", RANIJE.toLocalDate(), "zavrseno", true));
        long bezTipa = prezentacija("Bez tipa", null);
        jdbc.update("update prezentacije set ispit_datum = ? where id = ?", DAN.plusDays(5), bezTipa);
        long sa = prezentacija("Sa tipom", tipZadaci);
        jdbc.update("update prezentacije set ispit_datum = ? where id = ?", DAN.plusDays(90), sa);
        zakazan("Prvi", DAN);
        assertEquals(List.of(sa, bezTipa), nalogFajlovi.spisak(ana, predmet).stream().map(FajloviPrezentacije::prezentacijaId).toList());
    }

    @Test
    void tipTestaPripreme() {
        long id = prezentacija("Priprema", null);
        PrezentacijaInfo p = prezentacijaServis.postaviIspit(id, "Kolokvijum", null, Promena.na(tipZadaci));
        assertEquals(tipZadaci, p.ispitTipTesta().id());
        assertFalse(p.ispitVidljiv(), "nijedan ispit tog tipa nije najavljen");
        ispiti.najavi(ispiti.kreiraj(cmd(false, null, "10:10")).id(), false);
        p = prezentacijaServis.postaviIspit(id, "Kolokvijum", null);
        assertEquals(tipZadaci, p.ispitTipTesta().id(), "izostavljen tip ostaje");
        assertTrue(p.ispitVidljiv());
        assertNull(prezentacijaServis.postaviIspit(id, "Kolokvijum", null, Promena.na(null)).ispitTipTesta());
        greska(400, "Tip testa ide samo uz ispit.", () -> prezentacijaServis.postaviIspit(id, null, null, Promena.na(tipZadaci)));
        long tudj = insert("tipovi_testa", Map.of("naziv", "Tuđ", "predmet_id", tudjPredmet(), "aktivan", true));
        greska(400, "Tip testa ne pripada predmetu prezentacije.",
                () -> prezentacijaServis.postaviIspit(id, "Kolokvijum", null, Promena.na(tudj)));
        prezentacijaServis.postaviIspit(id, "Kolokvijum", null, Promena.na(tipZadaci));
        assertNull(prezentacijaServis.postaviIspit(id, null, null).ispitTipTesta(), "bez ispita nema ni tipa");
    }

    // ================================================================ pomoćno

    void zakazan(String naziv, LocalDate datum) {
        ispiti.najavi(ispiti.kreiraj(new SacuvajIspitCmd(predmet, grupa, naziv, datum, null, null, false, null,
                List.of(new TestIspitaCmd(null, tipZadaci, null, null)), List.of(new SmenaIspitaCmd(null, "10:10", null, null)),
                null)).id(), false);
    }

    /** Isti podaci na oba mesta naloga: fajlovi ({@code NalogFajlovi}) i održane prezentacije ({@code IstorijaStudenta}). */
    IspitPripreme ispitNaOba(long prezentacijaId) {
        FajloviPrezentacije f = nalogFajlovi.spisak(ana, predmet).stream().filter(x -> x.prezentacijaId() == prezentacijaId)
                .findFirst().orElseThrow();
        PrezentacijaStudenta p = istorija.prezentacije(ana, predmet).stream().filter(x -> x.id() == prezentacijaId)
                .findFirst().orElseThrow();
        assertEquals(new IspitPripreme(f.ispit(), f.ispitDatum()), new IspitPripreme(p.ispit(), p.ispitDatum()));
        return new IspitPripreme(f.ispit(), f.ispitDatum());
    }

    /** Završeno izvođenje sa grupom, sa jednim prikazanim slajdom. */
    void odrzana(long prezentacijaId) {
        String kod = String.valueOf(100_000 + new Random().nextInt(900_000));
        jdbc.update("""
                insert into izvodjenja (prezentacija_id, grupa_id, kod, cuvanje, status, pocetak, prikaz, korak,
                  rezultati_prikazani, tacan_prikazan, rang_lista_prikazana, ekran, qr_prikazan, telefon_prikaz,
                  detalji_dozvoljeni, takmicenje, verzija)
                values (?, ?, ?, 1, 'ZAVRSENO', ?, 'PRIJAVA', 0, 0, 0, 0, 'NORMALAN', 0, 'DUGMAD', 1, 0, 1)""",
                prezentacijaId, grupa, kod, RANIJE);
        Long izvodjenje = jdbc.queryForObject("select id from izvodjenja where prezentacija_id = ?", Long.class, prezentacijaId);
        long slajd = insert("slajdovi", Map.of("prezentacija_id", prezentacijaId, "rb", 1, "tip", "INFO", "postepeno", false));
        jdbc.update("insert into prikazani_slajdovi (izvodjenje_id, slajd_id, grupa_id, prvi_put) values (?, ?, ?, ?)",
                izvodjenje, slajd, grupa, RANIJE);
    }

    /** Student starije generacije, bez oznake, koji je bio na predavanju predmeta sa grupom ispita. */
    long slusalac(String ime) {
        long s = student(ime, starijaGrupa, false);
        long p = insert("predavanja", Map.of("predmet_id", predmet, "grupa_id", grupa, "datum", RANIJE.toLocalDate(), "zavrseno", true));
        jdbc.update("insert into aktivnosti (predavanje_id, student_id, tip) values (?, ?, 'PRISUSTVO')", p, s);
        return s;
    }

    SacuvajIspitCmd pomeren(IspitDetails i, LocalDate datum, LocalDateTime rok, List<TestIspitaCmd> testovi) {
        return new SacuvajIspitCmd(predmet, grupa, i.naziv(), datum, i.mesto(), i.napomena(), true, rok, testovi,
                i.smene().stream().map(s -> new SmenaIspitaCmd(s.id(), s.pocetak(), s.kapacitet(), s.mesto())).toList(), true);
    }

    Set<Long> zvono(long ispitId, String vrsta) {
        return new HashSet<>(jdbc.queryForList("select student_id from studentska_obavestenja where kljuc like ?", Long.class,
                vrsta + ":" + ispitId + ":%"));
    }

    String podaciObavestenja(Long zahtev) {
        return jdbc.queryForObject("select podaci from obavestenja where kljuc = ?", String.class, "ULAZ_VAN_SMENE:" + zahtev);
    }

    MejlPoruka zaStudenta(int ukupno, long student) {
        List<MejlPoruka> m = mejl.cekaj(ukupno, ROK);
        assertEquals(ukupno, m.size());
        return m.stream().filter(p -> p.za().equals("s" + student + "@example.com")).findFirst().orElseThrow();
    }

    long tudjPredmet() {
        drugiPredmet = insert("predmeti", Map.of("naziv", "Drugi " + oznaka));
        return drugiPredmet;
    }

    SacuvajIspitCmd cmd(boolean prijava, LocalDateTime rok, String... smene) {
        return cmd(prijava, rok, List.of(new TestIspitaCmd(null, tipZadaci, sablonZadaci, null),
                new TestIspitaCmd(null, tipTeorija, sablonTeorija, 30)), smene);
    }

    SacuvajIspitCmd cmd(boolean prijava, LocalDateTime rok, List<TestIspitaCmd> testovi, String... smene) {
        List<SmenaIspitaCmd> s = new ArrayList<>();
        for (String p : smene) s.add(new SmenaIspitaCmd(null, p, null, "11:40".equals(p) ? "Sala 2" : null));
        return new SacuvajIspitCmd(predmet, grupa, "Kolokvijum", DAN, "Sala 1", "Ponesi indeks", prijava, rok, testovi, s, null);
    }

    SacuvajIspitCmd izmena(IspitDetails i, boolean prijava, List<TestIspitaCmd> testovi) {
        return new SacuvajIspitCmd(predmet, grupa, i.naziv(), i.datum(), i.mesto(), i.napomena(), prijava, i.rokPrijave(), testovi,
                i.smene().stream().map(s -> new SmenaIspitaCmd(s.id(), s.pocetak(), s.kapacitet(), s.mesto())).toList(), false);
    }

    /** Najavljen ispit sa objavljenim rasporedom i testovima: Ana i Ceca u 10:10, Bora i Dana u 11:40 (Sala 2). */
    long pripremljen() {
        long id = ispiti.kreiraj(cmd(false, null, "10:10", "11:40")).id();
        ispiti.najavi(id, true);
        long prva = smena(id, 0), druga = smena(id, 1);
        for (long s : List.of(ana, ceca)) ispiti.izmeniStudenta(id, s, new IzmenaNaIspituCmd(prva, null, false));
        for (long s : List.of(bora, dana)) ispiti.izmeniStudenta(id, s, new IzmenaNaIspituCmd(druga, null, false));
        ispiti.objaviRaspored(id, false);
        assertEquals(4, ispiti.pripremiTestove(id).napravljeno());
        return id;
    }

    void otvori(long id, long smenaId, int sat, int minut) {
        this.sat.postavi(DAN.atTime(sat, minut));
        ispiti.otvoriUlaz(id, smenaId, null);
    }

    /** Test smene pokrenut pa završen: smena više ne prima. */
    void zavrsi(Long testId) {
        online.pokreni(testId);
        online.zavrsi(testId);
    }

    long smena(long id, int n) {
        return ispiti.detalji(id).smene().get(n).id();
    }

    IspitStudentInfo red(long id, long student) {
        return ispiti.spisak(id).studenti().stream().filter(s -> s.studentId() == student).findFirst().orElseThrow();
    }

    Set<Long> testoviSmene(long id, long smenaId) {
        return ispiti.detalji(id).napravljeniTestovi().stream().filter(t -> t.smenaId() == smenaId).map(NapravljenTest::testId)
                .collect(Collectors.toSet());
    }

    Set<Long> primerci(long id, long student) {
        return red(id, student).primerci().stream().map(PrimerakIspita::testId).collect(Collectors.toSet());
    }

    List<ZahtevUlaza> moji(long id) {
        return zahtevi.otvoreni().stream().filter(z -> z.ispitId() == id).toList();
    }

    String stanje(Long zahtev) {
        return jdbc.queryForObject("select stanje from ispit_zahtevi where id = ?", String.class, zahtev);
    }

    int otvorenaObavestenja(Long zahtev) {
        return jdbc.queryForObject("select count(*) from obavestenja where kljuc = ? and reseno is null", Integer.class,
                "ULAZ_VAN_SMENE:" + zahtev);
    }

    List<String> podsetnici(long student) {
        return jdbc.queryForList("select concat(naslov, ' ', tekst) from studentska_obavestenja where student_id = ? and vrsta = "
                + "'PODSETNIK'", String.class, student);
    }

    Long zahtevUBazi(long ispit, long student, long smenaId, LocalDateTime kreirano) {
        return insert("ispit_zahtevi", Map.of("ispit_id", ispit, "student_id", student, "smena_id", smenaId, "stanje", "CEKA",
                "kreirano", kreirano));
    }

    /** Čeka da neka veza stane na bravi reda (računar u {@code ulaz}). */
    void cekajNaBravu() {
        for (int k = 0; k < 100; k++) {
            Integer n = jdbc.queryForObject("select count(*) from performance_schema.data_lock_waits w join "
                    + "performance_schema.data_locks l on l.engine_lock_id = w.requesting_engine_lock_id "
                    + "where l.object_schema = database() and l.object_name = 'ispiti'", Integer.class);
            if (n != null && n > 0) return;
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        fail("računar nije stigao do brave ispita");
    }

    long insert(String tabela, Map<String, Object> red) {
        return new SimpleJdbcInsert(jdbc).withTableName(tabela).usingColumns(red.keySet().toArray(String[]::new))
                .usingGeneratedKeyColumns("id").executeAndReturnKey(red).longValue();
    }

    long student(String ime, long grupaId, boolean oznakaStariji) {
        long id = insert("studenti", Map.of("ime", ime, "prezime", "Izmišljen", "godina", 2031, "grupa_id", grupaId, "indeks",
                "I" + studenti.size() + oznaka, "stariji", oznakaStariji));
        jdbc.update("update studenti set email = ? where id = ?", "s" + id + "@example.com", id);
        studenti.add(id);
        return id;
    }

    long grupaZadataka(Long roditelj, String naziv) {
        Map<String, Object> r = new HashMap<>();
        r.put("predmet_id", predmet);
        r.put("roditelj_id", roditelj);
        r.put("namena", "TEST");
        r.put("naziv", naziv);
        r.put("rb", 1);
        r.put("tezina", roditelj == null ? null : 3);
        r.put("polja", roditelj == null ? "[]" : """
                [{"kljuc":"a","oznaka":"a)","tip":"BROJ","odstupanje":0,"odstupanjeTip":"APSOLUTNO"}]""");
        r.put("izvor", "RUCNO");
        r.put("kreirano", RANIJE);
        r.put("izmenjeno", RANIJE);
        return insert("grupe_zadataka", r);
    }

    void varijanta(long g, int n) {
        String svg = UUID.randomUUID().toString();
        jdbc.update("insert into mediji (id, naziv, mime, velicina, vrsta, kreirano) values (?, 'render.svg', 'image/svg+xml', 10, "
                + "'RENDER_SVG', ?)", svg, RANIJE);
        mediji.add(svg);
        Map<String, Object> r = new HashMap<>();
        r.put("grupa_id", g);
        r.put("rb", n);
        r.put("naziv", "V" + n);
        r.put("tekst", "Koliko je " + n);
        r.put("odgovori", "{\"a\":{\"broj\":" + n + "}}");
        r.put("status", "AKTIVNA");
        r.put("izvor", "RUCNO");
        r.put("ikad_odobrena", true);
        r.put("render_status", "OK");
        r.put("render_svg_id", svg);
        r.put("kreirano", RANIJE);
        r.put("izmenjeno", RANIJE);
        r.put("nivo", 2);
        insert("varijante", r);
    }

    long sablon(long tip, long list) {
        return sabloni.kreiraj(new SablonCmd(predmet, tip, "Šablon " + tip, null, 45, RezimTesta.POJEDINACNO, 1, 5,
                List.of(new StavkaSablonaCmd("Zadatak 1", 10, 1, List.of(2), false, false, List.of(list))), null, null, null)).id();
    }

    long prezentacija(String naziv, Long tip) {
        Map<String, Object> r = new HashMap<>();
        r.put("naziv", naziv);
        r.put("predmet_id", predmet);
        r.put("ispit", "Kolokvijum");
        r.put("ispit_tip_testa_id", tip);
        r.put("takmicenje", false);
        r.put("telefon_prikaz", "DUGMAD");
        r.put("detalji_dozvoljeni", true);
        r.put("tema", "NACRT");
        r.put("kreirano", RANIJE);
        r.put("izmenjeno", RANIJE);
        long id = insert("prezentacije", r);
        String medij = UUID.randomUUID().toString();
        jdbc.update("insert into mediji (id, naziv, mime, velicina, vrsta, kreirano) values (?, 'p.pdf', 'application/pdf', 10, "
                + "'FAJL_PREZENTACIJE', ?)", medij, RANIJE);
        mediji.add(medij);
        insert("fajlovi_prezentacije", Map.of("prezentacija_id", id, "medij_id", medij, "naziv", "p.pdf", "rb", 1,
                "kreirano", RANIJE, "izmenjeno", RANIJE));
        return id;
    }

    long uredjaj(long student, String nacin, String token) {
        return insert("studentski_uredjaji", Map.of("student_id", student, "token_hes", TokenHash.od(token), "nacin", nacin,
                "prvi_ulaz", LocalDateTime.now(sat), "poslednji_ulaz", LocalDateTime.now(sat), "istice",
                LocalDateTime.now(sat).plusDays(1)));
    }

    Cookie sesija(long student, String nacin) {
        String token = UUID.randomUUID().toString().replace("-", "");
        uredjaj(student, nacin, token);
        return new Cookie(Kolacici.STUDENT, token);
    }

    String ids() {
        return studenti.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    static void greska(int kod, String poruka, Executable poziv) {
        SystemException e = assertThrows(SystemException.class, poziv);
        assertEquals(kod, e.getCode(), e.getMessage());
        assertEquals(poruka, e.getMessage());
    }
}
