package loader;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.imageio.ImageIO;
import javax.media.opengl.GL;
import javax.media.opengl.GL2;
import javax.media.opengl.GLProfile;
import javax.media.opengl.fixedfunc.GLPointerFunc;

import com.jogamp.common.nio.Buffers;

import com.jogamp.opengl.util.texture.Texture;
import com.jogamp.opengl.util.texture.awt.AWTTextureIO;

/**
 * Loader glTF binaire (.glb) minimal — couvre tous les assets statiques du
 * projet : meshes texturés issus de modddif / Hunyuan3D (baseColorTexture PBR)
 * ET meshes à couleurs plates exportés depuis Blender (baseColorFactor, ex.
 * l'arbre tronc+feuillage). Gère plusieurs primitives par mesh (glTF crée une
 * primitive par matériau), positions/normales/UV (UV optionnelles) et les
 * index U8/U16/U32. La lecture du fichier (squelette et clips compris) est
 * dans {@link GLBData}, sans GL ; cette classe charge les textures et compile
 * les display lists. Le squelette et les clips sont exposés
 * ({@link #getSkeleton()}, {@link #getClips()}) ; la display list reste la pose
 * de repos, et {@link #drawSkinned} dessine une pose animée (skinning CPU, vertex
 * arrays côté client).
 *
 * <p>Pourquoi un loader maison plutôt que jglTF : pour rester sur les 8 jars
 * JOGL essentiels (cf. {@code CLAUDE.md} — jglTF ajouterait plusieurs MB de
 * jars hors-pile). On ne dépend que du JDK + {@link AWTTextureIO}.
 *
 * <p>API : précompile une display list dans le constructeur, expose
 * {@link #opengldraw(GL2)} pour rejouer, et publie les bornes du bbox global
 * pour le placement.
 */
public final class GLBModel {

    public float toppoint, bottompoint;
    public float leftpoint, rightpoint;
    public float farpoint, nearpoint;

    private int objectList = -1;
    /** Display list « géométrie seule » (glBegin…glEnd, sans aucun changement
     *  d'état), compilée uniquement pour les modèles à une primitive. Sert au
     *  rendu par lot ({@link #beginBatch} / {@link #drawBatched} / {@link #endBatch}) :
     *  les états sont posés une fois pour toutes les instances. -1 si absente. */
    private int geometryList = -1;
    /** L'unique primitive du modèle quand {@link #geometryList} existe. */
    private Prim batchPrim = null;
    /** Émission de base du matériau (0..1). Appliquée dynamiquement dans
     *  {@link #opengldraw(GL2, float)} et modulable par le facteur jour/nuit —
     *  PAS figée dans la display list, sinon l'agent brillerait la nuit. */
    private float emissionLevel = 0f;
    /** Primitives conservées après la construction de la display list.
     *  Utilisées uniquement par {@link #opengldrawTinted} (chemin immédiat
     *  pour les carcasses). Null si le modèle n'a pas besoin de tint. */
    private List<Prim> primsRetained = null;

    /** Données décodées d'une primitive (un matériau). */
    private static final class Prim {
        float[] positions;   // x0,y0,z0, x1,...
        float[] normals;     // peut être null
        float[] uvs;         // peut être null
        int[]   indices;
        float[] baseColor = { 1f, 1f, 1f, 1f }; // baseColorFactor (défaut blanc)
        Texture texture;     // baseColorTexture, ou null si couleur plate
        int[]   joints;      // 4 os par sommet, null sans skin
        float[] weights;     // 4 poids par sommet, null sans skin
        // Dessin skinné (null si le modèle n'a pas de squelette) : sommets skinnés
        // et tampons directs des vertex arrays (UV et indices remplis une fois).
        float[] skinPos, skinNrm;
        FloatBuffer posBuf, nrmBuf, texBuf;
        IntBuffer idxBuf;
    }

    /** Matrices globales et de skin de la pose en cours de dessin (16 floats par os). */
    private float[] skinGlobals, skinMats;
    /** Primitives gardées pour {@link #drawSkinned} (null sans squelette). */
    private List<Prim> skinnedPrims = null;

    // Compteurs cumulés du skinning (tous modèles, thread de rendu) : sommets
    // skinnés et nanosecondes de calcul CPU (matrices et sommets, hors GL).
    private static long skinnedVerticesTotal = 0, skinNanosTotal = 0;

    // Sommets dessinés depuis le cache de poses (aucun skinning), tous modèles.
    private static long cachedVerticesTotal = 0;
    private static boolean poseCacheEnabled = true;

