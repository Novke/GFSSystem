package tri.novica.gfssystem.dto.test.online;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Zadatak u rezultatu za studenta; {@code resenjeSvgId} (ključ u JSON-u) samo uz tačne odgovore (spec 24.4). */
public record ZadatakRezultataStudenta(int rb, String naziv, String svgId,
                                       @JsonInclude(JsonInclude.Include.NON_NULL) String resenjeSvgId, Double poeni, double maxPoena, List<PoljeRezultata> polja) {
}
