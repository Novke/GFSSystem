package tri.novica.gfssystem.service.uzivo;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import tri.novica.gfssystem.dto.uzivo.*;
import tri.novica.gfssystem.entity.Predmet;
import tri.novica.gfssystem.entity.uzivo.TipPitanja;
import tri.novica.gfssystem.entity.uzivo.TipSlajda;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.PredmetRepository;
import tri.novica.gfssystem.utility.SkolskaGodina;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Rang tačnosti nad pravom MySQL bazom (kao CI), kroz prave servise: dva izvođenja jednog predavanja (dva pitanja,
 * jedno), prijavljen student, gost sa istim imenom u oba izvođenja, propušteno pitanje, rang predavanja, kartica
 * studenta i rang grupe; projektor ({@code L}, {@code Shift+L}) i telefoni van takmičenja.
 */
@SpringBootTest
class RangTacnostiDbTest {

    @Autowired RangTacnostiService rangService;
    @Autowired UcesnikService ucesnikService;
    @Autowired OdgovorService odgovorService;
    @Autowired IzvodjenjeService izvodjenjeService;
    @Autowired StanjeService stanjeService;
    @Autowired PrezentacijaService prezentacijaService;
    @Autowired PredmetRepository predmetRepository;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;

    final String oznaka = UUID.randomUUID().toString().substring(0, 8);
    final List<Long> prezentacije = new ArrayList<>();
    final List<Long> studenti = new ArrayList<>();
    Predmet predmet;
    Long grupaId;
    Long predavanjeId;
    Long ana;
    Long bojan;
    Long ceca;

    @BeforeEach
    void setUp() {
        predmet = new Predmet();
        predmet.setNaziv("Rang tačnosti DB " + oznaka);
        predmet = predmetRepository.save(predmet);
        jdbc.update("insert into grupe (naziv, godina_upisa) values (?, 2025)", "RT-" + oznaka);
        grupaId = jdbc.queryForObject("select id from grupe where naziv = ?", Long.class, "RT-" + oznaka);
        ana = student("Ana", "Anić", "1");
        bojan = student("Bojan", "Bojić", "2");
        ceca = student("Ceca", "Cecić", "3");
        jdbc.update("insert into predavanja (predmet_id, grupa_id, rb, datum, tema, posecenost, zavrseno) "
                + "values (?, ?, 4, curdate(), 'Sile', 0, 0)", predmet.getId(), grupaId);
        predavanjeId = jdbc.queryForObject("select max(id) from predavanja where predmet_id = ?", Long.class, predmet.getId());
        // izvođenje sa predavanja prima samo studenta na času (spec ekrana predavanja): svi su čekirani
        for (Long s : List.of(ana, bojan, ceca)) {
            jdbc.update("insert into cekiranja (predavanje_id, student_id, vreme) values (?, ?, ?)",
                    predavanjeId, s, LocalDateTime.now(clock));
        }
    }

    /**
     * Gost u izvođenju predavanja iz vremena pre ekrana predavanja (danas takvo izvođenje traži prijavu studenta): ulazi
     * dok izvođenje privremeno nema predavanje. Rang predavanja i dalje spaja takve goste po imenu.
     */
    Long gostIzRanije(IzvodjenjeInfo i, String ime) {
        jdbc.update("update izvodjenja set predavanje_id = null where id = ?", i.id());
        try {
            return ucesnikService.prijavi(i.kod(), ime).info().ucesnikId();
        } finally {
            jdbc.update("update izvodjenja set predavanje_id = ? where id = ?", predavanjeId, i.id());
        }
    }

    @AfterEach
    void tearDown() {
        for (Long id : prezentacije) {
            jdbc.update("update izvodjenja set status = 'ZAVRSENO', aktivan_kod = null where prezentacija_id = ?", id);
            try {
                prezentacijaService.obrisi(id);
            } catch (SystemException e) {
                // već obrisana
            }
        }
        jdbc.update("delete from predavanja where id = ?", predavanjeId);
        studenti.forEach(s -> jdbc.update("delete from studenti where id = ?", s));
        jdbc.update("delete from grupe where id = ?", grupaId);
        predmetRepository.deleteById(predmet.getId());
    }

