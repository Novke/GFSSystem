package tri.novica.gfssystem.service.ucenje;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.entity.portal.Vezbanje;
import tri.novica.gfssystem.entity.ucenje.*;
import tri.novica.gfssystem.repository.portal.VezbanjeRepository;
import tri.novica.gfssystem.repository.ucenje.DogadjajUcenjaRepository;
import tri.novica.gfssystem.repository.ucenje.PosetaUcenjaRepository;
import tri.novica.gfssystem.repository.ucenje.StanjeMaterijalaRepository;
import tri.novica.gfssystem.service.cas.CasPodaci;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Šema podataka o učenju (spec podataka o učenju 4.1-4.4, migracija {@code V34__podaci_o_ucenju.sql}) nad pravom MySQL
 * bazom: kontekst se diže ({@code ddl-auto=validate} prolazi, znači entiteti odgovaraju tabelama), tabele, kolone, ključevi i
 * strani ključevi postoje kako ih traže sledeći koraci, a entiteti se upisuju i čitaju kroz repozitorijume. {@code @Transactional}:
 * sve se vraća na kraju testa.
 */
@SpringBootTest
@Transactional
class UcenjeShemaDbTest {

    /** Vreme sa tačnim milisekundama: kolone {@code datetime(3)} čuvaju ih bez zaokruživanja. */
    static final LocalDateTime T = LocalDateTime.of(2026, 12, 9, 10, 15, 30, 123_000_000);

    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired JsonMapper jsonMapper;
    @Autowired DogadjajUcenjaRepository dogadjaji;
    @Autowired PosetaUcenjaRepository posete;
    @Autowired StanjeMaterijalaRepository stanja;
    @Autowired VezbanjeRepository vezbanja;

    CasPodaci d;
    Long studentId;

    @BeforeEach
    void setUp() {
        d = new CasPodaci(jdbc);
        studentId = d.student(d.grupa(2026), "Učenik");
    }

