package tri.novica.gfssystem.service.uzivo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import tri.novica.gfssystem.dto.uzivo.MedijInfo;
import tri.novica.gfssystem.entity.uzivo.Medij;
import tri.novica.gfssystem.entity.uzivo.VrstaMedija;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.uzivo.MedijRepository;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Fajlovi uz prezentaciju: prepoznavanje (bajtovi i ekstenzija moraju da se slože), pomoćne za vrstu i ime. HTML (spec HTML
 * materijala, odluka 2): ceo sadržaj ispravan UTF-8 (BOM dozvoljen), bez binarnog sadržaja, posle praznina počinje sa
 * {@code <!doctype html} ili {@code <html}.
 */
@ExtendWith(MockitoExtension.class)
class MedijServiceFajlTest {

    static final byte[] PK = {0x50, 0x4B, 0x03, 0x04, 0x14, 0, 6, 0, 8, 0};
    static final byte[] PDF = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n".getBytes(StandardCharsets.ISO_8859_1);
    static final String POREKA = "Dozvoljeni fajlovi: DOCX, XLSX, PPTX, PDF, ZIP i HTML.";
    static final String HTML = "<!DOCTYPE html>\n<html lang=\"sr\"><head><meta charset=\"utf-8\"><title>Kako se radi</title></head>"
            + "<body><h1>Č ć đ š ž</h1><button onclick=\"this.nextElementSibling.hidden=false\">Dalje</button><p hidden>Korak 2</p>"
            + "</body></html>\n";

    @TempDir Path tmp;
    @Mock MedijRepository medijRepository;
    MedijService service;

    @BeforeEach
    void setUp() {
        service = new MedijService(medijRepository, Clock.systemDefaultZone(), tmp.resolve("mediji").toString());
    }

    @ParameterizedTest
    @CsvSource({
            "plan.docx, application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "tabela.XLSX, application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "slajdovi.pptx, application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "arhiva.zip, application/zip"})
    void pkSaDozvoljenomEkstenzijom(String naziv, String mime) throws Exception {
        MedijInfo info = service.sacuvajFajl(new MockMultipartFile("fajl", naziv, "application/octet-stream", PK));
        assertEquals(mime, info.mime());
        assertEquals(naziv, info.naziv());
        ArgumentCaptor<Medij> red = ArgumentCaptor.forClass(Medij.class);
        verify(medijRepository).save(red.capture());
        assertEquals(VrstaMedija.FAJL_PREZENTACIJE, red.getValue().getVrsta());
        assertArrayEquals(PK, Files.readAllBytes(tmp.resolve("mediji").resolve(info.id())));
    }

    @Test
    void pdfSePrepoznaje() {
        MedijInfo info = service.sacuvajFajl(new MockMultipartFile("fajl", "tekst.pdf", "text/plain", PDF));
        assertEquals("application/pdf", info.mime());
    }

    @Test
    void bajtoviIzMcpUploadaSePrepoznajuIsto() {
        assertEquals("application/zip", service.sacuvajFajl(PK, "x.zip").mime());
        assertThrows(SystemException.class, () -> service.sacuvajFajl(PK, "x.pdf"));
    }

    @ParameterizedTest
    @CsvSource({"makro.docm", "makro.xlsm", "program.exe", "bez-ekstenzije", "slika.png", "x.pdf", "x.doc"})
    void zabranjeneEkstenzijeSeOdbijaju(String naziv) {
        // x.pdf sa PK bajtovima: ekstenzija i bajtovi se ne slažu
        assertOdbijen(naziv, PK);
    }

    @Test
    void lazniPkBezMagicBajtovaSeOdbija() {
        assertOdbijen("lazni.zip", "ovo nije zip".getBytes(StandardCharsets.UTF_8));
        assertOdbijen("lazni.docx", PDF);
    }

    @Test
    void pdfEkstenzijaSaPkJeOdbijenaIPkEkstenzijaSaPdfBajtovima() {
        assertOdbijen("a.pdf", PK);
        assertOdbijen("a.zip", PDF);
    }

    @Test
    void imeSePutanjomSeSkracujeNaIme() {
        assertEquals("plan.docx",
                service.sacuvajFajl(new MockMultipartFile("fajl", "C:\\Users\\ana\\plan.docx", "x", PK)).naziv());
    }

    void assertOdbijen(String naziv, byte[] sadrzaj) {
        SystemException ex = assertThrows(SystemException.class,
                () -> service.sacuvajFajl(new MockMultipartFile("fajl", naziv, "application/octet-stream", sadrzaj)));
        assertEquals(400, ex.getCode());
        assertEquals(POREKA, ex.getMessage());
        verify(medijRepository, never()).save(any());
    }

    // ---------------------------------------------------------------- HTML

    static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    MedijInfo otpremi(String naziv, byte[] sadrzaj) {
        return service.sacuvajFajl(new MockMultipartFile("fajl", naziv, "application/octet-stream", sadrzaj));
    }

    @Test
    void ispravanHtmlSePrepoznajeSaStalnimMimeom() throws Exception {
        MedijInfo info = otpremi("Kako se radi.html", utf8(HTML));
        assertEquals("text/html; charset=utf-8", info.mime());
        assertEquals("Kako se radi.html", info.naziv());
        ArgumentCaptor<Medij> red = ArgumentCaptor.forClass(Medij.class);
        verify(medijRepository).save(red.capture());
        assertEquals(VrstaMedija.FAJL_PREZENTACIJE, red.getValue().getVrsta());
        assertEquals(MedijService.MIME_HTML, red.getValue().getMime());
        assertArrayEquals(utf8(HTML), Files.readAllBytes(tmp.resolve("mediji").resolve(info.id())));   // bajtovi bez izmene
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "skripta.html|<html lang=\"sr\"><body>x</body></html>",
            "skripta.HTM|<!doctype html><title>x</title>",
            "a.htm|<!DoCtYpE HtMl>",
            "a.html|<HTML>",
            "a.html|<!doctype html PUBLIC \"-//W3C//DTD HTML 4.01//EN\">",
            "a.html|<html\\n  lang=\"sr\">"})   // \\n postaje novi red u testu
    void pocetakHtmlaBezObziraNaVelikaSlova(String naziv, String sadrzaj) {
        assertEquals(MedijService.MIME_HTML, otpremi(naziv, utf8(sadrzaj.replace("\\n", "\n"))).mime());
    }

    @Test
    void prazninePreOznakeIDugaZaglavljaSeCitajuCela() {
        // više od 12 bajtova praznina (zaglavlje ostalih vrsta): HTML se čita ceo
        assertEquals(MedijService.MIME_HTML, otpremi("a.html", utf8(" \t\r\n".repeat(20) + "\f<!doctype html>\n<p>x</p>")).mime());
    }

    @Test
    void bomNaPocetkuJeDozvoljen() {
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] sadrzaj = new byte[bom.length + utf8(HTML).length];
        System.arraycopy(bom, 0, sadrzaj, 0, bom.length);
        System.arraycopy(utf8(HTML), 0, sadrzaj, bom.length, utf8(HTML).length);
        MedijInfo info = otpremi("a.html", sadrzaj);
        assertEquals(MedijService.MIME_HTML, info.mime());
        assertEquals(sadrzaj.length, info.velicina());
    }

