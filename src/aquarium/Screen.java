package aquarium;

import java.util.*;
import java.util.function.Consumer;

/** What the shell has drawn: understands the control codes that programs send to a terminal. */
final class Screen {
    private static final int HISTORY = 5000;

    record Line(int[] ch, int[] fg, int[] bg, int[] at) {
        Line(int n) { this(new int[n], new int[n], new int[n], new int[n]); clear(0, n, Frame.DEFAULT); }
        void clear(int from, int to, int back) {
            for (int i = Math.max(0, from); i < Math.min(to, ch.length); i++) { ch[i] = ' '; fg[i] = Frame.DEFAULT; bg[i] = back; at[i] = 0; }
        }
        Line fit(int n) {
            if (n <= ch.length) return this; // keep what no longer fits, for when there is room again
            Line l = new Line(n);
            int m = Math.min(n, ch.length);
            System.arraycopy(ch, 0, l.ch, 0, m); System.arraycopy(fg, 0, l.fg, 0, m); System.arraycopy(bg, 0, l.bg, 0, m); System.arraycopy(at, 0, l.at, 0, m);
            return l;
        }
    }

    int cols, rows, cx, cy;
    boolean cursor = true;
    boolean arrows, paste; // the shell wants other codes for arrow keys, and pasted text marked
    final List<Line> history = new ArrayList<>();
    private List<Line> lines = new ArrayList<>(), behind; // behind: the normal screen while a full-screen program runs
    private int top, bottom, fg = Frame.DEFAULT, bg = Frame.DEFAULT, at, mx, my, last = ' ';
    private int[] saved = {0, 0, Frame.DEFAULT, Frame.DEFAULT, 0};
    private boolean wrap, autowrap = true, insert;
    private final boolean[] boxes = new boolean[2]; // whether each of the two character sets draws lines
    private int set;
    private final Consumer<String> reply;

    Screen(int cols, int rows, Consumer<String> reply) {
        this.reply = reply; this.cols = cols; this.rows = rows; bottom = rows - 1;
        for (int i = 0; i < rows; i++) lines.add(new Line(cols));
    }

    Line line(int n) { return n < history.size() ? history.get(n) : lines.get(n - history.size()); }

    boolean fullScreen() { return behind != null; }

    void resize(int c, int r) {
        while (rows > r) {
            if (cy < rows - 1) lines.remove(rows - 1); else { Line l = lines.remove(0); if (behind == null) remember(l); cy--; }
            rows--;
        }
        while (rows < r) { lines.add(new Line(c)); rows++; }
        lines.replaceAll(l -> l.fit(c));
        if (behind != null) { while (behind.size() > r) behind.remove(behind.size() - 1); while (behind.size() < r) behind.add(new Line(c)); behind.replaceAll(l -> l.fit(c)); }
        cols = c; top = 0; bottom = r - 1; wrap = false;
        cx = Math.min(cx, c - 1); cy = Math.max(0, Math.min(cy, r - 1));
    }

    private void remember(Line l) { history.add(l); if (history.size() > HISTORY) history.subList(0, HISTORY / 10).clear(); }

    private int state; // 0 text, 1 after escape, 2 inside [ codes, 3 inside a title or other string, 4 skip one, 5 and 6 choose a character set
    private final StringBuilder args = new StringBuilder();
    private char high;

    void feed(char[] b, int n) { for (int i = 0; i < n; i++) feed(b[i]); }

    private void feed(char c) {
        if (state == 3) { // ends with BEL or ESC \
            if (c == 7) state = 0; else if (c == 27) state = 4;
            return;
        }
        if (c == 27) { state = 1; return; }
        switch (state) {
            case 0 -> { if (c < 32 || c == 127) control(c); else print(c); }
            case 1 -> escape(c);
            case 2 -> {
                if (c >= '@' && c <= '~') { state = 0; code(c); }
                else if (c < 32) control(c);
                else args.append(c);
            }
            case 5, 6 -> { boxes[state - 5] = c == '0'; state = 0; }
            default -> state = 0;
        }
    }

