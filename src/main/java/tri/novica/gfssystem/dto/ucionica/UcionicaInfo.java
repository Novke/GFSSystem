package tri.novica.gfssystem.dto.ucionica;

/**
 * Učionica (spec učionica 7.2): {@code glavna} = učionica sa najmanjim {@code id}, {@code racunara} = broj računara sa naučenim mestom
 * u njoj.
 */
public record UcionicaInfo(Long id, String naziv, int redovi, int kolone, boolean glavna, int racunara) {
}
