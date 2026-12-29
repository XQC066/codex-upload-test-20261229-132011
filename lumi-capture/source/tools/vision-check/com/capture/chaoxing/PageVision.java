package com.capture.chaoxing;

import android.graphics.Bitmap;
import android.graphics.Rect;

import java.util.ArrayList;
import java.util.List;

/** Visual checks for the portrait self-test review screen. */
final class PageVision {
    private static final int SAMPLE_WIDTH = 360;
    private static final int ANGLE_COUNT = 36;
    private static final double[] COSINES = new double[ANGLE_COUNT];
    private static final double[] SINES = new double[ANGLE_COUNT];

    // Narrow sans-serif glyphs from the supplied review-screen sample, normalized to 8 × 10.
    private static final int[][] LABEL_GLYPHS = {
        {0x18, 0x38, 0x2c, 0x2c, 0x24, 0x04, 0x7c, 0xc2, 0xc2, 0x83},
        {0xf0, 0xfc, 0x86, 0x86, 0x8c, 0x86, 0x83, 0x83, 0xfe, 0xe0},
        {0x1f, 0x31, 0xc0, 0xc0, 0xc0, 0xc0, 0xc0, 0x60, 0x3f, 0x1e},
        {0xfc, 0xfe, 0x81, 0x81, 0x81, 0x80, 0x81, 0x83, 0xdf, 0xfc}
    };

    static {
        for (int i = 0; i < ANGLE_COUNT; i++) {
            double angle = i * 2 * Math.PI / ANGLE_COUNT;
            COSINES[i] = Math.cos(angle);
            SINES[i] = Math.sin(angle);
        }
    }

    private PageVision() {}

    static Result inspect(Bitmap bitmap) {
        return inspect(bitmap, null);
    }

    static Result inspect(Bitmap bitmap, Rect screenBounds) {
        Bitmap viewport = bitmap;
        if (screenBounds != null) {
            Rect crop = new Rect(screenBounds);
            if (!crop.intersect(0, 0, bitmap.getWidth(), bitmap.getHeight())) {
                return Result.empty(false);
            }
            viewport = Bitmap.createBitmap(bitmap, crop.left, crop.top, crop.width(), crop.height());
        }
        int height = Math.round(viewport.getHeight() * SAMPLE_WIDTH / (float) viewport.getWidth());
        if (height < 450 || height > 1200) {
            if (viewport != bitmap) viewport.recycle();
            return Result.empty(false);
        }
        Bitmap scaled = Bitmap.createScaledBitmap(viewport, SAMPLE_WIDTH, height, true);
        int[] pixels = new int[SAMPLE_WIDTH * height];
        try {
            scaled.getPixels(pixels, 0, SAMPLE_WIDTH, 0, 0, SAMPLE_WIDTH, height);
        } finally {
            if (scaled != viewport) scaled.recycle();
            if (viewport != bitmap) viewport.recycle();
        }
        return inspectPixels(pixels, height);
    }

    private static Result inspectPixels(int[] pixels, int height) {
        Pixels image = new Pixels(pixels, height);
        if (hasLoadingArc(image)) return Result.empty(true);

        int header = findHeaderDivider(image);
        if (header < 0) return Result.empty(false);
        Rect heading = findQuestionHeading(image, header);
        if (heading == null) return Result.empty(false);

        int start = heading.bottom + 2;
        int end = findBodyEnd(image, start, heading.left);
        int left = Math.max(2, heading.left - 3);
        int right = SAMPLE_WIDTH - left;
        List<OptionLabel> labels = findOptionLabels(image, heading, start, end);
        int stemEnd = labels.isEmpty() ? end : labels.get(0).top();
        if (!hasInk(image, left, right, start, stemEnd, 10)) return Result.empty(false);

        for (int i = 0; i < labels.size(); i++) {
            OptionLabel label = labels.get(i);
            int nextTop = i + 1 < labels.size() ? labels.get(i + 1).top() : end;
            boolean sameLine = hasInk(image, label.right() + 2, right, label.top(), label.bottom(), 4);
            boolean below = hasInk(image, left, right, label.bottom() + 1, nextTop, 4);
            if (!sameLine && !below) return Result.empty(false);
        }
        return fingerprint(image, left, right, start, end);
    }

