package tri.novica.gfssystem.repository.ucenje;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Migracija V34 (podaci o učenju) nad bazom sa podacima koja je stala na V33 (kao staging i prod pre izdanja): stari red
 * vežbanja zadržava svoje vrednosti, a nove kolone su prazne; drugi {@code migrate()} je no-op, ponovljena V34 nad bazom koja
 * već ima njene objekte (bez istorije, kao reset staging baze) prolazi; {@code UNIQUE(student_id, poseta)} odbija duplikat.
 * Šemu i kaskade proverava {@code UcenjeShemaDbTest}. Radi u sopstvenoj bazi {@code <test baza>_v34}.
 */
@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class V34MigracijaDbTest {

    /** Poslednja verzija pre podataka o učenju; menja se zajedno sa brojem {@code V34__podaci_o_ucenju.sql} pri merge-u. */
    static final String PRE_UCENJA = "33";
    static final Pattern URL = Pattern.compile("^(jdbc:mysql://[^/]+/)([A-Za-z0-9_]+)(.*)$");
    static final LocalDateTime T = LocalDateTime.of(2026, 12, 1, 10, 0);

    @Autowired JdbcTemplate jdbc;
    @Value("${spring.datasource.url}") String url;
    @Value("${spring.datasource.username}") String korisnik;
    @Value("${spring.datasource.password:}") String lozinka;

    String baza;
    String urlBaze;

    @BeforeAll
    void imeBaze() {
        Matcher m = URL.matcher(url);
        assertTrue(m.matches(), "spring.datasource.url nije jdbc:mysql://host/baza");
        baza = m.group(2) + "_v34";
        urlBaze = m.group(1) + baza + m.group(3);
    }

    /** Svaki test počinje od prazne baze (redosled testova nije zadat). */
    @BeforeEach
    void napraviBazu() {
        jdbc.execute("DROP DATABASE IF EXISTS `" + baza + "`");
        jdbc.execute("CREATE DATABASE `" + baza + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
    }

    @AfterAll
    void obrisiBazu() {
        jdbc.execute("DROP DATABASE IF EXISTS `" + baza + "`");
    }

    Flyway flyway(String target) {
        var konfig = Flyway.configure().dataSource(urlBaze, korisnik, lozinka).locations("classpath:db/migration");
        return (target == null ? konfig : konfig.target(target)).load();
    }

    @Test
    void stariRedoviIdempotentnostIJedinstvenost() {
        assertEquals(PRE_UCENJA, flyway(PRE_UCENJA).migrate().targetSchemaVersion);
        JdbcTemplate db = new JdbcTemplate(new DriverManagerDataSource(urlBaze, korisnik, lozinka));
        db.update("insert into predmeti (naziv) values ('Migracija V34')");
        Long predmetId = db.queryForObject("select id from predmeti where naziv = 'Migracija V34'", Long.class);
        db.update("insert into grupe (naziv, godina_upisa) values ('V34', 2026)");
        Long grupaId = db.queryForObject("select id from grupe where naziv = 'V34'", Long.class);
        db.update("insert into studenti (ime, prezime, godina, indeks, grupa_id) values ('Ana', 'V34', 2026, 'GD934', ?)", grupaId);
        Long studentId = db.queryForObject("select id from studenti where indeks = 'GD934'", Long.class);
        db.update("insert into grupe_zadataka (predmet_id, namena, naziv, rb, tezina, polja, kreirano, izmenjeno) "
                + "values (?, 'PREDAVANJE', 'V34', 1, 3, '[]', ?, ?)", predmetId, T, T);
        Long tipId = db.queryForObject("select id from grupe_zadataka where predmet_id = ?", Long.class, predmetId);
        db.update("insert into varijante (grupa_id, rb, naziv, tekst, odgovori, status, izvor, render_status, kreirano, izmenjeno) "
                + "values (?, 1, 'A', 'Zadatak', '{}', 'AKTIVNA', 'RUCNO', 'OK', ?, ?)", tipId, T, T);
        Long varijantaId = db.queryForObject("select id from varijante where grupa_id = ?", Long.class, tipId);
        db.update("insert into vezbanja (student_id, varijanta_id, grupa_zadataka_id, izvuceno, prva_provera_tacno, broj_provera, "
                + "tacno, resenje_prikazano) values (?, ?, ?, ?, 1, 2, 1, 1)", studentId, varijantaId, tipId, T);

        assertTrue(flyway(null).migrate().migrationsExecuted >= 1, "V34 nije izvršena");
        Map<String, Object> red = db.queryForMap("select broj_provera, tacno, resenje_prikazano, nivo, razlog, prva_provera, "
                + "poslednja_provera, resenje_vreme, prvo_uneto from vezbanja where student_id = ?", studentId);
        assertEquals(2, ((Number) red.get("broj_provera")).intValue());
        assertEquals(Boolean.TRUE, red.get("tacno"));
        assertEquals(Boolean.TRUE, red.get("resenje_prikazano"));
        for (String kolona : new String[]{"nivo", "razlog", "prva_provera", "poslednja_provera", "resenje_vreme", "prvo_uneto"}) {
            assertNull(red.get(kolona), kolona);
        }

        assertEquals(0, flyway(null).migrate().migrationsExecuted);
        db.update("delete from flyway_schema_history where cast(version as unsigned) > " + PRE_UCENJA);
        assertTrue(flyway(null).migrate().migrationsExecuted >= 1, "ponovljena V34 nije prošla");
        assertEquals(6, broj(db, "select count(*) from information_schema.COLUMNS where TABLE_SCHEMA = database() "
                + "and TABLE_NAME = 'vezbanja' and COLUMN_NAME in ('nivo', 'razlog', 'prva_provera', 'poslednja_provera', "
                + "'resenje_vreme', 'prvo_uneto')"));

        db.update("insert into posete_ucenja (student_id, poseta, vrsta, objekat_id, pocetak, poslednji_signal) "
                + "values (?, 'poseta-v34', 'HTML', 1, ?, ?)", studentId, T, T);
        assertThrows(DataIntegrityViolationException.class, () -> db.update("insert into posete_ucenja (student_id, poseta, "
                + "vrsta, objekat_id, pocetak, poslednji_signal) values (?, 'poseta-v34', 'HTML', 2, ?, ?)", studentId, T, T));
        // poseta je utf8mb4_bin: isti id drugim slovima je druga poseta, ne duplikat
        db.update("insert into posete_ucenja (student_id, poseta, vrsta, objekat_id, pocetak, poslednji_signal) "
                + "values (?, 'POSETA-v34', 'HTML', 3, ?, ?)", studentId, T, T);
        db.update("insert into stanje_materijala (predmet_id, nedelja) values (?, '2026-11-30')", predmetId);
        assertThrows(DataIntegrityViolationException.class, () -> db.update(
                "insert into stanje_materijala (predmet_id, nedelja) values (?, '2026-11-30')", predmetId));
        // podrazumevane nule DDL-a (nedeljni posao upisuje sve brojeve, ali red bez njih ne sme da padne)
        assertEquals(0, broj(db, "select aktivno_sekundi + ukupno_sekundi from posete_ucenja where poseta = 'poseta-v34'"));
        assertEquals(0, broj(db, "select prezentacija + slajdova + priprema + fajlova + aktivnih_varijanti + otvorenih_tipova "
                + "+ izvodjenja + predavanja from stanje_materijala"));
        // upisano: red bez njega dobija trenutno vreme baze (posao ga uvek upisuje iz Clock-a)
        assertEquals(1, broj(db, "select count(*) from stanje_materijala where upisano is not null "
                + "and upisano between now(3) - interval 1 minute and now(3) + interval 1 minute"));
        assertThrows(DataIntegrityViolationException.class, () -> db.update(
                "insert into stanje_materijala (predmet_id, nedelja, upisano) values (?, '2026-12-07', null)", predmetId));
    }

    /**
     * Tabela {@code stanje_materijala} koja već postoji bez {@code upisano} (rana verzija V34 na test bazi): ponovljena V34
     * dodaje kolonu, postojeći red dobija trenutno vreme, ostali brojevi ostaju.
     */
    @Test
    void upisanoSeDodajePostojecojTabeli() {
        assertTrue(flyway(null).migrate().migrationsExecuted >= 1, "V34 nije izvršena");
        JdbcTemplate db = new JdbcTemplate(new DriverManagerDataSource(urlBaze, korisnik, lozinka));
        db.update("insert into predmeti (naziv) values ('Migracija V34 upisano')");
        Long predmetId = db.queryForObject("select id from predmeti where naziv = 'Migracija V34 upisano'", Long.class);
        db.execute("alter table stanje_materijala drop column upisano");
        db.update("insert into stanje_materijala (predmet_id, nedelja, prezentacija) values (?, '2026-11-23', 4)", predmetId);
        db.update("delete from flyway_schema_history where cast(version as unsigned) > " + PRE_UCENJA);

        assertTrue(flyway(null).migrate().migrationsExecuted >= 1, "ponovljena V34 nije prošla");
        assertEquals(4, broj(db, "select prezentacija from stanje_materijala where predmet_id = " + predmetId));
        assertEquals(1, broj(db, "select count(*) from stanje_materijala where predmet_id = " + predmetId
                + " and upisano between now(3) - interval 1 minute and now(3) + interval 1 minute"));
        assertEquals("datetime(3)", db.queryForObject("select COLUMN_TYPE from information_schema.COLUMNS "
                + "where TABLE_SCHEMA = database() and TABLE_NAME = 'stanje_materijala' and COLUMN_NAME = 'upisano'", String.class));
    }

    static int broj(JdbcTemplate db, String sql) {
        return db.queryForObject(sql, Integer.class);
    }
}