    /** Sommets dessinés depuis le cache de poses depuis le lancement (tous modèles). */
    public static long cachedVerticesTotal() { return cachedVerticesTotal; }

    /** Cache de poses ({@link #bakePoseCache}) : plan et première display list de chaque clip. */
    private PoseCache poseCache = null;
    private int[] poseListBase = null;
    /** Sommets du modèle skinné (toutes primitives). */
    private int skinnedVertexCount = 0;

    /** Sommets skinnés depuis le lancement (tous modèles). */
    public static long skinnedVerticesTotal() { return skinnedVerticesTotal; }
    /** Temps CPU de skinning depuis le lancement, en nanosecondes (hors appels GL). */
    public static long skinNanosTotal() { return skinNanosTotal; }

    /** Squelette du modèle (null si non skinné) et ses clips (vides sinon). */
    private final Skeleton skeleton;
    private final List<AnimationClip> clips;
    /** Décalage retiré aux positions par {@code centerit} (le skinning devra le retirer aussi). */
    private float centerX, centerY, centerZ;

    public GLBModel(String glbPath, boolean centerit, GL2 gl) throws IOException {
        this(glbPath, centerit, gl, 0.0f, false);
    }

    /**
     * @param emissionLevel émission de base appliquée au matériau (0..1). Relève
     *   le plancher de luminosité pour les meshes clairs (laine du mouton) qui
     *   seraient sinon trop sombres sur les faces à l'ombre. Mettre 0 pour les
     *   meshes à couleur plate déjà bien lisibles (arbre) afin de ne pas les
     *   délaver.
     */
    public GLBModel(String glbPath, boolean centerit, GL2 gl, float emissionLevel) throws IOException {
        this(glbPath, centerit, gl, emissionLevel, false);
    }

