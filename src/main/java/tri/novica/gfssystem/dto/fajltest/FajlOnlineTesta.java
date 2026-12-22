package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.BezPecata;
import java.time.LocalDateTime;
import java.util.List;

/** Deo {@code OnlineTest} i {@code KonzolaTesta} za test sa fajlom. {@code zadatakIzmenjen}: samo kad je zadatak menjan posle prepisa. */
public record FajlOnlineTesta(Long zadatakId, String naziv, boolean traziPdf, BezPecata bezPecata, LocalDateTime prepisano,
                              LocalDateTime zadatakIzmenjen, List<ZahtevKratko> zahtevi) {

    public record ZahtevKratko(int rb, String naziv, double poeni) {}
}
