package tri.novica.gfssystem.dto.ispit;

import java.util.List;

/**
 * Premeštanje i izbor testova studenta na spisku: {@code smenaId} {@code null} = bez smene, {@code testIds} {@code null} =
 * izbor se ne menja; {@code posaljiMejl} ({@code null} = da) važi kad je raspored objavljen i smena se promenila.
 */
public record IzmenaNaIspituCmd(Long smenaId, List<Long> testIds, Boolean posaljiMejl) {
}
