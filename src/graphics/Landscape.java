// ### WORLD OF CELLS ### 
// created by nicolas.bredeche(at)upmc.fr
// date of creation: 2013-1-12

package graphics;

import worlds.*;

import java.awt.*;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import javax.media.opengl.*;
import javax.media.opengl.fixedfunc.*;

import agents.Agent;
import cellularautomata.ecosystem.LavaCA;
import worlds.WorldOfCells;
import ui.AgentInfoPanel;
import ui.CarcassInfoPanel;
import ui.Hud;
import ui.InGameMenu;
import ui.LaunchMenu;
import ui.PopulationGraph;
import ui.ConfigPresets;
import ui.SimulationConfig;
import ui.UiRenderer;

import com.jogamp.opengl.util.Animator;
import com.jogamp.opengl.util.awt.Screenshot;

// NEWT (fenêtrage natif JOGL) — remplace AWT GLCanvas/Frame pour permettre le
// masquage + verrouillage du curseur (setPointerVisible/confinePointer/warpPointer),
// impossibles via AWT sur WSLg/XWayland.
import com.jogamp.newt.opengl.GLWindow;
import com.jogamp.newt.event.KeyEvent;
import com.jogamp.newt.event.KeyListener;
import com.jogamp.newt.event.MouseEvent;
import com.jogamp.newt.event.MouseListener;
import com.jogamp.newt.event.WindowEvent;
import com.jogamp.opengl.util.texture.Texture;
import com.jogamp.opengl.util.texture.TextureIO;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;

import javax.media.opengl.GL;
import javax.media.opengl.GLAutoDrawable;
import javax.media.opengl.GLCapabilities;
import javax.media.opengl.GLEventListener;


import landscapegenerator.LoadFromFileLandscape;
import landscapegenerator.PerlinNoiseLandscapeGenerator;


/**
 * Self-contained code 
 * displaying a landscape generated with Perlin noise
 */
public class Landscape implements GLEventListener, KeyListener, MouseListener {
	
		private World _myWorld; 
	
		private static GLCapabilities caps;  // GO FAST ???
	
		static boolean MY_LIGHT_RENDERING = true; 
		static boolean MY_LIGHT_RENDERING_HIGHT = false; // true: nicer but slower

		// (Anciennement SMOOTH_AT_BORDER : feature désactivée et supprimée — le tore est maintenant
		// continu nativement grâce au bruit de Perlin tileable, donc plus besoin de masquer une jointure.)

		//final static double landscapeAltitudeRatio = 0.6; // 0.5: half mountain, half water ; 0.3: fewer water
		
		static boolean VIEW_FROM_ABOVE = true; // also deactivate altitudes
		
		static boolean DISPLAY_OBJECTS = true; // useful to deactivate if view_from_above
		
		final static boolean DISPLAY_FPS = true; // on-screen display
		
		/*
		 * benchmarking 
		 * 		Airbook (w/wo visible display) : 
		 * 			true:  frame per second  : frames per second  : 59 ; polygons per second: 966656 --- frames per second  : 82 ; polygons per second: 1343488
		 * 			false: frames per second  : 61 ; polygons per second: 999424 --- frames per second  : 254 ; polygons per second: 4161536 (!!!)
		 * 
		 * 
		 * Bonnes pratiques:
		 * - gl.Begin() ... gl.glEnd(); : faire un minimum d'appel, idealement un par iteration. (gain de 50% a 100% ici)
		 * - gl.glCullFace(GL.GL_FRONT); ... gl.glEnable(GL.GL_CULL_FACE); : si la scene le permet, reduit le nb de polyg a afficher.
		 * - TRIANGLE SPLIT permet de reduire le nombre d'appels a OpenGL (gl.begin et end)
		 * - each call to gl.glColor3f costs a lot (speed is down by two if no call!)
		 */
	
		static Animator animator;

		/** Fenêtre NEWT (fenêtrage natif JOGL), statique pour la bascule plein écran
		 *  ⇄ fenêtré (touche Échap) et le contrôle du pointeur. */
		static GLWindow glWindow;
		static boolean isFullscreen = false;
		/** FOV vertical (half-extent au plan near=1) de la caméra vue de dessus.
		 *  Réutilisé pour le cadrage auto de la fenêtre sur l'écran. */
		private static final float TOPDOWN_FH = 0.04f;
		/** Pas molette en vue de dessus : modifie la distance de vue (en cases). */
		private static final int   WHEEL_TOPDOWN_VIEW_STEP = 4;
		//  https://sites.google.com/site/justinscsstuff/jogl-tutorial-3
		//  if you use a regular Animator object instead of the FPSAnimator, your program will render as fast as possible. You can, however, limit the framerate of a regular Animator by asking the graphics driver to synchronize with the refresh rate of the display (v-sync). Because the target framerate is often the same as the refresh rate, which is often 60-75 or so, this method is a great choice as it lets the driver do the work of limiting frame changes. 
		//  However, some Intel GPUs may ignore this setting. In the init method, active v-sync as follows:
		//  add : drawable.getGL().setSwapInterval(1); in the init method
		//  then: in the main method, replace the FPSAnimator with a regular Animator.
		
		private float rotateX = 0.0f;       // yaw caméra en vue 3D libre
		private float cameraPitch = 0.0f;   // tilt vertical caméra en vue 3D libre (clic droit drag)

		// Orbit caméra autour de l'agent suivi (vue 3D + cameraFollow).
		// orbitYaw  : angle horizontal (clic gauche drag horizontal)
		// orbitPitch: angle vertical au-dessus de l'horizon (clic gauche drag vertical)
		// orbitRadius : distance caméra ↔ agent.
		// Position par défaut : derrière l'agent (yaw=0 ⇒ regarde « Nord »
		// conventionnel), assez haut (pitch=55° = vue d'au-dessus), distance
		// ~50 unités-monde.
		//
		// Le point visé est élevé au-dessus de l'agent par un offset
		// PROPORTIONNEL à orbitRadius (caméra 3e personne façon Minecraft) :
		// si l'offset était fixe, en zoomant (petit radius) il deviendrait
		// énorme relativement au champ et l'agent tomberait tout en bas de
		// l'écran. En le faisant croître/décroître avec le radius, la position
		// de l'agent à l'écran reste constante quel que soit le zoom, et la
		// caméra descend vers lui en s'approchant. focalZ = radius × ratio.
		private float orbitYaw    = 0.0f;
		private float orbitPitch  = 55.0f;
		private float orbitRadius = 50.0f;
		// Ratio calibré pour reproduire l'ancien cadrage à radius=50 (16/50≈0.32),
		// légèrement réduit pour recentrer un peu plus le sujet.
		private static final float ORBIT_FOCAL_Z_RATIO = 0.26f;
		// Plancher en unités-monde : on vise toujours au moins le haut du corps
		// (~5-6 u) même collé à l'agent, pour ne pas viser ses pieds.
		private static final float ORBIT_FOCAL_Z_MIN = 3.0f;

		// Bornes absolues du zoom (molette).
		private static final float ORBIT_RADIUS_MIN  = 1.0f;     // suivi : on peut coller l'agent pour bien voir la texture
		private static final float ORBIT_RADIUS_MAX  = 120.0f;   // suivi : dezoom max
		private static final float CAM_DIST_3D_MIN   = -300.0f;  // 3D libre : très loin
		private static final float CAM_DIST_3D_MAX   = -3.0f;    // 3D libre : très proche, ne traverse pas
		private static final float WHEEL_ORBIT_STEP  = 1.0f;     // pas fin pour cadrer l'agent de près
		private static final float WHEEL_3D_STEP     = 6.0f;

		/** Rayon de vue PROPRE à la vue de dessus (en cases), réglé à la molette.
		 *  Découplé de config.viewDistanceCells (qui pilote la 3D) → zoomer en vue
		 *  de dessus n'affecte pas la 3D. Défaut zoomé pour ne pas voir les bords. */
		private int topDownViewCells = 30;
		// Distance caméra↔point regardé en 3D libre (remplace le -130 hardcodé).
		// Modifié par la molette ; translateZ continue à gérer la hauteur.
		private float cameraDistance3D = -130.0f;

		// Sensibilités drag souris.
		private static final float PAN_SENSITIVITY   = 0.05f;
		private static final float ROT_SENSITIVITY   = 0.3f;
		private static final float ORBIT_SENSITIVITY = 0.4f;

		// State du drag souris.
		// Clic gauche : seuil DRAG_THRESHOLD_PX pour distinguer clic court
		// (= picking au release) d'un drag long (= rotation/orbit/pan).
		// Clic droit : drag immédiat pour le pan en 3D (style « agrippe le
		// sol »), sans logique de clic court.
		private boolean draggingLeft  = false;
		private boolean draggingRight = false;
		private int     lastDragX     = 0;
		private int     lastDragY     = 0;
		private int     pressX        = 0;
		private int     pressY        = 0;
		private boolean dragExceededThreshold = false;
		private static final int   DRAG_THRESHOLD_PX = 5;
		private static final float PAN_SENSITIVITY_3D = 0.08f;  // pan clic droit en 3D libre
		// Déplacement de carte au clavier (flèches / ZQSD hors pilotage), en cases
		// par seconde : touches tenues, diagonales comprises (vitesse normalisée).
		private static final double KEY_PAN_CELLS_PER_SEC = 22.0;

		/** Plan d'eau (technique des jeux) : quads à z=0 colorés par profondeur,
		 *  lighting OFF (couleur stable, pas de scintillement spéculaire selon
		 *  l'angle), assombris jour/nuit manuellement, semi-opaques, avec
		 *  polygon-offset pour ne pas z-fighter avec le fond marin peu profond.
		 *  Le terrain plonge en continu sous l'eau (fond marin) ; la ligne d'eau
		 *  est lissée per-pixel par le depth-buffer (terrain émergé qui occulte). */
		private static final float[] WATER_SHALLOW   = { 0.28f, 0.60f, 0.66f }; // bordure peu profonde (teal clair)
		private static final float[] WATER_DEEP      = { 0.03f, 0.12f, 0.26f }; // large profond (bleu nuit)
		private static final float   WATER_DEPTH_SAT = 0.55f;  // fraction de la profondeur max où on atteint WATER_DEEP
		// Opacité de l'eau dépendante de la profondeur (réaliste) : claire en faible
		// profondeur (on devine le fond), opaque au large (on ne voit plus rien).
		private static final float   WATER_ALPHA_SHALLOW = 0.42f; // bordure : on voit le fond
		private static final float   WATER_ALPHA_DEEP    = 0.97f; // large : quasi opaque

		/** Fin du brouillard de jour (= GL_FOG_END plein jour, cf. updateSunAndSky).
		 *  Sert à dériver la distance de vue par défaut. */
		private static final float FOG_END_DAY      = 380f;
		/** Marge (en cases) ajoutée au rayon de vue pour éviter tout « pop » au bord. */
		private static final int   VIEW_MARGIN_CELLS = 3;

		private float translateZ=-44.0f;//hauteur de la camera

		// V8 — secousse caméra (screen shake) déclenchée par une éruption.
		private int   shakeTicks = 0;
		private static final int SHAKE_DURATION = 32;
		private float shakeMag = 0f;
		/** Déclenche une secousse caméra d'amplitude {@code mag} (unités-monde). */
		private void triggerShake(float mag) { shakeTicks = SHAKE_DURATION; shakeMag = mag; }
		/** V8 — détection de front montant d'éruption (manuelle OU auto) pour la
		 *  secousse précurseur, et état du flash de foudre. */
		private boolean wasErupting = false;

		// L'appui long des touches caméra-Z et le pilotage d'agent sont désormais
		// gérés par le held-set de inputHandler (module input/). AWT ne déclenche
		// pas d'auto-repeat sur les modificateurs (SHIFT), donc SPACE et SHIFT sont
		// résolus en actions HELD (CAM_DOWN/CAM_UP) appliquées par frame dans
		// display() pour une descente / montée symétriques.
		private static final float CAMERA_Z_SPEED = 0.4f;

		// ===== Pilotage manuel d'agent (touche 'c') =====
		// Les directions maintenues (AGENT_FWD/BACK/LEFT/RIGHT) et la rotation
		// caméra clavier (TURN_CAM_LEFT/RIGHT) sont des actions HELD dans le
		// held-set de inputHandler. Le cap cardinal effectif (Agent.controlDir)
		// est recalculé chaque frame par updateManualControlHeading() selon la VUE.
		// Rotation au clavier en degrés par SECONDE (l'ancien 14 °/frame dépendait du
		// FPS : ~850 °/s à 60 FPS, impossible de se repérer). Pas de frame borné.
		private static final float KEY_TURN_DEG_PER_SEC = 110.0f;
		private static final double KEY_TURN_MAX_DT = 0.1;
		private long keyTurnLastNanos = 0L;
		// Agent actuellement piloté (au plus UN à la fois). Sert à relâcher le
		// précédent quand on en sélectionne / contrôle un autre.
		private agents.Agent controlledAgent = null;
		/** Appui court de déplacement en attente du tour de l'agent piloté (latchMoveTap). */
		private final Object tapLock = new Object();
		private int tapFwd = 0, tapStrafe = 0, tapTurnRef = -1;
		private boolean tapPending = false;

		// Slot de hotbar en echec (action indisponible) a faire clignoter (D5).
		private int hotbarFlashSlot = -1;
		private long hotbarFlashUntilMs = 0;
		// Slot declenche avec succes (flash vert de confirmation) + petit message "<action> !".
		private int hotbarSuccessSlot = -1;
		private long hotbarSuccessUntilMs = 0;
		private String hotbarToast = null;
		private long hotbarToastUntilMs = 0;

		// ----- Système d'input (module 1) : bindings persistés + held-set + dispatch -----
		private final input.Settings settings = new input.Settings(input.Settings.DEFAULT_PATH);
		private final input.InputHandler inputHandler = new input.InputHandler(
				settings.bindings(), this::controllingAgent, this::dispatchTap);
		// Capture souris (mouse-look 1ère personne) : via NEWT on masque le curseur
		// (setPointerVisible(false)) + on le confine (confinePointer(true)) et on le
		// recentre (warpPointer) à chaque mouvement → verrou propre au centre, sans
		// dérive ni double curseur. Le yaw/pitch vient du delta au centre.
		private boolean cursorCaptured = false;
		// Suivi du dernier point souris pour le delta RELATIF du mouse-look (robuste
		// quel que soit le timing du warp NEWT). Invalidé après chaque recentrage.
		private int lastMouseX, lastMouseY;
		private boolean haveLastMouse = false;
		public static float nHeihtCommonObj;//test
		public static float nHeihtUniqueObj;//test

		// Demande de capture d'écran (F12). Écrit depuis l'AWT EDT (keyPressed),
		// lu par le thread GL (display). volatile pour la visibilité cross-thread.
		private volatile boolean screenshotRequested = false;
		// Étiquette optionnelle du prochain fichier de capture (autoshot). Null → nom horodaté.
		private volatile String screenshotLabel = null;

		// ===== Mode autoshot (-Dautoshot) : validation visuelle non interactive =====
		// Démarre la sim, déroule un scénario chronométré (jour → éruption → nuit →
		// nuit+éruption), capture une PNG à chaque étape puis halt(0). Réutilisable
		// pour valider le Lot 2 réalisme sans piloter le clavier à la main.
		private static final String  AUTOSHOT_MODE = System.getProperty("autoshot");      // null, "true"/"top", ou "3d"
		private static final boolean AUTOSHOT = (AUTOSHOT_MODE != null);
		private static final boolean AUTOSHOT_3D = "3d".equalsIgnoreCase(AUTOSHOT_MODE); // vue perspective centrée volcan
		private static final boolean AUTOSHOT_PERF = "perf".equalsIgnoreCase(AUTOSHOT_MODE); // 3D 15 s puis quitte (avec -Dprofile=true)
		private static final boolean AUTOSHOT_SELECT = "select".equalsIgnoreCase(AUTOSHOT_MODE); // suivi agent + halo V3
		private static final boolean AUTOSHOT_MOON = "moon".equalsIgnoreCase(AUTOSHOT_MODE);   // cadrage lune V1 (balayage azimut)
		private static final boolean AUTOSHOT_RAIN = "rain".equalsIgnoreCase(AUTOSHOT_MODE);   // pluie : tint d'eau + séchage (L7)
		private static final boolean AUTOSHOT_SCENT = "scent".equalsIgnoreCase(AUTOSHOT_MODE); // overlay champ d'odeur (sous-projet A)
		private static final boolean AUTOSHOT_ODORAT = "odorat".equalsIgnoreCase(AUTOSHOT_MODE); // fiche « Odorat » loup (canaux) vs humain (anosmique) — sous-projet B
		private long autoshotStartMs = 0L;   // 0 tant que la 1re frame n'a pas tourné
		private int  autoshotStep = 0;        // index d'étape franchie
		private long odoratMark = 0L;         // horodatage (mode odorat) du tir loup → cadence le reste

		// Mode gif (-Dautoshot=gif) : séquence d'images du GIF de présentation
		// (README). Rendu « image par image » : chaque image rendue avance la
		// simulation d'un nombre FIXE de steps et le scénario est piloté par le
		// numéro d'image, pas par l'horloge réelle — le résultat ne dépend donc
		// pas du FPS de la machine. À 10 images/s dans le GIF, 2 steps par image
		// = vitesse réelle d'une simulation à 20 Hz.
		private static final boolean AUTOSHOT_GIF = "gif".equalsIgnoreCase(AUTOSHOT_MODE);
		private static final int GIF_STEPS_PER_FRAME = 2;
		private static final int GIF_WARMUP_FRAMES   = 20;  // images non capturées (mise en place)
		private static final int GIF_AERIAL_END   = 40;     // vue aérienne de jour
		private static final int GIF_FOLLOW_END   = 72;     // gros plan sur un animal
		private static final int GIF_ERUPTION_END = 102;    // éruption vue de loin
		private static final int GIF_NIGHT_END    = 136;    // tombée de la nuit sur la lave
		private static final int GIF_NIGHTFALL_FRAMES = 28; // durée du passage jour → nuit (accéléré)
		private int gifFrame = -1;          // index d'image depuis le démarrage (échauffement compris)

		// Mode motion (-Dautoshot=motion) : preuve du déplacement fluide. Suit un loup
		// en mouvement puis rend MOTION_FRAMES images « image par image » (1 step par
		// image, alpha à 0) : la pose rendue avance d'une fraction de case par image.
		// Chaque image journalise sa case, sa pose et sa fraction de tour.
		private static final boolean AUTOSHOT_MOTION = "motion".equalsIgnoreCase(AUTOSHOT_MODE);
		private static final int MOTION_FRAMES = 6;
		private static final int MOTION_SETTLE_FRAMES = 2;   // images non capturées après la prise de suivi
		private static final long MOTION_WARMUP_MS = 4000;   // simulation normale avant de choisir le loup
		private static final long MOTION_PICK_TIMEOUT_MS = 12000;
		private int motionFrame = -1;       // -1 : pas encore en image par image
		private String motionPendingLog = null;  // étiquette de l'image dont la pose est à journaliser
		private int gifItDelta = 0;         // avance d'horloge jour/nuit visée pour atteindre la nuit
		private int gifItApplied = 0;       // part de cette avance déjà ajoutée à it
		private float gifFollowYaw0 = 0f;   // orientation de départ de l'orbite du gros plan
		// Cible explicite de la prochaine capture (mode gif). Null → nom horodaté.
		private volatile File screenshotFile = null;

		// Texture de bruit grayscale tileable, modulée par la couleur de cellule
		// (sable/montagne/eau via getCellColorValue). Null si chargement échoué.
		private Texture groundTex;

		// Nombre de cellules par répétition de la texture (plus petit = motif plus
		// gros à l'écran). 1/8 = un carreau de bruit couvre 8 cellules.
		private static final float TEX_TILES_PER_CELL = 1f / 8f;

		// Normales par cellule (vertex shading sur le terrain) précalculées une fois
		// dans initLandscape() à partir de getCellHeight (grille du tore = dxView-1).
		// Dimensionnées [dxView-1][dyView-1][3] et indexées au rendu avec le MÊME
		// modulo que les hauteurs (% (dxView-1)) — sinon une fissure d'éclairage
		// balaie le sol au pan (cf. note dans precomputeNormals()).
		private float[][][] normals;

		// Couleur du ciel/brouillard recalculée chaque frame par updateSunAndSky.
		private final float[] skyColor = new float[]{0.5f, 0.7f, 0.9f, 1f};

		// Facteur de nuit ∈ [0, 1] : 0 en plein jour, 1 quand le soleil est sous
		// l'horizon. Mis à jour par updateSunAndSky, utilisé pour les étoiles
		// et les lampes lunaires.
		private float currentNightFactor = 0f;

		// Phase courante du cycle jour/nuit ∈ [0, 1) : 0=aube, 0.25=midi,
		// 0.5=crépuscule, 0.75=minuit. Pour le HUD timer + rotation étoiles.
		private float currentDayPhase = 0f;

		// Étoiles dans le ciel — positions précalculées sur une demi-sphère
		// world-space (au-dessus de l'horizon). Visibles uniquement la nuit.
		private float[][] starPositions;
		private int starListId = 0; // display list compilée dans init(gl)
		private static final int N_STARS = 150;
		private static final float STAR_RADIUS = 320f; // inside fog/clip

		// Lampes lunaires fixes : 0=bergerie, 1=wolfHome, 2-5=aléatoires sur terre.
		// Stockées comme coordonnées de cellule CA (constantes, indépendantes de
		// movingX/movingY) ; la position world-space est recalculée chaque frame
		// dans applyMoonLights pour suivre le décalage du terrain (movingX/Y).
		private int[][] moonLightCells; // [N][2] : (cellX, cellY)
		private static final int N_MOON_LIGHTS = 6;

        int it = 0;                  // horloge de SIMULATION (ticks) : pilote le cycle
                                     // jour/nuit ; n'avance qu'avec world.step() → figée
                                     // en pause, accélérée en x2/x4/x8.
        private int renderFrames = 0; // compteur de frames de RENDU, pour le calcul du FPS
        int movingIt = 0;
        int dxView;
        int dyView;

        double[][] landscape;

        int lastFpsValue = 0;

        // Dimensions du viewport courant, mises à jour dans reshape(). Servent
        // au HUD/menu/overlay 2D pour positionner leurs widgets.
        private int viewportWidth  = 1024;
        private int viewportHeight = 768;

        // Couche UI overlay (Phase 5+).
        private final UiRenderer ui  = new UiRenderer();
        private final Hud        hud = new Hud();

        // Module 1 (refonte 2026-05) : fixed-timestep découplé du framerate.
        // Remplace l'ancien `_myWorld.step()` synchro frame par un loop accumulator.
        private final TimeKeeper timeKeeper = new TimeKeeper();
        // Chronométrage par passe (-Dprofile=true) — no-op sinon.
        private final FrameProfiler profiler = new FrameProfiler();
        // Couleurs de sommet du terrain (RGB) de la frame courante — cf. passe 1a.
        private float[] vertexColorCache = new float[0];
        /** Terrain en vertex arrays (un seul glDrawElements). {@code -Dterrain.immediate=true}
         *  revient à l'ancien rendu immédiat (comparaison, ou pilote récalcitrant). */
        private final TerrainMesh terrainMesh = new TerrainMesh();
        private static final boolean TERRAIN_IMMEDIATE = Boolean.getBoolean("terrain.immediate");
        /** Eau en vertex arrays (passe 1b). {@code -Dwater.immediate=true} revient au
         *  rendu immédiat ({@link #emitWaterVertex}), lu à chaque frame. */
        private final WaterMesh waterMesh = new WaterMesh();
        // Pyramide de vue pour le culling des arbres (passe 2b).
        private final Frustum treeFrustum = new Frustum();
        // Contrôle de lecture (pause + vitesse x1/x2/x4/x8), façon lecteur vidéo.
        private final PlaybackControl playback = new PlaybackControl();

        // Menu de lancement (Phase 6 Pass B). Renseigné par le constructeur
        // Landscape(World, SimulationConfig). Si null, on saute toute la logique
        // de menu — les anciens constructeurs sans config restent compatibles.
        private SimulationConfig config = null;
        private LaunchMenu launchMenu = null;
        private InGameMenu inGameMenu = null;  // ouvert/fermé par la touche `m` (Phase 7)

        // Sélection d'agent (Phase 8). Mis à jour par le menu in-game (Enter sur
        // l'onglet AGENTS) ou par le picking 3D (clic souris).
        private Agent selectedAgent = null;
        // Index LOCAL dans l'espece de l'agent selectionne (etiquette d'affichage AgentInfoPanel),
        // PAS un index global dans world.agents.
        private int   selectedAgentIndex = -1;
        private boolean cameraFollow = false;

        // V3 — survol : position écran du curseur (toujours suivie) et agent
        // sous le pointeur (calculé chaque frame en 3D), pour la bulle d'info.
        private int hoverX = -1, hoverY = -1;
        private Agent hoverAgent = null;
        // Task 4.1 — carcasse sous le curseur (tooltip espece + poids).
        private objects.Carcass hoveredCarcass = null;
        // Task 4.2 — carcasse selectionnee (double-clic) pour la fiche detaillee.
        private objects.Carcass selectedCarcass = null;
        private final AgentInfoPanel agentInfoPanel = new AgentInfoPanel();
        private final CarcassInfoPanel carcassInfoPanel = new CarcassInfoPanel();
        private final ui.HotbarPanel hotbarPanel = new ui.HotbarPanel();
        private final PopulationGraph populationGraph = new PopulationGraph();
        private boolean showPopulationGraph = false;  // masqué au démarrage ; toggle par la touche `g`
        private final ui.Minimap minimap = new ui.Minimap();   // V7
        private boolean showMinimap = false;                   // toggle par F6

        // Focus clavier du menu in-game. Découplé d'`isOpen()` : le menu peut
        // rester visible (parqué, plus transparent) tout en laissant les
        // raccourcis du jeu actifs. Cliquer dans le panneau ou appuyer sur `m`
        // re-focalise ; cliquer en dehors du panneau défocalise.
        private boolean menuFocused = true;

        // Picking 3D : la souris pose un drapeau ; le picking est résolu côté
        // display() où les matrices GL sont valides (camera appliquée).
        private boolean pickRequested = false;
        private int pickClickX = 0;
        private int pickClickY = 0;
        // Task 4.2 — double-clic carcasse : meme pattern deferred que pickRequested.
        private boolean pickCarcassRequested = false;
        private int pickCarcassX = 0;
        private int pickCarcassY = 0;
        private final javax.media.opengl.glu.GLU pickGlu = new javax.media.opengl.glu.GLU();
        
        public static int lastItStamp = 0;
        public static long lastTimeStamp = 0;
        
        // visualization parameters
        
    	float heightFactor; //64.0f; // was: 32.0f;
        double heightBooster; // applied to landscape values. increase heights.
        // -- NOTE that this could also be achieved using heighFactor but is decomposed to enable further pre-calc of height values
        // heightFactor deals with visualization
        // heigBooster will impact landscape array content 
       
		float offset;
		float stepX;
		float stepY;
		float lenX;
		float lenY;
		
        float smoothFactor[];
        int smoothingDistanceThreshold;
        
        int movingX = 0;
        int movingY = 0;
        // Caméra suivie : décalage monde (fraction de case de la pose + ancre du
        // modèle) appliqué par un glTranslatef après les étoiles ; 0 hors suivi.
        // Recalculé à chaque frame dans display(), après updateAgentPoses.
        float followShiftX = 0f;
        float followShiftY = 0f;
        // Lu à chaque frame (-Dagents.smooth=false : rendu par cases d'aujourd'hui).
        boolean agentsSmooth = true;
        // Déplacements de pan (flèches/ZQSD + drag clic droit + molette) accumulés
        // par le THREAD D'ÉVÉNEMENTS NEWT, drainés et appliqués à movingX/movingY au
        // début de display() (THREAD DE RENDU). Sans ce découplage, un input pendant
        // que display() parcourt la grille modifiait movingX en plein milieu de la
        // frame → une partie des sommets du terrain lus avec l'ancien movingX, l'autre
        // avec le nouveau → DÉCHIRURE (« fissure ») d'une cellule, visible surtout en
        // déplacement rapide. movingX/movingY ne sont désormais écrits que par le
        // thread de rendu ; les handlers n'écrivent que ces deltas atomiques.
        // Pan en cases FRACTIONNAIRES (souris et clavier) : la partie entière va à
        // movingX/Y (grille parcourue), la fraction [0,1) passe par followShiftX/Y
        // (glTranslatef après les étoiles, comme le suivi d'agent) → glissement continu
        // au lieu de sauts d'une case.
        private final Object panLock = new Object();
        private double pendingPanX = 0, pendingPanY = 0;   // écrit par les handlers (sous panLock)
        private double panFracX = 0, panFracY = 0;         // thread de rendu seul

        /** Thread d'événements : ajoute un déplacement de caméra (en cases, fractionnaire). */
        private void queuePan(double dx, double dy) {
            synchronized (panLock) { pendingPanX += dx; pendingPanY += dy; }
        }

        
        /**
         * 
         */
        public Landscape (World __myWorld, int __dx, int __dy, double scaling, double landscapeAltitudeRatio)
        {
    		_myWorld = __myWorld;

    		landscape = PerlinNoiseLandscapeGenerator.generatePerlinNoiseLandscape(__dx,__dy,scaling,landscapeAltitudeRatio,10);
    		//landscape = RandomLandscapeGenerator.generateRandomLandscape ( __dx, __dy , scaling,landscapeAltitudeRatio);
    		
    		initLandscape();
        }

        /**
         *
         */
        public Landscape (World __myWorld, String __filename, double scaling, double landscapeAltitudeRatio)
        {
    		_myWorld = __myWorld;

    		landscape = LoadFromFileLandscape.load(__filename,scaling,landscapeAltitudeRatio);

    		initLandscape();
        }

        /**
         * Constructeur paramétré par un SimulationConfig (Phase 6).
         *
         * Choisit la source de paysage (Perlin vs PNG) et les paramètres associés
         * depuis la config, et propage la config au monde pour que les agents
         * soient construits avec les bons paramètres biologiques.
         */
        /** Sélection externe (depuis le menu in-game ou le picking). */
        public void setSelectedAgent(Agent a, int index) {
        	this.selectedAgent = a;
        	this.selectedAgentIndex = index;
        }
        public Agent getSelectedAgent() { return selectedAgent; }

