package tri.novica.gfssystem.rest.fajltest;

import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tri.novica.gfssystem.dto.fajltest.FajlPolaganja;
import tri.novica.gfssystem.dto.fajltest.PodnesiZalbuCmd;
import tri.novica.gfssystem.dto.test.online.RezultatTestaStudenta;
import tri.novica.gfssystem.entity.fajltest.VrstaFajla;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.rest.fajlovi.Preuzimanje;
import tri.novica.gfssystem.security.StudentAutentikacija;
import tri.novica.gfssystem.service.fajltest.FajlDokument;
import tri.novica.gfssystem.service.test.PolaganjeFajlTesta;

/** Test sa fajlom za studenta; student je uvek iz sesije, tuđe i nepostojeće je 404. */
@RestController
@RequestMapping("/public/nalog/testovi/{testId}/fajl")
@RequiredArgsConstructor
public class NalogFajlTestRest {

    private final PolaganjeFajlTesta polaganje;

    @GetMapping("/pocetni")
    public ResponseEntity<Resource> pocetni(@PathVariable Long testId) {
        StudentAutentikacija s = sesija();
        FajlDokument f = polaganje.pocetni(s.studentId(), s.uredjajId(), testId);
        return Preuzimanje.odgovor(f.naziv(), f.zaPreuzimanje());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.OK)
    public FajlPolaganja otpremi(@PathVariable Long testId, @RequestParam MultipartFile fajl, @RequestParam VrstaFajla vrsta,
                                 @RequestParam(required = false) Long izmenjen) {
        StudentAutentikacija s = sesija();
        return polaganje.otpremi(s.studentId(), s.uredjajId(), testId, vrsta, FajlDokument.iz(fajl), izmenjen);
    }

    @GetMapping("/predati/{fajlId}")
    public ResponseEntity<Resource> predati(@PathVariable Long testId, @PathVariable Long fajlId) {
        FajlDokument f = polaganje.predati(sesija().studentId(), testId, fajlId);
        return Preuzimanje.odgovor(f.naziv(), f.zaPreuzimanje());
    }

    @PostMapping("/zahtevi/{rb}/zalba")
    @ResponseStatus(HttpStatus.OK)
    public RezultatTestaStudenta zalba(@PathVariable Long testId, @PathVariable int rb, @RequestBody PodnesiZalbuCmd cmd) {
        return polaganje.zalba(sesija().studentId(), testId, rb, cmd);
    }

    private static StudentAutentikacija sesija() {
        return StudentAutentikacija.trenutna().orElseThrow(() -> new SystemException("Potrebna je prijava.", HttpStatus.UNAUTHORIZED));
    }
}
