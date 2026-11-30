package graphics;

/**
 * Choix de l'allure d'un quadrupède par le nombre de Froude {@code v² / (g·h)}
 * (Alexander, 1984 : les transitions d'allure tombent à un Froude à peu près
 * constant, quelle que soit la taille de l'animal). Rendu seul : l'IA ne le lit
 * jamais.
 *
 * <p>Les allures sont rangées de la plus lente à la plus rapide (loup : pas,
 * trot, galop) ; {@code thresholds[i]} est le Froude de la transition entre
 * l'allure {@code i} et l'allure {@code i + 1}. Hystérésis de ±{@link #HYSTERESIS} :
 * on monte au-dessus de {@code seuil × 1,15}, on redescend sous {@code seuil × 0,85},
 * pour qu'une vitesse au bord d'un seuil (pénalité d'altitude qui varie d'une case à
 * l'autre) ne fasse pas battre l'allure.
 *
 * <p>Unités : v en cases par seconde de jeu, h (hauteur de hanche) en cases, g en
 * cases par seconde² ({@link #G_CELLS_PER_S2}, calé sur le loup : voir sa valeur).
 * Une seconde de jeu = {@code simulationHz} ticks : la cadence et l'allure suivent la
 * vitesse à l'écran.
 *
 * <p>Sans OpenGL, testable seul.
 */
public final class GaitSelector {

    /**
     * g calé sur le loup (lot 6) : à {@code displaySize} 1, hanche 0,36 case et
     * 20 Hz, ses vitesses par défaut (pas 2,2, trot 6,7, galop 10 cases/s) donnent
     * des Froude de 0,19, 1,67 et 3,75 : chacun à au moins ×1,5 d'un seuil (0,5 et
     * 2,5), très au-delà de l'hystérésis. 74 centre le trot entre les deux seuils en
     * échelle logarithmique (le couple trot-galop, à ×2,25 seulement, est le plus serré).
     * Transitions à la vitesse (hystérésis comprise) : pas → trot à 3,9 cases/s,
     * trot → galop à 8,8 ; retour au trot sous 7,5, au pas sous 3,4.
     */
    public static final double G_CELLS_PER_S2 = 74.0;

    /** Seuils de Froude du loup : pas → trot, trot → galop. */
    public static final double[] QUADRUPED_THRESHOLDS = { 0.5, 2.5 };

    /** Demi-largeur relative de la bande d'hystérésis autour de chaque seuil. */
    public static final double HYSTERESIS = 0.15;

    private final double[] thresholds;
    private int gait = -1;   // -1 : aucune vitesse vue encore

    /** @param thresholds seuils de Froude croissants, un de moins que d'allures */
    public GaitSelector(double... thresholds) {
        for (int i = 1; i < thresholds.length; i++) {
            if (!(thresholds[i] > thresholds[i - 1])) throw new IllegalArgumentException("seuils non croissants");
        }
        this.thresholds = thresholds.clone();
    }

    /** Nombre d'allures. */
    public int count() { return thresholds.length + 1; }

    /** Nombre de Froude d'une vitesse {@code v} (cases/s) pour une hanche {@code hip} (cases). */
    public static double froude(double vCellsPerSec, double hipCells) {
        if (!(hipCells > 0)) return 0;
        return vCellsPerSec * vCellsPerSec / (G_CELLS_PER_S2 * hipCells);
    }

    /**
     * Allure pour ce Froude, avec hystérésis par rapport à l'allure courante ; la
     * première vitesse vue se classe sans hystérésis. Peut sauter plusieurs allures
     * d'un coup : c'est l'animateur qui les enchaîne une à une.
     */
    public int update(double froude) {
        if (gait < 0) {
            gait = classify(froude);
            return gait;
        }
        while (gait < thresholds.length && froude > thresholds[gait] * (1 + HYSTERESIS)) gait++;
        while (gait > 0 && froude < thresholds[gait - 1] * (1 - HYSTERESIS)) gait--;
        return gait;
    }

    /** Allure courante, -1 si aucune vitesse n'a encore été vue. */
    public int gait() { return gait; }

    /** Allure sans hystérésis : nombre de seuils franchis. */
    public int classify(double froude) {
        int g = 0;
        while (g < thresholds.length && froude > thresholds[g]) g++;
        return g;
    }
}
