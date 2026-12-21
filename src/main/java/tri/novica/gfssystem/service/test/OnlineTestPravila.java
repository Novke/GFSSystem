package tri.novica.gfssystem.service.test;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.entity.fajltest.PrimerakZahtev;
import tri.novica.gfssystem.entity.fajltest.StanjeZalbe;
import tri.novica.gfssystem.repository.fajltest.PrimerakZahtevRepository;
import tri.novica.gfssystem.repository.fajltest.TestZalbaRepository;
import tri.novica.gfssystem.dto.test.online.StanjeOnline;
import tri.novica.gfssystem.entity.Test;
import tri.novica.gfssystem.entity.test.StanjePrimerka;
import tri.novica.gfssystem.entity.test.TestPrimerak;
import tri.novica.gfssystem.entity.test.TestPrimerakZadatak;
import tri.novica.gfssystem.entity.test.TestSmena;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.test.TestPrimerakRepository;
import tri.novica.gfssystem.repository.test.TestPrimerakZadatakRepository;
import tri.novica.gfssystem.repository.test.TestSmenaRepository;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Pravila online testa koja važe u postojećem {@code TestService}-u (plan 4.1): stanje za listu i detalje, zabrana
 * endpointa testa na papiru, brisanje i „Završi evidentiranje“.
 */
@Component
@RequiredArgsConstructor
public class OnlineTestPravila {

    public static final String SAMO_PAPIR = "Online test se menja kroz online tok.";
    public static final String U_TOKU = "Test je u toku; prvo ga završi.";
    public static final String NIJE_ZAVRSEN = "Test još nije završen.";
    public static final String RUCNI_BEZ_POENA = "Upiši poene za ručne zadatke.";
    public static final String GRESKA_BEZ_POENA = "Upiši poene za zahteve koje program nije uspeo da pregleda.";

    private final TestSmenaRepository smenaRepository;
    private final TestPrimerakRepository primerakRepository;
    private final TestPrimerakZadatakRepository zadatakRepository;
    private final PotvrdaIdentiteta potvrda;
    private final PrimerakZahtevRepository zahtevRepository;
    private final TestZalbaRepository zalbaRepository;

    /** Stanje online testova po id-ju (testovi na papiru se preskaču). */
    public Map<Long, StanjeOnline> stanja(Collection<Long> testIds) {
        Map<Long, StanjeOnline> m = new HashMap<>();
        if (testIds.isEmpty()) return m;
        for (TestSmena s : smenaRepository.findByTestIdIn(testIds)) {
            if (s.getRb() == 1 || !m.containsKey(s.getTestId())) m.put(s.getTestId(), StanjeTesta.stanje(s));
        }
        return m;
    }

    public StanjeOnline stanje(Test t) {
        if (!t.isOnline()) return null;
        return smenaRepository.findFirstByTestIdOrderByRb(t.getId()).map(StanjeTesta::stanje).orElse(StanjeOnline.PRIPREMA);
    }

    /** Endpointi testa na papiru (ispitanici, evidentiranje, izmena) za online test: 409. */
    public void samoPapir(Test t) {
        if (t.isOnline()) throw new SystemException(SAMO_PAPIR, HttpStatus.CONFLICT);
    }

    /**
     * Online test se ne briše dok je ulaz otvoren ili je test u toku. U pripremi i posle završetka se briše sa primercima i
     * polaganjima, kao test na papiru sa svojim polaganjima (probni test, pogrešno napravljen rok); ekran traži potvrdu.
     */
    public void proveriBrisanje(Test t) {
        if (!t.isOnline()) return;
        StanjeOnline s = stanje(t);
        if (s == StanjeOnline.ULAZ || s == StanjeOnline.U_TOKU) throw new SystemException(U_TOKU, HttpStatus.CONFLICT);
    }

    /**
     * „Završi evidentiranje“ online testa: tek kad je završen, kad svaki ručni zadatak predatih radova ima poene i kad
     * svaki predat primerak ima potvrđen identitet (kad test to traži, spec 24.3).
     */
    public void proveriZavrsiEvidentiranje(Test t) {
        if (!t.isOnline()) return;
        if (stanje(t) != StanjeOnline.ZAVRSEN) throw new SystemException(NIJE_ZAVRSEN, HttpStatus.CONFLICT);
        List<TestPrimerak> predatiPrimerci = primerakRepository.zaTest(t.getId()).stream()
                .filter(p -> p.getStanje() == StanjePrimerka.PREDAT).toList();
        if (predatiPrimerci.isEmpty()) return;
        if (t.isPotvrdaIdentiteta()) {
            Map<Long, java.time.LocalDateTime> potvrdjeni = potvrda.vremena(predatiPrimerci);
            long bez = predatiPrimerci.stream().filter(p -> !potvrdjeni.containsKey(p.getId())).count();
            if (bez > 0) throw new SystemException(bezPotvrde(bez), HttpStatus.CONFLICT);
        }
        if (t.isFajl()) proveriFajlTest(t, predatiPrimerci);
        List<Long> predati = predatiPrimerci.stream().map(TestPrimerak::getId).toList();
        for (TestPrimerakZadatak z : zadatakRepository.zaPrimerke(predati)) {
            if (z.getRucniPoeni() == null && TestJson.snimak(z.getSnimak()).rucno()) {
                throw new SystemException(RUCNI_BEZ_POENA, HttpStatus.CONFLICT);
            }
        }
    }

    /** Test sa fajlom: nema zahteva koji čeka nastavnika ni nerešene žalbe. */
    private void proveriFajlTest(Test t, List<TestPrimerak> predati) {
        Set<Long> ids = predati.stream().map(TestPrimerak::getId).collect(Collectors.toSet());
        List<PrimerakZahtev> zahtevi = zahtevRepository.zaTest(t.getId()).stream().filter(z -> ids.contains(z.getPrimerakId())).toList();
        if (zahtevi.stream().anyMatch(PrimerakZahtev::cekaNastavnika)) throw new SystemException(GRESKA_BEZ_POENA, HttpStatus.CONFLICT);
        Set<Long> zahtevIds = zahtevi.stream().map(PrimerakZahtev::getId).collect(Collectors.toSet());
        long zalbi = zalbaRepository.zaTest(t.getId()).stream()
                .filter(a -> a.getStanje() == StanjeZalbe.PODNETA && zahtevIds.contains(a.getPrimerakZahtevId())).count();
        if (zalbi > 0) throw new SystemException(neresene(zalbi), HttpStatus.CONFLICT);
    }

    static String neresene(long n) {
        return "Ima " + n + " " + KandidatiTesta.oblik((int) n, "nerešena žalba", "nerešene žalbe", "nerešenih žalbi") + ".";
    }

    /** „N predatih primeraka nema potvrđen identitet: potvrdi ih ili poništi.“ (spec 24.3), sa padežom po broju. */
    static String bezPotvrde(long n) {
        long d = n % 100;
        long j = n % 10;
        String deo = (j == 1 && d != 11) ? "predat primerak nema"
                : (j >= 2 && j <= 4 && (d < 12 || d > 14)) ? "predata primerka nemaju" : "predatih primeraka nema";
        return n + " " + deo + " potvrđen identitet: potvrdi ih ili poništi.";
    }
}
