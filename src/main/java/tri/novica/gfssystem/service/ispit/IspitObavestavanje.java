package tri.novica.gfssystem.service.ispit;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.entity.push.VrstaStudentskogObavestenja;
import tri.novica.gfssystem.service.mejl.MejlPoruka;
import tri.novica.gfssystem.service.mejl.MejlPoruke;
import tri.novica.gfssystem.service.mejl.MejlPosleCommita;
import tri.novica.gfssystem.service.mejl.MejlServis;
import tri.novica.gfssystem.service.portal.PodesavanjaStudentaServis.Prekidac;
import tri.novica.gfssystem.service.push.PushTekstovi;
import tri.novica.gfssystem.service.push.StudentskaObavestenja;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Obaveštavanje studenata o ispitu (plan 1.2, „Obaveštavanje studenata”) u dva koraka:
 * <ol>
 *   <li>{@link #upisi} u transakciji izmene: red zvona po studentu (ključ {@code ISPIT_<VRSTA>:<ispitId>:<n>}, {@code n} =
 *       najveći postojeći broj za taj ispit + 1, čita se pod zaključanim redom ispita, pa svaka nova vest pravi nov red);</li>
 *   <li>{@link #posalji} posle commit-a, van transakcije: push po prekidaču {@code PUSH_ISPITI} i, kad je traženo, mejl jedan po
 *       adresi kroz {@code mejlStudentimaIzvrsilac} (ne zavisi od „javi mi kad je čas otkazan”).</li>
 * </ol>
 * Log: vrsta, id ispita i brojevi, nikad adresa ni ime.
 */
@Component
@Slf4j
public class IspitObavestavanje {

    static final Duration TTL = Duration.ofHours(24);

    /** Jedan primalac sa svojim sadržajem (smena se razlikuje po studentu); {@code ime} je za pozdrav ({@code vokativIliIme}). */
    public record Primalac(Long studentId, String ime, String email, PorukaIspita poruka) {}

    /** Šta se šalje posle commit-a: ključ zvona i primaoci. */
    public record Slanje(String kljuc, VrstaStudentskogObavestenja vrsta, long ispitId, List<Primalac> primaoci) {
        public static Slanje nista() {
            return new Slanje(null, null, 0, List.of());
        }
    }

    /** Brojevi mejlova za nastavnika; oba {@code null} kad mejl nije slat. */
    public record Ishod(Integer obavesteno, Integer neposlato) {
        public static final Ishod BEZ_MEJLA = new Ishod(null, null);

        public Ishod plus(Ishod o) {
            if (obavesteno == null) return o;
            if (o.obavesteno == null) return this;
            return new Ishod(obavesteno + o.obavesteno, neposlato + o.neposlato);
        }
    }

    private final StudentskaObavestenja obavestenja;
    private final NamedParameterJdbcTemplate jdbc;
    private final MejlServis mejl;
    private final MejlPoruke poruke;
    private final MejlPosleCommita slanje;
    private final TaskExecutor izvrsilac;

    public IspitObavestavanje(StudentskaObavestenja obavestenja, NamedParameterJdbcTemplate jdbc, MejlServis mejl,
                              MejlPoruke poruke, MejlPosleCommita slanje,
                              @Qualifier("mejlStudentimaIzvrsilac") TaskExecutor izvrsilac) {
        this.obavestenja = obavestenja;
        this.jdbc = jdbc;
        this.mejl = mejl;
        this.poruke = poruke;
        this.slanje = slanje;
        this.izvrsilac = izvrsilac;
    }

    /** U transakciji izmene (red ispita zaključan): redovi zvona, uvek, bez obzira na prekidače. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Slanje upisi(long ispitId, VrstaStudentskogObavestenja vrsta, List<Primalac> primaoci) {
        if (primaoci.isEmpty()) return Slanje.nista();
        String kljuc = "ISPIT_" + vrsta.name().substring("ISPIT_".length()) + ":" + ispitId + ":" + sledeciBroj(ispitId);
        for (Primalac p : primaoci) {
            obavestenja.upisi(p.studentId(), vrsta, kljuc, PushTekstovi.ispit(p.poruka()));
        }
        return new Slanje(kljuc, vrsta, ispitId, primaoci);
    }

    /** Posle commit-a, van transakcije: push uvek (po prekidaču), mejl samo kad je {@code mejlom}. */
    public Ishod posalji(Slanje s, boolean mejlom) {
        if (s.kljuc() == null) return mejlom ? new Ishod(0, 0) : Ishod.BEZ_MEJLA;
        try {
            obavestenja.posalji(s.kljuc(), s.primaoci().stream().map(Primalac::studentId).toList(), Prekidac.PUSH_ISPITI, TTL,
                    false);
        } catch (RuntimeException e) {
            log.error("Push o ispitu nije stavljen u red, ispit={}: {}", s.ispitId(), e.getClass().getSimpleName());
        }
        if (!mejlom) return Ishod.BEZ_MEJLA;
        Map<String, Primalac> poAdresi = new LinkedHashMap<>();
        for (Primalac p : s.primaoci()) {
            if (p.email() != null && !p.email().isBlank()) {
                poAdresi.putIfAbsent(p.email().strip().toLowerCase(Locale.ROOT), p);
            }
        }
        if (poAdresi.isEmpty()) return new Ishod(0, 0);
        if (!mejl.dostupan()) {
            log.warn("Studenti nisu obavešteni mejlom o ispitu (slanje nije podešeno), vrsta={}, ispit={}, primalaca={}",
                    s.vrsta(), s.ispitId(), poAdresi.size());
            return new Ishod(0, poAdresi.size());
        }
        int poslato = 0;
        int neposlato = 0;
        for (Primalac p : poAdresi.values()) {
            MejlPoruka m = poruke.ispitStudentu(p.email().strip(), p.ime(), p.poruka());
            try {
                izvrsilac.execute(() -> slanje.posaljiSaPokusajima(m));
                poslato++;
            } catch (TaskRejectedException e) {
                neposlato++;
            }
        }
        log.info("Studenti obavešteni mejlom o ispitu, vrsta={}, ispit={}, u redu={}, nije poslato={}", s.vrsta(),
                s.ispitId(), poslato, neposlato);
        return new Ishod(poslato, neposlato);
    }

    private int sledeciBroj(long ispitId) {
        Pattern p = Pattern.compile("^ISPIT_[A-Z]+:" + ispitId + ":(\\d+)$");
        int max = 0;
        for (String k : jdbc.queryForList("SELECT DISTINCT kljuc FROM studentska_obavestenja WHERE kljuc LIKE :p",
                new MapSqlParameterSource("p", "ISPIT\\_%:" + ispitId + ":%"), String.class)) {
            Matcher m = p.matcher(k);
            if (m.matches()) max = Math.max(max, Integer.parseInt(m.group(1)));
        }
        return max + 1;
    }
}
