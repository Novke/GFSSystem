package tri.novica.gfssystem.service.ispit;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.dto.ispit.PustiCmd;
import tri.novica.gfssystem.dto.ispit.StanjeUlaza;
import tri.novica.gfssystem.dto.ispit.UlazIspita;
import tri.novica.gfssystem.dto.ispit.ZahtevUlaza;
import tri.novica.gfssystem.entity.ispit.Ispit;
import tri.novica.gfssystem.entity.ispit.IspitSmena;
import tri.novica.gfssystem.entity.ispit.IspitStudent;
import tri.novica.gfssystem.entity.ispit.IspitTest;
import tri.novica.gfssystem.entity.ispit.IspitZahtev;
import tri.novica.gfssystem.entity.ispit.IzvorNaIspitu;
import tri.novica.gfssystem.entity.ispit.StanjeZahteva;
import tri.novica.gfssystem.repository.StudentRepository;
import tri.novica.gfssystem.repository.ispit.IspitRepository;
import tri.novica.gfssystem.repository.ispit.IspitSmenaRepository;
import tri.novica.gfssystem.repository.ispit.IspitStudentRepository;
import tri.novica.gfssystem.repository.ispit.IspitTestRepository;
import tri.novica.gfssystem.repository.ispit.IspitZahtevRepository;
import tri.novica.gfssystem.service.prijava.ObavestenjeServis;
import tri.novica.gfssystem.service.test.OnlineTestService;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static tri.novica.gfssystem.service.ispit.IspitPravila.bad;
import static tri.novica.gfssystem.service.ispit.IspitPravila.conflict;

