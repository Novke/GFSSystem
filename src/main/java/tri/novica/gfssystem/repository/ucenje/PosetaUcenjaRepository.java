package tri.novica.gfssystem.repository.ucenje;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import tri.novica.gfssystem.entity.ucenje.PosetaUcenja;

@Repository
public interface PosetaUcenjaRepository extends JpaRepository<PosetaUcenja, Long> {
}
