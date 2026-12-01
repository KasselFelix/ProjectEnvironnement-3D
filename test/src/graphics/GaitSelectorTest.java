package graphics;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Sélecteur d'allure par le nombre de Froude ({@link GaitSelector}) : seuils,
 * hystérésis, saut de plusieurs allures (l'animateur les enchaîne).
 */
class GaitSelectorTest {

    private static final double[] T = GaitSelector.QUADRUPED_THRESHOLDS;   // 0,5 et 2,5

    @Test
    void froude_vCarreSurGH() {
        assertEquals(100.0 / (GaitSelector.G_CELLS_PER_S2 * 0.36), GaitSelector.froude(10, 0.36), 1e-12);
        assertEquals(0.0, GaitSelector.froude(5, 0), "hanche nulle : pas de division");
    }

    @Test
    void premiereVitesse_classeeSansHysteresis() {
        assertEquals(0, new GaitSelector(T).update(0.49));
        assertEquals(1, new GaitSelector(T).update(0.51));
        assertEquals(1, new GaitSelector(T).update(2.49));
        assertEquals(2, new GaitSelector(T).update(2.51));
        assertEquals(-1, new GaitSelector(T).gait());
        assertEquals(3, new GaitSelector(T).count());
    }

    @Test
    void hysteresis_monteAuDessusDe115_descendSousDe085() {
        GaitSelector s = new GaitSelector(T);
        assertEquals(0, s.update(0.1));
        assertEquals(0, s.update(0.57), "sous 0,5 × 1,15 : reste au pas");
        assertEquals(1, s.update(0.58));
        assertEquals(1, s.update(0.43), "au-dessus de 0,5 × 0,85 : reste au trot");
        assertEquals(0, s.update(0.42));
        // Trot → galop : 2,875 et 2,125.
        assertEquals(1, s.update(1.0));
        assertEquals(1, s.update(2.87));
        assertEquals(2, s.update(2.88));
        assertEquals(2, s.update(2.13));
        assertEquals(1, s.update(2.12));
    }

    @Test
    void vitesseAuBordDUnSeuil_nebatPas() {
        GaitSelector s = new GaitSelector(T);
        s.update(1.0);
        int changes = 0, last = s.gait();
        for (int i = 0; i < 100; i++) {
            int g = s.update(0.5 * (1 + 0.1 * Math.sin(i)));   // ±10 % autour du seuil
            if (g != last) changes++;
            last = g;
        }
        assertEquals(0, changes);
    }

    @Test
    void sautDePlusieursAllures_enUnAppel() {
        GaitSelector s = new GaitSelector(T);
        s.update(0.1);
        assertEquals(2, s.update(5.0), "le sélecteur donne la cible ; l'animateur passe par le trot");
        assertEquals(0, s.update(0.1));
    }

    @Test
    void seuilsNonCroissants_refuses() {
        assertThrows(IllegalArgumentException.class, () -> new GaitSelector(2.5, 0.5));
    }
}