/**
 * Ulaz samo u svoju smenu (spec 6, izbor „a”): stanje za računar studenta (koje pri čitanju pravi zahtev), zahtevi za
 * nastavnika, „Pusti u ovu smenu” i „Odbij”, i čišćenje. Redosled zaključavanja: red ispita → zahtev → red spiska → testovi.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class IspitZahteviService {

    /** Posle „Odbij” novi zahtev isti student pravi tek posle ovoliko. */
    static final Duration PAUZA_POSLE_ODBIJANJA = Duration.ofMinutes(2);

    private final IspitRepository ispiti;
    private final IspitSmenaRepository smene;
    private final IspitTestRepository testoviIspita;
    private final IspitStudentRepository studenti;
    private final IspitZahtevRepository zahtevi;
    private final StudentRepository studentRepository;
    private final IspitTestovi napravljeni;
    private final IspitCitanje citanje;
    private final IspitPremestanje premestanje;
    private final IspitCekanje cekanje;
    private final ObavestenjeServis obavestenja;
    private final EntityManager em;
    private final Clock clock;

    // ================================================================ student

    /**
     * {@code GET /public/nalog/ispiti/ulaz}: za današnji ispit sa trenutnom smenom u kojoj student nema primerak (a nije radio
     * nijedan test ispita) vraća stanje i, kad treba, pravi zahtev (jedan otvoren po studentu i ispitu, pod zaključanim redom
     * ispita) i obaveštava nastavnika. Otvoren zahtev prati smenu koja sada prima, a zatvara se kad student više nema šta da
     * čeka. {@link Optional#empty()} = 204.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Optional<UlazIspita> ulaz(Long studentId) {
        LocalDate danas = LocalDate.now(clock);
        for (Long ispitId : ispiti.najavljeniUProzoru(danas, danas).stream().map(Ispit::getId).toList()) {
            Optional<UlazIspita> u = ulaz(studentId, ispitId);
            if (u.isPresent()) return u;
        }
        return Optional.empty();
    }

    private Optional<UlazIspita> ulaz(Long studentId, Long ispitId) {
        // provera bez brave: većina računara nema šta da čeka, a pita na svakih nekoliko sekundi
        IspitCekanje.Ishod pre = cekanje.oceni(ispiti.saDetaljima(ispitId).orElseThrow(), studentId).ishod();
        if (pre == IspitCekanje.Ishod.NEMA_SMENE || pre == IspitCekanje.Ishod.NE_CEKA
                && !zahtevi.existsByIspitIdAndStudentIdAndStanje(ispitId, studentId, StanjeZahteva.CEKA)) {
            return Optional.empty();
        }
        // odluka se donosi iznova pod bravom, nad svežim redovima: „Pusti” je mogao da prođe između provere i brave
        em.flush();
        em.clear();
        ispiti.findByIdForUpdate(ispitId).orElseThrow();
        Ispit i = ispiti.saDetaljima(ispitId).orElseThrow();
        if (i.getOtkazan() != null) return Optional.empty();
        IspitCekanje.Stanje s = cekanje.oceni(i, studentId);
        if (s.ishod() == IspitCekanje.Ishod.NE_CEKA) cekanje.uskladiZahtev(i, studentId);
        if (s.ishod() != IspitCekanje.Ishod.CEKA) return Optional.empty();

        LocalDateTime sada = LocalDateTime.now(clock);
        Optional<IspitZahtev> poslednji = zahtevi.findFirstByIspitIdAndStudentIdOrderByKreiranoDescIdDesc(ispitId, studentId);
        StanjeUlaza stanje = s.red().isPresent() ? StanjeUlaza.DRUGA_SMENA : StanjeUlaza.NIJE_NA_SPISKU;
        if (poslednji.isPresent() && poslednji.get().getStanje() == StanjeZahteva.CEKA) {
            cekanje.prati(poslednji.get(), s);
        } else if (poslednji.isPresent() && poslednji.get().getStanje() == StanjeZahteva.ODBIJEN
                && poslednji.get().getResen() != null && poslednji.get().getResen().plus(PAUZA_POSLE_ODBIJANJA).isAfter(sada)) {
            stanje = StanjeUlaza.ODBIJEN;
        } else {
            noviZahtev(i, studentId, s, sada);
        }
        IspitSmena moja = i.getRasporedObjavljen() == null ? null : s.smena(s.smenaStudenta()).orElse(null);
        String mesto = moja != null && moja.getMesto() != null ? moja.getMesto() : i.getMesto();
        return Optional.of(new UlazIspita(ispitId, i.getNaziv(), mesto, moja == null ? null : IspitPravila.hhmm(moja.getPocetak()),
                pocetak(s, s.trenutna()), stanje));
    }

    private void noviZahtev(Ispit i, Long studentId, IspitCekanje.Stanje s, LocalDateTime sada) {
        IspitZahtev z = new IspitZahtev();
        z.setIspitId(i.getId());
        z.setStudentId(studentId);
        z.setSmenaId(s.trenutna());
        z.setSmenaStudentaId(s.smenaStudenta());
        z.setStanje(StanjeZahteva.CEKA);
        z.setKreirano(sada);
        z = zahtevi.saveAndFlush(z);
        Map<String, Object> podaci = new LinkedHashMap<>();
        podaci.put("naSpisku", s.red().isPresent());
        podaci.put("smenaStudenta", pocetak(s, s.smenaStudenta()));
        podaci.put("trenutnaSmena", pocetak(s, s.trenutna()));
        obavestenja.ulazVanSmene(studentRepository.getReferenceById(studentId), z.getId(), i.getId(), i.getNaziv(), podaci);
        log.info("Zahtev za ulaz van smene: zahtev={}, ispit={}, student={}", z.getId(), i.getId(), studentId);
    }

    private static String pocetak(IspitCekanje.Stanje s, Long smenaId) {
        return s.smena(smenaId).map(x -> IspitPravila.hhmm(x.getPocetak())).orElse(null);
    }

    // ================================================================ nastavnik

    /** Svi otvoreni zahtevi nastali danas, najstariji prvi. */
    @Transactional(readOnly = true)
    public List<ZahtevUlaza> otvoreni() {
        return citanje.zahtevi(zahtevi.otvoreniOd(LocalDate.now(clock).atStartOfDay()));
    }

    /**
     * „Pusti u ovu smenu” (spec 6, dopune ugovora 1, 4, 6): student ide u smenu koja sada prima (kad se smena promenila od
     * nastanka zahteva, zahtev dobija novu; kad nijedna ne prima, 409 {@value IspitPravila#ULAZ_ZATVOREN}); van spiska ulazi na spisak
     * ({@code NASTAVNIK}). {@code testIds} {@code null}: na spisku njegovi testovi, van spiska svi testovi ispita. Neuđeni
     * primerci druge smene se uklanjaju, u testove te smene se dodaje; ko je već radio test ispita je 409.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ZahtevUlaza pusti(Long zahtevId, PustiCmd cmd) {
        Long ispitId = zahtevi.ispitZahteva(zahtevId).orElseThrow(IspitPravila::nema);
        Ispit i = ispiti.findByIdForUpdate(ispitId).orElseThrow(IspitPravila::nema);
        IspitZahtev z = zahtevi.findByIdForUpdate(zahtevId).orElseThrow(IspitPravila::nema);
        if (z.getStanje() != StanjeZahteva.CEKA) throw conflict(IspitPravila.ZAHTEV_RESEN);
        if (i.getOtkazan() != null) throw conflict(IspitPravila.OTKAZAN);
        List<Long> svi = testoviIspita.findByIspitIdOrderByRb(ispitId).stream().map(IspitTest::getId).toList();
        Optional<IspitStudent> postoji = studenti.zaStudentaForUpdate(ispitId, z.getStudentId());
        Set<Long> izbor;
        if (cmd != null && cmd.testIds() != null) {
            izbor = new LinkedHashSet<>(cmd.testIds());
            if (izbor.isEmpty() || izbor.contains(null)) throw bad(IspitPravila.IZABERI_TEST);
            if (!svi.containsAll(izbor)) throw bad("Test ne pripada ispitu.");
        } else {
            izbor = postoji.map(r -> (Set<Long>) new LinkedHashSet<>(r.getTestIds())).orElseGet(() -> new LinkedHashSet<>(svi));
        }
        if (premestanje.radio(ispitId, z.getStudentId())) {
            throw conflict(OnlineTestService.VEC_RADIO);
        }
        Long trenutna = citanje.trenutnaSmena(smene.findByIspitIdOrderByRb(ispitId), napravljeni.ispita(ispitId));
        if (trenutna == null) throw conflict(IspitPravila.ULAZ_ZATVOREN);
        IspitStudent r = postoji.orElseGet(() -> {
            IspitStudent n = new IspitStudent();
            n.setIspitId(ispitId);
            n.setStudent(studentRepository.getReferenceById(z.getStudentId()));
            n.setIzvor(IzvorNaIspitu.NASTAVNIK);
            n.setKreirano(LocalDateTime.now(clock));
            return n;
        });
        Set<Long> testovi = svi.stream().filter(izbor::contains).collect(Collectors.toCollection(LinkedHashSet::new));
        premestanje.uskladi(ispitId, z.getStudentId(), trenutna, testovi, true);
        r.setSmenaId(trenutna);
        r.setTestIds(testovi);
        studenti.save(r);
        z.setSmenaId(trenutna);
        z.setStanje(StanjeZahteva.PUSTEN);
        z.setResen(LocalDateTime.now(clock));
        zahtevi.saveAndFlush(z);
        obavestenja.resiUlazVanSmene(zahtevId);
        log.info("Zahtev za ulaz pušten: zahtev={}, ispit={}, student={}", zahtevId, ispitId, z.getStudentId());
        return citanje.zahtevi(List.of(z)).getFirst();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ZahtevUlaza odbij(Long zahtevId) {
        Long ispitId = zahtevi.ispitZahteva(zahtevId).orElseThrow(IspitPravila::nema);
        ispiti.findByIdForUpdate(ispitId).orElseThrow(IspitPravila::nema);
        IspitZahtev z = zahtevi.findByIdForUpdate(zahtevId).orElseThrow(IspitPravila::nema);
        if (z.getStanje() != StanjeZahteva.CEKA) throw conflict(IspitPravila.ZAHTEV_RESEN);
        z.setStanje(StanjeZahteva.ODBIJEN);
        z.setResen(LocalDateTime.now(clock));
        zahtevi.saveAndFlush(z);
        obavestenja.resiUlazVanSmene(zahtevId);
        log.info("Zahtev za ulaz odbijen: zahtev={}, ispit={}", zahtevId, ispitId);
        return citanje.zahtevi(List.of(z)).getFirst();
    }
}
