package aquarium;

import java.io.*;

/** The terminal's size on Mac and Linux, reported by a small helper process because Java can't ask directly. */
final class Terminal {
    volatile int cols, rows;
    private final Process helper;

    Terminal() throws IOException {
        long me = ProcessHandle.current().pid();
        helper = new ProcessBuilder("sh", "-c", "while kill -0 " + me + " 2>/dev/null; do stty size </dev/tty || exit; sleep 0.2; done")
                .redirectInput(ProcessBuilder.Redirect.INHERIT).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        Runtime.getRuntime().addShutdownHook(new Thread(helper::destroyForcibly));
        Thread t = new Thread(this::listen, "terminal-size");
        t.setDaemon(true);
        t.start();
    }

    void ready() throws InterruptedException {
        for (int i = 0; i < 500 && cols == 0 && helper.isAlive(); i++) Thread.sleep(10);
        if (cols == 0) { rows = 28; cols = 100; }
    }

    private void listen() {
        try (BufferedReader in = helper.inputReader()) {
            for (String line; (line = in.readLine()) != null; ) {
                String[] p = line.trim().split(" ");
                if (p.length != 2 || !p[0].matches("\\d+") || !p[1].matches("\\d+")) continue;
                int r = Integer.parseInt(p[0]), c = Integer.parseInt(p[1]);
                if (r > 0 && c > 0) { rows = r; cols = c; }
            }
        } catch (IOException ignored) { }
    }
}
