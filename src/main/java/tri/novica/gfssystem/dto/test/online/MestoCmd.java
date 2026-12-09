package tri.novica.gfssystem.dto.test.online;

/**
 * Postavljanje mesta primerka (spec učionica 5.1 i 7.1, {@code PUT /test/{id}/online/primerci/{pid}/mesto}): učionica, red (klupa) i
 * kolona su obavezni; {@code potvrdi} ({@code null} = ne) uz mesto potvrđuje i indeks, a {@code napomena} (najviše 200 znakova) ide uz
 * tu potvrdu.
 */
public record MestoCmd(Long ucionicaId, Integer red, Integer kolona, Boolean potvrdi, String napomena) {
}
