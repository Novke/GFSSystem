package tri.novica.gfssystem.dto.fajltest;

import java.time.LocalDateTime;

/** Podaci koje Word sam upisuje u fajl ({@code docProps}); vidi ih samo nastavnik. Svako polje sme da nedostaje. */
public record MetapodaciFajla(String autor, String poslednjiIzmenio, LocalDateTime napravljen, LocalDateTime izmenjen,
                              Integer minutaUredjivanja, Integer revizija) {}
