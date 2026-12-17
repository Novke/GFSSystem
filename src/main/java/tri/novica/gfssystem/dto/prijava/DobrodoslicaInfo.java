package tri.novica.gfssystem.dto.prijava;

import java.time.LocalDateTime;

/**
 * Poslat mejl dobrodošlice ({@code POST /studenti/{id}/nalog/dobrodoslica}, samo nastavnik): {@code mejl} je maska adrese
 * ({@code n***@gmail.com}), {@code istice} rok linka (lokalno vreme servera, 7 dana). Link i token se nikad ne vraćaju.
 */
public record DobrodoslicaInfo(String mejl, LocalDateTime istice) {
}
