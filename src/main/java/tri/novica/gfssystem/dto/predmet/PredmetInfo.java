package tri.novica.gfssystem.dto.predmet;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import tri.novica.gfssystem.entity.Predmet;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class PredmetInfo {
    private Long id;
    private String naziv;
    /** Šifra predmeta (velikim slovima) ili null dok je nastavnik ne upiše. */
    private String sifra;

    public PredmetInfo(Long id, String naziv) {
        this(id, naziv, null);
    }

    public static PredmetInfo od(Predmet p) {
        return new PredmetInfo(p.getId(), p.getNaziv(), p.getSifra());
    }
}
