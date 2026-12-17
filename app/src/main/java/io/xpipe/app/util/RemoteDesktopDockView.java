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
    private RemoteDesktopDockEntry selected;

    private final UnaryOperator<Rect> windowBoundsFunction;
    private final Supplier<NativeWinWindowControl> parent;

    @Getter
    private Rect viewBounds;

    public RemoteDesktopDockView(UnaryOperator<Rect> windowBoundsFunction, Supplier<NativeWinWindowControl> parent) {
        this.windowBoundsFunction = windowBoundsFunction;
        this.parent = parent;
    }

    public synchronized List<RemoteDesktopDockEntry> getEntries() {
        return new ArrayList<>(entries);
    }

    public synchronized void clearDead() {
        for (RemoteDesktopDockEntry entry : new ArrayList<>(entries)) {
            var dead = (entry.isExternal() && !entry.getProcess().isRunning())
                    || (entry.isInternal() && !entry.getInternal().isRunning());
            if (dead) {
                closeWindow(entry);
            }
        }
    }

    public void track(RemoteDesktopDockEntry p) {
        try {
            if (p.isInternal()) {
                p.getInternal().init();
            }
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
            return;
        }

        synchronized (this) {
            entries.add(p);
            select(p);
        }
    }

    public synchronized void focus() {
        if (selected != null && selected.isExternal()) {
            selected.getProcess().focus();
        }
    }

    public synchronized void select(RemoteDesktopDockEntry p) {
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
            show(p);
        }
        if (previous != null) {
            hide(previous);
        }
    }

    private synchronized void show(RemoteDesktopDockEntry e) {
        var p = parent.get();
        if (p != null) {
            p.moveToFront();
        }

        if (!e.isExternal()) {
            return;
        }

        if (p != null) {
            p.activate();
        }

        var controllable = e.getProcess();
        controllable.show();
        controllable.moveToFront();
        controllable.removeIcon();
        controllable.own(parent.get());
        controllable.removeStyle(true);
        controllable.focus();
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

        var p = e.getProcess();
        if (e.isExternal() && p.isRunning()) {
            p.close();
        } else if (e.isInternal()) {
            e.getInternal().close();
        }

        if (e.equals(selected)) {
            var index = entries.indexOf(e);
            var fallback = index == 0 ? (entries.size() > 1 ? entries.get(1) : null) : entries.get(index - 1);
            select(fallback);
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
            show(selected);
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

    public synchronized void onClose() {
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
