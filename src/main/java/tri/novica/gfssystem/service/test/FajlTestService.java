package tri.novica.gfssystem.service.test;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.dto.fajltest.*;
import tri.novica.gfssystem.dto.test.online.KonzolaTesta;
import tri.novica.gfssystem.dto.test.online.OnlineTest;
import tri.novica.gfssystem.dto.test.online.StanjeOnline;
import tri.novica.gfssystem.entity.*;
import tri.novica.gfssystem.entity.fajltest.BezPecata;
import tri.novica.gfssystem.entity.fajltest.FajlZadatak;
import tri.novica.gfssystem.entity.fajltest.TestFajlDefinicija;
import tri.novica.gfssystem.entity.test.*;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.GrupaRepository;
import tri.novica.gfssystem.repository.TestRepository;
import tri.novica.gfssystem.repository.TipTestaRepository;
import tri.novica.gfssystem.repository.fajltest.FajlZadatakRepository;
import tri.novica.gfssystem.repository.fajltest.PredatiFajlRepository;
import tri.novica.gfssystem.repository.fajltest.TestFajlDefinicijaRepository;
import tri.novica.gfssystem.repository.test.TestPrimerakRepository;
import tri.novica.gfssystem.repository.test.TestSmenaRepository;
import tri.novica.gfssystem.service.TestService;
import tri.novica.gfssystem.service.fajltest.DefinicijaJson;
import tri.novica.gfssystem.service.fajltest.FajlDokument;
import tri.novica.gfssystem.service.fajltest.OtpremanjeFajla;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Test sa fajlom za nastavnika: pravljenje i ono što online test nema (spec 8.2 i 8.3). Tok smene, konzola i studenti idu kroz
 * {@link OnlineTestService}. Redosled ključeva je isti: test, pa primerak.
 */
