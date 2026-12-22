package tri.novica.gfssystem.service.fajltest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tri.novica.gfssystem.dto.fajltest.*;
import tri.novica.gfssystem.entity.fajltest.FajlZadatak;
import tri.novica.gfssystem.entity.fajltest.PecatStanje;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.PredmetRepository;
import tri.novica.gfssystem.repository.fajltest.FajlZadatakRepository;
import tri.novica.gfssystem.repository.fajltest.TestFajlDefinicijaRepository;
import tri.novica.gfssystem.repository.test.TestPrimerakRepository;
import tri.novica.gfssystem.service.fajltest.docx.DocxCitac;
import tri.novica.gfssystem.service.fajltest.docx.DocxDokument;
import tri.novica.gfssystem.service.fajltest.provera.Pregledac;
import tri.novica.gfssystem.service.test.BodovanjeZadatka;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Zadaci sa fajlom (spec 8.1): uvoz, izmena i proba provere. Izmena nikad ne dira napravljen test, jer on ima svoj prepis. */
@Service
@Transactional
@RequiredArgsConstructor
@Slf4j
public class FajlZadatakService {

    private final FajlZadatakRepository zadatakRepository;
    private final TestFajlDefinicijaRepository definicijaRepository;
    private final PredmetRepository predmetRepository;
    private final TestPrimerakRepository primerakRepository;
    private final SkladisteFajlova skladiste;
    private final OtpremljeniFajlovi otpremljeni;
    private final Clock clock;

    /** @param predmetId {@code null}: svi predmeti */
    @Transactional(readOnly = true)
    public List<FajlZadatakInfo> spisak(Long predmetId) {
        Map<Long, Long> testova = new HashMap<>();
        zadatakRepository.brojTestovaPoZadatku(predmetId).forEach(r -> testova.put((Long) r[0], (Long) r[1]));
        return zadatakRepository.spisak(predmetId).stream()
                .map(z -> info(z, testova.getOrDefault(z.getId(), 0L))).toList();
    }

    @Transactional(readOnly = true)
    public FajlZadatakDetails detalji(Long id) {
        return detalji(zadatak(id));
    }

    public UvozFajlZadatka uvezi(Long predmetId, byte[] definicija, FajlDokument pocetni, FajlDokument resenje) {
        return uvezi(predmetId, definicija, pocetni, resenje, false);
    }

    private UvozFajlZadatka uvezi(Long predmetId, byte[] definicija, FajlDokument pocetni, FajlDokument resenje, boolean odbijZamenjene) {
        if (!predmetRepository.existsById(predmetId)) throw new SystemException("Predmet ne postoji! ID = " + predmetId, HttpStatus.NOT_FOUND);
        DefinicijaZadatka d = DefinicijaJson.uvezi(definicija);
        DocxDokument dokument = DocxCitac.procitaj(pocetni.sadrzaj());
        IzvestajProvere probaPocetnog = izvestaj(d.zahtevi(), d.sidra(), dokument, dokument, null);
        IzvestajProvere probaResenja = resenje == null ? null
                : izvestaj(d.zahtevi(), d.sidra(), DocxCitac.procitaj(resenje.sadrzaj()), dokument, null);

        if (odbijZamenjene && resenje != null && poeni(probaPocetnog) >= poeni(probaResenja)) {
            throw new SystemException("Početni fajl dobija isto ili više poena od rešenja: fajlovi su verovatno zamenjeni. Zadatak nije "
                    + "sačuvan. Otpremi sve fajlove ponovo, pa pazi koji je početni.", HttpStatus.BAD_REQUEST);
        }

        FajlZadatak z = new FajlZadatak();
        z.setPredmetId(predmetId);
        z.setNapravljen(LocalDateTime.now(clock));
        upisiDefiniciju(z, d);
        upisiPocetni(z, pocetni, "");
        z = zadatakRepository.saveAndFlush(z);   // putanja nosi id
        z.setPocetniPutanja(snimiPocetni(z.getId(), pocetni));
        log.info("Zadatak sa fajlom uvezen: id={}, zahteva={}", z.getId(), d.zahtevi().size());
        return new UvozFajlZadatka(detalji(zadatakRepository.save(z)), probaPocetnog, probaResenja);
    }

