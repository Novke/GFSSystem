package tri.novica.gfssystem.utility;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tri.novica.gfssystem.exceptions.SystemException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SifraPredmetaTest {

    @Test
    void kanonskiOblikJeTrimovanIVelikimSlovima() {
        assertEquals("UUPR", SifraPredmeta.proveri("  uupr "));
        assertEquals("UUPR", SifraPredmeta.proveri("Uupr"));
        assertEquals("OR2", SifraPredmeta.proveri("or2"));
        assertEquals("A1", SifraPredmeta.proveri("a1"));
        assertEquals("GEODEZ", SifraPredmeta.proveri("GEODEZ"));
    }

    @Test
    void bezSifreJeObavezna() {
        for (String s : new String[]{null, "", "   "}) {
            SystemException e = assertThrows(SystemException.class, () -> SifraPredmeta.proveri(s));
            assertEquals(SifraPredmeta.OBAVEZNA, e.getMessage());
            assertEquals(400, e.getCode());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"U", "UUPRXYZ", "123", "12", "UU PR", "UUP-R", "ČAS", "ŠIF", "uu_r", "1/2"})
    void pogresanOblik(String s) {
        SystemException e = assertThrows(SystemException.class, () -> SifraPredmeta.proveri(s));
        assertEquals(SifraPredmeta.NEISPRAVNA, e.getMessage());
        assertEquals(400, e.getCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {"cas", "JA", "Moodle", "nalog", "UPIS", "uzivo", "POMOC", "odjava", "test"})
    void rezervisane(String s) {
        SystemException e = assertThrows(SystemException.class, () -> SifraPredmeta.proveri(s));
        assertEquals("Šifra " + s.toUpperCase() + " je rezervisana.", e.getMessage());
        assertEquals(400, e.getCode());
    }
}
