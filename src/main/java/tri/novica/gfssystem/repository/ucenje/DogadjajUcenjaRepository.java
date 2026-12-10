package tri.novica.gfssystem.repository.ucenje;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import tri.novica.gfssystem.entity.ucenje.DogadjajUcenja;
import tri.novica.gfssystem.entity.ucenje.VrstaDogadjaja;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface DogadjajUcenjaRepository extends JpaRepository<DogadjajUcenja, Long> {

    /** Događaji studenta date vrste i objekta od {@code od}, najnoviji prvi (za proveru otvaranja: strana {@code 0, 1}). */
    @Query("""
            select d from DogadjajUcenja d
            where d.studentId = :studentId and d.vrsta = :vrsta and d.objekatId = :objekatId and d.vreme >= :od
            order by d.vreme desc, d.id desc""")
    List<DogadjajUcenja> najnoviji(@Param("studentId") long studentId, @Param("vrsta") VrstaDogadjaja vrsta,
                                   @Param("objekatId") long objekatId, @Param("od") LocalDateTime od, Pageable strana);
}
