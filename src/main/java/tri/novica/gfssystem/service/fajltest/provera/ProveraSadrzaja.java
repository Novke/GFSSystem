package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Polje;
import tri.novica.gfssystem.service.fajltest.docx.Tekst;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Automatski sadržaj: polje {@code TOC}, na svojoj strani posle naslovne, sa svim naslovima. */
final class ProveraSadrzaja implements Provera {
    private static final Pattern STRANA = Pattern.compile("\\t\\s*(\\d{1,4})\\s*$");

    @Override
    public Map<String, Object> podrazumevani() {
        return Map.of("najmanjePokriveno", 1.0);
    }

    @Override
    public List<String> kljucevi() {
        return List.of("polje", "mesto", "osvezen");
    }

    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        Rad rad = u.rad();
        Polje polje = rad.sadrzaj();
        return List.of(polje(rad, polje), mesto(rad, polje), osvezen(rad, polje, u.broj("najmanjePokriveno")));
    }

    private static StavkaNalaza polje(Rad rad, Polje polje) {
        String naziv = "Automatski sadržaj";
        if (polje == null) {
            boolean otkucan = rad.dokument.pasusi().stream().filter(p -> !p.uRezultatuPolja() && Rad.redSadrzaja(p)).count() >= 2;
            return Opis.stavka("polje", naziv, 40, 0, otkucan ? "Sadržaj je otkucan, nije automatski."
                    : "Nema automatskog sadržaja.");
        }
        boolean napred = rad.uPrednjemDelu(polje);
        return Opis.stavka("polje", naziv, 40, napred ? 1 : 0.5, napred ? "Sadržaj je ubačen automatski."
                : "Sadržaj je automatski, ali ne stoji pre početka rada.");
    }

    private static StavkaNalaza mesto(Rad rad, Polje polje) {
        String naziv = "Na posebnoj strani posle naslovne";
        if (polje == null || !rad.uPrednjemDelu(polje)) return Opis.stavka("mesto", naziv, 20, 0, "Nema automatskog sadržaja između naslovne i Uvoda.");
        List<Pasus> naslovna = rad.redoviNaslovne();
        int poslednji = naslovna.isEmpty() ? 0 : naslovna.getLast().rb();
        if (poslednji > polje.pocetak()) return Opis.stavka("mesto", naziv, 20, 0, "Sadržaj stoji pre naslovne strane.");
        boolean pre = rad.prelomIzmedju(poslednji, polje.pocetak()), posle = rad.prelomIzmedju(polje.kraj(), rad.telo);
        return Opis.stavka("mesto", naziv, 20, pre && posle ? 1 : pre || posle ? 0.5 : 0, pre && posle ? "Sadržaj je na svojoj strani."
                : pre ? "Između sadržaja i početka rada nema preloma strane." : posle ? "Između naslovne i sadržaja nema preloma strane."
                : "Sadržaj nije odvojen prelomom ni od naslovne ni od rada.");
    }

    private static StavkaNalaza osvezen(Rad rad, Polje polje, double najmanje) {
        String naziv = "Sadržaj je osvežen (svi naslovi su u njemu)";
        if (polje == null) return Opis.stavka("osvezen", naziv, 40, 0, "Nema automatskog sadržaja.");
        List<String> fale = rad.naslovi.stream().filter(n -> polje.stavke().stream().noneMatch(s -> sadrzi(s, n.sidro().tekst())
                || n.pasus() != null && sadrzi(s, n.pasus().tekst()))).map(n -> Opis.navodnik(n.sidro().tekst())).toList();
        int broj = rad.naslovi.size();
        double udeo = (double) (broj - fale.size()) / broj;
        if (fale.isEmpty()) return zastareo(rad, polje, naziv);
        return Opis.stavka("osvezen", naziv, 40, udeo >= najmanje - 1e-9 ? 1 : udeo >= 0.6 ? 0.5 : 0, fale.size() == broj ? "Nijedan naslov nije u sadržaju: nije osvežen."
                : "U sadržaju nedostaje: " + Opis.nabroj(fale) + ".");
    }

    /**
     * Svi naslovi su u sadržaju, ali je posle osvežavanja menjan broj ili tekst naslova, ili početak brojanja strana. Najviše pola stavke:
     * sadržaj postoji i ume da se osveži. Ostali brojevi strana se bez Worda ne mogu proveriti.
     */
    private static StavkaNalaza zastareo(Rad rad, Polje polje, String naziv) {
        List<Rad.Naslov> razliciti = rad.naslovi.stream().filter(n -> n.pasus() != null && polje.stavke().stream().noneMatch(s -> istiRed(s, n.pasus()))).toList();
        Integer start = rad.novaSekcija() ? rad.dokument.sekcije().get(rad.dokument.blokovi().get(rad.telo).sekcija()).pocetniBroj() : null;
        Rad.Naslov prvi = rad.naslovi.stream().filter(n -> n.pasus() != null && n.pasus().rb() == rad.telo).findFirst().orElse(null);
        Integer strana = start == null || prvi == null ? null : polje.stavke().stream().filter(s -> Tekst.uporedno(STRANA.matcher(s).replaceFirst("")).equals(Tekst.uporedno(prvi.pasus().tekst())))
                .map(ProveraSadrzaja::strana).filter(Objects::nonNull).findFirst().orElse(null);
        boolean pogresnaStrana = strana != null && !strana.equals(start);
        double udeo = 1 - 0.5 * Math.min(1, Math.max(pogresnaStrana ? 1 : 0, 2.0 * razliciti.size() / rad.naslovi.size()));
        if (udeo == 1) return Opis.stavka("osvezen", naziv, 40, 1, "Svi naslovi su u sadržaju.");
        List<String> razlozi = new ArrayList<>();
        if (!razliciti.isEmpty()) razlozi.add("broj ili tekst naslova nije isti kao u radu (" + Opis.nabroj(razliciti.stream().map(n -> Opis.navodnik(n.sidro().tekst())).toList()) + ")");
        if (pogresnaStrana) razlozi.add("uz " + Opis.navodnik(prvi.sidro().tekst()) + " piše strana " + strana + ", a u radu je " + start);
        return Opis.stavka("osvezen", naziv, 40, udeo, "Svi naslovi su u sadržaju, ali nije osvežen posle poslednjih izmena: " + String.join("; ", razlozi) + ".");
    }

    /** Red sadržaja počinje brojem koji naslov sada prikazuje, pa njegovim sadašnjim tekstom. Broj koji nije od cifara se ne poredi. */
    private static boolean istiRed(String stavka, Pasus naslov) {
        String red = Tekst.sabijen(stavka).toLowerCase(Locale.ROOT), tekst = Tekst.sabijen(naslov.tekst()).toLowerCase(Locale.ROOT);
        int i = red.indexOf(tekst);
        if (i < 0) return false;
        String broj = naslov.prikazanBroj() == null ? "" : naslov.prikazanBroj().strip();
        return !broj.isEmpty() && !broj.matches("[\\d.)]+") || bezTacke(red.substring(0, i)).equals(bezTacke(broj));
    }

    private static String bezTacke(String s) {
        return s.strip().replaceAll("[.)]+$", "");
    }

    /** Broj strane na kraju reda, iza tabulatora; {@code null} kad ga nema. */
    private static Integer strana(String stavka) {
        Matcher m = STRANA.matcher(stavka);
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    /** Stavka je „broj, tabulator, naslov, tabulator, strana”; naslov se traži kao deo teksta. */
    static boolean sadrzi(String stavka, String naslov) {
        String trazeno = Tekst.uporedno(naslov);
        return !trazeno.isEmpty() && Tekst.sabijen(stavka).toLowerCase(Locale.ROOT).contains(trazeno);
    }
}
