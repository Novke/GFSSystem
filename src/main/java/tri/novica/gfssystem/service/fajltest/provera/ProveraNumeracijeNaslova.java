package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Automatski broj uz naslov (Multilevel List), kako ga Word crta. Ručno otkucan broj nije automatski. Brojevi se porede sa podelom na
 * Heading 1 i 2 koju je student napravio, ne sa traženom: pogrešan nivo naslova oduzima poene samo u {@link ProveraNaslova}. Kad niz ne
 * počinje od 1 (naslov sadržaja u stilu TOC Heading nasledi broj od Heading 1), numerisanje je ispravno vezano i brojevi nose pola.
 */
final class ProveraNumeracijeNaslova implements Provera {
    @Override
    public List<String> kljucevi() {
        return List.of("automatski", "poNivoima", "bezBroja");
    }

    /** @param pogresni broj koji bi tu trebalo da stoji, po {@code Blok.rb} naslova; @param pomeraj za koliko je veći prvi broj */
    private record Redosled(Map<Integer, String> pogresni, int pomeraj) {}

    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        Rad rad = u.rad();
        List<Rad.Naslov> saBrojem = rad.naslovi.stream().filter(n -> n.sidro().broj() != null).toList(),
                bez = rad.naslovi.stream().filter(n -> n.sidro().broj() == null).toList(),
                numerisani = saBrojem.stream().filter(n -> n.pasus() != null && n.pasus().prikazanBroj() != null).toList(),
                nenumerisani = saBrojem.stream().filter(n -> !numerisani.contains(n)).toList();
        int broj = saBrojem.size();
        List<StavkaNalaza> r = new ArrayList<>();
        if (broj > 0) {
            r.add(Opis.stavka("automatski", "Naslovi imaju automatski broj", 40, (double) numerisani.size() / broj,
                    nenumerisani.isEmpty() ? "Svi naslovi imaju automatski broj." : numerisani.isEmpty() ? "Naslovi nemaju automatski broj."
                            : "Automatski broj ima " + numerisani.size() + " od " + broj + " naslova; nemaju ga: " + imena(nenumerisani) + "."));
            Redosled red = redosled(rad);
            List<Rad.Naslov> pogresni = numerisani.stream().filter(n -> red.pogresni().containsKey(n.pasus().rb())).toList();
            double udeo = (double) (numerisani.size() - pogresni.size()) / broj * (red.pomeraj() > 0 ? 0.5 : 1);
            List<String> recenice = new ArrayList<>();
            if (red.pomeraj() > 0) recenice.add(uzrokPomeranja(rad, red.pomeraj(), bez));
            if (!pogresni.isEmpty()) recenice.add(String.join("; ", pogresni.stream().map(n -> Opis.navodnik(n.sidro().tekst()) + " prikazuje "
                    + n.pasus().prikazanBroj() + ", a po redu je " + red.pogresni().get(n.pasus().rb())).toList()) + ".");
            if (recenice.isEmpty() && !numerisani.isEmpty()) recenice.add(nenumerisani.isEmpty() ? "Brojevi idu redom i prate nivoe naslova."
                    : "Brojevi koji postoje idu redom i prate nivoe naslova.");
            r.add(Opis.stavka("poNivoima", "Brojevi prate Heading 1 i Heading 2 (1, 2, 2.1 …)", 40, udeo,
                    recenice.isEmpty() ? "Naslovi nemaju automatski broj." : String.join(" ", recenice)));
        }
        if (!bez.isEmpty()) {
            List<String> sa = bez.stream().filter(n -> n.pasus() == null || n.pasus().prikazanBroj() != null)
                    .map(n -> Opis.navodnik(n.sidro().tekst()) + (n.pasus() == null ? " nije pronađen" : " prikazuje " + n.pasus().prikazanBroj())).toList();
            // Dok većina naslova nema broj, ni ovaj nije namerno ostao bez njega.
            boolean imaNumeracije = 2 * numerisani.size() >= broj;
            r.add(Opis.stavka("bezBroja", "Bez broja: " + Opis.nabroj(bez.stream().map(n -> n.sidro().tekst()).toList()), 20, imaNumeracije && sa.isEmpty() ? 1 : 0,
                    !imaNumeracije ? "Računa se tek kad je bar polovina naslova automatski numerisana."
                            : sa.isEmpty() ? "Naslovi koji treba da budu bez broja nemaju broj." : String.join("; ", sa) + ", a treba bez broja."));
        }
        return r;
    }

    /**
     * Prolaz kroz sve numerisane naslove tela redom, i one kojih nema u sidrima. Naslov nivoa N prikazuje N delova: prethodni su brojevi
     * naslova iznad njega, a poslednji je za jedan veći od prethodnog istog nivoa. Posle greške se nastavlja od prikazanog broja, pa jedan
     * pogrešan ne povlači ostale.
     */
    private static Redosled redosled(Rad rad) {
        Map<Integer, Integer> nivoSidra = new HashMap<>();
        rad.naslovi.forEach(n -> { if (n.pasus() != null) nivoSidra.put(n.pasus().rb(), n.sidro().nivo()); });
        Map<Integer, String> pogresni = new HashMap<>();
        int[] stanje = new int[9];
        boolean prvi = true;
        int pomeraj = 0;
        for (Pasus p : rad.dokument.pasusi()) {
            if (!rad.uTelu(p) || p.prikazanBroj() == null || p.naslovniNivo() == null && !nivoSidra.containsKey(p.rb())) continue;
            int nivo = p.naslovniNivo() != null ? p.naslovniNivo() : p.nivoBezStila() != null ? p.nivoBezStila() : nivoSidra.get(p.rb());
            List<Integer> prikazano = delovi(p.prikazanBroj());
            if (prvi && nivo == 1 && prikazano != null && prikazano.size() == 1 && prikazano.getFirst() > 1) stanje[0] = pomeraj = prikazano.getFirst() - 1;
            // Naslov nivoa 2 ispod nenumerisanog poglavlja nastavlja broj koji Word tu ima.
            if (prvi && nivo > 1 && prikazano != null && prikazano.size() == nivo) for (int i = 0; i < nivo - 1; i++) stanje[i] = prikazano.get(i);
            prvi = false;
            int[] trazeno = Arrays.copyOf(stanje, nivo);
            trazeno[nivo - 1]++;
            boolean tacno = prikazano != null && prikazano.equals(Arrays.stream(trazeno).boxed().toList());
            if (!tacno) pogresni.put(p.rb(), Arrays.stream(trazeno).mapToObj(Integer::toString).collect(Collectors.joining(".")));
            for (int i = 0; i < stanje.length; i++) stanje[i] = i >= nivo ? 0 : tacno || prikazano == null || i >= prikazano.size() ? trazeno[i] : prikazano.get(i);
        }
        return new Redosled(pogresni, pomeraj);
    }

    /** Rečenica o tome šta je potrošilo brojeve pre prvog naslova. */
    private static String uzrokPomeranja(Rad rad, int pomeraj, List<Rad.Naslov> bez) {
        List<Pasus> trose = rad.dokument.pasusi().stream().filter(p -> !rad.uTelu(p) && p.prikazanBroj() != null).filter(p -> {
            List<Integer> broj = delovi(p.prikazanBroj());
            return broj != null && broj.size() == 1 && broj.getFirst() >= 1 && broj.getFirst() <= pomeraj;
        }).toList();
        String prvi = Opis.navodnik(rad.naslovi.getFirst().sidro().tekst()), uvod = "Brojevi su pomereni za " + pomeraj + ": ";
        if (trose.isEmpty()) return uvod + "numerisanje ne počinje od 1.";
        String imena = Opis.nabroj(trose.stream().limit(3).map(p -> (p.prazan() ? "prazan red" : Opis.navodnik(p.tekst()))
                + " (prikazuje " + bezTacke(p.prikazanBroj()) + ")").toList());
        return uvod + "ispred naslova " + prvi + (trose.size() == 1 ? " numerisan je i pasus " : " numerisani su i pasusi ") + imena + ". Skini broj sa "
                + (trose.size() == 1 ? "njega" : "njih")
                + (bez.isEmpty() ? "" : ", kao sa naslova " + Opis.navodnik(bez.getFirst().sidro().tekst())) + ".";
    }

    /** {@code 2.1.} → [2, 1]; {@code null} kad broj nije od samih cifara (rimski, slovo). */
    private static List<Integer> delovi(String broj) {
        String s = bezTacke(broj);
        return s.matches("\\d{1,6}(\\.\\d{1,6}){0,8}") ? Arrays.stream(s.split("\\.")).map(Integer::valueOf).toList() : null;
    }

    private static String bezTacke(String s) {
        return s.strip().replaceAll("[.)]+$", "");
    }

    private static String imena(List<Rad.Naslov> naslovi) {
        return Opis.nabroj(naslovi.stream().map(n -> Opis.navodnik(n.sidro().tekst())).toList());
    }
}
