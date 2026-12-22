package tri.novica.gfssystem.service.test;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.dto.fajltest.*;
import tri.novica.gfssystem.entity.Test;
import tri.novica.gfssystem.entity.fajltest.*;
import tri.novica.gfssystem.entity.test.StanjePrimerka;
import tri.novica.gfssystem.entity.test.TestPrimerak;
import tri.novica.gfssystem.entity.test.TestSmena;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.TestRepository;
import tri.novica.gfssystem.repository.fajltest.*;
import tri.novica.gfssystem.repository.test.TestPrimerakRepository;
import tri.novica.gfssystem.service.fajltest.*;
import tri.novica.gfssystem.service.fajltest.docx.DocxCitac;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Pregled testa sa fajlom (spec 8.4): tabela, rad studenta, ručni poeni, žalbe i „Oceni ponovo”. Svaka izmena drži ključ testa, pa
 * primerka, i odmah usklađuje zbir i polaganje.
 */
@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class PregledFajlTestaService {

    private final OnlineTestService online;
    private final FajlTestService fajlTest;
    private final OcenjivanjeOnlineTesta ocenjivanje;
    private final OcenjivanjeFajlTesta pregledFajla;
    private final PotvrdaIdentiteta potvrda;
    private final FajlTestPrikaz prikaz;
    private final FajlZadatakService zadatakService;
    private final SkladisteFajlova skladiste;
    private final TestRepository testRepository;
    private final TestPrimerakRepository primerakRepository;
    private final FajlZadatakRepository zadatakRepository;
    private final TestFajlDefinicijaRepository definicijaRepository;
    private final PredatiFajlRepository fajlRepository;
    private final PrimerakZahtevRepository zahtevRepository;
    private final TestZalbaRepository zalbaRepository;
    private final Clock clock;

    // ---------------------------------------------------------------- čitanje

    public PregledFajlTesta pregled(Long testId) {
        return pregled(fajlTest.zakljucaj(testId));
    }

    public PrimerakFajlTesta primerak(Long testId, Long primerakId) {
        Test test = fajlTest.zakljucaj(testId);
        return primerak(test, fajlTest.primerak(test, primerakId));
    }

    @Transactional(readOnly = true)
    public FajlDokument fajl(Long testId, Long primerakId, Long fajlId) {
        PredatiFajl f = primerakRepository.findById(primerakId).filter(p -> p.getTestId().equals(testId))
                .flatMap(p -> fajlRepository.findById(fajlId)).filter(x -> x.getPrimerakId().equals(primerakId))
                .orElseThrow(() -> new SystemException("Fajl ne postoji.", HttpStatus.NOT_FOUND));
        return new FajlDokument(f.getNaziv(), skladiste.ucitaj(f.getPutanja()));
    }

    // ---------------------------------------------------------------- ručni poeni i žalbe

    /** Zamenjuje ručne poene i napomenu zahteva; {@code null} vraća automatske poene, odnosno briše napomenu. */
    public PrimerakFajlTesta oceniRucno(Long testId, Long primerakId, int rb, RucnaOcenaCmd cmd) {
        if (cmd == null) throw OnlineTestService.bad("Ocena je obavezna.");
        Test test = fajlTest.zakljucaj(testId);
        TestPrimerak p = predat(test, primerakId);
        proveriPoene(cmd.rucniPoeni(), zahtev(test, rb).poeni());
        PrimerakZahtev z = ocena(p, rb);
        z.setRucniPoeni(cmd.rucniPoeni());
        z.setNapomena(tekst(cmd.napomena(), 500, "Napomena je predugačka."));
        zahtevRepository.saveAndFlush(z);
        uskladi(test, p);
        return primerak(test, p);
    }

    /** Ista greška, isti poeni: upis svima iz grupe koji nemaju svoje ručne poene. */
    public PregledFajlTesta oceniGrupu(Long testId, int rb, GrupnaOcenaCmd cmd) {
        if (cmd == null || cmd.primerakIds() == null || cmd.primerakIds().isEmpty() || cmd.primerakIds().stream().anyMatch(Objects::isNull)) {
            throw OnlineTestService.bad("Izaberi studente.");
        }
        if (cmd.rucniPoeni() == null) throw OnlineTestService.bad("Poeni su obavezni.");
        Test test = fajlTest.zakljucaj(testId);
        proveriPoene(cmd.rucniPoeni(), zahtev(test, rb).poeni());
        String napomena = tekst(cmd.napomena(), 500, "Napomena je predugačka.");
        for (Long id : new TreeSet<>(cmd.primerakIds())) {
            TestPrimerak p = predat(test, id);
            PrimerakZahtev z = ocena(p, rb);
            if (z.getRucniPoeni() != null) continue;
            z.setRucniPoeni(cmd.rucniPoeni());
            if (napomena != null) z.setNapomena(napomena);
            zahtevRepository.saveAndFlush(z);
            uskladi(test, p);
        }
        return pregled(test);
    }

    public PrimerakFajlTesta odgovoriNaZalbu(Long testId, Long zalbaId, OdgovorNaZalbuCmd cmd) {
        if (cmd == null || cmd.ishod() == null || cmd.ishod() == StanjeZalbe.PODNETA) throw OnlineTestService.bad("Ishod je obavezan.");
        Test test = fajlTest.zakljucaj(testId);
        Long primerakId = zalbaRepository.primerakZalbe(testId, zalbaId).orElseThrow(PregledFajlTestaService::nemaZalbe);
        TestPrimerak p = predat(test, primerakId);
        TestZalba a = zalbaRepository.findById(zalbaId).orElseThrow(PregledFajlTestaService::nemaZalbe);
        if (a.getStanje() != StanjeZalbe.PODNETA) throw OnlineTestService.conflict("Žalba je već rešena.");
        PrimerakZahtev z = zahtevRepository.findById(a.getPrimerakZahtevId()).orElseThrow();
        String odgovor = tekst(cmd.odgovor(), 1000, "Odgovor je predugačak.");
        Double pre = z.vazeciPoeni();
        if (cmd.ishod() == StanjeZalbe.USVOJENA) {
            if (cmd.poeni() == null) throw OnlineTestService.bad("Upiši nove poene.");
            proveriPoene(cmd.poeni(), zahtev(test, z.getRb()).poeni());
            if (pre != null && cmd.poeni() <= pre) throw OnlineTestService.bad("Usvojena žalba mora da donese više poena.");
            z.setRucniPoeni(cmd.poeni());
            zahtevRepository.saveAndFlush(z);
        } else if (odgovor == null) {
            throw OnlineTestService.bad("Odbijena žalba traži odgovor.");
        }
        a.setStanje(cmd.ishod());
        a.setOdgovor(odgovor);
        a.setResena(LocalDateTime.now(clock));
        a.setPoeniPre(pre);
        a.setPoeniPosle(z.vazeciPoeni());
        zalbaRepository.saveAndFlush(a);
        uskladi(test, p);
        log.info("Žalba rešena: test={}, primerak={}, zahtev={}, ishod={}", testId, primerakId, z.getRb(), cmd.ishod());
        return primerak(test, p);
    }

    // ---------------------------------------------------------------- oceni ponovo

    /**
     * Ponovni pregled važećih fajlova predatih primeraka po prepisu, ili po pravilima iz zadatka koja se tada i prepišu. Proba računa
     * isto, a ne upisuje ništa. {@code promene} su samo promene važećih poena: zahtev sa ručnim poenima studentu ne menja zbir.
     */
    public PreocenaFajlTesta oceniPonovo(Long testId, OceniPonovoCmd cmd) {
        if (cmd == null || cmd.proba() == null) throw OnlineTestService.bad("Polje proba je obavezno.");
        boolean preuzmi = Boolean.TRUE.equals(cmd.preuzmiIzZadatka());
        Test test = fajlTest.zakljucaj(testId);
        List<TestPrimerak> primerci = primerakRepository.zaTestForUpdate(testId).stream()
                .filter(p -> p.getStanje() == StanjePrimerka.PREDAT).toList();
        TestFajlDefinicija prepis = definicijaRepository.findById(testId).orElseThrow();
        TestFajlDefinicija pravila = preuzmi ? pravilaIzZadatka(test, prepis) : prepis;
        Map<Integer, Double> max = DefinicijaJson.zahtevi(pravila.getZahtevi()).stream().collect(Collectors.toMap(Zahtev::rb, Zahtev::poeni));

        Map<TestPrimerak, OcenjivanjeFajlTesta.Pregled> pregledi = new LinkedHashMap<>();
        List<PreocenaFajlTesta.Promena> promene = new ArrayList<>();
        for (TestPrimerak p : primerci) {
            OcenjivanjeFajlTesta.Pregled novi = pregledFajla.pregledaj(pravila, p);
            pregledi.put(p, novi);
            Map<Integer, PrimerakZahtev> stari = poRb(zahtevRepository.findByPrimerakIdOrderByRb(p.getId()));
            for (ZahtevNalaza n : novi.zahtevi()) {
                PrimerakZahtev s = stari.get(n.rb());
                if (s != null && s.getRucniPoeni() != null) {
                    if (s.getRucniPoeni() > max.get(n.rb())) {
                        throw OnlineTestService.conflict("Zahtev " + n.rb() + ": ručni poeni su veći od novog maksimuma.");
                    }
                    continue;
                }
                Double pre = s == null ? null : s.getPoeni();
                if (!Objects.equals(pre, n.poeni())) {
                    promene.add(new PreocenaFajlTesta.Promena(p.getId(), FajlTestPrikaz.student(p.getStudent()), n.rb(), pre, n.poeni()));
                }
            }
        }
        if (!cmd.proba()) {
            if (preuzmi) preuzmiPravila(test, prepis, pravila);
            pregledi.forEach((p, pregled) -> {
                pregledFajla.upisi(p, pregled);
                uskladi(test, p);
            });
            log.info("Test sa fajlom ocenjen ponovo: test={}, primeraka={}, promena={}, pravilaIzZadatka={}", testId, primerci.size(),
                    promene.size(), preuzmi);
        }
        return new PreocenaFajlTesta(!cmd.proba(), preuzmi, (int) promene.stream().map(PreocenaFajlTesta.Promena::primerakId).distinct().count(),
                promene.size(), BodovanjeZadatka.zaokruzi(promene.stream().mapToDouble(x -> Math.max(0, razlika(x))).sum()),
                BodovanjeZadatka.zaokruzi(promene.stream().mapToDouble(x -> Math.max(0, -razlika(x))).sum()), promene);
    }

    /** Prepis kakav bi bio po sadašnjem zadatku; još nije upisan. */
    private TestFajlDefinicija pravilaIzZadatka(Test test, TestFajlDefinicija prepis) {
        FajlZadatak z = zadatakRepository.findByIdForUpdate(test.getFajlZadatakId()).orElseThrow();
        if (!rb(z.getZahtevi()).equals(rb(prepis.getZahtevi()))) {
            throw OnlineTestService.conflict("Zadatak ima drugačije zahteve. Napravi nov test.");
        }
        TestFajlDefinicija d = new TestFajlDefinicija();
        d.setTestId(prepis.getTestId());
        d.setBezPecata(prepis.getBezPecata());
        FajlTestService.prepisiPravila(z, d, LocalDateTime.now(clock));
        if (definicijaRepository.izdat(test.getId())) {
            d.setPocetniNaziv(prepis.getPocetniNaziv());
            d.setPocetniPutanja(prepis.getPocetniPutanja());
            d.setPocetniSha256(prepis.getPocetniSha256());
            d.setPocetniVelicina(prepis.getPocetniVelicina());
        } else {
            FajlTestService.prepisiPocetni(z, d);
        }
        int max = (int) DefinicijaJson.zbir(DefinicijaJson.zahtevi(d.getZahtevi()));
        if (test.getPragProlaza() != null && test.getPragProlaza() > max) {
            throw OnlineTestService.conflict("Prag prolaza je veći od novog zbira poena.");
        }
        return d;
    }

    private void preuzmiPravila(Test test, TestFajlDefinicija prepis, TestFajlDefinicija nov) {
        String stari = prepis.getPocetniPutanja();
        definicijaRepository.saveAndFlush(nov);   // isti id: spaja se u postojeći red
        test.setMaxPoena((int) DefinicijaJson.zbir(DefinicijaJson.zahtevi(nov.getZahtevi())));
        testRepository.saveAndFlush(test);
        zadatakService.obrisiAkoSeNeKoristi(stari);
    }

    private static Set<Integer> rb(String zahtevi) {
        return DefinicijaJson.zahtevi(zahtevi).stream().map(Zahtev::rb).collect(Collectors.toSet());
    }

    private static double razlika(PreocenaFajlTesta.Promena p) {
        return (p.noviPoeni() == null ? 0 : p.noviPoeni()) - (p.stariPoeni() == null ? 0 : p.stariPoeni());
    }

    // ---------------------------------------------------------------- odgovori

    private PregledFajlTesta pregled(Test test) {
        TestSmena smena = online.smena(test);
        List<Zahtev> zahtevi = zahtevi(test);
        List<TestPrimerak> primerci = primerakRepository.zaTest(test.getId());
        Map<Long, List<PrimerakZahtev>> ocene = zahtevRepository.zaTest(test.getId()).stream()
                .collect(Collectors.groupingBy(PrimerakZahtev::getPrimerakId));
        Set<Long> podnete = zalbaRepository.zaTest(test.getId()).stream().filter(a -> a.getStanje() == StanjeZalbe.PODNETA)
                .map(TestZalba::getPrimerakZahtevId).collect(Collectors.toSet());
        Map<Long, FajlStudentaKonzole> fajl = prikaz.konzola(test, primerci);
        Map<Long, LocalDateTime> potvrdjeni = potvrda.vremena(primerci);
        List<PregledFajlTesta.Red> redovi = new ArrayList<>();
        int zalbi = 0;
        for (TestPrimerak p : primerci) {
            boolean predat = p.getStanje() == StanjePrimerka.PREDAT;
            Map<Integer, PrimerakZahtev> o = predat ? poRb(ocene.getOrDefault(p.getId(), List.of())) : Map.of();
            int zalbiPrimerka = (int) o.values().stream().filter(z -> podnete.contains(z.getId())).count();
            zalbi += zalbiPrimerka;
            FajlStudentaKonzole f = fajl.get(p.getId());
            redovi.add(new PregledFajlTesta.Red(p.getId(), FajlTestPrikaz.student(p.getStudent()), StanjeTesta.konzola(smena, p),
                    potvrdjeni.containsKey(p.getId()), p.getPoeni(), predat && !Boolean.TRUE.equals(test.getPregledan()),
                    o.values().stream().anyMatch(PrimerakZahtev::cekaNastavnika), f.pecat(), f.otpremioTudji(), f.njegovFajlKodDrugog(),
                    f.otpremljeno() != null, zalbiPrimerka, zahtevi.stream().map(z -> celija(z.rb(), o.get(z.rb()))).toList()));
        }
        return new PregledFajlTesta(zahtevi.stream().map(z -> new PregledFajlTesta.Kolona(z.rb(), z.naziv(), z.poeni())).toList(), zalbi, redovi);
    }

    private static PregledFajlTesta.Celija celija(int rb, PrimerakZahtev z) {
        return z == null ? new PregledFajlTesta.Celija(rb, null, null, null, null)
                : new PregledFajlTesta.Celija(rb, z.getStanje(), z.getUdeo(), z.getPoeni(), z.getRucniPoeni());
    }

    private PrimerakFajlTesta primerak(Test test, TestPrimerak p) {
        boolean predat = p.getStanje() == StanjePrimerka.PREDAT;
        List<PredatiFajl> fajlovi = fajlRepository.findByPrimerakIdOrderByOtpremljenDescIdDesc(p.getId());
        PredatiFajl vazeci = fajlovi.stream().filter(f -> f.getVrsta() == VrstaFajla.DOCX).findFirst().orElse(null);
        PredatiFajl pdf = fajlovi.stream().filter(f -> f.getVrsta() == VrstaFajla.PDF).findFirst().orElse(null);
        Map<Integer, PrimerakZahtev> ocene = predat ? poRb(zahtevRepository.findByPrimerakIdOrderByRb(p.getId())) : Map.of();
        Map<Long, TestZalba> zalbe = zalbaRepository.zaPrimerak(p.getId()).stream()
                .collect(Collectors.toMap(TestZalba::getPrimerakZahtevId, Function.identity()));
        List<PrimerakFajlTesta.ZahtevPrimerka> zahtevi = zahtevi(test).stream().map(z -> {
            PrimerakZahtev o = ocene.get(z.rb());
            if (o == null) {
                return new PrimerakFajlTesta.ZahtevPrimerka(z.rb(), z.naziv(), z.opis(), z.poeni(), null, null, null, List.of(), null, null, null);
            }
            TestZalba a = zalbe.get(o.getId());
            return new PrimerakFajlTesta.ZahtevPrimerka(z.rb(), z.naziv(), z.opis(), z.poeni(), o.getStanje(), o.getUdeo(), o.getPoeni(),
                    DefinicijaJson.nalaz(o.getNalaz()).stavke(), o.getRucniPoeni(), o.getNapomena(), a == null ? null
                    : new ZalbaInfo(a.getId(), a.getTekst(), a.getPodneta(), a.getStanje(), a.getOdgovor(), a.getResena(), a.getPoeniPre(), a.getPoeniPosle()));
        }).toList();
        FajlTestPrikaz.Razmena razmena = prikaz.razmene(test, primerakRepository.zaTest(test.getId())).get(p.getId());
        return new PrimerakFajlTesta(p.getId(), FajlTestPrikaz.student(p.getStudent()), StanjeTesta.konzola(online.smena(test), p), p.getPoeni(),
                vazeci == null ? null : vazeci.getPecatStanje(), razmena.otpremioTudji(), razmena.njegovFajlKodDrugog(), razmena.veze(), fajlovi.stream()
                .map(f -> new PrimerakFajlTesta.Fajl(f.getId(), f.getVrsta(), f.getNaziv(), f.getVelicina(), f.getOtpremljen(),
                        f.getIzmenjenKodStudenta(), f.getOtpremio(), f.getPecatStanje(), f == vazeci || f == pdf)).toList(),
                metapodaci(vazeci), zahtevi);
    }

    private MetapodaciFajla metapodaci(PredatiFajl f) {
        if (f == null) return null;
        try {
            return DocxCitac.metapodaci(skladiste.ucitaj(f.getPutanja()), clock.getZone());
        } catch (RuntimeException e) {
            log.warn("Podaci iz fajla nisu pročitani: fajl={}, greska={}", f.getId(), e.getClass().getSimpleName());
            return null;
        }
    }

    // ---------------------------------------------------------------- pomoćno

    private void uskladi(Test test, TestPrimerak p) {
        pregledFajla.postaviZbir(p);
        primerakRepository.saveAndFlush(p);
        ocenjivanje.upisiPolaganje(test, p);
    }

    private TestPrimerak predat(Test test, Long primerakId) {
        TestPrimerak p = fajlTest.primerak(test, primerakId);
        if (p.getStanje() != StanjePrimerka.PREDAT) throw OnlineTestService.conflict("Primerak nije predat.");
        return p;
    }

    private List<Zahtev> zahtevi(Test test) {
        return DefinicijaJson.zahtevi(definicijaRepository.findById(test.getId()).orElseThrow().getZahtevi());
    }

    private Zahtev zahtev(Test test, int rb) {
        return zahtevi(test).stream().filter(z -> z.rb() == rb).findFirst().orElseThrow(PregledFajlTestaService::nemaZahteva);
    }

    private PrimerakZahtev ocena(TestPrimerak p, int rb) {
        return zahtevRepository.findByPrimerakIdAndRb(p.getId(), rb).orElseThrow(PregledFajlTestaService::nemaZahteva);
    }

    private static Map<Integer, PrimerakZahtev> poRb(List<PrimerakZahtev> l) {
        return l.stream().collect(Collectors.toMap(PrimerakZahtev::getRb, Function.identity()));
    }

    private static void proveriPoene(Double poeni, double max) {
        if (poeni == null) return;
        if (!DefinicijaJson.naCetvrt(poeni) || poeni < 0 || poeni > max) {
            String m = max == Math.rint(max) ? String.valueOf((long) max) : String.valueOf(max).replace('.', ',');
            throw OnlineTestService.bad("Poeni moraju biti između 0 i " + m + ", u koracima od 0,25.");
        }
    }

    private static String tekst(String s, int najvise, String predugacak) {
        if (s == null || s.isBlank()) return null;
        String t = s.strip();
        if (t.length() > najvise) throw OnlineTestService.bad(predugacak);
        return t;
    }

    private static SystemException nemaZahteva() {
        return new SystemException("Zahtev ne postoji.", HttpStatus.NOT_FOUND);
    }

    private static SystemException nemaZalbe() {
        return new SystemException("Žalba ne postoji.", HttpStatus.NOT_FOUND);
    }
}
