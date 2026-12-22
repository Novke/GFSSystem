package tri.novica.gfssystem.service.fajltest.provera;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import tri.novica.gfssystem.dto.fajltest.DeoZahteva;
import tri.novica.gfssystem.dto.fajltest.Sidra;
import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.dto.fajltest.Zahtev;
import tri.novica.gfssystem.dto.fajltest.ZahtevNalaza;
import tri.novica.gfssystem.entity.fajltest.StanjeZahteva;
import tri.novica.gfssystem.entity.fajltest.VrstaProvere;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Pregled dokumenta zahtev po zahtev (spec 6). Greška u jednoj proveri ne dira ostale zahteve. */
@Slf4j
public final class Pregledac {
    /** Povećaj kad izmena provere menja ocenu istog fajla: piše uz svaki rezultat. */
    public static final int VERZIJA = 5;

    private static final Map<VrstaProvere, Provera> PROVERE = new EnumMap<>(Map.ofEntries(
            Map.entry(VrstaProvere.STRANA_I_TEKST, new ProveraStraneITeksta()), Map.entry(VrstaProvere.CISCENJE, new ProveraCiscenja()),
            Map.entry(VrstaProvere.NASLOVNA, new ProveraNaslovne()), Map.entry(VrstaProvere.NASLOVI, new ProveraNaslova()),
            Map.entry(VrstaProvere.SADRZAJ, new ProveraSadrzaja()), Map.entry(VrstaProvere.BROJEVI_STRANA, new ProveraBrojevaStrana()),
            Map.entry(VrstaProvere.TABELA, new ProveraTabele()), Map.entry(VrstaProvere.SLIKE, new ProveraSlika()),
            Map.entry(VrstaProvere.NUMERACIJA_NASLOVA, new ProveraNumeracijeNaslova()), Map.entry(VrstaProvere.SPISAK_SLIKA, new ProveraSpiska(false)),
            Map.entry(VrstaProvere.SPISAK_TABELA, new ProveraSpiska(true)), Map.entry(VrstaProvere.LISTA, new ProveraListe())));
    private static final int MAX_DELOVA = 10;

    private Pregledac() {}

    /** Parametri provere sa podrazumevanim vrednostima: tim brojevima se zaista ocenjuje. */
    public static Map<String, Object> vazeciParametri(VrstaProvere vrsta, Map<String, Object> zadati) {
        Map<String, Object> r = new LinkedHashMap<>();
        Map<String, Object> podrazumevani = PROVERE.get(vrsta).podrazumevani();
        (podrazumevani.size() > 1 ? podrazumevani : new TreeMap<>(podrazumevani)).forEach((ime, vrednost) ->
                r.put(ime, zadati != null && zadati.get(ime) != null ? zadati.get(ime) : vrednost));
        return r;
    }

    /** Ključevi stavki koje deo ocenjuje: izabrani, ili svi iz provere. */
    public static List<String> stavke(DeoZahteva deo) {
        return deo.stavke() != null ? deo.stavke() : PROVERE.get(deo.provera()).kljucevi();
    }

    /** Sastav zahteva pri uvozu: sve što provera ne bi razumela je 400, jer bi se inače ćutke ocenjivalo drugačije nego što definicija kaže. */
    public static void proveriSastav(Zahtev z, Sidra sidra) {
        if (z.delovi() == null) {
            if (z.provera() == null) throw lose(z, "nedostaje vrsta provere");
        } else {
            if (z.provera() != null || z.parametri() != null && !z.parametri().isEmpty()) throw lose(z, "uz „delovi” ne idu „provera” i „parametri” na zahtevu");
            if (z.delovi().isEmpty() || z.delovi().size() > MAX_DELOVA) throw lose(z, "mora imati od 1 do " + MAX_DELOVA + " delova");
        }
        int rb = 0;
        for (DeoZahteva deo : z.sastav()) {
            String gde = z.delovi() == null ? "" : "deo " + ++rb + ": ";
            if (deo == null || deo.provera() == null) throw lose(z, gde + "nedostaje vrsta provere");
            if (deo.tezina() == null || !(deo.tezina() > 0) || deo.tezina() > 1000) throw lose(z, gde + "težina mora biti veća od 0, najviše 1000");
            Provera provera = PROVERE.get(deo.provera());
            if (deo.stavke() != null) {
                if (deo.stavke().isEmpty()) throw lose(z, gde + "spisak stavki je prazan");
                for (String s : deo.stavke()) if (!provera.kljucevi().contains(s))
                    throw lose(z, gde + "provera " + deo.provera() + " nema stavku „" + s + "” (ima: " + String.join(", ", provera.kljucevi()) + ")");
                if (Set.copyOf(deo.stavke()).size() < deo.stavke().size()) throw lose(z, gde + "ista stavka je navedena dva puta");
            }
            proveriParametre(z, gde, provera, deo.parametri());
            String sidro = provera.nedostajeSidro(sidra);
            if (sidro != null) throw lose(z, gde + "za proveru " + deo.provera() + " nedostaje „" + sidro + "”");
        }
    }

