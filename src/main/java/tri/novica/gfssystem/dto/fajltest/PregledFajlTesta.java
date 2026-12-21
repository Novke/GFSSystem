package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.PecatStanje;
import tri.novica.gfssystem.entity.fajltest.StanjeZahteva;
import tri.novica.gfssystem.dto.test.online.StanjePrimerkaKonzole;
import tri.novica.gfssystem.dto.test.online.StudentKratko;
import java.util.List;

public record PregledFajlTesta(List<Kolona> zahtevi, int zalbeOtvorene, List<Red> studenti) {

    public record Kolona(int rb, String naziv, double maxPoena) {}

    public record Red(Long primerakId, StudentKratko student, StanjePrimerkaKonzole stanje, boolean identitetPotvrdjen, Double poeni,
                      boolean privremeno, PecatStanje pecat, boolean pokusajTudjeg, boolean imaFajl, int zalbeOtvorene,
                      List<Celija> zahtevi) {}

    public record Celija(int rb, StanjeZahteva stanje, Double udeo, Double poeni, Double rucniPoeni) {}
}
