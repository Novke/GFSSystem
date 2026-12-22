package tri.novica.gfssystem.service.ispit;

import jakarta.persistence.EntityManager;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tri.novica.gfssystem.dto.ispit.DanIspita;
import tri.novica.gfssystem.dto.ispit.DodajNaIspitCmd;
import tri.novica.gfssystem.dto.ispit.IspitDetails;
import tri.novica.gfssystem.dto.ispit.IspitInfo;
import tri.novica.gfssystem.dto.ispit.IzmenaNaIspituCmd;
import tri.novica.gfssystem.dto.ispit.KandidatIspita;
import tri.novica.gfssystem.dto.ispit.OtvoriUlazSmeneCmd;
import tri.novica.gfssystem.dto.ispit.PripremaTestova;
import tri.novica.gfssystem.dto.ispit.SacuvajIspitCmd;
import tri.novica.gfssystem.dto.ispit.SpisakIspita;
import tri.novica.gfssystem.dto.ispit.StanjeIspita;
import tri.novica.gfssystem.dto.pregled.IspitTablaInfo;
import tri.novica.gfssystem.dto.test.online.NoviOnlineTestCmd;
import tri.novica.gfssystem.dto.test.online.OtvoriUlazCmd;
import tri.novica.gfssystem.dto.test.online.StanjeOnline;
import tri.novica.gfssystem.entity.Grupa;
import tri.novica.gfssystem.entity.Predmet;
import tri.novica.gfssystem.entity.Student;
import tri.novica.gfssystem.entity.Test;
import tri.novica.gfssystem.entity.TipTesta;
import tri.novica.gfssystem.entity.ispit.Ispit;
import tri.novica.gfssystem.entity.ispit.IspitSmena;
import tri.novica.gfssystem.entity.ispit.IspitStudent;
import tri.novica.gfssystem.entity.ispit.IspitTest;
import tri.novica.gfssystem.entity.ispit.IzvorNaIspitu;
import tri.novica.gfssystem.entity.push.VrstaStudentskogObavestenja;
import tri.novica.gfssystem.entity.test.SablonTesta;
import tri.novica.gfssystem.repository.GrupaRepository;
import tri.novica.gfssystem.repository.PredmetRepository;
import tri.novica.gfssystem.repository.StudentRepository;
import tri.novica.gfssystem.repository.TestRepository;
import tri.novica.gfssystem.repository.TipTestaRepository;
import tri.novica.gfssystem.repository.ispit.IspitRepository;
import tri.novica.gfssystem.repository.ispit.IspitSmenaRepository;
import tri.novica.gfssystem.repository.ispit.IspitStudentRepository;
import tri.novica.gfssystem.repository.ispit.IspitTestRepository;
import tri.novica.gfssystem.repository.test.SablonTestaRepository;
import tri.novica.gfssystem.service.TestService;
import tri.novica.gfssystem.service.ispit.PorukaIspita.VestOSmeni;
import tri.novica.gfssystem.service.test.OnlineTestService;
import tri.novica.gfssystem.utility.SkolskaGodina;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static tri.novica.gfssystem.service.ispit.IspitPravila.bad;
import static tri.novica.gfssystem.service.ispit.IspitPravila.conflict;
import static tri.novica.gfssystem.service.ispit.IspitPravila.nema;

/**
 * Zakazivanje ispita, strana nastavnika (spec 3, ugovor 1.3). Lanac zaključavanja svake izmene: <b>red ispita → red studenta na
 * spisku → napravljeni testovi po rastućem id-u</b> (online test zaključava test pa primerke); ništa ne zaključava ispit posle
 * testa. Radnje koje obaveštavaju studente rade izmenu i redove zvona u svojoj transakciji ({@link #pisi}), a mejl i push tek
 * posle commit-a, van transakcije, pa odgovor nosi tačne brojeve ({@code obavesteno}, {@code neposlato}).
 */
@Service
@Slf4j
public class IspitService {

    private final IspitRepository ispiti;
    private final IspitTestRepository testoviIspita;
    private final IspitSmenaRepository smene;
    private final IspitStudentRepository studenti;
    private final PredmetRepository predmeti;
    private final GrupaRepository grupe;
    private final TipTestaRepository tipovi;
    private final SablonTestaRepository sabloni;
    private final StudentRepository studentRepository;
    private final TestRepository testRepository;
    private final IspitCitanje citanje;
    private final IspitTestovi napravljeni;
    private final IspitKandidati kandidati;
    private final IspitPremestanje premestanje;
    private final IspitCekanje cekanje;
    private final IspitObavestavanje obavestavanje;
    private final OnlineTestService online;
    private final TestService testService;
    private final EntityManager em;
    private final Random random;
    private final Clock clock;
    private final TransactionTemplate transakcija;

