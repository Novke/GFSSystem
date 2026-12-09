package tri.novica.gfssystem.dto.test.online;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Detalji primerka za raširenu karticu (spec učionica 7.3, {@code GET /test/{id}/online/primerci/{pid}/detalji}): ulazak, predaja i
 * {@code nacinPredaje} ({@code STUDENT} | {@code ISTEK} | {@code NASTAVNIK} | {@code null}), aktivni uređaj ({@code null} kad ga nema) i
 * svi događaji primerka po vremenu pa po id-u.
 */
public record DetaljiPrimerka(Long primerakId, LocalDateTime usao, LocalDateTime predato, String nacinPredaje,
                              UredjajPrimerka uredjaj, List<DogadjajTesta> dogadjaji) {
}
