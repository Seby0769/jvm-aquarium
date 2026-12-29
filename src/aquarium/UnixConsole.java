package aquarium;

import java.io.*;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;

import static java.lang.foreign.ValueLayout.*;

/** Mac and Linux: the same few system calls, with different numbers. */
final class UnixConsole implements Console {
    private static final boolean MAC = System.getProperty("os.name").startsWith("Mac");
    private static final long GET_SIZE = MAC ? 0x40087468L : 0x5413, SET_SIZE = MAC ? 0x80087467L : 0x5414;
    private static final int READ_WRITE = 2, NO_CONTROL = MAC ? 0x20000 : 0x100, HANG_UP = 1;
    private static final short NEW_SESSION = (short) (MAC ? 0x400 : 0x80), RESET_SIGNALS = 4, RESET_MASK = 8;

    private static final Arena ALL = Arena.global();
    private static final Linker LINKER = Linker.nativeLinker();

    private static MethodHandle fn(String name, int fixed, MemoryLayout result, MemoryLayout... args) {
        Linker.Option[] options = fixed < 0 ? new Linker.Option[0] : new Linker.Option[]{Linker.Option.firstVariadicArg(fixed)};
        return LINKER.downcallHandle(LINKER.defaultLookup().find(name).orElseThrow(), FunctionDescriptor.of(result, args), options);
    }

    private static long call(MethodHandle f, Object... args) {
        try { return ((Number) f.invokeWithArguments(args)).longValue(); }
        catch (Throwable e) { throw new IllegalStateException(e); }
    }

    private static final MethodHandle OPEN = fn("open", 2, JAVA_INT, ADDRESS, JAVA_INT), CLOSE = fn("close", -1, JAVA_INT, JAVA_INT);
    private static final MethodHandle READ = fn("read", -1, JAVA_LONG, JAVA_INT, ADDRESS, JAVA_LONG), WRITE = fn("write", -1, JAVA_LONG, JAVA_INT, ADDRESS, JAVA_LONG);
    private static final MethodHandle IOCTL = fn("ioctl", 2, JAVA_INT, JAVA_INT, JAVA_LONG, ADDRESS), FCNTL = fn("fcntl", 2, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT);
    private static final MethodHandle GET_ATTR = fn("tcgetattr", -1, JAVA_INT, JAVA_INT, ADDRESS), SET_ATTR = fn("tcsetattr", -1, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS);
    private static final MethodHandle RAW = LINKER.downcallHandle(LINKER.defaultLookup().find("cfmakeraw").orElseThrow(), FunctionDescriptor.ofVoid(ADDRESS));
    private static final MethodHandle NEW_PTY = fn("posix_openpt", -1, JAVA_INT, JAVA_INT), GRANT = fn("grantpt", -1, JAVA_INT, JAVA_INT), UNLOCK = fn("unlockpt", -1, JAVA_INT, JAVA_INT), NAME = fn("ptsname", -1, ADDRESS, JAVA_INT);
    private static final MethodHandle SPAWN = fn("posix_spawn", -1, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS);
    private static final MethodHandle NEW_ATTR = fn("posix_spawnattr_init", -1, JAVA_INT, ADDRESS), SET_FLAGS = fn("posix_spawnattr_setflags", -1, JAVA_INT, ADDRESS, JAVA_SHORT);
    private static final MethodHandle SET_SIGNALS = fn("posix_spawnattr_setsigdefault", -1, JAVA_INT, ADDRESS, ADDRESS), SET_MASK = fn("posix_spawnattr_setsigmask", -1, JAVA_INT, ADDRESS, ADDRESS);
    private static final MethodHandle NO_SIGNALS = fn("sigemptyset", -1, JAVA_INT, ADDRESS), ADD_SIGNAL = fn("sigaddset", -1, JAVA_INT, ADDRESS, JAVA_INT);
    private static final MethodHandle WAIT = fn("waitpid", -1, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT), KILL = fn("kill", -1, JAVA_INT, JAVA_INT, JAVA_INT), FOREGROUND = fn("tcgetpgrp", -1, JAVA_INT, JAVA_INT);

    private final int tty = (int) call(OPEN, ALL.allocateFrom("/dev/tty"), READ_WRITE | NO_CONTROL);
    private final MemorySegment before = ALL.allocate(256, 8); // room for either system's terminal settings
    private boolean raw;

    @Override public boolean exists() { return tty >= 0; }

