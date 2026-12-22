package tri.novica.gfssystem.service.fajltest.docx;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Mali {@code .docx} za testove: telo i delovi se zadaju kao XML, onako kako ih piše Word (dodatak B specifikacije). */
public final class GraditeljDocx {
    private static final String NS = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" "
            + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" "
            + "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" "
            + "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" "
            + "xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\" "
            + "xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\" "
            + "xmlns:m=\"http://schemas.openxmlformats.org/officeDocument/2006/math\"";
    private static final String VEZA = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    private static final String TIP = "application/vnd.openxmlformats-officedocument.wordprocessingml.";

    /** Podrazumevani stilovi Worda 2010: Calibri 11 iz teme, Heading 1 plav, prored 1,15. */
    public static final String STILOVI = """
            <w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:asciiTheme="minorHAnsi" w:hAnsiTheme="minorHAnsi"/><w:sz w:val="22"/></w:rPr></w:rPrDefault>
            <w:pPrDefault><w:pPr><w:spacing w:after="200" w:line="276" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>
            <w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>
            <w:style w:type="paragraph" w:styleId="Naslov1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:pPr><w:outlineLvl w:val="0"/></w:pPr>
              <w:rPr><w:rFonts w:asciiTheme="majorHAnsi" w:hAnsiTheme="majorHAnsi"/><w:b/><w:color w:val="365F91" w:themeColor="accent1" w:themeShade="BF"/><w:sz w:val="28"/></w:rPr></w:style>
            <w:style w:type="paragraph" w:styleId="Naslov2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/><w:pPr><w:outlineLvl w:val="1"/></w:pPr></w:style>
            <w:style w:type="paragraph" w:styleId="Moj"><w:name w:val="Moj naslov"/><w:basedOn w:val="Naslov1"/><w:rPr><w:color w:val="000000"/></w:rPr></w:style>
            <w:style w:type="paragraph" w:styleId="TOCHeading"><w:name w:val="TOC Heading"/><w:basedOn w:val="Naslov1"/><w:pPr><w:outlineLvl w:val="9"/></w:pPr></w:style>
            <w:style w:type="paragraph" w:styleId="TOC1"><w:name w:val="toc 1"/><w:basedOn w:val="Normal"/></w:style>
            <w:style w:type="paragraph" w:styleId="Caption"><w:name w:val="caption"/><w:basedOn w:val="Normal"/></w:style>
            <w:style w:type="character" w:styleId="Jako"><w:name w:val="Strong"/><w:rPr><w:b/></w:rPr></w:style>
            <w:style w:type="table" w:styleId="Mreza"><w:name w:val="Light Grid"/><w:tblStylePr w:type="firstRow"><w:rPr><w:b/></w:rPr></w:tblStylePr></w:style>
            """;

    private final StringBuilder telo = new StringBuilder();
    private final Map<String, String> delovi = new LinkedHashMap<>();
    private final Map<String, byte[]> binarni = new LinkedHashMap<>();
    private final StringBuilder veze = new StringBuilder();
    private final StringBuilder tipovi = new StringBuilder();
    private String stilovi = STILOVI;
    private String podesavanja = "<w:compat/>";
    private String sekcija = sekcija("");
    private String glavniTip = TIP + "document.main+xml";

    public GraditeljDocx dodaj(String xml) {
        telo.append(xml);
        return this;
    }

    /** Pasus bez posebnih svojstava. */
    public GraditeljDocx p(String tekst) {
        return dodaj(pasus("", tekst));
    }

    public GraditeljDocx p(String pPr, String tekst) {
        return dodaj(pasus(pPr, tekst));
    }

    public GraditeljDocx stilovi(String xml) {
        stilovi = xml;
        return this;
    }

    public GraditeljDocx podesavanja(String xml) {
        podesavanja = xml;
        return this;
    }

    /** Poslednja sekcija, na kraju {@code w:body}. */
    public GraditeljDocx poslednjaSekcija(String xml) {
        sekcija = xml;
        return this;
    }

    public GraditeljDocx saMakroima() {
        glavniTip = "application/vnd.ms-word.document.macroEnabled.main+xml";
        return this;
    }

    /** Podnožje ili zaglavlje sa vezom {@code id}. */
    public GraditeljDocx podnozje(String id, String xml) {
        delovi.put("word/" + id + ".xml", "<w:ftr " + NS + ">" + xml + "</w:ftr>");
        return veza(id, "footer", id + ".xml");
    }

    public GraditeljDocx numerisanje(String xml) {
        delovi.put("word/numbering.xml", "<w:numbering " + NS + ">" + xml + "</w:numbering>");
        return veza("rIdNum", "numbering", "numbering.xml");
    }

