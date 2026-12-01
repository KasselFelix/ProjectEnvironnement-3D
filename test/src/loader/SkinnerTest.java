package loader;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Skinning CPU ({@link Skinner}) et poses ({@link Pose}) : un sommet à deux
 * influences de matrices connues, le décalage de recentrage, la pose de repos
 * du vrai loup (mesh inchangé), le mélange de poses en TRS local.
 */
class SkinnerTest {

    private static GLBData loup;

    @BeforeAll
    static void lire() throws Exception {
        loup = GLBData.read("models/Loup_chibi.glb");
    }

    /** Deux matrices de skin : os 0 = translation (1, 0, 0), os 1 = rotation de 90° autour de Z. */
    private static float[] deuxOs() {
        float[] m = new float[32];
        Skeleton.identity(m, 0);
        m[12] = 1f;
        Skeleton.identity(m, 16);
        // Colonnes : X → (0, 1, 0), Y → (−1, 0, 0).
        m[16] = 0f; m[17] = 1f;
        m[20] = -1f; m[21] = 0f;
        return m;
    }

    @Test
    void sommetADeuxInfluences() {
        float[] pos = { 1f, 2f, 3f }, nrm = { 1f, 0f, 0f };
        int[] joints = { 0, 1, 0, 0 };
        float[] weights = { 0.25f, 0.75f, 0f, 0f };
        float[] outP = new float[3], outN = new float[3];
        Skinner.skin(deuxOs(), joints, weights, pos, nrm, 0f, 0f, 0f, outP, outN, 1);
        // 0,25 × (2, 2, 3) + 0,75 × (−2, 1, 3)
        assertEquals(-1.0f, outP[0], 1e-6f);
        assertEquals(1.25f, outP[1], 1e-6f);
        assertEquals(3.0f, outP[2], 1e-6f);
        // 0,25 × (1, 0, 0) + 0,75 × (0, 1, 0), renormalisée
        double len = Math.hypot(0.25, 0.75);
        assertEquals(0.25 / len, outN[0], 1e-6);
        assertEquals(0.75 / len, outN[1], 1e-6);
        assertEquals(0.0, outN[2], 1e-6);
    }

    @Test
    void decalageDeRecentrageRetireEnSortie() {
        // Position de liaison (1, 2, 3) stockée recentrée de (0,5, −1, 2) : (0,5, 3, 1).
        float[] pos = { 0.5f, 3f, 1f };
        int[] joints = { 0, 1, 0, 0 };
        float[] weights = { 0.25f, 0.75f, 0f, 0f };
        float[] outP = new float[3];
        Skinner.skin(deuxOs(), joints, weights, pos, null, 0.5f, -1f, 2f, outP, null, 1);
        assertEquals(-1.0f - 0.5f, outP[0], 1e-6f);
        assertEquals(1.25f + 1f, outP[1], 1e-6f);
        assertEquals(3.0f - 2f, outP[2], 1e-6f);
    }

    @Test
    void poseDeRepos_meshDuLoupInchange() {
        Skeleton sk = loup.skeleton;
        GLBData.Primitive p = loup.primitives.get(0);
        int n = p.vertexCount();
        Pose repos = new Pose(sk);
        float[] glob = new float[sk.jointCount() * 16], skin = new float[sk.jointCount() * 16];
        repos.skinMatrices(glob, skin);
        float[] outP = new float[n * 3], outN = new float[n * 3];
        Skinner.skin(skin, p.joints, p.weights, p.positions, p.normals, 0f, 0f, 0f, outP, outN, n);
        for (int k = 0; k < n * 3; k++) {
            assertEquals(p.positions[k], outP[k], 1e-4f, "position " + k);
        }
        for (int v = 0; v < n; v++) {
            double l = Math.sqrt(p.normals[v*3] * p.normals[v*3] + p.normals[v*3+1] * p.normals[v*3+1]
                    + p.normals[v*3+2] * p.normals[v*3+2]);
            for (int c = 0; c < 3; c++) assertEquals(p.normals[v*3+c] / l, outN[v*3+c], 1e-4, "normale " + v);
        }
    }

    @Test
    void poseDeMarche_lesPattesBougent() {
        Skeleton sk = loup.skeleton;
        GLBData.Primitive p = loup.primitives.get(0);
        int n = p.vertexCount();
        AnimationClip walk = null;
        for (AnimationClip c : loup.clips) if (c.name.equals("walk")) walk = c;
        Pose pose = new Pose(sk);
        pose.sample(walk, 0.25);
        float[] glob = new float[sk.jointCount() * 16], skin = new float[sk.jointCount() * 16];
        pose.skinMatrices(glob, skin);
        float[] outP = new float[n * 3];
        Skinner.skin(skin, p.joints, p.weights, p.positions, null, 0f, 0f, 0f, outP, null, n);
        double max = 0;
        for (int v = 0; v < n; v++) {
            double d = Math.sqrt(Math.pow(outP[v*3] - p.positions[v*3], 2) + Math.pow(outP[v*3+1] - p.positions[v*3+1], 2)
                    + Math.pow(outP[v*3+2] - p.positions[v*3+2], 2));
            max = Math.max(max, d);
            assertTrue(Float.isFinite(outP[v*3]) && Float.isFinite(outP[v*3+1]) && Float.isFinite(outP[v*3+2]));
        }
        assertTrue(max > 0.02, "une patte bouge d'au moins 2 % du corps, max = " + max);
        assertTrue(max < 0.5, "pas d'explosion du mesh, max = " + max);
    }

    @Test
    void melangeDePosesEnTrsLocal() {
        Skeleton sk = loup.skeleton;
        AnimationClip idle = null, walk = null;
        for (AnimationClip c : loup.clips) {
            if (c.name.equals("idle")) idle = c;
            if (c.name.equals("walk")) walk = c;
        }
        Pose a = new Pose(sk), b = new Pose(sk), m = new Pose(sk);
        a.sample(idle, 0.1);
        b.sample(walk, 0.6);
        m.blend(a, b, 0f);
        assertArrayEquals(a.r, m.r, 0f);
        m.blend(a, b, 1f);
        assertArrayEquals(b.t, m.t, 0f);
        assertArrayEquals(b.r, m.r, 0f);
        m.blend(a, b, 0.5f);
        float[] demi = new float[4];
        for (int j = 0; j < sk.jointCount(); j++) {
            for (int c = 0; c < 3; c++)
                assertEquals((a.t[j*3+c] + b.t[j*3+c]) / 2f, m.t[j*3+c], 1e-6f);
            AnimationClip.slerp(a.r, j * 4, b.r, j * 4, 0.5f, demi, 0);
            for (int c = 0; c < 4; c++) assertEquals(demi[c], m.r[j*4+c], 1e-6f);
            double len = Math.sqrt(m.r[j*4] * m.r[j*4] + m.r[j*4+1] * m.r[j*4+1] + m.r[j*4+2] * m.r[j*4+2] + m.r[j*4+3] * m.r[j*4+3]);
            assertEquals(1.0, len, 1e-5, "quaternion unitaire");
        }
        // Mélange en place (sortie = première entrée).
        Pose c2 = new Pose(sk);
        c2.copyFrom(a);
        c2.blend(c2, b, 0.5f);
        assertArrayEquals(m.t, c2.t, 1e-6f);
        assertArrayEquals(m.r, c2.r, 1e-6f);
    }
}
