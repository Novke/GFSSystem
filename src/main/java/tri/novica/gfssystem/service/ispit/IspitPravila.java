package tri.novica.gfssystem.service.ispit;

import org.springframework.http.HttpStatus;
import tri.novica.gfssystem.dto.ispit.SacuvajIspitCmd;
import tri.novica.gfssystem.dto.ispit.StanjeIspita;
import tri.novica.gfssystem.dto.test.online.StanjeOnline;
import tri.novica.gfssystem.entity.ispit.Ispit;
import tri.novica.gfssystem.exceptions.SystemException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Čista pravila zakazivanja ispita (plan 1.2): provera komande, stanje ispita, nasumično ravnomerno raspoređivanje po smenama,
 * trenutna smena i opis napravljenog testa. Bez baze; poruke su ugovor sa frontom.
 */
public final class IspitPravila {

    public static final String NIJE_PRONADJENO = "Nije pronađeno.";
    public static final String GRUPA_PREDMET_POSLE_NAJAVE = "Grupa i predmet se ne menjaju posle najave.";
    public static final String NAJAVLJEN_SE_NE_BRISE = "Najavljen ispit se ne briše; otkaži ga.";
    public static final String VEC_NAJAVLJEN = "Ispit je već najavljen.";
    public static final String TESTOVI_POCELI = "Testovi su već počeli; datum se ne menja.";
    public static final String TESTOVI_PRIPREMLJENI = "Testovi su već pripremljeni.";
    public static final String RASPORED_OBJAVLJEN = "Raspored je već objavljen; premeštaj ručno.";
    public static final String NEMA_DATUM = "Ispit nema datum.";
    public static final String ZAHTEV_RESEN = "Zahtev je već rešen.";
    public static final String PRIJAVA_ZATVORENA = "Prijava je zatvorena.";
    public static final String IZABERI_TEST = "Izaberi bar jedan test.";
    public static final String SMENA_IMA_STUDENTE = "Smena ima studente; prvo ih premesti.";
    // poruke koje ugovor ne navodi (odstupanja u planu)
    public static final String OTKAZAN = "Ispit je otkazan.";
    public static final String NIJE_NAJAVLJEN = "Ispit nije najavljen.";
    public static final String POCELI_NE_OTKAZUJE = "Testovi su već počeli; ispit se ne otkazuje.";
    public static final String PRIJAVA_POSLE_NAJAVE = "Prijava se ne uključuje ni isključuje posle najave.";
    public static final String VEC_NA_SPISKU = "Student je već na spisku.";
    public static final String NIJE_NA_SPISKU = "Student nije na spisku.";
    public static final String DODAO_NASTAVNIK = "Na spisak te je dodao nastavnik; javi se njemu.";
    public static final String NE_SME = "Student ne sme na ovaj ispit (nije u grupi ispita ni u starijoj generaciji).";
    public static final String RASPORED_VEC_OBJAVLJEN = "Raspored je već objavljen.";
    public static final String ULAZ_ZATVOREN = "Ulaz u smenu je zatvoren.";
    public static final String POLAZU_SAMO_TAJ_TEST = "Neki studenti polažu samo taj test; prvo im promeni testove.";
    public static final String NEMA_TESTOVA_SMENE = "Smena nema testova u pripremi.";

    static final int MAX_NAZIV = 80;
    static final int MAX_MESTO = 80;
    static final int MAX_NAPOMENA = 500;
    static final int MAX_TESTOVA = 4;
    static final int MAX_SMENA = 6;
    static final int MAX_KAPACITET = 300;
    private static final Pattern VREME = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");

    private IspitPravila() {}

    /** Komanda posle čišćenja teksta (strip, prazno = {@code null}); polja koja ne zavise od baze su proverena. */
    public record Cista(Long predmetId, Long grupaId, String naziv, LocalDate datum, String mesto, String napomena,
                        boolean prijava, LocalDateTime rokPrijave, List<TestCist> testovi, List<SmenaCista> smene) {}

    public record TestCist(Long id, Long tipTestaId, Long sablonId, Integer trajanjeMin) {}

    public record SmenaCista(Long id, LocalTime pocetak, Integer kapacitet, String mesto) {}

