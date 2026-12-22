package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.Sidra;
import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;

import java.util.List;
import java.util.Map;

/** Jedna vrsta provere zahteva (spec 6.5): čista funkcija nad pročitanim dokumentom, bez baze. */
interface Provera {
    /** Dozvoljeni parametri sa podrazumevanim vrednostima; tip vrednosti je tip parametra. */
    default Map<String, Object> podrazumevani() {
        return Map.of();
    }

    /** Ključevi svih stavki koje provera može da vrati, redom; zahtev iz delova sme da uzme samo neke. */
    List<String> kljucevi();

    /** Šta proveri nedostaje u sidrima da bi uopšte mogla da oceni, ili {@code null}. */
    default String nedostajeSidro(Sidra sidra) {
        return null;
    }

    List<StavkaNalaza> proveri(Ulaz u);

    /** {@code osnovica} je isti pogled na početni fajl; čita je samo provera kojoj treba. */
    record Ulaz(Rad rad, Rad osnovica, Map<String, Object> parametri) {
        double broj(String ime) {
            return ((Number) parametri.get(ime)).doubleValue();
        }

        String tekst(String ime) {
            return (String) parametri.get(ime);
        }
    }
}
