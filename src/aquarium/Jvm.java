package aquarium;

import com.sun.management.GarbageCollectionNotificationInfo;
import com.sun.tools.attach.VirtualMachine;
import com.sun.tools.attach.VirtualMachineDescriptor;

import javax.management.*;
import javax.management.openmbean.CompositeData;
import javax.management.remote.*;
import java.lang.management.*;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Reads real memory and garbage collection data from another running JVM. */
final class Jvm implements AutoCloseable {
    record Gc(String name, boolean major, long freed, long after, long millis) {}
    record Census(Map<String, Long> bytes, long total, long tookMillis) {}

    final String name;
    final ConcurrentLinkedQueue<Gc> gcs = new ConcurrentLinkedQueue<>();
    volatile long used, max;
    volatile Census census = new Census(Map.of(), 0, 0);
    volatile boolean gone;

    private final JMXConnector connector;
    private final MBeanServerConnection server;
    private final MemoryMXBean memory;
    private final Set<String> heapPools = new HashSet<>();
    private volatile boolean closed;
    private volatile boolean countSoon = true;

    static List<VirtualMachineDescriptor> running() {
        String self = String.valueOf(ProcessHandle.current().pid());
        return VirtualMachine.list().stream().filter(v -> !v.id().equals(self)).toList();
    }

    Jvm(String pid, String name) throws Exception {
        this.name = name;
        VirtualMachine vm = VirtualMachine.attach(pid);
        String url;
        try { url = vm.startLocalManagementAgent(); } finally { vm.detach(); }
        connector = JMXConnectorFactory.connect(new JMXServiceURL(url));
        server = connector.getMBeanServerConnection();
        memory = ManagementFactory.getPlatformMXBean(server, MemoryMXBean.class);
        for (MemoryPoolMXBean p : ManagementFactory.getPlatformMXBeans(server, MemoryPoolMXBean.class))
            if (p.getType() == MemoryType.HEAP) heapPools.add(p.getName());
        for (GarbageCollectorMXBean gc : ManagementFactory.getPlatformMXBeans(server, GarbageCollectorMXBean.class))
            server.addNotificationListener(gc.getObjectName(), this::onGc, null, null);
        poll();
        Thread t = new Thread(this::loop, "jvm-reader");
        t.setDaemon(true);
        t.start();
    }

    private void onGc(Notification n, Object handback) {
        if (!GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION.equals(n.getType())) return;
        var info = GarbageCollectionNotificationInfo.from((CompositeData) n.getUserData());
        if (info.getGcName().contains("Concurrent")) return; // G1's background marking, which frees nothing itself
        long before = heap(info.getGcInfo().getMemoryUsageBeforeGc()), after = heap(info.getGcInfo().getMemoryUsageAfterGc());
        if (before == 0 && after == 0) return; // ZGC reports its pauses separately, with no memory figures
        gcs.add(new Gc(info.getGcName(), info.getGcAction().contains("major"), Math.max(0, before - after), after, info.getGcInfo().getDuration()));
        countSoon = true;
    }

    private long heap(Map<String, MemoryUsage> pools) {
        long sum = 0;
        for (var e : pools.entrySet()) if (heapPools.contains(e.getKey())) sum += e.getValue().getUsed();
        return sum;
    }

    private void poll() {
        MemoryUsage u = memory.getHeapMemoryUsage();
        used = u.getUsed();
        max = u.getMax() > 0 ? u.getMax() : u.getCommitted();
    }

    private void loop() {
        long next = 0;
        while (!closed) {
            try {
                poll();
                long now = System.currentTimeMillis();
                if (now >= next && countSoon || now >= next + 3000) {
                    countSoon = false;
                    census = count();
                    // Counting briefly pauses the app, so keep it under about 2% of its time.
                    next = System.currentTimeMillis() + Math.max(1000, census.tookMillis * 50);
                }
                Thread.sleep(150);
            } catch (Exception e) {
                gone = true;
                return;
            }
        }
    }

    /** "-all" counts every object without forcing a garbage collection. */
    private Census count() throws Exception {
        long t = System.nanoTime();
        String text = (String) server.invoke(new ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram",
                new Object[]{new String[]{"-all"}}, new String[]{String[].class.getName()});
        long took = (System.nanoTime() - t) / 1_000_000, total = 0;
        Map<String, Long> bytes = new HashMap<>();
        for (String line : text.split("\\R")) {
            String[] p = line.trim().split("\\s+");
            if (p.length < 4 || !p[0].endsWith(":") || p[3].contains("FillerElement") || p[3].contains("FillerObject")) continue;
            long b = Long.parseLong(p[2]);
            bytes.merge(p[3], b, Long::sum);
            total += b;
        }
        return new Census(bytes, total, took);
    }

    @Override public void close() {
        closed = true;
        try { connector.close(); } catch (Exception ignored) { }
    }
}
