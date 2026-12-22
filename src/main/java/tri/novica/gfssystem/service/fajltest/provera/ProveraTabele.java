package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Run;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Tabela;
import tri.novica.gfssystem.service.fajltest.docx.Tekst;

import java.util.List;
import java.util.Map;

/** Podebljano zaglavlje, centrirana tabela i automatski natpis iznad nje. */
final class ProveraTabele implements Provera {
    @Override
    public Map<String, Object> podrazumevani() {
        return Map.of("redniBroj", 1);
    }

    @Override
    public List<String> kljucevi() {
        return List.of("zaglavljePodebljano", "centrirana", "natpis");
    }

    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        Rad rad = u.rad();
        List<Tabela> tabele = rad.dokument.tabele().stream().filter(rad::uTelu).toList();
        int rb = (int) u.broj("redniBroj");
        Tabela t = rb <= tabele.size() ? tabele.get(rb - 1) : null;
        return List.of(zaglavlje(t), centrirana(t), natpis(rad, t));
    }

    private static final String NEMA = "Tabela nije pronađena u radu.";

    private static StavkaNalaza zaglavlje(Tabela t) {
        String naziv = "Zaglavlje je podebljano";
        if (t == null) return Opis.stavka("zaglavljePodebljano", naziv, 25, 0, NEMA);
        long ukupno = 0, podebljano = 0;
        for (Pasus p : t.zaglavlje()) for (Run r : p.runovi()) {
            if (Tekst.prazan(r.tekst())) continue;
            int znakova = Tekst.sabijen(r.tekst()).length();
            ukupno += znakova;
            if (r.podebljan()) podebljano += znakova;
        }
        double udeo = Opis.svePolaNista(podebljano, ukupno);
        return Opis.stavka("zaglavljePodebljano", naziv, 25, udeo, udeo == 1 ? "Ceo prvi red je podebljan."
                : podebljano == 0 ? "Prvi red tabele nije podebljan." : "Podebljano je " + Opis.procenat((double) podebljano / ukupno) + " teksta u prvom redu.");
    }

    private static StavkaNalaza centrirana(Tabela t) {
        String naziv = "Tabela je centrirana";
        if (t == null) return Opis.stavka("centrirana", naziv, 25, 0, NEMA);
        if ("center".equals(t.poravnanje())) return Opis.stavka("centrirana", naziv, 25, 1, "Tabela je centrirana.");
        boolean celaSirina = t.sirina() != null && t.sirinaTeksta() != null && Math.abs(t.sirina() - t.sirinaTeksta()) <= 0.02 * t.sirinaTeksta();
        return Opis.stavka("centrirana", naziv, 25, celaSirina ? 1 : 0, celaSirina ? "Tabela je široka koliko i tekst."
                : "Tabela nije centrirana.");
    }

    private static StavkaNalaza natpis(Rad rad, Tabela t) {
        String naziv = "Automatski natpis iznad tabele";
        if (t == null) return Opis.stavka("natpis", naziv, 50, 0, NEMA);
        Pasus iznad = rad.susedniPasus(t.rb(), -1), ispod = rad.susedniPasus(t.rb(), 1);
        if (iznad != null && natpisSlike(rad, iznad)) iznad = null;
        if (ispod != null && ispod.natpisOznaka() != null && rad.sused(ispod.rb(), 1) instanceof Tabela) ispod = null;
        if (iznad != null && iznad.natpisOznaka() != null) {
            String mane = rad.maneNatpisa(iznad, true);
            return Opis.stavka("natpis", naziv, 50, rad.udeoNatpisa(iznad, true), "Iznad tabele stoji automatski natpis."
                    + (mane.isEmpty() ? drugaOznaka(iznad, rad.sidra.oznakaTabele()) : mane), mane.isEmpty() ? List.of() : List.of(iznad));
        }
        if (ispod != null && ispod.natpisOznaka() != null) return Opis.stavka("natpis", naziv, 50, 0.5, "Natpis je automatski, ali stoji ispod tabele.", List.of(ispod));
        Pasus rucni = iznad != null && Rad.rucniNatpis(iznad) ? iznad : ispod != null && Rad.rucniNatpis(ispod) ? ispod : null;
        return rucni != null ? Opis.stavka("natpis", naziv, 50, 0.25, "Natpis je otkucan ručno, nije automatski.", List.of(rucni))
                : Opis.stavka("natpis", naziv, 50, 0, "Iznad tabele nema natpisa.");
    }

    /** Natpis koji pripada slici iznad njega, a slučajno je odmah pred tabelom. */
    private static boolean natpisSlike(Rad rad, Pasus p) {
        Pasus pre = p.natpisOznaka() == null || rad.oznakaTabele(p.natpisOznaka()) ? null : rad.susedniPasus(p.rb(), -1);
        return pre != null && !pre.slike().isEmpty();
    }

    /** Pogrešna oznaka ({@code Figure}) se kaže, bez oduzimanja. */
    static String drugaOznaka(Pasus natpis, String trazena) {
        String oznaka = natpis.natpisOznaka();
        return trazena == null || oznaka.isEmpty() || oznaka.equalsIgnoreCase(trazena) ? ""
                : " Oznaka natpisa je „" + oznaka + "”, traži se „" + trazena + "” (bez oduzimanja poena).";
    }
}
