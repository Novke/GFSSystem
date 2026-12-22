package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.Sidra;
import tri.novica.gfssystem.dto.fajltest.SidroNaslova;
import tri.novica.gfssystem.dto.fajltest.SidroTeksta;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Blok;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Polje;
import tri.novica.gfssystem.service.fajltest.docx.Tekst;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Dokument razložen po sidrima: naslovi, prednji deo, telo rada i pasusi teksta (spec 5.3). Dele ga sve provere. */
final class Rad {
    /** Red ručno kucanog sadržaja: naslov, pa tačkice ili tabulator, pa broj strane. */
    private static final Pattern RED_SADRZAJA = Pattern.compile("(\\t|\\.{3,}|…)[\\s.…]*\\d+\\s*$");
    private static final Pattern NATPIS_SA_ZNAKOM = Pattern.compile("^\\p{L}+\\s*\\d+\\s*[-–—.:)].*");

    record Naslov(SidroNaslova sidro, Pasus pasus) {}

    final DocxDokument dokument;
    final Sidra sidra;
    final List<Naslov> naslovi;
    /** {@code Blok.rb} od kog počinje telo rada; 0 kad nijedan naslov nije nađen. */
    final int telo;
    final boolean teloNadjeno;
    final List<Pasus> pasusiTeksta;

    Rad(DocxDokument dokument, Sidra sidra) {
        this.dokument = dokument;
        this.sidra = sidra;
        List<Pasus> kandidati = dokument.pasusi().stream().filter(p -> p.imaTekst() && !p.uRezultatuPolja() && !p.stil().startsWith("toc ")
                && !p.stil().equals("table of figures") && !redSadrzaja(p)).toList();
        this.naslovi = sidra.naslovi().stream().map(s -> new Naslov(s, nadji(kandidati, s))).toList();
        Pasus prvi = naslovi.stream().map(Naslov::pasus).filter(java.util.Objects::nonNull).findFirst().orElse(null);
        this.teloNadjeno = prvi != null;
        this.telo = prvi == null ? 0 : prvi.rb();
        Set<Integer> redoviNaslova = new HashSet<>();
        naslovi.forEach(n -> { if (n.pasus() != null) redoviNaslova.add(n.pasus().rb()); });
        this.pasusiTeksta = dokument.pasusi().stream().filter(p -> p.rb() >= telo && p.imaTekst() && p.naslovniNivo() == null
                && !redoviNaslova.contains(p.rb()) && !natpis(p) && !p.uRezultatuPolja()).toList();
    }

    private static Pasus nadji(List<Pasus> kandidati, SidroNaslova s) {
        List<Pasus> isti = kandidati.stream().filter(p -> Tekst.slicno(p.tekst(), s.tekst(), false)).toList();
        return isti.stream().filter(p -> p.naslovniNivo() != null).findFirst().orElse(isti.isEmpty() ? null : isti.getFirst());
    }

    static boolean redSadrzaja(Pasus p) {
        return RED_SADRZAJA.matcher(p.tekst()).find();
    }

    private static boolean natpis(Pasus p) {
        return p.natpisOznaka() != null || p.stil().equals("caption");
    }

    /** Natpis otkucan rukom. Rečenica „Slika 1 prikazuje dron.” nije natpis: nema znak iza broja, a završava se tačkom. */
    static boolean rucniNatpis(Pasus p) {
        String t = Tekst.sabijen(p.tekst());
        if (p.natpisOznaka() != null || !Tekst.rucniNatpis(t) || t.length() > 200) return false;
        return NATPIS_SA_ZNAKOM.matcher(t).matches() || t.length() <= 100 && !t.endsWith(".");
    }

    /** Telo rada stoji na početku svoje sekcije i na novoj strani. */
    boolean novaSekcija() {
        if (!teloNadjeno) return false;
        Blok pocetak = dokument.blokovi().get(telo);
        int sekcija = Math.min(pocetak.sekcija(), dokument.sekcije().size() - 1);
        if (sekcija == 0 || !dokument.sekcije().get(sekcija).novaStrana() && !(pocetak instanceof Pasus p && p.prelomPre())) return false;
        return dokument.blokovi().stream().filter(b -> b.sekcija() == pocetak.sekcija() && !(b instanceof Pasus p && !p.imaTekst() && p.slike().isEmpty()))
                .findFirst().orElse(null) == pocetak;
    }

    boolean uTelu(Blok b) {
        return b.rb() >= telo;
    }

    /** Red naslovne po sidru, u prednjem delu. */
    boolean redNaslovne(Pasus p) {
        if (!p.imaTekst() || p.uRezultatuPolja() || teloNadjeno && uTelu(p)) return false;
        for (SidroTeksta s : sidra.naslovna()) if (Tekst.slicno(p.tekst(), s.tekst(), s.pocinje())) return true;
        return false;
    }

