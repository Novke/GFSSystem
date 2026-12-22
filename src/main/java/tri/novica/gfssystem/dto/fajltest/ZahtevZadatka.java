package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.VrstaProvere;

import java.util.List;
import java.util.Map;

/** Zahtev na strani zadatka; {@code delovi} ima jedan član kad definicija navodi samo {@code provera}. */
public record ZahtevZadatka(int rb, String naziv, String opis, double poeni, boolean zvezdica, List<Deo> delovi) {
    /** @param stavke ključevi stavki koje se ocenjuju; @param parametri sa podrazumevanim vrednostima, po njima se ocenjuje */
    public record Deo(VrstaProvere provera, double tezina, List<String> stavke, Map<String, Object> parametri) {}
}
