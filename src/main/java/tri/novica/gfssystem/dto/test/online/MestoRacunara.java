package tri.novica.gfssystem.dto.test.online;

/** Naučeno mesto računara (spec učionica 7.3): učionica (id i naziv), red (klupa) i kolona. */
public record MestoRacunara(Long ucionicaId, String ucionica, int red, int kolona) {
}
