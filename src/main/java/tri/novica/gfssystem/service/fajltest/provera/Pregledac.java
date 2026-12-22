package tri.novica.gfssystem.service.fajltest.provera;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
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
import java.util.TreeMap;

/** Pregled dokumenta zahtev po zahtev (spec 6). Greška u jednoj proveri ne dira ostale zahteve. */
@Slf4j
public final class Pregledac {
    /** Povećaj kad izmena provere menja ocenu istog fajla: piše uz svaki rezultat. */
    public static final int VERZIJA = 4;

    private static final Map<VrstaProvere, Provera> PROVERE = new EnumMap<>(Map.of(
            VrstaProvere.STRANA_I_TEKST, new ProveraStraneITeksta(), VrstaProvere.CISCENJE, new ProveraCiscenja(),
            VrstaProvere.NASLOVNA, new ProveraNaslovne(), VrstaProvere.NASLOVI, new ProveraNaslova(),
            VrstaProvere.SADRZAJ, new ProveraSadrzaja(), VrstaProvere.BROJEVI_STRANA, new ProveraBrojevaStrana(),
            VrstaProvere.TABELA, new ProveraTabele(), VrstaProvere.SLIKE, new ProveraSlika(),
            VrstaProvere.NUMERACIJA_NASLOVA, new ProveraNumeracijeNaslova(), VrstaProvere.SPISAK_SLIKA, new ProveraSpiskaSlika()));

    private Pregledac() {}

    /** Parametri provere sa podrazumevanim vrednostima: tim brojevima se zaista ocenjuje. */
    public static Map<String, Object> vazeciParametri(VrstaProvere vrsta, Map<String, Object> zadati) {
        Map<String, Object> r = new LinkedHashMap<>();
        Map<String, Object> podrazumevani = PROVERE.get(vrsta).podrazumevani();
        (podrazumevani.size() > 1 ? podrazumevani : new TreeMap<>(podrazumevani)).forEach((ime, vrednost) ->
                r.put(ime, zadati != null && zadati.get(ime) != null ? zadati.get(ime) : vrednost));
        return r;
    }

    /** Nepoznat ključ ili vrednost pogrešnog tipa je 400: tiho ignorisan parametar bi ocenjivao drugačije nego što definicija kaže. */
    public static void proveriParametre(Zahtev z) {
        Map<String, Object> dozvoljeni = PROVERE.get(z.provera()).podrazumevani();
        if (z.parametri() != null) z.parametri().forEach((ime, v) -> {
            Object uzor = dozvoljeni.get(ime);
            if (uzor == null) throw lose(z, "nepoznat parametar „" + ime + "”");
            boolean dobar = uzor instanceof String ? v instanceof String s && !s.isBlank()
                    : uzor instanceof Integer ? v instanceof Integer n && n >= 0 && n <= 1000
                    : v instanceof Number x && x.doubleValue() >= 0 && x.doubleValue() <= 1000;
            if (ime.equals("poravnanje")) dobar = v instanceof String s && ProveraStraneITeksta.PORAVNANJA.containsKey(s);
            if (ime.equals("redniBroj")) dobar = v instanceof Integer n && n >= 1 && n <= 1000;
            if (!dobar) throw lose(z, "neispravna vrednost parametra „" + ime + "”");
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
                List<StavkaNalaza> stavke = PROVERE.get(z.provera()).proveri(new Provera.Ulaz(rad, osnovica, vazeciParametri(z.provera(), z.parametri())));
                double udeo = udeo(stavke);
                r.add(new ZahtevNalaza(z.rb(), z.naziv(), z.opis(), z.poeni(), StanjeZahteva.OCENJENO, udeo, poeni(z.poeni(), udeo), stavke));
            } catch (RuntimeException | StackOverflowError e) {
                StackTraceElement mesto = e.getStackTrace().length == 0 ? null : e.getStackTrace()[0];
                log.error("Provera nije uspela: {} zahtev={} provera={} greska={} mesto={}", trag, z.rb(), z.provera(), e.getClass().getSimpleName(), mesto);
                r.add(new ZahtevNalaza(z.rb(), z.naziv(), z.opis(), z.poeni(), StanjeZahteva.GRESKA_PROVERE, null, null, List.of()));
            }
        }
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
