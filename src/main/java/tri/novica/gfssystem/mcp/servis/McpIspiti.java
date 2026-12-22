package tri.novica.gfssystem.mcp.servis;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tri.novica.gfssystem.dto.ispit.IspitDetails;
import tri.novica.gfssystem.dto.ispit.IspitInfo;
import tri.novica.gfssystem.dto.ispit.IspitStudentInfo;
import tri.novica.gfssystem.dto.ispit.IzmenaNaIspituCmd;
import tri.novica.gfssystem.dto.ispit.SacuvajIspitCmd;
import tri.novica.gfssystem.dto.ispit.SpisakIspita;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.ispit.IspitService;
import tri.novica.gfssystem.utility.Serija;

import java.util.List;

/**
 * Fasada: zakazivanje ispita za Kloda. Zove samo {@link IspitService}: spisak i detalji, čuvanje, najava, raspoređivanje,
 * objava rasporeda i premeštanje studenta. Priprema testova, otvaranje ulaza, zahtevi za ulaz, otkazivanje i brisanje ostaju u
 * aplikaciji (dan ispita vodi nastavnik u učionici). DTO-i ispita studenta nose samo ime, prezime, indeks i godinu, bez kontakata.
 */
@Service
@RequiredArgsConstructor
public class McpIspiti {

    private final IspitService ispiti;

    /** Jedan ispit sa spiskom studenata po smenama. */
    public record IspitSaSpiskom(IspitDetails ispit, List<IspitStudentInfo> studenti) {
    }

    public List<IspitInfo> lista(Long predmetId, Integer godina) {
        return ispiti.lista(predmetId, godina);
    }

    public IspitSaSpiskom ispit(Long id) {
        return new IspitSaSpiskom(ispiti.detalji(id), ispiti.spisak(id).studenti());
    }

    /** Nov ispit (nacrt), ili sa {@code id} zamena celog ispita. */
    public IspitDetails sacuvaj(Long id, SacuvajIspitCmd cmd, String serija) {
        Serija.proveri(serija);
        if (cmd == null) throw neispravan("ispit");
        return id == null ? ispiti.kreiraj(cmd) : ispiti.izmeni(id, cmd);
    }

    public IspitDetails najavi(Long id, Boolean posaljiMejl, String serija) {
        Serija.proveri(serija);
        return ispiti.najavi(obavezan(id, "ispitId"), mejl(posaljiMejl));
    }

    public SpisakIspita rasporedi(Long id, String serija) {
        Serija.proveri(serija);
        return ispiti.rasporedi(obavezan(id, "ispitId"));
    }

    public SpisakIspita objaviRaspored(Long id, Boolean posaljiMejl, String serija) {
        Serija.proveri(serija);
        return ispiti.objaviRaspored(obavezan(id, "ispitId"), mejl(posaljiMejl));
    }

    /** Premešta studenta u smenu i/ili menja testove koje polaže; bez {@code smenaId} ostaje u svojoj smeni. */
    public SpisakIspita premesti(Long id, Long studentId, Long smenaId, List<Long> testIds, Boolean posaljiMejl, String serija) {
        Serija.proveri(serija);
        obavezan(id, "ispitId");
        obavezan(studentId, "studentId");
        if (smenaId == null && testIds == null) throw neispravan("smenaId");
        Long smena = smenaId != null ? smenaId : ispiti.spisak(id).studenti().stream()
                .filter(s -> s.studentId().equals(studentId)).findFirst().map(IspitStudentInfo::smenaId).orElse(null);
        return ispiti.izmeniStudenta(id, studentId, new IzmenaNaIspituCmd(smena, testIds, posaljiMejl));
    }

    private static boolean mejl(Boolean posaljiMejl) {
        return posaljiMejl == null || posaljiMejl;
    }

    private static Long obavezan(Long id, String ime) {
        if (id == null) throw neispravan(ime);
        return id;
    }

    private static SystemException neispravan(String ime) {
        return new SystemException("Neispravan parametar: " + ime + ".", HttpStatus.BAD_REQUEST);
    }
}
