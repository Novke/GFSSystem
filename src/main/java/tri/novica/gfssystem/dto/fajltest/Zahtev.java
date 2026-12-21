package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.VrstaProvere;

import java.util.Map;

/** Jedna stavka zadatka koja nosi poene (spec 6.1). {@code parametri} su samo izričito zadati; ostalo dopunjava provera. */
public record Zahtev(Integer rb, String naziv, String opis, Double poeni, boolean zvezdica, VrstaProvere provera,
                     Map<String, Object> parametri) {}