    @Override public int[] size() {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment s = a.allocate(8, 2);
            call(IOCTL, tty, GET_SIZE, s);
            int rows = s.get(JAVA_SHORT, 0), cols = s.get(JAVA_SHORT, 2);
            return rows > 0 && cols > 0 ? new int[]{cols, rows} : new int[]{100, 28};
        }
    }

    @Override public void prepare(boolean keys) {
        if (!keys || call(GET_ATTR, tty, before) != 0) return;
        try (Arena a = Arena.ofConfined()) {
            MemorySegment now = a.allocate(256, 8).copyFrom(before);
            RAW.invokeWithArguments(now);
            call(SET_ATTR, tty, 0, now);
            raw = true;
        } catch (Throwable e) { throw new IllegalStateException(e); }
    }

    @Override public void restore() { if (raw) call(SET_ATTR, tty, 0, before); }

    private final MemorySegment typed = ALL.allocate(4096);
    private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE);
    private final ByteBuffer bytes = ByteBuffer.allocate(8192);

    @Override public String read() {
        int n = (int) call(READ, tty, typed, 4096L);
        if (n <= 0) return null;
        bytes.put(typed.asSlice(0, n).toArray(JAVA_BYTE)).flip();
        CharBuffer s = CharBuffer.allocate(8192);
        decoder.decode(bytes, s, false);
        bytes.compact(); // a letter can arrive in two halves
        return s.flip().toString();
    }

    @Override public Shell start(String command, int cols, int rows) throws IOException { return new Pty(command, cols, rows); }

    private static final class Pty implements Shell {
        private final int master, slave, pid;
        private final MemorySegment buffer = ALL.allocate(1 << 16);
        private boolean closed;
        private volatile boolean ended;

        Pty(String command, int cols, int rows) throws IOException {
            master = (int) call(NEW_PTY, READ_WRITE | NO_CONTROL);
            check(master >= 0 && call(GRANT, master) == 0 && call(UNLOCK, master) == 0);
            try (Arena a = Arena.ofConfined()) {
                String path = ((MemorySegment) NAME.invokeWithArguments(master)).reinterpret(256).getString(0);
                slave = (int) call(OPEN, a.allocateFrom(path), READ_WRITE | NO_CONTROL); // kept open, so reading works before the shell is up
                check(slave >= 0);
                for (int f : new int[]{master, slave}) call(FCNTL, f, 2, 1); // not for programs we start
                resize(cols, rows);

                Map<String, String> env = new TreeMap<>(System.getenv());
                env.keySet().removeAll(List.of("LINES", "COLUMNS", "TERM_PROGRAM", "TERM_PROGRAM_VERSION", "TERMINAL_EMULATOR", "VTE_VERSION", "TMUX", "TMUX_PANE"));
                env.putAll(Map.of("TERM", "xterm-256color", "COLORTERM", "truecolor", "AQUARIUM", "1", "AQUARIUM_TTY", path));
                // A new session takes the first terminal it opens as its own, which makes Ctrl+C and job control work.
                String script = "exec <\"$AQUARIUM_TTY\" >\"$AQUARIUM_TTY\" 2>&1; unset AQUARIUM_TTY; exec " + command;
                MemorySegment attributes = a.allocate(1024, 16), signals = a.allocate(128, 8), id = a.allocate(JAVA_INT);
                call(NEW_ATTR, attributes);
                call(SET_FLAGS, attributes, (short) (NEW_SESSION | RESET_SIGNALS | RESET_MASK));
                call(NO_SIGNALS, signals);
                call(SET_MASK, attributes, signals);
                for (int s : new int[]{1, 2, 3, 13, 15, MAC ? 18 : 20, 21, 22}) call(ADD_SIGNAL, signals, s);
                call(SET_SIGNALS, attributes, signals);
                check(call(SPAWN, id, a.allocateFrom("/bin/sh"), MemorySegment.NULL, attributes, strings(a, List.of("sh", "-c", script)),
                        strings(a, env.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toList())) == 0);
                pid = id.get(JAVA_INT, 0);
            } catch (IOException e) { throw e; }
            catch (Throwable e) { throw new IOException(e); }
        }

        private static void check(boolean ok) throws IOException { if (!ok) throw new IOException("Could not start a shell"); }

        private static MemorySegment strings(Arena a, List<String> list) {
            MemorySegment all = a.allocate(ADDRESS, list.size() + 1); // ends with a null
            for (int i = 0; i < list.size(); i++) all.setAtIndex(ADDRESS, i, a.allocateFrom(list.get(i)));
            return all;
        }

        @Override public InputStream output() {
            return new InputStream() {
                @Override public int read() { throw new UnsupportedOperationException(); }
                @Override public int read(byte[] b, int off, int len) {
                    int n = (int) call(READ, master, buffer, (long) Math.min(len, 1 << 16));
                    if (n > 0) MemorySegment.copy(buffer, JAVA_BYTE, 0, b, off, n);
                    return n > 0 ? n : -1;
                }
            };
        }

        @Override public synchronized void type(String s) {
            if (closed || s.isEmpty()) return;
            try (Arena a = Arena.ofConfined()) {
                byte[] b = s.getBytes(StandardCharsets.UTF_8);
                MemorySegment m = a.allocateFrom(JAVA_BYTE, b);
                for (long done = 0, n; done < b.length; done += n) if ((n = call(WRITE, master, m.asSlice(done), b.length - done)) <= 0) return;
            }
        }

        @Override public synchronized void resize(int cols, int rows) {
            if (closed) return;
            try (Arena a = Arena.ofConfined()) {
                MemorySegment s = a.allocate(8, 2);
                s.set(JAVA_SHORT, 0, (short) rows);
                s.set(JAVA_SHORT, 2, (short) cols);
                call(IOCTL, master, SET_SIZE, s);
            }
        }

        @Override public void waitFor() { call(WAIT, pid, MemorySegment.NULL, 0); ended = true; }

        /** Tells the shell and whatever runs in it that the terminal is gone, like closing a tab. */
        @Override public void close() {
            closed = true;
            int busy = (int) call(FOREGROUND, master);
            if (busy > 1) call(KILL, -busy, HANG_UP);
            if (!ended) call(KILL, pid, HANG_UP);
            call(CLOSE, slave);
        }
    }
}