    Long student(String ime, String prezime, String indeks) {
        String pun = "RT-" + oznaka + "-" + indeks;
        jdbc.update("insert into studenti (ime, prezime, godina, indeks, grupa_id) values (?, ?, 2025, ?, ?)",
                ime, prezime, pun, grupaId);
        Long id = jdbc.queryForObject("select id from studenti where indeks = ?", Long.class, pun);
        studenti.add(id);
        return id;
    }

    /** Prezentacija sa {@code n} JEDAN_TACAN pitanja (prva opcija tačna) i jednom anketom na kraju. */
    PrezentacijaDetails prezentacija(String naziv, int n) {
        PrezentacijaDetails p = prezentacijaService.kreiraj(new CreatePrezentacijaCmd(predmet.getId(), naziv, null, null));
        prezentacije.add(p.id());
        for (int i = 0; i < n; i++) {
            prezentacijaService.dodajSlajd(p.id(), new SlajdCmd(TipSlajda.PITANJE, null, null, null, null, false,
                    new PitanjeCmd(TipPitanja.JEDAN_TACAN, "Pitanje " + i, null, null,
                            List.of(new OpcijaCmd("Tačno", true), new OpcijaCmd("Netačno", false)),
                            null, null, null, null, null, null, null, null), null, null), null);
        }
        prezentacijaService.dodajSlajd(p.id(), new SlajdCmd(TipSlajda.PITANJE, null, null, null, null, false,
                new PitanjeCmd(TipPitanja.ANKETA, "Anketa", null, null,
                        List.of(new OpcijaCmd("Da", false), new OpcijaCmd("Ne", false)),
                        null, null, null, null, null, null, null, null), null, null), null);
        return prezentacijaService.detalji(p.id());
    }

    void k(Long id, TipKomande tip) {
        izvodjenjeService.komanda(id, new KomandaCmd(tip, null));
    }

    /** Otvara sledeći slajd-pitanje (SLEDECI do pitanja, pa otvaranje) i vraća id runde. */
    Long otvoriSledece(Long id) {
        k(id, TipKomande.SLEDECI);
        k(id, TipKomande.OTVORI_ZATVORI);
        return stanjeService.nastavnicko(id).runda().id();
    }

    void odgovori(Long iz, Long ucesnik, Long runda, Long opcija) {
        odgovorService.odgovori(iz, ucesnik, new OdgovorCmd(runda, List.of(opcija), null, null, null));
    }

    Long opcija(PrezentacijaDetails p, int slajd, int i) {
        return p.slajdovi().get(slajd).pitanje().opcije().get(i).id();
    }