    @Test
    void semaPostoji() {
        for (String tabela : List.of("dogadjaji_ucenja", "posete_ucenja", "stanje_materijala")) {
            assertEquals(1, jdbc.queryForObject("select count(*) from information_schema.TABLES "
                    + "where TABLE_SCHEMA = database() and TABLE_NAME = ?", Integer.class, tabela), tabela);
        }

        assertEquals(Map.of(
                "nivo", "tinyint",
                "razlog", "varchar(10)",
                "prva_provera", "datetime(6)",
                "poslednja_provera", "datetime(6)",
                "resenje_vreme", "datetime(6)",
                "prvo_uneto", "varchar(2000)"), kolone("vezbanja", "nivo", "razlog", "prva_provera", "poslednja_provera",
                "resenje_vreme", "prvo_uneto"));
        // nove kolone vežbanja smeju biti prazne (stari redovi ostaju kakvi jesu, starija slika ih ne puni)
        assertEquals(List.of("YES"), jdbc.queryForList("select distinct IS_NULLABLE from information_schema.COLUMNS "
                + "where TABLE_SCHEMA = database() and TABLE_NAME = 'vezbanja' and COLUMN_NAME in "
                + "('nivo', 'razlog', 'prva_provera', 'poslednja_provera', 'resenje_vreme', 'prvo_uneto')", String.class));

        assertEquals(Map.of(
                "student_id", "bigint",
                "vreme", "datetime(3)",
                "vrsta", "varchar(30)",
                "predmet_id", "bigint",
                "objekat_id", "bigint",
                "detalj", "varchar(40)",
                "uredjaj", "varchar(12)"), kolone("dogadjaji_ucenja", "student_id", "vreme", "vrsta", "predmet_id",
                "objekat_id", "detalj", "uredjaj"));

        assertEquals(Map.ofEntries(
                Map.entry("student_id", "bigint"),
                Map.entry("poseta", "varchar(40)"),
                Map.entry("vrsta", "varchar(20)"),
                Map.entry("predmet_id", "bigint"),
                Map.entry("objekat_id", "bigint"),
                Map.entry("pocetak", "datetime(3)"),
                Map.entry("poslednji_signal", "datetime(3)"),
                Map.entry("aktivno_sekundi", "int"),
                Map.entry("ukupno_sekundi", "int"),
                Map.entry("slajdova_ukupno", "smallint"),
                Map.entry("slajdova_vidjeno", "smallint"),
                Map.entry("najdalji_slajd", "smallint"),
                Map.entry("vidjeni_slajdovi", "json"),
                Map.entry("tacnih_otkriveno", "smallint"),
                Map.entry("otkriveni_tacni", "json"),
                Map.entry("rezim", "varchar(12)"),
                Map.entry("uredjaj", "varchar(12)")), kolone("posete_ucenja", "student_id", "poseta", "vrsta", "predmet_id",
                "objekat_id", "pocetak", "poslednji_signal", "aktivno_sekundi", "ukupno_sekundi", "slajdova_ukupno",
                "slajdova_vidjeno", "najdalji_slajd", "vidjeni_slajdovi", "tacnih_otkriveno", "otkriveni_tacni", "rezim",
                "uredjaj"));
        // id posete je neproziran i poredi se bajt po bajt ("abc" i "ABC" su dve posete), kao LTI subjekat u V14
        assertEquals("utf8mb4_bin", kolacija("posete_ucenja", "poseta"));

        assertEquals(Map.ofEntries(
                Map.entry("predmet_id", "bigint"),
                Map.entry("nedelja", "date"),
                Map.entry("prezentacija", "int"),
                Map.entry("slajdova", "int"),
                Map.entry("priprema", "int"),
                Map.entry("fajlova", "int"),
                Map.entry("aktivnih_varijanti", "int"),
                Map.entry("otvorenih_tipova", "int"),
                Map.entry("izvodjenja", "int"),
                Map.entry("predavanja", "int"),
                Map.entry("upisano", "datetime(3)")), kolone("stanje_materijala", "predmet_id", "nedelja", "prezentacija",
                "slajdova", "priprema", "fajlova", "aktivnih_varijanti", "otvorenih_tipova", "izvodjenja", "predavanja",
                "upisano"));
        // upisano: kad je posao upisao red (nadoknada u četvrtak se razlikuje od ponedeljka u 4:30); obavezno, DDL ga puni
        assertEquals(List.of("NO|CURRENT_TIMESTAMP(3)"), jdbc.queryForList("select concat(IS_NULLABLE, '|', COLUMN_DEFAULT) "
                + "from information_schema.COLUMNS where TABLE_SCHEMA = database() and TABLE_NAME = 'stanje_materijala' "
                + "and COLUMN_NAME = 'upisano'", String.class));

        assertTrue(indeksi("dogadjaji_ucenja").containsAll(List.of("student_id,vreme", "vrsta,objekat_id")));
        assertTrue(indeksi("posete_ucenja").contains("student_id,pocetak"));
        assertEquals(List.of("student_id,poseta"), jedinstveni("posete_ucenja"));
        assertEquals(List.of("predmet_id,nedelja"), jedinstveni("stanje_materijala"));

        // strani ključevi: student i predmet brišu svoje redove; predmet_id događaja i posete je bez FK
        assertEquals(List.of("student_id->studenti:CASCADE"), straniKljucevi("dogadjaji_ucenja"));
        assertEquals(List.of("student_id->studenti:CASCADE"), straniKljucevi("posete_ucenja"));
        assertEquals(List.of("predmet_id->predmeti:CASCADE"), straniKljucevi("stanje_materijala"));
    }

