package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Slika;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Tabela;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Slike tela rada: u redu sa tekstom, centrirane, neiskrivljene, sa automatskim natpisom ispod. Prosek po slici. */
final class ProveraSlika implements Provera {
    @Override
    public Map<String, Object> podrazumevani() {
        return Map.of("tolerancijaOdnosa", 0.03);
    }

    /** Jedna stavka: zbir udela i rečenice o slikama koje nisu u redu. */
    private static final class Zbir {
        double udeo;
        final List<String> mane = new ArrayList<>();
        final List<Pasus> primeri = new ArrayList<>();

        void dodaj(double u, String mana) {
            udeo += u;
            if (u < 1) mane.add(mana);
        }

        StavkaNalaza stavka(String kljuc, String naziv, int tezina, int ukupno, String dobro) {
            return Opis.stavka(kljuc, naziv, tezina, ukupno == 0 ? 0 : udeo / ukupno, mane.isEmpty() ? dobro : String.join(" ", mane), primeri);
        }
    }

    private record NadjenaSlika(Pasus pasus, Slika slika) {}

    @Override
    public List<String> kljucevi() {
        return List.of("uRedu", "centrirana", "neiskrivljena", "natpis", "bezRucnog");
    }

    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        Rad rad = u.rad();
        List<NadjenaSlika> slike = rad.dokument.pasusi().stream().filter(rad::uTelu)
                .flatMap(p -> p.slike().stream().map(s -> new NadjenaSlika(p, s))).toList();
        int ocekivano = rad.sidra.brojSlika() == null ? slike.size() : rad.sidra.brojSlika(), ukupno = Math.max(ocekivano, slike.size());
        Zbir uRedu = new Zbir(), centrirana = new Zbir(), odnos = new Zbir(), natpis = new Zbir(), rucni = new Zbir();
        int rb = 0;
        for (NadjenaSlika x : slike) {
            String ime = "Slika po redu " + ++rb;
            Pasus p = x.pasus();
            Slika s = x.slika();
            uRedu.dodaj(s.uRedu() ? 1 : 0, ime + " nije u redu sa tekstom.");
            centrirana.dodaj(s.uRedu() && (p.centriran() || celaSirina(rad, x)) ? 1 : 0, ime + (s.uRedu() ? " nije centrirana." : " je plutajuća, pa centriranje pasusa ne važi."));
            double odstupanje = s.prirodniOdnos() == null || s.odnos() == 0 ? 0 : s.odnos() / s.prirodniOdnos() - 1;
            odnos.dodaj(Math.abs(odstupanje) <= u.broj("tolerancijaOdnosa") + 1e-9 ? 1 : 0,
                    ime + " je iskrivljena: " + (odstupanje > 0 ? "razvučena u širinu" : "razvučena u visinu") + " za " + Opis.procenat(Math.abs(odstupanje)) + ".");
            boolean automatski = natpis(rad, p, ime, natpis);
            List<Pasus> otkucani = rucniNatpisi(rad, p);
            // „Obrisan ručni” važi tek kad ga je zamenio automatski: slika bez ikakvog natpisa nije ispunila ništa.
            rucni.dodaj(automatski && otkucani.isEmpty() ? 1 : 0, ime + (otkucani.isEmpty() ? " nema automatski natpis, pa se ručni ne gleda."
                    : " ima ručno otkucan natpis."));
            rucni.primeri.addAll(otkucani);
        }
        for (int i = slike.size(); i < ocekivano; i++)
            for (Zbir z : List.of(uRedu, centrirana, odnos, natpis, rucni)) z.dodaj(0, "Nedostaje slika (nađeno " + slike.size() + " od " + ocekivano + ").");
        return List.of(uRedu.stavka("uRedu", "Slike u redu sa tekstom (In Line with Text)", 25, ukupno, "Sve slike su u redu sa tekstom."),
                centrirana.stavka("centrirana", "Slike su centrirane", 20, ukupno, "Sve slike su centrirane."),
                odnos.stavka("neiskrivljena", "Slike nisu iskrivljene", 20, ukupno, "Slike imaju prirodan odnos širine i visine."),
                natpis.stavka("natpis", "Automatski natpis ispod svake slike", 25, ukupno, "Ispod svake slike stoji automatski natpis."),
                rucni.stavka("bezRucnog", "Ručni natpis je obrisan", 10, ukupno, "Nema ručno otkucanih natpisa."));
    }

    /** Slika široka bar koliko i tekst (± 2 %, kao tabela) nema gde da se centrira. */
    private static boolean celaSirina(Rad rad, NadjenaSlika x) {
        Integer tekst = rad.dokument.sekcije().get(Math.min(x.pasus().sekcija(), rad.dokument.sekcije().size() - 1)).sirinaTeksta();
        return x.slika().sirina() != null && tekst != null && x.slika().sirina() >= 0.98 * tekst;
    }

    /** Vraća da li slika ima automatski natpis, ispod ili iznad. */
    private static boolean natpis(Rad rad, Pasus p, String ime, Zbir z) {
        Pasus ispod = p.natpisOznaka() != null ? p : rad.susedniPasus(p.rb(), 1), iznad = rad.susedniPasus(p.rb(), -1);
        // „Tabela 1” odmah pred tabelom pripada tabeli, ne slici iznad nje.
        if (ispod != null && rad.oznakaTabele(ispod.natpisOznaka()) && rad.sused(ispod.rb(), 1) instanceof Tabela) ispod = null;
        if (ispod != null && ispod.natpisOznaka() != null) {
            z.dodaj(rad.udeoNatpisa(ispod, false), ime + " ima automatski natpis." + rad.maneNatpisa(ispod, false));
            String oznaka = ProveraTabele.drugaOznaka(ispod, rad.sidra.oznakaSlike());
            if (rad.maneNatpisa(ispod, false).isEmpty() && !oznaka.isEmpty()) z.mane.add(ime + " ima natpis." + oznaka);
            return true;
        }
        if (iznad != null && iznad.natpisOznaka() != null && !natpisDrugeSlike(rad, iznad)) {
            z.dodaj(0.5, ime + " ima natpis iznad, a ne ispod.");
            return true;
        }
        if (ispod != null && Rad.rucniNatpis(ispod) || iznad != null && Rad.rucniNatpis(iznad))
            z.dodaj(0.25, ime + " ima natpis otkucan ručno, nije automatski.");
        else z.dodaj(0, ime + " nema natpis.");
        return false;
    }

    private static boolean natpisDrugeSlike(Rad rad, Pasus natpis) {
        Pasus pre = rad.susedniPasus(natpis.rb(), -1);
        return pre != null && !pre.slike().isEmpty();
    }

    private static List<Pasus> rucniNatpisi(Rad rad, Pasus p) {
        List<Pasus> r = new ArrayList<>();
        Pasus iznad = rad.susedniPasus(p.rb(), -1), ispod = rad.susedniPasus(p.rb(), 1);
        Pasus drugi = ispod == null || !ispod.slike().isEmpty() ? null : rad.susedniPasus(ispod.rb(), 1);
        for (Pasus x : new Pasus[]{iznad, ispod, drugi}) if (x != null && x.slike().isEmpty() && Rad.rucniNatpis(x)) r.add(x);
        return r;
    }
}
