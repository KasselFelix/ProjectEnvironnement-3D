package loader;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Un clip d'animation glTF ({@code animations[i]}) : des canaux qui animent la
 * translation, la rotation ou l'échelle locale d'os d'un {@link Skeleton}.
 * Interpolations LINEAR (lerp ; slerp au plus court pour les rotations, règle
 * glTF) et STEP ; CUBICSPLINE est refusé à la lecture.
 *
 * <p>{@link #sample} écrit la pose dans des tableaux TRS locaux (3, 4 et 3
 * floats par os) sans rien allouer ; un os sans canal garde la valeur déjà
 * présente (en pratique la pose de repos, cf. {@link Skeleton#copyRestPose}).
 * Hors de l'intervalle des clés, la valeur est celle de la clé extrême.
 */
public final class AnimationClip {

    public enum Path { TRANSLATION, ROTATION, SCALE }

    public enum Interpolation { LINEAR, STEP }

    /** Un canal : les clés d'une propriété d'un os. */
    public static final class Channel {
        public final int joint;
        public final Path path;
        public final Interpolation interpolation;
        /** Instants des clés en secondes, croissants. */
        public final float[] times;
        /** Valeurs à plat : 3 floats par clé (T, S) ou 4 (R, quaternion x y z w). */
        public final float[] values;

        public Channel(int joint, Path path, Interpolation interpolation, float[] times, float[] values) {
            int width = (path == Path.ROTATION) ? 4 : 3;
            if (times.length == 0) throw new IllegalArgumentException("canal sans clé");
            if (values.length != times.length * width)
                throw new IllegalArgumentException(values.length + " valeurs pour " + times.length + " clés de largeur " + width);
            for (int k = 1; k < times.length; k++)
                if (times[k] < times[k - 1]) throw new IllegalArgumentException("instants des clés non croissants");
            this.joint = joint;
            this.path = path;
            this.interpolation = interpolation;
            this.times = times;
            this.values = values;
        }
    }

    public final String name;
    /** Durée en secondes : instant de la dernière clé, tous canaux confondus. */
    public final float duration;
    private final Channel[] channels;

    public AnimationClip(String name, Channel[] channels) {
        this.name = name;
        this.channels = channels.clone();
        float d = 0f;
        for (Channel c : channels) d = Math.max(d, c.times[c.times.length - 1]);
        this.duration = d;
    }

    public int channelCount() { return channels.length; }

    public Channel channel(int i) { return channels[i]; }

    /** Écrit dans {@code t, r, s} la pose du clip à l'instant {@code time} (secondes). */
    public void sample(float time, float[] t, float[] r, float[] s) {
        for (Channel c : channels) {
            float[] dst;
            int width;
            switch (c.path) {
                case TRANSLATION: dst = t; width = 3; break;
                case ROTATION:    dst = r; width = 4; break;
                default:          dst = s; width = 3; break;
            }
            sampleChannel(c, time, dst, c.joint * width, width);
        }
    }

    /**
     * Pose à la phase {@code phase} d'un clip en boucle : phase ramenée dans
     * [0, 1), instant = phase × {@link #duration}.
     */
    public void samplePhase(double phase, float[] t, float[] r, float[] s) {
        double p = phase - Math.floor(phase);
        sample((float) (p * duration), t, r, s);
    }

    private static void sampleChannel(Channel c, float time, float[] dst, int off, int width) {
        float[] ts = c.times, vs = c.values;
        int last = ts.length - 1;
        if (time <= ts[0] || last == 0) { System.arraycopy(vs, 0, dst, off, width); return; }
        if (time >= ts[last]) { System.arraycopy(vs, last * width, dst, off, width); return; }
        // Dernière clé k telle que ts[k] <= time (recherche dichotomique).
        int lo = 0, hi = last;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (ts[mid] <= time) lo = mid; else hi = mid;
        }
        if (c.interpolation == Interpolation.STEP) { System.arraycopy(vs, lo * width, dst, off, width); return; }
        float span = ts[hi] - ts[lo];
        float u = (span > 0f) ? (time - ts[lo]) / span : 0f;
        if (width == 4) {
            slerp(vs, lo * 4, vs, hi * 4, u, dst, off);
        } else {
            for (int k = 0; k < 3; k++) {
                float a = vs[lo * 3 + k];
                dst[off + k] = a + (vs[hi * 3 + k] - a) * u;
            }
        }
    }

    /**
     * Slerp de deux quaternions unitaires (x y z w), par le plus court chemin :
     * si leur produit scalaire est négatif, {@code b} est pris en {@code -b}
     * (même rotation). Presque alignés : lerp normalisé. {@code out} peut
     * recouvrir {@code a} ou {@code b}.
     */
    public static void slerp(float[] a, int ao, float[] b, int bo, float u, float[] out, int oo) {
        float ax = a[ao], ay = a[ao + 1], az = a[ao + 2], aw = a[ao + 3];
        float bx = b[bo], by = b[bo + 1], bz = b[bo + 2], bw = b[bo + 3];
        float dot = ax * bx + ay * by + az * bz + aw * bw;
        if (dot < 0f) { dot = -dot; bx = -bx; by = -by; bz = -bz; bw = -bw; }
        float wa, wb;
        if (dot > 0.9995f) {
            wa = 1f - u;
            wb = u;
        } else {
            double theta = Math.acos(dot);
            double sin = Math.sin(theta);
            wa = (float) (Math.sin((1 - u) * theta) / sin);
            wb = (float) (Math.sin(u * theta) / sin);
        }
        float x = wa * ax + wb * bx, y = wa * ay + wb * by, z = wa * az + wb * bz, w = wa * aw + wb * bw;
        float len = (float) Math.sqrt(x * x + y * y + z * z + w * w);
        if (len > 0f) { x /= len; y /= len; z /= len; w /= len; }
        out[oo] = x; out[oo + 1] = y; out[oo + 2] = z; out[oo + 3] = w;
    }

    // === Construction depuis le JSON glTF ===

    @SuppressWarnings("unchecked")
    static AnimationClip fromGltf(Map<String, Object> anim, int index, Skeleton skeleton, GLBData.Accessors acc)
            throws IOException {
        Object nm = anim.get("name");
        String name = (nm != null) ? nm.toString() : ("animation" + index);
        List<Object> samplers = (List<Object>) anim.get("samplers");
        List<Object> chans = (List<Object>) anim.get("channels");
        Channel[] out = new Channel[chans.size()];
        for (int i = 0; i < out.length; i++) {
            Map<String, Object> ch = (Map<String, Object>) chans.get(i);
            Map<String, Object> target = (Map<String, Object>) ch.get("target");
            Map<String, Object> sampler = (Map<String, Object>) samplers.get(GLBData.intOf(ch, "sampler"));
            String where = "clip « " + name + " », canal " + i;

            Object interpName = sampler.get("interpolation");
            String in = (interpName != null) ? interpName.toString() : "LINEAR";
            Interpolation interp;
            if ("LINEAR".equals(in)) interp = Interpolation.LINEAR;
            else if ("STEP".equals(in)) interp = Interpolation.STEP;
            else if ("CUBICSPLINE".equals(in))
                throw new IOException("GLB: " + where + " en CUBICSPLINE, non géré : réexporter en LINEAR (échantillonné)");
            else throw new IOException("GLB: " + where + " : interpolation inconnue " + in);

            String p = (String) target.get("path");
            Path path;
            if ("translation".equals(p)) path = Path.TRANSLATION;
            else if ("rotation".equals(p)) path = Path.ROTATION;
            else if ("scale".equals(p)) path = Path.SCALE;
            else throw new IOException("GLB: " + where + " anime « " + p + " » (morph targets non gérés)");

            if (!target.containsKey("node")) throw new IOException("GLB: " + where + " sans nœud cible");
            int node = GLBData.intOf(target, "node");
            int joint = skeleton.jointOfNode(node);
            if (joint < 0) throw new IOException("GLB: " + where + " anime le nœud " + node + ", hors du squelette");

            float[] times = acc.floats(GLBData.intOf(sampler, "input"), 1);
            float[] values = acc.floats(GLBData.intOf(sampler, "output"), path == Path.ROTATION ? 4 : 3);
            try {
                out[i] = new Channel(joint, path, interp, times, values);
            } catch (IllegalArgumentException ex) {
                throw new IOException("GLB: " + where + " : " + ex.getMessage());
            }
        }
        return new AnimationClip(name, out);
    }
}
