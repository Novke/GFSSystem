package tri.novica.gfssystem.dto.fajltest;

import java.time.LocalDateTime;
import java.util.List;

/** Rad studenta dok test traje: nikad pečat ni ocena. */
public record FajlPolaganja(String naziv, String uputstvo, List<ZahtevStudenta> zahtevi, boolean traziPdf, long maxVelicina,
                            LocalDateTime preuzet, OtpremljenFajl docx, OtpremljenFajl pdf) {

    public record ZahtevStudenta(int rb, String naziv, String opis, double poeni, boolean zvezdica) {}

    public record OtpremljenFajl(String naziv, long velicina, LocalDateTime otpremljen, LocalDateTime izmenjenKodStudenta) {}
}
