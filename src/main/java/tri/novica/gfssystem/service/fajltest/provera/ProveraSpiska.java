package tri.novica.gfssystem.service.fajltest.provera;

import lombok.RequiredArgsConstructor;
import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Polje;

import java.util.List;

/** Spisak slika ili spisak tabela: polje {@code TOC \c}, posle sadržaja, sa svim natpisima svoje vrste. */
@RequiredArgsConstructor
final class ProveraSpiska implements Provera {
    private final boolean tabele;

    @Override
    public List<String> kljucevi() {
        return List.of("polje", "mesto", "osvezen");
    }

    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        Rad rad = u.rad();
        String spisakCega = tabele ? "tabela" : "slika", ime = "Spisak " + spisakCega;
        Polje spisak = rad.spisak(tabele), sadrzaj = rad.sadrzaj();
        String naziv = "Automatski spisak " + spisakCega, nazivMesta = ime + " je ispod sadržaja", nazivOsvezen = ime + " je osvežen";
        if (spisak == null) {
            String nema = "Nema automatskog spiska " + spisakCega + ".";
            return List.of(Opis.stavka("polje", naziv, 50, 0, nema), Opis.stavka("mesto", nazivMesta, 20, 0, nema), Opis.stavka("osvezen", nazivOsvezen, 30, 0, nema));
        }
        boolean mesto = rad.uPrednjemDelu(spisak) && sadrzaj != null && spisak.pocetak() >= sadrzaj.pocetak();
        List<Pasus> natpisi = rad.natpisi(tabele);
        List<Pasus> fale = natpisi.stream().filter(n -> spisak.stavke().stream().noneMatch(s -> ProveraSadrzaja.sadrzi(s, n.tekst()))).toList();
        return List.of(Opis.stavka("polje", naziv, 50, 1, ime + " je ubačen automatski."),
                Opis.stavka("mesto", nazivMesta, 20, mesto ? 1 : 0, mesto ? "Spisak stoji ispod sadržaja."
                        : sadrzaj == null ? "Nema automatskog sadržaja ispod koga bi stajao." : "Spisak ne stoji ispod sadržaja, pre početka rada."),
                Opis.stavka("osvezen", nazivOsvezen, 30, Opis.svePolaNista(natpisi.size() - fale.size(), natpisi.size()),
                        natpisi.isEmpty() ? "U radu nema automatskih natpisa " + spisakCega + "." : fale.isEmpty() ? "Svi natpisi " + spisakCega + " su u spisku."
                                : "Spisak nije osvežen: nedostaje natpisa " + fale.size() + " od " + natpisi.size() + ".", fale));
    }
}
