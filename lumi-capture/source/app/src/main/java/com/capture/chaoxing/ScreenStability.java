package com.capture.chaoxing;

import android.graphics.Bitmap;
import android.graphics.Rect;

/** Compares visible changes in the question area without interpreting the page. */
final class ScreenStability {
    private static final int COMPARE_WIDTH = 360;
    private static final int TILE_SIZE = 8;
    private static final int CHANNEL_CHANGE = 18;
    private static final int LOCAL_CHANGE = 4;
    private static final int GLOBAL_CHANGE = 40;

    private ScreenStability() {}

    static Snapshot inspect(Bitmap image, Rect windowBounds) {
        if (windowBounds == null) return null;
        Rect content = new Rect(windowBounds);
        int windowHeight = content.height();
        // Drop the review title, progress and the bottom navigation controls.
        content.top += windowHeight * 18 / 100;
        content.bottom -= windowHeight * 9 / 100;
        if (!content.intersect(0, 0, image.getWidth(), image.getHeight())) return null;

        int width = Math.min(COMPARE_WIDTH, content.width());
        int height = Math.max(1, Math.round(content.height() * width / (float) content.width()));
        Bitmap crop = Bitmap.createBitmap(image, content.left, content.top, content.width(), content.height());
        Bitmap scaled = crop;
        try {
            scaled = Bitmap.createScaledBitmap(crop, width, height, true);
            int[] pixels = new int[width * height];
            scaled.getPixels(pixels, 0, width, 0, 0, width, height);
            return new Snapshot(width, height, pixels);
        } finally {
            if (scaled != crop) scaled.recycle();
            if (crop != image) crop.recycle();
        }
    }

    static final class Snapshot {
        private final int width;
        private final int height;
        private final int[] pixels;

        private Snapshot(int width, int height, int[] pixels) {
            this.width = width;
            this.height = height;
            this.pixels = pixels;
        }

        boolean similarTo(Snapshot previous) {
            if (previous == null || previous.width != width || previous.height != height) return false;

            int tilesPerRow = (width + TILE_SIZE - 1) / TILE_SIZE + 1;
            int tilesPerColumn = (height + TILE_SIZE - 1) / TILE_SIZE + 1;
            byte[] tiles = new byte[tilesPerRow * tilesPerColumn];
            byte[] shiftedTiles = new byte[tiles.length];
            int changed = 0;
            for (int i = 0; i < pixels.length; i++) {
                if (!pixelChanged(pixels[i], previous.pixels[i])) continue;
                if (++changed >= GLOBAL_CHANGE) return false;

                // A tiny spinner changes a small cluster, even when most of the image is still.
                int x = i % width;
                int y = i / width;
                int tile = tileIndex(x, y, tilesPerRow);
                int shiftedTile = tileIndex(x + TILE_SIZE / 2, y + TILE_SIZE / 2, tilesPerRow);
                if (++tiles[tile] >= LOCAL_CHANGE || ++shiftedTiles[shiftedTile] >= LOCAL_CHANGE) return false;
            }
            return true;
        }

        private static int tileIndex(int x, int y, int tilesPerRow) {
            return (y / TILE_SIZE) * tilesPerRow + x / TILE_SIZE;
        }

        private static boolean pixelChanged(int first, int second) {
            return Math.abs(((first >>> 16) & 255) - ((second >>> 16) & 255)) >= CHANNEL_CHANGE
                    || Math.abs(((first >>> 8) & 255) - ((second >>> 8) & 255)) >= CHANNEL_CHANGE
                    || Math.abs((first & 255) - (second & 255)) >= CHANNEL_CHANGE;
        }
    }
}
