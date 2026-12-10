package tri.novica.gfssystem.rest.test;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.dto.test.online.*;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.security.OznakaUredjaja;
import tri.novica.gfssystem.security.StudentAutentikacija;
import tri.novica.gfssystem.service.test.PolaganjeOnlineTesta;
import tri.novica.gfssystem.service.test.RasporedMesta;
import tri.novica.gfssystem.utility.KlijentIp;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * Online test na nalogu studenta (plan 5, STUDENT u {@code PristupMatrica}, javno kao {@code /api/public/nalog/testovi*}).
 * Student i uređaj se uzimaju samo iz sesije; tuđ ili nepostojeći test je 404 {@code Nije pronađeno.}. Telo čuvanja
 * zadatka je najviše {@value #MAX_TELO} bajtova (413 {@value #PREDUGACKO}), čita se ručno da ni chunked zahtev ne prođe.
 */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
@Slf4j
public class NalogTestoviRest {

    public static final int MAX_TELO = 8192;
    public static final String PREDUGACKO = "Odgovor je predugačak.";

    private final PolaganjeOnlineTesta polaganje;
    private final RasporedMesta raspored;
    private final OznakaUredjaja oznaka;
    private final JsonMapper json;

    @GetMapping("/public/nalog/testovi")
    @ResponseStatus(HttpStatus.OK)
    public List<TestNaNalogu> spisak() {
        return polaganje.spisak(sesija().studentId());
    }

    /**
     * Ulaz u test. Sesija RACUNAR posle uspešnog ulaza obnavlja oznaku pregledača {@code gfs_uredjaj} (400 dana) i smešta studenta
     * na naučeno mesto računara (spec učionica 5.5, najbolji pokušaj): greška smeštanja se samo beleži (id testa i klasa
     * izuzetka), a odgovor je uvek onaj iz ulaza.
     */
    @PostMapping("/public/nalog/testovi/{testId}/ulaz")
    @ResponseStatus(HttpStatus.OK)
    public PolaganjeStudenta ulaz(@PathVariable Long testId, @RequestBody(required = false) UlazCmd cmd,
                                  HttpServletRequest req, HttpServletResponse res) {
        StudentAutentikacija s = sesija();
        PolaganjeStudenta odgovor = polaganje.ulaz(s.studentId(), s.uredjajId(), testId, cmd, KlijentIp.iz(req));
        if (s.racunar()) {
            String hes = oznaka.obnovi(req, res);
            try {
                raspored.posleUlaza(s.studentId(), s.uredjajId(), testId, hes);
            } catch (RuntimeException e) {
                log.warn("Smeštanje posle ulaza nije uspelo: test={}, {}", testId, e.getClass().getSimpleName());
            }
        }
        return odgovor;
    }

    @GetMapping("/public/nalog/testovi/{testId}")
    @ResponseStatus(HttpStatus.OK)
    public PolaganjeStudenta stanje(@PathVariable Long testId) {
        StudentAutentikacija s = sesija();
        return polaganje.stanje(s.studentId(), s.uredjajId(), testId);
    }

    @PutMapping(path = "/public/nalog/testovi/{testId}/zadaci/{zadatakId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.OK)
    public Sacuvano sacuvaj(@PathVariable Long testId, @PathVariable Long zadatakId, HttpServletRequest req) {
        StudentAutentikacija s = sesija();
        CuvanjeCmd cmd = procitaj(req);
        return polaganje.sacuvaj(s.studentId(), s.uredjajId(), testId, zadatakId, cmd);
    }

    @PostMapping("/public/nalog/testovi/{testId}/predaj")
    @ResponseStatus(HttpStatus.OK)
    public PolaganjeStudenta predaj(@PathVariable Long testId) {
        StudentAutentikacija s = sesija();
        return polaganje.predaj(s.studentId(), s.uredjajId(), testId);
    }

    @PostMapping("/public/nalog/testovi/{testId}/dogadjaj")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void dogadjaj(@PathVariable Long testId, @RequestBody DogadjajCmd cmd) {
        StudentAutentikacija s = sesija();
        polaganje.dogadjaj(s.studentId(), s.uredjajId(), testId, cmd);
    }

    @GetMapping("/public/nalog/testovi/{testId}/rezultat")
    @ResponseStatus(HttpStatus.OK)
    public RezultatTestaStudenta rezultat(@PathVariable Long testId) {
        return polaganje.rezultat(sesija().studentId(), testId);
    }

    @GetMapping("/public/nalog/predmeti/{id}/testovi")
    @ResponseStatus(HttpStatus.OK)
    public List<RezultatTestaKratko> rezultatiPredmeta(@PathVariable Long id) {
        return polaganje.rezultatiPredmeta(sesija().studentId(), id);
    }

    private CuvanjeCmd procitaj(HttpServletRequest req) {
        if (req.getContentLengthLong() > MAX_TELO) throw new SystemException(PREDUGACKO, HttpStatus.CONTENT_TOO_LARGE);
        byte[] telo;
        try (InputStream in = req.getInputStream()) {
            telo = in.readNBytes(MAX_TELO + 1);
        } catch (IOException e) {
            throw new SystemException("Neispravan format podataka.", HttpStatus.BAD_REQUEST);
        }
        if (telo.length > MAX_TELO) throw new SystemException(PREDUGACKO, HttpStatus.CONTENT_TOO_LARGE);
        try {
            CuvanjeCmd cmd = json.readValue(telo, CuvanjeCmd.class);
            if (cmd == null) throw new SystemException("Neispravan format podataka.", HttpStatus.BAD_REQUEST);
            return cmd;
        } catch (JacksonException e) {
            throw new SystemException("Neispravan format podataka.", HttpStatus.BAD_REQUEST);
        }
    }

    /** STUDENT putanje: lanac je već tražio uređaj, pa je ovo uvek prisutno. */
    private static StudentAutentikacija sesija() {
        return StudentAutentikacija.trenutna().orElseThrow(() -> new SystemException("Potrebna je prijava.", 401));
    }
}