    /** Provera komande bez baze (plan 1.2): dužine u code point-ima, broj testova i smena, vremena, kapacitet, rok prijave. */
    public static Cista proveri(SacuvajIspitCmd cmd) {
        if (cmd == null) throw bad("Neispravan zahtev.");
        if (cmd.predmetId() == null) throw bad("Predmet je obavezan.");
        if (cmd.grupaId() == null) throw bad("Grupa je obavezna.");
        String naziv = tekst(cmd.naziv());
        if (naziv == null || duzina(naziv) > MAX_NAZIV) throw bad("Naziv ispita je obavezan (do 80 znakova).");
        String mesto = tekst(cmd.mesto());
        if (mesto != null && duzina(mesto) > MAX_MESTO) throw bad("Mesto ima najviše 80 znakova.");
        String napomena = tekst(cmd.napomena());
        if (napomena != null && duzina(napomena) > MAX_NAPOMENA) throw bad("Napomena ima najviše 500 znakova.");
        if (cmd.datum() != null && (cmd.datum().getYear() < 2000 || cmd.datum().getYear() > 2100)) {
            throw bad("Datum ispita mora biti između 2000. i 2100. godine.");
        }
        boolean prijava = Boolean.TRUE.equals(cmd.prijava());
        if (prijava && cmd.rokPrijave() == null) throw bad("Rok prijave je obavezan uz prijavu.");
        if (!prijava && cmd.rokPrijave() != null) throw bad("Rok prijave ide samo uz prijavu.");
        if (cmd.rokPrijave() != null && (cmd.rokPrijave().getYear() < 2000 || cmd.rokPrijave().getYear() > 2100)) {
            throw bad("Rok prijave mora biti između 2000. i 2100. godine.");
        }
        List<SacuvajIspitCmd.TestIspitaCmd> t = cmd.testovi() == null ? List.of() : cmd.testovi();
        if (t.isEmpty() || t.size() > MAX_TESTOVA || t.stream().anyMatch(Objects::isNull)) throw bad("Ispit ima od 1 do 4 testa.");
        List<TestCist> testovi = new ArrayList<>();
        Set<Long> idTestova = new HashSet<>();
        for (SacuvajIspitCmd.TestIspitaCmd x : t) {
            if (x.tipTestaId() == null) throw bad("Tip testa je obavezan.");
            if (x.trajanjeMin() != null && (x.trajanjeMin() < 5 || x.trajanjeMin() > 300)) {
                throw bad("Trajanje testa mora biti od 5 do 300 minuta.");
            }
            if (x.id() != null && !idTestova.add(x.id())) throw bad("Test ispita se ponavlja.");
            testovi.add(new TestCist(x.id(), x.tipTestaId(), x.sablonId(), x.trajanjeMin()));
        }
        List<SacuvajIspitCmd.SmenaIspitaCmd> s = cmd.smene() == null ? List.of() : cmd.smene();
        if (s.isEmpty() || s.size() > MAX_SMENA || s.stream().anyMatch(Objects::isNull)) throw bad("Ispit ima od 1 do 6 smena.");
        List<SmenaCista> smene = new ArrayList<>();
        Set<LocalTime> vremena = new HashSet<>();
        Set<Long> idSmena = new HashSet<>();
        for (SacuvajIspitCmd.SmenaIspitaCmd x : s) {
            LocalTime p = vreme(x.pocetak());
            if (!vremena.add(p)) throw bad("Dve smene ne mogu početi u isto vreme.");
            if (x.kapacitet() != null && (x.kapacitet() < 1 || x.kapacitet() > MAX_KAPACITET)) {
                throw bad("Kapacitet smene mora biti od 1 do 300.");
            }
            String m = tekst(x.mesto());
            if (m != null && duzina(m) > MAX_MESTO) throw bad("Mesto smene ima najviše 80 znakova.");
            if (x.id() != null && !idSmena.add(x.id())) throw bad("Smena se ponavlja.");
            smene.add(new SmenaCista(x.id(), p, x.kapacitet(), m));
        }
        // smene redom po vremenu (rb 1..n)
        smene.sort(Comparator.comparing(SmenaCista::pocetak));
        return new Cista(cmd.predmetId(), cmd.grupaId(), naziv, cmd.datum(), mesto, napomena, prijava,
                prijava ? cmd.rokPrijave() : null, testovi, smene);
    }

    /** {@code "HH:mm"} u vreme; drugi oblik je 400. */
    public static LocalTime vreme(String hhmm) {
        if (hhmm == null || !VREME.matcher(hhmm).matches()) throw bad("Vreme smene mora biti u obliku HH:mm.");
        return LocalTime.of(Integer.parseInt(hhmm.substring(0, 2)), Integer.parseInt(hhmm.substring(3)));
    }

    public static String hhmm(LocalTime t) {
        return t == null ? null : String.format("%02d:%02d", t.getHour(), t.getMinute());
    }

    /** Opis napravljenog testa u DTO-ima ispita: „<tip testa> · smena <rb> (<pocetak>)”. */
    public static String opisTesta(String tip, int rb, LocalTime pocetak) {
        return tip + " · smena " + rb + " (" + hhmm(pocetak) + ")";
    }