    /**
     * Uvoz bez pregledača: fajlovi su ranije otpremljeni ({@link OtpremljeniFajlovi}) i troše se i kad uvoz ne uspe. Za razliku od
     * ekrana, zadatak sa imenom koje predmet već ima (nearhiviran) je 409, da ponovljen poziv ne napravi duplikat, a rešenje koje ne
     * dobija više poena od početnog fajla je 400: zamenjeni fajlovi bi svakom studentu dali rešenje.
     *
     * @param definicija tekst definicije, ili {@code null} kad je otpremljena kao {@code definicijaId}
     */
    public UvozFajlZadatka uveziOtpremljeno(Long predmetId, String definicija, String definicijaId, String pocetniId, String resenjeId) {
        boolean saResenjem = resenjeId != null && !resenjeId.isBlank();
        FajlDokument fajlDefinicije = definicija == null ? otpremljeni.uzmi(definicijaId) : null;
        FajlDokument pocetni = otpremljeni.uzmi(pocetniId);
        FajlDokument resenje = saResenjem ? otpremljeni.uzmi(resenjeId) : null;
        if (definicija == null && fajlDefinicije == null) throw potrosen("Fajl definicije");
        if (pocetni == null) throw potrosen("Početni fajl");
        if (saResenjem && resenje == null) throw potrosen("Fajl rešenja");
        byte[] json = definicija == null ? fajlDefinicije.sadrzaj() : definicija.getBytes(StandardCharsets.UTF_8);
        String naziv = DefinicijaJson.uvezi(json).naziv().strip();
        zadatakRepository.spisak(predmetId).stream().filter(z -> !z.isArhiviran() && z.getNaziv().equalsIgnoreCase(naziv)).findFirst()
                .ifPresent(z -> {
                    throw new SystemException("Zadatak „" + z.getNaziv() + "” već postoji u ovom predmetu (id " + z.getId() + ").", HttpStatus.CONFLICT);
                });
        return uvezi(predmetId, json, pocetni, resenje, true);
    }

    private static double poeni(IzvestajProvere p) {
        return p.poeni() == null ? 0 : p.poeni();
    }

    private static SystemException potrosen(String sta) {
        return new SystemException(sta + " ne postoji, istekao je ili je već iskorišćen. Proveri da li je zadatak već uvezen, pa otpremi "
                + "sve fajlove ponovo: svaki pokušaj uvoza ih troši.", HttpStatus.NOT_FOUND);
    }

    public UvozFajlZadatka izmeni(Long id, byte[] definicija, FajlDokument resenje) {
        DefinicijaZadatka d = DefinicijaJson.uvezi(definicija);
        FajlZadatak z = zakljucaj(id);
        DocxDokument pocetni = DocxCitac.procitaj(skladiste.ucitaj(z.getPocetniPutanja()));
        IzvestajProvere probaPocetnog = izvestaj(d.zahtevi(), d.sidra(), pocetni, pocetni, null);
        IzvestajProvere probaResenja = resenje == null ? null
                : izvestaj(d.zahtevi(), d.sidra(), DocxCitac.procitaj(resenje.sadrzaj()), pocetni, null);
        upisiDefiniciju(z, d);
        log.info("Zadatak sa fajlom izmenjen: id={}", id);
        return new UvozFajlZadatka(detalji(zadatakRepository.save(z)), probaPocetnog, probaResenja);
    }

    public FajlZadatakDetails zameniPocetni(Long id, FajlDokument pocetni) {
        DocxCitac.procitaj(pocetni.sadrzaj());
        FajlZadatak z = zakljucaj(id);
        String stara = z.getPocetniPutanja();
        upisiPocetni(z, pocetni, snimiPocetni(id, pocetni));
        zadatakRepository.saveAndFlush(z);
        obrisiAkoSeNeKoristi(stara);
        log.info("Zadatku sa fajlom zamenjen početni fajl: id={}", id);
        return detalji(z);
    }

    @Transactional(readOnly = true)
    public FajlDokument pocetni(Long id) {
        FajlZadatak z = zadatak(id);
        return new FajlDokument(z.getPocetniNaziv(), skladiste.ucitaj(z.getPocetniPutanja()));
    }

    /** „Proba provere”: isti pregled kao na testu, ništa se ne čuva. */
    @Transactional(readOnly = true)
    public IzvestajProvere proba(Long id, FajlDokument fajl) {
        FajlZadatak z = zadatak(id);
        DocxDokument dokument = DocxCitac.procitaj(fajl.sadrzaj());
        DocxDokument pocetni = DocxCitac.procitaj(skladiste.ucitaj(z.getPocetniPutanja()));
        int poznatih = dokument.pecati().isEmpty() ? 0 : primerakRepository.saPecatima(dokument.pecati()).size();
        PecatStanje pecat = poznatih == 0 ? PecatStanje.BEZ_PECATA : poznatih == 1 ? PecatStanje.SVOJ : PecatStanje.MESANO;
        return izvestaj(DefinicijaJson.zahtevi(z.getZahtevi()), DefinicijaJson.sidra(z.getSidra()), dokument, pocetni, pecat);
    }

