package tri.novica.gfssystem.repository.fajltest;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tri.novica.gfssystem.entity.fajltest.PredatiFajl;
import tri.novica.gfssystem.entity.fajltest.VrstaFajla;

import java.util.List;
import java.util.Optional;

public interface PredatiFajlRepository extends JpaRepository<PredatiFajl, Long> {
    /** Najnoviji prvi: prvi {@code DOCX} je važeći. */
    List<PredatiFajl> findByPrimerakIdOrderByOtpremljenDescIdDesc(Long primerakId);

    long countByPrimerakId(Long primerakId);

    default Optional<PredatiFajl> vazeci(Long primerakId) {
        return findByPrimerakIdOrderByOtpremljenDescIdDesc(primerakId).stream().filter(f -> f.getVrsta() == VrstaFajla.DOCX).findFirst();
    }

    @Query("select f from PredatiFajl f, TestPrimerak p where p.id = f.primerakId and p.testId = :testId order by f.otpremljen desc, f.id desc")
    List<PredatiFajl> zaTest(@Param("testId") Long testId);
}
