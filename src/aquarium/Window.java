package aquarium;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.function.Supplier;
import java.util.regex.*;

/** The terminal, split in two: the tank on the left and a working shell on the right, with a divider to drag. */
final class Window {
    private static final int MAX_COLS = 480, MAX_ROWS = 140; // beyond this, drawing gets too slow to be smooth
    private static final int MIN_TANK = 12, MIN_SHELL = 20, FRAME_MS = 55;

    private final Supplier<int[]> size;
    private final Supplier<Jvm> app;
    private final Console console;
    private final String command;
    private final OutputStream out = new FileOutputStream(FileDescriptor.out);
    private final Object lock = new Object();

    private Console.Shell shell;
    private Screen screen;
    private int cols, rows, tankCols;
    private double share;                 // the tank's part of the width, once someone has dragged the divider
    private boolean dragging, dirty, over;
    private int scroll;
    private boolean selecting; private int ax, ay = -1, bx, by; // selected text, from a to b
    private Tank tank;
    private volatile String copied;       // for the terminal itself to put on the clipboard

    /** @param command the shell to run on the right, or null for just the tank */
    Window(Supplier<int[]> size, Supplier<Jvm> app, Console console, String command) {
        this.size = size; this.app = app; this.console = console; this.command = command;
    }

    void run(double limit) throws Exception {
        console.prepare(command != null);
        Runtime.getRuntime().addShutdownHook(new Thread(this::leave));
        // Own screen, no line wrapping, and mouse reports for the divider and scrolling.
        write("\033[?1049h\033[2J\033[?25l\033[?7l" + (command != null ? "\033[?1002h\033[?1006h" : ""));
        Frame frame = null;
        Canvas canvas = null;
        Jvm shown = null;
        long start = System.nanoTime(), last = 0;
        while ((System.nanoTime() - start) / 1e9 < limit) {
            byte[] b;
            boolean full = false;
            synchronized (lock) {
                long wait = FRAME_MS - (System.nanoTime() - last) / 1_000_000;
                if (!dirty && wait > 0) { lock.wait(wait); if (dirty) lock.wait(4); } // gather what belongs together
                if (over) break;
                if (layout()) { full = true; frame = new Frame(cols, rows); }
                if (canvas == null || canvas.w != tankCols || canvas.h != rows * 2) {
                    canvas = new Canvas(tankCols, rows);
                    if (tank == null) tank = new Tank(tankCols, rows * 2); else tank.resize(tankCols, rows * 2);
                    last = 0;
                }
                long now = System.nanoTime();
                if (now - last >= (FRAME_MS - 4) * 1_000_000L) {
                    double dt = last == 0 ? .05 : Math.min(.2, (now - last) / 1e9);
                    last = now;
                    Jvm j = app.get();
                    if (j != shown) { shown = j; tank = new Tank(tankCols, rows * 2); }
                    if (j == null) tank.wait(canvas, dt); else { tank.update(j, dt); tank.draw(canvas, j); }
                }
                canvas.to(frame);
                if (screen != null) drawShell(frame);
                dirty = false;
                b = frame.changes();
                String cursor = screen != null && screen.cursor && scroll == 0 ? "\033[" + (screen.cy + 1) + ";" + (tankCols + 2 + screen.cx) + "H\033[?25h" : "";
                String ask = copied == null ? "" : "\033]52;c;" + Base64.getEncoder().encodeToString(copied.getBytes(StandardCharsets.UTF_8)) + "\007";
                copied = null;
                String modes = screen == null || Console.WINDOWS ? "" : "\033[?1" + (screen.arrows ? "h" : "l") + "\033[?2004" + (screen.paste ? "h" : "l");
                if (b.length > 0 || full || !ask.isEmpty() || !cursor.equals(cursorShown) || !modes.equals(modesShown)) {
                    ByteArrayOutputStream all = new ByteArrayOutputStream(b.length + 64);
                    all.writeBytes("\033[?25l".getBytes());
                    if (full) all.writeBytes("\033[0m\033[2J".getBytes());
                    all.writeBytes(b);
                    if (!modes.equals(modesShown)) all.writeBytes(modes.getBytes());
                    all.writeBytes(ask.getBytes());
                    all.writeBytes(cursor.getBytes());
                    modesShown = modes;
                    cursorShown = cursor;
                    b = all.toByteArray();
                }
            }
            if (b.length > 0) { out.write(b); out.flush(); }
        }
    }
    private String cursorShown = "", modesShown = "";

