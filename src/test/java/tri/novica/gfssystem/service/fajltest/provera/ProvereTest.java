package tri.novica.gfssystem.service.fajltest.provera;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import tri.novica.gfssystem.dto.fajltest.DeoZahteva;
import tri.novica.gfssystem.dto.fajltest.Sidra;
import tri.novica.gfssystem.dto.fajltest.SidroNaslova;
import tri.novica.gfssystem.dto.fajltest.SidroTeksta;
import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.dto.fajltest.Zahtev;
import tri.novica.gfssystem.dto.fajltest.ZahtevNalaza;
import tri.novica.gfssystem.entity.fajltest.StanjeZahteva;
import tri.novica.gfssystem.entity.fajltest.VrstaProvere;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument;
import tri.novica.gfssystem.service.fajltest.docx.GraditeljDocx;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static tri.novica.gfssystem.service.fajltest.docx.GraditeljDocx.*;

/** Svaka stavka svake vrste provere: pun, delimičan i nulti slučaj (spec 6.5). */
class ProvereTest {
    private static final Sidra SIDRA = new Sidra(List.of(new SidroTeksta("Građevinski fakultet", false), new SidroTeksta("Student:", true)), "Snimanje terena dronom",
            List.of(new SidroNaslova("Uvod", 1, "1"), new SidroNaslova("Dron i kamera", 2, "1.1"), new SidroNaslova("Zaključak", 1, "2"),
                    new SidroNaslova("Literatura", 1, null)),
            List.of(new SidroTeksta("proveriti baterije", false), new SidroTeksta("izmeriti tačke", false)), 1, 1, "Slika", "Tabela");
    private static final String CENTAR = jc("center");
    private static final String TNR = "<w:rFonts w:ascii=\"Times New Roman\" w:hAnsi=\"Times New Roman\"/><w:sz w:val=\"24\"/>";
    private static final String DOBAR_PASUS = "<w:spacing w:line=\"360\" w:lineRule=\"auto\"/>" + jc("both");
    private static final String REC = "Dron leti po zadatoj putanji.";

    private static Map<String, StavkaNalaza> stavke(VrstaProvere vrsta, GraditeljDocx g, DocxDokument pocetni) {
        ZahtevNalaza z = Pregledac.pregledaj(g.procitaj(), pocetni, SIDRA, List.of(new Zahtev(1, "Z", "O", 10.0, false, vrsta, Map.of(), null)), "test").getFirst();
        assertThat(z.stanje()).isEqualTo(StanjeZahteva.OCENJENO);
        return z.stavke().stream().collect(java.util.stream.Collectors.toMap(StavkaNalaza::kljuc, s -> s));
    }

    private static Map<String, StavkaNalaza> stavke(VrstaProvere vrsta, GraditeljDocx g) {
        return stavke(vrsta, g, new GraditeljDocx().p("Uvod").p("").p(" Uvučen pasus.").procitaj());
    }

    private static double udeo(VrstaProvere vrsta, GraditeljDocx g, String kljuc) {
        return stavke(vrsta, g).get(kljuc).udeo();
    }

    // ---------------------------------------------------------------- STRANA_I_TEKST

    private static String tekst(String pPr, String rPr) {
        return pasusSa(pPr, run(rPr, REC));
    }

    @Test
    void stranaITekst() {
        GraditeljDocx dobar = new GraditeljDocx().p("Uvod").dodaj(tekst(DOBAR_PASUS, TNR));
        assertThat(stavke(VrstaProvere.STRANA_I_TEKST, dobar).values()).extracting(StavkaNalaza::udeo).containsOnly(1.0);
        Map<String, StavkaNalaza> pola = stavke(VrstaProvere.STRANA_I_TEKST, new GraditeljDocx().p("Uvod").dodaj(tekst(DOBAR_PASUS, TNR)).dodaj(tekst("", ""))
                .poslednjaSekcija(sekcija("", 1417, 1417, 1417, 1798)));
        assertThat(pola.get("margine").udeo()).isEqualTo(0.75);
        assertThat(pola.get("margine").nadjeno()).isEqualTo("Nije 2,5 cm (1\"): leva 3,17 cm (1,25\"); ostale su dobre.");
        assertThat(List.of("font", "velicina", "prored", "poravnanje")).allSatisfy(k -> assertThat(pola.get(k).udeo()).isEqualTo(0.5));
        assertThat(pola.get("font").nadjeno()).isEqualTo("50 % teksta ima Times New Roman; u ostatku je: Calibri.");
        assertThat(pola.get("velicina").primeri()).containsExactly(REC);
        Map<String, StavkaNalaza> nista = stavke(VrstaProvere.STRANA_I_TEKST, new GraditeljDocx().p("Uvod").p(REC));
        assertThat(List.of("font", "velicina", "prored", "poravnanje")).allSatisfy(k -> assertThat(nista.get(k).udeo()).isZero());
    }

    /** Word u učionici prikazuje inče: jedan inč (2,54 cm) je tražena margina, i nalaz ga tako i piše. */
    @Test
    void margineOdJednogIncaSuDobre() {
        StavkaNalaza s = stavke(VrstaProvere.STRANA_I_TEKST, new GraditeljDocx().p("Uvod").dodaj(tekst(DOBAR_PASUS, TNR))
                .poslednjaSekcija(sekcija("", 1440, 1440, 1440, 1440))).get("margine");
        assertThat(s.udeo()).isEqualTo(1);
        assertThat(s.naziv()).isEqualTo("Margine 2,5 cm (1\") sa sve četiri strane");
        assertThat(s.nadjeno()).isEqualTo("Sve četiri margine su 2,5 cm (1\").");
    }