    @Test
    void dogadjajIPosetaKrozRepozitorijume() throws Exception {
        DogadjajUcenja dog = new DogadjajUcenja();
        dog.setStudentId(studentId);
        dog.setVreme(T);
        dog.setVrsta(VrstaDogadjaja.PREZENTACIJA);
        dog.setPredmetId(d.predmetId);
        dog.setObjekatId(77L);
        dog.setDetalj("pregled");
        dog.setUredjaj(UredjajUcenja.TELEFON);
        Long dogId = dogadjaji.saveAndFlush(dog).getId();

        PosetaUcenja pos = new PosetaUcenja();
        pos.setStudentId(studentId);
        pos.setPoseta("abcDEF_12-xyz");
        pos.setVrsta(VrstaPosete.PREZENTACIJA);
        pos.setPredmetId(d.predmetId);
        pos.setObjekatId(77L);
        pos.setPocetak(T);
        pos.setPoslednjiSignal(T.plusSeconds(45));
        pos.setAktivnoSekundi(30);
        pos.setUkupnoSekundi(45);
        pos.setSlajdovaUkupno(12);
        pos.setSlajdovaVidjeno(3);
        pos.setNajdaljiSlajd(5);
        pos.setVidjeniSlajdovi("[1,2,3]");
        pos.setTacnihOtkriveno(1);
        pos.setOtkriveniTacni("[2]");
        pos.setRezim(RezimPosete.APLIKACIJA);
        pos.setUredjaj(UredjajUcenja.RACUNAR);
        Long posId = posete.saveAndFlush(pos).getId();
        em.clear();

        DogadjajUcenja d2 = dogadjaji.findById(dogId).orElseThrow();
        assertEquals(studentId, d2.getStudentId());
        assertEquals(T, d2.getVreme());
        assertEquals(VrstaDogadjaja.PREZENTACIJA, d2.getVrsta());
        assertEquals(d.predmetId, d2.getPredmetId());
        assertEquals(77L, d2.getObjekatId());
        assertEquals("pregled", d2.getDetalj());
        assertEquals(UredjajUcenja.TELEFON, d2.getUredjaj());
        // enum kolone su tekst sa imenom vrednosti (analiza čita bazu direktno)
        assertEquals(Map.of("vrsta", "PREZENTACIJA", "uredjaj", "TELEFON"), jdbc.queryForMap(
                "select vrsta, uredjaj from dogadjaji_ucenja where id = ?", dogId));

        PosetaUcenja p2 = posete.findById(posId).orElseThrow();
        assertEquals(studentId, p2.getStudentId());
        assertEquals("abcDEF_12-xyz", p2.getPoseta());
        assertEquals(VrstaPosete.PREZENTACIJA, p2.getVrsta());
        assertEquals(d.predmetId, p2.getPredmetId());
        assertEquals(77L, p2.getObjekatId());
        assertEquals(T, p2.getPocetak());
        assertEquals(T.plusSeconds(45), p2.getPoslednjiSignal());
        assertEquals(30, p2.getAktivnoSekundi());
        assertEquals(45, p2.getUkupnoSekundi());
        assertEquals(12, p2.getSlajdovaUkupno());
        assertEquals(3, p2.getSlajdovaVidjeno());
        assertEquals(5, p2.getNajdaljiSlajd());
        assertEquals(1, p2.getTacnihOtkriveno());
        // MySQL JSON vraća normalizovan zapis ("[1, 2, 3]"), pa se porede stabla, ne stringovi
        assertEquals(jsonMapper.readTree("[1,2,3]"), jsonMapper.readTree(p2.getVidjeniSlajdovi()));
        assertEquals(jsonMapper.readTree("[2]"), jsonMapper.readTree(p2.getOtkriveniTacni()));
        assertEquals(RezimPosete.APLIKACIJA, p2.getRezim());
        assertEquals(UredjajUcenja.RACUNAR, p2.getUredjaj());
    }

    @Test
    void posetaBezListaIBrojevaSlajdova() {
        PosetaUcenja pos = new PosetaUcenja();
        pos.setStudentId(studentId);
        pos.setPoseta("html-poseta-01");
        pos.setVrsta(VrstaPosete.HTML);
        pos.setObjekatId(5L);
        pos.setPocetak(T);
        pos.setPoslednjiSignal(T);
        Long id = posete.saveAndFlush(pos).getId();
        em.clear();

        PosetaUcenja p2 = posete.findById(id).orElseThrow();
        assertEquals(0, p2.getAktivnoSekundi());
        assertEquals(0, p2.getUkupnoSekundi());
        assertNull(p2.getPredmetId());
        assertNull(p2.getSlajdovaUkupno());
        assertNull(p2.getVidjeniSlajdovi());
        assertNull(p2.getOtkriveniTacni());
        assertNull(p2.getRezim());
        assertNull(p2.getUredjaj());
    }

