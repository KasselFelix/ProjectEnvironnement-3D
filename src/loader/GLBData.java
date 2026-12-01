package loader;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Lecture d'un glTF binaire (.glb), séparée du dessin : aucune dépendance à
 * OpenGL, donc testable sans contexte GL. {@link GLBModel} en tire ses display
 * lists ; le skinning (lot 5 du chantier squelette et allures) en lira le
 * squelette et les clips.
 *
 * <p>Couvre : {@code meshes[0]} et toutes ses primitives (positions, normales,
 * UV, index U8/U16/U32, {@code baseColorFactor}, PNG de la
 * {@code baseColorTexture}), {@code JOINTS_0} (u8/u16) et {@code WEIGHTS_0}
 * (float ou entier normalisé), {@code skins[0]} ({@link Skeleton}) et les
 * {@code animations} ({@link AnimationClip}, LINEAR et STEP ; CUBICSPLINE refusé
 * avec un message clair, comme les morph targets d'un mesh skinné ; ceux d'un mesh
 * statique sont ignorés). Primitives sans index lues dans l'ordre des sommets ;
 * entiers non normalisés (KHR_mesh_quantization) lus tels quels, sauf les poids.
 * Les transformations des nœuds ne
 * servent qu'au squelette : le nœud du mesh est ignoré (règle glTF d'un mesh
 * skinné), et un mesh sans skin est lu tel quel, comme avant.
 */
public final class GLBData {

    /** Une primitive de {@code meshes[0]} (un matériau). Tableaux à plat. */
    public static final class Primitive {
        public float[] positions;   // x0,y0,z0, x1,...
        public float[] normals;     // null si absentes
        public float[] uvs;         // null si absentes
        public int[]   indices;
        public final float[] baseColor = { 1f, 1f, 1f, 1f };
        /** PNG (ou autre image) de la baseColorTexture, null si couleur plate. */
        public byte[]  textureImage;
        /** 4 os par sommet (index dans {@link Skeleton}), null sans skin. */
        public int[]   joints;
        /** 4 poids par sommet, alignés sur {@link #joints}, null sans skin. */
        public float[] weights;

        public int vertexCount() { return positions.length / 3; }
    }

    public final List<Primitive> primitives;
    /** Squelette de {@code skins[0]}, null si le mesh n'est pas skinné. */
    public final Skeleton skeleton;
    /** Clips d'animation, dans l'ordre du fichier ; vide sans animation. */
    public final List<AnimationClip> clips;

    private GLBData(List<Primitive> primitives, Skeleton skeleton, List<AnimationClip> clips) {
        this.primitives = Collections.unmodifiableList(primitives);
        this.skeleton = skeleton;
        this.clips = Collections.unmodifiableList(clips);
    }

    /** Clip nommé, ou null. */
    public AnimationClip clip(String name) {
        for (AnimationClip c : clips) if (c.name.equals(name)) return c;
        return null;
    }

    public static GLBData read(String path) throws IOException {
        File f = new File(path);
        byte[] out = new byte[(int) f.length()];
        try (FileInputStream in = new FileInputStream(f)) {
            int off = 0, n;
            while (off < out.length && (n = in.read(out, off, out.length - off)) > 0) off += n;
        }
        try {
            return read(out);
        } catch (IOException | RuntimeException ex) {
            throw new IOException(path + " : " + ex.getMessage(), ex);
        }
    }

