package tri.novica.gfssystem.service.test;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.dto.fajltest.*;
import tri.novica.gfssystem.dto.test.online.*;
import tri.novica.gfssystem.entity.fajltest.*;
import tri.novica.gfssystem.entity.test.PrikazPoena;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.mcp.servis.DeoOnlineTesta;
import tri.novica.gfssystem.mcp.servis.McpOcene;
import tri.novica.gfssystem.repository.PolaganjeRepository;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.security.PrijavaTestUtil;
import tri.novica.gfssystem.service.TestService;
import tri.novica.gfssystem.service.fajltest.FajlDokument;
import tri.novica.gfssystem.service.fajltest.FajlZadatakService;
import tri.novica.gfssystem.service.fajltest.OtpremanjeFajla;
import tri.novica.gfssystem.service.fajltest.ProbniTest;
import tri.novica.gfssystem.service.fajltest.docx.DocxCitac;
import tri.novica.gfssystem.service.fajltest.docx.DocxDatum;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument;
import tri.novica.gfssystem.service.fajltest.docx.DocxPecat;
import tri.novica.gfssystem.service.uzivo.TokenHash;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Test sa fajlom nad pravom bazom i diskom: uvoz, tok studenta, pečat, pregled, žalbe, „Oceni ponovo” i brisanje. */
@SpringBootTest
@AutoConfigureMockMvc
class FajlTestDbTest {

    static final String NEMA = "Nije pronađeno.";
    static final String ZALBA = "Mislim da zahtev zaslužuje više.";

    @Autowired FajlZadatakService zadaci;
    @Autowired FajlTestService fajlTest;
    @Autowired PregledFajlTestaService pregled;
    @Autowired PolaganjeFajlTesta fajlPolaganje;
    @Autowired OnlineTestService online;
    @Autowired PolaganjeOnlineTesta polaganje;
    @Autowired RezultatiOnlineTesta rezultati;
    @Autowired TestService testService;
    @Autowired McpOcene mcp;
    @Autowired PolaganjeRepository polaganja;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Value("${gfs.mediji.dir}") String mediji;

    long predmet, grupa, tip, zadatak, ana, bora, ceca, uA, uB, uC;
    final List<Long> testovi = new ArrayList<>();

    @BeforeEach
    void setUp() {
        String o = UUID.randomUUID().toString().substring(0, 8);
        predmet = insert("predmeti", Map.of("naziv", "Fajl test " + o));
        grupa = insert("grupe", Map.of("naziv", "FT " + o, "godina_upisa", 2026));
        tip = insert("tipovi_testa", Map.of("naziv", "Word šđ " + o, "predmet_id", predmet, "aktivan", true));
        ana = student("Ana", o);
        bora = student("Bora", o);
        ceca = student("Ceca", o);
        uA = uredjaj(ana, UUID.randomUUID().toString());
        uB = uredjaj(bora, UUID.randomUUID().toString());
        uC = uredjaj(ceca, UUID.randomUUID().toString());
        zadatak = zadaci.uvezi(predmet, ProbniTest.definicijaJson(), dokument(ProbniTest.pocetni()), null).zadatak().id();
    }

    @AfterEach
    void tearDown() {
        for (Long t : testovi) {
            jdbc.update("delete from polaganja where test_id = ?", t);
            if (jdbc.update("update test_smene set zatvorena = now() where test_id = ?", t) > 0) testService.obrisi(t);
        }
        for (Long z : jdbc.queryForList("select id from fajl_zadaci where predmet_id = ?", Long.class, predmet)) zadaci.obrisi(z);
        jdbc.update("delete from studenti where grupa_id = ?", grupa);
        jdbc.update("delete from tipovi_testa where id = ?", tip);
        jdbc.update("delete from grupe where id = ?", grupa);
        jdbc.update("delete from predmeti where id = ?", predmet);
    }

    // ---------------------------------------------------------------- zadatak

    @Test
    void uvozProbaIIzmenaZadatka() {
        UvozFajlZadatka u = zadaci.uvezi(predmet, ProbniTest.definicijaJson(), dokument(ProbniTest.pocetni()), dokument(ProbniTest.resenje()));
        assertEquals(100, u.probaResenja().poeni());
        assertTrue(u.probaPocetnog().poeni() <= 5);
        assertEquals(100, u.zadatak().maxPoena());
        ZahtevZadatka tabela = u.zadatak().zahtevi().get(6);
        assertEquals(List.of(VrstaProvere.LISTA, VrstaProvere.TABELA, VrstaProvere.TABELA), tabela.delovi().stream().map(ZahtevZadatka.Deo::provera).toList());
        assertEquals(List.of("zaglavljePodebljano"), tabela.delovi().get(1).stavke());
        assertEquals(Map.of("redniBroj", 1), tabela.delovi().get(1).parametri(), "važeći parametar i kad definicija ne kaže ništa");
        IzvestajProvere proba = zadaci.proba(zadatak, dokument(ProbniTest.resenje()));
        assertEquals(100, proba.poeni());
        assertEquals(PecatStanje.BEZ_PECATA, proba.pecat());

        String stara = putanjaPocetnog(zadatak);
        FajlZadatakDetails d = zadaci.zameniPocetni(zadatak, new FajlDokument("nov.docx", ProbniTest.resenje()));
        assertEquals("nov.docx", d.pocetni().naziv());
        assertFalse(Files.exists(disk(stara)), "stari početni fajl niko ne koristi");
        assertArrayEquals(ProbniTest.resenje(), zadaci.pocetni(zadatak).sadrzaj());

        zadaci.obrisi(zadatak);
        assertFalse(Files.exists(disk("fajl-zadaci/" + zadatak)));
        greska(404, "Zadatak ne postoji.", () -> zadaci.detalji(zadatak));
        greska(400, null, () -> zadaci.uvezi(predmet, "{}".getBytes(StandardCharsets.UTF_8), dokument(ProbniTest.pocetni()), null));
    }

