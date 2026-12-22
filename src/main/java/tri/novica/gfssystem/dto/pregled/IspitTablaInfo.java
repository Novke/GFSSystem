package tri.novica.gfssystem.dto.pregled;

import tri.novica.gfssystem.dto.ispit.StanjeIspita;

import java.time.LocalDate;
import java.util.List;

/** Najavljen ispit na kontrolnoj tabli (narednih 7 dana): vremena smena {@code "10:10"}. */
public record IspitTablaInfo(Long id, String naziv, String predmet, String grupa, LocalDate datum, List<String> smene,
                             StanjeIspita stanje) {
}
