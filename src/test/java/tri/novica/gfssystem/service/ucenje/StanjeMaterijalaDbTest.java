package tri.novica.gfssystem.service.ucenje;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import tri.novica.gfssystem.service.cas.CasPodaci;
import tri.novica.gfssystem.service.fajlovi.FajloviPodaci;
import tri.novica.gfssystem.service.ucenje.StanjeMaterijalaPosao.Brojevi;
import tri.novica.gfssystem.service.uzivo.MedijService;
import tri.novica.gfssystem.service.uzivo.PrezentacijaService;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Nedeljno stanje materijala ({@link StanjeMaterijalaPosao}, spec podataka o učenju 4.4) nad pravom MySQL bazom. Svaki
 * brojač ima vrednost po kojoj se razlikuje od ostalih (predmet A: 2, 3, 1, 1, 4, 5, 6, 7; predmet B razdvaja pripremu i
 * fajlove), a uz svaki stoji ono što se ne broji: varijanta NACRT/ARHIVIRANA i TEST banke, zatvoren tip, izvođenje iz
 * prethodne i sledeće školske godine, predavanje posle nedelje i iz prethodne godine, materijal drugog predmeta. Predmet
 * bez ičega dobija red nula. Posao se poziva direktno ({@code upisi}, {@code nadoknadi}), cron je u testovima ugašen
 * ({@code -}, pa ni nadoknada posle starta konteksta ništa ne upisuje); bez {@code @Transactional}: posao piše u sopstvenoj
 * transakciji, test briše za sobom.
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class StanjeMaterijalaDbTest {

    /** Ponedeljak; školska godina 2026/27 (1. 10. 2026 - 30. 9. 2027), nedelja traje do 14. 3. 2027. */
    static final LocalDate NEDELJA = LocalDate.of(2027, 3, 8);
    static final ZoneId BEOGRAD = ZoneId.of("Europe/Belgrade");
    /** Sreda u nedelji {@link #NEDELJA}: posle starta tog dana nadoknađuje se ponedeljak 8. 3. */
    static final Clock SREDA = Clock.fixed(LocalDateTime.of(2027, 3, 10, 12, 0).atZone(BEOGRAD).toInstant(), BEOGRAD);
    static final UcenjeSvojstva UKLJUCEN = new UcenjeSvojstva(true, new UcenjeSvojstva.Stanje(UcenjeSvojstva.PODRAZUMEVANI_CRON));
    static final UcenjeSvojstva UGASEN = new UcenjeSvojstva(true, new UcenjeSvojstva.Stanje("-"));
    static final AtomicInteger KOD = new AtomicInteger(500_000 + (int) Math.floorMod(System.nanoTime(), 400_000L));

    @Autowired JdbcTemplate jdbc;
    @Autowired NamedParameterJdbcTemplate imenovani;
    @Autowired PlatformTransactionManager transakcije;
    @Autowired StanjeMaterijalaPosao posao;
    @Autowired MedijService medijService;
    @Autowired PrezentacijaService prezentacijaService;

    CasPodaci a, b, c;
    FajloviPodaci fa, fb;
    /** Grupe banke redom pravljenja (brišu se obrnuto: deca pre roditelja). */
    final List<Long> tipovi = new ArrayList<>();
    Long a1, a2, b1;

    @BeforeEach
    void setUp() {
        a = new CasPodaci(jdbc);
        b = new CasPodaci(jdbc);
        c = new CasPodaci(jdbc);
        fa = new FajloviPodaci(jdbc, medijService, prezentacijaService, a.predmetId);
        fb = new FajloviPodaci(jdbc, medijService, prezentacijaService, b.predmetId);
        Long g1 = a.grupa(2026);
        Long g2 = a.grupa(2026);

        // A: 2 prezentacije (jedna je priprema za ispit), 3 slajda, 1 fajl
        a1 = fa.prezentacija("Stanje A1 " + a.oznaka);
        a2 = fa.prezentacija("Stanje A2 " + a.oznaka);
        jdbc.update("update prezentacije set ispit = '1. kolokvijum' where id = ?", a1);
        Long s1 = fa.slajd(a1, "Prvi");
        fa.slajd(a1, "Drugi");
        fa.slajd(a2, "Treći");
        fa.fajl(a1, s1, "vezba.docx");

        // A: 4 AKTIVNE varijante u PREDAVANJE banci (i u tipu koji nije otvoren); NACRT, ARHIVIRANA i TEST banka se ne broje
        Long koren = tip(a.predmetId, null, "PREDAVANJE");
        Long l1 = tip(a.predmetId, koren, "PREDAVANJE");
        Long l2 = tip(a.predmetId, koren, "PREDAVANJE");
        Long l3 = tip(a.predmetId, koren, "PREDAVANJE");
        Long l4 = tip(a.predmetId, koren, "PREDAVANJE");
        Long zatvoren = tip(a.predmetId, koren, "PREDAVANJE");
        Long testTip = tip(a.predmetId, null, "TEST");
        varijante(l1, "AKTIVNA", 2);
        varijante(l1, "NACRT", 1);
        varijante(l1, "ARHIVIRANA", 1);
        varijante(l2, "AKTIVNA", 1);
        varijante(zatvoren, "AKTIVNA", 1);
        varijante(testTip, "AKTIVNA", 5);
        varijante(testTip, "NACRT", 1);

        // A: 5 otvorenih tipova (koren i 4 lista); l1 je otvoren dvema grupama (broji se jednom), "zatvoren" nijednoj
        otvori(g1, koren);
        otvori(g1, l1);
        otvori(g2, l1);
        otvori(g2, l2);
        otvori(g1, l3);
        otvori(g2, l4);

        // A: 6 izvođenja u školskoj godini (bilo kog statusa), 2 van nje
        izvodjenje(a1, LocalDateTime.of(2026, 10, 1, 0, 0), "ZAVRSENO");        // prvi trenutak godine
        izvodjenje(a1, LocalDateTime.of(2026, 11, 4, 9, 15), "ZAVRSENO");
        izvodjenje(a2, LocalDateTime.of(2027, 1, 20, 10, 0), "ZAVRSENO");
        izvodjenje(a2, LocalDateTime.of(2027, 3, 9, 8, 30), "ZAVRSENO");
        izvodjenje(a2, LocalDateTime.of(2027, 3, 10, 8, 30), "AKTIVNO");
        izvodjenje(a1, LocalDateTime.of(2027, 9, 30, 23, 59, 59), "ZAVRSENO");  // poslednji trenutak godine
        izvodjenje(a1, LocalDateTime.of(2026, 9, 30, 23, 59, 59), "ZAVRSENO");  // prethodna školska godina
        izvodjenje(a2, LocalDateTime.of(2027, 10, 1, 0, 0), "ZAVRSENO");        // sledeća školska godina

        // A: 7 predavanja od 1. 10. 2026 do kraja nedelje (14. 3. 2027); posle nedelje, prethodna godina i bez datuma ne
        for (LocalDate d : List.of(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 8), LocalDate.of(2026, 11, 12),
                LocalDate.of(2027, 1, 14), LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 8), LocalDate.of(2027, 3, 14))) {
            a.predavanje(null, d);
        }
        a.predavanje(null, LocalDate.of(2027, 3, 15));
        a.predavanje(null, LocalDate.of(2026, 9, 30));
        a.predavanje(null, null);

        // B: 1 prezentacija bez pripreme, 1 slajd, 2 fajla (uz celu prezentaciju), 1 AKTIVNA varijanta, ništa otvoreno,
        // 1 izvođenje, 1 predavanje
        b1 = fb.prezentacija("Stanje B1 " + b.oznaka);
        fb.slajd(b1, "Jedini");
        fb.fajl(b1, null, "tabela.xlsx");
        fb.fajl(b1, null, "uputstvo.docx");
        Long bTip = tip(b.predmetId, null, "PREDAVANJE");
        varijante(bTip, "AKTIVNA", 1);
        izvodjenje(b1, LocalDateTime.of(2027, 2, 2, 12, 0), "ZAVRSENO");
        b.predavanje(null, LocalDate.of(2027, 2, 2));
    }

    @AfterEach
    void tearDown() {
        jdbc.update("delete from stanje_materijala where nedelja in (?, ?)", NEDELJA, NEDELJA.plusWeeks(1));
        for (int i = tipovi.size() - 1; i >= 0; i--) {
            jdbc.update("delete from varijante where grupa_id = ?", tipovi.get(i));
            jdbc.update("delete from grupe_zadataka where id = ?", tipovi.get(i));   // otvorene_teme kaskadom
        }
        a.obrisi();
        b.obrisi();
        c.obrisi();
        fa.ocisti();
        fb.ocisti();
    }

    // ---------------------------------------------------------------- pomoć

    Long umetni(String sql, Object... vrednosti) {
        KeyHolder kljuc = new GeneratedKeyHolder();
        jdbc.update(veza -> {
            PreparedStatement ps = veza.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < vrednosti.length; i++) ps.setObject(i + 1, vrednosti[i]);
            return ps;
        }, kljuc);
        return kljuc.getKey().longValue();
    }

    Long tip(Long predmetId, Long roditeljId, String namena) {
        LocalDateTime t = LocalDateTime.of(2026, 12, 1, 12, 0);
        Long id = umetni("insert into grupe_zadataka (predmet_id, roditelj_id, namena, naziv, rb, polja, kreirano, izmenjeno) "
                + "values (?, ?, ?, ?, ?, '[]', ?, ?)", predmetId, roditeljId, namena, "Tip " + (tipovi.size() + 1),
                tipovi.size() + 1, t, t);
        tipovi.add(id);
        return id;
    }

    void varijante(Long tipId, String status, int koliko) {
        LocalDateTime t = LocalDateTime.of(2026, 12, 1, 12, 0);
        for (int i = 0; i < koliko; i++) {
            jdbc.update("insert into varijante (grupa_id, rb, tekst, odgovori, status, izvor, render_status, kreirano, izmenjeno) "
                    + "values (?, ?, 'Zadatak', '{}', ?, 'RUCNO', 'OK', ?, ?)", tipId, i + 1, status, t, t);
        }
    }

    void otvori(Long grupaId, Long tipId) {
        jdbc.update("insert into otvorene_teme (grupa_id, grupa_zadataka_id, prvi_put, izvor) values (?, ?, ?, 'RUCNO')",
                grupaId, tipId, LocalDateTime.of(2026, 12, 1, 12, 0));
    }

    void izvodjenje(Long prezentacijaId, LocalDateTime pocetak, String status) {
        String kod = String.valueOf(KOD.incrementAndGet());
        umetni("""
                insert into izvodjenja (prezentacija_id, kod, aktivan_kod, cuvanje, status, pocetak, prikaz, korak,
                  rezultati_prikazani, tacan_prikazan, rang_lista_prikazana, ekran, qr_prikazan, telefon_prikaz,
                  detalji_dozvoljeni, takmicenje, verzija)
                values (?, ?, ?, 1, ?, ?, 'PRIJAVA', 0, 0, 0, 0, 'NORMALAN', 0, 'DUGMAD', 1, 0, 1)""",
                prezentacijaId, kod, "AKTIVNO".equals(status) ? kod : null, status, pocetak);
    }

    /** Red stanja predmeta za nedelju ({@code null} kad ga nema). */
    Brojevi red(Long predmetId, LocalDate nedelja) {
        List<Brojevi> redovi = jdbc.query("""
                select predmet_id, prezentacija, slajdova, priprema, fajlova, aktivnih_varijanti, otvorenih_tipova,
                       izvodjenja, predavanja
                from stanje_materijala where predmet_id = ? and nedelja = ?""",
                (rs, i) -> new Brojevi(rs.getLong(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6),
                        rs.getInt(7), rs.getInt(8), rs.getInt(9)), predmetId, nedelja);
        assertTrue(redovi.size() <= 1, "UNIQUE(predmet_id, nedelja)");
        return redovi.isEmpty() ? null : redovi.get(0);
    }

    /** Kad je red stanja upisan ili poslednji put osvežen ({@code upisano}, iz {@code Clock}-a posla). */
    LocalDateTime upisano(Long predmetId, LocalDate nedelja) {
        return jdbc.queryForObject("select upisano from stanje_materijala where predmet_id = ? and nedelja = ?",
                LocalDateTime.class, predmetId, nedelja);
    }

    int redovaPredmeta(Long predmetId) {
        return jdbc.queryForObject("select count(*) from stanje_materijala where predmet_id = ?", Integer.class, predmetId);
    }

    StanjeMaterijalaPosao posaoSa(PlatformTransactionManager tm, Clock sat, UcenjeSvojstva s) {
        return new StanjeMaterijalaPosao(imenovani, tm, sat, s);
    }

    Brojevi ocekivanoA() {
        return new Brojevi(a.predmetId, 2, 3, 1, 1, 4, 5, 6, 7);
    }

    // ---------------------------------------------------------------- testovi

    @Test
    void upisujeJedanRedPoPredmetuINedelji() {
        int upisano = posao.upisi(NEDELJA);

        int predmeta = jdbc.queryForObject("select count(*) from predmeti", Integer.class);
        assertEquals(predmeta, upisano, "red za svaki predmet");
        assertEquals(predmeta, jdbc.queryForObject("select count(*) from stanje_materijala where nedelja = ?", Integer.class,
                NEDELJA));
        assertEquals(ocekivanoA(), red(a.predmetId, NEDELJA));
        assertEquals(new Brojevi(b.predmetId, 1, 1, 0, 2, 1, 0, 1, 1), red(b.predmetId, NEDELJA));
        assertEquals(new Brojevi(c.predmetId, 0, 0, 0, 0, 0, 0, 0, 0), red(c.predmetId, NEDELJA), "predmet bez ičega: nule");

        // drugi prolaz iste nedelje ažurira isti red (isti id), ne dodaje novi
        Long id = jdbc.queryForObject("select id from stanje_materijala where predmet_id = ? and nedelja = ?", Long.class,
                a.predmetId, NEDELJA);
        Long a3 = fa.prezentacija("Stanje A3 " + a.oznaka);
        fa.slajd(a3, "Novi");
        jdbc.update("update varijante set status = 'ARHIVIRANA' where grupa_id = ? and status = 'AKTIVNA' limit 1", tipovi.get(1));
        posao.upisi(NEDELJA);

        assertEquals(1, redovaPredmeta(a.predmetId));
        assertEquals(id, jdbc.queryForObject("select id from stanje_materijala where predmet_id = ? and nedelja = ?", Long.class,
                a.predmetId, NEDELJA));
        assertEquals(new Brojevi(a.predmetId, 3, 4, 1, 1, 3, 5, 6, 7), red(a.predmetId, NEDELJA));
        assertEquals(new Brojevi(b.predmetId, 1, 1, 0, 2, 1, 0, 1, 1), red(b.predmetId, NEDELJA));

        // sledeća nedelja je novi red; prethodni ostaje kakav je bio
        posao.upisi(NEDELJA.plusWeeks(1));
        assertEquals(2, redovaPredmeta(a.predmetId));
        assertEquals(new Brojevi(a.predmetId, 3, 4, 1, 1, 3, 5, 6, 7), red(a.predmetId, NEDELJA));
        assertNotNull(red(a.predmetId, NEDELJA.plusWeeks(1)));
    }

    @Test
    void predavanjaDoKrajaNedeljeIzvodjenjaCeleGodine() {
        // nedelja 1. 3.: predavanja 8. i 14. 3. su posle nje; izvođenja se broje za celu školsku godinu
        posao.upisi(NEDELJA.minusWeeks(1));
        try {
            Brojevi r = red(a.predmetId, NEDELJA.minusWeeks(1));
            assertEquals(5, r.predavanja());
            assertEquals(6, r.izvodjenja());
        } finally {
            jdbc.update("delete from stanje_materijala where nedelja = ?", NEDELJA.minusWeeks(1));
        }
    }

    @Test
    void nedeljaPrekoGraniceSkolskeGodine() {
        // ponedeljak 28. 9. 2026 pripada godini 2025/26; nedelja traje do 4. 10. 2026, ali dani posle 30. 9. su nova godina
        LocalDate granica = LocalDate.of(2026, 9, 28);
        posao.upisi(granica);
        try {
            Brojevi r = red(a.predmetId, granica);
            assertEquals(1, r.predavanja(), "samo 30. 9. 2026");
            assertEquals(1, r.izvodjenja(), "samo 30. 9. 2026 u 23:59:59");
        } finally {
            jdbc.update("delete from stanje_materijala where nedelja = ?", granica);
        }
    }

    @Test
    void nedeljaMoraDaBudePonedeljak() {
        assertThrows(IllegalArgumentException.class, () -> posao.upisi(NEDELJA.plusDays(2)));
        assertNull(red(a.predmetId, NEDELJA.plusDays(2)));
    }

    @Test
    void zakazanoUpisujePonedeljakTekuceNedelje() {
        // nedelja 14. 3. 2027 kasno uveče po beogradskom vremenu: još uvek nedelja koja počinje 8. 3.
        Clock nedeljaUvece = Clock.fixed(LocalDateTime.of(2027, 3, 14, 23, 30).atZone(BEOGRAD).toInstant(), BEOGRAD);
        posaoSa(transakcije, nedeljaUvece, UKLJUCEN).zakazano();
        assertEquals(ocekivanoA(), red(a.predmetId, NEDELJA));
        assertEquals(LocalDateTime.of(2027, 3, 14, 23, 30), upisano(a.predmetId, NEDELJA), "upisano iz sata posla");

        // drugi prolaz iste nedelje osvežava i upisano
        Clock kasnije = Clock.fixed(LocalDateTime.of(2027, 3, 14, 23, 45, 12, 345_000_000).atZone(BEOGRAD).toInstant(), BEOGRAD);
        posaoSa(transakcije, kasnije, UKLJUCEN).zakazano();
        assertEquals(LocalDateTime.of(2027, 3, 14, 23, 45, 12, 345_000_000), upisano(a.predmetId, NEDELJA),
                "drugi prolaz menja upisano, milisekunde ostaju");

        // ponedeljak u 4:30 (cron): nedelja je taj ponedeljak
        Clock ponedeljak = Clock.fixed(LocalDateTime.of(2027, 3, 15, 4, 30).atZone(BEOGRAD).toInstant(), BEOGRAD);
        posaoSa(transakcije, ponedeljak, UKLJUCEN).zakazano();
        assertNotNull(red(a.predmetId, NEDELJA.plusWeeks(1)));
        assertEquals(LocalDateTime.of(2027, 3, 15, 4, 30), upisano(a.predmetId, NEDELJA.plusWeeks(1)));
        assertEquals(2, redovaPredmeta(a.predmetId));
    }

    @Test
    void rasporedPonedeljkomU430() throws Exception {
        Scheduled s = StanjeMaterijalaPosao.class.getMethod("zakazano").getAnnotation(Scheduled.class);
        assertNotNull(s, "zakazano() mora biti @Scheduled");
        // raspored dolazi iz svojstva (u testovima je "-" = isključeno)
        assertTrue(s.cron().matches("\\$\\{gfs\\.ucenje\\.stanje\\.cron(:[^}]*)?}"), s.cron());
        assertEquals(LocalDateTime.of(2027, 3, 15, 4, 30),
                CronExpression.parse(UcenjeSvojstva.PODRAZUMEVANI_CRON).next(LocalDateTime.of(2027, 3, 8, 4, 31)));
    }

    @Test
    void posleStartaUpisujePropustenuNedelju() throws Exception {
        EventListener e = StanjeMaterijalaPosao.class.getMethod("posleStarta").getAnnotation(EventListener.class);
        assertNotNull(e, "posleStarta() mora da sluša start");
        assertArrayEquals(new Class<?>[]{ApplicationReadyEvent.class}, e.value());

        assertTrue(posaoSa(transakcije, SREDA, UKLJUCEN).nadoknadi());

        assertEquals(ocekivanoA(), red(a.predmetId, NEDELJA));
        assertEquals(new Brojevi(c.predmetId, 0, 0, 0, 0, 0, 0, 0, 0), red(c.predmetId, NEDELJA));
        assertEquals(LocalDateTime.of(2027, 3, 10, 12, 0), upisano(a.predmetId, NEDELJA),
                "nadoknađen red (sreda) se razlikuje od ponedeljka u 4:30");
    }

    @Test
    void posleStartaNeDiraNedeljuKojaVecImaRed() {
        posao.upisi(NEDELJA);
        LocalDateTime prvo = upisano(a.predmetId, NEDELJA);
        Long a3 = fa.prezentacija("Stanje A3 " + a.oznaka);   // materijal je posle upisa porastao
        fa.slajd(a3, "Novi");

        assertFalse(posaoSa(transakcije, SREDA, UKLJUCEN).nadoknadi());

        assertEquals(ocekivanoA(), red(a.predmetId, NEDELJA), "red ostaje kakav ga je upisao posao te nedelje");
        assertEquals(prvo, upisano(a.predmetId, NEDELJA));
    }

    @Test
    void posleStartaNistaKadJePosaoUgasen() {
        assertFalse(posao.nadoknadi(), "test svojstva: gfs.ucenje.stanje.cron=-");
        assertFalse(posaoSa(transakcije, SREDA, UGASEN).nadoknadi());
        assertNull(red(a.predmetId, NEDELJA));
    }

    @Test
    void padSeSamoZapisuje(CapturedOutput izlaz) {
        PlatformTransactionManager pada = mock(PlatformTransactionManager.class);
        when(pada.getTransaction(any())).thenThrow(new CannotCreateTransactionException("baza ne odgovara: tajna-vrednost"));
        Clock sat = Clock.fixed(LocalDateTime.of(2027, 3, 10, 12, 0).atZone(BEOGRAD).toInstant(), BEOGRAD);

        StanjeMaterijalaPosao pao = posaoSa(pada, sat, UKLJUCEN);
        assertDoesNotThrow(pao::zakazano);
        assertDoesNotThrow(pao::posleStarta);   // nema reda za nedelju, nadoknada pokušava i pada

        List<String> upozorenja = izlaz.getOut().lines().filter(l -> l.contains("Stanje materijala nije upisano")).toList();
        assertEquals(2, upozorenja.size(), izlaz.getOut());
        for (String u : upozorenja) {
            assertTrue(u.contains("WARN"), u);
            assertTrue(u.endsWith("Stanje materijala nije upisano: CannotCreateTransactionException"), u);
        }
        assertFalse(izlaz.getOut().contains("tajna-vrednost"), "poruka greške ne ide u log");
        assertNull(red(a.predmetId, NEDELJA));
    }
}
