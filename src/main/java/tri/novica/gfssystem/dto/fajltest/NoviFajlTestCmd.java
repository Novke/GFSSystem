package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.BezPecata;
import tri.novica.gfssystem.entity.test.PrikazPoena;
import java.time.LocalDate;
import java.util.List;

public record NoviFajlTestCmd(Long fajlZadatakId, Long grupaId, Long predmetId, Long tipTestaId, LocalDate datum, Integer trajanjeMin,
                              List<Long> studentIds, Integer pragProlaza, Boolean samoRacunar, Boolean potvrdaIdentiteta,
                              PrikazPoena prikazPoena, Boolean prikazNetacnih, BezPecata bezPecata) {}
