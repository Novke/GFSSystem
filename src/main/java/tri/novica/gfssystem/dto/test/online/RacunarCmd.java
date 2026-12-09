package tri.novica.gfssystem.dto.test.online;

/**
 * „Prijavi računar umesto studenta“ (spec 24.3): broj od četiri cifre sa strane /test tog računara; {@code identitet}
 * (kućica „Indeks proveren“) odmah potvrđuje identitet.
 */
public record RacunarCmd(Long studentId, String broj, Boolean identitet) {
}
