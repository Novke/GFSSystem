package tri.novica.gfssystem.service.ucenje;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.entity.ucenje.DogadjajUcenja;
import tri.novica.gfssystem.repository.ucenje.DogadjajUcenjaRepository;

/**
 * Sam upis jednog događaja učenja, u sopstvenoj kratkoj transakciji ({@code REQUIRES_NEW}, spec podataka o učenju 5), da
 * greška upisa nikad ne dira transakciju pozivaoca. Rok od {@value #ROK_SEKUNDI} s (Hibernate ga prenosi na JDBC
 * {@code setQueryTimeout}) prekida upis koji čeka zaključanu tabelu ili red, pa odgovor studentu ne kasni. Zove se samo iz
 * {@link DnevnikUcenja}, koji hvata svaku grešku; poseban bean je zato da bi {@code REQUIRES_NEW} prošao kroz proxy.
 */
@Service
@RequiredArgsConstructor
public class UpisUcenja {

    static final int ROK_SEKUNDI = 2;

    private final DogadjajUcenjaRepository dogadjaji;

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = ROK_SEKUNDI)
    public void upisi(DogadjajUcenja d) {
        dogadjaji.save(d);
    }
}
