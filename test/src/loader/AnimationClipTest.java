package loader;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import loader.AnimationClip.Channel;
import loader.AnimationClip.Interpolation;
import loader.AnimationClip.Path;

/** Échantillonnage de {@link AnimationClip} : LINEAR, STEP, slerp, bornes, phase. */
class AnimationClipTest {

    private static final float EPS = 1e-5f;
    private static final float S45 = (float) Math.sin(Math.PI / 4);   // demi-angle de 90°

    /** Pose de repos de 2 os : T nulle, R identité, S unité. */
    private static float[][] pose2() {
        return new float[][] { new float[6], { 0, 0, 0, 1, 0, 0, 0, 1 }, { 1, 1, 1, 1, 1, 1 } };
    }

    private static AnimationClip clip(Channel... cs) { return new AnimationClip("test", cs); }

    @Test
    void linearInterpoleLaTranslation() {
        AnimationClip c = clip(new Channel(1, Path.TRANSLATION, Interpolation.LINEAR,
                new float[] { 0f, 2f }, new float[] { 0, 0, 0, 4, -2, 6 }));
        float[][] p = pose2();
        c.sample(0.5f, p[0], p[1], p[2]);
        assertArrayEquals(new float[] { 0, 0, 0, 1, -0.5f, 1.5f }, p[0], EPS);
        assertEquals(2f, c.duration, EPS);
    }

    @Test
    void stepGardeLaCleePrecedente() {
        AnimationClip c = clip(new Channel(0, Path.SCALE, Interpolation.STEP,
                new float[] { 0f, 1f, 2f }, new float[] { 1, 1, 1, 2, 2, 2, 3, 3, 3 }));
        float[][] p = pose2();
        c.sample(0.99f, p[0], p[1], p[2]);
        assertEquals(1f, p[2][0], EPS);
        c.sample(1f, p[0], p[1], p[2]);
        assertEquals(2f, p[2][0], EPS);
        c.sample(1.7f, p[0], p[1], p[2]);
        assertEquals(2f, p[2][1], EPS);
    }

    @Test
    void horsDesClesValeurExtreme() {
        AnimationClip c = clip(new Channel(0, Path.TRANSLATION, Interpolation.LINEAR,
                new float[] { 0.5f, 1f }, new float[] { 1, 0, 0, 3, 0, 0 }));
        float[][] p = pose2();
        c.sample(0f, p[0], p[1], p[2]);
        assertEquals(1f, p[0][0], EPS);
        c.sample(5f, p[0], p[1], p[2]);
        assertEquals(3f, p[0][0], EPS);
    }

    @Test
    void slerpAMiCheminDonneLaMoitieDeLAngle() {
        // Identité → 90° autour de Z : à mi-chemin, 45° autour de Z.
        AnimationClip c = clip(new Channel(0, Path.ROTATION, Interpolation.LINEAR,
                new float[] { 0f, 1f }, new float[] { 0, 0, 0, 1, 0, 0, S45, S45 }));
        float[][] p = pose2();
        c.sample(0.5f, p[0], p[1], p[2]);
        float h = (float) Math.sin(Math.PI / 8), w = (float) Math.cos(Math.PI / 8);
        assertArrayEquals(new float[] { 0, 0, h, w }, new float[] { p[1][0], p[1][1], p[1][2], p[1][3] }, EPS);
        // Un lerp normalisé donnerait le même axe mais pas le même angle au quart.
        c.sample(0.25f, p[0], p[1], p[2]);
        assertEquals((float) Math.sin(Math.PI / 16), p[1][2], EPS);
    }

    @Test
    void slerpPrendLePlusCourtChemin() {
        // b = −(90° autour de Z) : même rotation ; sans retournement, on passerait par 270°.
        float[] out = new float[4];
        AnimationClip.slerp(new float[] { 0, 0, 0, 1 }, 0, new float[] { 0, 0, -S45, -S45 }, 0, 0.5f, out, 0);
        float h = (float) Math.sin(Math.PI / 8), w = (float) Math.cos(Math.PI / 8);
        assertArrayEquals(new float[] { 0, 0, h, w }, out, EPS);
        // a et −a : la rotation ne bouge pas.
        AnimationClip.slerp(new float[] { 0, 0, 0, 1 }, 0, new float[] { 0, 0, 0, -1 }, 0, 0.5f, out, 0);
        assertArrayEquals(new float[] { 0, 0, 0, 1 }, out, EPS);
    }

    @Test
    void osSansCanalInchange() {
        AnimationClip c = clip(new Channel(1, Path.TRANSLATION, Interpolation.LINEAR,
                new float[] { 0f, 1f }, new float[] { 0, 0, 0, 1, 1, 1 }));
        float[][] p = pose2();
        p[0][0] = 7f;
        c.sample(0.5f, p[0], p[1], p[2]);
        assertEquals(7f, p[0][0], EPS);
        assertArrayEquals(new float[] { 0, 0, 0, 1, 0, 0, 0, 1 }, p[1], EPS);
    }

    @Test
    void phaseRameneeDansLaBoucle() {
        AnimationClip c = clip(new Channel(0, Path.TRANSLATION, Interpolation.LINEAR,
                new float[] { 0f, 2f }, new float[] { 0, 0, 0, 8, 0, 0 }));
        float[][] p = pose2();
        c.samplePhase(1.25, p[0], p[1], p[2]);
        assertEquals(2f, p[0][0], EPS);
        c.samplePhase(-0.25, p[0], p[1], p[2]);
        assertEquals(6f, p[0][0], EPS);
    }

    @Test
    void canalIncoherentRefuse() {
        assertThrows(IllegalArgumentException.class, () -> new Channel(0, Path.ROTATION, Interpolation.LINEAR,
                new float[] { 0f, 1f }, new float[] { 0, 0, 0, 1, 0, 0 }));
        assertThrows(IllegalArgumentException.class, () -> new Channel(0, Path.TRANSLATION, Interpolation.LINEAR,
                new float[] { 1f, 0f }, new float[] { 0, 0, 0, 1, 1, 1 }));
    }
}
