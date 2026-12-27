package io.xpipe.app.hub.section;

import javafx.animation.AnimationTimer;

import java.util.ArrayDeque;

// Building many new rows at once blocks for a noticeable time, so the work is spread across frames
public class StoreSectionBuildQueue extends AnimationTimer {

    private static final StoreSectionBuildQueue INSTANCE = new StoreSectionBuildQueue();

    private final ArrayDeque<Runnable> pending = new ArrayDeque<>();
    private long spent;
    private boolean active;

    public static StoreSectionBuildQueue get() {
        return INSTANCE;
    }

    private boolean hasBudget() {
        return spent < 25_000_000;
    }

    private void runTimed(Runnable r) {
        var start = System.nanoTime();
        r.run();
        spent += System.nanoTime() - start;
    }

    public void run(Runnable r) {
        if (!active) {
            active = true;
            spent = 0;
            start();
        }

        if (hasBudget()) {
            runTimed(r);
        } else {
            pending.add(r);
        }
    }

    @Override
    public void handle(long now) {
        spent = 0;
        if (pending.isEmpty()) {
            active = false;
            stop();
            return;
        }

        while (!pending.isEmpty() && hasBudget()) {
            runTimed(pending.poll());
        }
    }
}
