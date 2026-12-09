package tri.novica.gfssystem.dto.ucionica;

/** Pravljenje i izmena učionice (spec učionica 7.2; {@code PUT} je cela zamena): naziv do 60 znakova, redovi (klupe) i kolone (računari u redu) 1-10. */
public record UcionicaCmd(String naziv, Integer redovi, Integer kolone) {
}
