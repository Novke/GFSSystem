package tri.novica.gfssystem.service.fajltest;

import tri.novica.gfssystem.dto.fajltest.DefinicijaZadatka;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/** Javni probni test („Priprema za test iz Worda”): definicija, početni fajl i rešenje iz test resursa. */
public final class ProbniTest {
    private ProbniTest() {}

    public static byte[] pocetni() {
        return resurs("probni-pocetni.docx");
    }

    public static byte[] resenje() {
        return resurs("probni-resenje.docx");
    }

    public static byte[] definicijaJson() {
        return resurs("probni-test-word.json");
    }

    public static DefinicijaZadatka definicija() {
        return DefinicijaJson.uvezi(definicijaJson());
    }

    private static byte[] resurs(String ime) {
        try (InputStream in = ProbniTest.class.getResourceAsStream("/fajltest/" + ime)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
