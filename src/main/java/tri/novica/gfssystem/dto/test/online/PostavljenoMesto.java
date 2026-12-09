package tri.novica.gfssystem.dto.test.online;

/** Odgovor {@code PUT …/mesto} (spec učionica 7.1): nova konzola i {@code potvrda} ({@code null} kad potvrda nije tražena ili je uspela). */
public record PostavljenoMesto(KonzolaTesta konzola, PotvrdaMesta potvrda) {
}