    @Test
    void izvodjenjePredavanjeStudentIGrupa() {
        // izvođenje 1: dva pitanja; Ana (student) 2/2, Bojan (student) 1/2, gost "Mile" propušta drugo
        PrezentacijaDetails p1 = prezentacija("Prva", 2);
        IzvodjenjeInfo i1 = izvodjenjeService.pokreni(p1.id(), new PokreniCmd(true, null, predavanjeId));
        Long u1Ana = ucesnikService.prijavi(i1.kod(), "x", Optional.of(ana)).info().ucesnikId();
        Long u1Bojan = ucesnikService.prijavi(i1.kod(), "x", Optional.of(bojan)).info().ucesnikId();
        Long u1Mile = gostIzRanije(i1, "Mile");

        Long r1 = otvoriSledece(i1.id());
        odgovori(i1.id(), u1Ana, r1, opcija(p1, 0, 0));
        odgovori(i1.id(), u1Bojan, r1, opcija(p1, 0, 1));
        odgovori(i1.id(), u1Mile, r1, opcija(p1, 0, 0));
        k(i1.id(), TipKomande.OTVORI_ZATVORI);
        Long r2 = otvoriSledece(i1.id());
        odgovori(i1.id(), u1Ana, r2, opcija(p1, 1, 0));
        odgovori(i1.id(), u1Bojan, r2, opcija(p1, 1, 0));

        // konzola: otvorena runda 2 se Miletu ne računa dok se ne zatvori
        Map<String, RangTacnostiStavka> rang = poImenu(rangService.zaIzvodjenje(i1.id()));
        assertEquals(1, rang.get("Mile").dugovanih());
        k(i1.id(), TipKomande.OTVORI_ZATVORI);
        rang = poImenu(rangService.zaIzvodjenje(i1.id()));
        assertEquals(List.of(2.0, 1.0), List.of(rang.get("Ana Anić").tacnih(), rang.get("Bojan Bojić").tacnih()));
        assertEquals(2, rang.get("Mile").dugovanih());
        assertEquals(1, rang.get("Ana Anić").mesto());
        assertEquals(100, rang.get("Ana Anić").procenat());
        assertEquals(2.0, rang.get("Ana Anić").zvezdice());
        assertEquals(ana, rang.get("Ana Anić").studentId());
        assertTrue(rang.get("Mile").gost());
        assertNull(rang.get("Ana Anić").poeni()); // nije takmičenje

        // projektor van takmičenja: L daje rang tačnosti, telefoni ne dobijaju rang-listu
        k(i1.id(), TipKomande.RANG_LISTA);
        NastavnickoStanje st = stanjeService.nastavnicko(i1.id());
        assertEquals(RangPrikaz.IZVODJENJE, st.rangPrikaz());
        assertNull(st.javnaRangLista());
        assertEquals("Ana A.", st.javniRangTacnosti().getFirst().ime(), "projektor: kratko ime");
        assertNull(st.javniRangTacnosti().getFirst().studentId());
        assertNull(stanjeService.javno(i1.id()).rangLista());
        assertFalse(st.imaRangPredavanja()); // još nema drugog izvođenja
        SystemException e = assertThrows(SystemException.class, () -> k(i1.id(), TipKomande.RANG_PREDAVANJA));
        assertEquals(409, e.getCode());
        k(i1.id(), TipKomande.ZAVRSI);

        // izvođenje 2: jedno pitanje; Ana netačno, Ceca tačno, gost " mile " (isto ime) netačno
        PrezentacijaDetails p2 = prezentacija("Druga", 1);
        IzvodjenjeInfo i2 = izvodjenjeService.pokreni(p2.id(), new PokreniCmd(true, null, predavanjeId));
        Long u2Ana = ucesnikService.prijavi(i2.kod(), "x", Optional.of(ana)).info().ucesnikId();
        Long u2Ceca = ucesnikService.prijavi(i2.kod(), "x", Optional.of(ceca)).info().ucesnikId();
        Long u2Mile = gostIzRanije(i2, " mile ");
        Long r3 = otvoriSledece(i2.id());
        odgovori(i2.id(), u2Ana, r3, opcija(p2, 0, 1));
        odgovori(i2.id(), u2Ceca, r3, opcija(p2, 0, 0));
        odgovori(i2.id(), u2Mile, r3, opcija(p2, 0, 1));

        // projektor: Shift+L pre TACAN ne računa trenutnu rundu
        assertTrue(stanjeService.nastavnicko(i2.id()).imaRangPredavanja());
        k(i2.id(), TipKomande.OTVORI_ZATVORI);
        k(i2.id(), TipKomande.RANG_PREDAVANJA);
        st = stanjeService.nastavnicko(i2.id());
        assertEquals(RangPrikaz.PREDAVANJE, st.rangPrikaz());
        Map<String, RangTacnostiStavka> projektor = poImenu(st.javniRangTacnosti());
        assertEquals(2, projektor.get("Ana A.").dugovanih());
        assertNull(projektor.get("Ceca C.")); // jedino pitanje joj je trenutno
        k(i2.id(), TipKomande.TACAN);
        projektor = poImenu(stanjeService.nastavnicko(i2.id()).javniRangTacnosti());
        assertEquals(3, projektor.get("Ana A.").dugovanih());
        assertEquals(1.0, projektor.get("Ceca C.").tacnih());
        izvodjenjeService.komanda(i2.id(), new KomandaCmd(TipKomande.RANG_BROJ, 1));
        st = stanjeService.nastavnicko(i2.id());
        assertEquals(1, st.rangBroj());
        assertEquals(1, st.javniRangTacnosti().size(), "na tabli samo prvih N");
        assertNull(st.javniRangTacnosti().getFirst().indeks());
        k(i2.id(), TipKomande.ZAVRSI);

        // vremena odgovora (prosek posle ★ odlučuje): Ceca 2 s, Bojan 5 s, gost 8 s
        jdbc.update("update odgovori set vreme_ms = 2000 where ucesnik_id = ?", u2Ceca);
        jdbc.update("update odgovori set vreme_ms = 5000 where ucesnik_id = ?", u1Bojan);
        jdbc.update("update odgovori set vreme_ms = 8000 where ucesnik_id in (?, ?)", u1Mile, u2Mile);
        jdbc.update("update odgovori set vreme_ms = 9000 where ucesnik_id in (?, ?)", u1Ana, u2Ana);

        // rang predavanja: zbir oba izvođenja, gost spojen po imenu (Ana ★2, pa ★1 po proseku: Ceca, Bojan, gost)
        RangPredavanja pred = rangService.zaPredavanje(predavanjeId);
        assertEquals(2, pred.izvodjenja().size());
        Map<String, RangTacnostiStavka> zbir = poImenu(pred.rang());
        assertEquals(List.of(1, 2, 3, 4), pred.rang().stream().map(RangTacnostiStavka::mesto).toList());
        assertEquals(List.of(ana, ceca, bojan), pred.rang().subList(0, 3).stream().map(RangTacnostiStavka::studentId).toList());
        assertEquals(2.0, zbir.get("Ana Anić").tacnih());
        assertEquals(3, zbir.get("Ana Anić").dugovanih());
        assertEquals(2, zbir.get("Ana Anić").izvodjenja());
        RangTacnostiStavka gost = pred.rang().get(3);
        assertTrue(gost.gost());
        assertEquals(2, gost.izvodjenja());
        assertEquals(3, gost.dugovanih());
        assertEquals(1.0, gost.tacnih());

        // kartica studenta: jedan čas, mesto 1 od 4 (najviše ★)
        UzivoStudenta s = rangService.zaStudenta(ana, null, null);
        assertEquals(1, s.casovi().size());
        UzivoStudentaRed red = s.casovi().getFirst();
        assertEquals(predavanjeId, red.predavanjeId());
        assertEquals("4. Sile", red.naslov());
        assertEquals(1, red.stavka().mesto());
        assertEquals(4, red.ukupnoURangu());
        assertEquals(2.0, s.ukupno().tacnih());
        assertEquals(1, s.ukupno().casova());
        assertTrue(rangService.zaStudenta(ana, null, SkolskaGodina.za(LocalDate.now()) - 1).casovi().isEmpty());
        assertEquals(new UzivoStudenta(null, List.of()), rangService.zaStudenta(ana, predmet.getId() + 100_000, null));

        // grupa: samo studenti grupe, bez gostiju; svi su učestvovali
        UzivoGrupe g = rangService.zaGrupu(grupaId, predmet.getId(), SkolskaGodina.za(LocalDate.now()));
        assertEquals(1, g.brojCasova());
        assertEquals(List.of("Ana Anić", "Ceca Cecić", "Bojan Bojić"),
                g.rang().stream().map(RangTacnostiStavka::ime).toList());
        assertEquals(1, g.rang().getFirst().casova());
    }

