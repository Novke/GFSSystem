package tri.novica.gfssystem.service.test;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.dto.fajltest.FajlStudentaKonzole;
import tri.novica.gfssystem.dto.test.online.*;
import tri.novica.gfssystem.entity.*;
import tri.novica.gfssystem.entity.banka.Varijanta;
import tri.novica.gfssystem.entity.prijava.NacinPrijave;
import tri.novica.gfssystem.entity.prijava.StudentskiUredjaj;
import tri.novica.gfssystem.entity.test.*;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.GrupaRepository;
import tri.novica.gfssystem.repository.StudentRepository;
import tri.novica.gfssystem.repository.TestRepository;
import tri.novica.gfssystem.repository.TipTestaRepository;
import tri.novica.gfssystem.repository.banka.VarijantaRepository;
import tri.novica.gfssystem.repository.prijava.StudentskiUredjajRepository;
import tri.novica.gfssystem.repository.fajltest.PredatiFajlRepository;
import tri.novica.gfssystem.repository.test.*;
import tri.novica.gfssystem.service.fajltest.BrisanjeFajlova;
import tri.novica.gfssystem.service.fajltest.FajlTestPrikaz;
import tri.novica.gfssystem.service.prijava.PrijavaRacunaraService;
import tri.novica.gfssystem.service.prijava.StudentskaPrijava;
import tri.novica.gfssystem.service.banka.KandidatiZadatka.StabloPredavanja;
import tri.novica.gfssystem.service.test.IzvlacenjeTesta.Kandidat;
import tri.novica.gfssystem.service.test.IzvlacenjeTesta.Mesto;
import tri.novica.gfssystem.utility.Nivo;
import tri.novica.gfssystem.utility.SkolskaGodina;
import tri.novica.gfssystem.utility.Utility;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.ToIntBiFunction;
import java.util.stream.Collectors;

/**
 * Online test za nastavnika (spec 8, 13; plan 4.2 i 4.3): pravljenje iz šablona, priprema (izvlačenje, studenti), tok
 * (ulaz, pokretanje, završetak, produženje, vraćanje, poništavanje) i konzola.
 * <p>
 * <b>Ključevi:</b> svaka izmena prvo zaključa red testa ({@code TestRepository.findByIdForUpdate}), pa primerke po id-ju,
 * pa varijante (izvlačenje); studentske izmene zaključavaju samo red primerka. Ko dira primerke jednog studenta na više
 * testova (ulaz studenta, „Vrati“, potvrda indeksa) zaključava ih pre svega ostalog, redom po id-ju testa
 * ({@link #zakljucajNepredate}), pa ciklusa nema. Vreme ide kroz {@link Clock}, slučajnost kroz {@link Random} bean (seme testa
 * za prvo izvlačenje).
 * <p>
 * <b>Istek:</b> vreme za rad je individualno: rok primerka je {@code max(usao, pokrenuta) + trajanje + produženje +
 * nadoknada zastoja} ({@link StanjeTesta#rok}). Primerak čiji je rok + 10 s prošao zaključava se sa onim što je sačuvano
 * ({@code ISTEK}), a smena se zatvara kad su svi ušli gotovi i nijedan neušli više ne čeka ({@link #obradiIstek}); to radi
 * zakazani posao ({@link IstekTestova}) i lenjo svako čitanje nastavnika.
 */
