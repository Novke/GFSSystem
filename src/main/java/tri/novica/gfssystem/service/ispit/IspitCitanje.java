package tri.novica.gfssystem.service.ispit;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.dto.ispit.DanIspita;
import tri.novica.gfssystem.dto.ispit.IspitDetails;
import tri.novica.gfssystem.dto.ispit.IspitInfo;
import tri.novica.gfssystem.dto.ispit.IspitSmenaInfo;
import tri.novica.gfssystem.dto.ispit.IspitStudentInfo;
import tri.novica.gfssystem.dto.ispit.IspitTestInfo;
import tri.novica.gfssystem.dto.ispit.NapravljenTest;
import tri.novica.gfssystem.dto.ispit.Oznaka;
import tri.novica.gfssystem.dto.ispit.PrimerakIspita;
import tri.novica.gfssystem.dto.ispit.SmenaDana;
import tri.novica.gfssystem.dto.ispit.SpisakIspita;
import tri.novica.gfssystem.dto.ispit.StanjeIspita;
import tri.novica.gfssystem.dto.ispit.ZahtevUlaza;
import tri.novica.gfssystem.entity.Student;
import tri.novica.gfssystem.entity.ispit.Ispit;
import tri.novica.gfssystem.entity.ispit.IspitSmena;
import tri.novica.gfssystem.entity.ispit.IspitStudent;
import tri.novica.gfssystem.entity.ispit.IspitTest;
import tri.novica.gfssystem.entity.ispit.IspitZahtev;
import tri.novica.gfssystem.entity.ispit.StanjeZahteva;
import tri.novica.gfssystem.entity.test.SablonTesta;
import tri.novica.gfssystem.entity.test.StanjePrimerka;
import tri.novica.gfssystem.repository.StudentRepository;
import tri.novica.gfssystem.repository.ispit.IspitRepository;
import tri.novica.gfssystem.repository.ispit.IspitSmenaRepository;
import tri.novica.gfssystem.repository.ispit.IspitStudentRepository;
import tri.novica.gfssystem.repository.ispit.IspitTestRepository;
import tri.novica.gfssystem.repository.ispit.IspitZahtevRepository;
import tri.novica.gfssystem.repository.test.SablonTestaRepository;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Pravi DTO-e ispita za nastavnika (ugovor 1.3) u pozivaočevoj transakciji; ništa ne menja. */
@Component
@RequiredArgsConstructor
public class IspitCitanje {

    private final IspitRepository ispiti;
    private final IspitTestRepository testoviIspita;
    private final IspitSmenaRepository smene;
    private final IspitStudentRepository studenti;
    private final IspitZahtevRepository zahtevi;
    private final StudentRepository studentRepository;
    private final SablonTestaRepository sabloni;
    private final IspitTestovi napravljeni;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    // ================================================================ ispit

    public List<IspitInfo> lista(List<Ispit> lista) {
        List<Long> ids = lista.stream().map(Ispit::getId).toList();
        if (ids.isEmpty()) return List.of();
        Map<Long, List<IspitSmena>> smenePo = smene.findByIspitIdInOrderByIspitIdAscRbAsc(ids).stream()
                .collect(Collectors.groupingBy(IspitSmena::getIspitId));
        Map<Long, IspitTestovi.Skup> testovi = napravljeni.ispita(ids);
        Map<Long, Long> broj = brojStudenata(ids);
        LocalDate danas = LocalDate.now(clock);
        return lista.stream()
                .sorted(Comparator.comparing((Ispit i) -> i.getDatum() == null ? LocalDate.MAX : i.getDatum()).reversed()
                        .thenComparing(Ispit::getId, Comparator.reverseOrder()))
                .map(i -> new IspitInfo(i.getId(), predmet(i), grupa(i), i.getNaziv(), i.getDatum(), i.getMesto(),
                        IspitPravila.stanje(i, skup(testovi, i.getId()).stanja(), danas), i.isPrijava(), i.getRokPrijave(),
                        broj.getOrDefault(i.getId(), 0L),
                        smenePo.getOrDefault(i.getId(), List.of()).stream().map(s -> IspitPravila.hhmm(s.getPocetak())).toList()))
                .toList();
    }

