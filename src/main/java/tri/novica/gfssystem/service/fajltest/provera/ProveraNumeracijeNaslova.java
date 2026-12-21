package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;

import java.util.ArrayList;
import java.util.List;

/** Automatski broj uz naslov (Multilevel List), kako ga Word crta. Ručno otkucan broj nije automatski. */
final class ProveraNumeracijeNaslova implements Provera {
    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        List<Rad.Naslov> naslovi = u.rad().naslovi, bez = naslovi.stream().filter(n -> n.sidro().broj() == null).toList();
        List<StavkaNalaza> r = new ArrayList<>();
        StavkaNalaza prvi = nivo(naslovi, 1, "nivo1", "Poglavlja numerisana 1, 2, 3 …", 40);
        if (prvi != null) r.add(prvi);
        StavkaNalaza drugi = nivo(naslovi, 2, "nivo2", "Potpoglavlja numerisana 2.1 …", 30);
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

    private static StavkaNalaza nivo(List<Rad.Naslov> svi, int nivo, String kljuc, String naziv, int tezina) {
        List<Rad.Naslov> naslovi = svi.stream().filter(n -> n.sidro().nivo() == nivo && n.sidro().broj() != null).toList();
        if (naslovi.isEmpty()) return null;
        List<Rad.Naslov> losi = naslovi.stream().filter(n -> !tacan(n)).toList();
        String nadjeno = losi.isEmpty() ? "Svi brojevi su tačni."
                : losi.stream().allMatch(n -> n.pasus() != null && n.pasus().prikazanBroj() == null) && losi.size() == naslovi.size()
                ? "Naslovi nemaju automatski broj."
                : String.join("; ", losi.stream().map(n -> prikaz(n) + ", traži se " + n.sidro().broj()).toList()) + ".";
        return Opis.stavka(kljuc, naziv, tezina, Opis.svePolaNista(naslovi.size() - losi.size(), naslovi.size()), nadjeno);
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
