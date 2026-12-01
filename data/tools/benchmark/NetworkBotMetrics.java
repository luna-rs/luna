package io.luna;

import com.sun.management.OperatingSystemMXBean;
import io.luna.game.model.World;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.util.Locale;

/**
 * Records server-side load from the disposable NetworkBot fixture.
 *
 * @author lare96
 */
public final class NetworkBotMetrics {
    public static volatile boolean enabled;
    private static long previousTick;

    public static void tick(World world, long started, long work) {
        if (!enabled) return;
        long gap = previousTick == 0 ? 0 : started - previousTick;
        previousTick = started;
        int players = 0;
        int bots = 0;
        for (var player : world.getPlayers()) {
            if (player.isBot()) bots++;
            else players++;
        }
        System.out.printf(Locale.ROOT, "NETWORK_BOT_TICK,%d,%d,%d,%d,%d,%d%n",
                System.currentTimeMillis(), gap, players, bots, work, world.getCurrentTick());
    }

    static void startResourceSampling() {
        var os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        var memory = ManagementFactory.getMemoryMXBean();
        var threads = ManagementFactory.getThreadMXBean();
        var collectors = ManagementFactory.getGarbageCollectorMXBeans();
        var direct = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream()
                .filter(pool -> pool.getName().equals("direct")).findFirst().orElseThrow();
        Thread.ofPlatform().daemon().name("NetworkBotResourceSampler").start(() -> {
            try {
                while (true) {
                    System.out.printf(Locale.ROOT, "NETWORK_BOT_RESOURCE,%d,%d,%d,%d,%d,%d,%d,%d%n",
                            System.currentTimeMillis(), os.getProcessCpuTime(), memory.getHeapMemoryUsage().getUsed(),
                            memory.getHeapMemoryUsage().getCommitted(), direct.getMemoryUsed(), threads.getThreadCount(),
                            collectors.stream().mapToLong(gc -> Math.max(0, gc.getCollectionCount())).sum(),
                            collectors.stream().mapToLong(gc -> Math.max(0, gc.getCollectionTime())).sum());
                    Thread.sleep(1000);
                }
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
            }
        });
    }
}
