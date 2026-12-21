package tri.novica.gfssystem.service.fajltest.docx;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code word/styles.xml} i tema: lanac nasleđivanja i važeća svojstva. Lanac je onakav kakav Word primenjuje: direktno →
 * stil i njegovi {@code basedOn} → {@code docDefaults}; podrazumevani stil pasusa važi samo za pasus bez (poznatog) stila.
 */
final class Stilovi {
    private static final Pattern NASLOV = Pattern.compile("heading ([1-9])");
    /** Word bez ijednog podatka o fontu i veličini crta Times New Roman 10. */
    private static final String FONT = "Times New Roman";
    private static final int VELICINA = 20;

    record Stil(String id, String ime, String osnova, Element pPr, Element rPr, Element tblPr, Element prviRed) {}

    private final Map<String, Stil> poId = new HashMap<>();
    private final Map<String, String> tema = new HashMap<>();
    private final Element pocetniP;
    private final Element pocetniR;
    private Stil osnovniPasus;

    Stilovi(Document stilovi, Document temaXml) {
        Element koren = stilovi == null ? null : stilovi.getDocumentElement();
        Element pocetno = Xml.dete(koren, "docDefaults");
        pocetniP = Xml.dete(Xml.dete(pocetno, "pPrDefault"), "pPr");
        pocetniR = Xml.dete(Xml.dete(pocetno, "rPrDefault"), "rPr");
        for (Element s : Xml.deca(koren, "style")) {
            String id = Xml.atribut(s, "styleId"), ime = Xml.val(s, "name");
            if (id == null) continue;
            Element prviRed = Xml.deca(s, "tblStylePr").stream().filter(x -> "firstRow".equals(Xml.atribut(x, "type"))).findFirst().orElse(null);
            Stil stil = new Stil(id, ime == null ? "" : ime.strip().toLowerCase(Locale.ROOT), Xml.val(s, "basedOn"), Xml.dete(s, "pPr"),
                    Xml.dete(s, "rPr"), Xml.dete(s, "tblPr"), Xml.dete(prviRed, "rPr"));
            poId.putIfAbsent(id, stil);
            if ("paragraph".equals(Xml.atribut(s, "type")) && ukljuceno(Xml.atribut(s, "default"), false)) osnovniPasus = stil;
        }
        if (temaXml != null) {
            Element fontovi = Xml.potomak(temaXml.getDocumentElement(), "fontScheme");
            tema.put("minor", Xml.atribut(Xml.dete(Xml.dete(fontovi, "minorFont"), "latin"), "typeface"));
            tema.put("major", Xml.atribut(Xml.dete(Xml.dete(fontovi, "majorFont"), "latin"), "typeface"));
        }
    }

    /** Stil i njegovi preci, od najbližeg; petlja u {@code basedOn} se preseca. */
    List<Stil> lanac(String id) {
        List<Stil> r = new ArrayList<>();
        for (Stil s = id == null ? null : poId.get(id); s != null && !r.contains(s); s = s.osnova() == null ? null : poId.get(s.osnova())) r.add(s);
        return r;
    }

    List<Stil> lanacPasusa(Element pPr) {
        List<Stil> r = lanac(Xml.val(pPr, "pStyle"));
        return !r.isEmpty() || osnovniPasus == null ? r : lanac(osnovniPasus.id());
    }

    /** Prvi {@code pPr} koji nosi traženi atribut elementa (npr. {@code spacing@line}): direktno, stilovi, početno. */
    String svojstvoPasusa(Element pPr, List<Stil> lanac, String element, String atribut) {
        String v = Xml.atribut(Xml.dete(pPr, element), atribut);
        for (Stil s : lanac) {
            if (v != null) return v;
            v = Xml.atribut(Xml.dete(s.pPr(), element), atribut);
        }
        return v != null ? v : Xml.atribut(Xml.dete(pocetniP, element), atribut);
    }

    /** Isto za svojstvo koje je uključeno samim prisustvom ({@code pageBreakBefore}). */
    boolean ukljucenoZaPasus(Element pPr, List<Stil> lanac, String element) {
        Element e = Xml.dete(pPr, element);
        for (Stil s : lanac) {
            if (e != null) break;
            e = Xml.dete(s.pPr(), element);
        }
        if (e == null) e = Xml.dete(pocetniP, element);
        return e != null && ukljuceno(Xml.atribut(e, "val"), true);
    }

    /** Naslovni nivo po imenu stila u lancu; stil {@code TOC Heading} je zasnovan na naslovu, a nije naslov. */
    static Integer naslovniNivo(List<Stil> lanac) {
        for (Stil s : lanac) {
            if (s.ime().equals("toc heading")) return null;
            Matcher m = NASLOV.matcher(s.ime());
            if (m.matches()) return Integer.valueOf(m.group(1));
        }
        return null;
    }

    /** Izvori svojstava runa redom: direktno, znakovni stil, stil pasusa, prvi red stila tabele, početno. */
    List<Element> izvoriRuna(Element rPr, List<Stil> lanacPasusa, List<Element> tabela) {
        List<Element> r = new ArrayList<>();
        if (rPr != null) r.add(rPr);
        for (Stil s : lanac(Xml.val(rPr, "rStyle"))) if (s.rPr() != null) r.add(s.rPr());
        for (Stil s : lanacPasusa) if (s.rPr() != null) r.add(s.rPr());
        r.addAll(tabela);
        if (pocetniR != null) r.add(pocetniR);
        return r;
    }

    /** {@code vrsta} je {@code ascii} ili {@code hAnsi}; font iz teme pobeđuje ime u istom elementu, kao u Wordu. */
    String font(List<Element> izvori, String vrsta) {
        for (Element e : izvori) {
            Element f = Xml.dete(e, "rFonts");
            String izTeme = Xml.atribut(f, vrsta + "Theme");
            if (izTeme != null) {
                String ime = tema.get(izTeme.startsWith("major") ? "major" : "minor");
                return ime == null || ime.isBlank() ? FONT : ime;
            }
            String ime = Xml.atribut(f, vrsta);
            if (ime != null) return ime;
        }
        return FONT;
    }

    static int velicina(List<Element> izvori) {
        for (Element e : izvori) {
            Integer v = Xml.ceo(Xml.val(e, "sz"));
            if (v != null) return v;
        }
        return VELICINA;
    }

    int osnovnaVelicina() {
        return velicina(izvoriRuna(null, osnovniPasus == null ? List.of() : lanac(osnovniPasus.id()), List.of()));
    }

    static boolean ukljucenoZaRun(List<Element> izvori, String element) {
        for (Element e : izvori) {
            Element x = Xml.dete(e, element);
            if (x != null) return ukljuceno(Xml.atribut(x, "val"), true);
        }
        return false;
    }

    static String boja(List<Element> izvori) {
        for (Element e : izvori) {
            Element c = Xml.dete(e, "color");
            if (c == null) continue;
            String izTeme = Xml.atribut(c, "themeColor");
            // Tint/shade menjaju boju teme: „Text 1, Lighter 50 %” je siva.
            if (izTeme != null) return "tema:" + izTeme + (Xml.atribut(c, "themeTint") != null ? "+" : "");
            String v = Xml.atribut(c, "val");
            if (v != null) return v.equalsIgnoreCase("auto") ? "auto" : v.toUpperCase(Locale.ROOT);
        }
        return "auto";
    }

    static boolean ukljuceno(String v, boolean kadNema) {
        if (v == null) return kadNema;
        return !(v.equals("0") || v.equalsIgnoreCase("false") || v.equalsIgnoreCase("off"));
    }
}
