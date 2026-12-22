package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Blok;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Tabela;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Prazni pasusi i razmaci na početku pasusa u telu rada. Mana koje nije bilo u početnom fajlu se ne ocenjuje. */
final class ProveraCiscenja implements Provera {
    @Override
    public Map<String, Object> podrazumevani() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("najvisePraznih", 0);
        r.put("najviseUvlaka", 0);
        return r;
    }

    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        boolean prazni = prazni(u.osnovica()) > 0, uvlake = !uvlake(u.osnovica()).isEmpty();
        List<StavkaNalaza> r = new ArrayList<>();
        if (prazni || !uvlake) {
            int n = prazni(u.rad()), visak = n - (int) u.broj("najvisePraznih");
            r.add(Opis.stavka("prazniPasusi", "Nema praznih redova", 50, visak <= 0 ? 1 : visak <= 2 ? 0.5 : 0,
                    n == 0 ? "U radu nema praznih redova." : "Praznih redova u radu: " + n + " (navedeni su pasusi iza kojih stoje).", ispredPraznih(u.rad())));
        }
        if (uvlake || !prazni) {
            List<Pasus> lose = uvlake(u.rad());
            int visak = lose.size() - (int) u.broj("najviseUvlaka");
            r.add(Opis.stavka("razmaciNaPocetku", "Nema razmaka na početku pasusa", 50, visak <= 0 ? 1 : visak == 1 ? 0.5 : 0,
                    lose.isEmpty() ? "Nijedan pasus ne počinje razmakom." : "Pasusa koji počinju razmakom ili tabulatorom: " + lose.size() + ".", lose));
        }
        return r;
    }

    private static int prazni(Rad rad) {
        return (int) rad.dokument.pasusi().stream().filter(p -> suvisan(rad, p)).count();
    }

    private static boolean suvisan(Rad rad, Pasus p) {
        List<Blok> blokovi = rad.dokument.blokovi();
        // Word iza tabele na kraju dokumenta mora da ima pasus.
        boolean posleTabele = p.rb() == blokovi.size() - 1 && p.rb() > 0 && blokovi.get(p.rb() - 1) instanceof Tabela;
        return rad.uTelu(p) && p.prazan() && !posleTabele;
    }

    private static List<Pasus> ispredPraznih(Rad rad) {
        List<Pasus> r = new ArrayList<>();
        for (Pasus p : rad.dokument.pasusi()) {
            Pasus pre = suvisan(rad, p) ? rad.susedniPasus(p.rb(), -1) : null;
            if (pre != null) r.add(pre);
        }
        return r;
    }

    private static List<Pasus> uvlake(Rad rad) {
        return rad.pasusiTeksta.stream().filter(p -> " \t\u00A0\u2002\u2003".indexOf(p.tekst().charAt(0)) >= 0).toList();
    }
}
