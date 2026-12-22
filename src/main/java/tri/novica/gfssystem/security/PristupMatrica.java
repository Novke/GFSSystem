package tri.novica.gfssystem.security;

import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Jedini izvor istine za klase pristupa (spec 2.3, tabela u sekciji 3). Putanje su backend putanje (nginx dodaje
 * {@code /api}). ANONIMNO, STUDENT i MCP su nabrojani; <b>sve ostalo je ADMIN</b> (zaboravljen endpoint je zaključan, ne
 * otvoren). {@code SecurityConfig} gradi pravila lanca iz ovih lista, a {@code PristupMatricaTest} ih poredi sa svim
 * stvarnim endpointima i sa snimkom {@code pristup-matrica.txt}.
 * <p>
 * Uzorci se porede {@link PathPatternParser#defaultInstance}-om, istim parserom kao Spring MVC i
 * {@link PathPatternRequestMatcher} u lancu: bez trailing slash-a, osetljivo na velika slova, {@code {x}} je tačno jedan
 * segment. {@code metod == null} znači svaka metoda. Liste se ne preklapaju (test), pa redosled u {@link #klasa} ne
 * menja ishod; MCP se ipak gleda prvi, jer njegov lanac ({@code @Order(1)}) hvata te putanje pre glavnog.
 * <p>
 * Uzorci čiji endpointi stižu kasnije (LTI) su ovde već sada, da njihovo svrstavanje ne zavisi od toga ko prvi merguje.
 */
public final class PristupMatrica {

    /**
     * Jedno pravilo: metoda ({@code null} = sve), PathPattern uzorak i opcioni uzorak {@code osim} koji se iz pravila
     * izuzima (npr. {@code /public/nalog/racunar/{token}} osim {@code /public/nalog/racunar/zahtev}, koji je ANONIMNO).
     */
    public record Pravilo(HttpMethod metod, String uzorak, String osim) {
        public Pravilo {
            Objects.requireNonNull(uzorak, "uzorak");
        }

        public Pravilo(HttpMethod metod, String uzorak) {
            this(metod, uzorak, null);
        }

        boolean pogadja(HttpMethod m, PathContainer putanja) {
            if (metod != null && !metod.equals(m)) return false;
            if (osim != null && sablon(osim).matches(putanja)) return false;
            return sablon(uzorak).matches(putanja);
        }

        private static PathPattern sablon(String u) {
            PathPattern sablon = UZORCI.get(u);
            return sablon != null ? sablon : PathPatternParser.defaultInstance.parse(u);
        }

        RequestMatcher matcher() {
            PathPatternRequestMatcher.Builder b = PathPatternRequestMatcher.withDefaults();
            RequestMatcher m = metod == null ? b.matcher(uzorak) : b.matcher(metod, uzorak);
            return osim == null ? m : new AndRequestMatcher(m, new NegatedRequestMatcher(b.matcher(osim)));
        }
    }

    private static final HttpMethod GET = HttpMethod.GET;
    private static final HttpMethod POST = HttpMethod.POST;
    private static final HttpMethod PUT = HttpMethod.PUT;
    private static final HttpMethod DELETE = HttpMethod.DELETE;

    private static final List<Pravilo> ANONIMNO = List.of(
            // samostalni upis studenta (QR)
            new Pravilo(GET, "/public/upis/{token}"),
            new Pravilo(POST, "/public/upis/{token}"),
            // Uživo: telefon studenta; bodovan run traži identitet u servisu (faza 2), ne ovde
            new Pravilo(GET, "/public/uzivo/{kod}"),
            new Pravilo(GET, "/public/uzivo/{kod}/ja"),
            new Pravilo(POST, "/public/uzivo/{kod}/prijava"),
            new Pravilo(GET, "/public/mediji/{uuid}"),
            // fajlovi na času po kratkom kodu sa table (spec fajlova 5); kod i ograničenje pogrešnih su u servisu
            new Pravilo(GET, "/public/fajlovi/{kod}"),
            new Pravilo(GET, "/public/fajlovi/{kod}/{fajlId}"),
            // studentski WebSocket: rukovanje i dalje traži kolačić učesnika (UzivoHandshakeInterceptor)
            new Pravilo(null, "/public/ws"),
            // studentski nalog bez lozinke
            new Pravilo(POST, "/public/nalog/kod"),
            new Pravilo(POST, "/public/nalog/prijava"),
            new Pravilo(POST, "/public/nalog/pomoc"),
            new Pravilo(GET, "/public/nalog/stanje"),
            // prijava linkom iz mejla dobrodošlice (jednokratan token u telu; računar u učionici ga nema na listi RACUNAR)
            new Pravilo(POST, "/public/nalog/poziv"),
            // čekiranje QR-om: prijavljen se čekira odmah, neprijavljen dobija ključ (student iz sesije, ako postoji)
            new Pravilo(POST, "/public/nalog/cas/skeniraj"),
            // prijava računara QR-om (online testovi, faza 2): računar pravi zahtev i čita njegovo stanje po kolačiću
            new Pravilo(POST, "/public/nalog/racunar/zahtev"),
            new Pravilo(GET, "/public/nalog/racunar/zahtev"),
            // Moodle LTI 1.3 (prijava i start su i izuzeti iz provere porekla)
            new Pravilo(GET, "/public/lti/prijava"),
            new Pravilo(POST, "/public/lti/prijava"),
            new Pravilo(POST, "/public/lti/start"),
            new Pravilo(GET, "/public/lti/jwks"),
            // ime Moodle naloga za ekran povezivanja: samo čita, uz kolačić __Host-gfs_lti_par (bez njega 410)
            new Pravilo(GET, "/public/lti/povezivanje"),
            // prijava nastavnika: nastavničko, pa namerno van /public; /auth/ja bez sesije vraća 401 sam kontroler
            new Pravilo(POST, "/auth/prijava"),
            new Pravilo(GET, "/auth/ja"));

    private static final List<Pravilo> STUDENT = List.of(
            new Pravilo(GET, "/public/nalog/ja"),
            new Pravilo(POST, "/public/nalog/odjava"),
            new Pravilo(POST, "/public/nalog/odjava-svuda"),
            // čekiranje iz ključa posle prijave i stanje časa (telefon prati čas)
            new Pravilo(POST, "/public/nalog/cas/potvrdi"),
            new Pravilo(GET, "/public/nalog/cas"),
            // naredni časovi i najava odsustva (student samo iz sesije)
            new Pravilo(GET, "/public/nalog/casovi"),
            new Pravilo(POST, "/public/nalog/casovi/najavi"),
            new Pravilo(POST, "/public/nalog/casovi/povuci"),
            // nalog studenta, faze 2 i 3 (spec studentskog dela 12.7): predmeti, istorija, vežbanje, pregled, ocena; svaki
            // servis ograničava po studentu iz sesije i njegovim grupama (tuđe = 404)
            new Pravilo(GET, "/public/nalog/predmeti"),
            new Pravilo(GET, "/public/nalog/predmeti/{id}/prisustvo"),
            new Pravilo(GET, "/public/nalog/predmeti/{id}/vezbanje"),
            new Pravilo(GET, "/public/nalog/predmeti/{id}/moji-zadaci"),
            new Pravilo(GET, "/public/nalog/predmeti/{id}/prezentacije"),
            new Pravilo(GET, "/public/nalog/predmeti/{id}/ocena"),
            new Pravilo(GET, "/public/nalog/prezentacije/{id}"),
            new Pravilo(GET, "/public/nalog/predmeti/{id}/fajlovi"),
            new Pravilo(GET, "/public/nalog/fajlovi/{id}"),
            // HTML materijal u okviru naloga (spec HTML materijala 4): isto pravilo kao preuzimanje; nastavnikov
            // GET /fajlovi-prezentacije/{id}/prikaz je ADMIN (nije nabrojan)
            new Pravilo(GET, "/public/nalog/fajlovi/{id}/prikaz"),
            new Pravilo(POST, "/public/nalog/fajlovi/{id}/mejl"),
            new Pravilo(POST, "/public/nalog/vezbanje"),
            new Pravilo(POST, "/public/nalog/vezbanje/{pokusajId}/provera"),
            new Pravilo(POST, "/public/nalog/vezbanje/{pokusajId}/resenje"),
            // podešavanja naloga (tab "Ja"): mejl o otkazanom času
            new Pravilo(GET, "/public/nalog/podesavanja"),
            new Pravilo(PUT, "/public/nalog/podesavanja"),
            // push na ovom uređaju i zvono naloga (spec aplikacije 5.4 i 6.8): uređaj i student samo iz sesije
            new Pravilo(GET, "/public/nalog/push"),
            new Pravilo(PUT, "/public/nalog/push"),
            new Pravilo(DELETE, "/public/nalog/push"),
            new Pravilo(POST, "/public/nalog/push/proba"),
            new Pravilo(GET, "/public/nalog/obavestenja"),
            new Pravilo(POST, "/public/nalog/obavestenja/otvoreno"),
            // brza anketa (spec brze ankete 5): ankete za koje student sme da glasa i glas; student samo iz sesije
            new Pravilo(GET, "/public/nalog/ankete"),
            new Pravilo(POST, "/public/nalog/ankete/{id}/glas"),
            // online test (plan online testova 5): polaganje i objavljeni rezultati; student samo iz sesije, tuđe = 404
            new Pravilo(GET, "/public/nalog/testovi"),
            new Pravilo(GET, "/public/nalog/testovi/{testId}"),
            new Pravilo(POST, "/public/nalog/testovi/{testId}/ulaz"),
            new Pravilo(PUT, "/public/nalog/testovi/{testId}/zadaci/{zadatakId}"),
            new Pravilo(POST, "/public/nalog/testovi/{testId}/predaj"),
            new Pravilo(POST, "/public/nalog/testovi/{testId}/dogadjaj"),
            new Pravilo(GET, "/public/nalog/testovi/{testId}/rezultat"),
            // test sa fajlom: preuzimanje opečaćenog fajla, otpremanje, svoj predati fajl, žalba na zahtev
            new Pravilo(GET, "/public/nalog/testovi/{testId}/fajl/pocetni"),
            new Pravilo(POST, "/public/nalog/testovi/{testId}/fajl"),
            new Pravilo(GET, "/public/nalog/testovi/{testId}/fajl/predati/{fajlId}"),
            new Pravilo(POST, "/public/nalog/testovi/{testId}/fajl/zahtevi/{rb}/zalba"),
            new Pravilo(GET, "/public/nalog/predmeti/{id}/testovi"),
            // telefon prijavljen kodom odobrava računar (zahtev je ANONIMNO, zato je izuzet)
            new Pravilo(GET, "/public/nalog/racunar/{token}", "/public/nalog/racunar/zahtev"),
            new Pravilo(POST, "/public/nalog/racunar/{token}/odobri"),
            // podaci o učenju (spec podataka o učenju 4.1, 4.2): tri vrste događaja koje javlja front i sažetak posete; student
            // i uređaj samo iz sesije i zahteva; računar u učionici ne (nisu na listi RACUNAR)
            new Pravilo(POST, "/public/nalog/dogadjaj"),
            new Pravilo(POST, "/public/nalog/poseta"),
            // zakazani ispiti (spec zakazivanja ispita 4-6): spisak, prijava i odjava, i stanje ulaza u smenu (čitanje pravi zahtev);
            // student samo iz sesije, nikad grupa testa ni tuđa imena
            new Pravilo(GET, "/public/nalog/ispiti"),
            new Pravilo(PUT, "/public/nalog/ispiti/{id}/prijava"),
            new Pravilo(DELETE, "/public/nalog/ispiti/{id}/prijava"),
            new Pravilo(GET, "/public/nalog/ispiti/ulaz"),
            // povezivanje traži i studenta i važeći __Host-gfs_lti_par (proverava servis)
            new Pravilo(POST, "/public/lti/povezi"));

    /**
     * Tačno {@code /mcp} (Spring AI {@code RouterFunction}), {@code /mcp/prilozi} i {@code /mcp/slike} ({@code McpUploadRest}),
     * svaka metoda, bez prefiksa: isto što hvata MCP lanac. Ključ proverava {@code McpKljucFilter} (servlet filter pre lanca,
     * 401 Bearer, 404 kad je MCP isključen); ostalo ispod {@code /mcp} je ADMIN, pa ključ ne otvara ništa drugo.
     */
    private static final List<Pravilo> MCP = List.of(
            new Pravilo(null, "/mcp"),
            new Pravilo(null, "/mcp/prilozi"),
            new Pravilo(null, "/mcp/slike"));

    /**
     * Sesija RACUNAR (student prijavljen na računaru u učionici preko {@code /r}) vidi <b>samo test</b>: ova lista, i ANONIMNO
     * van područja naloga ({@link #PODRUCJE_NALOGA}). Sve ostalo (predmeti, materijali, Ispiti, fajlovi, vežbanje,
     * prezentacije, prisustvo, ocena, časovi, obaveštenja, push, podešavanja, Moodle, čekiranje, ankete, i nastavničko) je za
     * nju 403 {@code Na računaru je dostupan samo test.} ({@link RacunarSamoTestFilter}). Fail-closed: nov STUDENT endpoint je
     * RACUNAR-u zabranjen dok se ovde izričito ne doda; {@code PristupMatricaTest} proverava svako mapiranje i ovaj spisak.
     */
    private static final List<Pravilo> RACUNAR = List.of(
            // osnovno o studentu (ime za „Nisi ti? Odjavi“) i odjava
            new Pravilo(GET, "/public/nalog/ja"),
            new Pravilo(POST, "/public/nalog/odjava"),
            // prijava (strana /r): stanje, kod, prijava kodom, „Ne stiže mi kod“; ANONIMNO, ali u području naloga
            new Pravilo(GET, "/public/nalog/stanje"),
            new Pravilo(POST, "/public/nalog/kod"),
            new Pravilo(POST, "/public/nalog/prijava"),
            new Pravilo(POST, "/public/nalog/pomoc"),
            // tok prijave računara (zahtev je ANONIMNO; odobravanje odbija servis za sesiju koja nije KOD)
            new Pravilo(POST, "/public/nalog/racunar/zahtev"),
            new Pravilo(GET, "/public/nalog/racunar/zahtev"),
            new Pravilo(GET, "/public/nalog/racunar/{token}"),
            new Pravilo(POST, "/public/nalog/racunar/{token}/odobri"),
            // online test: spisak, ulaz, stanje, čuvanje, predaja, meki znaci, rezultat
            new Pravilo(GET, "/public/nalog/testovi"),
            new Pravilo(GET, "/public/nalog/testovi/{testId}"),
            new Pravilo(POST, "/public/nalog/testovi/{testId}/ulaz"),
            new Pravilo(PUT, "/public/nalog/testovi/{testId}/zadaci/{zadatakId}"),
            new Pravilo(POST, "/public/nalog/testovi/{testId}/predaj"),
            new Pravilo(POST, "/public/nalog/testovi/{testId}/dogadjaj"),
            new Pravilo(GET, "/public/nalog/testovi/{testId}/rezultat"),
            // test sa fajlom: preuzimanje opečaćenog fajla, otpremanje, svoj predati fajl, žalba na zahtev
            new Pravilo(GET, "/public/nalog/testovi/{testId}/fajl/pocetni"),
            new Pravilo(POST, "/public/nalog/testovi/{testId}/fajl"),
            new Pravilo(GET, "/public/nalog/testovi/{testId}/fajl/predati/{fajlId}"),
            new Pravilo(POST, "/public/nalog/testovi/{testId}/fajl/zahtevi/{rb}/zalba"),
            // kartica „ostali testovi danas“ na ekranu rezultata: samo dozvoljeni rezultati testova predmeta (poeni, bez
            // zadataka i materijala); predmet testa nosi sam rezultat ({@code predmetId}), pa GET /predmeti ne treba
            new Pravilo(GET, "/public/nalog/predmeti/{id}/testovi"),
            // ispit (spec zakazivanja ispita 6): „Tvoja smena je u …” pre ulaska u test; čitanje pravi zahtev za ulaz
            new Pravilo(GET, "/public/nalog/ispiti/ulaz"));

    /** Područje naloga: ovde RACUNAR sme samo ono sa liste {@link #RACUNAR}, i kad je putanja ANONIMNO (čekiranje QR-om). */
    private static final List<Pravilo> PODRUCJE_NALOGA = List.of(
            new Pravilo(null, "/public/nalog/**"),
            new Pravilo(null, "/public/lti/**"));

    private static final Map<String, PathPattern> UZORCI = new LinkedHashMap<>();

    static {
        for (List<Pravilo> lista : List.of(ANONIMNO, STUDENT, MCP, RACUNAR, PODRUCJE_NALOGA)) {
            for (Pravilo p : lista) {
                UZORCI.computeIfAbsent(p.uzorak(), PathPatternParser.defaultInstance::parse);
                if (p.osim() != null) UZORCI.computeIfAbsent(p.osim(), PathPatternParser.defaultInstance::parse);
            }
        }
    }

    private PristupMatrica() {}

    public static List<Pravilo> anonimno() {
        return ANONIMNO;
    }

    public static List<Pravilo> student() {
        return STUDENT;
    }

    public static List<Pravilo> mcp() {
        return MCP;
    }

    public static List<Pravilo> racunar() {
        return RACUNAR;
    }

    /**
     * Da li sesija RACUNAR sme na {@code metod putanja} (putanja ili uzorak): pravilo sa liste {@link #RACUNAR}, ili ANONIMNO
     * van područja naloga ({@code /public/uzivo}, {@code /public/mediji}, {@code /public/fajlovi}, {@code /public/upis},
     * {@code /public/ws}, {@code /auth/*}). Sve ostalo (i ADMIN) je zabranjeno.
     */
    public static boolean racunarSme(HttpMethod metod, String putanja) {
        PathContainer p = PathContainer.parsePath(putanja);
        if (pogadja(RACUNAR, metod, p)) return true;
        return klasa(metod, putanja) == KlasaPristupa.ANONIMNO && !pogadja(PODRUCJE_NALOGA, metod, p);
    }

    /** Matcher za lanac, isto pravilo kao {@link #racunarSme}: RACUNAR lista ili ANONIMNO van područja naloga. */
    static RequestMatcher racunarDozvoljeno() {
        return new OrRequestMatcher(matcher(RACUNAR),
                new AndRequestMatcher(matcher(ANONIMNO), new NegatedRequestMatcher(matcher(PODRUCJE_NALOGA))));
    }

    /** Klasa zahteva {@code metod putanja} (putanja ili uzorak, npr. {@code /studenti/{id}}); ADMIN kad ništa ne pogodi. */
    public static KlasaPristupa klasa(HttpMethod metod, String putanja) {
        PathContainer p = PathContainer.parsePath(putanja);
        if (pogadja(MCP, metod, p)) return KlasaPristupa.MCP;
        if (pogadja(ANONIMNO, metod, p)) return KlasaPristupa.ANONIMNO;
        if (pogadja(STUDENT, metod, p)) return KlasaPristupa.STUDENT;
        return KlasaPristupa.ADMIN;
    }

    /** Sve nabrojane klase čija pravila pogađaju zahtev (za proveru nepreklapanja; prazno = ADMIN). */
    public static Set<KlasaPristupa> pogodjene(HttpMethod metod, String putanja) {
        PathContainer p = PathContainer.parsePath(putanja);
        Set<KlasaPristupa> klase = EnumSet.noneOf(KlasaPristupa.class);
        if (pogadja(MCP, metod, p)) klase.add(KlasaPristupa.MCP);
        if (pogadja(ANONIMNO, metod, p)) klase.add(KlasaPristupa.ANONIMNO);
        if (pogadja(STUDENT, metod, p)) klase.add(KlasaPristupa.STUDENT);
        return klase;
    }

    /** Matcher za lanac: bilo koje pravilo iz liste. */
    static RequestMatcher matcher(List<Pravilo> pravila) {
        return new OrRequestMatcher(pravila.stream().map(Pravilo::matcher).toList());
    }

    private static boolean pogadja(List<Pravilo> pravila, HttpMethod metod, PathContainer putanja) {
        for (Pravilo p : pravila) {
            if (p.pogadja(metod, putanja)) return true;
        }
        return false;
    }
}
