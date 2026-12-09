package tri.novica.gfssystem.service.test;

import org.junit.jupiter.api.Test;
import tri.novica.gfssystem.dto.test.online.TestUTokuInfo;
import tri.novica.gfssystem.repository.test.TestSmenaRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Da li je u toku test samo na računaru (spec prijave na računaru 4.2): jedan upit sa granicom od 12 h, keš u memoriji
 * 10 s ({@code [od, od + 10 s)}), bez baze (repozitorijum je mok, sat se pomera ručno).
 */
class TestUTokuServisTest {

    static final ZoneId ZONA = ZoneId.of("Europe/Belgrade");
    static final LocalDateTime POCETAK = LocalDateTime.of(2030, 1, 10, 10, 0);

    /** Sat koji test pomera ručno. */
    static final class Sat extends Clock {
        private Instant sada = POCETAK.atZone(ZONA).toInstant();

        void pomeri(Duration d) {
            sada = sada.plus(d);
        }

        @Override public ZoneId getZone() { return ZONA; }
        @Override public Clock withZone(ZoneId z) { return this; }
        @Override public Instant instant() { return sada; }
    }

    final TestSmenaRepository smene = mock(TestSmenaRepository.class);
    final Sat sat = new Sat();
    final TestUTokuServis servis = new TestUTokuServis(smene, sat);

    @Test
    void pitaBazuSaGranicom12h() {
        when(smene.postojiOtvorenUlazSamoRacunar(any())).thenReturn(true);

        assertEquals(new TestUTokuInfo(true), servis.stanje());

        verify(smene).postojiOtvorenUlazSamoRacunar(LocalDateTime.of(2030, 1, 9, 22, 0));
        verifyNoMoreInteractions(smene);
    }

    @Test
    void kesVazi10Sekundi() {
        when(smene.postojiOtvorenUlazSamoRacunar(any())).thenReturn(false, true);

        assertFalse(servis.stanje().naRacunaru());
        verify(smene, times(1)).postojiOtvorenUlazSamoRacunar(any());

        sat.pomeri(Duration.ofMillis(9_999));
        assertFalse(servis.stanje().naRacunaru());
        verify(smene, times(1)).postojiOtvorenUlazSamoRacunar(any());

        sat.pomeri(Duration.ofMillis(1));
        assertTrue(servis.stanje().naRacunaru());
        verify(smene, times(2)).postojiOtvorenUlazSamoRacunar(any());
        // granica novog upita je pomerena sa satom: sada − 12 h
        verify(smene).postojiOtvorenUlazSamoRacunar(LocalDateTime.of(2030, 1, 9, 22, 0, 10));
    }

    @Test
    void kesNeVaziUnazad() {
        when(smene.postojiOtvorenUlazSamoRacunar(any())).thenReturn(false, true);

        assertFalse(servis.stanje().naRacunaru());
        sat.pomeri(Duration.ofMillis(-1));
        assertTrue(servis.stanje().naRacunaru());
        verify(smene, times(2)).postojiOtvorenUlazSamoRacunar(any());
    }

    @Test
    void konstante() {
        assertEquals(Duration.ofSeconds(10), TestUTokuServis.KES);
        assertEquals(Duration.ofHours(12), TestUTokuServis.PROZOR);
    }
}
