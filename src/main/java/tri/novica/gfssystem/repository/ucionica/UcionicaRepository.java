package tri.novica.gfssystem.repository.ucionica;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import tri.novica.gfssystem.entity.ucionica.Ucionica;

import java.util.List;
import java.util.Optional;

@Repository
public interface UcionicaRepository extends JpaRepository<Ucionica, Long> {

    /** Zaključava red učionice do kraja transakcije (ključ U u redosledu T → U → P → M → R, spec 5.2). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from Ucionica u where u.id = :id")
    Optional<Ucionica> findByIdForUpdate(@Param("id") Long id);

    /** Zaključava sve učionice rastuće po {@code id} (pravljenje i brisanje učionice: broj, jedinstven naziv, glavna). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from Ucionica u order by u.id")
    List<Ucionica> findAllForUpdate();
}
