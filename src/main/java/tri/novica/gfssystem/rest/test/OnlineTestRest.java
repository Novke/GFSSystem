package tri.novica.gfssystem.rest.test;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import tri.novica.gfssystem.dto.test.online.*;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.test.DetaljiOnlineTesta;
import tri.novica.gfssystem.service.test.OnlineTestService;
import tri.novica.gfssystem.service.test.RasporedMesta;
import tri.novica.gfssystem.service.test.RezultatiOnlineTesta;

/**
 * Online test, nastavnička strana (plan 4.2-4.4): pravljenje, priprema, tok, konzola, rezultati, ispravke ključa i
 * objava. Sve je ADMIN u {@code PristupMatrica}; ništa nije pod {@code /public/**}.
 */
@RestController
@RequestMapping("/test")
@RequiredArgsConstructor
@Slf4j
public class OnlineTestRest {

    private final OnlineTestService service;
    private final RezultatiOnlineTesta rezultati;
    private final RasporedMesta raspored;
    private final DetaljiOnlineTesta detalji;

    // ---------------------------------------------------------------- pravljenje i priprema

    @GetMapping("/online/kandidati-studenti")
    @ResponseStatus(HttpStatus.OK)
    public KandidatiStudenti kandidatiStudenti(@RequestParam Long grupaId, @RequestParam Long predmetId) {
        return service.kandidatiStudenti(grupaId, predmetId);
    }

    @PostMapping("/online")
    @ResponseStatus(HttpStatus.CREATED)
    public OnlineTest kreiraj(@RequestBody NoviOnlineTestCmd cmd) {
        return service.kreiraj(cmd);
    }

    @GetMapping("/{id}/online")
    @ResponseStatus(HttpStatus.OK)
    public OnlineTest online(@PathVariable Long id) {
        return service.online(id);
    }

    @PostMapping("/{id}/online/izvuci")
    @ResponseStatus(HttpStatus.OK)
    public OnlineTest izvuci(@PathVariable Long id, @RequestBody(required = false) IzvuciCmd cmd) {
        return service.izvuci(id, cmd);
    }

    @PostMapping("/{id}/online/studenti")
    @ResponseStatus(HttpStatus.OK)
    public OnlineTest dodajStudenta(@PathVariable Long id, @RequestBody StudentIdCmd cmd) {
        return service.dodajStudenta(id, cmd);
    }

    @DeleteMapping("/{id}/online/studenti/{studentId}")
    @ResponseStatus(HttpStatus.OK)
    public OnlineTest ukloniStudenta(@PathVariable Long id, @PathVariable Long studentId) {
        return service.ukloniStudenta(id, studentId);
    }

    // ---------------------------------------------------------------- tok i konzola

    @PostMapping("/{id}/online/otvori-ulaz")
    @ResponseStatus(HttpStatus.OK)
    public OnlineTest otvoriUlaz(@PathVariable Long id, @RequestBody(required = false) OtvoriUlazCmd cmd) {
        return service.otvoriUlaz(id, cmd);
    }

    @PostMapping("/{id}/online/pokreni")
    @ResponseStatus(HttpStatus.OK)
    public OnlineTest pokreni(@PathVariable Long id) {
        return service.pokreni(id);
    }

    @PostMapping("/{id}/online/zavrsi")
    @ResponseStatus(HttpStatus.OK)
    public OnlineTest zavrsi(@PathVariable Long id) {
        return service.zavrsi(id);
    }

    @PostMapping("/{id}/online/produzi")
    @ResponseStatus(HttpStatus.OK)
    public KonzolaTesta produzi(@PathVariable Long id, @RequestBody ProduziCmd cmd) {
        return service.produzi(id, cmd);
    }

    @PostMapping("/{id}/online/primerci/{pid}/vrati")
    @ResponseStatus(HttpStatus.OK)
    public KonzolaTesta vrati(@PathVariable Long id, @PathVariable Long pid) {
        return service.vrati(id, pid);
    }

    @PostMapping("/{id}/online/primerci/{pid}/ponisti")
    @ResponseStatus(HttpStatus.OK)
    public KonzolaTesta ponisti(@PathVariable Long id, @PathVariable Long pid,
                                @RequestBody(required = false) NapomenaCmd cmd) {
        return service.ponisti(id, pid, cmd);
    }

    @PatchMapping("/{id}/online/primerci/{pid}/prepisivao")
    @ResponseStatus(HttpStatus.OK)
    public KonzolaTesta prepisivao(@PathVariable Long id, @PathVariable Long pid, @RequestBody PrepisivaoCmd cmd) {
        return service.prepisivao(id, pid, cmd);
    }

    /** Potvrda ili povlačenje potvrde identiteta (spec 24.3). */
    @PostMapping("/{id}/online/primerci/{pid}/identitet")
    @ResponseStatus(HttpStatus.OK)
    public KonzolaTesta identitet(@PathVariable Long id, @PathVariable Long pid, @RequestBody IdentitetCmd cmd) {
        return service.identitet(id, pid, cmd);
    }

