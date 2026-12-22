package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.Sidra;
import tri.novica.gfssystem.dto.fajltest.SidroTeksta;
import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.Tekst;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/** Ručno nabrojane stavke iz {@code sidra.lista} su automatska lista (brojevi ili tačkice), bez otkucanog broja. */
final class ProveraListe implements Provera {
    private static final Pattern RUCNA_OZNAKA = Pattern.compile("^(\\d+\\s*[.)]|\\p{L}\\)|[-–—•·*])");

    @Override
    public List<String> kljucevi() {
        return List.of("automatska", "bezRucnih");
    }

    @Override
    public String nedostajeSidro(Sidra sidra) {
        return sidra.lista() == null || sidra.lista().isEmpty() ? "sidra.lista" : null;
    }

    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        List<Pasus> kandidati = u.rad().dokument.pasusi().stream().filter(p -> u.rad().uTelu(p) && p.imaTekst() && !p.uRezultatuPolja())
                .sorted(Comparator.comparing(p -> !p.uListi())).toList();
        List<SidroTeksta> lista = u.rad().sidra.lista();
        List<String> nema = new ArrayList<>();
        List<Pasus> van = new ArrayList<>(), rucne = new ArrayList<>();
        int uListi = 0;
        for (SidroTeksta s : lista) {
            Pasus p = kandidati.stream().filter(x -> Tekst.slicno(x.tekst(), s.tekst(), s.pocinje())).findFirst().orElse(null);
            if (p == null) nema.add("Stavka " + Opis.navodnik(s.tekst()) + " nije pronađena u dokumentu.");
            else if (!p.uListi()) van.add(p);
            else {
                uListi++;
                if (rucnaOznaka(p.tekst()) && !rucnaOznaka(s.tekst())) rucne.add(p);
            }
        }
        int broj = lista.size();
        String zaNema = nema.isEmpty() ? "" : " " + String.join(" ", nema);
        return List.of(
                Opis.stavka("automatska", "Stavke su automatska lista", 60, (double) uListi / broj,
                        (uListi == broj ? "Sve stavke su u automatskoj listi." : "U automatskoj listi je " + uListi + " od " + broj + " stavki.") + zaNema, van),
                // Obrisan broj bez liste nije lista: broji se samo stavka koja je u njoj.
                Opis.stavka("bezRucnih", "Bez ručno kucanih brojeva", 40, (double) (uListi - rucne.size()) / broj,
                        uListi == 0 ? "Računa se tek kad su stavke u automatskoj listi." : rucne.isEmpty() ? "Stavke liste nemaju otkucan broj."
                                : "Uz automatsku oznaku je ostao i otkucan broj; takvih stavki: " + rucne.size() + ".", rucne));
    }

    private static boolean rucnaOznaka(String tekst) {
        return RUCNA_OZNAKA.matcher(Tekst.sabijen(tekst)).find();
    }
}
