package tri.novica.gfssystem.service.mejl;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** Izgled mejla sa kodom i obaveštenja nastavniku ({@link MejlPoruke}, {@link MejlSablon}); sintetički podaci. */
class MejlPorukeTest {

    static final String FRONT = "https://gfs.example.test, http://localhost:4200";

    @Test
    void kodImaTekstIHtmlSaImenomKodomIRokom() {
        MejlPoruka p = new MejlPoruke(FRONT).kod("ana@example.test", "Ana", "042917", 10, false);
        assertEquals("ana@example.test", p.za());
        assertEquals("Kod za prijavu u GFS", p.naslov());
        assertFalse(p.naslov().contains("042917"), "kod ne ide u naslov");
        assertTrue(p.telo().startsWith("Zdravo, Ana!"), p.telo());
        assertTrue(p.telo().contains("042917"));
        assertTrue(p.telo().contains("važi 10 minuta"));
        assertTrue(p.telo().contains("upisan tvoj broj indeksa"));
        assertTrue(p.telo().contains("zanemari ovu poruku"));
        assertTrue(p.telo().contains("--\n" + MejlSablon.POTPIS + "\n"), p.telo());

        assertNotNull(p.html());
        assertTrue(p.html().contains("Zdravo, Ana!"));
        assertTrue(p.html().contains("042917"));
        assertTrue(p.html().contains(MejlSablon.POTPIS));
        assertTrue(p.html().contains("src=\"https://gfs.example.test/assets/images/mejl-logo.png\""), p.html());
        assertTrue(p.html().contains("alt=\"GFS\""));
        assertFalse(p.toString().contains("042917"), "toString bez koda");
    }

    @Test
    void bezImenaJeOpstiPozdravAOdNastavnikaDrugaRecenica() {
        MejlPoruka p = new MejlPoruke(FRONT).kod("ana@example.test", "  ​ ", "111111", 10, true);
        assertTrue(p.telo().startsWith("Zdravo!"), p.telo());
        assertTrue(p.telo().contains("poslao nastavnik"));
        assertNull(MejlPoruke.ime(null));
        assertEquals("Ana Marija", MejlPoruke.ime(" Ana\n  Marija\u0007 "));
        assertEquals(40, MejlPoruke.ime("x".repeat(80)).length());
    }

    @Test
    void imeSeEskejpujeUHtmlu() {
        MejlPoruka p = new MejlPoruke(FRONT).kod("ana@example.test", "<b>Ana</b>&", "123456", 10, false);
        assertFalse(p.html().contains("<b>Ana</b>"), p.html());
        assertTrue(p.html().contains("&lt;b&gt;Ana&lt;/b&gt;&amp;"), p.html());
    }

    @Test
    void logoSamoSaHttpsAdrese() {
        assertFalse(new MejlPoruke("http://localhost:4200").kod("a@example.test", "A", "123456", 10, false)
                .html().contains("<img"));
        assertFalse(new MejlPoruke("").kod("a@example.test", "A", "123456", 10, false).html().contains("<img"));
    }

    // ---------------------------------------------------------------- dobrodošlica

    static final String TOKEN = "Ab3dEf7hJk9mNp2qRs4tUv6wXy8zAb3d";
    static final String LINK = "https://gfs.example.test/student/dobrodoslica#" + TOKEN;

    MejlPoruka dobrodoslica(String ime, String indeks, Integer godina, List<String> predmeti) {
        return new MejlPoruke(FRONT).dobrodoslica("ana@example.test", ime, LINK, LocalDate.of(2026, 12, 23), indeks,
                godina, predmeti);
    }

    @Test
    void linkDobrodosliceJePrviHttpsSaTokenomUFragmentu() {
        assertEquals(LINK, new MejlPoruke(FRONT).linkDobrodoslice(TOKEN));
        assertEquals("https://gfs.example.test/student/dobrodoslica#" + TOKEN,
                new MejlPoruke("http://localhost:4200, https://gfs.example.test/ ").linkDobrodoslice(TOKEN));
        // bez https adrese (lokalni razvoj): prvi unos, bez kose crte na kraju
        assertEquals("http://localhost:4200/student/dobrodoslica#" + TOKEN,
                new MejlPoruke("http://localhost:4200/, http://127.0.0.1:4200").linkDobrodoslice(TOKEN));
    }

