package tri.novica.gfssystem.service.fajltest.docx;

import org.junit.jupiter.api.Test;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Polje;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Run;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Slika;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Tabela;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static tri.novica.gfssystem.service.fajltest.docx.GraditeljDocx.*;

/** Čitanje {@code .docx} po obrascima kako ih piše Word (dodatak B) i zaštita od neispravnih fajlova (spec 5). */
class DocxCitacTest {

    private static Pasus prvi(GraditeljDocx g) {
        return g.procitaj().pasusi().getFirst();
    }

    // ---------------------------------------------------------------- stilovi

    @Test
    void naslovSePrepoznajePoImenuStilaIKrozLanac() {
        List<Pasus> p = new GraditeljDocx().p(stil("Naslov1"), "Uvod").p(stil("Moj"), "Naslov").p(stil("TOCHeading"), "Contents").p("Tekst")
                .p("<w:outlineLvl w:val=\"1\"/>", "Bez stila").procitaj().pasusi();
        assertThat(p).extracting(Pasus::naslovniNivo).containsExactly(1, 1, null, null, null);
        assertThat(p).extracting(Pasus::nivoBezStila).containsExactly(null, null, null, null, 2);
        assertThat(p.getFirst().stil()).isEqualTo("heading 1");
    }

    @Test
    void vazeciFontIVelicinaKrozTemuStilIDirektno() {
        List<Pasus> p = new GraditeljDocx().p("Tekst").p(stil("Moj"), "Naslov")
                .dodaj(pasusSa("", run("<w:rStyle w:val=\"Jako\"/><w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Arial\"/><w:sz w:val=\"24\"/>", "Direktno"))).procitaj().pasusi();
        assertThat(p.get(0).runovi().getFirst()).isEqualTo(new Run("Tekst", "Calibri", "Calibri", 22, false, false, "auto"));
        assertThat(p.get(1).runovi().getFirst()).isEqualTo(new Run("Naslov", "Cambria", "Cambria", 28, true, false, "000000"));
        assertThat(p.get(2).runovi().getFirst()).isEqualTo(new Run("Direktno", "Times New Roman", "Arial", 24, true, false, "auto"));
    }

    @Test
    void svojstvoPasusaSeSpajaPoAtributu() {
        Pasus p = prvi(new GraditeljDocx().p("<w:spacing w:after=\"0\"/>" + jc("both"), "Tekst"));
        assertThat(p.prored()).isEqualTo(276);
        assertThat(p.poravnanje()).isEqualTo("both");
    }

    @Test
    void bezIkakvihPodatakaVelicinaJeDeset() {
        assertThat(prvi(new GraditeljDocx().stilovi("").p("Tekst")).runovi().getFirst()).isEqualTo(new Run("Tekst", "Times New Roman", "Times New Roman", 20, false, false, "auto"));
    }

    // ---------------------------------------------------------------- omotači i tekst

    @Test
    void citaKrozOmotaceAPreskaceObrisano() {
        DocxDokument d = new GraditeljDocx().dodaj("<w:sdt><w:sdtContent>" + pasus("", "U okviru") + "</w:sdtContent></w:sdt>")
                .dodaj(pasusSa("", "<w:ins>" + run("", "novo ") + "</w:ins><w:del><w:r><w:delText>staro</w:delText></w:r></w:del><w:hyperlink>" + run("", "link") + "</w:hyperlink>"))
                .dodaj(pasusSa("", "<w:r><mc:AlternateContent><mc:Choice><w:t>izbor</w:t></mc:Choice><mc:Fallback><w:t>rezerva</w:t></mc:Fallback></mc:AlternateContent></w:r>")).procitaj();
        assertThat(d.pasusi()).extracting(Pasus::tekst).containsExactly("U okviru", "novo link", "izbor");
    }

    @Test
    void prelomPreTekstaIPosleSadrzaja() {
        List<Pasus> p = new GraditeljDocx().dodaj(pasusSa("", PRELOM + run("", "Posle preloma"))).dodaj(pasusSa("", run("", "Pre preloma") + PRELOM))
                .dodaj(pasusSa("", PRELOM)).p("<w:pageBreakBefore/>", "Nova strana").p("").procitaj().pasusi();
        assertThat(p).extracting(Pasus::prelomPre).containsExactly(true, false, false, true, false);
        assertThat(p).extracting(Pasus::prelomPosle).containsExactly(false, true, true, false, false);
        assertThat(p).extracting(Pasus::prazan).containsExactly(false, false, false, false, true);
    }