    @SuppressWarnings("unchecked")
    public static GLBData read(byte[] raw) throws IOException {
        ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int magic = buf.getInt();
        if (magic != 0x46546C67) throw new IOException("GLB: magic invalide (0x" + Integer.toHexString(magic) + ")");
        buf.getInt(); // version
        buf.getInt(); // totalLen

        int jsonLen = buf.getInt();
        int jsonType = buf.getInt();
        if (jsonType != 0x4E4F534A) throw new IOException("GLB: chunk 0 != JSON");
        byte[] jsonBytes = new byte[jsonLen];
        buf.get(jsonBytes);

        int binLen = buf.getInt();
        int binType = buf.getInt();
        if (binType != 0x004E4942) throw new IOException("GLB: chunk 1 != BIN");
        // Les byteOffset glTF sont relatifs à la BIN chunk : on la copie dans un
        // tableau dédié pour indexer à partir de 0.
        byte[] bin = new byte[binLen];
        System.arraycopy(raw, buf.position(), bin, 0, binLen);

        Map<String, Object> root = (Map<String, Object>) MiniJson.parse(new String(jsonBytes, StandardCharsets.UTF_8));
        Accessors acc = new Accessors(listOf(root, "accessors"), listOf(root, "bufferViews"), bin);

        List<Object> meshes    = listOf(root, "meshes");
        List<Object> materials = listOf(root, "materials");
        List<Object> textures  = listOf(root, "textures");
        List<Object> images    = listOf(root, "images");

        Map<String, Object> mesh = (Map<String, Object>) meshes.get(0);
        List<Object> primitives = (List<Object>) mesh.get("primitives");

        List<Primitive> prims = new ArrayList<>();
        boolean skinned = false;
        for (Object po : primitives) {
            Map<String, Object> prim = (Map<String, Object>) po;
            Map<String, Object> attrs = (Map<String, Object>) prim.get("attributes");
            // Morph targets : ignorés sur un mesh statique (géométrie de base dessinée,
            // comme l'ancien loader) ; refusés sur un mesh skinné, dont les clips
            // pourraient les animer sans que le jeu sache les jouer.
            if (prim.containsKey("targets") && attrs.containsKey("JOINTS_0"))
                throw new IOException("GLB: morph targets sur un mesh skinné non gérés");

            Primitive p = new Primitive();
            p.positions = acc.floats(intOf(attrs, "POSITION"), 3);
            p.normals   = attrs.containsKey("NORMAL")     ? acc.floats(intOf(attrs, "NORMAL"), 3)     : null;
            p.uvs       = attrs.containsKey("TEXCOORD_0") ? acc.floats(intOf(attrs, "TEXCOORD_0"), 2) : null;
            // Sans index (permis par glTF) : sommets pris dans l'ordre, trois par triangle.
            p.indices   = prim.containsKey("indices") ? acc.indices(intOf(prim, "indices"))
                                                      : sequence(p.positions.length / 3);
            if (attrs.containsKey("JOINTS_1") || attrs.containsKey("WEIGHTS_1"))
                throw new IOException("GLB: plus de 4 influences par sommet (JOINTS_1) non géré");
            if (attrs.containsKey("JOINTS_0") != attrs.containsKey("WEIGHTS_0"))
                throw new IOException("GLB: JOINTS_0 sans WEIGHTS_0 (ou l'inverse)");
            if (attrs.containsKey("JOINTS_0")) {
                p.joints  = acc.ints(intOf(attrs, "JOINTS_0"), 4);
                int wAcc = intOf(attrs, "WEIGHTS_0");
                if (!acc.floatOrNormalized(wAcc))
                    throw new IOException("GLB: WEIGHTS_0 en entiers non normalisés (interdit par glTF)");
                p.weights = acc.floats(wAcc, 4);
                skinned = true;
            }

            // Matériau : baseColorTexture (prioritaire au rendu) et baseColorFactor.
            int matIdx = prim.containsKey("material") ? intOf(prim, "material") : -1;
            if (matIdx >= 0 && materials != null) {
                Map<String, Object> mat = (Map<String, Object>) materials.get(matIdx);
                Map<String, Object> pbr = (Map<String, Object>) mat.get("pbrMetallicRoughness");
                if (pbr != null) {
                    if (pbr.containsKey("baseColorFactor")) {
                        List<Object> bc = (List<Object>) pbr.get("baseColorFactor");
                        for (int k = 0; k < 4 && k < bc.size(); k++)
                            p.baseColor[k] = ((Number) bc.get(k)).floatValue();
                    }
                    if (pbr.containsKey("baseColorTexture"))
                        p.textureImage = imageBytes(pbr, textures, images, acc);
                }
            }
            prims.add(p);
        }

        Skeleton skeleton = null;
        List<AnimationClip> clips = new ArrayList<>();
        List<Object> skins = listOf(root, "skins");
        if (skinned) {
            if (skins == null || skins.isEmpty())
                throw new IOException("GLB: JOINTS_0 présent mais aucun skin");
            List<Object> nodes = listOf(root, "nodes");
            skeleton = Skeleton.fromGltf(nodes, (Map<String, Object>) skins.get(0), acc);
            for (Primitive p : prims) {
                if (p.joints == null) continue;   // primitive sans skin : dessinée au repos
                for (int j : p.joints)
                    if (j < 0 || j >= skeleton.jointCount())
                        throw new IOException("GLB: JOINTS_0 désigne l'os " + j + " sur " + skeleton.jointCount());
            }
            List<Object> anims = listOf(root, "animations");
            if (anims != null) {
                for (int i = 0; i < anims.size(); i++)
                    clips.add(AnimationClip.fromGltf((Map<String, Object>) anims.get(i), i, skeleton, acc));
            }
        }
        return new GLBData(prims, skeleton, clips);
    }

