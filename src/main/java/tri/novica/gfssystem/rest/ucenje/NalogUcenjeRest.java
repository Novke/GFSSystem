package tri.novica.gfssystem.rest.ucenje;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tri.novica.gfssystem.advice.ApiException;
import tri.novica.gfssystem.dto.ucenje.DogadjajCmd;
import tri.novica.gfssystem.dto.ucenje.PosetaCmd;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.security.StudentAutentikacija;
import tri.novica.gfssystem.service.ucenje.DnevnikUcenja;
import tri.novica.gfssystem.service.ucenje.PoseteUcenja;
import tri.novica.gfssystem.service.ucenje.UredjajIzZahteva;

import java.time.LocalDateTime;

/**
 * Podaci o učenju koje javlja front (spec podataka o učenju 4.1 i 4.2), javno pod {@code /api/public/nalog/...}: obe putanje
 * su STUDENT u {@code PristupMatrica} (nastavnik 403, sesija računara u učionici 403 jer nisu na listi RACUNAR). Student i
 * uređaj dolaze samo iz sesije i zahteva. Odgovor je uvek 204, osim za neispravan oblik tela (400 {@value #NEISPRAVNO}, ista
 * poruka za loš JSON, nepoznatu vrstu i prekršeno ograničenje, bez vrednosti u logu); sadržaj koji ne prolazi proveru
 * ({@link PoseteUcenja}) se samo ne upiše.
 */
@Slf4j
@RestController
@RequestMapping("/public/nalog")
@RequiredArgsConstructor
public class NalogUcenjeRest {

    static final String NEISPRAVNO = "Neispravan zahtev.";

    private final DnevnikUcenja dnevnik;
    private final PoseteUcenja posete;

    /**
     * Vrsta van {@link DnevnikUcenja#SA_FRONTA} je 400 (front ne sme upisati ono što beleži server). {@code detalj} je vrsta
     * reda zvona studenta malim slovima (service worker šalje {@code data.vrsta.toLowerCase()}, npr. {@code otkazan_cas}) i
     * čuva se samo za dodir obaveštenja, očišćen u {@link DnevnikUcenja#ocistiDetalj}. Preko granice redova sa fronta po satu
     * odgovor je i dalje 204, bez upisa ({@link DnevnikUcenja#zabeleziSaFronta}).
     */
    @PostMapping("dogadjaj")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void dogadjaj(@Valid @RequestBody DogadjajCmd cmd) {
        student();
        if (!DnevnikUcenja.SA_FRONTA.contains(cmd.vrsta())) {
            throw new SystemException(NEISPRAVNO, 400);
        }
        dnevnik.zabeleziSaFronta(cmd.vrsta(), cmd.detalj());
    }

    @PostMapping("poseta")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void poseta(@Valid @RequestBody PosetaCmd cmd, HttpServletRequest zahtev) {
        StudentAutentikacija s = student();
        posete.primi(s.studentId(), UredjajIzZahteva.odredi(zahtev, s), cmd);
    }

    /**
     * Loš JSON, nepoznata vrednost enuma, broj van opsega i prekršeno ograničenje daju istu poruku; u log ide samo klasa
     * greške (odbijene vrednosti ne).
     */
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiException neispravno(Exception e) {
        log.info("Neispravan zahtev učenja: {}", e.getClass().getSimpleName());
        return new ApiException(NEISPRAVNO, LocalDateTime.now());
    }

    /** STUDENT putanje: lanac je već tražio studentsku sesiju, pa je ovo uvek prisutno. */
    private static StudentAutentikacija student() {
        return StudentAutentikacija.trenutna().orElseThrow(() -> new SystemException("Potrebna je prijava.", 401));
    }
}