    // ---------------------------------------------------------------- polja

    @Test
    void sadrzajKrozVisePasusaSaUgnezdenimPoljima() {
        DocxDokument d = new GraditeljDocx()
                .dodaj(pasusSa(stil("TOC1"), pocetakPolja(" TOC \\o \"1-3\" \\h ") + run("", "1") + "<w:r><w:tab/></w:r>" + run("", "Uvod") + polje(" PAGEREF _Toc1 \\h ", run("", "3"))))
                .dodaj(pasusSa(stil("TOC1"), run("", "Zaključak") + "<w:r><w:tab/></w:r>" + run("", "9")))
                .dodaj(pasusSa("", KRAJ_POLJA)).p("Uvod").procitaj();
        Polje toc = d.polja().getFirst();
        assertThat(toc.sadrzaj()).isTrue();
        assertThat(toc.stavke()).containsExactly("1\tUvod3", "Zaključak\t9");
        assertThat(List.of(toc.pocetak(), toc.kraj())).containsExactly(0, 2);
        assertThat(d.pasusi()).extracting(Pasus::uRezultatuPolja).containsExactly(true, true, false, false);
        assertThat(d.pasusi().get(2).prazan()).isFalse();
    }

    @Test
    void naslovOtkucanUPasusuSaKrajemSadrzajaNijeStavkaSadrzaja() {
        DocxDokument d = new GraditeljDocx().dodaj(pasusSa("", pocetakPolja("TOC") + run("", "Uvod\t1"))).dodaj(pasusSa(stil("Naslov1"), KRAJ_POLJA + run("", "Uvod"))).procitaj();
        assertThat(d.pasusi()).extracting(Pasus::uRezultatuPolja).containsExactly(true, false);
    }

    @Test
    void natpisIzJednostavnogISlozenogPolja() {
        List<Pasus> p = new GraditeljDocx().dodaj(natpis("Slika", 1, "Dron")).dodaj(pasusSa("", run("", "Table ") + polje(" SEQ Table \\* ARABIC ", run("", "1")))).procitaj().pasusi();
        assertThat(p).extracting(Pasus::natpisOznaka).containsExactly("Slika", "Table");
        assertThat(p.getFirst().tekst()).isEqualTo("Slika 1. Dron");
    }

    @Test
    void spisakSlikaNijeSadrzaj() {
        Polje p = new GraditeljDocx().dodaj(pasusSa("", polje(" TOC \\h \\z \\c \"Slika\" ", run("", "Slika 1")))).procitaj().polja().getFirst();
        assertThat(p.spisak()).isTrue();
        assertThat(p.sadrzaj()).isFalse();
    }

    // ---------------------------------------------------------------- sekcije

    @Test
    void podnozjeSeNasledjujeAPrvaStranaVaziSamoUzTitlePg() {
        String veza = "<w:footerReference w:type=\"default\" r:id=\"rIdF\"/>", prva = "<w:footerReference w:type=\"first\" r:id=\"rIdF\"/>";
        GraditeljDocx g = new GraditeljDocx().podnozje("rIdF", PODNOZJE_SA_BROJEM);
        assertThat(g.p(sekcija(""), "A").p(sekcija(veza), "B").p("C").procitaj().sekcije()).extracting(DocxDokument.Sekcija::imaBrojStrane).containsExactly(false, true, true);
        assertThat(new GraditeljDocx().podnozje("rIdF", PODNOZJE_SA_BROJEM).poslednjaSekcija(sekcija(prva)).p("A").procitaj().sekcije().getFirst().imaBrojStrane()).isFalse();
        assertThat(new GraditeljDocx().podnozje("rIdF", PODNOZJE_SA_BROJEM).poslednjaSekcija(sekcija(prva + "<w:titlePg/>")).p("A").procitaj().sekcije().getFirst().imaBrojStrane()).isTrue();
    }

