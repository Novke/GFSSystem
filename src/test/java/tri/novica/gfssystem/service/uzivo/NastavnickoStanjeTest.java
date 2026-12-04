package tri.novica.gfssystem.service.uzivo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import tools.jackson.databind.json.JsonMapper;
import tri.novica.gfssystem.dto.uzivo.*;
import tri.novica.gfssystem.entity.Predmet;
import tri.novica.gfssystem.entity.uzivo.*;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.repository.uzivo.*;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * {@link StanjeService#nastavnicko}, {@code rezultati} i {@code lista} nad mock repozitorijumima: S2 (JEDAN_TACAN) je
 * trenutni, runda 1 je zatvorena, runda 2 (posle PONOVI) otvorena sa rokom; Cvele je izbačen.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class NastavnickoStanjeTest {

    static final ZoneId ZONA = ZoneId.of("Europe/Belgrade");
    static final LocalDateTime T0 = LocalDateTime.of(2026, 10, 7, 12, 0);
    static final Long IZ = 5L;

    @Mock ZadaciSlajdova zadaci;
    @Mock ZadatakDodelaRepository dodelaRepository;
    @Mock IzvodjenjeRepository izvodjenjeRepository;
    @Mock SlajdRepository slajdRepository;
    @Mock PitanjeRundaRepository rundaRepository;
    @Mock OdgovorRepository odgovorRepository;
    @Mock UcesnikRepository ucesnikRepository;

    final MutableClock clock = new MutableClock(T0.plusSeconds(5).atZone(ZONA).toInstant(), ZONA);
    final JsonMapper jsonMapper = JsonMapper.builder().build();
    final PovezanostRegistar povezanost = new PovezanostRegistar();
    StanjeService service;

    Prezentacija prez;
    Slajd s1;
    Slajd s2;
    Slajd s3;
    Izvodjenje iz;
    PitanjeRunda r1;
    PitanjeRunda r2;
    Ucesnik ana;
    Ucesnik bojan;
    Ucesnik cvele;
    final List<PitanjeRunda> runde = new ArrayList<>();
    final List<Odgovor> odgovori = new ArrayList<>();

    @BeforeEach
    void setUp() {
        Predmet predmet = new Predmet();
        predmet.setId(7L);
        prez = new Prezentacija();
        prez.setId(1L);
        prez.setNaziv("Uvod");
        prez.setPredmet(predmet);
        s1 = new Slajd();
        s1.setId(11L);
        s1.setRb(1);
        s1.setTip(TipSlajda.INFO);
        s1.setSadrzaj("- a\n- b");
        s1.setPostepeno(true);
        s2 = pitanje(12L, 2, TipPitanja.JEDAN_TACAN);
        s3 = pitanje(13L, 3, TipPitanja.ANKETA);

        iz = new Izvodjenje();
        iz.setId(IZ);
        iz.setPrezentacija(prez);
        iz.setKod("123456");
        iz.setStatus(StatusIzvodjenja.AKTIVNO);
        iz.setPocetak(T0);
        iz.setPrikaz(Prikaz.SLAJD);
        iz.setTrenutniSlajdId(12L);
        iz.setFaza(Faza.OTVORENO);
        iz.setEkran(Ekran.CRN);
        iz.setTelefonPrikaz(TelefonPrikaz.DUGMAD);
        iz.setTakmicenje(true);
        iz.setVerzija(17);

        r1 = runda(201L, 1, T0.minusMinutes(2));
        r1.setZatvoreno(T0.minusMinutes(1));
        r2 = runda(202L, 2, T0);
        r2.setRok(T0.plusSeconds(20));
        r2.setTrajanjeMs(20_000L);
        iz.setTrenutnaRundaId(202L);

        ana = ucesnik(31L, "Ana", false, 1);
        bojan = ucesnik(32L, "Bojan", false, 2);
        cvele = ucesnik(33L, "Cvele", true, 3);
        // runda 1: Ana tačno (1000), Bojan netačno; runda 2: Bojan tačno (800), izbačeni Cvele tačno
        odgovori.add(odgovor(r1, ana, "121", true, 1000, 1));
        odgovori.add(odgovor(r1, bojan, "122", false, 0, 2));
        odgovori.add(odgovor(r2, bojan, "121", true, 800, 3));
        odgovori.add(odgovor(r2, cvele, "121", true, 900, 4));

        when(izvodjenjeRepository.findSaVezama(IZ)).thenReturn(Optional.of(iz));
        when(slajdRepository.findAllByPrezentacijaIdOrderByRbAsc(1L)).thenReturn(List.of(s1, s2, s3));
        when(rundaRepository.findAllByIzvodjenjeIdOrderByOtvorenoAscIdAsc(IZ)).thenReturn(runde);
        when(ucesnikRepository.findAllByIzvodjenjeIdOrderByKreiranoAsc(IZ)).thenReturn(List.of(ana, bojan, cvele));
        when(odgovorRepository.findAllByRundaIzvodjenjeId(IZ)).thenReturn(odgovori);

        service = new StanjeService(izvodjenjeRepository, slajdRepository, rundaRepository, odgovorRepository,
                ucesnikRepository, org.mockito.Mockito.mock(tri.novica.gfssystem.repository.uzivo.OznakaPonasanjaRepository.class), dodelaRepository, povezanost, jsonMapper, new PlatnoJson(), zadaci,
                org.mockito.Mockito.mock(tri.novica.gfssystem.repository.cas.CekiranjeRepository.class),
                org.mockito.Mockito.mock(RangTacnostiService.class), new RangPrikazRegistar(),
                org.mockito.Mockito.mock(tri.novica.gfssystem.service.fajlovi.FajloviStanja.class),
                org.mockito.Mockito.mock(CrtanjeService.class), clock);
    }

    Slajd pitanje(Long id, int rb, TipPitanja tip) {
        Pitanje p = new Pitanje();
        p.setId(id * 10);
        p.setTip(tip);
        p.setTekst("Pitanje " + id);
        for (int i = 0; i < 2; i++) {
            PitanjeOpcija o = new PitanjeOpcija();
            o.setId(id * 10 + i + 1);
            o.setRb(i + 1);
            o.setTekst("Opcija " + (i + 1));
            o.setTacna(tip != TipPitanja.ANKETA && i == 0);
            p.getOpcije().add(o);
        }
        Slajd s = new Slajd();
        s.setId(id);
        s.setRb(rb);
        s.setTip(TipSlajda.PITANJE);
        s.setPitanje(p);
        return s;
    }

    PitanjeRunda runda(Long id, int redniBroj, LocalDateTime otvoreno) {
        PitanjeRunda r = new PitanjeRunda();
        r.setId(id);
        r.setIzvodjenje(iz);
        r.setSlajdId(12L);
        r.setRedniBroj(redniBroj);
        r.setOtvoreno(otvoreno);
        r.setSnimak(jsonMapper.writeValueAsString(PitanjeSnimak.od(s2)));
        runde.add(r);
        return r;
    }

    Ucesnik ucesnik(Long id, String ime, boolean izbacen, int minut) {
        Ucesnik u = new Ucesnik();
        u.setId(id);
        u.setIme(ime);
        u.setIzbacen(izbacen);
        u.setIzvodjenje(iz);
        u.setKreirano(T0.minusMinutes(10 - minut));
        return u;
    }

    Odgovor odgovor(PitanjeRunda r, Ucesnik u, String opcije, boolean tacno, int poeni, int sekund) {
        Odgovor o = new Odgovor();
        o.setId(400L + odgovori.size());
        o.setRunda(r);
        o.setUcesnik(u);
        o.setOpcije(opcije);
        o.setTacno(tacno);
        o.setPoeni(poeni);
        o.setVremeMs(sekund * 1000L);
        o.setKreirano(r.getOtvoreno().plusSeconds(sekund));
        return o;
    }

    @Test
    void stanjeNaOtvorenomPitanju() {
        povezanost.povezan(31L, "s-1");
        povezanost.povezan(33L, "s-2");

        NastavnickoStanje st = service.nastavnicko(IZ);

        assertEquals(17, st.verzija());
        assertEquals(clock.millis(), st.serverVremeMs());
        assertEquals(T0.atZone(ZONA).toInstant().toEpochMilli(), st.pocetakMs());
        assertEquals(Prikaz.SLAJD, st.prikaz());
        assertEquals(1, st.indeks());
        assertEquals(3, st.brojSlajdova());
        assertEquals(12L, st.trenutniSlajd().id());
        assertEquals(13L, st.sledeciSlajd().id());
        assertEquals(0, st.brojStavki());
        assertEquals(Faza.OTVORENO, st.faza());
        assertEquals(Ekran.CRN, st.ekran());
        assertEquals(new RundaInfo(202L, 2, T0.plusSeconds(20).atZone(ZONA).toInstant().toEpochMilli(), null, true),
                st.runda());

        // izvođenje: neizbačeni učesnici i broj postavljenih pitanja (rundi)
        assertEquals(2, st.izvodjenje().brojUcesnika());
        assertEquals(2, st.izvodjenje().brojPitanja());
        assertEquals(new PrezentacijaKratko(1L, "Uvod", 7L), st.izvodjenje().prezentacija());

        // rezultat uživo: tačnost uvek vidljiva nastavniku, izbačeni se ne broji
        assertEquals(1, st.brojOdgovora());
        Rezultat rez = st.rezultat();
        assertEquals(1, rez.ukupno());
        assertEquals(List.of(new RezultatOpcija(121L, "Opcija 1", 1, true), new RezultatOpcija(122L, "Opcija 2", 0, false)),
                rez.opcije());

        // učesnici bez izbačenih; poeni samo iz poslednje runde (Anin poen iz runde 1 više ne važi)
        assertEquals(List.of(new UcesnikStanje(31L, "Ana", 0, true, false), new UcesnikStanje(32L, "Bojan", 800, false, true,
                        null, true, 3000L, "A", false, false, null, false, 0, false, 1.0)),
                st.ucesnici());
        assertEquals(1, st.brojPovezanih());
        assertEquals(List.of(new RangStavka(1, 32L, "Bojan", 800), new RangStavka(2, 31L, "Ana", 0)), st.rangLista());
    }

    static ZadatakSlajdaInfo opisZadatka(long grupaId) {
        return new ZadatakSlajdaInfo(grupaId, 120, 2, null, "Grupa " + grupaId, List.of(), true, 3, List.of(0, 3, 0), List.of(), false, List.of(),
                List.of(), null);
    }

    static void uZadatak(Slajd s) {
        s.setTip(TipSlajda.ZADATAK);
        s.setPitanje(null);
    }

    @Test
    void zadatakSlajdoviSeOpisujuJednomPoSnimku() {
        uZadatak(s2);
        uZadatak(s3);
        ZadatakSlajdaInfo z12 = opisZadatka(12L);
        ZadatakSlajdaInfo z13 = opisZadatka(13L);
        when(zadaci.za(eq(7L), anyCollection())).thenReturn(Map.of(12L, z12, 13L, z13));

        StanjeService.Snimci snimci = service.snimci(IZ);

        // tri snimka (javno, lična, nastavničko) iz jednog učitavanja: jedan batch opis za oba slajda, nijedan pojedinačni
        verify(zadaci, times(1)).za(eq(7L), argThat((java.util.Collection<Slajd> c) -> c.size() == 2
                && c.contains(s2) && c.contains(s3)));
        verify(zadaci, never()).za(any(Slajd.class));
        verifyNoMoreInteractions(zadaci);
        assertSame(z12, snimci.nastavnicko().trenutniSlajd().zadatak());
        assertSame(z13, snimci.nastavnicko().sledeciSlajd().zadatak());
    }

    @Test
    void samoSledeciZadatakSeOpisujeSamoNjega() {
        uZadatak(s3);
        ZadatakSlajdaInfo z13 = opisZadatka(13L);
        when(zadaci.za(eq(7L), anyCollection())).thenReturn(Map.of(13L, z13));

        NastavnickoStanje st = service.nastavnicko(IZ);

        verify(zadaci, times(1)).za(eq(7L), argThat((java.util.Collection<Slajd> c) -> c.size() == 1 && c.contains(s3)));
        assertNull(st.trenutniSlajd().zadatak());
        assertSame(z13, st.sledeciSlajd().zadatak());
    }

    @Test
    void uPrijaviSeOpisujePrviSlajdKaoSledeci() {
        uZadatak(s1);
        iz.setPrikaz(Prikaz.PRIJAVA);
        iz.setTrenutniSlajdId(null);
        iz.setFaza(null);
        iz.setTrenutnaRundaId(null);
        ZadatakSlajdaInfo z11 = opisZadatka(11L);
        when(zadaci.za(eq(7L), anyCollection())).thenReturn(Map.of(11L, z11));

        NastavnickoStanje st = service.nastavnicko(IZ);

        assertNull(st.trenutniSlajd());
        assertSame(z11, st.sledeciSlajd().zadatak());
    }

    @Test
    void bezZadatakSlajdaOpisZadatakaSeNeTrazi() {
        service.snimci(IZ);
        service.nastavnicko(IZ);
        service.javno(IZ);

        verifyNoInteractions(zadaci);
    }

    @Test
    void snimakNosiPrelazTrenutnogISledecegSlajda() {
        s2.setPrelaz(new PrelazSlajda(TipPrelaza.GURANJE, SmerPrelaza.LEVO, 700));
        s3.setPrelaz(new PrelazSlajda(TipPrelaza.FADE, null, 300));

        NastavnickoStanje st = service.nastavnicko(IZ);

        assertNotNull(st.trenutniSlajd().prelaz());
        assertEquals(new Prelaz(TipPrelaza.GURANJE, SmerPrelaza.LEVO, 700), st.trenutniSlajd().prelaz());
        assertEquals(new Prelaz(TipPrelaza.FADE, null, 300), st.sledeciSlajd().prelaz());
    }

    @Test
    void slajdBezPrelazaUSnimkuImaPrelazNull() {
        // Hibernate vraća null za @Embedded kad su sve kolone null; i prazan embeddable (efekat null) je bez prelaza
        s3.setPrelaz(new PrelazSlajda(null, null, null));

        NastavnickoStanje st = service.nastavnicko(IZ);

        assertNull(st.trenutniSlajd().prelaz());
        assertNull(st.sledeciSlajd().prelaz());
    }

    @Test
    void konzolaZnaKoJeStarijiStudent() {
        when(ucesnikRepository.findStariji(IZ)).thenReturn(Set.of(32L));

        List<UcesnikStanje> ucesnici = service.nastavnicko(IZ).ucesnici();

        assertEquals(List.of(false, true), ucesnici.stream().map(UcesnikStanje::stariji).toList());
    }

    @Test
    void projektorDobijaJavneProjekcije() {
        // L i Space dok je pitanje otvoreno: konzola vidi sve uživo, projektor samo ono što vide telefoni
        NastavnickoStanje st = service.nastavnicko(IZ);
        assertNull(st.javnaRangLista(), "rang-lista nije prikazana");
        assertNull(st.javniRezultat(), "rezultati nisu prikazani");

        iz.setRangListaPrikazana(true);
        iz.setRezultatiPrikazani(true);
        st = service.nastavnicko(IZ);
        assertEquals(List.of(new RangStavka(1, 32L, "Bojan", 800), new RangStavka(2, 31L, "Ana", 0)), st.rangLista());
        assertEquals(List.of(new RangStavka(1, null, "Ana", 0), new RangStavka(2, null, "Bojan", 0)), st.javnaRangLista(),
                "poeni trenutne runde ne ulaze pre C");
        assertEquals(Boolean.TRUE, st.rezultat().opcije().get(0).tacna());
        assertEquals(List.of(new RezultatOpcija(121L, "Opcija 1", 1, null), new RezultatOpcija(122L, "Opcija 2", 0, null)),
                st.javniRezultat().opcije());
        JavnoStanje javno = service.javno(IZ);
        assertEquals(javno.rangLista(), st.javnaRangLista());
        // DUGMAD bez Detalja: telefon bez tekstova opcija, projektor sa njima (sala ih vidi na platnu)
        assertEquals(javno.rezultat(), StanjeService.bezTekstovaOpcija(st.javniRezultat()));
        assertNull(javno.rezultat().opcije().get(0).tekst());

        // zatvoreno, tačan prikazan: tek sada poeni i tačnost
        iz.setFaza(Faza.ZATVORENO);
        r2.setZatvoreno(T0.plusSeconds(4));
        iz.setTacanPrikazan(true);
        st = service.nastavnicko(IZ);
        assertEquals(List.of(new RangStavka(1, null, "Bojan", 800), new RangStavka(2, null, "Ana", 0)), st.javnaRangLista());
        assertEquals(Boolean.TRUE, st.javniRezultat().opcije().get(0).tacna());
        iz.setDetaljiDozvoljeni(true);
        javno = service.javno(IZ);
        assertEquals(javno.rangLista(), st.javnaRangLista());
        assertEquals(javno.rezultat(), st.javniRezultat(), "sa Detaljima telefon dobija isti rezultat kao projektor");
    }

    @Test
    void posleBrisanjaSlajdaRundeOstajuGrupisanePoSnimku() {
        r1.setSlajdId(null);
        r2.setSlajdId(null);
        iz.setPrikaz(Prikaz.KRAJ);
        iz.setTrenutniSlajdId(null);
        iz.setFaza(null);
        iz.setTrenutnaRundaId(null);

        NastavnickoStanje st = service.nastavnicko(IZ);

        assertEquals(3, st.indeks());
        assertNull(st.trenutniSlajd());
        assertNull(st.sledeciSlajd());
        assertNull(st.runda());
        assertNull(st.rezultat());
        assertEquals(0, st.brojOdgovora());
        assertEquals(List.of(new RangStavka(1, 32L, "Bojan", 800), new RangStavka(2, 31L, "Ana", 0)), st.rangLista());
        assertFalse(st.ucesnici().get(1).odgovorio());
    }

    @Test
    void zatvorenaRundaBezRokaUStanju() {
        iz.setFaza(Faza.ZATVORENO);
        r2.setZatvoreno(T0.plusSeconds(3));
        NastavnickoStanje st = service.nastavnicko(IZ);
        assertEquals(new RundaInfo(202L, 2, null, null, false), st.runda());
    }

    @Test
    void pauziranTajmer() {
        r2.setRok(null);
        r2.setPreostaloMs(12_000L);
        NastavnickoStanje st = service.nastavnicko(IZ);
        assertEquals(new RundaInfo(202L, 2, null, 12_000L, false), st.runda());
    }

    @Test
    void prijavaIInfoSlajd() {
        iz.setPrikaz(Prikaz.PRIJAVA);
        iz.setTrenutniSlajdId(null);
        iz.setFaza(null);
        iz.setTrenutnaRundaId(null);
        NastavnickoStanje st = service.nastavnicko(IZ);
        assertEquals(-1, st.indeks());
        assertNull(st.trenutniSlajd());
        assertEquals(11L, st.sledeciSlajd().id());

        iz.setPrikaz(Prikaz.SLAJD);
        iz.setTrenutniSlajdId(11L);
        iz.setKorak(1);
        st = service.nastavnicko(IZ);
        assertEquals(0, st.indeks());
        assertEquals(2, st.brojStavki());
        assertEquals(1, st.korak());
    }

    @Test
    void rangListaNajvise10() {
        List<Ucesnik> mnogo = new ArrayList<>();
        for (int i = 0; i < 15; i++) mnogo.add(ucesnik(100L + i, "U" + i, false, i));
        when(ucesnikRepository.findAllByIzvodjenjeIdOrderByKreiranoAsc(IZ)).thenReturn(mnogo);
        NastavnickoStanje st = service.nastavnicko(IZ);
        assertEquals(10, st.rangLista().size());
        assertEquals(15, st.ucesnici().size());
    }

    @Test
    void nepostojeceIzvodjenje404() {
        when(izvodjenjeRepository.findSaVezama(9L)).thenReturn(Optional.empty());
        SystemException e = assertThrows(SystemException.class, () -> service.nastavnicko(9L));
        assertEquals(404, e.getCode());
    }

    @Test
    void ucesnikDelimicnoUdeo() {
        // pitanje postaje "više tačnih" sa obe opcije tačne: Bojan je u rundi 2 izabrao samo prvu (pola)
        s2.getPitanje().setTip(TipPitanja.VISE_TACNIH);
        s2.getPitanje().getOpcije().get(1).setTacna(true);
        runde.forEach(r -> r.setSnimak(jsonMapper.writeValueAsString(PitanjeSnimak.od(s2))));
        Odgovor bojanR2 = odgovori.get(2);
        bojanR2.setTacno(false);
        bojanR2.setUdeo(0.5);
        bojanR2.setPoeni(400);

        List<UcesnikStanje> ucesnici = service.nastavnicko(IZ).ucesnici();
        assertEquals(Boolean.FALSE, ucesnici.get(1).tacno());
        assertEquals(0.5, ucesnici.get(1).udeo());
        assertNull(ucesnici.get(0).udeo(), "bez odgovora nema udela");

        // pregled: procenat po zbiru udela (runda 2: samo Bojan, pola), runda 1 (stari redovi bez udela) po oceni
        IzvodjenjeRezultati rez = service.rezultati(IZ);
        assertEquals(50, rez.pitanja().get(1).procenatTacnih());
        assertEquals(50, rez.pitanja().get(0).procenatTacnih());
        // red bez udela i bez ocene (nemoguće posle V30, ali čitač ne puca): udeo iz snimka i izbora
        bojanR2.setUdeo(null);
        bojanR2.setTacno(null);
        assertEquals(0.5, service.nastavnicko(IZ).ucesnici().get(1).udeo());
        assertEquals(50, service.rezultati(IZ).pitanja().get(1).procenatTacnih());
    }

    @Test
    void rezultatiPoRunduSaProcentomTacnih() {
        IzvodjenjeRezultati rez = service.rezultati(IZ);
        assertEquals(2, rez.pitanja().size());
        RezultatPitanja p1 = rez.pitanja().get(0);
        assertEquals(201L, p1.rundaId());
        assertEquals(12L, p1.slajdId());
        assertEquals(2, p1.rbSlajda());
        assertEquals(1, p1.redniBroj());
        assertEquals(2, p1.brojOdgovora());
        assertEquals(50, p1.procenatTacnih());
        assertEquals(PitanjeSnimak.od(s2), p1.pitanje());
        assertEquals(Boolean.TRUE, p1.rezultat().opcije().get(0).tacna());
        RezultatPitanja p2 = rez.pitanja().get(1);
        assertEquals(1, p2.brojOdgovora(), "izbačeni se ne broji");
        assertEquals(100, p2.procenatTacnih());
        assertEquals(2, rez.rangLista().size());
        assertEquals(2, rez.izvodjenje().brojPitanja());
        assertEquals(iz.isTakmicenje(), rez.takmicenje());
        iz.setTakmicenje(!iz.isTakmicenje());
        assertEquals(iz.isTakmicenje(), service.rezultati(IZ).takmicenje(), "takmičenje iz podešavanja izvođenja");

        // obrisan slajd: rb nepoznat; anketa nema procenat
        r1.setSlajdId(null);
        r1.setSnimak(jsonMapper.writeValueAsString(PitanjeSnimak.od(s3)));
        rez = service.rezultati(IZ);
        assertNull(rez.pitanja().get(0).slajdId());
        assertNull(rez.pitanja().get(0).rbSlajda());
        assertNull(rez.pitanja().get(0).procenatTacnih());
    }

    @Test
    void listaSaBrojevimaJednimUpitom() {
        Izvodjenje drugo = new Izvodjenje();
        drugo.setId(6L);
        drugo.setPrezentacija(prez);
        drugo.setKod("654321");
        drugo.setStatus(StatusIzvodjenja.ZAVRSENO);
        when(izvodjenjeRepository.findZaListu(1L, null, null)).thenReturn(List.of(drugo, iz));
        when(ucesnikRepository.brojPoIzvodjenju(any())).thenReturn(List.<Object[]>of(new Object[]{5L, 2L}));
        when(rundaRepository.brojPoIzvodjenju(any())).thenReturn(List.<Object[]>of(new Object[]{5L, 3L}, new Object[]{6L, 1L}));

        List<IzvodjenjeInfo> lista = service.lista(1L, null, null);

        assertEquals(List.of(6L, 5L), lista.stream().map(IzvodjenjeInfo::id).toList());
        assertEquals(0, lista.get(0).brojUcesnika());
        assertEquals(1, lista.get(0).brojPitanja());
        assertEquals(2, lista.get(1).brojUcesnika());
        assertEquals(3, lista.get(1).brojPitanja());
        assertEquals(List.of(), service.lista(2L, StatusIzvodjenja.AKTIVNO, null));
    }
}
