package tri.novica.gfssystem.service.fajltest;

import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tri.novica.gfssystem.dto.fajltest.OtpremljenFajl;
import tri.novica.gfssystem.exceptions.SystemException;
import tri.novica.gfssystem.service.fajltest.docx.DocxCitac;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Definicija, početni fajl i rešenje koje je Klod otpremio, dok čekaju uvoz zadatka. To su ispitne tajne, pa stoje samo u memoriji: nemaju red
 * u {@code mediji}, nisu na disku ni u bekapu i nijedna putanja ih ne vraća. Id važi jednom ({@link #uzmi}), pa ponovljen uvoz sa
 * istim id-jem ne može da napravi duplikat; bez uvoza fajl nestaje posle {@link #TRAJE} ili sa gašenjem aplikacije.
 */
@Component
public class OtpremljeniFajlovi {

    static final Duration TRAJE = Duration.ofMinutes(60);
    static final long MAX_UKUPNO = 4 * FajlDokument.MAX_VELICINA;

    private record Stavka(FajlDokument fajl, LocalDateTime vaziDo) {}

    private final Clock clock;
    private final Map<String, Stavka> stavke = new HashMap<>();

    public OtpremljeniFajlovi(Clock clock) {
        this.clock = clock;
    }

    /** Prima samo ispravnu definiciju ({@code .json} po imenu) ili ispravan {@code .docx}; sve ostalo je 400. */
    public OtpremljenFajl primi(String ime, byte[] sadrzaj) {
        FajlDokument fajl = FajlDokument.iz(ime, sadrzaj);
        if (sadrzaj.length > FajlDokument.MAX_VELICINA) throw new SystemException("Fajl je veći od 10 MB.", HttpStatus.BAD_REQUEST);
        if (fajl.naziv().toLowerCase(Locale.ROOT).endsWith(".json")) DefinicijaJson.uvezi(sadrzaj);
        else DocxCitac.procitaj(sadrzaj);
        return sacuvaj(fajl);
    }

    private synchronized OtpremljenFajl sacuvaj(FajlDokument fajl) {
        obrisiIstekle();
        long zauzeto = stavke.values().stream().mapToLong(s -> s.fajl().sadrzaj().length).sum();
        if (zauzeto + fajl.sadrzaj().length > MAX_UKUPNO) {
            throw new SystemException("Previše otpremljenih fajlova čeka uvoz. Uvezi ih ili sačekaj da isteknu ("
                    + TRAJE.toMinutes() + " min).", HttpStatus.CONFLICT);
        }
        OtpremljenFajl o = new OtpremljenFajl(UUID.randomUUID().toString(), LocalDateTime.now(clock).plus(TRAJE));
        stavke.put(o.id(), new Stavka(fajl, o.vaziDo()));
        return o;
    }

    /** Vraća fajl i odmah ga briše; {@code null} kad ga nema, kad je istekao ili je već uzet. */
    synchronized FajlDokument uzmi(String id) {
        obrisiIstekle();
        Stavka s = stavke.remove(id);
        return s == null ? null : s.fajl();
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 300_000)
    public synchronized void obrisiIstekle() {
        LocalDateTime sada = LocalDateTime.now(clock);
        stavke.values().removeIf(s -> !s.vaziDo().isAfter(sada));
    }
}