    @Test
    void udeoNullPadaNaTacno() {
        PrezentacijaDetails p = prezentacija("Udeo", 1);
        IzvodjenjeInfo iz = izvodjenjeService.pokreni(p.id(), new PokreniCmd(true, null, predavanjeId));
        Long uAna = ucesnikService.prijavi(iz.kod(), "x", Optional.of(ana)).info().ucesnikId();
        Long uBojan = ucesnikService.prijavi(iz.kod(), "x", Optional.of(bojan)).info().ucesnikId();
        Long runda = otvoriSledece(iz.id());
        odgovori(iz.id(), uAna, runda, opcija(p, 0, 0));
        odgovori(iz.id(), uBojan, runda, opcija(p, 0, 1));
        k(iz.id(), TipKomande.OTVORI_ZATVORI);

        // sačuvan udeo se čita (delimično tačno)
        jdbc.update("update odgovori set udeo = 0.5 where ucesnik_id = ?", uAna);
        Map<String, RangTacnostiStavka> rang = poImenu(rangService.zaIzvodjenje(iz.id()));
        assertEquals(0.5, rang.get("Ana Anić").zvezdice());
        assertEquals(0.5, rang.get("Ana Anić").tacnih());
        assertEquals(50, rang.get("Ana Anić").procenat());

        // red bez udela (stariji imidž posle rollback-a): tacno 1 -> 1 ★, tacno 0 -> 0
        jdbc.update("update odgovori set udeo = null where runda_id = ?", runda);
        rang = poImenu(rangService.zaIzvodjenje(iz.id()));
        assertEquals(1.0, rang.get("Ana Anić").zvezdice());
        assertEquals(1.0, rang.get("Ana Anić").tacnih());
        assertEquals(0.0, rang.get("Bojan Bojić").zvezdice());
        assertEquals(1, rang.get("Bojan Bojić").dugovanih());
        assertEquals(1.0, poImenu(rangService.zaPredavanje(predavanjeId).rang()).get("Ana Anić").zvezdice());
    }

