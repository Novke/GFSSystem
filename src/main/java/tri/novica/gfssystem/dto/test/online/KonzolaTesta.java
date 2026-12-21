package tri.novica.gfssystem.dto.test.online;

import tri.novica.gfssystem.dto.fajltest.FajlOnlineTesta;
import java.util.List;

/**
 * Konzola testa (front čita na 3 s). Vreme je individualno (od ulaska): {@code trajanjeMin} je vreme za rad svakog studenta,
 * {@code najkasnijiRokMs} najkasniji rok (epoch ms) među primercima koji rade posle „Pokreni“ ({@code null} kad niko ne radi).
 */
public record KonzolaTesta(Long testId, StanjeOnline stanje, SmenaTesta smena, long serverVremeMs, int maxPoena, int usli, int predalo, int ukupno, List<StudentKonzole> studenti, boolean potvrdaIdentiteta, int cekajuPotvrdu, int trajanjeMin, Long najkasnijiRokMs, FajlOnlineTesta fajl) {
}
