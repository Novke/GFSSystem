package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.PecatStanje;
import java.util.List;

/** Pregled fajla koji se nigde ne čuva (uvoz, „Proba provere”). */
public record IzvestajProvere(Double poeni, double maxPoena, List<ZahtevNalaza> zahtevi, PecatStanje pecat) {}
