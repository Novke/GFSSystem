package tri.novica.gfssystem.service.ispit;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.entity.test.StanjePrimerka;
import tri.novica.gfssystem.entity.test.TestPrimerak;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.TestRepository;
import tri.novica.gfssystem.repository.test.TestPrimerakRepository;
import tri.novica.gfssystem.service.test.OnlineTestService;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Primerci studenta u napravljenim testovima ispita prate red spiska (smena i testovi koje polaže; odluka T13/1: spisak je izvor
 * istine). Pozivalac drži red ispita i red spiska; ovde se zaključavaju svi napravljeni testovi ispita po rastućem id-u, pa se
 * primerci usklađuju kroz {@link OnlineTestService} (on zaključava test pa primerke). Uklanja se samo primerak u stanju
 * DODELJEN; pri premeštanju u drugu smenu svaki drugi primerak na bilo kom testu ispita je 409
 * {@value OnlineTestService#VEC_RADIO} (dopuna ugovora 1).
 */
@Component
@RequiredArgsConstructor
public class IspitPremestanje {

    private final IspitTestovi napravljeni;
    private final OnlineTestService online;
    private final TestRepository testovi;
    private final TestPrimerakRepository primerci;

    /** Da li student ima primerak koji nije DODELJEN na nekom testu ispita (ušao, predao, poništen). */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean radio(Long ispitId, Long studentId) {
        IspitTestovi.Skup skup = napravljeni.ispita(ispitId);
        return !skup.prazan() && primerci.zaStudentaITestove(studentId, skup.idTestova()).stream()
                .anyMatch(p -> p.getStanje() != StanjePrimerka.DODELJEN);
    }

    /**
     * Usklađuje primerke sa ciljem: u testovima smene {@code smenaId} za testove ispita {@code ispitTestIds} (bez smene: nigde).
     * {@code premestanje} = smena se menja („Pusti”, ručno premeštanje): tada je svaki ne-DODELJEN primerak na ispitu 409.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void uskladi(Long ispitId, Long studentId, Long smenaId, Collection<Long> ispitTestIds, boolean premestanje) {
        IspitTestovi.Skup skup = napravljeni.ispita(ispitId);
        if (skup.prazan()) return;
        List<Long> ids = skup.idTestova();
        for (Long id : ids) testovi.findByIdForUpdate(id);
        List<TestPrimerak> moji = primerci.zaStudentaITestove(studentId, ids);
        if (premestanje && moji.stream().anyMatch(p -> p.getStanje() != StanjePrimerka.DODELJEN)) {
            throw new SystemException(OnlineTestService.VEC_RADIO, HttpStatus.CONFLICT);
        }
        Set<Long> cilj = smenaId == null ? Set.of() : ispitTestIds.stream().map(t -> skup.za(smenaId, t))
                .flatMap(Optional::stream).map(n -> n.test().getId()).collect(Collectors.toSet());
        Set<Long> ima = moji.stream().map(TestPrimerak::getTestId).collect(Collectors.toSet());
        for (Long t : moji.stream().map(TestPrimerak::getTestId).sorted().toList()) {
            if (!cilj.contains(t)) online.ukloniStudentaIspita(t, studentId);
        }
        for (Long t : cilj.stream().sorted().toList()) {
            if (!ima.contains(t)) online.dodajStudentaIspita(t, studentId);
        }
    }
}