    @Test
    void spisakPoPredmetuISvihPredmeta() throws Exception {
        long drugiPredmet = insert("predmeti", Map.of("naziv", "Drugi " + UUID.randomUUID()));
        long drugi = zadaci.uvezi(drugiPredmet, ProbniTest.definicijaJson(), dokument(ProbniTest.pocetni()), null).zadatak().id();
        try {
            napravi(BezPecata.PRIMI_SA_OZNAKOM, true);
            assertEquals(List.of(zadatak), zadaci.spisak(predmet).stream().map(FajlZadatakInfo::id).toList());
            List<FajlZadatakInfo> svi = zadaci.spisak(null);
            assertEquals(1, svi.stream().filter(z -> z.id() == zadatak).findFirst().orElseThrow().brojTestova());
            assertEquals(drugiPredmet, svi.stream().filter(z -> z.id() == drugi).findFirst().orElseThrow().predmetId());
        } finally {
            zadaci.obrisi(drugi);
            jdbc.update("delete from predmeti where id = ?", drugiPredmet);
        }
    }

    @Test
    void izmenaZadatkaNeDiraTestIArhivira() {
        OnlineTest t = napravi(BezPecata.PRIMI_SA_OZNAKOM, true);
        String pocetni = putanjaPocetnog(zadatak);
        assertNull(t.fajl().zadatakIzmenjen());
        zadaci.zameniPocetni(zadatak, dokument(ProbniTest.resenje()));
        assertTrue(Files.exists(disk(pocetni)), "prepis testa i dalje koristi stari fajl");
        assertNotNull(online.online(t.testId()).fajl().zadatakIzmenjen());
        zadaci.obrisi(zadatak);
        assertTrue(zadaci.detalji(zadatak).arhiviran());
        greska(400, "Zadatak je arhiviran.", () -> napravi(BezPecata.ODBIJ, true));
        testService.obrisi(t.testId());
        testovi.clear();
        assertFalse(Files.exists(disk(pocetni)), "sa testom odlazi i početni fajl koji više niko ne koristi");
    }

    // ---------------------------------------------------------------- tok