    private void control(char c) {
        switch (c) {
            case '\r' -> { cx = 0; wrap = false; }
            case '\n', 11, 12 -> down();
            case '\b' -> { cx = Math.max(0, cx - 1); wrap = false; }
            case 14, 15 -> set = 15 - c;
            case '\t' -> cx = Math.min(cols - 1, (cx / 8 + 1) * 8);
            default -> { }
        }
    }

    private void escape(char c) {
        state = 0;
        switch (c) {
            case '[' -> { args.setLength(0); state = 2; }
            case ']', 'P', '_', '^', 'X' -> state = 3;
            case '(', ')' -> state = c == '(' ? 5 : 6;
            case '*', '+', '#', '%', ' ' -> state = 4;
            case '7' -> save();
            case '8' -> load();
            case 'D' -> down();
            case 'E' -> { cx = 0; down(); }
            case 'M' -> { if (cy == top) scroll(top, -1); else cy = Math.max(0, cy - 1); wrap = false; }
            case 'c' -> { fg = bg = Frame.DEFAULT; at = 0; arrows = paste = insert = boxes[0] = boxes[1] = false; autowrap = cursor = true; set = 0; mode(1049, false); erase(2); move(0, 0); }
            default -> { }
        }
    }

    private void print(char c) {
        if (Character.isHighSurrogate(c)) { high = c; return; }
        int p = Character.isLowSurrogate(c) ? Character.toCodePoint(high, c) : c;
        if (boxes[set] && c >= '`' && c <= '~') p = "\u25C6\u2592\u2409\u240C\u240D\u240A\u00B0\u00B1\u2424\u240B\u2518\u2510\u250C\u2514\u253C\u23BA\u23BB\u2500\u23BC\u23BD\u251C\u2524\u2534\u252C\u2502\u2264\u2265\u03C0\u2260\u00A3\u00B7".charAt(c - '`');
        int w = width(p);
        if (w == 0) return;
        if (cx + w > cols && !autowrap) cx = Math.max(0, cols - w);
        else if (wrap && autowrap || cx + w > cols) { cx = 0; down(); }
        Line l = lines.get(cy);
        if (insert) shift(l, -w);
        if (l.ch[cx] == 0 && cx > 0) l.ch[cx - 1] = ' ';                      // overwriting half of a wide character
        if (cx + w < cols && l.ch[cx + w] == 0) l.ch[cx + w] = ' ';
        for (int i = 0; i < w && cx + i < cols; i++) { l.ch[cx + i] = i == 0 ? p : 0; l.fg[cx + i] = fg; l.bg[cx + i] = bg; l.at[cx + i] = at; }
        last = p;
        cx += w;
        wrap = cx >= cols;
        if (wrap) cx = cols - 1;
    }

