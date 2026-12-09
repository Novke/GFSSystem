package tri.novica.gfssystem.service.test;

import org.junit.jupiter.api.Test;
import tri.novica.gfssystem.entity.test.StanjePrimerka;
import tri.novica.gfssystem.entity.test.TestDogadjaj;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** „Student je SADA van testa“: poslednji NAPUSTIO bez VRATIO posle njega, samo za primerak U_TOKU. */
class NapoljuOdTest {
    static final Clock SAT = Clock.fixed(Instant.parse("2026-12-09T09:00:00Z"), ZoneId.of("UTC"));
    static final LocalDateTime T = LocalDateTime.of(2026, 12, 9, 10, 0);

    static TestDogadjaj d(String vrsta, int sekunde) {
        TestDogadjaj x = new TestDogadjaj();
        x.setVrsta(vrsta);
        x.setVreme(T.plusSeconds(sekunde));
        return x;
    }

    @Test
    void napustioPaNista_dajeBroj() {
        Long ms = OnlineTestService.napoljuOdMs(StanjePrimerka.U_TOKU, List.of(d("NAPUSTIO", 5)), SAT);
        assertEquals(T.plusSeconds(5).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli(), ms);
    }

    @Test
    void napustioPaVratio_dajeNull() {
        assertNull(OnlineTestService.napoljuOdMs(StanjePrimerka.U_TOKU, List.of(d("NAPUSTIO", 5), d("VRATIO", 20)), SAT));
    }

    @Test
    void vratioPaOpetNapustio_dajeDrugiIzlazak() {
        Long ms = OnlineTestService.napoljuOdMs(StanjePrimerka.U_TOKU,
                List.of(d("NAPUSTIO", 5), d("VRATIO", 20), d("PREUZEO", 25), d("NAPUSTIO", 40)), SAT);
        assertEquals(T.plusSeconds(40).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli(), ms);
    }

    @Test
    void predatPrimerak_dajeNull() {
        assertNull(OnlineTestService.napoljuOdMs(StanjePrimerka.PREDAT, List.of(d("NAPUSTIO", 5)), SAT));
    }

    @Test
    void bezZnakova_dajeNull() {
        assertNull(OnlineTestService.napoljuOdMs(StanjePrimerka.U_TOKU, List.of(), SAT));
    }

    @Test
    void napustioPaPreuzeoNaDrugomRacunaru_dajeNull() {
        assertNull(OnlineTestService.napoljuOdMs(StanjePrimerka.U_TOKU, List.of(d("USAO", 0), d("NAPUSTIO", 5), d("PREUZEO", 30)), SAT));
    }
}