    @Test
    void tokOdPreuzimanjaDoPolaganja() {
        OnlineTest t = napravi(BezPecata.PRIMI_SA_OZNAKOM, true);
        long id = t.testId();
        assertEquals(100, t.maxPoena());
        assertEquals(10, t.fajl().zahtevi().size());
        greska(409, OnlineTestService.BEZ_BANKE, () -> online.izvuci(id, new IzvuciCmd(1L, null, null, null, null, null)));
        greska(409, OnlineTestService.BEZ_BANKE, () -> rezultati.odgovori(id));

        // ni ranije: pre „Pokreni” nema ni uputstva ni fajla
        online.otvoriUlaz(id, new OtvoriUlazCmd(false));
        assertNull(polaganje.ulaz(ana, uA, id, new UlazCmd(null, false), "1.1.1.1").fajl());
        greska(409, PolaganjeOnlineTesta.NIJE_U_TOKU, () -> fajlPolaganje.pocetni(ana, uA, id));
        online.pokreni(id);
        greska(409, PolaganjeOnlineTesta.NIJE_U_TOKU, () -> fajlPolaganje.pocetni(bora, uB, id));
        FajlPolaganja radi = polaganje.stanje(ana, uA, id).fajl();
        assertEquals(10, radi.zahtevi().size());
        assertNull(radi.preuzet());

        FajlDokument preuzet = fajlPolaganje.pocetni(ana, uA, id);
        assertTrue(preuzet.naziv().matches("[A-Za-z0-9._-]+\\.docx"), preuzet.naziv());
        assertArrayEquals(preuzet.sadrzaj(), fajlPolaganje.pocetni(ana, uA, id).sadrzaj(), "ponovno preuzimanje daje isti fajl");
        List<String> redovi = DocxCitac.procitaj(preuzet.sadrzaj()).pasusi().stream().map(DocxDokument.Pasus::tekst).toList();
        assertTrue(redovi.stream().anyMatch(x -> x.matches("Subotica, " + LocalDate.now().getDayOfMonth() + "\\. \\p{L}+ " + LocalDate.now().getYear() + "\\.")), "datum testa na naslovnoj");
        assertTrue(redovi.stream().noneMatch(x -> x.contains(DocxDatum.OZNAKA)));
        assertEquals(Set.of(pecat(id, ana)), DocxCitac.procitaj(preuzet.sadrzaj()).pecati());
        greska(409, PolaganjeOnlineTesta.DRUGI_UREDJAJ, () -> fajlPolaganje.pocetni(ana, uB, id));

        greska(409, PolaganjeOnlineTesta.PRVO_FAJL, () -> polaganje.predaj(ana, uA, id));
        otpremi(ana, uA, id, preuzet.sadrzaj());
        FajlPolaganja posle = otpremi(ana, uA, id, resenje(id, ana));
        assertNotNull(posle.docx());
        assertNotNull(posle.docx().izmenjenKodStudenta());
        assertNull(posle.pdf());
        StudentKonzole red = red(online.konzola(id), ana);
        assertEquals(2, red.fajl().brojOtpremanja());
        assertEquals(PecatStanje.SVOJ, red.fajl().pecat());
        assertFalse(red.fajl().pokusajTudjeg());

        PolaganjeStudenta predato = polaganje.predaj(ana, uA, id);
        assertTrue(predato.rezultatDostupan());
        assertNull(predato.fajl());
        greska(409, PolaganjeOnlineTesta.PREDAT, () -> otpremi(ana, uA, id, preuzet.sadrzaj()));
        RezultatTestaStudenta r = polaganje.rezultat(ana, id);
        assertEquals(100, r.poeni());
        assertTrue(r.privremeno());
        assertEquals(10, r.fajl().zahtevi().size());
        assertEquals(100, poeni(id, ana));
        Long fajlId = r.fajl().fajlovi().get(0).id();
        assertArrayEquals(resenje(id, ana), fajlPolaganje.predati(ana, id, fajlId).sadrzaj());
        greska(404, NEMA, () -> fajlPolaganje.predati(bora, id, fajlId));
        String telo = json.writeValueAsString(r);
        for (String kljuc : List.of("pecat", "tezina", "putanja")) assertFalse(telo.toLowerCase().contains(kljuc), kljuc);

        PrimerakFajlTesta p = pregled.primerak(id, primerak(id, ana));
        assertEquals(2, p.fajlovi().size());
        assertEquals(1, p.fajlovi().stream().filter(PrimerakFajlTesta.Fajl::vazeci).count());
        assertNotNull(p.metapodaci());
        assertArrayEquals(resenje(id, ana), pregled.fajl(id, p.primerakId(), fajlId).sadrzaj());
        greska(404, "Fajl ne postoji.", () -> pregled.fajl(id, primerak(id, bora), fajlId));

        // zatvaranje smene: ko je ušao, a nije otpremio, ima 0 poena i red u polaganjima
        online.vrati(id, primerak(id, ana));
        assertTrue(polaganja.findByTestIdAndStudentId(id, ana).isEmpty());
        polaganje.ulaz(ceca, uC, id, new UlazCmd(null, false), "1.1.1.1");
        online.zavrsi(id);
        assertEquals(100, poeni(id, ana));
        assertEquals(0, poeni(id, ceca));
        assertTrue(pregled.primerak(id, primerak(id, ceca)).zahtevi().stream()
                .allMatch(z -> z.stanje() == StanjeZahteva.NEMA_FAJLA && z.stavke().get(0).nadjeno().equals("Fajl nije predat.")));
        testService.zavrsiEvidentiranje(id);

        Path folder = disk("test-fajlovi/" + id);
        assertTrue(Files.exists(folder));
        testService.obrisi(id);
        testovi.clear();
        assertFalse(Files.exists(folder));
    }

    @Test
    void istekPredajePoslednjiFajl() {
        long id = uToku(BezPecata.PRIMI_SA_OZNAKOM, true, ana, bora);
        fajlPolaganje.pocetni(ana, uA, id);
        otpremi(ana, uA, id, resenje(id, ana));
        jdbc.update("update test_smene set rok = ? where test_id = ?", LocalDateTime.now().minusSeconds(20), id);
        greska(409, PolaganjeOnlineTesta.ISTEKLO, () -> otpremi(ana, uA, id, ProbniTest.pocetni()));
        greska(409, PolaganjeOnlineTesta.ISTEKLO, () -> fajlPolaganje.pocetni(bora, uB, id));
        assertEquals(FazaTesta.PREDATO, polaganje.stanje(ana, uA, id).faza());
        assertEquals(100, poeni(id, ana));
        assertEquals(FazaTesta.PREDATO, polaganje.stanje(bora, uB, id).faza());
        assertEquals(0, poeni(id, bora));
    }

    @Test
    void nijePredatFajlSaGreskom() {
        long id = uToku(BezPecata.PRIMI_SA_OZNAKOM, true, ana);
        greska(400, "Fajl nije Word dokument (.docx).", () -> otpremi(ana, uA, id, "nije zip".getBytes(StandardCharsets.UTF_8)));
        greska(400, "Fajl nije PDF.", () -> otpremiPdf(id, "nije pdf"));
        jdbc.update("update test_fajl_definicije set trazi_pdf = false where test_id = ?", id);
        greska(400, "Ovaj test ne traži PDF.", () -> otpremiPdf(id, "%PDF-1.7 x"));
        assertEquals(0, jdbc.queryForObject("select count(*) from test_predati_fajlovi where primerak_id = ?", Integer.class, primerak(id, ana)));
    }

