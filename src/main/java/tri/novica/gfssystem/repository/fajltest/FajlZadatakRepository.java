package tri.novica.gfssystem.repository.fajltest;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tri.novica.gfssystem.entity.fajltest.FajlZadatak;

import java.util.List;
import java.util.Optional;

public interface FajlZadatakRepository extends JpaRepository<FajlZadatak, Long> {
    List<FajlZadatak> findByPredmetIdOrderByArhiviranAscNapravljenDescIdDesc(Long predmetId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select z from FajlZadatak z where z.id = :id")
    Optional<FajlZadatak> findByIdForUpdate(@Param("id") Long id);

    boolean existsByPocetniPutanja(String pocetniPutanja);

    @Query("select count(t) from Test t where t.fajlZadatakId = :id")
    long brojTestova(@Param("id") Long id);

    /** {@code [fajlZadatakId, broj testova]} za zadatke predmeta. */
    @Query("select t.fajlZadatakId, count(t) from Test t where t.predmet.id = :predmetId and t.fajlZadatakId is not null "
            + "group by t.fajlZadatakId")
    List<Object[]> brojTestovaPoZadatku(@Param("predmetId") Long predmetId);
}
