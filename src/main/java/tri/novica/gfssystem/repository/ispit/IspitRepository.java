package tri.novica.gfssystem.repository.ispit;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tri.novica.gfssystem.entity.ispit.Ispit;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface IspitRepository extends JpaRepository<Ispit, Long> {

    /** Zaključava red ispita: prvi ključ svake izmene ispita (ispit -> red spiska -> testovi po rastućem id-u). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Ispit i join fetch i.predmet join fetch i.grupa where i.id = :id")
    Optional<Ispit> findByIdForUpdate(@Param("id") Long id);

    @Query("select i from Ispit i join fetch i.predmet join fetch i.grupa where i.id = :id")
    Optional<Ispit> saDetaljima(@Param("id") Long id);

    /** Spisak za nastavnika: opcioni predmet, opciono školska godina (datum u {@code [od, do]} ili bez datuma). */
    @Query("""
            select i from Ispit i join fetch i.predmet join fetch i.grupa
            where (:predmetId is null or i.predmet.id = :predmetId)
              and (:od is null or i.datum is null or i.datum between :od and :doDatuma)""")
    List<Ispit> lista(@Param("predmetId") Long predmetId, @Param("od") LocalDate od, @Param("doDatuma") LocalDate doDatuma);

    /** Najavljeni, neotkazani ispiti sa datumom u {@code [od, doDatuma]} (kontrolna tabla, ulaz, podsetnik). */
    @Query("""
            select i from Ispit i join fetch i.predmet join fetch i.grupa
            where i.najavljen is not null and i.otkazan is null and i.datum between :od and :doDatuma
            order by i.datum, i.id""")
    List<Ispit> najavljeniUProzoru(@Param("od") LocalDate od, @Param("doDatuma") LocalDate doDatuma);

    /** Najavljeni ispiti bez datuma ili sa datumom od {@code danas} (nalog studenta; otkazani se filtriraju u servisu). */
    @Query("""
            select i from Ispit i join fetch i.predmet join fetch i.grupa
            where i.najavljen is not null and (i.datum is null or i.datum >= :danas)""")
    List<Ispit> zaNalog(@Param("danas") LocalDate danas);
}
