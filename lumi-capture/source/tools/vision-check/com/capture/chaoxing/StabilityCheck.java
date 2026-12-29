package com.capture.chaoxing;

import android.graphics.Bitmap;
import android.graphics.Rect;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

public final class StabilityCheck {
    private static final int WIDTH = 1080;
    private static final int HEIGHT = 2376;
    private static final Rect WINDOW = new Rect(0, 0, WIDTH, HEIGHT);

    public static void main(String[] args) {
        ScreenStability.Snapshot blank = frame(-1, false, false, false);
        verify(blank.similarTo(frame(-1, true, false, false)), "header and footer changes ignored");
        verify(blank.similarTo(frame(-1, false, true, false)), "low-contrast pixel noise ignored");
        verify(!blank.similarTo(frame(-1, false, false, true)), "new question content detected");
        verify(!blank.similarTo(frame(0, false, false, false)), "small spinner appearing detected");
        verify(frame(0, false, false, false).similarTo(frame(0, false, false, false)), "stationary spinner is visually stable");
        for (int angle = 0; angle < 360; angle += 15) {
            verify(!frame(angle, false, false, false).similarTo(frame(angle + 15, false, false, false)),
                    "localized spinner motion from " + angle + " degrees");
        }
    }

    private static ScreenStability.Snapshot frame(int spin, boolean controls, boolean noise, boolean content) {
        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, WIDTH, HEIGHT);
        if (controls) {
            graphics.setColor(Color.BLACK);
            graphics.fillRect(0, 0, WIDTH, 405);
            graphics.fillRect(0, 2180, WIDTH, HEIGHT - 2180);
        }
        if (noise) {
            graphics.setColor(new Color(244, 245, 246));
            graphics.fillRect(40, 900, 450, 350);
        }
        if (content) {
            graphics.setColor(Color.BLACK);
            graphics.fillRect(40, 900, 35, 15);
        }
        if (spin >= 0) {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setColor(new Color(157, 157, 157));
            graphics.setStroke(new BasicStroke(6));
            graphics.drawArc(511, 1227, 55, 55, spin, 270);
        }
        graphics.dispose();
        return ScreenStability.inspect(new Bitmap(image), WINDOW);
    }

    private static void verify(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        System.out.println("PASS " + label);
    }
}