    /**
     * @param retainPrimsForTinting si {@code true}, conserve les tableaux de
     *   sommets après la construction de la display list pour permettre le rendu
     *   teinté en mode immédiat via {@link #opengldrawTinted}. Ne passer
     *   {@code true} que pour les modèles utilisés comme source de carcasse
     *   (mouton, loup) — les autres (arbre, etc.) n'en ont pas besoin et la
     *   rétention est inutilement coûteuse en mémoire.
     */
    public GLBModel(String glbPath, boolean centerit, GL2 gl, float emissionLevel,
            boolean retainPrimsForTinting) throws IOException {
        this.emissionLevel = emissionLevel;
        // Lecture séparée du dessin (GLBData, sans GL) ; ici on ne fait que
        // charger les textures et compiler les display lists.
        GLBData data = GLBData.read(glbPath);
        this.skeleton = data.skeleton;
        this.clips = data.clips;
        List<Prim> prims = new ArrayList<Prim>();
        for (GLBData.Primitive dp : data.primitives) {
            Prim p = new Prim();
            p.positions = dp.positions;
            p.normals   = dp.normals;
            p.uvs       = dp.uvs;
            p.indices   = dp.indices;
            System.arraycopy(dp.baseColor, 0, p.baseColor, 0, 4);
            p.joints    = dp.joints;
            p.weights   = dp.weights;
            if (dp.textureImage != null) p.texture = loadTexture(dp.textureImage, gl);
            prims.add(p);
        }

        // bbox global sur toutes les primitives.
        boolean first = true;
        for (Prim p : prims) {
            for (int i = 0; i < p.positions.length; i += 3) {
                float x = p.positions[i], y = p.positions[i+1], z = p.positions[i+2];
                if (first) { leftpoint=rightpoint=x; bottompoint=toppoint=y; farpoint=nearpoint=z; first=false; }
                if (x < leftpoint) leftpoint = x; if (x > rightpoint) rightpoint = x;
                if (y < bottompoint) bottompoint = y; if (y > toppoint) toppoint = y;
                if (z < farpoint) farpoint = z; if (z > nearpoint) nearpoint = z;
            }
        }
        if (centerit) {
            float cx = (leftpoint + rightpoint) * 0.5f;
            float cy = (bottompoint + toppoint) * 0.5f;
            float cz = (farpoint + nearpoint) * 0.5f;
            for (Prim p : prims)
                for (int i = 0; i < p.positions.length; i += 3) {
                    p.positions[i] -= cx; p.positions[i+1] -= cy; p.positions[i+2] -= cz;
                }
            centerX = cx; centerY = cy; centerZ = cz;
            leftpoint -= cx; rightpoint -= cx;
            bottompoint -= cy; toppoint -= cy;
            farpoint -= cz; nearpoint -= cz;
        }

        // === Display list ===
        objectList = gl.glGenLists(1);
        gl.glNewList(objectList, GL2.GL_COMPILE);

        // CRITIQUE : la scène globale fait glCullFace(GL_FRONT) (adapté au winding
        // du terrain). Nos GLB ont un winding standard glTF (faces avant = CCW =
        // GL_FRONT) — avec le culling FRONT global on verrait l'INTÉRIEUR de la
        // coquille. On bascule en cull BACK le temps du modèle, puis on restaure.
        gl.glCullFace(GL2.GL_BACK);
        // Two-sided : robustesse aux normales localement incohérentes des meshes
        // image-to-3D (faces à NdotL<0 sinon noires).
        gl.glLightModeli(GL2.GL_LIGHT_MODEL_TWO_SIDE, 1);

        // NB : l'émission n'est PAS posée ici (display list) mais dans opengldraw,
        // pour pouvoir la moduler par le facteur jour/nuit à chaque frame.
        gl.glEnable(GL2.GL_COLOR_MATERIAL);
        gl.glTexEnvi(GL2.GL_TEXTURE_ENV, GL2.GL_TEXTURE_ENV_MODE, GL2.GL_MODULATE);

        for (Prim p : prims) {
            if (p.texture != null) {
                gl.glEnable(GL2.GL_TEXTURE_2D);
                p.texture.bind(gl);
                gl.glColor4f(1f, 1f, 1f, 1f); // texture non teintée, modulée par l'éclairage
            } else {
                gl.glDisable(GL2.GL_TEXTURE_2D);
                gl.glColor4f(p.baseColor[0], p.baseColor[1], p.baseColor[2], p.baseColor[3]);
            }
            gl.glBegin(GL2.GL_TRIANGLES);
            for (int t = 0; t < p.indices.length; t++) {
                int v = p.indices[t];
                if (p.normals != null) gl.glNormal3f(p.normals[v*3], p.normals[v*3+1], p.normals[v*3+2]);
                // AWTTextureIO uploade ligne 0 en haut → t=0 = haut de l'image, comme
                // la convention glTF (V=0 en haut). On émet V sans flip.
                if (p.uvs != null)     gl.glTexCoord2f(p.uvs[v*2], p.uvs[v*2+1]);
                gl.glVertex3f(p.positions[v*3], p.positions[v*3+1], p.positions[v*3+2]);
            }
            gl.glEnd();
        }

        // Reset des états globaux pour ne pas contaminer le terrain rendu ensuite.
        // (l'émission est gérée hors display list, dans opengldraw.)
        gl.glDisable(GL2.GL_TEXTURE_2D);
        gl.glLightModeli(GL2.GL_LIGHT_MODEL_TWO_SIDE, 0);
        gl.glCullFace(GL2.GL_FRONT);
        gl.glEndList();

        // Liste géométrie seule pour le rendu par lot (modèles mono-primitive :
        // une seule texture/couleur, donc les états sont les mêmes pour tout le mesh).
        if (prims.size() == 1) {
            batchPrim = prims.get(0);
            geometryList = gl.glGenLists(1);
            gl.glNewList(geometryList, GL2.GL_COMPILE);
            emitTriangles(gl, batchPrim);
            gl.glEndList();
        }

        // Conserver les primitives pour le chemin de rendu teinté (immédiat).
        // Opt-in : uniquement pour les modèles utilisés comme source de carcasse
        // (mouton, loup) — activer via retainPrimsForTinting=true à l'appel.
        if (retainPrimsForTinting) primsRetained = prims;

        // Dessin skinné : tampons alloués une fois, réutilisés à chaque frame.
        if (skeleton != null) {
            int nj = skeleton.jointCount();
            skinGlobals = new float[nj * 16];
            skinMats = new float[nj * 16];
            for (Prim p : prims) {
                int nv = p.positions.length / 3;
                p.skinPos = new float[nv * 3];
                p.skinNrm = (p.normals != null) ? new float[nv * 3] : null;
                p.posBuf = Buffers.newDirectFloatBuffer(nv * 3);
                if (p.normals != null) p.nrmBuf = Buffers.newDirectFloatBuffer(nv * 3);
                if (p.uvs != null) {
                    p.texBuf = Buffers.newDirectFloatBuffer(p.uvs.length);
                    p.texBuf.put(p.uvs).rewind();
                }
                p.idxBuf = Buffers.newDirectIntBuffer(Math.max(1, p.indices.length));
                p.idxBuf.put(p.indices).rewind();
                skinnedVertexCount += nv;
            }
            skinnedPrims = prims;
        }

        int totalTris = 0, totalVerts = 0;
        for (Prim p : prims) { totalTris += p.indices.length/3; totalVerts += p.positions.length/3; }
        System.out.println("[GLBModel] " + glbPath + " : " + prims.size() + " prim(s), "
                + totalTris + " triangles, " + totalVerts + " vertices, bbox X[" + leftpoint + ","
                + rightpoint + "] Y[" + bottompoint + "," + toppoint + "] Z[" + farpoint + "," + nearpoint + "]"
                + (skeleton != null ? ", " + skeleton.jointCount() + " os, " + clips.size() + " clip(s)" : ""));
    }

