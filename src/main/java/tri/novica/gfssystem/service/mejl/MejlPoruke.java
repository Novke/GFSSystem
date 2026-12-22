package tri.novica.gfssystem.service.mejl;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.entity.push.VrstaStudentskogObavestenja;
import tri.novica.gfssystem.service.ispit.PorukaIspita;
import tri.novica.gfssystem.service.raspored.PromenaTermina;
import tri.novica.gfssystem.service.raspored.TerminOpis;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sastavlja mejlove aplikacije u zajedničkom izgledu ({@link MejlSablon}): kod za prijavu i dobrodošlica studentu,
 * obaveštenja nastavniku.
 * Logo je {@code <prvi https URL iz gfs.front.url>/assets/images/mejl-logo.png} (javna putanja fronta; bez https URL-a,
 * npr. lokalno, mejl je bez slike).
 */
@Component
public class MejlPoruke {

    /** Naslov mejla sa kodom: kratak i uvek isti, bez koda (kod u naslovu se vidi na zaključanom ekranu). */
    public static final String NASLOV_KODA = "Kod za prijavu u GFS";
    /** Naslov mejla dobrodošlice: konstantan, bez linka i imena. */
    public static final String NASLOV_DOBRODOSLICE = "Dobrodošlica u GFS";
    static final String LOGO = "assets/images/mejl-logo.png";
    private static final int MAX_IME = 40;
    private static final DateTimeFormatter DATUM = DateTimeFormatter.ofPattern("d. M. yyyy.");
    /** Kanonski indeks iz javne forme: šifra smera i broj ({@code GD30}). */
    private static final Pattern SMER_I_BROJ = Pattern.compile("^([A-Z]{1,4})([0-9]{1,3})$");

    private final String logoUrl;
    /** Adresa naloga studenta ({@code <prvi https URL iz gfs.front.url>/student}), ili null bez https URL-a. */
    private final String nalogUrl;
    /** Adresa fronta za linkove u mejlu: prvi https URL iz {@code gfs.front.url}, inače prvi unos; bez završne kose crte. */
    private final String baza;

    public MejlPoruke(@Value("${gfs.front.url:}") String frontUrl) {
        this.logoUrl = logo(frontUrl);
        String l = this.logoUrl;
        this.nalogUrl = l == null ? null : l.substring(0, l.length() - LOGO.length()) + "student";
        this.baza = baza(frontUrl);
    }

    /**
     * Link iz mejla dobrodošlice: {@code <baza>/student/dobrodoslica#<token>}. Token je u fragmentu, pa ne ide serveru pri
     * otvaranju stranice, ne ostaje u access logu i ne odlazi u {@code Referer}.
     */
    public String linkDobrodoslice(String token) {
        return baza + "/student/dobrodoslica#" + token;
    }

    /**
     * Mejl dobrodošlice (nastavnik ga šalje sa kartice studenta): pozdrav, predmeti grupe, dugme "Uđi u GFS" sa
     * jednokratnim linkom, rok, šta je u nalogu i kako se kasnije prijavljuje. {@code indeks} je kanonski indeks u obliku
     * javne forme ({@code GD30}) ili null, kad ga student ne može da upiše u formu (tada opšta rečenica); {@code predmeti}
     * su nazivi iz baze (bez rečenice o predmetu kad ih nema). Ništa što je student ukucao.
     */
    public MejlPoruka dobrodoslica(String za, String ime, String link, LocalDate vaziDo, String indeks, Integer godina,
                                   List<String> predmeti) {
        String i = ime(ime);
        List<String> uvod = List.of(
                "Nastavnik te je dodao u GFS, aplikaciju za nastavu na Građevinskom fakultetu Subotica" + zaPredmete(predmeti),
                "Pritisni dugme i odmah si prijavljen/a:");
        List<String> posle = List.of(
                "Link važi do " + DATUM.format(vaziDo) + " i radi samo jednom. Telefon ili računar na kom ga otvoriš ostaje "
                        + "prijavljen godinu dana.",
                "U GFS-u, pod Predmeti, su prezentacije sa časova, materijal za pripremu ispita i zadaci za vežbanje.",
                "Kasnije, ili sa drugog uređaja: otvori " + baza + "/student, " + kakoSeUpisuje(indeks, godina)
                        + ", pa upiši kod koji ti stigne na ovaj mejl.",
                "Na telefonu GFS možeš da dodaš na početni ekran, pa se otvara kao aplikacija.",
                "Ovaj mejl ti je poslao nastavnik iz aplikacije GFS.");
        MejlSablon.Sadrzaj s = new MejlSablon.Sadrzaj(i == null ? "Zdravo!" : "Zdravo, " + i + "!", uvod, null, posle,
                logoUrl, new MejlSablon.Dugme("Uđi u GFS", link));
        return new MejlPoruka(za, NASLOV_DOBRODOSLICE, MejlSablon.tekst(s), MejlSablon.html(s));
    }

