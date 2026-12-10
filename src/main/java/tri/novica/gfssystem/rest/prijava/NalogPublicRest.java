package tri.novica.gfssystem.rest.prijava;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tri.novica.gfssystem.dto.prijava.KodCmd;
import tri.novica.gfssystem.dto.prijava.KodOdgovor;
import tri.novica.gfssystem.dto.prijava.NalogStanjeInfo;
import tri.novica.gfssystem.dto.prijava.PomocCmd;
import tri.novica.gfssystem.dto.prijava.PrijavaKodomCmd;
import tri.novica.gfssystem.dto.prijava.StudentJaInfo;
import tri.novica.gfssystem.dto.test.online.TestUTokuInfo;
import tri.novica.gfssystem.entity.prijava.NacinPrijave;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.security.NastavnikAutentikacija;
import tri.novica.gfssystem.security.StudentAutentikacija;
import tri.novica.gfssystem.service.prijava.KodServis;
import tri.novica.gfssystem.service.prijava.ObavestenjeServis;
import tri.novica.gfssystem.service.prijava.StudentskaPrijava;
import tri.novica.gfssystem.service.test.TestUTokuServis;
import tri.novica.gfssystem.utility.KlijentIp;

import java.util.Map;

/**
 * Studentski nalog bez lozinke (spec 5.1), javno na internetu ({@code /api/public/nalog/*}): {@code kod}, {@code prijava},
 * {@code stanje} i {@code test-u-toku} su ANONIMNO, {@code ja}, {@code odjava} i {@code odjava-svuda} traže studentski
 * kolačić (STUDENT u {@code PristupMatrica}, lanac vraća 401 bez njega). Ništa nastavničko ovde. Telo {@code kod},
 * {@code prijava} i {@code pomoc} nosi indeks ({@code GD5}) i godinu upisa; student se traži tačno po tom paru
 * ({@code KodServis}).
 */
@RestController
@RequestMapping("/public/nalog")
@RequiredArgsConstructor
public class NalogPublicRest {

    private final KodServis kodovi;
    private final StudentskaPrijava prijava;
    private final ObavestenjeServis obavestenja;
    private final TestUTokuServis testUToku;

    static final String ODJAVI_SE_KAO_NASTAVNIK = "Odjavi se kao nastavnik.";

    /**
     * Uvek isti odgovor, i za indeks koji ne postoji (429 i 503 su isti za sve indekse). 409 {@value #ODJAVI_SE_KAO_NASTAVNIK}
     * kad zahtev nosi važeću nastavničku sesiju.
     */
    @PostMapping("kod")
    @ResponseStatus(HttpStatus.OK)
    public KodOdgovor kod(@Valid @RequestBody KodCmd cmd, HttpServletRequest req) {
        nijeNastavnik();
        return kodovi.posalji(cmd.indeks(), cmd.godina(), KlijentIp.iz(req));
    }

    /**
     * Tačan kod: nov uređaj i kolačić {@code gfs_student}; uređaj kojim je ovaj pregledač već bio prijavljen se odjavljuje.
     * Vrsta uređaja samo po telu, nikad po User-Agent-u (spec prijave na računaru 4.1): {@code racunar: true} = RACUNAR
     * (4 h, ima prednost), inače {@code zapamti: false} = kratak KOD (12 h od prijave, sesijski kolačić), inače KOD od
     * 365 dana. 409 {@value #ODJAVI_SE_KAO_NASTAVNIK} kad zahtev nosi važeću nastavničku sesiju.
     */
    @PostMapping("prijava")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void prijava(@Valid @RequestBody PrijavaKodomCmd cmd, HttpServletRequest req, HttpServletResponse res) {
        nijeNastavnik();
        Long studentId = kodovi.proveri(cmd.indeks(), cmd.godina(), cmd.kod(), KlijentIp.iz(req));
        StudentAutentikacija.trenutna().ifPresent(s -> prijava.odjaviUredjaj(s.uredjajId()));
        if (Boolean.TRUE.equals(cmd.racunar())) {
            prijava.prijavi(studentId, NacinPrijave.RACUNAR, req, res);
        } else if (Boolean.FALSE.equals(cmd.zapamti())) {
            prijava.prijaviKratko(studentId, req, res);
        } else {
            prijava.prijavi(studentId, NacinPrijave.KOD, req, res);
        }
    }

