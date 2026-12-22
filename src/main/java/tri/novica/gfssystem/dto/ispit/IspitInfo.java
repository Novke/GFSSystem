package tri.novica.gfssystem.dto.ispit;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Red spiska ispita za nastavnika ({@code GET /ispiti}); {@code smene} su vremena početka ({@code "10:10"}) redom. */
public record IspitInfo(Long id, Oznaka predmet, Oznaka grupa, String naziv, LocalDate datum, String mesto, StanjeIspita stanje,
                        boolean prijava, LocalDateTime rokPrijave, long brojStudenata, List<String> smene) {
}
