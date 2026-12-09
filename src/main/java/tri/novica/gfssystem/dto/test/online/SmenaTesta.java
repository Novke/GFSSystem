package tri.novica.gfssystem.dto.test.online;

import java.time.LocalDateTime;

/**
 * Smena testa (u fazi 1 jedna). {@code rokMs} je <b>osnovni</b> rok (epoch ms): „Pokreni“ + trajanje + nadoknada zastoja, tj.
 * rok studenta koji je ušao do „Pokreni“ i nema produženje. Vreme je individualno, pa rok pojedinca nosi
 * {@code StudentKonzole.rokMs} / {@code PolaganjeStudenta.rokMs}; najkasniji među onima koji rade je
 * {@code KonzolaTesta.najkasnijiRokMs}.
 */
public record SmenaTesta(Long id, String ulazniKod, LocalDateTime ulazOtvoren, LocalDateTime pokrenuta, Long rokMs, LocalDateTime zatvorena) {
}
