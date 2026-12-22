package tri.novica.gfssystem.service.fajltest;

import org.junit.jupiter.api.Test;
import tri.novica.gfssystem.exceptions.SystemException;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

/** Privremeni ispitni fajlovi: id važi jednom, fajl bez uvoza ističe, ukupna veličina je ograničena. */
class OtpremljeniFajloviTest {

    private Instant sada = Instant.parse("2026-12-22T20:00:00Z");
    private final OtpremljeniFajlovi fajlovi = new OtpremljeniFajlovi(new Clock() {
        @Override public ZoneId getZone() { return ZoneId.of("Europe/Belgrade"); }
        @Override public Clock withZone(ZoneId z) { return this; }
        @Override public Instant instant() { return sada; }
    });

    @Test
    void idVaziJednom() {
        String id = fajlovi.primi("C:\\ispit\\pocetni.docx", ProbniTest.pocetni()).id();
        FajlDokument f = fajlovi.uzmi(id);
        assertEquals("pocetni.docx", f.naziv());
        assertArrayEquals(ProbniTest.pocetni(), f.sadrzaj());
        assertNull(fajlovi.uzmi(id));
        assertNull(fajlovi.uzmi(null));
    }

    @Test
    void bezUvozaIstice() {
        String id = fajlovi.primi("a.docx", ProbniTest.pocetni()).id();
        sada = sada.plus(OtpremljeniFajlovi.TRAJE);
        assertNull(fajlovi.uzmi(id));
        String drugi = fajlovi.primi("a.docx", ProbniTest.pocetni()).id();
        sada = sada.plus(OtpremljeniFajlovi.TRAJE).minus(Duration.ofSeconds(1));
        assertNotNull(fajlovi.uzmi(drugi));
    }

    @Test
    void granicaUkupneVelicineSeOslobadjaIstekom() {
        long stane = OtpremljeniFajlovi.MAX_UKUPNO / ProbniTest.pocetni().length;
        for (long i = 0; i < stane; i++) fajlovi.primi("a.docx", ProbniTest.pocetni());
        assertEquals(409, assertThrows(SystemException.class, () -> fajlovi.primi("a.docx", ProbniTest.pocetni())).getCode());
        sada = sada.plus(OtpremljeniFajlovi.TRAJE);
        assertNotNull(fajlovi.primi("a.docx", ProbniTest.pocetni()));
    }

    @Test
    void primaSamoWord() {
        assertThrows(SystemException.class, () -> fajlovi.primi("a.docx", "tekst".getBytes(StandardCharsets.UTF_8)));
        assertThrows(SystemException.class, () -> fajlovi.primi("a.docx", new byte[0]));
    }
}
