package loader;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Cache de poses ({@link PoseCache}) sur le vrai loup : phase cuite la plus proche,
 * bouclée ; pose cuite = pose skinnée à la même phase ; entre deux phases cuites,
 * l'écart à la pose exacte reste sous le pas d'une phase à la suivante.
 */
class PoseCacheTest {

    private static GLBData loup;
    private static PoseCache cache;

    @BeforeAll
    static void lire() throws Exception {
        loup = GLBData.read("models/Loup_chibi.glb");
        Map<String, Integer> m = new LinkedHashMap<String, Integer>();
        m.put("idle", 96);
        m.put("walk", 32);
        m.put("trot", 32);
        m.put("gallop", 32);
        m.put("nage", 32);     // absent du modèle : ignoré
        m.put("walk2", 0);
        cache = new PoseCache(loup.clips, m);
    }

    @Test
    void clipsRetenus_ordreEtPhases() {
        assertEquals(4, cache.clipCount());
        assertEquals("idle", cache.clip(0).name);
        assertEquals(96, cache.phases(0));
        assertEquals("gallop", cache.clip(3).name);
        assertEquals(32, cache.phases(3));
        assertEquals(96 + 3 * 32, cache.poseCount());
        for (AnimationClip c : loup.clips) assertTrue(cache.indexOf(c) >= 0, c.name);
        assertEquals(-1, cache.indexOf(null));
    }

    @Test
    void phaseCuiteLaPlusProche_boucle() {
        assertEquals(0, PoseCache.frameIndex(0.0, 32));
        assertEquals(1, PoseCache.frameIndex(1.0 / 32, 32));
        assertEquals(0, PoseCache.frameIndex(0.49 / 32, 32));
        assertEquals(1, PoseCache.frameIndex(0.51 / 32, 32));
        assertEquals(31, PoseCache.frameIndex(31.4 / 32, 32));
        assertEquals(0, PoseCache.frameIndex(31.6 / 32, 32));   // plus proche de 1 = 0
        assertEquals(0, PoseCache.frameIndex(1.0, 32));
        assertEquals(31, PoseCache.frameIndex(-1.0 / 32, 32));
        assertEquals(5, PoseCache.frameIndex(3 + 5.0 / 32, 32));
        assertEquals(0.25, PoseCache.framePhase(8, 32), 0);
    }

    /** Sommets skinnés du loup dans la pose {@code p}. */
    private static float[] skinne(Pose p) {
        Skeleton sk = loup.skeleton;
        GLBData.Primitive pr = loup.primitives.get(0);
        float[] glob = new float[sk.jointCount() * 16], m = new float[sk.jointCount() * 16];
        p.skinMatrices(glob, m);
        float[] out = new float[pr.vertexCount() * 3];
        Skinner.skin(m, pr.joints, pr.weights, pr.positions, null, 0f, 0f, 0f, out, null, pr.vertexCount());
        return out;
    }

    private static double ecartMax(float[] a, float[] b) {
        double max = 0;
        for (int v = 0; v < a.length; v += 3) {
            double dx = a[v] - b[v], dy = a[v + 1] - b[v + 1], dz = a[v + 2] - b[v + 2];
            max = Math.max(max, Math.sqrt(dx * dx + dy * dy + dz * dz));
        }
        return max;
    }

    @Test
    void poseCuite_egalePoseSkinneeALaMemePhase() {
        Pose cuite = new Pose(loup.skeleton), exacte = new Pose(loup.skeleton);
        for (int i = 0; i < cache.clipCount(); i++) {
            int n = cache.phases(i);
            for (int k : new int[] { 0, 1, n / 3, n - 1 }) {
                cache.pose(i, k, cuite);
                exacte.sample(cache.clip(i), (double) k / n);
                assertArrayEquals(exacte.t, cuite.t, 0f);
                assertArrayEquals(exacte.r, cuite.r, 0f);
                assertArrayEquals(exacte.s, cuite.s, 0f);
                // Même pose à la phase rejouée par frameIndex.
                int rejouee = PoseCache.frameIndex((double) k / n + 0.3 / n, n);
                assertEquals(k, rejouee);
                assertArrayEquals(skinne(exacte), skinne(cuite), 0f);
            }
        }
    }

    @Test
    void entreDeuxPhasesCuites_ecartSousLePasDUnePhase() {
        Pose cuite = new Pose(loup.skeleton), exacte = new Pose(loup.skeleton);
        for (int i = 0; i < cache.clipCount(); i++) {
            int n = cache.phases(i);
            // Pas d'une phase cuite à la suivante (déplacement maximal d'un sommet).
            double pas = 0;
            float[] prec = null, premier = null;
            for (int k = 0; k <= n; k++) {
                cache.pose(i, k % n, cuite);
                float[] s = skinne(cuite);
                if (prec != null) pas = Math.max(pas, ecartMax(prec, s));
                if (premier == null) premier = s;
                prec = s;
            }
            assertTrue(pas > 0, cache.clip(i).name + " immobile");
            assertTrue(pas < 0.1, cache.clip(i).name + " : pas de " + pas + " (corps = 1)");
            // Écart à la pose exacte en des phases quelconques : sous le pas.
            double pire = 0;
            for (int j = 0; j < 200; j++) {
                double phase = (j * 0.6180339887498949) % 1.0;
                exacte.sample(cache.clip(i), phase);
                cache.pose(i, PoseCache.frameIndex(phase, n), cuite);
                pire = Math.max(pire, ecartMax(skinne(exacte), skinne(cuite)));
            }
            assertTrue(pire <= pas, cache.clip(i).name + " : écart " + pire + " > pas " + pas);
            System.out.printf(java.util.Locale.ROOT, "[PoseCacheTest] %s : %d phases, pas %.4f, écart max %.4f%n",
                    cache.clip(i).name, n, pas, pire);
        }
    }
}
