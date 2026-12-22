package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Polje;

import java.util.List;

/** Spisak slika: polje {@code TOC \c}, posle sadržaja, sa svim natpisima slika. */
final class ProveraSpiskaSlika implements Provera {
    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        Rad rad = u.rad();
        Polje spisak = rad.spisakSlika(), sadrzaj = rad.sadrzaj();
        String nema = "Nema spiska slika (References → Insert Table of Figures).";
        if (spisak == null) return List.of(Opis.stavka("polje", "Automatski spisak slika", 50, 0, nema),
                Opis.stavka("mesto", "Ispod sadržaja", 20, 0, nema), Opis.stavka("osvezen", "Spisak je osvežen", 30, 0, nema));
        boolean mesto = rad.uPrednjemDelu(spisak) && sadrzaj != null && spisak.pocetak() >= sadrzaj.pocetak();
        return List.of(Opis.stavka("polje", "Automatski spisak slika", 50, 1, "Spisak slika je ubačen automatski."),
                Opis.stavka("mesto", "Ispod sadržaja", 20, mesto ? 1 : 0, mesto ? "Spisak stoji ispod sadržaja."
                        : sadrzaj == null ? "Nema automatskog sadržaja ispod koga bi stajao." : "Spisak ne stoji ispod sadržaja, pre početka rada."),
                osvezen(rad, spisak));
    }

    private static StavkaNalaza osvezen(Rad rad, Polje spisak) {
        List<Pasus> natpisi = rad.natpisiSlika();
        List<Pasus> fale = natpisi.stream().filter(n -> spisak.stavke().stream().noneMatch(s -> ProveraSadrzaja.sadrzi(s, n.tekst()))).toList();
        double udeo = Opis.svePolaNista(natpisi.size() - fale.size(), natpisi.size());
        return Opis.stavka("osvezen", "Spisak je osvežen", 30, udeo, natpisi.isEmpty() ? "U radu nema automatskih natpisa slika."
                : fale.isEmpty() ? "Svi natpisi slika su u spisku." : "U spisku nedostaje natpisa: " + fale.size() + " od " + natpisi.size()
                + " (desni klik → Update Field).", fale);
    }
}
