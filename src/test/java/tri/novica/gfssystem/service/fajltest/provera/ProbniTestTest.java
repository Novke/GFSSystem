package tri.novica.gfssystem.service.fajltest.provera;

import org.junit.jupiter.api.Test;
import tri.novica.gfssystem.dto.fajltest.DefinicijaZadatka;
import tri.novica.gfssystem.dto.fajltest.StavkaNalaza;
import tri.novica.gfssystem.dto.fajltest.ZahtevNalaza;
import tri.novica.gfssystem.entity.fajltest.VrstaProvere;
import tri.novica.gfssystem.service.fajltest.ProbniTest;
import tri.novica.gfssystem.service.fajltest.docx.DocxCitac;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument;
import tri.novica.gfssystem.service.fajltest.docx.DocxPecat;

import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 6.6: rešenje probnog testa nosi 100 od 100, sirov fajl najviše 5, a pečat ocenu ne menja. */
class ProbniTestTest {
    private final DefinicijaZadatka definicija = ProbniTest.definicija();
    private final DocxDokument pocetni = DocxCitac.procitaj(ProbniTest.pocetni());

    private List<ZahtevNalaza> pregledaj(byte[] fajl) {
        return Pregledac.pregledaj(DocxCitac.procitaj(fajl), pocetni, definicija.sidra(), definicija.zahtevi(), "test");
    }

    private static double zbir(List<ZahtevNalaza> nalaz) {
        return nalaz.stream().mapToDouble(ZahtevNalaza::poeni).sum();
    }

    private static String ispis(List<ZahtevNalaza> nalaz) {
        return nalaz.stream().map(z -> z.rb() + ". " + z.naziv() + " " + z.poeni() + "/" + z.maxPoena() + "\n" + z.stavke().stream()
                .map(s -> "    " + s.kljuc() + " " + s.udeo() + ": " + s.nadjeno() + " " + s.primeri()).collect(Collectors.joining("\n")))
                .collect(Collectors.joining("\n"));
    }

    @Test
    void resenjeNosiSvePoene() {
        List<ZahtevNalaza> nalaz = pregledaj(ProbniTest.resenje());
        assertThat(nalaz).as(ispis(nalaz)).allSatisfy(z -> assertThat(z.stavke()).extracting(StavkaNalaza::udeo).allMatch(u -> u == 1));
        assertThat(zbir(nalaz)).isEqualTo(100);
    }

    @Test
    void sirovFajlNosiNajvisePet() {
        List<ZahtevNalaza> nalaz = pregledaj(ProbniTest.pocetni());
        assertThat(zbir(nalaz)).as(ispis(nalaz)).isLessThanOrEqualTo(5);
        int naslovi = definicija.zahtevi().stream().filter(z -> z.sastav().getFirst().provera() == VrstaProvere.NASLOVI).findFirst().orElseThrow().rb();
        assertThat(nalaz.stream().filter(z -> z.rb() == naslovi)).singleElement().satisfies(z -> assertThat(z.poeni()).as(ispis(nalaz)).isZero());
    }

    @Test
    void pecatNeMenjaOcenu() {
        assertThat(zbir(pregledaj(DocxPecat.upisi(ProbniTest.resenje(), "a".repeat(32))))).isEqualTo(100);
    }
}
