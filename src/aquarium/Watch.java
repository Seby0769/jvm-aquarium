package aquarium;

import com.sun.tools.attach.VirtualMachineDescriptor;

import java.nio.file.Path;
import java.time.*;
import java.util.*;

/** Finds the app to show, waits for it if it isn't running yet, and finds it again after a restart. */
final class Watch {
    /** Not picked unless asked for by name: these run in the background while you work on your own app. */
    private static final String TOOLS = "((com\\.intellij|org\\.jetbrains|org\\.gradle|org\\.codehaus\\.plexus|org\\.apache\\.maven|org\\.eclipse|jdk\\.jcmd|sun\\.tools)\\.).*"
            + "|.*(org\\.eclipse\\.equinox|language-server|jdt\\.ls|gradle-wrapper|maven-wrapper).*";

    private static final String OURSELVES = "aquarium\\.(Main|Launch).*|.*jvm-aquarium[^\\\\/ ]*\\.jar.*";

    volatile Jvm jvm;
    private final String wanted;
    private final Map<String, Integer> failed = new HashMap<>();

    Watch(String wanted) {
        this.wanted = wanted;
        Thread t = new Thread(this::loop, "app-watch");
        t.setDaemon(true);
        t.start();
    }

    static List<VirtualMachineDescriptor> candidates(String wanted) {
        return Jvm.running().stream().filter(v -> !v.displayName().matches(OURSELVES)).filter(v -> wanted == null ? !v.displayName().isBlank() && !v.displayName().matches(TOOLS)
                : v.id().equals(wanted) || v.displayName().toLowerCase().contains(wanted.toLowerCase())).toList();
    }

    private static Instant started(VirtualMachineDescriptor v) {
        return ProcessHandle.of(Long.parseLong(v.id())).flatMap(p -> p.info().startInstant()).orElse(Instant.EPOCH);
    }

    private void loop() {
        while (true) {
            try {
                Jvm now = jvm;
                if (now != null && now.gone) { 
                    Thread.sleep(2500);
                    jvm = null;
                    Thread t = new Thread(() -> { try { now.close(); } catch (Exception ignored) { } }); // slow when the other side is gone
                    t.setDaemon(true);
                    t.start();
                }
                if (jvm == null) candidates(wanted).stream()
                        .filter(v -> failed.getOrDefault(v.id(), 0) < 4 && started(v).isBefore(Instant.now().minusMillis(1500))) // let it get going first
                        .max(Comparator.comparing(Watch::started)).ifPresent(v -> {
                            try {
                                Jvm found = new Jvm(v.id(), shortName(v.displayName()));
                                ProcessHandle.of(Long.parseLong(v.id())).ifPresentOrElse(p -> p.onExit().thenRun(() -> found.gone = true), () -> found.gone = true);
                                jvm = found;
                            }
                            catch (Exception e) { failed.merge(v.id(), 1, Integer::sum); }
                        });
                Thread.sleep(700);
            } catch (InterruptedException e) { return; }
            catch (RuntimeException e) { /* an app that vanished while we looked: look again */ }
        }
    }

    static String shortName(String s) {
        int jar = s.indexOf(".jar"); // its folder may have spaces in the name
        if (jar > 0 && (jar + 4 == s.length() || s.charAt(jar + 4) == ' ')) return Path.of(s.substring(0, jar + 4)).getFileName().toString();
        s = s.split(" ")[0];
        s = s.substring(Math.max(s.lastIndexOf('.'), s.lastIndexOf('/')) + 1);
        return s.isBlank() ? "Java app" : s;
    }
}
