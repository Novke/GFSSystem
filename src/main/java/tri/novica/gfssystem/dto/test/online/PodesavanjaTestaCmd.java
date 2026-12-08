package tri.novica.gfssystem.dto.test.online;

import tri.novica.gfssystem.entity.test.PrikazPoena;

/** Podešavanja online testa (spec 24.2-24.4); {@code null} = ne menja se. Važe odmah, i posle testa. */
public record PodesavanjaTestaCmd(Boolean samoRacunar, Boolean potvrdaIdentiteta, PrikazPoena prikazPoena, Boolean prikazNetacnih) {
}
