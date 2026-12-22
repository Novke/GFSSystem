package tri.novica.gfssystem.repository.ispit;

import org.springframework.data.jpa.repository.JpaRepository;
import tri.novica.gfssystem.entity.ispit.IspitTest;

import java.util.Collection;
import java.util.List;

public interface IspitTestRepository extends JpaRepository<IspitTest, Long> {

    List<IspitTest> findByIspitIdOrderByRb(Long ispitId);

    List<IspitTest> findByIspitIdInOrderByIspitIdAscRbAsc(Collection<Long> ispitIds);
}
