package tri.novica.gfssystem.service.fajltest.docx;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Pečat primerka u {@code .docx} fajlu (spec 4): svojstvo dokumenta {@code GfsPecat}, promenljiva dokumenta u
 * {@code settings.xml} i skriveni obeleživači {@code _Gfs<pecat>_<n>} oko teksta tri pasusa. Prva dva idu uz fajl, treći putuje
 * sa prekopiranim tekstom. Isti početni fajl i isti pečat daju iste bajtove.
 */
public final class DocxPecat {
    private static final String IME = "GfsPecat";
    private static final Pattern VREDNOST = Pattern.compile("[0-9a-f]{32}");
    private static final Pattern OBELEZIVAC = Pattern.compile("_Gfs([0-9a-f]{32}).*");

    private static final String TIPOVI = "http://schemas.openxmlformats.org/package/2006/content-types";
    private static final String VEZE = "http://schemas.openxmlformats.org/package/2006/relationships";
    private static final String CUSTOM = "http://schemas.openxmlformats.org/officeDocument/2006/custom-properties";
    private static final String VT = "http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes";
    private static final String VEZA_CUSTOM = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/custom-properties";
    private static final String TIP_CUSTOM = "application/vnd.openxmlformats-officedocument.custom-properties+xml";
    private static final String FMTID = "{D5CDD505-2E9C-101B-9397-08002B2CF9AE}";

    /** Elementi koji u {@code w:settings} dolaze posle {@code w:docVars}, redom iz šeme. */
    private static final Set<String> POSLE_DOCVARS = Set.of("rsids", "mathPr", "attachedSchema", "themeFontLang", "clrSchemeMapping",
            "doNotIncludeSubdocsInStats", "doNotAutoCompressPictures", "forceUpgrade", "captions", "readModeInkLockDown", "smartTagType",
            "schemaLibrary", "shapeDefaults", "doNotEmbedSmartTags", "decimalSymbol", "listSeparator",
            // Proširenja Worda (w14, w15, w16) stoje iza svih elemenata iz šeme.
            "docId", "conflictMode", "discardImageEditingData", "defaultImageDpi", "chartTrackingRefBased", "persistentDocumentId");

    private DocxPecat() {}

    // ---------------------------------------------------------------- čitanje

    static Set<String> procitaj(DocxPaket paket, Element dokument) {
        Set<String> r = new LinkedHashSet<>();
        Document custom = paket.xml(paket.ciljVrste("", "/relationships/custom-properties"));
        if (custom != null) for (Element p : Xml.deca(custom.getDocumentElement(), "property"))
            if (IME.equals(Xml.atribut(p, "name"))) dodaj(r, p.getTextContent().strip());
        Document settings = paket.xml(paket.ciljVrste(paket.glavni, "/relationships/settings"));
        if (settings != null) for (Element v : Xml.deca(Xml.dete(settings.getDocumentElement(), "docVars"), "docVar"))
            if (IME.equals(Xml.atribut(v, "name"))) dodaj(r, Xml.atribut(v, "val"));
        for (Element b : obelezivaci(dokument)) {
            Matcher m = OBELEZIVAC.matcher(String.valueOf(Xml.atribut(b, "name")));
            if (m.matches()) r.add(m.group(1));
        }
        return r;
    }

    private static void dodaj(Set<String> r, String pecat) {
        if (pecat != null && VREDNOST.matcher(pecat).matches()) r.add(pecat);
    }

    private static List<Element> obelezivaci(Element dokument) {
        List<Element> r = new ArrayList<>();
        Xml.potomci(dokument, r, List.of("bookmarkStart"));
        return r;
    }

    // ---------------------------------------------------------------- upis

    /** Kopija početnog fajla sa pečatom; pečati koji su u njemu već bili (predložak napravljen od preuzetog fajla) se uklanjaju. */
    public static byte[] upisi(byte[] pocetni, String pecat) {
        if (!VREDNOST.matcher(pecat).matches()) throw new IllegalArgumentException("pecat");
        DocxPaket paket = DocxPaket.procitaj(pocetni, true);
        Map<String, byte[]> delovi = new LinkedHashMap<>();
        delovi.put(DocxPaket.SADRZAJ, paket.delovi.get(DocxPaket.SADRZAJ));
        delovi.putAll(paket.delovi);
        svojstvo(paket, delovi, pecat);
        promenljiva(paket, delovi, pecat);
        obelezivaci(paket, delovi, pecat);
        return spakuj(delovi);
    }