    private static boolean hasLoadingArc(Pixels image) {
        int firstY = image.height * 43 / 100;
        int lastY = image.height * 65 / 100;
        for (int centerY = firstY; centerY <= lastY; centerY += 2) {
            for (int centerX = 164; centerX <= 196; centerX += 2) {
                if (!image.isWhite(centerX, centerY)
                        || !image.isWhite(centerX - 3, centerY)
                        || !image.isWhite(centerX + 3, centerY)
                        || !image.isWhite(centerX, centerY - 3)
                        || !image.isWhite(centerX, centerY + 3)) {
                    continue;
                }
                for (int radius = 6; radius <= 13; radius++) {
                    if (isLoadingArc(image, centerX, centerY, radius)) return true;
                }
            }
        }
        return false;
    }

    private static boolean isLoadingArc(Pixels image, int x, int y, int radius) {
        int samplesOnArc = 0;
        int clearMargin = 0;
        int runs = 0;
        boolean previous = false;
        boolean first = false;
        for (int angle = 0; angle < ANGLE_COUNT; angle++) {
            boolean onArc = image.isLoadingGray(radialX(x, radius, angle), radialY(y, radius, angle));
            if (angle == 0) first = onArc;
            if (onArc) {
                samplesOnArc++;
                if (!previous) runs++;
            }
            if (image.isWhite(radialX(x, radius + 4, angle), radialY(y, radius + 4, angle))
                    && image.isWhite(radialX(x, radius - 4, angle), radialY(y, radius - 4, angle))) {
                clearMargin++;
            }
            previous = onArc;
        }
        if (first && previous) runs--;
        return samplesOnArc >= 17 && samplesOnArc <= 34 && runs <= 3 && clearMargin >= 31;
    }

    private static int radialX(int center, int radius, int angle) {
        return center + (int) Math.round(radius * COSINES[angle]);
    }

    private static int radialY(int center, int radius, int angle) {
        return center + (int) Math.round(radius * SINES[angle]);
    }

    private static int findHeaderDivider(Pixels image) {
        int last = -1;
        for (int y = image.height * 12 / 100; y < image.height * 23 / 100; y++) {
            if (image.hasGrayLine(y, 20, SAMPLE_WIDTH - 20)) last = y;
            else if (last >= 0) break;
        }
        return last;
    }

    private static Rect findQuestionHeading(Pixels image, int header) {
        int top = header + 4;
        int limit = Math.min(header + 95, image.height * 35 / 100);
        while (top < limit && !image.rowHasInk(top, 5, 125, 4)) top++;
        if (top == limit) return null;
        int bottom = top + 1;
        while (bottom < limit && image.rowHasInk(bottom, 5, 125, 2)) bottom++;
        if (bottom - top < 7 || bottom - top > 30) return null;
        int left = 5;
        while (left < 40 && image.columnInk(left, top, bottom) < 2) left++;
        if (left == 40) return null;
        return new Rect(left, top, 125, bottom);
    }

    private static int findBodyEnd(Pixels image, int start, int margin) {
        int limit = image.height * 89 / 100;
        // The answer-summary box starts at a broad pale border inset from the screen edges.
        for (int y = start + 24; y < limit; y++) {
            if (image.hasGrayLine(y, margin + 3, SAMPLE_WIDTH - margin - 3)
                    && image.isFaintGray(margin, y + 4)) return y;
        }
        return limit;
    }

    private static List<OptionLabel> findOptionLabels(Pixels image, Rect heading, int start, int end) {
        List<OptionLabel> labels = new ArrayList<>(4);
        int left = heading.left - 2;
        int lane = Math.max(7, heading.height() * 2 / 3);
        int top = start;
        int expected = 0;
        while (top < end && expected < LABEL_GLYPHS.length) {
            if (!image.rowHasInk(top, left, left + lane, 1)) {
                top++;
                continue;
            }
            int bottom = top + 1;
            while (bottom < end && image.rowHasInk(bottom, left, left + lane, 1)) bottom++;
            OptionLabel label = readLabel(image, left, top, bottom, expected);
            if (label != null) {
                labels.add(label);
                expected++;
            }
            top = bottom;
        }
        return labels;
    }

    private static OptionLabel readLabel(Pixels image, int left, int top, int bottom, int expected) {
        int height = bottom - top;
        if (height < 8 || height > 25) return null;
        int start = left;
        while (start < left + 5 && image.columnInk(start, top, bottom) == 0) start++;
        if (start == left + 5) return null;

        int end = start + 1;
        int glyphLimit = start + height + 1;
        while (end < glyphLimit && image.columnInk(end, top, bottom) != 0) end++;
        if (end == glyphLimit || end - start < 5) return null;

        int dot = end + 1;
        while (dot <= end + 5 && image.columnInk(dot, bottom - 4, bottom) == 0) dot++;
        if (dot > end + 5 || image.columnInk(dot, top, bottom - 4) != 0) return null;
        int dotEnd = dot + 1;
        while (dotEnd <= dot + 4 && image.columnInk(dotEnd, bottom - 4, bottom) != 0) dotEnd++;
        if (dotEnd > dot + 4) return null;

        int mismatches = 0;
        for (int row = 0; row < 10; row++) {
            int y = top + (2 * row + 1) * height / 20;
            int pattern = 0;
            for (int column = 0; column < 8; column++) {
                int x = start + (2 * column + 1) * (end - start) / 16;
                pattern = (pattern << 1) | (image.isDark(x, y) ? 1 : 0);
            }
            mismatches += Integer.bitCount(pattern ^ LABEL_GLYPHS[expected][row]);
        }
        return mismatches <= 23 ? new OptionLabel(top, bottom, dotEnd) : null;
    }

