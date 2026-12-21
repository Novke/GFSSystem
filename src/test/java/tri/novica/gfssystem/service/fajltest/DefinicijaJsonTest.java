package tri.novica.gfssystem.service.fajltest;

import org.junit.jupiter.api.Test;
import tri.novica.gfssystem.dto.fajltest.DefinicijaZadatka;
import tri.novica.gfssystem.exceptions.SystemException;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Uvoz definicije: strogo čitanje, poruka kaže gde je greška. */
class DefinicijaJsonTest {
    private final String probna = new String(ProbniTest.definicijaJson(), StandardCharsets.UTF_8);

    private void odbijena(String staro, String novo, String poruka) {
        assertThat(probna).contains(staro);
        assertThatThrownBy(() -> DefinicijaJson.uvezi(probna.replaceFirst(java.util.regex.Pattern.quote(staro), novo).getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(SystemException.class).hasMessageContaining(poruka);
    }

    @Test
    void probnaDefinicijaPrezivljavaUpisUKolone() {
        DefinicijaZadatka d = ProbniTest.definicija();
        assertThat(DefinicijaJson.zahtevi(DefinicijaJson.uJson(d.zahtevi()))).isEqualTo(d.zahtevi());
        assertThat(DefinicijaJson.sidra(DefinicijaJson.uJson(d.sidra()))).isEqualTo(d.sidra());
        assertThat(DefinicijaJson.zbir(d.zahtevi())).isEqualTo(100);
    }

    @Test
    void neispravneDefinicije() {
        odbijena("\"provera\": \"NASLOVI\"", "\"provera\": \"NEPOZNATA\"", "zahtevi[3].provera");
        odbijena("\"parametri\": {}", "\"parametri\": {\"margina\": 2}", "Zahtev 1: nepoznat parametar „margina”.");
        odbijena("\"parametri\": {}", "\"parametri\": {\"margineCm\": \"dva\"}", "Zahtev 1: neispravna vrednost parametra „margineCm”.");
        odbijena("\"rb\": 2", "\"rb\": 5", "redom od 1");
        odbijena("\"poeni\": 10", "\"poeni\": 0", "Zahtev 1: poeni");
        odbijena("\"poeni\": 10", "\"poeni\": 9.5", "Zbir poena");
        odbijena("\"traziPdf\"", "\"trazi\"", "trazi");
        odbijena("\"trajanjeMin\": 45", "\"trajanjeMin\": 2", "Trajanje");
        assertThatThrownBy(() -> DefinicijaJson.uvezi("nije json".getBytes(StandardCharsets.UTF_8))).hasMessageContaining("nije ispravan JSON");
    }
}
