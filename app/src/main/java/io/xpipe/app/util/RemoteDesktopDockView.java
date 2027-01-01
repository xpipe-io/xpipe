package io.xpipe.app.util;

import io.xpipe.app.issue.ErrorEventFactory;

import lombok.Getter;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

public class RemoteDesktopDockView implements WindowDockListener {

    private final List<RemoteDesktopDockEntry> entries = new ArrayList<>();

    @Getter
    private volatile RemoteDesktopDockEntry selected;

    private final UnaryOperator<Rect> windowBoundsFunction;
    private final Supplier<NativeWinWindowControl> parent;

    @Getter
    private volatile Rect viewBounds;

    public RemoteDesktopDockView(UnaryOperator<Rect> windowBoundsFunction, Supplier<NativeWinWindowControl> parent) {
        this.windowBoundsFunction = windowBoundsFunction;
        this.parent = parent;
    }

    public synchronized List<RemoteDesktopDockEntry> getEntries() {
        return new ArrayList<>(entries);
    }

    // Returns true if an entry was removed
    public synchronized boolean clearDead() {
        var removed = false;
        for (RemoteDesktopDockEntry entry : new ArrayList<>(entries)) {
            // Detaching can still finish after it has timed out
            if (entry.isExternal() && entry.getProcess().isDetached()) {
                untrack(entry);
                removed = true;
                continue;
            }

            var dead = (entry.isExternal() && !entry.getProcess().isRunning())
                    || (entry.isInternal() && !entry.getInternal().isRunning());
            if (dead) {
                closeWindow(entry);
                removed = true;
            }
        }
        return removed;
    }

    // Returns false if the entry can't be tracked
    public boolean init(RemoteDesktopDockEntry p) {
        try {
            if (p.isInternal()) {
                p.getInternal().init();
            }
            return true;
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
            return false;
        }
    }

    public synchronized void track(RemoteDesktopDockEntry p) {
        entries.add(p);
        select(p);
    }

    // The request arrives with a delay, and would take the focus back if the user has switched windows since
    public synchronized void focus() {
        var p = parent.get();
        if (selected != null && selected.isExternal() && p != null && p.isForeground()) {
            selected.getProcess().focus();
        }
    }

    public synchronized void select(RemoteDesktopDockEntry p) {
        select(p, true);
    }

    private synchronized void select(RemoteDesktopDockEntry p, boolean activate) {
        if (p != null && !entries.contains(p)) {
            return;
        }

        if (p != null && p.equals(selected)) {
            return;
        }

        // Show the new window before hiding the old one so the empty dock is never visible in between
        var previous = selected;
        selected = p;
        if (p != null) {
            show(p, activate);
        }
        if (previous != null) {
            hide(previous);
        }
    }

    private synchronized void show(RemoteDesktopDockEntry e, boolean activate) {
        var p = parent.get();
        if (p != null && activate) {
            p.moveToFront();
        }

        if (!e.isExternal()) {
            return;
        }

        if (p != null && activate) {
            p.activate();
        }

        var controllable = e.getProcess();
        controllable.show();
        controllable.moveToFront();
        controllable.removeIcon();
        controllable.own(parent.get());
        controllable.removeStyle(true);
        if (activate || (p != null && p.isForeground())) {
            controllable.focus();
        }
        updatePositions();
    }

    private synchronized void hide(RemoteDesktopDockEntry e) {
        if (!e.isExternal()) {
            return;
        }

        var controllable = e.getProcess();
        controllable.disown();
        controllable.backOfWindow(parent.get());
        updatePositions();
    }

    public synchronized void closeWindow(RemoteDesktopDockEntry e) {
        if (!entries.contains(e)) {
            return;
        }

        closeSession(e);
        untrack(e);
    }

    // Also for an entry that is not tracked
    public void closeSession(RemoteDesktopDockEntry e) {
        var p = e.getProcess();
        if (e.isExternal() && p.isRunning()) {
            p.close();
        } else if (e.isInternal()) {
            e.getInternal().close();
        }
    }

    // Removes the entry without closing its session
    public synchronized void untrack(RemoteDesktopDockEntry e) {
        if (!entries.contains(e)) {
            return;
        }

        if (e.equals(selected)) {
            var index = entries.indexOf(e);
            var fallback = index == 0 ? (entries.size() > 1 ? entries.get(1) : null) : entries.get(index - 1);
            // A session can also end on its own while the user works in another window or the dock is minimized
            select(fallback, false);
        }
        entries.remove(e);
    }

    public synchronized void move(RemoteDesktopDockEntry e, RemoteDesktopDockEntry target, boolean after) {
        if (e.equals(target) || !entries.contains(e) || !entries.contains(target)) {
            return;
        }

        entries.remove(e);
        entries.add(entries.indexOf(target) + (after ? 1 : 0), e);
    }

    public synchronized void moveTo(RemoteDesktopDockEntry e, int index) {
        if (!entries.remove(e)) {
            return;
        }

        entries.add(Math.clamp(index, 0, entries.size()), e);
    }

    public synchronized void onWindowShow() {
        if (selected != null) {
            show(selected, true);
        }
    }

    public synchronized void onWindowMinimize() {
        entries.forEach(e -> {
            if (!e.isExternal()) {
                return;
            }

            var controllable = e.getProcess();
            controllable.disown();
            controllable.hide();
        });
    }

    // The window closes the sessions itself, as it can already be shown again for a new one when this is called
    public void onClose() {}

    public synchronized void closeAll() {
        for (RemoteDesktopDockEntry entry : new ArrayList<>(entries)) {
            closeWindow(entry);
        }
    }

    private void updatePositions() {
        if (viewBounds == null) {
            return;
        }

        entries.forEach(e -> {
            if (!e.isExternal()) {
                return;
            }

            var p = e.getProcess();
            p.updatePosition(windowBoundsFunction.apply(viewBounds));
        });
    }

    public synchronized void resizeView(int x, int y, int w, int h) {
        if (w < 100 || h < 100) {
            return;
        }

        this.viewBounds = new Rect(x, y, w, h);
        updatePositions();
    }
}
