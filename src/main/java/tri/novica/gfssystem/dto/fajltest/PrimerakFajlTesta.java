package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.Otpremio;
import tri.novica.gfssystem.entity.fajltest.PecatStanje;
import tri.novica.gfssystem.entity.fajltest.StanjeZahteva;
import tri.novica.gfssystem.entity.fajltest.VrstaFajla;
import tri.novica.gfssystem.dto.test.online.StanjePrimerkaKonzole;
import tri.novica.gfssystem.dto.test.online.StudentKratko;
import java.time.LocalDateTime;
import java.util.List;

/** Rad jednog studenta za nastavnika. {@code poeni} zahteva su automatski, važeći su {@code rucniPoeni ?? poeni}. */
public record PrimerakFajlTesta(Long primerakId, StudentKratko student, StanjePrimerkaKonzole stanje, Double poeni, PecatStanje pecat,
                                boolean otpremioTudji, boolean njegovFajlKodDrugog, List<VezaSaFajlom> pecatTudji, List<Fajl> fajlovi,
                                MetapodaciFajla metapodaci, List<ZahtevPrimerka> zahtevi) {

    public record Fajl(Long id, VrstaFajla vrsta, String naziv, long velicina, LocalDateTime otpremljen, LocalDateTime izmenjenKodStudenta,
                       Otpremio otpremio, PecatStanje pecat, boolean vazeci) {}

    public record ZahtevPrimerka(int rb, String naziv, String opis, double maxPoena, StanjeZahteva stanje, Double udeo, Double poeni,
                                 List<StavkaNalaza> stavke, Double rucniPoeni, String napomena, ZalbaInfo zalba) {}
}
