package tri.novica.gfssystem.mcp.alati;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.dto.ispit.SacuvajIspitCmd;
import tri.novica.gfssystem.mcp.McpGreske;
import tri.novica.gfssystem.mcp.McpOdgovor;
import tri.novica.gfssystem.mcp.McpPatch;
import tri.novica.gfssystem.mcp.servis.McpIspiti;

import java.util.List;

/**
 * MCP alati zakazivanja ispita (spec zakazivanja ispita 11). Tanki su: telo je {@link McpGreske#izvrsi} oko jedne metode fasade
 * {@link McpIspiti}. Kartica potvrde je na svemu što studenti vide ili što menja ispit; bez nje je samo
 * {@code rasporedi_ispit} (raspored studenti vide tek posle objave).
 */
@Component
@RequiredArgsConstructor
public class IspitiAlati {

    private static final String KARTICA = " Pre poziva reci Novici tačno šta radiš i da li ide mejl, a aplikacija zatim traži "
            + "njegovu potvrdu; ako je odbije, stani.";

    private final McpIspiti ispiti;
    private final McpOdgovor odgovor;

    @McpTool(name = "ispiti", description = "Zakazani ispiti i kolokvijumi. Bez `ispitId`: spisak (`naziv`, `datum`, `stanje` NACRT | "
            + "NAJAVLJEN | RASPORED_OBJAVLJEN | TESTOVI_PRIPREMLJENI | ODRZAN | OTKAZAN, broj studenata, vremena smena), opciono po "
            + "predmetu i školskoj godini. Sa `ispitId`: `{ispit, studenti}`: testovi i smene ispita sa id-jevima, `upozorenja`, i "
            + "svaki student sa smenom i testovima koje polaže (bez kontakata).",
            annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true,
                    openWorldHint = false))
    public CallToolResult ispiti(
            @McpToolParam(description = "Id ispita za detalje i spisak studenata.", required = false) Long ispitId,
            @McpToolParam(description = "Id predmeta.", required = false) Long predmetId,
            @McpToolParam(description = "Školska godina (početna godina).", required = false) Integer godina) {
        return McpGreske.izvrsi("ispiti", poziv -> {
            poziv.id("ispit", ispitId);
            poziv.id("predmet", predmetId);
            return odgovor.json(ispitId == null ? ispiti.lista(predmetId, godina) : ispiti.ispit(ispitId));
        });
    }

    @McpTool(name = "sacuvaj_ispit", description = "Čuva ispit ceo: bez `ispitId` pravi nov nacrt (studenti ga ne vide do najave), sa "
            + "`ispitId` zamenjuje postojeći (test ili smena sa svojim `id` ostaje, bez `id` je nov, izostavljen se briše; pre "
            + "izmene pročitaj `ispiti`). `ispit`: `{predmetId, grupaId, naziv, datum?, mesto?, napomena?, prijava, rokPrijave?, "
            + "testovi: [{id?, tipTestaId, sablonId?, trajanjeMin?}], smene: [{id?, pocetak \"HH:mm\", kapacitet?, mesto?}], "
            + "posaljiMejl?}`. Najavljenom ispitu promena datuma, mesta ili smene šalje obaveštenje studentima." + KARTICA
            + " Vraća ispit. Posle isteka vremena prvo proveri `ispiti`. " + McpAlati.NE_PONAVLJAJ,
            annotations = @McpTool.McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = false,
                    openWorldHint = false),
            metaProvider = TraziPotvrdu.class)
    public CallToolResult sacuvajIspit(
            CallToolRequest zahtev,
            @McpToolParam(description = "Serija ovog zahteva.") String serija,
            @McpToolParam(description = "Ispit, ceo.") SacuvajIspitCmd ispit,
            @McpToolParam(description = "Id ispita koji se zamenjuje; bez njega nov.", required = false) Long ispitId) {
        return McpGreske.izvrsi("sacuvaj_ispit", serija, poziv -> {
            poziv.id("ispit", ispitId);
            return odgovor.json(ispiti.sacuvaj(ispitId, McpPatch.iz(zahtev).strogo("ispit", SacuvajIspitCmd.class), serija));
        });
    }

    @McpTool(name = "najavi_ispit", description = "Najavljuje ispit studentima: vide ga na nalogu i dobijaju obaveštenje i mejl. Bez "
            + "prijave cela grupa ulazi na spisak, uz prijavu se studenti prijavljuju sami do roka. Ne vraća se u nacrt (može samo "
            + "da se otkaže u aplikaciji)." + KARTICA + " Vraća ispit sa `obavesteno` i `neposlato`.",
            annotations = @McpTool.McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true,
                    openWorldHint = false),
            metaProvider = TraziPotvrdu.class)
    public CallToolResult najaviIspit(
            @McpToolParam(description = "Serija ovog zahteva.") String serija,
            @McpToolParam(description = "Id ispita.") Long ispitId,
            @McpToolParam(description = "Mejl studentima; podrazumevano true.", required = false) Boolean posaljiMejl) {
        return McpGreske.izvrsi("najavi_ispit", serija, poziv -> {
            poziv.id("ispit", ispitId);
            return odgovor.json(ispiti.najavi(ispitId, posaljiMejl, serija));
        });
    }

    @McpTool(name = "rasporedi_ispit", description = "Raspoređuje sve studente sa spiska nasumično i ravnomerno po smenama (po "
            + "kapacitetu); ponovljen poziv meša iznova i gubi ručna premeštanja. Studenti ne vide ništa do objave rasporeda. Vraća "
            + "spisak po smenama. Posle isteka vremena prvo proveri `ispiti`. " + McpAlati.NE_PONAVLJAJ,
            annotations = @McpTool.McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = false,
                    openWorldHint = false))
    public CallToolResult rasporediIspit(
            @McpToolParam(description = "Serija ovog zahteva.") String serija,
            @McpToolParam(description = "Id ispita.") Long ispitId) {
        return McpGreske.izvrsi("rasporedi_ispit", serija, poziv -> {
            poziv.id("ispit", ispitId);
            return odgovor.json(ispiti.rasporedi(ispitId, serija));
        });
    }

    @McpTool(name = "objavi_raspored_ispita", description = "Objavljuje raspored: svaki student vidi svoju smenu i dobija obaveštenje i "
            + "mejl. Traži datum ispita i smenu za svakog studenta; posle objave se studenti premeštaju samo pojedinačno." + KARTICA
            + " Vraća spisak sa `obavesteno` i `neposlato`.",
            annotations = @McpTool.McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true,
                    openWorldHint = false),
            metaProvider = TraziPotvrdu.class)
    public CallToolResult objaviRasporedIspita(
            @McpToolParam(description = "Serija ovog zahteva.") String serija,
            @McpToolParam(description = "Id ispita.") Long ispitId,
            @McpToolParam(description = "Mejl studentima; podrazumevano true.", required = false) Boolean posaljiMejl) {
        return McpGreske.izvrsi("objavi_raspored_ispita", serija, poziv -> {
            poziv.id("ispit", ispitId);
            return odgovor.json(ispiti.objaviRaspored(ispitId, posaljiMejl, serija));
        });
    }

    @McpTool(name = "premesti_na_ispitu", description = "Premešta jednog studenta sa spiska u drugu smenu (`smenaId`) i/ili menja koje "
            + "testove ispita polaže (`testIds`); izostavljeno ostaje. Kad su testovi pripremljeni, premešta i njegov primerak; ko je "
            + "već ušao u test ne može da se premesti. Posle objave rasporeda student dobija obaveštenje." + KARTICA
            + " Vraća spisak.",
            annotations = @McpTool.McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true,
                    openWorldHint = false),
            metaProvider = TraziPotvrdu.class)
    public CallToolResult premestiNaIspitu(
            @McpToolParam(description = "Serija ovog zahteva.") String serija,
            @McpToolParam(description = "Id ispita.") Long ispitId,
            @McpToolParam(description = "Id studenta.") Long studentId,
            @McpToolParam(description = "Id smene ispita iz `ispiti`.", required = false) Long smenaId,
            @McpToolParam(description = "Id-jevi testova ispita iz `ispiti`.", required = false) List<Long> testIds,
            @McpToolParam(description = "Mejl studentu; podrazumevano true.", required = false) Boolean posaljiMejl) {
        return McpGreske.izvrsi("premesti_na_ispitu", serija, poziv -> {
            poziv.id("ispit", ispitId);
            poziv.id("student", studentId);
            poziv.id("smena", smenaId);
            return odgovor.json(ispiti.premesti(ispitId, studentId, smenaId, testIds, posaljiMejl, serija));
        });
    }
}
