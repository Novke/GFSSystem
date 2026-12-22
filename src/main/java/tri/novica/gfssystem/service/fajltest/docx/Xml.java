package tri.novica.gfssystem.service.fajltest.docx;

import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Mali omotač oko JDK DOM-a. Elementi i atributi se traže po lokalnom imenu (bez prefiksa), pa isti kod čita i „Strict”
 * varijantu formata, koja ima druge adrese prostora imena.
 */
final class Xml {
    private Xml() {}

    static Document parsiraj(byte[] b) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newDefaultNSInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            // Kod ispod silazi rekurzivno: bez granice bi duboko ugnežđen XML srušio nit (StackOverflowError).
            f.setAttribute("jdk.xml.maxElementDepth", "400");
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder graditelj = f.newDocumentBuilder();
            graditelj.setErrorHandler(BEZ_ISPISA);
            return graditelj.parse(new ByteArrayInputStream(b));
        } catch (SAXException | IOException e) {
            throw DocxPaket.losFajl(DocxPaket.NIJE_WORD);
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] upisi(Document d) {
        try {
            TransformerFactory f = TransformerFactory.newDefaultInstance();
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            Transformer t = f.newTransformer();
            t.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            t.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
            ByteArrayOutputStream izlaz = new ByteArrayOutputStream();
            izlaz.writeBytes("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n".getBytes(StandardCharsets.UTF_8));
            t.transform(new DOMSource(d), new StreamResult(izlaz));
            return izlaz.toByteArray();
        } catch (TransformerException e) {
            throw new IllegalStateException(e);
        }
    }

    static List<Element> deca(Element e) {
        List<Element> r = new ArrayList<>();
        if (e != null) for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) if (n instanceof Element x) r.add(x);
        return r;
    }

    static List<Element> deca(Element e, String ime) {
        return deca(e).stream().filter(x -> ime.equals(x.getLocalName())).toList();
    }

    static Element dete(Element e, String ime) {
        if (e != null) for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling())
            if (n instanceof Element x && ime.equals(x.getLocalName())) return x;
        return null;
    }

    /** Potomak datog imena, prvi po redu u dokumentu. */
    static Element potomak(Element e, String ime) {
        for (Element d : deca(e)) {
            if (ime.equals(d.getLocalName())) return d;
            Element dublje = potomak(d, ime);
            if (dublje != null) return dublje;
        }
        return null;
    }

    /** Svi potomci redom po dokumentu, sa bilo kojim od datih imena. */
    static void potomci(Element e, List<Element> r, List<String> imena) {
        for (Element d : deca(e)) {
            if (imena.contains(d.getLocalName())) r.add(d);
            potomci(d, r, imena);
        }
    }

    /** Vrednost atributa po lokalnom imenu; {@code null} kad ga nema. */
    static String atribut(Element e, String ime) {
        if (e == null) return null;
        NamedNodeMap atributi = e.getAttributes();
        for (int i = 0; i < atributi.getLength(); i++) {
            Attr a = (Attr) atributi.item(i);
            if (ime.equals(a.getLocalName()) && !XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(a.getNamespaceURI())) return a.getValue();
        }
        return null;
    }

    /** {@code w:val} deteta. */
    static String val(Element e, String dete) {
        return atribut(dete(e, dete), "val");
    }

    /** Ceo broj; prima i zapis sa decimalama. {@code null} kad nije broj. */
    static Integer ceo(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            double d = Double.parseDouble(s.strip());
            return Double.isFinite(d) && Math.abs(d) < Integer.MAX_VALUE ? (int) Math.round(d) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static final ErrorHandler BEZ_ISPISA = new ErrorHandler() {
        @Override public void warning(SAXParseException e) {}
        @Override public void error(SAXParseException e) {}
        @Override public void fatalError(SAXParseException e) throws SAXException { throw e; }
    };
}
