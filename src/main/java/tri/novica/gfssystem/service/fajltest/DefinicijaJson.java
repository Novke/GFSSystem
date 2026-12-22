package tri.novica.gfssystem.service.fajltest;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.HttpStatus;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.dto.fajltest.DefinicijaZadatka;
import tri.novica.gfssystem.dto.fajltest.Nalaz;
import tri.novica.gfssystem.dto.fajltest.Sidra;
import tri.novica.gfssystem.dto.fajltest.SidroNaslova;
import tri.novica.gfssystem.dto.fajltest.SidroTeksta;
import tri.novica.gfssystem.dto.fajltest.Zahtev;
import tri.novica.gfssystem.entity.fajltest.VrstaProvere;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.fajltest.docx.DocxDatum;
import tri.novica.gfssystem.service.fajltest.provera.Pregledac;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** JSON testa sa fajlom: strogo čitanje uvezene definicije (400 sa mestom greške) i blago čitanje sačuvanih kolona. */
public final class DefinicijaJson {
    private static final int MAX_ZAHTEVA = 50;
    private static final TypeReference<List<Zahtev>> ZAHTEVI = new TypeReference<>() {};

    private static final JsonMapper STROGI = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            // zvezdica, pocinje i traziPdf smeju da izostanu
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .build();

    private static final JsonMapper BLAGI = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .changeDefaultPropertyInclusion(v -> v.withValueInclusion(JsonInclude.Include.NON_NULL))
            .build();

    private DefinicijaJson() {}

    public static DefinicijaZadatka uvezi(byte[] json) {
        DefinicijaZadatka d;
        try {
            d = STROGI.readValue(json, DefinicijaZadatka.class);
        } catch (JacksonException e) {
            if (e instanceof InvalidFormatException x && x.getTargetType() == VrstaProvere.class)
                throw lose("Nepoznata provera „" + x.getValue() + "”" + mesto(e) + ".");
            throw lose("Definicija nije ispravan JSON" + mesto(e) + ".");
        }
        proveri(d);
        return d;
    }

    private static String mesto(JacksonException e) {
        String putanja = !(e instanceof DatabindException) ? "" : e.getPath().stream()
                .map(r -> r.getPropertyName() != null ? r.getPropertyName() : "[" + r.getIndex() + "]").collect(Collectors.joining("."));
        return putanja.isEmpty() ? e.getLocation() == null ? "" : " (red " + e.getLocation().getLineNr() + ")" : " (" + putanja.replace(".[", "[") + ")";
    }

    private static void proveri(DefinicijaZadatka d) {
        if (d == null) throw lose("Definicija je prazna.");
        tekst(d.naziv(), 200, "naziv");
        tekst(d.uputstvo(), 100_000, "uputstvo");
        if (d.trajanjeMin() == null || d.trajanjeMin() < 5 || d.trajanjeMin() > 300) throw lose("Trajanje mora biti od 5 do 300 minuta.");
        sidra(d.sidra());
        if (d.zahtevi() == null || d.zahtevi().isEmpty() || d.zahtevi().size() > MAX_ZAHTEVA) throw lose("Zadatak mora imati od 1 do " + MAX_ZAHTEVA + " zahteva.");
        int prethodni = 0;
        double zbir = 0;
        for (Zahtev z : d.zahtevi()) {
            if (z == null || z.rb() == null || z.rb() != prethodni + 1) throw lose("Redni brojevi zahteva moraju da idu redom od 1.");
            prethodni = z.rb();
            tekst(z.naziv(), 200, "naziv zahteva " + z.rb());
            tekst(z.opis(), 2000, "opis zahteva " + z.rb());
            if (z.poeni() == null || !(z.poeni() > 0) || z.poeni() > 1000 || !naCetvrt(z.poeni())) throw lose("Zahtev " + z.rb() + ": poeni moraju biti veći od 0, u koracima od 0,25.");
            Pregledac.proveriSastav(z, d.sidra());
            zbir += z.poeni();
        }
        // Test.maxPoena je ceo broj.
        if (zbir != Math.rint(zbir)) throw lose("Zbir poena svih zahteva mora biti ceo broj.");
    }

    private static void sidra(Sidra s) {
        if (s == null) throw lose("Nedostaju sidra.");
        if (s.naslovna() == null || s.naslovna().isEmpty()) throw lose("Sidra: nedostaju redovi naslovne.");
        for (SidroTeksta t : s.naslovna()) tekst(t == null ? null : t.tekst(), 300, "sidra.naslovna");
        tekst(s.naslovRada(), 300, "sidra.naslovRada");
        if (s.naslovi() == null || s.naslovi().isEmpty()) throw lose("Sidra: nedostaju naslovi.");
        for (SidroNaslova n : s.naslovi()) {
            tekst(n == null ? null : n.tekst(), 300, "sidra.naslovi");
            if (n.nivo() == null || n.nivo() < 1 || n.nivo() > 9) throw lose("Sidra: nivo naslova mora biti od 1 do 9.");
        }
        if (s.lista() != null) for (SidroTeksta t : s.lista()) tekst(t == null ? null : t.tekst(), 300, "sidra.lista");
        // U izdatom fajlu na tom mestu stoji datum testa.
        if (Stream.concat(s.naslovna().stream().map(SidroTeksta::tekst), Stream.of(s.naslovRada())).anyMatch(t -> t.contains(DocxDatum.OZNAKA)))
            throw lose("Sidra ne smeju da sadrže " + DocxDatum.OZNAKA + ": uzmi tekst ispred datuma, uz „pocinje”.");
        if (s.brojSlika() != null && s.brojSlika() < 0 || s.brojTabela() != null && s.brojTabela() < 0) throw lose("Sidra: broj slika i tabela ne može biti negativan.");
    }

    private static void tekst(String s, int najvise, String ime) {
        if (s == null || s.isBlank()) throw lose("Definicija: nedostaje „" + ime + "”.");
        if (s.length() > najvise) throw lose("Definicija: „" + ime + "” je duže od " + najvise + " znakova.");
    }

    /** Poeni idu u koracima od 0,25. */
    public static boolean naCetvrt(double x) {
        return Double.isFinite(x) && x * 4 == Math.rint(x * 4);
    }

    public static double zbir(List<Zahtev> zahtevi) {
        return zahtevi.stream().mapToDouble(Zahtev::poeni).sum();
    }

    public static List<Zahtev> zahtevi(String kolona) {
        return BLAGI.readValue(kolona, ZAHTEVI);
    }

    public static Sidra sidra(String kolona) {
        return BLAGI.readValue(kolona, Sidra.class);
    }

    public static Nalaz nalaz(String kolona) {
        return kolona == null ? new Nalaz(List.of(), null) : BLAGI.readValue(kolona, Nalaz.class);
    }

    public static String uJson(Object o) {
        return BLAGI.writeValueAsString(o);
    }

    private static SystemException lose(String poruka) {
        return new SystemException(poruka, HttpStatus.BAD_REQUEST);
    }
}
