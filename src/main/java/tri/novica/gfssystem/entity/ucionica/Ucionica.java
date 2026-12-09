package tri.novica.gfssystem.entity.ucionica;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Učionica (V34, spec učionica 3. i 4.): naziv (jedinstven bez obzira na velika slova i dijakritike, kolacija
 * {@code utf8mb4_0900_ai_ci}) i veličina: {@code redovi} = broj klupa, {@code kolone} = računara u redu, oba 1-10. „Glavna
 * učionica” je učionica sa najmanjim {@code id} (bez posebnog polja); V34 je posadi kad je tabela prazna. Test ne zna za
 * učionicu: prikaz bira koju gleda. Računari ({@code racunari}) i mesta na testu ({@code mesta_na_testu}) nemaju entitet, pišu
 * se i čitaju samo kroz JDBC.
 */
@Entity
@Table(name = "ucionice")
@Getter @Setter @NoArgsConstructor
public class Ucionica {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 60)
    private String naziv;
    /** Broj klupa (redova), 1-10. */
    @Column(nullable = false)
    private Integer redovi;
    /** Broj računara u redu, 1-10. */
    @Column(nullable = false)
    private Integer kolone;

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        return o instanceof Ucionica that && id != null && id.equals(that.getId());
    }

    @Override
    public int hashCode() {
        return Ucionica.class.hashCode();
    }
}