    List<Pasus> redoviNaslovne() {
        return dokument.pasusi().stream().filter(this::redNaslovne).toList();
    }

    /** Nova strana počinje negde između sadržaja bloka {@code a} i sadržaja bloka {@code b}. */
    boolean prelomIzmedju(int a, int b) {
        for (int i = Math.max(0, a); i <= b && i < dokument.blokovi().size(); i++) {
            if (!(dokument.blokovi().get(i) instanceof Pasus p)) continue;
            if (i > a && p.prelomPre()) return true;
            if (i < b && prelomPosle(p)) return true;
        }
        return false;
    }

    boolean prelomPosle(Pasus p) {
        return p.prelomPosle() || p.krajSekcije() && p.sekcija() + 1 < dokument.sekcije().size()
                && dokument.sekcije().get(p.sekcija() + 1).novaStrana();
    }

    /** Prvi neprazan blok ispod ({@code korak = 1}) ili iznad ({@code -1}); {@code null} na kraju dokumenta. */
    Blok sused(int rb, int korak) {
        for (int i = rb + korak; i >= 0 && i < dokument.blokovi().size(); i += korak) {
            Blok b = dokument.blokovi().get(i);
            if (!(b instanceof Pasus p) || p.imaTekst() || !p.slike().isEmpty() || p.natpisOznaka() != null) return b;
        }
        return null;
    }

    Pasus susedniPasus(int rb, int korak) {
        return sused(rb, korak) instanceof Pasus p ? p : null;
    }

    /** Polje sadržaja; ono u prednjem delu ima prednost. */
    Polje sadrzaj() {
        return prednost(dokument.polja().stream().filter(Polje::sadrzaj).toList());
    }

    /** Polje spiska tabela ili spiska slika (svaka oznaka koja nije tabela). */
    Polje spisak(boolean tabele) {
        return prednost(dokument.polja().stream().filter(p -> p.spisak() && oznakaTabele(oznakaSpiska(p.instrukcija())) == tabele).toList());
    }

    private Polje prednost(List<Polje> polja) {
        return polja.stream().filter(this::uPrednjemDelu).findFirst().orElse(polja.isEmpty() ? null : polja.getFirst());
    }

    boolean uPrednjemDelu(Polje p) {
        return teloNadjeno && p.pocetak() < telo;
    }

    boolean oznakaTabele(String oznaka) {
        return oznaka != null && (oznaka.equalsIgnoreCase(sidra.oznakaTabele()) || oznaka.equalsIgnoreCase("Table") || oznaka.equalsIgnoreCase("Tabela"));
    }

    private boolean oznakaSlike(String oznaka) {
        return oznaka != null && (oznaka.equalsIgnoreCase(sidra.oznakaSlike()) || oznaka.equalsIgnoreCase("Figure") || oznaka.equalsIgnoreCase("Slika"));
    }

    /**
     * Koliko nosi automatski natpis: oznaka druge vrste ({@code Table} ispod slike) ruši njegov spisak, a naslovni stil ga ubacuje u sadržaj.
     * Oba se oduzimaju samo ovde, ne i u naslovima, sadržaju i numerisanju.
     */
    double udeoNatpisa(Pasus natpis, boolean tabela) {
        return (drugaVrsta(natpis, tabela) ? 0.5 : 1) * (natpis.naslovniNivo() != null ? 0.85 : 1);
    }

    /** Rečenice o manama natpisa, sa razmakom ispred; prazno kad ih nema. */
    String maneNatpisa(Pasus natpis, boolean tabela) {
        return (drugaVrsta(natpis, tabela) ? " Oznaka natpisa je „" + natpis.natpisOznaka() + "”, a to je oznaka za " + (tabela ? "sliku." : "tabelu.") : "")
                + (natpis.naslovniNivo() != null ? " Natpis je u stilu naslova (Heading " + natpis.naslovniNivo() + "), pa ulazi u sadržaj i numerisanje naslova." : "");
    }

    private boolean drugaVrsta(Pasus natpis, boolean tabela) {
        return tabela ? oznakaSlike(natpis.natpisOznaka()) : oznakaTabele(natpis.natpisOznaka());
    }

    private static String oznakaSpiska(String instrukcija) {
        var m = Pattern.compile("\\\\c\\s+\"?([^\"\\\\]+?)\"?(\\s*\\\\|\\s*$)", Pattern.CASE_INSENSITIVE).matcher(instrukcija);
        return m.find() ? m.group(1).strip() : null;
    }

    /** Automatski natpisi tabela ili slika u telu rada. */
    List<Pasus> natpisi(boolean tabele) {
        return dokument.pasusi().stream().filter(p -> uTelu(p) && p.natpisOznaka() != null && oznakaTabele(p.natpisOznaka()) == tabele).toList();
    }
}
