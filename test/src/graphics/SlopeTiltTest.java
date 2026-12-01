package graphics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Inclinaison sur la pente (SlopeTilt) : angles d'une pente connue, signes (museau
 * levé en montée, flanc droit plus haut), bornes, eau et plat à 0, rotation bornée.
 */
class SlopeTiltTest {

    private static final double CELL = 4.0;   // unités monde par case

    private static double[] target(double px, double py, double hx, double hy, float center,
            MotionTrack.CellSampler s) {
        double[] out = new double[2];
        SlopeTilt.target(px, py, hx, hy, center, CELL, s, out);
        return out;
    }

    /** Rampe z = 2·x (2 unités par case) : en montée vers +X, tangage atan(2/4), pas de roulis. */
    @Test
    void penteConnueDonneLAngleAttenduMuseauLeveEnMontee() {
        MotionTrack.CellSampler ramp = (x, y) -> 2f * x;
        double expected = Math.toDegrees(Math.atan2(2.0, CELL));   // 26,57° > borne
        assertTrue(expected > SlopeTilt.MAX_TILT_DEG);
        MotionTrack.CellSampler gentle = (x, y) -> 1f * x;
        double gentleDeg = Math.toDegrees(Math.atan2(1.0, CELL));  // 14,04°

        double[] up = target(10.3, 5.7, 1, 0, 10.3f, gentle);
        assertEquals(gentleDeg, up[0], 1e-6, "montée : museau levé");
        assertEquals(0.0, up[1], 1e-6, "pas de pente en travers");

        double[] down = target(10.3, 5.7, -1, 0, 10.3f, gentle);
        assertEquals(-gentleDeg, down[0], 1e-6, "descente : museau baissé");

        double[] steep = target(10.3, 5.7, 1, 0, 20.6f, ramp);
        assertEquals(SlopeTilt.MAX_TILT_DEG, steep[0], 1e-9, "borné à 25°");
    }

    /** Rampe en Y : cap +X, la droite du cap est −Y (plus bas) ; cap −X, la droite est +Y. */
    @Test
    void roulisPositifQuandLeFlancDroitEstPlusHaut() {
        MotionTrack.CellSampler rampY = (x, y) -> 1f * y;
        double deg = Math.toDegrees(Math.atan2(1.0, CELL));
        double[] east = target(3.5, 8.25, 1, 0, 8.25f, rampY);
        assertEquals(0.0, east[0], 1e-6, "cap en travers de la pente : pas de tangage");
        assertEquals(-deg, east[1], 1e-6, "droite (−Y) plus basse");
        double[] west = target(3.5, 8.25, -1, 0, 8.25f, rampY);
        assertEquals(deg, west[1], 1e-6, "droite (+Y) plus haute");
        double[] diag = target(3.5, 8.25, 1, 1, 8.25f, rampY);
        double proj = Math.toDegrees(Math.atan2(Math.sqrt(0.5), CELL));
        assertEquals(proj, diag[0], 1e-4, "cap diagonal : la pente se partage (bilinéaire en float)");
        assertEquals(-proj, diag[1], 1e-4);
        double[] unnormalized = target(3.5, 8.25, 3, 3, 8.25f, rampY);
        assertArrayEquals(diag, unnormalized, 1e-9, "cap non unitaire normalisé");
    }

    /** Plat, eau (centre sous 0), bord de l'eau (cases à −1 comptées à 0), cap nul, case nulle. */
    @Test
    void platEtEauDonnentZero() {
        double[] flat = target(7.4, 2.6, 0.6, 0.8, 5f, (x, y) -> 5f);
        assertEquals(0.0, flat[0], 0.0);
        assertEquals(0.0, flat[1], 0.0);

        double[] inWater = target(7.4, 2.6, 1, 0, -1f, (x, y) -> x >= 8 ? 30f : -1f);
        assertArrayEquals(new double[] { 0, 0 }, inWater, 0.0, "centre dans l'eau : à plat");

        // Mer à −1 (plongée) : comptée au niveau 0, pas de fausse pente entre deux cases d'eau.
        double[] sea = target(7.4, 2.6, 1, 0, 0f, (x, y) -> -1f);
        assertArrayEquals(new double[] { 0, 0 }, sea, 0.0);
        // Rive : eau à x ≤ 6 (−1 → 0), terre à 1 pour x ≥ 7 ; pose en 7,0, cap +X.
        double[] shore = target(7.0, 2.0, 1, 0, 1f, (x, y) -> x <= 6 ? -1f : 1f);
        double expected = Math.toDegrees(Math.atan2(1.0 - 0.5, CELL));   // 1 devant, 0,5 derrière
        assertEquals(expected, shore[0], 1e-6, "rive : l'eau compte à 0, pas à −1");

        assertArrayEquals(new double[] { 0, 0 }, target(7.4, 2.6, 0, 0, 5f, (x, y) -> 1f * x), 0.0,
                "cap nul");
        double[] out = new double[] { 9, 9 };
        SlopeTilt.target(7.4, 2.6, 1, 0, 5f, 0.0, (x, y) -> 1f * x, out);
        assertArrayEquals(new double[] { 0, 0 }, out, 0.0, "taille de case nulle");
    }

    /** Premier appel d'un coup, puis au plus maxDegPerTick par tick ; temps figé = rien ne bouge. */
    @Test
    void rotationBornee() {
        SlopeTilt t = new SlopeTilt();
        t.update(10, 12, -4, 6);
        assertEquals(12, t.pitchDeg(), 0.0, "premier appel : cible posée");
        assertEquals(-4, t.rollDeg(), 0.0);

        t.update(11, -20, 4, 6);   // 1 tick : 6° au plus
        assertEquals(6, t.pitchDeg(), 1e-12);
        assertEquals(2, t.rollDeg(), 1e-12);
        t.update(11, 25, 25, 6);   // même instant (pause) : figé
        assertEquals(6, t.pitchDeg(), 0.0);
        t.update(10.5, 25, 25, 6); // temps antérieur : figé
        assertEquals(6, t.pitchDeg(), 0.0);
        t.update(11.5, -20, 4, 6); // demi-tick : 3°
        assertEquals(3, t.pitchDeg(), 1e-12);
        assertEquals(4, t.rollDeg(), 1e-12, "cible atteinte, sans dépasser");
        t.update(20, -20, 4, 6);
        assertEquals(-20, t.pitchDeg(), 1e-12);

        t.reset();
        assertEquals(0, t.pitchDeg(), 0.0);
        t.update(21, 8, 0, 6);
        assertEquals(8, t.pitchDeg(), 0.0, "après reset : cible posée d'un coup");
    }
}