    static int width(int p) {
        if (p < 0x300) return 1;
        int type = Character.getType(p);
        if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.FORMAT) return 0;
        return p >= 0x1100 && p <= 0x115F || p >= 0x2E80 && p <= 0xA4CF || p >= 0xAC00 && p <= 0xD7A3 || p >= 0xF900 && p <= 0xFAFF
                || p >= 0xFE30 && p <= 0xFE6F || p >= 0xFF00 && p <= 0xFF60 || p >= 0xFFE0 && p <= 0xFFE6 || p >= 0x1F300 && p <= 0x1FAFF || p >= 0x20000 ? 2 : 1;
    }

    private void down() {
        wrap = false;
        if (cy == bottom) scroll(top, 1); else if (cy < rows - 1) cy++;
    }

    private void scroll(int from, int n) {
        for (int i = 0; i < Math.min(Math.abs(n), rows); i++)
            if (n > 0) { Line l = lines.remove(from); if (from == 0 && behind == null) remember(l); lines.add(bottom, blank()); }
            else { lines.remove(bottom); lines.add(from, blank()); }
    }

    private Line blank() { Line l = new Line(cols); l.clear(0, cols, bg); return l; }
    private void move(int x, int y) { cx = Math.max(0, Math.min(cols - 1, x)); cy = Math.max(0, Math.min(rows - 1, y)); wrap = false; }

    private void erase(int kind) {
        if (kind == 3) { history.clear(); return; }
        for (int y = kind == 0 ? cy : 0; y <= (kind == 1 ? cy : rows - 1); y++)
            lines.get(y).clear(y == cy && kind == 0 ? cx : 0, y == cy && kind == 1 ? cx + 1 : Integer.MAX_VALUE, bg);
    }

    private void code(char c) {
        String s = args.toString();
        char mark = s.isEmpty() || s.charAt(0) < '<' || s.charAt(0) > '?' ? 0 : s.charAt(0);
        if (mark != 0) s = s.substring(1);
        if (!s.isEmpty() && s.charAt(s.length() - 1) < '0') { return; } // rarely used codes with an extra character
        String[] parts = s.split("[;:]", -1);
        int[] p = new int[parts.length];
        for (int i = 0; i < p.length; i++) try { p[i] = parts[i].isEmpty() ? 0 : Integer.parseInt(parts[i]); } catch (NumberFormatException e) { return; }
        int n = Math.max(1, p[0]);
        if (mark == '?') { if (c == 'h' || c == 'l') for (int m : p) mode(m, c == 'h'); return; }
        if (mark != 0) return;
        Line l = lines.get(cy);
        switch (c) {
            case 'A' -> move(cx, cy - n);
            case 'B', 'e' -> move(cx, cy + n);
            case 'C', 'a' -> move(cx + n, cy);
            case 'D' -> move(cx - n, cy);
            case 'E' -> move(0, cy + n);
            case 'F' -> move(0, cy - n);
            case 'G', '`' -> move(n - 1, cy);
            case 'd' -> move(cx, n - 1);
            case 'H', 'f' -> move((p.length > 1 ? Math.max(1, p[1]) : 1) - 1, n - 1);
            case 'J' -> erase(p[0]);
            case 'K' -> l.clear(p[0] == 0 ? cx : 0, p[0] == 1 ? cx + 1 : Integer.MAX_VALUE, bg);
            case 'X' -> l.clear(cx, cx + n, bg);
            case 'P', '@' -> shift(l, c == 'P' ? n : -n);
            case 'L' -> { if (cy >= top && cy <= bottom) insert(-n); }
            case 'M' -> { if (cy >= top && cy <= bottom) insert(n); }
            case 'S' -> scroll(top, n);
            case 'T' -> scroll(top, -n);
            case 'b' -> { for (int i = 0; i < Math.min(n, cols * rows); i++) for (char q : Character.toChars(last)) print(q); }
            case 'r' -> { int b = p.length > 1 && p[1] > 0 ? Math.min(p[1], rows) : rows; if (n < b) { top = n - 1; bottom = b - 1; } move(0, 0); }
            case 's' -> save();
            case 'u' -> load();
            case 'Z' -> move((cx + 7) / 8 * 8 - 8 * n, cy);
            case 'h', 'l' -> { if (p[0] == 4) insert = c == 'h'; }
            case 'm' -> style(p);
            case 'n' -> { if (p[0] == 6) reply.accept("\033[" + (cy + 1) + ";" + (cx + 1) + "R"); else if (p[0] == 5) reply.accept("\033[0n"); }
            case 'c' -> reply.accept("\033[?61;6;22c");
            default -> { }
        }
    }

    private void insert(int n) { int keep = top; top = cy; scrollInside(n); top = keep; cx = 0; wrap = false; }

    private void scrollInside(int n) { // like scroll, but lines never go into the history
        for (int i = 0; i < Math.min(Math.abs(n), rows); i++) { lines.remove(n > 0 ? top : bottom); lines.add(n > 0 ? bottom : top, blank()); }
    }

    private void shift(Line l, int n) {
        int m = Math.min(Math.abs(n), cols - cx), len = cols - cx - m;
        for (int[] a : new int[][]{l.ch, l.fg, l.bg, l.at}) System.arraycopy(a, n > 0 ? cx + m : cx, a, n > 0 ? cx : cx + m, len);
        if (n > 0) l.clear(cols - m, Integer.MAX_VALUE, bg); else l.clear(cx, cx + m, bg);
    }

    private void mode(int m, boolean on) {
        if (m == 25) cursor = on;
        else if (m == 1) arrows = on;
        else if (m == 7) autowrap = on;
        else if (m == 2004) paste = on;
        else if (m == 1048) { if (on) save(); else load(); }
        else if (m == 1049 || m == 1047 || m == 47) {
            if (on == (behind != null)) return;
            if (on) { behind = lines; mx = cx; my = cy; lines = new ArrayList<>(); for (int i = 0; i < rows; i++) lines.add(new Line(cols)); }
            else { lines = behind; behind = null; move(mx, my); }
            top = 0; bottom = rows - 1;
        }
    }

    private void save() { saved = new int[]{cx, cy, fg, bg, at}; }
    private void load() { move(saved[0], saved[1]); fg = saved[2]; bg = saved[3]; at = saved[4]; }

    private void style(int[] p) {
        for (int i = 0; i < p.length; i++) {
            int v = p[i];
            if (v == 0) { fg = bg = Frame.DEFAULT; at = 0; }
            else if (v <= 5) at |= new int[]{Frame.BOLD, Frame.DIM, Frame.ITALIC, Frame.UNDERLINE, 0}[v - 1];
            else if (v == 7) at |= Frame.INVERSE;
            else if (v == 9) at |= Frame.STRIKE;
            else if (v == 22) at &= ~(Frame.BOLD | Frame.DIM);
            else if (v == 23) at &= ~Frame.ITALIC;
            else if (v == 24) at &= ~Frame.UNDERLINE;
            else if (v == 27) at &= ~Frame.INVERSE;
            else if (v == 29) at &= ~Frame.STRIKE;
            else if (v >= 30 && v < 38) fg = Frame.PALETTE + v - 30;
            else if (v >= 40 && v < 48) bg = Frame.PALETTE + v - 40;
            else if (v >= 90 && v < 98) fg = Frame.PALETTE + v - 82;
            else if (v >= 100 && v < 108) bg = Frame.PALETTE + v - 92;
            else if (v == 39) fg = Frame.DEFAULT;
            else if (v == 49) bg = Frame.DEFAULT;
            else if ((v == 38 || v == 48) && i + 1 < p.length) {
                int c = Frame.DEFAULT;
                if (p[i + 1] == 5 && i + 2 < p.length) { c = Frame.PALETTE + (p[i + 2] & 255); i += 2; }
                else if (p[i + 1] == 2 && i + 4 < p.length) { c = (p[i + 2] & 255) << 16 | (p[i + 3] & 255) << 8 | p[i + 4] & 255; i += 4; }
                if (v == 38) fg = c; else bg = c;
            }
        }
    }

    String text(int x1, int y1, int x2, int y2) {
        StringBuilder s = new StringBuilder();
        for (int y = y1; y <= y2 && y < history.size() + rows; y++) {
            Line l = line(y);
            StringBuilder t = new StringBuilder();
            for (int x = y == y1 ? x1 : 0; x <= (y == y2 ? x2 : cols - 1) && x < l.ch.length; x++) if (l.ch[x] != 0) t.appendCodePoint(l.ch[x]);
            s.append(t.toString().stripTrailing());
            if (y < y2) s.append(System.lineSeparator());
        }
        return s.toString();
    }
}
