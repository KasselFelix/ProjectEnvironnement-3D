package graphics;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import agents.Loup;
import loader.AnimationClip;
import loader.GLBData;

/**
 * Animateur ({@link AgentAnimator}) sur le vrai loup : idle à l'arrêt, locomotion
 * en mouvement, fondus de 0,25 s continus, allures enchaînées une à une sur la
 * vitesse effective, phase commune à la cadence vitesse / foulée, plafond de
 * cadence, temps rendu en ticks (pause figée, accéléré, saut borné).
 */
class AgentAnimatorTest {

    private static final double HZ = 20;
    // Vitesses du loup en cases par tick (périodes de tour 9, 3 et 2 ticks).
    private static final double PAS = 1.0 / 9, TROT = 1.0 / 3, GALOP = 1.0 / 2;
    private static GLBData loup;
    private static float idleDur;

    @BeforeAll
    static void lire() throws Exception {
        loup = GLBData.read("models/Loup_chibi.glb");
        for (AnimationClip c : loup.clips) if (c.name.equals("idle")) idleDur = c.duration;
    }

    private static AgentAnimator neuf(int seed) {
        AgentAnimator a = AgentAnimator.create(loup.skeleton, loup.clips, Loup.RIG, seed);
        assertNotNull(a);
        return a;
    }

    /** Une frame par tick, vitesse rendue = vitesse effective = v. */
    private static void avance(AgentAnimator a, double now, double v) {
        a.advance(now, HZ, v, v, 1.0, 0);
    }

    /** Position continue dans l'échelle des allures (0 pas, 1 trot, 2 galop). */
    private static double allure(AgentAnimator a) {
        return a.gaitFrom() + a.gaitFade() * (a.gaitTo() - a.gaitFrom());
    }

    @Test
    void sansSqueletteSansClipsOuSansRig_pasDAnimateur() throws Exception {
        GLBData arbre = GLBData.read("models/arbre.glb");
        assertNull(AgentAnimator.create(arbre.skeleton, arbre.clips, Loup.RIG, 1));
        assertNull(AgentAnimator.create(loup.skeleton, java.util.List.of(), Loup.RIG, 1));
        assertNull(AgentAnimator.create(loup.skeleton, loup.clips, null, 1));
        AgentAnimator.GaitRig sansClip = new AgentAnimator.GaitRig(1, 0.36,
                new String[] { "walk", "nage" }, new double[] { 0.5, 0.5 }, new double[] { 0.5 });
        assertNull(AgentAnimator.create(loup.skeleton, loup.clips, sansClip, 1));
    }

    @Test
    void arretEnIdle_mouvementEnLocomotionAvecFondu() {
        AgentAnimator a = neuf(3);
        avance(a, 0, 0);
        assertEquals(0f, a.locoWeight());
        // Un tick = 0,05 s = 1/5 du fondu.
        avance(a, 1, PAS);
        assertEquals(0.2f, a.locoWeight(), 1e-6f);
        for (int t = 2; t <= 5; t++) avance(a, t, PAS);
        assertEquals(1f, a.locoWeight(), 1e-6f);
        assertEquals("walk", a.gaitName());
        // Arrêt : retour à idle au même rythme.
        a.advance(6, HZ, 0, PAS, 1.0, 0);
        assertEquals(0.8f, a.locoWeight(), 1e-6f);
    }

    @Test
    void demiTourEnPleinFonduSansSaut() {
        AgentAnimator a = neuf(4);
        avance(a, 0, 0);
        avance(a, 1, PAS);
        avance(a, 2, PAS);
        assertEquals(0.4f, a.locoWeight(), 1e-6f);
        a.advance(3, HZ, 0, PAS, 1.0, 0);
        assertEquals(0.2f, a.locoWeight(), 1e-6f, "repart de 0,4, pas de 1 ni de 0");
    }

    @Test
    void sousLeSeuilDeVitesseResteEnIdle() {
        AgentAnimator a = neuf(5);
        avance(a, 0, 0);
        for (int t = 1; t <= 10; t++) avance(a, t, AgentAnimator.MOVING_CELLS_PER_TICK * 0.5);
        assertEquals(0f, a.locoWeight());
    }

    @Test
    void alluresParDefautDuLoup() {
        double[] v = { PAS, TROT, GALOP };
        String[] attendu = { "walk", "trot", "gallop" };
        for (int g = 0; g < 3; g++) {
            AgentAnimator a = neuf(10 + g);
            for (int t = 0; t <= 30; t++) avance(a, t, v[g]);
            assertEquals(attendu[g], a.gaitName());
            assertEquals(1f, a.gaitFade());
        }
    }

