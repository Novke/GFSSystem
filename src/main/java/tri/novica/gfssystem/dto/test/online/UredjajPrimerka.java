package tri.novica.gfssystem.dto.test.online;

/**
 * Aktivni uređaj primerka za raširenu karticu (spec učionica 7.3): {@code nacin} {@code KOD} | {@code LTI} | {@code RACUNAR}, {@code opis}
 * (npr. „Chrome na Windowsu“, može biti {@code null}) i {@code racunar} = naučeno mesto računara koji je uređaj obeležio ({@code null} kad
 * uređaj nije RACUNAR, nema oznaku ili računar nije naučio mesto). Oznaka ni heš ne izlaze.
 */
public record UredjajPrimerka(String nacin, String opis, MestoRacunara racunar) {
}
