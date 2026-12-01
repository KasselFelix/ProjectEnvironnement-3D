package graphics;

import java.util.List;

import loader.AnimationClip;
import loader.Pose;
import loader.Skeleton;

/**
 * Animation du squelette d'un agent, au rendu seul (l'IA ne la lit jamais).
 *
 * <p><b>Idle ou locomotion.</b> Clip {@code idle} à l'arrêt, locomotion dès que la
 * pose rendue avance (vitesse rendue au-dessus de {@link #MOVING_CELLS_PER_TICK}) ;
 * fondu de {@link #FADE_SEC} entre les deux (le poids suit la cible à vitesse
 * constante : un aller-retour en plein fondu reste continu). Le pas en cours se finit
 * avant l'idle, puisque la vitesse rendue ne tombe qu'en bout de segment.
 *
 * <p><b>Allures.</b> Les clips de locomotion du {@link GaitRig} (loup : walk, trot,
 * gallop) sont choisis par {@link GaitSelector} sur la vitesse <em>effective</em> du
 * dernier tour en mouvement (pénalités d'altitude, d'eau, de froid et de vent
 * comprises), jamais sur l'état de l'IA. Une allure ne se saute pas : de walk à gallop,
 * l'animateur passe par trot, un fondu de {@link #FADE_SEC} chacun ; une cible qui
 * s'inverse en plein fondu le fait repartir en arrière depuis le poids atteint. À
 * l'arrêt complet (poids de locomotion nul), l'allure se pose d'un coup sur la cible.
 *
 * <p><b>Phase commune et cadence.</b> Les clips de locomotion partagent une phase
 * (0 = contact de la patte arrière gauche, convention des clips) : un fondu d'allure
 * mélange deux poses au même instant de la foulée. Elle avance de
 * {@code vitesse rendue / foulée} cycles par seconde, foulée = mélange des foulées des
 * deux allures du fondu × échelle du rig × {@code displaySize} : chaque patte en appui
 * recule à la vitesse du sol, sans glissement. Plafond de cadence optionnel (0 = aucun) :
 * au-delà, les pattes glissent mais battent moins vite.
 *
 * <p><b>Temps.</b> {@code Δnow / ticksParSeconde}, où {@code now} est le temps rendu en
 * ticks ({@code Landscape.updateAgentPoses}) : figé en pause, ×8 en accéléré, image par
 * image en {@code gif} et {@code motion}. Un pas de plus d'une seconde (saut de jour par
 * {@code n}) est borné à une seconde. Phases initiales tirées de l'identifiant de
 * l'agent, pour que deux loups ne battent pas à l'unisson.
 *
 * <p><b>Cache de poses.</b> Quand la pose joue un clip seul (idle seul, ou une allure
 * posée à plein poids), {@link #pureClip()} et {@link #purePhase()} le disent : le
 * dessin rejoue alors la phase cuite la plus proche ({@code GLBModel.drawAnimated}) ;
 * pendant un fondu, {@link #pureClip()} est null et la pose est skinnée. Phases cuites
 * par clip : {@link #cachePhases}.
 *
 * <p><b>Niveau de détail.</b> Un agent trop petit à l'écran ({@link #nearDetail},
 * seuil {@code SimulationConfig.animLodPx}, hystérésis de {@link #LOD_HYSTERESIS})
 * se fond vers la pose de repos en {@link #FADE_SEC}, puis {@link #atRest()} : le
 * dessin rejoue la display list de repos, sans pose calculée ni skinning. Les phases
 * et l'allure continuent d'avancer : au retour, l'animation repart d'un fondu. Un
 * agent hors de l'écran ({@link #setOffScreen()}) passe au repos sans fondu et en
 * revient sans fondu : personne ne le voit. En pause (temps figé), le fondu se pose
 * d'un coup sur sa cible.
 *
 * <p>Sans OpenGL : testable sur les vrais GLB par {@code GLBData}.
 */
public final class AgentAnimator {

