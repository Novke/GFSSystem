package tri.novica.gfssystem.dto.test.online;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import tri.novica.gfssystem.dto.banka.OdgovorPolja;
import tri.novica.gfssystem.dto.banka.PoljeOpcija;
import tri.novica.gfssystem.dto.banka.TipPolja;

/** Polje u rezultatu za studenta; {@code tacno} (ključ u JSON-u) samo uz objavu sa tačnim odgovorima (spec 24.4). */
public record PoljeRezultata(String kljuc, String oznaka, TipPolja tip, List<PoljeOpcija> opcije, String jedinica, Object uneto, double udeo,
                             @JsonInclude(JsonInclude.Include.NON_NULL) OdgovorPolja tacno) {
}
