package agents;

import org.junit.jupiter.api.Test;
import worlds.WorldOfCells;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Inclinaison rendue d'un agent sur la pente (Agent.updateRenderPose avec taille de
 * case) : museau levé en montée, à plat sur le plat, dans l'eau, avec
 * {@code -Dagents.anim=false} ou sans lissage, et pour les espèces qui ne
 * s'inclinent pas (humain).
 */
class AgentSlopeTiltTest {

    private static final float NH = 100f;
    private static final double CELL = 4.0;
    private static final int Y = 20;

    /** Rampe en X sur une bande (cellHeight = base + k·x) ; renvoie la montée par case en unités monde. */
    private static double ramp(WorldOfCells w, double base, double k) {
        w.setVerticalScale(100f);   // échelle du jeu (heightFactor 50 × heightBooster 2)
        for (int x = 0; x < 30; x++)
            for (int y = Y - 3; y <= Y + 3; y++)
                w.setCellHeight(x, y, base + k * x);
        return k * w.getVerticalScale();
    }

    /** Journal d'une ligne droite de (10, Y) à (13, Y) vers +X, ou de 13 à 10 vers −X. */
    private static void walkLine(Agent a, WorldOfCells w, boolean east) {
        for (int k = 0; k < 4; k++) {
            int x = east ? 10 + k : 13 - k;
            a.motion.record(x, Y, 3L * k, 3L * k + 3, w.getWidth(), w.getHeight());
        }
        a.setLastMove(east ? 1 : -1, 0);
    }

    private static void pose(Agent a, WorldOfCells w, boolean smooth, boolean animate, double cell) {
        a.updateRenderPose(w, 10.5, smooth, NH, 30.0, 20, animate, 0, cell);
    }

    @Test
    void enMonteeLeMuseauSeLeveEnDescenteIlSeBaisse() {
        WorldOfCells w = AgentTestSupport.buildWorld();
        double rise = ramp(w, 0.2, 0.01);
        double expected = Math.toDegrees(Math.atan2(rise, CELL));
        assertTrue(expected > 5 && expected < 25, "pente de test sous la borne : " + expected);

        Loup up = new Loup(13, Y, w);
        walkLine(up, w, true);
        pose(up, w, true, true, CELL);
        assertEquals(expected, up.renderPitchDeg(), 1e-3, "montée : museau levé");
        assertEquals(0.0, up.renderRollDeg(), 1e-3, "pas de pente en travers");

        Loup down = new Loup(10, Y, w);
        walkLine(down, w, false);
        pose(down, w, true, true, CELL);
        assertEquals(-expected, down.renderPitchDeg(), 1e-3, "descente : museau baissé");

        Mouton m = new Mouton(13, Y, w);
        walkLine(m, w, true);
        pose(m, w, true, true, CELL);
        assertEquals(expected, m.renderPitchDeg(), 1e-3, "le mouton s'incline aussi");
    }

    @Test
    void platEauInterrupteursEtHumainRestentAPlat() {
        WorldOfCells w = AgentTestSupport.buildWorld();
        ramp(w, 0.2, 0.0);   // plat
        Loup flat = new Loup(13, Y, w);
        walkLine(flat, w, true);
        pose(flat, w, true, true, CELL);
        assertEquals(0.0, flat.renderPitchDeg(), 0.0, "plat");
        assertEquals(0.0, flat.renderRollDeg(), 0.0);

        ramp(w, -0.6, 0.01);   // fond marin en pente : tout sous l'eau
        Loup swim = new Loup(13, Y, w);
        walkLine(swim, w, true);
        pose(swim, w, true, true, CELL);
        assertEquals(0.0, swim.renderPitchDeg(), 0.0, "dans l'eau : à plat");

        ramp(w, 0.2, 0.01);    // pente à nouveau
        Loup l = new Loup(13, Y, w);
        walkLine(l, w, true);
        pose(l, w, true, true, CELL);
        assertNotEquals(0.0, l.renderPitchDeg());
        pose(l, w, true, false, CELL);
        assertEquals(0.0, l.renderPitchDeg(), 0.0, "-Dagents.anim=false : rendu d'avant");
        pose(l, w, false, true, CELL);
        assertEquals(0.0, l.renderPitchDeg(), 0.0, "-Dagents.smooth=false : rendu par cases");
        pose(l, w, true, true, 0);
        assertEquals(0.0, l.renderPitchDeg(), 0.0, "sans taille de case (ancienne signature)");
        l.updateRenderPose(w, 10.5, true, NH, 30.0);
        assertEquals(0.0, l.renderPitchDeg(), 0.0, "ancienne signature : à plat");

        Humain hu = new Humain(13, Y, w);
        walkLine(hu, w, true);
        pose(hu, w, true, true, CELL);
        assertEquals(0.0, hu.renderPitchDeg(), 0.0, "l'humain ne s'incline pas");
    }
}
