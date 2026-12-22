package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.PecatStanje;
import tri.novica.gfssystem.entity.fajltest.StanjeZahteva;
import tri.novica.gfssystem.dto.test.online.StanjePrimerkaKonzole;
import tri.novica.gfssystem.dto.test.online.StudentKratko;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public record PregledFajlTesta(List<Kolona> zahtevi, int zalbeOtvorene, List<Red> studenti) {

    public record Kolona(int rb, String naziv, double maxPoena) {}

    /**
     * @param privremeno predat rad čiji test još nije evidentiran
     * @param nepotpuno bar jedan zahtev predatog rada nema važeće poene (provera nije uspela, a nastavnik ih nije upisao)
     */
    public record Red(Long primerakId, StudentKratko student, StanjePrimerkaKonzole stanje, boolean identitetPotvrdjen, Double poeni,
                      boolean privremeno, boolean nepotpuno, PecatStanje pecat, boolean otpremioTudji, boolean njegovFajlKodDrugog,
                      boolean imaFajl, int zalbeOtvorene, List<Celija> zahtevi) {

        /** @deprecated vidi {@link FajlStudentaKonzole#pokusajTudjeg()} */
        @Deprecated
        @JsonProperty("pokusajTudjeg")
        public boolean pokusajTudjeg() {
            return otpremioTudji || njegovFajlKodDrugog;
        }
    }

    public record Celija(int rb, StanjeZahteva stanje, Double udeo, Double poeni, Double rucniPoeni) {}
}