    @Test
    void walkASprintDUnCoup_pasTrotPuisGalop_fonduContinu() {
        AgentAnimator a = neuf(6);
        for (int t = 0; t <= 20; t++) avance(a, t, PAS);
        assertEquals("walk", a.gaitName());
        boolean vuTrot = false;
        double prev = allure(a);
        int t = 21;
        for (; t <= 60; t++) {
            avance(a, t, GALOP);
            assertFalse(a.gaitFrom() == 0 && a.gaitTo() == 2, "aucun fondu direct pas → galop");
            double g = allure(a);
            assertTrue(Math.abs(g - prev) <= 0.2 + 1e-6, "fondu continu : au plus 0,05 s / 0,25 s par frame");
            if (g == 1) vuTrot = true;   // pose de trot pur, entre les deux fondus
            prev = g;
            if (g == 2) break;
        }
        assertTrue(vuTrot, "passe par le trot posé");
        assertEquals("gallop", a.gaitName());
        // Pas → trot (5 frames), trot → galop (5 frames) : 0,5 s en tout.
        assertEquals(31, t, "deux fondus de 0,25 s, à 0,05 s par frame");
    }

    @Test
    void cibleQuiSInverseEnPleinFondu_repartEnArriere() {
        AgentAnimator a = neuf(7);
        for (int t = 0; t <= 20; t++) avance(a, t, PAS);
        avance(a, 21, GALOP);   // lance pas → trot (fondu à 0)
        avance(a, 22, GALOP);
        avance(a, 23, GALOP);
        assertEquals(0.4, allure(a), 1e-6);
        avance(a, 24, PAS);
        assertEquals(0.2, allure(a), 1e-6, "repart de 0,4 vers le pas");
        assertEquals(1, a.gaitFrom());
        assertEquals(0, a.gaitTo());
        for (int t = 25; t <= 30; t++) avance(a, t, PAS);
        assertEquals(0.0, allure(a), 0);
    }

    @Test
    void lAllureSuitLaVitesseEffective_pasLaVitesseRendue() {
        AgentAnimator a = neuf(8);
        // Vitesse rendue qui oscille (virage, départ), vitesse effective de trot.
        for (int t = 0; t <= 30; t++) a.advance(t, HZ, TROT * (0.3 + 0.7 * (t % 2)), TROT, 1.0, 0);
        assertEquals("trot", a.gaitName());
        assertEquals(1f, a.gaitFade());
        // Vitesse effective inconnue (journal immobile) : l'allure est gardée.
        for (int t = 31; t <= 40; t++) a.advance(t, HZ, TROT, 0, 1.0, 0);
        assertEquals("trot", a.gaitName());
    }

    @Test
    void aLArretComplet_lAllureSePoseDUnCoup() {
        AgentAnimator a = neuf(9);
        for (int t = 0; t <= 20; t++) avance(a, t, GALOP);
        for (int t = 21; t <= 40; t++) a.advance(t, HZ, 0, GALOP, 1.0, 0);   // le pas se finit, idle
        assertEquals(0f, a.locoWeight());
        assertEquals("gallop", a.gaitName());
        a.advance(41, HZ, PAS, PAS, 1.0, 0);   // repart au pas : rien à fondre, rien ne se voit
        assertEquals("walk", a.gaitName());
        assertEquals(1f, a.gaitFade());
    }

    @Test
    void cadence_vitesseSurFoulee_aLEchelleDeLAgent() {
        AgentAnimator a = neuf(11);
        double size = 0.8;
        for (int t = 0; t <= 30; t++) a.advance(t, HZ, TROT, TROT, size, 0);
        assertEquals("trot", a.gaitName());
        double attendu = TROT * HZ / (0.928 * Loup.RIG.scale() * size);
        assertEquals(attendu, a.cadenceHz(), 1e-9);
        double p0 = a.locoPhase();
        a.advance(31, HZ, TROT, TROT, size, 0);
        assertEquals(frac(p0 + attendu / HZ), a.locoPhase(), 1e-9, "phase : dt × cadence");
        // Pendant un fondu, foulée mélangée : trot → galop à mi-chemin.
        AgentAnimator b = neuf(12);
        for (int t = 0; t <= 30; t++) avance(b, t, TROT);
        for (int t = 31; t <= 33; t++) avance(b, t, GALOP);
        double w = b.gaitFade();
        assertTrue(w > 0 && w < 1);
        assertEquals(GALOP * HZ / (0.928 + (1.504 - 0.928) * w), b.cadenceHz(), 1e-6);
    }

    @Test
    void plafondDeCadence() {
        AgentAnimator a = neuf(13);
        for (int t = 0; t <= 30; t++) a.advance(t, HZ, TROT, TROT, 1.0, 4.0);
        assertEquals(4.0, a.cadenceHz(), 1e-12);
        a.advance(31, HZ, TROT, TROT, 1.0, 0);
        assertTrue(a.cadenceHz() > 7, "0 = aucun plafond");
    }

