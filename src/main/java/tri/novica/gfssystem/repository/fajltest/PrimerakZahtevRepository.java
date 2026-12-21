package tri.novica.gfssystem.repository.fajltest;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tri.novica.gfssystem.entity.fajltest.PrimerakZahtev;

import java.util.List;
import java.util.Optional;

public interface PrimerakZahtevRepository extends JpaRepository<PrimerakZahtev, Long> {
    List<PrimerakZahtev> findByPrimerakIdOrderByRb(Long primerakId);

    Optional<PrimerakZahtev> findByPrimerakIdAndRb(Long primerakId, int rb);

    @Query("select z from PrimerakZahtev z, TestPrimerak p where p.id = z.primerakId and p.testId = :testId order by z.primerakId, z.rb")
    List<PrimerakZahtev> zaTest(@Param("testId") Long testId);
}