    @Test
    void devedesetProcenataTekstaJeCeoTekst() {
        GraditeljDocx g = new GraditeljDocx().p("Uvod");
        for (int i = 0; i < 9; i++) g.dodaj(tekst(DOBAR_PASUS, TNR));
        assertThat(udeo(VrstaProvere.STRANA_I_TEKST, g.dodaj(tekst("", "")), "font")).isEqualTo(1);
    }

    @Test
    void proredTacnoOsamnaestTacakaNijeJedanIPo() {
        StavkaNalaza s = stavke(VrstaProvere.STRANA_I_TEKST, new GraditeljDocx().p("Uvod").dodaj(tekst("<w:spacing w:line=\"360\" w:lineRule=\"exact\"/>", TNR))).get("prored");
        assertThat(s.udeo()).isZero();
        assertThat(s.nadjeno()).contains("tačno 18 pt");
    }

    // ---------------------------------------------------------------- CISCENJE

    /** Oduzima se deo mane koji je ostao, prema onome koliko je bilo u početnom fajlu. */
    @ParameterizedTest
    @CsvSource({"0,1", "1,0.9", "5,0.5", "10,0", "14,0"})
    void prazniPasusi(int praznih, double udeo) {
        GraditeljDocx pocetni = new GraditeljDocx().p("Uvod"), g = new GraditeljDocx().p("").p("Uvod").p(REC);
        for (int i = 0; i < 10; i++) pocetni.p("").p(REC);
        for (int i = 0; i < praznih; i++) g.p("").p(REC);
        assertThat(stavke(VrstaProvere.CISCENJE, g, pocetni.procitaj()).get("prazniPasusi").udeo()).isEqualTo(udeo);
    }

    @ParameterizedTest
    @CsvSource({"0,1", "1,0.5", "2,0"})
    void razmaciNaPocetku(int uvlaka, double udeo) {
        GraditeljDocx pocetni = new GraditeljDocx().p("Uvod").p("  " + REC).p("  " + REC), g = new GraditeljDocx().p("Uvod").p(REC);
        for (int i = 0; i < uvlaka; i++) g.p("  " + REC);
        assertThat(stavke(VrstaProvere.CISCENJE, g, pocetni.procitaj()).get("razmaciNaPocetku").udeo()).isEqualTo(udeo);
    }

    @Test
    void manaKojeNijeBiloUPocetnomSeNeOcenjuje() {
        assertThat(stavke(VrstaProvere.CISCENJE, new GraditeljDocx().p("Uvod"), new GraditeljDocx().p("Uvod").p("").p(REC).procitaj())).containsOnlyKeys("prazniPasusi");
    }

    @Test
    void obaveznanPasusIzaTabeleNaKrajuNijePrazanRed() {
        assertThat(udeo(VrstaProvere.CISCENJE, new GraditeljDocx().p("Uvod").dodaj(tabela("", "")).p(""), "prazniPasusi")).isEqualTo(1);
    }

    // ---------------------------------------------------------------- NASLOVNA

    private static String krupno() {
        return pasusSa(CENTAR, run("<w:sz w:val=\"40\"/>", "Snimanje terena dronom"));
    }

    @Test
    void naslovna() {
        Map<String, StavkaNalaza> puna = stavke(VrstaProvere.NASLOVNA, new GraditeljDocx().p(CENTAR, "Građevinski fakultet").dodaj(krupno()).p(CENTAR, "Student: Ana")
                .dodaj(pasusSa("", PRELOM)).p("Uvod"));
        assertThat(puna.values()).extracting(StavkaNalaza::udeo).containsOnly(1.0);
        Map<String, StavkaNalaza> losa = stavke(VrstaProvere.NASLOVNA, new GraditeljDocx().p("Građevinski fakultet").p("Snimanje terena dronom").p(CENTAR, "Student: Ana")
                .p("").p("").p("Uvod"));
        assertThat(losa.get("centrirano").udeo()).isEqualTo(0.5);
        assertThat(losa.get("naslovKrupno").udeo()).isZero();
        assertThat(losa.get("prelom").udeo()).isZero();
        assertThat(losa.get("prelom").nadjeno()).isEqualTo("Naslovna je odvojena praznim redovima (2), ne prelomom.");
        assertThat(udeo(VrstaProvere.NASLOVNA, new GraditeljDocx().p("Građevinski fakultet").p("Student: Ana").p("Uvod"), "centrirano")).isZero();
    }

    @Test
    void naslovnaOdvojenaPrelomomSekcijeIliPageBreakBefore() {
        assertThat(udeo(VrstaProvere.NASLOVNA, new GraditeljDocx().p("Student: Ana").p(sekcija(""), "").p("Uvod"), "prelom")).isEqualTo(1);
        assertThat(udeo(VrstaProvere.NASLOVNA, new GraditeljDocx().p("Student: Ana").p("<w:pageBreakBefore/>", "Uvod"), "prelom")).isEqualTo(1);
    }

    @Test
    void prelomTekPosleSadrzajaNeOdvajaNaslovnu() {
        assertThat(udeo(VrstaProvere.NASLOVNA, new GraditeljDocx().p("Student: Ana").p("Sadržaj").dodaj(pasusSa("", polje("TOC", run("", "Uvod\t1")) + PRELOM)).p("Uvod"), "prelom")).isZero();
    }

    // ---------------------------------------------------------------- NASLOVI

    private static String naslov(int nivo, String tekst) {
        return pasusSa(stil("Naslov" + nivo), run("<w:color w:val=\"000000\"/>", tekst));
    }

    private static GraditeljDocx dobriNaslovi(GraditeljDocx g) {
        return g.dodaj(naslov(1, "Uvod")).p(REC).dodaj(naslov(2, "Dron i kamera")).p(REC).dodaj(naslov(1, "Zaključak")).dodaj(naslov(1, "Literatura"));
    }