    /**
     * Stanje ispita (plan 1.3): otkazan; održan kad je datum prošao ili su svi napravljeni testovi završeni; testovi
     * pripremljeni kad postoji napravljen test; raspored objavljen; najavljen; nacrt.
     */
    public static StanjeIspita stanje(Ispit i, Collection<StanjeOnline> napravljeni, LocalDate danas) {
        if (i.getOtkazan() != null) return StanjeIspita.OTKAZAN;
        if (i.getNajavljen() == null) return StanjeIspita.NACRT;
        if (i.getDatum() != null && i.getDatum().isBefore(danas)) return StanjeIspita.ODRZAN;
        if (!napravljeni.isEmpty() && napravljeni.stream().allMatch(s -> s == StanjeOnline.ZAVRSEN)) return StanjeIspita.ODRZAN;
        if (!napravljeni.isEmpty()) return StanjeIspita.TESTOVI_PRIPREMLJENI;
        if (i.getRasporedObjavljen() != null) return StanjeIspita.RASPORED_OBJAVLJEN;
        return StanjeIspita.NAJAVLJEN;
    }

    /** Smena za raspoređivanje: id i kapacitet ({@code null} = neograničeno). */
    public record MestoSmene(Long id, Integer kapacitet) {}

    /**
     * „Rasporedi nasumično” (plan 1.2): svi studenti iznova, nasumičnim redom, svaki u smenu sa najmanje studenata koja još ima
     * mesta (jednake se biraju nasumično), pa je razlika među smenama najviše 1 osim kad kapacitet ne dozvoljava. Kad zbir
     * kapaciteta ne staje: 409 {@code Nema dovoljno mesta: fali N.}
     */
    public static Map<Long, Long> rasporedi(List<Long> studenti, List<MestoSmene> smene, Random r) {
        if (smene.isEmpty()) throw conflict("Ispit nema smena.");
        boolean neograniceno = smene.stream().anyMatch(s -> s.kapacitet() == null);
        long ukupno = smene.stream().mapToLong(s -> s.kapacitet() == null ? 0 : s.kapacitet()).sum();
        if (!neograniceno && ukupno < studenti.size()) {
            throw conflict("Nema dovoljno mesta: fali " + (studenti.size() - ukupno) + ".");
        }
        List<Long> redom = new ArrayList<>(studenti);
        Collections.shuffle(redom, r);
        Map<Long, Integer> broj = new LinkedHashMap<>();
        smene.forEach(s -> broj.put(s.id(), 0));
        Map<Long, Long> ishod = new LinkedHashMap<>();
        for (Long st : redom) {
            List<MestoSmene> slobodne = smene.stream()
                    .filter(s -> s.kapacitet() == null || broj.get(s.id()) < s.kapacitet()).toList();
            int min = slobodne.stream().mapToInt(s -> broj.get(s.id())).min().orElseThrow();
            List<MestoSmene> najmanje = slobodne.stream().filter(s -> broj.get(s.id()) == min).toList();
            MestoSmene izbor = najmanje.get(r.nextInt(najmanje.size()));
            broj.merge(izbor.id(), 1, Integer::sum);
            ishod.put(st, izbor.id());
        }
        return ishod;
    }

    /** Smena za izbor trenutne: vreme početka i stanja njenih napravljenih testova. */
    public record SmenaStanja(Long id, LocalTime pocetak, Collection<StanjeOnline> testovi) {}

    /**
     * Trenutna smena (spec 6): smena čiji bar jedan napravljen test ima otvoren ulaz i nije završen ({@code ULAZ} ili
     * {@code U_TOKU}); kad ih je više, ona sa najkasnijim početkom koji je već prošao, inače najranija. {@code null} kad je nema.
     */
    public static Long trenutnaSmena(List<SmenaStanja> smene, LocalTime sada) {
        List<SmenaStanja> otvorene = smene.stream()
                .filter(s -> s.testovi().stream().anyMatch(t -> t == StanjeOnline.ULAZ || t == StanjeOnline.U_TOKU))
                .sorted(Comparator.comparing(SmenaStanja::pocetak)).toList();
        if (otvorene.isEmpty()) return null;
        SmenaStanja izbor = otvorene.getFirst();
        for (SmenaStanja s : otvorene) {
            if (!s.pocetak().isAfter(sada)) izbor = s;
        }
        return izbor.id();
    }

    /** Prijava je otvorena: ispit najavljen i neotkazan, sa prijavom, rok nije prošao, raspored nije objavljen, testovi nisu pripremljeni. */
    public static boolean prijavaOtvorena(Ispit i, boolean testoviNapravljeni, LocalDateTime sada) {
        return i.isPrijava() && i.getNajavljen() != null && i.getOtkazan() == null && i.getRasporedObjavljen() == null
                && !testoviNapravljeni && i.getRokPrijave() != null && !sada.isAfter(i.getRokPrijave());
    }

    static String tekst(String s) {
        if (s == null) return null;
        String t = s.strip();
        return t.isEmpty() ? null : t;
    }

    static int duzina(String s) {
        return s.codePointCount(0, s.length());
    }

    static SystemException bad(String poruka) {
        return new SystemException(poruka, HttpStatus.BAD_REQUEST);
    }

    static SystemException conflict(String poruka) {
        return new SystemException(poruka, HttpStatus.CONFLICT);
    }

    static SystemException nema() {
        return new SystemException(NIJE_PRONADJENO, HttpStatus.NOT_FOUND);
    }
}
