package com.capture.chaoxing;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayDeque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PageUi {
    static final String TARGET = "com.chaoxing.mobile";
    private static final Pattern COUNTER = Pattern.compile("(?<![0-9])([0-9]{1,5})[\\s]*[/／][\\s]*([0-9]{1,5})(?![0-9])");

    final boolean target;
    final boolean appWindow;
    final String packageName;
    final int windowId;
    final Rect bounds;
    int question;
    int total;
    boolean title;
    Rect nextButton;
    boolean nextDisabled;
    private boolean counterConflict;

    private PageUi(String packageName, boolean appWindow, int windowId, Rect bounds) {
        target = TARGET.equals(packageName);
        this.packageName = packageName;
        this.appWindow = appWindow;
        this.windowId = windowId;
        this.bounds = bounds;
    }

    static PageUi read(AccessibilityService service) {
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        List<AccessibilityWindowInfo> windows = service.getWindows();
        if (root == null || packageIs(root, service.getPackageName())) {
            // An overlay button can be the active accessibility window during its touch callback.
            if (root != null) root.recycle();
            root = null;
            for (AccessibilityWindowInfo window : windows) {
                if (window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && window.isFocused()) {
                    root = window.getRoot();
                    break;
                }
            }
        }
        if (root == null) {
            for (AccessibilityWindowInfo window : windows) window.recycle();
            return new PageUi("", false, -1, new Rect());
        }
        CharSequence packageValue = root.getPackageName();
        String packageName = packageValue == null ? "" : packageValue.toString();
        Rect bounds = new Rect();
        root.getBoundsInScreen(bounds);
        int windowId = root.getWindowId();
        boolean ordinaryWindow = false;
        for (AccessibilityWindowInfo window : windows) {
            if (window.getId() == windowId) {
                window.getBoundsInScreen(bounds);
                ordinaryWindow = window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION
                        && window.getDisplayId() == Display.DEFAULT_DISPLAY;
            }
            window.recycle();
        }
        PageUi page = new PageUi(packageName, ordinaryWindow && !bounds.isEmpty() && !packageName.isEmpty()
                && !service.getPackageName().equals(packageName), windowId, bounds);
        if (!page.target) {
            root.recycle();
            return page;
        }
        ArrayDeque<AccessibilityNodeInfo> pending = new ArrayDeque<>();
        pending.add(root);
        Rect area = new Rect();
        int visited = 0;
        while (!pending.isEmpty() && visited++ < 500) {
            AccessibilityNodeInfo node = pending.removeFirst();
            if (node.isVisibleToUser()) {
                node.getBoundsInScreen(area);
                page.inspect(node.getText(), area, node.isEnabled());
                page.inspect(node.getContentDescription(), area, node.isEnabled());
            }
            for (int index = 0; index < node.getChildCount() && pending.size() < 500; index++) {
                AccessibilityNodeInfo child = node.getChild(index);
                if (child != null) pending.addLast(child);
            }
            node.recycle();
        }
        for (AccessibilityNodeInfo node : pending) node.recycle();
        return page;
    }

    private static boolean packageIs(AccessibilityNodeInfo node, String name) {
        return node != null && node.getPackageName() != null && name.contentEquals(node.getPackageName());
    }

    boolean canStart() {
        return target && !bounds.isEmpty() && (title || nextButton != null || nextDisabled);
    }

    boolean matches(PageUi other) {
        return other != null && target && other.target && windowId == other.windowId && bounds.equals(other.bounds);
    }

    boolean matchesAppWindow(PageUi other) {
        return other != null && appWindow && other.appWindow && windowId == other.windowId
                && packageName.equals(other.packageName) && bounds.equals(other.bounds);
    }

    private void inspect(CharSequence value, Rect area, boolean enabled) {
        if (value == null || area.isEmpty() || bounds.height() <= 0) return;
        String label = value.toString().trim();
        float y = (area.exactCenterY() - bounds.top) / bounds.height();
        if (y < 0.30f) {
            if (label.equals("考试详情") || label.equals("自测详情") || label.equals("测验详情")) title = true;
            if (y >= 0.06f && y < 0.18f && !counterConflict) {
                int[] counter = counter(label);
                if (counter != null) {
                    if (question != 0 && (question != counter[0] || total != counter[1])) {
                        counterConflict = true;
                        question = 0;
                        total = 0;
                    } else {
                        question = counter[0];
                        total = counter[1];
                    }
                }
            }
        }
        if (y > 0.72f && label.equals("下一题")) {
            if (!enabled) {
                nextDisabled = true;
                return;
            }
            Rect candidate = new Rect(area);
            if (candidate.intersect(bounds) && (nextButton == null
                    || candidate.width() * candidate.height() > nextButton.width() * nextButton.height())) {
                nextButton = candidate;
            }
        }
    }

    static int[] counter(String label) {
        Matcher match = COUNTER.matcher(label.trim());
        if (!match.matches()) return null;
        int question = Integer.parseInt(match.group(1));
        int total = Integer.parseInt(match.group(2));
        return question >= 1 && question <= total ? new int[]{question, total} : null;
    }
}