    @Test
    void numpagesIPagerefNisuBrojStrane() {
        for (String polje : List.of(" NUMPAGES ", " PAGEREF _Toc1 "))
            assertThat(new GraditeljDocx().podnozje("rIdF", pasusSa("", "<w:fldSimple w:instr=\"" + polje + "\"/>"))
                    .poslednjaSekcija(sekcija("<w:footerReference w:type=\"default\" r:id=\"rIdF\"/>")).p("A").procitaj().sekcije().getFirst().imaBrojStrane()).isFalse();
    }

    // ---------------------------------------------------------------- numerisanje

    private static final String VISE_NIVOA = """
            <w:abstractNum w:abstractNumId="0"><w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:pStyle w:val="Naslov1"/><w:lvlText w:val="%1"/></w:lvl>
            <w:lvl w:ilvl="1"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:pStyle w:val="Naslov2"/><w:lvlText w:val="%1.%2"/></w:lvl></w:abstractNum>
            <w:abstractNum w:abstractNumId="1"><w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="bullet"/><w:lvlText w:val="•"/></w:lvl></w:abstractNum>
            <w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num>
            <w:num w:numId="2"><w:abstractNumId w:val="0"/><w:lvlOverride w:ilvl="0"><w:startOverride w:val="7"/></w:lvlOverride></w:num>
            <w:num w:numId="3"><w:abstractNumId w:val="1"/></w:num>""";

    private static String num(int nivo, int id) {
        return "<w:numPr><w:ilvl w:val=\"" + nivo + "\"/><w:numId w:val=\"" + id + "\"/></w:numPr>";
    }

    @Test
    void prikazanBrojDirektnogNumerisanja() {
        List<Pasus> p = new GraditeljDocx().numerisanje(VISE_NIVOA).p(num(0, 1), "A").p(num(1, 1), "B").p(num(1, 1), "C").p(num(0, 1), "D").p(num(1, 1), "E")
                .p(num(0, 0), "Bez").p(num(0, 3), "Tačka").p(num(0, 2), "Od sedam").procitaj().pasusi();
        assertThat(p).extracting(Pasus::prikazanBroj).containsExactly("1", "1.1", "1.2", "2", "2.1", null, null, "7");
    }

    @Test
    void brojIzStilaNaslovaPoPStyle() {
        String stilovi = STILOVI.replace("<w:outlineLvl w:val=\"0\"/>", "<w:numPr><w:numId w:val=\"1\"/></w:numPr><w:outlineLvl w:val=\"0\"/>")
                .replace("<w:outlineLvl w:val=\"1\"/>", "<w:numPr><w:numId w:val=\"1\"/></w:numPr><w:outlineLvl w:val=\"1\"/>");
        List<Pasus> p = new GraditeljDocx().stilovi(stilovi).numerisanje(VISE_NIVOA).p(stil("Naslov1"), "A").p(stil("Naslov2"), "B")
                .p(stil("Naslov1") + num(0, 0), "Literatura").p(stil("Naslov1"), "C").procitaj().pasusi();
        assertThat(p).extracting(Pasus::prikazanBroj).containsExactly("1", "1.1", null, "2");
    }

    // ---------------------------------------------------------------- tabele i slike

    @Test
    void zaglavljePodebljanoKrozStilTabeleSamoUzTblLook() {
        for (boolean ukljucen : new boolean[]{true, false}) {
            Tabela t = new GraditeljDocx().dodaj("<w:tbl><w:tblPr><w:tblStyle w:val=\"Mreza\"/><w:tblW w:w=\"5000\" w:type=\"pct\"/><w:tblLook w:val=\""
                    + (ukljucen ? "04A0" : "0480") + "\"/></w:tblPr><w:tr><w:tc>" + pasus("", "Dron") + "</w:tc></w:tr><w:tr><w:tc>" + pasus("", "DJI") + "</w:tc></w:tr></w:tbl>")
                    .procitaj().tabele().getFirst();
            assertThat(t.zaglavlje()).extracting(Pasus::tekst).containsExactly("Dron");
            assertThat(t.zaglavlje().getFirst().runovi().getFirst().podebljan()).isEqualTo(ukljucen);
            assertThat(t.sirina()).isEqualTo(t.sirinaTeksta()).isEqualTo(11906 - 2 * 1417);
        }
    }

