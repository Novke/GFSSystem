package tri.novica.gfssystem.service.fajltest.docx;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import tri.novica.gfssystem.service.fajltest.ProbniTest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Pečat na sva tri mesta, redosled u {@code w:settings} i nepromenjen ostatak fajla (spec 4). */
class DocxPecatTest {
    private static final String A = "0123456789abcdef0123456789abcdef", B = "f".repeat(32);

    private static List<String> podesavanja(byte[] fajl) {
        DocxPaket p = DocxPaket.procitaj(fajl, true);
        Document d = p.xml("word/settings.xml");
        return Xml.deca(d.getDocumentElement()).stream().map(Element::getLocalName).toList();
    }

    private static long obelezivaca(byte[] fajl) {
        return DocxCitac.procitaj(fajl).pasusi().size() == 0 ? 0 : new String(DocxPaket.procitaj(fajl, true).delovi.get("word/document.xml"),
                java.nio.charset.StandardCharsets.UTF_8).split("_Gfs", -1).length - 1;
    }

    @Test
    void probniFajlDobijaPecatNaTriMestaIIsteBajtove() {
        byte[] fajl = DocxPecat.upisi(ProbniTest.pocetni(), A);
        DocxPaket p = DocxPaket.procitaj(fajl, true);
        assertThat(DocxCitac.procitaj(fajl).pecati()).containsExactly(A);
        assertThat(p.delovi.keySet().iterator().next()).isEqualTo("[Content_Types].xml");
        assertThat(new String(p.delovi.get("docProps/custom.xml"), java.nio.charset.StandardCharsets.UTF_8)).contains(A);
        assertThat(podesavanja(fajl)).containsSubsequence("compat", "docVars");
        assertThat(obelezivaca(fajl)).isEqualTo(3);
        assertThat(DocxPecat.upisi(ProbniTest.pocetni(), A)).isEqualTo(fajl);
        DocxPaket pre = DocxPaket.procitaj(ProbniTest.pocetni(), true);
        assertThat(p.delovi.get("word/media/image1.png")).isEqualTo(pre.delovi.get("word/media/image1.png"));
        assertThat(p.delovi.keySet()).containsExactlyInAnyOrderElementsOf(pre.delovi.keySet());
    }

    @Test
    void fajlBezCustomXmlIBezCompat() {
        byte[] fajl = DocxPecat.upisi(new GraditeljDocx().podesavanja("<w:zoom/><w:rsids/><w:themeFontLang/>").p("Prvi").p("Drugi").fajl(), A);
        assertThat(podesavanja(fajl)).containsExactly("zoom", "docVars", "rsids", "themeFontLang");
        DocxPaket p = DocxPaket.procitaj(fajl, true);
        assertThat(p.ciljVrste("", "/relationships/custom-properties")).isEqualTo("docProps/custom.xml");
        assertThat(new String(p.delovi.get("[Content_Types].xml"), java.nio.charset.StandardCharsets.UTF_8)).contains("/docProps/custom.xml");
        assertThat(DocxCitac.procitaj(fajl).pecati()).containsExactly(A);
    }

    @Test
    void ponovnoPecacenjeUklanjaStariPecat() {
        byte[] fajl = DocxPecat.upisi(DocxPecat.upisi(ProbniTest.pocetni(), A), B);
        assertThat(DocxCitac.procitaj(fajl).pecati()).containsExactly(B);
        assertThat(obelezivaca(fajl)).isEqualTo(3);
    }

    @Test
    void prekopiranTekstNosiTudjPecat() {
        String oznaka = "<w:bookmarkStart w:id=\"900\" w:name=\"_Gfs" + B + "_2\"/><w:bookmarkEnd w:id=\"900\"/>";
        byte[] prekopirano = new GraditeljDocx().podesavanja("<w:docVars><w:docVar w:name=\"GfsPecat\" w:val=\"" + A + "\"/></w:docVars>")
                .dodaj(GraditeljDocx.pasusSa("", oznaka + GraditeljDocx.run("", "Tuđ tekst"))).fajl();
        assertThat(DocxCitac.procitaj(prekopirano).pecati()).containsExactlyInAnyOrder(A, B);
        assertThat(new GraditeljDocx().p("Bez pečata").procitaj().pecati()).isEmpty();
    }
}
