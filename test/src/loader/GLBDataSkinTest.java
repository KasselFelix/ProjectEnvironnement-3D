package loader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link GLBData} sur un GLB fabriqué ici, pour les cas que les modèles du jeu ne
 * couvrent pas : os listés enfant d'abord, armature (nœud non-os) translatée au-dessus
 * de la racine, {@code JOINTS_0} en u16, {@code WEIGHTS_0} en u8 normalisé, clip STEP,
 * et les refus (CUBICSPLINE, canal hors du squelette).
 *
 * <p>Nœuds : 0 armature T(0,0,1) → 1 racine T(1,0,0) → 2 enfant T(0,2,0)·Rz(90°) ;
 * 3 mesh skinné. {@code skin.joints = [2, 1]} : l'os 0 est l'enfant, l'os 1 la racine.
 */
class GLBDataSkinTest {

    private static final float EPS = 1e-5f;
    private static final float S45 = (float) Math.sin(Math.PI / 4);

    @Test
    void squeletteParentsEtArmature() throws IOException {
        Skeleton sk = GLBData.read(glb("STEP", 1)).skeleton;
        assertEquals(2, sk.jointCount());
        assertEquals("enfant", sk.name(0));
        assertEquals(1, sk.parent(0));
        assertEquals(-1, sk.parent(1));

        float[][] pose = sk.newRestPose();
        float[] global = new float[32], skin = new float[32];
        sk.globalMatrices(pose[0], pose[1], pose[2], global);
        // Racine : armature × T(1,0,0) ; enfant : + T(0,2,0).
        assertArrayEquals(new float[] { 1, 0, 1 }, new float[] { global[28], global[29], global[30] }, EPS);
        assertArrayEquals(new float[] { 1, 2, 1 }, new float[] { global[12], global[13], global[14] }, EPS);
        // Rz(90°) : l'axe X de l'enfant pointe vers +Y.
        assertArrayEquals(new float[] { 0, 1, 0 }, new float[] { global[0], global[1], global[2] }, EPS);
        sk.skinMatrices(global, skin);
        for (int k = 0; k < 32; k++) assertEquals((k % 16) % 5 == 0 ? 1f : 0f, skin[k], EPS, "skin[" + k + "]");
    }

    @Test
    void jointsU16EtPoidsNormalises() throws IOException {
        GLBData.Primitive p = GLBData.read(glb("STEP", 1)).primitives.get(0);
        assertArrayEquals(new int[] { 0, 0, 0, 0, 0, 1, 0, 0, 1, 0, 0, 0 }, p.joints);
        assertEquals(1f, p.weights[0], EPS);
        assertEquals(128f / 255f, p.weights[4], EPS);
        assertEquals(127f / 255f, p.weights[5], EPS);
        assertEquals(1f, p.weights[8], EPS);
    }

    @Test
    void clipStepSurLaRacine() throws IOException {
        GLBData d = GLBData.read(glb("STEP", 1));
        AnimationClip c = d.clip("glisse");
        assertNotNull(c);
        assertEquals(1f, c.duration, EPS);
        Skeleton sk = d.skeleton;
        float[][] pose = sk.newRestPose();
        float[] global = new float[32];
        c.sample(0.5f, pose[0], pose[1], pose[2]);
        assertEquals(1f, pose[0][3], EPS, "STEP : clé de 0 s jusqu'à 1 s");
        c.sample(1f, pose[0], pose[1], pose[2]);
        sk.globalMatrices(pose[0], pose[1], pose[2], global);
        assertArrayEquals(new float[] { 3, 2, 1 }, new float[] { global[12], global[13], global[14] }, EPS);
    }

    @Test
    void cubicSplineRefuse() {
        IOException ex = assertThrows(IOException.class, () -> GLBData.read(glb("CUBICSPLINE", 1)));
        assertTrue(ex.getMessage().contains("CUBICSPLINE"), ex.getMessage());
    }

