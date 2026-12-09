package tri.novica.gfssystem.service.test;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tri.novica.gfssystem.entity.test.TestSmena;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Nadoknada zastoja online testa: kad server (ili baza na istoj mašini) nije radio duže od {@link #PRAG} dok je smena u toku
 * (spot prekid: hibernacija sa zamrznutim JVM-om ili hladan start), osnovni rok smene se pomera za dužinu razmaka, jednom
 * po zastoju, pre nego što bilo šta proceni istek. Rok svakog primerka je osnovni rok + kašnjenje ulaska + produženje
 * ({@link StanjeTesta#rok}), pa pomeraj dobijaju svi koji rade; ko uđe posle zastoja dobija ga takođe (najviše dužinu
 * zastoja više, nikad manje), što je cena modela bez kolone po primerku.
 * <ul>
 *   <li><b>Znak života</b> je {@code test_smene.otkucaj} u bazi (preživi hladan start): postavlja ga „Pokreni“, osvežavaju ga
 *       zakazani posao isteka ({@link #proveriSve}, na 15 s) i svaki zahtev na test ({@link #proveri}, kroz
 *       {@code NadoknadaZastojaConfig}), najviše jednom u {@link #OSVEZI} po testu (memorija štedi upit).</li>
 *   <li><b>Trka:</b> pomeranje je uslovni UPDATE na staru vrednost otkucaja ({@code otkucaj <=> :staro}), pa od više
 *       zahteva i zakazanog posla koji istovremeno vide isti zastoj tačno jedan pomera rok; ostali vide 0 redova.</li>
 *   <li><b>Ključevi:</b> sve ide u sopstvenoj kratkoj transakciji, pre transakcije servisa (presretač pre kontrolera,
 *       zakazani posao pre čitanja isteklih), samo JDBC (ništa u persistence context-u). Ne drži ključ smene dok čeka
 *       primerke, pa nema obrnutog redosleda sa „Završi“ (test, primerci, smena) ni sa studentom (primerak).</li>
 *   <li><b>Isključeno</b> kad je zakazani posao isključen ({@code gfs.testovi.istek.cron=-}, svi testovi) ili
 *       {@code gfs.testovi.nadoknada=false}: bez redovnog otkucaja svaki stari otkucaj bi izgledao kao zastoj.</li>
 * </ul>
 * Zahtev zamrznut usred transakcije (pročitao smenu pre zastoja) ne zaključava primerke: {@link #zastoj} kaže servisu da
 * otkucaj smene koju drži nije svež, pa se istek preskače do sledećeg zahteva posle nadoknade.
 */
@Component
@Slf4j
public class NadoknadaZastoja {

    /** Razmak između dva znaka života duži od ovoga je zastoj. */
    public static final Duration PRAG = Duration.ofSeconds(45);
    /** Otkucaj mlađi od ovoga se ne osvežava (jedan UPDATE po testu najviše na 10 s). */
    public static final Duration OSVEZI = Duration.ofSeconds(10);

    private static final String POKRENUTE = """
            SELECT id, test_id, otkucaj FROM test_smene
            WHERE pokrenuta IS NOT NULL AND zatvorena IS NULL AND rok IS NOT NULL""";

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;
    private volatile boolean aktivna;
    /** test -> poslednji otkucaj koji je ovaj JVM upisao ili video svež; samo da se preskoči upit (baza je izvor istine). */
    private final Map<Long, LocalDateTime> poslednji = new ConcurrentHashMap<>();

    public NadoknadaZastoja(NamedParameterJdbcTemplate jdbc, PlatformTransactionManager transakcije, Clock clock,
                            @Value("${gfs.testovi.istek.cron:*/15 * * * * *}") String cron,
                            @Value("${gfs.testovi.nadoknada:true}") boolean ukljucena) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transakcije);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
        this.aktivna = ukljucena && !"-".equals(cron.strip());
        log.info("Nadoknada zastoja online testova: {}", aktivna ? "uključena" : "isključena (nema redovnog otkucaja)");
    }

    public boolean aktivna() {
        return aktivna;
    }

    /** Samo za testove: uključuje mehanizam bez zakazanog posla (testovi ga gase). */
    void postaviAktivna(boolean a) {
        aktivna = a;
        poslednji.clear();
    }

    /** Svi pokrenuti testovi (zakazani posao, pre čitanja isteklih). */
    public void proveriSve() {
        if (!aktivna) return;
        List<Long> testovi = jdbc.queryForList("SELECT DISTINCT test_id FROM (" + POKRENUTE + ") x",
                new MapSqlParameterSource(), Long.class);
        for (Long t : testovi) {
            try {
                proveri(t);
            } catch (RuntimeException e) {
                log.warn("Nadoknada zastoja nije proverena: test={}", t, e);
            }
        }
    }

    /**
     * Jedan test (zahtev studenta ili nastavnika, pre transakcije servisa): osveži otkucaj ili, posle zastoja, pomeri rok.
     * Poziva se van transakcije; u transakciji bi ključ smene ostao do kraja spoljne transakcije.
     */
    public void proveri(long testId) {
        if (!aktivna) return;
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            log.warn("Nadoknada zastoja pozvana unutar transakcije (test={}); radi u posebnoj", testId);
        }
        LocalDateTime sada = sada();
        LocalDateTime m = poslednji.get(testId);
        if (m != null && !sada.isBefore(m) && Duration.between(m, sada).compareTo(OSVEZI) < 0) return;
        List<Red> redovi = jdbc.query(POKRENUTE + " AND test_id = :t", new MapSqlParameterSource("t", testId),
                (rs, i) -> new Red(rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDateTime.class)));
        LocalDateTime najstariji = sada;
        for (Red r : redovi) {
            LocalDateTime otkucaj = obradi(r, sada);
            if (otkucaj.isBefore(najstariji)) najstariji = otkucaj;
        }
        poslednji.put(testId, najstariji);
    }

    /**
     * Da li smena koju servis drži ima otkucaj stariji od praga: tada je pročitana pre zastoja (zahtev zamrznut usred
     * transakcije) ili nadoknada nije uspela, pa servis ne sme da proglasi istek na osnovu nje.
     */
    public boolean zastoj(TestSmena s, LocalDateTime sada) {
        return aktivna && s != null && s.getOtkucaj() != null && s.getZatvorena() == null
                && Duration.between(s.getOtkucaj(), sada).compareTo(PRAG) > 0;
    }

    /** Otkucaj smene posle obrade (upisan ili postojeći svež). */
    private LocalDateTime obradi(Red r, LocalDateTime sada) {
        Duration razmak = r.otkucaj() == null ? null : Duration.between(r.otkucaj(), sada);
        if (razmak != null && razmak.isNegative()) return sada;   // sat vraćen unazad: ništa
        if (razmak != null && razmak.compareTo(PRAG) > 0) {
            long sekundi = razmak.getSeconds();
            Integer n = tx.execute(x -> jdbc.update("""
                    UPDATE test_smene SET rok = rok + INTERVAL :s SECOND, otkucaj = :sada
                    WHERE id = :id AND otkucaj <=> :staro AND pokrenuta IS NOT NULL AND zatvorena IS NULL""",
                    new MapSqlParameterSource("s", sekundi).addValue("sada", sada).addValue("id", r.smenaId())
                            .addValue("staro", r.otkucaj())));
            if (n != null && n == 1) {
                log.warn("Online test: nadoknada zastoja, test={}, smena={}, server nije radio {} s (od {}), rok pomeren za {} s",
                        r.testId(), r.smenaId(), sekundi, r.otkucaj(), sekundi);
                zabelezi(r, sekundi, sada);
            }
        } else if (razmak == null || razmak.compareTo(OSVEZI) >= 0) {
            tx.execute(x -> jdbc.update("""
                    UPDATE test_smene SET otkucaj = :sada
                    WHERE id = :id AND otkucaj <=> :staro AND pokrenuta IS NOT NULL AND zatvorena IS NULL""",
                    new MapSqlParameterSource("sada", sada).addValue("id", r.smenaId()).addValue("staro", r.otkucaj())));
        } else {
            return r.otkucaj();
        }
        return sada;
    }

    /** Događaj {@code ZASTOJ} primercima koji rade (konzola ga prikazuje u spisku događaja primerka); greška se samo beleži. */
    private void zabelezi(Red r, long sekundi, LocalDateTime sada) {
        try {
            tx.executeWithoutResult(x -> {
                List<Long> primerci = jdbc.queryForList(
                        "SELECT id FROM test_primerci WHERE smena_id = :s AND stanje = 'U_TOKU'",
                        new MapSqlParameterSource("s", r.smenaId()), Long.class);
                String detalj = "+" + trajanje(sekundi) + " (server nije radio)";
                MapSqlParameterSource[] redovi = primerci.stream().map(p -> new MapSqlParameterSource("p", p)
                        .addValue("v", sada).addValue("d", detalj)).toArray(MapSqlParameterSource[]::new);
                if (redovi.length > 0) {
                    jdbc.batchUpdate("INSERT INTO test_dogadjaji (primerak_id, vreme, vrsta, detalj) VALUES (:p, :v, 'ZASTOJ', :d)",
                            redovi);
                }
            });
        } catch (RuntimeException e) {
            log.warn("Događaj ZASTOJ nije upisan: test={}", r.testId(), e);
        }
    }

    static String trajanje(long sekundi) {
        long min = sekundi / 60;
        long s = sekundi % 60;
        return min == 0 ? s + " s" : s == 0 ? min + " min" : min + " min " + s + " s";
    }

    private LocalDateTime sada() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private record Red(long smenaId, long testId, LocalDateTime otkucaj) {
    }
}
