package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Sekcija;

import java.util.List;

/** Telo rada u svojoj sekciji, sa brojem strane od 1; naslovna i sadržaj bez broja. */
final class ProveraBrojevaStrana implements Provera {
    @Override
    public List<String> kljucevi() {
        return List.of("sekcija", "teloImaBroj", "prednjiBezBroja", "pocinjeOdJedan");
    }

    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        Rad rad = u.rad();
        List<Sekcija> sekcije = rad.dokument.sekcije();
        String pocetak = Opis.navodnik(rad.sidra.naslovi().getFirst().tekst());
        int telo = rad.teloNadjeno ? Math.min(rad.dokument.blokovi().get(rad.telo).sekcija(), sekcije.size() - 1) : 0;
        boolean jedna = sekcije.size() == 1;
        boolean naPocetku = rad.novaSekcija();
        boolean teloBroj = rad.teloNadjeno && sekcije.get(telo).imaBrojStrane();
        boolean prednjiBroj = sekcije.subList(0, telo).stream().anyMatch(Sekcija::imaBrojStrane);
        Integer start = sekcije.get(telo).pocetniBroj();
        boolean odJedan = rad.teloNadjeno && start != null && start == 1;
        return List.of(
                Opis.stavka("sekcija", "Prelom sekcije pred početkom rada", 25, naPocetku ? 1 : jedna ? 0 : 0.5, naPocetku ? "Rad počinje novom sekcijom."
                        : jedna ? "Pre " + pocetak + " nema preloma sekcije." : "Prelom sekcije postoji, ali ne stoji odmah pred " + pocetak + "."),
                Opis.stavka("teloImaBroj", "Rad ima broj strane", 25, teloBroj ? 1 : 0, teloBroj ? "U radu stoji broj strane." : "U radu nema broja strane."),
                Opis.stavka("prednjiBezBroja", "Naslovna i sadržaj nemaju broj", 25, telo > 0 && !prednjiBroj ? 1 : 0,
                        telo == 0 ? "Naslovna i sadržaj su u istoj sekciji sa radom, pa imaju isto podnožje."
                                : prednjiBroj ? "Broj strane stoji i pre početka rada." : "Pre početka rada nema broja strane."),
                Opis.stavka("pocinjeOdJedan", "Numerisanje počinje od 1", 25, odJedan ? 1 : 0, odJedan ? "Rad počinje od strane 1."
                        : start != null ? "Rad počinje od strane " + start + ", traži se 1." : "Brojanje strana ne počinje od 1 na strani na kojoj je " + pocetak + ", nego se nastavlja od prethodnih."));
    }
}