    @Test
    void htmlEkstenzijaSaPdfIPkBajtovimaSeOdbija() {
        assertOdbijen("lazni.html", PDF);
        assertOdbijen("lazni.htm", PK);
    }

    @Test
    void binarniSadrzajSeOdbija() {
        byte[] binarno = new byte[256];
        for (int i = 0; i < binarno.length; i++) binarno[i] = (byte) i;
        assertOdbijen("a.html", binarno);
        // ispravan početak pa NUL (i drugi kontrolni znakovi) iza: binarno, ne tekst
        assertOdbijen("a.html", utf8("<!doctype html><p>x</p>\u0000\u0001"));
        assertOdbijen("a.html", utf8("<html>\u001B[31m</html>"));
    }

    @Test
    void neUtf8SeOdbijaIKadJeGreskaDuboko() {
        // č u Windows-1250 / ISO-8859-2 (0xE8) nije ispravan UTF-8
        assertOdbijen("a.html", "<!doctype html><p>Vežbe č</p>".getBytes(java.nio.charset.Charset.forName("windows-1250")));
        byte[] duboko = utf8("<!doctype html><p>" + "x".repeat(50_000) + "?</p>");
        duboko[duboko.length - 6] = (byte) 0xC3;   // započet dvobajtni znak bez nastavka, iza prvih 12 bajtova
        assertOdbijen("a.html", duboko);
        assertOdbijen("a.html", new byte[]{'<', 'h', 't', 'm', 'l', '>', (byte) 0xED, (byte) 0xA0, (byte) 0x80});   // surogat
    }

    @Test
    void tekstKojiNePocinjeHtmlomSeOdbija() {
        assertOdbijen("a.html", utf8("<script>alert(1)</script>"));
        assertOdbijen("a.html", utf8("<!-- komentar --><!doctype html>"));
        assertOdbijen("a.html", utf8("x<html>"));
        assertOdbijen("a.html", utf8("<htmlx>"));
        assertOdbijen("a.html", utf8("<!doctype htmlx>"));
        assertOdbijen("a.html", utf8("<html"));
        assertOdbijen("a.html", utf8("   \n\t"));
        assertOdbijen("a.html", utf8("<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>"));
    }

    @Test
    void htmlSadrzajSaDrugomEkstenzijomSeOdbija() {
        assertOdbijen("a.pdf", utf8(HTML));
        assertOdbijen("a.txt", utf8(HTML));
        assertOdbijen("a.xhtml", utf8(HTML));
        assertOdbijen("a.svg", utf8(HTML));
    }

    @Test
    void htmlIzMcpUploadaSePrepoznajeIsto() {
        assertEquals(MedijService.MIME_HTML, service.sacuvajFajl(utf8(HTML), "kako-se-radi.html").mime());
        SystemException ex = assertThrows(SystemException.class, () -> service.sacuvajFajl(PDF, "x.html"));
        assertEquals(POREKA, ex.getMessage());
    }

