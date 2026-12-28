package aquarium;

/** A grid of square pixels, two per terminal cell, with text on top. */
final class Canvas {
    final int w, h;
    final int[] px;
    private final char[] text;
    private final int[] ink;

    Canvas(int cols, int rows) {
        w = cols; h = rows * 2;
        px = new int[w * h];
        text = new char[cols * rows];
        ink = new int[cols * rows];
    }

    void clearText() { java.util.Arrays.fill(text, '\0'); }

    void set(int x, int y, int rgb) { if (x >= 0 && y >= 0 && x < w && y < h) px[y * w + x] = rgb; }

    void blend(int x, int y, int rgb, double a) { if (x >= 0 && y >= 0 && x < w && y < h) px[y * w + x] = mix(px[y * w + x], rgb, a); }

    void print(int col, int row, String s, int rgb) {
        if (row < 0 || row >= h / 2) return;
        for (int i = 0; i < s.length(); i++) {
            int c = col + i;
            if (c >= 0 && c < w) { text[row * w + c] = s.charAt(i); ink[row * w + c] = rgb; }
        }
    }

    static int mix(int a, int b, double t) {
        t = Math.max(0, Math.min(1, t));
        int r = (int) ((a >> 16 & 255) * (1 - t) + (b >> 16 & 255) * t);
        int g = (int) ((a >> 8 & 255) * (1 - t) + (b >> 8 & 255) * t);
        int u = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return r << 16 | g << 8 | u;
    }

    void to(Frame f) {
        for (int i = 0; i < text.length; i++) {
            int x = i % w, y = i / w, top = px[y * 2 * w + x] & 0xFCFCFC, low = px[(y * 2 + 1) * w + x] & 0xFCFCFC;
            if (text[i] == 0) f.put(x, y, 0x2580, top, low, 0); else f.put(x, y, text[i], ink[i], mix(top, low, .5) & 0xFCFCFC, 0);
        }
    }
}
