package tri.novica.gfssystem.entity.ispit;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalTime;

/** Smena ispita (V38): vreme početka, opcioni kapacitet (broj računara) i opciono mesto ({@code null} = mesto ispita). */
@Entity
@Table(name = "ispit_smene")
@Getter @Setter @NoArgsConstructor
public class IspitSmena {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "ispit_id", nullable = false)
    private Long ispitId;
    @Column(nullable = false)
    private int rb;
    @Column(nullable = false)
    private LocalTime pocetak;
    private Integer kapacitet;
    @Column(length = 80)
    private String mesto;
}