    @Test
    void pdfUzDocx() {
        long id = uToku(BezPecata.PRIMI_SA_OZNAKOM, true, ana);
        FajlPolaganja f = otpremiPdf(id, "%PDF-1.7 x");
        assertNotNull(f.pdf());
        assertNull(f.docx());
        greska(409, PolaganjeOnlineTesta.PRVO_FAJL, () -> polaganje.predaj(ana, uA, id));
        otpremi(ana, uA, id, ProbniTest.pocetni());
        polaganje.predaj(ana, uA, id);
        assertEquals(List.of(VrstaFajla.DOCX, VrstaFajla.PDF), polaganje.rezultat(ana, id).fajl().fajlovi().stream()
                .map(RezultatFajlTesta.PredatFajl::vrsta).toList());
    }

    // ---------------------------------------------------------------- pečat

    @Test
    void tudjFajlSeOdbijaIOstajeUDnevniku() {
        long id = uToku(BezPecata.PRIMI_SA_OZNAKOM, true, ana, bora);
        byte[] anin = fajlPolaganje.pocetni(ana, uA, id).sadrzaj();
        fajlPolaganje.pocetni(bora, uB, id);
        greska(409, OtpremanjeFajla.TUDJI, () -> otpremi(bora, uB, id, anin));
        KonzolaTesta k = online.konzola(id);
        razmena(red(k, bora).fajl(), true, false);
        razmena(red(k, ana).fajl(), false, true);
        razmena(red(k, ceca).fajl(), false, false);
        assertEquals(0, red(k, bora).fajl().brojOtpremanja());
        PrimerakFajlTesta borin = pregled.primerak(id, primerak(id, bora)), anino = pregled.primerak(id, primerak(id, ana));
        assertTrue(borin.otpremioTudji() && !borin.njegovFajlKodDrugog());
        assertTrue(!anino.otpremioTudji() && anino.njegovFajlKodDrugog());
        assertEquals(List.of("OTPREMIO_NJEGOV " + ana), veze(borin));
        assertEquals(List.of("ON_OTPREMIO_MOJ " + bora), veze(anino));
        JsonNode veza = json.valueToTree(borin).get("pecatTudji").get(0);
        assertEquals(ana, veza.get("id").asLong(), "polja studenta su u istom objektu sa smerom");
        assertEquals("OTPREMIO_NJEGOV", veza.get("smer").asString());
        JsonNode redovi = json.valueToTree(pregled.pregled(id)).get("studenti");
        for (JsonNode r : redovi) {
            long s = r.get("student").get("id").asLong();
            assertEquals(s == bora, r.get("otpremioTudji").asBoolean());
            assertEquals(s == ana, r.get("njegovFajlKodDrugog").asBoolean());
            assertEquals(s != ceca, r.get("pokusajTudjeg").asBoolean(), "staro polje ostaje dok front ne pređe");
        }

        // nastavnik umesto studenta: prima se, ali se vidi čiji je
        fajlTest.otpremi(id, primerak(id, bora), dokument(anin));
        assertEquals(PecatStanje.MESANO, red(online.konzola(id), bora).fajl().pecat());
        assertEquals(List.of("OTPREMIO_NJEGOV " + ana), veze(pregled.primerak(id, primerak(id, bora))), "isti vlasnik se ne ponavlja");
    }

    @Test
    void pecatUPrimljenomFajluIFajlSaSvogDrugogTesta() {
        long prvi = uToku(BezPecata.PRIMI_SA_OZNAKOM, true, ana);
        byte[] stari = fajlPolaganje.pocetni(ana, uA, prvi).sadrzaj();
        online.zavrsi(prvi);
        long id = uToku(BezPecata.PRIMI_SA_OZNAKOM, true, ana, bora);
        fajlPolaganje.pocetni(bora, uB, id);
        greska(409, OtpremanjeFajla.TUDJI, () -> otpremi(ana, uA, id, stari));
        razmena(red(online.konzola(id), ana).fajl(), false, false);

        // bez odbijenog pokušaja: vlasnik se nalazi po pečatu iz primljenog fajla
        fajlTest.otpremi(id, primerak(id, ceca), dokument(fajlPolaganje.pocetni(bora, uB, id).sadrzaj()));
        KonzolaTesta k = online.konzola(id);
        razmena(red(k, ceca).fajl(), true, false);
        razmena(red(k, bora).fajl(), false, true);
    }

    private static void razmena(FajlStudentaKonzole f, boolean otpremioTudji, boolean njegovKodDrugog) {
        assertEquals(List.of(otpremioTudji, njegovKodDrugog), List.of(f.otpremioTudji(), f.njegovFajlKodDrugog()));
    }

