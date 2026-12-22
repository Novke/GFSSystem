package tri.novica.gfssystem.repository.test;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tri.novica.gfssystem.entity.test.StanjePrimerka;
import tri.novica.gfssystem.entity.test.TestPrimerak;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface TestPrimerakRepository extends JpaRepository<TestPrimerak, Long> {

    @Query("select p from TestPrimerak p join fetch p.student where p.testId = :testId order by p.student.prezime, p.student.ime, p.id")
    List<TestPrimerak> zaTest(@Param("testId") Long testId);

    /** Svi primerci testa pod ključem (zatvaranje smene, istek, ispravke): red je po id-ju, isti za sve. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from TestPrimerak p where p.testId = :testId order by p.id")
    List<TestPrimerak> zaTestForUpdate(@Param("testId") Long testId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from TestPrimerak p where p.id = :id")
    Optional<TestPrimerak> findByIdForUpdate(@Param("id") Long id);

    Optional<TestPrimerak> findByTestIdAndStudentId(Long testId, Long studentId);

    /**
     * Primerak studenta pod ključem, bez prethodnog čitanja: entitet učitan pre zaključavanja u istoj sesiji se posle
     * {@code FOR UPDATE} ne osvežava, pa bi druga od dve istovremene predaje videla staro stanje.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from TestPrimerak p where p.testId = :testId and p.student.id = :studentId")
    Optional<TestPrimerak> zaTestIStudentaForUpdate(@Param("testId") Long testId, @Param("studentId") Long studentId);

    /**
     * Testovi (nezatvorene smene) na kojima student ima primerak koji još nije predao. Samo id-jevi: entitet učitan pre
     * zaključavanja se posle {@code FOR UPDATE} ne osvežava.
     */
    @Query("""
            select p.testId from TestPrimerak p join TestSmena s on s.id = p.smenaId
            where p.student.id = :studentId and s.zatvorena is null
              and p.stanje in (tri.novica.gfssystem.entity.test.StanjePrimerka.DODELJEN,
                               tri.novica.gfssystem.entity.test.StanjePrimerka.U_TOKU)""")
    List<Long> nepredatiTestovi(@Param("studentId") Long studentId);

    @Query("select p.student.id from TestPrimerak p where p.id = :id and p.testId = :testId")
    Optional<Long> studentPrimerka(@Param("id") Long id, @Param("testId") Long testId);

    boolean existsByTestIdAndStanje(Long testId, StanjePrimerka stanje);

    long countByTestId(Long testId);

    @Query("select p from TestPrimerak p where p.student.id = :studentId and p.testId in :testIds")
    List<TestPrimerak> zaStudentaITestove(@Param("studentId") Long studentId, @Param("testIds") Collection<Long> testIds);

    /**
     * Ima li student primerak (i predat, ne poništen) u online testu tog dana čiji je ulaz otvoren ili koji traje, ili test bilo kog
     * datuma koji mu upravo teče.
     */
    @Query("""
            select count(p) > 0 from TestPrimerak p join TestSmena s on s.testId = p.testId join Test t on t.id = p.testId
            where p.student.id = :studentId
              and (t.datum = :dan or (p.stanje = tri.novica.gfssystem.entity.test.StanjePrimerka.U_TOKU and s.pokrenuta is not null))
              and s.ulazOtvoren is not null and s.zatvorena is null
              and p.stanje in (tri.novica.gfssystem.entity.test.StanjePrimerka.DODELJEN,
                               tri.novica.gfssystem.entity.test.StanjePrimerka.U_TOKU,
                               tri.novica.gfssystem.entity.test.StanjePrimerka.PREDAT)""")
    boolean imaOtvorenTest(@Param("studentId") Long studentId, @Param("dan") LocalDate dan);

    @Query("select p from TestPrimerak p where p.student.id = :studentId")
    List<TestPrimerak> zaStudenta(@Param("studentId") Long studentId);

    /**
     * Studenti testa (ili samo jedan) sa primerkom na drugom online testu istog datuma, bez poništenih:
     * {@code [testId, naziv tipa, ime, prezime, indeks]} tog drugog testa.
     */
    @Query("""
            select tq.id, tt.naziv, s.ime, s.prezime, s.indeks
            from TestPrimerak p join p.student s join Test t on t.id = p.testId
              join TestPrimerak q on q.student = s and q.testId <> p.testId
              join Test tq on tq.id = q.testId and tq.datum = t.datum join tq.tipTesta tt
            where p.testId = :testId and (:studentId is null or s.id = :studentId)
              and p.stanje <> tri.novica.gfssystem.entity.test.StanjePrimerka.PONISTEN
              and q.stanje <> tri.novica.gfssystem.entity.test.StanjePrimerka.PONISTEN
            order by tq.id, s.prezime, s.ime, s.id""")
    List<Object[]> naDrugomTestuIstogDana(@Param("testId") Long testId, @Param("studentId") Long studentId);

    /** Čiji su pečati nađeni u predatom fajlu (bilo koji test). */
    @Query("select p from TestPrimerak p join fetch p.student where p.pecat in :pecati")
    List<TestPrimerak> saPecatima(@Param("pecati") Collection<String> pecati);
}
