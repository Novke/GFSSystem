package tri.novica.gfssystem.dto.prijava;

import tri.novica.gfssystem.entity.prijava.NacinPrijave;

import java.time.LocalDateTime;

/**
 * Jedan prijavljen uređaj studenta; {@code trenutni} = uređaj sa kog se gleda. {@code kratka}: kratak KOD uređaj (prijava
 * bez kvačice „Zapamti me”, {@code StudentskaPrijava.kratka}); {@code istice}: do kada uređaj važi (lokalno vreme).
 */
public record UredjajInfo(Long id, String opis, NacinPrijave nacin, LocalDateTime prviUlaz, LocalDateTime poslednjiUlaz,
                          boolean trenutni, boolean kratka, LocalDateTime istice) {
}
