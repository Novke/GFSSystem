package tri.novica.gfssystem.repository.ucenje;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import tri.novica.gfssystem.entity.ucenje.PosetaUcenja;

import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface PosetaUcenjaRepository extends JpaRepository<PosetaUcenja, Long> {

    /**
     * Red posete ako ga nema (brojevi 0, početak i signal {@code sada}); postojeći red, i onaj koji upravo upisuje druga
     * transakcija, ostaje kakav je. Posle ovoga {@link #findForUpdate} uvek nalazi red: zaključavanje reda koji ne postoji
     * uzima samo gap lock, pa bi dva prva sažetka iste posete završila u deadlock-u ili duplikatu ključa.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO posete_ucenja (student_id, poseta, vrsta, objekat_id, pocetak, poslednji_signal)
            VALUES (:studentId, :poseta, :vrsta, :objekatId, :sada, :sada)
            ON DUPLICATE KEY UPDATE id = id""", nativeQuery = true)
    int obezbedi(@Param("studentId") long studentId, @Param("poseta") String poseta, @Param("vrsta") String vrsta,
                 @Param("objekatId") long objekatId, @Param("sada") LocalDateTime sada);

    /** Da li poseta već ima red (spajanje u nju nikad ne ograničava granica novih poseta). */
    boolean existsByStudentIdAndPoseta(long studentId, String poseta);

    /** Broj poseta studenta započetih posle {@code od} (granica novih poseta u satu; indeks {@code (student_id, pocetak)}). */
    long countByStudentIdAndPocetakAfter(long studentId, LocalDateTime od);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PosetaUcenja p where p.studentId = :studentId and p.poseta = :poseta")
    Optional<PosetaUcenja> findForUpdate(@Param("studentId") long studentId, @Param("poseta") String poseta);
}
