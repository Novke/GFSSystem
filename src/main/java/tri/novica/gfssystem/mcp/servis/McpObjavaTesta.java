package tri.novica.gfssystem.mcp.servis;

/** Rezultat {@code objava_testa}: da li su rezultati testa sada objavljeni studentima i sa tačnim odgovorima. */
public record McpObjavaTesta(Long testId, boolean objavljeno, boolean tacni) {
}