    /** {@code , za predmet „X“.} / {@code , za predmete „X“, „Y“ i „Z“.} / {@code .} bez predmeta. */
    static String zaPredmete(List<String> predmeti) {
        List<String> p = predmeti == null ? List.of()
                : predmeti.stream().filter(n -> n != null && !n.isBlank()).map(n -> "„" + n.strip() + "“").toList();
        if (p.isEmpty()) {
            return ".";
        }
        if (p.size() == 1) {
            return ", za predmet " + p.getFirst() + ".";
        }
        return ", za predmete " + String.join(", ", p.subList(0, p.size() - 1)) + " i " + p.getLast() + ".";
    }

    /** Smer, broj i godina iz kanonskog indeksa ({@code GD30}, 2026); opšta rečenica kad indeksa ili godine nema. */
    static String kakoSeUpisuje(String indeks, Integer godina) {
        Matcher m = indeks == null ? null : SMER_I_BROJ.matcher(indeks);
        if (m == null || !m.matches() || godina == null) {
            return "upiši svoj broj indeksa i godinu upisa";
        }
        return "upiši smer " + m.group(1) + ", broj " + m.group(2) + " i godinu " + godina;
    }

    /**
     * Promena termina studentu (spec najave odsustva, odeljak 6): "Nema časa" ili "Čas se ipak održava". Predmet, datum i
     * vreme su iz baze, {@code napomena} je tekst nastavnika; ništa što je student ukucao. Naslov nosi predmet i datum.
     */
    public MejlPoruka terminStudentu(String za, String ime, PromenaTermina promena) {
        TerminOpis t = promena.termin();
        String i = ime(ime);
        boolean otkazan = promena.vrsta() == PromenaTermina.Vrsta.OTKAZAN;
        String naslov = (otkazan ? "Nema časa: " : "Čas se ipak održava: ") + t.predmet() + ", " + t.dan() + " "
                + t.datumKratko();
        List<String> uvod = new ArrayList<>();
        uvod.add(otkazan
                ? "Čas iz predmeta " + t.predmet() + " " + t.uDan() + " " + t.datumPun() + " (" + t.blok() + ") se ne održava."
                : "Čas iz predmeta " + t.predmet() + " " + t.uDan() + " " + t.datumPun() + " (" + t.blok()
                + ") se ipak održava, po rasporedu.");
        if (otkazan && promena.napomena() != null && !promena.napomena().isBlank()) {
            uvod.add("Napomena nastavnika: " + promena.napomena());
        }
        List<String> posle = new ArrayList<>();
        posle.add(nalogUrl == null ? "Naredne časove vidiš na svom nalogu u aplikaciji GFS."
                : "Naredne časove vidiš na svom nalogu: " + nalogUrl);
        posle.add("Ovaj mejl je stigao jer je čas u tvom rasporedu (grupa " + t.grupa() + ").");
        MejlSablon.Sadrzaj s = new MejlSablon.Sadrzaj(i == null ? "Zdravo!" : "Zdravo, " + i + "!", uvod, null, posle,
                logoUrl);
        return new MejlPoruka(za, naslov, MejlSablon.tekst(s), MejlSablon.html(s));
    }

