import java.io.File;
import java.nio.file.*;
import java.util.*;
import java.util.spi.ToolProvider;

/** Makes the single file people download: java tools/Build.java */
class Build {
    public static void main(String[] a) throws Exception {
        Path out = Files.createTempDirectory("aquarium-build"), manifest = Files.createTempFile("aquarium", ".mf");
        List<String> files = new ArrayList<>(List.of("-nowarn", "--release", "22", "-d", out.toString()));
        for (String dir : new String[]{"src/aquarium", "demo"}) try (var s = Files.list(Path.of(dir))) { s.map(Path::toString).filter(f -> f.endsWith(".java")).sorted().forEach(files::add); }
        run("javac", files.toArray(String[]::new));
        // The starter must also run on an old Java, so it can look for a newer one.
        run("javac", "-nowarn", "-Xlint:-options", "--release", "8", "-d", out.toString(), "src/aquarium/Launch.java");
        Files.writeString(manifest, "Main-Class: aquarium.Launch\nEnable-Native-Access: ALL-UNNAMED\n");
        Files.createDirectories(Path.of("dist"));
        List<String> jar = new ArrayList<>(List.of("--create", "--file", "dist/jvm-aquarium.jar", "--manifest", manifest.toString()));
        if (Files.exists(Path.of("LICENSE"))) jar.addAll(List.of("-C", ".", "LICENSE"));
        jar.addAll(List.of("-C", out.toString(), "."));
        run("jar", jar.toArray(String[]::new));
        System.out.println("Made dist/jvm-aquarium.jar, " + new File("dist/jvm-aquarium.jar").length() / 1024 + " KB");
    }

    private static void run(String tool, String... args) {
        if (ToolProvider.findFirst(tool).orElseThrow().run(System.out, System.err, args) != 0) System.exit(1);
    }
}
