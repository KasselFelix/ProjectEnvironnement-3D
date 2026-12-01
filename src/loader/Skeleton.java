package loader;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Squelette d'un mesh skinné ({@code skins[0]} d'un glTF), sans OpenGL.
 *
 * <p>Les os sont indexés comme dans {@code skin.joints} (c'est l'index que porte
 * {@code JOINTS_0}). Chaque os a une pose de repos en TRS local (translation,
 * quaternion x y z w, échelle) et sa matrice {@code inverseBind}. Règle glTF :
 * la matrice globale d'un os est le produit de ses ancêtres, y compris les
 * nœuds qui ne sont pas des os (l'armature) ; le nœud du mesh est ignoré. Ici,
 * {@link #parent(int)} est l'os ancêtre le plus proche et les nœuds non-os
 * entre les deux sont figés dans une matrice de base par os (ils ne sont pas
 * animés : un canal hors du squelette est refusé par {@link AnimationClip}).
 *
 * <p>Matrices 4×4 à plat, en colonnes (convention OpenGL et glTF :
 * {@code m[col*4 + row]}), 16 floats par os. Les calculs n'allouent rien mais
 * partagent deux tampons : un squelette sert un seul thread (celui du rendu).
 */
public final class Skeleton {

    private final String[] names;
    private final int[] parent;
    /** Os triés parents d'abord : l'ordre de calcul des matrices globales. */
    private final int[] order;
    private final float[] restT, restR, restS;
    private final float[] inverseBind;
    /** Produit des nœuds non-os entre l'os et son os parent (ou la racine) ; null si identité partout. */
    private final float[] base;
    /** Os de chaque nœud glTF, -1 si le nœud n'est pas un os. */
    private final int[] jointOfNode;

    private final float[] tmpA = new float[16], tmpB = new float[16];

    private Skeleton(String[] names, int[] parent, int[] order, float[] restT, float[] restR, float[] restS,
            float[] inverseBind, float[] base, int[] jointOfNode) {
        this.names = names;
        this.parent = parent;
        this.order = order;
        this.restT = restT;
        this.restR = restR;
        this.restS = restS;
        this.inverseBind = inverseBind;
        this.base = base;
        this.jointOfNode = jointOfNode;
    }

    public int jointCount() { return names.length; }

    public String name(int joint) { return names[joint]; }

    /** Os parent, -1 pour une racine du squelette. */
    public int parent(int joint) { return parent[joint]; }

    /** Index de l'os de ce nom, -1 si absent. */
    public int indexOf(String name) {
        for (int j = 0; j < names.length; j++) if (names[j].equals(name)) return j;
        return -1;
    }

    /** Os du nœud glTF, -1 s'il n'en est pas un. */
    int jointOfNode(int node) {
        return (node >= 0 && node < jointOfNode.length) ? jointOfNode[node] : -1;
    }

    /** Copie la pose de repos (TRS locaux : 3, 4 et 3 floats par os). */
    public void copyRestPose(float[] t, float[] r, float[] s) {
        System.arraycopy(restT, 0, t, 0, restT.length);
        System.arraycopy(restR, 0, r, 0, restR.length);
        System.arraycopy(restS, 0, s, 0, restS.length);
    }

    /** Tableaux neufs à la taille du squelette : {t, r, s}, remplis de la pose de repos. */
    public float[][] newRestPose() {
        float[][] p = { new float[restT.length], new float[restR.length], new float[restS.length] };
        copyRestPose(p[0], p[1], p[2]);
        return p;
    }

    /**
     * Matrices globales (espace du modèle) de la pose locale {@code t, r, s} :
     * global = global(parent) × base × local, parents d'abord.
     * @param out 16 floats par os
     */
    public void globalMatrices(float[] t, float[] r, float[] s, float[] out) {
        for (int j : order) {
            int o = j * 16;
            composeTRS(t, j * 3, r, j * 4, s, j * 3, tmpA, 0);
            float[] local = tmpA;
            if (base != null) {
                multiply(base, o, tmpA, 0, tmpB, 0);
                local = tmpB;
            }
            int p = parent[j];
            if (p < 0) System.arraycopy(local, 0, out, o, 16);
            else multiply(out, p * 16, local, 0, out, o);
        }
    }

    /**
     * Matrices de skin : global × inverseBind. À la pose de repos, elles valent
     * l'identité (le mesh du buffer est déjà dans la pose de liaison).
     * @param globals sortie de {@link #globalMatrices}
     * @param out 16 floats par os (peut être distinct de {@code globals} seulement)
     */
    public void skinMatrices(float[] globals, float[] out) {
        for (int j = 0; j < names.length; j++)
            multiply(globals, j * 16, inverseBind, j * 16, out, j * 16);
    }

    // === Construction depuis le JSON glTF ===

    @SuppressWarnings("unchecked")
    static Skeleton fromGltf(List<Object> nodes, Map<String, Object> skin, GLBData.Accessors acc) throws IOException {
        List<Object> jointList = (List<Object>) skin.get("joints");
        int n = jointList.size();
        int[] jointNodes = new int[n];
        int[] jointOfNode = new int[nodes.size()];
        Arrays.fill(jointOfNode, -1);
        for (int j = 0; j < n; j++) {
            jointNodes[j] = ((Number) jointList.get(j)).intValue();
            if (jointOfNode[jointNodes[j]] >= 0)
                throw new IOException("GLB: le nœud " + jointNodes[j] + " figure deux fois dans skin.joints");
            jointOfNode[jointNodes[j]] = j;
        }

        int[] parentNode = new int[nodes.size()];
        Arrays.fill(parentNode, -1);
        for (int i = 0; i < nodes.size(); i++) {
            Map<String, Object> node = (Map<String, Object>) nodes.get(i);
            List<Object> children = GLBData.listOf(node, "children");
            if (children != null) for (Object c : children) parentNode[((Number) c).intValue()] = i;
        }

        String[] names = new String[n];
        int[] parent = new int[n];
        float[] restT = new float[n * 3], restR = new float[n * 4], restS = new float[n * 3];
        float[] base = new float[n * 16];
        boolean anyBase = false;
        float[] nodeM = new float[16], acc16 = new float[16], tmp = new float[16];
        for (int j = 0; j < n; j++) {
            Map<String, Object> node = (Map<String, Object>) nodes.get(jointNodes[j]);
            Object nm = node.get("name");
            names[j] = (nm != null) ? nm.toString() : ("joint" + j);
            if (node.containsKey("matrix"))
                throw new IOException("GLB: l'os " + names[j] + " porte une matrice ; TRS attendu (os animables)");
            readTRS(node, restT, j * 3, restR, j * 4, restS, j * 3);

            // Remonte jusqu'à l'os ancêtre le plus proche en cumulant les nœuds non-os.
            identity(acc16, 0);
            int p = parentNode[jointNodes[j]];
            while (p >= 0 && jointOfNode[p] < 0) {
                nodeMatrix((Map<String, Object>) nodes.get(p), nodeM);
                multiply(nodeM, 0, acc16, 0, tmp, 0);   // ancêtre × (déjà cumulé)
                System.arraycopy(tmp, 0, acc16, 0, 16);
                p = parentNode[p];
            }
            parent[j] = (p >= 0) ? jointOfNode[p] : -1;
            System.arraycopy(acc16, 0, base, j * 16, 16);
            if (!isIdentity(acc16)) anyBase = true;
        }

        // Ordre parents d'abord : par profondeur dans le squelette.
        int[] depth = new int[n];
        for (int j = 0; j < n; j++) {
            int d = 0;
            for (int p = parent[j]; p >= 0; p = parent[p]) {
                if (++d > n) throw new IOException("GLB: cycle dans la hiérarchie des os");
            }
            depth[j] = d;
        }
        Integer[] boxed = new Integer[n];
        for (int j = 0; j < n; j++) boxed[j] = j;
        Arrays.sort(boxed, (a, b) -> Integer.compare(depth[a], depth[b]));
        int[] order = new int[n];
        for (int j = 0; j < n; j++) order[j] = boxed[j];

        float[] inverseBind = new float[n * 16];
        if (skin.containsKey("inverseBindMatrices")) {
            float[] ib = acc.floats(GLBData.intOf(skin, "inverseBindMatrices"), 16);
            if (ib.length != n * 16)
                throw new IOException("GLB: " + ib.length / 16 + " inverseBindMatrices pour " + n + " os");
            inverseBind = ib;
        } else {
            for (int j = 0; j < n; j++) identity(inverseBind, j * 16);
        }
        return new Skeleton(names, parent, order, restT, restR, restS, inverseBind, anyBase ? base : null, jointOfNode);
    }

    @SuppressWarnings("unchecked")
    private static void readTRS(Map<String, Object> node, float[] t, int to, float[] r, int ro, float[] s, int so) {
        t[to] = t[to + 1] = t[to + 2] = 0f;
        r[ro] = r[ro + 1] = r[ro + 2] = 0f; r[ro + 3] = 1f;
        s[so] = s[so + 1] = s[so + 2] = 1f;
        List<Object> v;
        if ((v = (List<Object>) node.get("translation")) != null) for (int k = 0; k < 3; k++) t[to + k] = ((Number) v.get(k)).floatValue();
        if ((v = (List<Object>) node.get("rotation")) != null)    for (int k = 0; k < 4; k++) r[ro + k] = ((Number) v.get(k)).floatValue();
        if ((v = (List<Object>) node.get("scale")) != null)       for (int k = 0; k < 3; k++) s[so + k] = ((Number) v.get(k)).floatValue();
    }

    /** Matrice locale d'un nœud quelconque : {@code matrix} si présente, sinon TRS. */
    @SuppressWarnings("unchecked")
    private static void nodeMatrix(Map<String, Object> node, float[] out) {
        List<Object> m = (List<Object>) node.get("matrix");
        if (m != null) {
            for (int k = 0; k < 16; k++) out[k] = ((Number) m.get(k)).floatValue();
            return;
        }
        float[] t = new float[3], r = new float[4], s = new float[3];
        readTRS(node, t, 0, r, 0, s, 0);
        composeTRS(t, 0, r, 0, s, 0, out, 0);
    }

    // === Matrices 4×4 en colonnes ===

    /** out = T × R × S (quaternion x y z w supposé unitaire). */
    public static void composeTRS(float[] t, int to, float[] q, int qo, float[] s, int so, float[] out, int oo) {
        float x = q[qo], y = q[qo + 1], z = q[qo + 2], w = q[qo + 3];
        float xx = x * x, yy = y * y, zz = z * z;
        float xy = x * y, xz = x * z, yz = y * z, wx = w * x, wy = w * y, wz = w * z;
        float sx = s[so], sy = s[so + 1], sz = s[so + 2];
        out[oo]      = (1f - 2f * (yy + zz)) * sx;
        out[oo + 1]  = 2f * (xy + wz) * sx;
        out[oo + 2]  = 2f * (xz - wy) * sx;
        out[oo + 3]  = 0f;
        out[oo + 4]  = 2f * (xy - wz) * sy;
        out[oo + 5]  = (1f - 2f * (xx + zz)) * sy;
        out[oo + 6]  = 2f * (yz + wx) * sy;
        out[oo + 7]  = 0f;
        out[oo + 8]  = 2f * (xz + wy) * sz;
        out[oo + 9]  = 2f * (yz - wx) * sz;
        out[oo + 10] = (1f - 2f * (xx + yy)) * sz;
        out[oo + 11] = 0f;
        out[oo + 12] = t[to];
        out[oo + 13] = t[to + 1];
        out[oo + 14] = t[to + 2];
        out[oo + 15] = 1f;
    }

    /** out = a × b. {@code out} peut recouvrir {@code a} ou {@code b} : le produit passe par des locales. */
    public static void multiply(float[] a, int ao, float[] b, int bo, float[] out, int oo) {
        float a00 = a[ao], a10 = a[ao + 1], a20 = a[ao + 2], a30 = a[ao + 3];
        float a01 = a[ao + 4], a11 = a[ao + 5], a21 = a[ao + 6], a31 = a[ao + 7];
        float a02 = a[ao + 8], a12 = a[ao + 9], a22 = a[ao + 10], a32 = a[ao + 11];
        float a03 = a[ao + 12], a13 = a[ao + 13], a23 = a[ao + 14], a33 = a[ao + 15];
        for (int c = 0; c < 4; c++) {
            float b0 = b[bo + c * 4], b1 = b[bo + c * 4 + 1], b2 = b[bo + c * 4 + 2], b3 = b[bo + c * 4 + 3];
            out[oo + c * 4]     = a00 * b0 + a01 * b1 + a02 * b2 + a03 * b3;
            out[oo + c * 4 + 1] = a10 * b0 + a11 * b1 + a12 * b2 + a13 * b3;
            out[oo + c * 4 + 2] = a20 * b0 + a21 * b1 + a22 * b2 + a23 * b3;
            out[oo + c * 4 + 3] = a30 * b0 + a31 * b1 + a32 * b2 + a33 * b3;
        }
    }

    public static void identity(float[] m, int o) {
        Arrays.fill(m, o, o + 16, 0f);
        m[o] = m[o + 5] = m[o + 10] = m[o + 15] = 1f;
    }

    private static boolean isIdentity(float[] m) {
        for (int k = 0; k < 16; k++) {
            float e = (k % 5 == 0) ? 1f : 0f;
            if (Math.abs(m[k] - e) > 1e-7f) return false;
        }
        return true;
    }
}
