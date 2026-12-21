package tri.novica.gfssystem.repository.fajltest;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tri.novica.gfssystem.entity.fajltest.TestFajlDefinicija;

public interface TestFajlDefinicijaRepository extends JpaRepository<TestFajlDefinicija, Long> {
    /** Početni fajl na disku briše se tek kad ga ne koristi nijedan prepis. */
    boolean existsByPocetniPutanja(String pocetniPutanja);

    long countByPocetniPutanja(String pocetniPutanja);

    /** Makar jedan student ovog testa je preuzeo početni fajl. */
    @Query("select count(p) > 0 from TestPrimerak p where p.testId = :testId and p.fajlPreuzet is not null")
    boolean izdat(@Param("testId") Long testId);
}