    private static void proveriParametre(Zahtev z, String gde, Provera provera, Map<String, Object> parametri) {
        Map<String, Object> dozvoljeni = provera.podrazumevani();
        if (parametri != null) parametri.forEach((ime, v) -> {
            Object uzor = dozvoljeni.get(ime);
            if (uzor == null) throw lose(z, gde + "nepoznat parametar „" + ime + "”");
            boolean dobar = uzor instanceof String ? v instanceof String s && !s.isBlank()
                    : uzor instanceof Integer ? v instanceof Integer n && n >= 0 && n <= 1000
                    : v instanceof Number x && x.doubleValue() >= 0 && x.doubleValue() <= 1000;
            if (ime.equals("poravnanje")) dobar = v instanceof String s && ProveraStraneITeksta.PORAVNANJA.containsKey(s);
            if (ime.equals("redniBroj")) dobar = v instanceof Integer n && n >= 1 && n <= 1000;
            if (!dobar) throw lose(z, gde + "neispravna vrednost parametra „" + ime + "”");
        });
    }

    private static SystemException lose(Zahtev z, String sta) {
        return new SystemException("Zahtev " + z.rb() + ": " + sta + ".", HttpStatus.BAD_REQUEST);
    }

    /** {@code trag} ide u log uz grešku provere (id primerka); sadržaj fajla nikad. */
    public static List<ZahtevNalaza> pregledaj(DocxDokument dokument, DocxDokument pocetni, Sidra sidra, List<Zahtev> zahtevi, String trag) {
        List<ZahtevNalaza> r = new ArrayList<>();
        Rad rad = new Rad(dokument, sidra), osnovica = new Rad(pocetni, sidra);
        for (Zahtev z : zahtevi) {
            try {
                List<StavkaNalaza> stavke = stavke(z, rad, osnovica);
                double udeo = udeo(stavke);
                r.add(new ZahtevNalaza(z.rb(), z.naziv(), z.opis(), z.poeni(), StanjeZahteva.OCENJENO, udeo, poeni(z.poeni(), udeo), stavke));
            } catch (RuntimeException | StackOverflowError e) {
                StackTraceElement mesto = e.getStackTrace().length == 0 ? null : e.getStackTrace()[0];
                log.error("Provera nije uspela: {} zahtev={} provera={} greska={} mesto={}", trag, z.rb(), z.sastav().stream().map(DeoZahteva::provera).toList(), e.getClass().getSimpleName(), mesto);
                r.add(new ZahtevNalaza(z.rb(), z.naziv(), z.opis(), z.poeni(), StanjeZahteva.GRESKA_PROVERE, null, null, List.of()));
            }
        }
        return r;
    }

    /** Stavke svih delova; težina dela se deli na njegove stavke, pa je udeo zahteva i dalje prosek po težinama stavki. */
    private static List<StavkaNalaza> stavke(Zahtev z, Rad rad, Rad osnovica) {
        List<StavkaNalaza> r = new ArrayList<>();
        int rb = 0;
        for (DeoZahteva deo : z.sastav()) {
            rb++;
            List<String> izabrane = stavke(deo);
            List<StavkaNalaza> stavke = PROVERE.get(deo.provera()).proveri(new Provera.Ulaz(rad, osnovica, vazeciParametri(deo.provera(), deo.parametri())))
                    .stream().filter(s -> izabrane.contains(s.kljuc())).toList();
            if (z.delovi() == null) return stavke;
            double zbir = stavke.stream().mapToDouble(StavkaNalaza::tezina).sum();
            for (StavkaNalaza s : stavke)
                r.add(new StavkaNalaza(rb + "." + s.kljuc(), s.naziv(), deo.tezina() * s.tezina() / zbir, s.udeo(), s.nadjeno(), s.primeri()));
        }
        // Izabrana stavka na ovom zadatku nema šta da meri: neka presudi nastavnik, a ne 0 poena.
        if (r.isEmpty()) throw new IllegalStateException("zahtev bez stavki");
        return r;
    }

    /** Ponderisan prosek udela stavki, bez zaokruživanja na korake; šest decimala samo sklanja šum računanja. */
    static double udeo(List<StavkaNalaza> stavke) {
        double zbir = 0, tezina = 0;
        for (StavkaNalaza s : stavke) {
            zbir += s.tezina() * s.udeo();
            tezina += s.tezina();
        }
        return tezina == 0 ? 0 : BigDecimal.valueOf(zbir / tezina).setScale(6, RoundingMode.HALF_UP).doubleValue();
    }

    /** Poeni zahteva na dve decimale, kao i svi poeni testa. */
    static double poeni(double maxPoena, double udeo) {
        return BigDecimal.valueOf(maxPoena).multiply(BigDecimal.valueOf(udeo)).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
