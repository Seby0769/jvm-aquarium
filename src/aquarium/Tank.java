package aquarium;

import java.util.*;

/** The aquarium: turns memory figures into fish, and garbage collections into shark visits. */
final class Tank {
    static final String FRESH = "new objects";

    static final class Fish {
        String kind; double x, y, vx, vy, depth, phase, phase0, homeX, face = 1; int age; boolean doomed; double grow;
    }
    private static final class Bubble { double x, y, r; }
    private static final class Kind { int color, shape; boolean own, app, small; long bytes; long[] past = new long[6]; long visits = -1; }

    /** The tank's own size. On big terminals each of its pixels is drawn zoom times larger, with finer detail. */
    private int w, h, zoom, top, floor;
    private boolean slim; // a narrow tank beside other work: smaller shark, calmer fish
    private double rest;
    private int full; // fish in a completely full tank
    final List<Fish> fish = new ArrayList<>();
    private final List<Bubble> bubbles = new ArrayList<>();
    private final Map<String, Kind> kinds = new HashMap<>();
    private final Map<String[], String[]> doubled = new IdentityHashMap<>();
    private final Random rnd = new Random(7);
    private double t, murk;
    private Jvm.Census seen;
    private double sharkX, sharkY, bite; private int sharkDir; private boolean shark, bigShark;
    private boolean visitDue, bigDue, mealDue;
    private String meal = ""; private double mealX, mealY, mealAge = 9, chest;
    private static final double CHEST = .55;
    long visits, eaten, lastFreed, lastMillis; private long tank;

    Tank(int pixelW, int pixelH) { measure(pixelW, pixelH); }

    private void measure(int pw, int ph) {
        zoom = pw >= 190 && ph >= 92 ? 2 : 1;
        w = Math.max(30, pw / zoom);
        h = Math.max(16, ph / zoom);
        floor = h - (h < 28 ? 5 : 9);
        top = Math.max(4, Math.min(9, floor / 4));
        slim = w < 70;
        full = Math.max(10, Math.min(64, w * h / (slim && h > 80 ? 190 : 156)));
    }

    void resize(int pixelW, int pixelH) {
        int ow = w, ot = top, of = floor, was = full;
        measure(pixelW, pixelH);
        double sx = (double) w / ow, sy = (double) (floor - top) / (of - ot);
        for (Fish f : fish) { f.x *= sx; f.y = top + (f.y - ot) * sy; }
        for (Bubble b : bubbles) { b.x *= sx; b.y *= sy; }
        sharkX *= sx; sharkY = top + (sharkY - ot) * sy;
        mealX *= sx; mealY *= sy;
        if (full < was) thin((double) full / was);
        seen = null; // count again, as each fish now stands for a different amount
    }

    static String pretty(String c) {
        int dims = 0;
        boolean java = jdk(c);
        while (c.startsWith("[")) { dims++; c = c.substring(1); }
        if (dims > 0) c = switch (c.charAt(0)) {
            case 'B' -> "byte"; case 'C' -> "char"; case 'I' -> "int"; case 'J' -> "long"; case 'Z' -> "boolean";
            case 'D' -> "double"; case 'F' -> "float"; case 'S' -> "short"; default -> c.substring(1).replace(";", ""); };
        int slash = c.indexOf('/'); // hidden classes end in an address
        if (slash > 0) c = c.substring(0, slash);
        c = c.substring(c.lastIndexOf('.') + 1);
        int made = c.indexOf("$$"); // proxies and lambdas: name them after the class they came from
        String kind = made > 0 ? c.contains("Lambda") ? " lambda" : " proxy" : "";
        if (made > 0) c = c.substring(0, made);
        String inner = c.substring(c.lastIndexOf('$') + 1);
        c = (inner.isEmpty() || Character.isDigit(inner.charAt(0)) ? c : java ? c.replace('$', '.') : inner) + kind; // HashMap.Node, but just CartItem
        return c + "[]".repeat(dims);
    }

    private static boolean jdk(String c) {
        String s = c.replaceFirst("^\\[+L?", "");
        return s.length() <= 1 || s.matches("(java|javax|jdk|sun|com\\.sun)\\..*");
    }

