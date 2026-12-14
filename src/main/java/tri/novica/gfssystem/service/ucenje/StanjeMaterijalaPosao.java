package tri.novica.gfssystem.service.ucenje;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tri.novica.gfssystem.entity.banka.Namena;
import tri.novica.gfssystem.entity.banka.StatusVarijante;
import tri.novica.gfssystem.utility.SkolskaGodina;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

/**
 * Nedeljno stanje materijala (spec podataka o učenju 4.4): za pitanje "kako je materijal rastao iz godine u godinu" upisuje
 * jedan red u {@code stanje_materijala} po predmetu i nedelji ({@code nedelja} = ponedeljak), za <b>svaki</b> predmet, i bez
 * materijala (red nula, da istorija nema rupa). Bez studenata i ličnih podataka.
 * <ul>
 *   <li>{@code prezentacija}, {@code slajdova}, {@code priprema} (prezentacije sa {@code ispit}), {@code fajlova}: sve
 *       prezentacije predmeta, njihovi slajdovi i fajlovi;</li>
 *   <li>{@code aktivnih_varijanti}: varijante AKTIVNA u grupama PREDAVANJE banke predmeta;</li>
 *   <li>{@code otvorenih_tipova}: različiti čvorovi banke predmeta koji su sada u {@code otvorene_teme} (bilo kojoj grupi);</li>
 *   <li>{@code izvodjenja}: izvođenja prezentacija predmeta započeta u školskoj godini kojoj pripada {@code nedelja}, bilo kog
 *       statusa;</li>
 *   <li>{@code predavanja}: predavanja predmeta sa datumom u toj školskoj godini, najkasnije poslednjeg dana te nedelje (bez
 *       budućih).</li>
 * </ul>
 * Brojevi se čitaju jednim zbirnim upitom (čitanje bez zaključavanja izvornih tabela), pa se upisuju
 * {@code INSERT ... ON DUPLICATE KEY UPDATE} po predmetu u istoj transakciji: drugi prolaz iste nedelje menja isti red.
 * {@code upisano} je vreme prolaza iz {@code Clock}-a (isto za sve predmete jednog prolaza, na milisekundu), i drugi prolaz
 * ga menja, pa analiza vidi da li je red snimak ponedeljka u 4:30 ili nadoknada kasnije u nedelji.
 * <p>
 * <b>Kada:</b> ponedeljkom u 4:30 ({@code gfs.ucenje.stanje.cron}, {@code -} gasi; testovi ga gase i zovu
 * {@link #upisi(LocalDate)}). Spring cron ne nadoknađuje propušteno okidanje, a prod je na spot instanci: ako je server bio
 * ugašen u ponedeljak u 4:30, ta nedelja bi ostala bez reda. Zato posle svakog starta ({@link ApplicationReadyEvent}, kad
 * server već prima zahteve) {@link #nadoknadi()} upisuje tekuću nedelju ako za njen ponedeljak još nema nijednog reda (i
 * posao nije ugašen); tako istorija nema rupa za nedelje u kojima je server radio bar jednom. Start u ponedeljak pre 4:30
 * upiše tu nedelju odmah, a cron je u 4:30 samo osveži (isti red). Hibernacija (zamrznut proces) ne gubi okidanje, samo ga
 * pomeri. Ne zavisi od {@code gfs.ucenje.belezi}: ta kočnica je za podatke o studentima. Greška se samo zapisuje (WARN,
 * klasa izuzetka) i nikad ne prekida start ni nit rasporeda.
 */
@Component
@Slf4j
public class StanjeMaterijalaPosao {

    /** Brojevi jednog predmeta, redom kolona {@code stanje_materijala}. */
    public record Brojevi(long predmetId, int prezentacija, int slajdova, int priprema, int fajlova, int aktivnihVarijanti,
                          int otvorenihTipova, int izvodjenja, int predavanja) {
    }

