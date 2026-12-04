package tri.novica.gfssystem.utility;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UdeoViseTacnihTest {

    /** Primer iz speca 24.5: tačne su B (2) i C (3), opcije A-D su 1-4. */
    @Test
    void primerIzSpeca() {
        Set<Long> tacne = Set.of(2L, 3L);
        assertEquals(0.5, UdeoViseTacnih.udeo(tacne, List.of(2L)));
        assertEquals(1.0, UdeoViseTacnih.udeo(tacne, List.of(2L, 3L)));
        assertEquals(0.5, UdeoViseTacnih.udeo(tacne, List.of(2L, 3L, 4L)));
        assertEquals(0.0, UdeoViseTacnih.udeo(tacne, List.of(1L)));
        assertEquals(0.0, UdeoViseTacnih.udeo(tacne, List.of(1L, 2L, 3L, 4L)));
        assertEquals(0.5, UdeoViseTacnih.udeo(tacne, List.of(2L, 2L)));
    }
}