    @Test
    void naslovi() {
        assertThat(stavke(VrstaProvere.NASLOVI, dobriNaslovi(new GraditeljDocx())).values()).extracting(StavkaNalaza::udeo).containsOnly(1.0);
        Map<String, StavkaNalaza> s = stavke(VrstaProvere.NASLOVI, new GraditeljDocx().p(stil("Naslov1"), "1. Uvod").dodaj(naslov(1, "DRON I KAMERA")).p("Zaključak"));
        assertThat(s.get("stil").udeo()).isEqualTo((1 + 0.5 + 0 + 0) / 4);
        assertThat(s.get("stil").nadjeno()).contains("„Dron i kamera” je Heading 1, traži se Heading 2").contains("Naslov „Literatura” nije pronađen u dokumentu.");
        assertThat(s.get("crni").udeo()).isEqualTo(0.25);
        assertThat(s.get("crni").nadjeno()).isEqualTo("Nisu crni: „Uvod”. „Zaključak” nije naslov (bez stila Heading), pa se boja ne gleda."
                + " Naslov „Literatura” nije pronađen u dokumentu.");
        assertThat(s.get("bezBrojaIVelikih").udeo()).isZero();
    }

    @Test
    void bojaITekstSeGledajuSamoNaNaslovu() {
        Map<String, StavkaNalaza> obican = stavke(VrstaProvere.NASLOVI, new GraditeljDocx().p("Uvod").p("Dron i kamera").p("Zaključak").p("Literatura"));
        assertThat(obican.values()).extracting(StavkaNalaza::udeo).containsOnly(0.0);
        assertThat(obican.get("crni").nadjeno())
                .isEqualTo("„Uvod”, „Dron i kamera”, „Zaključak”, „Literatura” nisu naslovi (bez stila Heading), pa se boja ne gleda.");
        // Pogrešan nivo i nivo bez stila jesu naslovi, pa se boja i tekst broje.
        Map<String, StavkaNalaza> s = stavke(VrstaProvere.NASLOVI, new GraditeljDocx().dodaj(naslov(2, "Uvod")).p("<w:outlineLvl w:val=\"1\"/>", "Dron i kamera")
                .p("Zaključak").dodaj(naslov(1, "Literatura")));
        assertThat(s.get("stil").udeo()).isEqualTo(0.5);
        assertThat(s.get("crni").udeo()).isEqualTo(0.75);
        assertThat(s.get("bezBrojaIVelikih").udeo()).isEqualTo(0.75);
        assertThat(s.get("bezBrojaIVelikih").nadjeno()).isEqualTo("Ostali naslovi su u redu. „Zaključak” nije naslov (bez stila Heading), pa se tekst ne gleda.");
    }

    // ---------------------------------------------------------------- SADRZAJ

    private static final String STAVKE = run("", "1\tUvod\t1 Dron i kamera\t1 Zaključak\t2 Literatura\t3");

    private static String sadrzaj(String stavke) {
        return pasusSa(stil("TOC1"), polje(" TOC \\o \"1-3\" \\h ", stavke));
    }

    private static final String NOVA_STRANA = pasusSa("", PRELOM);

    @Test
    void sadrzaj() {
        GraditeljDocx pun = new GraditeljDocx().p("Student: Ana").dodaj(NOVA_STRANA).p("Sadržaj")
                .dodaj(redovi("Uvod\t1", "Dron i kamera\t1", "Zaključak\t2", "Literatura\t3")).dodaj(NOVA_STRANA);
        assertThat(stavke(VrstaProvere.SADRZAJ, dobriNaslovi(pun)).values()).extracting(StavkaNalaza::udeo).containsOnly(1.0);

        GraditeljDocx delimican = new GraditeljDocx().p("Student: Ana").dodaj(NOVA_STRANA).dodaj(sadrzaj(run("", "Uvod\t1 Dron i kamera\t1 Zaključak\t2")));
        Map<String, StavkaNalaza> d = stavke(VrstaProvere.SADRZAJ, dobriNaslovi(delimican));
        assertThat(d.get("mesto").udeo()).isEqualTo(0.5);
        assertThat(d.get("osvezen").udeo()).isEqualTo(0.5);
        assertThat(d.get("osvezen").nadjeno()).isEqualTo("U sadržaju nedostaje: „Literatura”.");

        Map<String, StavkaNalaza> uTelu = stavke(VrstaProvere.SADRZAJ, dobriNaslovi(new GraditeljDocx()).dodaj(sadrzaj(run("", "No table of contents entries found."))));
        assertThat(uTelu.get("polje").udeo()).isEqualTo(0.5);
        assertThat(uTelu.get("mesto").udeo()).isZero();
        assertThat(uTelu.get("osvezen").udeo()).isZero();
    }

    private static double osvezen(GraditeljDocx g) {
        return udeo(VrstaProvere.SADRZAJ, g, "osvezen");
    }

    private static String redovi(String... stavke) {
        return pasusSa(stil("TOC1"), pocetakPolja(" TOC \\o \"1-3\" ") + run("", stavke[0])) + java.util.Arrays.stream(stavke).skip(1)
                .map(s -> pasusSa(stil("TOC1"), run("", s))).collect(java.util.stream.Collectors.joining()) + pasusSa("", KRAJ_POLJA);
    }

    private static GraditeljDocx numerisaniNaslovi(GraditeljDocx g) {
        return g.numerisanje(NIVOI).p(stil("Naslov1") + num(0), "Uvod").p(stil("Naslov2") + num(1), "Dron i kamera").p(stil("Naslov1") + num(0), "Zaključak").p(stil("Naslov1"), "Literatura");
    }

