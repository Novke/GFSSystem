package tri.novica.gfssystem.service.prijava;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.dto.prijava.StudentJaInfo;
import tri.novica.gfssystem.dto.prijava.UredjajInfo;
import tri.novica.gfssystem.entity.Student;
import tri.novica.gfssystem.entity.prijava.NacinPrijave;
import tri.novica.gfssystem.entity.prijava.StudentskiUredjaj;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.StudentRepository;
import tri.novica.gfssystem.repository.prijava.SpoljniIdentitetRepository;
import tri.novica.gfssystem.repository.prijava.StudentskiUredjajRepository;
import tri.novica.gfssystem.repository.push.PushPretplataRepository;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.service.uzivo.TokenHash;
import tri.novica.gfssystem.utility.TokenGenerator;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Zapamćeni uređaji studenta (spec 2.2, 5.1): posle prijave kodom (ili iz Moodle-a) uređaj dobija kolačić
 * {@code gfs_student} (KOD 365 dana, LTI {@code gfs.nalog.lti-trajanje}, podrazumevano 12 h), a u {@code studentski_uredjaji} ostaje samo SHA-256 tokena. Korišćenje pomera
 * {@code istice} (najviše jednom na 10 minuta). Nalog nema lozinku ni svoje stanje: uređaji vise direktno o studentu.
 * <p>
 * <b>Kratak uređaj</b> (prijava kodom bez kvačice „Zapamti me”, spec prijave na računaru 3; {@link #kratka}): {@code KOD} uređaj
 * čiji {@code istice} nije više od jednog dana posle {@code prviUlaz}. Traje {@code gfs.nalog.kratka-trajanje} (podrazumevano
 * 12 h) od prijave, ne produžava se, a kolačić mu je sesijski ({@link #DO_ZATVARANJA}). Nema nove kolone: pravilo se izvodi iz
 * postojećih, jer običan {@code KOD} uređaj uvek ima {@code istice} bar 365 dana posle {@code prviUlaz}.
 * <p>
 * Log ima samo id-jeve, nikad token.
 */
@Service
@Slf4j
public class StudentskaPrijava {

    /**
     * Trajanje KOD uređaja (studentov telefon) od poslednjeg korišćenja; isto je Max-Age kolačića {@code gfs_student}.
     * LTI uređaj ima kraće trajanje ({@link #trajanje}).
     */
    public static final Duration TRAJANJE = Duration.ofDays(365);
    static final Duration PRODUZENJE_NAJCESCE = Duration.ofMinutes(10);
    /**
     * Trajanje kolačića kratkog uređaja: negativno, pa {@code ResponseCookie} ne piše ni {@code Max-Age} ni {@code Expires}
     * (sesijski kolačić, nestaje kad se pregledač zatvori). Granica je ipak red u bazi, jer Chrome i Edge sa „Nastavi gde si
     * stao” vraćaju i sesijske kolačiće.
     */
    public static final Duration DO_ZATVARANJA = Duration.ofSeconds(-1);
    /**
     * Najduže {@code istice - prviUlaz} kratkog uređaja ({@link #kratka}). Konstanta, a ne podešavanje: promena
     * {@code gfs.nalog.kratka-trajanje} ne sme da prekvalifikuje stare redove.
     */
    static final Duration GRANICA_KRATKE = Duration.ofDays(1);

    private final StudentskiUredjajRepository uredjaji;
    private final PushPretplataRepository pretplate;
    private final StudentRepository studenti;
    private final SpoljniIdentitetRepository identiteti;
    private final TokenGenerator tokenGenerator;
    private final MaskaMejla maska;
    private final Clock clock;
    private final Duration ltiTrajanje;
    private final Duration racunarTrajanje;
    private final Duration kratkaTrajanje;

    /**
     * {@code gfs.nalog.lti-trajanje} (ISO-8601, podrazumevano {@code PT12H}): uređaj iz Moodle-a često stoji na zajedničkom
     * računaru u učionici, pa se posle celog dana rada (klizno od poslednjeg korišćenja) ili jedne noći sam odjavljuje.
     * {@code gfs.nalog.kratka-trajanje} (podrazumevano {@code PT12H}, veće od 0 i najviše 1 dan): kratak KOD uređaj od prijave.
     */
    public StudentskaPrijava(StudentskiUredjajRepository uredjaji, PushPretplataRepository pretplate,
                             StudentRepository studenti, SpoljniIdentitetRepository identiteti,
                             TokenGenerator tokenGenerator, MaskaMejla maska, Clock clock,
                             @Value("${gfs.nalog.lti-trajanje:PT12H}") Duration ltiTrajanje,
                             @Value("${gfs.nalog.racunar-trajanje:PT4H}") Duration racunarTrajanje,
                             @Value("${gfs.nalog.kratka-trajanje:PT12H}") Duration kratkaTrajanje) {
        if (ltiTrajanje.isZero() || ltiTrajanje.isNegative() || ltiTrajanje.compareTo(TRAJANJE) > 0) {
            throw new IllegalStateException("gfs.nalog.lti-trajanje mora biti između 0 i 365 dana");
        }
        if (racunarTrajanje.isZero() || racunarTrajanje.isNegative() || racunarTrajanje.compareTo(Duration.ofDays(1)) > 0) {
            throw new IllegalStateException("gfs.nalog.racunar-trajanje mora biti između 0 i 1 dana");
        }
        if (kratkaTrajanje.isZero() || kratkaTrajanje.isNegative() || kratkaTrajanje.compareTo(GRANICA_KRATKE) > 0) {
            throw new IllegalStateException("gfs.nalog.kratka-trajanje mora biti između 0 i 1 dana");
        }
        this.uredjaji = uredjaji;
        this.pretplate = pretplate;
        this.studenti = studenti;
        this.identiteti = identiteti;
        this.tokenGenerator = tokenGenerator;
        this.maska = maska;
        this.clock = clock;
        this.ltiTrajanje = ltiTrajanje;
        this.racunarTrajanje = racunarTrajanje;
        this.kratkaTrajanje = kratkaTrajanje;
    }

    /**
     * Trajanje uređaja za dati način prijave: i {@code istice} u bazi i Max-Age kolačića. KOD i LTI od poslednjeg
     * korišćenja (klizno), RACUNAR ({@code gfs.nalog.racunar-trajanje}, podrazumevano {@code PT4H}) od prijave, bez produžavanja.
     */
    public Duration trajanje(NacinPrijave nacin) {
        return switch (nacin) {
            case LTI -> ltiTrajanje;
            case RACUNAR -> racunarTrajanje;
            case KOD -> TRAJANJE;
        };
    }

    /**
     * Kratak uređaj: {@code KOD} čiji {@code istice} nije više od jednog dana ({@link #GRANICA_KRATKE}) posle
     * {@code prviUlaz}. LTI i RACUNAR nikad nisu kratki (imaju svoja pravila).
     */
    public static boolean kratka(StudentskiUredjaj u) {
        return u.getNacin() == NacinPrijave.KOD && !u.getIstice().isAfter(u.getPrviUlaz().plus(GRANICA_KRATKE));
    }

    /**
     * Trajanje kolačića {@code gfs_student} za postojeći uređaj (obnova u {@code GfsAutentikacijaFilter}): kratak uređaj
     * {@link #DO_ZATVARANJA} (obnova nikad ne dodaje {@code Max-Age}), ostali {@link #trajanje} svog načina.
     */
    public Duration trajanjeKolacica(StudentskiUredjaj u) {
        return kratka(u) ? DO_ZATVARANJA : trajanje(u.getNacin());
    }

    /** Nov uređaj studenta i kolačić {@code gfs_student} ({@code SameSite=Lax}, {@link #trajanje}, {@code Secure} na HTTPS-u). */
    @Transactional
    public void prijavi(Long studentId, NacinPrijave nacin, HttpServletRequest req, HttpServletResponse res) {
        StudentskiUredjaj u = novUredjaj(studentId, Objects.requireNonNull(nacin), trajanje(nacin), trajanje(nacin), req, res);
        log.info("Prijava studenta, student={}, uredjaj={}, nacin={}", studentId, u.getId(), nacin);
    }

    /**
     * Prijava kodom bez kvačice „Zapamti me” (računar u učionici): {@code KOD} uređaj koji traje
     * {@code gfs.nalog.kratka-trajanje} od prijave i ne produžava se ({@link #kratka}), sa sesijskim kolačićem
     * ({@link #DO_ZATVARANJA}).
     */
    @Transactional
    public void prijaviKratko(Long studentId, HttpServletRequest req, HttpServletResponse res) {
        StudentskiUredjaj u = novUredjaj(studentId, NacinPrijave.KOD, kratkaTrajanje, DO_ZATVARANJA, req, res);
        log.info("Prijava studenta, student={}, uredjaj={}, nacin=KOD, kratka", studentId, u.getId());
    }

    private StudentskiUredjaj novUredjaj(Long studentId, NacinPrijave nacin, Duration trajanjeUredjaja,
                                         Duration trajanjeKolacica, HttpServletRequest req, HttpServletResponse res) {
        Student s = studenti.findById(studentId).orElseThrow(() -> new SystemException("Ne postoji.", 404));
        String token = tokenGenerator.novi();
        LocalDateTime sada = LocalDateTime.now(clock);
        StudentskiUredjaj u = new StudentskiUredjaj();
        u.setStudent(s);
        u.setTokenHes(TokenHash.od(token));
        u.setOpis(OpisUredjaja.iz(req.getHeader(HttpHeaders.USER_AGENT)));
        u.setNacin(nacin);
        u.setPrviUlaz(sada);
        u.setPoslednjiUlaz(sada);
        u.setIstice(sada.plus(trajanjeUredjaja));
        uredjaji.save(u);
        Kolacici.postavi(req, res, Kolacici.STUDENT, token, trajanjeKolacica, "Lax");
        return u;
    }

    /**
     * Važeći uređaj za token iz kolačića (nije opozvan, {@code istice} je u budućnosti). Korišćenje pomera
     * {@code poslednjiUlaz} i {@code istice} najviše jednom na 10 minuta; RACUNAR uređaj (sesija računara traje od prijave,
     * spec online testova 11) i kratak KOD uređaj ({@link #kratka}: 12 h od prijave, spec prijave na računaru 3) samo
     * {@code poslednjiUlaz}.
     */
    @Transactional
    public Optional<StudentskiUredjaj> potvrdi(String token) {
        if (token == null || !TokenGenerator.FORMAT.matcher(token).matches()) {
            return Optional.empty();
        }
        LocalDateTime sada = LocalDateTime.now(clock);
        Optional<StudentskiUredjaj> nadjen = uredjaji.findByTokenHes(TokenHash.od(token))
                .filter(u -> u.getOpozvan() == null && u.getIstice().isAfter(sada));
        nadjen.ifPresent(u -> {
            if (!u.getPoslednjiUlaz().plus(PRODUZENJE_NAJCESCE).isAfter(sada)) {
                u.setPoslednjiUlaz(sada);
                if (u.getNacin() != NacinPrijave.RACUNAR && !kratka(u)) {
                    u.setIstice(sada.plus(trajanje(u.getNacin())));
                }
                uredjaji.save(u);
            }
        });
        return nadjen;
    }

    /** Odjava uređaja po tokenu; nepoznat token se ćutke preskače. */
    @Transactional
    public void odjavi(String token) {
        if (token == null || token.isEmpty()) {
            return;
        }
        uredjaji.findByTokenHes(TokenHash.od(token)).ifPresent(this::opozovi);
    }

    /** Odjava uređaja po id-ju (uređaj prijavljenog zahteva, ne zavisi od toga koji je kolačić stigao prvi). */
    @Transactional
    public void odjaviUredjaj(Long uredjajId) {
        if (uredjajId != null) {
            uredjaji.findById(uredjajId).ifPresent(this::opozovi);
        }
    }

    /**
     * Opoziva sve uređaje studenta; vraća koliko ih je do tada važilo. Bulk update ne osvežava već učitane entitete, pa
     * se posle njega ovde ništa ne čita iz memorije.
     */
    @Transactional
    public int odjaviSve(Long studentId) {
        LocalDateTime sada = LocalDateTime.now(clock);
        int vazecih = uredjaji.findAllByStudentIdAndOpozvanIsNullAndIsticeAfter(studentId, sada).size();
        uredjaji.opozoviSve(studentId, sada);
        pretplate.obrisiZaOpozvaneUredjaje(studentId);
        log.info("Odjava svih uređaja studenta, student={}, odjavljeno={}", studentId, vazecih);
        return vazecih;
    }

    /**
     * Važeći uređaji studenta, najskorije korišćen prvi; {@code trenutni} je uređaj sa id-jem {@code trenutniId}. Svaki nosi
     * {@code kratka} ({@link #kratka}) i {@code istice}; isti spisak vidi i nastavnik na kartonu ({@code StudentNalogServis}).
     */
    @Transactional(readOnly = true)
    public List<UredjajInfo> uredjaji(Long studentId, Long trenutniId) {
        return uredjaji.findAllByStudentIdAndOpozvanIsNullAndIsticeAfter(studentId, LocalDateTime.now(clock)).stream()
                .sorted(Comparator.comparing(StudentskiUredjaj::getPoslednjiUlaz).reversed()
                        .thenComparing(StudentskiUredjaj::getId, Comparator.reverseOrder()))
                .map(u -> new UredjajInfo(u.getId(), u.getOpis(), u.getNacin(), u.getPrviUlaz(), u.getPoslednjiUlaz(),
                        u.getId().equals(trenutniId), kratka(u), u.getIstice()))
                .toList();
    }

    /**
     * Nalog prijavljenog studenta za {@code GET /public/nalog/ja}: mejl samo kao maska. Trenutni uređaj se čita jednom; iz
     * njega su {@code nacin} i {@code kratkaSesija} ({@link #kratka}).
     */
    @Transactional(readOnly = true)
    public StudentJaInfo ja(Long studentId, Long trenutniUredjajId) {
        Student s = studenti.findById(studentId).orElseThrow(() -> new SystemException("Potrebna je prijava.", 401));
        Optional<StudentskiUredjaj> trenutni = trenutniUredjajId == null ? Optional.empty()
                : uredjaji.findById(trenutniUredjajId);
        NacinPrijave nacin = trenutni.map(StudentskiUredjaj::getNacin).orElse(null);
        boolean kratkaSesija = trenutni.map(StudentskaPrijava::kratka).orElse(false);
        return new StudentJaInfo(s.getIndeks(), s.getIme(), s.getPrezime(), maska.maska(s.getEmail()),
                uredjaji(studentId, trenutniUredjajId), !identiteti.findAllByStudentId(studentId).isEmpty(), s.getGodina(),
                s.getGrupa() == null ? null : s.getGrupa().getNaziv(),
                s.getGrupa() == null ? null : s.getGrupa().getGodinaUpisa(),
                s.getGrupa() == null ? null : s.getGrupa().getWaLink(), nacin, kratkaSesija);
    }

    private void opozovi(StudentskiUredjaj u) {
        if (u.getOpozvan() == null) {
            u.setOpozvan(LocalDateTime.now(clock));
            uredjaji.save(u);
            pretplate.obrisiZaUredjaj(u.getId());
            log.info("Uređaj studenta opozvan, uredjaj={}", u.getId());
        }
    }
}
