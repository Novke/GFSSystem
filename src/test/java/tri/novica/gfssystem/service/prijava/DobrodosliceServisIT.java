package tri.novica.gfssystem.service.prijava;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tri.novica.gfssystem.dto.prijava.DobrodoslicaInfo;
import tri.novica.gfssystem.entity.Student;
import tri.novica.gfssystem.entity.prijava.VrstaPokusaja;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.StudentRepository;
import tri.novica.gfssystem.service.mejl.LazniMejlServis;
import tri.novica.gfssystem.service.mejl.MejlPoruka;
import tri.novica.gfssystem.service.uzivo.TokenHash;
import tri.novica.gfssystem.utility.TokenGenerator;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link DobrodosliceServis} nad pravom MySQL bazom, sa lažnim mejlom i pomerljivim satom (spec mejla dobrodošlice): slanje
 * sa kartice (503, 429 u kanti {@code KOD_SA_KARTICE}, 404, 409, nov poziv poništava stari, u bazi samo heš) i trošenje
 * linka (jednom, isti 410 za sve neuspehe, 429 po IP-u u kanti {@code KOD_GRESKA_IP}, dva istovremena klika). Bez
 * {@code @Transactional}: servis sam vodi transakcije.
 */
@SpringBootTest
@Import({PrijavaSatConfig.class, LazniMejlServis.class})
@ExtendWith(OutputCaptureExtension.class)
class DobrodosliceServisIT {

    static final Pattern TOKEN = Pattern.compile("/student/dobrodoslica#([A-Za-z0-9]{32})");
    static final String ISTEKAO = "Link je istekao ili je već iskorišćen.";
    static final String PREVISE = "Previše pokušaja. Pokušaj ponovo kasnije.";

    @Autowired DobrodosliceServis servis;
    @Autowired StudentRepository studentRepository;
    @Autowired PokusajiServis pokusaji;
    @Autowired LazniMejlServis mejl;
    @Autowired PomerljivSat sat;
    @Autowired JdbcTemplate jdbc;

    TestStudenti studenti;
    final List<String> ipovi = new ArrayList<>();
    final List<Long> grupe = new ArrayList<>();
    final List<Long> predmeti = new ArrayList<>();

    @BeforeEach
    void setUp() {
        sat.postavi(Instant.now().truncatedTo(ChronoUnit.MILLIS));
        mejl.ocisti();
        studenti = new TestStudenti(studentRepository, jdbc);
        jdbc.update("delete from pokusaji where vrsta = 'KOD_SA_KARTICE'");
    }

    @AfterEach
    void ocisti() {
        mejl.ocisti();
        studenti.obrisi();
        jdbc.update("delete from pokusaji where vrsta = 'KOD_SA_KARTICE'");
        for (String ip : ipovi) {
            jdbc.update("delete from pokusaji where kljuc = ?", ip);
        }
        for (Long g : grupe) {
            jdbc.update("delete from predavanja where grupa_id = ?", g);
            jdbc.update("delete from grupe where id = ?", g);
        }
        for (Long p : predmeti) {
            jdbc.update("delete from predmeti where id = ?", p);
        }
    }

    // ---------------------------------------------------------------- pomoćnici

    String noviIp() {
        String ip = "t8-" + UUID.randomUUID().toString().substring(0, 8);
        ipovi.add(ip);
        return ip;
    }

    LocalDateTime sada() {
        return LocalDateTime.now(sat);
    }

    static String tokenIz(MejlPoruka p) {
        Matcher m = TOKEN.matcher(p.telo());
        assertTrue(m.find(), "mejl nema link sa tokenom");
        return m.group(1);
    }

    /** Šalje dobrodošlicu i vraća token iz (poslednjeg) mejla. */
    String posalji(Student s) {
        int pre = mejl.poslate().size();
        servis.posalji(s.getId());
        return tokenIz(mejl.cekaj(pre + 1).get(pre));
    }

    static SystemException greska(Runnable r) {
        return assertThrows(SystemException.class, r::run);
    }

    int poziva(Student s) {
        return jdbc.queryForObject("select count(*) from pozivi_studenata where student_id = ?", Integer.class, s.getId());
    }

    long brojSaKartice() {
        return pokusaji.broj(VrstaPokusaja.KOD_SA_KARTICE, "ukupno", Duration.ofHours(1));
    }

    long greskeIp(String ip) {
        return pokusaji.broj(VrstaPokusaja.KOD_GRESKA_IP, ip, Duration.ofHours(1));
    }

    Long grupaSaPredmetom(String nazivPredmeta) {
        String oznaka = UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("insert into grupe (naziv, godina_upisa) values (?, 2026)", "DB-" + oznaka);
        Long g = jdbc.queryForObject("select id from grupe where naziv = ?", Long.class, "DB-" + oznaka);
        grupe.add(g);
        jdbc.update("insert into predmeti (naziv) values (?)", nazivPredmeta);
        Long p = jdbc.queryForObject("select max(id) from predmeti where naziv = ?", Long.class, nazivPredmeta);
        predmeti.add(p);
        jdbc.update("insert into predavanja (predmet_id, grupa_id, rb, datum, tema, posecenost, zavrseno) "
                + "values (?, ?, 1, ?, 'Uvod', 0, 1)", p, g, java.sql.Date.valueOf(sada().toLocalDate()));
        return g;
    }

