package agents;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import graphics.GaitSelector;
import worlds.WorldOfCells;

/**
 * Allures par défaut du loup, depuis ses vraies vitesses : {@code vpas},
 * {@code vtrot}, {@code vcourse} → période de tour ({@code turnPeriodTicks}) →
 * cases par seconde à 20 Hz → Froude avec la hanche du rig ({@link Loup#RIG}) :
 * pas, trot et galop, chacun hors de la bande d'hystérésis de ses seuils
 * (loup de {@code displaySize} 1).
 */
class LoupGaitTest {

    private static final double HZ = 20;

    private static double froude(Loup l, double vitesse) {
        l.vitesse = vitesse;
        double cellsPerSec = HZ / l.turnPeriodTicks();
        return GaitSelector.froude(cellsPerSec, Loup.RIG.hip() * Loup.RIG.scale());   // displaySize 1
    }

    @Test
    void pasTrotGalop_auxVitessesParDefaut() {
        WorldOfCells world = AgentTestSupport.buildWorld();
        int[] c = AgentTestSupport.findLandCell(world, 25, 25);
        Loup l = new Loup(c[0], c[1], world);

        double[] fr = { froude(l, l.vpas), froude(l, l.vtrot), froude(l, l.vcourse) };
        GaitSelector s = new GaitSelector(GaitSelector.QUADRUPED_THRESHOLDS);
        double h = GaitSelector.HYSTERESIS;
        double[] t = GaitSelector.QUADRUPED_THRESHOLDS;
        for (int g = 0; g < 3; g++) assertEquals(g, s.classify(fr[g]), "allure " + g + " (Froude " + fr[g] + ")");
        // Hors des bandes d'hystérésis : l'allure ne dépend pas de celle d'avant.
        assertTrue(fr[0] < t[0] * (1 - h));
        assertTrue(fr[1] > t[0] * (1 + h) && fr[1] < t[1] * (1 - h));
        assertTrue(fr[2] > t[1] * (1 + h));
    }
}
