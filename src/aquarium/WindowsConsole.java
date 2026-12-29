package aquarium;

import java.io.*;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;

import static java.lang.foreign.ValueLayout.*;

/** The Windows console: its size, raw keyboard input, and starting a shell in a console of our own. */
final class WindowsConsole implements Console {
    private static final Arena ALL = Arena.global();
    private static final long INVALID = -1;

    private static MethodHandle fn(String name, MemoryLayout result, MemoryLayout... args) {
        return Linker.nativeLinker().downcallHandle(SymbolLookup.libraryLookup("kernel32", ALL).find(name).orElseThrow(), FunctionDescriptor.of(result, args));
    }

    private static long call(MethodHandle f, Object... args) {
        try { return ((Number) f.invokeWithArguments(args)).longValue(); }
        catch (Throwable e) { throw new IllegalStateException(e); }
    }

    // Handles are passed as plain 64-bit numbers.
    private static final MethodHandle CREATE_FILE = fn("CreateFileW", JAVA_LONG, ADDRESS, JAVA_INT, JAVA_INT, JAVA_LONG, JAVA_INT, JAVA_INT, JAVA_LONG);
    private static final MethodHandle GET_MODE = fn("GetConsoleMode", JAVA_INT, JAVA_LONG, ADDRESS), SET_MODE = fn("SetConsoleMode", JAVA_INT, JAVA_LONG, JAVA_INT);
    private static final MethodHandle GET_CP = fn("GetConsoleOutputCP", JAVA_INT), SET_CP = fn("SetConsoleOutputCP", JAVA_INT, JAVA_INT);
    private static final MethodHandle INFO = fn("GetConsoleScreenBufferInfo", JAVA_INT, JAVA_LONG, ADDRESS);
    private static final MethodHandle READ_CONSOLE = fn("ReadConsoleW", JAVA_INT, JAVA_LONG, ADDRESS, JAVA_INT, ADDRESS, JAVA_LONG);
    private static final MethodHandle READ = fn("ReadFile", JAVA_INT, JAVA_LONG, ADDRESS, JAVA_INT, ADDRESS, JAVA_LONG), WRITE = fn("WriteFile", JAVA_INT, JAVA_LONG, ADDRESS, JAVA_INT, ADDRESS, JAVA_LONG);
    private static final MethodHandle CLOSE = fn("CloseHandle", JAVA_INT, JAVA_LONG), PIPE = fn("CreatePipe", JAVA_INT, ADDRESS, ADDRESS, JAVA_LONG, JAVA_INT);
    private static final MethodHandle NEW_PTY = fn("CreatePseudoConsole", JAVA_INT, JAVA_INT, JAVA_LONG, JAVA_LONG, JAVA_INT, ADDRESS), SIZE_PTY = fn("ResizePseudoConsole", JAVA_INT, JAVA_LONG, JAVA_INT);
    private static final MethodHandle END_PTY = Linker.nativeLinker().downcallHandle(SymbolLookup.libraryLookup("kernel32", ALL).find("ClosePseudoConsole").orElseThrow(), FunctionDescriptor.ofVoid(JAVA_LONG));
    private static final MethodHandle INIT_ATTR = fn("InitializeProcThreadAttributeList", JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS);
    private static final MethodHandle SET_ATTR = fn("UpdateProcThreadAttribute", JAVA_INT, ADDRESS, JAVA_INT, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG);
    private static final MethodHandle START = fn("CreateProcessW", JAVA_INT, JAVA_LONG, ADDRESS, JAVA_LONG, JAVA_LONG, JAVA_INT, JAVA_INT, JAVA_LONG, JAVA_LONG, ADDRESS, ADDRESS);
    private static final MethodHandle WAIT = fn("WaitForSingleObject", JAVA_INT, JAVA_LONG, JAVA_INT), SET_ENV = fn("SetEnvironmentVariableW", JAVA_INT, ADDRESS, ADDRESS), CTRL_C = fn("SetConsoleCtrlHandler", JAVA_INT, JAVA_LONG, JAVA_INT);

    private static MemorySegment wide(Arena a, String s) { return a.allocateFrom(s, StandardCharsets.UTF_16LE); }
    private static long open(String name) { return call(CREATE_FILE, wide(ALL, name), 0xC0000000, 3, 0L, 3, 0, 0L); }

    private final long in = open("CONIN$"), out = open("CONOUT$");
    private int inMode, outMode, codePage;

    @Override public boolean exists() { return in != INVALID && out != INVALID; }

