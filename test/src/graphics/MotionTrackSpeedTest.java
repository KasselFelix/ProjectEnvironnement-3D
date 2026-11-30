package graphics;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Vitesses lues par l'animation : vitesse rendue de la courbe
 * ({@link MotionTrack#renderSpeed()}) et vitesse effective du dernier tour
 * ({@link MotionTrack#lastStepSpeed(double)}), en cases par tick.
 */
class MotionTrackSpeedTest {

    private static final int W = 50, H = 40, P = 10;

    @Test
    void ligneDroite_uneCaseParPeriode() {
        MotionTrack t = new MotionTrack();
        long tick = 0;
        t.record(5, 5, tick, tick + P, W, H);
        for (int i = 1; i <= 5; i++) { tick += P; t.record(5 + i, 5, tick, tick + P, W, H); }
        assertTrue(t.evaluate(tick + 0.5 * P, W, H));
        assertEquals(1.0 / P, t.renderSpeed(), 1e-9);
        assertEquals(1.0 / P, t.lastStepSpeed(tick + 0.5 * P), 1e-9);
        // Pas en diagonale : √2 case par tour.
        tick += P;
        t.record(11, 6, tick, tick + P, W, H);
        assertEquals(Math.sqrt(2) / P, t.lastStepSpeed(tick + 1), 1e-9);
    }

    @Test
    void immobile_ouAuDelaDuTour_vitesseNulle() {
        MotionTrack t = new MotionTrack();
        long tick = 0;
        t.record(5, 5, tick, tick + P, W, H);
        for (int i = 1; i <= 5; i++) { tick += P; t.record(5, 5, tick, tick + P, W, H); }
        assertTrue(t.evaluate(tick + 0.5 * P, W, H));
        assertEquals(0.0, t.renderSpeed(), 1e-12);
        assertEquals(0.0, t.lastStepSpeed(tick + 0.5 * P), 1e-12);

        tick += P;
        t.record(6, 5, tick, tick + P, W, H);
        assertTrue(t.lastStepSpeed(tick + 1) > 0);
        // Tour suivant pas encore joué : la pose s'arrête au bout du segment.
        assertTrue(t.evaluate(tick + 2.5 * P, W, H));
        assertEquals(0.0, t.renderSpeed(), 1e-12);
        assertEquals(0.0, t.lastStepSpeed(tick + 2.5 * P), 1e-12);
    }

    @Test
    void journalVide_vitesseNulle() {
        MotionTrack t = new MotionTrack();
        assertEquals(0.0, t.renderSpeed());
        assertEquals(0.0, t.lastStepSpeed(3));
        assertEquals(0.0, t.lastMovingStepSpeed());
    }

    @Test
    void dernierTourEnMouvement_survitALArret() {
        MotionTrack t = new MotionTrack();
        long tick = 0;
        t.record(5, 5, tick, tick + 2, W, H);
        // Deux pas de galop (2 ticks), puis un pas ralenti (4 ticks, pente).
        tick += 2; t.record(6, 5, tick, tick + 2, W, H);
        assertEquals(0.5, t.lastMovingStepSpeed(), 1e-12);
        tick += 2; t.record(7, 5, tick, tick + 4, W, H);
        assertEquals(0.25, t.lastMovingStepSpeed(), 1e-12, "pénalité comprise : le tour s'allonge");
        // Arrêt : deux tours immobiles, la vitesse du dernier pas reste lisible.
        tick += 4; t.record(7, 5, tick, tick + 9, W, H);
        tick += 9; t.record(7, 5, tick, tick + 9, W, H);
        assertEquals(0.25, t.lastMovingStepSpeed(), 1e-12);
        // Trois tours immobiles : plus aucun pas au journal.
        tick += 9; t.record(7, 5, tick, tick + 9, W, H);
        assertEquals(0.0, t.lastMovingStepSpeed(), 1e-12);
        // Diagonale : √2 case par tour.
        tick += 9; t.record(8, 6, tick, tick + 3, W, H);
        assertEquals(Math.sqrt(2) / 3, t.lastMovingStepSpeed(), 1e-12);
    }
}