    @Test
    void canalHorsDuSqueletteRefuse() {
        IOException ex = assertThrows(IOException.class, () -> GLBData.read(glb("STEP", 0)));
        assertTrue(ex.getMessage().contains("hors du squelette"), ex.getMessage());
    }

    @Test
    void primitiveSansSkinAcoteDUnePrimitiveSkinnee() throws IOException {
        GLBData d = GLBData.read(glb("STEP", 1, STATIQUE));
        assertEquals(2, d.primitives.size());
        assertNotNull(d.primitives.get(0).joints);
        assertNull(d.primitives.get(1).joints, "seconde primitive sans JOINTS_0");
        assertEquals(2, d.skeleton.jointCount());
    }

    @Test
    void primitiveSansIndex_sommetsDansLOrdre() throws IOException {
        GLBData d = GLBData.read(glb("STEP", 1, "{\"attributes\":{\"POSITION\":0}}"));
        assertArrayEquals(new int[] { 0, 1, 2 }, d.primitives.get(1).indices);
    }

    @Test
    void morphTargets_ignoresSurUnMeshStatique_refusesSurUnMeshSkinne() throws IOException {
        GLBData d = GLBData.read(glb("STEP", 1,
                "{\"attributes\":{\"POSITION\":0},\"indices\":1,\"targets\":[{\"POSITION\":0}]}"));
        assertEquals(3, d.primitives.get(1).positions.length / 3, "géométrie de base lue");
        IOException ex = assertThrows(IOException.class, () -> GLBData.read(glb("STEP", 1,
                "{\"attributes\":{\"POSITION\":0,\"JOINTS_0\":2,\"WEIGHTS_0\":3},\"indices\":1,\"targets\":[{\"POSITION\":0}]}")));
        assertTrue(ex.getMessage().contains("morph"), ex.getMessage());
    }

    // === Fabrication du GLB ===

    /** Seconde primitive : même triangle, sans skin. */
    private static final String STATIQUE = "{\"attributes\":{\"POSITION\":0},\"indices\":1}";

    private static byte[] glb(String interpolation, int animNode) {
        return glb(interpolation, animNode, null);
    }

