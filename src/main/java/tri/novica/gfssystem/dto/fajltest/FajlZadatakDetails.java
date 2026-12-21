package tri.novica.gfssystem.dto.fajltest;

import java.time.LocalDateTime;
import java.util.List;

public record FajlZadatakDetails(Long id, Long predmetId, String naziv, int trajanjeMin, double maxPoena, int brojZahteva, boolean traziPdf,
                                 boolean arhiviran, long brojTestova, String uputstvo, List<ZahtevZadatka> zahtevi, Sidra sidra,
                                 PocetniFajl pocetni, LocalDateTime izmenjen) {

    public record PocetniFajl(String naziv, long velicina, String sha256) {}
}
