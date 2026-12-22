package tri.novica.gfssystem.rest.uzivo;

import tri.novica.gfssystem.utility.Promena;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import tri.novica.gfssystem.dto.uzivo.*;
import tri.novica.gfssystem.service.uzivo.IzvodjenjeService;
import tri.novica.gfssystem.service.uzivo.PrezentacijaService;

import java.util.List;

/** Nastavnički editor prezentacija (iza basic-auth-a): prezentacije predmeta, dodavanje i redosled slajdova. */
@RestController
@RequestMapping(path = "/prezentacije", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class PrezentacijaRest {

    private final PrezentacijaService prezentacijaService;
    private final IzvodjenjeService izvodjenjeService;

    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    public List<PrezentacijaInfo> lista(@RequestParam(required = false) Long predmetId) {
        return prezentacijaService.lista(predmetId);
    }

    /**
     * Izbor za pokretanje: prezentacije predmeta po redosledu vežbi, kad ih je grupa puštala i predlog sledećih (sa
     * {@code grupaId} po grupi, bez nje sledeće posle {@code posle}).
     */
    @GetMapping("/izbor")
    @ResponseStatus(HttpStatus.OK)
    public IzborPrezentacija izbor(@RequestParam(required = false) Long predmetId,
                                   @RequestParam(required = false) Long grupaId,
                                   @RequestParam(required = false) Long posle) {
        return prezentacijaService.izbor(predmetId, grupaId, posle);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PrezentacijaDetails kreiraj(@RequestBody CreatePrezentacijaCmd cmd) {
        return prezentacijaService.kreiraj(cmd);
    }

    @GetMapping("/{id}")
    @ResponseStatus(HttpStatus.OK)
    public PrezentacijaDetails detalji(@PathVariable Long id) {
        return prezentacijaService.detalji(id);
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.OK)
    public PrezentacijaDetails izmeni(@PathVariable Long id, @RequestBody UpdatePrezentacijaCmd cmd) {
        return prezentacijaService.izmeni(id, cmd);
    }

    /** Broj vežbe (0-99) ili {@code null}; ključ {@code vezba} je obavezan, višak polja i decimalni broj su 400. */
    @PatchMapping("/{id}/vezba")
    @ResponseStatus(HttpStatus.OK)
    public PrezentacijaInfo vezba(@PathVariable Long id, @RequestBody VezbaCmd cmd) {
        return prezentacijaService.postaviVezbu(id, cmd.getVezba());
    }

    /**
     * Priprema za ispit: {@code {"ispit": "1. kolokvijum" | null, "datum": "2026-12-09" | null}}, oba ključa obavezna,
     * višak polja 400; {@code ispit} 1-80 znakova, {@code null} uklanja oznaku (datum tada mora biti {@code null}). Opcioni
     * treći ključ {@code tipTestaId} ({@code T14}): izostavljen ne menja tip, {@code null} ga briše.
     */
    @PatchMapping("/{id}/ispit")
    @ResponseStatus(HttpStatus.OK)
    public PrezentacijaInfo ispit(@PathVariable Long id, @RequestBody IspitCmd cmd) {
        return cmd.isTipTestaPoslat()
                ? prezentacijaService.postaviIspit(id, cmd.getIspit(), cmd.getDatum(), Promena.na(cmd.getTipTestaId()))
                : prezentacijaService.postaviIspit(id, cmd.getIspit(), cmd.getDatum());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void obrisi(@PathVariable Long id) {
        prezentacijaService.obrisi(id);
    }

    @PostMapping("/{id}/dupliraj")
    @ResponseStatus(HttpStatus.CREATED)
    public PrezentacijaDetails dupliraj(@PathVariable Long id) {
        return prezentacijaService.dupliraj(id);
    }

    /** Uvoz više slajdova odjednom (PowerPoint); telo do 10 MB ({@link tri.novica.gfssystem.config.UvozConfig}). */
    @PostMapping("/{id}/slajdovi/uvoz")
    @ResponseStatus(HttpStatus.CREATED)
    public PrezentacijaDetails uvoz(@PathVariable Long id, @RequestBody UvozSlajdovaCmd cmd) {
        return prezentacijaService.uveziSlajdove(id, cmd);
    }

    /** Novi slajd na kraj ili odmah posle slajda {@code posle}. */
    @PostMapping("/{id}/slajdovi")
    @ResponseStatus(HttpStatus.CREATED)
    public SlajdDetails dodajSlajd(@PathVariable Long id, @RequestParam(required = false) Long posle,
                                   @RequestBody SlajdCmd cmd) {
        return prezentacijaService.dodajSlajd(id, cmd, posle);
    }

    @PutMapping("/{id}/redosled")
    @ResponseStatus(HttpStatus.OK)
    public PrezentacijaDetails redosled(@PathVariable Long id, @RequestBody RedosledCmd cmd) {
        return prezentacijaService.redosled(id, cmd.slajdIds());
    }

    /** Predavanja za dijalog "Pokreni": predmet prezentacije, nezavršena ili od danas, najnovija prva, najviše 30. */
    @GetMapping("/{id}/predavanja")
    @ResponseStatus(HttpStatus.OK)
    public List<PredavanjeZaPokretanjeInfo> predavanja(@PathVariable Long id) {
        return prezentacijaService.predavanjaZaPokretanje(id);
    }

    /** Pokreće izvođenje (faza prijave); bez pitanja u prezentaciji ništa se ne čuva. */
    @PostMapping("/{id}/izvodjenja")
    @ResponseStatus(HttpStatus.CREATED)
    public IzvodjenjeInfo pokreni(@PathVariable Long id, @RequestBody PokreniCmd cmd) {
        return izvodjenjeService.pokreni(id, cmd);
    }
}
