package tri.novica.gfssystem.utility;

import org.junit.jupiter.api.Test;
import tri.novica.gfssystem.exceptions.SystemException;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class IspitTest {

    static final LocalDate DAN = LocalDate.of(2026, 12, 9);

    @Test
    void trimujeNazivIPustaDatum() {
        assertEquals(new Ispit.Oznaka("1. kolokvijum", DAN), Ispit.proveri("  1. kolokvijum \t", DAN));
        assertEquals(new Ispit.Oznaka("Teorija, 1. kolokvijum", null), Ispit.proveri("Teorija, 1. kolokvijum", null));
        assertEquals(new Ispit.Oznaka("x".repeat(80), null), Ispit.proveri("x".repeat(80), null));
        // 80 znakova van BMP-a je i dalje 80 (kolona broji znakove, ne UTF-16 jedinice)
        assertEquals(80, Ispit.proveri("😀".repeat(80), null).ispit().codePointCount(0, 160));
        assertEquals(new Ispit.Oznaka("Ispit", LocalDate.of(2000, 1, 1)), Ispit.proveri("Ispit", LocalDate.of(2000, 1, 1)));
        assertEquals(new Ispit.Oznaka("Ispit", LocalDate.of(2100, 12, 31)), Ispit.proveri("Ispit", LocalDate.of(2100, 12, 31)));
    }

    @Test
    void nullUklanjaOznaku() {
        assertEquals(new Ispit.Oznaka(null, null), Ispit.proveri(null, null));
    }

    @Test
    void prazanIliPredugNazivJe400() {
        for (String los : new String[]{"", "   ", "\t\n", "x".repeat(81), "😀".repeat(81)}) {
            SystemException e = assertThrows(SystemException.class, () -> Ispit.proveri(los, null));
            assertEquals(Ispit.NEISPRAVAN_NAZIV, e.getMessage());
            assertEquals(400, e.getCode());
        }
    }

    @Test
    void datumBezIspitaJe400() {
        SystemException e = assertThrows(SystemException.class, () -> Ispit.proveri(null, DAN));
        assertEquals(Ispit.DATUM_BEZ_ISPITA, e.getMessage());
    }

    @Test
    void datumVanGranicaJe400() {
        for (LocalDate los : new LocalDate[]{LocalDate.of(1999, 12, 31), LocalDate.of(2101, 1, 1)}) {
            SystemException e = assertThrows(SystemException.class, () -> Ispit.proveri("Ispit", los));
            assertEquals(Ispit.NEISPRAVAN_DATUM, e.getMessage());
        }
    }
}
