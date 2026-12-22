package tri.novica.gfssystem.service.fajltest.docx;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import javax.xml.XMLConstants;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Oznaka {@code {DATUM}} u početnom fajlu: pri izdavanju studentu postaje datum testa („22. decembar 2026.”), u telu, zaglavljima i
 * podnožjima. Word sme da je razbije na više runova; tada ceo datum dobija oblikovanje prvog. Fajl bez oznake ostaje isti bajt po bajt.
 */
public final class DocxDatum {
    public static final String OZNAKA = "{DATUM}";
    private static final List<String> MESECI = List.of("januar", "februar", "mart", "april", "maj", "jun", "jul", "avgust", "septembar",
            "oktobar", "novembar", "decembar");

    private DocxDatum() {}

    public static byte[] upisi(byte[] fajl, LocalDate datum) {
        DocxPaket paket = DocxPaket.procitaj(fajl, true);
        String folder = paket.glavni.substring(0, paket.glavni.lastIndexOf('/') + 1);
        Map<String, byte[]> izmenjeni = new LinkedHashMap<>();
        for (String deo : paket.delovi.keySet()) {
            if (!deo.equals(paket.glavni) && !deo.matches(Pattern.quote(folder) + "(header|footer)[^/]*\\.xml")) continue;
            Document d = paket.xml(deo);
            List<Element> pasusi = new ArrayList<>();
            Xml.potomci(d.getDocumentElement(), pasusi, List.of("p"));
            boolean izmenjen = false;
            for (Element p : pasusi) izmenjen |= zameni(p, zapis(datum));
            if (izmenjen) izmenjeni.put(deo, Xml.upisi(d));
        }
        if (izmenjeni.isEmpty()) return fajl;
        Map<String, byte[]> delovi = new LinkedHashMap<>(paket.delovi);
        delovi.putAll(izmenjeni);
        return DocxPaket.spakuj(delovi);
    }

    static String zapis(LocalDate d) {
        return d.getDayOfMonth() + ". " + MESECI.get(d.getMonthValue() - 1) + " " + d.getYear() + ".";
    }

    private static boolean zameni(Element pasus, String datum) {
        List<Element> tekstovi = new ArrayList<>();
        tekstovi(pasus, tekstovi);
        boolean izmenjen = false;
        for (int od; (od = spojeno(tekstovi).indexOf(OZNAKA)) >= 0; izmenjen = true) {
            int kraj = od + OZNAKA.length(), pocetak = 0;
            boolean upisan = false;
            for (Element t : tekstovi) {
                String s = t.getTextContent();
                int a = Math.max(od - pocetak, 0), b = Math.min(kraj - pocetak, s.length());
                pocetak += s.length();
                if (a >= b) continue;
                t.setTextContent(s.substring(0, a) + (upisan ? "" : datum) + s.substring(b));
                t.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve");
                upisan = true;
            }
        }
        return izmenjen;
    }

    private static String spojeno(List<Element> tekstovi) {
        StringBuilder r = new StringBuilder();
        tekstovi.forEach(t -> r.append(t.getTextContent()));
        return r.toString();
    }

    /** {@code w:t} ovog pasusa; pasus u okviru za tekst je svoj pasus. */
    private static void tekstovi(Element e, List<Element> r) {
        for (Element d : Xml.deca(e)) {
            if (d.getLocalName().equals("t")) r.add(d);
            else if (!d.getLocalName().equals("p")) tekstovi(d, r);
        }
    }
}