    @Test
    void sadrzajKojiNijeOsvezenPosleNumerisanjaNosiPola() {
        assertThat(osvezen(numerisaniNaslovi(new GraditeljDocx().dodaj(redovi("1.\tUvod\t1", "1.1.\tDron i kamera\t1", "2.\tZaključak\t2", "Literatura\t3"))))).isEqualTo(1);
        StavkaNalaza s = stavke(VrstaProvere.SADRZAJ, numerisaniNaslovi(new GraditeljDocx().dodaj(redovi("Uvod\t1", "Dron i kamera\t1", "Zaključak\t2", "Literatura\t3")))).get("osvezen");
        assertThat(s.udeo()).isEqualTo(0.5);
        assertThat(s.nadjeno()).isEqualTo("Svi naslovi su u sadržaju, ali nije osvežen posle poslednjih izmena: broj ili tekst naslova nije isti kao u radu"
                + " („Uvod”, „Dron i kamera”, „Zaključak”).");
        assertThat(osvezen(numerisaniNaslovi(new GraditeljDocx().dodaj(redovi("1.\tUvod\t1", "1.1.\tDron i kamera\t1", "3.\tZaključak\t2", "Literatura\t3"))))).isEqualTo(0.75);
    }

    @Test
    void sadrzajSaStaromStranomUvodaNosiPola() {
        for (int strana : new int[]{1, 3}) {
            GraditeljDocx g = dobriNaslovi(new GraditeljDocx().dodaj(redovi("Uvod\t" + strana, "Dron i kamera\t1", "Zaključak\t2", "Literatura\t3")).p(sekcija(""), ""))
                    .poslednjaSekcija(sekcija("<w:pgNumType w:start=\"1\"/>"));
            assertThat(osvezen(g)).isEqualTo(strana == 1 ? 1 : 0.5);
        }
        // Bez zadatog početka brojanja strana se ne zna, pa se ni ne ocenjuje.
        assertThat(osvezen(dobriNaslovi(new GraditeljDocx().dodaj(redovi("Uvod\t3", "Dron i kamera\t3", "Zaključak\t4", "Literatura\t5")).p(sekcija(""), "")))).isEqualTo(1);
    }

    @Test
    void otkucanSadrzaj() {
        Map<String, StavkaNalaza> s = stavke(VrstaProvere.SADRZAJ, dobriNaslovi(new GraditeljDocx().p("Uvod......... 1").p("Zaključak\t2")));
        assertThat(s.values()).extracting(StavkaNalaza::udeo).containsOnly(0.0);
        assertThat(s.get("polje").nadjeno()).startsWith("Sadržaj je otkucan");
    }

    // ---------------------------------------------------------------- BROJEVI_STRANA

    private static final String PODNOZJE = "<w:footerReference w:type=\"default\" r:id=\"rIdF\"/>";

    @Test
    void brojeviStrana() {
        GraditeljDocx pun = new GraditeljDocx().podnozje("rIdF", PODNOZJE_SA_BROJEM).p("Student: Ana").p(sekcija(""), "")
                .poslednjaSekcija(sekcija(PODNOZJE + "<w:pgNumType w:start=\"1\"/>"));
        assertThat(stavke(VrstaProvere.BROJEVI_STRANA, dobriNaslovi(pun)).values()).extracting(StavkaNalaza::udeo).containsOnly(1.0);

        GraditeljDocx svuda = new GraditeljDocx().podnozje("rIdF", PODNOZJE_SA_BROJEM).p("Student: Ana").p(sekcija(PODNOZJE), "").p("Predgovor");
        Map<String, StavkaNalaza> s = stavke(VrstaProvere.BROJEVI_STRANA, dobriNaslovi(svuda));
        assertThat(s.get("sekcija").udeo()).isEqualTo(0.5);
        assertThat(s.get("teloImaBroj").udeo()).isEqualTo(1);
        assertThat(s.get("prednjiBezBroja").udeo()).isZero();
        assertThat(s.get("pocinjeOdJedan").udeo()).isZero();

        assertThat(stavke(VrstaProvere.BROJEVI_STRANA, dobriNaslovi(new GraditeljDocx().p("Student: Ana"))).values()).extracting(StavkaNalaza::udeo).containsOnly(0.0);
    }

    // ---------------------------------------------------------------- TABELA

    private static String tabela(String tblPr, String rPr) {
        return "<w:tbl><w:tblPr>" + tblPr + "</w:tblPr><w:tr><w:tc>" + pasusSa("", run(rPr, "Kolona")) + "</w:tc><w:tc>" + pasusSa("", run("<w:b/>", "Druga k"))
                + "</w:tc></w:tr><w:tr><w:tc>" + pasus("", "1") + "</w:tc></w:tr></w:tbl>";
    }

    @Test
    void tabela() {
        Map<String, StavkaNalaza> puna = stavke(VrstaProvere.TABELA, new GraditeljDocx().p("Uvod").dodaj(natpis("Tabela", 1, "Dronovi")).p("").dodaj(tabela(CENTAR, "<w:b/>")));
        assertThat(puna.values()).extracting(StavkaNalaza::udeo).containsOnly(1.0);
        Map<String, StavkaNalaza> pola = stavke(VrstaProvere.TABELA, new GraditeljDocx().p("Uvod").dodaj(tabela("<w:tblW w:w=\"5000\" w:type=\"pct\"/>", "")).dodaj(natpis("Tabela", 1, "Dronovi")));
        assertThat(pola.get("zaglavljePodebljano").udeo()).isEqualTo(0.5);
        assertThat(pola.get("centrirana").udeo()).isEqualTo(1);
        assertThat(pola.get("natpis").udeo()).isEqualTo(0.5);
        Map<String, StavkaNalaza> rucni = stavke(VrstaProvere.TABELA, new GraditeljDocx().p("Uvod").p("Tabela 1. Dronovi").dodaj(tabela("<w:tblW w:w=\"4000\" w:type=\"dxa\"/>", "")));
        assertThat(rucni.get("natpis").udeo()).isEqualTo(0.25);
        assertThat(rucni.get("centrirana").udeo()).isZero();
        assertThat(stavke(VrstaProvere.TABELA, new GraditeljDocx().p("Uvod")).values()).extracting(StavkaNalaza::udeo).containsOnly(0.0);
    }

