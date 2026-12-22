package tri.novica.gfssystem.service.test;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.dto.banka.OdgovorPolja;
import tri.novica.gfssystem.dto.banka.Polje;
import tri.novica.gfssystem.dto.banka.PoljeOpcija;
import tri.novica.gfssystem.dto.test.online.*;
import tri.novica.gfssystem.entity.Polaganje;
import tri.novica.gfssystem.entity.Student;
import tri.novica.gfssystem.entity.Test;
import tri.novica.gfssystem.entity.TipTesta;
import tri.novica.gfssystem.entity.prijava.NacinPrijave;
import tri.novica.gfssystem.entity.prijava.VrstaPokusaja;
import tri.novica.gfssystem.entity.test.*;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.KoeficijentiOcenjivanjaRepository;
import tri.novica.gfssystem.repository.PolaganjeRepository;
import tri.novica.gfssystem.repository.TestRepository;
import tri.novica.gfssystem.repository.fajltest.PredatiFajlRepository;
import tri.novica.gfssystem.repository.prijava.StudentskiUredjajRepository;
import tri.novica.gfssystem.repository.test.TestDogadjajRepository;
import tri.novica.gfssystem.repository.test.TestPrimerakRepository;
import tri.novica.gfssystem.repository.test.TestPrimerakZadatakRepository;
import tri.novica.gfssystem.repository.test.TestSmenaRepository;
import tri.novica.gfssystem.service.fajltest.FajlTestPrikaz;
import tri.novica.gfssystem.service.portal.KontekstStudenta;
import tri.novica.gfssystem.service.prijava.PokusajiServis;
import tri.novica.gfssystem.utility.Prolaz;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Polaganje online testa za studenta (spec 12 i 17, plan 5). Pravila za svaki poziv:
 * <ul>
 *   <li>student je uvek iz sesije; tuđ ili nepostojeći test (i test u pripremi) je 404 {@value KontekstStudenta#NEMA};</li>
 *   <li>zadaci tek posle „Pokreni“ i ulaska; nikad ključ, rešenje ni udeo pre objave rezultata (sa tačnim odgovorima
 *       samo uz „Pokaži tačne odgovore“);</li>
 *   <li>svaka izmena prvo zaključa red primerka; test je otvoren na jednom uređaju (drugi traži „Nastavi ovde“);</li>
 *   <li>izmena stigla do 10 s posle roka se prima; posle toga 409 i primerak se zaključava sa sačuvanim.</li>
 * </ul>
 */
@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class PolaganjeOnlineTesta {

    public static final String DRUGI_UREDJAJ = "Test je otvoren na drugom uređaju.";
    public static final String POGRESAN_KOD = "Pogrešan ulazni kod.";
    public static final String ZASTARELA = "Zastarela izmena.";
    public static final String ISTEKLO = "Vreme je isteklo.";
    public static final String PREDAT = "Test je predat.";
    public static final String NIJE_U_TOKU = "Test nije u toku.";
    public static final String PRVO_FAJL = "Prvo otpremi fajl.";
    public static final String SAMO_RACUNAR = "Test se radi na računaru u učionici.";
    /** 409 na ulazu dok studentu teče drugi test. */
    public static String radiDrugiTest(String naziv) {
        return "Prvo predaj test „" + naziv + "“; dok on traje, drugi test ne može da počne.";
    }

    /** Najviše znakova u jednom tekstualnom ili brojčanom polju. */
    public static final int MAX_TEKST = 200;
    private static final int MAX_POGRESNIH_KODOVA = 10;
    private static final int MAX_DOGADJAJA = 500;

    private final TestRepository testRepository;
    private final TestSmenaRepository smenaRepository;
    private final TestPrimerakRepository primerakRepository;
    private final TestPrimerakZadatakRepository zadatakRepository;
    private final TestDogadjajRepository dogadjajRepository;
    private final PolaganjeRepository polaganjeRepository;
    private final KoeficijentiOcenjivanjaRepository koeficijentiRepository;
    private final StudentskiUredjajRepository uredjajRepository;
    private final OcenjivanjeOnlineTesta ocenjivanje;
    private final OnlineTestService online;
    private final KontekstStudenta kontekst;
    private final PokusajiServis pokusaji;
    private final PotvrdaIdentiteta potvrda;
    private final NamedParameterJdbcTemplate jdbc;
    private final NadoknadaZastoja nadoknada;
    private final FajlTestPrikaz fajlPrikaz;
    private final PredatiFajlRepository predatiFajlRepository;
    private final Clock clock;

    // ---------------------------------------------------------------- spisak i stanje

    /** Testovi otvoreni za ulaz ili započeti, čija smena nije zatvorena. */
    @Transactional(readOnly = true)
    public List<TestNaNalogu> spisak(long studentId) {
        List<TestNaNalogu> rezultat = new ArrayList<>();
        for (TestPrimerak p : primerakRepository.zaStudenta(studentId)) {
            Test t = testRepository.findById(p.getTestId()).orElse(null);
            if (t == null || !t.isOnline() || p.getStanje() == StanjePrimerka.PONISTEN) continue;
            TestSmena s = smenaRepository.findById(p.getSmenaId()).orElse(null);
            if (s == null || s.getUlazOtvoren() == null || s.getZatvorena() != null) continue;
            rezultat.add(new TestNaNalogu(t.getId(), t.getTipTesta().getNaziv(), t.getPredmet().getNaziv(), t.getDatum(),
                    t.getTrajanjeMin() == null ? 0 : t.getTrajanjeMin(), StanjeTesta.faza(s, p),
                    s.getUlazniKod() != null && p.getStanje() == StanjePrimerka.DODELJEN, t.isSamoRacunar(),
                    s.getPokrenuta() != null));
        }
        rezultat.sort(Comparator.comparing(TestNaNalogu::datum).thenComparing(TestNaNalogu::testId));
        return rezultat;
    }

    /**
     * Ulaz u test. Student je u najviše jednom testu: ulazak oslobađa čekaonicu drugog
     * ({@link OnlineTestService#oslobodiCekaonicu}), a dok mu drugi test teče je 409 ({@link #radiDrugiTest}).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PolaganjeStudenta ulaz(long studentId, Long uredjajId, Long testId, UlazCmd cmd, String ip) {
        List<TestPrimerak> ostali = online.zakljucajNepredate(studentId, testId);
        Kontekst k = zakljucaj(studentId, testId);
        TestPrimerak p = k.primerak();
        LocalDateTime sada = LocalDateTime.now(clock);
        istek(k, sada);
        if (k.smena().getZatvorena() != null || !StanjeTesta.otvoren(p)) {
            return stanje(k, uredjajId);
        }
        proveriRacunar(k, uredjajId);
        boolean preuzmi = cmd != null && Boolean.TRUE.equals(cmd.preuzmi());
        if (p.getStanje() == StanjePrimerka.DODELJEN) {
            String kod = k.smena().getUlazniKod();
            if (kod != null) {
                String kljuc = "primerak:" + p.getId();
                if (pokusaji.dostignut(VrstaPokusaja.TEST_ULAZNI_KOD, kljuc, MAX_POGRESNIH_KODOVA, Duration.ofMinutes(15))) {
                    throw new SystemException("Previše pokušaja. Pokušaj za nekoliko minuta.", HttpStatus.TOO_MANY_REQUESTS);
                }
                String dato = cmd == null || cmd.kod() == null ? "" : cmd.kod().strip();
                if (!kod.equals(dato)) {
                    pokusaji.zabelezi(VrstaPokusaja.TEST_ULAZNI_KOD, kljuc);
                    throw new SystemException(POGRESAN_KOD, HttpStatus.FORBIDDEN);
                }
            }
            for (TestPrimerak q : ostali) napusti(q, k.test(), sada);
            // povratak u test čija je čekaonica oslobođena, sa drugog uređaja: nastavnik to vidi kao i svako preuzimanje
            boolean drugiUredjaj = p.getAktivniUredjajId() != null && !p.getAktivniUredjajId().equals(uredjajId);
            p.setStanje(StanjePrimerka.U_TOKU);
            p.setUsao(sada);
            p.setAktivniUredjajId(uredjajId);
            p.setIp(ip);
            online.dogadjaj(p, "USAO", null, sada);
            if (drugiUredjaj) online.dogadjaj(p, "PREUZEO", null, sada);
        } else if (!Objects.equals(p.getAktivniUredjajId(), uredjajId)) {
            if (!preuzmi) throw new SystemException(DRUGI_UREDJAJ, HttpStatus.CONFLICT);
            p.setAktivniUredjajId(uredjajId);
            p.setIp(ip);
            online.dogadjaj(p, "PREUZEO", null, sada);
        }
        // flush: nasleđenu potvrdu identiteta (PotvrdaIdentiteta, JDBC) računa upit koji mora da vidi novi aktivni uređaj
        primerakRepository.saveAndFlush(p);
        return stanje(k, uredjajId);
    }

    /** Drugi test studenta pri ulasku u {@code novi}: čekaonica se oslobađa, istekao se zaključava, a dok teče ulaska nema. */
    private void napusti(TestPrimerak q, Test novi, LocalDateTime sada) {
        online.oslobodiCekaonicu(q, novi, sada);
        if (q.getStanje() != StanjePrimerka.U_TOKU) return;
        Kontekst k = new Kontekst(testRepository.findById(q.getTestId()).orElseThrow(),
                smenaRepository.findById(q.getSmenaId()).orElseThrow(), q);
        if (k.smena().getZatvorena() != null || istek(k, sada)) return;
        throw new SystemException(radiDrugiTest(k.test().getTipTesta().getNaziv()), HttpStatus.CONFLICT);
    }

    public PolaganjeStudenta stanje(long studentId, Long uredjajId, Long testId) {
        Kontekst k = zakljucaj(studentId, testId);
        istek(k, LocalDateTime.now(clock));
        TestPrimerak p = k.primerak();
        FazaTesta faza = StanjeTesta.faza(k.smena(), p);
        if (faza != FazaTesta.PREDATO && faza != FazaTesta.ZAVRSEN) proveriRacunar(k, uredjajId);
        if (p.getStanje() == StanjePrimerka.U_TOKU && k.smena().getZatvorena() == null
                && !Objects.equals(p.getAktivniUredjajId(), uredjajId)) {
            throw new SystemException(DRUGI_UREDJAJ, HttpStatus.CONFLICT);
        }
        return stanje(k, uredjajId);
    }

    // ---------------------------------------------------------------- čuvanje i predaja

    public Sacuvano sacuvaj(long studentId, Long uredjajId, Long testId, Long zadatakId, CuvanjeCmd cmd) {
        Kontekst k = zakljucaj(studentId, testId);
        TestPrimerak p = k.primerak();
        List<TestPrimerakZadatak> zadaci = zadatakRepository.zaPrimerakForUpdate(p.getId());
        TestPrimerakZadatak z = zadaci.stream().filter(x -> x.getId().equals(zadatakId)).findFirst()
                .orElseThrow(KontekstStudenta::nema);
        proveriIzmenu(k, uredjajId);
        if (cmd == null || cmd.rev() == null) throw OnlineTestService.bad("Redni broj izmene je obavezan.");
        if (cmd.rev() != z.getRev()) throw new SystemException(ZASTARELA, HttpStatus.CONFLICT);
        SnimakZadatkaTesta sn = TestJson.snimak(z.getSnimak());
        Map<String, Object> uneto = proveriUnos(sn.poljaZaUnos(), cmd.uneto());
        z.setOdgovori(uneto.isEmpty() ? null : TestJson.uJson(uneto));
        z.setRev(z.getRev() + 1);
        z.setSacuvano(LocalDateTime.now(clock));
        zadatakRepository.save(z);
        return new Sacuvano(z.getRev(), z.getSacuvano());
    }

    public PolaganjeStudenta predaj(long studentId, Long uredjajId, Long testId) {
        Kontekst k = zakljucaj(studentId, testId);
        TestPrimerak p = k.primerak();
        LocalDateTime sada = LocalDateTime.now(clock);
        if (p.getStanje() == StanjePrimerka.PREDAT || p.getStanje() == StanjePrimerka.PONISTEN) {
            throw new SystemException(PREDAT, HttpStatus.CONFLICT);
        }
        if (istek(k, sada)) {
            return stanje(k, uredjajId);
        }
        proveriRacunar(k, uredjajId);
        if (p.getStanje() != StanjePrimerka.U_TOKU || k.smena().getPokrenuta() == null || k.smena().getZatvorena() != null) {
            throw new SystemException(NIJE_U_TOKU, HttpStatus.CONFLICT);
        }
        if (!Objects.equals(p.getAktivniUredjajId(), uredjajId)) throw new SystemException(DRUGI_UREDJAJ, HttpStatus.CONFLICT);
        if (k.test().isFajl() && predatiFajlRepository.vazeci(p.getId()).isEmpty()) {
            throw new SystemException(PRVO_FAJL, HttpStatus.CONFLICT);
        }
        online.predaj(k.test(), p, NacinPredaje.STUDENT, sada, ocenjivanje.ispravke(k.test().getId()));
        log.info("Online test predat: test={}, primerak={}", k.test().getId(), p.getId());
        return stanje(k, uredjajId);
    }

    /** Meki znak sa ekrana (napustio prozor, vratio se); ništa ne blokira, posle predaje se ne beleži. */
    public void dogadjaj(long studentId, Long uredjajId, Long testId, DogadjajCmd cmd) {
        if (cmd == null || !("NAPUSTIO".equals(cmd.vrsta()) || "VRATIO".equals(cmd.vrsta()))) {
            throw OnlineTestService.bad("Nepoznata vrsta događaja.");
        }
        if (cmd.trajanjeMs() != null && (cmd.trajanjeMs() < 0 || cmd.trajanjeMs() > 86_400_000L)) {
            throw OnlineTestService.bad("Neispravno trajanje.");
        }
        Kontekst k = zakljucaj(studentId, testId);
        // test sa fajlom se radi u Wordu: napuštanje prozora nije znak
        if (k.test().isFajl()) return;
        TestPrimerak p = k.primerak();
        if (p.getStanje() != StanjePrimerka.U_TOKU || k.smena().getZatvorena() != null) return;
        if (!Objects.equals(p.getAktivniUredjajId(), uredjajId)) return;
        if (dogadjajRepository.findByPrimerakIdOrderByVremeAscIdAsc(p.getId()).size() >= MAX_DOGADJAJA) return;
        online.dogadjaj(p, cmd.vrsta(), "VRATIO".equals(cmd.vrsta()) && cmd.trajanjeMs() != null
                ? String.valueOf(cmd.trajanjeMs()) : null, LocalDateTime.now(clock));
    }

    // ---------------------------------------------------------------- rezultati

    /** Objavljeni rezultati studenta na predmetu (i testovi na papiru), sa oznakom koje se polaganje računa. */
    @Transactional(readOnly = true)
    public List<RezultatTestaKratko> rezultatiPredmeta(long studentId, Long predmetId) {
        List<Polaganje> objavljena = polaganjeRepository.objavljenaZaStudentaIPredmet(studentId, predmetId);
        // neobjavljen sopstveni rezultat online testa kad je dozvoljen (spec 24.4: „privremeno“ do objave)
        List<RezultatTestaKratko> privremeni = new ArrayList<>();
        for (TestPrimerak p : primerakRepository.zaStudenta(studentId)) {
            if (p.getStanje() != StanjePrimerka.PREDAT) continue;
            Test t = testRepository.findById(p.getTestId()).orElse(null);
            if (t == null || !t.isOnline() || t.getObjavljeno() != null || !t.getPredmet().getId().equals(predmetId)) continue;
            if (!rezultatDozvoljen(t, p)) continue;
            privremeni.add(new RezultatTestaKratko(t.getId(), t.getDatum(), t.getTipTesta().getNaziv(), p.getPoeni(),
                    t.getMaxPoena() == null ? 0 : t.getMaxPoena(), null, false, true, true));
        }
        // predmet koji student sluša (predavanje grupe) ili na kome ima objavljen test; inače 404 kao tuđ predmet
        if (objavljena.isEmpty() && privremeni.isEmpty()) kontekst.zaPredmet(studentId, predmetId);
        boolean max = koeficijentiRepository.findByPredmetId(predmetId)
                .map(k -> Boolean.TRUE.equals(k.getKoristiMaxRezultat())).orElse(false);
        List<Polaganje> sva = polaganjeRepository.findAllByStudentAndPredmet(studentId, predmetId).stream()
                .filter(p -> !p.getTest().isOnline() || Boolean.TRUE.equals(p.getTest().getPregledan())).toList();
        Map<Long, Long> racunaSe = new HashMap<>();   // tip testa -> id polaganja koje se računa
        Map<Long, List<Polaganje>> poTipu = new HashMap<>();
        sva.forEach(p -> poTipu.computeIfAbsent(p.getTest().getTipTesta().getId(), x -> new ArrayList<>()).add(p));
        poTipu.forEach((tip, l) -> {
            Polaganje izabrano = null;
            for (Polaganje p : l) {
                if (p.getOstvareniPoeni() == null) continue;
                if (izabrano == null) {
                    izabrano = p;
                } else if (max ? p.getOstvareniPoeni() > izabrano.getOstvareniPoeni()
                        : poslednje(p, izabrano)) {
                    izabrano = p;
                }
            }
            if (izabrano != null) racunaSe.put(tip, izabrano.getId());
        });
        List<RezultatTestaKratko> rezultat = new ArrayList<>();
        for (Polaganje p : objavljena) {
            Test t = p.getTest();
            TipTesta tip = t.getTipTesta();
            rezultat.add(new RezultatTestaKratko(t.getId(), t.getDatum(), tip.getNaziv(), p.getOstvareniPoeni(),
                    t.getMaxPoena() == null ? 0 : t.getMaxPoena(),
                    Prolaz.polozenoIliNull(p.getOstvareniPoeni(), t.getPragProlaza(), p.getPrepisivao()),
                    p.getId().equals(racunaSe.get(tip.getId())), t.isOnline(), false));
        }
        rezultat.addAll(privremeni);
        return rezultat;
    }

    private static boolean poslednje(Polaganje a, Polaganje b) {
        if (a.getTest().getDatum() == null) return false;
        if (b.getTest().getDatum() == null) return true;
        int c = a.getTest().getDatum().compareTo(b.getTest().getDatum());
        return c > 0 || (c == 0 && a.getTest().getId() > b.getTest().getId());
    }

    /**
     * Rezultat jednog testa (spec 24.4). Test na papiru: tek uz objavu, bez zadataka. Online test: čim je dozvoljen
     * ({@link #rezultatDozvoljen}); do objave je „privremeno“. Poeni po zadatku i ✓ / ✗ po polju ({@code detaljiVidljivi})
     * tek kad se smena zatvori i uz „Vidi šta mu je netačno“, ili uz objavu sa tačnim odgovorima; tačne vrednosti i
     * rešenje samo uz objavu sa „Pokaži tačne odgovore“. Inače 404 {@code Nije pronađeno.}.
     */
    @Transactional(readOnly = true)
    public RezultatTestaStudenta rezultat(long studentId, Long testId) {
        Test t = testRepository.findById(testId).orElseThrow(KontekstStudenta::nema);
        if (!t.isOnline()) {
            if (t.getObjavljeno() == null) throw KontekstStudenta.nema();
            Polaganje pol = polaganjeRepository.findByTestIdAndStudentId(t.getId(), studentId).orElseThrow(KontekstStudenta::nema);
            return new RezultatTestaStudenta(t.getId(), t.getTipTesta().getNaziv(), t.getPredmet().getNaziv(), t.getDatum(),
                    pol.getOstvareniPoeni(), t.getMaxPoena() == null ? 0 : t.getMaxPoena(),
                    Prolaz.polozenoIliNull(pol.getOstvareniPoeni(), t.getPragProlaza(), pol.getPrepisivao()), t.isObjavaTacni(),
                    List.of(), false, 0, false, t.getPredmet().getId(), null);
        }
        TestPrimerak p = primerakRepository.findByTestIdAndStudentId(t.getId(), studentId).orElseThrow(KontekstStudenta::nema);
        if (t.isFajl()) return rezultatFajla(t, p);
        if (!rezultatDozvoljen(t, p)) throw KontekstStudenta.nema();
        TestSmena smena = smenaRepository.findById(p.getSmenaId()).orElseThrow(KontekstStudenta::nema);
        boolean objavljeno = t.getObjavljeno() != null;
        boolean tacni = objavljeno && t.isObjavaTacni();
        boolean detalji = tacni || (t.isPrikazNetacnih() && (objavljeno || smena.getZatvorena() != null));
        List<ZadatakRezultataStudenta> zadaci = new ArrayList<>();
        double cekaPregled = 0;
        for (TestPrimerakZadatak z : zadatakRepository.findByPrimerakIdOrderByRb(p.getId())) {
            SnimakZadatkaTesta sn = TestJson.snimak(z.getSnimak());
            if (sn.rucno() && z.getRucniPoeni() == null) cekaPregled += z.getMaxPoena();
            if (!detalji) continue;
            Map<String, Object> uneto = TestJson.uneto(z.getOdgovori());
            Map<String, OcenaPoljaNastavnik> ocena = TestJson.ocena(z.getOcena());
            List<PoljeRezultata> polja = new ArrayList<>();
            for (Polje polje : sn.poljaZaUnos()) {
                OcenaPoljaNastavnik o = ocena.get(polje.kljuc());
                OdgovorPolja tacno = tacni ? sn.odgovori().get(polje.kljuc()) : null;
                polja.add(new PoljeRezultata(polje.kljuc(), polje.oznaka(), polje.tip(), polje.opcije(), polje.jedinica(),
                        uneto == null ? null : uneto.get(polje.kljuc()), o == null ? 0 : o.udeo(), tacno));
            }
            Double poeni = z.getRucniPoeni() != null ? z.getRucniPoeni() : z.getPoeni();
            zadaci.add(new ZadatakRezultataStudenta(z.getRb(), sn.stavka(), sn.svgId(), tacni ? sn.resenjeSvgId() : null,
                    poeni, z.getMaxPoena(), List.copyOf(polja)));
        }
        Boolean polozio = objavljeno ? Prolaz.polozenoIliNull(p.getPoeni(), t.getPragProlaza(), p.isPrepisivao()) : null;
        return new RezultatTestaStudenta(t.getId(), t.getTipTesta().getNaziv(), t.getPredmet().getNaziv(), t.getDatum(),
                p.getPoeni(), t.getMaxPoena() == null ? 0 : t.getMaxPoena(), polozio, tacni, List.copyOf(zadaci), !objavljeno,
                BodovanjeZadatka.zaokruzi(cekaPregled), detalji, t.getPredmet().getId(), null);
    }

    /**
     * Test sa fajlom: svoj predati fajl student vidi čim je predao i identitet mu je potvrđen; zbir po podešavanju „poeni odmah“ ili uz
     * objavu, a zahteve (sa poenima, pa se iz njih sabira zbir) samo kad vidi i zbir i kad je uključeno „Vidi šta mu je netačno“.
     */
    RezultatTestaStudenta rezultatFajla(Test t, TestPrimerak p) {
        if (!predatFajlVidljiv(t, p)) throw KontekstStudenta.nema();
        boolean objavljeno = t.getObjavljeno() != null;
        boolean poeni = rezultatDozvoljen(t, p);
        boolean zahtevi = zahteviVidljivi(t, p);
        return new RezultatTestaStudenta(t.getId(), t.getTipTesta().getNaziv(), t.getPredmet().getNaziv(), t.getDatum(),
                poeni ? p.getPoeni() : null, t.getMaxPoena() == null ? 0 : t.getMaxPoena(),
                objavljeno ? Prolaz.polozenoIliNull(p.getPoeni(), t.getPragProlaza(), p.isPrepisivao()) : null, false, List.of(),
                !objavljeno, poeni ? fajlPrikaz.cekaPregled(t, p) : 0, zahtevi, t.getPredmet().getId(), fajlPrikaz.rezultat(t, p, zahtevi));
    }

    boolean predatFajlVidljiv(Test t, TestPrimerak p) {
        return p.getStanje() == StanjePrimerka.PREDAT && potvrda.potvrdjen(t, p);
    }

    boolean zahteviVidljivi(Test t, TestPrimerak p) {
        return t.isPrikazNetacnih() && rezultatDozvoljen(t, p);
    }

    // ---------------------------------------------------------------- pomoćno

    record Kontekst(Test test, TestSmena smena, TestPrimerak primerak) {
    }

    /**
     * Primerak studenta pod ključem; test koji nije online, test u pripremi i test bez primerka studenta su isti 404.
     * Red testa se ne zaključava (redosled ključeva: nastavnik test pa primerak, student samo primerak).
     */
    Kontekst zakljucaj(long studentId, Long testId) {
        Test t = testId == null ? null : testRepository.findById(testId).orElse(null);
        if (t == null || !t.isOnline()) throw KontekstStudenta.nema();
        TestPrimerak p = primerakRepository.zaTestIStudentaForUpdate(t.getId(), studentId).orElseThrow(KontekstStudenta::nema);
        TestSmena s = smenaRepository.findById(p.getSmenaId()).orElseThrow(KontekstStudenta::nema);
        if (s.getUlazOtvoren() == null) throw KontekstStudenta.nema();
        return new Kontekst(t, s, p);
    }

    /**
     * Lenji istek sopstvenog primerka: rok + 10 s prošao, primerak radi → predaja sa sačuvanim ({@code ISTEK}); ne kad je
     * otkucaj smene star ({@link NadoknadaZastoja#zastoj}), jer je tada rok još nenadoknađen.
     */
    private boolean istek(Kontekst k, LocalDateTime sada) {
        TestPrimerak p = k.primerak();
        if (p.getStanje() == StanjePrimerka.U_TOKU && k.smena().getPokrenuta() != null && k.smena().getZatvorena() == null
                && StanjeTesta.istekao(k.smena(), p, sada) && !nadoknada.zastoj(k.smena(), sada)) {
            online.predaj(k.test(), p, NacinPredaje.ISTEK, sada, ocenjivanje.ispravke(k.test().getId()));
            return true;
        }
        return false;
    }

    /** „Samo računar“ (spec 24.2): ulaz, zadaci, čuvanje i predaja samo iz sesije RACUNAR; inače 403. */
    private void proveriRacunar(Kontekst k, Long uredjajId) {
        if (k.test().isSamoRacunar() && !naRacunaru(uredjajId)) throw new SystemException(SAMO_RACUNAR, HttpStatus.FORBIDDEN);
    }

    private boolean naRacunaru(Long uredjajId) {
        return uredjajId != null && uredjajRepository.findById(uredjajId)
                .map(u -> u.getNacin() == NacinPrijave.RACUNAR).orElse(false);
    }

    /**
     * Da li student sme da vidi rezultat (spec 24.4): predao je, identitet je potvrđen kad test to traži, i poeni se
     * prikazuju odmah ili su rezultati objavljeni.
     */
    boolean rezultatDozvoljen(Test t, TestPrimerak p) {
        if (p.getStanje() != StanjePrimerka.PREDAT) return false;
        if (!potvrda.potvrdjen(t, p)) return false;
        return t.getObjavljeno() != null || t.getPrikazPoena() == PrikazPoena.ODMAH;
    }

    /**
     * Drugi online test istog dana na kome student ima primerak koji još nije predat, a smena nije zatvorena (spec 24.14
     * tačka 2). Kad ih ima više: prvo započet (student je već ušao, i sa drugog uređaja), pa onaj sa otvorenim ulazom, pa
     * ostali; među jednakima najmanji id. Ulaz je ispred id-ja (9.12.2026): test istog dana koji nastavnik nikad ne otvori
     * (npr. napravljen pa zaboravljen) inače zauvek drži „Sledi: … Sačekaj da nastavnik otvori ulaz“, a otvoreni test se ne
     * nudi (stejdžing 9.12.: zadaci 15, zaboravljena teorija 16, prava teorija 17). Test bez otvorenog ulaza istog tipa kao
     * test koji je student danas već predao se ne nudi (9.12.2026): to je drugi termin istog kolokvijuma (student je na spisku
     * oba), pa posle zadataka i teorije ne čeka „Sledi: zadaci“ drugog termina; ulaz koji se otvori kasnije i dalje se nudi.
     * Trenutni test se računa kao predat i pre nego što se stanje primerka upiše (poziva se samo za PREDAT).
     */
    SledeciTest sledeci(Test t, TestPrimerak p) {
        if (t.getDatum() == null) return null;
        List<SledeciTest> l = jdbc.query("""
                SELECT t.id, tt.naziv, sm.ulaz_otvoren FROM test_primerci q
                  JOIN testovi t ON t.id = q.test_id AND t.nacin = 'ONLINE' AND t.datum = :datum AND t.id <> :test
                  JOIN tipovi_testa tt ON tt.id = t.tip_testa_id
                  JOIN test_smene sm ON sm.id = q.smena_id AND sm.zatvorena IS NULL
                WHERE q.student_id = :student AND q.stanje IN ('DODELJEN', 'U_TOKU')
                  AND (q.stanje = 'U_TOKU' OR sm.ulaz_otvoren IS NOT NULL OR NOT EXISTS (
                        SELECT 1 FROM test_primerci r JOIN testovi u ON u.id = r.test_id AND u.nacin = 'ONLINE' AND u.datum = :datum
                        WHERE r.student_id = :student AND (r.stanje = 'PREDAT' OR r.test_id = :test) AND u.tip_testa_id = t.tip_testa_id))
                ORDER BY CASE WHEN q.stanje = 'U_TOKU' THEN 0 WHEN sm.ulaz_otvoren IS NOT NULL THEN 1 ELSE 2 END, t.id
                LIMIT 1""", new MapSqlParameterSource("datum", t.getDatum()).addValue("test", t.getId())
                        .addValue("student", p.getStudent().getId()),
                (rs, i) -> new SledeciTest(rs.getLong(1), rs.getString(2), rs.getTimestamp(3) != null));
        return l.isEmpty() ? null : l.get(0);
    }

    void proveriIzmenu(Kontekst k, Long uredjajId) {
        TestPrimerak p = k.primerak();
        proveriRacunar(k, uredjajId);
        if (p.getStanje() == StanjePrimerka.PREDAT || p.getStanje() == StanjePrimerka.PONISTEN) {
            throw new SystemException(PREDAT, HttpStatus.CONFLICT);
        }
        if (k.smena().getZatvorena() != null) throw new SystemException(ISTEKLO, HttpStatus.CONFLICT);
        if (p.getStanje() != StanjePrimerka.U_TOKU || k.smena().getPokrenuta() == null) {
            throw new SystemException(NIJE_U_TOKU, HttpStatus.CONFLICT);
        }
        if (!Objects.equals(p.getAktivniUredjajId(), uredjajId)) throw new SystemException(DRUGI_UREDJAJ, HttpStatus.CONFLICT);
        LocalDateTime sada = LocalDateTime.now(clock);
        // smena pročitana pre zastoja: izmena se prima, rok će pomeriti nadoknada (NadoknadaZastoja)
        if (StanjeTesta.istekao(k.smena(), p, sada) && !nadoknada.zastoj(k.smena(), sada)) {
            throw new SystemException(ISTEKLO, HttpStatus.CONFLICT);
        }
    }

    /**
     * Unos jednog zadatka: samo ključevi polja šeme; BROJ i TEKST tekst do {@value #MAX_TEKST} znakova, JEDAN_TACAN id
     * opcije, VISE_TACNIH lista različitih id-jeva opcija (čuva se sortirana); {@code null} i prazno brišu polje.
     */
    static Map<String, Object> proveriUnos(List<Polje> polja, Map<String, Object> uneto) {
        Map<String, Object> rezultat = new LinkedHashMap<>();
        if (uneto == null) return rezultat;
        Map<String, Polje> poKljucu = new HashMap<>();
        polja.forEach(p -> poKljucu.put(p.kljuc(), p));
        for (var e : uneto.entrySet()) {
            Polje p = poKljucu.get(e.getKey());
            if (p == null) throw OnlineTestService.bad("Neispravan format podataka.");
            Object v = e.getValue();
            if (v == null) continue;
            switch (p.tip()) {
                case BROJ, TEKST -> {
                    if (!(v instanceof String s)) throw OnlineTestService.bad("Neispravan format podataka.");
                    if (s.length() > MAX_TEKST) throw OnlineTestService.bad("Odgovor je predugačak.");
                    if (!s.isBlank()) rezultat.put(e.getKey(), s);
                }
                case JEDAN_TACAN -> {
                    Long id = ceo(v);
                    if (id == null || !opcije(p).contains(id)) throw OnlineTestService.bad("Neispravan format podataka.");
                    rezultat.put(e.getKey(), id);
                }
                case VISE_TACNIH -> {
                    if (!(v instanceof List<?> l)) throw OnlineTestService.bad("Neispravan format podataka.");
                    TreeSet<Long> ids = new TreeSet<>();
                    for (Object o : l) {
                        Long id = ceo(o);
                        if (id == null || !opcije(p).contains(id) || !ids.add(id)) {
                            throw OnlineTestService.bad("Neispravan format podataka.");
                        }
                    }
                    if (!ids.isEmpty()) rezultat.put(e.getKey(), new ArrayList<>(ids));
                }
            }
        }
        return rezultat;
    }

    private static Set<Long> opcije(Polje p) {
        Set<Long> s = new HashSet<>();
        if (p.opcije() != null) for (PoljeOpcija o : p.opcije()) if (o.id() != null) s.add(o.id());
        return s;
    }

    private static Long ceo(Object o) {
        if (o instanceof Integer i) return i.longValue();
        if (o instanceof Long l) return l;
        return null;
    }

    private PolaganjeStudenta stanje(Kontekst k, Long uredjajId) {
        Test t = k.test();
        TestSmena s = k.smena();
        TestPrimerak p = k.primerak();
        Student st = p.getStudent();
        FazaTesta faza = StanjeTesta.faza(s, p);
        List<ZadatakTesta> zadaci = null;
        if (faza == FazaTesta.U_TOKU) {
            zadaci = new ArrayList<>();
            for (TestPrimerakZadatak z : zadatakRepository.findByPrimerakIdOrderByRb(p.getId())) {
                SnimakZadatkaTesta sn = TestJson.snimak(z.getSnimak());
                Map<String, Double> poeniPolja = BodovanjeZadatka.poeniPoPolju(sn.poljaZaUnos(), z.getMaxPoena());
                List<PoljeTesta> polja = sn.poljaZaUnos().stream().map(x -> new PoljeTesta(x.kljuc(), x.oznaka(), x.tip(),
                        x.odstupanje(), x.odstupanjeTip(), x.jedinica(), x.zanemariVelicinu(), x.zanemariRazmake(), x.opcije(),
                        x.zanemariVodeceNule(), x.poeni(), x.konacno(), poeniPolja.getOrDefault(x.kljuc(), 0.0))).toList();
                zadaci.add(new ZadatakTesta(z.getId(), z.getRb(), sn.stavka(), z.getMaxPoena(), sn.svgId(), sn.rucno(), polja,
                        TestJson.uneto(z.getOdgovori()), z.getRev(), z.getSacuvano()));
            }
        }
        boolean racunar = naRacunaru(uredjajId);
        LocalDateTime rok = StanjeTesta.rok(s, p);
        boolean potvrdjen = potvrda.vreme(p) != null;
        boolean dostupan = faza == FazaTesta.PREDATO && (t.isFajl() ? predatFajlVidljiv(t, p) : rezultatDozvoljen(t, p));
        SledeciTest sledeci = faza == FazaTesta.PREDATO && p.getStanje() == StanjePrimerka.PREDAT ? sledeci(t, p) : null;
        return new PolaganjeStudenta(t.getId(), t.getTipTesta().getNaziv(), t.getPredmet().getNaziv(), faza, st.getIme(),
                st.getPrezime(), st.getIndeks(), p.getGrupaTesta(), StanjeTesta.ms(rok, clock), clock.millis(),
                t.getMaxPoena() == null ? 0 : t.getMaxPoena(), zadaci == null ? null : List.copyOf(zadaci), p.getPredato(), racunar,
                t.isPotvrdaIdentiteta(), potvrdjen, dostupan, sledeci,
                faza == FazaTesta.U_TOKU ? fajlPrikaz.polaganje(t, p) : null);
    }
}
