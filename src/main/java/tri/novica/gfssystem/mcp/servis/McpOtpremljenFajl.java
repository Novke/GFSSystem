package tri.novica.gfssystem.mcp.servis;

import java.time.LocalDateTime;

/** Odgovor na {@code POST /mcp/prilozi} sa {@code namena=zadatak}. {@code medijId} (ime koje skripta zna) nije red u {@code mediji}. */
public record McpOtpremljenFajl(String medijId, String vrsta, long velicina, LocalDateTime vaziDo) {
}