    public IspitDetails detalji(Ispit i) {
        List<IspitTest> testovi = testoviIspita.findByIspitIdOrderByRb(i.getId());
        List<IspitSmena> sm = smene.findByIspitIdOrderByRb(i.getId());
        List<IspitStudent> spisak = studenti.spisak(i.getId());
        IspitTestovi.Skup skup = napravljeni.ispita(i.getId());
        Map<Long, SablonTesta> sab = sabloni.findAllById(testovi.stream().map(IspitTest::getSablonId).filter(Objects::nonNull)
                .collect(Collectors.toSet())).stream().collect(Collectors.toMap(SablonTesta::getId, Function.identity()));
        List<String> upozorenja = new ArrayList<>();
        for (IspitTest t : testovi) {
            if (t.getSablonId() == null) upozorenja.add(t.getTipTesta().getNaziv() + ": nema šablon, test napravi ručno");
        }
        long bezSmene = spisak.stream().filter(s -> s.getSmenaId() == null).count();
        if (i.getNajavljen() != null && i.getOtkazan() == null && bezSmene > 0) {
            upozorenja.add(bezSmene + " studenata nema smenu.");
        }
        return new IspitDetails(i.getId(), predmet(i), grupa(i), i.getNaziv(), i.getDatum(), i.getMesto(),
                IspitPravila.stanje(i, skup.stanja(), LocalDate.now(clock)), i.isPrijava(), i.getRokPrijave(), spisak.size(),
                i.getNapomena(), i.getNajavljen(), i.getRasporedObjavljen(), i.getOtkazan(),
                testovi.stream().map(t -> new IspitTestInfo(t.getId(), t.getRb(),
                        new Oznaka(t.getTipTesta().getId(), t.getTipTesta().getNaziv()),
                        t.getSablonId() == null || !sab.containsKey(t.getSablonId()) ? null
                                : new Oznaka(t.getSablonId(), sab.get(t.getSablonId()).getNaziv()),
                        t.getTrajanjeMin())).toList(),
                smeneInfo(sm, spisak), napravljeniTestovi(skup, testovi, sm), upozorenja, null, null);
    }

    public SpisakIspita spisak(Ispit i) {
        List<IspitSmena> sm = smene.findByIspitIdOrderByRb(i.getId());
        List<IspitStudent> spisak = studenti.spisak(i.getId());
        IspitTestovi.Skup skup = napravljeni.ispita(i.getId());
        Map<Long, List<PrimerakIspita>> primerci = new HashMap<>();
        if (!skup.prazan()) {
            jdbc.query("SELECT test_id, student_id, stanje FROM test_primerci WHERE test_id IN (:ids) ORDER BY test_id",
                    new MapSqlParameterSource("ids", skup.idTestova()), rs -> {
                        primerci.computeIfAbsent(rs.getLong(2), k -> new ArrayList<>())
                                .add(new PrimerakIspita(rs.getLong(1), StanjePrimerka.valueOf(rs.getString(3))));
                    });
        }
        List<IspitStudentInfo> redovi = spisak.stream().map(s -> {
            Student st = s.getStudent();
            return new IspitStudentInfo(st.getId(), st.getIme(), st.getPrezime(), st.getIndeks(), st.getGodina(), s.getSmenaId(),
                    s.getTestIds().stream().sorted().toList(), s.getIzvor(), s.getPrijavljen(),
                    primerci.getOrDefault(st.getId(), List.of()));
        }).toList();
        return new SpisakIspita(i.getId(), i.getRasporedObjavljen() != null, smeneInfo(sm, spisak), redovi, null, null);
    }

    public DanIspita dan(Ispit i) {
        List<IspitTest> testovi = testoviIspita.findByIspitIdOrderByRb(i.getId());
        List<IspitSmena> sm = smene.findByIspitIdOrderByRb(i.getId());
        IspitTestovi.Skup skup = napravljeni.ispita(i.getId());
        Long trenutna = trenutnaSmena(sm, skup);
        List<NapravljenTest> svi = napravljeniTestovi(skup, testovi, sm);
        List<SmenaDana> smeneDana = sm.stream().map(s -> new SmenaDana(s.getId(), s.getRb(), IspitPravila.hhmm(s.getPocetak()),
                s.getId().equals(trenutna), svi.stream().filter(n -> n.smenaId().equals(s.getId())).toList())).toList();
        return new DanIspita(i.getId(), i.getNaziv(), i.getDatum(), smeneDana,
                zahtevi(zahtevi.findByIspitIdAndStanjeOrderByKreiranoAscIdAsc(i.getId(), StanjeZahteva.CEKA)));
    }

    /** Trenutna smena (spec 6) po stanju napravljenih testova i satu. */
    public Long trenutnaSmena(List<IspitSmena> sm, IspitTestovi.Skup skup) {
        return IspitPravila.trenutnaSmena(sm.stream().map(s -> new IspitPravila.SmenaStanja(s.getId(), s.getPocetak(),
                skup.smene(s.getId()).stream().map(IspitTestovi.Napravljen::stanje).toList())).toList(),
                LocalDateTime.now(clock).toLocalTime());
    }

    // ================================================================ zahtevi