    /**
     * Dessine le modèle dans la pose {@code pose} (skinning CPU puis vertex arrays
     * côté client, comme {@code TerrainMesh}) : mêmes états que la display list
     * (cull BACK, éclairage double face, {@code GL_COLOR_MATERIAL}, texture
     * modulée), même émission et même état final qu'{@link #opengldraw(GL2, float)}.
     * À la pose de repos, image identique à la display list (matrices de skin
     * identité). Sans squelette, revient à {@link #opengldraw(GL2, float)}.
     * À appeler hors d'un {@code glBegin}.
     */
    public void drawSkinned(GL2 gl, float emissionScale, Pose pose) {
        if (skinnedPrims == null || pose == null || pose.skeleton != skeleton) {
            opengldraw(gl, emissionScale);
            return;
        }
        long t0 = System.nanoTime();
        int nv = skinInto(pose);
        skinNanosTotal += System.nanoTime() - t0;
        skinnedVerticesTotal += nv;

        float e = beginAnimated(gl, emissionScale);
        emitSkinnedArrays(gl);
        endAnimated(gl, e);
    }

    /**
     * Dessine le modèle dans la pose de la frame : si elle joue un clip seul
     * ({@code clip} non null, hors fondu) et que ce clip est cuit
     * ({@link #bakePoseCache}), rejoue la phase cuite la plus proche de
     * {@code phase} (aucun skinning) ; sinon {@link #drawSkinned}. Mêmes états et
     * même état final dans les deux cas.
     * @param clip  clip joué seul par la pose, ou null pendant un fondu
     * @param phase phase de ce clip dans [0, 1)
     */
    public void drawAnimated(GL2 gl, float emissionScale, Pose pose, AnimationClip clip, double phase) {
        int i = (poseCacheEnabled && poseCache != null && pose != null && pose.skeleton == skeleton)
                ? poseCache.indexOf(clip) : -1;
        if (i < 0) {
            drawSkinned(gl, emissionScale, pose);
            return;
        }
        int k = PoseCache.frameIndex(phase, poseCache.phases(i));
        float e = beginAnimated(gl, emissionScale);
        gl.glCallList(poseListBase[i] + k);
        endAnimated(gl, e);
        cachedVerticesTotal += skinnedVertexCount;
    }

