package tri.novica.gfssystem.dto.portal;

/**
 * Predmet koji student sluša, za tab "Predmeti" (spec studentskog dela 12.2): prisutan na {@code prisutan} od
 * {@code predavanja} (spisak iz 5.2), broj tipova otvorenih za vežbanje i da li je Novica objavio predlog ocene.
 * {@code sifra} (V35, poslednje polje) je šifra predmeta za adresu {@code /student/uupr}, null dok je nastavnik ne upiše;
 * front po njoj nalazi broj predmeta (studentski API ostaje po broju).
 */
public record PredmetStudenta(Long id, String naziv, int prisutan, int predavanja, int tipovaZaVezbanje,
                              boolean ocenaObjavljena, String sifra) {
}