    /** Common libraries, so that what is left is most likely the app's own code. */
    private static final java.util.regex.Pattern LIBRARY = java.util.regex.Pattern.compile(
            "(org\\.(springframework|hibernate|apache|h2|postgresql|jboss|slf4j|aspectj|antlr|glassfish|eclipse|yaml|flywaydb|thymeleaf|jspecify|objectweb|junit|mockito|reactivestreams|jetbrains|xml|w3c|mariadb|mongodb|bson)"
            + "|com\\.(fasterxml|zaxxer|google|mysql|github|oracle|microsoft|intellij|jetbrains|h2database|mongodb)|tools\\.jackson|ch\\.qos|io\\.(micrometer|netty|lettuce|projectreactor|undertow|quarkus|vertx|smallrye|opentelemetry|grpc)"
            + "|reactor|net\\.bytebuddy|jakarta|kotlin|kotlinx|scala|groovy|antlr|aquarium)\\..*");

    private static boolean library(String c) { return c.contains("$$") || c.contains("/") || LIBRARY.matcher(c.replaceFirst("^\\[+L?", "")).matches(); }

    private Kind kind(String c) {
        return kinds.computeIfAbsent(c, k -> {
            Kind n = new Kind();
            n.own = !k.equals(FRESH) && !jdk(k);
            n.app = n.own && !library(k);
            int hash = k.hashCode() * 0x9E3779B1;
            // Your own classes get bright colours; Java's own stay silvery blue.
            long used = kinds.values().stream().filter(o -> o.own).count();
            n.color = n.own ? java.awt.Color.HSBtoRGB((float) ((.04 + used * .381966) % 1), .78f, 1f) & 0xFFFFFF
                    : Canvas.mix(0x9FC4D8, 0x6F94C0, (hash >>> 24) / 255.0);
            n.shape = n.own ? (int) (used % Art.FISH.length) : 2;
            return n;
        });
    }

    long unit(Jvm j) { return Math.max(1, (tank == 0 ? j.max : tank) / full); }

    /** Java may be allowed far more memory than it uses, so the tank starts small and doubles when needed. */
    private void fit(Jvm j) {
        long size = tank == 0 ? 64L << 20 : tank;
        while (size < j.max && j.used > size * .9) size *= 2;
        size = Math.min(size, j.max);
        if (size == tank) return;
        double keep = (double) tank / size;
        tank = size;
        thin(keep);
    }

    private void thin(double keep) {
        Map<String, Integer> have = count(), seenOf = new HashMap<>();
        for (Iterator<Fish> it = fish.iterator(); it.hasNext(); ) {
            Fish f = it.next();
            if (!f.doomed && seenOf.merge(f.kind, 1, Integer::sum) > Math.ceil(have.get(f.kind) * keep)) it.remove();
        }
    }

    void update(Jvm j, double dt) {
        t += dt;
        fit(j);
        long unit = unit(j);
        for (Jvm.Gc g; (g = j.gcs.poll()) != null; ) {
            visits++; eaten += g.freed(); lastFreed = g.freed(); lastMillis = g.millis();
            visitDue = true; mealDue |= g.freed() >= 1 << 20; bigDue |= g.major();
        }
        Jvm.Census c = j.census;
        if (c != seen) { seen = c; census(c, unit); }
        want(FRESH, (int) Math.max(0, Math.min(full, (j.used - seen.total()) / unit)));

        murk += (Math.min(1, Math.max(0, ((double) j.used / Math.max(1, j.max) - .45) / .5)) - murk) * dt * .5;
        rest -= dt;
        if (visitDue && !shark && rest <= 0) launch();
        for (Fish f : fish) swim(f, dt);
        if (shark) hunt(dt);
        bubbles(dt);
        mealAge += dt;
    }