    /**
     * Cuit le cache de poses : pour chaque clip nommé dans {@code phasesByClip},
     * autant de display lists que de phases, chacune la géométrie skinnée de
     * {@link #drawSkinned} à la phase {@code k / n} (mêmes tableaux, même ordre, même
     * normale et UV finales). Sans squelette, ne fait rien. Une seule fois par modèle.
     */
    public void bakePoseCache(GL2 gl, Map<String, Integer> phasesByClip) {
        if (skinnedPrims == null || poseCache != null) return;
        long t0 = System.nanoTime();
        int vram0 = availableVramKb(gl);
        PoseCache pc = new PoseCache(clips, phasesByClip);
        int[] bases = new int[pc.clipCount()];
        Pose pose = new Pose(skeleton);
        StringBuilder detail = new StringBuilder();
        // Erreurs GL d'avant la cuisson : vidées, pour ne lire ensuite que les nôtres.
        for (int guard = 0; guard < 16 && gl.glGetError() != GL2.GL_NO_ERROR; guard++) { }
        boolean listOpen = false;
        try {
            for (int i = 0; i < pc.clipCount(); i++) {
                int n = pc.phases(i);
                bases[i] = gl.glGenLists(n);
                if (bases[i] == 0) throw new IllegalStateException("glGenLists(" + n + ") a échoué (mémoire ?)");
                for (int k = 0; k < n; k++) {
                    pc.pose(i, k, pose);
                    skinInto(pose);
                    // Les états client (glEnableClientState, pointeurs) s'exécutent tout de
                    // suite pendant la compilation ; glDrawElements est compilé, tableaux lus.
                    gl.glNewList(bases[i] + k, GL2.GL_COMPILE);
                    listOpen = true;
                    emitSkinnedArrays(gl);
                    gl.glEndList();
                    listOpen = false;
                    // Manque de mémoire à la compilation : aucune exception Java, la liste
                    // serait vide et l'agent invisible. On le lit dans glGetError.
                    if (gl.glGetError() == GL2.GL_OUT_OF_MEMORY)
                        throw new IllegalStateException("GL_OUT_OF_MEMORY à la phase " + k + " de " + pc.clip(i).name);
                }
                detail.append(i == 0 ? "" : ", ").append(pc.clip(i).name).append(' ').append(n);
            }
        } catch (RuntimeException e) {
            // Le modèle reste bon : sans cache, drawAnimated skinne à chaque frame.
            // Liste encore ouverte : la fermer, sinon la suite de la frame y serait compilée.
            if (listOpen) gl.glEndList();
            for (int i = 0; i < bases.length; i++)
                if (bases[i] != 0) gl.glDeleteLists(bases[i], pc.phases(i));
            System.out.println("[GLBModel] cache de poses non cuit (" + e.getMessage()
                    + ") : skinning à chaque frame");
            return;
        }
        poseCache = pc;
        poseListBase = bases;
        int vram1 = availableVramKb(gl);
        System.out.printf(Locale.ROOT, "[GLBModel] cache de poses : %d pose(s) (%s), %.0f ms%s%n",
                pc.poseCount(), detail, (System.nanoTime() - t0) / 1e6,
                (vram0 > 0 && vram1 > 0)
                        ? String.format(Locale.ROOT, ", mémoire vidéo %+.1f Mo", (vram0 - vram1) / 1024.0) : "");
    }

    /** Cache de poses cuit, null sinon. */
    public PoseCache getPoseCache() { return poseCache; }

    /** Interrupteur global du cache ({@code -Dagents.poseCache=false} : skinning à chaque frame). */
    public static void setPoseCacheEnabled(boolean on) { poseCacheEnabled = on; }

