package graphics;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import loader.AnimationClip;
import loader.GLBData;

/**
 * Animateur minimal ({@link AgentAnimator}, lot 5) sur le vrai loup : idle à
 * l'arrêt, walk en mouvement, fondu de 0,25 s continu, temps rendu en ticks
 * (pause figée, accéléré, saut borné), phases distinctes d'un agent à l'autre.
 */
class AgentAnimatorTest {

    private static final double HZ = 20;
    private static final double MOVING = 0.1;   // cases par tick (loup au pas : ~0,11)
    private static GLBData loup;
    private static float idleDur, walkDur;

    @BeforeAll
    static void lire() throws Exception {
        loup = GLBData.read("models/Loup_chibi.glb");
        for (AnimationClip c : loup.clips) {
            if (c.name.equals("idle")) idleDur = c.duration;
            if (c.name.equals("walk")) walkDur = c.duration;
        }
    }

    private static AgentAnimator neuf(int seed) {
        AgentAnimator a = AgentAnimator.create(loup.skeleton, loup.clips, seed);
        assertNotNull(a);
        return a;
    }

    @Test
    void sansSqueletteOuSansClipsPasDAnimateur() throws Exception {
        GLBData mouton = GLBData.read("models/Mouton_chibi.glb");
        assertNull(AgentAnimator.create(mouton.skeleton, mouton.clips, 1));
        assertNull(AgentAnimator.create(loup.skeleton, java.util.List.of(), 1));
    }

    @Test
    void arretEnIdle_mouvementEnMarcheAvecFondu() {
        AgentAnimator a = neuf(3);
        a.advance(0, HZ, 0);
        assertEquals(0f, a.walkWeight());
        // Un tick = 0,05 s = 1/5 du fondu.
        a.advance(1, HZ, MOVING);
        assertEquals(0.2f, a.walkWeight(), 1e-6f);
        for (int t = 2; t <= 5; t++) a.advance(t, HZ, MOVING);
        assertEquals(1f, a.walkWeight(), 1e-6f);
        a.advance(6, HZ, MOVING);
        assertEquals(1f, a.walkWeight());
        // Arrêt : retour à idle au même rythme.
        a.advance(7, HZ, 0);
        assertEquals(0.8f, a.walkWeight(), 1e-6f);
    }

    @Test
    void demiTourEnPleinFonduSansSaut() {
        AgentAnimator a = neuf(4);
        a.advance(0, HZ, 0);
        a.advance(1, HZ, MOVING);
        a.advance(2, HZ, MOVING);
        assertEquals(0.4f, a.walkWeight(), 1e-6f);
        a.advance(3, HZ, 0);
        assertEquals(0.2f, a.walkWeight(), 1e-6f, "repart de 0,4, pas de 1 ni de 0");
    }

    @Test
    void sousLeSeuilDeVitesseResteEnIdle() {
        AgentAnimator a = neuf(5);
        a.advance(0, HZ, 0);
        for (int t = 1; t <= 10; t++) a.advance(t, HZ, AgentAnimator.MOVING_CELLS_PER_TICK * 0.5);
        assertEquals(0f, a.walkWeight());
    }

    @Test
    void pauseFigeLesPhases_accelereLesAvance() {
        AgentAnimator a = neuf(6);
        a.advance(10, HZ, MOVING);
        double i0 = a.idlePhase(), w0 = a.walkPhase();
        a.advance(10, HZ, MOVING);   // pause : now ne bouge pas
        assertEquals(i0, a.idlePhase(), 0);
        assertEquals(w0, a.walkPhase(), 0);
        assertEquals(0f, a.walkWeight(), "rien ne fond en pause");
        a.advance(18, HZ, MOVING);   // ×8 : 8 ticks en une frame = 0,4 s
        assertEquals(frac(i0 + 0.4 / idleDur), a.idlePhase(), 1e-9);
        assertEquals(frac(w0 + 0.4 / walkDur), a.walkPhase(), 1e-9);
        assertEquals(1f, a.walkWeight(), "0,4 s > fondu de 0,25 s");
    }

    @Test
    void sautDeTempsBorneAUneSeconde() {
        AgentAnimator a = neuf(7);
        a.advance(0, HZ, 0);
        double i0 = a.idlePhase();
        a.advance(4800, HZ, 0);   // touche n : un jour d'un coup
        assertEquals(frac(i0 + 1.0 / idleDur), a.idlePhase(), 1e-9);
        a.advance(100, HZ, 0);    // temps qui recule : rien
        assertEquals(frac(i0 + 1.0 / idleDur), a.idlePhase(), 1e-9);
    }

    @Test
    void phasesDistinctesDUnAgentALAutre() {
        AgentAnimator a = neuf(1), b = neuf(2);
        assertNotEquals(a.walkPhase(), b.walkPhase(), 1e-3);
        assertNotEquals(a.idlePhase(), b.idlePhase(), 1e-3);
    }

    private static double frac(double v) { return v - Math.floor(v); }
}