    private void census(Jvm.Census c, long unit) {
        Map<String, Long> size = new HashMap<>(c.bytes());
        List<String> top = size.keySet().stream().sorted(Comparator.comparing((String k) -> -size.get(k))).limit(9).toList();
        // The app's own classes are often tiny next to text and library objects, but they are the interesting ones.
        List<String> mine = size.keySet().stream().filter(k -> size.get(k) >= 10_000 && !jdk(k) && !library(k) && !k.startsWith("["))
                .sorted(Comparator.comparing((String k) -> -size.get(k))).limit(5).toList();
        Set<String> present = new LinkedHashSet<>(top);
        present.addAll(mine);
        for (Fish f : fish) if (!f.kind.equals(FRESH) && !present.contains(f.kind)) f.doomed = true;
        for (String k : present) {
            int n = (int) Math.round((double) size.get(k) / unit);
            Kind kd = kind(k);
            kd.bytes = size.get(k);
            kd.small = n == 0 && mine.contains(k);
            want(k, kd.small ? 1 : n);
            if (kd.visits != visits) { System.arraycopy(kd.past, 1, kd.past, 0, 5); kd.visits = visits; kd.past[5] = size.get(k); }
        }
    }

    /** Matches the number of living fish of a kind to the real figure. The youngest go first, as in the JVM. */
    private void want(String k, int n) {
        List<Fish> mine = new ArrayList<>();
        for (Fish f : fish) if (f.kind.equals(k)) mine.add(f);
        long alive = mine.stream().filter(f -> !f.doomed).count();
        mine.sort(Comparator.comparingInt(f -> f.age));
        if (alive > n) for (Fish f : mine) { if (alive <= n) break; if (!f.doomed) { f.doomed = true; alive--; } }
        if (alive < n) for (int i = mine.size() - 1; i >= 0 && alive < n; i--) if (mine.get(i).doomed) { mine.get(i).doomed = false; alive++; }
        for (; alive < n && fish.size() < full * 2; alive++) {
            Fish f = null;
            if (!k.equals(FRESH)) for (Fish o : fish) if (o.kind.equals(FRESH) && !o.doomed) { f = o; break; } // a hatchling grows up
            if (f == null) {
                f = new Fish();
                f.x = emptiest(); f.y = floor - 2 - rnd.nextDouble() * 6;
                f.vx = (rnd.nextBoolean() ? 1 : -1) * (3 + rnd.nextDouble() * 6); f.vy = -4;
                f.depth = rnd.nextDouble(); f.phase = rnd.nextDouble() * 6; f.phase0 = rnd.nextDouble(); f.homeX = rnd.nextDouble();
                fish.add(f);
            }
            f.kind = k; kind(k);
        }
    }

    private double emptiest() {
        double best = 0, room = -1;
        for (int i = 0; i < 8; i++) {
            double x = 8 + rnd.nextDouble() * (w - 16), near = w;
            for (Fish o : fish) if (o.y > floor - 16) near = Math.min(near, Math.abs(o.x - x));
            if (near > room) { room = near; best = x; }
        }
        return best;
    }

    private void swim(Fish f, double dt) {
        f.grow = Math.min(1, f.grow + dt * 1.5);
        f.phase += dt * (4 + Math.abs(f.vx) * .4);
        f.vy += (Math.sin(t * .7 + f.phase * .13 + f.depth * 9) * 1.6 - f.vy) * dt * 1.2;
        double cruise = (3 + f.depth * 6) * (slim ? .65 : 1), home = top + 3 + ((f.depth * 7.3 + f.phase0) % 1) * Math.max(0, floor - top - 10);
        f.vy += (home - f.y) * dt * .35;
        if (Math.abs(f.vx) > cruise) f.vx -= Math.signum(f.vx) * dt * 6; else f.vx += Math.signum(f.vx) * dt * 3;
        for (Fish o : fish) if (o != f) {
            double dx = f.x - o.x, dy = f.y - o.y;
            double close = 1 - Math.hypot(dx / 15, dy / 9);
            if (close <= 0) continue;
            f.vy += Math.signum(dy == 0 ? f.depth - .5 : dy) * dt * 34 * close;
            f.x += Math.signum(dx == 0 ? f.depth - .5 : dx) * dt * 9 * close; // ease apart sideways without turning round
        }
        // Everyone patrols their own stretch of the tank, which moves slowly, so the shoal stays spread out.
        double patch = w * (.5 + .42 * Math.sin(f.homeX * 6.283 + t * .05));
        if (!slim && Math.abs(f.x - patch) > w * .16 && (f.x - patch) * f.vx > 0) f.vx -= Math.signum(f.x - patch) * dt * 14;
        f.face += Math.max(-dt * 5, Math.min(dt * 5, Math.signum(f.vx) - f.face));
        if (shark && !f.doomed) {
            double dx = f.x - sharkX, dy = f.y - sharkY;
            if (Math.abs(dx) < sharkLength() && Math.abs(dy) < (slim ? 9 : 15)) {
                // Dodge up or down (whichever has room) and dart past, instead of being herded into a wall.
                double away = f.y < top + h * .09 ? 1 : f.y > floor - 4 - h * .09 ? -1 : Math.signum(dy == 0 ? 1 : dy);
                f.vy += away * dt * (slim ? 36 : 60);
                if (dx * sharkDir > 0) f.vx -= sharkDir * dt * 50;
            }
        }
        f.vx = Math.max(-26, Math.min(26, f.vx)); f.vy = Math.max(-14, Math.min(14, f.vy));
        f.x += f.vx * dt; f.y += f.vy * dt;
        int glass = Art.width(art(f)) / 2 + 1;
        if (f.x < glass) f.vx = Math.abs(f.vx); else if (f.x > w - glass) f.vx = -Math.abs(f.vx);
        f.x = Math.max(glass - 2, Math.min(w - glass + 2, f.x));
        if (f.y < top) f.vy = Math.abs(f.vy) + 1; if (f.y > floor - 4) f.vy = -Math.abs(f.vy) - 1;
        f.y = Math.max(top - 2, Math.min(floor - 2, f.y));
    }

