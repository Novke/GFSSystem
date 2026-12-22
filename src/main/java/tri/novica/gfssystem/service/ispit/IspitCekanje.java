package tri.novica.gfssystem.service.ispit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.entity.ispit.Ispit;
import tri.novica.gfssystem.entity.ispit.IspitSmena;
import tri.novica.gfssystem.entity.ispit.IspitStudent;
import tri.novica.gfssystem.entity.ispit.IspitZahtev;
import tri.novica.gfssystem.entity.ispit.StanjeZahteva;
import tri.novica.gfssystem.repository.ispit.IspitSmenaRepository;
import tri.novica.gfssystem.repository.ispit.IspitStudentRepository;
import tri.novica.gfssystem.repository.ispit.IspitZahtevRepository;
import tri.novica.gfssystem.repository.test.TestPrimerakRepository;
import tri.novica.gfssystem.service.prijava.ObavestenjeServis;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Da li student čeka ulaz u tekuću smenu ispita, i otvoren zahtev koji to prati. Jedino mesto tog pravila: koriste ga čitanje
 * studenta ({@link IspitZahteviService#ulaz}) i svaka izmena spiska ({@link IspitService}), da zahtev i obaveštenje nastavniku
 * ne ostanu otvoreni kad ih više niko ne čeka. Ko trenutno ima svoj otvoren online test, bilo kog ispita, ne čeka ništa: ekran
 * čekanja mu nikad ne staje pred test. Izmene zove samo onaj ko drži red ispita.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class IspitCekanje {

    /** {@code NEMA_SMENE}: nijedna smena trenutno ne prima, pa se o čekanju ne odlučuje (zahtev ostaje kakav je). */
    enum Ishod { CEKA, NE_CEKA, NEMA_SMENE }

    record Stanje(Ishod ishod, List<IspitSmena> smene, Long trenutna, Optional<IspitStudent> red) {

        Optional<IspitSmena> smena(Long id) {
            return smene.stream().filter(s -> s.getId().equals(id)).findFirst();
        }

        Long smenaStudenta() {
            return red.map(IspitStudent::getSmenaId).orElse(null);
        }
    }

    private final IspitSmenaRepository smene;
    private final IspitStudentRepository studenti;
    private final IspitZahtevRepository zahtevi;
    private final TestPrimerakRepository primerci;
    private final IspitTestovi napravljeni;
    private final IspitKandidati kandidati;
    private final IspitCitanje citanje;
    private final IspitPremestanje premestanje;
    private final ObavestenjeServis obavestenja;
    private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)
    public Stanje oceni(Ispit ispit, Long studentId) {
        Long ispitId = ispit.getId();
        IspitTestovi.Skup skup = napravljeni.ispita(ispitId);
        List<IspitSmena> sm = smene.findByIspitIdOrderByRb(ispitId);
        Optional<IspitStudent> red = studenti.zaStudenta(ispitId, studentId);
        Long trenutna = skup.prazan() ? null : citanje.trenutnaSmena(sm, skup);
        return new Stanje(ishod(ispit, studentId, skup, trenutna, red), sm, trenutna, red);
    }

    private Ishod ishod(Ispit ispit, Long studentId, IspitTestovi.Skup skup, Long trenutna, Optional<IspitStudent> red) {
        if (premestanje.radio(ispit.getId(), studentId)) return Ishod.NE_CEKA;
        if (red.isEmpty() && !kandidati.smeNaIspit(studentId, ispit)) return Ishod.NE_CEKA;
        if (primerci.imaOtvorenTest(studentId, LocalDate.now(clock))) return Ishod.NE_CEKA;
        if (trenutna == null) return Ishod.NEMA_SMENE;
        if (red.isPresent() && trenutna.equals(red.get().getSmenaId())) return Ishod.NE_CEKA;
        List<Long> testovi = skup.smene(trenutna).stream().map(n -> n.test().getId()).toList();
        return primerci.zaStudentaITestove(studentId, testovi).isEmpty() ? Ishod.CEKA : Ishod.NE_CEKA;
    }

    /** Otvoren zahtev studenta prati novo stanje: tekuća i njegova smena se upisuju, a kad nema šta da čeka zahtev se zatvara. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void uskladiZahtev(Ispit ispit, Long studentId) {
        List<IspitZahtev> otvoreni = zahtevi.otvoreniStudentaForUpdate(ispit.getId(), studentId);
        if (otvoreni.isEmpty()) return;
        Stanje s = oceni(ispit, studentId);
        for (IspitZahtev z : otvoreni) {
            if (s.ishod() == Ishod.NE_CEKA) zatvori(z);
            else prati(z, s);
        }
    }

    /**
     * Zahtev koji čeka preko smene smena odnosi se na smenu koja sada prima, ne na onu u kojoj je nastao; isto pokazuje i
     * obaveštenje nastavniku.
     */
    void prati(IspitZahtev z, Stanje s) {
        if (s.trenutna() != null) z.setSmenaId(s.trenutna());
        if (!Objects.equals(z.getSmenaStudentaId(), s.smenaStudenta())) z.setSmenaStudentaId(s.smenaStudenta());
        zahtevi.save(z);
        obavestenja.osveziUlazVanSmene(z.getId(), podaci(z, s.smene(), s.red().isPresent()));
    }

    /** Podaci zahteva u obaveštenju nastavniku ({@code ULAZ_VAN_SMENE}). */
    static Map<String, Object> podaci(IspitZahtev z, List<IspitSmena> smene, boolean naSpisku) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("naSpisku", naSpisku);
        p.put("smenaStudenta", pocetak(smene, z.getSmenaStudentaId()));
        p.put("trenutnaSmena", pocetak(smene, z.getSmenaId()));
        return p;
    }

    private static String pocetak(List<IspitSmena> smene, Long id) {
        return smene.stream().filter(s -> s.getId().equals(id)).findFirst().map(s -> IspitPravila.hhmm(s.getPocetak())).orElse(null);
    }

    /** Otkazan ispit: niko više ne čeka. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void zatvoriSve(Long ispitId) {
        zahtevi.findByIspitIdAndStanjeOrderByKreiranoAscIdAsc(ispitId, StanjeZahteva.CEKA).forEach(this::zatvori);
    }

    private void zatvori(IspitZahtev z) {
        z.setStanje(StanjeZahteva.ZATVOREN);
        z.setResen(LocalDateTime.now(clock));
        zahtevi.saveAndFlush(z);
        obavestenja.resiUlazVanSmene(z.getId());
        log.info("Zahtev za ulaz zatvoren: zahtev={}, ispit={}, student={}", z.getId(), z.getIspitId(), z.getStudentId());
    }
}