    @Override public int[] size() {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment i = a.allocate(22, 4);
            if (call(INFO, out, i) == 0) return new int[]{100, 28};
            return new int[]{i.get(JAVA_SHORT, 14) - i.get(JAVA_SHORT, 10) + 1, i.get(JAVA_SHORT, 16) - i.get(JAVA_SHORT, 12) + 1};
        }
    }

    /** Colours and UTF-8 on. With keys, every key press also comes straight to us instead of being edited as a line. */
    @Override public void prepare(boolean keys) {
        inMode = mode(in); outMode = mode(out); codePage = (int) call(GET_CP);
        call(SET_CP, 65001);
        call(SET_MODE, out, outMode | 1 | 4 | 8);
        if (keys) call(SET_MODE, in, 0x80 | 0x200);
    }

    @Override public void restore() {
        call(SET_MODE, in, inMode); call(SET_MODE, out, outMode); call(SET_CP, codePage);
    }

    private static int mode(long h) {
        try (Arena a = Arena.ofConfined()) { MemorySegment m = a.allocate(JAVA_INT); call(GET_MODE, h, m); return m.get(JAVA_INT, 0); }
    }

    private final MemorySegment typed = ALL.allocate(8192, 2), typedCount = ALL.allocate(JAVA_INT);

    @Override public String read() {
        if (call(READ_CONSOLE, in, typed, 4096, typedCount, 0L) == 0) return null;
        return new String(typed.asSlice(0, typedCount.get(JAVA_INT, 0) * 2L).toArray(JAVA_BYTE), StandardCharsets.UTF_16LE);
    }

    @Override public Shell start(String command, int cols, int rows) throws IOException { return new Pty(command, cols, rows); }

    /** A shell running in its own invisible console. We read what it draws and send it what is typed. */
    private static final class Pty implements Shell {
        private final long pty, keys, screen, process;
        private final MemorySegment got = ALL.allocate(JAVA_INT), put = ALL.allocate(JAVA_INT), buffer = ALL.allocate(1 << 16);
        private boolean closed;

        Pty(String command, int cols, int rows) throws IOException {
            try (Arena a = Arena.ofConfined()) {
                call(CTRL_C, 0L, 0); // programs inherit whether Ctrl+C works, and whoever started us may have turned it off
                call(SET_ENV, wide(a, "AQUARIUM"), wide(a, "1"));
                MemorySegment r = a.allocate(JAVA_LONG), w = a.allocate(JAVA_LONG);
                check(call(PIPE, r, w, 0L, 0) != 0);
                long shellIn = r.get(JAVA_LONG, 0); keys = w.get(JAVA_LONG, 0);
                check(call(PIPE, r, w, 0L, 0) != 0);
                screen = r.get(JAVA_LONG, 0); long shellOut = w.get(JAVA_LONG, 0);
                MemorySegment p = a.allocate(JAVA_LONG);
                check(call(NEW_PTY, rows << 16 | cols, shellIn, shellOut, 0, p) == 0);
                pty = p.get(JAVA_LONG, 0);
                call(CLOSE, shellIn); call(CLOSE, shellOut);

                MemorySegment n = a.allocate(JAVA_LONG);
                call(INIT_ATTR, MemorySegment.NULL, 1, 0, n);
                MemorySegment attributes = a.allocate(n.get(JAVA_LONG, 0), 16);
                check(call(INIT_ATTR, attributes, 1, 0, n) != 0);
                check(call(SET_ATTR, attributes, 0, 0x20016L, pty, 8L, 0L, 0L) != 0);
                MemorySegment start = a.allocate(112, 8), info = a.allocate(24, 8);
                start.set(JAVA_INT, 0, 112);
                start.set(JAVA_INT, 60, 0x100); // don't hand down our own input and output
                start.set(ADDRESS, 104, attributes);
                check(call(START, 0L, wide(a, command), 0L, 0L, 0, 0x80000, 0L, 0L, start, info) != 0);
                process = info.get(JAVA_LONG, 0);
                call(CLOSE, info.get(JAVA_LONG, 8));
            }
        }

        private static void check(boolean ok) throws IOException { if (!ok) throw new IOException("Windows could not start a shell"); }

        @Override public InputStream output() {
            return new InputStream() {
                @Override public int read() { throw new UnsupportedOperationException(); }
                @Override public int read(byte[] b, int off, int len) {
                    if (call(READ, screen, buffer, Math.min(len, 1 << 16), got, 0L) == 0) return -1;
                    int n = got.get(JAVA_INT, 0);
                    MemorySegment.copy(buffer, JAVA_BYTE, 0, b, off, n);
                    return n == 0 ? -1 : n;
                }
            };
        }

        @Override public synchronized void type(String s) {
            if (closed || s.isEmpty()) return;
            try (Arena a = Arena.ofConfined()) {
                byte[] b = s.getBytes(StandardCharsets.UTF_8);
                call(WRITE, keys, a.allocateFrom(JAVA_BYTE, b), b.length, put, 0L);
            }
        }

        @Override public synchronized void resize(int cols, int rows) { if (!closed) call(SIZE_PTY, pty, rows << 16 | cols); }

        @Override public void waitFor() { call(WAIT, process, -1); }

        @Override public synchronized void close() {
            if (closed) return;
            closed = true;
            // Ends whatever still runs in it, like closing a terminal tab. It can take a moment, so don't wait forever.
            Thread t = new Thread(() -> { try { END_PTY.invokeWithArguments(pty); } catch (Throwable ignored) { } });
            t.setDaemon(true);
            t.start();
            try { t.join(2000); } catch (InterruptedException ignored) { }
        }
    }
}
