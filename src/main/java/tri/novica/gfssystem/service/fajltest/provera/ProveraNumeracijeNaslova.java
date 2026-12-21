package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;

import java.util.ArrayList;
import java.util.List;

/**
 * Automatski broj uz naslov (Multilevel List), kako ga Word crta. Ručno otkucan broj nije automatski. Kad su svi brojevi pomereni za
 * isto (naslov sadržaja u stilu TOC Heading nasledi broj od Heading 1), numerisanje je ispravno vezano i nosi pola.
 */
final class ProveraNumeracijeNaslova implements Provera {
    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        List<Rad.Naslov> naslovi = u.rad().naslovi, bez = naslovi.stream().filter(n -> n.sidro().broj() == null).toList();
        List<StavkaNalaza> r = new ArrayList<>();
        String pomeraj = pomeraj(u.rad(), bez);
        StavkaNalaza prvi = nivo(naslovi, pomeraj, 1, "nivo1", "Poglavlja numerisana 1, 2, 3 …", 40);
        if (prvi != null) r.add(prvi);
        StavkaNalaza drugi = nivo(naslovi, pomeraj, 2, "nivo2", "Potpoglavlja numerisana 2.1 …", 30);
        if (drugi != null) r.add(drugi);
        if (!bez.isEmpty()) {
            List<String> sa = bez.stream().filter(n -> n.pasus() == null || n.pasus().prikazanBroj() != null).map(ProveraNumeracijeNaslova::prikaz).toList();
            boolean imaNumeracije = prvi == null || prvi.udeo() > 0;
            r.add(Opis.stavka("bezBroja", "Bez broja: " + Opis.nabroj(bez.stream().map(n -> n.sidro().tekst()).toList()), 30, imaNumeracije && sa.isEmpty() ? 1 : 0,
                    !imaNumeracije ? "Računa se tek kad su poglavlja automatski numerisana."
                            : sa.isEmpty() ? "Naslovi koji treba da budu bez broja nemaju broj." : String.join("; ", sa) + ", a treba bez broja."));
        }
        return r;
    }

    private static StavkaNalaza nivo(List<Rad.Naslov> svi, String pomeraj, int nivo, String kljuc, String naziv, int tezina) {
        List<Rad.Naslov> naslovi = svi.stream().filter(n -> n.sidro().nivo() == nivo && n.sidro().broj() != null).toList();
        if (naslovi.isEmpty()) return null;
        if (pomeraj != null) return Opis.stavka(kljuc, naziv, tezina, 0.5, pomeraj);
        List<Rad.Naslov> losi = naslovi.stream().filter(n -> !tacan(n)).toList();
        String nadjeno = losi.isEmpty() ? "Svi brojevi su tačni."
                : losi.stream().allMatch(n -> n.pasus() != null && n.pasus().prikazanBroj() == null) && losi.size() == naslovi.size()
                ? "Naslovi nemaju automatski broj."
                : String.join("; ", losi.stream().map(n -> prikaz(n) + ", traži se " + n.sidro().broj()).toList()) + ".";
        return Opis.stavka(kljuc, naziv, tezina, Opis.svePolaNista(naslovi.size() - losi.size(), naslovi.size()), nadjeno);
    }

    /** Rečenica o pomeranju kad je svaki prikazan broj traženi sa prvim delom uvećanim za isto k > 0; inače {@code null}. */
    private static String pomeraj(Rad rad, List<Rad.Naslov> bez) {
        int k = 0;
        for (Rad.Naslov n : rad.naslovi) {
            if (n.sidro().broj() == null) continue;
            if (n.pasus() == null || n.pasus().prikazanBroj() == null) return null;
            String[] trazeno = bezTacke(n.sidro().broj()).split("\\.", 2), prikazano = bezTacke(n.pasus().prikazanBroj()).split("\\.", 2);
            Integer t = ceo(trazeno[0]), p = ceo(prikazano[0]);
            if (t == null || p == null || p <= t || k != 0 && p - t != k || trazeno.length != prikazano.length
                    || trazeno.length == 2 && !trazeno[1].equals(prikazano[1])) return null;
            k = p - t;
        }
        if (k == 0) return null;
        int najvise = k;
        List<Pasus> trose = rad.dokument.pasusi().stream().filter(p -> !rad.uTelu(p) && p.prikazanBroj() != null).filter(p -> {
            Integer broj = ceo(bezTacke(p.prikazanBroj()));
            return broj != null && broj >= 1 && broj <= najvise;
        }).toList();
        String prvi = Opis.navodnik(rad.naslovi.getFirst().sidro().tekst()), uvod = "Brojevi su pomereni za " + k + ": ";
        if (trose.isEmpty()) return uvod + "numerisanje ne počinje od 1 (desni klik na broj → Set Numbering Value: 1).";
        String imena = Opis.nabroj(trose.stream().limit(3).map(p -> (p.prazan() ? "prazan red" : Opis.navodnik(p.tekst()))
                + " (prikazuje " + bezTacke(p.prikazanBroj()) + ")").toList());
        return uvod + "ispred naslova " + prvi + (trose.size() == 1 ? " numerisan je i pasus " : " numerisani su i pasusi ") + imena + ". Skini broj sa "
                + (trose.size() == 1 ? "njega" : "njih")
                + (bez.isEmpty() ? "" : ", kao sa naslova " + Opis.navodnik(bez.getFirst().sidro().tekst())) + ".";
    }

    private static Integer ceo(String s) {
        return s.matches("\\d{1,6}") ? Integer.valueOf(s) : null;
    }

    private static boolean tacan(Rad.Naslov n) {
        return n.pasus() != null && n.pasus().prikazanBroj() != null && bezTacke(n.pasus().prikazanBroj()).equals(bezTacke(n.sidro().broj()));
    }

    private static String bezTacke(String s) {
        return s.strip().replaceAll("[.)]+$", "");
    }

    private static String prikaz(Rad.Naslov n) {
        String ime = Opis.navodnik(n.sidro().tekst());
        return n.pasus() == null ? ime + " nije pronađen" : n.pasus().prikazanBroj() == null ? ime + " nema broj" : ime + " prikazuje " + n.pasus().prikazanBroj();
    }
}
