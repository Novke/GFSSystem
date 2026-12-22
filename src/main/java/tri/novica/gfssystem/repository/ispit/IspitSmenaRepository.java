package tri.novica.gfssystem.repository.ispit;

import org.springframework.data.jpa.repository.JpaRepository;
import tri.novica.gfssystem.entity.ispit.IspitSmena;

import java.util.Collection;
import java.util.List;

public interface IspitSmenaRepository extends JpaRepository<IspitSmena, Long> {

    List<IspitSmena> findByIspitIdOrderByRb(Long ispitId);

    List<IspitSmena> findByIspitIdInOrderByIspitIdAscRbAsc(Collection<Long> ispitIds);
}
