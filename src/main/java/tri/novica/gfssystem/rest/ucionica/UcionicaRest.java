package tri.novica.gfssystem.rest.ucionica;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tri.novica.gfssystem.advice.ApiException;
import tri.novica.gfssystem.dto.ucionica.RacunarInfo;
import tri.novica.gfssystem.dto.ucionica.UcionicaCmd;
import tri.novica.gfssystem.dto.ucionica.UcionicaInfo;
import tri.novica.gfssystem.service.ucionica.UcionicaService;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Učionice i računari (spec učionica 7.2; ADMIN, ništa pod {@code /public/**}). {@code PUT} je cela zamena naziva i veličine.
 * Zastoj, isteklo čekanje na ključ i kršenje jedinstvenog ključa koje stigne iz servisa su 409 {@value #ZAUZETO}, samo u ovom
 * kontroleru; globalni {@code ApiExceptionHandler} se ne menja.
 */
@RestController
@RequestMapping(path = "/ucionice", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
@Slf4j
public class UcionicaRest {

    public static final String ZAUZETO = "Učionica se upravo menja; pokušaj ponovo.";

    private final UcionicaService ucionicaService;

    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    public List<UcionicaInfo> spisak() {
        return ucionicaService.spisak();
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public UcionicaInfo napravi(@RequestBody UcionicaCmd cmd) {
        return ucionicaService.napravi(cmd);
    }

    @PutMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.OK)
    public UcionicaInfo izmeni(@PathVariable Long id, @RequestBody UcionicaCmd cmd) {
        return ucionicaService.izmeni(id, cmd);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void obrisi(@PathVariable Long id) {
        ucionicaService.obrisi(id);
    }

    @GetMapping("/{id}/racunari")
    @ResponseStatus(HttpStatus.OK)
    public List<RacunarInfo> racunari(@PathVariable Long id) {
        return ucionicaService.racunari(id);
    }

    /** „Zaboravi računar”. */
    @DeleteMapping("/{id}/racunari/{rid}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void zaboravi(@PathVariable Long id, @PathVariable Long rid) {
        ucionicaService.zaboravi(id, rid);
    }

    /** Greške baze pri zaključavanju i upisu (MySQL 1205, 1213, 1062): 409, sledeće osvežavanje pokaže pravo stanje. U log samo klasa. */
    @ExceptionHandler({PessimisticLockingFailureException.class, jakarta.persistence.PessimisticLockException.class,
            jakarta.persistence.LockTimeoutException.class, DuplicateKeyException.class})
    ResponseEntity<ApiException> zauzeto(Exception e) {
        log.info("Učionica zauzeta: {}", e.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiException(ZAUZETO, LocalDateTime.now()));
    }
}
