package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.Tekst;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Naslovi iz sidra: stil Heading N, crna boja, bez ručnog broja i bez velikih slova. Boja i tekst se gledaju samo na onome što jeste
 * naslov (ima naslovni nivo, makar pogrešan): običan crn pasus nije „crn naslov”.
 */
final class ProveraNaslova implements Provera {
    private static final Set<String> CRNA = Set.of("auto", "000000", "tema:text1", "tema:dark1");

    @Override
    public List<String> kljucevi() {
        return List.of("stil", "crni", "bezBrojaIVelikih");
    }

    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        double stil = 0, crni = 0, cisti = 0;
        List<String> loseStil = new ArrayList<>(), loseBoja = new ArrayList<>(), loseTekst = new ArrayList<>(), nema = new ArrayList<>(), nisu = new ArrayList<>();
        List<Rad.Naslov> naslovi = u.rad().naslovi;
        for (Rad.Naslov n : naslovi) {
            Pasus p = n.pasus();
            String ime = Opis.navodnik(n.sidro().tekst());
            if (p == null) {
                nema.add("Naslov " + ime + " nije pronađen u dokumentu.");
                continue;
            }
            double s = udeoStila(p, n.sidro().nivo());
            stil += s;
            if (s < 1) loseStil.add(ime + (p.naslovniNivo() != null ? " je Heading " + p.naslovniNivo() + ", traži se Heading " + n.sidro().nivo()
                    : " nema stil Heading " + n.sidro().nivo()));
            if (s == 0) {
                nisu.add(ime);
                continue;
            }
            boolean crn = p.runovi().stream().filter(r -> !Tekst.prazan(r.tekst())).allMatch(r -> CRNA.contains(r.boja()));
            if (crn) crni++;
            else loseBoja.add(ime);
            String mana = mana(p);
            if (mana == null) cisti++;
            else loseTekst.add(ime + " " + mana);
        }
        int broj = naslovi.size();
        String zaNema = nema.isEmpty() ? "" : " " + String.join(" ", nema);
        boolean ima = nisu.size() + nema.size() < broj, svi = nisu.isEmpty() && nema.isEmpty();
        return List.of(
                Opis.stavka("stil", "Stilovi Heading 1 i Heading 2", 60, stil / broj, recenica(loseStil, nema.size() < broj, nema.isEmpty(), "Svi naslovi imaju pravi stil.", "") + zaNema),
                Opis.stavka("crni", "Svi naslovi su crni", 10, crni / broj, spoj(recenica(loseBoja, ima, svi, "Svi naslovi su crni.", "Nisu crni: "), nisuNaslovi(nisu, "boja")) + zaNema),
                Opis.stavka("bezBrojaIVelikih", "Bez ručnog broja i VELIKIH slova", 30, cisti / broj,
                        spoj(recenica(loseTekst, ima, svi, "Nijedan naslov nema otkucan broj ni sva velika slova.", ""), nisuNaslovi(nisu, "tekst")) + zaNema));
    }

    /** @param ima ima bar jedan naslov koji se u ovoj stavci gleda; @param svi gledaju se svi naslovi iz sidra */
    private static String recenica(List<String> lose, boolean ima, boolean svi, String dobro, String uvod) {
        if (!lose.isEmpty()) return uvod + String.join("; ", lose) + ".";
        return svi ? dobro : ima ? "Ostali naslovi su u redu." : "";
    }

    private static String nisuNaslovi(List<String> nisu, String sta) {
        if (nisu.isEmpty()) return "";
        return String.join(", ", nisu) + (nisu.size() == 1 ? " nije naslov" : " nisu naslovi") + " (bez stila Heading), pa se " + sta + " ne gleda.";
    }

    private static String spoj(String prva, String druga) {
        return prva.isEmpty() || druga.isEmpty() ? prva + druga : prva + " " + druga;
    }

    private static double udeoStila(Pasus p, int nivo) {
        if (p.naslovniNivo() != null) return p.naslovniNivo() == nivo ? 1 : 0.5;
        return p.nivoBezStila() != null ? 0.5 : 0;
    }

    private static String mana(Pasus p) {
        String slova = p.tekst().replaceAll("\\P{L}", "");
        boolean velika = slova.length() >= 4 && slova.equals(slova.toUpperCase(java.util.Locale.ROOT))
                || p.runovi().stream().anyMatch(r -> r.velikaSlova() && !Tekst.prazan(r.tekst()));
        boolean broj = Tekst.pocinjeBrojem(p.tekst());
        return broj && velika ? "ima ručno otkucan broj i sva velika slova" : broj ? "ima ručno otkucan broj" : velika ? "je sav velikim slovima" : null;
    }
}
