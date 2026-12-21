package tri.novica.gfssystem.dto.test.online;

import tri.novica.gfssystem.dto.fajltest.RezultatFajlTesta;
import java.time.LocalDate;
import java.util.List;

/**
 * Rezultat jednog testa za studenta (prazni zadaci za test na papiru). {@code predmetId} (poslednje, dodato): ekran posle
 * predaje iz njega čita ostale testove dana ({@code GET predmeti/{id}/testovi}), bez spiska predmeta koji sesija RACUNAR ne vidi.
 */
public record RezultatTestaStudenta(Long testId, String tipTesta, String predmet, LocalDate datum, Double poeni, int maxPoena, Boolean polozio, boolean tacniPrikazani, List<ZadatakRezultataStudenta> zadaci, boolean privremeno, double cekaPregled, boolean detaljiVidljivi, Long predmetId, RezultatFajlTesta fajl) {
}