    @Test
    void pauseFigeLesPhases_accelereLesAvance() {
        AgentAnimator a = neuf(14);
        avance(a, 10, PAS);
        double i0 = a.idlePhase(), w0 = a.locoPhase();
        avance(a, 10, PAS);   // pause : now ne bouge pas
        assertEquals(i0, a.idlePhase(), 0);
        assertEquals(w0, a.locoPhase(), 0);
        assertEquals(0f, a.locoWeight(), "rien ne fond en pause");
        avance(a, 18, PAS);   // ×8 : 8 ticks en une frame = 0,4 s
        assertEquals(frac(i0 + 0.4 / idleDur), a.idlePhase(), 1e-9);
        assertEquals(frac(w0 + 0.4 * a.cadenceHz()), a.locoPhase(), 1e-9);
        assertEquals(1f, a.locoWeight(), "0,4 s > fondu de 0,25 s");
    }

    @Test
    void sautDeTempsBorneAUneSeconde() {
        AgentAnimator a = neuf(15);
        avance(a, 0, 0);
        double i0 = a.idlePhase();
        avance(a, 4800, 0);   // touche n : un jour d'un coup
        assertEquals(frac(i0 + 1.0 / idleDur), a.idlePhase(), 1e-9);
        avance(a, 100, 0);    // temps qui recule : rien
        assertEquals(frac(i0 + 1.0 / idleDur), a.idlePhase(), 1e-9);
    }

    @Test
    void phasesDistinctesDUnAgentALAutre() {
        AgentAnimator a = neuf(1), b = neuf(2);
        assertNotEquals(a.locoPhase(), b.locoPhase(), 1e-3);
        assertNotEquals(a.idlePhase(), b.idlePhase(), 1e-3);
    }

    /** Cache de poses : clip seul en idle et en allure posée, aucun pendant un fondu. */
    @Test
    void clipPur_idleEtAllurePosee_aucunPendantUnFondu() {
        AgentAnimator a = neuf(5);
        avance(a, 0, 0);
        assertEquals("idle", a.pureClip().name);
        assertEquals(a.idlePhase(), a.purePhase(), 0);
        avance(a, 1, PAS);                         // fondu idle → walk
        assertNull(a.pureClip());
        for (int t = 2; t <= 5; t++) avance(a, t, PAS);
        assertEquals("walk", a.pureClip().name);
        assertEquals(a.locoPhase(), a.purePhase(), 0);
        // La pose de la frame est bien celle du clip seul à cette phase.
        loader.Pose p = new loader.Pose(loup.skeleton);
        p.sample(a.pureClip(), a.purePhase());
        assertArrayEquals(p.r, a.pose().r, 0f);
        assertArrayEquals(p.t, a.pose().t, 0f);
        avance(a, 6, TROT);                        // fondu walk → trot
        assertNull(a.pureClip());
        for (int t = 7; t <= 12; t++) avance(a, t, TROT);
        assertEquals("trot", a.pureClip().name);
    }

    @Test
    void phasesACuire_idleALaSecondeEtLocomotionAuCycle() {
        java.util.Map<String, Integer> m = AgentAnimator.cachePhases(Loup.RIG, idleDur);
        assertEquals(java.util.List.of("idle", "walk", "trot", "gallop"), new java.util.ArrayList<>(m.keySet()));
        assertEquals((int) Math.ceil(idleDur * AgentAnimator.IDLE_CACHE_POSES_PER_SEC), m.get("idle"));
        assertEquals(AgentAnimator.LOCO_CACHE_PHASES, m.get("gallop"));
    }

    /** Niveau de détail : seuil, hystérésis de 20 %, 0 = toujours animé. */
    @Test
    void niveauDeDetail_seuilEtHysteresis() {
        assertTrue(AgentAnimator.nearDetail(true, 30, 30));
        assertFalse(AgentAnimator.nearDetail(true, 29.9, 30));
        assertFalse(AgentAnimator.nearDetail(false, 35, 30), "au repos : il faut dépasser 36 px");
        assertTrue(AgentAnimator.nearDetail(false, 36, 30));
        assertTrue(AgentAnimator.nearDetail(false, 0, 0), "seuil nul : toujours animé");
    }

