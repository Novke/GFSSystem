package tri.novica.gfssystem.rest.ispit;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tri.novica.gfssystem.dto.ispit.DanIspita;
import tri.novica.gfssystem.dto.ispit.DodajNaIspitCmd;
import tri.novica.gfssystem.dto.ispit.IspitDetails;
import tri.novica.gfssystem.dto.ispit.IspitInfo;
import tri.novica.gfssystem.dto.ispit.IzmenaNaIspituCmd;
import tri.novica.gfssystem.dto.ispit.KandidatIspita;
import tri.novica.gfssystem.dto.ispit.OtvoriUlazSmeneCmd;
import tri.novica.gfssystem.dto.ispit.PosaljiMejlCmd;
import tri.novica.gfssystem.dto.ispit.PripremaTestova;
import tri.novica.gfssystem.dto.ispit.PustiCmd;
import tri.novica.gfssystem.dto.ispit.SacuvajIspitCmd;
import tri.novica.gfssystem.dto.ispit.SpisakIspita;
import tri.novica.gfssystem.dto.ispit.ZahtevUlaza;
import tri.novica.gfssystem.service.ispit.IspitService;
import tri.novica.gfssystem.service.ispit.IspitZahteviService;

import java.util.List;

/**
 * Zakazivanje ispita za nastavnika (ADMIN, van {@code /public}; spec zakazivanja ispita 3 i 7, ugovor 1.3). Imena studenata i
 * zahtevi za ulaz idu samo ovuda.
 */
@RestController
@RequestMapping("/ispiti")
@RequiredArgsConstructor
public class IspitRest {

    private final IspitService ispiti;
    private final IspitZahteviService zahtevi;

    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    public List<IspitInfo> lista(@RequestParam(required = false) Long predmetId, @RequestParam(required = false) Integer godina) {
        return ispiti.lista(predmetId, godina);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public IspitDetails kreiraj(@RequestBody SacuvajIspitCmd cmd) {
        return ispiti.kreiraj(cmd);
    }

    @GetMapping("{id}")
    @ResponseStatus(HttpStatus.OK)
    public IspitDetails detalji(@PathVariable Long id) {
        return ispiti.detalji(id);
    }

    @PutMapping("{id}")
    @ResponseStatus(HttpStatus.OK)
    public IspitDetails izmeni(@PathVariable Long id, @RequestBody SacuvajIspitCmd cmd) {
        return ispiti.izmeni(id, cmd);
    }

    @DeleteMapping("{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void obrisi(@PathVariable Long id) {
        ispiti.obrisi(id);
    }

    @PostMapping("{id}/najavi")
    @ResponseStatus(HttpStatus.OK)
    public IspitDetails najavi(@PathVariable Long id, @RequestBody(required = false) PosaljiMejlCmd cmd) {
        return ispiti.najavi(id, cmd == null || cmd.mejl());
    }

    @PostMapping("{id}/otkazi")
    @ResponseStatus(HttpStatus.OK)
    public IspitDetails otkazi(@PathVariable Long id, @RequestBody(required = false) PosaljiMejlCmd cmd) {
        return ispiti.otkazi(id, cmd == null || cmd.mejl());
    }

    @GetMapping("{id}/studenti")
    @ResponseStatus(HttpStatus.OK)
    public SpisakIspita spisak(@PathVariable Long id) {
        return ispiti.spisak(id);
    }

    @PostMapping("{id}/studenti")
    @ResponseStatus(HttpStatus.OK)
    public SpisakIspita dodajStudenta(@PathVariable Long id, @RequestBody DodajNaIspitCmd cmd) {
        return ispiti.dodajStudenta(id, cmd);
    }

    @PutMapping("{id}/studenti/{studentId}")
    @ResponseStatus(HttpStatus.OK)
    public SpisakIspita izmeniStudenta(@PathVariable Long id, @PathVariable Long studentId, @RequestBody IzmenaNaIspituCmd cmd) {
        return ispiti.izmeniStudenta(id, studentId, cmd);
    }

    @DeleteMapping("{id}/studenti/{studentId}")
    @ResponseStatus(HttpStatus.OK)
    public SpisakIspita ukloniStudenta(@PathVariable Long id, @PathVariable Long studentId) {
        return ispiti.ukloniStudenta(id, studentId);
    }

    @GetMapping("{id}/kandidati")
    @ResponseStatus(HttpStatus.OK)
    public List<KandidatIspita> kandidati(@PathVariable Long id) {
        return ispiti.kandidati(id);
    }

    @PostMapping("{id}/rasporedi")
    @ResponseStatus(HttpStatus.OK)
    public SpisakIspita rasporedi(@PathVariable Long id) {
        return ispiti.rasporedi(id);
    }

    @PostMapping("{id}/objavi-raspored")
    @ResponseStatus(HttpStatus.OK)
    public SpisakIspita objaviRaspored(@PathVariable Long id, @RequestBody(required = false) PosaljiMejlCmd cmd) {
        return ispiti.objaviRaspored(id, cmd == null || cmd.mejl());
    }

    @PostMapping("{id}/pripremi-testove")
    @ResponseStatus(HttpStatus.OK)
    public PripremaTestova pripremiTestove(@PathVariable Long id) {
        return ispiti.pripremiTestove(id);
    }

    @GetMapping("{id}/dan")
    @ResponseStatus(HttpStatus.OK)
    public DanIspita dan(@PathVariable Long id) {
        return ispiti.dan(id);
    }

    @PostMapping("{id}/smene/{smenaId}/otvori-ulaz")
    @ResponseStatus(HttpStatus.OK)
    public DanIspita otvoriUlaz(@PathVariable Long id, @PathVariable Long smenaId,
                                @RequestBody(required = false) OtvoriUlazSmeneCmd cmd) {
        return ispiti.otvoriUlaz(id, smenaId, cmd);
    }

    /** Svi otvoreni zahtevi za ulaz van smene, nastali danas, najstariji prvi. */
    @GetMapping("zahtevi")
    @ResponseStatus(HttpStatus.OK)
    public List<ZahtevUlaza> zahtevi() {
        return zahtevi.otvoreni();
    }

    @PostMapping("zahtevi/{id}/pusti")
    @ResponseStatus(HttpStatus.OK)
    public ZahtevUlaza pusti(@PathVariable Long id, @RequestBody(required = false) PustiCmd cmd) {
        return zahtevi.pusti(id, cmd);
    }

    @PostMapping("zahtevi/{id}/odbij")
    @ResponseStatus(HttpStatus.OK)
    public ZahtevUlaza odbij(@PathVariable Long id) {
        return zahtevi.odbij(id);
    }
}
