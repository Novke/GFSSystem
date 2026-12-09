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

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Jedini put upisa u dnevnik učenja ({@code dogadjaji_ucenja}, spec podataka o učenju 4.1 i 5). Pozivalac javi samo vrstu,
 * objekat i (za dodir obaveštenja) kratku oznaku; student i uređaj dolaze iz sesije ({@link StudentAutentikacija}) i
 * zahteva ({@link RequestContextHolder}), predmet se izvodi iz objekta, vreme iz {@code Clock}-a (odsečeno na milisekunde,
 * jer MySQL {@code datetime(3)} višak zaokružuje).
 * <p>
 * <b>Upis nikad ne ruši ni ne menja odgovor studentu:</b> bez studenta (anoniman zahtev, nastavnik, MCP) i sa
 * {@code gfs.ucenje.belezi=false} ne radi ništa; svaka greška se samo zapiše kao WARN sa vrstom i klasom greške (nikad id
 * ni ime studenta) i {@link #zabelezi} se vraća normalno. Zove se <b>posle uspešnog posla</b>, najbolje iz REST sloja kad
 * je servis već vratio rezultat (van njegove transakcije: jedna veza iz pula, ništa ne čeka). Pozvan unutar transakcije,
 * upis čeka njen commit ({@link TransactionSynchronization#afterCommit()}) i izostaje ako se ona vrati, pa nema događaja za
 * posao koji nije uspeo, a upis ne čeka redove koje pozivalac drži zaključanim. Sam upis je {@link UpisUcenja}
 * ({@code REQUIRES_NEW}, kratak rok).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DnevnikUcenja {

    /** Dozvoljena oznaka pre čišćenja: samo mala slova, cifre, {@code _} i {@code -}, najviše 40 znakova (kolona varchar(40)). */
    private static final Pattern OZNAKA = Pattern.compile("^[a-z0-9_-]{1,40}$");

    private final UcenjeSvojstva svojstva;
    private final UpisUcenja upis;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    /**
     * Beleži događaj trenutnog studenta. {@code objekatId} zavisi od vrste ({@link VrstaDogadjaja}); {@code detalj} prolazi
     * kroz {@link #ocistiDetalj}. Nikad ne baca.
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

    private static void zapisiGresku(VrstaDogadjaja vrsta, RuntimeException e) {
        log.warn("Događaj učenja {} nije upisan: {}: {}", vrsta, e.getClass().getSimpleName(), e.getMessage());
    }

    private static HttpServletRequest trenutniZahtev() {
        RequestAttributes a = RequestContextHolder.getRequestAttributes();
        return a instanceof ServletRequestAttributes s ? s.getRequest() : null;
    }
}