    /** Zadatak koji neki test koristi se samo arhivira. */
    public void obrisi(Long id) {
        FajlZadatak z = zakljucaj(id);
        if (zadatakRepository.brojTestova(id) > 0) {
            z.setArhiviran(true);
            zadatakRepository.save(z);
            return;
        }
        zadatakRepository.delete(z);
        skladiste.obrisiPosleCommita(SkladisteFajlova.folderZadatka(id));
    }

    /** Početni fajl ostaje na disku dok ga koristi zadatak ili ijedan prepis; pozivalac je već upisao svoju izmenu. */
    public void obrisiAkoSeNeKoristi(String putanja) {
        if (!zadatakRepository.existsByPocetniPutanja(putanja) && !definicijaRepository.existsByPocetniPutanja(putanja)) {
            skladiste.obrisiPosleCommita(putanja);
        }
    }

    private void upisiDefiniciju(FajlZadatak z, DefinicijaZadatka d) {
        z.setNaziv(d.naziv().strip());
        z.setTrajanjeMin(d.trajanjeMin());
        z.setTraziPdf(d.traziPdf());
        z.setUputstvo(d.uputstvo());
        z.setZahtevi(DefinicijaJson.uJson(d.zahtevi()));
        z.setSidra(DefinicijaJson.uJson(d.sidra()));
        z.setIzmenjen(LocalDateTime.now(clock));
    }

    private void upisiPocetni(FajlZadatak z, FajlDokument f, String putanja) {
        z.setPocetniNaziv(f.naziv());
        z.setPocetniPutanja(putanja);
        z.setPocetniSha256(f.sha256());
        z.setPocetniVelicina(f.sadrzaj().length);
        z.setIzmenjen(LocalDateTime.now(clock));
    }

    private String snimiPocetni(Long id, FajlDokument f) {
        String putanja = SkladisteFajlova.folderZadatka(id) + "/" + f.sha256() + ".docx";
        skladiste.snimi(putanja, f.sadrzaj());
        return putanja;
    }

    private static IzvestajProvere izvestaj(List<Zahtev> zahtevi, Sidra sidra, DocxDokument dokument, DocxDokument pocetni, PecatStanje pecat) {
        List<ZahtevNalaza> nalazi = Pregledac.pregledaj(dokument, pocetni, sidra, zahtevi, "proba");
        List<Double> poeni = nalazi.stream().map(ZahtevNalaza::poeni).filter(Objects::nonNull).toList();
        return new IzvestajProvere(poeni.isEmpty() ? null : BodovanjeZadatka.zaokruzi(poeni.stream().mapToDouble(x -> x).sum()), DefinicijaJson.zbir(zahtevi), nalazi, pecat);
    }

    private FajlZadatakDetails detalji(FajlZadatak z) {
        FajlZadatakInfo i = info(z, zadatakRepository.brojTestova(z.getId()));
        List<ZahtevZadatka> zahtevi = DefinicijaJson.zahtevi(z.getZahtevi()).stream().map(r -> new ZahtevZadatka(r.rb(), r.naziv(), r.opis(),
                r.poeni(), r.zvezdica(), r.sastav().stream().map(deo -> new ZahtevZadatka.Deo(deo.provera(), deo.tezina(), Pregledac.stavke(deo),
                Pregledac.vazeciParametri(deo.provera(), deo.parametri()))).toList())).toList();
        return new FajlZadatakDetails(i.id(), i.predmetId(), i.naziv(), i.trajanjeMin(), i.maxPoena(), i.brojZahteva(), i.traziPdf(),
                i.arhiviran(), i.brojTestova(), z.getUputstvo(), zahtevi, DefinicijaJson.sidra(z.getSidra()),
                new FajlZadatakDetails.PocetniFajl(z.getPocetniNaziv(), z.getPocetniVelicina(), z.getPocetniSha256()), z.getIzmenjen());
    }

    private static FajlZadatakInfo info(FajlZadatak z, long testova) {
        List<Zahtev> zahtevi = DefinicijaJson.zahtevi(z.getZahtevi());
        return new FajlZadatakInfo(z.getId(), z.getPredmetId(), z.getNaziv(), z.getTrajanjeMin(), DefinicijaJson.zbir(zahtevi),
                zahtevi.size(), z.isTraziPdf(), z.isArhiviran(), testova);
    }

    private FajlZadatak zadatak(Long id) {
        return zadatakRepository.findById(id).orElseThrow(FajlZadatakService::nema);
    }

    private FajlZadatak zakljucaj(Long id) {
        return zadatakRepository.findByIdForUpdate(id).orElseThrow(FajlZadatakService::nema);
    }

    static SystemException nema() {
        return new SystemException("Zadatak ne postoji.", HttpStatus.NOT_FOUND);
    }
}
