package tri.novica.gfssystem.dto.test.online;

import java.time.LocalDateTime;

/**
 * Mesto primerka na testu (spec učionica 7.1), poslednje polje {@link StudentKonzole#mesto()}: učionica (id i naziv), red (klupa) i
 * kolona, ko ga je postavio ({@code NASTAVNIK} | {@code RACUNAR}, konstante u {@code MestaTesta}) i kada; {@code postavljeno} front
 * koristi za sukob na istom mestu. Oznaka računara ni njen heš nikad nisu ovde.
 */
public record MestoInfo(Long ucionicaId, String ucionica, int red, int kolona, String postavio, LocalDateTime postavljeno) {
}