    /** Durée d'un fondu (idle ↔ locomotion, ou d'une allure à la voisine), en secondes. */
    public static final float FADE_SEC = 0.25f;
    /** Au-dessus de cette vitesse rendue (cases par tick), l'agent est en locomotion. */
    public static final double MOVING_CELLS_PER_TICK = 0.01;
    /**
     * Phases cuites par cycle d'un clip de locomotion : sa durée de lecture suit la
     * vitesse ; au plafond de cadence par défaut (1,5 Hz), 48 poses par seconde.
     */
    public static final int LOCO_CACHE_PHASES = 32;
    /** Poses cuites par seconde de jeu pour idle, joué à sa durée native. */
    public static final double IDLE_CACHE_POSES_PER_SEC = 24;
    /**
     * Hystérésis du niveau de détail : un agent animé passe au repos sous le seuil
     * de pixels, et ne repasse animé qu'au-dessus du seuil × (1 + 0,2).
     */
    public static final double LOD_HYSTERESIS = 0.2;
    /** Pas de temps maximal d'une frame, en secondes. */
    private static final double MAX_DT_SEC = 1.0;

    /**
     * Table du rig d'une espèce : clips de locomotion de la plus lente à la plus
     * rapide, foulée de chacun (distance du corps par cycle, unités du modèle),
     * hauteur de hanche au repos (unités du modèle), échelle du modèle en cases par
     * unité à {@code displaySize} 1, seuils de Froude entre allures voisines.
     */
    public record GaitRig(double scale, double hip, String[] clips, double[] strides, double[] froudeThresholds) {
        public GaitRig {
            if (clips.length == 0 || clips.length != strides.length || froudeThresholds.length != clips.length - 1)
                throw new IllegalArgumentException("rig incohérent");
            for (double s : strides) if (!(s > 0)) throw new IllegalArgumentException("foulée nulle");
        }
    }

    private final AnimationClip idle;
    private final AnimationClip[] loco;
    private final double[] strides;
    private final GaitRig rig;
    private final GaitSelector selector;
    private final Pose pose, poseIdle, poseA, poseB, poseLoco, poseRest;

    private double idlePhase, locoPhase;
    private float locoWeight = 0f;
    // Fondu d'allure : de gaitFrom à gaitTo, avancement gaitFade (1 = posé sur gaitTo).
    private int gaitFrom = 0, gaitTo = 0;
    private float gaitFade = 1f;
    private double cadenceHz = 0;
    // Clip joué seul par la pose de la frame (null pendant un fondu) et sa phase.
    private AnimationClip pureClip;
    private double purePhase;
    private double lastNow = Double.NaN;
    // Niveau de détail : cible (proche = animé), poids de l'animation (0 = repos).
    private boolean detailNear = true;
    private float detail = 1f;
    private boolean offScreen = false;

    private AgentAnimator(Skeleton skeleton, AnimationClip idle, AnimationClip[] loco, GaitRig rig, int seed) {
        this.idle = idle;
        this.loco = loco;
        this.rig = rig;
        this.strides = rig.strides().clone();
        this.selector = new GaitSelector(rig.froudeThresholds());
        this.pose = new Pose(skeleton);
        this.poseIdle = new Pose(skeleton);
        this.poseA = new Pose(skeleton);
        this.poseB = new Pose(skeleton);
        this.poseLoco = new Pose(skeleton);
        this.poseRest = new Pose(skeleton);
        // Suite de Weyl (nombre d'or) : phases bien réparties d'un agent à l'autre.
        double g = 0.6180339887498949;
        this.idlePhase = frac(seed * g);
        this.locoPhase = frac(seed * g + 0.5);
        pose.sample(idle, idlePhase);
        pureClip = idle;
        purePhase = idlePhase;
    }

