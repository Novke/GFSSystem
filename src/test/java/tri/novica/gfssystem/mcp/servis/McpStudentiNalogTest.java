package tri.novica.gfssystem.mcp.servis;

import org.junit.jupiter.api.Test;
import tri.novica.gfssystem.dto.prijava.DobrodoslicaInfo;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.mcp.servis.McpStudenti.RadnjaNaloga;
import tri.novica.gfssystem.service.prijava.StudentNalogServis;

import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Radnje {@code nalog_studenta} u fasadi bez baze: mejl dobrodošlice ide samo kroz {@link StudentNalogServis} i vraća masku
 * mejla i rok (nikad link); bez radnje i sa neispravnom serijom ništa se ne zove.
 */
class McpStudentiNalogTest {

    final StudentNalogServis nalozi = mock(StudentNalogServis.class);
    final McpStudenti fasada = new McpStudenti(null, null, null, null, null, nalozi, null, null, null, null);

    @Test
    void dobrodoslicaVracaMaskuIRok() {
        LocalDateTime istice = LocalDateTime.of(2026, 12, 23, 19, 0);
        when(nalozi.posaljiDobrodoslicu(5L)).thenReturn(new DobrodoslicaInfo("a***@example.test", istice));

        Map<String, Object> o = fasada.nalog(5L, RadnjaNaloga.POSALJI_DOBRODOSLICU, "dobrodoslica-ana");

        assertEquals(Map.of("poslato", true, "mejl", "a***@example.test", "istice", istice), o);
        verify(nalozi).posaljiDobrodoslicu(5L);
        verifyNoMoreInteractions(nalozi);
    }

    @Test
    void bezRadnjeISaLosomSerijomNistaSeNeZove() {
        SystemException bez = assertThrows(SystemException.class, () -> fasada.nalog(5L, null, "dobrodoslica-ana"));
        assertEquals(400, bez.getCode());
        assertThrows(SystemException.class, () -> fasada.nalog(5L, RadnjaNaloga.POSALJI_DOBRODOSLICU, "X"));
        verify(nalozi, never()).posaljiDobrodoslicu(any());
    }
}
