package tri.novica.gfssystem.mcp.servis;

import tri.novica.gfssystem.dto.test.online.PrimerakNastavnika;

/**
 * Primerak online testa za Kloda: bez id-jeva SVG-ova (javni URL-ovi), sa najviše {@link McpOcene#DOGADJAJA} poslednjih
 * događaja ({@code brojDogadjaja} = svih).
 */
public record McpPrimerakTesta(PrimerakNastavnika primerak, int brojDogadjaja) {
}