    /**
     * Phases à cuire par clip pour ce rig ({@code GLBModel.bakePoseCache}) : idle à
     * {@link #IDLE_CACHE_POSES_PER_SEC} poses par seconde de sa durée, chaque clip de
     * locomotion à {@link #LOCO_CACHE_PHASES} par cycle.
     * @param idleDurationSec durée native d'idle (secondes), 0 si inconnue
     */
    public static java.util.Map<String, Integer> cachePhases(GaitRig rig, double idleDurationSec) {
        java.util.Map<String, Integer> m = new java.util.LinkedHashMap<String, Integer>();
        m.put("idle", Math.max(LOCO_CACHE_PHASES, (int) Math.ceil(idleDurationSec * IDLE_CACHE_POSES_PER_SEC)));
        for (String c : rig.clips()) m.put(c, LOCO_CACHE_PHASES);
        return m;
    }

    /**
     * Niveau de détail, avec hystérésis : l'agent reste (ou devient) animé si sa taille
     * à l'écran atteint {@code lodPx} (animé jusque-là) ou {@code lodPx × (1 +}
     * {@link #LOD_HYSTERESIS}{@code )} (au repos jusque-là). {@code lodPx ≤ 0} : toujours animé.
     * @param wasNear état précédent (vrai = animé)
     * @param px taille du modèle à l'écran, en pixels
     */
    public static boolean nearDetail(boolean wasNear, double px, double lodPx) {
        if (!(lodPx > 0)) return true;
        return px >= (wasNear ? lodPx : lodPx * (1 + LOD_HYSTERESIS));
    }

    /**
     * Cible du niveau de détail pour les frames suivantes (vrai = animé). Juste après
     * {@link #setOffScreen()}, l'agent revient à l'écran : le poids se pose d'un coup
     * sur la cible (le fondu vers le repos n'a été vu de personne, celui du retour
     * montrerait l'animal figé en entrant dans le cadre).
     */
    public void setDetailNear(boolean near) {
        detailNear = near;
        if (offScreen) {
            offScreen = false;
            detail = near ? 1f : 0f;
        }
    }

    /**
     * Agent hors de l'écran (culling) : au repos tout de suite, sans fondu, donc ni
     * pose ni skinning tant qu'il n'est pas redessiné. Phases et allure continuent
     * d'avancer. La cible du niveau de détail ({@link #detailNear()}) est gardée : au
     * retour, l'hystérésis part de l'état d'avant la sortie. Le retour passe par
     * {@link #setDetailNear}, puis {@link #refreshPose()} pour la frame en cours.
     */
    public void setOffScreen() {
        offScreen = true;
        detail = 0f;
    }

    /**
     * Recalcule la pose aux phases courantes, sans avancer le temps : pour un agent
     * revenu à l'écran après {@link #advance} de la frame (sinon dessiné une frame au
     * repos). Ne fait rien au repos.
     */
    public void refreshPose() {
        pureClip = null;
        if (detail <= 0f) return;
        computePose();
        if (detail < 1f) {
            pose.blend(poseRest, pose, detail);
            pureClip = null;
        }
    }

    /** Vrai entre {@link #setOffScreen()} et le {@link #setDetailNear} suivant. */
    public boolean offScreen() { return offScreen; }
    /** Cible courante du niveau de détail (vrai = animé). */
    public boolean detailNear() { return detailNear; }
    /** Poids de l'animation dans la pose, de 0 (repos) à 1 (animée). */
    public float detailWeight() { return detail; }
    /**
     * Vrai quand le fondu vers le repos est fini : {@link #pose()} n'est plus calculée,
     * le dessin rejoue la display list de repos.
     */
    public boolean atRest() { return detail <= 0f; }

    /**
     * Animateur d'un modèle, ou null s'il n'a pas de squelette, pas de rig, ou s'il lui
     * manque {@code idle} ou un clip de locomotion du rig.
     * @param seed identifiant de l'agent (phase initiale)
     */
    public static AgentAnimator create(Skeleton skeleton, List<AnimationClip> clips, GaitRig rig, int seed) {
        if (skeleton == null || clips == null || rig == null) return null;
        AnimationClip idle = find(clips, "idle");
        if (idle == null || !(idle.duration > 0f)) return null;
        AnimationClip[] loco = new AnimationClip[rig.clips().length];
        for (int i = 0; i < loco.length; i++) {
            loco[i] = find(clips, rig.clips()[i]);
            if (loco[i] == null || !(loco[i].duration > 0f)) return null;
        }
        return new AgentAnimator(skeleton, idle, loco, rig, seed);
    }

