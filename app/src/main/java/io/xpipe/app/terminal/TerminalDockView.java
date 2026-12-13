package io.xpipe.app.terminal;

import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.util.GlobalTimer;
import io.xpipe.app.util.NativeWinWindowControl;
import io.xpipe.app.util.Rect;
import io.xpipe.app.util.ThreadHelper;
import io.xpipe.app.util.WindowDockListener;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

public class TerminalDockView implements WindowDockListener {

    private final Set<TerminalView.ControllableTerminalSession> terminalInstances = new HashSet<>();

    // Tracking is delayed until the window open animation is done. A status refresh in between must not see the
    // view as empty, as that would deactivate it right before the terminal is docked
    private final Set<TerminalView.ControllableTerminalSession> pendingInstances = new HashSet<>();

    private final UnaryOperator<Rect> windowBoundsFunction;

    private Rect viewBounds;
    private boolean viewActive;

    public TerminalDockView(UnaryOperator<Rect> windowBoundsFunction) {
        this.windowBoundsFunction = windowBoundsFunction;
    }

    public synchronized Optional<Rect> getViewBounds() {
        return Optional.ofNullable(viewBounds);
    }

    public synchronized void removeTerminal(TerminalView.TerminalSession s) {
        terminalInstances.removeIf(controllableTerminalSession -> controllableTerminalSession.equals(s));
    }

    public synchronized boolean isActive() {
        return viewActive
                && !terminalInstances.isEmpty()
                && terminalInstances.stream()
                        .anyMatch(s -> s.getControllable().isActive()
                                && !s.getControllable().isCustomBounds());
    }

    public synchronized boolean isRunning() {
        return Stream.concat(terminalInstances.stream(), pendingInstances.stream())
                .anyMatch(terminal -> terminal.isRunning());
    }

    public synchronized void announceTerminal(TerminalView.ControllableTerminalSession terminal) {
        pendingInstances.add(terminal);
    }

    public synchronized boolean isCustomBounds() {
        return !terminalInstances.isEmpty()
                && terminalInstances.stream()
                        .anyMatch(terminal -> terminal.getControllable().isCustomBounds());
    }

    public synchronized boolean isMinimized() {
        return !terminalInstances.isEmpty()
                && terminalInstances.stream()
                        .noneMatch(terminal -> terminal.getControllable().isActive());
    }

    public synchronized void updateCustomBounds() {
        terminalInstances.forEach(terminal -> {
            var controllable = terminal.getControllable();
            var wasCustom = controllable.isCustomBounds();
            controllable.updateBoundsState();

            if (wasCustom && viewBounds != null && viewActive) {
                var currentBounds = controllable.getLastBounds();
                var targetBounds = windowBoundsFunction.apply(viewBounds);
                var sum = Math.abs(targetBounds.getX() - currentBounds.getX())
                        + Math.abs(targetBounds.getY() - currentBounds.getY())
                        + Math.abs(targetBounds.getW() - currentBounds.getW())
                        + Math.abs(targetBounds.getH() - currentBounds.getH());
                if (sum < 30) {
                    ThreadHelper.sleep(300);
                    trackTerminalDirect(terminal, true);
                    return;
                }
            }

            if (!wasCustom && controllable.isCustomBounds()) {
                controllable.restoreIcon();
                controllable.disown();
                controllable.restoreStyle(terminal.manageBorders());
            }
        });
    }

    public void trackTerminal(TerminalView.ControllableTerminalSession terminal, boolean dock) {
        boolean tracked;
        synchronized (this) {
            tracked = terminalInstances.contains(terminal);
        }

        // Windows draws a window as fully transparent for a few frames if it is changed during its open animation
        // The window is shown right after its shell is started, and the animation takes around 200ms
        if (!tracked && dock) {
            var remaining = Duration.between(Instant.now(), terminal.getShellStart().plusMillis(400))
                    .toMillis();
            if (remaining > 0) {
                ThreadHelper.sleep(remaining);
            }
        }

        trackTerminalDirect(terminal, dock);
    }

