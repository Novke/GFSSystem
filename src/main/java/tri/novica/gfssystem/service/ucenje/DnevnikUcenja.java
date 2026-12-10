package tri.novica.gfssystem.service.ucenje;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tri.novica.gfssystem.entity.ucenje.DogadjajUcenja;
import tri.novica.gfssystem.entity.ucenje.VrstaDogadjaja;
import tri.novica.gfssystem.security.StudentAutentikacija;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Jedini put upisa u dnevnik učenja ({@code dogadjaji_ucenja}, spec podataka o učenju 4.1 i 5). Pozivalac javi samo vrstu,
 * objekat i (za dodir obaveštenja) kratku oznaku; student i uređaj dolaze iz sesije ({@link StudentAutentikacija}) i
 * zahteva ({@link RequestContextHolder}), predmet se izvodi iz objekta, vreme iz {@code Clock}-a (odsečeno na milisekunde,
 * jer MySQL {@code datetime(3)} višak zaokružuje).
 * <p>
 * <b>Upis nikad ne ruši ni ne menja odgovor studentu:</b> bez studenta (anoniman zahtev, nastavnik, MCP) i sa
 * {@code gfs.ucenje.belezi=false} ne radi ništa; svaka greška se samo zapiše kao WARN sa vrstom događaja, klasom greške i,
 * za SQL grešku, {@code SQLState} najdubljeg uzroka (nikad poruka greške, pa ni id ni ime studenta) i {@link #zabelezi} se
 * vraća normalno. Sam upis je {@link UpisUcenja} ({@code REQUIRES_NEW}, rok {@value UpisUcenja#ROK_SEKUNDI} s).
 * <p>
 * <b>Jedini podržan način poziva: iz kontrolera (ili presretača), posle uspešnog povratka servisa, van svake
 * transakcije.</b> Tada upis uzima jednu vezu iz pula, kratko. Pozvan unutar transakcije, pozivalac i dalje drži svoju vezu
 * dok {@code REQUIRES_NEW} uzima drugu (Hikari: 10 veza, {@code connection-timeout} 30 s): pod opterećenjem svaki zahtev
 * drži jednu i čeka drugu, pa svi stoje do 30 s. Grana za transakciju (upis tek u
 * {@link TransactionSynchronization#afterCommit()}, izostaje kad se transakcija vrati, ne čeka redove koje pozivalac drži
 * zaključanim) postoji samo kao zaštita od greške pozivaoca, nije podržan način rada.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DnevnikUcenja {

    /** Dozvoljena oznaka pre čišćenja: samo mala slova, cifre, {@code _} i {@code -}, najviše 40 znakova (kolona varchar(40)). */
    private static final Pattern OZNAKA = Pattern.compile("^[a-z0-9_-]{1,40}$");

    /** Vrste koje javlja front ({@code POST /public/nalog/dogadjaj}): server ih ne vidi sam, sve ostale beleži sam. */
    public static final Set<VrstaDogadjaja> SA_FRONTA = Collections.unmodifiableSet(
            EnumSet.of(VrstaDogadjaja.APLIKACIJA_INSTALIRANA, VrstaDogadjaja.APLIKACIJA, VrstaDogadjaja.OBAVESTENJE_DODIR));

    /** Najviše redova sa fronta po studentu na sat: aplikacija ih šalje nekoliko na dan, lažan klijent ne puni tabelu. */
    static final int MAX_SA_FRONTA_NA_SAT = 60;
    /** Klizni prozor granice redova sa fronta. */
    static final Duration PROZOR_SA_FRONTA = Duration.ofHours(1);

    private static final String BROJ_SA_FRONTA = "SELECT COUNT(*) FROM dogadjaji_ucenja WHERE student_id = ? AND vreme > ? "
            + "AND vrsta IN (" + SA_FRONTA.stream().map(v -> "'" + v.name() + "'").collect(Collectors.joining(", ")) + ")";

    private final UcenjeSvojstva svojstva;
    private final UpisUcenja upis;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    /**
     * Beleži događaj trenutnog studenta. {@code objekatId} zavisi od vrste ({@link VrstaDogadjaja}); {@code detalj} prolazi
     * kroz {@link #ocistiDetalj}. Nikad ne baca. Zovi ga iz kontrolera posle uspešnog povratka servisa, van transakcije
     * (vidi opis klase: poziv iz transakcije drži dve veze iz pula).
     */
    public void zabelezi(VrstaDogadjaja vrsta, Long objekatId, String detalj) {
        if (!svojstva.belezi()) {
            return;
        }
        try {
            Optional<StudentAutentikacija> student = StudentAutentikacija.trenutna();
            if (student.isEmpty()) {
                return;
            }
            DogadjajUcenja d = new DogadjajUcenja();
            d.setStudentId(student.get().studentId());
            d.setVreme(LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS));
            d.setVrsta(Objects.requireNonNull(vrsta, "vrsta"));
            d.setObjekatId(objekatId);
            d.setPredmetId(predmetObjekta(vrsta, objekatId));
            d.setDetalj(ocistiDetalj(detalj));
            d.setUredjaj(UredjajIzZahteva.odredi(trenutniZahtev(), student.get()));
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        upisiBezGreske(d);
                    }
                });
            } else {
                upisiBezGreske(d);
            }
        } catch (RuntimeException e) {
            zapisiGresku(vrsta, e);
        }
    }

    /**
     * Događaj koji javlja front ({@code POST /public/nalog/dogadjaj}): samo {@link #SA_FRONTA} (druge vrste ne radi ništa),
     * bez objekta, a {@code detalj} (vrsta reda zvona ili {@code proba} malim slovima) samo za {@link VrstaDogadjaja#OBAVESTENJE_DODIR}. Kad
     * student već ima {@value #MAX_SA_FRONTA_NA_SAT} takvih redova u poslednjih {@link #PROZOR_SA_FRONTA} (brojano iz tabele,
     * indeks {@code (student_id, vreme)}), ništa se ne upisuje. Provera i upis nisu atomski: istovremeni zahtevi jednog
     * studenta mogu da pređu granicu za najviše onoliko koliko ih je istovremeno u toku. Nikad ne baca, isti uslovi poziva
     * kao {@link #zabelezi}.
     */
    public void zabeleziSaFronta(VrstaDogadjaja vrsta, String detalj) {
        if (!svojstva.belezi() || vrsta == null || !SA_FRONTA.contains(vrsta)) {
            return;
        }
        try {
            Optional<StudentAutentikacija> student = StudentAutentikacija.trenutna();
            if (student.isEmpty()) {
                return;
            }
            LocalDateTime od = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS).minus(PROZOR_SA_FRONTA);
            Long broj = jdbc.queryForObject(BROJ_SA_FRONTA, Long.class, student.get().studentId(), od);
            if (broj != null && broj >= MAX_SA_FRONTA_NA_SAT) {
                return;
            }
        } catch (RuntimeException e) {
            zapisiGresku(vrsta, e);
            return;
        }
        zabelezi(vrsta, null, vrsta == VrstaDogadjaja.OBAVESTENJE_DODIR ? detalj : null);
    }

    /**
     * Predmet objekta događaja, jedan nativni upit po vrsti: predmet, moji zadaci i ocena nose sam predmet; prezentacija
     * {@code prezentacije.predmet_id}; fajl, fajl mejlom, fajl sa koda i HTML preko {@code fajlovi_prezentacije}; rezultat
     * testa {@code testovi.predmet_id}; ostale vrste i nepostojeći objekat {@code null}. Upit ide kroz {@link JdbcTemplate},
     * pa njegova greška ne obeležava transakciju pozivaoca za vraćanje (nema transakcionog proxy-ja između).
     */
    Long predmetObjekta(VrstaDogadjaja vrsta, Long objekatId) {
        if (vrsta == null || objekatId == null) {
            return null;
        }
        return switch (vrsta) {
            case PREDMET, MOJI_ZADACI, OCENA -> objekatId;
            case PREZENTACIJA -> jedan("SELECT predmet_id FROM prezentacije WHERE id = ?", objekatId);
            case FAJL, FAJL_MEJL, FAJL_KOD, HTML -> jedan("""
                    SELECT p.predmet_id FROM fajlovi_prezentacije f JOIN prezentacije p ON p.id = f.prezentacija_id
                    WHERE f.id = ?""", objekatId);
            case REZULTAT_TESTA -> jedan("SELECT predmet_id FROM testovi WHERE id = ?", objekatId);
            case NALOG, PUSH_UKLJUCEN, PUSH_ISKLJUCEN, APLIKACIJA_INSTALIRANA, APLIKACIJA, OBAVESTENJE_DODIR -> null;
        };
    }

    /**
     * Kratka oznaka za {@code detalj}, nikad slobodan tekst: ulaz sme imati samo {@code [a-z0-9_-]} i najviše 40 znakova,
     * inače {@code null}. Cifre se odbacuju, pa i crtice na krajevima, jer oznaka push obaveštenja nosi id ili datum
     * ({@code otkazan-123} -> {@code otkazan}, {@code cas-17-2026-12-10} -> {@code cas}); ako ništa ne ostane, {@code null}.
     */
    public static String ocistiDetalj(String detalj) {
        if (detalj == null || !OZNAKA.matcher(detalj).matches()) {
            return null;
        }
        String bezCifara = detalj.replaceAll("[0-9]", "").replaceAll("^-+|-+$", "");
        return bezCifara.isEmpty() ? null : bezCifara;
    }

    private Long jedan(String sql, Long id) {
        return jdbc.query(sql, rs -> rs.next() ? rs.getObject(1, Long.class) : null, id);
    }

    private void upisiBezGreske(DogadjajUcenja d) {
        try {
            upis.upisi(d);
        } catch (RuntimeException e) {
            zapisiGresku(d.getVrsta(), e);
        }
    }

    /**
     * WARN bez ijedne poruke greške (poruka može nositi vrednosti): samo vrsta, klasa greške i, kad u lancu uzroka ima
     * {@link SQLException} sa stanjem, {@code SQLState} najdubljeg takvog uzroka.
     */
    private static void zapisiGresku(VrstaDogadjaja vrsta, RuntimeException e) {
        String sqlState = sqlState(e);
        if (sqlState != null) {
            log.warn("Događaj učenja {} nije upisan: {} (SQLState {})", vrsta, e.getClass().getSimpleName(), sqlState);
        } else {
            log.warn("Događaj učenja {} nije upisan: {}", vrsta, e.getClass().getSimpleName());
        }
    }

    /** {@code SQLState} najdubljeg {@link SQLException} sa stanjem u lancu uzroka; {@code null} kad takvog nema. */
    static String sqlState(Throwable e) {
        String stanje = null;
        Set<Throwable> vidjeni = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable t = e; t != null && vidjeni.add(t); t = t.getCause()) {
            if (t instanceof SQLException s && s.getSQLState() != null) {
                stanje = s.getSQLState();
            }
        }
        return stanje;
    }

    private static HttpServletRequest trenutniZahtev() {
        RequestAttributes a = RequestContextHolder.getRequestAttributes();
        return a instanceof ServletRequestAttributes s ? s.getRequest() : null;
    }
}
