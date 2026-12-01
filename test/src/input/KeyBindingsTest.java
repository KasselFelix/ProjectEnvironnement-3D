package input;

import com.jogamp.newt.event.KeyEvent;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KeyBindingsTest {

    @Test
    void defautsCompletsEtResolutionParContexte() {
        KeyBindings b = new KeyBindings();
        for (GameAction a : GameAction.values()) {
            assertFalse(b.keysOf(a).isEmpty(), a + " doit avoir au moins une touche par defaut");
            assertEquals(a.defaultKeys[0], (int) b.keysOf(a).get(0), a + " touche principale");
        }
        assertEquals(GameAction.CAM_FWD,   b.actionFor(KeyEvent.VK_Z, false));
        assertEquals(GameAction.AGENT_FWD, b.actionFor(KeyEvent.VK_Z, true));
        assertEquals(GameAction.VIEW_ABOVE, b.actionFor(KeyEvent.VK_V, false));
        assertEquals(GameAction.PILOT_VIEW, b.actionFor(KeyEvent.VK_V, true), "v en pilotage : cycle des vues");
        assertEquals(GameAction.TOGGLE_MENU, b.actionFor(KeyEvent.VK_M, false));
        assertEquals(GameAction.TOGGLE_MENU, b.actionFor(KeyEvent.VK_M, true));
        assertNull(b.actionFor(KeyEvent.VK_J, false));
    }

    @Test
    void rebindRemplaceLaPrincipaleEtGardeLesAlias() {
        KeyBindings b = new KeyBindings();
        GameAction evicted = b.rebindPrimary(GameAction.CAM_FWD, KeyEvent.VK_J);
        assertNull(evicted, "pas de conflit attendu");
        assertEquals(GameAction.CAM_FWD, b.actionFor(KeyEvent.VK_J, false));
        assertNull(b.actionFor(KeyEvent.VK_Z, false), "l'ancienne principale Z est liberee");
        assertEquals(GameAction.CAM_FWD, b.actionFor(KeyEvent.VK_UP, false), "l'alias fleche est conserve");
    }

    @Test
    void conflitMemeContexteDesassigneLAncienne() {
        KeyBindings b = new KeyBindings();
        GameAction evicted = b.rebindPrimary(GameAction.ERUPTION, KeyEvent.VK_V);
        assertEquals(GameAction.VIEW_ABOVE, evicted);
        assertEquals(GameAction.ERUPTION, b.actionFor(KeyEvent.VK_V, false));
        assertTrue(b.keysOf(GameAction.VIEW_ABOVE).isEmpty(), "VIEW_ABOVE n'a plus de touche");
    }

    @Test
    void shadowingInterContexteSansConflit() {
        KeyBindings b = new KeyBindings();
        GameAction evicted = b.rebindPrimary(GameAction.TURN_CAM_LEFT, KeyEvent.VK_O);
        assertNull(evicted);
        assertEquals(GameAction.TURN_CAM_LEFT,  b.actionFor(KeyEvent.VK_O, true),  "pilotage : shadowe");
        assertEquals(GameAction.TOGGLE_OBJECTS, b.actionFor(KeyEvent.VK_O, false), "simulation : intacte");
    }

    @Test
    void toucheReserveeRefusee() {
        KeyBindings b = new KeyBindings();
        assertTrue(b.isReserved(KeyEvent.VK_ESCAPE));
        assertThrows(IllegalArgumentException.class,
                () -> b.rebindPrimary(GameAction.ERUPTION, KeyEvent.VK_ESCAPE));
    }

    @Test
    void sauvegardeAncienne_nouvelleActionNeVolePasUneToucheChoisie() {
        // Sauvegarde d'avant PILOT_VIEW : l'utilisateur avait mis TURN_CAM_LEFT sur V.
        KeyBindings ancienne = new KeyBindings();
        ancienne.rebindPrimary(GameAction.TURN_CAM_LEFT, KeyEvent.VK_V);
        java.util.Properties p = new java.util.Properties();
        ancienne.writeTo(p);
        p.remove("key." + GameAction.PILOT_VIEW.name());
        p.remove("key." + GameAction.PILOT_RECENTER.name());

        KeyBindings b = new KeyBindings();
        b.readFrom(p);
        assertEquals(GameAction.TURN_CAM_LEFT, b.actionFor(KeyEvent.VK_V, true), "le choix sauvegardé prime");
        assertTrue(b.keysOf(GameAction.PILOT_VIEW).isEmpty(), "PILOT_VIEW reste à assigner");
        assertEquals(GameAction.PILOT_RECENTER, b.actionFor(KeyEvent.VK_T, true), "T libre : défaut gardé");
    }

    @Test
    void sauvegardeAncienne_toucheChoisieDansUnContexteMasqueProtegee() {
        // L'utilisateur avait mis le suivi caméra (GLOBAL) sur T, avant PILOT_RECENTER.
        KeyBindings ancienne = new KeyBindings();
        ancienne.rebindPrimary(GameAction.CAMERA_FOLLOW, KeyEvent.VK_T);
        java.util.Properties p = new java.util.Properties();
        ancienne.writeTo(p);
        p.remove("key." + GameAction.PILOT_VIEW.name());
        p.remove("key." + GameAction.PILOT_RECENTER.name());

        KeyBindings b = new KeyBindings();
        b.readFrom(p);
        assertEquals(GameAction.CAMERA_FOLLOW, b.actionFor(KeyEvent.VK_T, true), "T reste le suivi en pilotage");
        assertTrue(b.keysOf(GameAction.PILOT_RECENTER).isEmpty(), "PILOT_RECENTER reste à assigner");
        // Masquage prévu par les défauts : VIEW_ABOVE sauvegardée sur V, PILOT_VIEW garde V.
        assertEquals(GameAction.PILOT_VIEW, b.actionFor(KeyEvent.VK_V, true));
        assertEquals(GameAction.VIEW_ABOVE, b.actionFor(KeyEvent.VK_V, false));
    }

    @Test
    void resetRetablitLesDefauts() {
        KeyBindings b = new KeyBindings();
        b.rebindPrimary(GameAction.CAM_FWD, KeyEvent.VK_J);
        b.resetDefaults();
        assertEquals(GameAction.CAM_FWD, b.actionFor(KeyEvent.VK_Z, false));
        assertNull(b.actionFor(KeyEvent.VK_J, false));
    }
}