    @Test
    void drugaOznakaNatpisaSeKazeBezOduzimanja() {
        StavkaNalaza s = stavke(VrstaProvere.TABELA, new GraditeljDocx().p("Uvod").dodaj(natpis("Table", 1, "Dronovi")).dodaj(tabela("", ""))).get("natpis");
        assertThat(s.udeo()).isEqualTo(1);
        assertThat(s.nadjeno()).contains("„Table”, traži se „Tabela”");
    }

    @Test
    void natpisPogresneVrsteIliUStiluNaslovaNosiManje() {
        String naslovniNatpis = natpis("Tabela", 1, "Dronovi").replace(stil("Caption"), stil("Naslov1"));
        StavkaNalaza stil = stavke(VrstaProvere.TABELA, new GraditeljDocx().p("Uvod").dodaj(naslovniNatpis).dodaj(tabela("", ""))).get("natpis");
        assertThat(stil.udeo()).isEqualTo(0.85);
        assertThat(stil.nadjeno()).isEqualTo("Iznad tabele stoji automatski natpis. Natpis je u stilu naslova (Heading 1), pa ulazi u sadržaj i numerisanje naslova.");
        StavkaNalaza oznaka = stavke(VrstaProvere.TABELA, new GraditeljDocx().p("Uvod").dodaj(natpis("Figure", 1, "Dronovi")).dodaj(tabela("", ""))).get("natpis");
        assertThat(oznaka.udeo()).isEqualTo(0.5);
        assertThat(oznaka.nadjeno()).contains("Oznaka natpisa je „Figure”, a to je oznaka za sliku.");
        assertThat(udeo(VrstaProvere.SLIKE, saSlikom(200_000, true, CENTAR).dodaj(natpis("Table", 1, "Dron")), "natpis")).isEqualTo(0.5);
        assertThat(udeo(VrstaProvere.SLIKE, saSlikom(200_000, true, CENTAR).dodaj(natpis("Figure", 1, "Dron")), "natpis")).isEqualTo(1);
    }

    @Test
    void natpisSlikePredTabelomNijeNatpisTabele() {
        assertThat(udeo(VrstaProvere.TABELA, new GraditeljDocx().png("rIdA", 200, 100).p("Uvod").dodaj(pasusSa("", slika("rIdA", 200, 100, true)))
                .dodaj(natpis("Slika", 1, "Dron")).dodaj(tabela("", "")), "natpis")).isZero();
    }

    // ---------------------------------------------------------------- SLIKE

    private static GraditeljDocx saSlikom(int cx, boolean uRedu, String pPr) {
        return new GraditeljDocx().png("rIdA", 200, 100).p("Uvod").dodaj(pasusSa(pPr, slika("rIdA", cx, 100_000, uRedu)));
    }

    @Test
    void slike() {
        assertThat(stavke(VrstaProvere.SLIKE, saSlikom(204_000, true, CENTAR).dodaj(natpis("Slika", 1, "Dron")).p("Slika 1 prikazuje dron.")).values())
                .extracting(StavkaNalaza::udeo).containsOnly(1.0);
        Map<String, StavkaNalaza> losa = stavke(VrstaProvere.SLIKE, saSlikom(300_000, false, CENTAR).p("slika 1 - dron"));
        assertThat(losa.get("uRedu").udeo()).isZero();
        assertThat(losa.get("centrirana").udeo()).isZero();
        assertThat(losa.get("neiskrivljena").udeo()).isZero();
        assertThat(losa.get("neiskrivljena").nadjeno()).contains("razvučena u širinu za 50 %");
        assertThat(losa.get("natpis").udeo()).isEqualTo(0.25);
        assertThat(losa.get("bezRucnog").udeo()).isZero();
        assertThat(stavke(VrstaProvere.SLIKE, new GraditeljDocx().p("Uvod")).values()).extracting(StavkaNalaza::udeo).containsOnly(0.0);
    }

    @Test
    void slikaSirokaKolikoTekstVaziKaoCentrirana() {
        // Tekst je širok 9072 dvadesetine tačke = 5.760.720 EMU.
        for (int[] x : new int[][]{{5_760_720, 1}, {5_700_000, 1}, {5_040_000, 0}, {6_200_000, 1}})
            assertThat(udeo(VrstaProvere.SLIKE, new GraditeljDocx().png("rIdA", 200, 100).p("Uvod").dodaj(pasusSa("", slika("rIdA", x[0], x[0] / 2, true))), "centrirana")).isEqualTo(x[1]);
        assertThat(udeo(VrstaProvere.SLIKE, new GraditeljDocx().png("rIdA", 200, 100).p("Uvod").dodaj(pasusSa("", slika("rIdA", 5_760_720, 2_880_360, false))), "centrirana")).isZero();
    }

    @Test
    void slikaBezIkakvogNatpisaNemaPoenZaObrisanRucni() {
        Map<String, StavkaNalaza> s = stavke(VrstaProvere.SLIKE, saSlikom(200_000, true, CENTAR).p(REC));
        assertThat(s.get("natpis").udeo()).isZero();
        assertThat(s.get("bezRucnog").udeo()).isZero();
        assertThat(s.get("bezRucnog").nadjeno()).isEqualTo("Slika po redu 1 nema automatski natpis, pa se ručni ne gleda.");
    }

