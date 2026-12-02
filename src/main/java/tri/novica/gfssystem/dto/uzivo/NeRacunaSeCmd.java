package tri.novica.gfssystem.dto.uzivo;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/**
 * Telo za {@code PUT /izvodjenja/{id}/runde/{rundaId}/ne-racuna-se}: ključ {@code neRacunaSe} je obavezan
 * ({@code true} = runda se ne računa, {@code false} = opet se računa); telo bez ključa, {@code null}, vrednost koja nije
 * logička i nepoznata polja su 400 (obrazac {@code UtisajCmd}).
 */
@Data
public class NeRacunaSeCmd {
    private final boolean neRacunaSe;

    @JsonCreator
    public NeRacunaSeCmd(@JsonProperty(value = "neRacunaSe", required = true) Boolean neRacunaSe) {
        if (neRacunaSe == null) throw new IllegalArgumentException("neRacunaSe je obavezno");
        this.neRacunaSe = neRacunaSe;
    }

    /** Svako drugo polje je greška (mapper inače preskače nepoznata polja). */
    @JsonAnySetter
    void nepoznatoPolje(String ime, Object vrednost) {
        throw new IllegalArgumentException("Nepoznato polje: " + ime);
    }
}
