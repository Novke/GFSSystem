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
        Map<Long, Razmena> razmene = razmene(test, primerci);
        Map<Long, FajlStudentaKonzole> r = new HashMap<>();
        for (TestPrimerak p : primerci) {
            List<PredatiFajl> l = fajlovi.getOrDefault(p.getId(), List.of());
            PredatiFajl vazeci = l.isEmpty() ? null : l.get(0);
            r.put(p.getId(), new FajlStudentaKonzole(p.getFajlPreuzet(), vazeci == null ? null : vazeci.getOtpremljen(), l.size(),
                    vazeci == null ? null : vazeci.getPecatStanje(), razmene.get(p.getId()).otpremioTudji(),
                    razmene.get(p.getId()).njegovFajlKodDrugog(), p.isBezPecataDozvoljeno()));
        }
        return r;
    }

    /** Veze jednog primerka sa fajlovima drugih studenata; {@code mesano}: neki primljen fajl je {@code MESANO}. */
    public record Razmena(boolean mesano, List<VezaSaFajlom> veze) {
        public boolean otpremioTudji() {
            return mesano || ima(VezaSaFajlom.Smer.OTPREMIO_NJEGOV);
        }

        public boolean njegovFajlKodDrugog() {
            return ima(VezaSaFajlom.Smer.ON_OTPREMIO_MOJ);
        }

        private boolean ima(VezaSaFajlom.Smer smer) {
            return veze.stream().anyMatch(v -> v.smer() == smer);
        }
    }

    /**
     * Razmena po id-ju primerka, iz odbijenih pokušaja i pečata u primljenim fajlovima ovog testa. Fajl istog studenta sa drugog testa
     * nije tuđ.
     */
    public Map<Long, Razmena> razmene(Test test, List<TestPrimerak> primerci) {
        if (primerci.isEmpty()) return Map.of();
        List<PredatiFajl> fajlovi = fajlRepository.zaTest(test.getId());
        Map<Long, Set<Long>> poId = new HashMap<>();
        Map<Long, Set<String>> poPecatu = new HashMap<>();
        for (TestDogadjaj d : dogadjajRepository.zaPrimerke(primerci.stream().map(TestPrimerak::getId).toList())) {
            List<Long> vlasnici = OtpremanjeFajla.vlasnici(d);
            if (!vlasnici.isEmpty()) poId.computeIfAbsent(d.getPrimerakId(), k -> new HashSet<>()).addAll(vlasnici);
        }
        for (PredatiFajl f : fajlovi) {
            if (f.getPecatTudji() != null) poPecatu.computeIfAbsent(f.getPrimerakId(), k -> new HashSet<>()).addAll(List.of(f.getPecatTudji().split(",")));
        }
        Set<Long> ids = poId.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
        Set<String> pecati = poPecatu.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
        Map<Long, TestPrimerak> vlasnici = new HashMap<>();
        if (!ids.isEmpty()) primerakRepository.findAllById(ids).forEach(x -> vlasnici.put(x.getId(), x));
        if (!pecati.isEmpty()) primerakRepository.saPecatima(pecati).forEach(x -> vlasnici.put(x.getId(), x));

        Map<Long, Set<VezaSaFajlom>> veze = new HashMap<>();
        for (TestPrimerak p : primerci) {
            Set<Long> svojiIds = poId.getOrDefault(p.getId(), Set.of());
            Set<String> svojiPecati = poPecatu.getOrDefault(p.getId(), Set.of());
            if (svojiIds.isEmpty() && svojiPecati.isEmpty()) continue;
            for (TestPrimerak v : vlasnici.values()) {
                if (!svojiIds.contains(v.getId()) && !svojiPecati.contains(v.getPecat()) || v.getStudent().getId().equals(p.getStudent().getId())) continue;
                veze.computeIfAbsent(p.getId(), k -> new HashSet<>()).add(new VezaSaFajlom(student(v.getStudent()), VezaSaFajlom.Smer.OTPREMIO_NJEGOV));
                veze.computeIfAbsent(v.getId(), k -> new HashSet<>()).add(new VezaSaFajlom(student(p.getStudent()), VezaSaFajlom.Smer.ON_OTPREMIO_MOJ));
            }
        }
        Set<Long> mesani = fajlovi.stream().filter(f -> f.getPecatStanje() == PecatStanje.MESANO).map(PredatiFajl::getPrimerakId).collect(Collectors.toSet());
        return primerci.stream().collect(Collectors.toMap(TestPrimerak::getId, p -> new Razmena(mesani.contains(p.getId()),
                veze.getOrDefault(p.getId(), Set.of()).stream()
                        .sorted(Comparator.comparing(VezaSaFajlom::smer).thenComparing(v -> v.student().id())).toList())));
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