    @Test
    void prazanHtmlJePrazanFajl() {
        SystemException ex = assertThrows(SystemException.class, () -> otpremi("a.html", new byte[0]));
        assertEquals(MedijService.PRAZAN_FAJL, ex.getMessage());
    }

    @Test
    void jeHtmlGledaVrstuIMimeIzBaze() {
        org.springframework.core.io.ByteArrayResource r = new org.springframework.core.io.ByteArrayResource(utf8(HTML));
        assertTrue(MedijService.jeHtml(new MedijService.Fajl(MedijService.MIME_HTML, 1, r, VrstaMedija.FAJL_PREZENTACIJE)));
        assertFalse(MedijService.jeHtml(new MedijService.Fajl("application/pdf", 1, r, VrstaMedija.FAJL_PREZENTACIJE)));
        assertFalse(MedijService.jeHtml(new MedijService.Fajl(MedijService.MIME_HTML, 1, r, VrstaMedija.SLIKA)));
        assertFalse(MedijService.jeHtml(null));
    }

    @Test
    void vrstaFajlaIzEkstenzije() {
        assertEquals("DOCX", MedijService.vrstaFajla("Vežbe 7.docx"));
        assertEquals("XLSX", MedijService.vrstaFajla("a.XLSX"));
        assertEquals("PPTX", MedijService.vrstaFajla("a.b.pptx"));
        assertEquals("PDF", MedijService.vrstaFajla("a.pdf"));
        assertEquals("ZIP", MedijService.vrstaFajla("a.zip"));
        assertEquals("HTML", MedijService.vrstaFajla("Kako se radi.html"));
        assertEquals("HTML", MedijService.vrstaFajla("a.HTM"));
        assertNull(MedijService.vrstaFajla("a.xhtml"));
        assertNull(MedijService.vrstaFajla("a.docm"));
        assertNull(MedijService.vrstaFajla("docx"));
        assertNull(MedijService.vrstaFajla(null));
    }

    @Test
    void normalizacijaZadrzavaEkstenzijuOriginala() {
        assertEquals("Vežbe 7.docx", MedijService.normalizujNaziv("Vežbe 7", "polazni.docx"));
        assertEquals("Vežbe 7.docx", MedijService.normalizujNaziv("Vežbe 7.docx", "polazni.docx"));
        assertEquals("Vežbe 7.DOCX", MedijService.normalizujNaziv("Vežbe 7.DOCX", "polazni.docx"));
        assertEquals("izvestaj.pdf.docx", MedijService.normalizujNaziv("izvestaj.pdf", "polazni.docx"));   // druga ekstenzija: dodaje se
        assertEquals("a.xlsx", MedijService.normalizujNaziv("  a  ", "x.xlsx"));
    }

    @Test
    void normalizacijaMenjaZabranjeneZnakove() {
        assertEquals("a_b_c_d_e_f_g_h_i_j.docx", MedijService.normalizujNaziv("a/b\\c:d*e?f\"g<h>i|j", "x.docx"));
        assertEquals("a_b.docx", MedijService.normalizujNaziv("a\nb", "x.docx"));
    }

    @Test
    void normalizacijaPraznoImeJe400() {
        for (String ime : new String[]{null, "", "   ", ".docx"}) {
            SystemException ex = assertThrows(SystemException.class, () -> MedijService.normalizujNaziv(ime, "x.docx"));
            assertEquals(400, ex.getCode());
        }
    }

    @Test
    void normalizacijaDozvoljava200IOdbijaViseOdToga() {
        assertEquals(205, MedijService.normalizujNaziv("a".repeat(200), "x.docx").length());   // ekstenzija se dodaje povrh
        SystemException ex = assertThrows(SystemException.class,
                () -> MedijService.normalizujNaziv("a".repeat(201), "x.docx"));
        assertEquals(400, ex.getCode());
    }

    @Test
    void normalizacijaMenjaNevidljiveIBidiZnakove() {
        // RLO (U+202E) bi u prikazu obrnuo "exe.docx"; ZWJ, LS, PS i C1 kontrolni takođe ne ulaze u ime
        assertEquals("a_b.docx", MedijService.normalizujNaziv("a\u202Eb", "x.docx"));
        assertEquals("a_b_c_d.docx", MedijService.normalizujNaziv("a\u200Db\u2028c\u2029d", "x.docx"));
        assertEquals("a_b.docx", MedijService.normalizujNaziv("a\u0085b", "x.docx"));
    }

    @Test
    void imeIzUploadaSeSkracujeUzEkstenziju() {
        String dugo = "a".repeat(250) + ".docx";
        String ime = MedijService.nazivIzUploada(dugo);
        assertEquals(200, ime.length());
        assertTrue(ime.endsWith(".docx"));
        assertEquals("Vežbe 7.docx", MedijService.nazivIzUploada("Vežbe 7.docx"));
        assertEquals("a_b.pdf", MedijService.nazivIzUploada("a\u202Eb.pdf"));
        assertEquals("fajl.zip", MedijService.nazivIzUploada(".zip"));
    }
}
