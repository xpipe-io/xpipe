package io.xpipe.app.comp.base;

import javafx.scene.control.Label;

public class CachedHeightLabel extends Label {

    private static final int CACHE_SIZE = 4;

    private final double[] cachedWidths = new double[CACHE_SIZE];
    private final double[] cachedHeights = new double[CACHE_SIZE];
    private int cachedCount;
    private int nextCacheIndex;

    public CachedHeightLabel() {
        skinProperty().addListener((observable, oldValue, newValue) -> clearCache());
    }

    @Override
    protected double computePrefHeight(double width) {
        for (int i = 0; i < cachedCount; i++) {
            if (cachedWidths[i] == width) {
                return cachedHeights[i];
            }
        }

        var height = super.computePrefHeight(width);
        cachedWidths[nextCacheIndex] = width;
        cachedHeights[nextCacheIndex] = height;
        nextCacheIndex = (nextCacheIndex + 1) % CACHE_SIZE;
        cachedCount = Math.min(cachedCount + 1, CACHE_SIZE);
        return height;
    }

    @Override
    public void requestLayout() {
        clearCache();
        super.requestLayout();
    }

    private void clearCache() {
        cachedCount = 0;
        nextCacheIndex = 0;
    }
}