    private void launch() {
        visitDue = false; shark = true; bigShark = bigDue; bigDue = false;
        sharkDir = rnd.nextBoolean() ? 1 : -1;
        sharkX = sharkDir > 0 ? -sharkLength() / 2 - 4 : w + sharkLength() / 2 + 4;
        sharkY = h * .45;
        for (Fish f : fish) if (!f.doomed) f.age++;
    }

    private int sharkLength() { return Art.width(slim ? Art.SMALL_SHARK : Art.SHARK); }

    private void hunt(double dt) {
        double mouth = sharkX + sharkDir * sharkLength() * .36;
        Fish next = null;
        for (Fish f : fish) if (f.doomed && (f.x - mouth) * sharkDir > -3 && (next == null || Math.abs(f.x - mouth) < Math.abs(next.x - mouth))) next = f;
        double speed = slim ? 17 : 36;
        if (next != null) {
            sharkY += Math.max(-34, Math.min(34, (next.y - 2 - sharkY) * 5)) * dt;
            if (Math.abs(next.x - mouth) < 12) bite = .25;
        }
        sharkY = Math.max(top + 1, Math.min(Math.max(top + 1, floor - 5), sharkY));
        sharkX += sharkDir * speed * dt;
        bite -= dt;
        for (Iterator<Fish> it = fish.iterator(); it.hasNext(); ) {
            Fish f = it.next();
            if (f.doomed && Math.abs(f.x - mouth) < 6 && Math.abs(f.y - sharkY - 2) < 9) { it.remove(); puff(f.x, f.y, 4); bite = .3; fed(mouth); }
        }
        if ((sharkX - w / 2.0) * sharkDir > 0) fed(mouth);
        if (sharkDir > 0 ? sharkX > w + sharkLength() / 2 + 6 : sharkX < -sharkLength() / 2 - 6) {
            rest = slim ? 4 : 0;
            shark = false;
            for (Iterator<Fish> it = fish.iterator(); it.hasNext(); ) { Fish f = it.next(); if (f.doomed) { it.remove(); puff(f.x, f.y, 2); } }
        }
    }

    private void fed(double x) {
        if (!mealDue) return;
        mealDue = false; mealAge = 0; meal = "-" + mb(lastFreed);
        mealX = Math.max(3, Math.min(w - 10, x)); mealY = sharkY - 6;
    }

    private void puff(double x, double y, int n) { for (int i = 0; i < n; i++) bubble(x + rnd.nextInt(5) - 2, y + rnd.nextInt(3)); }
    private void bubble(double x, double y) { Bubble b = new Bubble(); b.x = x; b.y = y; b.r = rnd.nextDouble(); bubbles.add(b); }

