package tri.novica.gfssystem.service.push;

import tri.novica.gfssystem.entity.prijava.VrstaObavestenja;
import tri.novica.gfssystem.service.ispit.PorukaIspita;
import tri.novica.gfssystem.service.raspored.PromenaTermina;
import tri.novica.gfssystem.service.raspored.TerminOpis;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

/**
 * Tekstovi push poruka i stavki zvona (spec aplikacije 6.1-6.6). Sastavljaju se <b>samo</b> iz podataka iz baze koje je
 * upisao nastavnik (predmet, grupa, vreme, napomena otkazivanja) i iz brojeva; nikad ocena, ime studenta, razlog odsustva
 * ni tekst koji je student ukucao, jer se poruka vidi na zaključanom ekranu.
 */
public final class PushTekstovi {

    /** Najviše znakova napomene nastavnika u poruci o otkazanom času. */
    static final int MAX_NAPOMENA = 120;
    static final int MAX_NASLOV = 120;
    static final int MAX_TEKST = 400;
    /** Najviše znakova pitanja ankete u naslovu push-a (spec brze ankete 7). */
    static final int MAX_PITANJE_ANKETE = 60;
    private static final String[] DANI = {"pon", "uto", "sre", "čet", "pet", "sub", "ned"};

    private PushTekstovi() {}

    /** {@code čet 30.10.} */
    public static String danIDatum(LocalDate d) {
        return DANI[d.getDayOfWeek().getValue() - 1] + " " + d.getDayOfMonth() + "." + d.getMonthValue() + ".";
    }

    /** {@code Osnove računarstva, čet 30.10. u 10:15.} */
    static String termin(TerminOpis t) {
        return t.predmet() + ", " + danIDatum(t.datum()) + " u " + TerminOpis.hhmm(t.pocetak()) + ".";
    }

    /** Otkazan čas ili "ipak se održava" (6.2): putanja {@code student} (Početna), oznaka po terminu (vraćanje zamenjuje otkazivanje). */
    public static PushPoruka promena(PromenaTermina p) {
        TerminOpis t = p.termin();
        String oznaka = "cas-" + t.stavkaId() + "-" + t.datum();
        if (p.vrsta() == PromenaTermina.Vrsta.OTKAZAN) {
            String tekst = termin(t);
            if (p.napomena() != null && !p.napomena().isBlank()) {
                tekst += " " + skrati(p.napomena().strip(), MAX_NAPOMENA);
            }
            return poruka("Čas je otkazan", tekst, "student", oznaka);
        }
        return poruka("Čas se ipak održava", termin(t), "student", oznaka);
    }

    /** Jedan sutrašnji termin u podsetniku. */
    public record SutrasnjiTermin(LocalTime pocetak, String predmet) {
    }

    /** Podsetnik dan pre časa (6.1): svi sutrašnji termini, bez odsustva i bez roka. */
    public static PushPoruka podsetnik(LocalDate sutra, List<SutrasnjiTermin> termini) {
        return podsetnik(sutra, List.of(), termini);
    }

    /** Sutrašnji ispit studenta sa objavljenom smenom: vreme smene, naziv ispita i mesto. */
    public record SutrasnjiIspit(LocalTime pocetak, String naziv, String mesto) {
    }

    /**
     * Podsetnik dan pre (6.1, zakazivanje ispita 4): ispiti prvi ({@code Sutra u 10:10: 1. kolokvijum, učionica 12.}), pa
     * časovi. Bez ispita isti tekst kao ranije.
     */
    public static PushPoruka podsetnik(LocalDate sutra, List<SutrasnjiIspit> ispiti, List<SutrasnjiTermin> termini) {
        StringBuilder b = new StringBuilder();
        for (SutrasnjiIspit i : ispiti) {
            if (!b.isEmpty()) b.append(" · ");
            b.append(b.isEmpty() ? "Sutra u " : "u ").append(TerminOpis.hhmm(i.pocetak())).append(": ").append(i.naziv());
            if (i.mesto() != null && !i.mesto().isBlank()) b.append(", ").append(i.mesto());
        }
        for (SutrasnjiTermin t : termini) {
            if (!b.isEmpty()) b.append(" · ");
            b.append(TerminOpis.hhmm(t.pocetak())).append(' ').append(t.predmet());
        }
        String kraj = ispiti.isEmpty() ? " Vidimo se!" : " Srećno!";
        String spisak = skrati(b.toString(), MAX_TEKST - kraj.length() - 1);
        String naslov = !ispiti.isEmpty() ? (ispiti.size() == 1 ? "Sutra imaš ispit" : "Sutra imaš ispite")
                : termini.size() == 1 ? "Sutra imaš čas" : "Sutra imaš časove";
        return poruka(naslov, spisak + "." + kraj, ispiti.isEmpty() ? "student/cas" : "student", "podsetnik-" + sutra);
    }

