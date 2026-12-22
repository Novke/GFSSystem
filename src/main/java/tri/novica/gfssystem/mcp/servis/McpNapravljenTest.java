package tri.novica.gfssystem.mcp.servis;

import tri.novica.gfssystem.dto.test.online.OnlineTest;

/** Napravljen test sa fajlom, sa linkom na njegovu stranu. */
public record McpNapravljenTest(String link, OnlineTest test) {
}
