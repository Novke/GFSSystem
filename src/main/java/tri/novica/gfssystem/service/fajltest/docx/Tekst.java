package tri.novica.gfssystem.service.fajltest.docx;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Poređenje teksta dokumenta sa sidrima (spec 5.3). */
public final class Tekst {
    private static final Pattern BELINE = Pattern.compile("[\\s\\u00A0\\u2000-\\u200B\\u202F\\u3000\\uFEFF]+");
    private static final Pattern RUCNI_BROJ = Pattern.compile("^\\d+(\\.\\d+)*[.)]?\\s+");
    private static final Pattern KRAJ = Pattern.compile("[\\p{Punct}…–—]+$");
    private static final Pattern RUCNI_NATPIS = Pattern.compile("^(slika|tabela|figure|table)\\s*\\d.*");

    private Tekst() {}

    public static boolean prazan(String s) {
        return s == null || BELINE.matcher(s).replaceAll("").isEmpty();
    }

    /** NFC, sabijene beline, bez belina na krajevima. */
    public static String sabijen(String s) {
        return BELINE.matcher(Normalizer.normalize(s, Normalizer.Form.NFC)).replaceAll(" ").strip();
    }

    /** Za poređenje: mala slova, bez vodećeg ručnog broja i završne interpunkcije. */
    public static String uporedno(String s) {
        String r = sabijen(s).toLowerCase(Locale.ROOT);
        r = RUCNI_BROJ.matcher(r).replaceFirst("");
        return KRAJ.matcher(r).replaceFirst("").strip();
    }

    public static boolean pocinjeBrojem(String s) {
        return RUCNI_BROJ.matcher(sabijen(s)).find();
    }

    /** „Slika 2 - …” po tekstu; da li uz to ima polje {@code SEQ} gleda pozivalac. */
    public static boolean rucniNatpis(String s) {
        return RUCNI_NATPIS.matcher(sabijen(s).toLowerCase(Locale.ROOT)).matches();
    }

    /** Jednako ili Levenštajnovo rastojanje ≤ max(1, 15 % dužine sidra). */
    public static boolean slicno(String tekst, String sidro, boolean pocinje) {
        String a = uporedno(tekst), b = uporedno(sidro);
        if (b.isEmpty()) return false;
        if (pocinje) {
            if (a.startsWith(b)) return true;
            a = a.substring(0, Math.min(a.length(), b.length()));
        }
        int dozvoljeno = Math.max(1, (int) Math.floor(b.length() * 0.15));
        return !a.isEmpty() && Math.abs(a.length() - b.length()) <= dozvoljeno && rastojanje(a, b) <= dozvoljeno;
    }

    private static int rastojanje(String a, String b) {
        int[] red = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) red[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int dijagonala = red[0];
            red[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int novo = Math.min(Math.min(red[j], red[j - 1]) + 1, dijagonala + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                dijagonala = red[j];
                red[j] = novo;
            }
        }
        return red[b.length()];
    }
}
