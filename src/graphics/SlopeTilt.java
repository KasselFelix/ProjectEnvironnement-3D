package graphics;

/**
 * Inclinaison rendue d'un quadrupède sur la pente (rendu seul, sans OpenGL,
 * testable sans contexte GL) : tangage le long du cap, roulis en travers.
 *
 * <p><b>Cible.</b> L'altitude rendue (même échantillonneur que la pose,
 * {@link MotionTrack#bilinear}) est lue à ±{@link #SAMPLE_HALF} case devant et
 * derrière, puis à droite et à gauche du cap ; la différence sur une case, rapportée
 * à la taille d'une case en unités monde, donne la pente. Tangage positif = museau
 * levé (montée), roulis positif = flanc droit plus haut. Chaque angle est borné à
 * ±{@link #MAX_TILT_DEG}. L'eau est plate : une case sous 0 (niveau de la mer, où
 * l'agent plonge à −1) compte pour 0 avant l'interpolation, et un agent dont le
 * centre est dans l'eau ne s'incline pas.
 *
 * <p><b>Rotation bornée.</b> L'angle affiché rejoint la cible d'au plus
 * {@code maxDegPerTick} par tick écoulé (le gradient bilinéaire change d'un coup à
 * chaque arête de case) ; le premier appel pose la cible d'un coup ; un {@code now}
 * égal ou antérieur ne change rien (pause : l'inclinaison se fige).
 */
public final class SlopeTilt {

    /** Borne de chaque angle, en degrés. */
    public static final double MAX_TILT_DEG = 25.0;

    /** Demi-écart des échantillons, en cases (d'où une différence sur une case). */
    public static final double SAMPLE_HALF = 0.5;

    /** Rotation maximale par défaut, en degrés par tick (120°/s à 20 Hz). */
    public static final double DEFAULT_MAX_DEG_PER_TICK = 6.0;

    private double pitchDeg, rollDeg, lastNow;
    private boolean set = false;

    /**
     * Angles cibles en (px, py) pour le cap unitaire (hx, hy), écrits dans
     * {@code out[0]} (tangage) et {@code out[1]} (roulis), en degrés.
     *
     * @param centerAlt altitude rendue au centre ; sous 0 (dans l'eau) : 0 et 0
     * @param cellSize  taille d'une case en unités monde (même unité que l'altitude) ;
     *                  0 ou moins : 0 et 0
     * @param alt       altitude d'une case (repli sur le tore à la charge de l'appelant)
     */
    public static void target(double px, double py, double hx, double hy, float centerAlt,
            double cellSize, MotionTrack.CellSampler alt, double[] out) {
        out[0] = 0;
        out[1] = 0;
        if (centerAlt < 0 || !(cellSize > 0)) return;
        double n = Math.hypot(hx, hy);
        if (!(n > 0)) return;
        hx /= n;
        hy /= n;
        double rx = hy, ry = -hx;   // droite du cap (repère des cases, Z vers le haut)
        double d = SAMPLE_HALF;
        // Eau à plat : chaque case sous 0 compte au niveau de la mer, avant l'interpolation.
        MotionTrack.CellSampler land = (cx, cy) -> {
            float z = alt.at(cx, cy);
            return z < 0 ? 0f : z;
        };
        double front = MotionTrack.bilinear(px + d * hx, py + d * hy, land);
        double back  = MotionTrack.bilinear(px - d * hx, py - d * hy, land);
        double right = MotionTrack.bilinear(px + d * rx, py + d * ry, land);
        double left  = MotionTrack.bilinear(px - d * rx, py - d * ry, land);
        double span = 2 * d * cellSize;
        out[0] = clamp(Math.toDegrees(Math.atan2(front - back, span)));
        out[1] = clamp(Math.toDegrees(Math.atan2(right - left, span)));
    }

    /** Fait tourner l'inclinaison affichée vers la cible, d'au plus {@code maxDegPerTick} par tick. */
    public void update(double now, double targetPitchDeg, double targetRollDeg, double maxDegPerTick) {
        if (!set) {
            pitchDeg = targetPitchDeg;
            rollDeg = targetRollDeg;
            lastNow = now;
            set = true;
            return;
        }
        double dt = now - lastNow;
        if (dt <= 0) return;
        lastNow = now;
        double max = maxDegPerTick * dt;
        pitchDeg = approach(pitchDeg, targetPitchDeg, max);
        rollDeg = approach(rollDeg, targetRollDeg, max);
    }

    /** À plat, sans rotation bornée au prochain {@link #update} (interrupteur coupé, téléportation). */
    public void reset() {
        pitchDeg = 0;
        rollDeg = 0;
        set = false;
    }

    /** Tangage affiché, degrés : positif = museau levé. */
    public double pitchDeg() { return pitchDeg; }
    /** Roulis affiché, degrés : positif = flanc droit plus haut. */
    public double rollDeg() { return rollDeg; }

    private static double clamp(double deg) {
        return deg > MAX_TILT_DEG ? MAX_TILT_DEG : (deg < -MAX_TILT_DEG ? -MAX_TILT_DEG : deg);
    }

    private static double approach(double cur, double target, double max) {
        double diff = target - cur;
        return Math.abs(diff) <= max ? target : cur + Math.copySign(max, diff);
    }
}