    // ---------------------------------------------------------------- posalji

    @Test
    void bezSmtpJe503INistaSeNeUpisuje() {
        Student s = studenti.napravi("ana@example.test");
        mejl.dostupan(false);
        SystemException e = greska(() -> servis.posalji(s.getId()));
        assertEquals(503, e.getCode());
        assertEquals(0, poziva(s));
        assertEquals(0, brojSaKartice());
    }

    @Test
    void pragKarticeJeZajednickiSaPosaljiKod() {
        Student s = studenti.napravi("ana@example.test");
        for (int i = 0; i < 20; i++) {
            jdbc.update("insert into pokusaji (vrsta, kljuc, vreme) values ('KOD_SA_KARTICE', 'ukupno', ?)",
                    Timestamp.valueOf(sada().minusMinutes(5)));
        }
        SystemException e = greska(() -> servis.posalji(s.getId()));
        assertEquals(429, e.getCode());
        assertEquals(PREVISE, e.getMessage());
        assertEquals(0, poziva(s));
        assertTrue(mejl.poslate().isEmpty());
    }

    @Test
    void nepostojeciJe404ABezMejla409() {
        SystemException nema = greska(() -> servis.posalji(-7L));
        assertEquals(404, nema.getCode());
        assertEquals("Ne postoji.", nema.getMessage());

        for (String bezMejla : new String[]{null, "   "}) {
            Student s = studenti.napravi(bezMejla);
            SystemException e = greska(() -> servis.posalji(s.getId()));
            assertEquals(409, e.getCode());
            assertEquals("Student nema mejl.", e.getMessage());
            assertEquals(0, poziva(s));
        }
        assertEquals(0, brojSaKartice(), "neuspelo slanje se ne broji");
        assertTrue(mejl.poslate().isEmpty());
    }

    @Test
    void slanjeCuvaSamoHesVracaMaskuIRokIBrojiUKantiKartice(CapturedOutput izlaz) {
        Student s = studenti.napravi(" Ana.Anic@Example.test ");
        DobrodoslicaInfo info = servis.posalji(s.getId());

        assertEquals("a***@example.test", info.mejl());
        assertEquals(sada().plusDays(7), info.istice());
        MejlPoruka m = mejl.cekaj(1).getFirst();
        assertEquals("Ana.Anic@Example.test", m.za());
        assertEquals("Dobrodošlica u GFS", m.naslov());
        String token = tokenIz(m);
        assertTrue(TokenGenerator.FORMAT.matcher(token).matches());
        assertTrue(m.telo().contains("Link važi do " + sada().plusDays(7).getDayOfMonth() + ". "), m.telo());

        // u bazi samo heš baš tog tokena, nikad sam token
        assertEquals(1, jdbc.queryForObject("select count(*) from pozivi_studenata where student_id = ? and token_hes = ? "
                + "and iskoriscen is null and ponisten is null", Integer.class, s.getId(), TokenHash.od(token)));
        assertEquals(0, jdbc.queryForObject("select count(*) from pozivi_studenata where token_hes = ?", Integer.class, token));
        assertEquals(1, brojSaKartice());

        // log: samo id-jevi
        assertTrue(izlaz.getAll().contains("Dobrodošlica poslata, student=" + s.getId()), izlaz.getAll());
        assertFalse(izlaz.getAll().contains(token), "token u logu");
        assertFalse(izlaz.getAll().contains("Ana.Anic"), "mejl u logu");
    }

    @Test
    void pozdravJeVokativKadJeUpisanInaceIme() {
        Student bez = studenti.napravi("ivan.bez@example.test");
        studenti.imenuj(bez, "Ivan", null);
        servis.posalji(bez.getId());
        assertTrue(mejl.cekaj(1).getFirst().telo().startsWith("Zdravo, Ivan!"), mejl.poslate().getFirst().telo());

        mejl.ocisti();
        Student sa = studenti.napravi("ivan.sa@example.test");
        studenti.imenuj(sa, "Ivan", "Ivane");
        servis.posalji(sa.getId());
        MejlPoruka m = mejl.cekaj(1).getFirst();
        assertTrue(m.telo().startsWith("Zdravo, Ivane!"), m.telo());
        assertTrue(m.html().contains("Zdravo, Ivane!"));
    }