    private static List<String> veze(PrimerakFajlTesta p) {
        return p.pecatTudji().stream().map(v -> v.smer() + " " + v.student().id()).toList();
    }

    @Test
    void fajlBezPecata() {
        long id = uToku(BezPecata.ODBIJ, true, ana);
        greska(409, OtpremanjeFajla.BEZ_PECATA, () -> otpremi(ana, uA, id, ProbniTest.resenje()));
        fajlTest.dozvoliBezPecata(id, primerak(id, ana), new BezPecataCmd(true));
        otpremi(ana, uA, id, ProbniTest.resenje());
        assertEquals(PecatStanje.BEZ_PECATA, red(online.konzola(id), ana).fajl().pecat());
        fajlTest.dozvoliBezPecata(id, primerak(id, ana), new BezPecataCmd(false));
        greska(409, OtpremanjeFajla.BEZ_PECATA, () -> otpremi(ana, uA, id, ProbniTest.resenje()));
        assertEquals(BezPecata.PRIMI_SA_OZNAKOM,
                fajlTest.podesavanja(id, new PodesavanjaFajlTestaCmd(BezPecata.PRIMI_SA_OZNAKOM)).fajl().bezPecata());
        otpremi(ana, uA, id, ProbniTest.resenje());
    }

    // ---------------------------------------------------------------- pregled

    @Test
    void rucniPoeniIZalbe() {
        long id = predatPocetni(ana);
        long pid = primerak(id, ana);
        double pre = poeni(id, ana);
        double prvi = pregled.primerak(id, pid).zahtevi().get(0).poeni();

        greska(400, null, () -> fajlPolaganje.zalba(ana, id, 1, new PodnesiZalbuCmd("kratko")));
        greska(404, NEMA, () -> fajlPolaganje.zalba(ana, id, 99, new PodnesiZalbuCmd(ZALBA)));
        RezultatFajlTesta r = fajlPolaganje.zalba(ana, id, 1, new PodnesiZalbuCmd(ZALBA)).fajl();
        assertEquals(StanjeZalbe.PODNETA, r.zahtevi().get(0).zalba().stanje());
        assertFalse(r.zahtevi().get(0).mozeZalba());
        assertTrue(r.zahtevi().get(1).mozeZalba());
        greska(409, PolaganjeFajlTesta.ZALBA_POSTOJI, () -> fajlPolaganje.zalba(ana, id, 1, new PodnesiZalbuCmd(ZALBA)));
        fajlPolaganje.zalba(ana, id, 2, new PodnesiZalbuCmd(ZALBA));
        assertEquals(2, pregled.pregled(id).zalbeOtvorene());

        online.zavrsi(id);
        greska(409, "Ima 2 nerešene žalbe.", () -> testService.zavrsiEvidentiranje(id));
        long z1 = pregled.primerak(id, pid).zahtevi().get(0).zalba().id();
        long z2 = pregled.primerak(id, pid).zahtevi().get(1).zalba().id();
        greska(400, "Usvojena žalba mora da donese više poena.",
                () -> pregled.odgovoriNaZalbu(id, z1, new OdgovorNaZalbuCmd(StanjeZalbe.USVOJENA, null, prvi)));
        PrimerakFajlTesta p = pregled.odgovoriNaZalbu(id, z1, new OdgovorNaZalbuCmd(StanjeZalbe.USVOJENA, "U pravu si.", prvi + 0.25));
        assertEquals(prvi + 0.25, p.zahtevi().get(0).zalba().poeniPosle(), 1e-9);
        assertEquals(pre + 0.25, p.poeni(), 1e-9);
        assertEquals(pre + 0.25, poeni(id, ana), 1e-9);
        greska(409, "Žalba je već rešena.", () -> pregled.odgovoriNaZalbu(id, z1, new OdgovorNaZalbuCmd(StanjeZalbe.ODBIJENA, "Ne.", null)));
        greska(400, "Odbijena žalba traži odgovor.",
                () -> pregled.odgovoriNaZalbu(id, z2, new OdgovorNaZalbuCmd(StanjeZalbe.ODBIJENA, " ", null)));
        pregled.odgovoriNaZalbu(id, z2, new OdgovorNaZalbuCmd(StanjeZalbe.ODBIJENA, "Provera je tačna.", null));

        greska(400, null, () -> pregled.oceniRucno(id, pid, 3, new RucnaOcenaCmd(0.1, null)));
        greska(400, null, () -> pregled.oceniRucno(id, pid, 3, new RucnaOcenaCmd(1000.0, null)));
        greska(404, "Zahtev ne postoji.", () -> pregled.oceniRucno(id, pid, 99, new RucnaOcenaCmd(1.0, null)));
        double treci = p.zahtevi().get(2).poeni();
        pregled.oceniRucno(id, pid, 3, new RucnaOcenaCmd(5.0, "Dobro je."));
        assertEquals(pre + 0.25 - treci + 5, poeni(id, ana), 1e-9);
        assertEquals("Dobro je.", polaganje.rezultat(ana, id).fajl().zahtevi().get(2).napomena());
        pregled.oceniGrupu(id, 3, new GrupnaOcenaCmd(List.of(pid), 1.0, null));
        assertEquals(5.0, pregled.primerak(id, pid).zahtevi().get(2).rucniPoeni(), "grupa ne dira postojeće ručne poene");
        pregled.oceniRucno(id, pid, 3, new RucnaOcenaCmd(null, null));
        assertEquals(pre + 0.25, poeni(id, ana), 1e-9);

        testService.zavrsiEvidentiranje(id);
        greska(409, PolaganjeFajlTesta.ROK_ZALBE, () -> fajlPolaganje.zalba(ana, id, 4, new PodnesiZalbuCmd(ZALBA)));
    }

