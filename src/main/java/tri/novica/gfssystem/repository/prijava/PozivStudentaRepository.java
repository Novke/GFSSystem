package tri.novica.gfssystem.repository.prijava;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import tri.novica.gfssystem.entity.prijava.PozivStudenta;

import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface PozivStudentaRepository extends JpaRepository<PozivStudenta, Long> {

    /** Poziv po hešu tokena, sa zaključanim redom (trošenje: dva klika u isto vreme prijavljuju najviše jednom). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PozivStudenta p where p.tokenHes = :hes")
    Optional<PozivStudenta> findByTokenHesForUpdate(@Param("hes") String tokenHes);

    /** Poništava aktivne pozive studenta (neiskorišćene, neponištene, neistekle); vraća koliko ih je bilo. */
    @Modifying(flushAutomatically = true)
    @Query("""
            update PozivStudenta p set p.ponisten = :sada
            where p.studentId = :studentId and p.iskoriscen is null and p.ponisten is null and p.istice > :sada""")
    int ponistiAktivne(@Param("studentId") Long studentId, @Param("sada") LocalDateTime sada);
}