    private synchronized void trackTerminalDirect(TerminalView.ControllableTerminalSession terminal, boolean dock) {
        pendingInstances.remove(terminal);

        // The main window might have been minimized while the terminal was starting up
        if (viewActive
                && dock
                && !terminalInstances.contains(terminal)
                && NativeWinWindowControl.MAIN_WINDOW.isVisible()
                && NativeWinWindowControl.MAIN_WINDOW.isIconified()) {
            NativeWinWindowControl.MAIN_WINDOW.restore();
        }

        if (viewActive
                && dock
                && viewBounds != null
                && NativeWinWindowControl.MAIN_WINDOW.isVisible()
                && !NativeWinWindowControl.MAIN_WINDOW.isIconified()) {
            var controllable = terminal.getControllable();

            // Own it first, as owned windows stay above their owner, so activating the main window won't cover it
            controllable.own(NativeWinWindowControl.MAIN_WINDOW);
            controllable.removeIcon();
            controllable.removeStyle(terminal.manageBorders());

            // Bring main window to foreground since initial launch
            NativeWinWindowControl.MAIN_WINDOW.activate();

            // The window might be minimized
            // We always want to show the terminal though
            controllable.show();

            // Move input focus to terminal
            controllable.focus();

            controllable.updatePosition(windowBoundsFunction.apply(viewBounds));
            updateCustomBounds();
        }

        var wasAdded = terminalInstances.add(terminal);
        if (wasAdded && viewActive && dock && viewBounds != null) {
            // Ugly fix for Windows Terminal instances using size constraints on first resize
            // This will cause the dock to interpret is as detached if we don't fix it again
            if (AppPrefs.get().terminalType().getValue() instanceof WindowsTerminalType) {
                GlobalTimer.delay(
                        () -> {
                            terminal.getControllable().updatePosition(windowBoundsFunction.apply(viewBounds));
                            updateCustomBounds();
                        },
                        Duration.ofMillis(100));
            }
        }
    }

    public synchronized boolean closeOtherTerminals(UUID request) {
        var owner = TerminalView.get().getSessions().stream()
                .filter(shellSession -> shellSession.getRequest().equals(request))
                .map(shellSession -> shellSession.getTerminal())
                .findFirst()
                .orElse(null);
        if (owner == null) {
            return false;
        }

        var others = terminalInstances.stream()
                .filter(terminal -> terminal.getTerminalProcess().isAlive())
                .filter(terminal -> !terminal.equals(owner))
                .toList();
        for (TerminalView.ControllableTerminalSession other : others) {
            closeTerminal(other);
        }
        return others.size() > 0;
    }

    public synchronized void focus() {
        if (!viewActive) {
            return;
        }

        terminalInstances.forEach(terminalInstance -> {
            var controllable = terminalInstance.getControllable();
            if (!controllable.isActive()) {
                return;
            }

            controllable.updateBoundsState();
            if (controllable.isCustomBounds()) {
                return;
            }

            controllable.focus();
        });
    }

    public synchronized void closeTerminal(TerminalView.ControllableTerminalSession terminal) {
        if (!terminalInstances.contains(terminal)) {
            return;
        }

        var controllable = terminal.getControllable();

        // Reset style in case close is blocked by terminal
        // Disown first, as showing and hiding an owned window waits for the owner's thread
        controllable.disown();
        controllable.restoreIcon();
        controllable.restoreStyle(terminal.manageBorders());

        controllable.close();
        // If the process blocked the exit, still don't track it anymore
        terminalInstances.remove(terminal);
    }

    public synchronized void activateView() {
        TrackEvent.withTrace("Terminal view activated").handle();
        if (viewActive) {
            return;
        }

        this.viewActive = true;
        terminalInstances.forEach(terminalInstance -> {
            var controllable = terminalInstance.getControllable();
            if (!controllable.isActive()) {
                return;
            }

            controllable.updateBoundsState();
            if (controllable.isCustomBounds()) {
                return;
            }

            controllable.removeIcon();
            controllable.own(NativeWinWindowControl.MAIN_WINDOW);
            controllable.removeStyle(terminalInstance.manageBorders());
            controllable.focus();
        });
        updatePositions();
    }