    @Test
    void neuspelaProveraCekaNastavnika() throws Exception {
        long id = uToku(BezPecata.PRIMI_SA_OZNAKOM, true, ana);
        fajlPolaganje.pocetni(ana, uA, id);
        otpremi(ana, uA, id, resenje(id, ana));
        Files.delete(disk(jdbc.queryForObject("select putanja from test_predati_fajlovi where primerak_id = ?", String.class, primerak(id, ana))));
        assertEquals(FazaTesta.PREDATO, polaganje.predaj(ana, uA, id).faza(), "greška pregleda ne poništava predaju");
        RezultatTestaStudenta r = polaganje.rezultat(ana, id);
        assertEquals(100, r.cekaPregled());
        assertNull(r.fajl().zahtevi().get(0).poeni());
        assertTrue(redPregleda(id, ana).nepotpuno());
        for (int rb = 1; rb <= 10; rb++) pregled.oceniRucno(id, primerak(id, ana), rb, new RucnaOcenaCmd(1.0, null));
        assertFalse(redPregleda(id, ana).nepotpuno(), "ručni poeni popunjavaju zbir");
        assertTrue(redPregleda(id, ana).privremeno());
        for (int rb = 1; rb <= 10; rb++) pregled.oceniRucno(id, primerak(id, ana), rb, new RucnaOcenaCmd(null, null));
        online.zavrsi(id);
        assertFalse(redPregleda(id, bora).nepotpuno(), "nepredat rad nije nepotpun");
        greska(409, OnlineTestPravila.GRESKA_BEZ_POENA, () -> testService.zavrsiEvidentiranje(id));
        // nastavnik otprema umesto studenta: predat primerak se odmah pregleda
        fajlTest.otpremi(id, primerak(id, ana), dokument(resenje(id, ana)));
        assertEquals(100, poeni(id, ana));
        assertFalse(redPregleda(id, ana).nepotpuno());
        testService.zavrsiEvidentiranje(id);
    }

    private PregledFajlTesta.Red redPregleda(long id, long student) {
        return pregled.pregled(id).studenti().stream().filter(r -> r.student().id() == student).findFirst().orElseThrow();
    }

    @Test
    void nastavnikPredajeUmestoStudentaKojiNijeUsao() {
        long id = uToku(BezPecata.ODBIJ, true, ana);
        online.zavrsi(id);
        fajlTest.otpremi(id, primerak(id, bora), dokument(ProbniTest.resenje()));
        assertEquals(100, poeni(id, bora));
    }

    @Test
    void zbirPoenaJeNaDveDecimale() {
        long id = predatPocetni(ana);
        long pid = primerak(id, ana);
        jdbc.update("update test_primerak_zahtevi set poeni = rb / 10, udeo = rb / 100, rucni_poeni = null where primerak_id = ? and rb in (1, 2)", pid);
        jdbc.update("update test_primerak_zahtevi set poeni = 0, udeo = 0 where primerak_id = ? and rb > 3", pid);
        pregled.oceniRucno(id, pid, 3, new RucnaOcenaCmd(0.0, "ručno"));
        assertEquals(0.3, poeni(id, ana));
        assertEquals(0.3, pregled.primerak(id, pid).poeni());
    }