    /**
     * Loin : fondu de 0,25 s vers la pose de repos (aucun clip pur pendant le fondu),
     * puis plus de pose ; les phases avancent toujours ; retour par un fondu inverse.
     */
    @Test
    void niveauDeDetail_fonduVersLeReposPuisRetour() {
        AgentAnimator a = neuf(4);
        for (int t = 0; t <= 5; t++) avance(a, t, PAS);
        assertEquals("walk", a.pureClip().name);
        loader.Pose marche = new loader.Pose(loup.skeleton);
        marche.copyFrom(a.pose());
        loader.Pose repos = new loader.Pose(loup.skeleton);

        a.setDetailNear(false);
        avance(a, 6, PAS);
        assertEquals(0.8f, a.detailWeight(), 1e-6f);
        assertFalse(a.atRest());
        assertNull(a.pureClip(), "fondu vers le repos : skinné, pas de pose cuite");
        // Mélange repos / marche à 0,8 de la même phase.
        loader.Pose m = new loader.Pose(loup.skeleton), attendu = new loader.Pose(loup.skeleton);
        m.sample(loup.clip("walk"), a.locoPhase());
        attendu.blend(repos, m, 0.8f);
        assertArrayEquals(attendu.t, a.pose().t, 1e-6f);

        for (int t = 7; t <= 10; t++) avance(a, t, PAS);
        assertTrue(a.atRest());
        assertEquals(0f, a.detailWeight());
        assertNull(a.pureClip());
        double phase = a.locoPhase();
        avance(a, 11, PAS);
        assertNotEquals(phase, a.locoPhase(), "les phases avancent au repos");
        assertEquals("walk", a.gaitName());

        a.setDetailNear(true);
        avance(a, 12, PAS);
        assertEquals(0.2f, a.detailWeight(), 1e-6f);
        assertFalse(a.atRest());
        for (int t = 13; t <= 16; t++) avance(a, t, PAS);
        assertEquals(1f, a.detailWeight());
        assertEquals("walk", a.pureClip().name);
    }

    @Test
    void horsEcran_reposSansFonduPuisRetourSansFondu() {
        AgentAnimator a = neuf(4);
        for (int t = 0; t <= 5; t++) avance(a, t, PAS);
        assertEquals("walk", a.pureClip().name);

        a.setOffScreen();
        assertTrue(a.atRest(), "hors écran : au repos tout de suite");
        avance(a, 6, PAS);
        assertTrue(a.atRest());
        assertNull(a.pureClip(), "ni pose ni skinning hors écran");
        double phase = a.locoPhase();
        avance(a, 7, PAS);
        assertNotEquals(phase, a.locoPhase(), "les phases avancent hors écran");

        // De retour à l'écran, assez grand : animé d'un coup, sans fondu.
        a.setDetailNear(true);
        assertFalse(a.offScreen());
        avance(a, 8, PAS);
        assertEquals(1f, a.detailWeight());
        assertEquals("walk", a.pureClip().name);

        // De retour à l'écran, trop petit : reste au repos.
        a.setOffScreen();
        a.setDetailNear(false);
        avance(a, 9, PAS);
        assertTrue(a.atRest());
        // Ensuite, le niveau de détail reprend ses fondus.
        a.setDetailNear(true);
        avance(a, 10, PAS);
        assertEquals(0.2f, a.detailWeight(), 1e-6f);
    }

    @Test
    void horsEcran_retourGardeLHysteresisDAvant() {
        AgentAnimator a = neuf(4);
        for (int t = 0; t <= 5; t++) avance(a, t, PAS);
        a.setOffScreen();
        avance(a, 6, PAS);
        assertTrue(a.detailNear(), "la cible d'avant la sortie est gardée");
        // Retour à 33 px, seuil 30 : animé avant, donc encore animé (pas besoin de 36).
        a.setDetailNear(AgentAnimator.nearDetail(a.detailNear(), 33, 30));
        assertEquals(1f, a.detailWeight());
        // Pose de la frame recalculée sans avancer le temps.
        double phase = a.locoPhase();
        a.refreshPose();
        assertEquals(phase, a.locoPhase(), 0);
        assertEquals("walk", a.pureClip().name);
    }

    @Test
    void pause_leFonduDuNiveauDeDetailSePoseDUnCoup() {
        AgentAnimator a = neuf(4);
        for (int t = 0; t <= 5; t++) avance(a, t, PAS);
        a.setDetailNear(false);
        avance(a, 6, PAS);
        assertEquals(0.8f, a.detailWeight(), 1e-6f);
        avance(a, 6, PAS);   // pause : now ne bouge pas
        assertTrue(a.atRest(), "en pause, plus de fondu (ni skinning) : au repos");
        a.setDetailNear(true);   // zoom pendant la pause
        avance(a, 6, PAS);
        assertEquals(1f, a.detailWeight());
        assertEquals("walk", a.pureClip().name, "pose figée animée, rejouée depuis le cache");
    }

    private static double frac(double v) { return v - Math.floor(v); }
}
