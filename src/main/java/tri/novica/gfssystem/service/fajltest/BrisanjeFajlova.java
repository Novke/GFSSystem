package tri.novica.gfssystem.service.fajltest;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.entity.Test;
import tri.novica.gfssystem.entity.test.TestPrimerak;
import tri.novica.gfssystem.repository.fajltest.FajlZadatakRepository;
import tri.novica.gfssystem.repository.fajltest.TestFajlDefinicijaRepository;

/** Fajlovi na disku kad se briše test ili primerak (redove briše baza kaskadom). */
@Component
@RequiredArgsConstructor
public class BrisanjeFajlova {

    private final FajlZadatakRepository zadatakRepository;
    private final TestFajlDefinicijaRepository definicijaRepository;
    private final SkladisteFajlova skladiste;

    /** Zove se pre brisanja reda testa: posle njega prepisa više nema. */
    public void obrisiZaTest(Test test) {
        if (!test.isFajl()) return;
        skladiste.obrisiPosleCommita(SkladisteFajlova.folderTesta(test.getId()));
        definicijaRepository.findById(test.getId()).ifPresent(d -> {
            String pocetni = d.getPocetniPutanja();
            if (definicijaRepository.countByPocetniPutanja(pocetni) == 1 && !zadatakRepository.existsByPocetniPutanja(pocetni)) {
                skladiste.obrisiPosleCommita(pocetni);
            }
        });
    }

    public void obrisiZaPrimerak(Test test, TestPrimerak p) {
        if (test.isFajl()) skladiste.obrisiPosleCommita(SkladisteFajlova.folderPrimerka(test.getId(), p.getId()));
    }
}
