package tri.novica.gfssystem.dto.ispit;

import tri.novica.gfssystem.dto.test.online.StanjeOnline;

/** Online test napravljen za par smena × test ispita; {@code opis} = „<tip testa> · smena <rb> (<pocetak>)”. */
public record NapravljenTest(Long testId, Long ispitTestId, Long smenaId, String opis, StanjeOnline stanje) {
}
