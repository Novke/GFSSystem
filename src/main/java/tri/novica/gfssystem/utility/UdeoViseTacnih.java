package tri.novica.gfssystem.utility;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/**
 * Jedno pravilo za „više tačnih“, na času (uživo, {@code Ocenjivac}) i na online testu ({@code BodovanjeZadatka}), spec online testova 24.5:
 * tačno izabrana opcija +1, pogrešno izabrana −1, podeljeno brojem tačnih, najmanje 0. Primer, tačne B i C: B daje 0,5; B i C 1;
 * B, C i D 0,5; A 0; sve četiri 0.
 */
public final class UdeoViseTacnih {

    private UdeoViseTacnih() {
    }

    /** Udeo od 0 do 1; pozivalac obezbeđuje da {@code tacne} nije prazno. Ponovljena opcija se broji jednom. */
    public static double udeo(Set<Long> tacne, Collection<Long> izabrane) {
        Set<Long> izbor = new HashSet<>(izabrane);
        long pogodjene = izbor.stream().filter(tacne::contains).count();
        long pogresne = izbor.size() - pogodjene;
        return Math.max(0.0, (double) (pogodjene - pogresne) / tacne.size());
    }
}
