package tri.novica.gfssystem.repository.ispit;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tri.novica.gfssystem.entity.ispit.IspitZahtev;
import tri.novica.gfssystem.entity.ispit.StanjeZahteva;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface IspitZahtevRepository extends JpaRepository<IspitZahtev, Long> {

    /** Poslednji zahtev studenta za ispit (najnoviji prvi). */
    Optional<IspitZahtev> findFirstByIspitIdAndStudentIdOrderByKreiranoDescIdDesc(Long ispitId, Long studentId);

    /** Otvoreni zahtevi studenta na ispitu (najviše jedan), zaključani; pozivalac već drži red ispita. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select z from IspitZahtev z where z.ispitId = :ispitId and z.studentId = :studentId "
            + "and z.stanje = tri.novica.gfssystem.entity.ispit.StanjeZahteva.CEKA")
    List<IspitZahtev> otvoreniStudentaForUpdate(@Param("ispitId") Long ispitId, @Param("studentId") Long studentId);

    boolean existsByIspitIdAndStudentIdAndStanje(Long ispitId, Long studentId, StanjeZahteva stanje);

    /** Samo id ispita (pre zaključavanja: entitet pročitan pre zaključavanja Hibernate ne bi osvežio). */
    @Query("select z.ispitId from IspitZahtev z where z.id = :id")
    Optional<Long> ispitZahteva(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select z from IspitZahtev z where z.id = :id")
    Optional<IspitZahtev> findByIdForUpdate(@Param("id") Long id);

    /** Otvoreni zahtevi nastali od {@code od} (danas), najstariji prvi. */
    @Query("select z from IspitZahtev z where z.stanje = tri.novica.gfssystem.entity.ispit.StanjeZahteva.CEKA "
            + "and z.kreirano >= :od order by z.kreirano, z.id")
    List<IspitZahtev> otvoreniOd(@Param("od") LocalDateTime od);

    List<IspitZahtev> findByIspitIdAndStanjeOrderByKreiranoAscIdAsc(Long ispitId, StanjeZahteva stanje);
}
