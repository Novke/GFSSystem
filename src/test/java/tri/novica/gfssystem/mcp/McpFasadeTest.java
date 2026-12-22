package tri.novica.gfssystem.mcp;

import org.junit.jupiter.api.Test;
import tri.novica.gfssystem.mcp.servis.McpAnkete;
import tri.novica.gfssystem.mcp.servis.McpStudenti;
import tri.novica.gfssystem.mcp.servis.McpBanka;
import tri.novica.gfssystem.mcp.servis.McpFajlTest;
import tri.novica.gfssystem.mcp.servis.McpFajlovi;
import tri.novica.gfssystem.mcp.servis.McpOcene;
import tri.novica.gfssystem.mcp.servis.McpIspiti;
import tri.novica.gfssystem.mcp.servis.McpIzvodjenja;
import tri.novica.gfssystem.mcp.servis.McpKontekst;
import tri.novica.gfssystem.mcp.servis.McpNastava;
import tri.novica.gfssystem.mcp.servis.McpPrezentacije;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Skup javnih metoda svake fasade je zakucan (spec MCP 2): nova metoda obara test dok se svesno ne doda ovde (i, ako
 * zove novu metodu servisa, u {@code McpOpsegTest.DOZVOLJENE_METODE}). Ključ je {@code ime(Tip, Tip)} prostih imena.
 */
class McpFasadeTest {

