package loader;

/**
 * Skinning linéaire (linear blend skinning) sur le CPU, sans OpenGL : chaque
 * sommet est transformé par la somme pondérée des matrices de skin de ses
 * 4 os au plus ({@code JOINTS_0}, {@code WEIGHTS_0}).
 *
 * <p>Normales : partie 3×3 de la matrice mélangée, puis renormalisées ; nos
 * rigs n'ont aucune clé d'échelle (fiche « Agents animés » de 3d-studio), donc
 * l'inverse transposée n'apporte rien. Aucune allocation : l'appelant fournit
 * les tableaux de sortie.
 */
public final class Skinner {

    private Skinner() {}

    /**
     * @param skin      matrices de skin, 16 floats par os, en colonnes (cf. {@link Pose#skinMatrices})
     * @param joints    4 os par sommet
     * @param weights   4 poids par sommet (somme 1)
     * @param pos       positions de liaison, 3 floats par sommet, éventuellement
     *                  recentrées : la position de liaison vaut {@code pos + (cx, cy, cz)}
     * @param nrm       normales, 3 floats par sommet ; null si le mesh n'en a pas
     * @param outPos    positions skinnées, même repère que {@code pos} (centre retiré)
     * @param outNrm    normales skinnées unitaires ; ignoré si {@code nrm} est null
     * @param vertexCount nombre de sommets
     */
    public static void skin(float[] skin, int[] joints, float[] weights,
            float[] pos, float[] nrm, float cx, float cy, float cz,
            float[] outPos, float[] outNrm, int vertexCount) {
        for (int v = 0; v < vertexCount; v++) {
            int jo = v * 4;
            // Matrice mélangée (3 premières lignes ; la 4e vaut 0 0 0 1 sans projection).
            float m0 = 0, m1 = 0, m2 = 0, m4 = 0, m5 = 0, m6 = 0, m8 = 0, m9 = 0, m10 = 0, m12 = 0, m13 = 0, m14 = 0;
            for (int k = 0; k < 4; k++) {
                float w = weights[jo + k];
                if (w == 0f) continue;
                int o = joints[jo + k] * 16;
                m0 += w * skin[o];      m1 += w * skin[o + 1];  m2 += w * skin[o + 2];
                m4 += w * skin[o + 4];  m5 += w * skin[o + 5];  m6 += w * skin[o + 6];
                m8 += w * skin[o + 8];  m9 += w * skin[o + 9];  m10 += w * skin[o + 10];
                m12 += w * skin[o + 12]; m13 += w * skin[o + 13]; m14 += w * skin[o + 14];
            }
            int p = v * 3;
            float x = pos[p] + cx, y = pos[p + 1] + cy, z = pos[p + 2] + cz;
            outPos[p]     = m0 * x + m4 * y + m8 * z + m12 - cx;
            outPos[p + 1] = m1 * x + m5 * y + m9 * z + m13 - cy;
            outPos[p + 2] = m2 * x + m6 * y + m10 * z + m14 - cz;
            if (nrm != null) {
                float nx = nrm[p], ny = nrm[p + 1], nz = nrm[p + 2];
                float ox = m0 * nx + m4 * ny + m8 * nz;
                float oy = m1 * nx + m5 * ny + m9 * nz;
                float oz = m2 * nx + m6 * ny + m10 * nz;
                float len = (float) Math.sqrt(ox * ox + oy * oy + oz * oz);
                if (len > 1e-12f) { ox /= len; oy /= len; oz /= len; }
                outNrm[p] = ox; outNrm[p + 1] = oy; outNrm[p + 2] = oz;
            }
        }
    }
}
