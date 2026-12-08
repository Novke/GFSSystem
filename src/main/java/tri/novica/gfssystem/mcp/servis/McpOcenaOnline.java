package tri.novica.gfssystem.mcp.servis;

import tri.novica.gfssystem.entity.test.VrstaIspravke;

/**
 * Argumenti alata {@code ocena_online_testa}: {@code RUCNI_POENI} čita {@code zadatakId}, {@code poeni} (ili
 * {@code ponistiRucne}) i {@code napomena}; {@code ISPRAVKA} čita {@code varijantaId}, {@code polje}, {@code vrsta} i
 * {@code vrednost}; {@code VRATI_ISPRAVKU} čita {@code ispravkaId}.
 */
public record McpOcenaOnline(Long zadatakId, Double poeni, Boolean ponistiRucne, String napomena, Long varijantaId,
                             String polje, VrstaIspravke vrsta, String vrednost, Long ispravkaId) {
}