    static final Map<Class<?>, Set<String>> METODE = Map.ofEntries(
            Map.entry(McpKontekst.class, Set.of("kontekst()", "vodic(String)", "preambula(Long)", "domaciTekstovi(Long, int)")),
            Map.entry(McpBanka.class, Set.of("stablo(Long, Namena)", "grupa(Long)", "varijanta(Long, ZahtevSlike, McpPoziv)",
                    "pretraga(BankaFilter, int)", "iskljuceneTeme(Long)", "iskljuciTemu(Long, String, Long, String)",
                    "ukljuciTemu(Long)", "napraviGrupu(GrupaCmd, String)", "izmeniGrupu(Long, GrupaPatch, String)",
                    "izmeniPoljaGrupe(Long, List, String)", "premestiGrupu(Long, PremestiCmd, String)",
                    "obrisiGrupu(Long, String)", "kopirajGrupu(Long, Namena, Long, String)",
                    "ponistiSeriju(String, boolean)",
                    "napraviVarijantu(Long, VarijantaCmd, String, ZahtevSlike, McpPoziv)",
                    "izmeniVarijantu(Long, VarijantaPatch, String, ZahtevSlike, McpPoziv)",
                    "duplirajVarijantu(Long, String)", "obrisiVarijantu(Long, String)",
                    "probaRendera(RenderProbaCmd, ZahtevSlike)", "sacuvajPrilog(byte[], String, String)",
                    "odobriNacrte(List, Long, String, Long, Integer, String)", "povuciOdobrenje(List, String)",
                    "arhivirajVarijante(List, String)", "izmeniNivo(List, Integer, String)")),
            Map.entry(McpPrezentacije.class, Set.of("prezentacije(Long)", "prezentacija(Long, int)", "slajd(Long)",
                    "napraviPrezentaciju(CreatePrezentacijaCmd, String)", "dodajSlajd(Long, Long, SlajdCmd, String)",
                    "sacuvajSliku(byte[], String, String)", "istorija(Long, Long)",
                    "izmeniPrezentaciju(Long, PrezentacijaPatch, String)", "obrisiPrezentaciju(Long, Long, String)",
                    "izmeniSlajd(Long, SlajdPatch, String, String)", "zameniPlatno(Long, JsonNode, String, String, String)",
                    "premestiSlajd(Long, Long, String)", "obrisiSlajd(Long, String)", "obrisiKoriscenSlajd(Long, String)",
                    "vratiIzmenu(Long, String)")),
            Map.entry(McpFajlovi.class, Set.of("fajloviPrezentacije(Long)", "dodajFajl(Long, String, Long, String, String)",
                    "izmeniFajl(Long, String, Long, String)", "obrisiFajl(Long, String)",
                    "sacuvajFajl(byte[], String, String)")),
            Map.entry(McpFajlTest.class, Set.of("otpremi(byte[], String, String)", "zadaci(Long, Long)",
                    "uvezi(Long, String, String, String, String, String)", "obrisiZadatak(Long, String)", "tipovi(Long)",
                    "napraviTip(Long, String, String)", "napravi(NoviFajlTestCmd, String, Boolean, String)",
                    "obrisiTest(Long, String)")),
            Map.entry(McpIzvodjenja.class, Set.of("izvodjenja(Long)", "odgovori(Long)",
                    "preoceni(Long, List, Boolean, String, String, String)", "vratiPreocenu(Long, String, String)")),
            Map.entry(McpAnkete.class, Set.of("sabloni()", "sacuvajSablon(Long, String, SablonAnketeCmd, String)",
                    "obrisiSablon(Long, String)", "sacuvajFolder(Long, String, String)", "obrisiFolder(Long, String)",
                    "poredjajPrecice(List, String)", "istorija(Long, Long, Long)",
                    "pokreni(PokreniAnketuCmd, String, Integer, String)", "zatvori(Long, String)",
                    "prikaziRezultat(Long, Boolean, String)")),
            Map.entry(McpIspiti.class, Set.of("lista(Long, Integer)", "ispit(Long)",
                    "sacuvaj(Long, SacuvajIspitCmd, String)", "najavi(Long, Boolean, String)", "rasporedi(Long, String)",
                    "objaviRaspored(Long, Boolean, String)",
                    "premesti(Long, Long, Long, List, Boolean, String)")),
            Map.entry(McpNastava.class, Set.of("predavanja(Long, Long, Integer, Boolean, String, Integer)",
                    "predavanje(Long, DeoPredavanja)",
                    "zapocniPredavanje(Long, Long, String)", "zavrsiPredavanje(Long, String)",
                    "aktivnost(Long, Long, VrstaAktivnosti, Boolean, String)", "rasporedi(Long)",
                    "termini(String, Integer, Boolean, Integer)", "sacuvajRaspored(Long, RasporedCmd, String)",
                    "promeniTermin(RadnjaTermina, Long, String, String, Boolean, String)",
                    "pregled(DeoPregleda, Boolean, Integer)", "pretraga(String)",
                    "obavestenje(Long, RadnjaObavestenja, String)",
                    "vezbanje(Long, Long, String, String, Long)", "otvoriZaVezbanje(Long, Long, Boolean, String)",
                    "izvodjenje(Long, DeoIzvodjenja, Integer)")),
            Map.entry(McpStudenti.class, Set.of("grupe(Integer)", "grupa(Long, DeoGrupe, Long, Integer)",
                    "pretraga(String, Long, int)", "student(Long, DeoStudenta, Long, Integer)", "licno(Long)",
                    "dodaj(CreateStudentCmd, String, String)", "izmeni(Long, IzmenaStudenta, String)",
                    "beleska(Long, Long, String, boolean, String)", "waLink(Long, String, String)",
                    "upisi(Long, Long)", "odluci(Long, OdlukaUpisa, Long, String, String)",
                    "kodZaDiktiranje(Long, String)", "nalog(Long, RadnjaNaloga, String)")),
            Map.entry(McpOcene.class, Set.of("domaci(Long, DomaciFilter, int)",
                    "evidentirajDomaci(Long, Long, Integer, String, Boolean, String)", "testovi(Long, TestFilter, int)",
                    "evidentirajTest(Long, Long, TestGrupa, Double, Boolean, String, String)",
                    "pragProlaza(Long, Integer, Boolean, String)",
                    "onlineTest(Long, DeoOnlineTesta, Long, Integer, Long, int)", "sabloniTesta(Long, Long, Boolean)",
                    "ocenaOnlineTesta(Long, RadnjaOceneTesta, McpOcenaOnline, String)",
                    "studentNaTestu(Long, Long, RadnjaStudentaTesta, String)",
                    "objavaTesta(Long, Boolean, Boolean, String)",
                    "konzolaOnlineTesta(Long, RadnjaKonzoleTesta, Long, Integer, String, Boolean, String)",
                    "ocene(Long, DeoOcena, Long, int)", "koeficijentiOcenjivanja(Long, SaveKoeficijentiCmd, String)",
                    "objavaOcena(Long, Long, Boolean, String)")));

    static String kljuc(Method m) {
        return m.getName() + Arrays.stream(m.getParameterTypes()).map(Class::getSimpleName)
                .collect(Collectors.joining(", ", "(", ")"));
    }

    static Set<String> javneMetode(Class<?> fasada) {
        return Arrays.stream(fasada.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers()) && !m.isSynthetic() && !m.isBridge())
                .map(McpFasadeTest::kljuc)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    @Test
    void javneMetodeFasadaSuZakucane() {
        for (var stavka : METODE.entrySet()) {
            assertEquals(new TreeSet<>(stavka.getValue()), javneMetode(stavka.getKey()),
                    "javne metode fasade " + stavka.getKey().getSimpleName());
        }
    }

    @Test
    void fasadeSuServisiUPaketuServis() {
        for (Class<?> fasada : METODE.keySet()) {
            assertEquals("tri.novica.gfssystem.mcp.servis", fasada.getPackageName());
            assertTrue(fasada.isAnnotationPresent(org.springframework.stereotype.Service.class), fasada.getSimpleName());
        }
    }
}
