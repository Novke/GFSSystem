package tri.novica.gfssystem.repository.ispit;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tri.novica.gfssystem.entity.ispit.IspitStudent;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface IspitStudentRepository extends JpaRepository<IspitStudent, Long> {

    /** Spisak ispita sa studentima (bez N+1), redom prezime, ime, id. */
    @Query("""
            select s from IspitStudent s join fetch s.student st left join fetch st.grupa
            where s.ispitId = :ispitId order by st.prezime, st.ime, st.id""")
    List<IspitStudent> spisak(@Param("ispitId") Long ispitId);

    /** Red spiska jednog studenta, zaključan (drugi ključ izmene ispita, posle reda ispita). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from IspitStudent s join fetch s.student where s.ispitId = :ispitId and s.student.id = :studentId")
    Optional<IspitStudent> zaStudentaForUpdate(@Param("ispitId") Long ispitId, @Param("studentId") Long studentId);

    @Query("select s from IspitStudent s join fetch s.student where s.ispitId = :ispitId and s.student.id = :studentId")
    Optional<IspitStudent> zaStudenta(@Param("ispitId") Long ispitId, @Param("studentId") Long studentId);

    /** Redovi studenta na datim ispitima (nalog). */
    @Query("select s from IspitStudent s where s.student.id = :studentId and s.ispitId in :ispitIds")
    List<IspitStudent> studentaNaIspitima(@Param("studentId") Long studentId, @Param("ispitIds") Collection<Long> ispitIds);


    long countBySmenaId(Long smenaId);
}
