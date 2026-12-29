package aquarium;

import java.awt.Toolkit;
import java.awt.datatransfer.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** On Mac and Linux this uses the system's own small tools, because Java would open a window icon or fail without a desktop. */
final class Clipboard {
    private static final String[][] COPY = {{"pbcopy"}, {"wl-copy"}, {"xclip", "-selection", "clipboard"}, {"xsel", "-ib"}};
    private static final String[][] PASTE = {{"pbpaste"}, {"wl-paste", "-n"}, {"xclip", "-selection", "clipboard", "-o"}, {"xsel", "-ob"}};

    static boolean set(String s) {
        if (Console.WINDOWS) { Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(s), null); return true; }
        for (String[] tool : COPY) try {
            Process p = start(tool).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            try (var in = p.getOutputStream()) { in.write(s.getBytes(StandardCharsets.UTF_8)); }
            if (p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0) return true;
        } catch (Exception ignored) { }
        return false;
    }

    static String get() throws Exception {
        if (Console.WINDOWS) return (String) Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
        for (String[] tool : PASTE) try {
            Process p = start(tool).start();
            String s = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (p.waitFor() == 0) return s;
        } catch (Exception ignored) { }
        return "";
    }

    private static ProcessBuilder start(String... tool) {
        ProcessBuilder b = new ProcessBuilder(tool).redirectError(ProcessBuilder.Redirect.DISCARD);
        b.environment().putIfAbsent("LC_CTYPE", "UTF-8"); // otherwise a Mac mangles accents
        return b;
    }
}