    /**
     * Obaveštenje o ispitu studentu (spec zakazivanja ispita 4): naslov po vrsti sa datumom, u telu predmet, datum, njegova
     * smena i mesto (posle objave), testovi koje polaže i napomena nastavnika. Nikad grupa testa, tuđe ime ni poeni.
     */
    public MejlPoruka ispitStudentu(String za, String ime, PorukaIspita p) {
        String i = ime(ime);
        String naslov = p.naslov() + (p.datum() == null ? "" : ", " + PorukaIspita.dan(p.datum()));
        List<String> uvod = new ArrayList<>();
        uvod.add(switch (p.vrsta()) {
            case ISPIT_NAJAVA -> "Zakazan je ispit „" + p.naziv() + "“ iz predmeta " + p.predmet() + ".";
            case ISPIT_PROMENA -> "Promenjeni su podaci ispita „" + p.naziv() + "“ iz predmeta " + p.predmet() + ".";
            case ISPIT_SMENA -> vestOSmeni(p.vest()) + " je tvoja smena za ispit „" + p.naziv() + "“ iz predmeta "
                    + p.predmet() + ".";
            case ISPIT_OTKAZAN -> "Ispit „" + p.naziv() + "“ iz predmeta " + p.predmet() + " je otkazan.";
            default -> "Ispit „" + p.naziv() + "“ iz predmeta " + p.predmet() + ".";
        });
        uvod.add("Datum: " + (p.datum() == null ? "biće objavljen uskoro." : PorukaIspita.dan(p.datum()) + " "
                + p.datum().getYear() + "."));
        if (p.vreme() != null) uvod.add("Tvoja smena počinje u " + TerminOpis.hhmm(p.vreme()) + ".");
        if (p.mesto() != null && !p.mesto().isBlank()) uvod.add("Mesto: " + p.mesto() + ".");
        if (p.vrsta() != VrstaStudentskogObavestenja.ISPIT_OTKAZAN && p.testovi() != null && !p.testovi().isEmpty()) {
            uvod.add("Polažeš: " + String.join(", ", p.testovi()) + ".");
        }
        if (p.napomena() != null && !p.napomena().isBlank()) uvod.add("Napomena nastavnika: " + p.napomena());
        List<String> posle = new ArrayList<>();
        posle.add(nalogUrl == null ? "Ispite vidiš na svom nalogu u aplikaciji GFS."
                : "Ispite vidiš na svom nalogu: " + nalogUrl);
        posle.add("Ovaj mejl je stigao jer si na spisku za ovaj ispit ili možeš da se prijaviš.");
        MejlSablon.Sadrzaj s = new MejlSablon.Sadrzaj(i == null ? "Zdravo!" : "Zdravo, " + i + "!", uvod, null, posle,
                logoUrl);
        return new MejlPoruka(za, naslov, MejlSablon.tekst(s), MejlSablon.html(s));
    }

    private static String vestOSmeni(PorukaIspita.VestOSmeni vest) {
        return switch (vest) {
            case OBJAVLJENA -> "Objavljena";
            case ODREDJENA -> "Određena";
            case PROMENJENA -> "Promenjena";
        };
    }

    /** Naslov mejla sa fajlom (konstantan: ne nosi ime fajla ni predmet). */
    public static final String NASLOV_FAJLA = "Fajl sa časa";

    /**
     * "Pošalji mi na mejl" (fajlovi uz prezentaciju): konstantan naslov, u telu ime fajla, predmet i prezentacija iz baze,
     * potpis; nikad tekst koji je student ukucao. Fajl je u prilogu ({@code prilog}), sadržaj ne ulazi ni u log.
     */
    public MejlPoruka fajl(String za, String ime, String nazivFajla, String predmet, String prezentacija,
                           MejlPoruka.Prilog prilog) {
        String i = ime(ime);
        MejlSablon.Sadrzaj s = new MejlSablon.Sadrzaj(
                i == null ? "Zdravo!" : "Zdravo, " + i + "!",
                List.of("U prilogu je fajl „" + nazivFajla + "“ uz prezentaciju „" + prezentacija + "“ (predmet " + predmet + ")."),
                null,
                List.of("Ovaj mejl je stigao jer si u aplikaciji GFS izabrao/la „Pošalji mi na mejl“."),
                logoUrl);
        return new MejlPoruka(za, NASLOV_FAJLA, MejlSablon.tekst(s), MejlSablon.html(s), List.of(prilog));
    }

