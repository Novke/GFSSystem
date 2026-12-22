package tri.novica.gfssystem.service.fajltest.docx;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import tri.novica.gfssystem.dto.fajltest.MetapodaciFajla;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Blok;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Polje;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Run;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Sekcija;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Slika;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Tabela;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Čita {@code .docx} u {@link DocxDokument} (spec 5.2): jedan prolaz kroz telo redom, sa brojačima numerisanja i stekom polja
 * koja se prostiru kroz više pasusa. Nečitljiv fajl je {@code SystemException} 400 (413 preko 10 MB), nikad drugi izuzetak.
 */
public final class DocxCitac {
    /** Omotači kroz koje se silazi; {@code del} i {@code moveFrom} nisu ovde, pa se obrisan tekst preskače. */
    private static final Set<String> OMOTACI = Set.of("ins", "moveTo", "customXml", "smartTag", "hyperlink", "dir", "bdo");
    private static final int EMU_U_DVADESETINI = 635;
    private static final Pattern VML_MERA = Pattern.compile("(?:^|;)\\s*(width|height)\\s*:\\s*([0-9.]+)\\s*(pt|in|cm|mm|px)?");

    private final DocxPaket paket;
    private final Stilovi stilovi;
    private final Numerisanje numerisanje;
    private final Map<String, String> veze;

    private final List<Blok> blokovi = new ArrayList<>();
    private final List<Element> sectPr = new ArrayList<>();
    private final List<OtvorenoPolje> svaPolja = new ArrayList<>();
    private final Deque<OtvorenoPolje> polja = new ArrayDeque<>();

    private DocxCitac(DocxPaket paket) {
        this.paket = paket;
        this.stilovi = new Stilovi(paket.xml(paket.ciljVrste(paket.glavni, "/relationships/styles")),
                paket.xml(paket.ciljVrste(paket.glavni, "/relationships/theme")));
        this.numerisanje = new Numerisanje(paket.xml(paket.ciljVrste(paket.glavni, "/relationships/numbering")), stilovi);
        this.veze = paket.veze(paket.glavni);
    }

    public static DocxDokument procitaj(byte[] fajl) {
        return new DocxCitac(DocxPaket.procitaj(fajl, false)).procitaj();
    }

    private DocxDokument procitaj() {
        Element koren = paket.xml(paket.glavni).getDocumentElement(), telo = Xml.dete(koren, "body");
        if (telo == null) throw DocxPaket.losFajl(DocxPaket.NIJE_WORD);
        blokovi(telo);
        Element poslednja = Xml.dete(telo, "sectPr");
        if (poslednja != null || sectPr.isEmpty()) sectPr.add(poslednja);
        List<Sekcija> sekcije = sekcije();
        blokovi.replaceAll(b -> b instanceof Tabela t ? saSirinomTeksta(t, sekcije) : b);
        List<Polje> gotova = svaPolja.stream().filter(p -> p.instrukcija.length() > 0)
                .map(p -> new Polje(p.instrukcija(), p.pocetak, p.kraj < 0 ? blokovi.size() - 1 : p.kraj, List.copyOf(p.rezultat()))).toList();
        return new DocxDokument(List.copyOf(blokovi), sekcije, gotova, stilovi.osnovnaVelicina(), DocxPecat.procitaj(paket, koren));
    }

    // ---------------------------------------------------------------- blokovi

    private void blokovi(Element e) {
        for (Element d : Xml.deca(e)) {
            switch (d.getLocalName()) {
                case "p" -> blokovi.add(pasus(d, blokovi.size(), null));
                case "tbl" -> blokovi.add(tabela(d));
                default -> { if (omotac(d) != null) blokovi(omotac(d)); }
            }
        }
    }

    /** Element u koji treba sići umesto datog, ili {@code null} kad se preskače. */
    private static Element omotac(Element e) {
        return switch (e.getLocalName()) {
            case "sdt" -> Xml.dete(e, "sdtContent");
            case "AlternateContent" -> Xml.dete(e, "Choice") != null ? Xml.dete(e, "Choice") : Xml.dete(e, "Fallback");
            default -> OMOTACI.contains(e.getLocalName()) ? e : null;
        };
    }