@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class FajlTestService {

    public static final String NIJE_FAJL = "Test nije sa fajlom.";

    private final OnlineTestService online;
    private final OcenjivanjeOnlineTesta ocenjivanje;
    private final OtpremanjeFajla otpremanje;
    private final TestRepository testRepository;
    private final GrupaRepository grupaRepository;
    private final TipTestaRepository tipTestaRepository;
    private final TestSmenaRepository smenaRepository;
    private final TestPrimerakRepository primerakRepository;
    private final FajlZadatakRepository zadatakRepository;
    private final TestFajlDefinicijaRepository definicijaRepository;
    private final PredatiFajlRepository predatiRepository;
    private final TestService testovi;
    private final Clock clock;

    public OnlineTest kreiraj(NoviFajlTestCmd cmd) {
        if (cmd == null || cmd.fajlZadatakId() == null) throw OnlineTestService.bad("Zadatak je obavezan.");
        if (cmd.grupaId() == null) throw OnlineTestService.bad("Grupa je obavezna.");
        if (cmd.tipTestaId() == null) throw OnlineTestService.bad("Tip testa je obavezan.");
        if (cmd.datum() == null) throw OnlineTestService.bad("Datum je obavezan.");
        // pod ključem: početni fajl ne sme da bude zamenjen i obrisan dok se prepisuje
        FajlZadatak z = zadatakRepository.findByIdForUpdate(cmd.fajlZadatakId())
                .orElseThrow(() -> new SystemException("Zadatak ne postoji.", HttpStatus.NOT_FOUND));
        if (z.isArhiviran()) throw OnlineTestService.bad("Zadatak je arhiviran.");
        Grupa grupa = grupaRepository.findById(cmd.grupaId())
                .orElseThrow(() -> new SystemException("Grupa ne postoji! ID = " + cmd.grupaId(), HttpStatus.NOT_FOUND));
        TipTesta tip = tipTestaRepository.findById(cmd.tipTestaId())
                .orElseThrow(() -> new SystemException("Tip testa ne postoji! ID = " + cmd.tipTestaId(), HttpStatus.NOT_FOUND));
        if (cmd.predmetId() != null && !cmd.predmetId().equals(z.getPredmetId())) throw OnlineTestService.bad("Zadatak ne pripada predmetu.");
        if (!tip.getPredmet().getId().equals(z.getPredmetId())) throw OnlineTestService.bad("Tip testa ne pripada predmetu zadatka.");
        if (!Boolean.TRUE.equals(tip.getAktivan())) throw OnlineTestService.bad("Tip testa nije aktivan!");
        int trajanje = cmd.trajanjeMin() == null ? z.getTrajanjeMin() : cmd.trajanjeMin();
        if (trajanje < 5 || trajanje > 300) throw OnlineTestService.bad("Trajanje mora biti od 5 do 300 minuta.");
        List<Student> studenti = online.studenti(grupa, cmd.studentIds());
        int max = (int) DefinicijaJson.zbir(DefinicijaJson.zahtevi(z.getZahtevi()));
        if (cmd.pragProlaza() != null && (cmd.pragProlaza() < 0 || cmd.pragProlaza() > max)) {
            throw OnlineTestService.bad("Prag prolaza mora biti između 0 i maksimalnog broja poena.");
        }

        Test t = new Test();
        t.setPredmet(tip.getPredmet());
        t.setGrupa(grupa);
        t.setTipTesta(tip);
        t.setDatum(cmd.datum());
        t.setMaxPoena(max);
        t.setPragProlaza(cmd.pragProlaza());
        t.setPregledan(false);
        t.setNacin(NacinTesta.ONLINE);
        t.setFajlZadatakId(z.getId());
        t.setRezim(RezimTesta.POJEDINACNO);
        t.setTrajanjeMin(trajanje);
        t.setSamoRacunar(cmd.samoRacunar() == null || cmd.samoRacunar());
        t.setPotvrdaIdentiteta(cmd.potvrdaIdentiteta() == null || cmd.potvrdaIdentiteta());
        t.setPrikazPoena(cmd.prikazPoena() == null ? PrikazPoena.ODMAH : cmd.prikazPoena());
        t.setPrikazNetacnih(cmd.prikazNetacnih() == null || cmd.prikazNetacnih());
        t.setGrupe(new LinkedHashSet<>());
        Test test = testRepository.saveAndFlush(t);

        TestFajlDefinicija d = new TestFajlDefinicija();
        d.setTestId(test.getId());
        prepisiPravila(z, d, LocalDateTime.now(clock));
        prepisiPocetni(z, d);
        d.setBezPecata(cmd.bezPecata() == null ? BezPecata.PRIMI_SA_OZNAKOM : cmd.bezPecata());
        definicijaRepository.save(d);

        TestSmena smena = new TestSmena();
        smena.setTestId(test.getId());
        smena.setRb(1);
        smena = smenaRepository.save(smena);
        for (Student s : studenti) {
            TestPrimerak p = new TestPrimerak();
            p.setTestId(test.getId());
            p.setStudent(s);
            p.setSmenaId(smena.getId());
            primerakRepository.save(p);
        }
        primerakRepository.flush();
        log.info("Test sa fajlom napravljen: id={}, zadatak={}, studenata={}", test.getId(), z.getId(), studenti.size());
        return online.online(test);
    }

    /**
     * {@link #kreiraj}, ali 409 kad već postoji test istog zadatka, grupe i datuma: ponovljen poziv ne pravi duplikat. Provera ide
     * tek pod ključem zadatka, pa važi i za dva istovremena poziva.
     */
    public OnlineTest kreirajAkoNePostoji(NoviFajlTestCmd cmd) {
        if (cmd.fajlZadatakId() != null) zadatakRepository.findByIdForUpdate(cmd.fajlZadatakId());
        testRepository.findByFajlZadatakIdAndGrupaIdAndDatumOrderById(cmd.fajlZadatakId(), cmd.grupaId(), cmd.datum()).stream().findFirst()
                .ifPresent(t -> {
                    throw OnlineTestService.conflict("Test sa ovim zadatkom za tu grupu i datum već postoji (id " + t.getId() + ").");
                });
        return kreiraj(cmd);
    }

    /** Briše test sa fajlom dok niko nije ušao ni predao fajl; završen test ovde ne može da se obriše. */
    public void obrisiNepocet(Long testId) {
        Test test = zakljucaj(testId);
        if (StanjeTesta.stanje(online.smena(test)) != StanjeOnline.PRIPREMA) throw OnlineTestService.conflict(OnlineTestService.SAMO_PRIPREMA);
        if (!predatiRepository.zaTest(testId).isEmpty()) throw OnlineTestService.conflict("Na testu već ima predatih fajlova; briše se samo u aplikaciji.");
        testovi.obrisi(testId);
        log.info("Test sa fajlom obrisan u pripremi: id={}", testId);
    }

    public OnlineTest podesavanja(Long testId, PodesavanjaFajlTestaCmd cmd) {
        if (cmd == null || cmd.bezPecata() == null) throw OnlineTestService.bad("Polje bezPecata je obavezno.");
        Test test = zakljucaj(testId);
        TestFajlDefinicija d = definicijaRepository.findById(testId).orElseThrow();
        d.setBezPecata(cmd.bezPecata());
        definicijaRepository.save(d);
        return online.online(test);
    }

    public KonzolaTesta dozvoliBezPecata(Long testId, Long primerakId, BezPecataCmd cmd) {
        if (cmd == null || cmd.dozvoljeno() == null) throw OnlineTestService.bad("Polje dozvoljeno je obavezno.");
        Test test = zakljucaj(testId);
        TestPrimerak p = primerak(test, primerakId);
        p.setBezPecataDozvoljeno(cmd.dozvoljeno());
        primerakRepository.save(p);
        return online.konzola(test, online.smena(test));
    }

    /**
     * „Otpremi umesto studenta”: u svakom stanju osim poništenog. Predat primerak se odmah ponovo pregleda; kad je smena zatvorena,
     * a primerak nije predat (student nije ni ušao), otpremanje je i predaja, jer drugog trenutka za pregled nema.
     */
    public void otpremi(Long testId, Long primerakId, FajlDokument fajl) {
        Test test = zakljucaj(testId);
        TestSmena smena = online.smena(test);
        TestPrimerak p = primerak(test, primerakId);
        if (p.getStanje() == StanjePrimerka.PONISTEN) throw OnlineTestService.conflict("Primerak je poništen.");
        otpremanje.primiOdNastavnika(p, fajl);
        if (p.getStanje() == StanjePrimerka.PREDAT) {
            ocenjivanje.oceni(test, p, Map.of());
        } else if (smena.getZatvorena() != null) {
            online.predaj(test, p, NacinPredaje.NASTAVNIK, LocalDateTime.now(clock), Map.of());
        }
    }

    // ---------------------------------------------------------------- pomoćno

    /** Test sa fajlom pod ključem, sa obrađenim istekom. */
    Test zakljucaj(Long testId) {
        Test test = online.zakljucaj(testId);
        if (!test.isFajl()) throw OnlineTestService.conflict(NIJE_FAJL);
        online.obradiIstek(test, online.smena(test));
        return test;
    }

    TestPrimerak primerak(Test test, Long primerakId) {
        return primerakRepository.findByIdForUpdate(primerakId).filter(p -> p.getTestId().equals(test.getId()))
                .orElseThrow(() -> new SystemException(OnlineTestService.NEMA_PRIMERKA, HttpStatus.NOT_FOUND));
    }

    static void prepisiPravila(FajlZadatak z, TestFajlDefinicija d, LocalDateTime sada) {
        d.setNaziv(z.getNaziv());
        d.setUputstvo(z.getUputstvo());
        d.setZahtevi(z.getZahtevi());
        d.setSidra(z.getSidra());
        d.setTraziPdf(z.isTraziPdf());
        d.setPrepisano(sada);
    }

    static void prepisiPocetni(FajlZadatak z, TestFajlDefinicija d) {
        d.setPocetniNaziv(z.getPocetniNaziv());
        d.setPocetniPutanja(z.getPocetniPutanja());
        d.setPocetniSha256(z.getPocetniSha256());
        d.setPocetniVelicina(z.getPocetniVelicina());
    }
}
