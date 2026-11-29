package graphics;

import java.util.List;

import loader.AnimationClip;
import loader.Pose;
import loader.Skeleton;

/**
 * Animation du squelette d'un agent, au rendu seul (l'IA ne la lit jamais).
 * Version minimale du lot 5 : clip {@code idle} à l'arrêt, {@code walk} dès que
 * la pose rendue avance, fondu de {@link #FADE_SEC} entre les deux (le poids de
 * la marche suit la cible à vitesse constante, donc un aller-retour en plein
 * fondu reste continu). Chaque clip joue à sa durée native ; la cadence calée
 * sur la vitesse (foulée sans glissement) et les allures viennent au lot 6.
 *
 * <p>Temps : {@code Δnow / ticksParSeconde}, où {@code now} est le temps rendu en
 * ticks ({@code Landscape.updateAgentPoses}) : figé en pause, ×8 en accéléré,
 * image par image en {@code gif} et {@code motion}. Un pas de plus d'une seconde
 * (saut de jour par {@code n}) est borné à une seconde. Phase initiale tirée de
 * l'identifiant de l'agent, pour que deux loups ne battent pas à l'unisson.
 *
 * <p>Sans OpenGL : testable sur les vrais GLB par {@code GLBData}.
 */
public final class AgentAnimator {

    /** Durée d'un fondu entre deux clips, en secondes. */
    public static final float FADE_SEC = 0.25f;
    /** Au-dessus de cette vitesse rendue (cases par tick), l'agent marche. */
    public static final double MOVING_CELLS_PER_TICK = 0.01;
    /** Pas de temps maximal d'une frame, en secondes. */
    private static final double MAX_DT_SEC = 1.0;

    private final AnimationClip idle, walk;
    private final Pose pose, poseIdle, poseWalk;
    private double idlePhase, walkPhase;
    private float walkWeight = 0f;
    private double lastNow = Double.NaN;

    private AgentAnimator(Skeleton skeleton, AnimationClip idle, AnimationClip walk, int seed) {
        this.idle = idle;
        this.walk = walk;
        this.pose = new Pose(skeleton);
        this.poseIdle = new Pose(skeleton);
        this.poseWalk = new Pose(skeleton);
        // Suite de Weyl (nombre d'or) : phases bien réparties d'un agent à l'autre.
        double g = 0.6180339887498949;
        this.idlePhase = frac(seed * g);
        this.walkPhase = frac(seed * g + 0.5);
        pose.sample(idle, idlePhase);
    }

    /**
     * Animateur d'un modèle, ou null s'il n'a pas de squelette ou pas les clips
     * {@code idle} et {@code walk}.
     * @param seed identifiant de l'agent (phase initiale)
     */
    public static AgentAnimator create(Skeleton skeleton, List<AnimationClip> clips, int seed) {
        if (skeleton == null || clips == null) return null;
        AnimationClip idle = find(clips, "idle"), walk = find(clips, "walk");
        if (idle == null || walk == null || !(idle.duration > 0f) || !(walk.duration > 0f)) return null;
        return new AgentAnimator(skeleton, idle, walk, seed);
    }

    /**
     * Avance l'animation jusqu'au temps rendu {@code now} (ticks) et recalcule la
     * pose. Une fois par agent et par frame.
     * @param ticksPerSecond {@code simulationHz}
     * @param speedCellsPerTick vitesse rendue de l'agent (cases par tick)
     */
    public void advance(double now, double ticksPerSecond, double speedCellsPerTick) {
        double dt = 0;
        if (!Double.isNaN(lastNow) && ticksPerSecond > 0) {
            dt = (now - lastNow) / ticksPerSecond;
            if (!(dt > 0)) dt = 0;
            else if (dt > MAX_DT_SEC) dt = MAX_DT_SEC;
        }
        lastNow = now;

        float target = (speedCellsPerTick > MOVING_CELLS_PER_TICK) ? 1f : 0f;
        float step = (float) (dt / FADE_SEC);
        if (walkWeight < target) walkWeight = Math.min(target, walkWeight + step);
        else if (walkWeight > target) walkWeight = Math.max(target, walkWeight - step);

        idlePhase = frac(idlePhase + dt / idle.duration);
        walkPhase = frac(walkPhase + dt / walk.duration);

        if (walkWeight <= 0f) pose.sample(idle, idlePhase);
        else if (walkWeight >= 1f) pose.sample(walk, walkPhase);
        else {
            poseIdle.sample(idle, idlePhase);
            poseWalk.sample(walk, walkPhase);
            pose.blend(poseIdle, poseWalk, walkWeight);
        }
    }

    /** Pose de la frame (calculée par {@link #advance}). */
    public Pose pose() { return pose; }

    /** Poids de la marche dans la pose, de 0 (idle) à 1 (walk). */
    public float walkWeight() { return walkWeight; }

    public double idlePhase() { return idlePhase; }
    public double walkPhase() { return walkPhase; }

    private static AnimationClip find(List<AnimationClip> clips, String name) {
        for (AnimationClip c : clips) if (c.name.equals(name)) return c;
        return null;
    }

    private static double frac(double v) {
        double f = v - Math.floor(v);
        return (f >= 1.0) ? 0.0 : f;
    }
}