    public List<ZahtevUlaza> zahtevi(List<IspitZahtev> lista) {
        if (lista.isEmpty()) return List.of();
        Set<Long> ispitIds = lista.stream().map(IspitZahtev::getIspitId).collect(Collectors.toSet());
        Map<Long, Ispit> isp = ispiti.findAllById(ispitIds).stream().collect(Collectors.toMap(Ispit::getId, Function.identity()));
        Map<Long, IspitSmena> sm = smene.findByIspitIdInOrderByIspitIdAscRbAsc(ispitIds).stream()
                .collect(Collectors.toMap(IspitSmena::getId, Function.identity()));
        Map<Long, Student> st = studentRepository.findAllById(lista.stream().map(IspitZahtev::getStudentId)
                .collect(Collectors.toSet())).stream().collect(Collectors.toMap(Student::getId, Function.identity()));
        Set<String> naSpisku = new HashSet<>();
        for (Long ispitId : ispitIds) {
            for (IspitStudent s : studenti.spisak(ispitId)) naSpisku.add(ispitId + ":" + s.getStudent().getId());
        }
        return lista.stream().map(z -> {
            Student s = st.get(z.getStudentId());
            IspitSmena ss = z.getSmenaStudentaId() == null ? null : sm.get(z.getSmenaStudentaId());
            IspitSmena ts = sm.get(z.getSmenaId());
            Ispit i = isp.get(z.getIspitId());
            return new ZahtevUlaza(z.getId(), z.getIspitId(), i == null ? null : i.getNaziv(), z.getStudentId(),
                    s == null ? null : s.getIme(), s == null ? null : s.getPrezime(), s == null ? null : s.getIndeks(),
                    naSpisku.contains(z.getIspitId() + ":" + z.getStudentId()),
                    ss == null ? null : IspitPravila.hhmm(ss.getPocetak()), z.getSmenaId(),
                    ts == null ? null : IspitPravila.hhmm(ts.getPocetak()), z.getStanje(), z.getKreirano(), z.getResen());
        }).toList();
    }

    // ================================================================ delovi

    public List<IspitSmenaInfo> smeneInfo(List<IspitSmena> sm, List<IspitStudent> spisak) {
        Map<Long, Long> broj = spisak.stream().filter(s -> s.getSmenaId() != null)
                .collect(Collectors.groupingBy(IspitStudent::getSmenaId, Collectors.counting()));
        return sm.stream().map(s -> new IspitSmenaInfo(s.getId(), s.getRb(), IspitPravila.hhmm(s.getPocetak()), s.getKapacitet(),
                broj.getOrDefault(s.getId(), 0L), s.getMesto())).toList();
    }

    private static List<NapravljenTest> napravljeniTestovi(IspitTestovi.Skup skup, List<IspitTest> testovi, List<IspitSmena> sm) {
        Map<Long, IspitTest> t = testovi.stream().collect(Collectors.toMap(IspitTest::getId, Function.identity()));
        Map<Long, IspitSmena> s = sm.stream().collect(Collectors.toMap(IspitSmena::getId, Function.identity()));
        return skup.svi().stream()
                .sorted(Comparator.comparing((IspitTestovi.Napravljen n) -> s.containsKey(n.ispitSmenaId())
                                ? s.get(n.ispitSmenaId()).getRb() : 0)
                        .thenComparing(n -> t.containsKey(n.ispitTestId()) ? t.get(n.ispitTestId()).getRb() : 0))
                .map(n -> {
                    IspitSmena smena = s.get(n.ispitSmenaId());
                    String opis = smena == null ? n.test().getTipTesta().getNaziv()
                            : IspitPravila.opisTesta(n.test().getTipTesta().getNaziv(), smena.getRb(), smena.getPocetak());
                    return new NapravljenTest(n.test().getId(), n.ispitTestId(), n.ispitSmenaId(), opis, n.stanje());
                }).toList();
    }

    private Map<Long, Long> brojStudenata(Collection<Long> ispitIds) {
        Map<Long, Long> m = new LinkedHashMap<>();
        jdbc.query("SELECT ispit_id, COUNT(*) FROM ispit_studenti WHERE ispit_id IN (:ids) GROUP BY ispit_id",
                new MapSqlParameterSource("ids", ispitIds), rs -> {
                    m.put(rs.getLong(1), rs.getLong(2));
                });
        return m;
    }

    private static IspitTestovi.Skup skup(Map<Long, IspitTestovi.Skup> m, Long id) {
        return m.getOrDefault(id, new IspitTestovi.Skup(List.of()));
    }

    static Oznaka predmet(Ispit i) {
        return new Oznaka(i.getPredmet().getId(), i.getPredmet().getNaziv());
    }

    static Oznaka grupa(Ispit i) {
        return new Oznaka(i.getGrupa().getId(), i.getGrupa().getNaziv());
    }
}
