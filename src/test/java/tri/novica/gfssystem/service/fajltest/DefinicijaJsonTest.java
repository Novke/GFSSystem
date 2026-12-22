package tri.novica.gfssystem.service.fajltest;

import org.junit.jupiter.api.Test;
import tri.novica.gfssystem.dto.fajltest.DefinicijaZadatka;
import tri.novica.gfssystem.dto.fajltest.DeoZahteva;
import tri.novica.gfssystem.entity.fajltest.VrstaProvere;
import tri.novica.gfssystem.exceptions.SystemException;

import java.nio.charset.StandardCharsets;
import java.util.Map;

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
        odbijena("\"Subotica,\"", "\"Subotica, {DATUM}\"", "{DATUM}");
        assertThatThrownBy(() -> DefinicijaJson.uvezi("nije json".getBytes(StandardCharsets.UTF_8))).hasMessageContaining("nije ispravan JSON");
    }

    @Test
    void zahtevIzDelova() {
        DefinicijaZadatka d = ProbniTest.definicija();
        assertThat(d.zahtevi().get(6).provera()).isNull();
        assertThat(d.zahtevi().get(6).delovi()).extracting(DeoZahteva::provera).containsExactly(VrstaProvere.LISTA, VrstaProvere.TABELA, VrstaProvere.TABELA);
        assertThat(d.zahtevi().getFirst().sastav()).containsExactly(new DeoZahteva(VrstaProvere.STRANA_I_TEKST, 1.0, Map.of(), null));
        odbijena("\"provera\": \"LISTA\"", "\"provera\": \"SPISAK\"", "zahtevi[6].delovi[0].provera");
        odbijena("\"stavke\": [\"zaglavljePodebljano\"]", "\"stavke\": [\"podebljano\"]", "Zahtev 7: deo 2: ");
        odbijena("\"stavke\": [\"zaglavljePodebljano\"]", "\"stavke\": []", "Zahtev 7: deo 2: ");
        odbijena("\"provera\": \"LISTA\", \"tezina\": 50", "\"provera\": \"LISTA\", \"tezina\": 0", "Zahtev 7: deo 1: ");
        odbijena("\"provera\": \"NASLOVI\", \"parametri\": {}", "\"parametri\": {}", "Zahtev 4: ");
        odbijena("\"provera\": \"NASLOVI\"", "\"delovi\": [{\"provera\": \"NASLOVI\", \"tezina\": 1}], \"provera\": \"NASLOVI\"", "Zahtev 4: ");
        odbijena("\"lista\": [", "\"lista\": [], \"stara\": [", "stara");
    }

    @Test
    void listaBezSidaraSeOdbija() {
        String bezListe = probna.replaceFirst("(?s)\"lista\": \\[.*?\\],\\s*", "");
        assertThatThrownBy(() -> DefinicijaJson.uvezi(bezListe.getBytes(StandardCharsets.UTF_8))).isInstanceOf(SystemException.class).hasMessageContaining("Zahtev 7: ");
    }
}