    /** Octets de l'image d'une baseColorTexture (image embarquée dans un bufferView), null si introuvable. */
    @SuppressWarnings("unchecked")
    private static byte[] imageBytes(Map<String, Object> pbr, List<Object> textures, List<Object> images, Accessors acc) {
        try {
            Map<String, Object> btex = (Map<String, Object>) pbr.get("baseColorTexture");
            Map<String, Object> tex = (Map<String, Object>) textures.get(intOf(btex, "index"));
            Map<String, Object> img = (Map<String, Object>) images.get(intOf(tex, "source"));
            return acc.bufferView(intOf(img, "bufferView"));
        } catch (RuntimeException ex) {
            System.out.println("[GLBData] texture illisible : " + ex.getMessage());
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    /** Index 0, 1, …, n − 1 (primitive sans index). */
    static int[] sequence(int n) {
        int[] out = new int[n];
        for (int i = 0; i < n; i++) out[i] = i;
        return out;
    }

    static List<Object> listOf(Map<String, Object> root, String key) {
        Object v = root.get(key);
        return (v == null) ? null : (List<Object>) v;
    }

    static int intOf(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).intValue();
    }

    /** Lecture des accessors glTF (types, normalisation, byteStride). */
    static final class Accessors {
        private final List<Object> accessors, bufferViews;
        private final byte[] bin;

        Accessors(List<Object> accessors, List<Object> bufferViews, byte[] bin) {
            this.accessors = accessors;
            this.bufferViews = bufferViews;
            this.bin = bin;
        }

        @SuppressWarnings("unchecked")
        private Map<String, Object> acc(int i) { return (Map<String, Object>) accessors.get(i); }

        /** Vrai si l'accessor est en float, ou en entiers normalisés. */
        boolean floatOrNormalized(int accIdx) {
            return componentType(accIdx) == 5126 || Boolean.TRUE.equals(acc(accIdx).get("normalized"));
        }

        @SuppressWarnings("unchecked")
        private Map<String, Object> view(int i) { return (Map<String, Object>) bufferViews.get(i); }

        int count(int accIdx) { return intOf(acc(accIdx), "count"); }

        int componentType(int accIdx) { return intOf(acc(accIdx), "componentType"); }

        static int componentCount(String type) {
            switch (type) {
                case "SCALAR": return 1;
                case "VEC2": return 2;
                case "VEC3": return 3;
                case "VEC4": return 4;
                case "MAT4": return 16;
                default: throw new IllegalStateException("GLB: type d'accessor non géré : " + type);
            }
        }

        static int componentSize(int componentType) {
            switch (componentType) {
                case 5120: case 5121: return 1;
                case 5122: case 5123: return 2;
                case 5125: case 5126: return 4;
                default: throw new IllegalStateException("GLB: componentType non géré : " + componentType);
            }
        }

        /** Octets bruts d'un bufferView (image embarquée). */
        byte[] bufferView(int viewIdx) {
            Map<String, Object> bv = view(viewIdx);
            int off = bv.containsKey("byteOffset") ? intOf(bv, "byteOffset") : 0;
            byte[] out = new byte[intOf(bv, "byteLength")];
            System.arraycopy(bin, off, out, 0, out.length);
            return out;
        }

        /** Vérifie le nombre de composantes attendu (0 = n'importe lequel) et le rend. */
        private int components(int accIdx, int expected) {
            int n = componentCount((String) acc(accIdx).get("type"));
            if (expected > 0 && n != expected)
                throw new IllegalStateException("GLB: accessor " + accIdx + " a " + n + " composantes, " + expected + " attendues");
            return n;
        }

        /** Valeurs en float, entiers normalisés convertis selon la règle glTF. */
        float[] floats(int accIdx, int expectedComponents) {
            Map<String, Object> a = acc(accIdx);
            int n = components(accIdx, expectedComponents);
            int count = count(accIdx), ct = componentType(accIdx);
            boolean normalized = Boolean.TRUE.equals(a.get("normalized"));
            // Entier non normalisé (KHR_mesh_quantization) : la valeur entière, telle quelle.
            float[] out = new float[count * n];
            ByteBuffer v = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN);
            int base = base(accIdx), stride = stride(accIdx, n * componentSize(ct)), cs = componentSize(ct);
            for (int i = 0; i < count; i++) {
                int p = base + i * stride;
                for (int c = 0; c < n; c++, p += cs) {
                    float f;
                    switch (ct) {
                        case 5126: f = v.getFloat(p); break;
                        case 5121: f = normalized ? (bin[p] & 0xFF) / 255f : (bin[p] & 0xFF); break;
                        case 5123: f = normalized ? (v.getShort(p) & 0xFFFF) / 65535f : (v.getShort(p) & 0xFFFF); break;
                        case 5120: f = normalized ? Math.max(bin[p] / 127f, -1f) : bin[p]; break;
                        case 5122: f = normalized ? Math.max(v.getShort(p) / 32767f, -1f) : v.getShort(p); break;
                        default: throw new IllegalStateException("GLB: componentType " + ct + " non normalisable");
                    }
                    out[i * n + c] = f;
                }
            }
            return out;
        }

        /** Entiers non signés (u8, u16, u32), pour JOINTS_0. */
        int[] ints(int accIdx, int expectedComponents) {
            int n = components(accIdx, expectedComponents);
            int count = count(accIdx), ct = componentType(accIdx);
            if (ct != 5121 && ct != 5123 && ct != 5125)
                throw new IllegalStateException("GLB: accessor " + accIdx + " : entiers non signés attendus, componentType " + ct);
            int[] out = new int[count * n];
            ByteBuffer v = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN);
            int cs = componentSize(ct), base = base(accIdx), stride = stride(accIdx, n * cs);
            for (int i = 0; i < count; i++) {
                int p = base + i * stride;
                for (int c = 0; c < n; c++, p += cs) {
                    out[i * n + c] = (ct == 5121) ? (bin[p] & 0xFF) : (ct == 5123) ? (v.getShort(p) & 0xFFFF) : v.getInt(p);
                }
            }
            return out;
        }

        /** Index de triangles UNSIGNED_BYTE/SHORT/INT → int[]. */
        int[] indices(int accIdx) {
            int ct = componentType(accIdx);
            if (ct != 5121 && ct != 5123 && ct != 5125)
                throw new IllegalStateException("GLB: componentType d'indices non géré: " + ct);
            return ints(accIdx, 1);
        }

        /** Offset absolu dans la BIN chunk. */
        private int base(int accIdx) {
            Map<String, Object> a = acc(accIdx);
            Map<String, Object> bv = view(intOf(a, "bufferView"));
            int accOffset = a.containsKey("byteOffset") ? intOf(a, "byteOffset") : 0;
            int bvOffset = bv.containsKey("byteOffset") ? intOf(bv, "byteOffset") : 0;
            return bvOffset + accOffset;
        }

        private int stride(int accIdx, int packed) {
            Map<String, Object> bv = view(intOf(acc(accIdx), "bufferView"));
            return bv.containsKey("byteStride") ? intOf(bv, "byteStride") : packed;
        }
    }
}