    private void bubbles(double dt) {
        chest = t % 9 < 2.2 ? Math.min(1, chest + dt * 4) : Math.max(0, chest - dt * 4);
        if (chest > .5 && rnd.nextDouble() < dt * 9) bubble(w * CHEST + rnd.nextInt(5) - 2, floor - 3);
        if (rnd.nextDouble() < dt * .7) bubble(rnd.nextInt(w), floor);
        for (Iterator<Bubble> it = bubbles.iterator(); it.hasNext(); ) { Bubble b = it.next(); b.y -= dt * (8 + b.r * 8); b.x += Math.sin(t * 3 + b.r * 9) * dt * 3; if (b.y < 3) it.remove(); }
    }

    private int water(double y) {
        double d = y / h;
        int clear = d < .5 ? Canvas.mix(0x2AA5D8, 0x0F5FA8, d * 2) : Canvas.mix(0x0F5FA8, 0x07265C, d * 2 - 1);
        int foul = d < .5 ? Canvas.mix(0x7E9A3A, 0x47652B, d * 2) : Canvas.mix(0x47652B, 0x1C2A18, d * 2 - 1);
        return Canvas.mix(clear, foul, murk * .85);
    }

    void wait(Canvas c, double dt) {
        t += dt; mealAge = 9;
        bubbles(dt);
        water(c);
        if (c.w < 24 || c.h < 16) return;
        scenery(c);
        bubbles(c);
        String[] say = c.w >= 34 ? new String[]{"No fish yet", "Start your Java app and", "they will swim in" + ".".repeat((int) (t * 2) % 4)} : new String[]{"No fish yet", "Start your app"};
        for (int i = 0; i < say.length; i++) c.print((c.w - say[i].length()) / 2, c.h / 5 + i + (i > 0 ? 1 : 0), say[i], i == 0 ? 0xFFFFFF : 0xCFE6F2);
    }

    void poke(int px, int py) {
        double x = (double) px / zoom, y = (double) py / zoom;
        puff(x, y, 6);
        for (Fish f : fish) if (Math.hypot(f.x - x, f.y - y) < 18) { f.vx = (f.x < x ? -1 : 1) * 22; f.vy = f.y < y ? -8 : 8; }
    }

    private void bubbles(Canvas c) {
        double z = zoom;
        for (Bubble b : bubbles) {
            int x = (int) (b.x * z), y = (int) (b.y * z);
            c.blend(x, y, 0xE8FBFF, .75);
            if (b.r > .6 || zoom > 1) c.blend(x + 1, y, 0xE8FBFF, .35);
            if (b.r > .6 && zoom > 1) { c.blend(x, y + 1, 0xE8FBFF, .35); c.blend(x + 1, y + 1, 0xE8FBFF, .2); }
        }
    }

    private void water(Canvas c) {
        c.clearText();
        double z = zoom;
        for (int py = 0; py < c.h; py++) {
            double y = py / z;
            int base = water(y);
            double glow = .17 * (1 - y / h) * (1 - murk * .7);
            for (int px = 0; px < c.w; px++) {
                double s = px / z + y * .55, ray = Math.sin(s * .085 + t * .16) + Math.sin(s * .19 - t * .11);
                c.px[py * c.w + px] = ray > .7 ? Canvas.mix(base, 0xD8F6FF, (ray - .7) * glow) : base;
            }
        }
        for (int px = 0; px < c.w; px++) {
            double x = px / z, s = (1.5 + Math.sin(x * .22 + t * 1.7) * .8 + Math.sin(x * .09 - t) * .7) * z;
            for (int y = 0; y < s; y++) c.blend(px, y, 0xE6FBFF, .65 - y / z * .15);
        }
    }

    void draw(Canvas c, Jvm j) {
        double z = zoom;
        water(c);
        if (c.w < 24 || c.h < 16) {
            String s = c.w >= 16 ? "make me wider" : "wider";
            c.print((c.w - s.length()) / 2, c.h / 4, s, 0xFFFFFF);
            return;
        }
        scenery(c);
        fish.sort(Comparator.comparingDouble(f -> f.depth));
        for (Fish f : fish) if (f.depth < .55) drawFish(c, f);
        if (shark) drawShark(c);
        for (Fish f : fish) if (f.depth >= .55) drawFish(c, f);
        bubbles(c);
        if (mealAge < 2.5) c.print((int) (mealX * z), (int) ((mealY - mealAge * 3) * z / 2), meal, Canvas.mix(0xFFE08A, water(mealY), Math.max(0, mealAge - 1.3) * .8));
        labels(c, unit(j));
        hud(c, j);
    }

