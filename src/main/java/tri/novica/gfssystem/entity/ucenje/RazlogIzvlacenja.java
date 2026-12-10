package tri.novica.gfssystem.entity.ucenje;

/**
 * Zašto je zadatak vežbanja izvučen ({@code vezbanja.razlog}, varchar(10); spec podataka o učenju 4.3): strana ga je sama
 * izvukla pri otvaranju ({@code PRVI}), student je promenio nivo ({@code NIVO}) ili pritisnuo "Novi zadatak" ({@code NOVI}).
 * Samo netaknut pokušaj posle kog je došao {@code NOVI} je preskočen zadatak.
 */
public enum RazlogIzvlacenja {
    PRVI, NIVO, NOVI
}
