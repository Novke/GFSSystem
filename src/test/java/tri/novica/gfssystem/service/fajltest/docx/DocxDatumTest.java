package tri.novica.gfssystem.service.fajltest.docx;

import org.junit.jupiter.api.Test;
import tri.novica.gfssystem.service.fajltest.ProbniTest;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static tri.novica.gfssystem.service.fajltest.docx.GraditeljDocx.pasusSa;
import static tri.novica.gfssystem.service.fajltest.docx.GraditeljDocx.run;

/** Datum testa u izdatom fajlu: cela i razbijena oznaka, podnožje, fajl bez oznake i pečat posle upisa. */
class DocxDatumTest {
    private static final LocalDate DAN = LocalDate.of(2026, 12, 23);
    private static final String PECAT = "0123456789abcdef0123456789abcdef";

    private static List<String> redovi(byte[] fajl) {
        return DocxCitac.procitaj(fajl).pasusi().stream().map(DocxDokument.Pasus::tekst).toList();
    }

    @Test
    void probniFajlDobijaDatumIPecat() {
        assertThat(redovi(ProbniTest.pocetni())).contains("Subotica, {DATUM}");
        byte[] izdat = DocxPecat.upisi(DocxDatum.upisi(ProbniTest.pocetni(), DAN), PECAT);
        assertThat(redovi(izdat)).contains("Subotica, 23. decembar 2026.").noneMatch(r -> r.contains("{"));
        assertThat(redovi(izdat)).hasSameSizeAs(redovi(ProbniTest.pocetni()));
        assertThat(DocxCitac.procitaj(izdat).pecati()).containsExactly(PECAT);
        assertThat(DocxPecat.upisi(DocxDatum.upisi(ProbniTest.pocetni(), DAN), PECAT)).isEqualTo(izdat);
    }

    @Test
    void oznakaRazbijenaNaViseRunova() {
        byte[] fajl = new GraditeljDocx().dodaj(pasusSa("", run("<w:b/>", "Subotica, {DA") + run("", "TU") + run("", "M}, {DATUM}"))).fajl();
        DocxDokument.Pasus p = DocxCitac.procitaj(DocxDatum.upisi(fajl, LocalDate.of(2027, 1, 5))).pasusi().getFirst();
        assertThat(p.tekst()).isEqualTo("Subotica, 5. januar 2027., 5. januar 2027.");
        assertThat(p.runovi().getFirst().tekst()).isEqualTo("Subotica, 5. januar 2027.");
    }

    @Test
    void oznakaUPodnozju() {
        byte[] fajl = DocxDatum.upisi(new GraditeljDocx().podnozje("footer1", GraditeljDocx.pasus("", "{DATUM}")).p("Uvod").fajl(), DAN);
        assertThat(new String(DocxPaket.procitaj(fajl, true).delovi.get("word/footer1.xml"), java.nio.charset.StandardCharsets.UTF_8)).contains("23. decembar 2026.");
    }

    @Test
    void fajlBezOznakeOstajeIsti() {
        byte[] fajl = new GraditeljDocx().p("Subotica, {datum} DATUM").fajl();
        assertThat(DocxDatum.upisi(fajl, DAN)).isSameAs(fajl);
    }
}
