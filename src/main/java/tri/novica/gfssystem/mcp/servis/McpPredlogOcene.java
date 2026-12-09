package tri.novica.gfssystem.mcp.servis;

import java.util.List;

/**
 * Red predloga ocena za Kloda: ime, prezime, indeks i generacija, bez kontakt podataka studenta (spec "MCP: sve što i
 * nastavnik" 2); {@code testovi} su najbolji (ili poslednji) poeni po tipu testa koji ulaze u ocenu.
 */
public record McpPredlogOcene(Long studentId, String ime, String prezime, String indeks, int godina, boolean stariji,
                              List<PoeniTipa> testovi, double poeniDomaci, double poeniAktivnost, double poeniPredispitne,
                              double ukupno, Integer predlogOcene) {

    /** Poeni jednog tipa testa ({@code poeni} null = nema evidentiranih). */
    public record PoeniTipa(Long tipTestaId, String tipTesta, Double poeni) {
    }
}
