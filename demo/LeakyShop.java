import java.util.*;

/** A pretend online shop. Orders come and go; with "leak", sessions are never forgotten. */
public class LeakyShop {
    static class Order { long id, a, b, c, d, e, f, g, h, i, j, k; CartItem[] items; }
    static class CartItem { long sku, price, qty, a, b, c, d, e; }
    static class Customer { long id, a, b, c, d, e, f, g, h, i; }
    static class Session { long user, a, b, c, d, e, f, g, h, i, j, k, l, m; }

    static final List<Session> SESSIONS = new ArrayList<>();
    static final Customer[] CUSTOMERS = new Customer[120_000];
    static final ArrayDeque<Order> RECENT = new ArrayDeque<>();

    public static void main(String[] args) throws Exception {
        boolean leak = args.length == 0 || !args[0].equals("healthy");
        // Started by the aquarium? Then stop when it does, even if it was closed abruptly.
        if (args.length > 1) ProcessHandle.of(Long.parseLong(args[1])).ifPresentOrElse(p -> p.onExit().thenRun(() -> System.exit(0)), () -> System.exit(0));
        for (int i = 0; i < CUSTOMERS.length; i++) CUSTOMERS[i] = new Customer();
        for (long tick = 0; ; tick++) {
            for (int n = 0; n < 1500; n++) {
                Order o = new Order();
                o.id = tick;
                o.items = new CartItem[4];
                for (int i = 0; i < 4; i++) o.items[i] = new CartItem();
                RECENT.add(o);
                if (RECENT.size() > 25_000) RECENT.poll();
            }
            if (leak && SESSIONS.size() < 1_150_000) for (int n = 0; n < 700; n++) SESSIONS.add(new Session());
            Thread.sleep(40);
        }
    }
}