    /**
     * "Ne stiže mi kod": uvek isti odgovor, i za indeks koji ne postoji i za studenta bez mejla (429 samo preko 10/h po
     * IP-u). Kolačić {@code gfs_student} (svi istoimeni, najviše 5) služi samo nastavniku da vidi da li je uređaj poznat.
     */
    @PostMapping("pomoc")
    @ResponseStatus(HttpStatus.OK)
    public Map<String, String> pomoc(@Valid @RequestBody PomocCmd cmd, HttpServletRequest req) {
        obavestenja.neStizeKod(cmd.indeks(), cmd.godina(), KlijentIp.iz(req), Kolacici.procitajSve(req, Kolacici.STUDENT));
        return Map.of("poruka", "Javili smo nastavniku.");
    }

    /** Prijavljen student i važeća nastavnička sesija ovog pregledača ({@link NalogStanjeInfo}); bez sesije oba {@code false}. */
    @GetMapping("stanje")
    @ResponseStatus(HttpStatus.OK)
    public NalogStanjeInfo stanje() {
        return new NalogStanjeInfo(StudentAutentikacija.trenutna().isPresent(),
                NastavnikAutentikacija.trenutna().isPresent());
    }

    /**
     * Da li je negde u toku online test samo na računaru (spec prijave na računaru 4.2): uvek 200, telo tačno
     * {@code {"naRacunaru": true|false}}, {@code Cache-Control: no-store}. ANONIMNO, i na listi RACUNAR (računar u učionici
     * na {@code /prijava}). Kartica ga pita na 30 s, pa {@code GfsAutentikacijaFilter} ovde ne čita kolačiće
     * ({@code BEZ_IDENTITETA}): sesija studenta ili nastavnika se ne potvrđuje ni produžava, odgovor nema {@code Set-Cookie}.
     * Keš od 10 s je u {@link TestUTokuServis}.
     */
    @GetMapping("test-u-toku")
    public ResponseEntity<TestUTokuInfo> testUToku() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(testUToku.stanje());
    }

    @GetMapping("ja")
    @ResponseStatus(HttpStatus.OK)
    public StudentJaInfo ja() {
        StudentAutentikacija s = trenutni();
        return prijava.ja(s.studentId(), s.uredjajId());
    }

    @PostMapping("odjava")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void odjava(HttpServletRequest req, HttpServletResponse res) {
        prijava.odjaviUredjaj(trenutni().uredjajId());
        Kolacici.obrisi(req, res, Kolacici.STUDENT);
    }

    /** Odjava svih uređaja studenta, i ovog. */
    @PostMapping("odjava-svuda")
    @ResponseStatus(HttpStatus.OK)
    public Map<String, Integer> odjavaSvuda(HttpServletRequest req, HttpServletResponse res) {
        int n = prijava.odjaviSve(trenutni().studentId());
        Kolacici.obrisi(req, res, Kolacici.STUDENT);
        return Map.of("odjavljeno", n);
    }

    /**
     * Zahtev sa važećom nastavničkom sesijom ne može da postane studentski: nastavnik ima prednost u
     * {@code GfsAutentikacijaFilter}, pa bi prijava vratila 204 a {@code /ja} odmah 403 (ekran bi se vrteo u krug).
     * Odbija se pre bilo kog troška (kod se ne šalje, pokušaj se ne broji).
     */
    private static void nijeNastavnik() {
        if (NastavnikAutentikacija.trenutna().isPresent()) {
            throw new SystemException(ODJAVI_SE_KAO_NASTAVNIK, 409);
        }
    }

    /** STUDENT putanje: lanac je već tražio uređaj, pa je ovo uvek prisutno. */
    private static StudentAutentikacija trenutni() {
        return StudentAutentikacija.trenutna().orElseThrow(() -> new SystemException("Potrebna je prijava.", 401));
    }
}
