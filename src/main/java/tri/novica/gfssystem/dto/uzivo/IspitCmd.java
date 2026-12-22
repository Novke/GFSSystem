package tri.novica.gfssystem.dto.uzivo;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import tools.jackson.databind.annotation.JsonDeserialize;
import tri.novica.gfssystem.utility.CeoBrojDeserializer;
import tri.novica.gfssystem.utility.DatumDeserializer;
import tri.novica.gfssystem.utility.TekstDeserializer;

import java.time.LocalDate;

/**
 * Telo za {@code PATCH /prezentacije/{id}/ispit}: oba ključa su obavezna ({@code {"ispit": "1. kolokvijum" | null,
 * "datum": "2026-12-09" | null}}); telo bez ključa, nepoznata polja, {@code ispit} koji nije string i {@code datum} koji
 * nije string {@code YYYY-MM-DD} su 400 {@code Neispravan format podataka.} (obrazac {@code VezbaCmd}). Dužinu naziva,
 * granice datuma i datum bez ispita proverava servis ({@code utility/Ispit}). Treći ključ {@code tipTestaId} je opcion
 * ({@code T14}): izostavljen = tip se ne menja, {@code null} briše, tip mora biti istog predmeta; uz {@code ispit: null} se
 * briše i tip.
 */
@Getter
public class IspitCmd {
    private final String ispit;
    private final LocalDate datum;
    /** Opcioni treći ključ ({@code T14}): tip testa pripreme; izostavljen = ne menja se ({@link #isTipTestaPoslat()}). */
    private Long tipTestaId;
    private boolean tipTestaPoslat;

    @JsonCreator
    public IspitCmd(@JsonProperty(value = "ispit", required = true)
                    @JsonDeserialize(using = TekstDeserializer.class) String ispit,
                    @JsonProperty(value = "datum", required = true)
                    @JsonDeserialize(using = DatumDeserializer.class) LocalDate datum) {
        this.ispit = ispit;
        this.datum = datum;
    }

    @JsonProperty("tipTestaId")
    @JsonDeserialize(using = CeoBrojDeserializer.class)
    void tipTestaId(Integer tipTestaId) {
        this.tipTestaId = tipTestaId == null ? null : tipTestaId.longValue();
        this.tipTestaPoslat = true;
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
