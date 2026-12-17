package tri.novica.gfssystem.entity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Pozdrav studentu: vokativ kad je upisan, inače ime; {@code getVokativ()} ostaje sirov (forma i Claude vide da ga nema). */
class StudentTest {

    static Student student(String ime, String vokativ) {
        Student s = new Student();
        s.setIme(ime);
        s.setVokativ(vokativ);
        return s;
    }

    @Test
    void vokativKadJeUpisan() {
        assertEquals("Ivane", student("Ivan", "Ivane").vokativIliIme());
    }

    @Test
    void imeKadVokativaNema() {
        Student s = student("Ivan", null);
        assertEquals("Ivan", s.vokativIliIme());
        assertNull(s.getVokativ());
    }

    @Test
    void prazanVokativSeNeKoristi() {
        Student s = student("Ivan", "  ");
        assertEquals("Ivan", s.vokativIliIme());
        assertEquals("  ", s.getVokativ());
    }
}
