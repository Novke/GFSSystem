package tri.novica.gfssystem.repository.fajltest;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tri.novica.gfssystem.entity.fajltest.TestZalba;

import java.util.List;
import java.util.Optional;

public interface TestZalbaRepository extends JpaRepository<TestZalba, Long> {
    Optional<TestZalba> findByPrimerakZahtevId(Long primerakZahtevId);

    @Query("select a from TestZalba a, PrimerakZahtev z where z.id = a.primerakZahtevId and z.primerakId = :primerakId")
    List<TestZalba> zaPrimerak(@Param("primerakId") Long primerakId);

    @Query("select a from TestZalba a, PrimerakZahtev z, TestPrimerak p where z.id = a.primerakZahtevId and p.id = z.primerakId "
            + "and p.testId = :testId")
    List<TestZalba> zaTest(@Param("testId") Long testId);

    /** Primerak na koji se žalba odnosi, ako je na ovom testu. */
    @Query("select p.id from TestZalba a, PrimerakZahtev z, TestPrimerak p where a.id = :zalbaId and z.id = a.primerakZahtevId "
            + "and p.id = z.primerakId and p.testId = :testId")
    Optional<Long> primerakZalbe(@Param("testId") Long testId, @Param("zalbaId") Long zalbaId);
}
