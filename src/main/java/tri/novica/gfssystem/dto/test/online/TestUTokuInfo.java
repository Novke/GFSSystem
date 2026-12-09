package tri.novica.gfssystem.dto.test.online;

/**
 * Odgovor anonimnog {@code GET /public/nalog/test-u-toku} (spec prijave na računaru 4.2): da li je negde u toku online test
 * koji se radi samo na računaru (otvoren ulaz smene u poslednjih 12 h, smena nije zatvorena). Namerno samo jedan boolean:
 * ni naziv, ni broj testova, ni grupa; front po njemu na računaru pokazuje karticu „Radiš test u učionici?”.
 */
public record TestUTokuInfo(boolean naRacunaru) {
}