    /** PNG datih mera (samo zaglavlje: čitač dalje ne gleda). */
    public GraditeljDocx png(String id, int sirina, int visina) {
        byte[] b = ByteBuffer.allocate(33).put(new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10}).putInt(13).put("IHDR".getBytes(StandardCharsets.US_ASCII))
                .putInt(sirina).putInt(visina).array();
        binarni.put("word/media/" + id + ".png", b);
        return veza(id, "image", "media/" + id + ".png");
    }

    private GraditeljDocx veza(String id, String vrsta, String cilj) {
        veze.append("<Relationship Id=\"").append(id).append("\" Type=\"").append(VEZA).append(vrsta).append("\" Target=\"").append(cilj).append("\"/>");
        return this;
    }

    public byte[] fajl() {
        Map<String, byte[]> sve = new LinkedHashMap<>();
        sve.put("[Content_Types].xml", utf("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"" + glavniTip + "\"/>" + tipovi + "</Types>"));
        sve.put("_rels/.rels", utf(veze("<Relationship Id=\"rId1\" Type=\"" + VEZA + "officeDocument\" Target=\"word/document.xml\"/>")));
        sve.put("word/_rels/document.xml.rels", utf(veze("<Relationship Id=\"rIdS\" Type=\"" + VEZA + "styles\" Target=\"styles.xml\"/>"
                + "<Relationship Id=\"rIdP\" Type=\"" + VEZA + "settings\" Target=\"settings.xml\"/><Relationship Id=\"rIdT\" Type=\"" + VEZA
                + "theme\" Target=\"theme/theme1.xml\"/>" + veze)));
        sve.put("word/document.xml", utf("<w:document " + NS + "><w:body>" + telo + sekcija + "</w:body></w:document>"));
        sve.put("word/styles.xml", utf("<w:styles " + NS + ">" + stilovi + "</w:styles>"));
        sve.put("word/settings.xml", utf("<w:settings " + NS + ">" + podesavanja + "</w:settings>"));
        sve.put("word/theme/theme1.xml", utf("<a:theme " + NS + "><a:themeElements><a:fontScheme><a:majorFont><a:latin typeface=\"Cambria\"/></a:majorFont>"
                + "<a:minorFont><a:latin typeface=\"Calibri\"/></a:minorFont></a:fontScheme></a:themeElements></a:theme>"));
        delovi.forEach((ime, xml) -> sve.put(ime, utf(xml)));
        sve.putAll(binarni);
        return zip(sve);
    }

    public DocxDokument procitaj() {
        return DocxCitac.procitaj(fajl());
    }

    private static String veze(String xml) {
        return "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" + xml + "</Relationships>";
    }

    private static byte[] utf(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] zip(Map<String, byte[]> delovi) {
        ByteArrayOutputStream izlaz = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(izlaz)) {
            for (Map.Entry<String, byte[]> e : delovi.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return izlaz.toByteArray();
    }

    // ---------------------------------------------------------------- delovi XML-a

    public static String run(String rPr, String tekst) {
        return "<w:r>" + (rPr.isEmpty() ? "" : "<w:rPr>" + rPr + "</w:rPr>") + "<w:t xml:space=\"preserve\">" + tekst + "</w:t></w:r>";
    }

    public static String pasus(String pPr, String tekst) {
        return pasusSa(pPr, tekst.isEmpty() ? "" : run("", tekst));
    }

    public static String pasusSa(String pPr, String sadrzaj) {
        return "<w:p>" + (pPr.isEmpty() ? "" : "<w:pPr>" + pPr + "</w:pPr>") + sadrzaj + "</w:p>";
    }

    public static String stil(String id) {
        return "<w:pStyle w:val=\"" + id + "\"/>";
    }

    public static String jc(String v) {
        return "<w:jc w:val=\"" + v + "\"/>";
    }

    public static final String PRELOM = "<w:r><w:br w:type=\"page\"/></w:r>";

    /** Složeno polje; {@code rezultat} je XML između {@code separate} i {@code end}. */
    public static String polje(String instrukcija, String rezultat) {
        return pocetakPolja(instrukcija) + rezultat + KRAJ_POLJA;
    }

    public static String pocetakPolja(String instrukcija) {
        return "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText xml:space=\"preserve\">" + instrukcija
                + "</w:instrText></w:r><w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>";
    }

    public static final String KRAJ_POLJA = "<w:r><w:fldChar w:fldCharType=\"end\"/></w:r>";

    public static String natpis(String oznaka, int broj, String tekst) {
        return pasusSa(stil("Caption"), run("", oznaka + " ") + "<w:fldSimple w:instr=\" SEQ " + oznaka + " \\* ARABIC \">" + run("", "" + broj)
                + "</w:fldSimple>" + run("", ". " + tekst));
    }

    public static String slika(String id, int cx, int cy, boolean uRedu) {
        String okvir = uRedu ? "inline" : "anchor";
        return "<w:r><w:drawing><wp:" + okvir + "><wp:extent cx=\"" + cx + "\" cy=\"" + cy + "\"/><a:graphic><a:graphicData><pic:pic><pic:blipFill><a:blip r:embed=\""
                + id + "\"/></pic:blipFill></pic:pic></a:graphicData></a:graphic></wp:" + okvir + "></w:drawing></w:r>";
    }

    /** Sekcija A4 sa marginama 2,5 cm; {@code dodatak} ide pre mera (veze zaglavlja, vrsta) ili posle ({@code pgNumType}). */
    public static String sekcija(String dodatak) {
        return sekcija(dodatak, 1417, 1417, 1417, 1417);
    }

    public static String sekcija(String dodatak, int gore, int desno, int dole, int levo) {
        return "<w:sectPr>" + dodatak + "<w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"" + gore + "\" w:right=\"" + desno + "\" w:bottom=\"" + dole
                + "\" w:left=\"" + levo + "\"/></w:sectPr>";
    }

    public static final String PODNOZJE_SA_BROJEM = "<w:sdt><w:sdtPr/><w:sdtContent>" + pasusSa("", polje(" PAGE   \\* MERGEFORMAT ", run("", "2"))) + "</w:sdtContent></w:sdt>";
}
