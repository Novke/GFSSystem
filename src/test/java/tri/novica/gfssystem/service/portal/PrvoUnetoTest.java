package tri.novica.gfssystem.service.portal;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link VezbanjeStudenta#prvoUneto} bez baze (spec podataka o učenju 4.3): najviše {@value VezbanjeStudenta#MAX_UNETO} znakova,
 * uvek ispravan JSON, skraćuju se najduže tekstualne vrednosti. Mapper je običan {@link JsonMapper} (pomoćna funkcija ga dobija
 * kao argument); put kroz servis i mapper aplikacije pokriva {@code PortalDbTest.predugackoUnetoSeOdseca}.
 */
class PrvoUnetoTest {

    static final JsonMapper JSON = JsonMapper.builder().build();

    static int znakova(String s) {
        return s.codePointCount(0, s.length());
    }

    static Map<?, ?> procitaj(String json) {
        return JSON.readValue(json, Map.class);
    }

    @Test
    void kratkoOstajeTacno() {
        assertEquals("{\"a\":\"45\"}", VezbanjeStudenta.prvoUneto(JSON, Map.of("a", "45")));
    }

    @Test
    void parSurogataSeNeCepa() {
        String emoji = "😀";
        String uneto = VezbanjeStudenta.prvoUneto(JSON, Map.of("a", emoji.repeat(2500)));
        assertEquals(2000, znakova(uneto));
        assertEquals(emoji.repeat(1992), procitaj(uneto).get("a"), "samo celi znakovi, 2000 - {\"a\":\"\"}");
    }

    @Test
    void escapeSeBroji() {
        String uneto = VezbanjeStudenta.prvoUneto(JSON, Map.of("a", "\"".repeat(1500)));
        assertTrue(znakova(uneto) <= 2000, "dužina " + znakova(uneto));
        assertEquals("\"".repeat(996), procitaj(uneto).get("a"), "\\\" je dva znaka: (2000 - 8) / 2");
    }

    @Test
    void seceSeNajduzePolje() {
        Map<String, Object> polja = new LinkedHashMap<>();
        polja.put("a", "x".repeat(1500));
        polja.put("b", "y".repeat(800));
        polja.put("c", "kratko");
        polja.put("d", List.of(1L, 4L));
        String uneto = VezbanjeStudenta.prvoUneto(JSON, polja);
        assertEquals(2000, znakova(uneto), "skraćeno koliko mora, ne više");
        Map<?, ?> m = procitaj(uneto);
        assertEquals(List.of("a", "b", "c", "d"), new ArrayList<>(m.keySet()), "redosled polja ostaje");
        assertEquals("x".repeat(1162), m.get("a"));
        assertEquals("y".repeat(800), m.get("b"));
        assertEquals("kratko", m.get("c"));
        assertEquals(List.of(1, 4), m.get("d"));
    }

    @Test
    void jednakoDugaPoljaNaIstuDuzinu() {
        Map<String, Object> polja = new LinkedHashMap<>();
        polja.put("a", "x".repeat(1500));
        polja.put("b", "y".repeat(1500));
        Map<?, ?> m = procitaj(VezbanjeStudenta.prvoUneto(JSON, polja));
        assertEquals("x".repeat(992), m.get("a"));
        assertEquals("y".repeat(992), m.get("b"));
    }

    @Test
    void poslednjaMeraNePrelaziKolonu() {
        // nedostižno kroz API (najviše 10 polja i 6 opcija): ni prazni tekstovi ne bi stali, a ovde ih i nema
        Map<String, Object> polja = new LinkedHashMap<>();
        for (int i = 0; i < 300; i++) polja.put("p" + i, List.of(100_000L + i, 200_000L + i));
        assertEquals(2000, znakova(VezbanjeStudenta.prvoUneto(JSON, polja)));
    }
}