    private void write(String s) throws IOException { out.write(s.getBytes(StandardCharsets.UTF_8)); out.flush(); }

    private void leave() {
        synchronized (lock) { over = true; lock.notifyAll(); }
        if (shell != null) shell.close();
        try { write((modesShown.isEmpty() ? "" : "\033[?1l\033[?2004l") + "\033[?1006l\033[?1002l\033[0m\033[?7h\033[?25h\033[?1049l"); } catch (IOException ignored) { }
        console.restore();
    }

    private boolean layout() throws IOException {
        int[] wh = size.get();
        int c = Math.max(1, Math.min(MAX_COLS, wh[0])), r = Math.max(1, Math.min(MAX_ROWS, wh[1])), t = c;
        if (command != null) {
            // Characters are twice as tall as wide, so this makes a box slightly taller than wide.
            t = share > 0 ? (int) Math.round(c * share) : Math.min(Math.max(24, (int) (r * 1.75)), (int) (c * .4));
            t = Math.max(Math.min(MIN_TANK, c / 3), Math.min(t, c - 1 - Math.min(MIN_SHELL, c / 2)));
        }
        if (c == cols && r == rows && t == tankCols) return false;
        cols = c; rows = r; tankCols = t;
        if (command != null) {
            int w = c - t - 1;
            if (shell == null) startShell(w, r); else { screen.resize(w, r); shell.resize(w, r); }
            scroll = 0; ay = -1;
        }
        return true;
    }

    private void startShell(int w, int h) throws IOException {
        shell = console.start(command, w, h);
        screen = new Screen(w, h, s -> shell.type(s));
        daemon("shell-output", () -> {
            Reader in = new InputStreamReader(shell.output(), StandardCharsets.UTF_8);
            char[] b = new char[1 << 14];
            for (int n; (n = in.read(b)) > 0; ) synchronized (lock) {
                int before = screen.history.size();
                screen.feed(b, n);
                if (scroll > 0) scroll = Math.min(screen.history.size(), scroll + Math.max(0, screen.history.size() - before)); // stay on the same text
                dirty = true; lock.notifyAll();
            }
        });
        daemon("keys", () -> { for (String s; (s = console.read()) != null; ) keys(s); });
        daemon("shell-exit", () -> { shell.waitFor(); Thread.sleep(150); synchronized (lock) { over = true; lock.notifyAll(); } });
    }

    private interface Task { void run() throws Exception; }
    private static void daemon(String name, Task r) {
        Thread t = new Thread(() -> { try { r.run(); } catch (Exception ignored) { } }, name);
        t.setDaemon(true);
        t.start();
    }

    private static final Pattern MOUSE = Pattern.compile("\033\\[<(\\d+);(\\d+);(\\d+)([Mm])");
    private String partial = "";

