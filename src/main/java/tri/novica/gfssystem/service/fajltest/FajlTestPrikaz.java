package tri.novica.gfssystem.service.fajltest;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.dto.fajltest.*;
import tri.novica.gfssystem.dto.test.online.StudentKratko;
import tri.novica.gfssystem.entity.Student;
import tri.novica.gfssystem.entity.Test;
import tri.novica.gfssystem.entity.fajltest.*;
import tri.novica.gfssystem.entity.test.TestDogadjaj;
import tri.novica.gfssystem.entity.test.TestPrimerak;
import tri.novica.gfssystem.repository.fajltest.*;
import tri.novica.gfssystem.repository.test.TestDogadjajRepository;
import tri.novica.gfssystem.repository.test.TestPrimerakRepository;

import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Deo odgovora online testa koji postoji samo za test sa fajlom; za običan online test {@code null}, odnosno prazna mapa. */
@Component
@RequiredArgsConstructor
public class FajlTestPrikaz {

    private final TestFajlDefinicijaRepository definicijaRepository;
    private final FajlZadatakRepository zadatakRepository;
    private final PredatiFajlRepository fajlRepository;
    private final PrimerakZahtevRepository zahtevRepository;
    private final TestZalbaRepository zalbaRepository;
    private final TestDogadjajRepository dogadjajRepository;
    private final TestPrimerakRepository primerakRepository;

    // ---------------------------------------------------------------- nastavnik

    public FajlOnlineTesta test(Test test) {
        if (!test.isFajl()) return null;
        TestFajlDefinicija d = definicijaRepository.findById(test.getId()).orElseThrow();
        LocalDateTime izmenjen = zadatakRepository.findById(test.getFajlZadatakId()).map(FajlZadatak::getIzmenjen)
                .filter(v -> v.isAfter(d.getPrepisano())).orElse(null);
        return new FajlOnlineTesta(test.getFajlZadatakId(), d.getNaziv(), d.isTraziPdf(), d.getBezPecata(), d.getPrepisano(), izmenjen,
                DefinicijaJson.zahtevi(d.getZahtevi()).stream().map(z -> new FajlOnlineTesta.ZahtevKratko(z.rb(), z.naziv(), z.poeni())).toList());
    }

    /** Red konzole po id-ju primerka. */
    public Map<Long, FajlStudentaKonzole> konzola(Test test, List<TestPrimerak> primerci) {
        if (!test.isFajl()) return Map.of();
        Map<Long, List<PredatiFajl>> fajlovi = fajlRepository.zaTest(test.getId()).stream().filter(f -> f.getVrsta() == VrstaFajla.DOCX)
                .collect(Collectors.groupingBy(PredatiFajl::getPrimerakId));
        Set<Long> tudji = pokusajiTudjeg(primerci);
        Map<Long, FajlStudentaKonzole> r = new HashMap<>();
        for (TestPrimerak p : primerci) {
            List<PredatiFajl> l = fajlovi.getOrDefault(p.getId(), List.of());
            PredatiFajl vazeci = l.isEmpty() ? null : l.get(0);
            r.put(p.getId(), new FajlStudentaKonzole(p.getFajlPreuzet(), vazeci == null ? null : vazeci.getOtpremljen(), l.size(),
                    vazeci == null ? null : vazeci.getPecatStanje(), tudji.contains(p.getId()), p.isBezPecataDozvoljeno()));
        }
        return r;
    }

    /** Primerci sa odbijenim tuđim fajlom: onaj ko je pokušao i onaj čiji je fajl. */
    public Set<Long> pokusajiTudjeg(List<TestPrimerak> primerci) {
        Set<Long> r = new HashSet<>();
        if (primerci.isEmpty()) return r;
        for (TestDogadjaj d : dogadjajRepository.zaPrimerke(primerci.stream().map(TestPrimerak::getId).toList())) {
            List<Long> vlasnici = OtpremanjeFajla.vlasnici(d);
            if (vlasnici.isEmpty()) continue;
            r.add(d.getPrimerakId());
            r.addAll(vlasnici);
        }
        return r;
    }

    /** Vlasnici tuđih pečata iz primljenih fajlova i odbijenih pokušaja ovog primerka. */
    public List<StudentKratko> tudjiStudenti(TestPrimerak p, List<PredatiFajl> fajlovi) {
        Set<String> pecati = fajlovi.stream().filter(f -> f.getPecatTudji() != null)
                .flatMap(f -> Arrays.stream(f.getPecatTudji().split(","))).collect(Collectors.toSet());
        Set<Long> primerci = dogadjajRepository.findByPrimerakIdOrderByVremeAscIdAsc(p.getId()).stream()
                .flatMap(d -> OtpremanjeFajla.vlasnici(d).stream()).collect(Collectors.toSet());
        Map<Long, StudentKratko> r = new TreeMap<>();
        if (!pecati.isEmpty()) primerakRepository.saPecatima(pecati).forEach(x -> r.put(x.getStudent().getId(), student(x.getStudent())));
        if (!primerci.isEmpty()) primerakRepository.findAllById(primerci).forEach(x -> r.put(x.getStudent().getId(), student(x.getStudent())));
        return List.copyOf(r.values());
    }

