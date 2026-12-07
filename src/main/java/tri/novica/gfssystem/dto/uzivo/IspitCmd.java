package tri.novica.gfssystem.dto.uzivo;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import tools.jackson.databind.annotation.JsonDeserialize;
import tri.novica.gfssystem.utility.DatumDeserializer;
import tri.novica.gfssystem.utility.TekstDeserializer;

import java.time.LocalDate;

/**
 * Telo za {@code PATCH /prezentacije/{id}/ispit}: oba ključa su obavezna ({@code {"ispit": "1. kolokvijum" | null,
 * "datum": "2026-12-09" | null}}); telo bez ključa, nepoznata polja, {@code ispit} koji nije string i {@code datum} koji
 * nije string {@code YYYY-MM-DD} su 400 {@code Neispravan format podataka.} (obrazac {@code VezbaCmd}). Dužinu naziva,
 * granice datuma i datum bez ispita proverava servis ({@code utility/Ispit}).
 */
@Data
public class IspitCmd {
    private final String ispit;
    private final LocalDate datum;

    @JsonCreator
    public IspitCmd(@JsonProperty(value = "ispit", required = true)
                    @JsonDeserialize(using = TekstDeserializer.class) String ispit,
                    @JsonProperty(value = "datum", required = true)
                    @JsonDeserialize(using = DatumDeserializer.class) LocalDate datum) {
        this.ispit = ispit;
        this.datum = datum;
    }

    /**
     * Svako drugo polje je greška. Ne može {@code @JsonIgnoreProperties(ignoreUnknown = false)}: mapper je podešen
     * ({@code use-jackson2-defaults}) da nepoznata polja preskače.
     */
    @JsonAnySetter
    void nepoznatoPolje(String ime, Object vrednost) {
        throw new IllegalArgumentException("Nepoznato polje: " + ime);
    }
}
