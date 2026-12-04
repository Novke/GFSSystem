package tri.novica.gfssystem.repository.prijava;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import tri.novica.gfssystem.entity.prijava.PrijavaRacunara;

import java.util.Optional;

@Repository
public interface PrijavaRacunaraRepository extends JpaRepository<PrijavaRacunara, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PrijavaRacunara p where p.tokenHes = :hes")
    Optional<PrijavaRacunara> zaTokenForUpdate(@Param("hes") String tokenHes);

    Optional<PrijavaRacunara> findByTokenHes(String tokenHes);

    /** Najnoviji zahtev sa ovom tajnom (tajna je slučajna, pa je u praksi jedan). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PrijavaRacunara p where p.tajnaHes = :hes order by p.id desc limit 1")
    Optional<PrijavaRacunara> zaTajnuForUpdate(@Param("hes") String tajnaHes);

    /**
     * Zahtevi sa brojem {@code broj} koje još niko nije odobrio ni preuzeo i koji nisu istekli, pod ključem: nastavnik
     * prijavljuje računar umesto studenta (spec online testova 24.3).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PrijavaRacunara p where p.broj = :broj and p.odobreno is null and p.preuzeto is null "
            + "and p.istice > :sada order by p.id")
    java.util.List<PrijavaRacunara> slobodniPoBrojuForUpdate(@Param("broj") String broj, @Param("sada") java.time.LocalDateTime sada);
}
