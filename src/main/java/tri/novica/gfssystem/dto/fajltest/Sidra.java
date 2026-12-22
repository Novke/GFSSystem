package tri.novica.gfssystem.dto.fajltest;

import java.util.List;

/**
 * Po čemu provere nalaze delove dokumenta (spec 6.2). Prvi naslov je početak tela rada; {@code lista} su stavke koje treba da postanu
 * automatska lista. Bez {@code oznakaSlike} i {@code oznakaTabele} oznaka natpisa se ne pominje.
 */
public record Sidra(List<SidroTeksta> naslovna, String naslovRada, List<SidroNaslova> naslovi, List<SidroTeksta> lista, Integer brojSlika,
                    Integer brojTabela, String oznakaSlike, String oznakaTabele) {}