    /**
     * GLB du schéma de la classe ; le clip « glisse » anime la translation du nœud
     * {@code animNode}. {@code second} : JSON d'une seconde primitive, ou null.
     */
    private static byte[] glb(String interpolation, int animNode, String second) {
        ByteBuffer bin = ByteBuffer.allocate(240).order(ByteOrder.LITTLE_ENDIAN);
        // 0 : positions (3 × VEC3 float), 36 octets
        float[] pos = { 0, 0, 0, 1, 0, 0, 0, 1, 0 };
        for (float f : pos) bin.putFloat(f);
        // 36 : index u16, 6 octets (+2 de bourrage)
        bin.putShort((short) 0).putShort((short) 1).putShort((short) 2).putShort((short) 0);
        // 44 : JOINTS_0 u16 VEC4, 24 octets
        int[] joints = { 0, 0, 0, 0, 0, 1, 0, 0, 1, 0, 0, 0 };
        for (int j : joints) bin.putShort((short) j);
        // 68 : WEIGHTS_0 u8 normalisé VEC4, 12 octets
        int[] weights = { 255, 0, 0, 0, 128, 127, 0, 0, 255, 0, 0, 0 };
        for (int w : weights) bin.put((byte) w);
        // 80 : inverseBind (2 × MAT4), 128 octets : enfant (global (1,2,1)·Rz90) puis racine (global (1,0,1))
        float[] invEnfant = {
                0, -1, 0, 0,
                1, 0, 0, 0,
                0, 0, 1, 0,
                -2, 1, -1, 1 };   // Rz(−90°) × T(−1,−2,−1), en colonnes
        float[] invRacine = { 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, -1, 0, -1, 1 };
        for (float f : invEnfant) bin.putFloat(f);
        for (float f : invRacine) bin.putFloat(f);
        // 208 : instants (2 float) ; 216 : valeurs (2 × VEC3)
        bin.putFloat(0f).putFloat(1f);
        for (float f : new float[] { 1, 0, 0, 3, 0, 0 }) bin.putFloat(f);

        String json = "{\"asset\":{\"version\":\"2.0\"},\"scene\":0,\"scenes\":[{\"nodes\":[0,3]}],"
                + "\"nodes\":["
                + "{\"name\":\"armature\",\"translation\":[0,0,1],\"children\":[1]},"
                + "{\"name\":\"racine\",\"translation\":[1,0,0],\"children\":[2]},"
                + "{\"name\":\"enfant\",\"translation\":[0,2,0],\"rotation\":[0,0," + S45 + "," + S45 + "]},"
                + "{\"name\":\"mesh\",\"mesh\":0,\"skin\":0,\"translation\":[5,5,5]}],"
                + "\"skins\":[{\"joints\":[2,1],\"inverseBindMatrices\":4}],"
                + "\"meshes\":[{\"primitives\":[{\"attributes\":{\"POSITION\":0,\"JOINTS_0\":2,\"WEIGHTS_0\":3},\"indices\":1}"
                + (second != null ? "," + second : "") + "]}],"
                + "\"animations\":[{\"name\":\"glisse\",\"samplers\":[{\"input\":5,\"output\":6,\"interpolation\":\""
                + interpolation + "\"}],\"channels\":[{\"sampler\":0,\"target\":{\"node\":" + animNode
                + ",\"path\":\"translation\"}}]}],"
                + "\"accessors\":["
                + "{\"bufferView\":0,\"componentType\":5126,\"count\":3,\"type\":\"VEC3\"},"
                + "{\"bufferView\":1,\"componentType\":5123,\"count\":3,\"type\":\"SCALAR\"},"
                + "{\"bufferView\":2,\"componentType\":5123,\"count\":3,\"type\":\"VEC4\"},"
                + "{\"bufferView\":3,\"componentType\":5121,\"normalized\":true,\"count\":3,\"type\":\"VEC4\"},"
                + "{\"bufferView\":4,\"componentType\":5126,\"count\":2,\"type\":\"MAT4\"},"
                + "{\"bufferView\":5,\"componentType\":5126,\"count\":2,\"type\":\"SCALAR\"},"
                + "{\"bufferView\":6,\"componentType\":5126,\"count\":2,\"type\":\"VEC3\"}],"
                + "\"bufferViews\":["
                + "{\"buffer\":0,\"byteOffset\":0,\"byteLength\":36},"
                + "{\"buffer\":0,\"byteOffset\":36,\"byteLength\":6},"
                + "{\"buffer\":0,\"byteOffset\":44,\"byteLength\":24},"
                + "{\"buffer\":0,\"byteOffset\":68,\"byteLength\":12},"
                + "{\"buffer\":0,\"byteOffset\":80,\"byteLength\":128},"
                + "{\"buffer\":0,\"byteOffset\":208,\"byteLength\":8},"
                + "{\"buffer\":0,\"byteOffset\":216,\"byteLength\":24}],"
                + "\"buffers\":[{\"byteLength\":240}]}";
        return pack(json, bin.array());
    }

    private static byte[] pack(String json, byte[] bin) {
        byte[] j = json.getBytes(StandardCharsets.UTF_8);
        int jLen = (j.length + 3) & ~3, bLen = (bin.length + 3) & ~3;
        ByteBuffer b = ByteBuffer.allocate(12 + 8 + jLen + 8 + bLen).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46546C67).putInt(2).putInt(b.capacity());
        b.putInt(jLen).putInt(0x4E4F534A).put(j);
        for (int i = j.length; i < jLen; i++) b.put((byte) ' ');
        b.putInt(bLen).putInt(0x004E4942).put(bin);
        for (int i = bin.length; i < bLen; i++) b.put((byte) 0);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(b.array(), 0, b.capacity());
        return out.toByteArray();
    }
}
