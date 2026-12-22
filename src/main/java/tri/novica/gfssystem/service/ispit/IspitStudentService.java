package tri.novica.gfssystem.service.ispit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.dto.ispit.IspitStudenta;
import tri.novica.gfssystem.dto.ispit.PrijavaIspita;
import tri.novica.gfssystem.dto.ispit.PrijavaNaIspitCmd;
import tri.novica.gfssystem.dto.ispit.TestIspitaStudenta;
import tri.novica.gfssystem.entity.ispit.Ispit;
import tri.novica.gfssystem.entity.ispit.IspitSmena;
import tri.novica.gfssystem.entity.ispit.IspitStudent;
import tri.novica.gfssystem.entity.ispit.IspitTest;
import tri.novica.gfssystem.entity.ispit.IzvorNaIspitu;
import tri.novica.gfssystem.repository.StudentRepository;
import tri.novica.gfssystem.repository.ispit.IspitRepository;
import tri.novica.gfssystem.repository.ispit.IspitSmenaRepository;
import tri.novica.gfssystem.repository.ispit.IspitStudentRepository;
import tri.novica.gfssystem.repository.ispit.IspitTestRepository;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static tri.novica.gfssystem.service.ispit.IspitPravila.bad;
import static tri.novica.gfssystem.service.ispit.IspitPravila.conflict;

