package tri.novica.gfssystem.rest.fajltest;

import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tri.novica.gfssystem.dto.fajltest.*;
import tri.novica.gfssystem.rest.fajlovi.Preuzimanje;
import tri.novica.gfssystem.service.fajltest.FajlDokument;
import tri.novica.gfssystem.service.fajltest.FajlZadatakService;

import java.util.List;

/** Zadaci sa fajlom (test iz Worda); samo nastavnik. */
@RestController
@RequestMapping("/fajl-zadaci")
@RequiredArgsConstructor
public class FajlZadatakRest {

    private final FajlZadatakService service;

    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    public List<FajlZadatakInfo> spisak(@RequestParam(required = false) Long predmetId) {
        return service.spisak(predmetId);
    }

    @GetMapping("/{id}")
    @ResponseStatus(HttpStatus.OK)
    public FajlZadatakDetails detalji(@PathVariable Long id) {
        return service.detalji(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UvozFajlZadatka uvezi(@RequestParam Long predmetId, @RequestParam MultipartFile definicija, @RequestParam MultipartFile pocetni,
                                 @RequestParam(required = false) MultipartFile resenje) {
        return service.uvezi(predmetId, FajlDokument.iz(definicija).sadrzaj(), FajlDokument.iz(pocetni), neobavezan(resenje));
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.OK)
    public UvozFajlZadatka izmeni(@PathVariable Long id, @RequestParam MultipartFile definicija,
                                  @RequestParam(required = false) MultipartFile resenje) {
        return service.izmeni(id, FajlDokument.iz(definicija).sadrzaj(), neobavezan(resenje));
    }

    @PutMapping("/{id}/pocetni")
    @ResponseStatus(HttpStatus.OK)
    public FajlZadatakDetails zameniPocetni(@PathVariable Long id, @RequestParam MultipartFile fajl) {
        return service.zameniPocetni(id, FajlDokument.iz(fajl));
    }

    @GetMapping("/{id}/pocetni")
    public ResponseEntity<Resource> pocetni(@PathVariable Long id) {
        FajlDokument f = service.pocetni(id);
        return Preuzimanje.odgovor(f.naziv(), f.zaPreuzimanje());
    }

    @PostMapping("/{id}/proba")
    @ResponseStatus(HttpStatus.OK)
    public IzvestajProvere proba(@PathVariable Long id, @RequestParam MultipartFile fajl) {
        return service.proba(id, FajlDokument.iz(fajl));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void obrisi(@PathVariable Long id) {
        service.obrisi(id);
    }

    private static FajlDokument neobavezan(MultipartFile f) {
        return f == null || f.isEmpty() ? null : FajlDokument.iz(f);
    }
}
