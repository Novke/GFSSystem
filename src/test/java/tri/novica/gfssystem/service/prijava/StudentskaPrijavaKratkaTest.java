package tri.novica.gfssystem.service.prijava;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import tri.novica.gfssystem.entity.Student;
import tri.novica.gfssystem.entity.prijava.NacinPrijave;
import tri.novica.gfssystem.entity.prijava.StudentskiUredjaj;
import tri.novica.gfssystem.repository.StudentRepository;
import tri.novica.gfssystem.repository.prijava.SpoljniIdentitetRepository;
import tri.novica.gfssystem.repository.prijava.StudentskiUredjajRepository;
import tri.novica.gfssystem.repository.push.PushPretplataRepository;
import tri.novica.gfssystem.security.GfsAutentikacijaFilter;
import tri.novica.gfssystem.security.Kolacici;
import tri.novica.gfssystem.security.StudentAutentikacija;
import tri.novica.gfssystem.service.uzivo.TokenHash;
import tri.novica.gfssystem.utility.TokenGenerator;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Kratka sesija studenta (spec prijave na računaru 3): KOD uređaj čiji {@code istice} nije više od jednog dana posle
 * {@code prviUlaz} je kratak, kolačić mu je sesijski ({@link StudentskaPrijava#DO_ZATVARANJA}), a {@code potvrdi} mu ne
 * pomera {@code istice}. Bez Spring-a i bez baze: i {@code prijaviKratko} i obnova kolačića u {@link GfsAutentikacijaFilter}
 * idu kroz pravi kod sa mokovanim repozitorijumima.
 */
class StudentskaPrijavaKratkaTest {

    private static final Clock SAT = Clock.fixed(Instant.parse("2030-01-10T09:00:00Z"), ZoneId.of("Europe/Belgrade"));
    /** {@code LocalDateTime.now(SAT)}: 09:00 UTC je 10:00 u Beogradu (zimsko vreme). */
    private static final LocalDateTime SADA = LocalDateTime.of(2030, 1, 10, 10, 0);

    private final StudentskiUredjajRepository uredjaji = mock(StudentskiUredjajRepository.class);
    private final StudentRepository studenti = mock(StudentRepository.class);

    @AfterEach
    void ocistiKontekst() {
        SecurityContextHolder.clearContext();
    }

    private StudentskaPrijava prijava(Duration kratkaTrajanje) {
        return new StudentskaPrijava(uredjaji, mock(PushPretplataRepository.class), studenti,
                mock(SpoljniIdentitetRepository.class), new TokenGenerator(), mock(MaskaMejla.class), SAT,
                Duration.ofHours(12), Duration.ofHours(4), kratkaTrajanje);
    }

    private static StudentskiUredjaj uredjaj(NacinPrijave nacin, LocalDateTime prviUlaz, LocalDateTime istice) {
        StudentskiUredjaj u = new StudentskiUredjaj();
        u.setId(7L);
        u.setNacin(nacin);
        u.setPrviUlaz(prviUlaz);
        u.setPoslednjiUlaz(prviUlaz);
        u.setIstice(istice);
        return u;
    }

    @Test
    void kratkaJeKodDoJednogDana() {
        LocalDateTime prvi = SADA;
        assertTrue(StudentskaPrijava.kratka(uredjaj(NacinPrijave.KOD, prvi, prvi.plusHours(12))));
        assertTrue(StudentskaPrijava.kratka(uredjaj(NacinPrijave.KOD, prvi, prvi.plusDays(1))));
        assertFalse(StudentskaPrijava.kratka(uredjaj(NacinPrijave.KOD, prvi, prvi.plusDays(1).plusSeconds(1))));
        assertFalse(StudentskaPrijava.kratka(uredjaj(NacinPrijave.KOD, prvi, prvi.plusDays(365))));
        assertFalse(StudentskaPrijava.kratka(uredjaj(NacinPrijave.LTI, prvi, prvi.plusHours(12))), "LTI se ne menja");
        assertFalse(StudentskaPrijava.kratka(uredjaj(NacinPrijave.RACUNAR, prvi, prvi.plusHours(4))));
    }

    @Test
    void trajanjeKolacica() {
        StudentskaPrijava p = prijava(Duration.ofHours(12));
        Duration kratak = p.trajanjeKolacica(uredjaj(NacinPrijave.KOD, SADA, SADA.plusHours(12)));
        assertEquals(StudentskaPrijava.DO_ZATVARANJA, kratak);
        assertTrue(kratak.isNegative());
        assertEquals(Duration.ofDays(365), p.trajanjeKolacica(uredjaj(NacinPrijave.KOD, SADA, SADA.plusDays(365))));
        assertEquals(Duration.ofHours(12), p.trajanjeKolacica(uredjaj(NacinPrijave.LTI, SADA, SADA.plusHours(12))));
        assertEquals(Duration.ofHours(4), p.trajanjeKolacica(uredjaj(NacinPrijave.RACUNAR, SADA, SADA.plusHours(4))));
    }

    @Test
    void kratkaTrajanjeSeProveravaUKonstruktoru() {
        for (Duration losa : new Duration[]{Duration.ZERO, Duration.ofHours(-1), Duration.parse("P1DT1S")}) {
            IllegalStateException e = assertThrows(IllegalStateException.class, () -> prijava(losa), losa.toString());
            assertTrue(e.getMessage().contains("gfs.nalog.kratka-trajanje"), e.getMessage());
        }
        assertDoesNotThrow(() -> prijava(Duration.parse("P1D")));
        assertDoesNotThrow(() -> prijava(Duration.parse("PT12H")));
    }

    @Test
    void doZatvaranjaNePiseMaxAgeNiExpires() {
        String kolacic = ResponseCookie.from("gfs_student", "x").maxAge(StudentskaPrijava.DO_ZATVARANJA)
                .httpOnly(true).path("/").sameSite("Lax").build().toString();
        assertFalse(kolacic.contains("Max-Age"), kolacic);
        assertFalse(kolacic.contains("Expires"), kolacic);
        assertTrue(kolacic.contains("HttpOnly"), kolacic);
        assertTrue(kolacic.contains("SameSite=Lax"), kolacic);
    }

    @Test
    void potvrdiNeProduzavaKratak() {
        LocalDateTime prvi = SADA.minusHours(1);
        StudentskiUredjaj u = uredjaj(NacinPrijave.KOD, prvi, prvi.plusHours(12));
        u.setPoslednjiUlaz(SADA.minusMinutes(11));
        when(uredjaji.findByTokenHes(any())).thenReturn(Optional.of(u));

        Optional<StudentskiUredjaj> nadjen = prijava(Duration.ofHours(12)).potvrdi(new TokenGenerator().novi());

        assertTrue(nadjen.isPresent());
        assertEquals(SADA, u.getPoslednjiUlaz());
        assertEquals(prvi.plusHours(12), u.getIstice());
        verify(uredjaji, times(1)).save(u);
    }

    @Test
    void potvrdiProduzavaDugKod() {
        LocalDateTime prvi = SADA.minusHours(1);
        StudentskiUredjaj u = uredjaj(NacinPrijave.KOD, prvi, prvi.plusDays(365));
        u.setPoslednjiUlaz(SADA.minusMinutes(11));
        when(uredjaji.findByTokenHes(any())).thenReturn(Optional.of(u));

        Optional<StudentskiUredjaj> nadjen = prijava(Duration.ofHours(12)).potvrdi(new TokenGenerator().novi());

        assertTrue(nadjen.isPresent());
        assertEquals(SADA, u.getPoslednjiUlaz());
        assertEquals(SADA.plusDays(365), u.getIstice());
        verify(uredjaji, times(1)).save(u);
    }

    private static Student student(long id) {
        Student s = new Student();
        s.setId(id);
        return s;
    }

    /** Jedini {@code Set-Cookie} za {@code gfs_student} u odgovoru. */
    private static String kolacicStudenta(MockHttpServletResponse res) {
        List<String> svi = res.getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(h -> h.startsWith(Kolacici.STUDENT + "=")).toList();
        assertEquals(1, svi.size(), svi.toString());
        return svi.get(0);
    }

    @Test
    void prijaviKratkoPraviKodUredjajDo12hISesijskiKolacic() {
        when(studenti.findById(42L)).thenReturn(Optional.of(student(42L)));
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/public/nalog/prijava");
        MockHttpServletResponse res = new MockHttpServletResponse();

        prijava(Duration.ofHours(12)).prijaviKratko(42L, req, res);

        ArgumentCaptor<StudentskiUredjaj> sacuvan = ArgumentCaptor.forClass(StudentskiUredjaj.class);
        verify(uredjaji).save(sacuvan.capture());
        StudentskiUredjaj u = sacuvan.getValue();
        assertEquals(NacinPrijave.KOD, u.getNacin());
        assertEquals(SADA, u.getPrviUlaz());
        assertEquals(SADA.plusHours(12), u.getIstice(), "istice = prijava + gfs.nalog.kratka-trajanje");
        assertTrue(StudentskaPrijava.kratka(u));

        String kolacic = kolacicStudenta(res);
        assertFalse(kolacic.contains("Max-Age"), kolacic);
        assertFalse(kolacic.contains("Expires"), kolacic);
        assertTrue(kolacic.contains("HttpOnly"), kolacic);
        assertTrue(kolacic.contains("SameSite=Lax"), kolacic);
        String token = kolacic.substring(Kolacici.STUDENT.length() + 1, kolacic.indexOf(';'));
        assertEquals(TokenHash.od(token), u.getTokenHes(), "u bazi je hash tokena iz kolačića");
    }

    @Test
    void prijaviObicnoPisePunMaxAge() {
        when(studenti.findById(42L)).thenReturn(Optional.of(student(42L)));
        MockHttpServletResponse res = new MockHttpServletResponse();

        prijava(Duration.ofHours(12)).prijavi(42L, NacinPrijave.KOD, new MockHttpServletRequest("POST", "/public/nalog/prijava"), res);

        ArgumentCaptor<StudentskiUredjaj> sacuvan = ArgumentCaptor.forClass(StudentskiUredjaj.class);
        verify(uredjaji).save(sacuvan.capture());
        assertEquals(SADA.plusDays(365), sacuvan.getValue().getIstice());
        assertFalse(StudentskaPrijava.kratka(sacuvan.getValue()));
        assertTrue(kolacicStudenta(res).contains("Max-Age=31536000"), kolacicStudenta(res));
    }

    /** Obnova u filteru posle 11 min: kratak uređaj dobija nov kolačić, ali opet bez {@code Max-Age} i bez pomeranja {@code istice}. */
    @Test
    void obnovaUFilteruOstavljaKratakSesijski() throws Exception {
        LocalDateTime prvi = SADA.minusHours(1);
        StudentskiUredjaj u = uredjaj(NacinPrijave.KOD, prvi, prvi.plusHours(12));
        u.setStudent(student(42L));
        u.setPoslednjiUlaz(SADA.minusMinutes(11));

        MockHttpServletResponse res = obnovi(u);

        assertEquals(SADA, u.getPoslednjiUlaz());
        assertEquals(prvi.plusHours(12), u.getIstice());
        String kolacic = kolacicStudenta(res);
        assertFalse(kolacic.contains("Max-Age"), kolacic);
        assertFalse(kolacic.contains("Expires"), kolacic);
        StudentAutentikacija a = assertInstanceOf(StudentAutentikacija.class, SecurityContextHolder.getContext().getAuthentication());
        assertEquals(42L, a.studentId());
    }

    @Test
    void obnovaUFilteruDugKodDobijaPunMaxAge() throws Exception {
        LocalDateTime prvi = SADA.minusHours(1);
        StudentskiUredjaj u = uredjaj(NacinPrijave.KOD, prvi, prvi.plusDays(365));
        u.setStudent(student(42L));
        u.setPoslednjiUlaz(SADA.minusMinutes(11));

        MockHttpServletResponse res = obnovi(u);

        assertEquals(SADA.plusDays(365), u.getIstice());
        assertTrue(kolacicStudenta(res).contains("Max-Age=31536000"), kolacicStudenta(res));
    }

    private MockHttpServletResponse obnovi(StudentskiUredjaj u) throws Exception {
        when(uredjaji.findByTokenHes(any())).thenReturn(Optional.of(u));
        GfsAutentikacijaFilter filter = new GfsAutentikacijaFilter(mock(NastavnikSesijaServis.class),
                prijava(Duration.ofHours(12)), SAT);
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/public/nalog/ja");
        req.setCookies(new Cookie(Kolacici.STUDENT, new TokenGenerator().novi()));
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        assertNotNull(SecurityContextHolder.getContext().getAuthentication(), "uređaj važi, zahtev je prijavljen");
        return res;
    }
}
