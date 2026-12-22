package tri.novica.gfssystem.service.ispit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import tri.novica.gfssystem.dto.ispit.SacuvajIspitCmd;
import tri.novica.gfssystem.dto.ispit.SacuvajIspitCmd.SmenaIspitaCmd;
import tri.novica.gfssystem.dto.ispit.SacuvajIspitCmd.TestIspitaCmd;
import tri.novica.gfssystem.dto.ispit.StanjeIspita;
import tri.novica.gfssystem.dto.test.online.StanjeOnline;
import tri.novica.gfssystem.entity.ispit.Ispit;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.ispit.IspitPravila.MestoSmene;
import tri.novica.gfssystem.service.ispit.IspitPravila.SmenaStanja;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.*;

/** Čista pravila zakazivanja ispita: raspored po smenama, trenutna smena, stanje, prijava i provera komande. Bez baze. */
class IspitPravilaTest {

    static final LocalDate DANAS = LocalDate.of(2026, 12, 22);

    // ---------------------------------------------------------------- raspored

    static Map<Long, Long> broj(Map<Long, Long> raspored) {
        return raspored.values().stream().collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
    }

    static List<Long> studenti(int n) {
        return LongStream.rangeClosed(1, n).boxed().toList();
    }

    @Test
    void rasporedJeRavnomeranIObuhvataSve() {
        for (int seme = 0; seme < 20; seme++) {
            Map<Long, Long> r = IspitPravila.rasporedi(studenti(11),
                    List.of(new MestoSmene(1L, null), new MestoSmene(2L, 30), new MestoSmene(3L, null)), new Random(seme));
            assertEquals(11, r.size());
            Map<Long, Long> b = broj(r);
            assertTrue(Collections.max(b.values()) - Collections.min(b.values()) <= 1, b.toString());
        }
    }

    @Test
    void rasporedPostujeKapacitet() {
        Map<Long, Long> b = broj(IspitPravila.rasporedi(studenti(10),
                List.of(new MestoSmene(1L, 2), new MestoSmene(2L, 8)), new Random(1)));
        assertEquals(Map.of(1L, 2L, 2L, 8L), b);
        greska(409, "Nema dovoljno mesta: fali 3.", () -> IspitPravila.rasporedi(studenti(10),
                List.of(new MestoSmene(1L, 3), new MestoSmene(2L, 4)), new Random(1)));
    }

    @Test
    void rasporedJeNasumican() {
        List<MestoSmene> smene = List.of(new MestoSmene(1L, null), new MestoSmene(2L, null));
        assertNotEquals(IspitPravila.rasporedi(studenti(20), smene, new Random(1)),
                IspitPravila.rasporedi(studenti(20), smene, new Random(2)));
    }

    // ---------------------------------------------------------------- trenutna smena

    static SmenaStanja smena(long id, String pocetak, StanjeOnline... testovi) {
        return new SmenaStanja(id, LocalTime.parse(pocetak), List.of(testovi));
    }

    @Test
    void trenutnaSmena() {
        LocalTime sada = LocalTime.of(11, 45);
        assertNull(IspitPravila.trenutnaSmena(List.of(smena(1, "10:10", StanjeOnline.ZAVRSEN),
                smena(2, "11:40", StanjeOnline.PRIPREMA), smena(3, "13:00")), sada), "nijedna ne prima");
        assertEquals(2, IspitPravila.trenutnaSmena(List.of(smena(1, "10:10", StanjeOnline.ZAVRSEN),
                smena(2, "11:40", StanjeOnline.ULAZ)), sada));
        // prva kasni pa su otvorene dve: ona čiji je početak poslednji prošao
        List<SmenaStanja> dve = List.of(smena(1, "10:10", StanjeOnline.U_TOKU), smena(2, "11:40", StanjeOnline.ULAZ));
        assertEquals(2, IspitPravila.trenutnaSmena(dve, sada));
        assertEquals(1, IspitPravila.trenutnaSmena(dve, LocalTime.of(11, 30)));
        assertEquals(1, IspitPravila.trenutnaSmena(dve, LocalTime.of(9, 0)), "nijedna nije počela: najranija");
        assertEquals(1, IspitPravila.trenutnaSmena(List.of(smena(1, "10:10", StanjeOnline.ZAVRSEN, StanjeOnline.ULAZ)), sada),
                "dovoljan je jedan otvoren test");
    }

    // ---------------------------------------------------------------- stanje i prijava

    @Test
    void stanjeIspita() {
        Ispit i = new Ispit();
        i.setDatum(DANAS.plusDays(1));
        assertEquals(StanjeIspita.NACRT, IspitPravila.stanje(i, List.of(), DANAS));
        i.setNajavljen(DANAS.atStartOfDay());
        assertEquals(StanjeIspita.NAJAVLJEN, IspitPravila.stanje(i, List.of(), DANAS));
        i.setRasporedObjavljen(DANAS.atStartOfDay());
        assertEquals(StanjeIspita.RASPORED_OBJAVLJEN, IspitPravila.stanje(i, List.of(), DANAS));
        assertEquals(StanjeIspita.TESTOVI_PRIPREMLJENI,
                IspitPravila.stanje(i, List.of(StanjeOnline.ZAVRSEN, StanjeOnline.PRIPREMA), DANAS));
        assertEquals(StanjeIspita.ODRZAN, IspitPravila.stanje(i, List.of(StanjeOnline.ZAVRSEN), DANAS));
        assertEquals(StanjeIspita.ODRZAN, IspitPravila.stanje(i, List.of(), DANAS.plusDays(2)));
        i.setOtkazan(DANAS.atStartOfDay());
        assertEquals(StanjeIspita.OTKAZAN, IspitPravila.stanje(i, List.of(StanjeOnline.ZAVRSEN), DANAS));
    }

