"""Uses the split view like a person would, on Mac or Linux: python3 test/split.py [shell]
Needs: pip install pyte, and a built dist/jvm-aquarium.jar"""
import fcntl, os, pty, re, select, signal, struct, subprocess, sys, termios, threading, time
import pyte

SHELL = sys.argv[1] if len(sys.argv) > 1 else "bash"
JAR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "dist", "jvm-aquarium.jar")
QUIET = {"bash": "bash --norc --noprofile", "zsh": "zsh -f", "fish": "fish --no-config"}.get(SHELL, SHELL)
failures = []


class Terminal:
    def __init__(self, cols, rows, command):
        self.screen, self.lock, self.raw = pyte.Screen(cols, rows), threading.Lock(), bytearray()
        self.stream = pyte.ByteStream(self.screen)
        self.pid, self.fd = pty.fork()
        if self.pid == 0:
            time.sleep(.3)  # until the size is set
            os.execvp(command[0], command)
        self.size(cols, rows, False)
        threading.Thread(target=self.read, daemon=True).start()

    def read(self):
        while True:
            try: b = os.read(self.fd, 65536)
            except OSError: return
            if not b: return
            with self.lock:
                self.raw += b
                self.stream.feed(b)

    def size(self, cols, rows, resize=True):
        fcntl.ioctl(self.fd, termios.TIOCSWINSZ, struct.pack("HHHH", rows, cols, 0, 0))
        if resize:
            with self.lock: self.screen.resize(rows, cols)

    def type(self, s): os.write(self.fd, s.encode())

    def mouse(self, button, x, y, up=False):
        self.type(f"\033[<{button};{x + 1};{y + 1}{'m' if up else 'M'}")
        time.sleep(.03)

    def lines(self):
        with self.lock: return list(self.screen.display)

    def divider(self):
        at = {l.find(c) for l in self.lines() for c in "\u2502\u2503" if c in l}
        return min(at) if at else -1

    def right(self):
        d = self.divider()
        return "\n".join(l[d + 1:].rstrip() for l in self.lines())


def wait(what, test, seconds=12):
    end = time.time() + seconds
    while time.time() < end:
        if test():
            print(f"ok    {what}")
            return True
        time.sleep(.05)
    print(f"FAIL  {what}\n" + "\n".join("      |" + l for l in t.right().split("\n") if l))
    failures.append(what)
    return False


def shown(s): return lambda: re.search(s, t.right(), re.M)


def children(pid):
    out = subprocess.run(["ps", "-A", "-o", "pid=,ppid="], capture_output=True, text=True).stdout.split("\n")
    kids = [int(l.split()[0]) for l in out if l.strip() and int(l.split()[1]) == pid]
    return kids + [k for c in kids for k in children(c)]


def alive(pid):
    s = subprocess.run(["ps", "-o", "stat=", "-p", str(pid)], capture_output=True, text=True).stdout.strip()
    return bool(s) and not s.startswith("Z")


COMMAND = ["java", "-jar", JAR, "--demo", "--shell", QUIET]
t = Terminal(150, 40, ["sh", "-c", '"$@"; stty -a; echo "came back"; sleep 2', "sh"] + COMMAND)
wait("tank and shell appear", lambda: "LeakyShop" in "\n".join(t.lines()) and t.divider() > 0, 20)
time.sleep(1)
d = t.divider()
t.type("echo sum=$(expr 40 + 2); stty size\r")
wait("typing works", shown(r"^sum=42"))
wait("shell knows its size", shown(rf"^40 {150 - d - 1}$"))
t.type("sleep 77; echo stopped\r"); time.sleep(.8); t.type("\x03"); time.sleep(.5); t.type("echo after=$(expr 1 + 1)\r")
wait("Ctrl+C stops a program", shown("^after=2"), 5)
t.type("sleep 66\r"); time.sleep(.8); t.type("\x1a"); time.sleep(.5); t.type("kill %1; echo job=$(expr 3 + 4)\r")
wait("Ctrl+Z pauses a program", shown("^job=7"), 5)
t.type("printf '\\033(0lqqk\\033(B caf\u00e9 \u65e5\u672c \u2713\\n'\r")
wait("line drawing, accents, wide letters", shown("^\u250c\u2500\u2500\u2510 caf\u00e9 \u65e5 ?\u672c ? \u2713"))
t.type("echo hist-$(expr 5 + 5)\r"); wait("before history", shown("^hist-10")); t.type("clear\r"); time.sleep(.5); t.type("\033[A\033[A\r")
wait("arrow keys bring back commands", shown("^hist-10"))

