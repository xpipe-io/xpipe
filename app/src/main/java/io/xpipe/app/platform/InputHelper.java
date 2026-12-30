package io.xpipe.app.platform;

import javafx.event.EventHandler;
import javafx.event.EventTarget;
import javafx.scene.input.*;
import javafx.util.Subscription;

import java.util.function.Consumer;

public class InputHelper {

    public static void onKeyCombination(EventTarget target, KeyCombination c, boolean filter, Consumer<KeyEvent> r) {
        EventHandler<KeyEvent> keyEventEventHandler = event -> {
            if (c.match(event)) {
                r.accept(event);
            }
        };
        if (filter) {
            target.addEventFilter(KeyEvent.KEY_PRESSED, keyEventEventHandler);
        } else {
            target.addEventHandler(KeyEvent.KEY_PRESSED, keyEventEventHandler);
        }
    }

    public static Subscription onExactKeyCode(EventTarget target, KeyCode code, boolean filter, Consumer<KeyEvent> r) {
        EventHandler<KeyEvent> keyEventEventHandler = event -> {
            if (new KeyCodeCombination(code).match(event)) {
                r.accept(event);
            }
        };
        if (filter) {
            target.addEventFilter(KeyEvent.KEY_PRESSED, keyEventEventHandler);
            return () -> target.removeEventFilter(KeyEvent.KEY_PRESSED, keyEventEventHandler);
        } else {
            target.addEventHandler(KeyEvent.KEY_PRESSED, keyEventEventHandler);
            return () -> target.removeEventHandler(KeyEvent.KEY_PRESSED, keyEventEventHandler);
        }
    }

    // JavaFX only sends context menu events for these keys on Windows, so they are handled manually
    public static boolean isMenuKey(KeyEvent event) {
        return new KeyCodeCombination(KeyCode.CONTEXT_MENU).match(event)
                || new KeyCodeCombination(KeyCode.F10, KeyCombination.SHIFT_DOWN).match(event);
    }

    public static Subscription onMenuKey(EventTarget target, boolean filter, Consumer<KeyEvent> r) {
        EventHandler<KeyEvent> e = event -> {
            if (isMenuKey(event)) {
                r.accept(event);
            }
        };
        if (filter) {
            target.addEventFilter(KeyEvent.KEY_PRESSED, e);
            return () -> target.removeEventFilter(KeyEvent.KEY_PRESSED, e);
        } else {
            target.addEventHandler(KeyEvent.KEY_PRESSED, e);
            return () -> target.removeEventHandler(KeyEvent.KEY_PRESSED, e);
        }
    }

    public static void onLeft(EventTarget target, boolean filter, Consumer<KeyEvent> r) {
        EventHandler<KeyEvent> e = event -> {
            if (new KeyCodeCombination(KeyCode.LEFT).match(event)
                    || new KeyCodeCombination(KeyCode.NUMPAD4).match(event)) {
                r.accept(event);
            }
        };
        if (filter) {
            target.addEventFilter(KeyEvent.KEY_PRESSED, e);
        } else {
            target.addEventHandler(KeyEvent.KEY_PRESSED, e);
        }
    }

    public static void onRight(EventTarget target, boolean filter, Consumer<KeyEvent> r) {
        EventHandler<KeyEvent> e = event -> {
            if (new KeyCodeCombination(KeyCode.RIGHT).match(event)
                    || new KeyCodeCombination(KeyCode.NUMPAD6).match(event)) {
                r.accept(event);
            }
        };
        if (filter) {
            target.addEventFilter(KeyEvent.KEY_PRESSED, e);
        } else {
            target.addEventHandler(KeyEvent.KEY_PRESSED, e);
        }
    }
}
