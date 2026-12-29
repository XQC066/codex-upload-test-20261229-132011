package android.graphics;

public final class Rect {
    public int left, top, right, bottom;

    public Rect(Rect rect) { this(rect.left, rect.top, rect.right, rect.bottom); }

    public Rect(int left, int top, int right, int bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    public int width() { return right - left; }
    public int height() { return bottom - top; }

    public boolean intersect(int left, int top, int right, int bottom) {
        this.left = Math.max(this.left, left);
        this.top = Math.max(this.top, top);
        this.right = Math.min(this.right, right);
        this.bottom = Math.min(this.bottom, bottom);
        return width() > 0 && height() > 0;
    }
}
