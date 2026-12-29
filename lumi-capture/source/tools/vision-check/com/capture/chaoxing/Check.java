package com.capture.chaoxing;

import android.graphics.Bitmap;
import android.graphics.Rect;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public final class Check {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("Pass the loading JPG and the loaded JPG for question 353, in that order.");
        }
        BufferedImage original = readFixture(args[0]);
        BufferedImage loadedFixture = readFixture(args[1]);
        verify(PageVision.inspect(new Bitmap(original)).loading(), "supplied LearningTong loading state");
        checkRealPair(original, loadedFixture);

        BufferedImage blank = copy(original);
        Graphics2D erase = blank.createGraphics();
        erase.setColor(Color.WHITE);
        erase.fillRect(500, 1209, 78, 89);
        erase.dispose();
        PageVision.Result blankResult = PageVision.inspect(new Bitmap(blank));
        verify(!blankResult.loading() && !blankResult.hasContent(), "no spinner but blank stem and choices");

        for (int angle = 0; angle < 360; angle += 15) {
            BufferedImage rotated = copy(blank);
            Graphics2D spin = rotated.createGraphics();
            spin.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            spin.setColor(new Color(157, 157, 157));
            spin.setStroke(new BasicStroke(6));
            spin.drawArc(511, 1227, 55, 55, angle, 270);
            spin.dispose();
            verify(PageVision.inspect(new Bitmap(rotated)).loading(), "loading ring at " + angle + " degrees");
        }

        BufferedImage noStem = withContent(blank, false, -1, "Option");
        verify(!PageVision.inspect(new Bitmap(noStem)).hasContent(), "all choices but stem still blank");
        BufferedImage noChoices = withContent(blank, true, 4, "Option");
        verify(!PageVision.inspect(new Bitmap(noChoices)).hasContent(), "stem present but all choices blank");
        for (int omitted = 0; omitted < 4; omitted++) {
            BufferedImage partial = withContent(blank, true, omitted, "Option");
            verify(!PageVision.inspect(new Bitmap(partial)).hasContent(), "visible choice " + (char) ('A' + omitted) + " still blank");
        }

        BufferedImage loaded = withContent(blank, true, -1, "Option");
        PageVision.Result ready = PageVision.inspect(new Bitmap(loaded));
        verify(!ready.loading() && ready.hasContent(), "all synthetic text rendered");
        verify(ready.isStableComparedWith(PageVision.inspect(new Bitmap(copy(loaded)))), "stable repeated frame");

        Graphics2D progress = loaded.createGraphics();
        progress.setColor(Color.WHITE);
        progress.fillRect(295, 261, 230, 80);
        progress.setColor(Color.BLACK);
        progress.setFont(new Font("SansSerif", Font.PLAIN, 45));
        progress.drawString("354/500", 316, 325);
        progress.dispose();
        verify(ready.sameContentAs(PageVision.inspect(new Bitmap(loaded))), "body stable when only progress changes");
        BufferedImage revised = withContent(blank, true, -1, "Another choice");
        verify(!ready.sameContentAs(PageVision.inspect(new Bitmap(revised))), "new body content detected");
    }

    private static BufferedImage readFixture(String path) throws Exception {
        BufferedImage image = ImageIO.read(new File(path));
        if (image == null || image.getWidth() != 1080 || image.getHeight() != 2376) {
            throw new IllegalArgumentException("Expected the original 1080 x 2376 screenshot: " + path);
        }
        return image;
    }

    private static void checkRealPair(BufferedImage original, BufferedImage loaded) {
        Rect[] viewports = {null, new Rect(0, 81, 1080, 2294), new Rect(0, 83, 1080, 2376)};
        int[][] content = {{46, 541, 830, 105}, {45, 794, 95, 95}, {43, 1071, 150, 104},
                {45, 1340, 100, 92}, {60, 1593, 84, 83}};
        for (Rect viewport : viewports) {
            String scope = viewport == null ? "full screen" : "viewport " + viewport.top + ".." + viewport.bottom;
            PageVision.Result loading = PageVision.inspect(new Bitmap(original), viewport);
            verify(loading.loading() && !loading.hasContent(), "real still loading, " + scope);
            PageVision.Result ready = PageVision.inspect(new Bitmap(loaded), viewport);
            verify(!ready.loading() && ready.hasContent(), "real fully loaded, " + scope);
            verify(ready.isStableComparedWith(PageVision.inspect(new Bitmap(copy(loaded)), viewport)),
                    "real identical body stable, " + scope);
            for (int index = 0; index < content.length; index++) {
                BufferedImage missing = copy(loaded);
                int[] rect = content[index];
                Graphics2D painter = missing.createGraphics();
                painter.setColor(Color.WHITE);
                painter.fillRect(rect[0], rect[1], rect[2], rect[3]);
                painter.dispose();
                String part = index == 0 ? "stem" : String.valueOf((char) ('A' + index - 1));
                verify(!PageVision.inspect(new Bitmap(missing), viewport).hasContent(),
                        "real missing " + part + ", " + scope);
            }
        }
    }

    private static BufferedImage copy(BufferedImage input) {
        BufferedImage image = new BufferedImage(input.getWidth(), input.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D painter = image.createGraphics();
        painter.drawImage(input, 0, 0, null);
        painter.dispose();
        return image;
    }

    private static BufferedImage withContent(BufferedImage blank, boolean stem, int omitted, String text) {
        BufferedImage image = copy(blank);
        Graphics2D painter = image.createGraphics();
        painter.setColor(new Color(48, 48, 48));
        painter.setFont(new Font("SansSerif", Font.PLAIN, 40));
        if (stem) painter.drawString("Sample question stem with a formula", 45, 585);
        if (omitted != 4) {
            for (int choice = 0; choice < 4; choice++) {
                if (choice != omitted) painter.drawString(text + " " + (choice + 1), 126, 725 + 205 * choice);
            }
        }
        painter.dispose();
        return image;
    }

    private static void verify(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        System.out.println("PASS " + label);
    }
}
