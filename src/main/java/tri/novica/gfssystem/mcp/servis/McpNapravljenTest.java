package tri.novica.gfssystem.mcp.servis;

import tri.novica.gfssystem.dto.test.online.OnlineTest;

import java.util.List;

/** Napravljen test sa fajlom i link na njegovu stranu; {@code upozorenja}: studenti koji su istog datuma i na drugom testu. */
public record McpNapravljenTest(String link, List<String> upozorenja, OnlineTest test) {
}
