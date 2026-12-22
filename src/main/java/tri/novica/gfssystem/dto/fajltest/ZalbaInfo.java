package tri.novica.gfssystem.dto.fajltest;

import tri.novica.gfssystem.entity.fajltest.StanjeZalbe;
import java.time.LocalDateTime;

public record ZalbaInfo(Long id, String tekst, LocalDateTime podneta, StanjeZalbe stanje, String odgovor, LocalDateTime resena,
                        Double poeniPre, Double poeniPosle) {}
