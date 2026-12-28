package aquarium;

import javax.imageio.ImageIO;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;

public final class Main {
    public static void main(String[] args) throws Exception {
        List<String> a = new ArrayList<>(List.of(args));
        String size = option(a, "--size"), frames = option(a, "--frames"), secs = option(a, "--seconds"), shell = option(a, "--shell");
        String demo = a.remove("--demo") ? "leak" : a.remove("--demo-healthy") ? "healthy" : null;
        boolean full = a.remove("--full");
        a.remove("--side"); // the normal way now
        double limit = secs == null ? Double.MAX_VALUE : Double.parseDouble(secs);
        String wanted = a.isEmpty() ? null : a.get(0);
        if (wanted != null && wanted.startsWith("-")) { System.err.println("Unknown option " + wanted + ". See README.md."); System.exit(2); }

        if (a.remove("list")) {
            var all = Watch.candidates(null);
            System.out.println(all.isEmpty() ? "No running Java apps found." : "Running Java apps:");
            for (var v : all) System.out.println("  " + v.id() + "  " + v.displayName());
            return;
        }
        Console console = Console.WINDOWS ? new Console() : null;
        boolean split = frames == null && size == null && !full;
        if (split && System.getenv("AQUARIUM") != null) {
            System.out.println("You are already next to the tank. It shows your Java app as soon as one runs. Type exit to close it.");
            return;
        }
        if (split && console == null) { System.out.println("The split view only works on Windows for now, so this is just the tank."); Thread.sleep(2500); split = false; }
        if (frames == null && size == null && console != null && !console.exists()) { System.err.println("The aquarium needs a terminal to draw in."); System.exit(1); }

        if (demo != null) {
            Process shop = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx256m", "-cp", System.getProperty("java.class.path"), "LeakyShop", demo, String.valueOf(ProcessHandle.current().pid()))
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            Runtime.getRuntime().addShutdownHook(new Thread(shop::destroyForcibly));
            wanted = String.valueOf(shop.pid());
        }
        Watch watch = new Watch(wanted);
        if (frames != null) record(watch, size != null ? parse(size) : new int[]{120, 36}, Path.of(frames), limit);
        else {
            Supplier<int[]> window;
            if (size != null) { int[] fixed = parse(size); window = () -> fixed; }
            else if (console != null) window = console::size;
            else { Terminal t = new Terminal(); t.ready(); window = () -> new int[]{t.cols, t.rows}; }
            new Window(window, () -> watch.jvm, console, split ? shell != null ? shell : shell() : null).run(limit);
        }
        System.exit(0);
    }

    /** The shell we were started from, so the right side feels like the terminal did before. */
    private static String shell() {
        String kind = "(?i).*[\\\\/](powershell|pwsh|cmd|bash|zsh|fish|nu)(\\.exe)?";
        String near = null;
        var p = ProcessHandle.current().parent();
        while (p.isPresent() && p.get().info().command().orElse("").matches("(?i).*[\\\\/]java(\\.exe)?")) p = p.get().parent(); // an older Java that handed over to this one
        for (int i = 0; i < 2 && p.isPresent(); i++, p = p.get().parent()) { // aquarium.cmd itself runs in a cmd.exe in between
            String c = p.get().info().command().orElse("");
            if (c.matches(kind)) near = c; else break;
            if (!c.toLowerCase().endsWith("cmd.exe")) break;
        }
        if (near == null) near = "powershell.exe";
        String low = near.toLowerCase();
        return "\"" + near + "\"" + (low.contains("powershell") || low.contains("pwsh") ? " -NoLogo" : low.contains("bash") ? " -i" : "");
    }

    private static void record(Watch watch, int[] wh, Path dir, double limit) throws Exception {
        Files.createDirectories(dir);
        Canvas canvas = new Canvas(wh[0], wh[1]);
        Frame frame = new Frame(wh[0], wh[1]);
        Tank tank = new Tank(wh[0], wh[1] * 2);
        long start = System.nanoTime(), last = start;
        for (int n = 0; (last - start) / 1e9 < Math.min(limit, 600); n++) {
            long now = System.nanoTime();
            double dt = Math.min(.2, (now - last) / 1e9);
            last = now;
            Jvm j = watch.jvm;
            if (j == null) tank.wait(canvas, dt); else { tank.update(j, dt); tank.draw(canvas, j); }
            canvas.to(frame);
            ImageIO.write(frame.image(-1, -1), "png", dir.resolve(String.format("%05d.png", n)).toFile());
            Thread.sleep(Math.max(1, 100 - (System.nanoTime() - now) / 1_000_000));
        }
    }

    private static int[] parse(String s) { String[] p = s.split("x"); return new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1])}; }

    private static String option(List<String> a, String key) {
        int i = a.indexOf(key);
        if (i < 0) return null;
        if (i + 1 >= a.size()) { System.err.println(key + " needs a value"); System.exit(2); }
        a.remove(i);
        return a.remove(i);
    }
}
