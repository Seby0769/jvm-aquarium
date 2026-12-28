package aquarium;

/** Pixel art, all facing right. d back, b body, l belly, s stripe, f fin, e eye, w white, m mouth. */
final class Art {
    static final String[] FRY = {
            "f..dd..",
            "ffbbbeb",
            "f..ll.."};

    static final String[][] FISH = {{
            "....fff.....",
            "f..ddddddd..",
            "ff.dbbbbbbd.",
            ".ffbbbbbbeb.",
            "ff.bbbfbbbbb",
            "f..lllllll..",
            "....ff......"}, {
            "....ff....",
            "...fdd....",
            "f.fdsdds..",
            "ffddsddsd.",
            ".fbbsbbseb",
            "ffbbsbbsb.",
            "f.flsllb..",
            "...fll....",
            "....ff...."}, {
            "f....ffff....",
            "ff.ddddddddd.",
            ".fsssssssssew",
            "ff.bbbbbbbbb.",
            "f....llll...."}, {
            ".....ff.....",
            "f...dddddd..",
            "ff.dwbbwbbd.",
            ".ffbwbbwbbeb",
            "ff.bwbbwbbb.",
            "f...llllll..",
            ".....ff....."}};

    static final String[] SHARK = {
            "...............dd...................",
            "..............ddd...................",
            "d............dddd...................",
            "dd..........ddddd...................",
            ".dd.....ddddddddddddddd.............",
            ".ddd.dddddddddddddddddddddddd.......",
            "..ddddddddddddddddddddddddddddddd...",
            "..dddddddddddddddddddkdkdddddedddd..",
            ".ddddbbbbbbbbbbbbbbbbkdkdbbbbbbbbbbb",
            ".dd...llllllllllllllllllllmmmmmmmm..",
            "dd.......llllllllllllllllllllll.....",
            "d...........dddlllllll..............",
            "............dddd....................",
            ".............ddd...................."};

    static final String[] SHARK_BITE = {
            "...............dd...................",
            "..............ddd...................",
            "d............dddd...................",
            "dd..........ddddd...................",
            ".dd.....ddddddddddddddd.............",
            ".ddd.ddddddddddddddddddddddddddd....",
            "..ddddddddddddddddddddddddddedddddd.",
            "..dddddddddddddddddddkdkddddddwdwdw.",
            ".ddddbbbbbbbbbbbbbbbbkdkbbmmmmmmmm..",
            ".dd...lllllllllllllllllllmmmmmmm....",
            "dd.......lllllllllllllllllwlwlwll...",
            "d...........dddlllllllllllllll......",
            "............dddd....................",
            ".............ddd...................."};

    static final String[] SMALL_SHARK = {
            ".........dd............",
            "d.......ddd............",
            "dd....ddddddddddd......",
            ".dddddddddddddddddddd..",
            ".ddbbbbbbbbbbkbbbedddd.",
            "dd..lllllllllllbbbbbbbb",
            "d.......ddlllllllmmmmm.",
            "........dd....llll....."};

    static final String[] SMALL_SHARK_BITE = {
            ".........dd............",
            "d.......ddd............",
            "dd....dddddddddddd.....",
            ".ddddddddddddddddddddd.",
            ".ddbbbbbbbbbbkbbbedwdw.",
            "dd..llllllllllbmmmmmm..",
            "d.......ddllllllmmmm...",
            "........dd...llllwlwl.."};

    /** b wood, g gold, k lock, h dark inside. */
    static final String[] CHEST = {
            ".........",
            ".bbbbbbb.",
            "bbbbbbbbb",
            "ggggkgggg",
            "bbbbkbbbb",
            "bbbbbbbbb"};

    static final String[] CHEST_OPEN = {
            "bbbbbbbbb",
            "bhhhhhhhb",
            ".hgwgghg.",
            "ggggkgggg",
            "bbbbkbbbb",
            "bbbbbbbbb"};

    static int width(String[] a) { return a[0].length(); }

    static String[] twice(String[] a) {
        int h = a.length, w = a[0].length();
        String[] out = new String[h * 2];
        for (int y = 0; y < h; y++) {
            StringBuilder p = new StringBuilder(), q = new StringBuilder();
            for (int x = 0; x < w; x++) {
                char c = a[y].charAt(x), up = at(a, x, y - 1), dn = at(a, x, y + 1), lf = at(a, x - 1, y), rt = at(a, x + 1, y);
                boolean eye = c == 'e';
                p.append(!eye && lf == up && lf != dn && up != rt ? up : c).append(!eye && up == rt && up != lf && rt != dn ? rt : c);
                q.append(!eye && dn == lf && dn != rt && lf != up ? lf : c).append(!eye && rt == dn && rt != up && dn != lf ? rt : c);
            }
            out[y * 2] = p.toString(); out[y * 2 + 1] = q.toString();
        }
        return out;
    }

    private static char at(String[] a, int x, int y) { return y < 0 || y >= a.length || x < 0 || x >= a[0].length() ? '.' : a[y].charAt(x); }
}