    @Test
    void stanjeMaterijalaIVezbanjeKrozRepozitorijume() {
        StanjeMaterijala s = new StanjeMaterijala();
        s.setPredmetId(d.predmetId);
        s.setNedelja(LocalDate.of(2026, 12, 7));
        s.setPrezentacija(2);
        s.setSlajdova(3);
        s.setPriprema(1);
        s.setFajlova(4);
        s.setAktivnihVarijanti(5);
        s.setOtvorenihTipova(6);
        s.setIzvodjenja(7);
        s.setPredavanja(8);
        s.setUpisano(T);
        Long stanjeId = stanja.saveAndFlush(s).getId();

        long varijantaId = varijanta();
        Vezbanje v = new Vezbanje();
        v.setStudentId(studentId);
        v.setVarijantaId(varijantaId);
        v.setIzvuceno(T);
        v.setNivo(3);
        v.setRazlog(RazlogIzvlacenja.NOVI);
        v.setPrvaProvera(T.plusSeconds(60));
        v.setPoslednjaProvera(T.plusSeconds(90));
        v.setResenjeVreme(T.plusSeconds(120));
        v.setPrvoUneto("{\"a\":\"45\"}");
        Long vezbanjeId = vezbanja.saveAndFlush(v).getId();
        em.clear();

        StanjeMaterijala s2 = stanja.findById(stanjeId).orElseThrow();
        assertEquals(d.predmetId, s2.getPredmetId());
        assertEquals(LocalDate.of(2026, 12, 7), s2.getNedelja());
        assertEquals(List.of(2, 3, 1, 4, 5, 6, 7, 8), List.of(s2.getPrezentacija(), s2.getSlajdova(), s2.getPriprema(),
                s2.getFajlova(), s2.getAktivnihVarijanti(), s2.getOtvorenihTipova(), s2.getIzvodjenja(), s2.getPredavanja()));
        assertEquals(T, s2.getUpisano());

        Vezbanje v2 = vezbanja.findById(vezbanjeId).orElseThrow();
        assertEquals(3, v2.getNivo());
        assertEquals(RazlogIzvlacenja.NOVI, v2.getRazlog());
        assertEquals(T.plusSeconds(60), v2.getPrvaProvera());
        assertEquals(T.plusSeconds(90), v2.getPoslednjaProvera());
        assertEquals(T.plusSeconds(120), v2.getResenjeVreme());
        assertEquals("{\"a\":\"45\"}", v2.getPrvoUneto());
        assertEquals("NOVI", jdbc.queryForObject("select razlog from vezbanja where id = ?", String.class, vezbanjeId));
    }

    @Test
    void staroVezbanjeBezNovihKolona() {
        // red kakav piše starija slika (bez novih kolona) i dalje se čita
        long varijantaId = varijanta();
        jdbc.update("insert into vezbanja (student_id, varijanta_id, izvuceno, broj_provera, resenje_prikazano) "
                + "values (?, ?, ?, 0, 0)", studentId, varijantaId, T);
        Long id = jdbc.queryForObject("select id from vezbanja where student_id = ?", Long.class, studentId);

        Vezbanje v = vezbanja.findById(id).orElseThrow();
        assertNull(v.getNivo());
        assertNull(v.getRazlog());
        assertNull(v.getPrvaProvera());
        assertNull(v.getPoslednjaProvera());
        assertNull(v.getResenjeVreme());
        assertNull(v.getPrvoUneto());
    }

    @Test
    void brisanjeStudentaIPredmetaBriseNjihovePodatke() {
        DogadjajUcenja dog = new DogadjajUcenja();
        dog.setStudentId(studentId);
        dog.setVreme(T);
        dog.setVrsta(VrstaDogadjaja.NALOG);
        dogadjaji.save(dog);
        PosetaUcenja pos = new PosetaUcenja();
        pos.setStudentId(studentId);
        pos.setPoseta("brisanje-01");
        pos.setVrsta(VrstaPosete.REZULTAT_TESTA);
        pos.setObjekatId(1L);
        pos.setPocetak(T);
        pos.setPoslednjiSignal(T);
        posete.save(pos);
        StanjeMaterijala s = new StanjeMaterijala();
        s.setPredmetId(d.predmetId);
        s.setNedelja(LocalDate.of(2026, 12, 7));
        s.setUpisano(T);
        stanja.save(s);
        em.flush();
        em.clear();

        jdbc.update("delete from studenti where id = ?", studentId);
        jdbc.update("delete from predmeti where id = ?", d.predmetId);

        assertEquals(0, jdbc.queryForObject("select count(*) from dogadjaji_ucenja where student_id = ?", Integer.class, studentId));
        assertEquals(0, jdbc.queryForObject("select count(*) from posete_ucenja where student_id = ?", Integer.class, studentId));
        assertEquals(0, jdbc.queryForObject("select count(*) from stanje_materijala where predmet_id = ?", Integer.class,
                d.predmetId));
    }

