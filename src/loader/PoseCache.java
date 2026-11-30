package loader;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Plan du cache de poses d'un modèle skinné, sans OpenGL : pour chaque clip
 * retenu, {@code n} phases fixes {@code k / n} (k = 0 … n − 1) cuites une fois au
 * chargement ({@link GLBModel#bakePoseCache}, une display list par phase). Une
 * frame qui joue un clip seul, sans fondu, rejoue la phase cuite la plus proche
 * ({@link #frameIndex}) au lieu de skinner ; pendant un fondu, la pose est
 * skinnée directement.
 *
 * <p>Écart à la pose exacte : au plus une demi-phase ({@code 1 / 2n} de cycle). Les
 * clips bouclent : la phase 1 est la phase 0.
 */
public final class PoseCache {

    private final AnimationClip[] clips;
    private final int[] phases;

    /**
     * @param all            clips du modèle
     * @param phasesByClip   nombre de phases par nom de clip ; un nom absent du modèle
     *                       est ignoré, un nombre inférieur à 1 aussi
     */
    public PoseCache(List<AnimationClip> all, Map<String, Integer> phasesByClip) {
        List<AnimationClip> cs = new ArrayList<AnimationClip>();
        List<Integer> ns = new ArrayList<Integer>();
        for (Map.Entry<String, Integer> e : phasesByClip.entrySet()) {
            if (e.getValue() == null || e.getValue() < 1) continue;
            for (AnimationClip c : all) {
                if (c.name.equals(e.getKey()) && c.duration > 0f) { cs.add(c); ns.add(e.getValue()); break; }
            }
        }
        clips = cs.toArray(new AnimationClip[0]);
        phases = new int[ns.size()];
        for (int i = 0; i < phases.length; i++) phases[i] = ns.get(i);
    }

    /** Nombre de clips cuits. */
    public int clipCount() { return clips.length; }
    public AnimationClip clip(int i) { return clips[i]; }
    public int phases(int i) { return phases[i]; }

    /** Nombre total de poses cuites (tous clips). */
    public int poseCount() {
        int n = 0;
        for (int p : phases) n += p;
        return n;
    }

    /** Indice du clip dans le cache (comparaison par identité), −1 s'il n'est pas cuit. */
    public int indexOf(AnimationClip clip) {
        if (clip == null) return -1;
        for (int i = 0; i < clips.length; i++) if (clips[i] == clip) return i;
        return -1;
    }

    /** Phase cuite la plus proche de {@code phase} (bouclée), dans [0, n). */
    public static int frameIndex(double phase, int n) {
        double p = phase - Math.floor(phase);
        int k = (int) Math.round(p * n);
        return (k >= n || k < 0) ? 0 : k;
    }

    /** Phase de la pose cuite {@code k} sur {@code n}. */
    public static double framePhase(int k, int n) {
        return (double) k / n;
    }

    /** Pose cuite {@code k} du clip {@code i}, écrite dans {@code out}. */
    public void pose(int i, int k, Pose out) {
        out.sample(clips[i], framePhase(k, phases[i]));
    }
}
