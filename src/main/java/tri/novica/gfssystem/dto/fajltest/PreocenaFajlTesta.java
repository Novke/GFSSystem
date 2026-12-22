package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.dto.test.online.StudentKratko;
import java.util.List;

public record PreocenaFajlTesta(boolean primenjeno, boolean pravilaIzZadatka, int studenata, int zahteva, double poenaVise, double poenaManje,
                                List<Promena> promene) {

    public record Promena(Long primerakId, StudentKratko student, int rb, Double stariPoeni, Double noviPoeni) {}
}
