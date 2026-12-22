package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.StanjeZahteva;
import tri.novica.gfssystem.entity.fajltest.StanjeZalbe;
import tri.novica.gfssystem.entity.fajltest.VrstaFajla;
import java.time.LocalDateTime;
import java.util.List;

/** Rezultat za studenta: {@code zahtevi} su prazni dok podešavanja testa ne dozvole prikaz, {@code poeni} su važeći. */
public record RezultatFajlTesta(List<PredatFajl> fajlovi, boolean zalbeOtvorene, List<ZahtevRezultata> zahtevi) {

    public record PredatFajl(Long id, VrstaFajla vrsta, String naziv, long velicina, LocalDateTime otpremljen) {}

    public record Stavka(String naziv, double udeo, String nadjeno, List<String> primeri) {}

    public record ZalbaStudenta(String tekst, LocalDateTime podneta, StanjeZalbe stanje, String odgovor, LocalDateTime resena,
                                Double poeniPre, Double poeniPosle) {}

    public record ZahtevRezultata(int rb, String naziv, String opis, double maxPoena, StanjeZahteva stanje, Double udeo, Double poeni,
                                  List<Stavka> stavke, String napomena, ZalbaStudenta zalba, boolean mozeZalba) {}
}
