package aquarium;

import java.io.File;
import java.util.*;

/**
 * Where the downloaded file starts. Compiled for Java 8, because the "java" on many computers is an old one:
 * then this finds a newer JDK on the same computer and hands over to it.
 */
public final class Launch {
    private static final int NEEDED = 22;

    public static void main(String[] args) throws Exception {
        String mine = System.getProperty("java.specification.version");
        boolean attach = Launch.class.getClassLoader().getResource("com/sun/tools/attach/VirtualMachine.class") != null; // a JRE lacks it
        if (!mine.startsWith("1.") && Integer.parseInt(mine) >= NEEDED && attach) {
            Class.forName("aquarium.Main").getMethod("main", String[].class).invoke(null, (Object) args);
            return;
        }
        File java = find();
        if (java == null) {
            System.err.println("JVM Aquarium needs a JDK, version " + NEEDED + " or newer. This is Java " + mine + ", and no newer JDK was found.");
            System.err.println("Get one from https://adoptium.net or set JAVA_HOME to one. Your own app can stay on its older Java.");
            System.exit(1);
        }
        String jar = new File(Launch.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath();
        List<String> command = new ArrayList<String>(Arrays.asList(java.getPath(), "--enable-native-access=ALL-UNNAMED", "-cp", jar, "aquarium.Main"));
        command.addAll(Arrays.asList(args));
        System.exit(new ProcessBuilder(command).inheritIO().start().waitFor());
    }

    private static File find() {
        List<File> homes = new ArrayList<File>();
        if (System.getenv("JAVA_HOME") != null) homes.add(new File(System.getenv("JAVA_HOME")));
        List<String> folders = new ArrayList<String>(Arrays.asList(System.getProperty("user.home") + "/.jdks", System.getProperty("user.home") + "/.sdkman/candidates/java", "/usr/lib/jvm", "/Library/Java/JavaVirtualMachines"));
        String programs = System.getenv("ProgramFiles");
        if (programs != null) for (String s : new String[]{"Java", "Eclipse Adoptium", "Microsoft", "Zulu", "Amazon Corretto", "BellSoft"}) folders.add(programs + "/" + s);
        for (String folder : folders) {
            File[] all = new File(folder).listFiles();
            if (all == null) continue;
            Arrays.sort(all, Collections.reverseOrder());
            for (File f : all) homes.add(new File(f, "Contents/Home").isDirectory() ? new File(f, "Contents/Home") : f);
        }
        for (File home : homes) {
            File java = new File(home, File.separatorChar == '\\' ? "bin\\java.exe" : "bin/java");
            boolean full = new File(java.getPath().replaceAll("java(\\.exe)?$", "javac$1")).isFile(); // a JDK, not just a JRE
            if (java.isFile() && full && version(home) >= NEEDED) return java;
        }
        return null;
    }

    private static int version(File home) {
        try (Scanner in = new Scanner(new File(home, "release"))) {
            while (in.hasNextLine()) {
                String s = in.nextLine();
                if (s.startsWith("JAVA_VERSION=")) return Integer.parseInt(s.substring(13).replace("\"", "").split("[.\\-+]")[0]);
            }
        } catch (Exception ignored) { }
        return 0;
    }
}
