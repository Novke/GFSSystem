package tri.novica.gfssystem.dto.predmet;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import tools.jackson.databind.annotation.JsonDeserialize;
import tri.novica.gfssystem.utility.TekstDeserializer;

/**
 * Telo za {@code PATCH /predmeti/{id}/sifra}: {@code {"sifra": "UUPR"}}. Ključ je obavezan; telo bez ključa, nepoznata polja
 * i {@code sifra} koja nije string su 400 {@code Neispravan format podataka.} (obrazac {@code IspitCmd}). {@code null},
 * dužinu, znakove i rezervisane reči proverava servis ({@code utility/SifraPredmeta}).
 */
@Data
public class SifraPredmetaCmd {
    private final String sifra;

    @JsonCreator
    public SifraPredmetaCmd(@JsonProperty(value = "sifra", required = true)
                            @JsonDeserialize(using = TekstDeserializer.class) String sifra) {
        this.sifra = sifra;
    }

    /** Svako drugo polje je greška (mapper inače preskače nepoznata polja). */
    @JsonAnySetter
    void nepoznatoPolje(String ime, Object vrednost) {
        throw new IllegalArgumentException("Nepoznato polje: " + ime);
    }
}