    static final String BROJEVI = """
            SELECT p.id,
                   COALESCE(pz.prezentacija, 0), COALESCE(sl.slajdova, 0), COALESCE(pz.priprema, 0), COALESCE(fa.fajlova, 0),
                   COALESCE(va.aktivnih, 0), COALESCE(ot.otvorenih, 0), COALESCE(iz.izvodjenja, 0), COALESCE(pd.predavanja, 0)
            FROM predmeti p
            LEFT JOIN (SELECT predmet_id, COUNT(*) AS prezentacija, SUM(ispit IS NOT NULL) AS priprema
                       FROM prezentacije GROUP BY predmet_id) pz ON pz.predmet_id = p.id
            LEFT JOIN (SELECT pr.predmet_id, COUNT(*) AS slajdova
                       FROM slajdovi s JOIN prezentacije pr ON pr.id = s.prezentacija_id
                       GROUP BY pr.predmet_id) sl ON sl.predmet_id = p.id
            LEFT JOIN (SELECT pr.predmet_id, COUNT(*) AS fajlova
                       FROM fajlovi_prezentacije f JOIN prezentacije pr ON pr.id = f.prezentacija_id
                       GROUP BY pr.predmet_id) fa ON fa.predmet_id = p.id
            LEFT JOIN (SELECT gz.predmet_id, COUNT(*) AS aktivnih
                       FROM varijante v JOIN grupe_zadataka gz ON gz.id = v.grupa_id
                       WHERE gz.namena = :predavanje AND v.status = :aktivna
                       GROUP BY gz.predmet_id) va ON va.predmet_id = p.id
            LEFT JOIN (SELECT gz.predmet_id, COUNT(DISTINCT o.grupa_zadataka_id) AS otvorenih
                       FROM otvorene_teme o JOIN grupe_zadataka gz ON gz.id = o.grupa_zadataka_id
                       GROUP BY gz.predmet_id) ot ON ot.predmet_id = p.id
            LEFT JOIN (SELECT pr.predmet_id, COUNT(*) AS izvodjenja
                       FROM izvodjenja i JOIN prezentacije pr ON pr.id = i.prezentacija_id
                       WHERE i.pocetak >= :godinaOd AND i.pocetak < :godinaDo
                       GROUP BY pr.predmet_id) iz ON iz.predmet_id = p.id
            LEFT JOIN (SELECT predmet_id, COUNT(*) AS predavanja
                       FROM predavanja
                       WHERE datum >= :predavanjaOd AND datum <= :predavanjaDo
                       GROUP BY predmet_id) pd ON pd.predmet_id = p.id
            ORDER BY p.id""";

    static final String UPIS = """
            INSERT INTO stanje_materijala (predmet_id, nedelja, prezentacija, slajdova, priprema, fajlova, aktivnih_varijanti,
                                           otvorenih_tipova, izvodjenja, predavanja, upisano)
            VALUES (:predmetId, :nedelja, :prezentacija, :slajdova, :priprema, :fajlova, :aktivnihVarijanti, :otvorenihTipova,
                    :izvodjenja, :predavanja, :upisano) AS novo
            ON DUPLICATE KEY UPDATE prezentacija = novo.prezentacija, slajdova = novo.slajdova, priprema = novo.priprema,
                fajlova = novo.fajlova, aktivnih_varijanti = novo.aktivnih_varijanti, otvorenih_tipova = novo.otvorenih_tipova,
                izvodjenja = novo.izvodjenja, predavanja = novo.predavanja, upisano = novo.upisano""";

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transakcija;
    private final Clock clock;
    private final UcenjeSvojstva svojstva;

    public StanjeMaterijalaPosao(NamedParameterJdbcTemplate jdbc, PlatformTransactionManager transakcije, Clock clock,
                                 UcenjeSvojstva svojstva) {
        this.jdbc = jdbc;
        this.transakcija = new TransactionTemplate(transakcije);
        this.transakcija.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
        this.svojstva = svojstva;
    }

    @Scheduled(cron = "${gfs.ucenje.stanje.cron:" + UcenjeSvojstva.PODRAZUMEVANI_CRON + "}")
    public void zakazano() {
        try {
            upisi(tekucaNedelja());
        } catch (RuntimeException e) {
            // samo klasa: poruka može da nosi vrednosti iz upita
            log.warn("Stanje materijala nije upisano: {}", e.getClass().getSimpleName());
        }
    }

