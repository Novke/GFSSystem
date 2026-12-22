package tri.novica.gfssystem.mcp.servis;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.entity.fajltest.StanjeZahteva;

import java.util.List;

/**
 * Izveštaj uvoza zadatka sa fajlom: koliko dobijaju početni fajl i rešenje, ukupno i po zahtevu. Polja rešenja su {@code null} kad
 * nije poslato; {@code manjkavo} su stavke provere na kojima rešenje gubi poene.
 */
public record McpUvozZadatka(Long zadatakId, String naziv, Long predmetId, int trajanjeMin, double maxPoena, Double poeniPocetnog,
                             Double poeniResenja, List<Red> zahtevi, String link) {

    public record Red(int rb, String naziv, double maxPoena, Double pocetni, Double resenje, StanjeZahteva stanjeResenja,
                      List<StavkaNalaza> manjkavo) {
    }
}