    @Test
    void oceniPonovo() {
        long id = predatPocetni(ana);
        long pid = primerak(id, ana);
        pregled.oceniRucno(id, pid, 2, new RucnaOcenaCmd(7.5, "ručno"));
        fajlPolaganje.zalba(ana, id, 1, new PodnesiZalbuCmd(ZALBA));
        double pre = poeni(id, ana);
        PreocenaFajlTesta ista = pregled.oceniPonovo(id, new OceniPonovoCmd(false, false));
        assertTrue(ista.primenjeno());
        assertEquals(0, ista.zahteva());
        assertEquals(pre, poeni(id, ana));

        // u bazi pokvaren automatski rezultat: proba javlja razliku i ne upisuje, primena vraća
        jdbc.update("update test_primerak_zahtevi set poeni = 0, udeo = 0 where primerak_id = ?", pid);
        PreocenaFajlTesta proba = pregled.oceniPonovo(id, new OceniPonovoCmd(true, false));
        assertFalse(proba.primenjeno());
        assertEquals(1, proba.studenata());
        assertEquals(pre - 7.5, proba.poenaVise(), 1e-9);
        assertEquals(0, proba.poenaManje());
        assertTrue(proba.promene().stream().noneMatch(x -> x.rb() == 2), "zahtev sa ručnim poenima ne menja zbir");
        assertEquals(0.0, pregled.primerak(id, pid).zahtevi().get(0).poeni());
        pregled.oceniPonovo(id, new OceniPonovoCmd(false, false));
        assertEquals(pre, poeni(id, ana));
        PrimerakFajlTesta p = pregled.primerak(id, pid);
        assertEquals("ručno", p.zahtevi().get(1).napomena());
        assertNotNull(p.zahtevi().get(0).zalba());

        // pravila iz izmenjenog zadatka: dupli poeni za prvi zahtev
        DefinicijaZadatka d = ProbniTest.definicija();
        List<Zahtev> zahtevi = new ArrayList<>(d.zahtevi());
        Zahtev z = zahtevi.get(0);
        zahtevi.set(0, new Zahtev(z.rb(), "Nov naziv", z.opis(), z.poeni() * 2, z.zvezdica(), z.provera(), z.parametri(), z.delovi()));
        izmeniZadatak(d, zahtevi);
        PreocenaFajlTesta nova = pregled.oceniPonovo(id, new OceniPonovoCmd(true, true));
        assertTrue(nova.pravilaIzZadatka());
        assertEquals(100, online.online(id).maxPoena(), "proba ne menja test");
        pregled.oceniPonovo(id, new OceniPonovoCmd(false, true));
        OnlineTest t = online.online(id);
        assertEquals((int) (100 + z.poeni()), t.maxPoena());
        assertEquals("Nov naziv", t.fajl().zahtevi().get(0).naziv());
        assertNull(t.fajl().zadatakIzmenjen());

        izmeniZadatak(d, zahtevi.subList(0, 8));
        greska(409, "Zadatak ima drugačije zahteve. Napravi nov test.", () -> pregled.oceniPonovo(id, new OceniPonovoCmd(true, true)));
    }

    // ---------------------------------------------------------------- šta student vidi

    @Test
    void prikazPoPodesavanjima() {
        long id = predatPocetni(ana);
        online.podesavanja(id, new PodesavanjaTestaCmd(null, true, PrikazPoena.NA_OBJAVI, true));
        assertFalse(polaganje.stanje(ana, uA, id).rezultatDostupan());
        greska(404, NEMA, () -> polaganje.rezultat(ana, id));
        online.identitet(id, primerak(id, ana), new IdentitetCmd(true, null));
        assertTrue(polaganje.stanje(ana, uA, id).rezultatDostupan());
        RezultatTestaStudenta r = polaganje.rezultat(ana, id);
        assertNull(r.poeni());
        assertEquals(1, r.fajl().fajlovi().size());
        assertEquals(List.of(), r.fajl().zahtevi());
        greska(404, NEMA, () -> fajlPolaganje.zalba(ana, id, 1, new PodnesiZalbuCmd(ZALBA)));
        greska(404, NEMA, () -> polaganje.rezultatiPredmeta(ana, predmet));   // zbir se ne vidi ni u spisku
        online.podesavanja(id, new PodesavanjaTestaCmd(null, null, PrikazPoena.ODMAH, false));
        r = polaganje.rezultat(ana, id);
        assertNotNull(r.poeni());
        assertEquals(List.of(), r.fajl().zahtevi());
    }

    @Test
    void mcpCitaTestSaFajlom() {
        long id = predatPocetni(ana);
        for (DeoOnlineTesta deo : DeoOnlineTesta.values()) {
            if (deo == DeoOnlineTesta.ODGOVORI) {
                greska(409, OnlineTestService.BEZ_BANKE, () -> mcp.onlineTest(id, deo, null, null, null, 1));
            } else {
                assertNotNull(mcp.onlineTest(id, deo, primerak(id, ana), null, null, 1), deo.name());
            }
        }
    }

    // ---------------------------------------------------------------- HTTP

