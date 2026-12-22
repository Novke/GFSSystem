package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.StanjeZahteva;

import java.util.List;

/** Ocenjen zahtev kako ga vidi nastavnik; {@code poeni} su automatski. Neocenjen primerak ima {@code stanje == null}. */
public record ZahtevNalaza(int rb, String naziv, String opis, double maxPoena, StanjeZahteva stanje, Double udeo, Double poeni,
                           List<StavkaNalaza> stavke) {}