    private void scenery(Canvas c) {
        double z = zoom;
        for (int px = 0; px < c.w; px++) {
            double x = px / z, crest = (floor + 1 + Math.sin(x * .07) * 1.6 + Math.sin(x * .023 + 2) * 1.5) * z;
            for (int y = (int) crest; y < c.h; y++) {
                int n = px * 0x9E3779B1 + y * 0x85EBCA77; n = (n ^ n >>> 15) * 0x2C1B3C6D >>> 27 & 15;
                int sand = Canvas.mix(0xE3C98F, 0x9A7B4F, Math.min(1, (y - crest) / z / 8));
                double ripple = Math.sin(x * .5 + Math.sin(y / z * .9 + t * .8) * 2 + t * .5);
                if (ripple > .75) sand = Canvas.mix(sand, 0xFFF6D8, .35 * (1 - murk));
                c.set(px, y, Canvas.mix(Canvas.mix(sand, n == 0 ? 0xFFF1C9 : n == 1 ? 0x7D6340 : sand, .5), water(h * .6), .28 + murk * .2));
            }
        }
        double size = Math.min(1, Math.min(slim ? Math.max(.65, w / 100.0) : w / 100.0, h / 44.0));
        rock(c, w * .16, floor + 3, 11 * size, 7 * size); rock(c, w * .24, floor + 4, 7 * size, 4 * size); rock(c, w * .86, floor + 4, 13 * size, 8 * size);
        if (w >= 40 && h >= 28) {
            String[] a = scaled(chest > .5 ? Art.CHEST_OPEN : Art.CHEST);
            int left = (int) (w * CHEST * z) - Art.width(a) / 2, up = (int) ((floor + 3) * z) - a.length;
            for (int y = 0; y < a.length; y++) for (int x = 0; x < Art.width(a); x++) {
                char p = a[y].charAt(x);
                if (p == '.') continue;
                int rgb = switch (p) { case 'g' -> 0xF2C14E; case 'w' -> 0xFFF7D0; case 'k' -> 0x5B4A32; case 'h' -> 0x2A1A10; default -> (x + y) % 4 == 0 ? 0x7A4B22 : 0x94602F; };
                c.set(left + x, up + y, Canvas.mix(rgb, water(h * .7), .22));
            }
        }
        int[] weed = {4, 9, 13, 34, 38, 67, 71, 74, 92, 96};
        for (int i = 0; i < weed.length; i++) {
            if (w < 56 && i % 2 == 1) continue;
            double tall = (10 + i * 37 % 13) * Math.max(.45, Math.min(slim ? 1.7 : 1.2, h / 60.0));
            for (int k = 0; k < tall * z; k++) {
                double y = k / z;
                int xx = (int) Math.round((weed[i] * w / 100.0 + Math.sin(y * .33 + t * 1.3 + i) * y * .13) * z), yy = (int) ((floor + 3) * z) - k;
                int g = Canvas.mix(0x0E5B3A, i % 3 == 0 ? 0xB04A7A : 0x4CC46A, y / tall);
                for (int d = 0; d < zoom; d++) c.blend(xx + d, yy, g, .9);
                if (y % 4 < 2) for (int d = 1; d <= zoom; d++) c.blend(xx + (y % 8 < 4 ? zoom - 1 + d : -d), yy, g, .75);
            }
        }
    }

    private void rock(Canvas c, double mx, double my, double mrx, double mry) {
        int cx = (int) (mx * zoom), cy = (int) (my * zoom), rx = (int) (mrx * zoom), ry = (int) (mry * zoom);
        if (rx < 2 || ry < 2) return;
        for (int y = -ry; y <= 0; y++) for (int x = -rx; x <= rx; x++) {
            double d = (double) x * x / (rx * rx) + (double) y * y / (ry * ry) + ((x * 31 ^ y * 17) & 3) * .03;
            if (d < 1) c.set(cx + x, cy + y, Canvas.mix(Canvas.mix(0x8B93A5, 0x39405A, (x + rx) / (2.0 * rx) * .6 + (y + ry) / (double) ry * .4), water(h * .7), .3));
        }
    }

