package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Run;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Sekcija;
import tri.novica.gfssystem.service.fajltest.docx.Tekst;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Margine, font, veličina, prored i poravnanje pasusa teksta. Meri se važeće oblikovanje, bez obzira kako je postignuto. */
final class ProveraStraneITeksta implements Provera {
    private static final double TACAKA_U_CM = 1440 / 2.54;
    static final Map<String, String> PORAVNANJA = Map.of("OBOSTRANO", "both", "LEVO", "left", "DESNO", "right", "CENTAR", "center");
    private static final Map<String, String> NAZIVI = Map.of("both", "obostrano", "left", "levo", "start", "levo", "right", "desno",
            "end", "desno", "center", "po sredini", "distribute", "razvučeno");

    @Override
    public Map<String, Object> podrazumevani() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("margineCm", 2.5);
        r.put("tolerancijaCm", 0.1);
        r.put("font", "Times New Roman");
        r.put("velicinaPt", 12.0);
        r.put("prored", 1.5);
        r.put("poravnanje", "OBOSTRANO");
        return r;
    }

    @Override
    public List<String> kljucevi() {
        return List.of("margine", "font", "velicina", "prored", "poravnanje");
    }

    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        String font = u.tekst("font"), poravnanje = PORAVNANJA.getOrDefault(u.tekst("poravnanje"), "both");
        double pt = u.broj("velicinaPt"), prored = u.broj("prored");
        return List.of(margine(u),
                merenje(u, "font", "Font " + font, font, font, true,
                        x -> x.run().ascii().equalsIgnoreCase(font) && x.run().hAnsi().equalsIgnoreCase(font) ? font
                                : x.run().hAnsi().equalsIgnoreCase(font) ? x.run().ascii() : x.run().hAnsi()),
                merenje(u, "velicina", "Veličina slova " + Opis.kratko(pt) + " pt", Opis.kratko(pt) + " pt", Opis.kratko(pt) + " pt", true,
                        x -> Opis.kratko(x.run().velicina() / 2.0) + " pt"),
                merenje(u, "prored", "Prored " + Opis.kratko(prored), Opis.kratko(prored), "prored " + Opis.kratko(prored), false,
                        x -> prored(x.pasus(), prored)),
                merenje(u, "poravnanje", "Poravnanje " + NAZIVI.get(poravnanje), NAZIVI.get(poravnanje), "poravnanje " + NAZIVI.get(poravnanje), false,
                        x -> NAZIVI.getOrDefault(x.pasus().poravnanje() == null ? "left" : x.pasus().poravnanje(), "drugačije")));
    }

    private static StavkaNalaza margine(Ulaz u) {
        double trazeno = u.broj("margineCm"), tolerancija = u.broj("tolerancijaCm") + 1e-6;
        Map<String, Function<Sekcija, Integer>> strane = new LinkedHashMap<>();
        strane.put("gornja", Sekcija::gore);
        strane.put("donja", Sekcija::dole);
        strane.put("leva", Sekcija::levo);
        strane.put("desna", Sekcija::desno);
        List<String> lose = new ArrayList<>();
        strane.forEach((ime, mera) -> u.rad().dokument.sekcije().stream().map(mera)
                .map(x -> x == null ? 0 : Math.abs(x) / TACAKA_U_CM).filter(cm -> Math.abs(cm - trazeno) > tolerancija).findFirst()
                .ifPresent(cm -> lose.add(ime + " " + Opis.broj(cm, 2) + " cm" + inci(cm))));
        String cilj = Opis.kratko(trazeno) + " cm" + inci(trazeno);
        String nadjeno = lose.isEmpty() ? "Sve četiri margine su " + cilj + "."
                : "Nije " + cilj + ": " + Opis.nabroj(lose) + (lose.size() < 4 ? "; ostale su dobre." : ".");
        return Opis.stavka("margine", "Margine " + cilj + " sa sve četiri strane", 20, (4 - lose.size()) / 4.0, nadjeno);
    }

    /** Ista mera u inčima, zaokružena na 0,05: Word u učionici margine prikazuje u inčima. */
    private static String inci(double cm) {
        return " (" + Opis.kratko(Math.round(cm / 2.54 * 20) / 20.0) + "\")";
    }

    private record Komad(Pasus pasus, Run run, int znakova) {}

    /** Udeo teksta (u znakovima) čija je izmerena vrednost tražena; u rečenici stoji i šta je nađeno umesto nje. */
    private static StavkaNalaza merenje(Ulaz u, String kljuc, String naziv, String trazeno, String recju, boolean poRunu, Function<Komad, String> mera) {
        long ukupno = 0, dobro = 0;
        Map<String, Long> drugo = new LinkedHashMap<>();
        Set<Pasus> primeri = new LinkedHashSet<>();
        for (Pasus p : u.rad().pasusiTeksta) {
            for (Komad k : komadi(p, poRunu)) {
                ukupno += k.znakova();
                String nadjeno = mera.apply(k);
                if (nadjeno.equalsIgnoreCase(trazeno)) dobro += k.znakova();
                else {
                    drugo.merge(nadjeno, (long) k.znakova(), Long::sum);
                    primeri.add(p);
                }
            }
        }
        if (ukupno == 0) return Opis.stavka(kljuc, naziv, 20, 0, "U radu nije nađen nijedan pasus teksta.");
        double udeo = (double) dobro / ukupno;
        if (drugo.isEmpty()) return Opis.stavka(kljuc, naziv, 20, 1, "Ceo tekst: " + recju + ".");
        String najvise = Opis.nabroj(drugo.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()))
                .limit(3).map(Map.Entry::getKey).toList());
        return Opis.stavka(kljuc, naziv, 20, Opis.pragTeksta(udeo),
                Opis.procenat(udeo) + " teksta ima " + recju + "; u ostatku je: " + najvise + ".", primeri);
    }

    private static List<Komad> komadi(Pasus p, boolean poRunu) {
        if (!poRunu) return List.of(new Komad(p, null, Tekst.sabijen(p.tekst()).length()));
        return p.runovi().stream().filter(r -> !Tekst.prazan(r.tekst())).map(r -> new Komad(p, r, Tekst.sabijen(r.tekst()).length())).toList();
    }

    private static String prored(Pasus p, double trazeno) {
        int linija = p.prored() == null ? 240 : p.prored();
        if (p.vrstaProreda() != null && !p.vrstaProreda().equals("auto"))
            return ("exact".equals(p.vrstaProreda()) ? "tačno " : "najmanje ") + Opis.kratko(linija / 20.0) + " pt";
        return Math.abs(linija - 240 * trazeno) <= 6 ? Opis.kratko(trazeno) : Opis.kratko(linija / 240.0);
    }
}
