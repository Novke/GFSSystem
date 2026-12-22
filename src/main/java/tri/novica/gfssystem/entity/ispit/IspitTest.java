package tri.novica.gfssystem.entity.ispit;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import tri.novica.gfssystem.entity.TipTesta;

/** Test ispita (V38): tip testa predmeta, opcioni šablon online testa ({@code null} = test se pravi ručno) i trajanje. */
@Entity
@Table(name = "ispit_testovi")
@Getter @Setter @NoArgsConstructor
public class IspitTest {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "ispit_id", nullable = false)
    private Long ispitId;
    @Column(nullable = false)
    private int rb;
    @ManyToOne(optional = false, fetch = FetchType.EAGER)
    @JoinColumn(name = "tip_testa_id", nullable = false)
    private TipTesta tipTesta;
    @Column(name = "sablon_id")
    private Long sablonId;
    private Integer trajanjeMin;
}