    /** Mémoire vidéo libre en Ko (extension NVX), 0 si inconnue. */
    private static int availableVramKb(GL2 gl) {
        try {
            if (!gl.isExtensionAvailable("GL_NVX_gpu_memory_info")) return 0;
            int[] v = new int[1];
            gl.glGetIntegerv(0x9049, v, 0);   // GPU_MEMORY_INFO_CURRENT_AVAILABLE_VIDMEM_NVX
            return v[0];
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    /** Skinning CPU de {@code pose} dans les tampons des primitives ; renvoie le nombre de sommets. */
    private int skinInto(Pose pose) {
        pose.skinMatrices(skinGlobals, skinMats);
        int nv = 0;
        for (Prim p : skinnedPrims) {
            int n = p.positions.length / 3;
            if (p.joints != null && p.weights != null) {
                Skinner.skin(skinMats, p.joints, p.weights, p.positions, p.normals,
                        centerX, centerY, centerZ, p.skinPos, p.skinNrm, n);
            } else {
                System.arraycopy(p.positions, 0, p.skinPos, 0, p.positions.length);
                if (p.normals != null) System.arraycopy(p.normals, 0, p.skinNrm, 0, p.normals.length);
            }
            p.posBuf.clear(); p.posBuf.put(p.skinPos).rewind();
            if (p.nrmBuf != null) { p.nrmBuf.clear(); p.nrmBuf.put(p.skinNrm).rewind(); }
            nv += n;
        }
        return nv;
    }

    /** États du dessin animé (ceux de la display list de repos) ; renvoie l'émission posée. */
    private float beginAnimated(GL2 gl, float emissionScale) {
        float e = emissionLevel * emissionScale;
        if (e > 0f) {
            float[] em = { e, e * 0.97f, e * 0.9f, 1f };
            gl.glMaterialfv(GL2.GL_FRONT_AND_BACK, GL2.GL_EMISSION, em, 0);
        }
        gl.glCullFace(GL2.GL_BACK);
        gl.glLightModeli(GL2.GL_LIGHT_MODEL_TWO_SIDE, 1);
        gl.glEnable(GL2.GL_COLOR_MATERIAL);
        gl.glTexEnvi(GL2.GL_TEXTURE_ENV, GL2.GL_TEXTURE_ENV_MODE, GL2.GL_MODULATE);
        return e;
    }

    /**
     * Géométrie skinnée en cours (tampons de {@link #skinInto}) : par primitive,
     * texture ou couleur, vertex arrays côté client et {@code glDrawElements}, puis
     * normale et UV du dernier sommet, comme la display list.
     */
    private void emitSkinnedArrays(GL2 gl) {
        gl.glEnableClientState(GLPointerFunc.GL_VERTEX_ARRAY);
        Prim last = null;
        for (Prim p : skinnedPrims) {
            if (p.indices.length == 0) continue;
            if (p.texture != null) {
                gl.glEnable(GL2.GL_TEXTURE_2D);
                p.texture.bind(gl);
                gl.glColor4f(1f, 1f, 1f, 1f);
            } else {
                gl.glDisable(GL2.GL_TEXTURE_2D);
                gl.glColor4f(p.baseColor[0], p.baseColor[1], p.baseColor[2], p.baseColor[3]);
            }
            gl.glVertexPointer(3, GL.GL_FLOAT, 0, p.posBuf);
            if (p.nrmBuf != null) {
                gl.glEnableClientState(GLPointerFunc.GL_NORMAL_ARRAY);
                gl.glNormalPointer(GL.GL_FLOAT, 0, p.nrmBuf);
            }
            if (p.texBuf != null) {
                gl.glEnableClientState(GLPointerFunc.GL_TEXTURE_COORD_ARRAY);
                gl.glTexCoordPointer(2, GL.GL_FLOAT, 0, p.texBuf);
            }
            gl.glDrawElements(GL.GL_TRIANGLES, p.indices.length, GL.GL_UNSIGNED_INT, p.idxBuf);
            if (p.texBuf != null) gl.glDisableClientState(GLPointerFunc.GL_TEXTURE_COORD_ARRAY);
            if (p.nrmBuf != null) gl.glDisableClientState(GLPointerFunc.GL_NORMAL_ARRAY);
            last = p;
        }
        gl.glDisableClientState(GLPointerFunc.GL_VERTEX_ARRAY);
        // Après un glDrawElements, la normale et l'UV courantes sont indéfinies ; la
        // display list laissait celles du dernier sommet émis : on les repose.
        if (last != null) {
            int v = last.indices[last.indices.length - 1];
            if (last.skinNrm != null) gl.glNormal3f(last.skinNrm[v*3], last.skinNrm[v*3+1], last.skinNrm[v*3+2]);
            if (last.uvs != null) gl.glTexCoord2f(last.uvs[v*2], last.uvs[v*2+1]);
        }
    }

    /** Même état final que la display list suivie d'{@link #opengldraw(GL2, float)}. */
    private static void endAnimated(GL2 gl, float e) {
        if (e > 0f) {
            float[] noEm = { 0f, 0f, 0f, 1f };
            gl.glMaterialfv(GL2.GL_FRONT_AND_BACK, GL2.GL_EMISSION, noEm, 0);
        }
        gl.glDisable(GL2.GL_TEXTURE_2D);
        gl.glLightModeli(GL2.GL_LIGHT_MODEL_TWO_SIDE, 0);
        gl.glCullFace(GL2.GL_FRONT);
        gl.glDisable(GL2.GL_COLOR_MATERIAL);
    }

    /** Vrai si {@link #drawSkinned} anime vraiment le modèle (squelette présent). */
    public boolean isSkinned() { return skinnedPrims != null; }

    /** Squelette du modèle, null s'il n'est pas skinné. */
    public Skeleton getSkeleton() { return skeleton; }

    /** Clips d'animation (liste vide sans squelette). */
    public List<AnimationClip> getClips() { return clips; }

    /** Clip nommé, ou null. */
    public AnimationClip getClip(String name) {
        for (AnimationClip c : clips) if (c.name.equals(name)) return c;
        return null;
    }

    public void opengldraw(GL2 gl) {
        opengldraw(gl, 1f);
    }

    /** Vrai si le modèle peut être dessiné par lot (une seule primitive, sans émission). */
    public boolean supportsBatch() {
        return geometryList >= 0 && emissionLevel <= 0f;
    }

    /**
     * Rendu par lot, pour dessiner beaucoup d'instances du même modèle (arbres) :
     * {@code beginBatch} pose UNE fois les états que la display list complète
     * posait à chaque instance, {@link #drawBatched} ne rejoue que la géométrie,
     * {@link #endBatch} restaure comme {@link #opengldraw(GL2)}. Entre les deux,
     * l'appelant ne doit changer que la matrice MODELVIEW. Résultat identique à
     * une suite d'{@code opengldraw} (mêmes états, même géométrie, même ordre).
     * Précondition : {@link #supportsBatch()}.
     */
    public void beginBatch(GL2 gl) {
        gl.glCullFace(GL2.GL_BACK);
        gl.glLightModeli(GL2.GL_LIGHT_MODEL_TWO_SIDE, 1);
        gl.glEnable(GL2.GL_COLOR_MATERIAL);
        gl.glTexEnvi(GL2.GL_TEXTURE_ENV, GL2.GL_TEXTURE_ENV_MODE, GL2.GL_MODULATE);
        if (batchPrim.texture != null) {
            gl.glEnable(GL2.GL_TEXTURE_2D);
            batchPrim.texture.bind(gl);
            gl.glColor4f(1f, 1f, 1f, 1f);
        } else {
            gl.glDisable(GL2.GL_TEXTURE_2D);
            gl.glColor4f(batchPrim.baseColor[0], batchPrim.baseColor[1], batchPrim.baseColor[2], batchPrim.baseColor[3]);
        }
    }

    /** Une instance du lot ouvert par {@link #beginBatch}. */
    public void drawBatched(GL2 gl) {
        gl.glCallList(geometryList);
    }

    /** Ferme le lot : mêmes états finaux qu'après {@link #opengldraw(GL2)}. */
    public void endBatch(GL2 gl) {
        gl.glDisable(GL2.GL_TEXTURE_2D);
        gl.glLightModeli(GL2.GL_LIGHT_MODEL_TWO_SIDE, 0);
        gl.glCullFace(GL2.GL_FRONT);
        gl.glDisable(GL2.GL_COLOR_MATERIAL);
    }

    /** Émet les triangles d'une primitive (normale, UV, position par sommet). */
    private static void emitTriangles(GL2 gl, Prim p) {
        gl.glBegin(GL2.GL_TRIANGLES);
        for (int t = 0; t < p.indices.length; t++) {
            int v = p.indices[t];
            if (p.normals != null) gl.glNormal3f(p.normals[v*3], p.normals[v*3+1], p.normals[v*3+2]);
            // AWTTextureIO uploade ligne 0 en haut → t=0 = haut de l'image, comme
            // la convention glTF (V=0 en haut). On émet V sans flip.
            if (p.uvs != null)     gl.glTexCoord2f(p.uvs[v*2], p.uvs[v*2+1]);
            gl.glVertex3f(p.positions[v*3], p.positions[v*3+1], p.positions[v*3+2]);
        }
        gl.glEnd();
    }

    /**
     * @param emissionScale multiplie l'émission de base (0..1). Passer
     *   {@code 1 - nightFactor} depuis le rendu pour que l'agent ne brille plus
     *   la nuit (sinon il reste auto-éclairé alors que la scène est sombre).
     */
    public void opengldraw(GL2 gl, float emissionScale) {
        float e = emissionLevel * emissionScale;
        if (e > 0f) {
            float[] em = { e, e * 0.97f, e * 0.9f, 1f };
            gl.glMaterialfv(GL2.GL_FRONT_AND_BACK, GL2.GL_EMISSION, em, 0);
        }
        gl.glCallList(objectList);
        if (e > 0f) {
            float[] noEm = { 0f, 0f, 0f, 1f };
            gl.glMaterialfv(GL2.GL_FRONT_AND_BACK, GL2.GL_EMISSION, noEm, 0);
        }
        gl.glDisable(GL2.GL_TEXTURE_2D);
        gl.glDisable(GL2.GL_COLOR_MATERIAL);
    }

    /**
     * Chemin de rendu teinté en mode immédiat (glBegin/glEnd).
     *
     * <p>La display list compile des appels {@code glColor4f} littéraux par
     * primitive et ne peut pas être modulée de l'extérieur : tout {@code glColor}
     * posé avant {@code glCallList} est écrasé par les couleurs figées dans la
     * liste. {@code GL_COLOR_MATERIAL} est également activé à l'intérieur de la
     * liste, ce qui neutralise toute tentative de tint via {@code glMaterial}.
     * La seule façon de teinter sans reconstruire la liste est d'émettre la
     * géométrie en mode immédiat en multipliant chaque couleur primitive par le
     * facteur de tint souhaité — ce que fait cette méthode.
     *
     * <p>Cette méthode doit être réservée aux objets rares (carcasses). Pour les
     * agents vivants utiliser {@link #opengldraw(GL2, float)} (display list).
     *
     * @param emissionScale modulateur d'émission (0 = pas de glow — corpse).
     * @param tintR, tintG, tintB  facteurs multiplicatifs [0..1] appliqués à la
     *   couleur de chaque primitive (texture blanche → (tintR,tintG,tintB) ;
     *   couleur plate (r,g,b) → (r×tintR, g×tintG, b×tintB)).
     */
    public void opengldrawTinted(GL2 gl, float emissionScale,
            float tintR, float tintG, float tintB) {
        if (primsRetained == null) { opengldraw(gl, emissionScale); return; }

        // Même état que la display list : cull BACK (le terrain cull FRONT),
        // two-sided, GL_COLOR_MATERIAL, GL_MODULATE.
        gl.glCullFace(GL2.GL_BACK);
        gl.glLightModeli(GL2.GL_LIGHT_MODEL_TWO_SIDE, 1);
        gl.glEnable(GL2.GL_COLOR_MATERIAL);
        gl.glTexEnvi(GL2.GL_TEXTURE_ENV, GL2.GL_TEXTURE_ENV_MODE, GL2.GL_MODULATE);

        float e = emissionLevel * emissionScale;
        if (e > 0f) {
            float[] em = { e, e * 0.97f, e * 0.9f, 1f };
            gl.glMaterialfv(GL2.GL_FRONT_AND_BACK, GL2.GL_EMISSION, em, 0);
        }

        for (Prim p : primsRetained) {
            if (p.texture != null) {
                gl.glEnable(GL2.GL_TEXTURE_2D);
                p.texture.bind(gl);
                // Texture blanche (1,1,1) → tint pur; GL_MODULATE multiplie la
                // couleur de vertex par la texel → résultat teinté.
                gl.glColor4f(tintR, tintG, tintB, 1f);
            } else {
                gl.glDisable(GL2.GL_TEXTURE_2D);
                gl.glColor4f(
                        p.baseColor[0] * tintR,
                        p.baseColor[1] * tintG,
                        p.baseColor[2] * tintB,
                        p.baseColor[3]);
            }
            gl.glBegin(GL2.GL_TRIANGLES);
            for (int t = 0; t < p.indices.length; t++) {
                int v = p.indices[t];
                if (p.normals != null) gl.glNormal3f(p.normals[v*3], p.normals[v*3+1], p.normals[v*3+2]);
                if (p.uvs != null)     gl.glTexCoord2f(p.uvs[v*2], p.uvs[v*2+1]);
                gl.glVertex3f(p.positions[v*3], p.positions[v*3+1], p.positions[v*3+2]);
            }
            gl.glEnd();
        }

        if (e > 0f) {
            float[] noEm = { 0f, 0f, 0f, 1f };
            gl.glMaterialfv(GL2.GL_FRONT_AND_BACK, GL2.GL_EMISSION, noEm, 0);
        }

        // Restauration identique à la display list + opengldraw.
        gl.glDisable(GL2.GL_TEXTURE_2D);
        gl.glLightModeli(GL2.GL_LIGHT_MODEL_TWO_SIDE, 0);
        gl.glCullFace(GL2.GL_FRONT);
        gl.glDisable(GL2.GL_COLOR_MATERIAL);
    }

    public float getXWidth()  { return rightpoint - leftpoint; }
    public float getYHeight() { return toppoint - bottompoint; }
    public float getZDepth()  { return nearpoint - farpoint; }

    // === Helpers internes ===

    /** Charge une image embarquée (baseColorTexture) en Texture JOGL, null si illisible. */
    private static Texture loadTexture(byte[] image, GL2 gl) {
        try (InputStream is = new ByteArrayInputStream(image)) {
            BufferedImage bi = ImageIO.read(is);
            if (bi == null) return null;
            Texture t = AWTTextureIO.newTexture(GLProfile.getDefault(), bi, true);
            t.setTexParameteri(gl, GL2.GL_TEXTURE_MIN_FILTER, GL2.GL_LINEAR_MIPMAP_LINEAR);
            t.setTexParameteri(gl, GL2.GL_TEXTURE_MAG_FILTER, GL2.GL_LINEAR);
            t.setTexParameteri(gl, GL2.GL_TEXTURE_WRAP_S, GL2.GL_REPEAT);
            t.setTexParameteri(gl, GL2.GL_TEXTURE_WRAP_T, GL2.GL_REPEAT);
            System.out.println("[GLBModel] texture diffuse OK (id=" + t.getTextureObject(gl)
                    + ", " + bi.getWidth() + "x" + bi.getHeight() + ")");
            return t;
        } catch (Exception ex) {
            System.out.println("[GLBModel] échec chargement texture: " + ex.getMessage());
            return null;
        }
    }
}