    @Test
    void oznakaStarijiUSvimRangovimaSamoNaProjektoruNe() {
        jdbc.update("update studenti set stariji = 1 where id = ?", ana);
        PrezentacijaDetails p = prezentacija("Oznaka", 1);
        IzvodjenjeInfo iz = izvodjenjeService.pokreni(p.id(), new PokreniCmd(true, null, predavanjeId));
        Long uAna = ucesnikService.prijavi(iz.kod(), "x", Optional.of(ana)).info().ucesnikId();
        Long uBojan = ucesnikService.prijavi(iz.kod(), "x", Optional.of(bojan)).info().ucesnikId();
        Long runda = otvoriSledece(iz.id());
        odgovori(iz.id(), uAna, runda, opcija(p, 0, 0));
        odgovori(iz.id(), uBojan, runda, opcija(p, 0, 1));
        k(iz.id(), TipKomande.OTVORI_ZATVORI);

        Map<Long, Boolean> izvodjenja = new HashMap<>();
        rangService.zaIzvodjenje(iz.id()).forEach(s -> izvodjenja.put(s.studentId(), s.stariji()));
        assertEquals(Map.of(ana, true, bojan, false), izvodjenja);
        assertTrue(stariji(rangService.zaPredavanje(predavanjeId).rang(), ana));
        assertFalse(stariji(rangService.zaPredavanje(predavanjeId).rang(), bojan));
        assertTrue(stariji(rangService.zaGrupu(grupaId, null, null).rang(), ana));
        assertTrue(rangService.zaStudenta(ana, null, null).ukupno().stariji());
        assertEquals(Set.of(uAna), new HashSet<>(stanjeService.nastavnicko(iz.id()).ucesnici().stream()
                .filter(UcesnikStanje::stariji).map(UcesnikStanje::id).toList()));

        k(iz.id(), TipKomande.TACAN);
        k(iz.id(), TipKomande.RANG_LISTA);
        assertFalse(stanjeService.nastavnicko(iz.id()).javniRangTacnosti().isEmpty());
        assertTrue(stanjeService.nastavnicko(iz.id()).javniRangTacnosti().stream().noneMatch(RangTacnostiStavka::stariji));
    }

    private static boolean stariji(List<RangTacnostiStavka> rang, Long studentId) {
        return rang.stream().filter(s -> studentId.equals(s.studentId())).findFirst().orElseThrow().stariji();
    }

    @Test
    void grupaBezUcescaINepoznatId() {
        UzivoGrupe g = rangService.zaGrupu(grupaId, null, null);
        assertEquals(0, g.brojCasova());
        assertEquals(3, g.rang().size());
        assertTrue(g.rang().stream().allMatch(r -> r.mesto() == null && r.dugovanih() == 0));
        assertEquals(404, assertThrows(SystemException.class, () -> rangService.zaGrupu(-1L, null, null)).getCode());
        assertEquals(404, assertThrows(SystemException.class, () -> rangService.zaPredavanje(-1L)).getCode());
        assertEquals(404, assertThrows(SystemException.class, () -> rangService.zaStudenta(-1L, null, null)).getCode());
        assertEquals(404, assertThrows(SystemException.class, () -> rangService.zaIzvodjenje(-1L)).getCode());
        assertEquals(400, assertThrows(SystemException.class, () -> rangService.zaGrupu(grupaId, null, 99999)).getCode());
    }

    @Test
    void takmicenjeLOstajeRangPoena() {
        PrezentacijaDetails p = prezentacija("Takmičenje", 1);
        jdbc.update("update prezentacije set takmicenje = 1 where id = ?", p.id());
        IzvodjenjeInfo i = izvodjenjeService.pokreni(p.id(), new PokreniCmd(true, null, null));
        Long u = ucesnikService.prijavi(i.kod(), "Zoki").info().ucesnikId();
        Long r = otvoriSledece(i.id());
        odgovori(i.id(), u, r, opcija(p, 0, 0));
        k(i.id(), TipKomande.OTVORI_ZATVORI);
        k(i.id(), TipKomande.RANG_LISTA);
        NastavnickoStanje st = stanjeService.nastavnicko(i.id());
        assertNotNull(st.javnaRangLista());
        assertNull(st.javniRangTacnosti());
        assertNotNull(stanjeService.javno(i.id()).rangLista());
        assertTrue(rangService.zaIzvodjenje(i.id()).getFirst().poeni() > 0);
    }

