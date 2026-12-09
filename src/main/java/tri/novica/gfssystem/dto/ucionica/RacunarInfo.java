package tri.novica.gfssystem.dto.ucionica;

import java.time.LocalDateTime;

/**
 * Računar sa naučenim mestom u učionici (spec učionica 7.2): mesto (red, kolona), {@code opis} RACUNAR uređaja pri učenju (može biti
 * {@code null}), kad je naučio mesto i kad je poslednji put viđen. Oznaka računara ni njen heš nikad ne izlaze iz servera.
 */
public record RacunarInfo(Long id, int red, int kolona, String opis, LocalDateTime naucio, LocalDateTime poslednjiPut) {
}