    private static boolean hasInk(Pixels image, int left, int right, int start, int end, int minimum) {
        int count = 0;
        int rows = 0;
        for (int y = start; y < end; y++) {
            int row = 0;
            for (int x = left; x < right; x++) {
                if (image.isInk(x, y)) row++;
            }
            count += row;
            if (row > 0) rows++;
            if (count >= minimum && rows >= 3) return true;
        }
        return false;
    }

    private static Result fingerprint(Pixels image, int left, int right, int start, int end) {
        // Record the body in place so vertically shifted or newly rendered content counts as a change.
        byte[] mask = new byte[SAMPLE_WIDTH / 2 * ((image.height + 1) / 2)];
        int count = 0;
        for (int y = start; y < end; y++) {
            for (int x = left; x < right; x++) {
                if (!image.isInk(x, y)) continue;
                int at = y / 2 * (SAMPLE_WIDTH / 2) + x / 2;
                mask[at]++;
                count++;
            }
        }
        return new Result(false, true, mask, count);
    }

    record Result(boolean loading, boolean hasContent, byte[] bodyMask, int inkPixels) {
        private static Result empty(boolean loading) {
            return new Result(loading, false, new byte[0], 0);
        }

        boolean sameContentAs(Result previous) {
            if (!hasContent || previous == null || !previous.hasContent
                    || bodyMask.length != previous.bodyMask.length) return false;
            int threshold = Math.max(5, Math.min(24, inkPixels / 100));
            int difference = 0;
            for (int i = 0; i < bodyMask.length; i++) {
                difference += Math.abs(bodyMask[i] - previous.bodyMask[i]);
                if (difference > threshold) return false;
            }
            return true;
        }

        boolean isStableComparedWith(Result previous) {
            return sameContentAs(previous);
        }
    }

    private record OptionLabel(int top, int bottom, int right) {}

    private static final class Pixels {
        final int[] pixels;
        final int height;

        Pixels(int[] pixels, int height) {
            this.pixels = pixels;
            this.height = height;
        }

        boolean isWhite(int x, int y) {
            return minimumChannel(pixels[y * SAMPLE_WIDTH + x]) >= 236;
        }

        boolean isLoadingGray(int x, int y) {
            int color = pixels[y * SAMPLE_WIDTH + x];
            int low = minimumChannel(color);
            return low >= 126 && low <= 211 && maximumChannel(color) - low <= 13;
        }

        boolean isFaintGray(int x, int y) {
            int color = pixels[y * SAMPLE_WIDTH + x];
            int low = minimumChannel(color);
            return low >= 214 && low <= 250 && maximumChannel(color) - low <= 8;
        }

        boolean isInk(int x, int y) {
            return minimumChannel(pixels[y * SAMPLE_WIDTH + x]) <= 218;
        }

        boolean isDark(int x, int y) {
            return minimumChannel(pixels[y * SAMPLE_WIDTH + x]) < 190;
        }

        boolean rowHasInk(int y, int left, int right, int minimum) {
            for (int x = left; x < right; x++) {
                if (isDark(x, y) && --minimum == 0) return true;
            }
            return false;
        }

        int columnInk(int x, int top, int bottom) {
            int count = 0;
            for (int y = top; y < bottom; y++) if (isDark(x, y)) count++;
            return count;
        }

        boolean hasGrayLine(int y, int left, int right) {
            int gray = 0;
            for (int x = left; x < right; x++) if (isFaintGray(x, y)) gray++;
            return gray * 10 >= (right - left) * 9;
        }

        private static int minimumChannel(int color) {
            return Math.min(color & 255, Math.min((color >>> 8) & 255, (color >>> 16) & 255));
        }

        private static int maximumChannel(int color) {
            return Math.max(color & 255, Math.max((color >>> 8) & 255, (color >>> 16) & 255));
        }
    }
}
