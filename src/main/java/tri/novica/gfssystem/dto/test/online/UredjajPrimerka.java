package tri.novica.gfssystem.dto.test.online;

/**
 * Aktivni uređaj primerka za raširenu karticu (spec učionica 7.3): {@code nacin} {@code KOD} | {@code LTI} | {@code RACUNAR}, {@code opis}
 * (npr. „Chrome na Windowsu“, može biti {@code null}) i {@code racunar} = naučeno mesto računara koji je uređaj obeležio ({@code null} kad
 * uređaj nije RACUNAR, nema oznaku ili računar nije naučio mesto). Oznaka ni heš ne izlaze.
 *
 * <p>{@code kratka} (poslednje polje, dodato posle prve verzije): kratka KOD sesija, prijava kodom bez kvačice „Zapamti me”, kakva je
 * podrazumevana na računaru u učionici (prijava na računaru, {@code StudentskaPrijava.kratka}): {@code KOD} uređaj čiji {@code istice}
 * nije više od jednog dana posle {@code prvi_ulaz}. Za {@code LTI}, {@code RACUNAR} i dugu KOD sesiju (telefon) je {@code false}; tako
 * kartica razlikuje računar prijavljen kodom od telefona.
 */
public record UredjajPrimerka(String nacin, String opis, MestoRacunara racunar, boolean kratka) {
}
