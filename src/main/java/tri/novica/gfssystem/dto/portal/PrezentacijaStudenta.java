package tri.novica.gfssystem.dto.portal;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Prezentacija održana nekoj od grupa studenta (spec 6.1): prvo završeno izvođenje i broj slajdova koje student vidi.
 * {@code vezba}, {@code ispit} i {@code ispitDatum} (V21, V31) su polja prezentacije: održana priprema ide pod Ispite.
 */
public record PrezentacijaStudenta(Long id, String naziv, LocalDateTime odrzana, int slajdova, Integer vezba, String ispit,
                                   LocalDate ispitDatum) {
}
