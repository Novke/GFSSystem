package tri.novica.gfssystem.rest.ispit;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tri.novica.gfssystem.dto.ispit.IspitStudenta;
import tri.novica.gfssystem.dto.ispit.PrijavaNaIspitCmd;
import tri.novica.gfssystem.dto.ispit.UlazIspita;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.security.StudentAutentikacija;
import tri.novica.gfssystem.service.ispit.IspitStudentService;
import tri.novica.gfssystem.service.ispit.IspitZahteviService;

import java.util.List;

/**
 * Ispiti na nalogu studenta (spec zakazivanja ispita 4-6, ugovor 1.4), javno na internetu ({@code /api/public/nalog/ispiti*}),
 * STUDENT u {@code PristupMatrica}; {@code ulaz} sme i sesija računara (RACUNAR). Student se uzima samo iz sesije; odgovor
 * nikad ne nosi grupu testa, tuđa imena ni broj prijavljenih.
 */
@RestController
@RequestMapping("/public/nalog/ispiti")
@RequiredArgsConstructor
public class IspitiPublicRest {

    private final IspitStudentService ispiti;
    private final IspitZahteviService zahtevi;

    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    public List<IspitStudenta> lista() {
        return ispiti.lista(trenutni().studentId());
    }

    /** Prijava ili izmena izbora testova: 404 za ispit koji student ne vidi, 409 posle roka, 400 bez testa. */
    @PutMapping("{id}/prijava")
    @ResponseStatus(HttpStatus.OK)
    public IspitStudenta prijavi(@PathVariable Long id, @RequestBody PrijavaNaIspitCmd cmd) {
        return ispiti.prijavi(trenutni().studentId(), id, cmd);
    }

    @DeleteMapping("{id}/prijava")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void odjavi(@PathVariable Long id) {
        ispiti.odjavi(trenutni().studentId(), id);
    }

    /** Ekran „Tvoja smena je u …”: telo dok student čeka (čitanje pravi zahtev), 204 kad nema šta da čeka. */
    @GetMapping("ulaz")
    public ResponseEntity<UlazIspita> ulaz() {
        return zahtevi.ulaz(trenutni().studentId()).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** STUDENT putanje: lanac je već tražio studenta, pa je ovo uvek prisutno. */
    private static StudentAutentikacija trenutni() {
        return StudentAutentikacija.trenutna().orElseThrow(() -> new SystemException("Potrebna je prijava.", 401));
    }
}