    @Test
    void prijavaOtvorenaDoRoka() {
        LocalDateTime rok = DANAS.atTime(20, 0);
        Ispit i = new Ispit();
        i.setPrijava(true);
        i.setRokPrijave(rok);
        assertFalse(IspitPravila.prijavaOtvorena(i, false, rok), "nacrt");
        i.setNajavljen(DANAS.atStartOfDay());
        assertTrue(IspitPravila.prijavaOtvorena(i, false, rok));
        assertFalse(IspitPravila.prijavaOtvorena(i, false, rok.plusSeconds(1)));
        assertFalse(IspitPravila.prijavaOtvorena(i, true, rok), "testovi pripremljeni");
        i.setRasporedObjavljen(DANAS.atStartOfDay());
        assertFalse(IspitPravila.prijavaOtvorena(i, false, rok));
    }

    // ---------------------------------------------------------------- komanda

    static SacuvajIspitCmd cmd(String naziv, Boolean prijava, LocalDateTime rok, List<TestIspitaCmd> t, List<SmenaIspitaCmd> s) {
        return new SacuvajIspitCmd(1L, 2L, naziv, DANAS, "  A1 ", " ", prijava, rok, t, s, null);
    }

    static final List<TestIspitaCmd> TEST = List.of(new TestIspitaCmd(null, 5L, null, null));

    static SmenaIspitaCmd sm(String pocetak, Integer kapacitet) {
        return new SmenaIspitaCmd(null, pocetak, kapacitet, null);
    }

    @Test
    void komandaSeCistiISmeneIduPoVremenu() {
        IspitPravila.Cista c = IspitPravila.proveri(cmd(" Kolokvijum ", null, null, TEST, List.of(sm("11:40", 5), sm("10:10", null))));
        assertEquals("Kolokvijum", c.naziv());
        assertEquals("A1", c.mesto());
        assertNull(c.napomena());
        assertFalse(c.prijava());
        assertEquals(List.of(LocalTime.of(10, 10), LocalTime.of(11, 40)),
                c.smene().stream().map(IspitPravila.SmenaCista::pocetak).toList());
    }

    @Test
    void neispravnaKomandaJe400() {
        List<SmenaIspitaCmd> s = List.of(sm("10:10", null));
        greska(400, "Naziv ispita je obavezan (do 80 znakova).", () -> IspitPravila.proveri(cmd(" ", null, null, TEST, s)));
        greska(400, "Naziv ispita je obavezan (do 80 znakova).",
                () -> IspitPravila.proveri(cmd("a".repeat(81), null, null, TEST, s)));
        assertDoesNotThrow(() -> IspitPravila.proveri(cmd("😀".repeat(80), null, null, TEST, s)), "dužina u code point-ima");
        greska(400, "Rok prijave je obavezan uz prijavu.", () -> IspitPravila.proveri(cmd("K", true, null, TEST, s)));
        greska(400, "Rok prijave ide samo uz prijavu.",
                () -> IspitPravila.proveri(cmd("K", false, DANAS.atStartOfDay(), TEST, s)));
        greska(400, "Ispit ima od 1 do 4 testa.", () -> IspitPravila.proveri(cmd("K", null, null, List.of(), s)));
        greska(400, "Ispit ima od 1 do 4 testa.", () -> IspitPravila.proveri(cmd("K", null, null, Collections.nCopies(5, TEST.getFirst()), s)));
        greska(400, "Trajanje testa mora biti od 5 do 300 minuta.",
                () -> IspitPravila.proveri(cmd("K", null, null, List.of(new TestIspitaCmd(null, 5L, null, 4)), s)));
        greska(400, "Ispit ima od 1 do 6 smena.", () -> IspitPravila.proveri(cmd("K", null, null, TEST, null)));
        greska(400, "Vreme smene mora biti u obliku HH:mm.",
                () -> IspitPravila.proveri(cmd("K", null, null, TEST, List.of(sm("9:00", null)))));
        greska(400, "Dve smene ne mogu početi u isto vreme.",
                () -> IspitPravila.proveri(cmd("K", null, null, TEST, List.of(sm("10:10", 1), sm("10:10", 2)))));
        greska(400, "Kapacitet smene mora biti od 1 do 300.",
                () -> IspitPravila.proveri(cmd("K", null, null, TEST, List.of(sm("10:10", 0)))));
    }

    static void greska(int kod, String poruka, Executable poziv) {
        SystemException e = assertThrows(SystemException.class, poziv);
        assertEquals(kod, e.getCode(), e.getMessage());
        assertEquals(poruka, e.getMessage());
    }
}
