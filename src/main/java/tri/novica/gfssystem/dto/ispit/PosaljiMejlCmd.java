package tri.novica.gfssystem.dto.ispit;

/** Telo radnji koje obaveštavaju studente; {@code null} = da (zvono i push idu uvek). */
public record PosaljiMejlCmd(Boolean posaljiMejl) {

    public boolean mejl() {
        return posaljiMejl == null || posaljiMejl;
    }
}
