package tri.novica.gfssystem.service.ucenje;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.dto.ucenje.PosetaCmd;
import tri.novica.gfssystem.entity.ucenje.DogadjajUcenja;
import tri.novica.gfssystem.entity.ucenje.PosetaUcenja;
import tri.novica.gfssystem.entity.ucenje.UredjajUcenja;
import tri.novica.gfssystem.entity.ucenje.VrstaDogadjaja;
import tri.novica.gfssystem.entity.ucenje.VrstaPosete;
import tri.novica.gfssystem.repository.banka.GrupaZadatakaRepository;
import tri.novica.gfssystem.repository.portal.VezbanjeRepository;
import tri.novica.gfssystem.repository.ucenje.DogadjajUcenjaRepository;
import tri.novica.gfssystem.repository.ucenje.PosetaUcenjaRepository;
import tri.novica.gfssystem.repository.uzivo.SlajdRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Prijem sažetka posete ({@code POST /public/nalog/poseta}, spec podataka o učenju 4.2). Sažetak šalje pregledač, pa mu se
 * ne veruje (Review Focus 5): poseta se upisuje samo kad je student taj objekat otvorio u poslednja 24 h (događaj iste vrste
 * i objekta, za vežbanje izvlačenje zadatka tog lista) <b>ili</b> kad već ima posetu iste vrste i objekta čiji je poslednji
 * sažetak ({@code poslednji_signal}) u poslednja 24 h (lanac: stranica ostavljena otvorena ili nastavljena duže od 24 h posle
 * učitavanja ne gubi nove posete, a poseta preko 24 h se ne zamrzava; lanac koji je stajao duže od 24 h je prekinut). Tuđ
 * objekat i dalje ne ostavlja trag: lanac počinje samo od otvaranja. Predmet se uzima iz otvaranja (za vežbanje iz banke),
 * a bez njega iz posete u lancu, nikad iz zahteva; slajdovi koji nisu iz te prezentacije otpadaju, liste imaju najviše {@value #MAX_LISTA} id-jeva, broj slajdova
 * i najdalji slajd nisu veći od stvarnog broja slajdova te prezentacije, ukupno vreme nikad ne prelazi {@value #MAX_UKUPNO}
 * s ni stvarno proteklo vreme od prvog sažetka ({@code pocetak}) uvećano za {@value #TOLERANCIJA} s, a aktivno vreme ne
 * prelazi ukupno. Ponovljen sažetak se spaja ({@code GREATEST} po brojevima, unija lista); red druge vrste ili drugog
 * objekta pod istim id-jem posete se ne dira. Nova poseta se ne upisuje kad student već ima {@value #MAX_NOVIH_NA_SAT}
 * poseta započetih u poslednjih sat vremena (brojano iz tabele); spajanje u postojeću nema granicu. Provera i upis nisu
 * atomski, pa istovremeni zahtevi jednog studenta mogu da pređu granicu za najviše onoliko koliko ih je istovremeno u toku.
 * <p>
 * <b>Nikad ne baca i nikad ne menja odgovor studentu</b> (204 uvek): odbijen sažetak ne upisuje ništa, a greška upisa se samo
 * zapiše kao WARN sa vrstom posete, klasom greške i {@code SQLState} (kao {@link DnevnikUcenja}). Sve teče u jednoj kratkoj
 * transakciji ({@code READ COMMITTED}, rok {@value UpisUcenja#ROK_SEKUNDI} s): red se prvo obezbedi
 * ({@code INSERT ... ON DUPLICATE KEY UPDATE}), pa zaključa ({@code SELECT ... FOR UPDATE}) i spoji, pa dva prva sažetka iste
 * posete u isto vreme daju jedan red, bez deadlock-a i duplikata ključa. Zove se iz kontrolera, van transakcije.
 */
@Slf4j
@Service
public class PoseteUcenja {

    /** Najviše id-jeva u listi i najveći broj slajdova (slajdova u prezentaciji ima najviše 200). */
    static final int MAX_LISTA = 200;
    /** Najduža poseta: 6 h (telefon zaključan preko noći ne daje 14 h čitanja). */
    static final int MAX_UKUPNO = 21_600;
    /** Koliko ukupno vreme sme da prestigne stvarno vreme od prvog sažetka (sažetak ide na 60 s, plus kašnjenje mreže). */
    static final int TOLERANCIJA = 90;
    /** Otvaranje objekta važi za posetu toliko dugo, a lanac poseta toliko posle poslednjeg sažetka. */
    static final Duration OTVARANJE_VAZI = Duration.ofHours(24);
    /** Najviše novih poseta po studentu na sat: student otvori desetine, lažan klijent sa novim id-jem ne puni tabelu. */
    static final int MAX_NOVIH_NA_SAT = 120;
    /** Klizni prozor granice novih poseta. */
    static final Duration PROZOR_NOVIH = Duration.ofHours(1);

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<Long>> LISTA = new TypeReference<>() { };

    private final UcenjeSvojstva svojstva;
    private final PosetaUcenjaRepository posete;
    private final DogadjajUcenjaRepository dogadjaji;
    private final VezbanjeRepository vezbanja;
    private final GrupaZadatakaRepository grupe;
    private final SlajdRepository slajdovi;
    private final TransactionTemplate transakcija;
    private final Clock clock;

    public PoseteUcenja(UcenjeSvojstva svojstva, PosetaUcenjaRepository posete, DogadjajUcenjaRepository dogadjaji,
                        VezbanjeRepository vezbanja, GrupaZadatakaRepository grupe, SlajdRepository slajdovi,
                        PlatformTransactionManager transakcije, Clock clock) {
        this.svojstva = svojstva;
        this.posete = posete;
        this.dogadjaji = dogadjaji;
        this.vezbanja = vezbanja;
        this.grupe = grupe;
        this.slajdovi = slajdovi;
        this.clock = clock;
        this.transakcija = new TransactionTemplate(transakcije);
        this.transakcija.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.transakcija.setTimeout(UpisUcenja.ROK_SEKUNDI);
    }

    /**
     * Prima sažetak posete studenta {@code studentId} (iz sesije) sa uređaja {@code uredjaj} (iz zahteva). Oblik je već
     * proveren ({@code @Valid}); ovde se proverava i odseca sadržaj. Nikad ne baca.
     */
    public void primi(long studentId, UredjajUcenja uredjaj, PosetaCmd cmd) {
        if (!svojstva.belezi() || cmd == null) {
            return;
        }
        try {
            transakcija.executeWithoutResult(s -> upisi(studentId, uredjaj, cmd));
        } catch (RuntimeException e) {
            zapisiGresku(cmd.vrsta(), e);
        }
    }

    private void upisi(long studentId, UredjajUcenja uredjaj, PosetaCmd cmd) {
        LocalDateTime sada = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
        Otvaranje otvaranje = otvaranje(studentId, cmd.vrsta(), cmd.objekatId(), sada.minus(OTVARANJE_VAZI));
        if (otvaranje == null || preGraniceNovih(studentId, cmd.poseta(), sada)) {
            return;
        }
        posete.obezbedi(studentId, cmd.poseta(), cmd.vrsta().name(), cmd.objekatId(), sada);
        PosetaUcenja p = posete.findForUpdate(studentId, cmd.poseta()).orElseThrow();
        if (p.getVrsta() != cmd.vrsta() || !p.getObjekatId().equals(cmd.objekatId())) {
            return;
        }
        if (p.getPredmetId() == null) {
            p.setPredmetId(otvaranje.predmetId());
        }
        if (p.getRezim() == null) {
            p.setRezim(cmd.rezim());
        }
        if (p.getUredjaj() == null) {
            p.setUredjaj(uredjaj);
        }
        p.setPoslednjiSignal(sada);
        spojiVreme(p, cmd, sada);
        if (cmd.vrsta() == VrstaPosete.PREZENTACIJA) {
            spojiSlajdove(p, cmd);
        }
    }

    /**
     * {@code true} kad je {@code poseta} nova (nema red), a student već ima {@value #MAX_NOVIH_NA_SAT} poseta započetih u
     * poslednjih {@link #PROZOR_NOVIH}: takva se ne upisuje. Postojeća poseta prolazi uvek.
     */
    private boolean preGraniceNovih(long studentId, String poseta, LocalDateTime sada) {
        return !posete.existsByStudentIdAndPoseta(studentId, poseta)
                && posete.countByStudentIdAndPocetakAfter(studentId, sada.minus(PROZOR_NOVIH)) >= MAX_NOVIH_NA_SAT;
    }

    /** Predmet otvaranja ({@code null} je dozvoljen); {@code null} umesto zapisa znači da objekat nije otvoren od {@code od}. */
    private record Otvaranje(Long predmetId) {}

    /**
     * Otvaranje od {@code od}, a bez njega lanac: najnovija poseta istog studenta, vrste i objekta sa poslednjim sažetkom od
     * {@code od} (njen predmet). Lanac se traži samo kad otvaranja nema, pa običan sažetak košta jedan upit kao i pre.
     */
    private Otvaranje otvaranje(long studentId, VrstaPosete vrsta, long objekatId, LocalDateTime od) {
        Otvaranje o = otvoreno(studentId, vrsta, objekatId, od);
        if (o != null) {
            return o;
        }
        List<Long> lanac = posete.lanac(studentId, vrsta, objekatId, od, PageRequest.of(0, 1));
        return lanac.isEmpty() ? null : new Otvaranje(lanac.getFirst());
    }

    /**
     * Prezentacija, HTML i rezultat testa: najnoviji događaj iste vrste i objekta istog studenta od {@code od} (njegov
     * predmet); vežbanje: izvlačenje zadatka tog lista od {@code od} (predmet lista u banci).
     */
    private Otvaranje otvoreno(long studentId, VrstaPosete vrsta, long objekatId, LocalDateTime od) {
        VrstaDogadjaja dogadjaj = switch (vrsta) {
            case PREZENTACIJA -> VrstaDogadjaja.PREZENTACIJA;
            case HTML -> VrstaDogadjaja.HTML;
            case REZULTAT_TESTA -> VrstaDogadjaja.REZULTAT_TESTA;
            case VEZBANJE -> null;
        };
        if (dogadjaj == null) {
            return vezbanja.existsByStudentIdAndTemaIdAndIzvucenoGreaterThanEqual(studentId, objekatId, od)
                    ? new Otvaranje(grupe.findPredmetId(objekatId).orElse(null))
                    : null;
        }
        List<DogadjajUcenja> d = dogadjaji.najnoviji(studentId, dogadjaj, objekatId, od, PageRequest.of(0, 1));
        return d.isEmpty() ? null : new Otvaranje(d.getFirst().getPredmetId());
    }

    /**
     * {@code GREATEST} sa sačuvanim, pa granice posle spajanja: ukupno najviše {@value #MAX_UKUPNO} s i najviše stvarno
     * proteklo od početka posete plus {@value #TOLERANCIJA} s; aktivno najviše ukupno. Granica raste sa vremenom, pa nikad
     * ne smanjuje već prihvaćen broj.
     */
    private static void spojiVreme(PosetaUcenja p, PosetaCmd cmd, LocalDateTime sada) {
        long proteklo = Math.max(0, Duration.between(p.getPocetak(), sada).toSeconds());
        int granica = (int) Math.min(MAX_UKUPNO, proteklo + TOLERANCIJA);
        int ukupno = Math.min(Math.max(p.getUkupnoSekundi(), nula(cmd.ukupnoSekundi())), granica);
        int aktivno = Math.min(Math.max(p.getAktivnoSekundi(), nula(cmd.aktivnoSekundi())), ukupno);
        p.setUkupnoSekundi(ukupno);
        p.setAktivnoSekundi(aktivno);
    }

    /**
     * Samo za prezentaciju, jednim upitom (svi slajdovi te prezentacije): liste su unija sačuvanog i novih id-jeva koji su
     * slajdovi baš te prezentacije, bez duplikata, sačuvani prvi, najviše {@value #MAX_LISTA}; brojači su veličine lista.
     * Broj slajdova i najdalji slajd iz sažetka se odsecaju na 0..stvaran broj slajdova (najviše {@value #MAX_LISTA}), pa
     * {@code GREATEST} sa sačuvanim; najdalji je najviše spojen broj slajdova kad je poznat.
     */
    private void spojiSlajdove(PosetaUcenja p, PosetaCmd cmd) {
        Set<Long> slajdoviPrezentacije = new HashSet<>(slajdovi.idsPrezentacije(p.getObjekatId()));
        int granica = Math.min(slajdoviPrezentacije.size(), MAX_LISTA);

        List<Long> vidjeni = unija(citaj(p.getVidjeniSlajdovi()), cmd.vidjeniSlajdovi(), slajdoviPrezentacije);
        List<Long> otkriveni = unija(citaj(p.getOtkriveniTacni()), cmd.otkriveniTacni(), slajdoviPrezentacije);
        p.setVidjeniSlajdovi(JSON.writeValueAsString(vidjeni));
        p.setSlajdovaVidjeno(vidjeni.size());
        p.setOtkriveniTacni(JSON.writeValueAsString(otkriveni));
        p.setTacnihOtkriveno(otkriveni.size());

        Integer ukupno = vece(p.getSlajdovaUkupno(), odseci(cmd.slajdovaUkupno(), granica));
        Integer najdalji = vece(p.getNajdaljiSlajd(), odseci(cmd.najdaljiSlajd(), granica));
        if (najdalji != null && ukupno != null) {
            najdalji = Math.min(najdalji, ukupno);
        }
        p.setSlajdovaUkupno(ukupno);
        p.setNajdaljiSlajd(najdalji);
    }

    private static List<Long> unija(List<Long> sacuvano, Collection<Long> novo, Set<Long> dozvoljeni) {
        Set<Long> sve = new LinkedHashSet<>(sacuvano);
        if (novo != null) {
            for (Long id : novo) {
                if (sve.size() >= MAX_LISTA) break;
                if (dozvoljeni.contains(id)) sve.add(id);
            }
        }
        List<Long> rez = new ArrayList<>(sve);
        return rez.size() > MAX_LISTA ? rez.subList(0, MAX_LISTA) : rez;
    }

    /** Lista iz JSON kolone; MySQL je vraća normalizovanu ({@code [1, 2]}), pa se parsira. */
    private static List<Long> citaj(String json) {
        return json == null ? List.of() : JSON.readValue(json, LISTA);
    }

    private static int nula(Integer n) {
        return n == null ? 0 : n;
    }

    private static Integer odseci(Integer n, int granica) {
        return n == null ? null : Math.min(Math.max(n, 0), granica);
    }

    private static Integer vece(Integer a, Integer b) {
        if (a == null) return b;
        if (b == null) return a;
        return Math.max(a, b);
    }

    /** WARN bez poruke greške (kao {@link DnevnikUcenja}): vrsta posete, klasa greške i {@code SQLState} kad ga ima. */
    private static void zapisiGresku(VrstaPosete vrsta, RuntimeException e) {
        String sqlState = DnevnikUcenja.sqlState(e);
        if (sqlState != null) {
            log.warn("Poseta učenja {} nije upisana: {} (SQLState {})", vrsta, e.getClass().getSimpleName(), sqlState);
        } else {
            log.warn("Poseta učenja {} nije upisana: {}", vrsta, e.getClass().getSimpleName());
        }
    }
}
