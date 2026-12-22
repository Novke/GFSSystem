package tri.novica.gfssystem.service.fajltest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.dto.fajltest.Nalaz;
import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.dto.fajltest.Zahtev;
import tri.novica.gfssystem.dto.fajltest.ZahtevNalaza;
import tri.novica.gfssystem.entity.Test;
import tri.novica.gfssystem.entity.fajltest.PredatiFajl;
import tri.novica.gfssystem.entity.fajltest.PrimerakZahtev;
import tri.novica.gfssystem.entity.fajltest.StanjeZahteva;
import tri.novica.gfssystem.entity.fajltest.TestFajlDefinicija;
import tri.novica.gfssystem.entity.test.TestPrimerak;
import tri.novica.gfssystem.repository.fajltest.PredatiFajlRepository;
import tri.novica.gfssystem.repository.fajltest.PrimerakZahtevRepository;
import tri.novica.gfssystem.repository.fajltest.TestFajlDefinicijaRepository;
import tri.novica.gfssystem.service.fajltest.docx.DocxCitac;
import tri.novica.gfssystem.service.fajltest.provera.Pregledac;
import tri.novica.gfssystem.service.test.BodovanjeZadatka;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Automatski pregled važećeg fajla primerka (spec 6 i 3.4). Greška u čitanju ili proveri nikad ne poništava predaju: zahtev tada čeka
 * nastavnika. Ručni poeni, napomene i žalbe ostaju i posle ponovnog pregleda. Pozivalac drži ključ primerka.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OcenjivanjeFajlTesta {

    private static final List<StavkaNalaza> NEMA_FAJLA =
            List.of(new StavkaNalaza("fajl", "Predat fajl", 1, 0, "Fajl nije predat.", List.of()));

    private final TestFajlDefinicijaRepository definicijaRepository;
    private final PredatiFajlRepository fajlRepository;
    private final PrimerakZahtevRepository zahtevRepository;
    private final SkladisteFajlova skladiste;
    private final Clock clock;

    /** Izračunat, još neupisan pregled. */
    public record Pregled(Long fajlId, List<ZahtevNalaza> zahtevi) {}

    /** Pregled pri predaji ili isteku: upisuje zahteve i zbir na primerak; polaganje upisuje pozivalac. */
    public void oceni(Test test, TestPrimerak p) {
        TestFajlDefinicija d = definicijaRepository.findById(test.getId()).orElseThrow();
        upisi(p, pregledaj(d, p));
        postaviZbir(p);
    }

    public Pregled pregledaj(TestFajlDefinicija d, TestPrimerak p) {
        List<Zahtev> zahtevi = DefinicijaJson.zahtevi(d.getZahtevi());
        PredatiFajl f = fajlRepository.vazeci(p.getId()).orElse(null);
        if (f == null) return new Pregled(null, svi(zahtevi, StanjeZahteva.NEMA_FAJLA, 0.0, NEMA_FAJLA));
        try {
            return new Pregled(f.getId(), Pregledac.pregledaj(DocxCitac.procitaj(skladiste.ucitaj(f.getPutanja())),
                    DocxCitac.procitaj(skladiste.ucitaj(d.getPocetniPutanja())), DefinicijaJson.sidra(d.getSidra()), zahtevi,
                    "primerak=" + p.getId()));
        } catch (RuntimeException e) {
            log.error("Pregled fajla nije uspeo: primerak={}, fajl={}, greska={}", p.getId(), f.getId(), e.getClass().getSimpleName());
            return new Pregled(f.getId(), svi(zahtevi, StanjeZahteva.GRESKA_PROVERE, null, List.of()));
        }
    }

    public void upisi(TestPrimerak p, Pregled pregled) {
        Map<Integer, PrimerakZahtev> postojeci = zahtevRepository.findByPrimerakIdOrderByRb(p.getId()).stream()
                .collect(Collectors.toMap(PrimerakZahtev::getRb, Function.identity()));
        LocalDateTime sada = LocalDateTime.now(clock);
        for (ZahtevNalaza n : pregled.zahtevi()) {
            PrimerakZahtev z = postojeci.getOrDefault(n.rb(), new PrimerakZahtev());
            z.setPrimerakId(p.getId());
            z.setRb(n.rb());
            z.setStanje(n.stanje());
            z.setUdeo(n.udeo());
            z.setPoeni(n.poeni());
            z.setNalaz(DefinicijaJson.uJson(new Nalaz(n.stavke(), null)));
            z.setFajlId(pregled.fajlId());
            z.setOcenjeno(sada);
            z.setVerzijaProvere(Pregledac.VERZIJA);
            zahtevRepository.save(z);
        }
        zahtevRepository.flush();
    }

    /** Zbir važećih poena; zahtev koji čeka nastavnika do tada nosi 0. */
    public void postaviZbir(TestPrimerak p) {
        p.setPoeni(BodovanjeZadatka.zaokruzi(zahtevRepository.findByPrimerakIdOrderByRb(p.getId()).stream().map(PrimerakZahtev::vazeciPoeni)
                .filter(Objects::nonNull).mapToDouble(x -> x).sum()));
    }

    private static List<ZahtevNalaza> svi(List<Zahtev> zahtevi, StanjeZahteva stanje, Double vrednost, List<StavkaNalaza> stavke) {
        return zahtevi.stream().map(z -> new ZahtevNalaza(z.rb(), z.naziv(), z.opis(), z.poeni(), stanje, vrednost, vrednost, stavke)).toList();
    }
}
