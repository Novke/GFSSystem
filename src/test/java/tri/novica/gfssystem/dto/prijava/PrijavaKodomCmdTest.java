package tri.novica.gfssystem.dto.prijava;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Pomoćni konstruktori i maskiran {@code toString} (indeks i kod nikad u logu). */
class PrijavaKodomCmdTest {

    @Test
    void pomocniKonstruktoriDajuNullZaZapamti() {
        assertNull(new PrijavaKodomCmd("GD5", 2026, "123456").zapamti());
        assertNull(new PrijavaKodomCmd("GD5", "123456").zapamti());
        PrijavaKodomCmd racunar = new PrijavaKodomCmd("GD5", 2026, "123456", true);
        assertEquals(Boolean.TRUE, racunar.racunar());
        assertNull(racunar.zapamti());
    }

    @Test
    void toStringMaskiraIndeksIKod() {
        assertEquals("PrijavaKodomCmd[indeks=***, godina=2026, kod=***, racunar=false, zapamti=false]",
                new PrijavaKodomCmd("GD5", 2026, "123456", false, false).toString());
    }
}