    /** Posle starta: nadoknada nedelje propuštene dok server nije radio (vidi opis klase). */
    @EventListener(ApplicationReadyEvent.class)
    public void posleStarta() {
        try {
            nadoknadi();
        } catch (RuntimeException e) {
            log.warn("Stanje materijala nije upisano: {}", e.getClass().getSimpleName());
        }
    }

    /**
     * Upisuje tekuću nedelju ako posao nije ugašen ({@code -}) i za njen ponedeljak još nema nijednog reda; vraća da li je
     * upisao.
     */
    boolean nadoknadi() {
        if (Scheduled.CRON_DISABLED.equals(svojstva.stanje().cron().trim())) {
            return false;
        }
        LocalDate nedelja = tekucaNedelja();
        Boolean ima = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM stanje_materijala WHERE nedelja = :nedelja)",
                new MapSqlParameterSource("nedelja", nedelja), Boolean.class);
        if (Boolean.TRUE.equals(ima)) {
            return false;
        }
        log.info("Stanje materijala za nedelju {} nedostaje: upisuje se posle starta", nedelja);
        upisi(nedelja);
        return true;
    }

    private LocalDate tekucaNedelja() {
        return LocalDate.now(clock).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /**
     * Upisuje (ili osvežava) stanje svih predmeta za nedelju koja počinje ponedeljkom {@code nedelja}; vraća broj predmeta.
     *
     * @throws IllegalArgumentException kad {@code nedelja} nije ponedeljak
     */
    public int upisi(LocalDate nedelja) {
        if (nedelja.getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new IllegalArgumentException("Nedelja stanja materijala počinje ponedeljkom: " + nedelja);
        }
        int godina = SkolskaGodina.za(nedelja);
        LocalDate krajNedelje = nedelja.plusDays(6);
        LocalDate krajGodine = SkolskaGodina.kraj(godina);
        // datetime(3): odseca se ovde, MySQL bi ostatak zaokružio naviše
        LocalDateTime vreme = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
        MapSqlParameterSource parametri = new MapSqlParameterSource()
                .addValue("predavanje", Namena.PREDAVANJE.name())
                .addValue("aktivna", StatusVarijante.AKTIVNA.name())
                .addValue("godinaOd", SkolskaGodina.pocetak(godina).atStartOfDay())
                .addValue("godinaDo", SkolskaGodina.pocetak(godina + 1).atStartOfDay())
                .addValue("predavanjaOd", SkolskaGodina.pocetak(godina))
                .addValue("predavanjaDo", krajNedelje.isBefore(krajGodine) ? krajNedelje : krajGodine);
        Integer upisano = transakcija.execute(s -> {
            List<Brojevi> brojevi = jdbc.query(BROJEVI, parametri, (rs, i) -> new Brojevi(rs.getLong(1), rs.getInt(2),
                    rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getInt(8), rs.getInt(9)));
            if (!brojevi.isEmpty()) {
                jdbc.batchUpdate(UPIS, brojevi.stream()
                        .map(b -> (SqlParameterSource) new MapSqlParameterSource()
                                .addValue("predmetId", b.predmetId())
                                .addValue("nedelja", nedelja)
                                .addValue("prezentacija", b.prezentacija())
                                .addValue("slajdova", b.slajdova())
                                .addValue("priprema", b.priprema())
                                .addValue("fajlova", b.fajlova())
                                .addValue("aktivnihVarijanti", b.aktivnihVarijanti())
                                .addValue("otvorenihTipova", b.otvorenihTipova())
                                .addValue("izvodjenja", b.izvodjenja())
                                .addValue("predavanja", b.predavanja())
                                .addValue("upisano", vreme))
                        .toArray(SqlParameterSource[]::new));
            }
            return brojevi.size();
        });
        int predmeta = upisano == null ? 0 : upisano;
        log.info("Stanje materijala za nedelju {}: predmeta {}", nedelja, predmeta);
        return predmeta;
    }
}
