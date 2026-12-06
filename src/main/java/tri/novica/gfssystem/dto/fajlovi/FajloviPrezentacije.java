package tri.novica.gfssystem.dto.fajlovi;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Fajlovi jedne prezentacije koje nalog studenta otvara. {@code odrzana} = prvi početak završenog izvođenja njegove grupe,
 * {@code null} za pripremu za ispit koja još nije održana (pravilo b, spec materijala odeljak 6). {@code vezba},
 * {@code ispit} i {@code ispitDatum} su polja prezentacije (V21, V31), da front razvrsta Časove i Ispite.
 */
public record FajloviPrezentacije(Long prezentacijaId, String naziv, LocalDateTime odrzana, List<FajlKratko> fajlovi,
                                  Integer vezba, String ispit, LocalDate ispitDatum) {
}