    @Test
    void natpisIznadSlikeIDuplRucniNatpis() {
        GraditeljDocx g = new GraditeljDocx().png("rIdA", 200, 100).p("Uvod").dodaj(natpis("Slika", 1, "Dron")).dodaj(pasusSa(CENTAR, slika("rIdA", 200, 100, true))).p(REC);
        assertThat(udeo(VrstaProvere.SLIKE, g, "natpis")).isEqualTo(0.5);
        assertThat(udeo(VrstaProvere.SLIKE, g, "bezRucnog")).isEqualTo(1);
        Map<String, StavkaNalaza> dupli = stavke(VrstaProvere.SLIKE, saSlikom(200_000, true, CENTAR).dodaj(natpis("Slika", 1, "Dron")).p("Slika 1 - dron"));
        assertThat(dupli.get("natpis").udeo()).isEqualTo(1);
        assertThat(dupli.get("bezRucnog").udeo()).isZero();
    }

    // ---------------------------------------------------------------- NUMERACIJA_NASLOVA

    private static final String NIVOI = """
            <w:abstractNum w:abstractNumId="0"><w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:lvlText w:val="%1."/></w:lvl>
            <w:lvl w:ilvl="1"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:lvlText w:val="%1.%2."/></w:lvl></w:abstractNum><w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num>""";

    private static String num(int nivo) {
        return "<w:numPr><w:ilvl w:val=\"" + nivo + "\"/><w:numId w:val=\"1\"/></w:numPr>";
    }

    @Test
    void numeracijaNaslova() {
        assertThat(stavke(VrstaProvere.NUMERACIJA_NASLOVA, new GraditeljDocx().numerisanje(NIVOI).p(num(0), "Uvod").p(num(1), "Dron i kamera").p(num(0), "Zaključak").p("Literatura"))
                .values()).extracting(StavkaNalaza::udeo).containsOnly(1.0);
        Map<String, StavkaNalaza> pola = stavke(VrstaProvere.NUMERACIJA_NASLOVA, new GraditeljDocx().numerisanje(NIVOI).p(num(0), "Uvod").p(num(0), "Dron i kamera").p(num(0), "Zaključak")
                .p(num(0), "Literatura"));
        assertThat(pola.get("automatski").udeo()).isEqualTo(1);
        assertThat(pola.get("poNivoima").udeo()).isEqualTo(0.667);
        assertThat(pola.get("poNivoima").nadjeno()).isEqualTo("„Dron i kamera” prikazuje 2., a po redu je 1.1.");
        assertThat(pola.get("bezBroja").udeo()).isZero();
        assertThat(stavke(VrstaProvere.NUMERACIJA_NASLOVA, new GraditeljDocx().p("1 Uvod").p("1.1 Dron i kamera").p("2 Zaključak").p("Literatura")).values())
                .extracting(StavkaNalaza::udeo).containsOnly(0.0);
    }

    @Test
    void numeracijaPomerenaZbogNaslovaSadrzaja() {
        Map<String, StavkaNalaza> s = stavke(VrstaProvere.NUMERACIJA_NASLOVA, new GraditeljDocx().numerisanje(NIVOI).p("Student: Ana").p(num(0), "Contents")
                .p(num(0), "Uvod").p(num(1), "Dron i kamera").p(num(0), "Zaključak").p("Literatura"));
        assertThat(s.get("automatski").udeo()).isEqualTo(1);
        assertThat(s.get("poNivoima").udeo()).isEqualTo(0.5);
        assertThat(s.get("bezBroja").udeo()).isEqualTo(1);
        assertThat(s.get("poNivoima").nadjeno()).isEqualTo("Brojevi su pomereni za 1: ispred naslova „Uvod” numerisan je i pasus „Contents” (prikazuje 1). "
                + "Skini broj sa njega, kao sa naslova „Literatura”.");
        // Pomeranje bez uzroka ispred: niz ne počinje od 1.
        Map<String, StavkaNalaza> start = stavke(VrstaProvere.NUMERACIJA_NASLOVA, new GraditeljDocx()
                .numerisanje(NIVOI.replaceFirst("w:start w:val=\"1\"", "w:start w:val=\"3\"")).p(num(0), "Uvod").p(num(1), "Dron i kamera").p(num(0), "Zaključak"));
        assertThat(start.get("poNivoima").udeo()).isEqualTo(0.5);
        assertThat(start.get("poNivoima").nadjeno()).startsWith("Brojevi su pomereni za 2: numerisanje ne počinje od 1");
    }

    @Test
    void jedanPogresanBrojNePovlaciOstale() {
        // Numerisan pasus posle Uvoda pomera samo Zaključak.
        Map<String, StavkaNalaza> neki = stavke(VrstaProvere.NUMERACIJA_NASLOVA, new GraditeljDocx().numerisanje(NIVOI).p(num(0), "Uvod").p(num(1), "Dron i kamera")
                .p(num(0), "Višak").p(num(0), "Zaključak").p("Literatura"));
        assertThat(neki.get("automatski").udeo()).isEqualTo(1);
        assertThat(neki.get("poNivoima").udeo()).isEqualTo(0.667);
        assertThat(neki.get("poNivoima").nadjeno()).isEqualTo("„Zaključak” prikazuje 3., a po redu je 2.");
        Map<String, StavkaNalaza> uzPomeraj = stavke(VrstaProvere.NUMERACIJA_NASLOVA, new GraditeljDocx().numerisanje(NIVOI).p(num(0), "Contents").p(num(0), "Uvod")
                .p(num(1), "Dron i kamera").p(num(0), "Višak").p(num(0), "Zaključak").p("Literatura"));
        assertThat(uzPomeraj.get("poNivoima").udeo()).isEqualTo(0.333);
    }