    @Test
    void krozHttp() throws Exception {
        long id = uToku(BezPecata.PRIMI_SA_OZNAKOM, true);
        String token = UUID.randomUUID().toString().replace("-", "");
        long uredjaj = uredjaj(ana, token);
        polaganje.ulaz(ana, uredjaj, id, new UlazCmd(null, false), "1.1.1.1");
        Cookie c = new Cookie(Kolacici.STUDENT, token);
        String adresa = "/public/nalog/testovi/" + id + "/fajl";
        byte[] fajl = mvc.perform(get(adresa + "/pocetni").cookie(c)).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, org.hamcrest.Matchers.startsWith("attachment;")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn().getResponse().getContentAsByteArray();
        mvc.perform(multipart(adresa).file(new MockMultipartFile("fajl", "C:\\rad.docx", null, fajl)).param("vrsta", "DOCX")
                        .param("izmenjen", "1766300000000").cookie(c).header(HttpHeaders.ORIGIN, PrijavaTestUtil.ORIGIN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.docx.naziv").value("rad.docx"));
        mvc.perform(multipart(adresa).file(new MockMultipartFile("fajl", "rad.docx", null, fajl)).param("vrsta", "XLSX")
                .cookie(c).header(HttpHeaders.ORIGIN, PrijavaTestUtil.ORIGIN)).andExpect(status().isBadRequest());
        mvc.perform(get("/fajl-zadaci").param("predmetId", "" + predmet).cookie(c)).andExpect(status().isForbidden());
        JsonNode stanje = json.readTree(mvc.perform(get("/public/nalog/testovi/" + id).cookie(c)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(0, stanje.get("zadaci").size());
        assertEquals(10 * 1024 * 1024, stanje.get("fajl").get("maxVelicina").asLong());
        assertFalse(stanje.toString().contains("provera"), "student ne vidi po kojim se parametrima ocenjuje");
    }

    // ---------------------------------------------------------------- pomoćno

    private OnlineTest napravi(BezPecata bezPecata, boolean netacni) {
        OnlineTest t = fajlTest.kreiraj(new NoviFajlTestCmd(zadatak, grupa, predmet, tip, LocalDate.now(), null, List.of(ana, bora, ceca),
                null, false, false, PrikazPoena.ODMAH, netacni, bezPecata));
        testovi.add(t.testId());
        return t;
    }

    private long uToku(BezPecata bezPecata, boolean netacni, Long... usli) {
        long id = napravi(bezPecata, netacni).testId();
        online.otvoriUlaz(id, new OtvoriUlazCmd(false));
        for (Long s : usli) polaganje.ulaz(s, s == ana ? uA : s == bora ? uB : uC, id, new UlazCmd(null, false), "1.1.1.1");
        online.pokreni(id);
        return id;
    }

    private long predatPocetni(long student) {
        long id = uToku(BezPecata.PRIMI_SA_OZNAKOM, true, student);
        otpremi(student, uA, id, fajlPolaganje.pocetni(student, uA, id).sadrzaj());
        polaganje.predaj(student, uA, id);
        return id;
    }

    private void izmeniZadatak(DefinicijaZadatka d, List<Zahtev> zahtevi) {
        zadaci.izmeni(zadatak, json.writeValueAsBytes(new DefinicijaZadatka(d.naziv(), d.trajanjeMin(), d.traziPdf(), d.uputstvo(),
                d.sidra(), zahtevi)), null);
    }

    private FajlPolaganja otpremi(long student, long uredjaj, long test, byte[] fajl) {
        return fajlPolaganje.otpremi(student, uredjaj, test, VrstaFajla.DOCX, dokument(fajl), 1_766_300_000_000L);
    }

    private FajlPolaganja otpremiPdf(long test, String sadrzaj) {
        return fajlPolaganje.otpremi(ana, uA, test, VrstaFajla.PDF, new FajlDokument("rad.pdf", sadrzaj.getBytes(StandardCharsets.UTF_8)), null);
    }

    private byte[] resenje(long test, long student) {
        return DocxPecat.upisi(ProbniTest.resenje(), pecat(test, student));
    }

    private String pecat(long test, long student) {
        return jdbc.queryForObject("select pecat from test_primerci where test_id = ? and student_id = ?", String.class, test, student);
    }

    private long primerak(long test, long student) {
        return jdbc.queryForObject("select id from test_primerci where test_id = ? and student_id = ?", Long.class, test, student);
    }

    private double poeni(long test, long student) {
        return polaganja.findByTestIdAndStudentId(test, student).orElseThrow().getOstvareniPoeni();
    }

    private String putanjaPocetnog(long id) {
        return jdbc.queryForObject("select pocetni_putanja from fajl_zadaci where id = ?", String.class, id);
    }

    private Path disk(String relativna) {
        return Path.of(mediji).resolve(relativna);
    }

    private static StudentKonzole red(KonzolaTesta k, long student) {
        return k.studenti().stream().filter(s -> s.studentId() == student).findFirst().orElseThrow();
    }

    private static FajlDokument dokument(byte[] b) {
        return new FajlDokument("rad.docx", b);
    }

    private long student(String ime, String oznaka) {
        return insert("studenti", Map.of("ime", ime, "prezime", "Fajl" + oznaka, "godina", 2026, "indeks", "GD" + ime.charAt(0) + oznaka,
                "grupa_id", grupa));
    }

    private long uredjaj(long student, String token) {
        Map<String, Object> red = new HashMap<>(Map.of("student_id", student, "token_hes", TokenHash.od(token), "nacin", "KOD"));
        red.put("prvi_ulaz", LocalDateTime.now());
        red.put("poslednji_ulaz", LocalDateTime.now());
        red.put("istice", LocalDateTime.now().plusDays(1));
        return insert("studentski_uredjaji", red);
    }

    private long insert(String tabela, Map<String, Object> red) {
        return new SimpleJdbcInsert(jdbc).withTableName(tabela).usingColumns(red.keySet().toArray(String[]::new))
                .usingGeneratedKeyColumns("id").executeAndReturnKey(red).longValue();
    }

    private static void greska(int kod, String poruka, Executable poziv) {
        SystemException e = assertThrows(SystemException.class, poziv);
        assertEquals(kod, e.getCode(), e.getMessage());
        if (poruka != null) assertEquals(poruka, e.getMessage());
    }
}
