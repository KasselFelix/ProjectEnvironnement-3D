package loader;

/**
 * Pose d'un {@link Skeleton} en TRS locaux : translation (3 floats par os),
 * rotation en quaternion x y z w (4) et échelle (3), sans OpenGL.
 *
 * <p>Les poses se mélangent en TRS local (lerp des translations et échelles,
 * slerp au plus court des rotations), jamais en matrices : un mélange de
 * matrices cisaille le mesh. Aucune méthode n'alloue après la construction.
 */
public final class Pose {

    public final Skeleton skeleton;
    public final float[] t, r, s;

    /** Pose de repos du squelette. */
    public Pose(Skeleton skeleton) {
        this.skeleton = skeleton;
        int n = skeleton.jointCount();
        t = new float[n * 3];
        r = new float[n * 4];
        s = new float[n * 3];
        setRest();
    }

    public void setRest() {
        skeleton.copyRestPose(t, r, s);
    }

    /** Pose du clip en boucle à la phase {@code phase} ; un os sans canal reste au repos. */
    public void sample(AnimationClip clip, double phase) {
        setRest();
        clip.samplePhase(phase, t, r, s);
    }

    public void copyFrom(Pose o) {
        System.arraycopy(o.t, 0, t, 0, t.length);
        System.arraycopy(o.r, 0, r, 0, r.length);
        System.arraycopy(o.s, 0, s, 0, s.length);
    }

    /**
     * Mélange {@code a} (poids {@code 1 - w}) et {@code b} (poids {@code w}) dans
     * cette pose. {@code w} est borné à [0, 1] ; cette pose peut être {@code a} ou {@code b}.
     */
    public void blend(Pose a, Pose b, float w) {
        if (w <= 0f) { if (a != this) copyFrom(a); return; }
        if (w >= 1f) { if (b != this) copyFrom(b); return; }
        for (int k = 0; k < t.length; k++) t[k] = a.t[k] + (b.t[k] - a.t[k]) * w;
        for (int k = 0; k < s.length; k++) s[k] = a.s[k] + (b.s[k] - a.s[k]) * w;
        for (int j = 0; j < r.length; j += 4) AnimationClip.slerp(a.r, j, b.r, j, w, r, j);
    }

    /**
     * Matrices de skin de cette pose (global × inverseBind, 16 floats par os, en
     * colonnes) ; {@code globals} sert de tampon (16 floats par os).
     */
    public void skinMatrices(float[] globals, float[] out) {
        skeleton.globalMatrices(t, r, s, globals);
        skeleton.skinMatrices(globals, out);
    }
}
