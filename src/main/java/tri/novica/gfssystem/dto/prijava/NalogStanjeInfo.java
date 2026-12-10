package tri.novica.gfssystem.dto.prijava;

/**
 * {@code GET /public/nalog/stanje} (anonimno): da li je ovaj pregledač prijavljen kao student, i ({@code nastavnik}, poslednje
 * polje) da li nosi važeću nastavničku sesiju ({@code gfs_nastavnik}). Nastavnik ima prednost u
 * {@code GfsAutentikacijaFilter}-u, pa su oba {@code true} nemoguća. Front strane {@code /test} (korak „telefon”) uz
 * {@code nastavnik} nudi link „Testovi” (spec prijave na računaru 5.9); stariji backend polje nema ({@code undefined}).
 */
public record NalogStanjeInfo(boolean prijavljen, boolean nastavnik) {
}
