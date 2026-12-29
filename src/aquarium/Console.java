package aquarium;

import java.io.*;

/** The terminal we draw in, and a way to run a shell in a second one that nobody sees. */
interface Console {
    boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");

    static Console open() { return WINDOWS ? new WindowsConsole() : new UnixConsole(); }

    boolean exists();

    /** Columns and rows. */
    int[] size();

    /** With keys, every key press comes straight to us instead of being edited as a line. */
    void prepare(boolean keys);

    void restore();

    /** Waits for keys, pasted text or mouse reports. Null when the terminal is gone. */
    String read();

    Shell start(String command, int cols, int rows) throws IOException;

    interface Shell extends AutoCloseable {
        InputStream output();
        void type(String s);
        void resize(int cols, int rows);
        void waitFor();
        @Override void close();
    }
}
