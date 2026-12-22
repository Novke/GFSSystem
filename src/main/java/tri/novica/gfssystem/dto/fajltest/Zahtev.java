package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.VrstaProvere;

import java.util.List;
import java.util.Map;

/**
 * Jedna stavka zadatka koja nosi poene (spec 6.1). Zahtev ima ili jednu {@code provera} ili {@code delovi}, nikad oba; ko čita, ide kroz
 * {@link #sastav()}. {@code parametri} su samo izričito zadati; ostalo dopunjava provera.
 */
public record Zahtev(Integer rb, String naziv, String opis, Double poeni, boolean zvezdica, VrstaProvere provera,
                     Map<String, Object> parametri, List<DeoZahteva> delovi) {
    /** Provere od kojih se zahtev sastoji; zahtev sa jednom proverom je sastav od jednog dela. */
    public List<DeoZahteva> sastav() {
        return delovi != null ? delovi : List.of(new DeoZahteva(provera, 1.0, parametri, null));
    }
}