        /** Espece dont la hotbar est editee dans le menu : agent pilote > selectionne > LOUP. */
        public objects.Species hotbarEditSpecies() {
        	if (controllingAgent() && controlledAgent != null) return speciesOf(controlledAgent);
        	if (selectedAgent != null) return speciesOf(selectedAgent);
        	return objects.Species.LOUP;
        }

        /** Vrai si un agent est sélectionné ET sous pilotage manuel du joueur :
         *  dans ce cas, les flèches/ZQSD dirigent l'agent au lieu de la caméra. */
        private boolean controllingAgent() {
        	return selectedAgent != null && selectedAgent.playerControlled;
        }

        /** Vrai si on pilote un agent EN VUE 3D → caméra première personne placée
         *  à l'œil de l'agent (déplacement relatif au regard, façon Minecraft). */
        private boolean firstPersonControl() {
        	return controllingAgent() && !VIEW_FROM_ABOVE && !pilotThirdPerson;
        }

        /** Pilotage en vue 3D, troisième personne : caméra en orbite derrière
         *  l'agent, au même cap que la 1re personne (yaw = rotateX), donc mêmes
         *  commandes (ZQSD relatifs au regard, A/E pour tourner). */
        private boolean thirdPersonControl() {
        	return controllingAgent() && !VIEW_FROM_ABOVE && pilotThirdPerson;
        }

        /** Pilotage en vue 3D, 1re ou 3e personne (cap caméra = rotateX). */
        private boolean pilotCamera3D() {
        	return controllingAgent() && !VIEW_FROM_ABOVE;
        }

        /** Vue du pilotage 3D : 3e personne si vrai (touche v en pilotage). Gardée
         *  d'un pilotage à l'autre tant que la fenêtre vit. */
        private boolean pilotThirdPerson = false;
        /** Plongée de la caméra 3e personne du pilotage (degrés, glisser vertical). */
        private float pilotOrbitPitch = 25.0f;

        /** Hauteur de l'œil (unités monde) au-dessus du sol de l'agent en 1ère personne. */
        private static final float FP_EYE_HEIGHT = 4.0f;

        /** Relâche le pilotage d'un agent : il reprend son comportement autonome.
         *  Garantit qu'au plus un agent est piloté à la fois. */
        private void releaseControl(agents.Agent a) {
        	if (a == null) return;
        	a.playerControlled = false;
        	a.controlDir = -1;
        	a.controlDx = 0;
        	a.controlDy = 0;
        	a.hiddenFP = false;
        	if (a == controlledAgent) controlledAgent = null;
        }

        /** Vérifie qu'un agent suivi est toujours vivant et dans le monde. */
        private boolean isAgentStillAlive(Agent a) {
        	if (a == null) return false;
        	if (!(_myWorld instanceof WorldOfCells)) return true; // pas de moyen de verifier
        	return ((WorldOfCells) _myWorld).agents.contains(a);   // toutes especes (dont ours)
        }

        /**
         * Picking : pour chaque agent vivant, projette sa position 3D en pixels
         * écran via gluProject, calcule la distance au clic, et sélectionne le
         * plus proche dans une tolérance de PICK_TOLERANCE_PX.
         *
         * Appelé en fin de display() avant le passage en mode 2D, pour que
         * GL_MODELVIEW_MATRIX et GL_PROJECTION_MATRIX reflètent encore le
         * pipeline 3D avec la caméra appliquée.
         */
        private static final double PICK_TOLERANCE_PX = 30.0;
        private void doPicking(GL2 gl) {
        	if (!(_myWorld instanceof WorldOfCells)) return;
        	WorldOfCells wc = (WorldOfCells) _myWorld;

        	double[] mv   = new double[16];
        	double[] proj = new double[16];
        	int[] view    = new int[] { 0, 0, viewportWidth, viewportHeight };
        	double[] win  = new double[3];

        	gl.glGetDoublev(GL2.GL_MODELVIEW_MATRIX, mv, 0);
        	gl.glGetDoublev(GL2.GL_PROJECTION_MATRIX, proj, 0);

        	Agent best = null;
        	int bestIndex = -1;
        	double bestDist = PICK_TOLERANCE_PX;

        	// Toutes les especes via AgentRoster (loups, moutons, humains, ours) ;
        	// bestIndex = index LOCAL dans l'espece (sert d'etiquette #index).
        	ui.AgentRoster roster = new ui.AgentRoster(wc);
        	for (ui.AgentRoster.Group g : roster.groups()) {
        		for (int i = 0; i < g.agents.size(); i++) {
        			Agent a = g.agents.get(i);
        			double d = projectAndScreenDist(a, mv, proj, view, win);
        			if (d >= 0 && d < bestDist) { best = a; bestIndex = i; bestDist = d; }
        		}
        	}

        	if (best != null) {
        		// Re-cliquer sur l'agent déjà sélectionné active le suivi
        		// caméra (raccourci pour éviter d'avoir à appuyer sur `f`).
        		if (best == selectedAgent) {
        			cameraFollow = true;
        		}
        		// Changer d'agent fait perdre le contrôle du précédent (un seul
        		// agent piloté à la fois) — il reprend son comportement autonome.
        		if (controlledAgent != null && controlledAgent != best) {
        			releaseControl(controlledAgent);
        		}
        		selectedAgent = best;
        		selectedAgentIndex = bestIndex;
        		if (inGameMenu != null) inGameMenu.syncToAgent(best);   // deplie l'espece + curseur
        	}
        }

        /**
         * Retourne la distance pixel entre la projection de l'agent et le clic,
         * ou -1 si l'agent est hors frustum (derrière la caméra ou clippé).
         */
        private double projectAndScreenDist(Agent a, double[] mv, double[] proj, int[] view, double[] win) {
        	return projectScreenDist(a, mv, proj, view, win, pickClickX, pickClickY);
        }

        /** Distance pixel entre la projection écran de l'agent et le point cible
         *  ({@code tx},{@code ty}) en coords AWT (origine haut-gauche), ou -1 si
         *  l'agent est hors frustum. Partagé par le picking (clic) et le survol. */
        private double projectScreenDist(Agent a, double[] mv, double[] proj, int[] view, double[] win,
        		double tx, double ty) {
        	boolean ok = pickGlu.gluProject(agentAnchorX(a), agentAnchorY(a), agentBodyZ(a),
        			mv, 0, proj, 0, view, 0, win, 0);
        	if (!ok) return -1;
        	if (win[2] < 0 || win[2] > 1) return -1; // hors frustum profondeur

        	double sx = win[0];
        	double sy = viewportHeight - win[1]; // Y OpenGL bottom-left → AWT top-left
        	double dx = sx - tx;
        	double dy = sy - ty;
        	return Math.sqrt(dx*dx + dy*dy);
        }

        /**
         * V3 — détermine l'agent sous le curseur (le plus proche dans une
         * tolérance), pour la bulle d'info. Doit tourner pendant que MODELVIEW
         * porte encore la caméra (même contrainte que doPicking). Stocke le
         * résultat dans {@link #hoverAgent} (null si aucun).
         */
        private void computeHoverAgent(GL2 gl) {
        	hoverAgent = null;
        	if (hoverX < 0 || !(_myWorld instanceof WorldOfCells)) return;
        	WorldOfCells wc = (WorldOfCells) _myWorld;
        	double[] mv = new double[16], proj = new double[16], win = new double[3];
        	int[] view = new int[] { 0, 0, viewportWidth, viewportHeight };
        	gl.glGetDoublev(GL2.GL_MODELVIEW_MATRIX, mv, 0);
        	gl.glGetDoublev(GL2.GL_PROJECTION_MATRIX, proj, 0);
        	double best = HOVER_TOLERANCE_PX;
        	for (Agent a : wc.agents) {
        		double d = projectScreenDist(a, mv, proj, view, win, hoverX, hoverY);
        		if (d >= 0 && d < best) { best = d; hoverAgent = a; }
        	}
        }

        /** Tolérance pixel pour le survol d'agent (bulle d'info). */
        private static final double HOVER_TOLERANCE_PX = 28.0;

        /** V3 — bulle d'info au survol : nom de l'espèce + énergie, près du curseur. */
        private void drawHoverTooltip(GL2 gl, Agent a, int mx, int my) {
        	int e = hoverEnergy(a, false), em = hoverEnergy(a, true);
        	String txt = a.getTypeName() + "  E:" + e + "/" + em;
        	int wBox = txt.length() * 6 + 12;
        	int hBox = 18;
        	int bx = Math.min(mx + 14, viewportWidth - wBox - 4);
        	int by = Math.max(2, my - 8);
        	ui.drawQuad(gl, bx, by, wBox, hBox, 0.05f, 0.07f, 0.10f, 0.88f);
        	ui.drawBorder(gl, bx, by, wBox, hBox, 0.4f, 0.7f, 1f, 1f);
        	ui.drawText(gl, bx + 6, by + 13, viewportHeight, txt, 0.85f, 0.95f, 1f);
        }

        /**
         * Task 4.1 — détermine la carcasse sous le curseur (la plus proche dans
         * une tolérance), pour le tooltip espece + poids. Doit tourner pendant que
         * MODELVIEW porte encore la caméra (même contrainte que doPicking /
         * computeHoverAgent). Stocke le résultat dans {@link #hoveredCarcass}.
         */
        private void updateHoveredCarcass(GL2 gl) {
            hoveredCarcass = null;
            if (hoverX < 0 || !(_myWorld instanceof WorldOfCells)) return;
            WorldOfCells wc = (WorldOfCells) _myWorld;
            if (wc.carcasses == null || wc.carcasses.isEmpty()) return;

            double[] mv   = new double[16];
            double[] proj = new double[16];
            int[]    view = new int[] { 0, 0, viewportWidth, viewportHeight };
            double[] win  = new double[3];
            gl.glGetDoublev(GL2.GL_MODELVIEW_MATRIX,  mv,   0);
            gl.glGetDoublev(GL2.GL_PROJECTION_MATRIX, proj, 0);

            int    w   = _myWorld.getWidth();
            int    h   = _myWorld.getHeight();
            double best = PICK_TOLERANCE_PX;

            for (objects.Carcass c : wc.carcasses) {
                // Position rendue : même formule que Carcass.displayUniqueObject
                // et projectScreenDist pour les agents (pan-offset + coin de cellule).
                int cx = c.getX(), cy = c.getY();
                int x2 = ((cx - (movingX % w)) % w + w) % w;
                int y2 = ((cy - (movingY % h)) % h + h) % h;
                double worldX = offset + x2 * stepX - lenX;
                double worldY = offset + y2 * stepY - lenY;
                // Altitude : sommet de la pile, carcasse à plat au sol.
                double worldZ = (double) _myWorld.getCellTopAltitude(cx, cy);

                boolean ok = pickGlu.gluProject(worldX, worldY, worldZ,
                        mv, 0, proj, 0, view, 0, win, 0);
                if (!ok) continue;
                if (win[2] < 0 || win[2] > 1) continue; // hors frustum

                double sx = win[0];
                double sy = viewportHeight - win[1]; // NEWT Y-flip : OpenGL bas-gauche → AWT haut-gauche
                double ddx = sx - hoverX;
                double ddy = sy - hoverY;
                double dist = Math.sqrt(ddx * ddx + ddy * ddy);
                if (dist < best) { best = dist; hoveredCarcass = c; }
            }
        }

        /**
         * Task 4.2 — picking carcasse au double-clic. Meme logique de projection que
         * updateHoveredCarcass, mais cible le point de clic (pickCarcassX/Y) au lieu
         * du curseur. Met a jour selectedCarcass.
         */
        private void doPickingCarcass(GL2 gl) {
            if (!(_myWorld instanceof WorldOfCells)) return;
            WorldOfCells wc = (WorldOfCells) _myWorld;
            if (wc.carcasses == null || wc.carcasses.isEmpty()) {
                selectedCarcass = null;
                return;
            }

            double[] mv   = new double[16];
            double[] proj = new double[16];
            int[]    view = new int[] { 0, 0, viewportWidth, viewportHeight };
            double[] win  = new double[3];
            gl.glGetDoublev(GL2.GL_MODELVIEW_MATRIX,  mv,   0);
            gl.glGetDoublev(GL2.GL_PROJECTION_MATRIX, proj, 0);

            int    w    = _myWorld.getWidth();
            int    h    = _myWorld.getHeight();
            double best = PICK_TOLERANCE_PX;
            objects.Carcass found = null;

            for (objects.Carcass c : wc.carcasses) {
                int cx = c.getX(), cy = c.getY();
                int x2 = ((cx - (movingX % w)) % w + w) % w;
                int y2 = ((cy - (movingY % h)) % h + h) % h;
                double worldX = offset + x2 * stepX - lenX;
                double worldY = offset + y2 * stepY - lenY;
                double worldZ = (double) _myWorld.getCellTopAltitude(cx, cy);

                boolean ok = pickGlu.gluProject(worldX, worldY, worldZ,
                        mv, 0, proj, 0, view, 0, win, 0);
                if (!ok) continue;
                if (win[2] < 0 || win[2] > 1) continue;

                double sx  = win[0];
                double sy  = viewportHeight - win[1];
                double ddx = sx - pickCarcassX;
                double ddy = sy - pickCarcassY;
                double dist = Math.sqrt(ddx * ddx + ddy * ddy);
                if (dist < best) { best = dist; found = c; }
            }
            // On met a jour selectedCarcass : null si aucune carcasse trouvee,
            // sinon la carcasse la plus proche. Pas de deselectionnement automatique
            // ici si found == null (un double-clic dans le vide ne change rien —
            // un simple clic hors-panneau suffit pour deselecter via pickRequested).
            if (found != null) {
                selectedCarcass = found;
                // Un double-clic sur une carcasse deselectionne l'agent pour eviter
                // que les deux fiches se chevauchent en bas-gauche.
                selectedAgent = null;
                selectedAgentIndex = -1;
            }
        }

        // ── Overlay d'odeur : couleur par espece (= fleche d'orientation) ───────
        // Index = scent.ScentKind.ordinal() {LOUP, MOUTON, HUMAIN, OURS, CARCASS}.
        // RGB repris des triangles d'orientation (Loup/Mouton/Humain/Ours).
        private static final float[][] SCENT_KIND_RGB = {
            { 1f,    0f,    0f   },  // LOUP    — rouge
            { 0f,    0f,    1f   },  // MOUTON  — bleu
            { 0f,    1f,    0f   },  // HUMAIN  — vert
            { 0.45f, 0.27f, 0.10f},  // OURS    — marron
            { 0.55f, 0.55f, 0.55f},  // CARCASS — gris
        };
        /** Sous-projet E : teinte des puffs de SÉDUCTION (magenta), distincte de
         *  la couleur d'espèce. Index virtuel = SCENT_KIND_RGB.length. */
        private static final float[] SCENT_MATING_RGB = { 1f, 0f, 1f };
        private static final int   SCENT_ALPHA_LEVELS = 5;     // paliers de transparence
        private static final float SCENT_MAX_ALPHA     = 0.6f;  // alpha du palier le plus fort
        private static final float SCENT_MIN_VISIBLE   = 0.04f; // sous ce seuil l'odeur a disparu

        // Buffers reutilises d'une frame a l'autre (zero alloc en regime debug).
        private float[] scentX, scentY, scentZ;
        private int[]   scentKindBuf, scentLvlBuf;

        /**
         * Overlay debug du champ d'odeur (sous-projet A). Chaque puff devient un
         * quad au sol, <b>colore par l'espece emettrice</b> (mêmes teintes que la
         * fleche d'orientation : loup rouge, mouton bleu, humain vert, ours marron,
         * carcasse gris) et dont la <b>transparence suit l'intensite</b> : l'odeur
         * s'efface jusqu'a disparaitre en s'estompant.
         * <p>Perf : l'alpha est quantifie en {@link #SCENT_ALPHA_LEVELS} paliers et
         * les quads sont <b>groupes par (espece, palier)</b> → un seul
         * {@code glColor4f} + un seul {@code glBegin/glEnd} par groupe (≤ kinds×levels
         * appels couleur/frame au lieu d'un par puff). {@code glColor} coûte cher sur
         * ce pipeline software (cf. note Landscape:98). Coût nul tant que l'overlay
         * est off.
         */
        /** Compétence ODORAT de l'agent piloté {@code a} allumée (overlay des odeurs sans le réglage debug). */
        private static boolean scentSenseOn(agents.Agent a) {
            return a != null && a.playerControlled && a.hasKeenSmell() && a.scentSenseOn;
        }

        private void displayScentOverlay(GL2 gl) {
            // Lu une seule fois : la touche `c` (thread des événements) peut remettre
            // controlledAgent à null pendant la frame.
            agents.Agent pilot = controlledAgent;
            boolean pilotSense = scentSenseOn(pilot);
            if (!SimulationConfig.getInstance().scentDebugOverlay && !pilotSense) return;
            scent.ScentField field = _myWorld.getScentField();
            if (field.size() == 0) return;
            int now = _myWorld.getIteration();
            int w = _myWorld.getWidth(), h = _myWorld.getHeight();
            float[][] puffs = pilotSense
                    ? field.debugPuffSnapshot(now, pilot.agentId)   // sans sa propre odeur
                    : field.debugPuffSnapshot(now);
            int n = puffs.length;

            // (Re)dimensionne les buffers si besoin.
            if (scentX == null || scentX.length < n) {
                scentX = new float[n]; scentY = new float[n]; scentZ = new float[n];
                scentKindBuf = new int[n]; scentLvlBuf = new int[n];
            }

            // Pre-pass : geometrie + bucket (espece, palier) par puff. Aucun appel GL.
            for (int i = 0; i < n; i++) {
                float inten = puffs[i][2];
                if (inten < SCENT_MIN_VISIBLE) { scentLvlBuf[i] = 0; continue; }  // disparu
                int cx = ((Math.round(puffs[i][0]) % w) + w) % w;
                int cy = ((Math.round(puffs[i][1]) % h) + h) % h;
                int x2 = ((cx - (movingX % w)) % w + w) % w;
                int y2 = ((cy - (movingY % h)) % h + h) % h;
                scentX[i] = (float) (offset + x2 * stepX - lenX);
                scentY[i] = (float) (offset + y2 * stepY - lenY);
                scentZ[i] = (float) _myWorld.getCellTopAltitude(cx, cy) + 0.4f;
                int k = (int) puffs[i][3];
                boolean mating = puffs[i][4] > 0.5f;             // sous-projet E
                scentKindBuf[i] = mating ? SCENT_KIND_RGB.length
                                         : ((k >= 0 && k < SCENT_KIND_RGB.length) ? k : 0);
                int lvl = (int) Math.ceil(Math.min(1f, inten) * SCENT_ALPHA_LEVELS);
                scentLvlBuf[i] = Math.max(1, Math.min(SCENT_ALPHA_LEVELS, lvl));
            }

            boolean lightingWas = gl.glIsEnabled(GL2.GL_LIGHTING);
            boolean fogWas = gl.glIsEnabled(GL2.GL_FOG);
            boolean cullWas = gl.glIsEnabled(GL.GL_CULL_FACE);
            gl.glDisable(GL2.GL_LIGHTING);
            gl.glDisable(GL2.GL_FOG);
            gl.glDisable(GL.GL_TEXTURE_2D);
            // La scene cull GL_FRONT (Landscape:1323) : un quad horizontal CCW
            // verrait sa face visible (vue de dessus) ecartee. On desactive le
            // cull pour cet overlay, puis on restaure.
            gl.glDisable(GL.GL_CULL_FACE);
            gl.glEnable(GL.GL_BLEND);
            gl.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA);
            gl.glDepthMask(false);

