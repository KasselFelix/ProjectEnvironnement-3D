package loader;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lecture des vrais GLB du jeu par {@link GLBData}, sans contexte GL : le loup
 * porte un squelette de 22 os et 4 clips (lot 3 du chantier squelette et
 * allures), le mouton aussi, avec les mêmes os (lot 9) ; l'arbre reste un mesh
 * statique.
 */
class GLBDataModelsTest {

    private static GLBData loup, mouton;

    @BeforeAll
    static void lire() throws Exception {
        loup = GLBData.read("models/Loup_chibi.glb");
        mouton = GLBData.read("models/Mouton_chibi.glb");
    }

    @Test
    void loupMeshInchange() {
        assertEquals(1, loup.primitives.size());
        GLBData.Primitive p = loup.primitives.get(0);
        assertEquals(1715, p.vertexCount());
        assertEquals(3000, p.indices.length, "1000 triangles");
        assertNotNull(p.normals);
        assertNotNull(p.uvs);
        assertNotNull(p.textureImage, "texture PNG embarquée");
    }

    @Test
    void loupSquelette() { squelette22Os(loup); }

    @Test
    void moutonSquelette() { squelette22Os(mouton); }

    private static void squelette22Os(GLBData m) {
        Skeleton sk = m.skeleton;
        assertNotNull(sk);
        assertEquals(22, sk.jointCount());
        String[] attendus = { "hips", "spine", "chest", "neck", "head", "tail1", "tail2", "tail3",
                "upperarm.L", "forearm.L", "paw_f.L", "upperarm.R", "forearm.R", "paw_f.R",
                "thigh.L", "shin.L", "foot.L", "toe.L", "thigh.R", "shin.R", "foot.R", "toe.R" };
        for (String n : attendus) assertTrue(sk.indexOf(n) >= 0, "os " + n);
        int racines = 0;
        for (int j = 0; j < sk.jointCount(); j++) if (sk.parent(j) < 0) racines++;
        assertEquals(1, racines);
        assertEquals(-1, sk.parent(sk.indexOf("hips")));
        assertEquals(sk.indexOf("neck"), sk.parent(sk.indexOf("head")));
        assertEquals(sk.indexOf("shin.R"), sk.parent(sk.indexOf("foot.R")));
        assertEquals(sk.indexOf("hips"), sk.parent(sk.indexOf("thigh.L")));
    }

    @Test
    void loupClipsNommesEtDurees() {
        Set<String> noms = new HashSet<>();
        for (AnimationClip c : loup.clips) {
            noms.add(c.name);
            assertEquals(66, c.channelCount(), c.name + " : 22 os × (T, R, S)");
        }
        assertEquals(Set.of("idle", "walk", "trot", "gallop"), noms);
        // Clips échantillonnés à 240 images/s (lot 3) : 960, 64, 33 et 36 images.
        assertEquals(4.0f, loup.clip("idle").duration, 1e-3f);
        assertEquals(64 / 240f, loup.clip("walk").duration, 1e-3f);
        assertEquals(33 / 240f, loup.clip("trot").duration, 1e-3f);
        assertEquals(36 / 240f, loup.clip("gallop").duration, 1e-3f);
        assertNull(loup.clip("swim"));
    }

    @Test
    void loupPoidsNormalisesSurQuatreOs() { poidsNormalisesSurQuatreOs(loup); }

    @Test
    void moutonPoidsNormalisesSurQuatreOs() { poidsNormalisesSurQuatreOs(mouton); }

    private static void poidsNormalisesSurQuatreOs(GLBData m) {
        GLBData.Primitive p = m.primitives.get(0);
        int n = p.vertexCount();
        assertEquals(n * 4, p.joints.length);
        assertEquals(n * 4, p.weights.length);
        for (int v = 0; v < n; v++) {
            float sum = 0f;
            boolean unPositif = false;
            for (int k = 0; k < 4; k++) {
                float w = p.weights[v * 4 + k];
                assertTrue(w >= 0f, "poids négatif au sommet " + v);
                if (w > 0f) {
                    unPositif = true;
                    int j = p.joints[v * 4 + k];
                    assertTrue(j >= 0 && j < 22, "os " + j + " au sommet " + v);
                }
                sum += w;
            }
            assertTrue(unPositif, "sommet " + v + " sans poids");
            assertEquals(1f, sum, 1e-3f, "somme des poids au sommet " + v);
        }
    }