    private String[] twice(String[] a) { return doubled.computeIfAbsent(a, Art::twice); }
    private String[] scaled(String[] a) { return zoom > 1 ? twice(a) : a; }

    private String[] art(Fish f) {
        Kind k = kind(f.kind);
        if (f.age < 2 || f.kind.equals(FRESH)) return Art.FRY;
        if (f.age < 16 || !k.own || h < 44) return Art.FISH[k.shape];
        return twice(Art.FISH[k.shape]);
    }

    private void drawFish(Canvas c, Fish f) {
        String[] a = scaled(art(f));
        int base = f.kind.equals(FRESH) ? 0xE4F4F8 : kind(f.kind).color, aw = Art.width(a), dir = f.face >= 0 ? 1 : -1;
        double fade = (1 - f.depth) * .42 + (f.doomed ? .3 : 0) + (1 - f.grow) * .6;
        double side = Math.max(.25, Math.abs(f.face));
        int far = water(f.y), cx = (int) Math.round(f.x * zoom), cy = (int) Math.round(f.y * zoom), wide = (int) Math.ceil(aw * side);
        for (int y = 0; y < a.length; y++) for (int i = 0; i < wide; i++) {
            int x = Math.min(aw - 1, (int) (i / side));
            char p = a[y].charAt(x);
            if (p == '.') continue;
            int rgb = switch (p) {
                case 'd' -> Canvas.mix(base, 0x101030, .28); case 'l' -> Canvas.mix(base, 0xFFFFFF, .5);
                case 's' -> Canvas.mix(base, 0x080820, .62); case 'f' -> Canvas.mix(base, 0xFFF2C0, .28);
                case 'e' -> 0x05050F; case 'w' -> 0xFFFFFF; default -> base; };
            if (f.doomed && p != 'e') rgb = Canvas.mix(rgb, 0x9AA3A8, .6);
            double tail = Math.max(0, .45 - (double) x / aw) * 2.4 * zoom;
            int wag = (int) Math.round(Math.sin(f.phase * 1.6) * tail);
            c.set(cx + dir * (i - wide / 2), cy + y - a.length / 2 + wag, Canvas.mix(rgb, far, fade));
        }
    }

    private void drawShark(Canvas c) {
        String[] a = scaled(slim ? bite > 0 ? Art.SMALL_SHARK_BITE : Art.SMALL_SHARK : bite > 0 ? Art.SHARK_BITE : Art.SHARK);
        int aw = Art.width(a), cx = (int) Math.round(sharkX * zoom), cy = (int) Math.round(sharkY * zoom);
        int hide = bigShark ? 0x5A3F6E : 0x5F7488;
        for (int y = 0; y < a.length; y++) for (int x = 0; x < aw; x++) {
            char p = a[y].charAt(x);
            if (p == '.') continue;
            int rgb = switch (p) {
                case 'd' -> Canvas.mix(hide, 0x1A2334, Math.max(0, .5 - y * (slim ? .1 : .055) / zoom)); case 'b' -> Canvas.mix(hide, 0xDDE8EE, .4);
                case 'l' -> 0xE6EEF2; case 'k' -> 0x2C3646; case 'm' -> bite > 0 ? 0x8E1B2E : 0x3B2030; case 'w' -> 0xFFFFFF; default -> 0x05050F; };
            int wag = (int) Math.round(Math.sin(t * 9 - x * .22 / zoom) * Math.max(0, .5 - (double) x / aw) * 3.4 * zoom);
            c.set(cx + sharkDir * (x - aw / 2), cy + y - a.length / 2 + wag, Canvas.mix(rgb, water(sharkY), .08 + murk * .15));
        }
    }

    private Map<String, Integer> count() {
        Map<String, Integer> n = new HashMap<>();
        for (Fish f : fish) if (!f.doomed) n.merge(f.kind, 1, Integer::sum);
        return n;
    }

    /** Grew over the last few garbage collections and never shrank: a possible leak. */
    private boolean growing(Kind k, long unit) {
        for (int i = 1; i < 6; i++) if (k.past[i] < k.past[i - 1]) return false;
        return k.past[0] > 0 && k.past[5] >= k.past[0] + 2 * unit;
    }