    private static void svojstvo(DocxPaket paket, Map<String, byte[]> delovi, String pecat) {
        String deo = paket.ciljVrste("", "/relationships/custom-properties");
        Document d = paket.xml(deo);
        if (d == null) {
            deo = "docProps/custom.xml";
            d = Xml.parsiraj(("<Properties xmlns=\"" + CUSTOM + "\" xmlns:vt=\"" + VT + "\"/>").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Document tipovi = paket.xml(DocxPaket.SADRZAJ);
            Element tip = tipovi.createElementNS(TIPOVI, "Override");
            tip.setAttribute("PartName", "/" + deo);
            tip.setAttribute("ContentType", TIP_CUSTOM);
            tipovi.getDocumentElement().appendChild(tip);
            delovi.put(DocxPaket.SADRZAJ, Xml.upisi(tipovi));
            String imeVeza = DocxPaket.imeVeza("");
            Document veze = paket.xml(imeVeza);
            Element veza = veze.createElementNS(VEZE, "Relationship");
            veza.setAttribute("Id", "rIdGfsPecat");
            veza.setAttribute("Type", VEZA_CUSTOM);
            veza.setAttribute("Target", deo);
            veze.getDocumentElement().appendChild(veza);
            delovi.put(imeVeza, Xml.upisi(veze));
        }
        Element koren = d.getDocumentElement();
        int pid = 1;
        for (Element p : Xml.deca(koren, "property")) {
            if (IME.equals(Xml.atribut(p, "name"))) koren.removeChild(p);
            else {
                Integer broj = Xml.ceo(Xml.atribut(p, "pid"));
                if (broj != null) pid = Math.max(pid, broj);
            }
        }
        Element p = d.createElementNS(koren.getNamespaceURI(), koren.getPrefix() == null ? "property" : koren.getPrefix() + ":property");
        p.setAttribute("fmtid", FMTID);
        p.setAttribute("pid", Integer.toString(pid + 1));
        p.setAttribute("name", IME);
        Element vrednost = d.createElementNS(VT, "vt:lpwstr");
        vrednost.setTextContent(pecat);
        p.appendChild(vrednost);
        koren.appendChild(p);
        delovi.put(deo, Xml.upisi(d));
    }

    /** Fajl bez {@code settings.xml} (Word ga uvek piše) ostaje bez ovog mesta; druga dva su dovoljna. */
    private static void promenljiva(DocxPaket paket, Map<String, byte[]> delovi, String pecat) {
        String deo = paket.ciljVrste(paket.glavni, "/relationships/settings");
        Document d = paket.xml(deo);
        if (d == null) return;
        Element koren = d.getDocumentElement(), promenljive = Xml.dete(koren, "docVars");
        if (promenljive == null) {
            promenljive = w(koren, "docVars");
            Element compat = Xml.dete(koren, "compat");
            Node pre = compat != null ? compat.getNextSibling()
                    : Xml.deca(koren).stream().filter(e -> POSLE_DOCVARS.contains(e.getLocalName())).findFirst().orElse(null);
            koren.insertBefore(promenljive, pre);
        }
        for (Element v : Xml.deca(promenljive, "docVar")) if (IME.equals(Xml.atribut(v, "name"))) promenljive.removeChild(v);
        Element v = w(koren, "docVar");
        atribut(koren, v, "name", IME);
        atribut(koren, v, "val", pecat);
        promenljive.appendChild(v);
        delovi.put(deo, Xml.upisi(d));
    }

    private static void obelezivaci(DocxPaket paket, Map<String, byte[]> delovi, String pecat) {
        Document d = paket.xml(paket.glavni);
        Element koren = d.getDocumentElement(), telo = Xml.dete(koren, "body");
        ukloniStare(koren);
        long id = 0;
        List<Element> oznake = new ArrayList<>();
        Xml.potomci(koren, oznake, List.of("bookmarkStart", "bookmarkEnd"));
        for (Element o : oznake) {
            Integer broj = Xml.ceo(Xml.atribut(o, "id"));
            if (broj != null) id = Math.max(id, broj);
        }
        List<Element> pasusi = new ArrayList<>();
        pasusi(telo, pasusi);
        Set<Integer> mesta = pasusi.isEmpty() ? Set.of() : new LinkedHashSet<>(List.of(0, pasusi.size() / 2, pasusi.size() - 1));
        int n = 0;
        for (int mesto : mesta) {
            Element run = prviTekst(pasusi.get(mesto));
            Element pocetak = w(koren, "bookmarkStart"), kraj = w(koren, "bookmarkEnd");
            String oznaka = Long.toString(++id);
            atribut(koren, pocetak, "id", oznaka);
            atribut(koren, pocetak, "name", "_Gfs" + pecat + "_" + ++n);
            atribut(koren, kraj, "id", oznaka);
            run.getParentNode().insertBefore(pocetak, run);
            run.getParentNode().insertBefore(kraj, run.getNextSibling());
        }
        delovi.put(paket.glavni, Xml.upisi(d));
    }

    private static void ukloniStare(Element koren) {
        Set<String> stari = new LinkedHashSet<>();
        for (Element b : obelezivaci(koren)) if (OBELEZIVAC.matcher(String.valueOf(Xml.atribut(b, "name"))).matches()) stari.add(Xml.atribut(b, "id"));
        List<Element> oznake = new ArrayList<>();
        Xml.potomci(koren, oznake, List.of("bookmarkStart", "bookmarkEnd"));
        for (Element o : oznake) if (stari.contains(Xml.atribut(o, "id"))) o.getParentNode().removeChild(o);
    }

    /** Pasusi tela sa tekstom u svom runu, van tabela. */
    private static void pasusi(Element e, List<Element> r) {
        for (Element d : Xml.deca(e)) {
            if (d.getLocalName().equals("p")) {
                if (prviTekst(d) != null) r.add(d);
            } else if (d.getLocalName().equals("sdt")) pasusi(Xml.dete(d, "sdtContent"), r);
        }
    }

    private static Element prviTekst(Element p) {
        for (Element run : Xml.deca(p, "r"))
            for (Element t : Xml.deca(run, "t")) if (!Tekst.prazan(t.getTextContent())) return run;
        return null;
    }

    private static Element w(Element koren, String ime) {
        return koren.getOwnerDocument().createElementNS(koren.getNamespaceURI(), koren.getPrefix() == null ? ime : koren.getPrefix() + ":" + ime);
    }

    /** Atributi {@code w:} uvek nose prefiks (podrazumevani prostor imena ne važi za atribute). */
    private static void atribut(Element koren, Element e, String ime, String vrednost) {
        String prefiks = koren.getPrefix() != null ? koren.getPrefix() : koren.lookupPrefix(koren.getNamespaceURI());
        e.setAttributeNS(koren.getNamespaceURI(), (prefiks == null ? "w" : prefiks) + ":" + ime, vrednost);
    }

    private static byte[] spakuj(Map<String, byte[]> delovi) {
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
}