    private Tabela tabela(Element tbl) {
        int rb = blokovi.size(), sekcija = sectPr.size();
        Element pr = Xml.dete(tbl, "tblPr");
        List<Stilovi.Stil> stil = stilovi.lanac(Xml.val(pr, "tblStyle"));
        List<Element> izvori = new ArrayList<>();
        if (prviRedIstaknut(Xml.dete(pr, "tblLook"))) stil.forEach(s -> { if (s.prviRed() != null) izvori.add(s.prviRed()); });
        stil.forEach(s -> { if (s.rPr() != null) izvori.add(s.rPr()); });

        List<Element> redovi = new ArrayList<>();
        nadji(tbl, "tr", redovi);
        List<Pasus> zaglavlje = new ArrayList<>();
        for (int i = 0; i < redovi.size(); i++) {
            List<Element> celije = new ArrayList<>();
            nadji(redovi.get(i), "tc", celije);
            for (Element c : celije) pasusiCelije(c, rb, izvori, i == 0 ? zaglavlje : new ArrayList<>());
        }
        String jc = Xml.val(pr, "jc");
        for (Stilovi.Stil s : stil) if (jc == null) jc = Xml.val(s.tblPr(), "jc");
        return new Tabela(rb, sekcija, jc, sirina(tbl, pr), null, List.copyOf(zaglavlje));
    }

    private void nadji(Element e, String ime, List<Element> r) {
        for (Element d : Xml.deca(e)) {
            if (d.getLocalName().equals(ime)) r.add(d);
            else if (omotac(d) != null) nadji(omotac(d), ime, r);
        }
    }

    private void pasusiCelije(Element e, int rb, List<Element> izvori, List<Pasus> r) {
        for (Element d : Xml.deca(e)) {
            if (d.getLocalName().equals("p")) r.add(pasus(d, rb, izvori));
            else if (d.getLocalName().equals("tbl")) {
                List<Element> celije = new ArrayList<>();
                Xml.potomci(d, celije, List.of("p"));
                celije.forEach(p -> pasus(p, rb, List.of()));
            } else if (omotac(d) != null) pasusiCelije(omotac(d), rb, izvori, r);
        }
    }

