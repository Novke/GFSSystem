package tri.novica.gfssystem.dto.fajltest;

import java.util.List;

/** Po čemu provere nalaze delove dokumenta (spec 6.2). Prvi naslov je početak tela rada. */
public record Sidra(List<SidroTeksta> naslovna, String naslovRada, List<SidroNaslova> naslovi, Integer brojSlika, Integer brojTabela,
                    String oznakaSlike, String oznakaTabele) {}