    /** Pogrešan nivo se oduzima samo u {@code NASLOVI}: brojevi prate podelu koju je student napravio. */
    @Test
    void pogresanNivoNaslovaNeKaznjavaNumeraciju() {
        GraditeljDocx g = new GraditeljDocx().numerisanje(NIVOI).p(stil("Naslov1") + num(0), "Uvod").p(stil("Naslov1") + num(0), "Dron i kamera")
                .p(stil("Naslov2") + num(1), "Zaključak").p(stil("Naslov1"), "Literatura");
        assertThat(stavke(VrstaProvere.NUMERACIJA_NASLOVA, g).values()).extracting(StavkaNalaza::udeo).containsOnly(1.0);
        assertThat(udeo(VrstaProvere.NASLOVI, g, "stil")).isEqualTo(0.75);
    }

    @Test
    void naslovBezBrojaOduzimaSrazmerno() {
        Map<String, StavkaNalaza> s = stavke(VrstaProvere.NUMERACIJA_NASLOVA, new GraditeljDocx().numerisanje(NIVOI).p(num(0), "Uvod").p("Dron i kamera").p(num(0), "Zaključak").p("Literatura"));
        assertThat(s.get("automatski").udeo()).isEqualTo(0.667);
        assertThat(s.get("automatski").nadjeno()).isEqualTo("Automatski broj ima 2 od 3 naslova; nemaju ga: „Dron i kamera”.");
        assertThat(s.get("poNivoima").udeo()).isEqualTo(0.667);
        assertThat(s.get("bezBroja").udeo()).isEqualTo(1);
        // Jedan od tri: Literatura nije namerno ostala bez broja.
        assertThat(udeo(VrstaProvere.NUMERACIJA_NASLOVA, new GraditeljDocx().numerisanje(NIVOI).p(num(0), "Uvod").p("Dron i kamera").p("Zaključak").p("Literatura"), "bezBroja")).isZero();
    }

    // ---------------------------------------------------------------- SPISAK_SLIKA

    private static String spisak(String stavke) {
        return pasusSa("", polje(" TOC \\h \\z \\c \"Slika\" ", run("", stavke)));
    }

    @Test
    void spisakSlika() {
        GraditeljDocx pun = dobriNaslovi(new GraditeljDocx().p("Student: Ana").dodaj(sadrzaj(STAVKE)).dodaj(spisak("Slika 1. Dron\t1"))).dodaj(natpis("Slika", 1, "Dron"));
        assertThat(stavke(VrstaProvere.SPISAK_SLIKA, pun).values()).extracting(StavkaNalaza::udeo).containsOnly(1.0);
        GraditeljDocx pola = dobriNaslovi(new GraditeljDocx()).dodaj(natpis("Slika", 1, "Dron")).dodaj(natpis("Slika", 2, "Preklop")).dodaj(spisak("Slika 1. Dron\t1"));
        Map<String, StavkaNalaza> s = stavke(VrstaProvere.SPISAK_SLIKA, pola);
        assertThat(s.get("polje").udeo()).isEqualTo(1);
        assertThat(s.get("mesto").udeo()).isZero();
        assertThat(s.get("osvezen").udeo()).isEqualTo(0.5);
        assertThat(stavke(VrstaProvere.SPISAK_SLIKA, dobriNaslovi(new GraditeljDocx())).values()).extracting(StavkaNalaza::udeo).containsOnly(0.0);
    }

    @Test
    void spisakTabelaIPoljeSamoJedneVrste() {
        String tabele = pasusSa("", polje(" TOC \\h \\z \\c \"Table\" ", run("", "Table 1. Letovi\t1")));
        GraditeljDocx g = dobriNaslovi(new GraditeljDocx().p("Student: Ana").dodaj(sadrzaj(STAVKE)).dodaj(tabele)).dodaj(natpis("Slika", 1, "Dron")).dodaj(natpis("Table", 1, "Letovi"));
        assertThat(stavke(VrstaProvere.SPISAK_TABELA, g).values()).extracting(StavkaNalaza::udeo).containsOnly(1.0);
        Map<String, StavkaNalaza> slike = stavke(VrstaProvere.SPISAK_SLIKA, g);
        assertThat(slike.values()).extracting(StavkaNalaza::udeo).containsOnly(0.0);
        assertThat(slike.get("polje").nadjeno()).isEqualTo("Nema automatskog spiska slika.");
    }

    // ---------------------------------------------------------------- LISTA

    @Test
    void lista() {
        GraditeljDocx puna = new GraditeljDocx().numerisanje(NIVOI).p("Uvod").p(num(0), "proveriti baterije").p(num(0), "izmeriti tačke");
        assertThat(stavke(VrstaProvere.LISTA, puna).values()).extracting(StavkaNalaza::udeo).containsOnly(1.0);
        GraditeljDocx tackice = new GraditeljDocx().numerisanje(NIVOI.replace("\"decimal\"", "\"bullet\"")).p("Uvod").p(num(0), "proveriti baterije").p(num(0), "izmeriti tačke");
        assertThat(stavke(VrstaProvere.LISTA, tackice).values()).extracting(StavkaNalaza::udeo).containsOnly(1.0);
        Map<String, StavkaNalaza> dupli = stavke(VrstaProvere.LISTA, new GraditeljDocx().numerisanje(NIVOI).p("Uvod").p(num(0), "1) proveriti baterije").p(num(0), "izmeriti tačke"));
        assertThat(dupli.get("automatska").udeo()).isEqualTo(1);
        assertThat(dupli.get("bezRucnih").udeo()).isEqualTo(0.5);
        Map<String, StavkaNalaza> pola = stavke(VrstaProvere.LISTA, new GraditeljDocx().numerisanje(NIVOI).p("Uvod").p(num(0), "proveriti baterije").p("2) izmeriti tačke"));
        assertThat(pola.values()).extracting(StavkaNalaza::udeo).containsOnly(0.5);
        assertThat(stavke(VrstaProvere.LISTA, new GraditeljDocx().p("Uvod").p("1) proveriti baterije").p("2) izmeriti tačke")).values())
                .extracting(StavkaNalaza::udeo).containsOnly(0.0);
        assertThat(stavke(VrstaProvere.LISTA, new GraditeljDocx().p("Uvod")).values()).extracting(StavkaNalaza::udeo).containsOnly(0.0);
    }

