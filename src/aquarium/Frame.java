package aquarium;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Everything on the terminal's screen. Sends only the cells that changed since last time. */
final class Frame {
    static final int DEFAULT = -1, PALETTE = 1 << 24; // a colour is one of these, or plain RGB
    static final int BOLD = 1, DIM = 2, ITALIC = 4, UNDERLINE = 8, INVERSE = 16, STRIKE = 32;

    /** The older Terminal app on a Mac shows garbage when sent full colour. */
    private static final boolean FULL_COLOUR = !"Apple_Terminal".equals(System.getenv("TERM_PROGRAM")) || System.getenv("COLORTERM") != null;

    final int cols, rows;
    final int[] ch, fg, bg, at;
    private final int[] ch0, fg0, bg0, at0;

    Frame(int cols, int rows) {
        this.cols = cols; this.rows = rows;
        int n = cols * rows;
        ch = new int[n]; fg = new int[n]; bg = new int[n]; at = new int[n];
        ch0 = new int[n]; fg0 = new int[n]; bg0 = new int[n]; at0 = new int[n];
        Arrays.fill(ch0, -1);
    }

    void put(int x, int y, int c, int f, int b, int a) {
        int i = y * cols + x;
        ch[i] = c; fg[i] = f; bg[i] = b; at[i] = a;
    }

    byte[] changes() {
        StringBuilder s = new StringBuilder(1 << 14);
        int f = -2, b = -2, a = -1, next = -1;
        for (int i = 0; i < ch.length; i++) {
            if (ch[i] == ch0[i] && fg[i] == fg0[i] && bg[i] == bg0[i] && at[i] == at0[i]) continue;
            ch0[i] = ch[i]; fg0[i] = fg[i]; bg0[i] = bg[i]; at0[i] = at[i];
            if (ch[i] == 0) continue; // the right half of a wide character
            if (next != i || i % cols == 0) s.append("\033[").append(i / cols + 1).append(';').append(i % cols + 1).append('H');
            if (at[i] != a) {
                a = at[i]; f = b = -2;
                s.append("\033[0");
                for (int k = 0; k < 6; k++) if ((a >> k & 1) != 0) s.append(';').append("123479".charAt(k));
                s.append('m');
            }
            if (fg[i] != f) color(s, f = fg[i], 38);
            if (bg[i] != b) color(s, b = bg[i], 48);
            s.appendCodePoint(ch[i]);
            next = i + (i + 1 < ch.length && ch[i + 1] == 0 && (i + 1) % cols != 0 ? 2 : 1);
        }
        return s.append(s.isEmpty() ? "" : "\033[0m").toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void color(StringBuilder s, int c, int kind) {
        s.append("\033[");
        if (c == DEFAULT) s.append(kind + 1);
        else if (c >= PALETTE) {
            int n = c - PALETTE; // the first 16 follow the terminal's own theme
            if (n < 8) s.append(kind - 8 + n); else if (n < 16) s.append(kind + 52 + n - 8); else s.append(kind).append(";5;").append(n);
        } else if (!FULL_COLOUR) s.append(kind).append(";5;").append(16 + 36 * step(c >> 16 & 255) + 6 * step(c >> 8 & 255) + step(c & 255));
        else s.append(kind).append(";2;").append(c >> 16 & 255).append(';').append(c >> 8 & 255).append(';').append(c & 255);
        s.append('m');
    }

    private static int step(int v) { return v < 48 ? 0 : v < 115 ? 1 : (v - 35) / 40; }

    private static final int[] THEME = {0x1E1E1E, 0xE05561, 0x8CC265, 0xD18F52, 0x4AA5F0, 0xC162DE, 0x42B3C2, 0xD7DAE0, 0x6B7280, 0xFF616E, 0xA5E075, 0xF0A45D, 0x4DC4FF, 0xDE73FF, 0x4CD1E0, 0xFFFFFF};

    private static int rgb(int c, int fallback) {
        if (c == DEFAULT) return fallback;
        if (c < PALETTE) return c;
        int n = c - PALETTE;
        if (n < 16) return THEME[n];
        if (n >= 232) return (8 + (n - 232) * 10) * 0x10101;
        n -= 16;
        int r = n / 36, g = n / 6 % 6, b = n % 6;
        return (r == 0 ? 0 : 55 + r * 40) << 16 | (g == 0 ? 0 : 55 + g * 40) << 8 | (b == 0 ? 0 : 55 + b * 40);
    }

    BufferedImage image(int cx, int cy) {
        BufferedImage im = new BufferedImage(cols * 8, rows * 16, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        Font plain = new Font("Consolas", Font.PLAIN, 14), bold = plain.deriveFont(Font.BOLD);
        for (int i = 0; i < ch.length; i++) {
            int x = i % cols * 8, y = i / cols * 16, f = rgb(fg[i], 0xD7DAE0), b = rgb(bg[i], 0x1E1F22);
            if ((at[i] & INVERSE) != 0 || cy * cols + cx == i && cx >= 0) { int t = f; f = b; b = t; }
            g.setColor(new Color(b)); g.fillRect(x, y, 8, 16);
            g.setColor(new Color(f));
            if (ch[i] == 0x2580) g.fillRect(x, y, 8, 8);
            else if (ch[i] == 0x2588) g.fillRect(x, y, 8, 16);
            else if (ch[i] > ' ') { g.setFont((at[i] & BOLD) != 0 ? bold : plain); g.drawString(Character.toString(ch[i]), x, y + 12); }
        }
        g.dispose();
        return im;
    }
}
