package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Blok;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Tabela;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Prazni pasusi i razmaci na početku pasusa u telu rada: udeo je deo onoga što je u početnom fajlu trebalo očistiti. Mana koje u početnom
 * fajlu nije bilo ne ocenjuje se; kad nije bilo nijedne, važe stalni pragovi.
 */
final class ProveraCiscenja implements Provera {
    @Override
    public Map<String, Object> podrazumevani() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("najvisePraznih", 0);
        r.put("najviseUvlaka", 0);
        return r;
    }

    @Override
    public List<String> kljucevi() {
        return List.of("prazniPasusi", "razmaciNaPocetku");
    }

    @Override
    public List<StavkaNalaza> proveri(Ulaz u) {
        int praznihPre = prazni(u.osnovica()), uvlakaPre = uvlake(u.osnovica()).size();
        boolean prazni = praznihPre > 0, uvlake = uvlakaPre > 0;
        List<StavkaNalaza> r = new ArrayList<>();
        if (prazni || !uvlake) {
            int n = prazni(u.rad()), dozvoljeno = (int) u.broj("najvisePraznih");
            r.add(Opis.stavka("prazniPasusi", "Nema praznih redova", 50, ocisceno(n - dozvoljeno, praznihPre - dozvoljeno, 2),
                    n == 0 ? "U radu nema praznih redova." : "Praznih redova u radu: " + n + preBilo(praznihPre) + ". Navedeni su pasusi iza kojih stoje.", ispredPraznih(u.rad())));
        }
        if (uvlake || !prazni) {
            List<Pasus> lose = uvlake(u.rad());
            int dozvoljeno = (int) u.broj("najviseUvlaka");
            r.add(Opis.stavka("razmaciNaPocetku", "Nema razmaka na početku pasusa", 50, ocisceno(lose.size() - dozvoljeno, uvlakaPre - dozvoljeno, 1),
                    lose.isEmpty() ? "Nijedan pasus ne počinje razmakom." : "Pasusa koji počinju razmakom ili tabulatorom: " + lose.size() + preBilo(uvlakaPre) + ".", lose));
        }
        return r;
    }

    /** @param pola kad u početnom fajlu te mane nije bilo: najviše ovoliko novih nosi pola */
    private static double ocisceno(int visak, int pre, int pola) {
        return visak <= 0 ? 1 : pre > 0 ? Math.max(0, 1 - (double) visak / pre) : visak <= pola ? 0.5 : 0;
    }

    private static String preBilo(int pre) {
        return pre > 0 ? ", a u početnom fajlu ih je bilo " + pre : "";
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
