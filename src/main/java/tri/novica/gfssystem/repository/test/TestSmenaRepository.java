package tri.novica.gfssystem.repository.test;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tri.novica.gfssystem.entity.test.TestSmena;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface TestSmenaRepository extends JpaRepository<TestSmena, Long> {

    /** Prva (u fazi 1 jedina) smena testa. */
    Optional<TestSmena> findFirstByTestIdOrderByRb(Long testId);

    List<TestSmena> findByTestIdIn(java.util.Collection<Long> testIds);

    /**
     * Pokrenute, nezatvorene smene čiji je osnovni rok prošao pre {@code pre}: kandidati za istek i zatvaranje. Rok primerka
     * ({@code StanjeTesta.rok}) nikad nije pre osnovnog, pa smena kojoj osnovni rok nije prošao nema šta da istekne.
     */
    @Query("select s from TestSmena s where s.pokrenuta is not null and s.zatvorena is null and s.rok < :pre")
    List<TestSmena> istekle(@Param("pre") LocalDateTime pre);

    /**
     * Da li postoji smena online testa „samo na računaru” sa otvorenim ulazom od {@code od} naovamo koja nije zatvorena
     * ({@code GET /public/nalog/test-u-toku}, spec prijave na računaru 4.2). Isti skup smena kao spisak testova studenta,
     * plus donja granica ulaza, da zaboravljen otvoren ulaz ne drži karticu danima.
     */
    @Query("select count(s) > 0 from TestSmena s join Test t on t.id = s.testId"
            + " where t.nacin = tri.novica.gfssystem.entity.test.NacinTesta.ONLINE and t.samoRacunar = true"
            + " and s.ulazOtvoren is not null and s.zatvorena is null and s.ulazOtvoren >= :od")
    boolean postojiOtvorenUlazSamoRacunar(@Param("od") LocalDateTime od);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from TestSmena s where s.id = :id")
    Optional<TestSmena> findByIdForUpdate(@Param("id") Long id);
}
