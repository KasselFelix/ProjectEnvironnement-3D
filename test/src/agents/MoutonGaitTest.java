package agents;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import graphics.AgentAnimator;
import graphics.GaitSelector;
import loader.GLBData;
import worlds.WorldOfCells;

/**
 * Allures par défaut du mouton, depuis ses vraies vitesses : {@code vmarche},
 * la demi-course de l'épuisement ({@code vcourse / 2}) et {@code vcourse} → période
 * de tour → cases par seconde à 20 Hz → Froude avec la hanche de son rig
 * ({@link Mouton#RIG}) : pas, trot et bond, chacun hors de la bande d'hystérésis de
 * ses seuils ({@link Mouton#GAIT_THRESHOLDS}, mouton de {@code displaySize} 1). Avec les
 * seuils du loup, la course retombe au trot, dans la bande d'hystérésis.
 */
class MoutonGaitTest {

    private static final double HZ = 20;

    private static double froude(Mouton m, double vitesse) {
        m.vitesse = vitesse;
        double cellsPerSec = HZ / m.turnPeriodTicks();
        return GaitSelector.froude(cellsPerSec, Mouton.RIG.hip() * Mouton.RIG.scale());   // displaySize 1
    }

    @Test
    void pasTrotBond_auxVitessesParDefaut() {
        WorldOfCells world = AgentTestSupport.buildWorld();
        int[] c = AgentTestSupport.findLandCell(world, 25, 25);
        Mouton m = new Mouton(c[0], c[1], world);

        double[] fr = { froude(m, m.vmarche), froude(m, m.vcourse / 2), froude(m, m.vcourse) };
        double[] t = Mouton.GAIT_THRESHOLDS;
        GaitSelector s = new GaitSelector(t);
        double h = GaitSelector.HYSTERESIS;
        for (int g = 0; g < 3; g++) assertEquals(g, s.classify(fr[g]), "allure " + g + " (Froude " + fr[g] + ")");
        assertTrue(fr[0] < t[0] * (1 - h));
        assertTrue(fr[1] > t[0] * (1 + h) && fr[1] < t[1] * (1 - h));
        assertTrue(fr[2] > t[1] * (1 + h));
        // Avec les seuils du loup, la course ne bondirait pas.
        assertEquals(1, new GaitSelector(GaitSelector.QUADRUPED_THRESHOLDS).classify(fr[2]));
    }

    /** Le rig du mouton trouve ses clips dans le vrai GLB, et l'animateur bondit à la course. */
    @Test
    void animateurDuVraiMouton_bondALaCourse() throws Exception {
        GLBData g = GLBData.read("models/Mouton_chibi.glb");
        AgentAnimator a = AgentAnimator.create(g.skeleton, g.clips, Mouton.RIG, 1);
        assertNotNull(a);
        double course = 1.0 / 3;   // vcourse 9 : un pas tous les 3 ticks
        for (int t = 0; t <= 20; t++) a.advance(t, HZ, course, course, 1.0, 0);
        assertEquals("gallop", a.gaitName());
        assertEquals("gallop", a.pureClip().name);
        // Cadence sans plafond : vitesse / (foulée × échelle) = 6,67 / 0,3.
        assertEquals(course * HZ / (0.400 * 0.75), a.cadenceHz(), 1e-9);
    }
}