    private void labels(Canvas c, long unit) {
        int rows = c.h / 2, room = Math.min(rows < 14 ? 3 : c.w < 60 ? 6 : 8, rows - 5);
        if (room < 1) return;
        var order = count().entrySet().stream().sorted(Comparator.comparing((Map.Entry<String, Integer> e) -> !kind(e.getKey()).app).thenComparing(e -> -e.getValue())).limit(room).toList();
        List<String> names = new ArrayList<>();
        int wide = 0;
        for (var e : order) {
            Kind k = kind(e.getKey());
            String amount = k.small ? " " + mb(k.bytes) : " \u00D7" + e.getValue();
            String s = clip(e.getKey().equals(FRESH) && c.w < 60 ? "new" : pretty(e.getKey()), Math.max(8, c.w / 2 - 8)) + amount;
            names.add(s);
            wide = Math.max(wide, s.length() + (growing(k, unit) ? c.w < 60 ? 2 : 16 : 0));
        }
        // A pane of darker glass, so fish swimming behind don't make the names hard to read.
        int end = names.size() * 2 + 2;
        for (int y = 1; y <= end; y++) for (int x = 1; x < wide + 5; x++) if (y > 1 && y < end || x > 1 && x < wide + 4) c.blend(x, y, 0x04101F, .42);
        int row = 1;
        for (int i = 0; i < names.size(); i++, row++) {
            Kind k = kind(order.get(i).getKey());
            c.print(2, row, "\u25CF", order.get(i).getKey().equals(FRESH) ? 0xE4F4F8 : k.color);
            c.print(4, row, names.get(i), 0xF4FBFF);
            if (growing(k, unit)) c.print(5 + names.get(i).length(), row, c.w < 60 ? "\u25B2" : "\u25B2 keeps growing", 0xFFD34D);
        }
    }

    private static String clip(String s, int max) { return s.length() <= max ? s : s.substring(0, Math.max(1, max - 1)) + "\u2026"; }

    private static String fits(int room, String... longestFirst) {
        for (String s : longestFirst) if (s.length() <= room) return s;
        return "";
    }

    private static String mb(long b) { return b < 1 << 20 ? (b >> 10) + " KB" : b >= 10L << 30 ? (b >> 30) + " GB" : b >= 1L << 30 ? String.format(Locale.ROOT, "%.1f GB", b / (double) (1L << 30)) : (b >> 20) + " MB"; }

    private void hud(Canvas c, Jvm j) {
        int rows = c.h / 2, lines = rows < 14 ? 1 : 2, row = rows - lines;
        for (int y = row * 2 - (lines - 1); y < c.h; y++) for (int x = 0; x < c.w; x++) c.blend(x, y, 0x050B18, .62);
        double part = Math.min(1, (double) j.used / Math.max(1, j.max));
        int hot = part > .85 ? 0xFF6B5E : part > .65 ? 0xFFD34D : 0x5FE3A1;
        String name = clip(j.name, Math.max(6, c.w / 3)), mem = mb(j.used) + " of " + mb(j.max);
        int x = 4 + name.length(), cells = Math.min(c.w / 6, c.w - x - mem.length() - 3);
        c.print(2, row, name, 0xFFFFFF);
        if (cells >= 4) {
            int on = Math.max(1, (int) Math.round(part * cells));
            for (int i = 0; i < cells; i++) c.print(x + i, row, "\u2588", i < on ? hot : 0x2A3850);
            x += cells + 1;
        }
        c.print(x, row, x + mem.length() < c.w ? mem : mb(j.used), hot);
        if (lines > 1) {
            String meals = "Shark visits " + visits, last = "   last meal " + mb(lastFreed);
            String s = visits == 0 ? fits(c.w - 4, "No shark yet: the garbage collector hasn't run", "No shark yet")
                    : fits(c.w - 4, meals + "   eaten " + mb(eaten) + last + " in " + lastMillis + " ms", meals + last, meals);
            c.print(2, row + 1, s, 0xB9D4E6);
            String key = "1 fish = about " + (unit(j) + (1 << 19) >> 20) + " MB";
            if (s.length() + key.length() + 6 <= c.w) c.print(c.w - key.length() - 2, row + 1, key, 0x8FB0C6);
        }
        if (j.gone) { String s = " The app has stopped. Bye! "; c.print(Math.max(0, (c.w - s.length()) / 2), rows / 2, s, 0xFFFFFF); }
    }
}