    /** Ocene objavljene ili ažurirane (6.3), bez broja. */
    public static PushPoruka ocene(Long predmetId, String predmet, boolean ponovo) {
        return poruka(ponovo ? "Ocene su ažurirane" : "Ocene su objavljene", predmet + ": pogledaj predlog ocene.",
                "student/predmet/" + predmetId, "ocene-" + predmetId);
    }

    /**
     * Zbirno posle časa (6.4): {@code prezentacija} = broj prezentacija sa novim slajdovima, {@code tipova} = broj novih tipova
     * za vežbanje; {@code predmetId} vodi na stranicu predmeta kad je predmet jedan, inače {@code null} (nalog).
     */
    public static PushPoruka posleCasa(LocalDate datum, int prezentacija, int tipova, Long predmetId) {
        String tekst;
        if (prezentacija > 0 && tipova > 0) {
            tekst = prezentacije(prezentacija) + " i " + tipova(tipova) + " za vežbanje.";
        } else if (prezentacija > 0) {
            tekst = prezentacije(prezentacija) + ".";
        } else {
            tekst = tipova == 1 ? "Dostupan je 1 nov tip za vežbanje."
                    : (paukal(tipova) ? "Dostupna su " : "Dostupno je ") + tipova(tipova) + " za vežbanje.";
        }
        return poruka("Posle današnjeg časa", tekst, predmetId == null ? "student" : "student/predmet/" + predmetId,
                "posle-casa-" + datum);
    }

    private static String prezentacije(int n) {
        return n == 1 ? "Prezentacija je dostupna za ponavljanje" : "Prezentacije su dostupne za ponavljanje";
    }

    /** {@code 1 nov tip}, {@code 2 nova tipa}, {@code 5 novih tipova}, {@code 21 nov tip}. */
    static String tipova(int n) {
        int d = n % 10;
        int s = n % 100;
        String rec = d == 1 && s != 11 ? "nov tip" : paukal(n) ? "nova tipa" : "novih tipova";
        return n + " " + rec;
    }

    private static boolean paukal(int n) {
        int d = n % 10;
        int s = n % 100;
        return d >= 2 && d <= 4 && (s < 12 || s > 14);
    }

    /** Push nastavniku (6.6): bez imena studenta i bez razloga. */
    public static PushPoruka nastavniku(VrstaObavestenja vrsta, TerminOpis termin, long broj, int prag) {
        return switch (vrsta) {
            case MNOGO_NAJAVA -> poruka(TerminOpis.studenata(broj) + " neće doći",
                    termin.predmet() + ", " + termin.grupa() + ", " + danIDatum(termin.datum()) + " u "
                            + TerminOpis.hhmm(termin.pocetak()) + " (prag " + prag + ").",
                    "raspored/termini?od=" + termin.datum(), "mnogo-najava-" + termin.stavkaId() + "-" + termin.datum());
            case NE_STIZE_KOD -> poruka("Studentu ne stiže kod", "Otvori obaveštenja.", "?obavestenja=otvori",
                    "ne-stize-kod");
            case PREVISE_KODOVA -> poruka("Previše zahteva za kod", "Otvori obaveštenja.", "?obavestenja=otvori",
                    "previse-kodova");
            case ULAZ_VAN_SMENE -> ulazVanSmene(null, null);
        };
    }

