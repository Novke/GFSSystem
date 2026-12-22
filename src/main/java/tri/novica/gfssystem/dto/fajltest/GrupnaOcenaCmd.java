package tri.novica.gfssystem.dto.fajltest;

import java.util.List;

public record GrupnaOcenaCmd(List<Long> primerakIds, Double rucniPoeni, String napomena) {}