    private void keys(String s) {
        s = partial + s;
        int cut = s.lastIndexOf("\033[<");
        partial = cut >= 0 && !MOUSE.matcher(s).find(cut) ? s.substring(cut) : ""; // the rest of a mouse report is still coming
        if (!partial.isEmpty()) s = s.substring(0, cut);
        Matcher m = MOUSE.matcher(s);
        StringBuilder typed = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(typed, "");
            mouse(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) - 1, Integer.parseInt(m.group(3)) - 1, m.group(4).equals("M"));
        }
        m.appendTail(typed);
        String t = typed.toString();
        for (String k : new String[]{"\033[1;4D", "\033[1;4C"}) while (t.contains(k)) { // Alt+Shift+Left and Right
            int i = t.indexOf(k);
            t = t.substring(0, i) + t.substring(i + k.length());
            synchronized (lock) { divide(tankCols + (k.endsWith("C") ? 2 : -2)); }
        }
        if (t.isEmpty()) return;
        synchronized (lock) { if (scroll > 0 || ay >= 0) { scroll = 0; ay = -1; dirty = true; lock.notifyAll(); } }
        shell.type(t);
    }

    private void divide(int x) { share = Math.max(1, x) / (double) cols; dirty = true; lock.notifyAll(); }

    private void mouse(int button, int x, int y, boolean down) {
        String copy = null, typed = "";
        synchronized (lock) {
            boolean move = (button & 32) != 0;
            int key = button & ~(32 | 4 | 8 | 16), sx = Math.max(0, Math.min(screen.cols - 1, x - tankCols - 1)), sy = screen.history.size() - scroll + Math.max(0, Math.min(rows - 1, y));
            if ((key == 64 || key == 65) && screen.fullScreen()) typed = ("\033" + (screen.arrows ? "O" : "[") + (key == 64 ? "A" : "B")).repeat(3);
            else if (key == 64 || key == 65) scroll = Math.max(0, Math.min(screen.history.size(), scroll + (key == 64 ? 3 : -3)));
            else if (dragging) { if (down) divide(x); if (!down) dragging = false; }
            else if (selecting) {
                bx = sx; by = sy;
                if (!down) { selecting = false; if (ax == bx && ay == by) ay = -1; else copy = selection(); }
            } else if (down && !move && key == 0) {
                if (Math.abs(x - tankCols) <= 1) dragging = true;
                else if (x < tankCols) tank.poke(x, y * 2);
                else { selecting = true; ax = bx = sx; ay = by = sy; }
            } else if (down && !move && key == 2 && x > tankCols) daemon("paste", () -> {
                String s = Clipboard.get().replace("\r\n", "\r").replace('\n', '\r');
                shell.type(screen.paste ? "\033[200~" + s.replace("\033", "") + "\033[201~" : s);
            });
            dirty = true; lock.notifyAll();
        }
        shell.type(typed);
        if (copy != null && !copy.isBlank()) { String c = copy; daemon("copy", () -> { if (!Clipboard.set(c)) copied = c; }); }
    }

    private boolean backwards() { return by < ay || by == ay && bx < ax; }
    private String selection() { return backwards() ? screen.text(bx, by, ax, ay) : screen.text(ax, ay, bx, by); }

    private void drawShell(Frame f) {
        int first = screen.history.size() - scroll, left = tankCols + 1, w = screen.cols;
        boolean back = backwards();
        long from = ay < 0 ? 1 : back ? (long) by * w + bx : (long) ay * w + ax, to = ay < 0 ? 0 : back ? (long) ay * w + ax : (long) by * w + bx;
        for (int y = 0; y < rows; y++) {
            Screen.Line l = screen.line(first + y);
            for (int x = 0; x < w; x++) {
                long here = (long) (first + y) * w + x;
                int mark = here >= from && here <= to ? Frame.INVERSE : 0;
                if (x == w - 1 && x + 1 < l.ch().length && l.ch()[x + 1] == 0) f.put(left + x, y, ' ', Frame.DEFAULT, l.bg()[x], mark); // half of a wide character
                else if (x < l.ch().length) f.put(left + x, y, l.ch()[x], l.fg()[x], l.bg()[x], l.at()[x] ^ mark); else f.put(left + x, y, ' ', Frame.DEFAULT, Frame.DEFAULT, mark);
            }
            boolean grip = Math.abs(y - rows / 2) <= 1;
            f.put(tankCols, y, grip || dragging ? '\u2503' : '\u2502', dragging ? 0xFFD34D : grip ? 0xB9D4E6 : 0x3D4B5C, Frame.DEFAULT, 0);
        }
        if (scroll > 0) {
            String s = " " + scroll + " lines up ";
            for (int i = 0; i < s.length() && i < w; i++) f.put(cols - Math.min(w, s.length()) + i, 0, s.charAt(i), 0x0B1B2B, 0xFFD34D, 0);
        }
    }
}