    public IspitService(IspitRepository ispiti, IspitTestRepository testoviIspita, IspitSmenaRepository smene,
                        IspitStudentRepository studenti, PredmetRepository predmeti, GrupaRepository grupe,
                        TipTestaRepository tipovi, SablonTestaRepository sabloni, StudentRepository studentRepository,
                        TestRepository testRepository, IspitCitanje citanje, IspitTestovi napravljeni,
                        IspitKandidati kandidati, IspitPremestanje premestanje, IspitCekanje cekanje,
                        IspitObavestavanje obavestavanje,
                        OnlineTestService online, TestService testService, EntityManager em, Random random, Clock clock,
                        PlatformTransactionManager transakcije) {
        this.ispiti = ispiti;
        this.testoviIspita = testoviIspita;
        this.smene = smene;
        this.studenti = studenti;
        this.predmeti = predmeti;
        this.grupe = grupe;
        this.tipovi = tipovi;
        this.sabloni = sabloni;
        this.studentRepository = studentRepository;
        this.testRepository = testRepository;
        this.citanje = citanje;
        this.napravljeni = napravljeni;
        this.kandidati = kandidati;
        this.premestanje = premestanje;
        this.cekanje = cekanje;
        this.obavestavanje = obavestavanje;
        this.online = online;
        this.testService = testService;
        this.em = em;
        this.random = random;
        this.clock = clock;
        this.transakcija = new TransactionTemplate(transakcije);
        this.transakcija.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    // ================================================================ čitanje

    /** Spisak: opcioni predmet i školska godina (ispit bez datuma je uvek u spisku). */
    @Transactional(readOnly = true)
    public List<IspitInfo> lista(Long predmetId, Integer godina) {
        if (godina != null) SkolskaGodina.proveri(godina);
        LocalDate od = godina == null ? null : SkolskaGodina.pocetak(godina);
        LocalDate doDatuma = godina == null ? null : SkolskaGodina.kraj(godina);
        return citanje.lista(ispiti.lista(predmetId, od, doDatuma));
    }

    @Transactional(readOnly = true)
    public IspitDetails detalji(Long id) {
        return citanje.detalji(ispiti.saDetaljima(id).orElseThrow(IspitPravila::nema));
    }

    @Transactional(readOnly = true)
    public SpisakIspita spisak(Long id) {
        return citanje.spisak(ispiti.saDetaljima(id).orElseThrow(IspitPravila::nema));
    }

    /** Koga nastavnik sme da doda (grupa ispita i starije generacije), a nije na spisku. */
    @Transactional(readOnly = true)
    public List<KandidatIspita> kandidati(Long id) {
        Ispit i = ispiti.saDetaljima(id).orElseThrow(IspitPravila::nema);
        Set<Long> na = studenti.spisak(id).stream().map(s -> s.getStudent().getId()).collect(Collectors.toSet());
        return kandidati.zaSpisak(i).stream().filter(k -> !na.contains(k.studentId())).toList();
    }

    @Transactional(readOnly = true)
    public DanIspita dan(Long id) {
        return citanje.dan(ispiti.saDetaljima(id).orElseThrow(IspitPravila::nema));
    }

    /** Kontrolna tabla: najavljeni, neotkazani ispiti sa datumom u {@code [od, doDatuma]}. */
    @Transactional(readOnly = true)
    public List<IspitTablaInfo> tabla(LocalDate od, LocalDate doDatuma) {
        List<Ispit> lista = ispiti.najavljeniUProzoru(od, doDatuma);
        Map<Long, IspitInfo> info = citanje.lista(lista).stream().collect(Collectors.toMap(IspitInfo::id, Function.identity()));
        return lista.stream().map(i -> new IspitTablaInfo(i.getId(), i.getNaziv(), i.getPredmet().getNaziv(),
                i.getGrupa().getNaziv(), i.getDatum(), info.get(i.getId()).smene(), info.get(i.getId()).stanje())).toList();
    }

    // ================================================================ ispit

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public IspitDetails kreiraj(SacuvajIspitCmd cmd) {
        IspitPravila.Cista c = IspitPravila.proveri(cmd);
        return pisi(() -> {
            Predmet p = predmeti.findById(c.predmetId()).orElseThrow(() -> bad("Predmet ne postoji."));
            Grupa g = grupe.findById(c.grupaId()).orElseThrow(() -> bad("Grupa ne postoji."));
            Ispit i = new Ispit();
            i.setPredmet(p);
            i.setGrupa(g);
            i.setSeme(random.nextLong());
            i.setKreirano(sada());
            prepisi(i, c);
            i = ispiti.saveAndFlush(i);
            sacuvajTestove(i, c, List.of());
            sacuvajSmene(i, c, List.of());
            log.info("Ispit napravljen: id={}, predmet={}, grupa={}", i.getId(), p.getId(), g.getId());
            return citanje.detalji(i);
        });
    }

    /**
     * Izmena (ugovor 1.2): predmet i grupa se ne menjaju posle najave; posle pripreme testova zaključani su testovi ispita i
     * vremena smena (kapacitet i mesto smene se i dalje menjaju); datum se ne menja kad je neki napravljen test izašao iz
     * pripreme, inače menja i datum napravljenih testova. Najavljenom ispitu promena datuma ili mesta obaveštava ceo spisak, a
     * dok je prijava otvorena i publiku najave ({@code ISPIT_PROMENA}); posle objave rasporeda promena vremena ili mesta smene
     * obaveštava njene studente ({@code ISPIT_SMENA}).
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public IspitDetails izmeni(Long id, SacuvajIspitCmd cmd) {
        IspitPravila.Cista c = IspitPravila.proveri(cmd);
        boolean mejl = cmd.posaljiMejl() == null || cmd.posaljiMejl();
        Rad<IspitDetails> rad = pisi(() -> {
            Ispit i = zakljucaj(id);
            if (i.getOtkazan() != null) throw conflict(IspitPravila.OTKAZAN);
            boolean najavljen = i.getNajavljen() != null;
            if (najavljen && (!i.getPredmet().getId().equals(c.predmetId()) || !i.getGrupa().getId().equals(c.grupaId()))) {
                throw conflict(IspitPravila.GRUPA_PREDMET_POSLE_NAJAVE);
            }
            if (najavljen && i.isPrijava() != c.prijava()) throw conflict(IspitPravila.PRIJAVA_POSLE_NAJAVE);
            IspitTestovi.Skup skup = napravljeni.ispita(id);
            List<IspitTest> stariTestovi = testoviIspita.findByIspitIdOrderByRb(id);
            List<IspitSmena> stareSmene = smene.findByIspitIdOrderByRb(id);
            if (!skup.prazan()) {
                proveriZakljucano(stariTestovi, stareSmene, c);
            }
            boolean prijavaBilaOtvorena = IspitPravila.prijavaOtvorena(i, !skup.prazan(), sada());
            boolean datumMenja = !Objects.equals(i.getDatum(), c.datum());
            if (datumMenja && !skup.prazan()) {
                if (c.datum() == null) throw conflict(IspitPravila.TESTOVI_PRIPREMLJENI);
                if (skup.stanja().stream().anyMatch(s -> s != StanjeOnline.PRIPREMA)) throw conflict(IspitPravila.TESTOVI_POCELI);
                for (IspitTestovi.Napravljen n : skup.svi()) n.test().setDatum(c.datum());
                testRepository.saveAll(skup.svi().stream().map(IspitTestovi.Napravljen::test).toList());
            }
            boolean promena = najavljen && (datumMenja || !Objects.equals(i.getMesto(), c.mesto()));
            Map<Long, IspitSmena> pre = new HashMap<>();
            stareSmene.forEach(s -> pre.put(s.getId(), kopija(s)));
            if (!i.getPredmet().getId().equals(c.predmetId())) {
                i.setPredmet(predmeti.findById(c.predmetId()).orElseThrow(() -> bad("Predmet ne postoji.")));
            }
            if (!i.getGrupa().getId().equals(c.grupaId())) {
                i.setGrupa(grupe.findById(c.grupaId()).orElseThrow(() -> bad("Grupa ne postoji.")));
            }
            prepisi(i, c);
            ispiti.save(i);
            sacuvajTestove(i, c, stariTestovi);
            sacuvajSmene(i, c, stareSmene);
            em.flush();
            IspitObavestavanje.Slanje slanje = IspitObavestavanje.Slanje.nista();
            if (promena) {
                boolean iPublika = prijavaBilaOtvorena || IspitPravila.prijavaOtvorena(i, !skup.prazan(), sada());
                slanje = obavestiSve(i, VrstaStudentskogObavestenja.ISPIT_PROMENA, iPublika);
            } else if (najavljen && i.getRasporedObjavljen() != null) {
                Set<Long> izmenjene = new HashSet<>();
                for (IspitSmena s : smene.findByIspitIdOrderByRb(id)) {
                    IspitSmena p = pre.get(s.getId());
                    if (p != null && (!p.getPocetak().equals(s.getPocetak()) || !Objects.equals(p.getMesto(), s.getMesto()))) {
                        izmenjene.add(s.getId());
                    }
                }
                if (!izmenjene.isEmpty()) {
                    slanje = obavestiOSmeni(i, studenti.spisak(id).stream()
                            .filter(s -> izmenjene.contains(s.getSmenaId())).toList(), VestOSmeni.PROMENJENA);
                }
            }
            return new Rad<>(citanje.detalji(i), slanje);
        });
        return posle(rad, mejl);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void obrisi(Long id) {
        pisi(() -> {
            Ispit i = zakljucaj(id);
            if (i.getNajavljen() != null) throw conflict(IspitPravila.NAJAVLJEN_SE_NE_BRISE);
            if (!napravljeni.ispita(id).prazan()) throw conflict(IspitPravila.TESTOVI_PRIPREMLJENI);
            ispiti.delete(i);
            log.info("Ispit obrisan: id={}", id);
            return null;
        });
    }

    /**
     * Najava (spec 3.2): bez prijave na spisak ulaze studenti grupe sa svim testovima ispita; obaveštenje {@code ISPIT_NAJAVA}
     * ide spisku, a uz prijavu i publici ({@link IspitKandidati#publika}): grupi i starijima koji su slušali sa njom.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public IspitDetails najavi(Long id, boolean mejl) {
        Rad<IspitDetails> rad = pisi(() -> {
            Ispit i = zakljucaj(id);
            if (i.getOtkazan() != null) throw conflict(IspitPravila.OTKAZAN);
            if (i.getNajavljen() != null) throw conflict(IspitPravila.VEC_NAJAVLJEN);
            i.setNajavljen(sada());
            i.setIzmenjeno(sada());
            ispiti.save(i);
            List<IspitTest> testovi = testoviIspita.findByIspitIdOrderByRb(id);
            Set<Long> sviTestovi = testovi.stream().map(IspitTest::getId).collect(Collectors.toCollection(LinkedHashSet::new));
            if (!i.isPrijava()) {
                Set<Long> vec = studenti.spisak(id).stream().map(s -> s.getStudent().getId()).collect(Collectors.toSet());
                for (Long sid : kandidati.grupa(i)) {
                    if (vec.contains(sid)) continue;
                    IspitStudent r = new IspitStudent();
                    r.setIspitId(id);
                    r.setStudent(studentRepository.getReferenceById(sid));
                    r.setIzvor(IzvorNaIspitu.SPISAK);
                    r.setKreirano(sada());
                    r.setTestIds(new LinkedHashSet<>(sviTestovi));
                    studenti.save(r);
                }
            }
            em.flush();
            IspitObavestavanje.Slanje s = obavestiSve(i, VrstaStudentskogObavestenja.ISPIT_NAJAVA, i.isPrijava());
            log.info("Ispit najavljen: id={}, prijava={}", id, i.isPrijava());
            return new Rad<>(citanje.detalji(i), s);
        });
        return posle(rad, mejl);
    }

    /**
     * Otkazivanje (spec 3.8): ispit sa napravljenim testom koji nije u pripremi se ne otkazuje (409); testovi u pripremi se
     * brišu, red ispita ostaje sa oznakom „otkazan”, spisak (dok je prijava
     * otvorena i publika najave) dobija {@code ISPIT_OTKAZAN}.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public IspitDetails otkazi(Long id, boolean mejl) {
        Rad<IspitDetails> rad = pisi(() -> {
            Ispit i = zakljucaj(id);
            if (i.getOtkazan() != null) throw conflict(IspitPravila.OTKAZAN);
            if (i.getNajavljen() == null) throw conflict(IspitPravila.NIJE_NAJAVLJEN);
            IspitTestovi.Skup skup = napravljeni.ispita(id);
            if (skup.stanja().stream().anyMatch(s -> s != StanjeOnline.PRIPREMA)) throw conflict(IspitPravila.POCELI_NE_OTKAZUJE);
            boolean iPublika = IspitPravila.prijavaOtvorena(i, !skup.prazan(), sada());
            for (Long t : skup.idTestova()) testService.obrisi(t);
            cekanje.zatvoriSve(id);
            i.setOtkazan(sada());
            i.setIzmenjeno(sada());
            ispiti.save(i);
            em.flush();
            IspitObavestavanje.Slanje s = obavestiSve(i, VrstaStudentskogObavestenja.ISPIT_OTKAZAN, iPublika);
            log.info("Ispit otkazan: id={}, obrisano testova={}", id, skup.idTestova().size());
            return new Rad<>(citanje.detalji(i), s);
        });
        return posle(rad, mejl);
    }

    // ================================================================ spisak

    /** Nastavnik dodaje studenta grupe ispita ili starije generacije; {@code testIds} {@code null} = svi testovi ispita. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SpisakIspita dodajStudenta(Long id, DodajNaIspitCmd cmd) {
        if (cmd == null || cmd.studentId() == null) throw bad("Student je obavezan.");
        return pisi(() -> {
            Ispit i = zakljucaj(id);
            if (i.getOtkazan() != null) throw conflict(IspitPravila.OTKAZAN);
            Student st = studentRepository.findById(cmd.studentId()).orElseThrow(() -> bad("Student ne postoji."));
            if (studenti.zaStudentaForUpdate(id, st.getId()).isPresent()) throw conflict(IspitPravila.VEC_NA_SPISKU);
            if (!kandidati.smeNaIspit(st.getId(), i)) throw bad(IspitPravila.NE_SME);
            IspitStudent r = new IspitStudent();
            r.setIspitId(id);
            r.setStudent(st);
            r.setIzvor(IzvorNaIspitu.NASTAVNIK);
            r.setKreirano(sada());
            r.setTestIds(new LinkedHashSet<>(testoviStudenta(id, cmd.testIds())));
            studenti.saveAndFlush(r);
            return citanje.spisak(i);
        });
    }

    /**
     * Premeštanje u smenu i izbor testova (spec 3.4, 3.6): posle pripreme testova primerci idu za redom spiska
     * ({@link IspitPremestanje}); posle objave rasporeda student dobija {@code ISPIT_SMENA} kad mu se smena promeni.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SpisakIspita izmeniStudenta(Long id, Long studentId, IzmenaNaIspituCmd cmd) {
        if (cmd == null) throw bad("Neispravan zahtev.");
        boolean mejl = cmd.posaljiMejl() == null || cmd.posaljiMejl();
        Rad<SpisakIspita> rad = pisi(() -> {
            Ispit i = zakljucaj(id);
            if (i.getOtkazan() != null) throw conflict(IspitPravila.OTKAZAN);
            IspitStudent r = studenti.zaStudentaForUpdate(id, studentId).orElseThrow(() -> conflict(IspitPravila.NIJE_NA_SPISKU));
            if (cmd.smenaId() != null && smene.findById(cmd.smenaId()).filter(s -> s.getIspitId().equals(id)).isEmpty()) {
                throw bad("Smena ne pripada ispitu.");
            }
            Set<Long> testovi = cmd.testIds() == null ? new LinkedHashSet<>(r.getTestIds())
                    : new LinkedHashSet<>(testoviStudenta(id, cmd.testIds()));
            boolean imaoSmenu = r.getSmenaId() != null;
            boolean novaSmena = !Objects.equals(r.getSmenaId(), cmd.smenaId());
            premestanje.uskladi(id, studentId, cmd.smenaId(), testovi, novaSmena);
            r.setSmenaId(cmd.smenaId());
            r.setTestIds(testovi);
            studenti.saveAndFlush(r);
            cekanje.uskladiZahtev(i, studentId);
            IspitObavestavanje.Slanje s = IspitObavestavanje.Slanje.nista();
            if (novaSmena && cmd.smenaId() != null && i.getRasporedObjavljen() != null) {
                s = obavestiOSmeni(i, List.of(r), imaoSmenu ? VestOSmeni.PROMENJENA : VestOSmeni.ODREDJENA);
            }
            return new Rad<>(citanje.spisak(i), s);
        });
        IspitObavestavanje.Ishod o = rad.slanje().kljuc() == null ? IspitObavestavanje.Ishod.BEZ_MEJLA
                : obavestavanje.posalji(rad.slanje(), mejl);
        SpisakIspita sp = rad.vrednost();
        return new SpisakIspita(sp.ispitId(), sp.rasporedObjavljen(), sp.smene(), sp.studenti(), o.obavesteno(), o.neposlato());
    }

    /** Uklanja studenta sa spiska (i njegove neuđene primerke; ušao je 409). */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SpisakIspita ukloniStudenta(Long id, Long studentId) {
        return pisi(() -> {
            Ispit i = zakljucaj(id);
            IspitStudent r = studenti.zaStudentaForUpdate(id, studentId).orElseThrow(() -> conflict(IspitPravila.NIJE_NA_SPISKU));
            premestanje.uskladi(id, studentId, null, Set.of(), false);
            studenti.delete(r);
            em.flush();
            cekanje.uskladiZahtev(i, studentId);
            return citanje.spisak(i);
        });
    }

    /**
     * „Rasporedi nasumično” / „Promešaj ponovo” (spec 3.4): svi studenti spiska iznova, do objave rasporeda. Žreb se
     * ponavlja iz {@code ispiti.seme}: {@link IspitPravila#rasporedi} nad id-jevima redova spiska rastuće i smenama po {@code rb}.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SpisakIspita rasporedi(Long id) {
        return pisi(() -> {
            Ispit i = zakljucaj(id);
            if (i.getOtkazan() != null) throw conflict(IspitPravila.OTKAZAN);
            if (i.getRasporedObjavljen() != null) throw conflict(IspitPravila.RASPORED_OBJAVLJEN);
            if (!napravljeni.ispita(id).prazan()) throw conflict(IspitPravila.TESTOVI_PRIPREMLJENI);
            List<IspitStudent> spisak = studenti.spisak(id);
            i.setSeme(random.nextLong());
            ispiti.save(i);
            Map<Long, Long> raspored = IspitPravila.rasporedi(spisak.stream().map(IspitStudent::getId).sorted().toList(),
                    smene.findByIspitIdOrderByRb(id).stream()
                            .map(s -> new IspitPravila.MestoSmene(s.getId(), s.getKapacitet())).toList(),
                    new Random(i.getSeme()));
            for (IspitStudent s : spisak) s.setSmenaId(raspored.get(s.getId()));
            studenti.saveAllAndFlush(spisak);
            log.info("Ispit raspoređen: id={}, studenata={}, seme={}", id, spisak.size(), i.getSeme());
            return citanje.spisak(i);
        });
    }

    /** Objava rasporeda (spec 3.5): traži najavu, datum i smenu svakog studenta; svako dobija svoju smenu ({@code ISPIT_SMENA}). */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SpisakIspita objaviRaspored(Long id, boolean mejl) {
        Rad<SpisakIspita> rad = pisi(() -> {
            Ispit i = zakljucaj(id);
            if (i.getOtkazan() != null) throw conflict(IspitPravila.OTKAZAN);
            if (i.getNajavljen() == null) throw conflict(IspitPravila.NIJE_NAJAVLJEN);
            if (i.getRasporedObjavljen() != null) throw conflict(IspitPravila.RASPORED_VEC_OBJAVLJEN);
            if (i.getDatum() == null) throw conflict(IspitPravila.NEMA_DATUM);
            List<IspitStudent> spisak = studenti.spisak(id);
            long bez = spisak.stream().filter(s -> s.getSmenaId() == null).count();
            if (bez > 0) throw conflict(bez + " studenata nema smenu.");
            i.setRasporedObjavljen(sada());
            i.setIzmenjeno(sada());
            ispiti.saveAndFlush(i);
            IspitObavestavanje.Slanje s = obavestiOSmeni(i, spisak, VestOSmeni.OBJAVLJENA);
            log.info("Raspored ispita objavljen: id={}, studenata={}", id, spisak.size());
            return new Rad<>(citanje.spisak(i), s);
        });
        IspitObavestavanje.Ishod o = obavestavanje.posalji(rad.slanje(), mejl);
        SpisakIspita sp = rad.vrednost();
        return new SpisakIspita(sp.ispitId(), sp.rasporedObjavljen(), sp.smene(), sp.studenti(), o.obavesteno(), o.neposlato());
    }

    // ================================================================ testovi i dan ispita

    /**
     * „Pripremi testove” (spec 3.6): za svaku smenu × test ispita sa šablonom i bar jednim studentom te smene koji polaže taj
     * test pravi online test ({@link OnlineTestService#kreirajZaIspit}); par koji već ima test se preskače. Test druge smene
     * istog testa ispita izbegava varijante već izvučene za druge smene kad u banci ima drugih (dopuna ugovora 10); kad nema,
     * test nastaje i u {@code preskoceno} ide upozorenje.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PripremaTestova pripremiTestove(Long id) {
        return pisi(() -> {
            Ispit i = zakljucaj(id);
            if (i.getOtkazan() != null) throw conflict(IspitPravila.OTKAZAN);
            if (i.getNajavljen() == null) throw conflict(IspitPravila.NIJE_NAJAVLJEN);
            if (i.getDatum() == null) throw conflict(IspitPravila.NEMA_DATUM);
            List<IspitStudent> spisak = studenti.spisak(id);
            long bez = spisak.stream().filter(s -> s.getSmenaId() == null).count();
            if (bez > 0) throw conflict(bez + " studenata nema smenu.");
            List<IspitTest> testovi = testoviIspita.findByIspitIdOrderByRb(id);
            List<IspitSmena> sm = smene.findByIspitIdOrderByRb(id);
            List<String> preskoceno = new ArrayList<>();
            int napravljeno = 0;
            for (IspitTest t : testovi) {
                String tip = t.getTipTesta().getNaziv();
                if (t.getSablonId() == null) {
                    preskoceno.add(tip + ": nema šablon, test napravi ručno");
                    continue;
                }
                for (IspitSmena s : sm) {
                    IspitTestovi.Skup skup = napravljeni.ispita(id);
                    if (skup.za(s.getId(), t.getId()).isPresent()) continue;
                    List<Long> ids = spisak.stream()
                            .filter(r -> s.getId().equals(r.getSmenaId()) && r.getTestIds().contains(t.getId()))
                            .map(r -> r.getStudent().getId()).toList();
                    if (ids.isEmpty()) continue;
                    Set<Long> izbegni = varijante(skup.svi().stream().filter(n -> n.ispitTestId().equals(t.getId()))
                            .map(n -> n.test().getId()).toList());
                    online.kreirajZaIspit(new NoviOnlineTestCmd(t.getSablonId(), i.getGrupa().getId(), t.getTipTesta().getId(),
                            i.getDatum(), t.getTrajanjeMin(), null, null, ids, null, null, null, null), s.getId(), t.getId(), izbegni);
                    napravljeno++;
                }
            }
            em.flush();
            preskoceno.addAll(deljeniZadaci(id, testovi, sm));
            log.info("Testovi ispita pripremljeni: id={}, napravljeno={}", id, napravljeno);
            return new PripremaTestova(napravljeno, preskoceno, citanje.detalji(i));
        });
    }

    /** „Otvori ulaz u smenu N”: otvara ulaz svakom testu smene koji je u pripremi i ima studente. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DanIspita otvoriUlaz(Long id, Long smenaId, OtvoriUlazSmeneCmd cmd) {
        return pisi(() -> {
            Ispit i = zakljucaj(id);
            if (smene.findById(smenaId).filter(s -> s.getIspitId().equals(id)).isEmpty()) throw nema();
            int otvoreno = 0;
            for (IspitTestovi.Napravljen n : napravljeni.ispita(id).smene(smenaId).stream()
                    .sorted((a, b) -> Long.compare(a.test().getId(), b.test().getId())).toList()) {
                if (n.stanje() != StanjeOnline.PRIPREMA) continue;
                online.otvoriUlaz(n.test().getId(), new OtvoriUlazCmd(cmd != null && Boolean.TRUE.equals(cmd.ulazniKod())));
                otvoreno++;
            }
            if (otvoreno == 0) throw conflict(IspitPravila.NEMA_TESTOVA_SMENE);
            em.flush();
            return citanje.dan(i);
        });
    }

    // ================================================================ pomoćno

    /** Rezultat transakcije i šta posle nje treba poslati. */
    record Rad<T>(T vrednost, IspitObavestavanje.Slanje slanje) {}

    private <T> T pisi(Supplier<T> rad) {
        return transakcija.execute(s -> {
            em.clear();
            return rad.get();
        });
    }

    private IspitDetails posle(Rad<IspitDetails> rad, boolean mejl) {
        if (rad.slanje().kljuc() == null) return rad.vrednost();
        IspitObavestavanje.Ishod o = obavestavanje.posalji(rad.slanje(), mejl);
        return rad.vrednost().saObavestenjem(o.obavesteno(), o.neposlato());
    }

    private Ispit zakljucaj(Long id) {
        return ispiti.findByIdForUpdate(id).orElseThrow(IspitPravila::nema);
    }

    private LocalDateTime sada() {
        return LocalDateTime.now(clock);
    }

    private void prepisi(Ispit i, IspitPravila.Cista c) {
        i.setNaziv(c.naziv());
        i.setDatum(c.datum());
        i.setMesto(c.mesto());
        i.setNapomena(c.napomena());
        i.setPrijava(c.prijava());
        i.setRokPrijave(c.rokPrijave());
        i.setIzmenjeno(sada());
    }

    /** Posle pripreme: isti testovi ispita (id, tip, šablon, trajanje) i iste smene (id, vreme); kapacitet i mesto smene slobodni. */
    private static void proveriZakljucano(List<IspitTest> testovi, List<IspitSmena> sm, IspitPravila.Cista c) {
        Map<Long, IspitTest> t = testovi.stream().collect(Collectors.toMap(IspitTest::getId, Function.identity()));
        if (c.testovi().size() != testovi.size()) throw conflict(IspitPravila.TESTOVI_PRIPREMLJENI);
        for (IspitPravila.TestCist x : c.testovi()) {
            IspitTest s = x.id() == null ? null : t.get(x.id());
            if (s == null || !s.getTipTesta().getId().equals(x.tipTestaId()) || !Objects.equals(s.getSablonId(), x.sablonId())
                    || !Objects.equals(s.getTrajanjeMin(), x.trajanjeMin())) {
                throw conflict(IspitPravila.TESTOVI_PRIPREMLJENI);
            }
        }
        Map<Long, IspitSmena> m = sm.stream().collect(Collectors.toMap(IspitSmena::getId, Function.identity()));
        if (c.smene().size() != sm.size()) throw conflict(IspitPravila.TESTOVI_PRIPREMLJENI);
        for (IspitPravila.SmenaCista x : c.smene()) {
            IspitSmena s = x.id() == null ? null : m.get(x.id());
            if (s == null || !s.getPocetak().equals(x.pocetak())) throw conflict(IspitPravila.TESTOVI_PRIPREMLJENI);
        }
    }

    private void sacuvajTestove(Ispit i, IspitPravila.Cista c, List<IspitTest> stari) {
        Map<Long, IspitTest> poId = stari.stream().collect(Collectors.toMap(IspitTest::getId, Function.identity()));
        Set<Long> zadrzani = new HashSet<>();
        List<IspitTest> novi = new ArrayList<>();
        for (IspitPravila.TestCist x : c.testovi()) {
            IspitTest t;
            if (x.id() != null) {
                t = poId.get(x.id());
                if (t == null) throw bad("Test ispita ne postoji.");
                zadrzani.add(x.id());
            } else {
                t = new IspitTest();
                t.setIspitId(i.getId());
            }
            TipTesta tip = tipovi.findById(x.tipTestaId()).orElseThrow(() -> bad("Tip testa ne postoji."));
            if (!tip.getPredmet().getId().equals(i.getPredmet().getId())) throw bad("Tip testa ne pripada predmetu ispita.");
            if (!Boolean.TRUE.equals(tip.getAktivan()) && (t.getTipTesta() == null || !t.getTipTesta().getId().equals(tip.getId()))) {
                throw bad("Tip testa nije aktivan.");
            }
            if (x.sablonId() != null && !Objects.equals(t.getSablonId(), x.sablonId())) {
                SablonTesta s = sabloni.findById(x.sablonId()).orElseThrow(() -> bad("Šablon ne postoji."));
                if (!s.getPredmet().getId().equals(i.getPredmet().getId())) throw bad("Šablon ne pripada predmetu ispita.");
                if (s.isArhiviran()) throw bad("Šablon je arhiviran.");
            }
            t.setTipTesta(tip);
            t.setSablonId(x.sablonId());
            t.setTrajanjeMin(x.trajanjeMin());
            novi.add(t);
        }
        List<IspitTest> dodati = novi.stream().filter(t -> t.getId() == null).toList();
        Set<Long> uklonjeni = stari.stream().map(IspitTest::getId).filter(t -> !zadrzani.contains(t)).collect(Collectors.toSet());
        // bez prijave svi na spisku polažu sve testove, pa i nov; uz prijavu student bira sam
        List<IspitStudent> spisak = dodati.isEmpty() && uklonjeni.isEmpty() ? List.of() : studenti.spisak(i.getId());
        boolean dodajSvima = !i.isPrijava() && !dodati.isEmpty();
        if (!uklonjeni.isEmpty()) {
            for (IspitStudent r : spisak) {
                r.getTestIds().removeAll(uklonjeni);
                if (r.getTestIds().isEmpty() && !dodajSvima) throw conflict(IspitPravila.POLAZU_SAMO_TAJ_TEST);
            }
            studenti.saveAllAndFlush(spisak);
            stari.stream().filter(t -> uklonjeni.contains(t.getId())).forEach(testoviIspita::delete);
        }
        // rb su jedinstveni po ispitu: prvo privremeni, pa konačni redosled
        renumerisi(novi, IspitTest::setRb, testoviIspita::saveAllAndFlush);
        if (dodajSvima && !spisak.isEmpty()) {
            List<Long> ids = dodati.stream().map(IspitTest::getId).toList();
            spisak.forEach(r -> r.getTestIds().addAll(ids));
            studenti.saveAllAndFlush(spisak);
        }
    }

    private void sacuvajSmene(Ispit i, IspitPravila.Cista c, List<IspitSmena> stare) {
        Map<Long, IspitSmena> poId = stare.stream().collect(Collectors.toMap(IspitSmena::getId, Function.identity()));
        Set<Long> zadrzane = new HashSet<>();
        List<IspitSmena> nove = new ArrayList<>();
        for (IspitPravila.SmenaCista x : c.smene()) {
            IspitSmena s;
            if (x.id() != null) {
                s = poId.get(x.id());
                if (s == null) throw bad("Smena ne postoji.");
                zadrzane.add(x.id());
            } else {
                s = new IspitSmena();
                s.setIspitId(i.getId());
            }
            s.setPocetak(x.pocetak());
            s.setKapacitet(x.kapacitet());
            s.setMesto(x.mesto());
            nove.add(s);
        }
        for (IspitSmena s : stare) {
            if (zadrzane.contains(s.getId())) continue;
            if (studenti.countBySmenaId(s.getId()) > 0) throw conflict(IspitPravila.SMENA_IMA_STUDENTE);
            smene.delete(s);
        }
        renumerisi(nove, IspitSmena::setRb, smene::saveAllAndFlush);
    }

    private <T> void renumerisi(List<T> redom, java.util.function.ObjIntConsumer<T> rb,
                                java.util.function.Consumer<List<T>> sacuvaj) {
        for (int k = 0; k < redom.size(); k++) rb.accept(redom.get(k), 100 + k);
        em.flush();
        sacuvaj.accept(redom);
        for (int k = 0; k < redom.size(); k++) rb.accept(redom.get(k), k + 1);
        sacuvaj.accept(redom);
    }

    private static IspitSmena kopija(IspitSmena s) {
        IspitSmena k = new IspitSmena();
        k.setId(s.getId());
        k.setPocetak(s.getPocetak());
        k.setMesto(s.getMesto());
        return k;
    }

    /** Testovi ispita koje student polaže: {@code null} = svi; inače neprazan podskup testova ovog ispita. */
    List<Long> testoviStudenta(Long ispitId, Collection<Long> izbor) {
        List<Long> svi = testoviIspita.findByIspitIdOrderByRb(ispitId).stream().map(IspitTest::getId).toList();
        if (izbor == null) return svi;
        Set<Long> s = new LinkedHashSet<>(izbor);
        if (s.isEmpty() || s.contains(null)) throw bad(IspitPravila.IZABERI_TEST);
        if (!svi.containsAll(s)) throw bad("Test ne pripada ispitu.");
        return svi.stream().filter(s::contains).toList();
    }

    /** Obaveštenje celom spisku, i kad je {@code iPublika} onima van spiska kojima ide najava ispita sa prijavom. */
    private IspitObavestavanje.Slanje obavestiSve(Ispit i, VrstaStudentskogObavestenja vrsta, boolean iPublika) {
        List<IspitStudent> spisak = studenti.spisak(i.getId());
        List<IspitObavestavanje.Primalac> primaoci = new ArrayList<>(primaoci(i, vrsta, spisak, null));
        if (iPublika) {
            Set<Long> van = new LinkedHashSet<>(kandidati.publika(i));
            spisak.forEach(r -> van.remove(r.getStudent().getId()));
            for (Student st : studentRepository.findAllById(van)) {
                primaoci.add(primalac(i, st, vrsta, null, List.of(), null));
            }
        }
        return obavestavanje.upisi(i.getId(), vrsta, primaoci);
    }

    /** {@code ISPIT_SMENA}: svako dobija svoju smenu. */
    private IspitObavestavanje.Slanje obavestiOSmeni(Ispit i, List<IspitStudent> redovi, VestOSmeni vest) {
        return obavestavanje.upisi(i.getId(), VrstaStudentskogObavestenja.ISPIT_SMENA,
                primaoci(i, VrstaStudentskogObavestenja.ISPIT_SMENA, redovi, vest));
    }

    /** Redovi spiska kao primaoci, svaki sa svojom smenom (posle objave) i svojim testovima. */
    private List<IspitObavestavanje.Primalac> primaoci(Ispit i, VrstaStudentskogObavestenja vrsta, List<IspitStudent> redovi,
                                                       VestOSmeni vest) {
        Map<Long, IspitSmena> sm = smene.findByIspitIdOrderByRb(i.getId()).stream()
                .collect(Collectors.toMap(IspitSmena::getId, Function.identity()));
        Map<Long, String> tipovi = testoviIspita.findByIspitIdOrderByRb(i.getId()).stream()
                .collect(Collectors.toMap(IspitTest::getId, t -> t.getTipTesta().getNaziv(), (a, b) -> a, LinkedHashMap::new));
        return redovi.stream().map(r -> primalac(i, r.getStudent(), vrsta,
                i.getRasporedObjavljen() != null && r.getSmenaId() != null ? sm.get(r.getSmenaId()) : null,
                tipovi.entrySet().stream().filter(e -> r.getTestIds().contains(e.getKey())).map(Map.Entry::getValue).toList(),
                vest)).toList();
    }

    private static IspitObavestavanje.Primalac primalac(Ispit i, Student st, VrstaStudentskogObavestenja vrsta, IspitSmena s,
                                                        List<String> testovi, VestOSmeni vest) {
        String mesto = s != null && s.getMesto() != null ? s.getMesto() : i.getMesto();
        return new IspitObavestavanje.Primalac(st.getId(), st.vokativIliIme(), st.getEmail(), new PorukaIspita(vrsta, vest,
                i.getId(), i.getNaziv(), i.getPredmet().getNaziv(), i.getDatum(), s == null ? null : s.getPocetak(), mesto,
                i.getNapomena(), testovi));
    }

    /** Varijante izvučene u datim testovima (primerci). */
    private Set<Long> varijante(List<Long> testIds) {
        if (testIds.isEmpty()) return Set.of();
        @SuppressWarnings("unchecked")
        List<Number> l = em.createNativeQuery("""
                SELECT DISTINCT z.varijanta_id FROM test_primerak_zadaci z JOIN test_primerci p ON p.id = z.primerak_id
                WHERE p.test_id IN (:ids)""").setParameter("ids", testIds).getResultList();
        return l.stream().map(Number::longValue).collect(Collectors.toSet());
    }

    /** Upozorenja „Smene X i Y dele zadatke” za testove istog testa ispita čije se varijante preklapaju. */
    private List<String> deljeniZadaci(Long id, List<IspitTest> testovi, List<IspitSmena> sm) {
        IspitTestovi.Skup skup = napravljeni.ispita(id);
        Map<Long, Integer> rb = sm.stream().collect(Collectors.toMap(IspitSmena::getId, IspitSmena::getRb));
        List<String> u = new ArrayList<>();
        for (IspitTest t : testovi) {
            List<IspitTestovi.Napravljen> lista = skup.svi().stream().filter(n -> n.ispitTestId().equals(t.getId()))
                    .sorted((a, b) -> Integer.compare(rb.getOrDefault(a.ispitSmenaId(), 0), rb.getOrDefault(b.ispitSmenaId(), 0)))
                    .toList();
            for (int a = 0; a < lista.size(); a++) {
                Set<Long> va = varijante(List.of(lista.get(a).test().getId()));
                for (int b = a + 1; b < lista.size(); b++) {
                    Set<Long> vb = varijante(List.of(lista.get(b).test().getId()));
                    if (va.stream().anyMatch(vb::contains)) {
                        u.add(t.getTipTesta().getNaziv() + ": smene " + rb.get(lista.get(a).ispitSmenaId()) + " i "
                                + rb.get(lista.get(b).ispitSmenaId()) + " dele zadatke: u banci nema dovoljno varijanti.");
                    }
                }
            }
        }
        return u;
    }

    /** Stanje za MCP i druge čitaoce. */
    @Transactional(readOnly = true)
    public StanjeIspita stanje(Long id) {
        Ispit i = ispiti.saDetaljima(id).orElseThrow(IspitPravila::nema);
        return IspitPravila.stanje(i, napravljeni.ispita(id).stanja(), LocalDate.now(clock));
    }
}