    /** Tip kolone ({@code COLUMN_TYPE}) po imenu, samo za tražene kolone koje postoje. */
    Map<String, String> kolone(String tabela, String... imena) {
        Map<String, String> m = new HashMap<>();
        Set<String> trazene = Set.of(imena);
        jdbc.query("select COLUMN_NAME, COLUMN_TYPE from information_schema.COLUMNS where TABLE_SCHEMA = database() "
                + "and TABLE_NAME = ?", rs -> {
            if (trazene.contains(rs.getString(1))) m.put(rs.getString(1), rs.getString(2));
        }, tabela);
        return m;
    }

    /** Kolacija jedne kolone (null za kolone bez nje). */
    String kolacija(String tabela, String kolona) {
        return jdbc.queryForObject("select COLLATION_NAME from information_schema.COLUMNS where TABLE_SCHEMA = database() "
                + "and TABLE_NAME = ? and COLUMN_NAME = ?", String.class, tabela, kolona);
    }

    /** Neunikatni indeksi tabele kao "kolona1,kolona2" (redosled u indeksu). */
    List<String> indeksi(String tabela) {
        return indeksiPoJedinstvenosti(tabela, 1);
    }

    /** Jedinstveni ključevi bez primarnog. */
    List<String> jedinstveni(String tabela) {
        return indeksiPoJedinstvenosti(tabela, 0);
    }

    List<String> indeksiPoJedinstvenosti(String tabela, int nonUnique) {
        return jdbc.queryForList("select group_concat(COLUMN_NAME order by SEQ_IN_INDEX separator ',') from "
                + "information_schema.STATISTICS where TABLE_SCHEMA = database() and TABLE_NAME = ? and NON_UNIQUE = ? "
                + "and INDEX_NAME <> 'PRIMARY' group by INDEX_NAME order by INDEX_NAME", String.class, tabela, nonUnique);
    }

    /** Strani ključevi tabele kao "kolona->tabela:pravilo brisanja". */
    List<String> straniKljucevi(String tabela) {
        return jdbc.queryForList("select concat(k.COLUMN_NAME, '->', k.REFERENCED_TABLE_NAME, ':', r.DELETE_RULE) "
                + "from information_schema.KEY_COLUMN_USAGE k join information_schema.REFERENTIAL_CONSTRAINTS r "
                + "on r.CONSTRAINT_SCHEMA = k.CONSTRAINT_SCHEMA and r.CONSTRAINT_NAME = k.CONSTRAINT_NAME "
                + "and r.TABLE_NAME = k.TABLE_NAME "
                + "where k.TABLE_SCHEMA = database() and k.TABLE_NAME = ? and k.REFERENCED_TABLE_NAME is not null "
                + "order by k.COLUMN_NAME", String.class, tabela);
    }

    /** List banke sa jednom AKTIVNOM varijantom (minimum kolona; ostale imaju DDL podrazumevane vrednosti). */
    long varijanta() {
        jdbc.update("insert into grupe_zadataka (predmet_id, namena, naziv, rb, tezina, polja, kreirano, izmenjeno) "
                + "values (?, 'PREDAVANJE', ?, 1, 3, '[]', ?, ?)", d.predmetId, "Učenje " + d.oznaka, T, T);
        Long grupa = jdbc.queryForObject("select id from grupe_zadataka where predmet_id = ?", Long.class, d.predmetId);
        jdbc.update("insert into varijante (grupa_id, rb, naziv, tekst, odgovori, status, izvor, render_status, kreirano, izmenjeno) "
                + "values (?, 1, 'A', 'Zadatak', '{}', 'AKTIVNA', 'RUCNO', 'OK', ?, ?)", grupa, T, T);
        return jdbc.queryForObject("select id from varijante where grupa_id = ?", Long.class, grupa);
    }
}