/**
 * Ispiti na nalogu studenta (spec 4 i 5, ugovor 1.4): spisak, prijava i odjava (`T22`). Student se uzima samo iz sesije; DTO-i
 * nikad ne nose grupu testa, tuđa imena ni broj prijavljenih. Sve se gradi u transakciji servisa (OSIV je isključen za
 * {@code /public/nalog/**}).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class IspitStudentService {

    /** Otkazan ispit stoji na nalogu još ovoliko dana posle otkazivanja. */
    static final int DANA_OTKAZAN = 7;

    private final IspitRepository ispiti;
    private final IspitTestRepository testoviIspita;
    private final IspitSmenaRepository smene;
    private final IspitStudentRepository studenti;
    private final StudentRepository studentRepository;
    private final IspitKandidati kandidati;
    private final IspitTestovi napravljeni;
    private final Clock clock;

    /**
     * Najavljeni ispiti sa datumom danas ili kasnije (ili bez datuma), neotkazani ili otkazani u poslednjih 7 dana, na čijem je
     * spisku student ili na koje sme da se prijavi; najbliži prvi, bez datuma na kraju.
     */
    @Transactional(readOnly = true)
    public List<IspitStudenta> lista(Long studentId) {
        LocalDateTime sada = LocalDateTime.now(clock);
        LocalDate danas = sada.toLocalDate();
        List<Ispit> svi = ispiti.zaNalog(danas).stream()
                .filter(i -> i.getOtkazan() == null || i.getOtkazan().isAfter(sada.minusDays(DANA_OTKAZAN)))
                .toList();
        if (svi.isEmpty()) return List.of();
        List<Long> ids = svi.stream().map(Ispit::getId).toList();
        Map<Long, IspitStudent> moji = studenti.studentaNaIspitima(studentId, ids).stream()
                .collect(Collectors.toMap(IspitStudent::getIspitId, Function.identity()));
        Map<Long, List<IspitTest>> testovi = testoviIspita.findByIspitIdInOrderByIspitIdAscRbAsc(ids).stream()
                .collect(Collectors.groupingBy(IspitTest::getIspitId));
        Map<Long, IspitSmena> sm = smene.findByIspitIdInOrderByIspitIdAscRbAsc(ids).stream()
                .collect(Collectors.toMap(IspitSmena::getId, Function.identity()));
        Map<Long, IspitTestovi.Skup> skupovi = napravljeni.ispita(ids);
        List<IspitStudenta> ishod = new ArrayList<>();
        for (Ispit i : svi) {
            IspitStudent red = moji.get(i.getId());
            if (red == null && !(i.isPrijava() && kandidati.smeDaSePrijavi(studentId, i))) continue;
            boolean napravljen = skupovi.containsKey(i.getId()) && !skupovi.get(i.getId()).prazan();
            ishod.add(dto(i, red, testovi.getOrDefault(i.getId(), List.of()), sm, napravljen, sada));
        }
        ishod.sort(Comparator.comparing((IspitStudenta x) -> x.datum() == null ? LocalDate.MAX : x.datum())
                .thenComparing(IspitStudenta::id));
        return ishod;
    }

    /** Prijava ili izmena prijave (spec 5): bar jedan test, dok je prijava otvorena; ko ne sme na ispit dobija 404. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public IspitStudenta prijavi(Long studentId, Long ispitId, PrijavaNaIspitCmd cmd) {
        Ispit i = proveriPrijavu(studentId, ispitId);
        List<IspitTest> testovi = testoviIspita.findByIspitIdOrderByRb(ispitId);
        Set<Long> izbor = cmd == null || cmd.testIds() == null ? Set.of() : new LinkedHashSet<>(cmd.testIds());
        if (izbor.isEmpty() || izbor.contains(null)) throw bad(IspitPravila.IZABERI_TEST);
        Set<Long> svi = testovi.stream().map(IspitTest::getId).collect(Collectors.toSet());
        if (!svi.containsAll(izbor)) throw IspitPravila.nema();
        LocalDateTime sada = LocalDateTime.now(clock);
        IspitStudent r = studenti.zaStudentaForUpdate(ispitId, studentId).orElseGet(() -> {
            IspitStudent n = new IspitStudent();
            n.setIspitId(ispitId);
            n.setStudent(studentRepository.getReferenceById(studentId));
            n.setIzvor(IzvorNaIspitu.PRIJAVA);
            n.setKreirano(sada);
            return n;
        });
        r.setTestIds(testovi.stream().map(IspitTest::getId).filter(izbor::contains)
                .collect(Collectors.toCollection(LinkedHashSet::new)));
        r.setPrijavljen(sada);
        studenti.saveAndFlush(r);
        log.info("Prijava na ispit: ispit={}, student={}, testova={}", ispitId, studentId, izbor.size());
        Map<Long, IspitSmena> sm = smene.findByIspitIdOrderByRb(ispitId).stream()
                .collect(Collectors.toMap(IspitSmena::getId, Function.identity()));
        return dto(i, r, testovi, sm, false, sada);
    }

    /** Odjava: briše red spiska, dok je prijava otvorena; koga je dodao nastavnik, uklanja samo on (409). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void odjavi(Long studentId, Long ispitId) {
        proveriPrijavu(studentId, ispitId);
        studenti.zaStudentaForUpdate(ispitId, studentId).ifPresent(r -> {
            if (r.getIzvor() == IzvorNaIspitu.NASTAVNIK) throw conflict(IspitPravila.DODAO_NASTAVNIK);
            studenti.delete(r);
            log.info("Odjava sa ispita: ispit={}, student={}", ispitId, studentId);
        });
    }

    /** Ispit vidljiv studentu (najavljen, sme na njega) i prijava otvorena; inače 404 ili 409 {@code Prijava je zatvorena.} */
    private Ispit proveriPrijavu(Long studentId, Long ispitId) {
        Ispit i = ispiti.findByIdForUpdate(ispitId).orElseThrow(IspitPravila::nema);
        if (i.getNajavljen() == null) throw IspitPravila.nema();
        Optional<IspitStudent> red = studenti.zaStudenta(ispitId, studentId);
        if (red.isEmpty() && !kandidati.smeDaSePrijavi(studentId, i)) throw IspitPravila.nema();
        boolean napravljen = !napravljeni.ispita(ispitId).prazan();
        if (!IspitPravila.prijavaOtvorena(i, napravljen, LocalDateTime.now(clock))) {
            throw conflict(IspitPravila.PRIJAVA_ZATVORENA);
        }
        return i;
    }

    private static IspitStudenta dto(Ispit i, IspitStudent red, List<IspitTest> testovi, Map<Long, IspitSmena> sm,
                                     boolean napravljen, LocalDateTime sada) {
        IspitSmena moja = red != null && red.getSmenaId() != null && i.getRasporedObjavljen() != null
                ? sm.get(red.getSmenaId()) : null;
        String mesto = moja != null && moja.getMesto() != null ? moja.getMesto() : i.getMesto();
        PrijavaIspita prijava = i.isPrijava()
                ? new PrijavaIspita(IspitPravila.prijavaOtvorena(i, napravljen, sada), i.getRokPrijave()) : null;
        return new IspitStudenta(i.getId(), i.getNaziv(), i.getPredmet().getNaziv(), i.getDatum(), mesto, i.getNapomena(),
                i.getOtkazan() != null,
                testovi.stream().map(t -> new TestIspitaStudenta(t.getId(), t.getTipTesta().getNaziv())).toList(),
                red != null, red == null ? List.of() : testovi.stream().map(IspitTest::getId)
                        .filter(red.getTestIds()::contains).toList(),
                moja == null ? null : IspitPravila.hhmm(moja.getPocetak()), prijava,
                prijava == null ? null : IspitStudenta.NAPOMENA_PRIJAVE);
    }
}