    @Test
    void rundaKojaSeNeRacunaIspadaIzRangaTacnostiIPoena() {
        PrezentacijaDetails p = prezentacija("Preskočeno", 2);
        jdbc.update("update prezentacije set takmicenje = 1 where id = ?", p.id());
        IzvodjenjeInfo i = izvodjenjeService.pokreni(p.id(), new PokreniCmd(true, null, predavanjeId));
        Long u = gostIzRanije(i, "Zoki");
        Long r1 = otvoriSledece(i.id());
        odgovori(i.id(), u, r1, opcija(p, 0, 0));
        k(i.id(), TipKomande.OTVORI_ZATVORI);
        Long r2 = otvoriSledece(i.id());   // "preskočen": otvoren pa zatvoren bez odgovora
        k(i.id(), TipKomande.OTVORI_ZATVORI);
        assertEquals(2, rangService.zaIzvodjenje(i.id()).getFirst().dugovanih());
        assertEquals(1, stanjeService.licno(i.id(), u).dugovanih(), "telefon: trenutna runda tek posle TACAN");
        k(i.id(), TipKomande.TACAN);
        assertEquals(2, stanjeService.licno(i.id(), u).dugovanih());

        // u toku: isključenje odmah menja rang i tačnost na telefonu, i objavljuje novo stanje
        long verzija = stanjeService.nastavnicko(i.id()).verzija();
        IzvodjenjeRezultati rez = izvodjenjeService.neRacunaSe(i.id(), r2, true);
        assertTrue(stanjeService.nastavnicko(i.id()).verzija() > verzija);
        assertEquals(List.of(false, true), rez.pitanja().stream().map(RezultatPitanja::neRacunaSe).toList());
        assertEquals(List.of(true, true), rez.pitanja().stream().map(RezultatPitanja::poslednjaRunda).toList());
        RangTacnostiStavka zoki = rangService.zaIzvodjenje(i.id()).getFirst();
        assertEquals(1, zoki.dugovanih());
        assertEquals(100, zoki.procenat());
        assertEquals(1, stanjeService.licno(i.id(), u).dugovanih());
        int poeni = zoki.poeni();

        // isključena je i runda sa odgovorom: ni poeni ni tačnost ne ostaju
        izvodjenjeService.neRacunaSe(i.id(), r1, true);
        assertTrue(rangService.zaIzvodjenje(i.id()).isEmpty(), "niko više ne duguje ništa");
        assertEquals(0, izvodjenjeService.rezultati(i.id()).rangLista().getFirst().poeni());
        izvodjenjeService.neRacunaSe(i.id(), r1, false);
        assertEquals(poeni, (int) rangService.zaIzvodjenje(i.id()).getFirst().poeni());

        // naknadno, posle kraja: važi i za rang predavanja
        k(i.id(), TipKomande.ZAVRSI);
        assertEquals(1, poImenu(rangService.zaPredavanje(predavanjeId).rang()).get("Zoki").dugovanih());
        izvodjenjeService.neRacunaSe(i.id(), r2, false);
        assertEquals(2, poImenu(rangService.zaPredavanje(predavanjeId).rang()).get("Zoki").dugovanih());

        // runda drugog izvođenja je 404
        SystemException e = assertThrows(SystemException.class, () -> izvodjenjeService.neRacunaSe(i.id() + 100_000, r2, true));
        assertEquals(404, e.getCode());
        PrezentacijaDetails drugo = prezentacija("Drugo", 1);
        IzvodjenjeInfo i2 = izvodjenjeService.pokreni(drugo.id(), new PokreniCmd(true, null, null));
        e = assertThrows(SystemException.class, () -> izvodjenjeService.neRacunaSe(i2.id(), r2, true));
        assertEquals(404, e.getCode());
    }

    static Map<String, RangTacnostiStavka> poImenu(List<RangTacnostiStavka> rang) {
        Map<String, RangTacnostiStavka> m = new HashMap<>();
        rang.forEach(r -> m.put(r.ime(), r));
        return m;
    }
}
