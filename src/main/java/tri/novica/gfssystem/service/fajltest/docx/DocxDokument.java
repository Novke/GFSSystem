package tri.novica.gfssystem.service.fajltest.docx;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Ono što provere vide od {@code .docx} fajla, sa već izračunatim važećim oblikovanjem (spec 5.2). Nepromenljiv; pravi ga
 * {@link DocxCitac}. {@code blokovi} su pasusi i tabele tela redom, a {@code Blok.rb} je indeks u toj listi.
 *
 * @param osnovnaVelicina veličina podrazumevanog stila pasusa, u polutačkama
 * @param pecati          sve oznake pečata nađene u fajlu, sa sva tri mesta
 */
public record DocxDokument(List<Blok> blokovi, List<Sekcija> sekcije, List<Polje> polja, int osnovnaVelicina, Set<String> pecati) {

    public sealed interface Blok permits Pasus, Tabela {
        int rb();
        int sekcija();
    }

    /**
     * Pasus tela (i pasus u ćeliji, unutar {@link Tabela}).
     *
     * @param stil            ime stila malim slovima ({@code heading 1}, {@code caption}), nikad {@code styleId}
     * @param naslovniNivo    1–9 kad je stil (ili predak) {@code heading N}; {@code null} inače
     * @param nivoBezStila    naslovni nivo samo iz {@code outlineLvl}, bez naslovnog stila
     * @param prored          {@code w:spacing@w:line}
     * @param prelomPre       prelom strane pre teksta ({@code pageBreakBefore} ili prelom na početku pasusa)
     * @param prelomPosle     prelom strane posle sadržaja pasusa (u praznom pasusu: samo prelom)
     * @param prikazanBroj    broj iz automatskog numerisanja kako ga Word crta ({@code 2.1}); {@code null} bez broja
     * @param uListi          automatska lista, sa brojevima ili tačkicama (tačkica nema {@code prikazanBroj})
     * @param uRezultatuPolja tekst pasusa je rezultat sadržaja ili spiska slika ({@code TOC})
     * @param natpisOznaka    oznaka iz polja {@code SEQ} ({@code Slika}); {@code null} kad polja nema
     * @param imaDrugo        formula, objekat, okvir za tekst ili polje: pasus nije prazan i kad nema teksta
     */
    public record Pasus(int rb, int sekcija, boolean uTabeli, String tekst, String stil, Integer naslovniNivo, Integer nivoBezStila,
                        String poravnanje, Integer prored, String vrstaProreda, boolean prelomPre, boolean prelomPosle,
                        boolean krajSekcije, String prikazanBroj, boolean uListi, boolean uRezultatuPolja, String natpisOznaka, boolean imaDrugo,
                        List<Run> runovi, List<Slika> slike) implements Blok {
        public boolean imaTekst() {
            return !Tekst.prazan(tekst);
        }

        /** Bez teksta, slike, polja i preloma, i ne nosi kraj sekcije (spec 5.3). */
        public boolean prazan() {
            return !imaTekst() && slike.isEmpty() && !imaDrugo && natpisOznaka == null && !prelomPre && !prelomPosle && !krajSekcije;
        }

        public boolean centriran() {
            return "center".equals(poravnanje);
        }
    }

    /** Komad teksta sa važećim oblikovanjem; {@code velicina} u polutačkama, {@code boja} je {@code auto}, {@code RRGGBB} ili {@code tema:<ime>}. */
    public record Run(String tekst, String ascii, String hAnsi, int velicina, boolean podebljan, boolean velikaSlova, String boja) {}

    /**
     * @param odnos         cx/cy na strani
     * @param prirodniOdnos već uz isecanje, {@code null} bez poznatih mera slike
     * @param sirina        širina na strani u dvadesetinama tačke ({@code null} = nepoznata)
     */
    public record Slika(boolean uRedu, double odnos, Double prirodniOdnos, Integer sirina) {}

    /**
     * @param sirina       širina u dvadesetinama tačke ({@code null} = nepoznata)
     * @param sirinaTeksta širina teksta strane u toj sekciji
     * @param zaglavlje    pasusi prvog reda; podebljanje iz stila tabele je već u runovima
     */
    public record Tabela(int rb, int sekcija, String poravnanje, Integer sirina, Integer sirinaTeksta, List<Pasus> zaglavlje) implements Blok {}

    /** Mere u dvadesetinama tačke. {@code imaBrojStrane}: važeće zaglavlje ili podnožje (i nasleđeno) sadrži polje {@code PAGE}. */
    public record Sekcija(Integer sirina, Integer gore, Integer desno, Integer dole, Integer levo, Integer pocetniBroj,
                          boolean novaStrana, boolean imaBrojStrane) {
        /** Širina teksta strane, {@code null} kad mere nisu poznate. */
        public Integer sirinaTeksta() {
            return sirina == null || levo == null || desno == null ? null : sirina - levo - desno;
        }
    }

    /** Polje tela; {@code pocetak} i {@code kraj} su {@code Blok.rb}, {@code stavke} tekst rezultata po pasusu. */
    public record Polje(String instrukcija, int pocetak, int kraj, List<String> stavke) {
        /** Prva reč instrukcije: {@code PAGE} nije {@code PAGEREF}. */
        public String rec() {
            return DocxCitac.prvaRec(instrukcija);
        }

        /** Sadržaj: {@code TOC} bez prekidača {@code \c}. */
        public boolean sadrzaj() {
            return rec().equals("TOC") && !spisak();
        }

        /** Spisak slika: {@code TOC \c "Slika"}. */
        public boolean spisak() {
            return rec().equals("TOC") && instrukcija.toLowerCase(Locale.ROOT).contains("\\c");
        }
    }

    public List<Pasus> pasusi() {
        return blokovi.stream().filter(Pasus.class::isInstance).map(Pasus.class::cast).toList();
    }

    public List<Tabela> tabele() {
        return blokovi.stream().filter(Tabela.class::isInstance).map(Tabela.class::cast).toList();
    }
}