    public static StudentKratko student(Student s) {
        return new StudentKratko(s.getId(), s.getIme(), s.getPrezime(), s.getIndeks(), s.getGodina(), s.isStariji());
    }

    // ---------------------------------------------------------------- student

    /** Samo dok student radi (posle „Pokreni” i ulaska); „ni ranije” čuva pozivalac. */
    public FajlPolaganja polaganje(Test test, TestPrimerak p) {
        if (!test.isFajl()) return null;
        TestFajlDefinicija d = definicijaRepository.findById(test.getId()).orElseThrow();
        List<PredatiFajl> fajlovi = fajlRepository.findByPrimerakIdOrderByOtpremljenDescIdDesc(p.getId());
        return new FajlPolaganja(d.getNaziv(), d.getUputstvo(), DefinicijaJson.zahtevi(d.getZahtevi()).stream()
                .map(z -> new FajlPolaganja.ZahtevStudenta(z.rb(), z.naziv(), z.opis(), z.poeni(), z.zvezdica())).toList(),
                d.isTraziPdf(), FajlDokument.MAX_VELICINA, p.getFajlPreuzet(), poslednji(fajlovi, VrstaFajla.DOCX), poslednji(fajlovi, VrstaFajla.PDF));
    }

    private static FajlPolaganja.OtpremljenFajl poslednji(List<PredatiFajl> fajlovi, VrstaFajla vrsta) {
        return fajlovi.stream().filter(f -> f.getVrsta() == vrsta).findFirst()
                .map(f -> new FajlPolaganja.OtpremljenFajl(f.getNaziv(), f.getVelicina(), f.getOtpremljen(), f.getIzmenjenKodStudenta())).orElse(null);
    }

    /** Predati fajlovi (poslednji od svake vrste) i, kad je dozvoljeno, zahtevi sa važećim poenima. */
    public RezultatFajlTesta rezultat(Test test, TestPrimerak p, boolean zahteviVidljivi) {
        List<PredatiFajl> fajlovi = fajlRepository.findByPrimerakIdOrderByOtpremljenDescIdDesc(p.getId());
        List<RezultatFajlTesta.PredatFajl> predati = Arrays.stream(VrstaFajla.values())
                .flatMap(v -> fajlovi.stream().filter(f -> f.getVrsta() == v).limit(1))
                .map(f -> new RezultatFajlTesta.PredatFajl(f.getId(), f.getVrsta(), f.getNaziv(), f.getVelicina(), f.getOtpremljen())).toList();
        boolean otvorene = !Boolean.TRUE.equals(test.getPregledan());
        if (!zahteviVidljivi) return new RezultatFajlTesta(predati, otvorene, List.of());
        TestFajlDefinicija d = definicijaRepository.findById(test.getId()).orElseThrow();
        Map<Integer, PrimerakZahtev> ocene = zahtevRepository.findByPrimerakIdOrderByRb(p.getId()).stream()
                .collect(Collectors.toMap(PrimerakZahtev::getRb, Function.identity()));
        Map<Long, TestZalba> zalbe = zalbaRepository.zaPrimerak(p.getId()).stream()
                .collect(Collectors.toMap(TestZalba::getPrimerakZahtevId, Function.identity()));
        List<RezultatFajlTesta.ZahtevRezultata> zahtevi = new ArrayList<>();
        for (Zahtev z : DefinicijaJson.zahtevi(d.getZahtevi())) {
            PrimerakZahtev o = ocene.get(z.rb());
            if (o == null) continue;
            TestZalba a = zalbe.get(o.getId());
            zahtevi.add(new RezultatFajlTesta.ZahtevRezultata(z.rb(), z.naziv(), z.opis(), z.poeni(), o.getStanje(), o.getUdeo(), o.vazeciPoeni(),
                    DefinicijaJson.nalaz(o.getNalaz()).stavke().stream()
                            .map(s -> new RezultatFajlTesta.Stavka(s.naziv(), s.udeo(), s.nadjeno(), s.primeri())).toList(),
                    o.getNapomena(), a == null ? null : new RezultatFajlTesta.ZalbaStudenta(a.getTekst(), a.getPodneta(), a.getStanje(),
                    a.getOdgovor(), a.getResena(), a.getPoeniPre(), a.getPoeniPosle()), otvorene && a == null));
        }
        return new RezultatFajlTesta(predati, otvorene, zahtevi);
    }

    /** Najviše poena zahteva koji čekaju nastavnika (provera nije uspela). */
    public double cekaPregled(Test test, TestPrimerak p) {
        Set<Integer> cekaju = zahtevRepository.findByPrimerakIdOrderByRb(p.getId()).stream().filter(PrimerakZahtev::cekaNastavnika)
                .map(PrimerakZahtev::getRb).collect(Collectors.toSet());
        if (cekaju.isEmpty()) return 0;
        return definicijaRepository.findById(test.getId()).map(d -> DefinicijaJson.zahtevi(d.getZahtevi()).stream()
                .filter(z -> cekaju.contains(z.rb())).mapToDouble(Zahtev::poeni).sum()).orElse(0.0);
    }
}