    private static boolean prviRedIstaknut(Element look) {
        String v = Xml.atribut(look, "firstRow");
        if (v != null) return Stilovi.ukljuceno(v, false);
        try {
            String hex = Xml.atribut(look, "val");
            return hex != null && (Integer.parseInt(hex, 16) & 0x20) != 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** Širina iz {@code tblW}; procenti su negativni (pedeseti deo procenta) dok se ne zna širina teksta. */
    private static Integer sirina(Element tbl, Element pr) {
        Element w = Xml.dete(pr, "tblW");
        String tip = Xml.atribut(w, "type"), v = Xml.atribut(w, "w");
        if (v != null && v.endsWith("%")) {
            Integer p = Xml.ceo(v.substring(0, v.length() - 1));
            return p == null ? null : -p * 50;
        }
        Integer broj = Xml.ceo(v);
        if ("pct".equals(tip) && broj != null) return -broj;
        if ("dxa".equals(tip) && broj != null && broj > 0) return broj;
        int zbir = 0;
        for (Element k : Xml.deca(Xml.dete(tbl, "tblGrid"), "gridCol")) {
            Integer s = Xml.ceo(Xml.atribut(k, "w"));
            if (s != null) zbir += s;
        }
        return zbir > 0 ? zbir : null;
    }

    private static Tabela saSirinomTeksta(Tabela t, List<Sekcija> sekcije) {
        Sekcija s = sekcije.get(Math.min(t.sekcija(), sekcije.size() - 1));
        Integer tekst = s.sirinaTeksta();
        Integer sirina = t.sirina();
        if (sirina != null && sirina < 0) sirina = tekst == null ? null : (int) Math.round(-sirina / 5000.0 * tekst);
        return new Tabela(t.rb(), t.sekcija(), t.poravnanje(), sirina, tekst, t.zaglavlje());
    }

    // ---------------------------------------------------------------- pasus

    private final class GradnjaPasusa {
        final int rb;
        final List<Stilovi.Stil> lanac;
        final List<Element> tabela;
        final StringBuilder tekst = new StringBuilder();
        final List<Run> runovi = new ArrayList<>();
        final List<Slika> slike = new ArrayList<>();
        boolean prelomPre, prelomPosle, drugo, tekstUSadrzaju, tekstVan;
        String natpis;

        GradnjaPasusa(int rb, List<Stilovi.Stil> lanac, List<Element> tabela) {
            this.rb = rb;
            this.lanac = lanac;
            this.tabela = tabela;
        }

        boolean imaSadrzaj() {
            return !Tekst.prazan(tekst.toString()) || !slike.isEmpty();
        }
    }

    /** {@code tabela}: {@code null} za pasus tela, inače izvori oblikovanja iz stila tabele. */
    private Pasus pasus(Element p, int rb, List<Element> tabela) {
        int sekcija = sectPr.size();
        Element pPr = Xml.dete(p, "pPr");
        List<Stilovi.Stil> lanac = stilovi.lanacPasusa(pPr);
        GradnjaPasusa g = new GradnjaPasusa(rb, lanac, tabela == null ? List.of() : tabela);
        boolean uSadrzajuOdPocetka = polja.stream().anyMatch(OtvorenoPolje::rezultatSadrzaja);
        Numerisanje.Oznaka oznaka = numerisanje.sledeca(pPr, lanac);
        sadrzaj(p, g);

        boolean pageBreakBefore = stilovi.ukljucenoZaPasus(pPr, lanac, "pageBreakBefore");
        // Prelom u pasusu bez sadržaja stoji posle njega; prelom pre teksta pomera i sam tekst na novu stranu.
        boolean samoPrelom = g.prelomPre && !g.imaSadrzaj();
        Element krajSekcije = Xml.dete(pPr, "sectPr");
        if (krajSekcije != null && tabela == null) sectPr.add(krajSekcije);

        Integer nivo = Stilovi.naslovniNivo(lanac);
        Integer outline = Xml.ceo(stilovi.svojstvoPasusa(pPr, lanac, "outlineLvl", "val"));
        if (outline != null && outline == 9) nivo = null;
        boolean tocNaslov = lanac.stream().anyMatch(s -> s.ime().equals("toc heading"));
        Integer bezStila = nivo == null && !tocNaslov && outline != null && outline >= 0 && outline < 9 ? outline + 1 : null;
        String tekst = g.tekst.toString();
        boolean uPolju = Tekst.prazan(tekst) ? uSadrzajuOdPocetka && polja.stream().anyMatch(OtvorenoPolje::rezultatSadrzaja)
                : g.tekstUSadrzaju && !g.tekstVan;
        return new Pasus(rb, sekcija, tabela != null, tekst, lanac.isEmpty() ? "normal" : lanac.getFirst().ime(), nivo, bezStila,
                stilovi.svojstvoPasusa(pPr, lanac, "jc", "val"), Xml.ceo(stilovi.svojstvoPasusa(pPr, lanac, "spacing", "line")),
                stilovi.svojstvoPasusa(pPr, lanac, "spacing", "lineRule"), pageBreakBefore || g.prelomPre && !samoPrelom,
                g.prelomPosle || samoPrelom, krajSekcije != null && tabela == null, oznaka == null ? null : oznaka.broj(), oznaka != null, uPolju, g.natpis, g.drugo,
                List.copyOf(g.runovi), List.copyOf(g.slike));
    }

    private void sadrzaj(Element e, GradnjaPasusa g) {
        for (Element d : Xml.deca(e)) {
            switch (d.getLocalName()) {
                case "r" -> run(d, g);
                case "fldSimple" -> {
                    OtvorenoPolje polje = otvori(g);
                    polje.instrukcija.append(Xml.atribut(d, "instr"));
                    polje.uRezultatu = true;
                    sadrzaj(d, g);
                    zatvori(g);
                }
                case "oMath", "oMathPara" -> g.drugo = true;
                default -> { if (omotac(d) != null) sadrzaj(omotac(d), g); }
            }
        }
    }

    private void run(Element r, GradnjaPasusa g) {
        List<Element> izvori = stilovi.izvoriRuna(Xml.dete(r, "rPr"), g.lanac, g.tabela);
        StringBuilder tekst = new StringBuilder();
        for (Element d : Xml.deca(r)) deoRuna(d, g, tekst, izvori);
        dodajTekst(g, tekst, izvori);
    }

    private void deoRuna(Element d, GradnjaPasusa g, StringBuilder tekst, List<Element> izvori) {
        switch (d.getLocalName()) {
            case "t" -> tekst.append(d.getTextContent());
            case "tab", "ptab" -> tekst.append('\t');
            case "noBreakHyphen" -> tekst.append('-');
            case "sym" -> tekst.append('?');
            case "cr" -> tekst.append('\n');
            case "br" -> {
                if ("page".equals(Xml.atribut(d, "type"))) {
                    dodajTekst(g, tekst, izvori);
                    if (g.imaSadrzaj()) g.prelomPosle = true;
                    else g.prelomPre = true;
                } else tekst.append('\n');
            }
            case "instrText" -> { if (!polja.isEmpty() && !polja.peek().uRezultatu) polja.peek().instrukcija.append(d.getTextContent()); }
            case "fldChar" -> {
                dodajTekst(g, tekst, izvori);
                String vrsta = Xml.atribut(d, "fldCharType");
                if ("begin".equals(vrsta)) otvori(g);
                else if ("separate".equals(vrsta) && !polja.isEmpty()) polja.peek().uRezultatu = true;
                else if ("end".equals(vrsta) && !polja.isEmpty()) zatvori(g);
            }
            case "drawing" -> crtez(d, g);
            case "pict" -> vml(d, g);
            case "object" -> g.drugo = true;
            case "AlternateContent" -> Xml.deca(omotac(d)).forEach(x -> deoRuna(x, g, tekst, izvori));
            default -> { }
        }
    }

    /** Prenosi skupljen tekst u pasus (i u rezultat otvorenih polja); tekst u instrukciji polja nije tekst dokumenta. */
    private void dodajTekst(GradnjaPasusa g, StringBuilder deo, List<Element> izvori) {
        if (deo.isEmpty()) return;
        String s = deo.toString();
        deo.setLength(0);
        if (polja.stream().anyMatch(p -> !p.uRezultatu)) return;
        boolean uSadrzaju = false;
        for (OtvorenoPolje p : polja) {
            if (!p.rezultatSadrzaja()) continue;
            uSadrzaju = true;
            p.dodaj(g, s);
        }
        if (!Tekst.prazan(s)) {
            if (uSadrzaju) g.tekstUSadrzaju = true;
            else g.tekstVan = true;
        }
        g.tekst.append(s);
        g.runovi.add(new Run(s, stilovi.font(izvori, "ascii"), stilovi.font(izvori, "hAnsi"), Stilovi.velicina(izvori),
                Stilovi.ukljucenoZaRun(izvori, "b"), Stilovi.ukljucenoZaRun(izvori, "caps"), Stilovi.boja(izvori)));
    }

    // ---------------------------------------------------------------- polja

    private static final class OtvorenoPolje {
        final StringBuilder instrukcija = new StringBuilder();
        final int pocetak;
        int kraj = -1;
        boolean uRezultatu;
        private final List<String> stavke = new ArrayList<>();
        private GradnjaPasusa pasus;

        OtvorenoPolje(int pocetak) {
            this.pocetak = pocetak;
        }

        String instrukcija() {
            return Tekst.sabijen(instrukcija.toString());
        }

        boolean rezultatSadrzaja() {
            return uRezultatu && prvaRec(instrukcija()).equals("TOC");
        }

        void dodaj(GradnjaPasusa g, String s) {
            if (pasus != g) stavke.add("");
            pasus = g;
            stavke.set(stavke.size() - 1, stavke.getLast() + s);
        }

        List<String> rezultat() {
            return stavke.stream().filter(s -> !Tekst.prazan(s)).toList();
        }
    }

    static String prvaRec(String instrukcija) {
        String s = instrukcija.strip();
        int razmak = s.indexOf(' ');
        return (razmak < 0 ? s : s.substring(0, razmak)).toUpperCase(Locale.ROOT);
    }

    private OtvorenoPolje otvori(GradnjaPasusa g) {
        OtvorenoPolje p = new OtvorenoPolje(g.rb);
        polja.push(p);
        svaPolja.add(p);
        g.drugo = true;
        return p;
    }

    private void zatvori(GradnjaPasusa g) {
        OtvorenoPolje p = polja.pop();
        p.kraj = g.rb;
        g.drugo = true;
        String instrukcija = p.instrukcija();
        if (prvaRec(instrukcija).equals("SEQ")) {
            String[] reci = instrukcija.split(" ");
            g.natpis = reci.length > 1 ? reci[1].replace("\"", "") : "";
        }
    }

    // ---------------------------------------------------------------- slike

    private void crtez(Element drawing, GradnjaPasusa g) {
        Element uRedu = Xml.dete(drawing, "inline"), okvir = uRedu != null ? uRedu : Xml.dete(drawing, "anchor");
        List<Element> slike = new ArrayList<>();
        Xml.potomci(okvir, slike, List.of("blip"));
        if (slike.isEmpty()) {
            g.drugo = true;
            return;
        }
        Element mera = Xml.dete(okvir, "extent");
        Integer cx = Xml.ceo(Xml.atribut(mera, "cx")), cy = Xml.ceo(Xml.atribut(mera, "cy"));
        SlikaMere prirodno = slike.size() > 1 ? null : mere(Xml.atribut(slike.getFirst(), "embed"));
        Double odnos = null;
        if (prirodno != null) {
            Element isecanje = Xml.potomak(okvir, "srcRect");
            double sirina = prirodno.sirina() * ostaje(isecanje, "l", "r"), visina = prirodno.visina() * ostaje(isecanje, "t", "b");
            if (sirina > 0 && visina > 0) odnos = sirina / visina;
        }
        g.slike.add(new Slika(uRedu != null, cx == null || cy == null || cy == 0 ? 0 : (double) cx / cy, odnos, cx == null ? null : cx / EMU_U_DVADESETINI));
    }

    /** Slika u starom VML zapisu (režim saglasnosti). */
    private void vml(Element pict, GradnjaPasusa g) {
        Element slika = Xml.potomak(pict, "imagedata");
        if (slika == null) {
            g.drugo = true;
            return;
        }
        String stil = String.valueOf(Xml.atribut(Xml.deca(pict).stream().filter(x -> Xml.potomak(x, "imagedata") != null).findFirst().orElse(null), "style"));
        Map<String, Double> mera = new HashMap<>();
        for (Matcher m = VML_MERA.matcher(stil); m.find(); ) mera.put(m.group(1), Double.parseDouble("0" + m.group(2)) * tacaka(m.group(3)));
        double w = mera.getOrDefault("width", 0.0), h = mera.getOrDefault("height", 0.0);
        SlikaMere prirodno = mere(Xml.atribut(slika, "id"));
        boolean poznato = prirodno != null && w > 0 && h > 0;
        g.slike.add(new Slika(!stil.contains("position:absolute"), h > 0 ? w / h : 0, poznato ? (double) prirodno.sirina() / prirodno.visina() : null,
                w > 0 ? (int) Math.round(w * 20) : null));
    }

    private static double tacaka(String jedinica) {
        return switch (jedinica == null ? "px" : jedinica) {
            case "pt" -> 1;
            case "in" -> 72;
            case "cm" -> 72 / 2.54;
            case "mm" -> 7.2 / 2.54;
            default -> 0.75;
        };
    }

    private SlikaMere mere(String veza) {
        String cilj = veza == null ? null : veze.get(veza);
        return cilj == null ? null : SlikaMere.iz(paket.delovi.get(cilj));
    }

    /** Deo slike koji ostaje posle isecanja (hiljaditi delovi procenta sa dve strane). */
    private static double ostaje(Element srcRect, String a, String b) {
        Integer x = Xml.ceo(Xml.atribut(srcRect, a)), y = Xml.ceo(Xml.atribut(srcRect, b));
        return 1 - ((x == null ? 0 : x) + (y == null ? 0 : y)) / 100_000.0;
    }

    // ---------------------------------------------------------------- sekcije

    private List<Sekcija> sekcije() {
        Document podesavanja = paket.xml(paket.ciljVrste(paket.glavni, "/relationships/settings"));
        Element parne = Xml.dete(podesavanja == null ? null : podesavanja.getDocumentElement(), "evenAndOddHeaders");
        boolean parneStrane = parne != null && Stilovi.ukljuceno(Xml.atribut(parne, "val"), true);
        Map<String, String> vazece = new HashMap<>();
        Map<String, Boolean> imaBroj = new HashMap<>();
        List<Sekcija> r = new ArrayList<>();
        for (Element s : sectPr) {
            for (String vrsta : List.of("headerReference", "footerReference"))
                for (Element v : Xml.deca(s, vrsta)) vazece.put(vrsta + Xml.atribut(v, "type"), veze.get(String.valueOf(Xml.atribut(v, "id"))));
            Element prva = Xml.dete(s, "titlePg");
            boolean posebnaPrva = prva != null && Stilovi.ukljuceno(Xml.atribut(prva, "val"), true);
            boolean broj = false;
            for (Map.Entry<String, String> e : vazece.entrySet()) {
                if (e.getValue() == null || e.getKey().endsWith("first") && !posebnaPrva || e.getKey().endsWith("even") && !parneStrane) continue;
                broj |= imaBroj.computeIfAbsent(e.getValue(), this::sadrziBrojStrane);
            }
            Element mar = Xml.dete(s, "pgMar");
            r.add(new Sekcija(mera(Xml.dete(s, "pgSz"), "w"), mera(mar, "top"), desno(mar), mera(mar, "bottom"), levo(mar),
                    mera(Xml.dete(s, "pgNumType"), "start"), !"continuous".equals(Xml.val(s, "type")), broj));
        }
        return r;
    }

    private static Integer mera(Element e, String atribut) {
        return Xml.ceo(Xml.atribut(e, atribut));
    }

    private static Integer levo(Element mar) {
        return mera(mar, "left") != null ? mera(mar, "left") : mera(mar, "start");
    }

    private static Integer desno(Element mar) {
        return mera(mar, "right") != null ? mera(mar, "right") : mera(mar, "end");
    }

    /** Polje {@code PAGE} na bilo kojoj dubini (galerija brojeva ga umotava u {@code sdt}, stari Word u okvir za tekst). */
    private boolean sadrziBrojStrane(String deo) {
        Document d = paket.xml(deo);
        if (d == null) return false;
        List<Element> delovi = new ArrayList<>();
        Xml.potomci(d.getDocumentElement(), delovi, List.of("fldSimple", "fldChar", "instrText"));
        Deque<StringBuilder> otvorena = new ArrayDeque<>();
        for (Element e : delovi) {
            switch (e.getLocalName()) {
                case "fldSimple" -> { if (prvaRec(String.valueOf(Xml.atribut(e, "instr"))).equals("PAGE")) return true; }
                case "instrText" -> { if (!otvorena.isEmpty()) otvorena.peek().append(e.getTextContent()); }
                default -> {
                    String vrsta = Xml.atribut(e, "fldCharType");
                    if ("begin".equals(vrsta)) otvorena.push(new StringBuilder());
                    else if (!otvorena.isEmpty()) {
                        if (prvaRec(Tekst.sabijen(otvorena.peek().toString())).equals("PAGE")) return true;
                        if ("end".equals(vrsta)) otvorena.pop();
                    }
                }
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- metapodaci

    public static MetapodaciFajla metapodaci(byte[] fajl, ZoneId zona) {
        DocxPaket paket = DocxPaket.procitaj(fajl, false);
        Document core = paket.xml(paket.ciljVrste("", "/metadata/core-properties")), app = paket.xml(paket.ciljVrste("", "/relationships/extended-properties"));
        return new MetapodaciFajla(tekst(core, "creator"), tekst(core, "lastModifiedBy"), vreme(tekst(core, "created"), zona),
                vreme(tekst(core, "modified"), zona), Xml.ceo(tekst(app, "TotalTime")), Xml.ceo(tekst(core, "revision")));
    }

    private static String tekst(Document d, String ime) {
        Element e = d == null ? null : Xml.dete(d.getDocumentElement(), ime);
        String s = e == null ? "" : Tekst.sabijen(e.getTextContent());
        return s.isEmpty() ? null : s.substring(0, Math.min(200, s.length()));
    }

    private static LocalDateTime vreme(String s, ZoneId zona) {
        try {
            return s == null ? null : LocalDateTime.ofInstant(Instant.parse(s), zona);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

}