@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class OnlineTestService {

    public static final String NIJE_ONLINE = "Test nije online.";
    public static final String SAMO_PRIPREMA = "Test više nije u pripremi.";
    public static final String NEMA_KANDIDATA = "nema kandidata u banci.";
    public static final String BANKA_SE_MENJA = "Banka se upravo menja; pokušaj ponovo.";
    public static final String TEST_ZAVRSEN = "Test je završen.";
    public static final String BEZ_BANKE = "Test sa fajlom nema zadatke iz banke.";
    public static final String NEMA_PRIMERKA = "Primerak ne postoji.";
    /** Nastavnik može da otpremi fajl umesto studenta i dok je test u pripremi. */
    public static final String IMA_FAJL = "Student već ima otpremljen fajl na ovom testu, pa se ne uklanja.";
    /** Dopuna ugovora zakazivanja ispita 2: studente testa ispita menja samo servis ispita (spisak i smena idu zajedno). */
    public static final String DEO_ISPITA = "Test je deo ispita; studente menjaj na ispitu.";
    /** Premeštanje na ispitu: primerak se uklanja samo dok student nije ušao (DODELJEN). */
    public static final String VEC_RADIO = "Student je već radio test ovog ispita.";

    private static final SecureRandom KOD = new SecureRandom();
    /** Kazna varijante izvučene za drugu smenu istog testa ispita (veća od svake istorijske kazne jedinice). */
    static final int KAZNA_DRUGE_SMENE = 1000;

    private final TestRepository testRepository;
    private final TipTestaRepository tipTestaRepository;
    private final GrupaRepository grupaRepository;
    private final StudentRepository studentRepository;
    private final TestStavkaRepository stavkaRepository;
    private final TestSmenaRepository smenaRepository;
    private final TestIzborRepository izborRepository;
    private final TestPrimerakRepository primerakRepository;
    private final TestPrimerakZadatakRepository zadatakRepository;
    private final TestDogadjajRepository dogadjajRepository;
    private final VarijantaRepository varijantaRepository;
    private final StudentskiUredjajRepository uredjajRepository;
    private final SablonTestaService sablonService;
    private final KandidatiTesta kandidatiTesta;
    private final OcenjivanjeOnlineTesta ocenjivanje;
    private final PotvrdaIdentiteta potvrda;
    private final PrijavaRacunaraService prijavaRacunara;
    private final NamedParameterJdbcTemplate jdbc;
    private final NadoknadaZastoja nadoknada;
    private final FajlTestPrikaz fajlPrikaz;
    private final BrisanjeFajlova brisanjeFajlova;
    private final PredatiFajlRepository predatiRepository;
    private final Clock clock;
    private final Random random;

    // ================================================================ priprema

    /** Ko može da polaže: studenti grupe i stariji sa aktivnošću ili čekiranjem ove školske godine na predmetu sa grupom, ili sa oznakom „stariji“. */
    @Transactional(readOnly = true)
    public KandidatiStudenti kandidatiStudenti(Long grupaId, Long predmetId) {
        Grupa g = grupaRepository.findById(grupaId)
                .orElseThrow(() -> new SystemException("Grupa ne postoji! ID = " + grupaId, HttpStatus.NOT_FOUND));
        int godina = SkolskaGodina.tekuca(clock);
        MapSqlParameterSource p = new MapSqlParameterSource("g", grupaId)
                .addValue("predmet", predmetId == null ? -1L : predmetId)
                .addValue("od", SkolskaGodina.pocetak(godina)).addValue("do", SkolskaGodina.kraj(godina))
                .addValue("godinaUpisa", g.getGodinaUpisa() == null ? -1 : g.getGodinaUpisa());
        List<StudentKratko> grupa = jdbc.query("""
                SELECT s.id, s.ime, s.prezime, s.indeks, s.godina, s.stariji FROM studenti s
                WHERE s.grupa_id = :g ORDER BY s.prezime, s.ime, s.id""", p,
                (rs, i) -> new StudentKratko(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getInt(5), rs.getBoolean(6)));
        List<StudentKratko> stariji = jdbc.query("""
                SELECT s.id, s.ime, s.prezime, s.indeks, s.godina FROM studenti s JOIN grupe sg ON sg.id = s.grupa_id
                WHERE s.grupa_id <> :g AND sg.godina_upisa < :godinaUpisa AND (
                      s.stariji = TRUE
                   OR EXISTS (SELECT 1 FROM aktivnosti a JOIN predavanja pr ON pr.id = a.predavanje_id
                              WHERE a.student_id = s.id AND pr.grupa_id = :g AND pr.predmet_id = :predmet
                                AND pr.datum BETWEEN :od AND :do)
                   OR EXISTS (SELECT 1 FROM cekiranja c JOIN predavanja pr ON pr.id = c.predavanje_id
                              WHERE c.student_id = s.id AND pr.grupa_id = :g AND pr.predmet_id = :predmet
                                AND pr.datum BETWEEN :od AND :do))
                ORDER BY s.prezime, s.ime, s.id""", p,
                (rs, i) -> new StudentKratko(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getInt(5), true));
        return new KandidatiStudenti(grupa, stariji);
    }

    /** „Generiši“: test u pripremi sa prepisom stavki šablona, jednom smenom, izvučenim zadacima i primercima. */
    public OnlineTest kreiraj(NoviOnlineTestCmd cmd) {
        return kreiraj(cmd, null, null, Set.of());
    }

    /**
     * Test smene ispita (spec zakazivanja ispita 3.6): kao {@link #kreiraj(NoviOnlineTestCmd)}, test pamti smenu ispita i test
     * ispita, a izvlačenje izbegava varijante {@code izbegni} (izvučene za testove drugih smena istog testa ispita) kad u banci
     * ima drugih kandidata (kazna, ne zabrana: bez dovoljno varijanti smene dele zadatke). Zove ga samo servis ispita, u svojoj
     * transakciji (red ispita je već zaključan; ovde se zaključava tek nov red testa).
     */
    public OnlineTest kreirajZaIspit(NoviOnlineTestCmd cmd, Long ispitSmenaId, Long ispitTestId, Set<Long> izbegni) {
        return kreiraj(cmd, ispitSmenaId, ispitTestId, izbegni == null ? Set.of() : izbegni);
    }

    private OnlineTest kreiraj(NoviOnlineTestCmd cmd, Long ispitSmenaId, Long ispitTestId, Set<Long> izbegni) {
        if (cmd == null || cmd.sablonId() == null) throw bad("Šablon je obavezan.");
        SablonTesta sablon = sablonService.ucitaj(cmd.sablonId());
        if (sablon.isArhiviran()) throw bad("Šablon je arhiviran.");
        Grupa grupa = grupaRepository.findById(cmd.grupaId() == null ? -1 : cmd.grupaId())
                .orElseThrow(() -> new SystemException("Grupa ne postoji! ID = " + cmd.grupaId(), HttpStatus.NOT_FOUND));
        TipTesta tip = tipTestaRepository.findById(cmd.tipTestaId() == null ? -1 : cmd.tipTestaId())
                .orElseThrow(() -> new SystemException("Tip testa ne postoji! ID = " + cmd.tipTestaId(), HttpStatus.NOT_FOUND));
        Predmet predmet = sablon.getPredmet();
        if (!tip.getPredmet().getId().equals(predmet.getId())) throw bad("Tip testa ne pripada predmetu šablona.");
        if (!Boolean.TRUE.equals(tip.getAktivan())) throw bad("Tip testa nije aktivan!");
        if (cmd.datum() == null) throw bad("Datum je obavezan.");
        int trajanje = cmd.trajanjeMin() == null ? sablon.getTrajanjeMin() : cmd.trajanjeMin();
        if (trajanje < 5 || trajanje > 300) throw bad("Trajanje mora biti od 5 do 300 minuta.");
        RezimTesta rezim = cmd.rezim() == null ? sablon.getRezim() : cmd.rezim();
        int brojGrupa = rezim == RezimTesta.GRUPE ? (cmd.brojGrupa() == null ? sablon.getBrojGrupa() : cmd.brojGrupa()) : 1;
        if (brojGrupa < 1 || brojGrupa > 4) throw bad("Broj grupa testa mora biti od 1 do 4.");
        List<Student> studenti = studenti(grupa, cmd.studentIds());
        int max = SablonTestaService.maxPoena(sablon);
        if (sablon.getPragProlaza() != null && sablon.getPragProlaza() > max) {
            throw bad("Prag prolaza mora biti između 0 i maksimalnog broja poena.");
        }

        Test t = new Test();
        t.setPredmet(predmet);
        t.setGrupa(grupa);
        t.setTipTesta(tip);
        t.setDatum(cmd.datum());
        t.setMaxPoena(max);
        t.setPragProlaza(sablon.getPragProlaza());
        t.setPregledan(false);
        t.setNacin(NacinTesta.ONLINE);
        t.setSablonId(sablon.getId());
        t.setRezim(rezim);
        t.setTrajanjeMin(trajanje);
        t.setSeme(random.nextLong());
        t.setSamoRacunar(cmd.samoRacunar() == null || cmd.samoRacunar());
        t.setPotvrdaIdentiteta(cmd.potvrdaIdentiteta() == null ? sablon.isPotvrdaIdentiteta() : cmd.potvrdaIdentiteta());
        t.setPrikazPoena(cmd.prikazPoena() == null ? sablon.getPrikazPoena() : cmd.prikazPoena());
        t.setPrikazNetacnih(cmd.prikazNetacnih() == null ? sablon.isPrikazNetacnih() : cmd.prikazNetacnih());
        if (rezim == RezimTesta.GRUPE) t.generisiGrupe(brojGrupa);
        else t.setGrupe(new LinkedHashSet<>());
        t.setIspitSmenaId(ispitSmenaId);
        t.setIspitTestId(ispitTestId);
        t = testRepository.saveAndFlush(t);
        Test test = testRepository.findByIdForUpdate(t.getId()).orElseThrow();

        for (SablonStavka ss : sablon.getStavke()) {
            TestStavka st = new TestStavka();
            st.setTestId(test.getId());
            st.setRb(ss.getRb());
            st.setNaziv(ss.getNaziv());
            st.setPoeni(ss.getPoeni());
            st.setBroj(ss.getBroj());
            st.setNivoi(ss.getNivoi());
            st.setIstiTip(ss.isIstiTip());
            st.setRucno(ss.isRucno());
            st.setIzvori(TestJson.uJson(new ArrayList<>(ss.getIzvori())));
            stavkaRepository.save(st);
        }
        TestSmena smena = new TestSmena();
        smena.setTestId(test.getId());
        smena.setRb(1);
        smenaRepository.save(smena);
        stavkaRepository.flush();

        // studenti redom kao u spisku grupe (prezime, ime), da raspodela po semenu ne zavisi od redosleda u zahtevu
        List<Student> redom = new ArrayList<>(studenti);
        redom.sort(Comparator.comparing(Student::getPrezime, Comparator.nullsLast(String::compareTo))
                .thenComparing(Student::getIme, Comparator.nullsLast(String::compareTo)).thenComparing(Student::getId));
        generisi(test, smena, redom, new Random(test.getSeme()), izbegni);
        log.info("Online test napravljen: id={}, sablon={}, studenata={}", test.getId(), sablon.getId(), redom.size());
        return online(test);
    }

    /** Ko polaže nov test: od 1 do 300 studenata koji smeju na nastavu grupe. */
    List<Student> studenti(Grupa grupa, List<Long> ids) {
        Set<Long> studentIds = new LinkedHashSet<>(ids == null ? List.of() : ids);
        if (studentIds.contains(null) || studentIds.isEmpty() || studentIds.size() > 300) {
            throw bad("Test polaže od 1 do 300 studenata.");
        }
        List<Student> studenti = studentRepository.findAllById(studentIds);
        if (studenti.size() != studentIds.size()) throw new SystemException("Student ne postoji.", HttpStatus.NOT_FOUND);
        for (Student s : studenti) {
            if (!Utility.smeNaNastavuGrupe(s, grupa)) {
                throw bad("Student " + s.getIndeks() + " ne pripada grupi " + grupa.getNaziv());
            }
        }
        return studenti;
    }

    /**
     * Prvo izvlačenje: grupe testa (GRUPE), plan po stavci i primerci sa snimcima. Stavka bez kandidata je 409.
     */
    private void generisi(Test test, TestSmena smena, List<Student> studenti, Random r, Set<Long> izbegni) {
        List<TestStavka> stavke = stavkaRepository.findByTestIdOrderByRb(test.getId());
        StabloPredavanja stablo = kandidatiTesta.stablo(test.getPredmet().getId());
        List<Long> ids = studenti.stream().map(Student::getId).toList();
        Map<Long, Set<Long>> istorija = istorija(test, ids);
        Set<Long> objavljena = new HashSet<>(zadatakRepository.objavljenaResenja(test.getPredmet().getId(), test.getId()));
        boolean grupe = test.getRezim() == RezimTesta.GRUPE;
        List<TestGrupa> grupeTesta = grupeTesta(test);
        Map<Long, TestGrupa> grupaStudenta = grupe ? IzvlacenjeTesta.uGrupe(ids, grupeTesta, r) : Map.of();
        List<Object> jedinice = grupe ? new ArrayList<>(grupeTesta) : new ArrayList<>(ids);
        ToIntBiFunction<Object, Long> osnovna = kazna(grupe, grupaStudenta, istorija, objavljena);
        // varijante drugih smena istog testa ispita: jaka kazna, pa se uzimaju tek kad drugih nema
        ToIntBiFunction<Object, Long> kazna = izbegni.isEmpty() ? osnovna
                : (j, v) -> osnovna.applyAsInt(j, v) + (izbegni.contains(v) ? KAZNA_DRUGE_SMENE : 0);

        Map<Object, Set<Long>> zauzeto = new HashMap<>();
        Map<Long, IzvlacenjeTesta.PlanStavke<Object>> planovi = new LinkedHashMap<>();
        for (TestStavka st : stavke) {
            KandidatiTesta.OpisStavke opis = opis(stablo, st, test);
            int potrebno = (grupe ? grupeTesta.size() : 1) * st.getBroj();
            var plan = IzvlacenjeTesta.planiraj(opis.stavka(), st.getIzabraniNivo(), potrebno, jedinice, Map.of(),
                    zauzeto, kazna, r);
            if (plan.nivo() == null || plan.izbor().size() < jedinice.size() * st.getBroj()) {
                throw new SystemException("Stavka „" + st.getNaziv() + "“ " + NEMA_KANDIDATA, HttpStatus.CONFLICT);
            }
            st.setIzabraniNivo(plan.nivo());
            planovi.put(st.getId(), plan);
            for (int m = 0; m < st.getBroj(); m++) {
                if (grupe) {
                    for (TestGrupa g : grupeTesta) {
                        Kandidat k = plan.izbor().get(new Mesto<>(g, m));
                        izborRepository.save(izbor(test, smena, g, st, m, k.tipId(), k.varijantaId()));
                    }
                } else {
                    izborRepository.save(izbor(test, smena, null, st, m, plan.tipovi().get(m), null));
                }
            }
        }
        stavkaRepository.saveAll(stavke);
        Map<Long, Varijanta> varijante = zakljucajIUcitaj(planovi.values().stream()
                .flatMap(p -> p.izbor().values().stream()).map(Kandidat::varijantaId).collect(Collectors.toSet()));

        for (Student s : studenti) {
            TestPrimerak p = new TestPrimerak();
            p.setTestId(test.getId());
            p.setStudent(s);
            p.setSmenaId(smena.getId());
            p.setGrupaTesta(grupe ? grupaStudenta.get(s.getId()) : null);
            p = primerakRepository.save(p);
            Object j = grupe ? grupaStudenta.get(s.getId()) : s.getId();
            int rb = 1;
            for (TestStavka st : stavke) {
                var plan = planovi.get(st.getId());
                for (int m = 0; m < st.getBroj(); m++) {
                    Kandidat k = plan.izbor().get(new Mesto<>(j, m));
                    zadatakRepository.save(zadatak(p, rb++, st, m, varijante.get(k.varijantaId())));
                }
            }
        }
        zadatakRepository.flush();
    }

    /** „Izvuci ponovo“, „Izaberi tip“, „Izaberi nivo“, „Izaberi varijantu“ (plan 4.2), samo u pripremi. */
    public OnlineTest izvuci(Long testId, IzvuciCmd cmd) {
        Test test = zakljucaj(testId);
        if (test.isFajl()) throw conflict(BEZ_BANKE);
        TestSmena smena = smena(test);
        if (StanjeTesta.stanje(smena) != StanjeOnline.PRIPREMA) throw conflict(SAMO_PRIPREMA);
        if (cmd == null || cmd.stavkaId() == null) throw bad("Stavka je obavezna.");
        List<TestStavka> stavke = stavkaRepository.findByTestIdOrderByRb(test.getId());
        TestStavka st = stavke.stream().filter(s -> s.getId().equals(cmd.stavkaId())).findFirst()
                .orElseThrow(() -> new SystemException("Stavka ne postoji.", HttpStatus.NOT_FOUND));
        boolean grupe = test.getRezim() == RezimTesta.GRUPE;
        List<TestGrupa> grupeTesta = grupeTesta(test);
        if (cmd.grupaTesta() != null && (!grupe || !grupeTesta.contains(cmd.grupaTesta()))) {
            throw bad("Grupa testa ne postoji u testu.");
        }
        if (cmd.mesto() != null && (cmd.mesto() < 0 || cmd.mesto() >= st.getBroj())) throw bad("Mesto ne postoji u stavci.");
        StabloPredavanja stablo = kandidatiTesta.stablo(test.getPredmet().getId());
        KandidatiTesta.OpisStavke opis = opis(stablo, st, test);

        List<TestPrimerak> primerci = primerakRepository.zaTestForUpdate(test.getId());
        Map<Long, List<TestPrimerakZadatak>> zadaciPoPrimerku = zadatakRepository
                .zaPrimerke(primerci.stream().map(TestPrimerak::getId).toList()).stream()
                .collect(Collectors.groupingBy(TestPrimerakZadatak::getPrimerakId, LinkedHashMap::new, Collectors.toList()));
        List<TestIzbor> izbor = izborRepository.findByTestIdOrderByStavkaIdAscGrupaTestaAscMestoAsc(test.getId()).stream()
                .filter(i -> i.getStavkaId().equals(st.getId())).toList();

        Integer nivo = st.getIzabraniNivo();
        boolean sveMesta = cmd.mesto() == null;
        if (cmd.nivo() != null) {
            Nivo.proveri(cmd.nivo());
            if (!IzvlacenjeTesta.dozvoljeni(SablonTestaService.nivoiIzKolone(st.getNivoi())).contains(cmd.nivo())) {
                throw bad("Nivo nije dozvoljen za stavku.");
            }
            nivo = cmd.nivo();
            st.setIzabraniNivo(nivo);
            stavkaRepository.save(st);
        }
        final int n = nivo == null ? Nivo.PODRAZUMEVANI : nivo;
        LinkedHashMap<Long, List<Kandidat>> poTipu = IzvlacenjeTesta.zaNivo(opis.stavka(), n);
        if (poTipu.isEmpty()) throw conflict("Stavka „" + st.getNaziv() + "“ " + NEMA_KANDIDATA);
        if (cmd.tipId() != null && !poTipu.containsKey(cmd.tipId())) throw bad("Tip nije u izvorima stavke.");

        // jedinice i trenutne dodele po mestu
        Map<Object, List<TestPrimerak>> primerciJedinice = new LinkedHashMap<>();
        if (grupe) {
            for (TestGrupa g : grupeTesta) primerciJedinice.put(g, new ArrayList<>());
            primerci.stream().filter(p -> p.getStanje() != StanjePrimerka.PONISTEN)
                    .forEach(p -> primerciJedinice.computeIfAbsent(p.getGrupaTesta(), x -> new ArrayList<>()).add(p));
        } else {
            primerci.forEach(p -> primerciJedinice.put(p.getStudent().getId(), List.of(p)));
        }
        List<Object> ciljane = grupe && cmd.grupaTesta() != null ? List.of(cmd.grupaTesta())
                : new ArrayList<>(primerciJedinice.keySet());
        Map<Long, Set<Long>> istorija = istorija(test, primerci.stream().map(p -> p.getStudent().getId()).toList());
        Set<Long> objavljena = new HashSet<>(zadatakRepository.objavljenaResenja(test.getPredmet().getId(), test.getId()));
        Map<Long, TestGrupa> grupaStudenta = new HashMap<>();
        primerci.forEach(p -> grupaStudenta.put(p.getStudent().getId(), p.getGrupaTesta()));
        ToIntBiFunction<Object, Long> istorijskaKazna = kazna(grupe, grupaStudenta, istorija, objavljena);

        Random r = new Random(random.nextLong());
        List<Integer> mesta = sveMesta ? java.util.stream.IntStream.range(0, st.getBroj()).boxed().toList() : List.of(cmd.mesto());
        List<Long> redTipova = new ArrayList<>(poTipu.keySet());
        List<Long> noviTipovi = st.isIstiTip() && cmd.tipId() == null && (cmd.nivo() != null || ciljane.size() == primerciJedinice.size())
                ? IzvlacenjeTesta.tipoviPoMestima(redTipova, st.getBroj(), r) : null;

        Map<Object, Map<Integer, Long>> trenutno = trenutneVarijante(st, primerciJedinice, zadaciPoPrimerku, izbor, grupe);
        Map<Mesto<Object>, Long> nove = new LinkedHashMap<>();
        Map<Integer, Long> tipMesta = new HashMap<>();
        for (int m : mesta) {
            final int mesto = m;
            Long tip;
            if (cmd.tipId() != null) tip = cmd.tipId();
            else if (!st.isIstiTip()) tip = null;
            else if (noviTipovi != null) tip = noviTipovi.get(m);
            else tip = izbor.stream().filter(i -> i.getMesto() == mesto && i.getTipId() != null).map(TestIzbor::getTipId)
                    .filter(poTipu::containsKey).findFirst().orElse(redTipova.get(r.nextInt(redTipova.size())));
            tipMesta.put(m, tip);

            if (cmd.varijantaId() != null) {
                if (!grupe || cmd.grupaTesta() == null || cmd.mesto() == null) {
                    throw bad("Varijanta se bira samo za jednu grupu testa i jedno mesto.");
                }
                boolean kandidat = poTipu.values().stream().flatMap(List::stream).anyMatch(k -> k.varijantaId() == cmd.varijantaId());
                if (!kandidat) throw bad("Varijanta nije kandidat stavke.");
                nove.put(new Mesto<>(cmd.grupaTesta(), m), cmd.varijantaId());
                Kandidat izabran = poTipu.values().stream().flatMap(List::stream)
                        .filter(k -> k.varijantaId() == cmd.varijantaId()).findFirst().orElseThrow();
                tipMesta.put(m, izabran.tipId());
                continue;
            }
            Map<Long, Integer> brojac = new HashMap<>();
            for (Object j : primerciJedinice.keySet()) {
                if (ciljane.contains(j)) continue;
                Long v = trenutno.getOrDefault(j, Map.of()).get(m);
                if (v != null) brojac.merge(v, 1, Integer::sum);
            }
            var d = IzvlacenjeTesta.rasporedi(ciljane,
                    j -> tip != null ? poTipu.getOrDefault(tip, List.of())
                            : poTipu.get(redTipova.get(r.nextInt(redTipova.size()))),
                    brojac,
                    j -> zauzetoOsim(j, st.getId(), mesto, primerciJedinice, zadaciPoPrimerku, grupe, izbor),
                    (j, v) -> istorijskaKazna.applyAsInt(j, v)
                            + (Objects.equals(trenutno.getOrDefault(j, Map.of()).get(mesto), v) ? 1000 : 0),
                    r);
            d.izbor().forEach((j, k) -> nove.put(new Mesto<>(j, mesto), k.varijantaId()));
        }

        Map<Long, Varijanta> varijante = zakljucajIUcitaj(new HashSet<>(nove.values()));
        // plan izvlačenja
        for (TestIzbor i : izbor) {
            if (!mesta.contains(i.getMesto())) continue;
            if (grupe) {
                Long v = nove.get(new Mesto<>((Object) i.getGrupaTesta(), i.getMesto()));
                if (v != null) {
                    i.setVarijantaId(v);
                    i.setTipId(varijante.get(v).getGrupa().getId());
                }
            } else {
                i.setTipId(tipMesta.get(i.getMesto()));
            }
        }
        izborRepository.saveAll(izbor);
        // primerci
        for (var e : primerciJedinice.entrySet()) {
            for (TestPrimerak p : e.getValue()) {
                for (TestPrimerakZadatak z : zadaciPoPrimerku.getOrDefault(p.getId(), List.of())) {
                    if (!st.getId().equals(z.getStavkaId())) continue;
                    Long v = nove.get(new Mesto<>(e.getKey(), z.getMesto()));
                    if (v == null) continue;
                    postaviVarijantu(z, st, varijante.get(v));
                }
            }
        }
        zadatakRepository.saveAll(zadaciPoPrimerku.values().stream().flatMap(List::stream).toList());
        return online(test);
    }

    /** Student dodat naknadno (zakasnio, nije bio na spisku): u svakom stanju osim ZAVRSEN; test ispita je 409. */
    public OnlineTest dodajStudenta(Long testId, StudentIdCmd cmd) {
        Test test = zakljucaj(testId);
        if (test.getIspitTestId() != null) throw conflict(DEO_ISPITA);
        if (cmd == null || cmd.studentId() == null) throw bad("Student je obavezan.");
        return dodaj(test, cmd.studentId());
    }

    /**
     * Dodaje studenta na test ispita (premeštanje, „Pusti u ovu smenu”, dodavanje na spisak posle pripreme). Pozivalac je već
     * zaključao red ispita i ovaj test; pravila su ista kao {@link #dodajStudenta} (ZAVRSEN 409, već na testu 409).
     */
    public OnlineTest dodajStudentaIspita(Long testId, Long studentId) {
        return dodaj(zakljucaj(testId), studentId);
    }

    private OnlineTest dodaj(Test test, Long studentId) {
        TestSmena smena = smena(test);
        obradiIstek(test, smena);
        if (StanjeTesta.stanje(smena) == StanjeOnline.ZAVRSEN) throw conflict(TEST_ZAVRSEN);
        if (studentId == null) throw bad("Student je obavezan.");
        Student s = studentRepository.findById(studentId)
                .orElseThrow(() -> new SystemException("Student ne postoji! ID = " + studentId, HttpStatus.NOT_FOUND));
        if (!Utility.smeNaNastavuGrupe(s, test.getGrupa())) {
            throw bad("Student " + s.getIndeks() + " ne pripada grupi " + test.getGrupa().getNaziv());
        }
        if (primerakRepository.findByTestIdAndStudentId(test.getId(), s.getId()).isPresent()) {
            throw conflict("Student je već na testu.");
        }
        if (test.isFajl()) {
            TestPrimerak p = new TestPrimerak();
            p.setTestId(test.getId());
            p.setStudent(s);
            p.setSmenaId(smena.getId());
            primerakRepository.save(p);
            log.info("Student dodat na test sa fajlom: test={}, student={}", test.getId(), s.getId());
            return online(test);
        }
        List<TestPrimerak> primerci = primerakRepository.zaTestForUpdate(test.getId());
        List<TestStavka> stavke = stavkaRepository.findByTestIdOrderByRb(test.getId());
        List<TestIzbor> izbor = izborRepository.findByTestIdOrderByStavkaIdAscGrupaTestaAscMestoAsc(test.getId());
        Map<Long, List<TestPrimerakZadatak>> zadaciPoPrimerku = zadatakRepository
                .zaPrimerke(primerci.stream().map(TestPrimerak::getId).toList()).stream()
                .collect(Collectors.groupingBy(TestPrimerakZadatak::getPrimerakId));
        boolean grupe = test.getRezim() == RezimTesta.GRUPE;

        TestPrimerak p = new TestPrimerak();
        p.setTestId(test.getId());
        p.setStudent(s);
        p.setSmenaId(smena.getId());
        Map<Long, Varijanta> varijante;
        Map<String, Long> izabrano = new LinkedHashMap<>();   // "stavka:mesto" -> varijanta
        if (grupe) {
            List<TestGrupa> grupeTesta = grupeTesta(test);
            Map<TestGrupa, Integer> velicine = new HashMap<>();
            primerci.stream().filter(x -> x.getStanje() != StanjePrimerka.PONISTEN)
                    .forEach(x -> velicine.merge(x.getGrupaTesta(), 1, Integer::sum));
            TestGrupa g = IzvlacenjeTesta.najmanjaGrupa(grupeTesta, velicine);
            p.setGrupaTesta(g);
            izbor.stream().filter(i -> i.getGrupaTesta() == g)
                    .forEach(i -> izabrano.put(i.getStavkaId() + ":" + i.getMesto(), i.getVarijantaId()));
        } else {
            StabloPredavanja stablo = kandidatiTesta.stablo(test.getPredmet().getId());
            Set<Long> istorija = istorija(test, List.of(s.getId())).getOrDefault(s.getId(), Set.of());
            Set<Long> objavljena = new HashSet<>(zadatakRepository.objavljenaResenja(test.getPredmet().getId(), test.getId()));
            Set<Long> zauzeto = new HashSet<>();
            Random r = new Random(random.nextLong());
            for (TestStavka st : stavke) {
                KandidatiTesta.OpisStavke opis = opis(stablo, st, test);
                int n = st.getIzabraniNivo() == null ? Nivo.PODRAZUMEVANI : st.getIzabraniNivo();
                LinkedHashMap<Long, List<Kandidat>> poTipu = IzvlacenjeTesta.zaNivo(opis.stavka(), n);
                if (poTipu.isEmpty()) throw conflict("Stavka „" + st.getNaziv() + "“ " + NEMA_KANDIDATA);
                List<Long> redTipova = new ArrayList<>(poTipu.keySet());
                for (int m = 0; m < st.getBroj(); m++) {
                    final int mesto = m;
                    Long tip = izbor.stream().filter(i -> i.getStavkaId().equals(st.getId()) && i.getMesto() == mesto)
                            .map(TestIzbor::getTipId).filter(Objects::nonNull).filter(poTipu::containsKey).findFirst().orElse(null);
                    List<Kandidat> skup = tip != null ? poTipu.get(tip) : poTipu.get(redTipova.get(r.nextInt(redTipova.size())));
                    Map<Long, Integer> brojac = new HashMap<>();
                    zadaciPoPrimerku.values().stream().flatMap(List::stream)
                            .filter(z -> st.getId().equals(z.getStavkaId()) && z.getMesto() == mesto)
                            .forEach(z -> brojac.merge(z.getVarijantaId(), 1, Integer::sum));
                    var d = IzvlacenjeTesta.rasporedi(List.of((Object) s.getId()), j -> skup, brojac, j -> zauzeto,
                            (j, v) -> (istorija.contains(v) ? 1 : 0) + (objavljena.contains(v) ? 1 : 0), r);
                    Kandidat k = d.izbor().get(s.getId());
                    zauzeto.add(k.varijantaId());
                    izabrano.put(st.getId() + ":" + m, k.varijantaId());
                }
            }
        }
        if (izabrano.values().stream().anyMatch(Objects::isNull)) throw conflict(BANKA_SE_MENJA);
        p = primerakRepository.save(p);
        // snimak se prepisuje iz postojećeg primerka iste grupe kad ga ima (isti zadaci kao ostali), inače iz banke
        Map<String, TestPrimerakZadatak> uzor = new HashMap<>();
        if (grupe) {
            TestGrupa g = p.getGrupaTesta();
            primerci.stream().filter(x -> x.getGrupaTesta() == g).findFirst().ifPresent(x ->
                    zadaciPoPrimerku.getOrDefault(x.getId(), List.of()).forEach(z -> uzor.put(z.getStavkaId() + ":" + z.getMesto(), z)));
        }
        Set<Long> izBanke = new HashSet<>();
        izabrano.forEach((k, v) -> {
            TestPrimerakZadatak u = uzor.get(k);
            if (u == null || !u.getVarijantaId().equals(v)) izBanke.add(v);
        });
        varijante = izBanke.isEmpty() ? Map.of() : zakljucajIUcitaj(izBanke);
        int rb = 1;
        for (TestStavka st : stavke) {
            for (int m = 0; m < st.getBroj(); m++) {
                String kljuc = st.getId() + ":" + m;
                Long v = izabrano.get(kljuc);
                TestPrimerakZadatak u = uzor.get(kljuc);
                TestPrimerakZadatak z;
                if (u != null && u.getVarijantaId().equals(v)) {
                    z = new TestPrimerakZadatak();
                    z.setPrimerakId(p.getId());
                    z.setRb(rb++);
                    z.setStavkaId(st.getId());
                    z.setMesto(m);
                    z.setVarijantaId(v);
                    z.setSnimak(u.getSnimak());
                    z.setMaxPoena(u.getMaxPoena());
                } else {
                    z = zadatak(p, rb++, st, m, varijante.get(v));
                }
                zadatakRepository.save(z);
            }
        }
        log.info("Student dodat na online test: test={}, student={}", test.getId(), s.getId());
        return online(test);
    }

    /** Studenti testa (ili samo {@code studentId}) koji su istog datuma i na drugom online testu: rečenica po tom testu. */
    @Transactional(readOnly = true)
    public List<String> naDrugomTestuIstogDana(Long testId, Long studentId) {
        Map<String, List<String>> poTestu = new LinkedHashMap<>();
        for (Object[] r : primerakRepository.naDrugomTestuIstogDana(testId, studentId)) {
            poTestu.computeIfAbsent("„" + r[1] + "” (id " + r[0] + ")", k -> new ArrayList<>()).add(r[2] + " " + r[3] + " (" + r[4] + ")");
        }
        return poTestu.entrySet().stream()
                .map(e -> "Istog datuma i na testu " + e.getKey() + ": " + String.join(", ", e.getValue()) + ".").toList();
    }

    /** Uklanja studenta sa testa, samo u pripremi i dok nema otpremljen fajl; test ispita je 409. */
    public OnlineTest ukloniStudenta(Long testId, Long studentId) {
        Test test = zakljucaj(testId);
        if (test.getIspitTestId() != null) throw conflict(DEO_ISPITA);
        if (StanjeTesta.stanje(smena(test)) != StanjeOnline.PRIPREMA) throw conflict(SAMO_PRIPREMA);
        TestPrimerak p = primerakRepository.findByTestIdAndStudentId(test.getId(), studentId)
                .orElseThrow(() -> new SystemException("Student nije na testu.", HttpStatus.NOT_FOUND));
        if (predatiRepository.countByPrimerakId(p.getId()) > 0) throw conflict(IMA_FAJL);
        zadatakRepository.obrisiZaPrimerak(p.getId());
        brisanjeFajlova.obrisiZaPrimerak(test, p);
        primerakRepository.delete(p);
        primerakRepository.flush();
        return online(test);
    }

    /**
     * Uklanja studenta sa testa ispita (premeštanje u drugu smenu, uklanjanje sa spiska, odjava): samo primerak u kom student
     * nije ni ušao (DODELJEN), u svakom stanju testa (i kad je smena stare smene završena: student u nju nije došao); ušao,
     * predat ili poništen primerak je 409 {@value #VEC_RADIO}. Bez primerka ne radi ništa. Pozivalac drži red ispita i ovaj test.
     */
    public void ukloniStudentaIspita(Long testId, Long studentId) {
        Test test = zakljucaj(testId);
        Optional<TestPrimerak> p = primerakRepository.zaTestIStudentaForUpdate(test.getId(), studentId);
        if (p.isEmpty()) return;
        if (p.get().getStanje() != StanjePrimerka.DODELJEN) throw conflict(VEC_RADIO);
        zadatakRepository.obrisiZaPrimerak(p.get().getId());
        primerakRepository.delete(p.get());
        primerakRepository.flush();
        log.info("Student uklonjen sa testa ispita: test={}, student={}", test.getId(), studentId);
    }

    // ================================================================ tok

    public OnlineTest otvoriUlaz(Long testId, OtvoriUlazCmd cmd) {
        Test test = zakljucaj(testId);
        TestSmena smena = smena(test);
        if (StanjeTesta.stanje(smena) != StanjeOnline.PRIPREMA) throw conflict("Ulaz je već otvoren.");
        if (primerakRepository.countByTestId(test.getId()) == 0) throw conflict("Test nema studenata.");
        smena.setUlazOtvoren(LocalDateTime.now(clock));
        smena.setUlazniKod(cmd != null && Boolean.TRUE.equals(cmd.ulazniKod()) ? "%04d".formatted(KOD.nextInt(10_000)) : null);
        smenaRepository.save(smena);
        log.info("Online test: ulaz otvoren, test={}, kod={}", test.getId(), smena.getUlazniKod() != null);
        return online(test);
    }

    /** „Pokreni“: kapija (pre njega niko ne vidi zadatke) i osnovni rok smene; vreme svakom teče od ulaska ({@link StanjeTesta#rok}). */
    public OnlineTest pokreni(Long testId) {
        Test test = zakljucaj(testId);
        TestSmena smena = smena(test);
        StanjeOnline stanje = StanjeTesta.stanje(smena);
        if (stanje == StanjeOnline.PRIPREMA) throw conflict("Prvo otvori ulaz.");
        if (stanje != StanjeOnline.ULAZ) throw conflict("Test je već pokrenut.");
        LocalDateTime sada = LocalDateTime.now(clock);
        smena.setPokrenuta(sada);
        smena.setRok(sada.plusMinutes(test.getTrajanjeMin()));
        smena.setOtkucaj(sada);
        smenaRepository.save(smena);
        log.info("Online test pokrenut: test={}", test.getId());
        return online(test);
    }

    public OnlineTest zavrsi(Long testId) {
        Test test = zakljucaj(testId);
        TestSmena smena = smena(test);
        StanjeOnline stanje = StanjeTesta.stanje(smena);
        if (stanje == StanjeOnline.PRIPREMA) throw conflict("Test nije počeo.");
        if (stanje == StanjeOnline.ZAVRSEN) throw conflict(TEST_ZAVRSEN);
        zatvori(test, smena, LocalDateTime.now(clock));
        return online(test);
    }

    public KonzolaTesta produzi(Long testId, ProduziCmd cmd) {
        Test test = zakljucaj(testId);
        TestSmena smena = smena(test);
        obradiIstek(test, smena);
        StanjeOnline stanje = StanjeTesta.stanje(smena);
        if (stanje == StanjeOnline.PRIPREMA || stanje == StanjeOnline.ZAVRSEN) throw conflict("Test nije u toku.");
        if (cmd == null || cmd.minuti() == null || cmd.minuti() < 1 || cmd.minuti() > 120) {
            throw bad("Produženje je od 1 do 120 minuta.");
        }
        List<TestPrimerak> primerci = primerakRepository.zaTestForUpdate(test.getId());
        List<TestPrimerak> ciljani;
        if (cmd.primerakId() != null) {
            TestPrimerak p = primerci.stream().filter(x -> x.getId().equals(cmd.primerakId())).findFirst()
                    .orElseThrow(() -> new SystemException(NEMA_PRIMERKA, HttpStatus.NOT_FOUND));
            if (!StanjeTesta.otvoren(p)) throw conflict("Test je predat.");
            ciljani = List.of(p);
        } else {
            ciljani = primerci.stream().filter(StanjeTesta::otvoren).toList();
        }
        LocalDateTime sada = LocalDateTime.now(clock);
        for (TestPrimerak p : ciljani) {
            p.setProduzenjeMin(p.getProduzenjeMin() + cmd.minuti());
            dogadjaj(p, "PRODUZENJE", "+" + cmd.minuti() + " min", sada);
        }
        primerakRepository.saveAll(ciljani);
        return konzola(test, smena);
    }

    /** Vraća predat primerak u rad; čekaonica drugog testa u koju je student u međuvremenu ušao se oslobađa. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public KonzolaTesta vrati(Long testId, Long primerakId) {
        Test test = zakljucaj(testId);
        List<TestPrimerak> ostali = primerakRepository.studentPrimerka(primerakId, test.getId())
                .map(s -> zakljucajNepredate(s, test.getId())).orElse(List.of());
        TestSmena smena = smena(test);
        obradiIstek(test, smena);
        if (smena.getZatvorena() != null) throw conflict("Smena je zatvorena.");
        TestPrimerak p = primerak(test, primerakId);
        if (p.getStanje() != StanjePrimerka.PREDAT) throw conflict("Primerak nije predat.");
        p.setStanje(StanjePrimerka.U_TOKU);
        p.setPredato(null);
        p.setNacinPredaje(null);
        p.setPoeni(null);
        primerakRepository.save(p);
        ocenjivanje.obrisiPolaganje(test, p);
        LocalDateTime sada = LocalDateTime.now(clock);
        dogadjaj(p, "VRACEN", null, sada);
        ostali.forEach(q -> oslobodiCekaonicu(q, test, sada));
        return konzola(test, smena);
    }

    // ================================================================ student je u najviše jednom testu

    /**
     * Zaključava primerak studenta na ovom testu i sve njegove nepredate primerke na testovima sa nezatvorenom smenom, jedan po
     * jedan, redom po id-ju testa; vraća ostale. Dva istovremena ulaza istog studenta u različite testove tako idu jedan za
     * drugim. Transakcija pozivaoca je {@code READ_COMMITTED}: smene se čitaju posle ključeva i vide „Pokreni“ koje je
     * potvrđeno dok se čekalo.
     */
    List<TestPrimerak> zakljucajNepredate(Long studentId, Long testId) {
        SortedSet<Long> testovi = new TreeSet<>(primerakRepository.nepredatiTestovi(studentId));
        testovi.add(testId);
        List<TestPrimerak> ostali = new ArrayList<>();
        for (Long id : testovi) {
            primerakRepository.zaTestIStudentaForUpdate(id, studentId).filter(p -> !p.getTestId().equals(testId)).ifPresent(ostali::add);
        }
        return ostali;
    }

    /**
     * Primerak u čekaonici (ušao, smena nije pokrenuta) se vraća u DODELJEN jer je student u drugom testu: na „Pokreni“ mu sat ne
     * kreće, a kad ponovo uđe ima puno vreme od tog ulaska ({@link StanjeTesta#kasnjenje}). Uređaj i potvrda indeksa ostaju: isti
     * student je za istim računarom, pa potvrda i dalje važi i nasleđuje se ({@link PotvrdaIdentiteta}). Ostala stanja se ne diraju.
     */
    void oslobodiCekaonicu(TestPrimerak p, Test zbog, LocalDateTime sada) {
        if (p.getStanje() != StanjePrimerka.U_TOKU) return;
        TestSmena smena = smenaRepository.findById(p.getSmenaId()).orElseThrow();
        if (smena.getPokrenuta() != null || smena.getZatvorena() != null) return;
        p.setStanje(StanjePrimerka.DODELJEN);
        p.setUsao(null);
        p.setIp(null);
        primerakRepository.save(p);
        dogadjaj(p, "PRESAO", zbog.getTipTesta().getNaziv(), sada);
        log.info("Online test: čekaonica oslobođena, test={}, primerak={}, zbog testa={}", p.getTestId(), p.getId(), zbog.getId());
    }

    public KonzolaTesta ponisti(Long testId, Long primerakId, NapomenaCmd cmd) {
        Test test = zakljucaj(testId);
        TestSmena smena = smena(test);
        TestPrimerak p = primerak(test, primerakId);
        if (p.getStanje() == StanjePrimerka.PONISTEN) throw conflict("Primerak je već poništen.");
        String napomena = cmd == null || cmd.napomena() == null ? null : cmd.napomena().strip();
        if (napomena != null && napomena.length() > 500) throw bad("Napomena je predugačka.");
        p.setStanje(StanjePrimerka.PONISTEN);
        p.setNapomena(napomena == null || napomena.isEmpty() ? null : napomena);
        p.setPoeni(null);
        if (p.getPredato() == null) p.setPredato(LocalDateTime.now(clock));
        primerakRepository.save(p);
        ocenjivanje.obrisiPolaganje(test, p);
        dogadjaj(p, "PONISTEN", null, LocalDateTime.now(clock));
        return konzola(test, smena);
    }

    public KonzolaTesta prepisivao(Long testId, Long primerakId, PrepisivaoCmd cmd) {
        if (cmd == null || cmd.prepisivao() == null) throw bad("Polje prepisivao je obavezno.");
        Test test = zakljucaj(testId);
        TestSmena smena = smena(test);
        TestPrimerak p = primerak(test, primerakId);
        p.setPrepisivao(cmd.prepisivao());
        primerakRepository.save(p);
        if (p.getStanje() == StanjePrimerka.PREDAT) ocenjivanje.upisiPolaganje(test, p);
        return konzola(test, smena);
    }

    public KonzolaTesta konzola(Long testId) {
        Test test = zakljucaj(testId);
        TestSmena smena = smena(test);
        obradiIstek(test, smena);
        return konzola(test, smena);
    }

    public OnlineTest online(Long testId) {
        Test test = zakljucaj(testId);
        obradiIstek(test, smena(test));
        return online(test);
    }

    // ================================================================ istek

    /** Zakazani posao: zatvara istekle smene i zaključava istekle primerke (svaki test u svojoj transakciji). */
    public void obradiIstekTesta(Long testId) {
        Test test = testRepository.findByIdForUpdate(testId).orElse(null);
        if (test == null || !test.isOnline()) return;
        smenaRepository.findFirstByTestIdOrderByRb(testId).ifPresent(s -> obradiIstek(test, s));
    }

    /**
     * Lenji istek (pozivalac drži ključ testa): primerci kojima je individualni rok ({@link StanjeTesta#rok}) uz toleranciju
     * prošao se zaključavaju ({@code ISTEK}). Smena se zatvara sama kad je prošao osnovni rok, svaki ušli primerak je predat
     * ili mu je rok prošao, i nijedan neušli student više ne čeka ({@link StanjeTesta#krajCekanja}): neušli ne sme da bude
     * odsečen dok kasni ili radi drugi test istog dana, a ne drži smenu otvorenom zauvek. „Završi“ je kraj za sve.
     */
    void obradiIstek(Test test, TestSmena smena) {
        if (smena.getPokrenuta() == null || smena.getZatvorena() != null) return;
        LocalDateTime sada = LocalDateTime.now(clock);
        if (nadoknada.zastoj(smena, sada)) {
            // smena pročitana pre zastoja (ili nadoknada nije uspela): istek čeka sledeće čitanje posle nadoknade
            log.warn("Online test: istek preskočen, otkucaj smene je star (zastoj), test={}", test.getId());
            return;
        }
        List<TestPrimerak> primerci = primerakRepository.zaTestForUpdate(test.getId());
        Map<Long, BodovanjeZadatka.Ispravke> isp = null;
        boolean svimaIstekao = true;
        for (TestPrimerak p : primerci) {
            if (!StanjeTesta.otvoren(p)) continue;
            if (!StanjeTesta.usao(p)) {
                // neušli: vreme mu još ne teče; smena ga čeka do kraja čekanja
                if (!sada.isAfter(StanjeTesta.krajCekanja(smena, p))) svimaIstekao = false;
                continue;
            }
            if (!StanjeTesta.istekao(smena, p, sada)) {
                svimaIstekao = false;
                continue;
            }
            if (p.getStanje() == StanjePrimerka.U_TOKU) {
                if (isp == null) isp = ocenjivanje.ispravke(test.getId());
                predaj(test, p, NacinPredaje.ISTEK, sada, isp);
            }
        }
        if (svimaIstekao && StanjeTesta.istekao(smena, null, sada)) {
            zatvori(test, smena, sada);
        }
    }

    /** Zatvara smenu: otvoreni primerci koji rade se predaju (ISTEK kad im je rok prošao, inače NASTAVNIK). */
    private void zatvori(Test test, TestSmena smena, LocalDateTime sada) {
        List<TestPrimerak> primerci = primerakRepository.zaTestForUpdate(test.getId());
        Map<Long, BodovanjeZadatka.Ispravke> isp = ocenjivanje.ispravke(test.getId());
        if (smena.getPokrenuta() != null) {
            for (TestPrimerak p : primerci) {
                if (p.getStanje() == StanjePrimerka.U_TOKU) {
                    predaj(test, p, StanjeTesta.istekao(smena, p, sada) ? NacinPredaje.ISTEK : NacinPredaje.NASTAVNIK, sada, isp);
                }
            }
        }
        smena.setZatvorena(sada);
        smenaRepository.save(smena);
        List<Long> studenti = new ArrayList<>(primerci.stream().map(p -> p.getStudent().getId()).toList());
        // sesija računara preživi ovaj test dok studenta čeka ili mu teče drugi
        studenti.removeAll(cekajuDrugiTest(test, studenti));
        if (!studenti.isEmpty()) {
            uredjajRepository.skratiVazenje(studenti, NacinPrijave.RACUNAR, sada.plusMinutes(5));
        }
        log.info("Online test: smena zatvorena, test={}", test.getId());
    }

    /**
     * Studenti koji imaju još jedan nepredat online test sa nezatvorenom smenom: istog dana (spec 24.14 tačka 1, i kad ulaz još
     * nije otvoren) ili bilo kog datuma sa otvorenim ulazom (22.12.2026: završen stari test je gasio računar usred novog).
     * Njihova sesija računara se pri zatvaranju ovog testa ne skraćuje.
     */
    Set<Long> cekajuDrugiTest(Test test, Collection<Long> studenti) {
        if (studenti.isEmpty()) return Set.of();
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT q.student_id FROM test_primerci q
                  JOIN testovi t ON t.id = q.test_id AND t.nacin = 'ONLINE' AND t.id <> :test
                  JOIN test_smene sm ON sm.id = q.smena_id AND sm.zatvorena IS NULL
                WHERE q.student_id IN (:studenti) AND q.stanje IN ('DODELJEN', 'U_TOKU')
                  AND (t.datum = :datum OR sm.ulaz_otvoren IS NOT NULL)""",
                new MapSqlParameterSource("datum", test.getDatum()).addValue("test", test.getId())
                        .addValue("studenti", studenti), Long.class));
    }

    // ================================================================ potvrda identiteta i podešavanja (spec 24.2-24.4)

    public static final String POTVRDA_NAPOMENA = "Potvrda posle završetka testa traži napomenu.";
    public static final String NIJE_USAO = "Student još nije ušao u test.";

    /**
     * „Potvrdi“ / „Povuci“ identitet (spec 24.3): od ulaska u čekaonicu do „Završi evidentiranje“; posle zatvaranja smene
     * potvrda traži napomenu. Povlačenje važi i za primerke istog studenta sa istog računara istog dana (24.14 tačka 3)
     * i briše njihova polaganja; potvrda upisuje polaganja predatih (i nasleđenih) primeraka.
     */
    public KonzolaTesta identitet(Long testId, Long primerakId, IdentitetCmd cmd) {
        if (cmd == null || cmd.potvrdjen() == null) throw bad("Polje potvrdjen je obavezno.");
        String napomena = cmd.napomena() == null || cmd.napomena().isBlank() ? null : cmd.napomena().strip();
        if (napomena != null && napomena.length() > 200) throw bad("Napomena je predugačka.");
        Test test = zakljucaj(testId);
        // primerci istog studenta pre ostalih primeraka testa (istek): isti red ključeva kao ulaz studenta
        SortedMap<Long, Long> njegovi = potvrda.povezani(primerakId);
        njegovi.put(test.getId(), primerakId);
        njegovi.values().forEach(primerakRepository::findByIdForUpdate);
        TestSmena smena = smena(test);
        obradiIstek(test, smena);
        if (Boolean.TRUE.equals(test.getPregledan())) throw conflict("Evidentiranje je završeno.");
        TestPrimerak p = primerak(test, primerakId);
        if (p.getStanje() == StanjePrimerka.PONISTEN) throw conflict("Primerak je poništen.");
        LocalDateTime sada = LocalDateTime.now(clock);
        List<TestPrimerak> povezani = zakljucajPovezane(p);
        if (cmd.potvrdjen()) {
            if (p.getStanje() == StanjePrimerka.DODELJEN) throw conflict(NIJE_USAO);
            if (smena.getZatvorena() != null && napomena == null) throw bad(POTVRDA_NAPOMENA);
            p.setIdentitetPotvrdjen(sada);
            p.setIdentitetNapomena(napomena);
            primerakRepository.save(p);
            dogadjaj(p, "IDENTITET_POTVRDJEN", napomena, sada);
        } else {
            for (TestPrimerak q : povezani) {
                if (q.getIdentitetPotvrdjen() == null) continue;
                q.setIdentitetPotvrdjen(null);
                q.setIdentitetNapomena(null);
                primerakRepository.save(q);
                dogadjaj(q, "IDENTITET_POVUCEN", napomena, sada);
            }
            dogadjaj(p, "IDENTITET_POVUCEN", napomena, sada);
            p.setIdentitetPotvrdjen(null);
            p.setIdentitetNapomena(null);
            primerakRepository.save(p);
        }
        primerakRepository.flush();
        osveziPolaganja(test, p, povezani);
        return konzola(test, smena);
    }

    /**
     * „Prijavi računar umesto studenta“ (spec 24.3): zahtev sa brojem sa strane /r odobrava se za studenta ovog testa;
     * uz {@code identitet} (podrazumevano da) identitet je odmah potvrđen.
     */
    public KonzolaTesta racunar(Long testId, RacunarCmd cmd) {
        if (cmd == null || cmd.studentId() == null) throw bad("Student je obavezan.");
        String broj = cmd.broj() == null ? "" : cmd.broj().strip();
        if (!broj.matches("\\d{4}")) throw bad("Broj računara ima četiri cifre.");
        Test test = zakljucaj(testId);
        TestSmena smena = smena(test);
        obradiIstek(test, smena);
        if (StanjeTesta.stanje(smena) == StanjeOnline.ZAVRSEN) throw conflict(TEST_ZAVRSEN);
        TestPrimerak p = primerakRepository.zaTestIStudentaForUpdate(test.getId(), cmd.studentId())
                .orElseThrow(() -> new SystemException("Student nije na testu.", HttpStatus.NOT_FOUND));
        if (p.getStanje() == StanjePrimerka.PONISTEN) throw conflict("Primerak je poništen.");
        prijavaRacunara.odobriOdNastavnika(broj, cmd.studentId());
        LocalDateTime sada = LocalDateTime.now(clock);
        dogadjaj(p, "RACUNAR_OD_NASTAVNIKA", broj, sada);
        if (cmd.identitet() == null || cmd.identitet()) {
            p.setIdentitetPotvrdjen(sada);
            p.setIdentitetNapomena(null);
            primerakRepository.save(p);
            dogadjaj(p, "IDENTITET_POTVRDJEN", "nastavnik prijavio računar", sada);
            primerakRepository.flush();
            osveziPolaganja(test, p, List.of());
        }
        log.info("Online test: nastavnik prijavio računar, test={}, primerak={}", test.getId(), p.getId());
        return konzola(test, smena);
    }

    /** „Šta student vidi“, potvrda identiteta i „samo računar“ (spec 24.2-24.4); važi odmah, i posle testa. */
    public OnlineTest podesavanja(Long testId, PodesavanjaTestaCmd cmd) {
        if (cmd == null) throw bad("Podešavanja su obavezna.");
        Test test = zakljucaj(testId);
        boolean potvrdaPre = test.isPotvrdaIdentiteta();
        if (cmd.samoRacunar() != null) test.setSamoRacunar(cmd.samoRacunar());
        if (cmd.potvrdaIdentiteta() != null) test.setPotvrdaIdentiteta(cmd.potvrdaIdentiteta());
        if (cmd.prikazPoena() != null) test.setPrikazPoena(cmd.prikazPoena());
        if (cmd.prikazNetacnih() != null) test.setPrikazNetacnih(cmd.prikazNetacnih());
        testRepository.save(test);
        if (potvrdaPre != test.isPotvrdaIdentiteta()) {
            for (TestPrimerak p : primerakRepository.zaTestForUpdate(test.getId())) {
                if (p.getStanje() == StanjePrimerka.PREDAT) ocenjivanje.upisiPolaganje(test, p);
            }
        }
        log.info("Online test: podešavanja, test={}, samoRacunar={}, potvrda={}, prikaz={}, netacni={}", test.getId(),
                test.isSamoRacunar(), test.isPotvrdaIdentiteta(), test.getPrikazPoena(), test.isPrikazNetacnih());
        return online(test);
    }

    /** Povezani primerci (isti student, drugi online test istog dana, isti računar) pod ključem, redom po id-ju testa. */
    private List<TestPrimerak> zakljucajPovezane(TestPrimerak p) {
        List<TestPrimerak> l = new ArrayList<>();
        for (Long id : potvrda.povezani(p.getId()).values()) primerakRepository.findByIdForUpdate(id).ifPresent(l::add);
        return l;
    }

    /** Polaganje primerka i povezanih predatih primeraka posle promene potvrde (svaki sa svojim testom). */
    private void osveziPolaganja(Test test, TestPrimerak p, List<TestPrimerak> povezani) {
        if (p.getStanje() == StanjePrimerka.PREDAT) ocenjivanje.upisiPolaganje(test, p);
        for (TestPrimerak q : povezani) {
            if (q.getStanje() != StanjePrimerka.PREDAT) continue;
            testRepository.findById(q.getTestId()).ifPresent(t -> ocenjivanje.upisiPolaganje(t, q));
        }
    }

    /** Predaja primerka (pozivalac drži ključ primerka) i ocena u polaganje. */
    void predaj(Test test, TestPrimerak p, NacinPredaje nacin, LocalDateTime sada, Map<Long, BodovanjeZadatka.Ispravke> isp) {
        p.setStanje(StanjePrimerka.PREDAT);
        p.setPredato(sada);
        p.setNacinPredaje(nacin);
        primerakRepository.save(p);
        dogadjaj(p, nacin == NacinPredaje.ISTEK ? "ISTEK" : "PREDAO", nacin == NacinPredaje.NASTAVNIK ? "nastavnik" : null, sada);
        ocenjivanje.oceni(test, p, isp);
    }

    // ================================================================ prikaz

    OnlineTest online(Test test) {
        TestSmena smena = smena(test);
        List<TestStavka> stavke = stavkaRepository.findByTestIdOrderByRb(test.getId());
        List<TestPrimerak> primerci = primerakRepository.zaTest(test.getId());
        List<TestPrimerakZadatak> zadaci = zadatakRepository.zaPrimerke(primerci.stream().map(TestPrimerak::getId).toList());
        List<TestIzbor> izbor = izborRepository.findByTestIdOrderByStavkaIdAscGrupaTestaAscMestoAsc(test.getId());
        StabloPredavanja stablo = kandidatiTesta.stablo(test.getPredmet().getId());
        Map<Long, TestStavka> stavkaPoId = stavke.stream().collect(Collectors.toMap(TestStavka::getId, s -> s));
        Map<Long, Integer> rbStavke = stavke.stream().collect(Collectors.toMap(TestStavka::getId, TestStavka::getRb));
        List<String> upozorenja = new ArrayList<>();

        List<StavkaTesta> stavkeDto = new ArrayList<>();
        for (TestStavka st : stavke) {
            KandidatiTesta.OpisStavke o = opis(stablo, st, test);
            stavkeDto.add(new StavkaTesta(st.getId(), st.getRb(), st.getNaziv(), st.getPoeni(), st.getBroj(),
                    List.copyOf(SablonTestaService.nivoiIzKolone(st.getNivoi())), st.getIzabraniNivo(), st.isIstiTip(),
                    st.isRucno(), o.izvori(), o.tipovi()));
        }

        Map<Long, TestPrimerak> primerakPoId = primerci.stream().collect(Collectors.toMap(TestPrimerak::getId, p -> p));
        List<GrupaIzbora> izborDto = new ArrayList<>();
        Comparator<ZadatakIzbora> red = Comparator.<ZadatakIzbora, Integer>comparing(z -> rbStavke.getOrDefault(z.stavkaId(), 0))
                .thenComparingInt(ZadatakIzbora::mesto).thenComparingLong(ZadatakIzbora::varijantaId);
        List<TestPrimerak> aktivni = primerci.stream().filter(p -> p.getStanje() != StanjePrimerka.PONISTEN).toList();
        if (test.getRezim() == RezimTesta.GRUPE) {
            Map<String, TestPrimerakZadatak> uzor = new HashMap<>();
            Map<String, Integer> brojStudenata = new HashMap<>();
            for (TestPrimerakZadatak z : zadaci) {
                TestPrimerak p = primerakPoId.get(z.getPrimerakId());
                if (p == null || p.getStanje() == StanjePrimerka.PONISTEN) continue;
                String k = p.getGrupaTesta() + ":" + z.getStavkaId() + ":" + z.getMesto() + ":" + z.getVarijantaId();
                uzor.putIfAbsent(k, z);
                brojStudenata.merge(k, 1, Integer::sum);
            }
            Set<Long> bezUzora = new HashSet<>();
            for (TestIzbor i : izbor) {
                String k = i.getGrupaTesta() + ":" + i.getStavkaId() + ":" + i.getMesto() + ":" + i.getVarijantaId();
                if (!uzor.containsKey(k) && i.getVarijantaId() != null) bezUzora.add(i.getVarijantaId());
            }
            Map<Long, Varijanta> izBanke = bezUzora.isEmpty() ? Map.of()
                    : varijantaRepository.findAllById(bezUzora).stream().collect(Collectors.toMap(Varijanta::getId, v -> v));
            for (TestGrupa g : grupeTesta(test)) {
                List<ZadatakIzbora> z = new ArrayList<>();
                for (TestIzbor i : izbor) {
                    if (i.getGrupaTesta() != g || i.getVarijantaId() == null) continue;
                    TestStavka st = stavkaPoId.get(i.getStavkaId());
                    if (st == null) continue;
                    String k = g + ":" + i.getStavkaId() + ":" + i.getMesto() + ":" + i.getVarijantaId();
                    SnimakZadatkaTesta s = uzor.containsKey(k) ? TestJson.snimak(uzor.get(k).getSnimak())
                            : izBanke.containsKey(i.getVarijantaId())
                            ? KandidatiTesta.snimak(izBanke.get(i.getVarijantaId()), st.getNaziv(), st.getPoeni(), st.isRucno()) : null;
                    if (s == null) continue;
                    z.add(zadatakIzbora(st.getId(), i.getMesto(), s, brojStudenata.getOrDefault(k, 0)));
                }
                z.sort(red);
                int studenata = (int) aktivni.stream().filter(p -> p.getGrupaTesta() == g).count();
                izborDto.add(new GrupaIzbora(g, studenata, List.copyOf(z)));
            }
            // grupe dele varijantu
            for (TestStavka st : stavke) {
                for (int m = 0; m < st.getBroj(); m++) {
                    final int mesto = m;
                    long razlicitih = izbor.stream().filter(i -> i.getStavkaId().equals(st.getId()) && i.getMesto() == mesto)
                            .map(TestIzbor::getVarijantaId).distinct().count();
                    long grupa = izbor.stream().filter(i -> i.getStavkaId().equals(st.getId()) && i.getMesto() == mesto).count();
                    if (razlicitih < grupa) {
                        upozorenja.add("Stavka „" + st.getNaziv() + "“: grupe dele varijantu (" + razlicitih + " različitih za "
                                + KandidatiTesta.grupa((int) grupa) + ").");
                        break;
                    }
                }
            }
        } else {
            Map<String, TestPrimerakZadatak> uzor = new LinkedHashMap<>();
            Map<String, Integer> broj = new HashMap<>();
            for (TestPrimerakZadatak z : zadaci) {
                TestPrimerak p = primerakPoId.get(z.getPrimerakId());
                if (p == null || p.getStanje() == StanjePrimerka.PONISTEN) continue;
                String k = z.getStavkaId() + ":" + z.getMesto() + ":" + z.getVarijantaId();
                uzor.putIfAbsent(k, z);
                broj.merge(k, 1, Integer::sum);
            }
            List<ZadatakIzbora> z = new ArrayList<>();
            uzor.forEach((k, zad) -> z.add(zadatakIzbora(zad.getStavkaId(), zad.getMesto(), TestJson.snimak(zad.getSnimak()),
                    broj.get(k))));
            z.sort(red);
            izborDto.add(new GrupaIzbora(null, aktivni.size(), List.copyOf(z)));
        }

        // ponavljanja u primerku i sa ranijih testova (samo dok se priprema)
        if (StanjeTesta.stanje(smena) == StanjeOnline.PRIPREMA && !primerci.isEmpty()) {
            Map<Long, Set<Long>> istorija = istorija(test, primerci.stream().map(p -> p.getStudent().getId()).toList());
            int ponavljanja = 0;
            boolean uPrimerku = false;
            Map<Long, List<TestPrimerakZadatak>> poPrimerku = zadaci.stream()
                    .collect(Collectors.groupingBy(TestPrimerakZadatak::getPrimerakId));
            for (TestPrimerak p : aktivni) {
                List<TestPrimerakZadatak> l = poPrimerku.getOrDefault(p.getId(), List.of());
                Set<Long> vidjene = istorija.getOrDefault(p.getStudent().getId(), Set.of());
                ponavljanja += (int) l.stream().filter(z -> vidjene.contains(z.getVarijantaId())).count();
                if (l.stream().map(TestPrimerakZadatak::getVarijantaId).distinct().count() < l.size()) uPrimerku = true;
            }
            if (ponavljanja > 0) {
                upozorenja.add(ponavljanja + " " + KandidatiTesta.oblik(ponavljanja, "zadatak se ponavlja", "zadatka se ponavljaju",
                        "zadataka se ponavlja") + " sa ranijih testova.");
            }
            if (uPrimerku) upozorenja.add("U nekom primerku se ista varijanta javlja dvaput (premalo kandidata).");
        }

        return new OnlineTest(test.getId(), test.getTipTesta().getNaziv(), test.getPredmet().getId(), test.getPredmet().getNaziv(),
                test.getGrupa().getId(), test.getGrupa().getNaziv(), test.getDatum(), StanjeTesta.stanje(smena), test.getRezim(),
                test.getRezim() == RezimTesta.GRUPE ? grupeTesta(test).size() : 1, test.getTrajanjeMin() == null ? 0 : test.getTrajanjeMin(),
                test.getMaxPoena() == null ? 0 : test.getMaxPoena(), test.getPragProlaza(), Boolean.TRUE.equals(test.getPregledan()),
                test.getObjavljeno(), test.isObjavaTacni(), test.getSablonId(), smenaDto(smena),
                clock.millis(), List.copyOf(stavkeDto), List.copyOf(izborDto),
                aktivni.size(), List.copyOf(upozorenja), test.isSamoRacunar(), test.isPotvrdaIdentiteta(), test.getPrikazPoena(),
                test.isPrikazNetacnih(), fajlPrikaz.test(test));
    }

    KonzolaTesta konzola(Test test, TestSmena smena) {
        List<TestPrimerak> primerci = primerakRepository.zaTest(test.getId());
        List<Long> ids = primerci.stream().map(TestPrimerak::getId).toList();
        Map<Long, List<TestPrimerakZadatak>> zadaci = zadatakRepository.zaPrimerke(ids).stream()
                .collect(Collectors.groupingBy(TestPrimerakZadatak::getPrimerakId));
        Map<Long, List<TestDogadjaj>> dogadjaji = ids.isEmpty() ? Map.of() : dogadjajRepository.zaPrimerke(ids).stream()
                .collect(Collectors.groupingBy(TestDogadjaj::getPrimerakId));
        Set<Long> uredjaji = primerci.stream().map(TestPrimerak::getAktivniUredjajId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> racunari = uredjaji.isEmpty() ? Set.of() : uredjajRepository.findAllById(uredjaji).stream()
                .filter(u -> u.getNacin() == NacinPrijave.RACUNAR).map(StudentskiUredjaj::getId).collect(Collectors.toSet());
        Set<Long> drugaMreza = drugaMreza(primerci);
        Set<Long> biraju = birajuTest(smena, primerci);
        Map<Long, LocalDateTime> potvrdjeni = potvrda.vremena(primerci);
        Map<Long, FajlStudentaKonzole> fajl = fajlPrikaz.konzola(test, primerci);
        int cekajuPotvrdu = 0;
        List<StudentKonzole> studenti = new ArrayList<>();
        int usli = 0;
        int predalo = 0;
        LocalDateTime najkasniji = null;
        for (TestPrimerak p : primerci) {
            Student s = p.getStudent();
            int popunjeno = 0;
            int ukupno = 0;
            for (TestPrimerakZadatak z : zadaci.getOrDefault(p.getId(), List.of())) {
                SnimakZadatkaTesta sn = TestJson.snimak(z.getSnimak());
                Map<String, Object> uneto = TestJson.uneto(z.getOdgovori());
                for (var polje : sn.poljaZaUnos()) {
                    ukupno++;
                    if (uneto != null && !BodovanjeZadatka.prazno(uneto.get(polje.kljuc()))) popunjeno++;
                }
            }
            List<TestDogadjaj> d = dogadjaji.getOrDefault(p.getId(), List.of());
            // test sa fajlom: student mora da napusti prozor (radi u Wordu), pa to nije znak ni kad ga stari front pošalje
            int napustanja = test.isFajl() ? 0 : (int) d.stream().filter(x -> "NAPUSTIO".equals(x.getVrsta())).count();
            long ms = test.isFajl() ? 0 : d.stream().filter(x -> "VRATIO".equals(x.getVrsta())).mapToLong(x -> parseMs(x.getDetalj())).sum();
            int promena = (int) d.stream().filter(x -> "PREUZEO".equals(x.getVrsta())).count();
            if (p.getUsao() != null) usli++;
            if (p.getStanje() == StanjePrimerka.PREDAT) predalo++;
            LocalDateTime rok = StanjeTesta.rok(smena, p);
            if (p.getStanje() == StanjePrimerka.U_TOKU && rok != null && (najkasniji == null || rok.isAfter(najkasniji))) {
                najkasniji = rok;
            }
            if (test.isPotvrdaIdentiteta() && p.getStanje() != StanjePrimerka.PONISTEN && p.getUsao() != null
                    && !potvrdjeni.containsKey(p.getId())) {
                cekajuPotvrdu++;
            }
            studenti.add(new StudentKonzole(p.getId(), s.getId(), s.getIme(), s.getPrezime(), s.getIndeks(), p.getGrupaTesta(),
                    StanjeTesta.konzola(smena, p), popunjeno, ukupno, StanjeTesta.ms(rok, clock),
                    p.getProduzenjeMin(), p.getPredato(), p.getStanje() != StanjePrimerka.DODELJEN && racunari.contains(p.getAktivniUredjajId()),
                    promena, napustanja, (int) (ms / 1000), drugaMreza.contains(p.getId()), p.isPrepisivao(), p.getPoeni(),
                    potvrdjeni.get(p.getId()), test.isFajl() ? null : napoljuOdMs(p.getStanje(), d, clock),
                    fajl.get(p.getId()), p.getStanje() == StanjePrimerka.DODELJEN && biraju.contains(s.getId())));
        }
        return new KonzolaTesta(test.getId(), StanjeTesta.stanje(smena), smenaDto(smena), clock.millis(),
                test.getMaxPoena() == null ? 0 : test.getMaxPoena(), usli, predalo, primerci.size(), List.copyOf(studenti),
                test.isPotvrdaIdentiteta(), cekajuPotvrdu, test.getTrajanjeMin() == null ? 0 : test.getTrajanjeMin(),
                StanjeTesta.ms(najkasniji, clock), fajlPrikaz.test(test));
    }

    /**
     * Studenti testa koji su na računaru u učionici, a nisu ni u jednom testu: strana izbora čeka „Pokreni“ i u test ne ulazi
     * sama kad ih je više. Računar je važeća prijava RACUNAR korišćena u poslednjih {@link StudentskaPrijava#PRODUZENJE_NAJCESCE}
     * (toliko retko se {@code poslednji_ulaz} upisuje; minut je zazor), pa napušten računar ispada sam.
     */
    private Set<Long> birajuTest(TestSmena smena, List<TestPrimerak> primerci) {
        if (smena.getUlazOtvoren() == null || smena.getZatvorena() != null) return Set.of();
        List<Long> neusli = primerci.stream().filter(p -> p.getStanje() == StanjePrimerka.DODELJEN)
                .map(p -> p.getStudent().getId()).toList();
        if (neusli.isEmpty()) return Set.of();
        LocalDateTime sada = LocalDateTime.now(clock);
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT u.student_id FROM studentski_uredjaji u
                WHERE u.student_id IN (:studenti) AND u.nacin = 'RACUNAR' AND u.opozvan IS NULL AND u.istice > :sada
                  AND u.poslednji_ulaz > :od
                  AND NOT EXISTS (SELECT 1 FROM test_primerci q JOIN test_smene sm ON sm.id = q.smena_id AND sm.zatvorena IS NULL
                                  WHERE q.student_id = u.student_id AND q.stanje = 'U_TOKU')""",
                new MapSqlParameterSource("studenti", neusli).addValue("sada", sada)
                        .addValue("od", sada.minus(StudentskaPrijava.PRODUZENJE_NAJCESCE).minusMinutes(1)), Long.class));
    }

    /**
     * Student je SADA van testa: poslednji znak prisustva (po vremenu, pa po id-u; lista je već tako poređana) je NAPUSTIO, a primerak je U_TOKU.
     * Znaci prisustva su NAPUSTIO, VRATIO, USAO i PREUZEO: student koji je izašao pa prešao na drugi računar ili uređaj („Nastavi na ovom
     * računaru“) ne šalje VRATIO, a radi, pa PREUZEO briše crveno. Vraća epoch ms tog NAPUSTIO, inače null.
     */
    private static final Set<String> ZNACI_PRISUSTVA = Set.of("NAPUSTIO", "VRATIO", "USAO", "PREUZEO");

    static Long napoljuOdMs(StanjePrimerka stanje, List<TestDogadjaj> dogadjaji, Clock clock) {
        if (stanje != StanjePrimerka.U_TOKU) return null;
        TestDogadjaj poslednji = null;
        for (TestDogadjaj x : dogadjaji) {
            if (ZNACI_PRISUSTVA.contains(x.getVrsta())) poslednji = x;
        }
        return poslednji != null && "NAPUSTIO".equals(poslednji.getVrsta()) ? StanjeTesta.ms(poslednji.getVreme(), clock) : null;
    }

    /** Primerci čija se mreža razlikuje od većine u smeni (tek kad ima bar pet učesnika sa adresom). */
    static Set<Long> drugaMreza(List<TestPrimerak> primerci) {
        Map<Long, String> mreza = new HashMap<>();
        for (TestPrimerak p : primerci) {
            if (p.getIp() != null) mreza.put(p.getId(), mreza(p.getIp()));
        }
        if (mreza.size() < 5) return Set.of();
        Map<String, Long> broj = mreza.values().stream().collect(Collectors.groupingBy(m -> m, Collectors.counting()));
        String vecina = broj.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
        return mreza.entrySet().stream().filter(e -> !e.getValue().equals(vecina)).map(Map.Entry::getKey).collect(Collectors.toSet());
    }

    /** Mreža adrese: IPv4 /24, IPv6 prve četiri grupe. */
    static String mreza(String ip) {
        if (ip.contains(":")) {
            String[] g = ip.split(":");
            return String.join(":", Arrays.copyOf(g, Math.min(4, g.length)));
        }
        int i = ip.lastIndexOf('.');
        return i < 0 ? ip : ip.substring(0, i);
    }

    private static long parseMs(String s) {
        try {
            return s == null ? 0 : Math.max(0, Long.parseLong(s));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    SmenaTesta smenaDto(TestSmena s) {
        return new SmenaTesta(s.getId(), s.getUlazniKod(), s.getUlazOtvoren(), s.getPokrenuta(), StanjeTesta.ms(s.getRok(), clock),
                s.getZatvorena());
    }

    private static ZadatakIzbora zadatakIzbora(Long stavkaId, int mesto, SnimakZadatkaTesta s, int studenata) {
        return new ZadatakIzbora(stavkaId, mesto, s.varijantaId(), s.tipId(), s.tip(), s.nivo(), s.svgId(), s.resenjeSvgId(),
                s.polja(), s.odgovori(), s.maxPoena(), studenata);
    }

    // ================================================================ pomoćno

    Test zakljucaj(Long testId) {
        Test test = testRepository.findByIdForUpdate(testId)
                .orElseThrow(() -> new SystemException("Test ne postoji! ID = " + testId, HttpStatus.NOT_FOUND));
        if (!test.isOnline()) throw conflict(NIJE_ONLINE);
        return test;
    }

    TestSmena smena(Test test) {
        return smenaRepository.findFirstByTestIdOrderByRb(test.getId())
                .orElseThrow(() -> new SystemException("Test nema smenu.", HttpStatus.CONFLICT));
    }

    private TestPrimerak primerak(Test test, Long primerakId) {
        TestPrimerak p = primerakRepository.findByIdForUpdate(primerakId)
                .orElseThrow(() -> new SystemException(NEMA_PRIMERKA, HttpStatus.NOT_FOUND));
        if (!p.getTestId().equals(test.getId())) throw new SystemException(NEMA_PRIMERKA, HttpStatus.NOT_FOUND);
        return p;
    }

    static List<TestGrupa> grupeTesta(Test test) {
        if (test.getGrupe() == null) return List.of();
        return Arrays.stream(TestGrupa.values()).filter(test.getGrupe()::contains).toList();
    }

    private KandidatiTesta.OpisStavke opis(StabloPredavanja stablo, TestStavka st, Test test) {
        return kandidatiTesta.opis(stablo, st.getId(), st.getNaziv(), st.getBroj(), st.isIstiTip(), st.isRucno(),
                SablonTestaService.nivoiIzKolone(st.getNivoi()), TestJson.ids(st.getIzvori()), test.getRezim(),
                grupeTesta(test).size());
    }

    private Map<Long, Set<Long>> istorija(Test test, Collection<Long> studenti) {
        Map<Long, Set<Long>> rezultat = new HashMap<>();
        if (studenti.isEmpty()) return rezultat;
        for (Object[] red : zadatakRepository.ranijeVarijante(test.getPredmet().getId(), test.getId(), studenti)) {
            rezultat.computeIfAbsent(((Number) red[0]).longValue(), x -> new HashSet<>()).add(((Number) red[1]).longValue());
        }
        return rezultat;
    }

    /** Kazna varijante za jedinicu: koliko studenata jedinice ju je imalo ranije, plus 1 kad su njena rešenja objavljena. */
    private static ToIntBiFunction<Object, Long> kazna(boolean grupe, Map<Long, TestGrupa> grupaStudenta,
                                                       Map<Long, Set<Long>> istorija, Set<Long> objavljena) {
        if (grupe) {
            return (j, v) -> {
                int k = objavljena.contains(v) ? 1 : 0;
                for (var e : grupaStudenta.entrySet()) {
                    if (e.getValue() == j && istorija.getOrDefault(e.getKey(), Set.of()).contains(v)) k++;
                }
                return k;
            };
        }
        return (j, v) -> (istorija.getOrDefault((Long) j, Set.of()).contains(v) ? 1 : 0) + (objavljena.contains(v) ? 1 : 0);
    }

    private static Map<Object, Map<Integer, Long>> trenutneVarijante(TestStavka st, Map<Object, List<TestPrimerak>> jedinice,
                                                                     Map<Long, List<TestPrimerakZadatak>> zadaci,
                                                                     List<TestIzbor> izbor, boolean grupe) {
        Map<Object, Map<Integer, Long>> r = new HashMap<>();
        if (grupe) {
            for (TestIzbor i : izbor) {
                if (i.getVarijantaId() != null) r.computeIfAbsent(i.getGrupaTesta(), x -> new HashMap<>()).put(i.getMesto(), i.getVarijantaId());
            }
            return r;
        }
        jedinice.forEach((j, l) -> {
            for (TestPrimerak p : l) {
                for (TestPrimerakZadatak z : zadaci.getOrDefault(p.getId(), List.of())) {
                    if (st.getId().equals(z.getStavkaId())) r.computeIfAbsent(j, x -> new HashMap<>()).put(z.getMesto(), z.getVarijantaId());
                }
            }
        });
        return r;
    }

    /** Varijante u primerku jedinice osim zadatka (stavka, mesto) koji se izvlači ponovo. */
    private static Set<Long> zauzetoOsim(Object j, Long stavkaId, int mesto, Map<Object, List<TestPrimerak>> jedinice,
                                         Map<Long, List<TestPrimerakZadatak>> zadaci, boolean grupe, List<TestIzbor> izborStavke) {
        Set<Long> z = new HashSet<>();
        List<TestPrimerak> l = jedinice.getOrDefault(j, List.of());
        if (!l.isEmpty()) {
            for (TestPrimerakZadatak t : zadaci.getOrDefault(l.get(0).getId(), List.of())) {
                if (!(stavkaId.equals(t.getStavkaId()) && t.getMesto() == mesto)) z.add(t.getVarijantaId());
            }
        } else if (grupe) {
            izborStavke.stream().filter(i -> i.getGrupaTesta() == j && i.getMesto() != mesto && i.getVarijantaId() != null)
                    .forEach(i -> z.add(i.getVarijantaId()));
        }
        return z;
    }

    /** Zaključava izabrane varijante (FOR UPDATE) i učitava ih; varijanta koja je u međuvremenu izašla iz kandidata je 409. */
    private Map<Long, Varijanta> zakljucajIUcitaj(Set<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        List<Long> zakljucane = varijantaRepository.zakljucajKandidate(ids);
        if (zakljucane.size() != ids.size()) throw conflict(BANKA_SE_MENJA);
        return varijantaRepository.findAllById(ids).stream().collect(Collectors.toMap(Varijanta::getId, v -> v));
    }

    private static TestIzbor izbor(Test test, TestSmena smena, TestGrupa g, TestStavka st, int m, Long tip, Long varijanta) {
        TestIzbor i = new TestIzbor();
        i.setTestId(test.getId());
        i.setSmenaId(smena.getId());
        i.setGrupaTesta(g);
        i.setStavkaId(st.getId());
        i.setMesto(m);
        i.setTipId(tip);
        i.setVarijantaId(varijanta);
        return i;
    }

    private static TestPrimerakZadatak zadatak(TestPrimerak p, int rb, TestStavka st, int m, Varijanta v) {
        TestPrimerakZadatak z = new TestPrimerakZadatak();
        z.setPrimerakId(p.getId());
        z.setRb(rb);
        z.setStavkaId(st.getId());
        z.setMesto(m);
        postaviVarijantu(z, st, v);
        return z;
    }

    private static void postaviVarijantu(TestPrimerakZadatak z, TestStavka st, Varijanta v) {
        z.setVarijantaId(v.getId());
        z.setMaxPoena(st.getPoeni());
        z.setSnimak(TestJson.uJson(KandidatiTesta.snimak(v, st.getNaziv(), st.getPoeni(), st.isRucno())));
    }

    void dogadjaj(TestPrimerak p, String vrsta, String detalj, LocalDateTime vreme) {
        TestDogadjaj d = new TestDogadjaj();
        d.setPrimerakId(p.getId());
        d.setVrsta(vrsta);
        d.setDetalj(detalj);
        d.setVreme(vreme);
        dogadjajRepository.save(d);
    }

    static SystemException bad(String poruka) {
        return new SystemException(poruka, HttpStatus.BAD_REQUEST);
    }

    static SystemException conflict(String poruka) {
        return new SystemException(poruka, HttpStatus.CONFLICT);
    }
}