    @Test
    void loupReposDonneDesMatricesDeSkinIdentite() { reposDonneDesMatricesDeSkinIdentite(loup); }

    @Test
    void moutonReposDonneDesMatricesDeSkinIdentite() { reposDonneDesMatricesDeSkinIdentite(mouton); }

    private static void reposDonneDesMatricesDeSkinIdentite(GLBData m) {
        Skeleton sk = m.skeleton;
        float[][] pose = sk.newRestPose();
        float[] global = new float[sk.jointCount() * 16], skin = new float[sk.jointCount() * 16];
        sk.globalMatrices(pose[0], pose[1], pose[2], global);
        sk.skinMatrices(global, skin);
        for (int j = 0; j < sk.jointCount(); j++)
            for (int k = 0; k < 16; k++)
                assertEquals((k % 5 == 0) ? 1f : 0f, skin[j * 16 + k], 1e-4f, sk.name(j) + "[" + k + "]");
    }

    @Test
    void loupClipsBouclesEtSurPlace() { clipsBouclesEtSurPlace(loup); }

    @Test
    void moutonClipsBouclesEtSurPlace() { clipsBouclesEtSurPlace(mouton); }

    private static void clipsBouclesEtSurPlace(GLBData m) {
        Skeleton sk = m.skeleton;
        int hips = sk.indexOf("hips");
        float[][] rest = sk.newRestPose();
        for (AnimationClip c : m.clips) {
            float[][] a = sk.newRestPose(), b = sk.newRestPose();
            c.sample(0f, a[0], a[1], a[2]);
            c.sample(c.duration, b[0], b[1], b[2]);
            for (int i = 0; i < a[0].length; i++) assertEquals(a[0][i], b[0][i], 1e-4f, c.name + " : boucle T");
            for (int j = 0; j < sk.jointCount(); j++) {
                float dot = 0f;
                for (int k = 0; k < 4; k++) dot += a[1][j * 4 + k] * b[1][j * 4 + k];
                assertEquals(1f, Math.abs(dot), 1e-4f, c.name + " : boucle R de " + sk.name(j));
            }
            // Sur place : la racine ne bouge qu'en hauteur (Z, modèle Z en haut).
            for (int i = 0; i <= 20; i++) {
                c.samplePhase(i / 20.0, a[0], a[1], a[2]);
                assertEquals(rest[0][hips * 3], a[0][hips * 3], 1e-4f, c.name + " : hanches en X");
                assertEquals(rest[0][hips * 3 + 1], a[0][hips * 3 + 1], 1e-4f, c.name + " : hanches en Y");
            }
        }
    }

    @Test
    void moutonMeshEtClips() {
        assertEquals(1, mouton.primitives.size());
        GLBData.Primitive p = mouton.primitives.get(0);
        // Mêmes triangles, positions et UV qu'avant le rig (gol_check --same-mesh) ;
        // 7 794 → 7 763 sommets : coutures de normales recalculées à l'export.
        assertEquals(7763, p.vertexCount());
        assertEquals(30000, p.indices.length, "10 000 triangles");
        assertNotNull(p.textureImage, "texture PNG embarquée");
        Set<String> noms = new HashSet<>();
        for (AnimationClip c : mouton.clips) noms.add(c.name);
        assertEquals(Set.of("idle", "walk", "trot", "gallop"), noms);
        // 240 images/s (lot 9) : 960, 23, 16 et 11 images.
        assertEquals(4.0f, mouton.clip("idle").duration, 1e-3f);
        assertEquals(23 / 240f, mouton.clip("walk").duration, 1e-3f);
        assertEquals(16 / 240f, mouton.clip("trot").duration, 1e-3f);
        assertEquals(11 / 240f, mouton.clip("gallop").duration, 1e-3f);
    }

    @Test
    void arbreSansSquelette() throws Exception {
        GLBData arbre = GLBData.read("models/arbre.glb");
        assertNull(arbre.skeleton);
        assertTrue(arbre.clips.isEmpty());
        assertFalse(arbre.primitives.isEmpty());
    }
}