    /**
     * Mesto studenta na testu (spec učionica 7.1), sa prenosom na online testove istog dana i opcionom potvrdom indeksa posle
     * upisa mesta (neuspela potvrda je {@code potvrda.greska} uz 200). Zastoj, isteklo čekanje i jedinstveni ključ su 409
     * {@value RasporedMesta#MESTO_SE_MENJA} samo ovde i u {@link #ukloniMesto}.
     */
    @PutMapping("/{id}/online/primerci/{pid}/mesto")
    @ResponseStatus(HttpStatus.OK)
    public PostavljenoMesto postaviMesto(@PathVariable Long id, @PathVariable Long pid, @RequestBody MestoCmd cmd) {
        try {
            return raspored.postavi(id, pid, cmd);
        } catch (PessimisticLockingFailureException | jakarta.persistence.PessimisticLockException
                 | jakarta.persistence.LockTimeoutException | DuplicateKeyException e) {
            throw mestoSeMenja(id, e);
        }
    }

    @DeleteMapping("/{id}/online/primerci/{pid}/mesto")
    @ResponseStatus(HttpStatus.OK)
    public KonzolaTesta ukloniMesto(@PathVariable Long id, @PathVariable Long pid) {
        try {
            return raspored.ukloni(id, pid);
        } catch (PessimisticLockingFailureException | jakarta.persistence.PessimisticLockException
                 | jakarta.persistence.LockTimeoutException | DuplicateKeyException e) {
            throw mestoSeMenja(id, e);
        }
    }

    /** U log samo test i klasa izuzetka; sledeće osvežavanje konzole pokaže pravo stanje. */
    private static SystemException mestoSeMenja(Long testId, RuntimeException e) {
        log.info("Mesto na testu zauzeto: test={}, {}", testId, e.getClass().getSimpleName());
        return new SystemException(RasporedMesta.MESTO_SE_MENJA, HttpStatus.CONFLICT);
    }

    /** „Prijavi računar umesto studenta“ (spec 24.3). */
    @PostMapping("/{id}/online/racunar")
    @ResponseStatus(HttpStatus.OK)
    public KonzolaTesta racunar(@PathVariable Long id, @RequestBody RacunarCmd cmd) {
        return service.racunar(id, cmd);
    }

    /** „Šta student vidi“, potvrda identiteta i „samo računar“ (spec 24.2-24.4). */
    @PatchMapping("/{id}/online/podesavanja")
    @ResponseStatus(HttpStatus.OK)
    public OnlineTest podesavanja(@PathVariable Long id, @RequestBody PodesavanjaTestaCmd cmd) {
        return service.podesavanja(id, cmd);
    }

    @GetMapping("/{id}/online/konzola")
    @ResponseStatus(HttpStatus.OK)
    public KonzolaTesta konzola(@PathVariable Long id) {
        return service.konzola(id);
    }

    // ---------------------------------------------------------------- rezultati i ispravke

    @GetMapping("/{id}/online/rezultati")
    @ResponseStatus(HttpStatus.OK)
    public RezultatiTesta rezultati(@PathVariable Long id) {
        return rezultati.rezultati(id);
    }

    @GetMapping("/{id}/online/primerci/{pid}")
    @ResponseStatus(HttpStatus.OK)
    public PrimerakNastavnika primerak(@PathVariable Long id, @PathVariable Long pid) {
        return rezultati.primerak(id, pid);
    }

    /**
     * Detalji primerka za raširenu karticu (spec učionica 7.3): uređaj sa mestom računara i svi događaji. Samo čitanje, bez ključeva i
     * bez obrade isteka (za razliku od {@link #primerak}), pa se ne zaglavi iza postavljanja mesta ili predaje.
     */
    @GetMapping("/{id}/online/primerci/{pid}/detalji")
    @ResponseStatus(HttpStatus.OK)
    public DetaljiPrimerka detaljiPrimerka(@PathVariable Long id, @PathVariable Long pid) {
        return detalji.primerak(id, pid);
    }

    @PutMapping("/{id}/online/zadaci/{zid}/rucni-poeni")
    @ResponseStatus(HttpStatus.OK)
    public PrimerakNastavnika rucniPoeni(@PathVariable Long id, @PathVariable Long zid, @RequestBody RucniPoeniCmd cmd) {
        return rezultati.rucniPoeni(id, zid, cmd);
    }

    @GetMapping("/{id}/online/odgovori")
    @ResponseStatus(HttpStatus.OK)
    public OdgovoriTesta odgovori(@PathVariable Long id) {
        return rezultati.odgovori(id);
    }

    @PostMapping("/{id}/online/ispravke")
    @ResponseStatus(HttpStatus.OK)
    public OdgovoriTesta ispravi(@PathVariable Long id, @RequestBody IspravkaCmd cmd) {
        return rezultati.ispravi(id, cmd);
    }

    @DeleteMapping("/{id}/online/ispravke/{iid}")
    @ResponseStatus(HttpStatus.OK)
    public OdgovoriTesta vratiIspravku(@PathVariable Long id, @PathVariable Long iid) {
        return rezultati.vratiIspravku(id, iid);
    }

    // ---------------------------------------------------------------- objava (svaki test, i na papiru)

    @PostMapping("/{id}/objava")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void objavi(@PathVariable Long id, @RequestBody(required = false) ObjavaCmd cmd) {
        rezultati.objavi(id, cmd);
    }

    @DeleteMapping("/{id}/objava")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void povuciObjavu(@PathVariable Long id) {
        rezultati.povuciObjavu(id);
    }
}
