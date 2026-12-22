package tri.novica.gfssystem.dto.ispit;

/** Test ispita: tip testa, šablon online testa ({@code null} = test se pravi ručno) i trajanje ({@code null} = iz šablona). */
public record IspitTestInfo(Long id, int rb, Oznaka tipTesta, Oznaka sablon, Integer trajanjeMin) {
}