    // ---------------------------------------------------------------- zahtev iz delova

    private static ZahtevNalaza izDelova(GraditeljDocx g, DeoZahteva... delovi) {
        return Pregledac.pregledaj(g.procitaj(), new GraditeljDocx().p("Uvod").procitaj(), SIDRA, List.of(new Zahtev(1, "Z", "O", 10.0, false, null, null, List.of(delovi))), "test").getFirst();
    }

    @Test
    void zahtevIzDelovaSabiraPoTezini() {
        GraditeljDocx g = new GraditeljDocx().numerisanje(NIVOI).p("Uvod").p(num(0), "proveriti baterije").p(num(0), "izmeriti tačke").dodaj(tabela(CENTAR, ""));
        ZahtevNalaza z = izDelova(g, new DeoZahteva(VrstaProvere.LISTA, 50.0, null, null), new DeoZahteva(VrstaProvere.TABELA, 25.0, null, List.of("zaglavljePodebljano")),
                new DeoZahteva(VrstaProvere.TABELA, 25.0, null, List.of("centrirana")));
        assertThat(z.stavke()).extracting(StavkaNalaza::kljuc).containsExactly("1.automatska", "1.bezRucnih", "2.zaglavljePodebljano", "3.centrirana");
        assertThat(z.stavke()).extracting(StavkaNalaza::tezina).containsExactly(30.0, 20.0, 25.0, 25.0);
        assertThat(z.udeo()).isEqualTo(0.875);
        assertThat(z.poeni()).isEqualTo(8.75);
    }

    @Test
    void samoJedanSpisakNosiPolaDelaZaSpiskove() {
        GraditeljDocx g = dobriNaslovi(new GraditeljDocx().p("Student: Ana").dodaj(sadrzaj(STAVKE)).dodaj(spisak("Slika 1. Dron\t1"))).dodaj(natpis("Slika", 1, "Dron")).dodaj(natpis("Tabela", 1, "Letovi"));
        assertThat(izDelova(g, new DeoZahteva(VrstaProvere.SPISAK_SLIKA, 25.0, null, null), new DeoZahteva(VrstaProvere.SPISAK_TABELA, 25.0, null, null)).poeni()).isEqualTo(5);
    }

    /** Uvoz odbija nepoznatu stavku po {@code kljucevi()}, pa taj spisak mora da bude isti kao ono što provera zaista vraća. */
    @ParameterizedTest
    @EnumSource(VrstaProvere.class)
    void kljuceviSuStavkeKojeProveraVraca(VrstaProvere vrsta) {
        assertThat(stavke(vrsta, dobriNaslovi(new GraditeljDocx())).keySet())
                .containsExactlyInAnyOrderElementsOf(Pregledac.stavke(new DeoZahteva(vrsta, 1.0, null, null)));
    }

    // ---------------------------------------------------------------- udeo zahteva i greška provere

    @ParameterizedTest
    @CsvSource({"0", "0.124", "0.6", "0.667", "0.875", "1"})
    void udeoZahtevaSeNeZaokruzuje(double tacno) {
        assertThat(Pregledac.udeo(List.of(new StavkaNalaza("a", "A", 7, tacno, "", List.of())))).isEqualTo(tacno);
    }

    @Test
    void udeoZahtevaJePonderisanProsekStavki() {
        assertThat(Pregledac.udeo(List.of(new StavkaNalaza("a", "A", 60, 1, "", List.of()), new StavkaNalaza("b", "B", 40, 0.5, "", List.of())))).isEqualTo(0.8);
        assertThat(Pregledac.udeo(List.of(new StavkaNalaza("a", "A", 1, 1, "", List.of()), new StavkaNalaza("b", "B", 1, 1, "", List.of()),
                new StavkaNalaza("c", "C", 1, 0, "", List.of())))).isEqualTo(0.666667);
    }

    @Test
    void poeniZahtevaSuNaDveDecimale() {
        assertThat(Pregledac.poeni(10, 0.6)).isEqualTo(6);
        assertThat(Pregledac.poeni(10, 0.666667)).isEqualTo(6.67);
        assertThat(Pregledac.poeni(2.5, 0.85)).isEqualTo(2.13);
    }

    @Test
    void greskaJedneProvereNeDiraOstale() {
        DocxDokument d = dobriNaslovi(new GraditeljDocx()).procitaj();
        Map<String, Object> los = Map.of("najvisePraznih", "nije broj");
        List<ZahtevNalaza> r = Pregledac.pregledaj(d, d, SIDRA, List.of(new Zahtev(1, "A", "O", 10.0, false, VrstaProvere.CISCENJE, los, null),
                new Zahtev(2, "B", "O", 10.0, false, VrstaProvere.NASLOVI, null, null)), "test");
        assertThat(r).extracting(ZahtevNalaza::stanje).containsExactly(StanjeZahteva.GRESKA_PROVERE, StanjeZahteva.OCENJENO);
        assertThat(r.getFirst().poeni()).isNull();
        assertThat(r.getLast().poeni()).isEqualTo(10);
    }
}
