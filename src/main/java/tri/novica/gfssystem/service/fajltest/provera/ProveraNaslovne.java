package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Blok;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Polje;
import tri.novica.gfssystem.service.fajltest.docx.Tekst;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Naslovna strana: centrirani redovi, krupan naslov rada, odvojena prelomom a ne praznim redovima. */
final class ProveraNaslovne implements Provera {
    @Override
    public Map<String, Object> podrazumevani() {
        return Map.of("najmanjeNaslovPt", 16.0);
    }

    @Override
    public List<String> kljucevi() {
        return List.of("centrirano", "naslovKrupno", "prelom");
    }

    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        Rad rad = u.rad();
        List<Pasus> doPreloma = doPreloma(rad);
        boolean odvojena = doPreloma != null;
        List<Pasus> redovi = odvojena ? doPreloma : rad.redoviNaslovne();
        return List.of(centrirano(redovi), krupno(rad, u.broj("najmanjeNaslovPt")), prelom(rad, redovi, odvojena));
    }

    /** Redovi od početka do prvog preloma strane; {@code null} kad preloma pre sadržaja i tela rada nema. */
    private static List<Pasus> doPreloma(Rad rad) {
        List<Pasus> redovi = new ArrayList<>();
        int kraj = rad.teloNadjeno ? rad.telo : rad.dokument.blokovi().size();
        for (Blok b : rad.dokument.blokovi()) {
            if (!(b instanceof Pasus p)) continue;
            if (p.prelomPre() && !redovi.isEmpty()) return redovi;
            if (p.rb() >= kraj || pocetakSadrzaja(rad, p)) return null;
            if (p.imaTekst()) redovi.add(p);
            if (rad.prelomPosle(p) && !redovi.isEmpty()) return redovi;
        }
        return null;
    }

    private static boolean pocetakSadrzaja(Rad rad, Pasus p) {
        if (p.uRezultatuPolja() || Rad.redSadrzaja(p) || List.of("sadržaj", "sadrzaj", "contents", "table of contents").contains(Tekst.uporedno(p.tekst()))) return true;
        for (Polje f : rad.dokument.polja()) if (f.rec().equals("TOC") && f.pocetak() == p.rb()) return true;
        return false;
    }

    private static StavkaNalaza centrirano(List<Pasus> redovi) {
        List<Pasus> lose = redovi.stream().filter(p -> !p.centriran()).toList();
        long dobro = redovi.size() - lose.size();
        String nadjeno = redovi.isEmpty() ? "Redovi naslovne strane nisu pronađeni."
                : lose.isEmpty() ? "Svi redovi naslovne su centrirani." : "Centrirano je " + dobro + " od " + redovi.size() + " redova naslovne.";
        return Opis.stavka("centrirano", "Redovi naslovne su centrirani", 35, Opis.svePolaNista(dobro, redovi.size()), nadjeno, lose);
    }

    private static StavkaNalaza krupno(Rad rad, double najmanje) {
        int velicina = rad.dokument.pasusi().stream().filter(p -> !(rad.teloNadjeno && rad.uTelu(p)) && !p.uRezultatuPolja()
                        && Tekst.slicno(p.tekst(), rad.sidra.naslovRada(), false))
                .flatMap(p -> p.runovi().stream()).filter(r -> !Tekst.prazan(r.tekst())).mapToInt(r -> r.velicina()).max().orElse(0);
        boolean dobro = velicina >= najmanje * 2 && velicina > rad.dokument.osnovnaVelicina();
        String cilj = "najmanje " + Opis.kratko(najmanje) + " pt";
        return Opis.stavka("naslovKrupno", "Naslov rada krupno, " + cilj, 25, dobro ? 1 : 0, velicina == 0
                ? "Naslov rada " + Opis.navodnik(rad.sidra.naslovRada()) + " nije pronađen na naslovnoj."
                : "Naslov rada je " + Opis.kratko(velicina / 2.0) + " pt" + (dobro ? "." : ", traži se " + cilj + "."));
    }

    private static StavkaNalaza prelom(Rad rad, List<Pasus> redovi, boolean odvojena) {
        String naziv = "Naslovna je odvojena prelomom strane";
        if (odvojena) return Opis.stavka("prelom", naziv, 40, 1, "Posle naslovne stoji prelom.");
        int praznih = 0;
        if (!redovi.isEmpty()) for (int i = redovi.getLast().rb() + 1; i < rad.dokument.blokovi().size(); i++) {
            if (!(rad.dokument.blokovi().get(i) instanceof Pasus p) || !p.prazan()) break;
            praznih++;
        }
        return Opis.stavka("prelom", naziv, 40, 0, praznih > 0 ? "Naslovna je odvojena praznim redovima (" + praznih + "), ne prelomom."
                : "Posle naslovne nema preloma strane.");
    }
}