    @Test
    void novPozivPonistavaStari() {
        Student s = studenti.napravi("ana@example.test");
        String prvi = posalji(s);
        String drugi = posalji(s);
        assertNotEquals(prvi, drugi);

        SystemException e = greska(() -> servis.iskoristi(prvi, noviIp()));
        assertEquals(410, e.getCode());
        assertEquals(ISTEKAO, e.getMessage());
        assertEquals(s.getId(), servis.iskoristi(drugi, noviIp()));
        assertEquals(2, brojSaKartice());
    }

    @Test
    void mejlNosiPredmeteGrupeIIndeksSamoUJavnomObliku() {
        Long g = grupaSaPredmetom("Dobrodošlica predmet " + UUID.randomUUID().toString().substring(0, 4));
        String predmet = jdbc.queryForObject("select naziv from predmeti where id = ?", String.class, predmeti.getFirst());
        Student javni = studenti.napravi("GD" + (100 + (int) (Math.random() * 800)), 2077, "gd@example.test");
        jdbc.update("update studenti set grupa_id = ? where id = ?", g, javni.getId());
        String broj = javni.getIndeks().substring(2);

        servis.posalji(javni.getId());
        String t = mejl.cekaj(1).getFirst().telo();
        assertTrue(t.contains("za predmet „" + predmet + "“."), t);
        assertTrue(t.contains("upiši smer GD, broj " + broj + " i godinu 2077, pa upiši kod"), t);

        // stari indeks (nije GD + 1-3 cifre), bez grupe: bez rečenice o predmetu i bez broja indeksa
        Student stari = studenti.napravi("ana@example.test");
        servis.posalji(stari.getId());
        String t2 = mejl.cekaj(2).get(1).telo();
        assertFalse(t2.contains("za predmet"), t2);
        assertTrue(t2.contains("upiši svoj broj indeksa i godinu upisa"), t2);
        assertFalse(t2.contains("upiši smer"), t2);
    }

    // ---------------------------------------------------------------- iskoristi

    @Test
    void linkRadiJednom() {
        Student s = studenti.napravi("ana@example.test");
        String token = posalji(s);
        String ip = noviIp();

        assertEquals(s.getId(), servis.iskoristi(token, ip));
        assertEquals(sada(), jdbc.queryForObject("select iskoriscen from pozivi_studenata where token_hes = ?",
                LocalDateTime.class, TokenHash.od(token)));
        assertEquals(0, greskeIp(ip));

        SystemException e = greska(() -> servis.iskoristi(token, ip));
        assertEquals(410, e.getCode());
        assertEquals(ISTEKAO, e.getMessage());
        assertEquals(1, greskeIp(ip));
    }

    @Test
    void istekaoNepoznatIPogresanFormatSuIsti410IBrojeSe() {
        Student s = studenti.napravi("ana@example.test");
        String token = posalji(s);
        String ip = noviIp();

        sat.pomeri(Duration.ofDays(7));   // tačno na roku: više ne važi
        for (String t : new String[]{token, new TokenGenerator().novi(), "kratak", "", null, token + "x"}) {
            SystemException e = greska(() -> servis.iskoristi(t, ip));
            assertEquals(410, e.getCode(), String.valueOf(t));
            assertEquals(ISTEKAO, e.getMessage());
        }
        assertEquals(6, greskeIp(ip));
        assertNull(jdbc.queryForObject("select iskoriscen from pozivi_studenata where token_hes = ?",
                LocalDateTime.class, TokenHash.od(token)));
    }

    @Test
    void posleDvadesetGresakaPoIpJe429PreProvereTokena() {
        Student s = studenti.napravi("ana@example.test");
        String token = posalji(s);
        String ip = noviIp();
        for (int i = 0; i < 20; i++) {
            String los = new TokenGenerator().novi();
            assertEquals(410, greska(() -> servis.iskoristi(los, ip)).getCode());
        }
        SystemException e = greska(() -> servis.iskoristi(token, ip));
        assertEquals(429, e.getCode());
        assertEquals(PREVISE, e.getMessage());
        // ispravan link nije potrošen, sa drugog IP-a radi
        assertEquals(s.getId(), servis.iskoristi(token, noviIp()));
    }

    @Test
    void dvaIstovremenaKlikaPrijavljujuNajviseJednom() throws Exception {
        Student s = studenti.napravi("ana@example.test");
        String token = posalji(s);
        int n = 4;
        ExecutorService ex = Executors.newFixedThreadPool(n);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> rezultati = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String ip = noviIp();
                rezultati.add(ex.submit(() -> {
                    start.await();
                    try {
                        servis.iskoristi(token, ip);
                        return 204;
                    } catch (SystemException e) {
                        return e.getCode();
                    }
                }));
            }
            start.countDown();
            int uspeha = 0;
            int isteklo = 0;
            for (Future<Integer> f : rezultati) {
                int kod = f.get(30, TimeUnit.SECONDS);
                if (kod == 204) uspeha++;
                if (kod == 410) isteklo++;
            }
            assertEquals(1, uspeha);
            assertEquals(n - 1, isteklo);
        } finally {
            ex.shutdownNow();
        }
    }
}
