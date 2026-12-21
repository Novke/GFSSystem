package tri.novica.gfssystem.service.fajltest;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/**
 * Fajlovi testa sa fajlom na disku (spec 3.7), putanje relativno od {@code gfs.mediji.dir}. Fajl i red u bazi idu zajedno: upis u
 * transakciji koja se poništi briše fajl, a brisanje se izvršava tek posle potvrđene transakcije. Greška brisanja se samo beleži.
 */
@Component
@Slf4j
public class SkladisteFajlova {

    private final Path koren;

    public SkladisteFajlova(@Value("${gfs.mediji.dir}") String dir) {
        this.koren = Path.of(dir).toAbsolutePath().normalize();
    }

    static String folderZadatka(Long zadatakId) {
        return "fajl-zadaci/" + zadatakId;
    }

    static String folderTesta(Long testId) {
        return "test-fajlovi/" + testId;
    }

    static String folderPrimerka(Long testId, Long primerakId) {
        return folderTesta(testId) + "/" + primerakId;
    }

    /** Privremeni fajl u istom folderu, {@code fsync}, pa atomsko preimenovanje: pod konačnim imenom nikad nije pola fajla. */
    public void snimi(String relativna, byte[] sadrzaj) {
        Path cilj = putanja(relativna);
        if (Files.exists(cilj)) return;   // ime je heš ili nov UUID: isti sadržaj
        try {
            Files.createDirectories(cilj.getParent());
            Path privremeni = cilj.resolveSibling("." + UUID.randomUUID() + ".tmp");
            try {
                try (FileChannel k = FileChannel.open(privremeni, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    ByteBuffer b = ByteBuffer.wrap(sadrzaj);
                    while (b.hasRemaining()) k.write(b);
                    k.force(true);
                }
                Files.move(privremeni, cilj, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(privremeni);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Fajl nije sačuvan.", e);
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) obrisi(cilj);
                }
            });
        }
    }

    public byte[] ucitaj(String relativna) {
        try {
            return Files.readAllBytes(putanja(relativna));
        } catch (IOException e) {
            throw new UncheckedIOException("Fajl nije dostupan.", e);
        }
    }

    /** Fajl ili ceo folder; posle potvrđene transakcije, van transakcije odmah. */
    public void obrisiPosleCommita(String relativna) {
        Path p = putanja(relativna);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            obrisi(p);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                obrisi(p);
            }
        });
    }

    private void obrisi(Path p) {
        try {
            FileSystemUtils.deleteRecursively(p);
        } catch (IOException e) {
            log.warn("Fajl testa nije obrisan: {}", koren.relativize(p), e);
        }
    }

    private Path putanja(String relativna) {
        Path p = koren.resolve(relativna).normalize();
        if (!p.startsWith(koren) || p.equals(koren)) throw new IllegalArgumentException("Putanja van skladišta.");
        return p;
    }
}
