package tri.novica.gfssystem.dto.test.online;

import java.time.LocalDate;

/**
 * Test na nalogu studenta (otvoren za ulaz ili započet, nije završen). {@code pokrenut}: nastavnik je pritisnuo „Pokreni“, pa uz
 * {@code faza = ULAZ} znači „možeš da počneš“, a bez njega „čeka početak“.
 */
public record TestNaNalogu(Long testId, String naziv, String predmet, LocalDate datum, int trajanjeMin, FazaTesta faza, boolean trebaKod, boolean samoRacunar, boolean pokrenut) {
}
