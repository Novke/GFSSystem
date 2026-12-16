package tri.novica.gfssystem.dto.predmet;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class CreatePredmetCmd {
    private String naziv;
    /** Obavezna šifra (2-6 znakova A-Z i 0-9, bar jedno slovo); čuva se velikim slovima. */
    private String sifra;
}