t.type("clear; echo keep this text$(expr 1 - 1) " + "x" * 60 + "\r"); wait("text to keep", shown("^keep this text0"))
t.mouse(0, d, 20)
for x in range(d, d + 50, 2): t.mouse(32, x, 20)
t.mouse(0, d + 50, 20, True)
wait("dragging moves the divider", lambda: abs(t.divider() - d - 50) <= 2)
time.sleep(.3); t.type("stty size\r")
wait("shell is told the new size", lambda: re.search(rf"^40 {150 - t.divider() - 1}$", t.right(), re.M))
t.mouse(0, t.divider(), 20); t.mouse(32, d, 20); t.mouse(0, d, 20, True)
wait("text survives dragging back", shown("^keep this text0 x{60}$"))
t.type("seq 1 200\r"); wait("long output", shown("^200$"))
for _ in range(10): t.mouse(64, 120, 10)
wait("wheel scrolls back", shown("30 lines up")); t.type("\r")

os.path.exists("/tmp/aq.txt") and os.remove("/tmp/aq.txt")
t.type("vim -u NONE -N /tmp/aq.txt\r"); wait("vim opens", shown("aq.txt")); time.sleep(.5)
t.type("ione\rtwo\rthree"); time.sleep(.3); t.type("\033"); time.sleep(1.2); t.type("\033OA" if b"\033[?1h" in t.raw else "\033[A"); time.sleep(.3)
t.type("Aplus\033"); time.sleep(1.2); t.type(":wq\r"); time.sleep(.8); t.type("clear; cat /tmp/aq.txt\r")
wait("vim edits and saves", shown("^one\ntwoplus\nthree$"))
if subprocess.run(["which", "htop"], capture_output=True).returncode == 0:
    t.type("htop\r"); wait("htop draws", shown("F10Quit")); t.type("q"); time.sleep(.5)
t.type("seq 1 300 | less\r"); wait("less opens", shown("^1$"))
for _ in range(5): t.mouse(65, 120, 10)
wait("wheel moves inside less", shown("^50$")); t.type("q"); time.sleep(.5)
t.size(100, 30); time.sleep(1); t.type("clear; stty size\r")
wait("follows the window", lambda: re.search(rf"^30 {100 - t.divider() - 1}$", t.right(), re.M))

kids = children(t.pid)
t.type("exit\r"); time.sleep(.3); t.type("exit\r")  # some shells ask twice when a job was paused
wait("exit gives the terminal back", lambda: any("came back" in l for l in t.lines()))
wait("terminal settings are normal again", lambda: re.search(r"(?<!-)\bicanon\b", "\n".join(t.lines())) and re.search(r"(?<!-)\becho\b", "\n".join(t.lines())))
wait("mouse reports are off", lambda: t.raw.rfind(b"\033[?1002l") > t.raw.rfind(b"\033[?1002h"))
wait("nothing left running", lambda: not [k for k in kids if alive(k)])

t = Terminal(120, 30, COMMAND)
wait("starts again", lambda: "LeakyShop" in "\n".join(t.lines()) and t.divider() > 0, 20); time.sleep(1)
t.type("sleep 88\r"); time.sleep(1); kids = children(t.pid) + [t.pid]
os.close(t.fd)
threading.Thread(target=lambda: os.waitpid(t.pid, 0), daemon=True).start()
wait("closing the window ends everything", lambda: not [k for k in kids if alive(k)])
print(f"{SHELL}: " + ("all good" if not failures else f"{len(failures)} failed: {failures}"))
sys.exit(bool(failures))
