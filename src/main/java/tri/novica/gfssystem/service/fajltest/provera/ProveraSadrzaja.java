package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Polje;
import tri.novica.gfssystem.service.fajltest.docx.Tekst;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Automatski sadržaj: polje {@code TOC}, na svojoj strani posle naslovne, sa svim naslovima. Brojevi strana se ne proveravaju. */
final class ProveraSadrzaja implements Provera {
    @Override
    public Map<String, Object> podrazumevani() {
        return Map.of("najmanjePokriveno", 1.0);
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
            return Opis.stavka("polje", naziv, 40, 0, otkucan ? "Sadržaj je otkucan, nije ubačen sa References → Table of Contents."
                    : "Nema sadržaja ubačenog sa References → Table of Contents.");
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
        return Opis.stavka("osvezen", naziv, 40, udeo >= najmanje - 1e-9 ? 1 : udeo >= 0.6 ? 0.5 : 0, fale.isEmpty() ? "Svi naslovi su u sadržaju."
                : fale.size() == broj ? "Nijedan naslov nije u sadržaju; osveži ga (desni klik → Update Field)."
                : "U sadržaju nedostaje: " + Opis.nabroj(fale) + ".");
    }

    /** Stavka je „broj, tabulator, naslov, tabulator, strana”; naslov se traži kao deo teksta. */
    static boolean sadrzi(String stavka, String naslov) {
        String trazeno = Tekst.uporedno(naslov);
        return !trazeno.isEmpty() && Tekst.sabijen(stavka).toLowerCase(Locale.ROOT).contains(trazeno);
    }
}
