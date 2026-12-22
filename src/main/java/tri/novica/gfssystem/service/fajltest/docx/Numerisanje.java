package tri.novica.gfssystem.service.fajltest.docx;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code word/numbering.xml} i brojači: {@link #sledeca} se zove za svaki pasus redom po dokumentu i vraća oznaku koju Word crta.
 * Brojač je po ({@code abstractNum}, nivo); povećanje na nivou poništava dublje nivoe.
 */
final class Numerisanje {
    private static final int NIVOA = 9;

    private record Nivo(int start, String format, String tekst, String stil) {}

    private record Broj(String apstraktni, Map<Integer, Integer> novPocetak, Map<Integer, Nivo> zamene) {}

    private final Map<String, Map<Integer, Nivo>> apstraktni = new HashMap<>();
    private final Map<String, String> prekoStila = new HashMap<>();
    private final Map<String, Broj> brojevi = new HashMap<>();
    private final Map<String, Integer[]> brojaci = new HashMap<>();
    private final Set<String> poceti = new HashSet<>();
    private final Stilovi stilovi;

    Numerisanje(Document xml, Stilovi stilovi) {
        this.stilovi = stilovi;
        if (xml == null) return;
        for (Element a : Xml.deca(xml.getDocumentElement(), "abstractNum")) {
            String id = Xml.atribut(a, "abstractNumId");
            Map<Integer, Nivo> nivoi = new HashMap<>();
            for (Element l : Xml.deca(a, "lvl")) dodaj(nivoi, l);
            apstraktni.put(id, nivoi);
            String veza = Xml.val(a, "numStyleLink");
            if (veza != null) prekoStila.put(id, veza);
        }
        for (Element n : Xml.deca(xml.getDocumentElement(), "num")) {
            Map<Integer, Integer> poceci = new HashMap<>();
            Map<Integer, Nivo> zamene = new HashMap<>();
            for (Element o : Xml.deca(n, "lvlOverride")) {
                Integer nivo = Xml.ceo(Xml.atribut(o, "ilvl")), pocetak = Xml.ceo(Xml.val(o, "startOverride"));
                if (nivo != null && pocetak != null) poceci.put(nivo, pocetak);
                for (Element l : Xml.deca(o, "lvl")) dodaj(zamene, l);
            }
            brojevi.put(Xml.atribut(n, "numId"), new Broj(Xml.val(n, "abstractNumId"), poceci, zamene));
        }
    }

    private static void dodaj(Map<Integer, Nivo> nivoi, Element l) {
        Integer nivo = Xml.ceo(Xml.atribut(l, "ilvl")), start = Xml.ceo(Xml.val(l, "start"));
        String format = Xml.val(l, "numFmt"), tekst = Xml.val(l, "lvlText");
        if (nivo != null) nivoi.put(nivo, new Nivo(start == null ? 0 : start, format == null ? "decimal" : format, tekst == null ? "" : tekst, Xml.val(l, "pStyle")));
    }

    /** Oznaka stavke automatske liste: {@code broj} kako ga Word crta ({@code 2.1}), {@code null} za tačkicu. */
    record Oznaka(String broj) {}

    /** Oznaka pasusa, ili {@code null} kad pasus nije u listi ili lista ne crta ništa. */
    Oznaka sledeca(Element pPr, List<Stilovi.Stil> lanac) {
        Element direktno = Xml.dete(pPr, "numPr");
        String numId = Xml.val(direktno, "numId");
        Integer ilvl = Xml.ceo(Xml.val(direktno, "ilvl"));
        Stilovi.Stil nosilac = null;
        for (Stilovi.Stil s : lanac) {
            if (numId != null) break;
            Element uStilu = Xml.dete(s.pPr(), "numPr");
            numId = Xml.val(uStilu, "numId");
            if (numId != null) nosilac = s;
            if (ilvl == null) ilvl = Xml.ceo(Xml.val(uStilu, "ilvl"));
        }
        Broj broj = numId == null || numId.equals("0") ? null : brojevi.get(numId);
        if (broj == null) return null;
        String koren = koren(broj.apstraktni());
        Map<Integer, Nivo> nivoi = new HashMap<>(apstraktni.getOrDefault(koren, Map.of()));
        nivoi.putAll(broj.zamene());
        if (ilvl == null) ilvl = nosilac == null ? 0 : nivoStila(nivoi, lanac);
        Nivo nivo = nivoi.get(ilvl);
        if (nivo == null || ilvl < 0 || ilvl >= NIVOA) return null;

        Integer[] b = brojaci.computeIfAbsent(koren, k -> new Integer[NIVOA]);
        Integer novPocetak = broj.novPocetak().get(ilvl);
        if (novPocetak != null && poceti.add(numId + ":" + ilvl)) b[ilvl] = novPocetak;
        else b[ilvl] = b[ilvl] == null ? nivo.start() : b[ilvl] + 1;
        for (int i = ilvl + 1; i < NIVOA; i++) b[i] = null;

        if (nivo.format().equals("bullet")) return new Oznaka(null);
        if (nivo.format().equals("none")) return null;
        String r = nivo.tekst();
        for (int i = 0; i < NIVOA; i++) {
            Nivo n = nivoi.get(i);
            if (n != null) r = r.replace("%" + (i + 1), zapis(n.format(), b[i] == null ? n.start() : b[i]));
        }
        return Tekst.prazan(r) ? null : new Oznaka(Tekst.sabijen(r));
    }

    private static int nivoStila(Map<Integer, Nivo> nivoi, List<Stilovi.Stil> lanac) {
        for (Stilovi.Stil s : lanac)
            for (Map.Entry<Integer, Nivo> e : nivoi.entrySet()) if (s.id().equals(e.getValue().stil())) return e.getKey();
        return 0;
    }

    /** {@code abstractNum} koji samo pokazuje na stil nabrajanja nema svoje nivoe. */
    private String koren(String id) {
        String stil = prekoStila.get(id);
        if (stil == null || !apstraktni.getOrDefault(id, Map.of()).isEmpty()) return id;
        for (Stilovi.Stil s : stilovi.lanac(stil)) {
            Broj b = brojevi.get(Xml.val(Xml.dete(s.pPr(), "numPr"), "numId"));
            if (b != null) return b.apstraktni();
        }
        return id;
    }

    private static String zapis(String format, int n) {
        return switch (format) {
            case "decimal" -> Integer.toString(n);
            case "decimalZero" -> n < 10 ? "0" + n : Integer.toString(n);
            case "upperRoman" -> rimski(n);
            case "lowerRoman" -> rimski(n).toLowerCase(java.util.Locale.ROOT);
            case "upperLetter" -> slovo(n, 'A');
            case "lowerLetter" -> slovo(n, 'a');
            default -> "?";
        };
    }

    private static String slovo(int n, char prvo) {
        return n < 1 ? "?" : Character.toString(prvo + (n - 1) % 26).repeat(Math.min(5, (n - 1) / 26 + 1));
    }

    private static String rimski(int n) {
        if (n < 1 || n > 3999) return "?";
        int[] v = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] z = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder r = new StringBuilder();
        for (int i = 0; i < v.length; i++) for (; n >= v[i]; n -= v[i]) r.append(z[i]);
        return r.toString();
    }
}