    /**
     * Avance l'animation jusqu'au temps rendu {@code now} (ticks) et recalcule la
     * pose. Une fois par agent et par frame.
     * @param ticksPerSecond {@code simulationHz}
     * @param renderSpeed vitesse rendue (cases par tick) : idle et cadence
     * @param effectiveSpeed vitesse effective du dernier tour en mouvement (cases par
     *        tick), 0 si inconnue : choix de l'allure (gardée telle quelle à 0)
     * @param size {@code displaySize()} de l'agent
     * @param cadenceCapHz plafond de cadence (cycles par seconde), 0 = aucun
     */
    public void advance(double now, double ticksPerSecond, double renderSpeed,
            double effectiveSpeed, double size, double cadenceCapHz) {
        double dt = 0;
        if (!Double.isNaN(lastNow) && ticksPerSecond > 0) {
            dt = (now - lastNow) / ticksPerSecond;
            if (!(dt > 0)) dt = 0;
            else if (dt > MAX_DT_SEC) dt = MAX_DT_SEC;
        }
        lastNow = now;
        double scale = rig.scale() * (size > 0 ? size : 1);
        float step = (float) (dt / FADE_SEC);

        // Allure visée, sur la vitesse effective (cases/s, hanche en cases).
        int target = -1;
        if (effectiveSpeed > 0 && ticksPerSecond > 0) {
            target = selector.update(GaitSelector.froude(effectiveSpeed * ticksPerSecond, rig.hip() * scale));
        }
        if (target >= 0) {
            if (locoWeight <= 0f) {
                // À l'arrêt complet, aucune allure n'est visible : on se pose sur la cible.
                gaitFrom = gaitTo = target;
                gaitFade = 1f;
            } else if (gaitFade < 1f && (target - gaitTo) * (gaitTo - gaitFrom) < 0) {
                // La cible repasse du côté de gaitFrom : demi-tour depuis le poids atteint.
                int t = gaitFrom; gaitFrom = gaitTo; gaitTo = t;
                gaitFade = 1f - gaitFade;
            }
        }
        if (gaitFade < 1f) {
            gaitFade = gaitFade + step;
            if (gaitFade > 1f - 1e-6f) gaitFade = 1f;   // 5 × 0,2f ne fait pas toujours 1
        }
        if (gaitFade >= 1f) {
            gaitFrom = gaitTo;
            if (target >= 0 && target != gaitTo) {
                gaitTo += Integer.signum(target - gaitTo);   // une allure à la fois
                gaitFade = 0f;
            }
        }

        // Idle ↔ locomotion, sur la vitesse rendue.
        float locoTarget = (renderSpeed > MOVING_CELLS_PER_TICK) ? 1f : 0f;
        if (locoWeight < locoTarget) locoWeight = Math.min(locoTarget, locoWeight + step);
        else if (locoWeight > locoTarget) locoWeight = Math.max(locoTarget, locoWeight - step);

        // Cadence : foulée du mélange en cours, à l'échelle de l'agent.
        double stride = (strides[gaitFrom] + (strides[gaitTo] - strides[gaitFrom]) * gaitFade) * scale;
        double v = (renderSpeed > 0 ? renderSpeed : 0) * ticksPerSecond;
        cadenceHz = v / stride;
        if (cadenceCapHz > 0 && cadenceHz > cadenceCapHz) cadenceHz = cadenceCapHz;

        idlePhase = frac(idlePhase + dt / idle.duration);
        locoPhase = frac(locoPhase + dt * cadenceHz);

        // Niveau de détail : fondu vers le repos, puis plus de pose du tout. Hors écran,
        // au repos. Temps figé (pause) : le fondu se pose sur sa cible, sinon un agent pris
        // en plein fondu serait skinné toute la pause, ou resterait au repos au zoom.
        if (offScreen) detail = 0f;
        else if (!(dt > 0)) detail = detailNear ? 1f : 0f;
        else if (detailNear) detail = Math.min(1f, detail + step);
        else detail = Math.max(0f, detail - step);
        if (detail < 1e-6f) detail = 0f;               // 0,8 − 4 × 0,2f ne fait pas toujours 0
        else if (detail > 1f - 1e-6f) detail = 1f;
        refreshPose();
    }