    /**
     * Zahtev za ulaz van smene (spec zakazivanja ispita 6, dopuna ugovora 7): bez imena i indeksa studenta (vide se samo u zvonu i
     * konzoli), putanja na ispit; ista oznaka za sve zahteve ispita (nov zamenjuje stari na telefonu).
     */
    public static PushPoruka ulazVanSmene(String ispit, Long ispitId) {
        return poruka("Zahtev za ulaz", "Student čeka odobrenje" + (ispit == null ? "." : ": " + ispit),
                ispitId == null ? "ispiti" : "ispiti/" + ispitId, ispitId == null ? "ulaz-van-smene" : "ulaz-van-smene-" + ispitId);
    }

    /**
     * Obaveštenje o ispitu (spec zakazivanja ispita 4): naslov po vrsti, tekst predmet, datum, vreme i mesto smene; putanja
     * Početna (kartica „Ispiti”), oznaka po ispitu (nova vest o istom ispitu zamenjuje staru na telefonu). Nikad grupa testa,
     * tuđe ime ni poeni.
     */
    public static PushPoruka ispit(PorukaIspita p) {
        return poruka(p.naslov(), p.predmet() + ", " + p.kad() + ".", "student", "ispit-" + p.ispitId());
    }

    /**
     * Anketa na času (spec brze ankete 7, {@code ANKETA_CAS}): naslov je Novicino pitanje skraćeno na
     * {@value #MAX_PITANJE_ANKETE} znakova, putanja tab Čas, ista oznaka za sve ankete na času (nova zamenjuje staru na
     * telefonu). Nikad imena ni brojevi glasova.
     */
    public static PushPoruka anketaNaCasu(String pitanje) {
        return poruka(naslovAnkete(pitanje), "Dodirni i glasaj.", "student/cas", "anketa-cas");
    }

    /** Anketa za grupu ({@code ANKETA}): rok u tekstu ({@code Glasaj do čet 30.10. u 20:00.}), putanja Početna, oznaka po anketi. */
    public static PushPoruka anketaGrupe(long anketaId, String pitanje, LocalDateTime rok) {
        return poruka(naslovAnkete(pitanje), "Glasaj do " + danIDatum(rok.toLocalDate()) + " u "
                + TerminOpis.hhmm(rok.toLocalTime()) + ".", "student/pocetna", "anketa-" + anketaId);
    }

    private static String naslovAnkete(String pitanje) {
        String p = pitanje == null ? "" : pitanje.strip().replaceAll("\\s+", " ");
        return "Anketa: " + skrati(p, MAX_PITANJE_ANKETE);
    }

    /**
     * Probno obaveštenje (ugovor API-ja): studentu putanja {@code student} i vrsta {@code PROBA} (service worker beleži dodir
     * kao {@code OBAVESTENJE_DODIR} sa detaljem {@code proba}, pa se proba telefona posle izdanja vidi u dnevniku), nastavniku
     * prazna putanja (kontrolna tabla) i bez vrste (dodir van naloga se ne beleži), JSON kao ranije.
     */
    public static PushPoruka proba(boolean student) {
        return new PushPoruka("GFS radi", "Obaveštenja na ovom uređaju su uključena.", student ? "student" : "", "proba",
                student ? VRSTA_PROBA : null);
    }

    /** Vrsta probnog obaveštenja studentu; nije red zvona ({@code VrstaStudentskogObavestenja}), samo oznaka za dodir. */
    static final String VRSTA_PROBA = "PROBA";

    private static PushPoruka poruka(String naslov, String tekst, String putanja, String oznaka) {
        return new PushPoruka(skrati(naslov, MAX_NASLOV), skrati(tekst, MAX_TEKST), putanja, oznaka, null);
    }

    /** Najviše {@code max} znakova (code point-a), sa {@code …} na kraju kad je skraćeno. */
    static String skrati(String s, int max) {
        if (s.codePointCount(0, s.length()) <= max) {
            return s;
        }
        int kraj = s.offsetByCodePoints(0, max - 1);
        return s.substring(0, kraj).stripTrailing() + "…";
    }
}