            float hs = (float) stepX * 0.5f;
            // Trace groupe par (espece, palier) : 1 seul glColor4f + glBegin/glEnd par groupe.
            for (int k = 0; k <= SCENT_KIND_RGB.length; k++) {       // +1 groupe = SÉDUCTION (sous-projet E)
                float[] rgb = (k < SCENT_KIND_RGB.length) ? SCENT_KIND_RGB[k] : SCENT_MATING_RGB;
                for (int L = 1; L <= SCENT_ALPHA_LEVELS; L++) {
                    float a = (float) L / SCENT_ALPHA_LEVELS * SCENT_MAX_ALPHA;
                    boolean opened = false;
                    for (int i = 0; i < n; i++) {
                        if (scentLvlBuf[i] != L || scentKindBuf[i] != k) continue;
                        if (!opened) {
                            gl.glColor4f(rgb[0], rgb[1], rgb[2], a);
                            gl.glBegin(GL2.GL_QUADS);
                            opened = true;
                        }
                        float x = scentX[i], y = scentY[i], z = scentZ[i];
                        gl.glVertex3f(x - hs, y - hs, z);
                        gl.glVertex3f(x + hs, y - hs, z);
                        gl.glVertex3f(x + hs, y + hs, z);
                        gl.glVertex3f(x - hs, y + hs, z);
                    }
                    if (opened) gl.glEnd();
                }
            }
            gl.glDepthMask(true);
            gl.glDisable(GL.GL_BLEND);
            if (cullWas) gl.glEnable(GL.GL_CULL_FACE);
            if (fogWas) gl.glEnable(GL2.GL_FOG);
            if (lightingWas) gl.glEnable(GL2.GL_LIGHTING);
        }

        /** Espece d'un agent (pour resoudre la hotbar par espece). */
        private static objects.Species speciesOf(agents.Agent a) {
            if (a instanceof agents.Loup)   return objects.Species.LOUP;
            if (a instanceof agents.Ours)   return objects.Species.OURS;
            if (a instanceof agents.Mouton) return objects.Species.MOUTON;
            return objects.Species.HUMAIN;
        }

        /** Déclenche l'action assignée au slot {@code slot} (0-8) pour l'agent piloté :
         *  exécute si réalisable (flash vert + toast de confirmation), sinon flash rouge de refus. */
        private void triggerHotbarSlot(int slot) {
            if (controlledAgent == null || slot < 0 || slot >= input.HotbarLayout.SLOTS) return;
            runHotbarAction(settings.hotbar().slot(speciesOf(controlledAgent), slot), slot);
        }

        /** Touche dédiée d'une compétence (ex. W = MARCHER) : même effet et même retour
         *  visuel que son slot ; le flash vise le slot qui la porte s'il existe. */
        private void triggerHotbarAction(input.HotbarAction act) {
            if (controlledAgent == null) return;
            objects.Species sp = speciesOf(controlledAgent);
            int slot = -1;
            for (int i = 0; i < input.HotbarLayout.SLOTS && slot < 0; i++)
                if (settings.hotbar().slot(sp, i) == act) slot = i;
            runHotbarAction(act, slot);
        }

        private void runHotbarAction(input.HotbarAction act, int slot) {
            long now = System.currentTimeMillis();
            if (act.available(controlledAgent)) {
                act.execute(controlledAgent);
                hotbarSuccessSlot = slot; hotbarSuccessUntilMs = now + 350;     // confirmation
                hotbarToast = act.isToggle()
                        ? act.label + (act.isToggledOn(controlledAgent) ? " : active" : " : desactive")
                        : act.label + " !";
                hotbarToastUntilMs = now + 900;
            } else { hotbarFlashSlot = slot; hotbarFlashUntilMs = now + 300; }   // refus
        }

        /** Map le CARACTÈRE tapé vers un slot de hotbar (0-8), ou -1. Couvre la rangée de
         *  chiffres AZERTY non-shiftée dont NEWT remonte bien le caractère (& " ' ( - _),
         *  ET les chiffres 1-9 (QWERTY, AZERTY+Maj, ou pavé numérique NumLock actif).
         *  Les touches accentuées (é è ç) remontent keyChar=0 → gérées par keyCode (cf.
         *  {@link #hotbarSlotForKeyCode}). */
        private static int hotbarSlotForChar(char c) {
            if (c >= '1' && c <= '9') return c - '1';
            switch (c) {
                case '&':  return 0;   // touche 1
                case '"':  return 2;   // touche 3
                case '\'': return 3;   // touche 4
                case '(':  return 4;   // touche 5
                case '-':  return 5;   // touche 6
                case '_':  return 7;   // touche 8
                default:   return -1;
            }
        }

        /** Map le keyCode NEWT vers un slot, pour les touches accentuées AZERTY qui ne
         *  remontent pas de caractère exploitable (keyChar=0). Les keyCode mesurés sur
         *  WSLg sont les points de code Latin-1 : é=233, è=232, ç=231 (à=224 → pas de slot,
         *  la barre s'arrête à 9). */
        private static int hotbarSlotForKeyCode(int code) {
            switch (code) {
                case 233: return 1;   // é (touche 2 = Manger par défaut)
                case 232: return 6;   // è (touche 7)
                case 231: return 8;   // ç (touche 9)
                default:  return -1;
            }
        }

        /** Étiquette d'espèce ASCII pour le tooltip carcasse. */
        private static String speciesLabel(objects.Species s) {
            switch (s) {
                case MOUTON: return "mouton";
                case LOUP:   return "loup";
                case OURS:   return "ours";
                case HUMAIN: return "humain";
                default:     return "animal";
            }
        }

        /**
         * Task 4.1 — tooltip de carcasse au survol : espece + poids, pres du curseur.
         */
        private void drawCarcassTooltip(GL2 gl, objects.Carcass c, int mx, int my) {
            String label = "Carcasse de " + speciesLabel(c.source) + " : "
                    + Math.round(c.mass) + "kg";
            int wBox = label.length() * 6 + 12;
            int hBox = 18;
            int bx = Math.min(mx + 14, viewportWidth - wBox - 4);
            int by = Math.max(2, my - 8);
            ui.drawQuad(gl, bx, by, wBox, hBox, 0.10f, 0.05f, 0.05f, 0.88f);
            ui.drawBorder(gl, bx, by, wBox, hBox, 0.8f, 0.4f, 0.3f, 1f);
            ui.drawText(gl, bx + 6, by + 13, viewportHeight, label, 0.95f, 0.80f, 0.70f);
        }

        /** Énergie (courante ou max) d'un agent, par espèce. */
        private int hoverEnergy(Agent a, boolean max) {
        	if (a instanceof agents.Loup)   return max ? ((agents.Loup) a).getEnergieMax()   : ((agents.Loup) a).getEnergie();
        	if (a instanceof agents.Mouton) return max ? (int)((agents.Mouton) a).getEnergieMax() : (int)((agents.Mouton) a).getEnergie();
        	if (a instanceof agents.Humain) return max ? ((agents.Humain) a).getEnergieMax() : ((agents.Humain) a).getEnergie();
        	if (a instanceof agents.Ours)   return max ? ((agents.Ours) a).getEnergieMax()   : ((agents.Ours) a).getEnergie();
        	return max ? 1 : 0;
        }

        /**
         * Test de visibilité écran d'un mouton (frustum culling) : projette le
         * centre du corps de l'agent avec les matrices courantes et renvoie false
         * s'il est derrière la caméra (profondeur hors [0,1]) ou hors viewport
         * élargi de {@code marginPx} (le corps du mouton peut déborder même quand
         * son centre est sorti, d'où la marge). {@code win} est un scratch buffer
         * réutilisé entre appels pour éviter d'allouer par mouton.
         */
        /**
         * V3 — dessine un cercle pulsant au sol sous l'agent sélectionné. Tracé
         * en lignes (non affectées par le cull GL_FRONT), lighting/fog/texture
         * désactivés (couleur émissive pure), état restauré après — même pattern
         * que le champ d'étoiles. Le cercle suit l'altitude du sommet de la pile.
         */
        private void drawSelectionHalo(GL2 gl, Agent a, float offset, float stepX,
                float stepY, float lenX, float lenY, int movingX, int movingY) {
        	// Sous le modèle tel que rendu (pose lissée, coin de case, cf. agentAnchorX).
        	float px = (float) agentAnchorX(a);
        	float py = (float) agentAnchorY(a);
        	// Altitude rendue (interpolée) ; posé à la surface quand l'agent nage (−1).
        	float z  = Math.max(0f, a.renderAltitude(_myWorld, nHeihtUniqueObj)) + 0.6f;
        	float r  = Math.abs(lenX) * 1.8f;

        	boolean fogWas = gl.glIsEnabled(GL2.GL_FOG);
        	boolean lightingWas = gl.glIsEnabled(GL2.GL_LIGHTING);
        	gl.glDisable(GL2.GL_LIGHTING);
        	gl.glDisable(GL2.GL_FOG);
        	gl.glDisable(GL.GL_TEXTURE_2D);

        	// Pulsation douce de la luminosité au rythme de l'itération.
        	float pulse = 0.55f + 0.45f * (float) Math.sin(_myWorld.getIteration() * 0.2);
        	gl.glColor3f(0.2f, pulse, 1f);
        	gl.glLineWidth(2.5f);
        	gl.glBegin(GL.GL_LINE_LOOP);
        	final int SEG = 32;
        	for (int k = 0; k < SEG; k++) {
        		double ang = 2.0 * Math.PI * k / SEG;
        		gl.glVertex3f(px + (float) Math.cos(ang) * r, py + (float) Math.sin(ang) * r, z);
        	}
        	gl.glEnd();
        	gl.glLineWidth(1f);

        	if (lightingWas) gl.glEnable(GL2.GL_LIGHTING);
        	if (fogWas) gl.glEnable(GL2.GL_FOG);
        }

        /**
         * V2 — fumée grise au-dessus de la lave fraîche : un panache vertical de
         * points additifs montant au-dessus de chaque cellule LAVA visible. La
         * lave la plus CHAUDE (state bas) fume le plus ; la lave immergée produit
         * une VAPEUR (teinte plus claire). Rendu en points lissés additifs, état
         * GL sauvé/restauré (non affecté par le cull). Plumes plafonnées pour le
         * coût (rendu logiciel). Animation par l'itération.
         */
        private void displayLavaSmoke(GL2 gl, float offset, float stepX, float stepY,
                float lenX, int movingX, int movingY, int[] xWin, int[] yWin) {
        	if (VIEW_FROM_ABOVE) return;
        	final int MAX_PLUMES = 90;
        	int drawn = 0;
        	int w = _myWorld.getWidth(), h = _myWorld.getHeight();
        	int it = _myWorld.getIteration();

        	boolean fogWas = gl.glIsEnabled(GL2.GL_FOG);
        	boolean lightingWas = gl.glIsEnabled(GL2.GL_LIGHTING);
        	boolean smoothWas = gl.glIsEnabled(GL2.GL_POINT_SMOOTH);
        	gl.glDisable(GL2.GL_LIGHTING);
        	gl.glDisable(GL2.GL_FOG);
        	gl.glDisable(GL.GL_TEXTURE_2D);
        	gl.glEnable(GL.GL_BLEND);
        	gl.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE);   // additif pondéré
        	gl.glEnable(GL2.GL_POINT_SMOOTH);
        	gl.glDepthMask(false);
        	gl.glPointSize(16f);   // taille fixe : glPointSize interdit dans un glBegin
        	gl.glBegin(GL.GL_POINTS);
        	for (int x = xWin[0]; x < xWin[1] && drawn < MAX_PLUMES; x++) {
        		for (int y = yWin[0]; y < yWin[1] && drawn < MAX_PLUMES; y++) {
        			int cx = (x + movingX) % w, cy = (y + movingY) % h;
        			int lava = _myWorld.getLavaCAValue(cx, cy);
        			if (lava <= 0) continue;
        			boolean submerged = _myWorld.getCellHeight(cx, cy) < 0;
        			int x2 = ((x % w) + w) % w, y2 = ((y % h) + h) % h;
        			float px = offset + x2 * stepX;
        			float py = offset + y2 * stepY;
        			float zBase = (float) _myWorld.getCellTopAltitude(cx, cy) + 1.5f;
        			// Colonne de 5 bouffées montantes, jitter horizontal animé.
        			for (int s = 0; s < 5; s++) {
        				float t = (s + ((it * 0.05f + (cx * 7 + cy * 3)) % 1f));
        				float rise = t * Math.abs(lenX) * 2.2f;
        				float jit = (float) Math.sin(it * 0.1f + s + cx) * Math.abs(lenX) * 0.4f;
        				float a = Math.max(0f, 0.5f - t * 0.09f);   // s'estompe en montant
        				if (submerged) gl.glColor4f(0.85f, 0.88f, 0.95f, a);   // vapeur claire
        				else           gl.glColor4f(0.32f, 0.30f, 0.28f, a);   // fumée grise
        				gl.glVertex3f(px + jit, py + jit * 0.5f, zBase + rise);
        			}
        			drawn++;
        		}
        	}
        	gl.glEnd();
        	gl.glPointSize(2f);
        	gl.glDepthMask(true);
        	gl.glDisable(GL.GL_BLEND);
        	if (!smoothWas) gl.glDisable(GL2.GL_POINT_SMOOTH);
        	if (fogWas) gl.glEnable(GL2.GL_FOG);
        	if (lightingWas) gl.glEnable(GL2.GL_LIGHTING);
        }

        /**
         * V2 — lueur orangée pulsante au cratère pendant l'éruption : quelques
         * gros points additifs lissés au-dessus du conduit, qui éclairent
         * visuellement le panache. Position = `LavaCA.sourceX/sourceY`. État GL
         * sauvé/restauré (additif, lighting/fog off, non affecté par le cull).
         */
        private void displayCraterGlow(GL2 gl, float offset, float stepX, float stepY,
                float lenX, int movingX, int movingY) {
        	if (VIEW_FROM_ABOVE) return;
        	int w = _myWorld.getWidth(), h = _myWorld.getHeight();
        	int cx = cellularautomata.ecosystem.LavaCA.sourceX;
        	int cy = cellularautomata.ecosystem.LavaCA.sourceY;
        	int x2 = ((cx - (movingX % w)) % w + w) % w;
        	int y2 = ((cy - (movingY % h)) % h + h) % h;
        	float px = offset + x2 * stepX;
        	float py = offset + y2 * stepY;
        	float z  = (float) _myWorld.getCellTopAltitude(cx, cy) + 2f;

        	boolean fogWas = gl.glIsEnabled(GL2.GL_FOG);
        	boolean lightingWas = gl.glIsEnabled(GL2.GL_LIGHTING);
        	boolean smoothWas = gl.glIsEnabled(GL2.GL_POINT_SMOOTH);
        	gl.glDisable(GL2.GL_LIGHTING);
        	gl.glDisable(GL2.GL_FOG);
        	gl.glDisable(GL.GL_TEXTURE_2D);
        	gl.glEnable(GL.GL_BLEND);
        	gl.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE);
        	gl.glEnable(GL2.GL_POINT_SMOOTH);
        	gl.glDepthMask(false);
        	float pulse = 0.55f + 0.45f * (float) Math.sin(_myWorld.getIteration() * 0.25);
        	gl.glPointSize(60f);
        	gl.glColor4f(1f, 0.45f, 0.08f, 0.35f * pulse);   // halo orange
        	gl.glBegin(GL.GL_POINTS); gl.glVertex3f(px, py, z); gl.glEnd();
        	gl.glPointSize(34f);
        	gl.glColor4f(1f, 0.75f, 0.25f, 0.55f * pulse);   // coeur incandescent
        	gl.glBegin(GL.GL_POINTS); gl.glVertex3f(px, py, z + Math.abs(lenX)); gl.glEnd();
        	gl.glPointSize(2f);
        	gl.glDepthMask(true);
        	gl.glDisable(GL.GL_BLEND);
        	if (!smoothWas) gl.glDisable(GL2.GL_POINT_SMOOTH);
        	if (fogWas) gl.glEnable(GL2.GL_FOG);
        	if (lightingWas) gl.glEnable(GL2.GL_LIGHTING);
        }

        /**
         * Pose rendue de chaque agent pour cette frame (une seule, lue par toutes les
         * passes) : courbe de son journal de tours au temps {@code now = itération − 1
         * + alpha} (les agents ont lu l'itération avant son incrément). Alpha vaut 0
         * en rendu image par image (modes gif et motion). {@code -Dagents.smooth=false}
         * (lu à chaque frame) revient au rendu par cases. L'animation du squelette
         * avance ici aussi, au même {@code now}, avec l'inclinaison sur la pente (case
         * de {@code stepX} unités monde ; à plat en vue de dessus, où le terrain l'est) ;
         * {@code -Dagents.anim=false} (lu à chaque frame) dessine la pose de repos
         * (display list), à plat ; {@code -Dagents.poseCache=false} skinne chaque frame
         * au lieu de rejouer les poses cuites.
         */
        private void updateAgentPoses() {
        	boolean smooth = !"false".equalsIgnoreCase(System.getProperty("agents.smooth"));
        	boolean animate = !"false".equalsIgnoreCase(System.getProperty("agents.anim"));
        	loader.GLBModel.setPoseCacheEnabled(!"false".equalsIgnoreCase(System.getProperty("agents.poseCache")));
        	agentsSmooth = smooth;
        	double alpha = frameByFrame() ? 0.0 : timeKeeper.alpha();
        	double now = _myWorld.getIteration() - 1 + alpha;
        	float normalizeHeight = (float) heightBooster * heightFactor;
        	double hz = (config != null) ? config.simulationHz : 20;
        	double cadenceCap = (config != null) ? config.animCadenceMaxHz : 0;
        	// Vue de dessus : terrain dessiné à plat (z = 0), donc agents à plat aussi.
        	double tiltCell = VIEW_FROM_ABOVE ? 0 : stepX;
        	java.util.List<Agent> list = _myWorld.agents;
        	for (int i = 0; i < list.size(); i++) {
        		list.get(i).updateRenderPose(_myWorld, now, smooth, normalizeHeight,
        				MotionTrack.DEFAULT_MAX_TURN_DEG_PER_TICK, hz, animate, cadenceCap, tiltCell);
        	}
        }

        /** Ancre monde du modèle de l'agent sur sa pose rendue : coin de case
         *  (−lenX/−lenY) pour un GLB (Loup/Mouton.displayXxxAt), centre pour un cube
         *  (Agent.displayUniqueObject : ours, humain, repli sans GLB). Partagée par le
         *  culling, le picking, le survol et le halo, pour qu'ils visent le modèle dessiné. */
        private double agentAnchorX(Agent a) {
        	return offset + a.renderX2(_myWorld, movingX) * stepX - (a.renderAnchoredAtCorner() ? lenX : 0f);
        }
        private double agentAnchorY(Agent a) {
        	return offset + a.renderY2(_myWorld, movingY) * stepY - (a.renderAnchoredAtCorner() ? lenY : 0f);
        }
        /** Centre approximatif du corps (pieds à l'altitude rendue, + 2,5). */
        private double agentBodyZ(Agent a) {
        	return Math.max(0f, a.renderAltitude(_myWorld, nHeihtUniqueObj)) + 2.5;
        }

        private boolean isAgentOnScreen(Agent a, double[] mv, double[] proj, int[] view, double[] win, double marginPx) {
        	boolean ok = pickGlu.gluProject(agentAnchorX(a), agentAnchorY(a), agentBodyZ(a),
        			mv, 0, proj, 0, view, 0, win, 0);
        	if (!ok) return false;
        	if (win[2] < 0 || win[2] > 1) return false; // derrière la caméra / clippé en profondeur

        	double sx = win[0];
        	double sy = win[1];
        	return sx >= -marginPx && sx <= viewportWidth  + marginPx
        	    && sy >= -marginPx && sy <= viewportHeight + marginPx;
        }

        /**
         * Niveau de détail de l'animation d'un agent à l'écran, appelé juste après
         * {@link #isAgentOnScreen} ({@code win} y tient la projection de son corps) :
         * taille du modèle en pixels = plus grande projection d'un segment d'une unité
         * du modèle ({@link Agent#renderModelScale}) le long de X, Y et Z monde, depuis
         * ce point. Une distance en cases ne vaudrait ni en vue de dessus (ortho) ni au
         * zoom. Sert aux frames suivantes ({@link Agent#setRenderDetail}) ; compte
         * aussi les agents animés et au repos pour la ligne perf.
         */
        private void updateAgentDetail(Agent a, double[] mv, double[] proj, int[] view, double[] win, double lodPx) {
        	if (a.anim != null) {
        		if (a.renderAnimated()) perfAnimatedDraws++; else perfRestDraws++;
        	}
        	if (!(lodPx > 0) || a.anim == null) { a.setRenderDetail(0, lodPx); return; }
        	double s = a.renderModelScale(lenX);
        	double x = agentAnchorX(a), y = agentAnchorY(a), z = agentBodyZ(a);
        	double sx = win[0], sy = win[1], best = 0;
        	boolean any = false, nearSide = false;
        	for (int axis = 0; axis < 3; axis++) {
        		double px = x + (axis == 0 ? s : 0), py = y + (axis == 1 ? s : 0), pz = z + (axis == 2 ? s : 0);
        		boolean ok = pickGlu.gluProject(px, py, pz, mv, 0, proj, 0, view, 0, lodWin, 0);
        		// Côté caméra : entre l'œil et le plan proche (profondeur < 0), ou derrière
        		// l'œil (z caméra ≥ 0 ; la projection y donne une profondeur > 1, comme
        		// au-delà du plan lointain, d'où ce test dans le repère de la caméra).
        		double eyeZ = mv[2] * px + mv[6] * py + mv[10] * pz + mv[14];
        		if ((ok && lodWin[2] < 0) || eyeZ >= 0) nearSide = true;
        		if (!ok || lodWin[2] < 0 || lodWin[2] > 1) continue;
        		any = true;
        		best = Math.max(best, Math.hypot(lodWin[0] - sx, lodWin[1] - sy));
        	}
        	// Ancre à l'écran mais aucun bout projeté, dont un derrière la caméra : caméra
        	// collée au modèle (suivi au rayon minimal), donc très grand à l'écran. Des bouts
        	// au-delà du plan lointain seulement : agent au bord de la vue, minuscule (best = 0).
        	if (!any && nearSide) best = Double.POSITIVE_INFINITY;
        	a.setRenderDetail(best, lodPx);
        }
        private final double[] lodWin = new double[3];
        /** Agents animés dessinés animés / au repos (niveau de détail), cumulés pour la ligne perf. */
        private long perfAnimatedDraws, perfRestDraws;

        public Landscape (World __myWorld, SimulationConfig config)
        {
    		_myWorld = __myWorld;
    		this.config = config;
    		this.launchMenu = new LaunchMenu(config);
    		if (__myWorld instanceof WorldOfCells) {
    			((WorldOfCells) __myWorld).config = config;
    			this.inGameMenu = new InGameMenu(config, (WorldOfCells) __myWorld, this, settings);
    		}

    		if (config.landscapeSource == SimulationConfig.LandscapeSource.PNG) {
    			landscape = LoadFromFileLandscape.load(
    					config.landscapePngPath,
    					config.landscapeScaling,
    					config.landscapeWaterRatio);
    		} else {
    			landscape = PerlinNoiseLandscapeGenerator.generatePerlinNoiseLandscape(
    					config.landscapeDx,
    					config.landscapeDy,
    					config.landscapeScaling,
    					config.landscapeWaterRatio,
    					config.landscapeOctaves);
    		}

    		initLandscape();
        }
        
        /**
         * 
         */
        private void initLandscape()
        {
       		dxView = landscape.length;
    		dyView = landscape[0].length;

    		System.out.println("Landscape contains " + dxView*dyView + " tiles. (" + dxView + "x" + dyView +")");
        	
    		_myWorld.init(dxView-1,dyView-1,landscape);

    		heightFactor = 50.0f; //64.0f; // was: 32.0f;
            heightBooster = 2.0; // default: 2.0 // 6.0 makes nice high mountains.

            // Système Layer : World a besoin de l'échelle verticale pour calculer
            // getCellTopAltitude (= cellHeight × scale + somme thickness) et le
            // worldCeiling. Doit être appelé APRÈS init() et APRÈS que
            // heightFactor/heightBooster sont fixés.
            _myWorld.setVerticalScale((float)(heightFactor * heightBooster));
           
    		offset =(float)(dxView*-2+10); // was: -40.//200
    		stepX = (-offset*2.0f) / dxView;
    		stepY = (-offset*2.0f) / dxView;
    		lenX = stepX / 2f;
    		lenY = stepY / 2f;

    		// Distance de vue par défaut, dérivée de la fin du brouillard de jour :
    		// au-delà, les cases sont déjà 100% brouillard (invisibles) → on peut
    		// ne pas les dessiner sans perte. Réglable ensuite via le slider PARAMS.
    		if (config != null && config.viewDistanceCells <= 0)
    			config.viewDistanceCells = (int)Math.ceil(FOG_END_DAY / stepX) + VIEW_MARGIN_CELLS;
    		
            smoothFactor = new float[4];
            for ( int i = 0 ; i < 4 ; i++ )
            	smoothFactor[i] = 1.0f;

            smoothingDistanceThreshold = 30; //30;

            precomputeNormals();
            initStars();
            initMoonLights();

            // Démarrer au milieu de la journée (et non à l'aube, qui donne 6s d'écran orange).
            it = _myWorld.getDureeJour() / 2;
        }

        /**
         * Précalcule les positions des étoiles sur une demi-sphère world-space.
         * Le seed est fixe pour avoir des constellations stables entre runs.
         */
        private void initStars() {
            java.util.Random rng = new java.util.Random(987654321L);
            starPositions = new float[N_STARS][3];
            for (int i = 0; i < N_STARS; i++) {
                double az = rng.nextDouble() * 2 * Math.PI;
                // Distribution slightly biased toward zenith via sqrt → moins d'étoiles près de l'horizon
                double elev = Math.acos(1.0 - rng.nextDouble() * 0.95); // [≈0, π/2)
                float sinE = (float) Math.sin(elev);
                float cosE = (float) Math.cos(elev);
                starPositions[i][0] = STAR_RADIUS * sinE * (float) Math.cos(az);
                starPositions[i][1] = STAR_RADIUS * sinE * (float) Math.sin(az);
                starPositions[i][2] = STAR_RADIUS * cosE;
            }
        }

        /**
         * Précalcule les CELLULES des lampes lunaires :
         *  - [0] : bergerie (cellule des Monolithes "humains" dans WorldOfCells)
         *  - [1] : wolfHome (cellule des Monolithes "loups")
         *  - [2..5] : 4 cellules aléatoires sur terre ferme (height > 0)
         * Les positions monde sont recalculées chaque frame dans applyMoonLights
         * en tenant compte du décalage movingX/Y du terrain.
         */
        private void initMoonLights() {
            moonLightCells = new int[N_MOON_LIGHTS][2];

            // _myWorld.init() a déjà tourné, donc bergerie/wolfHome sont définis.
            // WorldOfCells encode l'index comme y * dyCA + x avec dxCA = dxView - 1
            // (monde supposé carré).
            int dxCA = dxView - 1;
            int bergerie = _myWorld.getBergerie();
            int wolfHome = _myWorld.getWolfHome();
            moonLightCells[0][0] = bergerie % dxCA;
            moonLightCells[0][1] = bergerie / dxCA;
            moonLightCells[1][0] = wolfHome % dxCA;
            moonLightCells[1][1] = wolfHome / dxCA;

            // 4 lampes random sur terre ferme (landscape > 0).
            java.util.Random rng = new java.util.Random(123456789L);
            int idx = 2;
            for (int attempts = 0; attempts < 500 && idx < N_MOON_LIGHTS; attempts++) {
                int cx = rng.nextInt(dxCA);
                int cy = rng.nextInt(dxCA);
                if (landscape[cx][cy] > 0) {
                    moonLightCells[idx][0] = cx;
                    moonLightCells[idx][1] = cy;
                    idx++;
                }
            }
            // Fallback : si trop de tirages mer, place au centre.
            for (; idx < N_MOON_LIGHTS; idx++) {
                moonLightCells[idx][0] = dxCA / 2;
                moonLightCells[idx][1] = dxCA / 2;
            }
        }

        /**
         * Normales par cellule à partir des hauteurs voisines (différences centrées,
         * wrap torique). Donne au terrain un vrai relief pour la lumière directionnelle.
         * Précalcul unique : O(dxCA * dyCA), une seule fois au boot.
         * En vue de dessus (terrain plat à z=0) les normales encodent quand même la
         * pente — ça produit un effet "relief shading" agréable.
         *
         * IMPORTANT — la grille (et son wrap) doit être IDENTIQUE à celle des hauteurs
         * rendues. Le rendu lit l'altitude des sommets via {@code getCellHeight(...)},
         * qui wrappe sur le tore du monde de taille {@code dxCA = dxView-1}. Les normales
         * doivent donc être calculées sur cette MÊME grille de cellules (dxView-1) à
         * partir de {@code getCellHeight}, et indexées au rendu avec le MÊME modulo
         * {@code % (dxView-1)}. Avant correction, les normales étaient bâties sur la
         * grille de SOMMETS Perlin {@code landscape[dxView][dyView]} (période dxView,
         * car le bruit de Perlin est tileable de période dxView) et indexées
         * {@code % dxView}, alors que les hauteurs wrappent à {@code dxView-1} : ce
         * décalage d'une cellule entre les deux périodes (51 vs 50) faisait battre les
         * deux grilles et produisait une « fissure » d'éclairage diagonale qui balayait
         * le sol dès qu'on panne le terrain (flèches / ZQSD / drag clic droit, tout ce
         * qui modifie movingX/movingY).
         */
        private void precomputeNormals() {
            final int nx = dxView - 1, ny = dyView - 1;   // taille du tore (= dxCA, dyCA)
            normals = new float[nx][ny][3];
            final double zScale = heightFactor * heightBooster;
            final double dxScale = 2.0 * Math.abs(stepX);
            final double dyScale = 2.0 * Math.abs(stepY);
            for (int x = 0; x < nx; x++) {
                int xp = (x + 1) % nx;
                int xm = (x - 1 + nx) % nx;
                for (int y = 0; y < ny; y++) {
                    int yp = (y + 1) % ny;
                    int ym = (y - 1 + ny) % ny;
                    double dzdx = (_myWorld.getCellHeight(xp, y) - _myWorld.getCellHeight(xm, y)) * zScale / dxScale;
                    double dzdy = (_myWorld.getCellHeight(x, yp) - _myWorld.getCellHeight(x, ym)) * zScale / dyScale;
                    float vnx = (float) -dzdx;
                    float vny = (float) -dzdy;
                    float vnz = 1f;
                    float invLen = 1f / (float) Math.sqrt(vnx*vnx + vny*vny + vnz*vnz);
                    normals[x][y][0] = vnx * invLen;
                    normals[x][y][1] = vny * invLen;
                    normals[x][y][2] = vnz * invLen;
                }
            }
        }
        
        /**
         * 
         */
        public static Landscape run(Landscape __landscape)
        {
    		caps = new GLCapabilities(null); //!n
    		caps.setDoubleBuffered(true);  //!n

    		final GLWindow win = GLWindow.create(caps);
    		glWindow = win;
    		win.setTitle("Game Of Life");

            win.addGLEventListener(__landscape);
            win.addMouseListener(__landscape);   // clics, drag, molette (NEWT MouseListener = tout-en-un)
            win.addKeyListener(__landscape);

            // Taille fenêtrée par défaut = 2/3 de l'écran. NEWT ne consomme pas Tab
            // (pas de focus traversal AWT à désactiver).
            Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
            win.setSize(Math.max(640, screen.width * 2 / 3), Math.max(480, screen.height * 2 / 3));

            win.addWindowListener(new com.jogamp.newt.event.WindowAdapter() {
                @Override public void windowDestroyNotify(WindowEvent e) {
                    if (animator != null) animator.stop();
                    // halt() au lieu de exit() : court-circuite les shutdown hooks
                    // JOGL/AWT qui plantent natif sur WSLg/Mesa au teardown du contexte.
                    Runtime.getRuntime().halt(0);
                }
                // Perte de focus (Alt-Tab touche tenue) : le RELEASED n'arrivera pas ;
                // sans ce reset, une flèche tenue ferait défiler la carte sans fin.
                @Override public void windowLostFocus(WindowEvent e) {
                    if (__landscape.inputHandler != null) __landscape.inputHandler.clearHeld();
                }
            });

            animator = new Animator(win);
            win.setVisible(true);
            animator.start();
            win.requestFocus();

            // Démarrage en FENÊTRÉ (le plein écran NEWT sur WSLg n'est pas garanti) ;
            // Échap bascule plein écran ⇄ fenêtré. Fermer la fenêtre quitte.
            isFullscreen = false;

            return __landscape;
        }

        /** Bascule plein écran ⇄ fenêtré (touche Échap). */
        static void toggleFullscreen() {
            if (glWindow == null) return;
            isFullscreen = !isFullscreen;
            glWindow.setFullscreen(isFullscreen);
            glWindow.requestFocus();
        }
        
        

        /**
         * OpenGL Init method
         */
        //@Override
        public void init(GLAutoDrawable glDrawable) {
                GL2 gl = glDrawable.getGL().getGL2();

                // Enable front face culling (can speed up code, but is not always 
                // GO FAST ???
                
                //double buffer;
         
                gl.glEnable(GL2.GL_DOUBLEBUFFER);
                glDrawable.setAutoSwapBufferMode(true);
                
                // Enable VSync
                gl.setSwapInterval(1);
                // Carte graphique réellement utilisée : sous Windows, chaque exécutable
                // (java.exe, javaw.exe d'Eclipse, l'exe packagé) a son propre réglage
                // « Hautes performances » ; sur l'iGPU la vue 3D s'effondre.
                System.out.println("GPU : " + gl.glGetString(GL.GL_RENDERER) + " (" + gl.glGetString(GL.GL_VENDOR)
                        + "), OpenGL " + gl.glGetString(GL.GL_VERSION));
                // END of GO FAST ???


                gl.glShadeModel(GLLightingFunc.GL_SMOOTH);
                gl.glClearColor(0.0f,0.0f,0.0f,0.0f);// couleur de l'espace
                gl.glClearDepth(1.0f);
                gl.glEnable(GL.GL_DEPTH_TEST);
                gl.glDepthFunc(GL.GL_LEQUAL);
                gl.glHint(GL2ES1.GL_PERSPECTIVE_CORRECTION_HINT, GL.GL_NICEST);
                
                //Culling - display only triangles facing the screen
                gl.glCullFace(GL.GL_FRONT);
                gl.glEnable(GL.GL_CULL_FACE);

                // trucs d'alex
                gl.glEnable(GL.GL_DITHER);

                // Normalisation auto des normales (sécurité, nos normales sont déjà unitaires
                // mais les transformations de modelview peuvent les distordre).
                gl.glEnable(GL2.GL_NORMALIZE);

                // Brouillard linéaire — la couleur sera mise à jour chaque frame par
                // updateSunAndSky pour coller au ciel courant.
                gl.glFogi(GL2.GL_FOG_MODE, GL2.GL_LINEAR);
                gl.glFogf(GL2.GL_FOG_START, 180f);
                gl.glFogf(GL2.GL_FOG_END,   380f);
                gl.glHint(GL2.GL_FOG_HINT, GL.GL_NICEST);

                // Chargement de la texture de bruit du sol. Chemin relatif au CWD
                // (run.sh fait cd ProjectEnvironnement-3D/).
                try {
                        groundTex = TextureIO.newTexture(new File("textures/noise.png"), true);
                        groundTex.setTexParameteri(gl, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR_MIPMAP_LINEAR);
                        groundTex.setTexParameteri(gl, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
                        groundTex.setTexParameteri(gl, GL.GL_TEXTURE_WRAP_S, GL.GL_REPEAT);
                        groundTex.setTexParameteri(gl, GL.GL_TEXTURE_WRAP_T, GL.GL_REPEAT);
                        // Filtrage anisotrope si disponible : net aux angles rasants.
                        try {
                                float[] maxAniso = new float[1];
                                gl.glGetFloatv(0x84FF /* GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT */, maxAniso, 0);
                                if (maxAniso[0] > 1f) {
                                        groundTex.setTexParameterf(gl, 0x84FE /* GL_TEXTURE_MAX_ANISOTROPY_EXT */, maxAniso[0]);
                                }
                        } catch (Exception ignore) { /* extension absente, on s'en passe */ }
                } catch (Exception e) {
                        System.err.println("Texture du sol introuvable, rendu en couleurs plates : " + e.getMessage());
                        groundTex = null;
                }

                // Charge le modèle OBJ du sapin (tronc cylindre + cône feuillage,
                // exporté depuis Blender) — utilisé dans la passe 2b.
                objects.vegetation.Tree.initModel(gl);

                // Charge le modèle GLB du mouton chibi (modddif.com, 10k faces) —
                // rendu dans la passe 2c après glEnd, comme l'arbre.
                agents.Mouton.initModel(gl);

                // Charge le modèle GLB du loup (modddif.com, 1k faces) — passe 2d.
                agents.Loup.initModel(gl);

                // Compile la display list des étoiles (positions précalculées
                // dans initLandscape). Évite 150 glVertex3f en immediate mode/frame.
                compileStarList(gl);
        }

        /**
         * Compile les positions d'étoiles en display list (glBegin GL_POINTS).
         * La couleur et la rotation sont posées DEHORS par l'appelant, donc le
         * fade jour/nuit + la dérive terrestre fonctionnent.
         */
        private void compileStarList(GL2 gl) {
            if (starPositions == null) return;
            if (starListId != 0) gl.glDeleteLists(starListId, 1);
            starListId = gl.glGenLists(1);
            gl.glNewList(starListId, GL2.GL_COMPILE);
            gl.glBegin(GL.GL_POINTS);
            for (int i = 0; i < starPositions.length; i++) {
                gl.glVertex3f(starPositions[i][0], starPositions[i][1], starPositions[i][2]);
            }
            gl.glEnd();
            gl.glEndList();
        }

        // ----- Cycle jour/nuit centralisé -----

        // Couleurs clé interpolées suivant l'altitude du soleil dans [-1, +1]
        // (-1 = nadir / 0 = horizon / +1 = zénith).
        private static final float[] SUN_NIGHT   = {0.04f, 0.05f, 0.12f}; // lumière nocturne (bleu profond)
        private static final float[] SUN_HORIZON = {1.00f, 0.55f, 0.30f}; // lever/coucher chaud
        private static final float[] SUN_NOON    = {1.00f, 0.97f, 0.88f}; // midi blanc-chaud
        private static final float[] SKY_NIGHT   = {0.02f, 0.03f, 0.10f};
        private static final float[] SKY_HORIZON = {0.95f, 0.55f, 0.40f};
        private static final float[] SKY_NOON    = {0.53f, 0.81f, 0.92f};

        // Direction du soleil dans le repère terrain (x=est, y=nord, z=haut).
        private final float[] sunDirGL = new float[]{0f, 0f, 1f, 0f}; // w=0 = lumière directionnelle
        private final float[] sunAmbient  = new float[]{0.2f, 0.2f, 0.2f, 1f};
        private final float[] sunDiffuse  = new float[]{0.8f, 0.8f, 0.8f, 1f};

        private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

        private static float smoothstep(float e0, float e1, float x) {
            float t = Math.max(0f, Math.min(1f, (x - e0) / (e1 - e0)));
            return t * t * (3f - 2f * t);
        }

        private static void lerp3(float[] out, float[] a, float[] b, float t) {
            out[0] = lerp(a[0], b[0], t);
            out[1] = lerp(a[1], b[1], t);
            out[2] = lerp(a[2], b[2], t);
        }

        /**
         * Calcule le phase courante du cycle jour/nuit à partir de it, en déduit la
         * direction et la couleur du soleil + la couleur du ciel et du brouillard,
         * et applique glClearColor + glFogfv. Le glLightfv POSITION/COLOR doit être
         * fait par l'appelant APRÈS les transformations caméra (sinon la direction
         * est interprétée en eye-space et le soleil suit la caméra).
         */
        private void updateSunAndSky(GL2 gl) {
            int fullCycle = 2 * _myWorld.getDureeJour(); // un cycle complet jour+nuit
            float t = (it % fullCycle) / (float) fullCycle; // [0, 1)
            currentDayPhase = t; // exposé pour le HUD timer et la rotation des étoiles
            // Cycle asymétrique configurable via config.dayFractionRatio.
            // Avec l'horloge "6 + t × 24" : t=0 = aube (6h), t=dayFraction = crépuscule
            // (= 6h + dayFraction × 24h), t=1 = retour à 6h. Zénith au milieu visuel
            // du jour (légèrement décalé du midi astronomique pour garder un jour
            // symétrique autour de son zénith).
            float dayFraction = (config != null) ? config.dayFractionRatio
                                                 : SimulationConfig.getInstance().dayFractionRatio;
            if (dayFraction < 0.05f) dayFraction = 0.05f;  // garde-fou : pas de jour ⇒ div par 0
            if (dayFraction > 0.95f) dayFraction = 0.95f;  // garde-fou : pas de nuit ⇒ div par 0
            float sunAngle;
            if (t < dayFraction) {
                sunAngle = (float) (Math.PI * t / dayFraction);              // 0 → π sur la phase jour
            } else {
                sunAngle = (float) (Math.PI + Math.PI * (t - dayFraction) / (1f - dayFraction)); // π → 2π sur la phase nuit
            }
            float sunDirX = (float) Math.cos(sunAngle); // est (+1) à ouest (-1)
            float sunDirZ = (float) Math.sin(sunAngle); // -1 nadir, +1 zénith
            // un peu de tilt nord pour que les ombres ne soient pas purement E-O
            float sunDirY = 0.25f;
            float invLen = 1f / (float) Math.sqrt(sunDirX*sunDirX + sunDirY*sunDirY + sunDirZ*sunDirZ);
            sunDirX *= invLen; sunDirY *= invLen; sunDirZ *= invLen;

            sunDirGL[0] = sunDirX;
            sunDirGL[1] = sunDirY;
            sunDirGL[2] = sunDirZ;
            sunDirGL[3] = 0f; // directionnelle

            // sunAlt sert d'index pour les couleurs : <0 = nuit, ~0 = horizon, >0 = jour
            float sunAlt = sunDirZ;

            float[] sunColor = new float[3];
            float[] sky = new float[3];
            if (sunAlt <= 0f) {
                float w = smoothstep(-0.25f, 0.0f, sunAlt); // 0 nuit profonde → 1 horizon
                lerp3(sunColor, SUN_NIGHT, SUN_HORIZON, w);
                lerp3(sky,      SKY_NIGHT, SKY_HORIZON, w);
            } else {
                float w = smoothstep(0.0f, 0.30f, sunAlt); // 0 horizon → 1 midi
                lerp3(sunColor, SUN_HORIZON, SUN_NOON, w);
                lerp3(sky,      SKY_HORIZON, SKY_NOON, w);
            }

            // Intensité globale : 0.15 nuit profonde, 1.0 dès que le soleil dépasse l'horizon.
            float intensity = lerp(0.15f, 1f, smoothstep(-0.10f, 0.20f, sunAlt));

            // Facteur de nuit : 0 le jour, 1 quand le soleil est bien sous l'horizon.
            // Utilisé pour les étoiles et les lampes lunaires.
            currentNightFactor = 1f - smoothstep(-0.20f, 0.10f, sunAlt);

            // Synchronise le flag getJour() de l'agent layer avec la phase visuelle.
            // jour=1 quand le soleil est au-dessus de l'horizon, 0 sinon.
            // Cela remplace l'ancien toggle (it % dureeJour == 0) et permet au clic droit
            // de faire passer instantanément du jour à la nuit (en shiftant 'it').
            _myWorld.setJour(sunAlt > 0f ? 1 : 0);

            // Composantes de la lumière. Le budget total à midi est:
            //   global_ambient (0.2 par défaut) + sun_ambient + sun_diffuse*dot(N,L)
            // Avec ambient=0.25 et diffuse=0.55, la somme max = 0.2 + 0.25 + 0.55 = 1.0
            // pile au clamp OpenGL, donc plus de saturation des cellules à couleur de
            // base élevée (sable RGB ~ 1.0, 0.86, 0.72).
            sunAmbient[0] = sunColor[0] * intensity * 0.25f;
            sunAmbient[1] = sunColor[1] * intensity * 0.25f;
            sunAmbient[2] = sunColor[2] * intensity * 0.25f;
            sunDiffuse[0] = sunColor[0] * intensity * 0.55f;
            sunDiffuse[1] = sunColor[1] * intensity * 0.55f;
            sunDiffuse[2] = sunColor[2] * intensity * 0.55f;

            skyColor[0] = sky[0]; skyColor[1] = sky[1]; skyColor[2] = sky[2]; skyColor[3] = 1f;

            // Couleur du ciel et du brouillard pour cette frame.
            gl.glClearColor(skyColor[0], skyColor[1], skyColor[2], 1f);
            gl.glFogfv(GL2.GL_FOG_COLOR, skyColor, 0);

            // GLOBAL AMBIENT time-dependent : très sombre + bleuté la nuit, neutre le
            // jour. C'est ce qui "écrase" la nuit (sans ça, la valeur par défaut 0.2
            // partout maintient le terrain visible même en pleine nuit).
            //   nuit profonde : (0.03, 0.04, 0.08)  ← "lueur d'étoiles très faible"
            //   horizon       : (0.18, 0.12, 0.08)  ← teinte chaude assistée
            //   midi          : (0.20, 0.20, 0.20)  ← ambient neutre actuel
            float[] amb = new float[3];
            final float[] AMB_NIGHT   = {0.08f, 0.10f, 0.16f};
            final float[] AMB_HORIZON = {0.18f, 0.12f, 0.08f};
            final float[] AMB_DAY     = {0.20f, 0.20f, 0.20f};
            if (sunAlt <= 0f) {
                float w = smoothstep(-0.25f, 0.0f, sunAlt);
                lerp3(amb, AMB_NIGHT, AMB_HORIZON, w);
            } else {
                float w = smoothstep(0.0f, 0.30f, sunAlt);
                lerp3(amb, AMB_HORIZON, AMB_DAY, w);
            }
            float[] globalAmbient = {amb[0], amb[1], amb[2], 1f};
            gl.glLightModelfv(GL2.GL_LIGHT_MODEL_AMBIENT, globalAmbient, 0);

            // Brouillard plus proche la nuit pour réduire la portée visuelle (le jeu
            // utilise GL_FOG_LINEAR donc on bouge fogStart/fogEnd). Plein jour : 180/380
            // comme avant. Pleine nuit : 110/240. Interpolé continûment via nightFactor
            // pour suivre le coucher/lever de soleil.
            float nfFog = currentNightFactor;
            float fogStart = 180f * (1f - nfFog) + 110f * nfFog;
            float fogEnd   = 380f * (1f - nfFog) + 240f * nfFog;
            // Synchronisation avec la distance de vue : si la fenêtre de rendu est
            // plus COURTE que le brouillard, on rapproche le brouillard d'autant
            // (proportionnel) pour cacher le bord. Jamais au-delà du défaut.
            if (config != null && config.viewDistanceCells > 0 && stepX > 0f) {
                float viewWorld = config.viewDistanceCells * stepX;
                float fogScale  = Math.min(1f, viewWorld / FOG_END_DAY);
                fogStart *= fogScale;
                fogEnd   *= fogScale;
            }
            gl.glFogf(GL2.GL_FOG_START, fogStart);
            gl.glFogf(GL2.GL_FOG_END,   fogEnd);
        }

        /**
         * Rend les étoiles comme des GL_POINTS additifs. Visibles uniquement la
         * nuit (modulées par currentNightFactor). En VIEW_FROM_ABOVE, on skippe
         * (on ne voit pas le ciel). Le fog est sauvé/restauré proprement pour
         * ne pas perturber le rendu suivant.
         */
        private void displayStars(GL2 gl) {
            if (VIEW_FROM_ABOVE) return; // pas de ciel visible
            if (currentNightFactor < 0.05f || starListId == 0) return;

            boolean fogWas = gl.glIsEnabled(GL2.GL_FOG);
            boolean lightingWas = gl.glIsEnabled(GL2.GL_LIGHTING);

            gl.glDisable(GL2.GL_LIGHTING);
            gl.glDisable(GL2.GL_FOG);
            gl.glDisable(GL.GL_TEXTURE_2D);
            gl.glEnable(GL.GL_BLEND);
            gl.glBlendFunc(GL.GL_ONE, GL.GL_ONE); // additif
            gl.glDepthMask(false);
            gl.glPointSize(2f);

            float b = currentNightFactor;
            gl.glColor3f(b, b, b);

            // Dérive lente du ciel : rotation 360° sur un cycle jour+nuit complet
            // (= rotation terrestre stylisée). L'observateur est au pôle = axe Z.
            gl.glPushMatrix();
            // Vitesse de dérive : ÷3 par rapport à un tour-par-cycle (120° au lieu de
            // 360°) → mouvement plus subtil, perceptible mais pas étourdissant.
            gl.glRotatef(120f * currentDayPhase, 0f, 0f, 1f);
            gl.glCallList(starListId);
            gl.glPopMatrix();

            // V1 — la LUNE : disque pâle dans le ciel, à l'OPPOSÉ du soleil (donc
            // au-dessus de l'horizon la nuit, quand le soleil est sous l'horizon).
            // Rendu en points lissés (round) additifs hors de la rotation des
            // étoiles. Un halo plus large et plus doux entoure le coeur. Sa
            // lumière douce au sol est déjà fournie par applyMoonLights (LIGHT2-7).
            float mx = -sunDirGL[0] * STAR_RADIUS * 0.92f;
            float my = -sunDirGL[1] * STAR_RADIUS * 0.92f;
            float mz = -sunDirGL[2] * STAR_RADIUS * 0.92f;
            if (mz > 0f) {   // lune au-dessus de l'horizon seulement
                boolean smoothWas = gl.glIsEnabled(GL2.GL_POINT_SMOOTH);
                gl.glEnable(GL2.GL_POINT_SMOOTH);
                float nf = currentNightFactor;
                // Halo diffus.
                gl.glPointSize(46f);
                gl.glColor3f(0.30f * nf, 0.33f * nf, 0.40f * nf);
                gl.glBegin(GL.GL_POINTS); gl.glVertex3f(mx, my, mz); gl.glEnd();
                // Coeur de la lune (blanc-bleuté pâle).
                gl.glPointSize(26f);
                gl.glColor3f(0.92f * nf, 0.94f * nf, 0.88f * nf);
                gl.glBegin(GL.GL_POINTS); gl.glVertex3f(mx, my, mz); gl.glEnd();
                if (!smoothWas) gl.glDisable(GL2.GL_POINT_SMOOTH);
            }
            gl.glPointSize(2f);

            // Restore exact previous state
            gl.glDepthMask(true);
            gl.glDisable(GL.GL_BLEND);
            if (fogWas) gl.glEnable(GL2.GL_FOG);
            if (lightingWas) gl.glEnable(GL2.GL_LIGHTING);
        }

        /**
         * Pose les 6 lampes lunaires (LIGHT2..LIGHT7) en world-space. Recalcul
         * de position à chaque frame : la cellule cible est fixe (moonLightCells)
         * mais sa position rendue dépend de movingX/Y, comme le terrain.
         * Couleur diffuse bleutée modulée par currentNightFactor.
         */
        private void applyMoonLights(GL2 gl) {
            if (moonLightCells == null) return;

            final int[] LIGHT_IDS = {
                GL2.GL_LIGHT2, GL2.GL_LIGHT3, GL2.GL_LIGHT4,
                GL2.GL_LIGHT5, GL2.GL_LIGHT6, GL2.GL_LIGHT7
            };
            float nf = currentNightFactor;
            int dxCA = dxView - 1;
            int dyCA = dyView - 1;

            for (int i = 0; i < N_MOON_LIGHTS; i++) {
                int lightId = LIGHT_IDS[i];
                if (nf < 0.05f) {
                    gl.glDisable(lightId);
                    continue;
                }
                int cellX = moonLightCells[i][0];
                int cellY = moonLightCells[i][1];

                // Viewport coords = position rendue à l'écran (compte tenu de movingX/Y)
                int vx = ((cellX - movingX) % dxCA + dxCA) % dxCA;
                int vy = ((cellY - movingY) % dyCA + dyCA) % dyCA;
                float wx = offset + vx * stepX;
                float wy = offset + vy * stepY;
                // Lampes encore plus hautes → cône d'éclairage très vertical, empreinte
                // au sol large mais douce, plus de cramage central.
                float wz = (float)(landscape[cellX % dxView][cellY % dyView] * heightBooster) * heightFactor + 24f;
                if (wz < 24f) wz = 24f;

                float[] pos = new float[]{wx, wy, wz, 1f};
                // Diffuse réduite (centre n'est plus brûlé, halo plus subtil).
                float[] diffuse = new float[]{
                    0.28f * nf,
                    0.34f * nf,
                    0.48f * nf,
                    1f
                };
                float[] noAmbient = new float[]{0f, 0f, 0f, 1f};

                gl.glLightfv(lightId, GL2.GL_POSITION, pos, 0);
                gl.glLightfv(lightId, GL2.GL_DIFFUSE, diffuse, 0);
                gl.glLightfv(lightId, GL2.GL_AMBIENT, noAmbient, 0);
                // Atténuation plus lâche → portée ~3× plus large qu'avant.
                gl.glLightf (lightId, GL2.GL_CONSTANT_ATTENUATION, 1.0f);
                gl.glLightf (lightId, GL2.GL_LINEAR_ATTENUATION,  0.04f);
                gl.glLightf (lightId, GL2.GL_QUADRATIC_ATTENUATION, 0.001f);
                gl.glEnable(lightId);
            }
        }

        /**
         * Émet un sommet du plan d'eau (coin {@code ci} ∈ {0:NO, 1:NE, 2:SE,
         * 3:SO} de la case (x,y)) à z=0, coloré selon la profondeur moyenne aux
         * 4 cases du coin (bordure claire → large bleu nuit), assombri jour/nuit.
         */
        /**
         * Passe 1b en vertex arrays : mêmes triangles, dans le même ordre, que la
         * boucle immédiate ({@link #emitWaterVertex}), mais chaque sommet de la grille
         * n'est coloré qu'une fois. La profondeur d'un sommet somme les 4 cases qui le
         * partagent dans le même ordre ((-1,-1), (0,-1), (-1,0), (0,0)) ; ajouter 0.0
         * pour une case émergée ne change pas la somme, d'où des couleurs identiques
         * au bit près. Les positions suivent la même formule que le terrain en
         * vertex arrays (sommet partagé = coin +len de la case précédente).
         */
        private void drawWaterArrays(GL2 gl, int[] xWin, int[] yWin, int nx, int ny, double maxD, float dayF) {
        	final int vxCount = xWin[1] - xWin[0] + 1;
        	final int vyCount = yWin[1] - yWin[0] + 1;
        	final int cw = vxCount + 1, ch = vyCount + 1;   // cases x ∈ [xWin0-1, xWin1]
        	waterMesh.begin(vxCount, vyCount);
        	double[] cellH = waterMesh.cellH;
        	for (int i = 0; i < cw; i++) {
        		int wx = ((xWin[0] - 1 + i + movingX) % nx + nx) % nx;
        		for (int j = 0; j < ch; j++) {
        			int wy = ((yWin[0] - 1 + j + movingY) % ny + ny) % ny;
        			cellH[i * ch + j] = _myWorld.getCellHeight(wx, wy);
        		}
        	}
        	// Sommets : position + couleur.
        	float[] pos = waterMesh.pos, col = waterMesh.col;
        	final double sat = maxD * WATER_DEPTH_SAT;
        	for (int vx = 0; vx < vxCount; vx++) {
        		float px = offset + (xWin[0] + vx - 1) * stepX + lenX;
        		for (int vy = 0; vy < vyCount; vy++) {
        			int k = vx * vyCount + vy;
        			// cases (X-1,Y-1), (X,Y-1), (X-1,Y), (X,Y) du sommet (X,Y) = xWin0+vx
        			double h0 = cellH[vx * ch + vy],       h1 = cellH[(vx + 1) * ch + vy];
        			double h2 = cellH[vx * ch + vy + 1],   h3 = cellH[(vx + 1) * ch + vy + 1];
        			double dsum = 0;
        			if (h0 < 0) dsum += -h0;
        			if (h1 < 0) dsum += -h1;
        			if (h2 < 0) dsum += -h2;
        			if (h3 < 0) dsum += -h3;
        			float t = (float)Math.min(1.0, (dsum/4.0) / sat);
        			pos[k*3]   = px;
        			pos[k*3+1] = offset + (yWin[0] + vy - 1) * stepY + lenY;
        			pos[k*3+2] = 0f;
        			col[k*4]   = (WATER_SHALLOW[0] + (WATER_DEEP[0]-WATER_SHALLOW[0])*t) * dayF;
        			col[k*4+1] = (WATER_SHALLOW[1] + (WATER_DEEP[1]-WATER_SHALLOW[1])*t) * dayF;
        			col[k*4+2] = (WATER_SHALLOW[2] + (WATER_DEEP[2]-WATER_SHALLOW[2])*t) * dayF;
        			col[k*4+3] = WATER_ALPHA_SHALLOW + (WATER_ALPHA_DEEP - WATER_ALPHA_SHALLOW) * t;
        		}
        	}
        	// Triangles : même choix et même ordre que la boucle immédiate.
        	for (int x = xWin[0]; x < xWin[1]; x++) {
        		int vx = x - xWin[0];
        		for (int y = yWin[0]; y < yWin[1]; y++) {
        			int vy = y - yWin[0];
        			int c = (vx + 1) * ch + (vy + 1);              // case (x, y)
        			// coins : 0 = (x, y+1), 1 = (x+1, y+1), 2 = (x+1, y), 3 = (x, y)
        			int i0 = vx * vyCount + vy + 1, i1 = (vx + 1) * vyCount + vy + 1;
        			int i2 = (vx + 1) * vyCount + vy, i3 = vx * vyCount + vy;
        			if (cellH[c] < 0) {
        				waterMesh.add(i0); waterMesh.add(i1); waterMesh.add(i2);
        				waterMesh.add(i0); waterMesh.add(i2); waterMesh.add(i3);
        			} else {
        				boolean wN = cellH[c + 1] < 0, wS = cellH[c - 1] < 0;
        				boolean wE = cellH[c + ch] < 0, wW = cellH[c - ch] < 0;
        				int omit = -1;
        				if      (wN && wE) omit = 3;
        				else if (wE && wS) omit = 0;
        				else if (wS && wW) omit = 1;
        				else if (wW && wN) omit = 2;
        				if (omit >= 0) {
        					if (omit != 0) waterMesh.add(i0);
        					if (omit != 1) waterMesh.add(i1);
        					if (omit != 2) waterMesh.add(i2);
        					if (omit != 3) waterMesh.add(i3);
        				}
        			}
        		}
        	}
        	waterMesh.draw(gl, vxCount * vyCount);
        }

        private void emitWaterVertex(GL2 gl, int x, int y, int ci, int nx, int ny, double maxD, float dayF) {
        	int xIt   = (ci==1||ci==2) ? 1   : 0;
        	int yIt   = (ci==0||ci==1) ? 1   : 0;
        	float xSign = (ci==1||ci==2) ? 1f : -1f;
        	float ySign = (ci==0||ci==1) ? 1f : -1f;
        	int vx = x+xIt+movingX, vy = y+yIt+movingY;
        	double dsum = 0;
        	int[] dx = { -1, 0, -1, 0 }, dy = { -1, -1, 0, 0 };
        	for (int k = 0 ; k < 4 ; k++) {
        		double h = _myWorld.getCellHeight(((vx+dx[k])%nx+nx)%nx, ((vy+dy[k])%ny+ny)%ny);
        		if (h < 0) dsum += -h;
        	}
        	float t = (float)Math.min(1.0, (dsum/4.0) / (maxD*WATER_DEPTH_SAT));
        	gl.glColor4f(
        		(WATER_SHALLOW[0] + (WATER_DEEP[0]-WATER_SHALLOW[0])*t) * dayF,
        		(WATER_SHALLOW[1] + (WATER_DEEP[1]-WATER_SHALLOW[1])*t) * dayF,
        		(WATER_SHALLOW[2] + (WATER_DEEP[2]-WATER_SHALLOW[2])*t) * dayF,
        		WATER_ALPHA_SHALLOW + (WATER_ALPHA_DEEP - WATER_ALPHA_SHALLOW) * t);  // opacité ∝ profondeur
        	gl.glVertex3f( offset+x*stepX+xSign*lenX, offset+y*stepY+ySign*lenY, 0f );
        }

        /**
         *
         */
        //@Override
        /**
         * Scénario de captures non interactif (mode {@code -Dautoshot}). Déroule
         * jour → éruption(jour) → nuit(lune) → nuit+éruption, une PNG par étape
         * dans {@code screenshots/}, puis {@code halt(0)}. Chaque étape franchie
         * une seule fois via {@link #autoshotStep}. Tolérant au FPS (piloté au
         * temps réel, pas au numéro de frame).
         */
        private void runAutoshot() {
            long now = System.currentTimeMillis();
            if (autoshotStartMs == 0L) {
                autoshotStartMs = now;
                if (config != null) config.awaitingStart = false; // démarre la sim
                System.out.println("[autoshot] démarrage du scénario de captures");
                return;
            }
            long t = now - autoshotStartMs;
            if (AUTOSHOT_GIF)    { runAutoshotGif(); return; }
            if (AUTOSHOT_MOTION) { runAutoshotMotion(t); return; }
            if (AUTOSHOT_3D)     { runAutoshot3D(t); return; }
            if (AUTOSHOT_PERF)   { runAutoshotPerf(t); return; }
            if (AUTOSHOT_SELECT) { runAutoshotSelect(t); return; }
            if (AUTOSHOT_MOON)   { runAutoshotMoon(t); return; }
            if (AUTOSHOT_RAIN)   { runAutoshotRain(t); return; }
            if (AUTOSHOT_SCENT)  { runAutoshotScent(t); return; }
            if (AUTOSHOT_ODORAT) { runAutoshotOdorat(t); return; }
            switch (autoshotStep) {
                case 0: if (t >= 3000) { shoot("01-jour");                 autoshotStep = 1; } break;
                case 1: if (t >= 4000) { LavaCA.setbErupt(1); triggerShake(1.6f); autoshotStep = 2; } break;
                case 2: if (t >= 8000) { shoot("02-eruption-jour");        autoshotStep = 3; } break;
                case 3: if (t >= 9000) { it += _myWorld.getDureeJour();    autoshotStep = 4; } break; // → nuit
                case 4: if (t >= 11500){ shoot("03-nuit-lune");            autoshotStep = 5; } break;
                case 5: if (t >= 12000){ LavaCA.setbErupt(1); triggerShake(1.6f); autoshotStep = 6; } break;
                case 6: if (t >= 16000){ shoot("04-nuit-eruption");        autoshotStep = 7; } break;
                case 7: if (t >= 17500){ System.out.println("[autoshot] terminé"); Runtime.getRuntime().halt(0); } break;
            }
        }

        /**
         * Séquence d'images du GIF de présentation (mode {@code -Dautoshot=gif}) :
         * vue aérienne du relief autour du volcan, gros plan sur un animal entouré
         * d'autres agents, éruption vue de loin, puis tombée de la nuit sur la
         * lave. Une image par appel (cf. {@link #GIF_STEPS_PER_FRAME}), écrite
         * dans {@code screenshots/gif/frame-NNNN.png} ; {@code tools/make-gif.sh}
         * les assemble en {@code docs/presentation.gif}.
         */
        private void runAutoshotGif() {
            gifFrame++;
            int f = gifFrame - GIF_WARMUP_FRAMES;   // < 0 : échauffement, pas de capture
            if (gifFrame == 0) {
                File dir = new File("screenshots", "gif");
                File[] old = dir.listFiles((d, n) -> n.startsWith("frame-") && n.endsWith(".png"));
                if (old != null) for (File o : old) o.delete();
                dir.mkdirs();
                VIEW_FROM_ABOVE = false;
            }
            if (f >= GIF_NIGHT_END) {
                // La dernière image a été écrite à la fin du display() précédent.
                System.out.println("[autoshot] gif : " + GIF_NIGHT_END + " images dans screenshots/gif");
                Runtime.getRuntime().halt(0);
            }

            if (f < GIF_AERIAL_END) {
                // Vue aérienne de jour : lente orbite qui se rapproche du relief.
                float u = smoothstep(0f, 1f, Math.max(0, f) / (float) (GIF_AERIAL_END - 1));
                centerCameraOnCrater();
                rotateX           = lerp(-20f, 30f, u);
                cameraPitch       = lerp(36f, 30f, u);
                cameraDistance3D  = lerp(-150f, -115f, u);
            } else if (f < GIF_FOLLOW_END) {
                // Gros plan 3e personne sur l'animal le plus entouré.
                if (f == GIF_AERIAL_END) {
                    Agent a = mostSurroundedAgent();
                    if (a != null) {
                        setSelectedAgent(a, _myWorld.moutons.contains(a)
                                ? _myWorld.moutons.indexOf(a) : _myWorld.loups.indexOf(a));
                        cameraFollow = true;
                    }
                    gifFollowYaw0 = orbitYaw;
                }
                float u = smoothstep(0f, 1f, (f - GIF_AERIAL_END) / (float) (GIF_FOLLOW_END - GIF_AERIAL_END - 1));
                orbitRadius = lerp(16f, 10f, u);
                orbitPitch  = lerp(40f, 30f, u);   // assez plongeant pour passer au-dessus des arbres
                orbitYaw    = gifFollowYaw0 + lerp(0f, 60f, u);
            } else if (f < GIF_ERUPTION_END) {
                // Retour au volcan, vu de loin : l'éruption démarre (sans secousse,
                // qui rendrait le GIF illisible et lourd).
                if (f == GIF_FOLLOW_END) {
                    setSelectedAgent(null, -1);
                    cameraFollow = false;
                    wasErupting = true;   // pas de front montant → pas de screen shake
                    LavaCA.setbErupt(1);
                }
                float u = smoothstep(0f, 1f, (f - GIF_FOLLOW_END) / (float) (GIF_ERUPTION_END - GIF_FOLLOW_END - 1));
                centerCameraOnCrater();
                rotateX          = lerp(40f, 75f, u);
                cameraPitch      = lerp(26f, 30f, u);
                cameraDistance3D = lerp(-175f, -150f, u);
            } else {
                // Tombée de la nuit (horloge accélérée) sur la lave qui continue de couler.
                int fullCycle = 2 * _myWorld.getDureeJour();
                if (f == GIF_ERUPTION_END) {
                    float phase = (it % fullCycle) / (float) fullCycle;
                    float d = 0.665f - phase;           // ≈ 22 h avec l'horloge « 6 + t × 24 »
                    if (d < 0f) d += 1f;
                    gifItDelta = (int) (d * fullCycle);
                    gifItApplied = 0;
                }
                float n = smoothstep(0f, 1f, (f - GIF_ERUPTION_END) / (float) GIF_NIGHTFALL_FRAMES);
                int want = (int) (gifItDelta * n);
                it += want - gifItApplied;
                gifItApplied = want;
                float u = smoothstep(0f, 1f, (f - GIF_ERUPTION_END) / (float) (GIF_NIGHT_END - GIF_ERUPTION_END - 1));
                centerCameraOnCrater();
                rotateX          = lerp(75f, 115f, u);
                cameraPitch      = lerp(30f, 22f, u);
                cameraDistance3D = lerp(-150f, -135f, u);
            }

            if (f >= 0) {
                screenshotFile = new File(new File("screenshots", "gif"), String.format("frame-%04d.png", f));
                screenshotRequested = true;
            }
        }

        /** Rendu image par image (pas fixe par image, alpha à 0) : mode gif, et mode
         *  motion une fois le loup choisi. */
        private boolean frameByFrame() {
            return (AUTOSHOT_GIF && gifFrame >= 0) || (AUTOSHOT_MOTION && motionFrame >= 0);
        }

        /**
         * Preuve du déplacement fluide (mode {@code -Dautoshot=motion}) : après
         * {@link #MOTION_WARMUP_MS} de simulation normale, suit en 3e personne le
         * loup le plus rapide qui vient de bouger (pose rendue hors de sa case), puis
         * rend {@link #MOTION_FRAMES} images à 1 step chacune, alpha à 0. Chaque
         * image va dans {@code screenshots/motion-0N.png} et sa pose est journalisée
         * après {@link #updateAgentPoses()} (ligne {@code [autoshot] motion-0N : …}).
         */
        private void runAutoshotMotion(long t) {
            if (motionFrame < 0) {
                if (autoshotStep == 0) { VIEW_FROM_ABOVE = false; autoshotStep = 1; }
                if (t < MOTION_WARMUP_MS) return;
                Agent a = movingFastestLoup();
                if (a == null && t < MOTION_PICK_TIMEOUT_MS) return;   // réessaie à la frame suivante
                if (a == null && !_myWorld.loups.isEmpty()) a = _myWorld.loups.get(0);
                if (a == null) {
                    System.out.println("[autoshot] motion : aucun loup, abandon");
                    Runtime.getRuntime().halt(1);
                    return;
                }
                setSelectedAgent(a, _myWorld.loups.indexOf(a));
                cameraFollow = true;
                orbitRadius = 14f;
                orbitPitch = 40f;
                System.out.println("[autoshot] motion : loup " + _myWorld.loups.indexOf(a)
                        + " (" + a.getCurrentBehavior() + "), période "
                        + (a.motion.lastNextTick() - a.motion.lastTick()) + " ticks");
                motionFrame = 0;   // dès cette frame : 1 step par image, alpha à 0
                return;
            }
            int f = motionFrame - MOTION_SETTLE_FRAMES;   // < 0 : la caméra se cale, pas de capture
            if (f >= MOTION_FRAMES) {
                // La dernière image a été écrite à la fin du display() précédent.
                System.out.println("[autoshot] terminé");
                Runtime.getRuntime().halt(0);
            }
            if (f >= 0) {
                String label = String.format("motion-%02d", f + 1);
                shoot(label);
                motionPendingLog = label;
            }
            motionFrame++;
        }

        /** Loup dont la pose rendue est hors de sa case (il vient de bouger), de plus
         *  courte période de tour ; à égalité, celui qui chasse. Null si aucun ne bouge. */
        private Agent movingFastestLoup() {
            int w = _myWorld.getWidth(), h = _myWorld.getHeight();
            Agent best = null;
            long bestPeriod = Long.MAX_VALUE;
            boolean bestHunts = false;
            for (Agent a : _myWorld.loups) {
                if (a.motion.isEmpty()) continue;
                double dx = Math.abs(a.renderX() - a.x) % w; dx = Math.min(dx, w - dx);
                double dy = Math.abs(a.renderY() - a.y) % h; dy = Math.min(dy, h - dy);
                if (dx + dy < 0.3) continue;
                long period = a.motion.lastNextTick() - a.motion.lastTick();
                boolean hunts = "Chasse".equals(a.getCurrentBehavior());
                if (period < bestPeriod || (period == bestPeriod && hunts && !bestHunts)) {
                    best = a; bestPeriod = period; bestHunts = hunts;
                }
            }
            return best;
        }

        /** Journalise la pose rendue de l'image capturée cette frame (mode motion). */
        private void logMotionPose() {
            String label = motionPendingLog;
            motionPendingLog = null;
            Agent a = selectedAgent;
            if (label == null || a == null) return;
            long tick = a.motion.lastTick(), next = a.motion.lastNextTick();
            double now = _myWorld.getIteration() - 1;   // alpha = 0
            double u = (next > tick) ? (now - tick) / (double) (next - tick) : 0.0;
            String anim = (a.anim != null && a.renderAnimated())
                    ? " " + a.anim.describe()
                    : " anim=non";
            System.out.println(String.format(java.util.Locale.ROOT,
                    "[autoshot] %s : case=(%d,%d) pose=(%.3f,%.3f) tour=%.2f cap=%.1f° pente=%.1f°/%.1f°%s",
                    label, a.x, a.y, a.renderX(), a.renderY(), u, a.renderModelAngleDeg(),
                    a.renderPitchDeg(), a.renderRollDeg(), anim));
        }

        /** Centre la vue 3D libre sur le cratère (épicentre figé en init). */
        private void centerCameraOnCrater() {
            int w = _myWorld.getWidth(), h = _myWorld.getHeight();
            movingX = ((LavaCA.sourceX - dxView / 2) % w + w) % w;
            movingY = ((LavaCA.sourceY - dyView / 2) % h + h) % h;
        }

        /** Mouton (ou loup) ayant le plus d'animaux à moins de 6 cases (tore), donc dans le cadre du gros plan, et aucun humain proche. */
        private Agent mostSurroundedAgent() {
            int w = _myWorld.getWidth(), h = _myWorld.getHeight();
            java.util.List<Agent> all = new java.util.ArrayList<>();
            all.addAll(_myWorld.moutons);
            all.addAll(_myWorld.loups);
            Agent best = null;
            int bestScore = -1;
            for (Agent a : all) {
                int score = 0;
                for (Agent b : all) {
                    if (b == a) continue;
                    int dx = Math.abs(a.x - b.x) % w; dx = Math.min(dx, w - dx);
                    int dy = Math.abs(a.y - b.y) % h; dy = Math.min(dy, h - dy);
                    if (dx * dx + dy * dy <= 36) score++;
                }
                // Les humains n'ont pas de modèle 3D (simples triangles) : on évite
                // de les avoir dans le gros plan.
                for (Agent b : _myWorld.humains) {
                    int dx = Math.abs(a.x - b.x) % w; dx = Math.min(dx, w - dx);
                    int dy = Math.abs(a.y - b.y) % h; dy = Math.min(dy, h - dy);
                    if (dx * dx + dy * dy <= 100) score -= 5;
                }
                // À égalité, préférer un mouton (modèle le plus détaillé).
                if (score > bestScore || (score == bestScore && _myWorld.moutons.contains(a) && !_myWorld.moutons.contains(best))) {
                    best = a; bestScore = score;
                }
            }
            return best;
        }

        /** Variante vue 3D perspective centrée sur le volcan (lune, panaches, relief, arbres). */
        /**
         * Mesure de performance (mode {@code -Dautoshot=perf}) : bascule en vue 3D
         * avec la caméra par défaut, laisse tourner 15 s puis quitte. À combiner
         * avec {@code -Dprofile=true} pour le détail par passe dans la console.
         * {@code -Dperf.follow=loup|mouton} suit en 3e personne l'animal de cette
         * espèce qui a le plus de congénères à moins de 6 cases (meute ou troupeau
         * dans le cadre) : mesure le coût des modèles vus de près.
         */
        private int perfFrames0;
        /** Compteurs de skinning (GLBModel) au début de la mesure. */
        private long perfSkinVerts0, perfSkinNanos0, perfCacheVerts0, perfAnimated0, perfRest0;
        private static final String PERF_FOLLOW = System.getProperty("perf.follow");
        /**
         * Animaux placés en spirale en mode perf (copie figée au placement, null hors
         * suivi) ; {@code perfOffsets} donne le décalage de chacun, au même index.
         */
        private java.util.List<Agent> perfGroup;
        private int[] perfOffsets;
        /** Au-delà de cette distance (cases, tore) au suivi, un animal est ramené à son décalage. */
        private static final int PERF_TETHER_CELLS = 7;

        private void runAutoshotPerf(long t) {
            if (perfGroup != null) tetherPerfGroup();
            switch (autoshotStep) {
                case 0:
                    VIEW_FROM_ABOVE = false;
                    if (PERF_FOLLOW != null) startPerfFollow();
                    autoshotStep = 1;
                    return;
                case 1:
                    if (t >= 3000) {   // 3 s de chauffe (JIT, chargement)
                        perfFrames0 = renderFrames;
                        perfSkinVerts0 = loader.GLBModel.skinnedVerticesTotal();
                        perfSkinNanos0 = loader.GLBModel.skinNanosTotal();
                        perfCacheVerts0 = loader.GLBModel.cachedVerticesTotal();
                        perfAnimated0 = perfAnimatedDraws;
                        perfRest0 = perfRestDraws;
                        autoshotStep = 2;
                    }
                    break;
                case 2:
                    if (t >= 15000) {
                        int frames = Math.max(1, renderFrames - perfFrames0);
                        long verts = loader.GLBModel.skinnedVerticesTotal() - perfSkinVerts0;
                        long nanos = loader.GLBModel.skinNanosTotal() - perfSkinNanos0;
                        long cached = loader.GLBModel.cachedVerticesTotal() - perfCacheVerts0;
                        System.out.printf(java.util.Locale.ROOT,
                                "[autoshot] perf : FPS moyen=%.1f, sommets skinnés=%d/frame, skinning=%.3f ms/frame, %.2f ns/sommet, sommets en cache=%d/frame, agents animés=%.1f/frame, au repos=%.1f/frame%n",
                                (renderFrames - perfFrames0) / 12.0, verts / frames, nanos / 1e6 / frames,
                                verts > 0 ? (double) nanos / verts : 0.0, cached / frames,
                                (double) (perfAnimatedDraws - perfAnimated0) / frames, (double) (perfRestDraws - perfRest0) / frames);
                        if (PERF_FOLLOW == null) Runtime.getRuntime().halt(0);
                        shoot("perf-follow-" + PERF_FOLLOW.toLowerCase(java.util.Locale.ROOT));   // cadrage, après la mesure
                        autoshotStep = 3;
                    }
                    break;
                case 3: Runtime.getRuntime().halt(0); break;   // capture écrite à la fin du display() précédent
            }
        }

        /**
         * Mode perf suivi : les agents naissent au hasard ({@code Math.random}, hors
         * {@code -Dmap}), donc une meute ou un troupeau dans le cadre n'arrive presque
         * jamais seul. Pour une mesure reproductible, toute l'espèce
         * {@link #PERF_FOLLOW} est replacée en spirale (cases de terre) autour d'une
         * case fixe de la carte, la terre la plus proche du centre entourée de terre,
         * et la caméra suit le premier animal, regard plongeant (peu d'horizon).
         * Quitte en erreur si l'espèce est inconnue ou absente.
         */
        private void startPerfFollow() {
            java.util.List<? extends Agent> species;
            if ("loup".equalsIgnoreCase(PERF_FOLLOW)) species = _myWorld.loups;
            else if ("mouton".equalsIgnoreCase(PERF_FOLLOW)) species = _myWorld.moutons;
            else { System.out.println("[autoshot] perf : perf.follow inconnu (" + PERF_FOLLOW + "), attendu loup|mouton"); Runtime.getRuntime().halt(1); return; }
            if (species.isEmpty()) { System.out.println("[autoshot] perf : aucun " + PERF_FOLLOW + ", abandon"); Runtime.getRuntime().halt(1); return; }
            int w = _myWorld.getWidth(), h = _myWorld.getHeight();
            int[] anchor = perfAnchorCell(w, h);
            // Spirale carrée, une case par animal (20 moutons tiennent dans 5 × 5 cases).
            int placed = 0;
            perfOffsets = new int[species.size() * 2];
            for (int r = 0; placed < species.size() && r < Math.max(w, h); r++) {
                for (int dx = -r; dx <= r && placed < species.size(); dx++) {
                    for (int dy = -r; dy <= r && placed < species.size(); dy++) {
                        if (Math.max(Math.abs(dx), Math.abs(dy)) != r) continue;   // anneau r seul
                        int cx = Math.floorMod(anchor[0] + dx, w), cy = Math.floorMod(anchor[1] + dy, h);
                        if (_myWorld.getCellHeight(cx, cy) < 0) continue;
                        perfOffsets[placed * 2] = dx;
                        perfOffsets[placed * 2 + 1] = dy;
                        Agent b = species.get(placed++);
                        b.x = cx;
                        b.y = cy;   // MotionTrack.ensureCell remet le journal sur place au rendu
                    }
                }
            }
            perfGroup = new java.util.ArrayList<>(species.subList(0, placed));
            Agent a = species.get(0);
            setSelectedAgent(a, 0);
            cameraFollow = true;
            orbitRadius = 30f;
            orbitPitch = 60f;
            System.out.println("[autoshot] perf : suit " + PERF_FOLLOW + " 0, " + placed + " "
                    + PERF_FOLLOW + "(s) regroupés autour de (" + anchor[0] + "," + anchor[1] + ")");
        }

        /**
         * Garde meute ou troupeau dans le cadre pendant la mesure (une errance les
         * disperse de 20 cases en 15 s) : tout animal à plus de
         * {@link #PERF_TETHER_CELLS} cases du suivi revient à son décalage de spirale
         * autour de lui, si la case est de la terre et libre ({@code cellBlockedByAgent},
         * la règle des déplacements). Les autres marchent librement ; un mort n'est plus
         * rappelé.
         */
        private void tetherPerfGroup() {
            Agent lead = selectedAgent;
            if (lead == null) return;
            int w = _myWorld.getWidth(), h = _myWorld.getHeight();
            int n = Math.min(perfGroup.size(), perfOffsets.length / 2);
            for (int i = 0; i < n; i++) {
                Agent b = perfGroup.get(i);
                if (b == lead || !b._alive) continue;
                int dx = Math.abs(b.x - lead.x) % w; dx = Math.min(dx, w - dx);
                int dy = Math.abs(b.y - lead.y) % h; dy = Math.min(dy, h - dy);
                if (Math.max(dx, dy) <= PERF_TETHER_CELLS) continue;
                int cx = Math.floorMod(lead.x + perfOffsets[i * 2], w), cy = Math.floorMod(lead.y + perfOffsets[i * 2 + 1], h);
                if (_myWorld.getCellHeight(cx, cy) < 0 || _myWorld.cellBlockedByAgent(cx, cy, b)) continue;
                b.x = cx;
                b.y = cy;
            }
        }

        /** Case de terre la plus proche du centre de la carte dont le carré 9×9 est
         *  tout en terre ; à défaut, le centre. Ne dépend que du relief ({@code -Dmap}). */
        private int[] perfAnchorCell(int w, int h) {
            int sx = w / 2, sy = h / 2;
            for (int r = 0; r < Math.max(w, h) / 2; r++) {
                for (int dx = -r; dx <= r; dx++) {
                    for (int dy = -r; dy <= r; dy++) {
                        if (Math.max(Math.abs(dx), Math.abs(dy)) != r) continue;
                        int cx = Math.floorMod(sx + dx, w), cy = Math.floorMod(sy + dy, h);
                        if (allLandAround(cx, cy, 4, w, h)) return new int[] { cx, cy };
                    }
                }
            }
            return new int[] { sx, sy };
        }

        private boolean allLandAround(int cx, int cy, int r, int w, int h) {
            for (int dx = -r; dx <= r; dx++)
                for (int dy = -r; dy <= r; dy++)
                    if (_myWorld.getCellHeight(Math.floorMod(cx + dx, w), Math.floorMod(cy + dy, h)) < 0) return false;
            return true;
        }

        private void runAutoshot3D(long t) {
            // Recentre en continu la caméra sur le cratère (l'épicentre est figé en init).
            int w = _myWorld.getWidth(), h = _myWorld.getHeight();
            movingX = ((LavaCA.sourceX - dxView / 2) % w + w) % w;
            movingY = ((LavaCA.sourceY - dyView / 2) % h + h) % h;
            switch (autoshotStep) {
                case 0: VIEW_FROM_ABOVE = false; cameraDistance3D = -110; cameraPitch = 32; autoshotStep = 1; break; // bascule 3D, regard plongeant
                case 1: if (t >= 3500) { shoot("3d-01-jour");                  autoshotStep = 2; } break;
                case 2: if (t >= 4200) { LavaCA.setbErupt(1); triggerShake(1.6f); autoshotStep = 3; } break;
                case 3: if (t >= 8500) { shoot("3d-02-eruption-jour");         autoshotStep = 4; } break;
                case 4: if (t >= 9200) { it += _myWorld.getDureeJour();        autoshotStep = 5; } break; // → nuit
                case 5: if (t >= 12000){ shoot("3d-03-nuit-lune");             autoshotStep = 6; } break;
                case 6: if (t >= 12500){ LavaCA.setbErupt(1); triggerShake(1.6f); autoshotStep = 7; } break;
                case 7: if (t >= 16500){ shoot("3d-04-nuit-eruption");         autoshotStep = 8; } break;
                case 8: if (t >= 18000){ System.out.println("[autoshot] terminé"); Runtime.getRuntime().halt(0); } break;
            }
        }

        /**
         * Vérifie le réglage eau/pluie (L7) : force la pluie pour voir le tint
         * d'eau adouci sur le sol, puis la coupe pour confirmer le séchage rapide.
         */
        private void runAutoshotRain(long t) {
            switch (autoshotStep) {
                case 0: _myWorld.setRaining(true);  autoshotStep = 1; break;   // averse continue
                case 1: if (t >= 8000)  { shoot("rain-01-mouille"); autoshotStep = 2; } break; // sol détrempé (tint doux)
                case 2: if (t >= 9000)  { _myWorld.setRaining(false); autoshotStep = 3; } break; // l'orage cesse
                case 3: if (t >= 26000) { shoot("rain-02-seche"); autoshotStep = 4; } break;     // ~17 s plus tard → sec
                case 4: if (t >= 27500) { System.out.println("[autoshot] terminé"); Runtime.getRuntime().halt(0); } break;
            }
        }

        /**
         * Vérifie l'overlay du champ d'odeur (sous-projet A). Force l'overlay,
         * densifie les dépôts (période 1, longue durée de vie) pour des traînées
         * visibles, centre la caméra sur un agent, puis capture une vue de dessus
         * (test décisif : y a-t-il des puffs dessinés ?) et une vue 3D plongeante.
         */
        private void runAutoshotScent(long t) {
            // Centre la grille sur le 1er agent vivant (traînées au cadre).
            agents.Agent focus = null;
            if (!_myWorld.loups.isEmpty())        focus = _myWorld.loups.get(0);
            else if (!_myWorld.moutons.isEmpty()) focus = _myWorld.moutons.get(0);
            if (focus != null) {
                int w = _myWorld.getWidth(), h = _myWorld.getHeight();
                movingX = ((focus.x - dxView / 2) % w + w) % w;
                movingY = ((focus.y - dyView / 2) % h + h) % h;
            }
            switch (autoshotStep) {
                case 0:
                    config.scentDebugOverlay = true;       // overlay ON
                    config.scentEmitPeriod   = 1;          // un dépôt par tick → traînée dense
                    config.scentLifetimeSec  = 120.0;      // persistance moyenne → dégradé d'alpha visible
                    config.scentBaseScale    = 1.2;        // intensité modérée → paliers de transparence lisibles
                    VIEW_FROM_ABOVE = true;                // vue de dessus = test décisif
                    autoshotStep = 1;
                    break;
                case 1: if (t >= 12000) { shoot("scent-01-topdown"); autoshotStep = 2; } break;  // ~12 s de marche → traînées
                case 2: if (t >= 13000) { VIEW_FROM_ABOVE = false; cameraDistance3D = -90; cameraPitch = 55; autoshotStep = 3; } break; // 3D plongeant
                case 3: if (t >= 16000) { shoot("scent-02-3d"); autoshotStep = 4; } break;
                case 4: if (t >= 17500) { System.out.println("[autoshot] terminé"); Runtime.getRuntime().halt(0); } break;
            }
        }

        /**
         * Cadre la LUNE (V1). Cale une nuit modérée (lune à mi-hauteur, pas au
         * zénith comme à minuit), vise le ciel (pitch négatif) et balaie les 4
         * azimuts cardinaux — l'un des clichés cadre forcément le disque lunaire.
         */
        private void runAutoshotMoon(long t) {
            switch (autoshotStep) {
                case 0:
                    VIEW_FROM_ABOVE = false;
                    cameraDistance3D = -120;
                    cameraPitch = -22;                              // regard vers le ciel
                    it = (int)(_myWorld.getDureeJour() * 1.28);     // nuit modérée (lune à l'est, mi-hauteur)
                    autoshotStep = 1;
                    break;
                case 1: if (t >= 2500) { rotateX = 0;   shoot("moon-yaw000"); autoshotStep = 2; } break;
                case 2: if (t >= 4000) { rotateX = 90;  shoot("moon-yaw090"); autoshotStep = 3; } break;
                case 3: if (t >= 5500) { rotateX = 180; shoot("moon-yaw180"); autoshotStep = 4; } break;
                case 4: if (t >= 7000) { rotateX = 270; shoot("moon-yaw270"); autoshotStep = 5; } break;
                case 5: if (t >= 8500) { System.out.println("[autoshot] terminé"); Runtime.getRuntime().halt(0); } break;
            }
        }

        /** Sélectionne un mouton et le suit en 3D pour exposer le halo de sélection (V3). */
        private void runAutoshotSelect(long t) {
            switch (autoshotStep) {
                case 0:
                    if (!_myWorld.moutons.isEmpty()) {
                        setSelectedAgent(_myWorld.moutons.get(0), 0);
                        cameraFollow = true;
                        VIEW_FROM_ABOVE = false;
                        orbitRadius = 14;   // gros plan 3e personne
                    }
                    autoshotStep = 1;
                    break;
                case 1: if (t >= 3500) { shoot("select-01-halo-jour"); autoshotStep = 2; } break;
                case 2: if (t >= 4200) { it += _myWorld.getDureeJour(); autoshotStep = 3; } break; // nuit
                case 3: if (t >= 7000) { shoot("select-02-halo-nuit"); autoshotStep = 4; } break;
                case 4: if (t >= 8500) { System.out.println("[autoshot] terminé"); Runtime.getRuntime().halt(0); } break;
            }
        }

        /**
         * Validation visuelle de la ligne « Odorat » (sous-projet B). Sélectionne
         * un loup (odorat fort) après avoir saturé sa zone d'odeurs proie/danger
         * pour que ses canaux s'affichent peuplés, capture sa fiche, puis
         * sélectionne un humain (sous le gate → « anosmique ») et capture la sienne.
         */
        private void runAutoshotOdorat(long t) {
            switch (autoshotStep) {
                case 0:
                    VIEW_FROM_ABOVE = false;
                    orbitRadius = 16;
                    autoshotStep = 1;
                    break;
                case 1:
                    // Chauffe : laisse la simulation produire des odeurs NATURELLES
                    // (moutons/humains qui se déplacent et déposent leur trace).
                    if (t >= 9000) autoshotStep = 2;
                    break;
                case 2:
                    // Poll chaque frame : dès qu'un loup sent réellement quelque chose,
                    // on le sélectionne et on capture — fiche peuplée SANS rien injecter.
                    if (selectStrongestSmellingLoup()) {
                        shoot("odorat-01-loup-naturel"); odoratMark = t; autoshotStep = 3;
                    } else if (t >= 30000) {   // garde-fou : capture quand même
                        if (!_myWorld.loups.isEmpty()) setSelectedAgent(_myWorld.loups.get(0), 0);
                        cameraFollow = true;
                        shoot("odorat-01-loup-naturel"); odoratMark = t; autoshotStep = 3;
                    }
                    break;
                case 3:
                    if (t >= odoratMark + 800 && !_myWorld.humains.isEmpty()) {
                        setSelectedAgent(_myWorld.humains.get(0), 0); cameraFollow = true; autoshotStep = 4;
                    } else if (t >= odoratMark + 800) { autoshotStep = 4; }
                    break;
                case 4: if (t >= odoratMark + 1100) { shoot("odorat-02-humain-anosmique"); autoshotStep = 5; } break;
                case 5: if (t >= odoratMark + 2000) { System.out.println("[autoshot] terminé"); Runtime.getRuntime().halt(0); } break;
            }
        }

        /** Sélectionne le loup dont l'odeur perçue (proie ou danger) est la plus forte,
         *  d'après les odeurs naturelles du moment. Renvoie true si ce loup sent
         *  réellement quelque chose (intensité &gt; 0) — validation visuelle de la fiche. */
        private boolean selectStrongestSmellingLoup() {
            agents.Loup best = null; double bestI = 0;
            for (agents.Loup l : _myWorld.loups) {
                agents.ai.Percept p = agents.ai.Perception.sense(l, _myWorld, _myWorld.humains, _myWorld.moutons);
                double i = Math.max(p.scentPreyIntensity, p.scentDangerIntensity);
                if (i > bestI) { bestI = i; best = l; }
            }
            if (best == null) return false;
            setSelectedAgent(best, _myWorld.loups.indexOf(best)); cameraFollow = true;
            return true;
        }

        /** Programme une capture étiquetée (lue par le bloc screenshot de display()). */
        private void shoot(String label) {
            screenshotLabel = label;
            screenshotRequested = true;
            System.out.println("[autoshot] capture " + label + " (t=" + (System.currentTimeMillis() - autoshotStartMs) + "ms)");
        }

        public void display(GLAutoDrawable gLDrawable) {

        		// ** compute FPS
        		
        		renderFrames++;
        		if ( System.currentTimeMillis() - lastTimeStamp >= 1000 )
        		{
    				int fps = ( renderFrames - lastItStamp ) / 1;   // frames de rendu / s
        			lastItStamp = renderFrames;
        			lastTimeStamp = System.currentTimeMillis();

        			lastFpsValue = fps;
        		}

        		if (AUTOSHOT) runAutoshot();

        		// ** clean screen

        		final GL2 gl = gLDrawable.getGL().getGL2();
        		profiler.begin(gl);

        		// Pilotage manuel : (dé)capture du curseur (mouse-look 3D) et
        		// recalcul du cap de l'agent selon la vue, à chaque frame.
        		updateCursorCapture();
        		long inputNow = System.nanoTime();
        		double inputDt = (keyTurnLastNanos == 0L) ? 0.0
        				: Math.min((inputNow - keyTurnLastNanos) / 1e9, KEY_TURN_MAX_DT);
        		keyTurnLastNanos = inputNow;
        		applyKeyboardTurn(inputDt);   // A/E : rotation caméra en pilotage 3D
        		applyKeyboardPan(inputDt);    // flèches / ZQSD : carte, diagonales comprises
        		updateManualControlHeading();
        		// Masque le modèle de l'agent piloté en 1ère personne (sinon il
        		// occulte la caméra placée à son œil).
        		if (selectedAgent != null) selectedAgent.hiddenFP = firstPersonControl();

        		// Draine ICI (thread de rendu) les déplacements de pan accumulés par le
        		// thread d'événements NEWT, et applique-les à movingX/movingY UNE fois
        		// pour toute la frame. Garantit que toute la passe terrain lit le même
        		// movingX → plus de déchirure d'une cellule en déplacement rapide /
        		// drag clic droit. (cf. pendingPanX/Y et panFracX/Y.)
        		applyPendingPan();

        		// ** update Cellular Automata — gelé tant que le menu de lancement
        		//    n'a pas été validé (Phase 6).
        		// Module 1 (refonte 2026-05) : on exécute 0..MAX_STEPS_PER_FRAME
        		// steps selon le temps réel écoulé (fixed-timestep accumulator).
        		// Les steps passent AVANT la caméra : la caméra suivie et les modèles
        		// lisent ainsi la même pose (sinon une frame de décalage entre eux).
            	if (config == null || !config.awaitingStart) {
            		int hz = (config != null) ? config.simulationHz : 20;
            		int speed = playback.multiplier();
            		// L'accélération relève le cap de steps/frame d'autant. En pause,
            		// hold() garde l'horloge à jour (pas de rafale au sortir de pause)
            		// sans rien accumuler : alpha, donc la pose rendue des agents, reste
            		// figé et repart de la même valeur à la reprise (world figé, caméra libre).
            		int stepsThisFrame;
            		if (playback.isRunning()) {
            			stepsThisFrame = timeKeeper.stepsToRun(hz * speed,
            					TimeKeeper.MAX_STEPS_PER_FRAME * speed);
            		} else {
            			timeKeeper.hold();
            			stepsThisFrame = 0;
            		}
            		// Mode gif : pas FIXE par image rendue (rendu image par image,
            		// indépendant du FPS — cf. AUTOSHOT_GIF).
            		if (AUTOSHOT_GIF && gifFrame >= 0) stepsThisFrame = GIF_STEPS_PER_FRAME;
            		if (AUTOSHOT_MOTION && motionFrame >= 0) stepsThisFrame = 1;
            		if (playback.isRunning()) {
            			for (int s = 0; s < stepsThisFrame; s++) {
            				_myWorld.step();
            				// Échantillonnage pour le graphe de populations (Phase 9).
            				if (_myWorld instanceof WorldOfCells) {
            					populationGraph.sample((WorldOfCells) _myWorld);
            				}
            			}
            			// L'horloge jour/nuit avance au rythme de la SIMULATION (1 tick
            			// par step) : figée en pause, ×N en accéléré, et la durée du jour
            			// respecte enfin cycleTotalSec au lieu du FPS de rendu.
            			it += stepsThisFrame;
            			profiler.addSteps(stepsThisFrame);
            		}
            	} else {
            		timeKeeper.hold();   // menu de lancement : horloge à jour, rien d'accumulé
            	}
            	// Une pose par agent et par frame, après les steps : modèles, triangles,
            	// cubes, culling, picking, halo et caméra la lisent (coût compté dans
            	// « simulation » du profileur).
            	updateAgentPoses();
            	if (AUTOSHOT_MOTION && motionPendingLog != null) logMotionPose();
            	profiler.mark(gl, "simulation");

        		// Caméra-follow (Phase 8) : recentre movingX/movingY sur l'agent
        		// sélectionné si la touche `f` a basculé le mode. movingX/Y restent
        		// entiers (case de la pose) : la grille parcourue ne change pas ; le
        		// reste (fraction de case, ancre du modèle) passe par followShiftX/Y,
        		// un glTranslatef posé après les étoiles.
        		followShiftX = 0f;
        		followShiftY = 0f;
        		// 1re personne : l'œil est celui de l'agent, le suivi est forcé (un défilement
        		// en 3e personne ou en vue de dessus l'avait peut-être coupé).
        		if (firstPersonControl()) cameraFollow = true;
        		if (cameraFollow && selectedAgent != null) {
        			int w = _myWorld.getWidth();
        			int h = _myWorld.getHeight();
        			double rx = selectedAgent.renderX(), ry = selectedAgent.renderY();
        			int cx = (int) Math.floor(rx), cy = (int) Math.floor(ry);
        			movingX = ((cx - dxView / 2) % w + w) % w;
        			movingY = ((cy - dyView / 2) % h + h) % h;
        			if (agentsSmooth) {
        				// La caméra vise le modèle : GLB planté au coin de case (−lenX, cf.
        				// Loup.displayLoupAt), cube centré sur la case (cf. agentAnchorX).
        				boolean corner = selectedAgent.renderAnchoredAtCorner();
        				followShiftX = (float) ((rx - cx) * stepX) - (corner ? lenX : 0f);
        				followShiftY = (float) ((ry - cy) * stepY) - (corner ? lenY : 0f);
        			}
        			panFracX = 0; panFracY = 0;   // le suivi impose la case : pas de reste de pan
        		} else {
        			// Pan libre : la fraction de case passe par le même glTranslatef.
        			followShiftX = (float) (panFracX * stepX);
        			followShiftY = (float) (panFracY * stepY);
        		}

        		// Cycle jour/nuit : calcule direction/couleurs du soleil et applique
        		// glClearColor + glFog COLOR. La POSITION/AMBIENT/DIFFUSE de la lumière
        		// sont appliqués plus bas, APRÈS les transforms caméra (cf. note dans
        		// updateSunAndSky).
        		updateSunAndSky(gl);

                gl.glClear(GL.GL_COLOR_BUFFER_BIT);
                gl.glClear(GL.GL_DEPTH_BUFFER_BIT);

                // Vue de dessus : passer en perspective « téléobjectif »
                // (FOV étroit + grande distance). Garde un peu de parallaxe
                // (les objets en altitude se décalent légèrement) sans
                // l'énorme effet d'une perspective standard à courte distance.
                // Le rapport FOV/distance fait que le décalage est ~5× plus
                // petit qu'en frustum « normal ». Push/pop autour du rendu 3D
                // pour ne pas casser overlays 2D ni picking.
                boolean topDownOrthoPushed = false;
                if (VIEW_FROM_ABOVE) {
                    gl.glMatrixMode(GLMatrixFunc.GL_PROJECTION);
                    gl.glPushMatrix();
                    gl.glLoadIdentity();
                    float aspect = (float) viewportWidth / (float) viewportHeight;
                    float telephotoFh = TOPDOWN_FH;  // FOV vertical ~4.6° (très téléobjectif → parallax très faible)
                    float telephotoFw = telephotoFh * aspect;
                    gl.glFrustumf(-telephotoFw, telephotoFw, -telephotoFh, telephotoFh,
                            1.0f, 60000.0f);  // far agrandi : la distance de cadrage auto peut être grande
                    gl.glMatrixMode(GLMatrixFunc.GL_MODELVIEW);
                    topDownOrthoPushed = true;
                }
                gl.glLoadIdentity();

                // V8 — secousse sur FRONT MONTANT d'éruption (manuelle ou AUTO via
                // pErruption) : déclenche le shake une seule fois au démarrage.
                if (_myWorld instanceof WorldOfCells) {
                	boolean erupt = ((WorldOfCells) _myWorld).lavaCA != null
                			&& ((WorldOfCells) _myWorld).lavaCA.getbErupt() == 1;
                	if (erupt && !wasErupting) triggerShake(1.6f);
                	wasErupting = erupt;
                }

                // V8 — secousse caméra (screen shake) : petit décalage aléatoire
                // décroissant en eye-space, appliqué avant les transforms de vue
                // pour faire trembler toute la scène pendant une éruption.
                if (shakeTicks > 0) {
                	float decay = shakeTicks / (float) SHAKE_DURATION;
                	float amp = shakeMag * decay;
                	gl.glTranslatef((float)(Math.random()*2-1) * amp,
                	                (float)(Math.random()*2-1) * amp, 0f);
                	shakeTicks--;
                }

                // L'ancien bloc d'affichage FPS / heure était dessiné ici via
                // glWindowPos2d. Il est remplacé par le HUD overlay 2D, dessiné en
                // fin de frame pour rester par-dessus la scène 3D (cf. plus bas).

                // ** render all : active la lumière, les couleurs seront posées après
                // les transformations caméra (pour que la direction soleil soit en world-space).

                if ( MY_LIGHT_RENDERING ){
	                gl.glEnable(GL2.GL_LIGHT1);
	                gl.glEnable(GL2.GL_LIGHTING);
	                gl.glEnable(GL2.GL_COLOR_MATERIAL);
                }
                else{
                    gl.glDisable(GL2.GL_LIGHT1);
                    gl.glDisable(GL2.GL_LIGHTING);
                    gl.glDisable(GL2.GL_COLOR_MATERIAL);
                }
                
                // ***
                
                //gl.glTranslatef(0.0f, 0.0f, -100.0f); // 0,0,-5
 
                //rotate on the three axis
                //gl.glRotatef(rotateT, 1.0f, 0.0f, 0.0f);
                //gl.glRotatef(rotateT, 0.0f, 1.0f, 0.0f);
                //gl.glRotatef(rotateT, 0.0f, 0.0f, 1.0f);
                /**/
                //gl.glPushMatrix(); gl.glPopMatrix();
                /**/
                /* DEBUG: as seen from above 
                gl.glTranslatef(0.0f, 0.0f, 500.0f); // 0,0,-5
                //gl.glRotatef(rotateT, 0.0f, 0.0f, 1.0f);
                // DEBUG
                /**/

                /*
                // DEBUG
                gl.glTranslatef(0.0f, 0.0f, -500.0f); // 0,0,-5
                //gl.glRotatef(rotateT, 0.0f, 0.0f, 1.0f);
                //gl.glRotatef(-90.f, 1.0f, 0.0f, 0.0f);
                gl.glRotatef(-90.f, 0.0f, 0.0f, 1.0f);
                // DEBUG
                /**/

                if ( VIEW_FROM_ABOVE == true )
                {
                	// Vue de dessus : pas de brouillard (le terrain est loin de la caméra).
                	// Zoom AUTO : on cadre exactement la fenêtre de rendu
                	// (viewDistanceCells) pour qu'elle REMPLISSE l'écran — fini les
                	// bandes noires, et les agents hors fenêtre tombent hors écran
                	// (cullés par isAgentOnScreen). La taille de la map est inchangée.
                	// max(1,aspect) → on couvre le grand côté de l'écran. La molette
                	// modifie viewDistanceCells (cf. mouseWheelMoved) pour (dé)zoomer.
                	float tdAspect = (float) viewportWidth / (float) viewportHeight;
                	int   tdR      = Math.min(topDownViewCells, Math.max(8, Math.min(dxView, dyView)/2 - 5));
                	float tdFit    = (tdR * stepX) / (TOPDOWN_FH * Math.max(1f, tdAspect));
                	gl.glTranslatef(0.0f, 0.0f, -tdFit);
                	gl.glDisable(GL2.GL_FOG);
                }
                else if ( firstPersonControl() )
                {
                	// Vue PREMIÈRE PERSONNE (pilotage 3D) : caméra placée à l'œil
                	// de l'agent (pas de recul orbital), orientée par le mouse-look
                	// (rotateX = yaw, cameraPitch = tangage). Le centrage XY sur
                	// l'agent est déjà fait via movingX/movingY (cameraFollow forcé).
                	// Œil à l'altitude rendue de l'agent (pile comprise, −1 dans l'eau).
                	float agentAltitudeWorld = selectedAgent.renderAltitude(_myWorld,
                			(float) heightBooster * heightFactor);
                	gl.glRotatef(cameraPitch, 1.0f, 0.0f, 0.0f);
                	gl.glRotatef(rotateX,     0.0f, 1.0f, 0.0f);
                	gl.glRotatef(-90.f,       1.0f, 0.0f, 0.0f);
                	gl.glTranslatef(0.0f, 0.0f, -agentAltitudeWorld - FP_EYE_HEIGHT);
                	gl.glEnable(GL2.GL_FOG);
                }
                else if ( thirdPersonControl() )
                {
                	// Pilotage 3e PERSONNE : orbite comme le suivi, mais au cap de la
                	// 1re personne (rotateX) : la caméra reste derrière le regard, ZQSD
                	// et A/E gardent le même sens. Plongée pilotOrbitPitch (glisser),
                	// recul orbitRadius (molette), focale comme le suivi.
                	float agentAltitudeWorld = selectedAgent.renderAltitude(_myWorld,
                			(float) heightBooster * heightFactor);
                	gl.glTranslatef(0.0f, 0.0f, -orbitRadius);
                	gl.glRotatef(pilotOrbitPitch, 1.0f, 0.0f, 0.0f);
                	gl.glRotatef(rotateX,         0.0f, 1.0f, 0.0f);
                	gl.glRotatef(-90.f, 1.0f, 0.0f, 0.0f);
                	float focalZ = Math.max(ORBIT_FOCAL_Z_MIN, orbitRadius * ORBIT_FOCAL_Z_RATIO);
                	gl.glTranslatef(0.0f, 0.0f, -agentAltitudeWorld - focalZ);
                	gl.glEnable(GL2.GL_FOG);
                }
                else if ( cameraFollow && selectedAgent != null )
                {
                	// Orbit caméra 3e personne autour de l'agent suivi (clic
                	// gauche-drag modifie orbitYaw / orbitPitch). Le centrage
                	// XY sur l'agent est géré via movingX/movingY plus haut.
                	// Centrage Z : on translate la scène de -agentAltitudeWorld
                	// pour que l'altitude du sol sous l'agent soit ramenée à 0,
                	// sinon la caméra reste au niveau de la mer et passe sous
                	// les montagnes quand l'agent grimpe.
                	// Focale à l'altitude rendue de l'agent (pile comprise, −1 dans l'eau).
                	float agentAltitudeWorld = selectedAgent.renderAltitude(_myWorld,
                			(float) heightBooster * heightFactor);
                	gl.glTranslatef(0.0f, 0.0f, -orbitRadius);
                	gl.glRotatef(orbitPitch, 1.0f, 0.0f, 0.0f);
                	gl.glRotatef(orbitYaw,   0.0f, 1.0f, 0.0f);
                	gl.glRotatef(-90.f, 1.0f, 0.0f, 0.0f);
                	// Focal point : altitude du sol sous l'agent + offset vertical
                	// PROPORTIONNEL au radius (cf. ORBIT_FOCAL_Z_RATIO) pour garder
                	// le sujet centré à tous les niveaux de zoom (style Minecraft).
                	float focalZ = Math.max(ORBIT_FOCAL_Z_MIN, orbitRadius * ORBIT_FOCAL_Z_RATIO);
                	gl.glTranslatef(0.0f, 0.0f, -agentAltitudeWorld - focalZ);
                	gl.glEnable(GL2.GL_FOG);
                }
                else
                {
                	// 3D libre : rotation FPS yaw + pitch, translateZ pour la
                	// hauteur, cameraDistance3D pour la distance au point
                	// regardé (modulée à la molette).
                	gl.glTranslatef(0.0f, translateZ, cameraDistance3D);
                	gl.glRotatef(cameraPitch, 1.0f, 0.0f, 0.0f);
                	gl.glRotatef(rotateX,     0.0f, 1.0f, 0.0f);
                	gl.glRotatef(-90.f, 1.0f, 0.0f, 0.0f);
                	gl.glEnable(GL2.GL_FOG);
                }

                // Soleil : direction et couleur appliquées MAINTENANT, dans le repère
                // world-space après les rotations caméra. Une lumière directionnelle
                // (w=0) est transformée par la 3x3 rotation du modelview, ce qui
                // garantit que le soleil reste fixe dans le ciel pendant que la
                // caméra tourne (rotateX).
                if ( MY_LIGHT_RENDERING ) {
                	gl.glLightfv(GL2.GL_LIGHT1, GL2.GL_POSITION, sunDirGL, 0);
                	gl.glLightfv(GL2.GL_LIGHT1, GL2.GL_AMBIENT,  sunAmbient, 0);
                	gl.glLightfv(GL2.GL_LIGHT1, GL2.GL_DIFFUSE,  sunDiffuse, 0);
                }

                // Étoiles dans le ciel : rendues APRÈS transforms caméra et AVANT le
                // terrain (depth write désactivé, donc terrain devant). Visibles
                // uniquement la nuit.
                displayStars(gl);

                // Caméra suivie : fraction de case de la pose (et ancre du modèle),
                // posée APRÈS les étoiles pour que le ciel ne glisse pas avec le sol.
                // Tout ce qui suit (terrain, objets, agents, picking) est décalé.
                if (followShiftX != 0f || followShiftY != 0f) {
                	gl.glTranslatef(-followShiftX, -followShiftY, 0f);
                }

                // Lampes lunaires bleutées (bergerie + wolfHome + 4 random),
                // éteintes le jour, intensité scaled par currentNightFactor. Après
                // le décalage de la caméra suivie : leurs positions suivent le terrain.
                if ( MY_LIGHT_RENDERING ) applyMoonLights(gl);

                // getJour()/setJour() est maintenant synchronisé par updateSunAndSky()
                // selon l'altitude du soleil. Plus de toggle à it%dureeJour ici —
                // le clic droit shift directement 'it' pour basculer.
                // NB : 'it' (horloge jour/nuit) n'est PLUS incrémenté par frame de
                // rendu ici — il avance dans le step loop, au rythme de la simulation
                // (cf. « it += stepsThisFrame »), donc figé en pause et accéléré en xN.

                /*
                if ( it % 30 == 0 )//&& it != 0)
                	movingIt++;
                movingIt=0;
                movingIt=dxView+1;
                */

            	profiler.mark(gl, "camera+ciel");

        		// ** draw everything
    		//
    		// PASSE 1a : terrain texturé pour les cellules de TERRE (texture de bruit
    		//            modulée par glColor pour préserver le cycle jour/nuit).
    		// PASSE 1b : terrain en couleur plate pour les cellules d'EAU (l'eau ne
    		//            doit pas avoir de grain visible).
    		// PASSE 2  : objets (Tree/Grass/Stone/Lave + UniqueObjects), texture
    		//            désactivée car leurs glVertex3f n'émettent pas de glTexCoord2f.

                // Fenêtre de rendu : on ne dessine que les cases proches de la
                // caméra (centrée sur dxView/2, dyView/2). R vient du slider
                // « Distance de vue » (défaut dérivé du brouillard). Purement
                // visuel — la simulation (world.step) tourne sur toute la carte.
                // Rayon de la fenêtre : la vue de dessus a son PROPRE zoom
                // (topDownViewCells), découplé de la distance de vue 3D
                // (config.viewDistanceCells) → l'un n'affecte pas l'autre.
                int viewR;
                if (VIEW_FROM_ABOVE) {
                    // -5 cases de marge : au dézoom max on ne voit pas le bord du terrain.
                    viewR = Math.min(topDownViewCells, Math.max(8, Math.min(dxView, dyView)/2 - 5));
                } else {
                    viewR = (config != null && config.viewDistanceCells > 0) ? config.viewDistanceCells : dxView;
                }
                // Vue de dessus : le cadrage remplit l'écran avec viewR cases pile ; le
                // décalage fractionnaire (pan libre, suivi) glisse la carte jusqu'à une
                // case : une rangée de plus de chaque côté évite de découvrir le ciel.
                int winR = VIEW_FROM_ABOVE ? viewR + 1 : viewR;
                int[] xWin = ViewWindow.of(dxView, winR);
                int[] yWin = ViewWindow.of(dyView, winR);

                final boolean useTex = (groundTex != null);
                if (useTex) {
                        gl.glEnable(GL.GL_TEXTURE_2D);
                        // GL_ADD : la texture (mostly black + highlights clairs) S'AJOUTE
                        // à la couleur de cellule au lieu de la multiplier. Donne des
                        // éclats brillants sur le sable au lieu de taches sombres.
                        gl.glTexEnvi(GL2.GL_TEXTURE_ENV, GL2.GL_TEXTURE_ENV_MODE, GL2.GL_ADD);
                        groundTex.bind(gl);
                }

                // Couleur de sommet calculée UNE fois par sommet et par frame : un
                // sommet est partagé par 4 cases, et sa couleur (terrain + teintes
                // forêt/broutage/eau/neige) ne dépend que de ses coordonnées monde.
                // Le cache donne donc exactement les mêmes couleurs, 4× moins cher.
                final int vxCount = xWin[1] - xWin[0] + 1;
                final int vyCount = yWin[1] - yWin[0] + 1;
                if (vertexColorCache.length < vxCount * vyCount * 3)
                	vertexColorCache = new float[vxCount * vyCount * 3];
                {
                	worlds.WorldOfCells wcTint = (worlds.WorldOfCells)_myWorld;
                	for (int vx = 0; vx < vxCount; vx++) {
                		for (int vy = 0; vy < vyCount; vy++) {
                			int wx = xWin[0] + vx + movingX, wy = yWin[0] + vy + movingY;
                			float[] vcol = wcTint.getVertexTerrainColor(wx, wy);
                			wcTint.applyForestTint(wx, wy, vcol); // marqueur de forêt : teinte le sol
                			wcTint.applyGrazedTint(wx, wy, vcol); // V4 — herbe broutée (sous la neige)
                			wcTint.applyWaterTint(wx, wy, vcol);  // L7 — eau de ruissellement
                			wcTint.applySnowTint(wx, wy, vcol);   // L7 — neige (par-dessus la forêt)
                			int k = (vx * vyCount + vy) * 3;
                			vertexColorCache[k] = vcol[0]; vertexColorCache[k+1] = vcol[1]; vertexColorCache[k+2] = vcol[2];
                		}
                	}
                }

                // Sommets partagés (grille) : valable tant que les 4 coins d'une
                // case ont le même facteur de lissage (toujours 1 aujourd'hui).
                final boolean terrainVA = !TERRAIN_IMMEDIATE
                		&& smoothFactor[0] == smoothFactor[1] && smoothFactor[1] == smoothFactor[2]
                		&& smoothFactor[2] == smoothFactor[3];
                if (terrainVA) {
                	if ( MY_LIGHT_RENDERING_HIGHT && MY_LIGHT_RENDERING && VIEW_FROM_ABOVE != true)
                	{
                		float[] lightColorSpecular = {0.8f, 0.8f, 0.3f, 1f};
                		gl.glMaterialfv( GL.GL_FRONT_AND_BACK, GL2.GL_SPECULAR, lightColorSpecular, 0 );
                		gl.glMateriali( GL.GL_FRONT_AND_BACK, GL2.GL_SHININESS, 5 );
                	}
                	terrainMesh.ensureCapacity(vxCount, vyCount);
                	float[] pos = terrainMesh.pos, nrm = terrainMesh.nrm, tex = terrainMesh.tex;
                	for (int vx = 0; vx < vxCount; vx++) {
                		int gx = xWin[0] + vx;
                		int cx = (gx + movingX) % (dxView-1);
                		float px = offset + (gx - 1) * stepX + lenX; // = coin +lenX de la case gx-1
                		for (int vy = 0; vy < vyCount; vy++) {
                			int gy = yWin[0] + vy;
                			int cy = (gy + movingY) % (dyView-1);
                			int k = vx * vyCount + vy;
                			float zValue = 0.f;
                			if ( VIEW_FROM_ABOVE == false ) {
                				double altitude = _myWorld.getCellHeight(cx, cy) * heightBooster;
                				zValue = heightFactor*(float)altitude * smoothFactor[0];
                			}
                			pos[k*3]   = px;
                			pos[k*3+1] = offset + (gy - 1) * stepY + lenY;
                			pos[k*3+2] = zValue;
                			float[] n = normals[cx][cy];
                			nrm[k*3] = n[0]; nrm[k*3+1] = n[1]; nrm[k*3+2] = n[2];
                			tex[k*2]   = (gx + movingX) * TEX_TILES_PER_CELL;
                			tex[k*2+1] = (gy + movingY) * TEX_TILES_PER_CELL;
                		}
                	}
                	terrainMesh.draw(gl, vertexColorCache, useTex);
                } else {
            	gl.glBegin(GL2.GL_QUADS);

                for ( int x = xWin[0] ; x < xWin[1] ; x++ ){
                	for ( int y = yWin[0] ; y < yWin[1] ; y++ )
                	{
           			 	// Technique des jeux : on dessine TOUTES les cases, y compris
           			 	// sous l'eau (le terrain plonge en continu → fond marin).
           			 	// L'eau est ensuite un plan translucide unique (passe 1b),
           			 	// la ligne d'eau étant lissée per-pixel par le depth-buffer.
	                	if ( MY_LIGHT_RENDERING_HIGHT && MY_LIGHT_RENDERING && VIEW_FROM_ABOVE != true)
                        {
	                		float[] lightColorSpecular = {0.8f, 0.8f, 0.3f, 1f};
	                        gl.glMaterialfv( GL.GL_FRONT_AND_BACK, GL2.GL_SPECULAR, lightColorSpecular, 0 );
	                        gl.glMateriali( GL.GL_FRONT_AND_BACK, GL2.GL_SHININESS, 5 );
                        }

                        for ( int i = 0 ; i < 4 ; i++ )
                        {
                        	int xIt = i==1||i==2?1:0;
                        	int yIt = i==0||i==1?1:0;
                        	float xSign = i==1||i==2?1.f:-1.f;
                        	float ySign = i==0||i==1?1.f:-1.f;

                            float zValue = 0.f;

                        	if ( VIEW_FROM_ABOVE == false )
	                        {
	                        	// Plus de clamp à 0 : les sommets sous l'eau gardent leur
	                        	// altitude réelle (négative) → le fond marin est continu.
	                        	double altitude = _myWorld.getCellHeight((x+xIt+movingX) % (dxView-1), (y+yIt+movingY) % (dyView-1)) * heightBooster;
	                        	zValue = heightFactor*(float)altitude * smoothFactor[i];
	                        }

	                        // UV = position monde * scale, continue à travers les cellules.
	                        // GL_REPEAT s'occupe du wrap, donc seamless naturellement.
	                        float u = (x + xIt + movingX) * TEX_TILES_PER_CELL;
	                        float v = (y + yIt + movingY) * TEX_TILES_PER_CELL;

	                        // Normale précalculée du sommet — donne du relief sous
	                        // la lumière directionnelle (face éclairée / face ombragée).
	                        // Même grille/wrap que l'altitude lue ci-dessus (getCellHeight,
	                        // tore de taille dxView-1) — cf. note dans precomputeNormals().
	                        float[] n = normals[(x+xIt+movingX) % (dxView-1)][(y+yIt+movingY) % (dyView-1)];
	                        gl.glNormal3f(n[0], n[1], n[2]);
	                        gl.glTexCoord2f(u, v);
	                        int ck = ((x + xIt - xWin[0]) * vyCount + (y + yIt - yWin[0])) * 3;
	                        gl.glColor3f(vertexColorCache[ck], vertexColorCache[ck+1], vertexColorCache[ck+2]);
	                        gl.glVertex3f( offset+x*stepX+xSign*lenX, offset+y*stepY+ySign*lenY, zValue);
                        }
                	}
        		}

	            gl.glEnd();
                }

	            if (useTex) gl.glDisable(GL.GL_TEXTURE_2D);
	            profiler.mark(gl, "terrain");

	            // ** PASSE 1b : EAU — quads à z=0 colorés PAR PROFONDEUR (bordure claire
	            //    -> large bleu nuit), lighting OFF (couleur stable, pas de scintillement
	            //    spéculaire selon l'angle), assombris jour/nuit, semi-opaques. Dessinés
	            //    sur les cases immergées + 1 case de rivage (couvre la plage qui plonge
	            //    sous 0). polygon-offset -> l'eau gagne proprement le depth-test sur le
	            //    fond marin peu profond (anti z-fighting). En vue de dessus : sauté (sol
	            //    plat à z=0, déjà coloré par sommet) pour ne pas recouvrir la carte.
	            if ( VIEW_FROM_ABOVE == false )
	            {
	            	gl.glPushAttrib(GL2.GL_ENABLE_BIT | GL2.GL_DEPTH_BUFFER_BIT | GL2.GL_POLYGON_BIT);
	            	gl.glDisable(GL2.GL_LIGHTING);   // couleur stable (indépendante de l'angle)
	            	gl.glDisable(GL.GL_TEXTURE_2D);
	            	gl.glEnable(GL.GL_BLEND);
	            	gl.glBlendFunc(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA);
	            	gl.glDisable(GL.GL_CULL_FACE);
	            	// La surface d'eau ÉCRIT la profondeur : les objets sous l'eau
	            	// (obsidienne sur le fond, etc.) dessinés APRÈS sont alors masqués
	            	// par la surface au lieu d'apparaître par-dessus. Effet bonus : un
	            	// agent à z=-1 voit le HAUT de son corps dépasser (z>0, visible) et
	            	// le bas masqué par la surface → « à moitié immergé » automatique.
	            	gl.glDepthMask(true);
	            	gl.glEnable(GL2.GL_POLYGON_OFFSET_FILL);
	            	gl.glPolygonOffset(-1.0f, -1.0f); // anti z-fighting avec le fond marin peu profond


	            	float dayF = 0.25f + 0.75f * (1f - currentNightFactor);
	            	int nx = dxView-1, ny = dyView-1;
	            	double maxD = -_myWorld.getMinEverHeight(); if (maxD <= 0) maxD = 1;

	            	// MÉTHODE COIN DIAGONAL : l'eau (h<0) = quad plein (2 triangles) ;
	            	// une case de TERRE de rivage avec EXACTEMENT 2 voisins eau
	            	// ADJACENTS reçoit un triangle d'eau qui coupe son coin → la côte
	            	// passe d'un angle droit (90°) à une diagonale (45°).
	            	if (!Boolean.getBoolean("water.immediate")) {
	            		drawWaterArrays(gl, xWin, yWin, nx, ny, maxD, dayF);
	            	} else {
	            	gl.glBegin(GL2.GL_TRIANGLES);
	            	for ( int x = xWin[0] ; x < xWin[1] ; x++ ) {
	            		for ( int y = yWin[0] ; y < yWin[1] ; y++ ) {
	            			boolean self = _myWorld.getCellHeight(((x+movingX)%nx+nx)%nx, ((y+movingY)%ny+ny)%ny) < 0;
	            			if (self) {
	            				// case eau : quad plein = 2 triangles (0,1,2) + (0,2,3)
	            				emitWaterVertex(gl, x, y, 0, nx, ny, maxD, dayF);
	            				emitWaterVertex(gl, x, y, 1, nx, ny, maxD, dayF);
	            				emitWaterVertex(gl, x, y, 2, nx, ny, maxD, dayF);
	            				emitWaterVertex(gl, x, y, 0, nx, ny, maxD, dayF);
	            				emitWaterVertex(gl, x, y, 2, nx, ny, maxD, dayF);
	            				emitWaterVertex(gl, x, y, 3, nx, ny, maxD, dayF);
	            			} else {
	            				// case terre : coupe diagonale si 2 voisins eau adjacents
	            				boolean wN = _myWorld.getCellHeight(((x+movingX)%nx+nx)%nx, ((y+movingY+1)%ny+ny)%ny) < 0;
	            				boolean wS = _myWorld.getCellHeight(((x+movingX)%nx+nx)%nx, ((y+movingY-1)%ny+ny)%ny) < 0;
	            				boolean wE = _myWorld.getCellHeight(((x+movingX+1)%nx+nx)%nx, ((y+movingY)%ny+ny)%ny) < 0;
	            				boolean wW = _myWorld.getCellHeight(((x+movingX-1)%nx+nx)%nx, ((y+movingY)%ny+ny)%ny) < 0;
	            				int omit = -1;                 // coin de TERRE exclu du triangle d'eau
	            				if      (wN && wE) omit = 3;   // eau N+E → terre = SO (i3)
	            				else if (wE && wS) omit = 0;   // eau E+S → terre = NO (i0)
	            				else if (wS && wW) omit = 1;   // eau S+O → terre = NE (i1)
	            				else if (wW && wN) omit = 2;   // eau O+N → terre = SE (i2)
	            				if (omit >= 0)
	            					for (int ci = 0 ; ci < 4 ; ci++)
	            						if (ci != omit) emitWaterVertex(gl, x, y, ci, nx, ny, maxD, dayF);
	            			}
	            		}
	            	}
	            	gl.glEnd();
	            	}
	            	gl.glPopAttrib();
	            }
	            profiler.mark(gl, "eau");

	            // ** PASSE 2 : objets non-texturés

	            gl.glBegin(GL2.GL_QUADS);
	            // Une normale unique pour tous les objets — ils n'ont pas leurs propres
	            // glNormal3f, donc sans ça ils hériteraient de la dernière normale de
	            // l'eau (ou du sol). Ça les met tous sous le même éclairage diffus.
	            gl.glNormal3f(0f, 0f, 1f);

                if ( DISPLAY_OBJECTS == true)
                {
	                for ( int x = xWin[0] ; x < xWin[1] ; x++ ) {
	                	for ( int y = yWin[0] ; y < yWin[1] ; y++ )
	                	{
		                	double height = _myWorld.getCellHeight(x+movingX,y+movingY);
	           			 	int forestState = _myWorld.getForestCAValue(x+movingX,y+movingY);

	                    	float normalizeHeight = ( smoothFactor[0] + smoothFactor[1] + smoothFactor[2] + smoothFactor[3] ) / 4.f * (float)heightBooster * heightFactor;
	                    	nHeihtCommonObj=normalizeHeight;

	                    	// Rendu de la stack de couches (système Layer) :
	                    	// itère du bas vers le haut, en faisant glisser zCursor.
	                    	// Remplace les anciens appels displayObjectStone/Lave
	                    	// (devenus no-op après le refactor).
	                    	float zCursor = (float)(height * normalizeHeight);
	                    	for (objects.Layer __layer : _myWorld.getStack(x + movingX, y + movingY)) {
	                    		switch (__layer.material) {
	                    			case STONE:
	                    			case OBSIDIAN:
	                    			case BASALT:
	                    			case GRANITE:
	                    				// Mêmes 6 faces que la pierre standard, la
	                    				// couleur est dispatché dans StoneBlock
	                    				// selon le material. Module 4 : passe le
	                    				// lineage pour teinter selon l'éruption d'origine.
	                    				objects.blocks.StoneBlock.drawAt(_myWorld, gl, __layer.material,
	                    						x, y, zCursor, __layer.thickness, __layer.lineage,
	                    						offset, stepX, stepY, lenX, lenY,
	                    						movingX, movingY);
	                    				break;
	                    			case LAVA:
	                    				// Module physique cooling (2026-05-27) : seuils dérivés
	                    				// pour le rendu couleur par phase. Utilise SimulationConfig
	                    				// (la variable `config` du Landscape peut être null en mode
	                    				// debug — fallback sur l'instance singleton).
	                    				SimulationConfig _cfgRender = (config != null) ? config : SimulationConfig.getInstance();
	                    				int _solidifyEndTicksRender = Math.max(1,
	                    						(int)(_cfgRender.solidifyEndSec * _cfgRender.simulationHz));
	                    				int _solidifyStartTicksRender = Math.round(_solidifyEndTicksRender * 0.6f);
	                    				objects.blocks.LavaBlock.drawAt(_myWorld, gl,
	                    						x, y, zCursor, __layer.thickness, __layer.state,
	                    						__layer.persistent, __layer.lineage,
	                    						_solidifyStartTicksRender, _solidifyEndTicksRender,
	                    						offset, stepX, stepY, lenX, lenY,
	                    						movingX, movingY);
	                    				break;
	                    		}
	                    		zCursor += __layer.thickness;
	                    	}

	                    	// Végétation : Tree / Grass utilisent leur propre
	                    	// altitude via World.getCellTopAltitude (cf. patch).
	                    	_myWorld.displayObjectTree(_myWorld,gl,forestState, x, y, height, offset, stepX, stepY, lenX, lenY, normalizeHeight,movingX,movingY);
	                    	// L'herbe est dessinée juste après, dans son propre lot (passe 2a).
	                	}
	                }

	            	float normalizeHeight = (float)heightBooster * heightFactor;
	            	nHeihtUniqueObj=normalizeHeight;
	            	// Décor statique : suit le toggle `o` (DISPLAY_OBJECTS).
	            	_myWorld.displayStaticUniqueObjects(_myWorld,gl,movingX,movingY,offset,stepX,stepY,lenX,lenY,normalizeHeight);
	            }

	            // Agents : toujours dessinés (même quand `o` est OFF) sinon on
	            // perd la lisibilité de la simulation.
	            {
	            	float normalizeHeightAgents = (float)heightBooster * heightFactor;
	            	_myWorld.displayDynamicUniqueObjects(_myWorld,gl,movingX,movingY,offset,stepX,stepY,lenX,lenY,normalizeHeightAgents);
	            }

	            gl.glEnd();

	            // ** PASSE 2a : herbe. Chaque touffe est un « V » de brins dont les deux
	            //    faces doivent se voir : on coupe le culling le temps de ce lot plutôt
	            //    que d'émettre chaque brin dans les deux sens (2× moins de sommets).
	            //    Opaque + test de profondeur : l'ordre par rapport aux couches et aux
	            //    agents ne change pas l'image. Normale (0,0,1) comme dans la passe 2.
	            if ( DISPLAY_OBJECTS == true )
	            {
	            	boolean cullWasOn = gl.glIsEnabled(GL.GL_CULL_FACE);
	            	gl.glDisable(GL.GL_CULL_FACE);
	            	gl.glNormal3f(0f, 0f, 1f);
	            	float normalizeHeightGrass = ( smoothFactor[0] + smoothFactor[1] + smoothFactor[2] + smoothFactor[3] ) / 4.f * (float)heightBooster * heightFactor;
	            	gl.glBegin(GL2.GL_QUADS);
	            	for ( int x = xWin[0] ; x < xWin[1] ; x++ ) {
	            		for ( int y = yWin[0] ; y < yWin[1] ; y++ ) {
	            			int herbeState = _myWorld.getGrassCAValue(x+movingX,y+movingY);
	            			if (herbeState < 1 || herbeState > 4) continue;
	            			double height = _myWorld.getCellHeight(x+movingX,y+movingY);
	            			_myWorld.displayObjectGrass(_myWorld,gl,herbeState, x, y, height, offset, stepX, stepY, lenX, lenY, normalizeHeightGrass,movingX,movingY);
	            		}
	            	}
	            	gl.glEnd();
	            	if (cullWasOn) gl.glEnable(GL.GL_CULL_FACE);
	            }
	            profiler.mark(gl, "couches+herbe+decor");

	            // ** PASSE 2b : arbres complets (tronc cylindre + feuillage cône via display lists).
	            // Hors d'un glBegin — display lists ouvrent leur propre glBegin en interne.
	            if ( DISPLAY_OBJECTS == true )
	            {
	            	float normalizeHeightTrees = ( smoothFactor[0] + smoothFactor[1] + smoothFactor[2] + smoothFactor[3] ) / 4.f * (float)heightBooster * heightFactor;
	            	treeFrustum.update(gl);   // caméra de cette frame → arbres hors champ sautés
	            	objects.vegetation.Tree.beginTrees(gl);   // états du modèle posés une fois pour tous les arbres
	            	for ( int x = xWin[0] ; x < xWin[1] ; x++ ) {
	            		for ( int y = yWin[0] ; y < yWin[1] ; y++ ) {
	            			int forestState = _myWorld.getForestCAValue(x+movingX, y+movingY);
	            			if (forestState < 1 || forestState > 5) continue;
	            			double height = _myWorld.getCellHeight(x+movingX, y+movingY);
	            			objects.vegetation.Tree.displayTreeAt(_myWorld, gl, forestState, x, y, height, offset, stepX, stepY, lenX, lenY, normalizeHeightTrees, movingX, movingY, treeFrustum);
	            		}
	            	}
	            	objects.vegetation.Tree.endTrees(gl);
	            }
	            profiler.mark(gl, "arbres");


	            // Passe 2c : moutons via modèle GLB Blender (modddif.com, 10k faces).
	            // Hors glBegin comme les arbres, parce que opengldraw fait un
	            // glCallList qui ouvre son propre glBegin en interne.
	            //
	            // FRUSTUM CULLING : chaque mouton est un mesh lourd (10k tris) et le
	            // rendu est logiciel (Mesa). On projette le centre de l'agent à
	            // l'écran et on saute ceux qui sont derrière la caméra ou bien
	            // au-delà des bords (avec marge pour ne pas faire « pop » un mouton
	            // dont le corps déborde encore à l'écran alors que son centre est
	            // sorti). Gain ×3-5 selon la vue, zéro perte de qualité.
	            {
	            	WorldOfCells wcMoutons = (WorldOfCells) _myWorld;
	            	float normalizeHeightMoutons = (float)heightBooster * heightFactor;
	            	// Émission auto des agents modulée par le jour : pleine de jour,
	            	// quasi nulle la nuit (sinon ils brillent dans le noir).
	            	float dayFactor = 1f - currentNightFactor;

	            	// Matrices capturées une seule fois pour toute la passe.
	            	double[] mv   = new double[16];
	            	double[] proj = new double[16];
	            	int[]    view = new int[4];
	            	double[] win  = new double[3];
	            	gl.glGetDoublev(GL2.GL_MODELVIEW_MATRIX,  mv,   0);
	            	gl.glGetDoublev(GL2.GL_PROJECTION_MATRIX, proj, 0);
	            	gl.glGetIntegerv(GL2.GL_VIEWPORT,         view, 0);
	            	final double marginPx = 120.0; // tolérance bord (corps du mouton)
	            	// Niveau de détail de l'animation : taille du modèle à l'écran (px).
	            	double lodPx = (config != null) ? config.animLodPx : 0;

	            	for (int i = 0; i < wcMoutons.moutons.size(); i++) {
	            		agents.Mouton mt = wcMoutons.moutons.get(i);
	            		if (!isAgentOnScreen(mt, mv, proj, view, win, marginPx)) { mt.setRenderOffScreen(); continue; }
	            		updateAgentDetail(mt, mv, proj, view, win, lodPx);
	            		agents.Mouton.displayMoutonAt(
	            			mt, _myWorld, gl,
	            			movingX, movingY, offset, stepX, stepY,
	            			lenX, lenY, normalizeHeightMoutons, dayFactor);
	            	}

	            	// Passe 2d : loups (GLB 1k faces), même frustum culling.
	            	for (int i = 0; i < wcMoutons.loups.size(); i++) {
	            		agents.Loup lp = wcMoutons.loups.get(i);
	            		if (!isAgentOnScreen(lp, mv, proj, view, win, marginPx)) { lp.setRenderOffScreen(); continue; }
	            		updateAgentDetail(lp, mv, proj, view, win, lodPx);
	            		agents.Loup.displayLoupAt(
	            			lp, _myWorld, gl,
	            			movingX, movingY, offset, stepX, stepY,
	            			lenX, lenY, normalizeHeightMoutons, dayFactor);
	            	}

	            	// Passe 2e : carcasses (dépouilles couchées, rétrécissantes).
	            	// Toujours affichées (pas de toggle `o`) — comme les agents.
	            	_myWorld.displayCarcasses(_myWorld, gl,
	            			movingX, movingY, offset, stepX, stepY,
	            			lenX, lenY, normalizeHeightMoutons);
	            }
	            profiler.mark(gl, "agents");

	            // V3 — halo de sélection au sol sous l'agent suivi (cercle pulsant).
	            if (selectedAgent != null && isAgentStillAlive(selectedAgent)) {
	            	drawSelectionHalo(gl, selectedAgent, offset, stepX, stepY, lenX, lenY, movingX, movingY);
	            }

	            // V2 — fumée / plume au-dessus de la lave fraîche (et vapeur si eau).
	            if (DISPLAY_OBJECTS) {
	            	displayLavaSmoke(gl, offset, stepX, stepY, lenX, movingX, movingY, xWin, yWin);
	            	// V2 — lueur orangée pulsante au cratère pendant l'éruption.
	            	if (_myWorld instanceof WorldOfCells
	            			&& ((WorldOfCells) _myWorld).lavaCA != null
	            			&& ((WorldOfCells) _myWorld).lavaCA.getbErupt() == 1) {
	            		displayCraterGlow(gl, offset, stepX, stepY, lenX, movingX, movingY);
	            	}
	            }
                // Appui long SPACE/SHIFT : translateZ est modifié à chaque frame
            // pour une montée/descente symétriques (AWT n'auto-repeat pas
            // SHIFT, donc le simple key-press ne donnait pas un mouvement
            // continu équivalent à SPACE).
            if (inputHandler.isHeld(input.GameAction.CAM_DOWN)) translateZ -= CAMERA_Z_SPEED;
            if (inputHandler.isHeld(input.GameAction.CAM_UP))   translateZ += CAMERA_Z_SPEED;

	            // === Overlays 2D : menu de lancement (Phase 6) puis HUD (Phase 5) ====
	            // Dessinés en fin de frame, par-dessus la scène 3D, en mode ortho
	            // pour avoir des coordonnées pixel-écran simples (origine haut-gauche).
	            // Désélectionne l'agent suivi s'il est mort.
	            if (selectedAgent != null && !isAgentStillAlive(selectedAgent)) {
	            	if (selectedAgent == controlledAgent) controlledAgent = null;
	            	selectedAgent = null;
	            	selectedAgentIndex = -1;
	            }

	            // Picking 3D (Phase 8) — résolu ici car ModelView a la camera appliquée
	            // et le mode ortho 2D n'est pas encore enclenché.
	            if (pickRequested) {
	            	doPicking(gl);
	            	pickRequested = false;
	            	// Task 4.2 — simple clic (sans double-clic carcasse) deselectionne la fiche.
	            	if (!pickCarcassRequested) selectedCarcass = null;
	            }
	            // Task 4.2 — picking carcasse sur double-clic.
	            if (pickCarcassRequested) {
	            	doPickingCarcass(gl);
	            	pickCarcassRequested = false;
	            }

	            // V3 — agent sous le curseur (bulle d'info au survol). Calculé ici,
	            // tant que MODELVIEW porte encore la caméra (comme le picking).
	            computeHoverAgent(gl);
	            // Task 4.1 — carcasse sous le curseur (tooltip espece + poids).
	            updateHoveredCarcass(gl);

	            // Overlay debug du champ d'odeur : dessine en espace MONDE, donc AVANT
	            // de restaurer la projection (sinon, en vue de dessus, l'overlay
	            // serait rendu en perspective alors que la scene est en ortho).
	            displayScentOverlay(gl);

	            // Restaurer la projection perspective si on était passé en ortho
	            // pour la vue de dessus. Doit être fait AVANT begin2D car
	            // celui-ci push à son tour la projection en mode ortho 2D.
	            if (topDownOrthoPushed) {
	            	gl.glMatrixMode(GLMatrixFunc.GL_PROJECTION);
	            	gl.glPopMatrix();
	            	gl.glMatrixMode(GLMatrixFunc.GL_MODELVIEW);
	            }

	            profiler.mark(gl, "effets+picking");
	            ui.begin2D(gl, viewportWidth, viewportHeight);
	            // V8 — flash blanc de foudre (bref, plein écran, fondu rapide).
	            if (_myWorld.lightningFlash > 0) {
	            	float a = Math.min(0.6f, _myWorld.lightningFlash / 6f * 0.6f);
	            	ui.drawQuad(gl, 0, 0, viewportWidth, viewportHeight, 1f, 1f, 1f, a);
	            	_myWorld.lightningFlash--;
	            }
	            if (config != null && config.awaitingStart && launchMenu != null) {
	            	// Menu de lancement opaque : couvre la scène 3D derrière.
	            	launchMenu.draw(gl, ui, viewportWidth, viewportHeight);
	            } else {
	            	// Mode gif : pas de bandeau (texte illisible une fois réduit, et
	            	// FPS sans signification en rendu image par image).
	            	if (DISPLAY_FPS && !AUTOSHOT_GIF) {
	            		double gameHour24 = (6.0 + currentDayPhase * 24.0) % 24.0;
	            		int hr = (int) gameHour24;
	            		int mn = (int) ((gameHour24 - hr) * 60.0);
	            		String dayLabel = (currentNightFactor > 0.5f) ? "Nuit" : "Jour";
	            		String gameTime = String.format("%02d:%02d", hr, mn);

	            		hud.draw(gl, ui, viewportWidth, viewportHeight,
	            		         _myWorld, dayLabel, gameTime, lastFpsValue,
	            		         playback.statusLabel(), playback.isPaused(),
	            		         config != null && config.showDamageHud);
	            	}
	            	// Fiche détaillée de l'agent suivi (Phase 8), si présent.
	            	if (selectedAgent != null && !AUTOSHOT_GIF) {   // mode gif : image dégagée
	            		agentInfoPanel.draw(gl, ui, viewportWidth, viewportHeight,
	            		                    selectedAgent, selectedAgentIndex, cameraFollow);
	            	}
	            	// Task 4.2 — fiche carcasse selectionnee (double-clic).
	            	// Affichee uniquement quand aucun agent n'est selectionne (pas de
	            	// chevauchement en bas-gauche : les deux panels ont la meme position).
	            	if (selectedCarcass != null) {
	            		if (selectedCarcass.isGone()) {
	            			// Auto-fermeture : la carcasse a ete mangee ou est pourrie.
	            			selectedCarcass = null;
	            		} else if (selectedAgent == null) {
	            			carcassInfoPanel.draw(gl, ui, viewportWidth, viewportHeight,
	            			                      selectedCarcass);
	            		}
	            	}
	            	// V3 — bulle d'info au survol (nom + énergie) sans cliquer.
	            	boolean agentTooltipShown = hoverAgent != null && hoverAgent != selectedAgent
	            			&& isAgentStillAlive(hoverAgent);
	            	if (agentTooltipShown) {
	            		drawHoverTooltip(gl, hoverAgent, hoverX, hoverY);
	            	}
	            	// Task 4.1 — tooltip carcasse au survol (espece + poids). Supprimé si une
	            	// bulle d'agent est déjà affichée (un prédateur sur sa carcasse) pour éviter
	            	// le chevauchement des deux bulles au même ancrage.
	            	if (hoveredCarcass != null && !agentTooltipShown) {
	            		drawCarcassTooltip(gl, hoveredCarcass, hoverX, hoverY);
	            	}
	            	// Graphe populations (Phase 9) — coin haut-GAUCHE, donc il ne
	            	// chevauche plus le menu in-game (panneau droit) : on l'affiche
	            	// même menu ouvert. Seule la touche `g` le masque.
	            	if (showPopulationGraph) {
	            		populationGraph.draw(gl, ui, viewportWidth, viewportHeight);
	            	}
	            	// V7 — minimap (toggle F6), coin haut-droite sous le HUD.
	            	if (showMinimap && _myWorld instanceof WorldOfCells) {
	            		minimap.draw(gl, ui, (WorldOfCells) _myWorld,
	            		             viewportWidth, viewportHeight, hud.getHeight());
	            	}
	            	// Menu in-game (Phase 7) : panneau latéral semi-transparent
	            	// au-dessus du HUD. L'alpha varie selon `menuFocused` —
	            	// indication visuelle que le clavier est rendu au jeu.
	            	if (inGameMenu != null && inGameMenu.isOpen()) {
	            		inGameMenu.draw(gl, ui, viewportWidth, viewportHeight, menuFocused);
	            	}
	            	// Réticule en croix au centre pendant le pilotage 1ère personne :
	            	// point de visée (la rotation se fait au clavier A/E).
	            	if (firstPersonControl()) {
	            		float ccx = viewportWidth / 2f, ccy = viewportHeight / 2f;
	            		float rr = 10f;
	            		ui.drawLine(gl, ccx - rr, ccy, ccx + rr, ccy, 1f, 1f, 1f, 0.9f);
	            		ui.drawLine(gl, ccx, ccy - rr, ccx, ccy + rr, 1f, 1f, 1f, 0.9f);
	            	}
	            	// Hotbar MMO (pilotage) : 9 slots bas-centre, grisage just-in-time,
	            	// balayage radial de cooldown, flash de refus/confirmation, halo "actif".
	            	if (controllingAgent() && controlledAgent != null) {
	            		hotbarPanel.draw(gl, ui, viewportWidth, viewportHeight,
	            		                 settings.hotbar(), speciesOf(controlledAgent), controlledAgent,
	            		                 hotbarFlashSlot, hotbarFlashUntilMs,
	            		                 hotbarSuccessSlot, hotbarSuccessUntilMs);
	            		// Message bref "<action> !" centre juste au-dessus de la barre.
	            		if (hotbarToast != null && System.currentTimeMillis() < hotbarToastUntilMs) {
	            			int tw = ui.textWidth(hotbarToast);
	            			int ty = viewportHeight - 40 - 14 - 20;   // au-dessus des slots (SLOT_H + MARGIN_BOTTOM)
	            			ui.drawText(gl, (viewportWidth - tw) / 2, ty, viewportHeight, hotbarToast, 0.55f, 1f, 0.6f);
	            		}
	            	}
	            }
	            ui.end2D(gl);
	            profiler.mark(gl, "ui");
	            profiler.end();
	            // ==================================================================

                gl.glFlush(); // GO FAST ???//was desable
            	//gLDrawable.swapBuffers(); // GO FAST ???  // should be done at the end (http://stackoverflow.com/questions/1540928/jogl-double-buffering)

                if (screenshotRequested) {
                    screenshotRequested = false;
                    String label = screenshotLabel; screenshotLabel = null;
                    File target = screenshotFile; screenshotFile = null;
                    try {
                        File dir = new File("screenshots");
                        if (!dir.exists()) dir.mkdirs();
                        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
                        String name = (label != null)
                            ? "autoshot-" + label + "-" + stamp + ".png"
                            : "screenshot-" + stamp + ".png";
                        File file = (target != null) ? target : new File(dir, name);
                        Screenshot.writeToFile(file, gLDrawable.getWidth(), gLDrawable.getHeight());
                        System.out.println("Screenshot saved: " + file.getAbsolutePath());
                    } catch (Exception e) {
                        System.err.println("Screenshot failed: " + e);
                    }
                }

        }
        

		/**
         * 
         */
        //@Override
        public void reshape(GLAutoDrawable gLDrawable, int x, int y, int width, int height) {
        		if ( this.it == 0 )
		        	System.out.println( "Game Of Life - FELIX Wycherley-Kassel & GABOUR Smail , 2020\n");
        		this.viewportWidth  = width;
        		this.viewportHeight = height;
        		GL2 gl = gLDrawable.getGL().getGL2();
                final float aspect = (float) width / (float) height;
                gl.glMatrixMode(GLMatrixFunc.GL_PROJECTION);
                gl.glLoadIdentity();
                final float fh = 0.5f;
                final float fw = fh * aspect;
                gl.glFrustumf(-fw, fw, -fh, fh, 1.0f, 1000.0f);
                gl.glMatrixMode(GLMatrixFunc.GL_MODELVIEW);
                gl.glLoadIdentity();
        }
 
        
        /**
         * 
         */
        //@Override
        public void dispose(GLAutoDrawable gLDrawable) {
        }
 

      
        
        /**
         * 
         * @param args
         */
        /*
		public static void main(String[] args) {

        	initLandscape(200,200, new WorldOfTrees());

        }
        */


		@Override
		public void mouseClicked(MouseEvent arg0) {
		}


		@Override
		public void mouseEntered(MouseEvent arg0) {
		}


		@Override
		public void mouseExited(MouseEvent arg0) {
		}


		@Override
		  public void mousePressed(MouseEvent mouse)
		  {
			if (config != null && config.awaitingStart) return; // pas pendant le menu de lancement

			// Robustesse WSLg/NEWT : le bouton droit peut remonter une valeur
			// inattendue. Gauche = BUTTON1 ; tout autre bouton (droit, et milieu
			// inutilisé) = pan « agrippe le sol ».
			boolean isLeft  = mouse.getButton() == MouseEvent.BUTTON1;
			boolean isRight = !isLeft;

			// Si le menu in-game est ouvert et que le clic tombe dans son
			// panneau : interactions menu (clic onglet, double-clic agent).
			if (inGameMenu != null && inGameMenu.containsScreenPoint(
					viewportWidth, viewportHeight, mouse.getX(), mouse.getY())) {
				if (isLeft) {
					// 1. Clic sur un onglet → switche + focus (même si pas focus).
					ui.InGameMenu.Tab clickedTab =
							inGameMenu.tabAt(viewportWidth, viewportHeight, mouse.getX(), mouse.getY());
					if (clickedTab != null) {
						inGameMenu.setActiveTab(clickedTab);
						menuFocused = true;
						return;
					}
					// 2. Clic sur une ligne du panneau AGENTS :
					//    - entete d'espece  -> simple clic deplie/replie ;
					//    - ligne agent      -> double-clic suit + defocalise.
					int rowIdx = inGameMenu.rowAt(
							viewportWidth, viewportHeight, mouse.getX(), mouse.getY());
					if (rowIdx >= 0) {
						if (inGameMenu.isHeaderRow(rowIdx)) {
							inGameMenu.toggleHeader(rowIdx);
							menuFocused = true;
							return;
						}
						if (mouse.getClickCount() == 2) {
							if (inGameMenu.followAgentRow(rowIdx)) {
								cameraFollow = true;
								menuFocused = false;
							}
							return;
						}
					}
				}
				// 3. Tout autre clic dans le panneau → focus seulement.
				menuFocused = true;
				return;
			}
			// Clic en dehors du panneau : rend le clavier au jeu.
			if (inGameMenu != null && inGameMenu.isOpen()) {
				menuFocused = false;
			}

			// Clic gauche : amorce de drag potentiel sans déclencher de picking
			// immédiat. Le picking sera déclenché dans mouseReleased si on n'a
			// pas bougé au-delà du seuil.
			// Clic droit : amorce de pan en 3D (libre ou en sortant du suivi).
			if (isLeft) {
				draggingLeft = true;
				dragExceededThreshold = false;
				pressX = mouse.getX();
				pressY = mouse.getY();
				lastDragX = pressX;
				lastDragY = pressY;
			} else if (isRight) {
				// RMB drag autorisé partout SAUF en 3D + suivi (où il serait
				// no-op à cause du recadrage chaque frame — autant ne pas
				// amorcer le drag).
				boolean follow3D = !VIEW_FROM_ABOVE && cameraFollow && selectedAgent != null;
				if (!follow3D) {
					draggingRight = true;
					lastDragX = mouse.getX();
					lastDragY = mouse.getY();
				}
			}
		  }

		@Override
		public void mouseDragged(MouseEvent mouse) {
			if (config != null && config.awaitingStart) return;

			// Drag « agrippe le sol » (style Google Maps) au bouton DROIT/milieu.
			// Détection robuste SANS isButtonDown : sur WSLg/NEWT le masque bouton
			// est peu fiable (il retombe à false en cours de drag → le pan coupait
			// « au bout de quelques pixels », voire ne démarrait pas). On se base
			// donc sur le fait qu'un drag GAUCHE en cours arme draggingLeft : tout
			// mouseDragged reçu SANS draggingLeft est forcément un autre bouton.
			if (!draggingLeft) {
				// 1re personne : aucun pan (sortirait de la vue de l'agent).
				if (firstPersonControl()) { draggingRight = false; return; }
				// 3D + suivi : le drag droit CASSE le suivi puis pan (intention
				// documentée), au lieu d'être un no-op. En pilotage aussi (3e personne,
				// vue de dessus) : l'agent reste piloté, t recentre la caméra sur lui.
				boolean follow3D = !VIEW_FROM_ABOVE && cameraFollow && selectedAgent != null;
				if (follow3D || controllingAgent()) detachCameraForPan();
				if (!draggingRight) {        // début du drag droit : arme + référence
					draggingRight = true;
					lastDragX = mouse.getX();
					lastDragY = mouse.getY();
					return;
				}
				int rdx = mouse.getX() - lastDragX;
				int rdy = mouse.getY() - lastDragY;
				lastDragX = mouse.getX();
				lastDragY = mouse.getY();
				panFromDrag(rdx, rdy);
				return;
			}

			if (!draggingLeft) return;

			// Drag dans le panneau menu (focalisé) : ignore — le panneau n'est
			// pas une zone de manipulation caméra.
			if (inGameMenu != null && inGameMenu.containsScreenPoint(
					viewportWidth, viewportHeight, mouse.getX(), mouse.getY())
					&& menuFocused) {
				return;
			}

			// Mise à jour du seuil : si le mouvement total depuis l'appui
			// dépasse DRAG_THRESHOLD_PX, on bascule en mode drag (et plus de
			// picking au release).
			int totalDx = mouse.getX() - pressX;
			int totalDy = mouse.getY() - pressY;
			if (!dragExceededThreshold
					&& (Math.abs(totalDx) > DRAG_THRESHOLD_PX || Math.abs(totalDy) > DRAG_THRESHOLD_PX)) {
				dragExceededThreshold = true;
				// Référence fraîche (pas de saut initial de ~5px) + accumulateur de
				// pan « agrippe le sol » remis à zéro, comme à l'armement du drag
				// droit. Cet event n'applique encore aucun déplacement.
				lastDragX = mouse.getX();
				lastDragY = mouse.getY();
				return;
			}
			if (!dragExceededThreshold) return;

			int dx = mouse.getX() - lastDragX;
			int dy = mouse.getY() - lastDragY;
			lastDragX = mouse.getX();
			lastDragY = mouse.getY();

			boolean follow3D = !VIEW_FROM_ABOVE && cameraFollow && selectedAgent != null;

			// Ctrl + glisser gauche = pan, dans toutes les vues : au pavé tactile, deux
			// doigts enfoncés donnent un clic droit instantané puis un défilement, jamais
			// de glisser droit. Comme le drag droit, il quitte le suivi en 3D et en
			// pilotage (sans Ctrl, le glisser y tourne la caméra), sauf en 1re personne
			// où aucun glisser ne déplace la carte (il ne fait que tourner le regard).
			if (mouse.isControlDown() && !firstPersonControl()) {
				if (follow3D || controllingAgent()) detachCameraForPan();
				panFromDrag(dx, dy);
				return;
			}

			if (firstPersonControl()) {
				// Pilotage 1ère personne : le clic gauche prolongé tourne la
				// caméra (yaw = rotateX, tangage = cameraPitch) — mêmes champs
				// que la caméra FP. Sans ce cas, follow3D capturait le drag et
				// modifiait orbitYaw/orbitPitch (ignorés en FP) → drag sans effet.
				rotateX    += dx * ROT_SENSITIVITY;
				cameraPitch = Math.max(-80f, Math.min(80f, cameraPitch + dy * ROT_SENSITIVITY));
			} else if (thirdPersonControl()) {
				// Pilotage 3e personne : le glisser tourne le cap (rotateX, celui des
				// commandes) et la plongée de l'orbite.
				rotateX         += dx * ORBIT_SENSITIVITY;
				pilotOrbitPitch  = Math.max(5f, Math.min(85f, pilotOrbitPitch + dy * ORBIT_SENSITIVITY));
			} else if (follow3D) {
				// Orbit caméra autour de l'agent suivi (style Blender).
				orbitYaw   += dx * ORBIT_SENSITIVITY;
				orbitPitch  = Math.max(5f, Math.min(85f, orbitPitch + dy * ORBIT_SENSITIVITY));
			} else if (VIEW_FROM_ABOVE) {
				// Pan map « agrippe le sol » — IDENTIQUE au drag droit : accumulation
				// fractionnaire pour que les petits déplacements lents comptent
				// (movingX/Y sont des cellules entières ; sans accumulateur, un drag
				// lent arrondirait à 0 et ne bougerait pas). Souris gauche → +X
				// (droite), souris bas → +Y (avance). En pilotage, quitte le suivi
				// (sinon le recentrage de la frame annule le pan) ; t le reprend.
				if (controllingAgent()) cameraFollow = false;
				queuePan(-dx * PAN_SENSITIVITY, dy * PAN_SENSITIVITY);
			} else {
				// 3D libre : rotation FPS yaw + pitch.
				rotateX    += dx * ROT_SENSITIVITY;
				cameraPitch = Math.max(-80f, Math.min(80f, cameraPitch + dy * ROT_SENSITIVITY));
			}
		}

		/**
		 * Pan « agrippe le sol » (style Google Maps) pour un déplacement souris de
		 * (rdx, rdy) pixels : souris vers le bas → la caméra avance ; vers la gauche
		 * → elle va à droite. Delta en cases fractionnaires, appliqué par
		 * applyPendingPan sur le thread de rendu (pas de modification en pleine
		 * frame, pas d'arrondi). Partagé par le drag droit et Ctrl + drag gauche.
		 */
		/** Quitte le suivi avant un pan à la souris (jamais en pilotage 1re personne,
		 *  où le pan est coupé). */
		private void detachCameraForPan() {
			cameraFollow = false;
		}

		private void panFromDrag(int rdx, int rdy) {
			float moveX, moveY;
			if (VIEW_FROM_ABOVE) {
				// Vue de dessus (nord = +Y vers le haut écran, est = +X à droite).
				moveX = -rdx * PAN_SENSITIVITY;   // souris gauche → +X (droite)
				moveY =  rdy * PAN_SENSITIVITY;   // souris bas    → +Y (avance)
			} else {
				// 3D libre : base relative au yaw caméra. Avant = (sin, cos),
				// droite = (cos, -sin) — même base que le pilotage d'agent.
				double th = Math.toRadians(rotateX);
				double s = Math.sin(th), c = Math.cos(th);
				float fwd   =  rdy * PAN_SENSITIVITY_3D;   // bas → avance
				float right = -rdx * PAN_SENSITIVITY_3D;   // gauche → droite
				moveX = (float) (fwd * s + right * c);
				moveY = (float) (fwd * c - right * s);
			}
			queuePan(moveX, moveY);
		}

		@Override
		public void mouseMoved(MouseEvent mouse) {
			// V3 — position du curseur toujours mémorisée (même hors capture FPS),
			// pour la bulle d'info de survol d'agent.
			hoverX = mouse.getX(); hoverY = mouse.getY();
			// Mouse-look 1ère personne (NEWT). Le pointeur est masqué + confiné dans
			// la fenêtre. On utilise le delta RELATIF au dernier point (correct quel
			// que soit le timing du warp), et on recentre seulement PRÈS DES BORDS
			// pour ne pas buter — en invalidant le dernier point pour éviter tout saut.
			if (!cursorCaptured || glWindow == null) { haveLastMouse = false; return; }
			int mx = mouse.getX(), my = mouse.getY();
			if (!haveLastMouse) { lastMouseX = mx; lastMouseY = my; haveLastMouse = true; return; }
			int dx = mx - lastMouseX, dy = my - lastMouseY;
			lastMouseX = mx; lastMouseY = my;
			if (dx != 0 || dy != 0) {
				float sens = (config != null) ? config.mouseLookSensitivity : 0.06f;
				rotateX += dx * sens;
				cameraPitch = Math.max(-80f, Math.min(80f, cameraPitch + dy * sens));
			}
			final int margin = 100;
			if (mx < margin || mx > viewportWidth - margin
					|| my < margin || my > viewportHeight - margin) {
				glWindow.warpPointer(viewportWidth / 2, viewportHeight / 2);
				haveLastMouse = false;   // prochain événement = nouvelle référence (pas de saut)
			}
		}

		/**
		 * Recalcule le cap cardinal de l'agent piloté selon la VUE. Appelé chaque
		 * frame depuis display(). Vue de dessus : cardinal direct (Z/S = ±Y calé
		 * sur le pan caméra, Q/D = ±X). Vue 3D suivi : relatif à orbitYaw façon
		 * Minecraft (Z = vers où regarde la caméra, Q/D = strafe), arrondi au
		 * cardinal le plus proche (monde en grille).
		 */
		/** Rotation caméra au clavier (A = gauche, E = droite) en pilotage 3D —
		 *  remplace le mouse-look (curseur non verrouillable sur WSLg). Tourne le
		 *  yaw (rotateX) tant qu'une touche est tenue. */
		private void applyKeyboardTurn(double dt) {
			if (!pilotCamera3D()) return;
			int dir = (inputHandler.isHeld(input.GameAction.TURN_CAM_RIGHT) ? 1 : 0)
					- (inputHandler.isHeld(input.GameAction.TURN_CAM_LEFT) ? 1 : 0);
			if (dir != 0) rotateX += dir * KEY_TURN_DEG_PER_SEC * (float) dt;
		}

		/** Carte au clavier (CAM_FWD/BACK/LEFT/RIGHT tenues) : vue de dessus, axes de
		 *  l'écran ; 3D libre, relatif au regard (yaw) ; rien en suivi 3D. Plusieurs
		 *  touches à la fois = diagonale, à la même vitesse qu'en ligne droite. */
		private void applyKeyboardPan(double dt) {
			if (controllingAgent() || dt <= 0 || dxView <= 1 || dyView <= 1) return;
			int fwd = (inputHandler.isHeld(input.GameAction.CAM_FWD) ? 1 : 0)
					- (inputHandler.isHeld(input.GameAction.CAM_BACK) ? 1 : 0);
			int strafe = (inputHandler.isHeld(input.GameAction.CAM_RIGHT) ? 1 : 0)
					- (inputHandler.isHeld(input.GameAction.CAM_LEFT) ? 1 : 0);
			if (fwd == 0 && strafe == 0) return;
			if (!VIEW_FROM_ABOVE && cameraFollow && selectedAgent != null) return;
			double len = Math.hypot(fwd, strafe);
			double step = KEY_PAN_CELLS_PER_SEC * dt / len;
			if (VIEW_FROM_ABOVE) {
				queuePan(strafe * step, fwd * step);
			} else {
				// forward = (+sin, +cos) ; strafe droite = (+cos, -sin) (yaw = rotateX).
				double th = Math.toRadians(rotateX), s = Math.sin(th), c = Math.cos(th);
				queuePan((fwd * s + strafe * c) * step, (fwd * c - strafe * s) * step);
			}
		}

		private void updateManualControlHeading() {
			if (!controllingAgent()) return;
			agents.Agent a = selectedAgent;
			// Allure : Maj=SPRINT, compétence MARCHER allumée (W ou son slot)=WALK, sinon
			// TROT (par defaut). Poussee chaque frame.
			if (controlledAgent != null) {
				controlledAgent.controlGait =
					inputHandler.isHeld(input.GameAction.SPRINT) ? agents.Agent.ControlGait.SPRINT
					: (controlledAgent.walkMode && controlledAgent.hasWalkGait()) ? agents.Agent.ControlGait.WALK
					: agents.Agent.ControlGait.TROT;
			}
			int fwd    = (inputHandler.isHeld(input.GameAction.AGENT_FWD) ? 1 : 0)
					- (inputHandler.isHeld(input.GameAction.AGENT_BACK) ? 1 : 0);
			int strafe = (inputHandler.isHeld(input.GameAction.AGENT_RIGHT) ? 1 : 0)
					- (inputHandler.isHeld(input.GameAction.AGENT_LEFT) ? 1 : 0);
			// Appui court retenu (latchMoveTap) : compte tant que l'agent n'a pas joué
			// de tour depuis qu'il a été posé dans controlDx/Dy (cette méthode tourne
			// avant les pas de simulation de la frame), puis s'efface.
			synchronized (tapLock) {
				if (tapPending) {
					if (tapTurnRef < 0) tapTurnRef = a.pilotTurnCount;
					else if (a.pilotTurnCount != tapTurnRef) { tapPending = false; tapFwd = 0; tapStrafe = 0; }
				}
				if (tapPending) {
					if (fwd == 0) fwd = tapFwd;
					if (strafe == 0) strafe = tapStrafe;
				}
			}

			// Vecteur monde désiré. Au rendu : +X = Est (droite écran), +Y = Nord (HAUT
			// écran — vue de dessus sans rotation). Vue de dessus : avancer = +Y (monte
			// vers le Nord), droite = +X. Vue 3D : relatif au regard (rotateX).
			double wx, wy;
			if (VIEW_FROM_ABOVE) {
				wx = strafe;
				wy = fwd;
			} else {
				double th = Math.toRadians(rotateX);
				double s = Math.sin(th), c = Math.cos(th);
				wx = fwd * s + strafe * c;
				wy = fwd * c - strafe * s;
			}
			// Pas par axe arrondi à {-1,0,1} → DIAGONALES possibles (ex: Z+D).
			int sx = step1(wx), sy = step1(wy);
			a.controlDx = sx;
			a.controlDy = sy;

			if (sx != 0 || sy != 0) {
				// le corps fait face à la direction de déplacement (cardinal dominant)
				a.controlDir = cardinalFromDelta(sx, sy);
			} else if (!VIEW_FROM_ABOVE) {
				// Immobile en 3D : le corps ne pivote que si le regard s'écarte trop
				// du torse (sinon on regarde librement sans tourner l'agent).
				double diff = angularDiffDeg(rotateX, orientYaw(a._orient));
				a.controlDir = (diff > BODY_TURN_THRESHOLD_DEG)
						? cardinalFromDelta(Math.sin(Math.toRadians(rotateX)),
						                    Math.cos(Math.toRadians(rotateX)))
						: -1;
			} else {
				a.controlDir = -1;
			}
		}

		/** Arrondit une composante à un pas dans {-1, 0, 1}. */
		private static int step1(double v) {
			int r = (int) Math.round(v);
			return r < -1 ? -1 : (r > 1 ? 1 : r);
		}

		/** Yaw (deg) d'un entier d'orientation, cohérent avec cardinalFromDelta(sinθ,cosθ).
		 *  Entiers ↔ libellés écran (cf. Agent.getOrientLabel) : 2=Nord(+Y)→0,
		 *  1=Est(+X)→90, 0=Sud(−Y)→180, 3=Ouest(−X)→270. */
		private static float orientYaw(int o) {
			switch (o) { case 2: return 0f; case 1: return 90f; case 0: return 180f; default: return 270f; }
		}

		/** Écart angulaire minimal (deg, 0-180) entre deux angles. */
		private static float angularDiffDeg(float a, float b) {
			float d = Math.abs((a - b) % 360f);
			return d > 180f ? 360f - d : d;
		}

		/** Au-delà de cet écart regard/torse (deg), le corps de l'agent pivote pour
		 *  rattraper le regard (sinon le joueur regarde librement sans tourner l'agent). */
		private static final float BODY_TURN_THRESHOLD_DEG = 100f;

		/** Vecteur monde → entier d'orientation interne (cf. Agent.orientDx/orientDy) :
		 *  0 = grille −Y, 1 = +X, 2 = grille +Y, 3 = −X ; -1 si nul. Au rendu, +X = Est
		 *  (droite) et +Y = Nord (HAUT écran), donc l'entier 2 (+Y) s'affiche « Nord »
		 *  et l'entier 0 (−Y) « Sud » via Agent.getOrientLabel. */
		private static int cardinalFromDelta(double wx, double wy) {
			int rx = (int) Math.round(wx);
			int ry = (int) Math.round(wy);
			if (rx == 0 && ry == 0) return -1;
			if (Math.abs(rx) >= Math.abs(ry)) return rx > 0 ? 1 : 3;
			return ry > 0 ? 2 : 0;
		}

		/**
		 * (Dé)active la capture du pointeur pour le mouse-look (NEWT) : actif quand
		 * on pilote un agent en vue 3D, menu non focalisé. Masque + confine le
		 * pointeur et le recentre (warpPointer) ; le restaure sinon. Idempotent.
		 */
		private void updateCursorCapture() {
			// Mouse-look désactivé : sur WSLg le curseur n'est ni masquable ni
			// verrouillable (compositeur Windows). La rotation caméra en pilotage 3D
			// se fait au clavier (A/E). On garde donc le curseur visible et libre.
			boolean want = false;
			if (want == cursorCaptured) return;
			cursorCaptured = want;
			if (glWindow == null) return;
			glWindow.confinePointer(false);
			glWindow.setPointerVisible(true);
		}

		@Override
		public void mouseWheelMoved(MouseEvent e) {
			if (config != null && config.awaitingStart) return;

			// NEWT inverse le signe de la molette par rapport à AWT → on renégocie
			// pour garder : notch > 0 = vers le bas → dezoom, notch < 0 = zoom in.
			int notch = -e.getWheelRotation();
			if (notch == 0) return;

			// Si curseur dans le panneau menu ET menu focalisé : scroll les
			// lignes du menu (équivalent à plusieurs ↑/↓).
			if (inGameMenu != null
					&& inGameMenu.containsScreenPoint(viewportWidth, viewportHeight, e.getX(), e.getY())
					&& menuFocused) {
				inGameMenu.scroll(notch);
				return;
			}

			// Pilotage 3D : la caméra 3e personne recule par orbitRadius, suivi ou non.
			boolean follow3D = (!VIEW_FROM_ABOVE && cameraFollow && selectedAgent != null) || pilotCamera3D();
			if (VIEW_FROM_ABOVE) {
				// Vue de dessus : la molette change SON PROPRE zoom (topDownViewCells),
				// SANS toucher à la distance de vue 3D (config.viewDistanceCells).
				// notch>0 (molette vers soi) → plus de cases → dézoom.
				topDownViewCells += notch * WHEEL_TOPDOWN_VIEW_STEP;
				topDownViewCells = Math.max(8, Math.min(200, topDownViewCells));
			} else if (follow3D) {
				orbitRadius += notch * WHEEL_ORBIT_STEP;
				orbitRadius = Math.max(ORBIT_RADIUS_MIN, Math.min(ORBIT_RADIUS_MAX, orbitRadius));
			} else {
				// 3D libre : cameraDistance3D est négatif (-130 par défaut).
				// notch>0 (vers le bas) → s'éloigner = plus négatif.
				cameraDistance3D -= notch * WHEEL_3D_STEP;
				cameraDistance3D = Math.max(CAM_DIST_3D_MIN, Math.min(CAM_DIST_3D_MAX, cameraDistance3D));
			}
		}

		/**
		 * Déplacement caméra par touche, relatif au mode d'affichage.
		 *
		 *  - Vue de dessus : mouvement absolu N/S/E/O sur la grille
		 *    (forward = +Y, strafe = +X). Convention identique à l'historique.
		 *  - 3D libre : décomposition selon le yaw `rotateX`. À yaw=0,
		 *    forward+ → +Y et strafe+ → +X (cohérent avec le mode précédent
		 *    où les flèches modifiaient directement movingX/Y).
		 *  - 3D avec suivi caméra : no-op (la caméra suit l'agent, l'utilisateur
		 *    ne contrôle pas movingX/Y).
		 *
		 * forwardSign : +1 = avant, -1 = arrière, 0 = pas de translation longitudinale.
		 * strafeSign  : +1 = droite, -1 = gauche, 0 = pas de strafe.
		 */
		/**
		 * Applique (thread de rendu, début de frame) les deltas de pan accumulés par
		 * les handlers d'événements. movingX/movingY ne sont donc jamais modifiés en
		 * cours de frame par le thread d'événements → pas de déchirure du terrain.
		 */
		private void applyPendingPan() {
			double px, py;
			synchronized (panLock) { px = pendingPanX; py = pendingPanY; pendingPanX = 0; pendingPanY = 0; }
			if (px == 0 && py == 0) return;
			double fx = panFracX + px, fy = panFracY + py;
			int dmx = (int) Math.floor(fx), dmy = (int) Math.floor(fy);
			panFracX = fx - dmx;
			panFracY = fy - dmy;
			int modX = dxView - 1, modY = dyView - 1;
			if (modX > 0 && dmx != 0) movingX = ((movingX + dmx) % modX + modX) % modX;
			if (modY > 0 && dmy != 0) movingY = ((movingY + dmy) % modY + modY) % modY;
		}

		@Override
		public void mouseReleased(MouseEvent mouse) {
			// Fin du pan droit dès qu'un bouton remonte. Sur WSLg/NEWT le code de
			// bouton du release est peu fiable : on désarme draggingRight quoi
			// qu'il arrive (un pan « collé » serait gênant). S'il n'y avait pas de
			// drag gauche en cours, rien d'autre à faire.
			draggingRight = false;
			if (!draggingLeft) return;
			draggingLeft = false;

			// Clic court (sans drag significatif) ET en dehors du panneau menu
			// → picking d'agent (résolu dans display() quand les matrices GL
			// sont valides). Si on a dragé, on a déjà manipulé la caméra :
			// pas de picking.
			boolean inMenu = inGameMenu != null && inGameMenu.containsScreenPoint(
					viewportWidth, viewportHeight, mouse.getX(), mouse.getY());
			if (!dragExceededThreshold && !inMenu) {
				pickRequested = true;
				pickClickX = mouse.getX();
				pickClickY = mouse.getY();
				// Task 4.2 — double-clic : tente aussi un picking de carcasse.
				// Resolu dans display() en priorite sur le picking d'agent.
				if (mouse.getClickCount() == 2) {
					pickCarcassRequested = true;
					pickCarcassX = mouse.getX();
					pickCarcassY = mouse.getY();
				}
			}
		}


		/**
		 * Debug : dump à la touche F11 de la stack de toutes les cellules dans
		 * un rayon 2×rCratere autour de l'épicentre du volcan. Écrit un fichier
		 * texte horodaté dans `dumps/` avec, pour chaque cellule :
		 *  - dist au cratère, cellHeight (live World) vs landscape[][] (copie)
		 *  - getCellTopAltitude (sol + stack)
		 *  - chaque couche : material, thickness, state, persistent
		 *
		 * But : visualiser ce que la simulation a vraiment posé sans dépendre
		 * du rendu 3D. Utile pour débugger les bugs d'empilement (tour de lave,
		 * crust qui ne descend pas, etc.). Ne dépend d'aucun thread GL — peut
		 * être appelée directement depuis l'EDT keyPressed.
		 */
		/** V7 — exporte l'historique du graphe de populations en CSV dans exports/. */
		private void exportPopulationsCsv() {
			String ts = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now());
			Path out = Paths.get("exports", "populations-" + ts + ".csv");
			try {
				Files.createDirectories(out.getParent());
				Files.writeString(out, populationGraph.exportCsv());
				System.out.println("[V7] populations exportees -> " + out);
			} catch (Exception e) {
				System.out.println("[V7] echec export CSV: " + e.getMessage());
			}
		}

		/** V7 — exporte le graphe de populations en PNG dans exports/. */
		private void exportPopulationsPng() {
			String ts = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now());
			Path out = Paths.get("exports", "populations-" + ts + ".png");
			try {
				populationGraph.exportPng(out);
				System.out.println("[V7] graphe PNG exporte -> " + out);
			} catch (Exception e) {
				System.out.println("[V7] echec export PNG: " + e.getMessage());
			}
		}

		/** V7 — sauvegarde la config courante en preset JSON (presets/preset.json). */
		private void saveConfigPreset() {
			if (config == null) return;
			Path out = Paths.get("presets", "preset.json");
			try {
				Files.createDirectories(out.getParent());
				ConfigPresets.save(config, out);
				System.out.println("[V7] preset sauvegarde -> " + out);
			} catch (Exception e) {
				System.out.println("[V7] echec sauvegarde preset: " + e.getMessage());
			}
		}

		/** V7 — recharge le preset JSON et applique à chaud (presets/preset.json). */
		private void loadConfigPreset() {
			if (config == null) return;
			Path in = Paths.get("presets", "preset.json");
			try {
				ConfigPresets.load(in, config);
				if (_myWorld instanceof WorldOfCells) ((WorldOfCells) _myWorld).applyLiveConfig();
				System.out.println("[V7] preset recharge <- " + in);
			} catch (Exception e) {
				System.out.println("[V7] echec rechargement preset: " + e.getMessage());
			}
		}

		private void dumpStacksAroundCrater() {
			int sx = cellularautomata.ecosystem.LavaCA.sourceX;
			int sy = cellularautomata.ecosystem.LavaCA.sourceY;
			int rCratere = 5; // valeur défaut de LavaCA.rCratere (champ package-private)
			int radius = rCratere * 2;
			String ts = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now());
			Path out = Paths.get("dumps", "dump-stacks-" + ts + ".txt");
			try {
				Files.createDirectories(out.getParent());
				try (PrintWriter pw = new PrintWriter(Files.newBufferedWriter(out))) {
					pw.printf("=== Dump stacks autour du cratere — %s ===%n", ts);
					pw.printf("Source : (%d, %d)%n", sx, sy);
					pw.printf("rCratere : %d   rayon dump : %d%n", rCratere, radius);
					pw.printf("heightBooster : %.2f   heightFactor : %.2f%n", heightBooster, heightFactor);
					cellularautomata.ecosystem.LavaCA lca = (_myWorld instanceof WorldOfCells)
						? ((WorldOfCells) _myWorld).lavaCA : null;
				pw.printf("bErupt : %s%n", lca != null ? Integer.toString(lca.getbErupt()) : "n/a");
				if (lca != null) {
					pw.printf("craterHoleDepth : %.2f   cap au cratere : %.2f%n",
							lca.craterHoleDepth, lca.craterHoleDepth * objects.CommonObject.STONE_BLOCK_HEIGHT);
				}
					pw.println();
					pw.printf("%-10s %-7s %-10s %-10s %-10s %s%n",
							"cell", "dist", "cellH-live", "cellH-fig", "topAlt", "stack (bottom→top)");
					for (int dx = -radius; dx <= radius; dx++) {
						for (int dy = -radius; dy <= radius; dy++) {
							int x = ((sx + dx) % dxView + dxView) % dxView;
							int y = ((sy + dy) % dyView + dyView) % dyView;
							int d = (int) _myWorld.distance(x, y, sx, sy);
							if (d > radius) continue;
							double hLive = _myWorld.getCellHeight(x, y);
							double hFig  = landscape[x % (dxView - 1)][y % (dyView - 1)];
							double topAlt = _myWorld.getCellTopAltitude(x, y);
							StringBuilder stack = new StringBuilder();
							java.util.List<objects.Layer> layers = _myWorld.getStack(x, y);
							if (layers.isEmpty()) {
								stack.append("(empty)");
							} else {
								for (int i = 0; i < layers.size(); i++) {
									objects.Layer L = layers.get(i);
									if (i > 0) stack.append(" | ");
									stack.append(String.format("%s t=%.2f s=%d%s",
											L.material, L.thickness, L.state,
											L.persistent ? " P" : ""));
								}
							}
							pw.printf("(%2d,%2d) %-7d %-10.3f %-10.3f %-10.3f %s%n",
									x, y, d, hLive, hFig, topAlt, stack);
						}
					}
				}
				System.out.println("[DUMP] " + out.toAbsolutePath());
			} catch (IOException e) {
				System.err.println("[DUMP] échec écriture : " + e.getMessage());
			}
		}

		@Override
		public void keyPressed(KeyEvent key) {
			// 1) Menu de lancement actif : on lui passe la touche et on s'arrête là.
			// VK_ESCAPE n'est pas consommé par le menu → bascule le plein écran.
			if (config != null && config.awaitingStart && launchMenu != null
					&& key.getKeyCode() != KeyEvent.VK_ESCAPE) {
				boolean menuClosed = launchMenu.handleKey(key.getKeyCode());
				if (menuClosed && _myWorld instanceof WorldOfCells) {
					// Re-spawn des agents avec les nouvelles valeurs du config.
					((WorldOfCells) _myWorld).respawnAgents();
					// Ouvre le menu in-game pour présenter les commandes au joueur
					// dès le début de la simulation.
					if (inGameMenu != null) {
						inGameMenu.openOnTab(InGameMenu.Tab.AIDE);
						menuFocused = true;
					}
				}
				return;
			}

			// 2) ESC : plein écran, réservée, hors bindings.
			// Échap bascule plein écran ⇄ fenêtré (ne quitte plus).
			// Quitter : croix de la fenêtre, visible en mode fenêtré.
			if (key.getKeyCode() == KeyEvent.VK_ESCAPE) {
				// Pendant une capture de touche (rebind), ESC annule la capture
				// au lieu de basculer le plein écran.
				if (inGameMenu != null && inGameMenu.isCapturing() && menuFocused) inGameMenu.handleKey(KeyEvent.VK_ESCAPE);
				else toggleFullscreen();
				return;
			}

			// 2bis) Capture de touche en cours : le menu mange TOUTE frappe (y
			// compris `m` et les touches de jeu) pour la rebinder. Doit passer
			// AVANT le hoist TOGGLE_MENU, sinon `m` ne serait jamais bindable.
			if (inGameMenu != null && inGameMenu.isCapturing() && menuFocused) {
				inGameMenu.handleKey(key.getKeyCode());
				return;
			}

			// 3) TOGGLE_MENU passe AVANT l'interception menu (logique 3 états de `m`),
			// pour que `m` fonctionne quelle que soit la focalisation du panneau et
			// ne soit pas consommée par inGameMenu.handleKey.
			input.GameAction direct = settings.bindings().actionFor(key.getKeyCode(), controllingAgent());
			if (direct == input.GameAction.TOGGLE_MENU) { dispatchTap(direct); return; }

			// 4) Menu in-game ouvert ET focalisé : intercepte ses touches de
			// navigation/édition. Si défocalisé (clic en dehors), le clavier
			// est rendu au jeu — le menu reste visible mais inerte.
			if (inGameMenu != null && inGameMenu.isOpen() && menuFocused) {
				if (inGameMenu.handleKey(key.getKeyCode())) return;
			}

			// 4b) Hotbar par CARACTÈRE en pilotage : la rangée de chiffres (AZERTY non-shiftée
			// &é"'(-è_ç, ou chiffres 1-9 QWERTY/Maj/pavé num) déclenche les slots sans Maj.
			// Robuste aux dispositions clavier (NEWT remonte le caractère, pas la touche physique).
			if (controllingAgent()) {
				int slot = hotbarSlotForChar(key.getKeyChar());
				if (slot < 0) slot = hotbarSlotForKeyCode(key.getKeyCode());   // touches accentuees (keyChar=0)
				// Auto-répétition (touche tenue) : pas de re-déclenchement, sinon une
				// compétence passive tenue clignoterait ON/OFF.
				if (slot >= 0) { if (!key.isAutoRepeat()) triggerHotbarSlot(slot); return; }
			}
			// Idem pour W et pour un slot rebindé ailleurs que sur la rangée de chiffres
			// (TOUCHES) : il passe par dispatchTap(HOTBAR_n) et basculerait à chaque répétition.
			if (key.isAutoRepeat() && (direct == input.GameAction.WALK || isHotbarAction(direct))) return;
			if (!key.isAutoRepeat() && controllingAgent()) latchMoveTap(direct);

			// 5) Dispatch normal (TAP immédiat, HELD ajouté au held-set).
			inputHandler.onKeyPressed(key.getKeyCode());
		}

		/**
		 * Appui court sur une touche de déplacement en pilotage : retenu jusqu'au
		 * prochain tour de l'agent (thread des événements). Sans cela, une touche
		 * relâchée avant ce tour (7 à 14 ticks au pas) ne déplace pas l'agent.
		 */
		private void latchMoveTap(input.GameAction a) {
			if (a == null) return;
			synchronized (tapLock) {
				switch (a) {
				case AGENT_FWD:   tapFwd = 1;     break;
				case AGENT_BACK:  tapFwd = -1;    break;
				case AGENT_LEFT:  tapStrafe = -1; break;
				case AGENT_RIGHT: tapStrafe = 1;  break;
				default: return;
				}
				tapPending = true;
				tapTurnRef = -1;
			}
		}

		/** Action d'un slot de hotbar (HOTBAR_1..HOTBAR_9, consécutives dans l'enum). */
		private static boolean isHotbarAction(input.GameAction a) {
			if (a == null) return false;
			int o = a.ordinal();
			return o >= input.GameAction.HOTBAR_1.ordinal() && o <= input.GameAction.HOTBAR_9.ordinal();
		}

		/** Impulsions clavier (TAP). Corps repris 1:1 du switch historique sur les VK_. */
		private void dispatchTap(input.GameAction a) {
			switch (a) {
			case VIEW_ABOVE:
				VIEW_FROM_ABOVE = !VIEW_FROM_ABOVE ;
				break;
			case ERUPTION:
				LavaCA.setbErupt(1);
				triggerShake(1.6f);   // V8 — secousse à l'éruption
				break;
			case LIGHTING:
				MY_LIGHT_RENDERING = !MY_LIGHT_RENDERING;
				break;
			case HQ_LIGHTING:
				MY_LIGHT_RENDERING_HIGHT = !MY_LIGHT_RENDERING_HIGHT;
				break;
			case TOGGLE_OBJECTS:
				DISPLAY_OBJECTS = !DISPLAY_OBJECTS;
				break;
			case TOGGLE_MENU:
				// Logique « m » à 3 états :
				//  - menu fermé                → ouvre + focus
				//  - menu ouvert + pas focus   → re-focalise (ne ferme pas)
				//  - menu ouvert + focus       → ferme
				if (inGameMenu != null) {
					if (!inGameMenu.isOpen()) {
						inGameMenu.toggle();
						menuFocused = true;
					} else if (!menuFocused) {
						menuFocused = true;
					} else {
						inGameMenu.toggle();  // ferme
					}
				}
				break;
			case DAY_NIGHT:
				// Bascule jour/nuit instantanée — shift l'itération d'un demi-cycle.
				// Anciennement déclenchée par le clic souris (réservé au picking P8).
				it += _myWorld.getDureeJour();
				break;
			case PAUSE_SIM:
				// Pause/lecture de la simulation. En pause, le monde est figé mais
				// la caméra reste libre.
				playback.togglePause();
				break;
			case SPEED_UP:
				// Avance rapide : x1 -> x2 -> x4 -> x8 -> x1 (relance si en pause).
				playback.faster();
				break;
			case CAMERA_FOLLOW:
				// Bascule la caméra-follow sur l'agent sélectionné (Phase 8).
				cameraFollow = !cameraFollow;
				break;
			case TOGGLE_CONTROL:
				// Bascule le PILOTAGE MANUEL de l'agent sélectionné. En contrôle,
				// les flèches/ZQSD dirigent l'agent (cap maintenu) ; la caméra-follow
				// est forcée et le clavier est rendu à la scène (menu défocalisé).
				if (selectedAgent != null && isAgentStillAlive(selectedAgent)) {
					inputHandler.clearHeld();
					synchronized (tapLock) { tapPending = false; tapFwd = 0; tapStrafe = 0; }
					if (selectedAgent.playerControlled) {
						releaseControl(selectedAgent);          // contrôle OFF
					} else {
						// Un seul agent piloté à la fois : on relâche le précédent.
						if (controlledAgent != null && controlledAgent != selectedAgent)
							releaseControl(controlledAgent);
						selectedAgent.playerControlled = true;  // contrôle ON
						controlledAgent = selectedAgent;
						cameraFollow = true;
						cameraPitch = 0.0f;   // vue de départ à l'horizon (clic gauche pour incliner)
						menuFocused = false;
					}
					updateCursorCapture();             // (dé)masque le curseur en 3D
				}
				break;
			case TOGGLE_GRAPH:
				// Affiche / masque le graphe de populations.
				showPopulationGraph = !showPopulationGraph;
				break;
			case HEIGHT_UP:
				heightBooster++;
				break;
			case HEIGHT_DOWN:
				if ( heightBooster > 0 )
					heightBooster--;
				break;
			case SCREENSHOT:
				screenshotRequested = true;
				break;
			case DUMP_STACKS:
				dumpStacksAroundCrater();
				break;
			case EXPORT_GRAPH_CSV:
				exportPopulationsCsv();   // V7 — export CSV du graphe
				break;
			case EXPORT_GRAPH_PNG:
				exportPopulationsPng();   // V7 — export PNG du graphe
				break;
			case TOGGLE_MINIMAP:
				showMinimap = !showMinimap;   // V7 — minimap
				break;
			case SAVE_PRESET:
				saveConfigPreset();       // V7 — sauvegarde du preset config
				break;
			case LOAD_PRESET:
				loadConfigPreset();       // V7 — rechargement du preset
				break;
			case HELP_CONSOLE:
				System.out.println(
						"Help:\n" +
						"           [v] change view\n" +
						"           [o] objects display on/off\n" +
						"           [1] decrease altitude booster\n" +
						"           [2] increase altitude booster\n" +
						" [cursor keys] navigate in the landscape\n" +
						"       [space] navigate in the landscape\n" +
						"       [shift] navigate in the landscape\n" +
						"         [q/d] rotation wrt landscape\n" +
						"           [r] volcanic eruption\n"+
						"        [Home] pause / resume the simulation\n"+
						"    [+ / PgUp] fast-forward (x1->x2->x4->x8)\n"+
						"           [f] toggle camera-follow on selected agent\n"+
						"           [c] toggle manual control of selected agent\n"+
						"           [l] light\n"+
						"         [F11] dump stacks around crater to dumps/\n"+
						"         [F12] save screenshot to screenshots/\n"
						);
				break;
			case JUMP: break;   // reserve : mecanique de saut a venir
			case PILOT_RECENTER:
				cameraFollow = true;
				break;
			case PILOT_VIEW:
				// 1re personne → 3e personne → vue de dessus → 1re personne.
				cameraFollow = true;   // changer de vue recentre aussi sur l'agent (après un pan)
				if (VIEW_FROM_ABOVE) { VIEW_FROM_ABOVE = false; pilotThirdPerson = false; }
				else if (!pilotThirdPerson) pilotThirdPerson = true;
				else { VIEW_FROM_ABOVE = true; pilotThirdPerson = false; }
				hotbarToast = VIEW_FROM_ABOVE ? "Vue de dessus"
						: pilotThirdPerson ? "Vue 3e personne" : "Vue 1re personne";
				hotbarToastUntilMs = System.currentTimeMillis() + 900;
				break;
			case HOTBAR_1: case HOTBAR_2: case HOTBAR_3: case HOTBAR_4: case HOTBAR_5:
			case HOTBAR_6: case HOTBAR_7: case HOTBAR_8: case HOTBAR_9:
				triggerHotbarSlot(a.ordinal() - input.GameAction.HOTBAR_1.ordinal());
				break;
			case WALK:
				triggerHotbarAction(input.HotbarAction.MARCHER);
				break;
			default:
				break;
			}
		}


		@Override
		public void keyReleased(KeyEvent key) {
			// NEWT b66 (Windows) émet, pendant l'auto-répétition d'une touche tenue, des
			// RELEASED marqués AUTOREPEAT sans toujours renvoyer de PRESSED : les compter
			// faisait lâcher Z en plein déplacement (arrêt brusque, Z + A impossible).
			// Le vrai relâchement arrive toujours sans ce marqueur.
			if (key.isAutoRepeat()) return;
			// Le held-set de inputHandler retire les actions HELD liées à la touche.
			inputHandler.onKeyReleased(key.getKeyCode());
		}


		@Override
		public void keyTyped(KeyEvent arg0) {
		}
}
