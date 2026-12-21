package tri.novica.gfssystem.repository.fajltest;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tri.novica.gfssystem.entity.fajltest.PredatiFajl;

import java.util.List;

public interface PredatiFajlRepository extends JpaRepository<PredatiFajl, Long> {
    /** Najnoviji prvi: prvi {@code DOCX} je važeći. */
    List<PredatiFajl> findByPrimerakIdOrderByOtpremljenDescIdDesc(Long primerakId);

    @Query("select f from PredatiFajl f, TestPrimerak p where p.id = f.primerakId and p.testId = :testId order by f.otpremljen desc, f.id desc")
    List<PredatiFajl> zaTest(@Param("testId") Long testId);
}
