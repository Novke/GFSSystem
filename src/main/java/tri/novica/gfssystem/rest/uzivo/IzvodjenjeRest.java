package tri.novica.gfssystem.rest.uzivo;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import tri.novica.gfssystem.dto.uzivo.*;
import tri.novica.gfssystem.entity.uzivo.StatusIzvodjenja;
import tri.novica.gfssystem.service.uzivo.IzvodjenjeService;
import tri.novica.gfssystem.service.uzivo.RangTacnostiService;
import tri.novica.gfssystem.service.uzivo.StanjeService;

import java.util.List;

/**
 * Nastavničko vođenje izvođenja (iza basic-auth-a): komande, stanje, moderacija, pregled. Pokretanje je
 * {@code POST /prezentacije/{id}/izvodjenja} u {@link PrezentacijaRest}. Komande idu REST-om (jasne greške), a odgovor
 * je novo stanje; isto stanje stiže i drugim prozorima kroz WebSocket.
 */
@RestController
@RequestMapping(path = "/izvodjenja", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class IzvodjenjeRest {

    private final IzvodjenjeService izvodjenjeService;
    private final StanjeService stanjeService;
    private final RangTacnostiService rangTacnostiService;

    /** Najnovija prva; svi filteri su opcioni ({@code predavanjeId}: izvođenja vezana za to predavanje). */
    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    public List<IzvodjenjeInfo> lista(@RequestParam(required = false) Long prezentacijaId,
                                      @RequestParam(required = false) StatusIzvodjenja status,
                                      @RequestParam(required = false) Long predavanjeId) {
        return izvodjenjeService.lista(prezentacijaId, status, predavanjeId);
    }

    @GetMapping("/{id}/stanje")
    @ResponseStatus(HttpStatus.OK)
    public NastavnickoStanje stanje(@PathVariable Long id) {
        return stanjeService.nastavnicko(id);
    }

    @PostMapping("/{id}/komande")
    @ResponseStatus(HttpStatus.OK)
    public NastavnickoStanje komanda(@PathVariable Long id, @RequestBody KomandaCmd cmd) {
        return izvodjenjeService.komanda(id, cmd);
    }

    @PutMapping("/{id}/ucesnici/{ucesnikId}")
    @ResponseStatus(HttpStatus.OK)
    public NastavnickoStanje preimenuj(@PathVariable Long id, @PathVariable Long ucesnikId,
                                       @RequestBody PreimenujCmd cmd) {
        return izvodjenjeService.preimenuj(id, ucesnikId, cmd.ime());
    }

    /** Izbacivanje učesnika; {@code predavanje=true}: i iz svih izvođenja predavanja ovog izvođenja. */
    @DeleteMapping("/{id}/ucesnici/{ucesnikId}")
    @ResponseStatus(HttpStatus.OK)
    public NastavnickoStanje izbaci(@PathVariable Long id, @PathVariable Long ucesnikId,
                                    @RequestParam(defaultValue = "false") boolean predavanje) {
        return izvodjenjeService.izbaci(id, ucesnikId, predavanje);
    }

    /** Utišavanje učesnika do kraja izvođenja ({@code PITALICE}, {@code SVE}) ili skidanje ({@code null}). */
    @PutMapping("/{id}/ucesnici/{ucesnikId}/utisan")
    @ResponseStatus(HttpStatus.OK)
    public NastavnickoStanje utisaj(@PathVariable Long id, @PathVariable Long ucesnikId, @RequestBody UtisajCmd cmd) {
        return izvodjenjeService.utisaj(id, ucesnikId, cmd.getUtisan());
    }

    @PutMapping("/{id}/runde/{rundaId}/sakrij")
    @ResponseStatus(HttpStatus.OK)
    public NastavnickoStanje sakrij(@PathVariable Long id, @PathVariable Long rundaId, @RequestBody SakrijCmd cmd) {
        return izvodjenjeService.sakrij(id, rundaId, cmd);
    }

    /** Runda se ne računa ({@code true}) ili opet računa ({@code false}); i za završeno izvođenje. Vraća pregled. */
    @PutMapping("/{id}/runde/{rundaId}/ne-racuna-se")
    @ResponseStatus(HttpStatus.OK)
    public IzvodjenjeRezultati neRacunaSe(@PathVariable Long id, @PathVariable Long rundaId,
                                          @RequestBody NeRacunaSeCmd cmd) {
        return izvodjenjeService.neRacunaSe(id, rundaId, cmd.isNeRacunaSe());
    }

    @GetMapping("/{id}/rezultati")
    @ResponseStatus(HttpStatus.OK)
    public IzvodjenjeRezultati rezultati(@PathVariable Long id) {
        return izvodjenjeService.rezultati(id);
    }

    /** Rang tačnosti izvođenja (konzola, pregled): ceo, uživo; poeni samo u takmičenju. */
    @GetMapping("/{id}/rang")
    @ResponseStatus(HttpStatus.OK)
    public List<RangTacnostiStavka> rang(@PathVariable Long id) {
        return rangTacnostiService.zaIzvodjenje(id);
    }

    /** Samo završeno izvođenje (aktivno -> 409). */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void obrisi(@PathVariable Long id) {
        izvodjenjeService.obrisi(id);
    }
}
