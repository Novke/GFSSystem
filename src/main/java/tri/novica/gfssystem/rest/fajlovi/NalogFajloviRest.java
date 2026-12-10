package tri.novica.gfssystem.rest.fajlovi;

import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tri.novica.gfssystem.dto.fajlovi.FajloviPrezentacije;
import tri.novica.gfssystem.dto.fajlovi.MejlFajlaOdgovor;
import tri.novica.gfssystem.entity.ucenje.VrstaDogadjaja;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.security.StudentAutentikacija;
import tri.novica.gfssystem.service.fajlovi.MejlFajlova;
import tri.novica.gfssystem.service.fajlovi.NalogFajlovi;
import tri.novica.gfssystem.service.ucenje.DnevnikUcenja;
import tri.novica.gfssystem.service.uzivo.MedijService;

import java.util.List;

/**
 * Fajlovi uz prezentaciju na nalogu studenta (spec fajlova, odeljak 5), STUDENT u {@code PristupMatrica}. Student se uzima
 * samo iz sesije; tuđe i nepostojeće je 404 {@code Nije pronađeno.}. Pravila su u {@code PristupFajlovima}. Događaji učenja
 * ({@code FAJL}, {@code HTML}, {@code FAJL_MEJL}) se beleže tek kad je servis uspeo, van transakcije.
 */
@RestController
@RequestMapping("/public/nalog")
@RequiredArgsConstructor
public class NalogFajloviRest {

    private final NalogFajlovi nalog;
    private final MejlFajlova mejl;
    private final MedijService medijService;
    private final DnevnikUcenja dnevnik;

    @GetMapping("predmeti/{id}/fajlovi")
    @ResponseStatus(HttpStatus.OK)
    public List<FajloviPrezentacije> spisak(@PathVariable Long id) {
        return nalog.spisak(student(), id);
    }

    @GetMapping("fajlovi/{id}")
    public ResponseEntity<Resource> preuzmi(@PathVariable Long id) {
        NalogFajlovi.ZaPreuzimanje f = nalog.zaPreuzimanje(student(), id);
        ResponseEntity<Resource> odgovor = Preuzimanje.odgovor(f.naziv(), medijService.ucitaj(f.medijId()));
        dnevnik.zabelezi(VrstaDogadjaja.FAJL, id, null);
        return odgovor;
    }

    /**
     * HTML materijal otvoren u nalogu (okvir sa {@code sandbox="allow-scripts"}, spec HTML materijala, odluka 4): isto pravilo
     * kao preuzimanje; tuđe, nepostojeće i fajl koji nije HTML je 404 {@code Nije pronađeno.}. Zaglavlja su u {@link Preuzimanje#prikaz}.
     */
    @GetMapping("fajlovi/{id}/prikaz")
    public ResponseEntity<Resource> prikaz(@PathVariable Long id) {
        NalogFajlovi.ZaPreuzimanje f = nalog.zaPreuzimanje(student(), id);
        ResponseEntity<Resource> odgovor = Preuzimanje.prikaz(f.naziv(), medijService.ucitaj(f.medijId()));
        dnevnik.zabelezi(VrstaDogadjaja.HTML, id, null);
        return odgovor;
    }

    @PostMapping("fajlovi/{id}/mejl")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public MejlFajlaOdgovor posaljiMejlom(@PathVariable Long id) {
        MejlFajlaOdgovor odgovor = mejl.posalji(student(), id);
        dnevnik.zabelezi(VrstaDogadjaja.FAJL_MEJL, id, null);
        return odgovor;
    }

    private static long student() {
        return StudentAutentikacija.trenutna().map(StudentAutentikacija::studentId)
                .orElseThrow(() -> new SystemException("Potrebna je prijava.", 401));
    }
}
