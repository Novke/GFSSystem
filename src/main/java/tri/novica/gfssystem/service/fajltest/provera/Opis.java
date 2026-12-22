package tri.novica.gfssystem.service.fajltest.provera;

import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument.Pasus;
import tri.novica.gfssystem.service.fajltest.docx.Tekst;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

/** Pragovi i rečenice koje provere dele (spec 6.3, 6.4): brojevi sa zarezom, „12 pt”, najviše tri kratka primera. */
final class Opis {
    private static final int PRIMER = 60;

    private Opis() {}

    static StavkaNalaza stavka(String kljuc, String naziv, int tezina, double udeo, String nadjeno, Collection<Pasus> primeri) {
        return new StavkaNalaza(kljuc, naziv, tezina, Math.round(udeo * 1000) / 1000.0, nadjeno,
                primeri.stream().map(p -> pocetak(p.tekst())).filter(s -> !s.isEmpty()).distinct().limit(3).toList());
    }

    static StavkaNalaza stavka(String kljuc, String naziv, int tezina, double udeo, String nadjeno) {
        return stavka(kljuc, naziv, tezina, udeo, nadjeno, List.of());
    }

    static String pocetak(String tekst) {
        String s = Tekst.sabijen(tekst);
        if (s.length() <= PRIMER) return s;
        int kraj = Character.isHighSurrogate(s.charAt(PRIMER - 2)) ? PRIMER - 2 : PRIMER - 1;
        return s.substring(0, kraj).stripTrailing() + "…";
    }

    /** Udeo teksta: ≥ 90 % je ceo, ≥ 50 % polovičan. */
    static double pragTeksta(double udeo) {
        return udeo >= 0.9 ? 1 : udeo >= 0.5 ? 0.5 : 0;
    }

    /** Udeo pojedinačnih stvari: sve, bar polovina, manje. */
    static double svePolaNista(long dobrih, long ukupno) {
        return ukupno == 0 || dobrih == 0 ? 0 : dobrih == ukupno ? 1 : 2 * dobrih >= ukupno ? 0.5 : 0;
    }

    static String broj(double x, int decimala) {
        return BigDecimal.valueOf(x).setScale(decimala, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
    }

    /** Bez suvišnih nula: 1,5; 12; 1,15. */
    static String kratko(double x) {
        String s = BigDecimal.valueOf(x).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        return s.replace('.', ',');
    }

    static String procenat(double udeo) {
        // 99,6 % ne sme da piše kao 100 kad nešto fali, ni 0,3 % kao 0.
        long p = Math.round(udeo * 100);
        if (udeo < 1 && p == 100) p = 99;
        if (udeo > 0 && p == 0) p = 1;
        return p + " %";
    }

    static String nabroj(Collection<String> s) {
        return s.stream().distinct().collect(Collectors.joining(", "));
    }

    static String navodnik(String s) {
        return "„" + pocetak(s) + "”";
    }
}
