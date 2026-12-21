package tri.novica.gfssystem.rest.fajltest;

import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tri.novica.gfssystem.dto.fajltest.*;
import tri.novica.gfssystem.dto.test.online.KonzolaTesta;
import tri.novica.gfssystem.dto.test.online.OnlineTest;
import tri.novica.gfssystem.rest.fajlovi.Preuzimanje;
import tri.novica.gfssystem.service.fajltest.FajlDokument;
import tri.novica.gfssystem.service.test.FajlTestService;
import tri.novica.gfssystem.service.test.PregledFajlTestaService;

/** Test sa fajlom za nastavnika: ono čega nema u {@code /test/{id}/online/**}. */
@RestController
@RequestMapping("/test")
@RequiredArgsConstructor
public class FajlTestRest {

    private final FajlTestService service;
    private final PregledFajlTestaService pregled;

    @PostMapping("/fajl")
    @ResponseStatus(HttpStatus.CREATED)
    public OnlineTest kreiraj(@RequestBody NoviFajlTestCmd cmd) {
        return service.kreiraj(cmd);
    }

    @PatchMapping("/{id}/fajl/podesavanja")
    @ResponseStatus(HttpStatus.OK)
    public OnlineTest podesavanja(@PathVariable Long id, @RequestBody PodesavanjaFajlTestaCmd cmd) {
        return service.podesavanja(id, cmd);
    }

    @PatchMapping("/{id}/fajl/primerci/{primerakId}/bez-pecata")
    @ResponseStatus(HttpStatus.OK)
    public KonzolaTesta dozvoliBezPecata(@PathVariable Long id, @PathVariable Long primerakId, @RequestBody BezPecataCmd cmd) {
        return service.dozvoliBezPecata(id, primerakId, cmd);
    }

    @PostMapping("/{id}/fajl/primerci/{primerakId}/fajl")
    @ResponseStatus(HttpStatus.OK)
    public PrimerakFajlTesta otpremi(@PathVariable Long id, @PathVariable Long primerakId, @RequestParam MultipartFile fajl) {
        service.otpremi(id, primerakId, FajlDokument.iz(fajl));
        return pregled.primerak(id, primerakId);
    }

    @GetMapping("/{id}/fajl/pregled")
    @ResponseStatus(HttpStatus.OK)
    public PregledFajlTesta pregled(@PathVariable Long id) {
        return pregled.pregled(id);
    }

    @GetMapping("/{id}/fajl/primerci/{primerakId}")
    @ResponseStatus(HttpStatus.OK)
    public PrimerakFajlTesta primerak(@PathVariable Long id, @PathVariable Long primerakId) {
        return pregled.primerak(id, primerakId);
    }

    @GetMapping("/{id}/fajl/primerci/{primerakId}/fajlovi/{fajlId}")
    public ResponseEntity<Resource> fajl(@PathVariable Long id, @PathVariable Long primerakId, @PathVariable Long fajlId) {
        FajlDokument f = pregled.fajl(id, primerakId, fajlId);
        return Preuzimanje.odgovor(f.naziv(), f.zaPreuzimanje());
    }

    @PutMapping("/{id}/fajl/primerci/{primerakId}/zahtevi/{rb}")
    @ResponseStatus(HttpStatus.OK)
    public PrimerakFajlTesta oceniRucno(@PathVariable Long id, @PathVariable Long primerakId, @PathVariable int rb,
                                        @RequestBody RucnaOcenaCmd cmd) {
        return pregled.oceniRucno(id, primerakId, rb, cmd);
    }

    @PutMapping("/{id}/fajl/zahtevi/{rb}/grupa")
    @ResponseStatus(HttpStatus.OK)
    public PregledFajlTesta oceniGrupu(@PathVariable Long id, @PathVariable int rb, @RequestBody GrupnaOcenaCmd cmd) {
        return pregled.oceniGrupu(id, rb, cmd);
    }

    @PostMapping("/{id}/fajl/zalbe/{zalbaId}/odgovor")
    @ResponseStatus(HttpStatus.OK)
    public PrimerakFajlTesta odgovoriNaZalbu(@PathVariable Long id, @PathVariable Long zalbaId, @RequestBody OdgovorNaZalbuCmd cmd) {
        return pregled.odgovoriNaZalbu(id, zalbaId, cmd);
    }

    @PostMapping("/{id}/fajl/oceni-ponovo")
    @ResponseStatus(HttpStatus.OK)
    public PreocenaFajlTesta oceniPonovo(@PathVariable Long id, @RequestBody OceniPonovoCmd cmd) {
        return pregled.oceniPonovo(id, cmd);
    }
}