    @Test
    void odnosSlikeSaIsecanjem() {
        GraditeljDocx g = new GraditeljDocx().png("rIdA", 400, 200).dodaj(pasusSa("", slika("rIdA", 3_600_000, 1_800_000, true)))
                .dodaj(pasusSa("", slika("rIdA", 1_800_000, 1_800_000, false).replace("</pic:blipFill>", "<a:srcRect l=\"25000\" r=\"25000\"/></pic:blipFill>")));
        List<Slika> s = g.procitaj().pasusi().stream().flatMap(p -> p.slike().stream()).toList();
        assertThat(s).extracting(Slika::uRedu).containsExactly(true, false);
        assertThat(s).allSatisfy(x -> assertThat(x.odnos()).isCloseTo(x.prirodniOdnos(), within(1e-9)));
    }

    @Test
    void mereJpega() {
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 4, 1, 1, (byte) 0xFF, (byte) 0xC2, 0, 17, 8, 1, 0, 2, 0, 3, 0, 0, 0, 0};
        assertThat(SlikaMere.iz(jpeg)).isEqualTo(new SlikaMere(512, 256));
        assertThat(SlikaMere.iz(new byte[]{(byte) 0xFF, (byte) 0xD8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0})).isNull();
    }

    // ---------------------------------------------------------------- zaštita

    private static void odbijen(byte[] fajl, String poruka) {
        assertThatThrownBy(() -> DocxCitac.procitaj(fajl)).isInstanceOf(SystemException.class).hasMessage(poruka);
    }

    private static Map<String, byte[]> osnova(String dokument) {
        Map<String, byte[]> d = new LinkedHashMap<>();
        d.put("[Content_Types].xml", "<Types/>".getBytes(StandardCharsets.UTF_8));
        d.put("_rels/.rels", ("<Relationships><Relationship Id=\"a\" Type=\"x/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>").getBytes(StandardCharsets.UTF_8));
        d.put("word/document.xml", dokument.getBytes(StandardCharsets.UTF_8));
        return d;
    }

    @Test
    void nijeWordDokument() {
        odbijen(new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 1, 2}, DocxPaket.STARI_FORMAT);
        odbijen("%PDF-1.7".getBytes(StandardCharsets.UTF_8), DocxPaket.NIJE_WORD);
        odbijen(new byte[0], DocxPaket.NIJE_WORD);
        odbijen(GraditeljDocx.zip(Map.of("a.txt", new byte[]{1})), DocxPaket.NIJE_WORD);
        odbijen(GraditeljDocx.zip(osnova("<w:workbook xmlns:w=\"w\"/>")), DocxPaket.NIJE_WORD);
        odbijen(java.util.Arrays.copyOf(new GraditeljDocx().p("A").fajl(), 300), DocxPaket.NIJE_WORD);
        odbijen(new GraditeljDocx().saMakroima().p("A").fajl(), DocxPaket.MAKROI);
    }

    @Test
    void doctypeIDubokoUgnezdenXmlSeOdbijaju() {
        odbijen(GraditeljDocx.zip(osnova("<!DOCTYPE a [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><document>&x;</document>")), DocxPaket.NIJE_WORD);
        odbijen(GraditeljDocx.zip(osnova("<document>" + "<a>".repeat(5000) + "</a>".repeat(5000) + "</document>")), DocxPaket.NIJE_WORD);
    }

    @Test
    void zipBombaSeOdbija() {
        Map<String, byte[]> velikXml = osnova("<document/>");
        velikXml.put("word/veliki.xml", new byte[DocxPaket.MAX_XML + 1]);
        odbijen(GraditeljDocx.zip(velikXml), DocxPaket.NIJE_WORD);
        Map<String, byte[]> ukupno = osnova("<document/>");
        for (int i = 0; i < 6; i++) ukupno.put("word/media/" + i + ".bin", new byte[18 * 1024 * 1024]);
        odbijen(GraditeljDocx.zip(ukupno), DocxPaket.NIJE_WORD);
        Map<String, byte[]> mnogo = osnova("<document/>");
        for (int i = 0; i < DocxPaket.MAX_STAVKI; i++) mnogo.put("x" + i, new byte[0]);
        odbijen(GraditeljDocx.zip(mnogo), DocxPaket.NIJE_WORD);
    }
}
