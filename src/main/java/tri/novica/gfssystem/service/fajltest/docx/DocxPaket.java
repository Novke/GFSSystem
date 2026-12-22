package tri.novica.gfssystem.service.fajltest.docx;

import org.springframework.http.HttpStatus;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import tri.novica.gfssystem.exceptions.SystemException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * ZIP omotač {@code .docx} fajla, čitan sa zaštitom (spec 5.1): broj stavki, raspakovani bajtovi (broje se, zaglavlju se ne
 * veruje), veličina XML dela i broj oznaka u njemu. Slike se pri pregledu čuvaju samo do {@link #MAX_ZAGLAVLJE_SLIKE}.
 */
final class DocxPaket {
    static final long MAX_FAJL = 10L * 1024 * 1024;
    static final int MAX_STAVKI = 2000;
    static final long MAX_UKUPNO = 100L * 1024 * 1024;
    static final int MAX_XML = 20 * 1024 * 1024;
    /** DOM je mnogo veći od XML teksta; seminarski rad ima nekoliko desetina hiljada oznaka. */
    static final int MAX_OZNAKA = 1_500_000;
    static final int MAX_ZAGLAVLJE_SLIKE = 512 * 1024;

    static final String NIJE_WORD = "Fajl nije Word dokument (.docx).";
    static final String STARI_FORMAT = "Ovo je stari format (.doc). U Wordu izaberi Save As → Word Document (.docx).";
    static final String MAKROI = "Fajl sa makroima se ne prima. Sačuvaj kao Word Document (.docx).";
    static final String SADRZAJ = "[Content_Types].xml";

    /** Delovi redom iz ZIP-a (ime bez vodeće kose crte). */
    final Map<String, byte[]> delovi;
    final String glavni;

    private DocxPaket(Map<String, byte[]> delovi, String glavni) {
        this.delovi = delovi;
        this.glavni = glavni;
    }

    static DocxPaket procitaj(byte[] fajl, boolean celeSlike) {
        if (fajl.length > MAX_FAJL) throw new SystemException("Fajl je veći od 10 MB.", HttpStatus.CONTENT_TOO_LARGE);
        if (pocinje(fajl, 0xD0, 0xCF, 0x11, 0xE0)) throw losFajl(STARI_FORMAT);
        if (!pocinje(fajl, 'P', 'K', 3, 4)) throw losFajl(NIJE_WORD);
        Map<String, byte[]> delovi = raspakuj(fajl, celeSlike);
        if (!delovi.containsKey(SADRZAJ)) throw losFajl(NIJE_WORD);
        String glavni = new DocxPaket(delovi, null).ciljVrste("", "/relationships/officeDocument");
        if (glavni == null || !delovi.containsKey(glavni) || !jeXml(glavni)) throw losFajl(NIJE_WORD);
        DocxPaket paket = new DocxPaket(delovi, glavni);
        if (paket.saMakroima()) throw losFajl(MAKROI);
        if (!"document".equals(paket.xml(glavni).getDocumentElement().getLocalName())) throw losFajl(NIJE_WORD);
        return paket;
    }

    private static Map<String, byte[]> raspakuj(byte[] fajl, boolean celeSlike) {
        Map<String, byte[]> delovi = new LinkedHashMap<>();
        long ukupno = 0;
        int stavki = 0;
        byte[] deo = new byte[16 * 1024];
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(fajl))) {
            for (ZipEntry stavka; (stavka = zip.getNextEntry()) != null; ) {
                if (++stavki > MAX_STAVKI) throw losFajl(NIJE_WORD);
                String ime = stavka.getName().startsWith("/") ? stavka.getName().substring(1) : stavka.getName();
                boolean xml = jeXml(ime);
                long najvise = xml || celeSlike ? Long.MAX_VALUE : MAX_ZAGLAVLJE_SLIKE;
                ByteArrayOutputStream sadrzaj = new ByteArrayOutputStream();
                for (int n; (n = zip.read(deo)) > 0; ) {
                    ukupno += n;
                    if (ukupno > MAX_UKUPNO || xml && sadrzaj.size() + n > MAX_XML) throw losFajl(NIJE_WORD);
                    if (sadrzaj.size() < najvise) sadrzaj.write(deo, 0, n);
                }
                if (!stavka.isDirectory()) delovi.putIfAbsent(ime, sadrzaj.toByteArray());
            }
        } catch (IOException | IllegalArgumentException e) {
            throw losFajl(NIJE_WORD);
        }
        return delovi;
    }

    /** Delovi datim redom, bez promene sadržaja. */
    static byte[] spakuj(Map<String, byte[]> delovi) {
        ByteArrayOutputStream izlaz = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(izlaz)) {
            for (Map.Entry<String, byte[]> e : delovi.entrySet()) {
                ZipEntry stavka = new ZipEntry(e.getKey());
                // Stalno vreme: ponovno preuzimanje daje iste bajtove. 1980. je najraniji datum koji ZIP zna, kao u Wordu.
                stavka.setTimeLocal(LocalDateTime.of(1980, 1, 1, 0, 0));
                zip.putNextEntry(stavka);
                zip.write(e.getValue());
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return izlaz.toByteArray();
    }

    private boolean saMakroima() {
        for (Element e : Xml.deca(xml(SADRZAJ).getDocumentElement(), "Override")) {
            String deo = Xml.atribut(e, "PartName"), tip = Xml.atribut(e, "ContentType");
            if (("/" + glavni).equalsIgnoreCase(deo) && tip != null && tip.contains("macroEnabled")) return true;
        }
        return false;
    }

    /** Parsiran XML deo ili {@code null} kad ga nema. */
    Document xml(String ime) {
        byte[] b = ime == null ? null : delovi.get(ime);
        if (b == null) return null;
        int oznaka = 0;
        for (byte x : b) if (x == '<' && ++oznaka > MAX_OZNAKA) throw losFajl(NIJE_WORD);
        return Xml.parsiraj(b);
    }

    /** Veze dela ({@code word/document.xml} → {@code word/_rels/document.xml.rels}): id → cilj; spoljne se preskaču. */
    Map<String, String> veze(String deo) {
        Map<String, String> r = new LinkedHashMap<>();
        for (Element v : vezeXml(deo)) r.put(Xml.atribut(v, "Id"), putanja(deo, Xml.atribut(v, "Target")));
        return r;
    }

    /** Cilj prve veze čija se vrsta završava datim nastavkom ({@code /relationships/settings}). */
    String ciljVrste(String deo, String nastavak) {
        for (Element v : vezeXml(deo)) {
            String vrsta = Xml.atribut(v, "Type");
            if (vrsta != null && vrsta.endsWith(nastavak)) return putanja(deo, Xml.atribut(v, "Target"));
        }
        return null;
    }

    static String imeVeza(String deo) {
        int crta = deo.lastIndexOf('/');
        return deo.substring(0, crta + 1) + "_rels/" + deo.substring(crta + 1) + ".rels";
    }

    private List<Element> vezeXml(String deo) {
        Document d = xml(imeVeza(deo));
        if (d == null) return List.of();
        return Xml.deca(d.getDocumentElement(), "Relationship").stream()
                .filter(v -> !"External".equals(Xml.atribut(v, "TargetMode")) && Xml.atribut(v, "Target") != null).toList();
    }

    private static String putanja(String deo, String cilj) {
        if (cilj.startsWith("/")) return cilj.substring(1);
        String folder = deo.substring(0, deo.lastIndexOf('/') + 1);
        while (cilj.startsWith("../")) {
            cilj = cilj.substring(3);
            folder = folder.isEmpty() ? "" : folder.substring(0, folder.lastIndexOf('/', folder.length() - 2) + 1);
        }
        return folder + (cilj.startsWith("./") ? cilj.substring(2) : cilj);
    }

    private static boolean jeXml(String ime) {
        String m = ime.toLowerCase(Locale.ROOT);
        return m.endsWith(".xml") || m.endsWith(".rels");
    }

    private static boolean pocinje(byte[] b, int... znaci) {
        if (b.length < znaci.length) return false;
        for (int i = 0; i < znaci.length; i++) if ((b[i] & 0xFF) != znaci[i]) return false;
        return true;
    }

    static SystemException losFajl(String poruka) {
        return new SystemException(poruka, HttpStatus.BAD_REQUEST);
    }
}
