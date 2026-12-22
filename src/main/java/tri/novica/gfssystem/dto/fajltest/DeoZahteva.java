package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.VrstaProvere;

import java.util.List;
import java.util.Map;

/**
 * Deo zahteva sastavljenog iz više provera. {@code tezina} je udeo dela u zahtevu (deli se na stavke po njihovim težinama iz provere), a
 * {@code stavke} ključevi stavki koje se uzimaju; {@code null} = sve.
 */
public record DeoZahteva(VrstaProvere provera, Double tezina, Map<String, Object> parametri, List<String> stavke) {}
