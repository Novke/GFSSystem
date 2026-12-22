package tri.novica.gfssystem.mcp.servis;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tri.novica.gfssystem.dto.fajltest.FajlZadatakDetails;
import tri.novica.gfssystem.dto.fajltest.IzvestajProvere;
import tri.novica.gfssystem.dto.fajltest.NoviFajlTestCmd;
import tri.novica.gfssystem.dto.fajltest.OtpremljenFajl;
import tri.novica.gfssystem.dto.fajltest.UvozFajlZadatka;
import tri.novica.gfssystem.dto.fajltest.ZahtevNalaza;
import tri.novica.gfssystem.dto.test.online.StudentKratko;
import tri.novica.gfssystem.dto.test.tip.CreateTipTestaCmd;
import tri.novica.gfssystem.dto.test.tip.TipTestaInfo;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.mcp.McpBudzet;
import tri.novica.gfssystem.mcp.McpLinkovi;
import tri.novica.gfssystem.mcp.McpZahtev;
import tri.novica.gfssystem.service.PredmetService;
import tri.novica.gfssystem.service.TestService;
import tri.novica.gfssystem.service.fajltest.FajlZadatakService;
import tri.novica.gfssystem.service.fajltest.OtpremljeniFajlovi;
import tri.novica.gfssystem.service.test.FajlTestService;
import tri.novica.gfssystem.service.test.OnlineTestService;
import tri.novica.gfssystem.utility.Serija;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Fasada: priprema testa sa fajlom (test iz Worda) za Kloda, od uvoza zadatka do testa u pripremi. Ulaz, pokretanje, pregled, poeni
 * i žalbe ostaju u aplikaciji. Definicija, početni fajl i rešenje su ispitna tajna: Klod dobija samo id, a sadržaj ne ide ni u odgovor ni u log.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class McpFajlTest {

    private static final int MAX_NAZIV_TIPA = 60;

    private final McpBudzet budzet;
    private final McpLinkovi linkovi;
    private final OtpremljeniFajlovi otpremljeni;
    private final FajlZadatakService zadaci;
    private final PredmetService predmeti;
    private final TestService testovi;
    private final OnlineTestService online;
    private final FajlTestService fajlTest;

    /** Definicija, početni fajl ili rešenje, privremeno (vidi {@link OtpremljeniFajlovi}). */
    public McpOtpremljenFajl otpremi(byte[] sadrzaj, String naziv, String serija) {
        Serija.proveri(serija);
        String oznaka = McpZahtev.oznaka();
        budzet.trosiUpload(oznaka, sadrzaj.length);
        OtpremljenFajl f = otpremljeni.primi(naziv, sadrzaj);
        // nikad ime fajla ni sadržaj
        log.info("MCP upload=zadatak kljuc={} serija={} id={} velicina={}", oznaka, serija, f.id(), sadrzaj.length);
        return new McpOtpremljenFajl(f.id(), "ZADATAK", sadrzaj.length, f.vaziDo());
    }

    /** Sa {@code zadatakId} jedan zadatak sa zahtevima i sastavom; inače spisak predmeta (ili svih predmeta). */
    public Object zadaci(Long predmetId, Long zadatakId) {
        return zadatakId != null ? zadaci.detalji(zadatakId) : zadaci.spisak(predmetId);
    }

    public McpUvozZadatka uvezi(Long predmetId, String definicija, String definicijaId, String pocetniId, String resenjeId,
                                String serija) {
        Serija.proveri(serija);
        obavezan(predmetId, "predmetId");
        String tekst = definicija == null || definicija.isBlank() ? null : definicija;
        String fajl = definicijaId == null || definicijaId.isBlank() ? null : definicijaId;
        if ((tekst == null) == (fajl == null)) {
            throw new SystemException("Pošalji tačno jedno: definicijaMedijId ili definicija.", HttpStatus.BAD_REQUEST);
        }
        obavezan(pocetniId, "pocetniMedijId");
        budzet.trosiPravljenje(McpZahtev.oznaka(), 1);
        UvozFajlZadatka u = zadaci.uveziOtpremljeno(predmetId, tekst, fajl, pocetniId, resenjeId);
        FajlZadatakDetails z = u.zadatak();
        IzvestajProvere resenje = u.probaResenja();
        Map<Integer, ZahtevNalaza> poResenju = resenje == null ? Map.of()
                : resenje.zahtevi().stream().collect(Collectors.toMap(ZahtevNalaza::rb, Function.identity()));
        List<McpUvozZadatka.Red> redovi = u.probaPocetnog().zahtevi().stream().map(p -> {
            ZahtevNalaza r = poResenju.get(p.rb());
            return new McpUvozZadatka.Red(p.rb(), p.naziv(), p.maxPoena(), p.poeni(), r == null ? null : r.poeni(),
                    r == null ? null : r.stanje(), r == null || r.stavke() == null ? List.of()
                    : r.stavke().stream().filter(s -> s.udeo() < 1).toList());
        }).toList();
        return new McpUvozZadatka(z.id(), z.naziv(), z.predmetId(), z.trajanjeMin(), z.maxPoena(), u.probaPocetnog().poeni(),
                resenje == null ? null : resenje.poeni(), redovi, linkovi.fajlZadatak(z.id()));
    }

    /** Briše zadatak, a zadatak koji neki test koristi arhivira. */
    public McpIshodBrisanja obrisiZadatak(Long zadatakId, String serija) {
        Serija.proveri(serija);
        zadaci.obrisi(obavezan(zadatakId, "zadatakId"));
        boolean ostao = zadaci.spisak(null).stream().anyMatch(z -> z.id().equals(zadatakId));
        return new McpIshodBrisanja(zadatakId, ostao ? "ARHIVIRAN" : "OBRISAN");
    }

    public List<TipTestaInfo> tipovi(Long predmetId) {
        return predmeti.findTipovePredmeta(obavezan(predmetId, "predmetId"), true);
    }

    public TipTestaInfo napraviTip(Long predmetId, String naziv, String serija) {
        Serija.proveri(serija);
        obavezan(predmetId, "predmetId");
        String ime = naziv == null ? "" : naziv.strip();
        if (ime.length() < 2 || ime.length() > MAX_NAZIV_TIPA) {
            throw new SystemException("Naziv tipa testa mora imati od 2 do " + MAX_NAZIV_TIPA + " znakova.", HttpStatus.BAD_REQUEST);
        }
        predmeti.findTipovePredmeta(predmetId, true).stream().filter(t -> ime.equalsIgnoreCase(t.getNaziv())).findFirst().ifPresent(t -> {
            throw new SystemException("Tip testa „" + t.getNaziv() + "” već postoji (id " + t.getId() + ")"
                    + (Boolean.TRUE.equals(t.getAktivan()) ? "." : ", ali nije aktivan; uključuje se u aplikaciji."), HttpStatus.CONFLICT);
        });
        budzet.trosiPravljenje(McpZahtev.oznaka(), 1);
        return testovi.createTipTesta(new CreateTipTestaCmd(ime, predmetId));
    }

    /**
     * Test u pripremi. Bez {@code studentIds} polažu svi iz grupe (kao na ekranu); ostale podrazumevane vrednosti daje servis.
     *
     * @param datum dan testa, {@code YYYY-MM-DD}; {@code cmd.datum()} se ne koristi
     */
    public McpNapravljenTest napravi(NoviFajlTestCmd cmd, String datum, Boolean iPoredPostojeceg, String serija) {
        Serija.proveri(serija);
        obavezan(cmd.fajlZadatakId(), "zadatakId");
        obavezan(cmd.grupaId(), "grupaId");
        obavezan(cmd.tipTestaId(), "tipTestaId");
        LocalDate dan = datum(datum);
        budzet.trosiPravljenje(McpZahtev.oznaka(), 1);
        List<Long> studenti = cmd.studentIds() != null ? cmd.studentIds()
                : online.kandidatiStudenti(cmd.grupaId(), cmd.predmetId()).grupa().stream().map(StudentKratko::id).toList();
        NoviFajlTestCmd ceo = new NoviFajlTestCmd(cmd.fajlZadatakId(), cmd.grupaId(), cmd.predmetId(), cmd.tipTestaId(), dan,
                cmd.trajanjeMin(), studenti, cmd.pragProlaza(), cmd.samoRacunar(), cmd.potvrdaIdentiteta(), cmd.prikazPoena(),
                cmd.prikazNetacnih(), cmd.bezPecata());
        var test = Boolean.TRUE.equals(iPoredPostojeceg) ? fajlTest.kreiraj(ceo) : fajlTest.kreirajAkoNePostoji(ceo);
        return new McpNapravljenTest(linkovi.test(test.testId()), online.naDrugomTestuIstogDana(test.testId(), null), test);
    }

    /** Samo test sa fajlom koji nije počeo. */
    public McpIshodBrisanja obrisiTest(Long testId, String serija) {
        Serija.proveri(serija);
        fajlTest.obrisiNepocet(obavezan(testId, "testId"));
        return new McpIshodBrisanja(testId, "OBRISAN");
    }

    private static LocalDate datum(String tekst) {
        try {
            return LocalDate.parse(obavezan(tekst, "datum").strip());
        } catch (DateTimeParseException e) {
            throw new SystemException("Neispravan parametar: datum (npr. 2026-12-08).", HttpStatus.BAD_REQUEST);
        }
    }

    private static <T> T obavezan(T vrednost, String ime) {
        if (vrednost == null || vrednost instanceof String s && s.isBlank()) {
            throw new SystemException("Neispravan parametar: " + ime + ".", HttpStatus.BAD_REQUEST);
        }
        return vrednost;
    }
}
