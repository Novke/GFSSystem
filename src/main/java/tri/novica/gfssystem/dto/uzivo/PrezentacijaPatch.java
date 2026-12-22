package tri.novica.gfssystem.dto.uzivo;

import tri.novica.gfssystem.entity.uzivo.Tema;
import tri.novica.gfssystem.utility.Promena;

import java.time.LocalDate;

/**
 * Klodova delimična izmena prezentacije ({@code izmeni_prezentaciju}): odsutno polje ostaje; {@code null} briše opis, vežbu,
 * ispit (sa datumom) i datum ispita.
 */
public record PrezentacijaPatch(Promena<String> naziv, Promena<String> opis, Promena<Tema> tema, Promena<Integer> vezba,
                                Promena<String> ispit, Promena<LocalDate> ispitDatum,
                                Promena<Long> ispitTipTestaId) {
}