    @Test
    void dobrodoslicaImaTacanTekstDugmeIUputstvo() {
        MejlPoruka p = dobrodoslica("Ana", "GD30", 2026, List.of("Uvod u primenu računara"));
        assertEquals("ana@example.test", p.za());
        assertEquals("Dobrodošlica u GFS", p.naslov());
        assertEquals(MejlPoruke.NASLOV_DOBRODOSLICE, p.naslov());
        assertFalse(p.naslov().contains(TOKEN));
        assertFalse(p.toString().contains(TOKEN), "toString bez linka");

        String t = p.telo();
        assertTrue(t.startsWith("Zdravo, Ana!\n\n"), t);
        assertTrue(t.contains("Nastavnik te je dodao u GFS, aplikaciju za nastavu na Građevinskom fakultetu Subotica, "
                + "za predmet „Uvod u primenu računara“.\n\n"), t);
        assertTrue(t.contains("Pritisni dugme i odmah si prijavljen/a:\n\nUđi u GFS: " + LINK + "\n\n"), t);
        assertTrue(t.contains("Link važi do 23. 12. 2026. i radi samo jednom. Telefon ili računar na kom ga otvoriš "
                + "ostaje prijavljen godinu dana."), t);
        assertTrue(t.contains("U GFS-u, pod Predmeti, su prezentacije sa časova, materijal za pripremu ispita i zadaci za "
                + "vežbanje."), t);
        assertTrue(t.contains("Kasnije, ili sa drugog uređaja: otvori https://gfs.example.test/student, upiši smer GD, broj 30 "
                + "i godinu 2026, pa upiši kod koji ti stigne na ovaj mejl."), t);
        assertTrue(t.contains("Na telefonu GFS možeš da dodaš na početni ekran, pa se otvara kao aplikacija."), t);
        assertTrue(t.contains("Ovaj mejl ti je poslao nastavnik iz aplikacije GFS."), t);
        assertTrue(t.contains("--\n" + MejlSablon.POTPIS + "\n"), t);

        String h = p.html();
        assertTrue(h.contains("Zdravo, Ana!"), h);
        // dugme: link sa inline stilom, tekst "Uđi u GFS"
        Matcher dugme = Pattern.compile("<a href=\"" + Pattern.quote(LINK) + "\"[^>]*style=\"[^\"]+\"[^>]*>Uđi u GFS</a>")
                .matcher(h);
        assertTrue(dugme.find(), h);
        assertEquals(1, h.split(Pattern.quote(TOKEN), -1).length - 1, "token samo u dugmetu");
        assertTrue(h.contains("„Uvod u primenu računara“"), h);
        assertTrue(h.contains("Link važi do 23. 12. 2026."), h);
        assertTrue(h.contains("src=\"https://gfs.example.test/assets/images/mejl-logo.png\""), h);
    }

    @Test
    void dobrodoslicaPredmetiImeIBezIndeksa() {
        String dva = dobrodoslica(null, "GD5", 2025, List.of("A", "B")).telo();
        assertTrue(dva.startsWith("Zdravo!\n\n"), dva);
        assertTrue(dva.contains("Subotica, za predmete „A“ i „B“.\n\n"), dva);
        assertTrue(dva.contains("upiši smer GD, broj 5 i godinu 2025,"), dva);

        String tri = dobrodoslica("Ana", "GD5", 2025, List.of("A", "B", "C")).telo();
        assertTrue(tri.contains("za predmete „A“, „B“ i „C“.\n\n"), tri);

        // bez predmeta nema rečenice o predmetu
        String bez = dobrodoslica("Ana", "GD5", 2025, List.of()).telo();
        assertTrue(bez.contains("na Građevinskom fakultetu Subotica.\n\n"), bez);
        assertFalse(bez.contains("za predmet"), bez);

        // indeks koji nije javni oblik (null): opšta rečenica bez broja i godine
        String opste = dobrodoslica("Ana", null, 2025, List.of("A")).telo();
        assertTrue(opste.contains("Kasnije, ili sa drugog uređaja: otvori https://gfs.example.test/student, upiši svoj broj "
                + "indeksa i godinu upisa, pa upiši kod koji ti stigne na ovaj mejl."), opste);
        assertFalse(opste.contains("upiši smer"), opste);
    }

    @Test
    void dobrodoslicaEskejpujeImeIPredmeteUHtmlu() {
        MejlPoruka p = dobrodoslica("<b>Ana</b>&", "GD5", 2025, List.of("<i>X</i> & Y"));
        assertFalse(p.html().contains("<b>Ana</b>"), p.html());
        assertTrue(p.html().contains("&lt;b&gt;Ana&lt;/b&gt;&amp;"), p.html());
        assertFalse(p.html().contains("<i>X</i>"), p.html());
        assertTrue(p.html().contains("„&lt;i&gt;X&lt;/i&gt; &amp; Y“"), p.html());
    }

    @Test
    void sablonBezDugmetaNemaLink() {
        MejlPoruka p = new MejlPoruke(FRONT).kod("ana@example.test", "Ana", "042917", 10, false);
        assertFalse(p.html().contains("<a "), p.html());
    }

    @Test
    void obavestenjeNastavnikuZadrzavaTekstIDobijaHtml() {
        String telo = "Student ne dobija kod.\n\nIndeks: GD5/2026\nIP: 192.0.2.1";
        MejlPoruka p = new MejlPoruke(FRONT).nastavniku("nastavnik@example.test", "GFS: obaveštenje", telo);
        assertEquals(telo, p.telo());
        assertTrue(p.html().contains("Student ne dobija kod."));
        assertTrue(p.html().contains("Indeks: GD5/2026 · IP: 192.0.2.1"), p.html());
    }
}