    public synchronized void deactivateView() {
        TrackEvent.withTrace("Terminal view deactivated").handle();
        if (!viewActive) {
            return;
        }

        this.viewActive = false;
        terminalInstances.forEach(terminalInstance -> {
            // Disowning or reordering a closing window would make Windows pass activation to another application
            if (!terminalInstance.isRunning()) {
                return;
            }

            var controllable = terminalInstance.getControllable();
            controllable.disown();
            controllable.backOfWindow(NativeWinWindowControl.MAIN_WINDOW);
        });
        updatePositions();
    }

    public synchronized void onWindowShow() {
        TrackEvent.withTrace("Terminal view window shown").handle();
        terminalInstances.forEach(terminalInstance -> {
            var controllable = terminalInstance.getControllable();

            controllable.updateBoundsState();
            if (controllable.isCustomBounds()) {
                return;
            }

            if (controllable.isActive()) {
                return;
            }

            if (!viewActive) {
                return;
            }

            controllable.show();
            controllable.removeIcon();
            controllable.own(NativeWinWindowControl.MAIN_WINDOW);
            controllable.removeStyle(terminalInstance.manageBorders());
            controllable.focus();
        });
    }

    public synchronized void onWindowMinimize() {
        TrackEvent.withTrace("Terminal view window minimized").handle();

        terminalInstances.forEach(terminalInstance -> {
            var controllable = terminalInstance.getControllable();
            controllable.updateBoundsState();
            if (controllable.isCustomBounds()) {
                return;
            }

            controllable.minimize();
        });
    }

    public synchronized void onClose() {
        TrackEvent.withTrace("Terminal view closed").handle();

        new ArrayList<>(terminalInstances).forEach(terminalInstance -> {
            var controllable = terminalInstance.getControllable();
            controllable.updateBoundsState();
            if (controllable.isCustomBounds()) {
                return;
            }

            closeTerminal(terminalInstance);
        });
        terminalInstances.clear();
    }

    private void updatePositions() {
        if (viewBounds == null) {
            return;
        }

        terminalInstances.forEach(terminalInstance -> {
            var controllable = terminalInstance.getControllable();
            if (!controllable.isActive()) {
                return;
            }

            controllable.updateBoundsState();
            if (controllable.isCustomBounds()) {
                return;
            }

            Rect lastViewBounds = viewBounds;
            controllable.updatePosition(windowBoundsFunction.apply(lastViewBounds));

            // Ugly fix for Windows Terminal instances using size constraints on first resize
            // This will cause the dock to interpret is as detached if we don't fix it again
            if (AppPrefs.get().terminalType().getValue() instanceof WindowsTerminalType) {
                GlobalTimer.delay(
                        () -> {
                            if (lastViewBounds.equals(viewBounds)) {
                                controllable.updatePosition(windowBoundsFunction.apply(viewBounds));
                            }
                        },
                        Duration.ofMillis(100));
            }
        });
    }

    public synchronized void resizeView(int x, int y, int w, int h) {
        if (w < 100 || h < 100) {
            return;
        }

        this.viewBounds = new Rect(x, y, w, h);
        updatePositions();
    }

    public synchronized void attach() {
        if (viewBounds == null) {
            return;
        }

        TrackEvent.withTrace("Terminal view attached").handle();

        terminalInstances.forEach(terminalInstance -> {
            var controllable = terminalInstance.getControllable();
            controllable.show();
            controllable.removeIcon();
            controllable.own(NativeWinWindowControl.MAIN_WINDOW);
            controllable.removeStyle(terminalInstance.manageBorders());
            controllable.updatePosition(windowBoundsFunction.apply(viewBounds));
            controllable.focus();
        });
    }
}
