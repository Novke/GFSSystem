package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.VrstaProvere;
import java.util.Map;

/** Zahtev na strani zadatka; {@code vazeciParametri} su sa podrazumevanim vrednostima, po njima se ocenjuje. */
public record ZahtevZadatka(int rb, String naziv, String opis, double poeni, boolean zvezdica, VrstaProvere provera,
                            Map<String, Object> parametri, Map<String, Object> vazeciParametri) {}
