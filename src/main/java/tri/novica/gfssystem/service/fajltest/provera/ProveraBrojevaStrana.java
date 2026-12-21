package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Blok;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Sekcija;

import java.util.List;

/** Telo rada u svojoj sekciji, sa brojem strane od 1; naslovna i sadržaj bez broja. */
final class ProveraBrojevaStrana implements Provera {
    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        Rad rad = u.rad();
        List<Sekcija> sekcije = rad.dokument.sekcije();
        String pocetak = Opis.navodnik(rad.sidra.naslovi().getFirst().tekst());
        int telo = rad.teloNadjeno ? Math.min(rad.dokument.blokovi().get(rad.telo).sekcija(), sekcije.size() - 1) : 0;
        boolean jedna = sekcije.size() == 1;
        boolean naPocetku = rad.teloNadjeno && telo > 0 && prviUSekciji(rad, telo)
                && (sekcije.get(telo).novaStrana() || ((Pasus) rad.dokument.blokovi().get(rad.telo)).prelomPre());
        boolean teloBroj = rad.teloNadjeno && sekcije.get(telo).imaBrojStrane();
        boolean prednjiBroj = sekcije.subList(0, telo).stream().anyMatch(Sekcija::imaBrojStrane);
        Integer start = sekcije.get(telo).pocetniBroj();
        boolean odJedan = rad.teloNadjeno && start != null && start == 1;
        return List.of(
                Opis.stavka("sekcija", "Prelom sekcije pred početkom rada", 25, naPocetku ? 1 : jedna ? 0 : 0.5, naPocetku ? "Rad počinje novom sekcijom."
                        : jedna ? "Dokument ima samo jednu sekciju (nema Section Break pre " + pocetak + ")." : "Prelom sekcije postoji, ali ne stoji odmah pred " + pocetak + "."),
                Opis.stavka("teloImaBroj", "Rad ima broj strane", 25, teloBroj ? 1 : 0, teloBroj ? "U radu stoji broj strane." : "U radu nema broja strane."),
                Opis.stavka("prednjiBezBroja", "Naslovna i sadržaj nemaju broj", 25, telo > 0 && !prednjiBroj ? 1 : 0,
                        telo == 0 ? "Naslovna i sadržaj su u istoj sekciji sa radom, pa imaju isto podnožje."
                                : prednjiBroj ? "Broj strane stoji i pre početka rada (isključi Link to Previous, pa obriši broj)." : "Pre početka rada nema broja strane."),
                Opis.stavka("pocinjeOdJedan", "Numerisanje počinje od 1", 25, odJedan ? 1 : 0, odJedan ? "Rad počinje od strane 1."
                        : start != null ? "Rad počinje od strane " + start + ", traži se 1." : jedna ? "Nije podešeno Start at 1."
                        : "Numerisanje se nastavlja iz prethodne sekcije (nije podešeno Start at 1)."));
    }

    private static boolean prviUSekciji(Rad rad, int sekcija) {
        for (Blok b : rad.dokument.blokovi()) {
            if (b.sekcija() != sekcija || b instanceof Pasus p && !p.imaTekst() && p.slike().isEmpty()) continue;
            return b.rb() == rad.telo;
        }
        return false;
    }
}