    /** Pose : locomotion (mélange d'allures), puis mélange avec idle. */
    private void computePose() {
        if (locoWeight <= 0f) {
            pose.sample(idle, idlePhase);
            pureClip = idle;
            purePhase = idlePhase;
            return;
        }
        Pose locoPose = (locoWeight >= 1f) ? pose : poseLoco;
        if (gaitFade >= 1f || gaitFrom == gaitTo) {
            locoPose.sample(loco[gaitTo], locoPhase);
            if (locoPose == pose) { pureClip = loco[gaitTo]; purePhase = locoPhase; }
        } else {
            poseA.sample(loco[gaitFrom], locoPhase);
            poseB.sample(loco[gaitTo], locoPhase);
            locoPose.blend(poseA, poseB, gaitFade);
        }
        if (locoPose != pose) {
            poseIdle.sample(idle, idlePhase);
            pose.blend(poseIdle, locoPose, locoWeight);
        }
    }

    /** Pose de la frame (calculée par {@link #advance}). */
    public Pose pose() { return pose; }

    /**
     * Clip que la pose de la frame joue seul (idle, ou une allure à plein poids hors
     * fondu), null pendant un fondu : le dessin peut alors rejouer une pose cuite.
     */
    public AnimationClip pureClip() { return pureClip; }
    /** Phase de {@link #pureClip()} dans [0, 1) (sans objet s'il est null). */
    public double purePhase() { return purePhase; }

    /** Poids de la locomotion dans la pose, de 0 (idle) à 1. */
    public float locoWeight() { return locoWeight; }
    /** Phase commune des clips de locomotion, dans [0, 1). */
    public double locoPhase() { return locoPhase; }
    public double idlePhase() { return idlePhase; }

    /** Allure de départ du fondu en cours (indice dans le rig) ; égale à {@link #gaitTo()} hors fondu. */
    public int gaitFrom() { return gaitFrom; }
    /** Allure d'arrivée du fondu en cours, ou allure posée. */
    public int gaitTo() { return gaitTo; }
    /** Avancement du fondu d'allure, 1 = posé sur {@link #gaitTo()}. */
    public float gaitFade() { return gaitFade; }
    /** Allure posée ou visée, nommée comme son clip. */
    public String gaitName() { return rig.clips()[gaitTo]; }
    /** Cadence de la dernière frame, en cycles de foulée par seconde de jeu (plafond appliqué). */
    public double cadenceHz() { return cadenceHz; }

    /** Résumé lisible (journal du mode motion). */
    public String describe() {
        String g = (gaitFade >= 1f || gaitFrom == gaitTo) ? rig.clips()[gaitTo]
                : String.format(java.util.Locale.ROOT, "%s>%s(%.2f)", rig.clips()[gaitFrom], rig.clips()[gaitTo], gaitFade);
        return String.format(java.util.Locale.ROOT, "allure=%s loco=%.2f phase=%.3f cadence=%.2fHz detail=%.2f",
                g, locoWeight, locoPhase, cadenceHz, detail);
    }

    private static AnimationClip find(List<AnimationClip> clips, String name) {
        for (AnimationClip c : clips) if (c.name.equals(name)) return c;
        return null;
    }

    private static double frac(double v) {
        double f = v - Math.floor(v);
        return (f >= 1.0) ? 0.0 : f;
    }
}