    /**
     * Kod za prijavu studenta. {@code ime} je ime studenta iz baze (samo za pozdrav, nikad u naslovu ni logu);
     * {@code odNastavnika} menja rečenicu o tome zašto je mejl stigao ("Pošalji kod" sa kartice studenta).
     */
    public MejlPoruka kod(String za, String ime, String kod, long minuta, boolean odNastavnika) {
        String i = ime(ime);
        MejlSablon.Sadrzaj s = new MejlSablon.Sadrzaj(
                i == null ? "Zdravo!" : "Zdravo, " + i + "!",
                List.of("Tvoj kod za prijavu u GFS je:"),
                kod,
                List.of(
                        "Kod važi " + minuta + " minuta i može se iskoristiti samo jednom. Upiši ga na stranici za prijavu, "
                                + "odmah posle broja indeksa i godine upisa.",
                        odNastavnika
                                ? "Ovaj kod ti je poslao nastavnik iz aplikacije GFS."
                                : "Ovaj mejl je stigao jer je na stranici za prijavu upisan tvoj broj indeksa.",
                        "Ako nisi ti tražio/la kod, zanemari ovu poruku: bez koda niko ne može da se prijavi kao ti."),
                logoUrl);
        return new MejlPoruka(za, NASLOV_KODA, MejlSablon.tekst(s), MejlSablon.html(s));
    }

    /**
     * Obaveštenje nastavniku: {@code telo} (čist tekst, pasusi odvojeni praznim redom) ostaje kakvo jeste, a HTML deo nosi
     * iste pasuse u zajedničkom izgledu.
     */
    public MejlPoruka nastavniku(String za, String naslov, String telo) {
        List<String> pasusi = new ArrayList<>();
        for (String p : telo.split("\\n\\s*\\n")) {
            if (!p.isBlank()) {
                pasusi.add(p.strip().replaceAll("\\s*\\n\\s*", " · "));
            }
        }
        MejlSablon.Sadrzaj s = new MejlSablon.Sadrzaj(null, pasusi, null, List.of(), logoUrl);
        return new MejlPoruka(za, naslov, telo, MejlSablon.html(s));
    }

    /** Prvo ime, bez kontrolnih i formatnih znakova, najviše {@value #MAX_IME} znakova; null kad ga nema. */
    static String ime(String ime) {
        if (ime == null) {
            return null;
        }
        String s = ime.replaceAll("[\\p{Cc}\\p{Cf}]", "").strip().replaceAll("\\s+", " ");
        if (s.isEmpty()) {
            return null;
        }
        return s.length() > MAX_IME ? s.substring(0, MAX_IME).strip() : s;
    }

    /** Prvi https URL iz {@code gfs.front.url}, inače prvi neprazan unos (lokalni razvoj), bez završne kose crte. */
    static String baza(String frontUrl) {
        if (frontUrl == null) {
            return "";
        }
        String prvi = null;
        for (String u : frontUrl.split(",")) {
            String s = bezKoseCrte(u.strip());
            if (s.isEmpty()) {
                continue;
            }
            if (s.startsWith("https://")) {
                return s;
            }
            if (prvi == null) {
                prvi = s;
            }
        }
        return prvi == null ? "" : prvi;
    }

    private static String bezKoseCrte(String s) {
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    static String logo(String frontUrl) {
        if (frontUrl == null) {
            return null;
        }
        for (String u : frontUrl.split(",")) {
            String s = u.strip();
            if (s.startsWith("https://")) {
                while (s.endsWith("/")) {
                    s = s.substring(0, s.length() - 1);
                }
                return s + "/" + LOGO;
            }
        }
        return null;
    }

    String logoUrl() {
        return logoUrl;
    }
}
