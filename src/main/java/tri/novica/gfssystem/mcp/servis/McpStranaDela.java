package tri.novica.gfssystem.mcp.servis;

/**
 * Deo odgovora čiji je jedan spisak sečen na stranu ({@code strana} od 1, {@code ukupno} = broj svih stavki tog spiska):
 * konzola, rezultati i odgovori online testa, predlozi ocena.
 */
public record McpStranaDela<T>(T deo, int strana, int brojStrana, int ukupno) {
}
