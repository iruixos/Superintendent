package com.iruixos.superintendent;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

/** Commands and plugin discovery stay on the server thread. Only a finished snapshot crosses back. */
final class MemoryMonitor {
    private static final int HISTORY_LIMIT = 6;
    private static final String EMPTY = "No completed capture. Use /superintendent memory start.";
    private static final String FAILURE = "Capture failed. Check JFR availability, temporary storage and the server log.";

    @FunctionalInterface
    interface Capture {
        MemoryReport run(Map<String, Class<?>> plugins, int seconds, Path folder, CountDownLatch stop) throws Exception;
    }

    private static final class Session {
        final CountDownLatch stop = new CountDownLatch(1);
        final long deadline;
        Thread worker;

        Session(int seconds) {
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        }

        String progress() {
            long left = Math.ceilDiv(deadline - System.nanoTime(), TimeUnit.SECONDS.toNanos(1));
            return stop.getCount() == 0 || left <= 0 ? "Finalizing sample…"
                    : "Sampling, about " + left + "s remaining. End early with /superintendent memory stop.";
        }
    }

    private record Results(MemoryReport report, List<String> history, boolean failed) {
        static final Results EMPTY = new Results(null, List.of(), false);

        Results append(MemoryReport sample, int players) {
            var entries = new ArrayList<>(history);
            if (entries.size() == HISTORY_LIMIT) entries.removeFirst();
            entries.add(sample.trend(players));
            return new Results(sample, List.copyOf(entries), false);
        }
    }

    private final Capture capture;
    private volatile Session active;
    private volatile Results results = Results.EMPTY;

    MemoryMonitor() {
        this((plugins, seconds, folder, stop) -> MemoryCapture.run(plugins, seconds, folder, stop));
    }

    MemoryMonitor(Capture capture) {
        this.capture = capture;
    }

    List<String> names() {
        MemoryReport last = results.report();
        return last == null ? List.of() : last.names();
    }

    void command(Plugin owner, CommandSender sender, String[] args) {
        if ((args.length == 2 || args.length == 3) && args[1].equalsIgnoreCase("start")) {
            start(owner, sender, args.length == 3 ? number(args[2]) : 120);
            return;
        }
        Session session = active;
        Results snapshot = results;
        if (args.length == 2 && args[1].equalsIgnoreCase("stop")) {
            if (session == null) sender.sendMessage("No active memory capture.");
            else {
                session.stop.countDown();
                sender.sendMessage("Finishing the sample. Check /superintendent memory shortly.");
            }
            return;
        }
        if (args.length == 2 && args[1].equalsIgnoreCase("history")) {
            if (snapshot.history().isEmpty()) sender.sendMessage(EMPTY);
            else {
                sender.sendMessage("Recent JVM heap samples, oldest first. Compare similar workloads and durations.");
                snapshot.history().forEach(sender::sendMessage);
                sender.sendMessage("A sustained rise after warm-up warrants investigation. Caches can grow too.");
            }
            return;
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("show")) {
            if (snapshot.report() == null) sender.sendMessage(EMPTY);
            else snapshot.report().detail(args[2]).forEach(line -> sender.sendMessage(Component.text(line)));
            return;
        }
        int page = args.length == 1 ? 1 : number(args[1]);
        if (args.length > 2 || page < 1) {
            sender.sendMessage("/superintendent memory [start [30-600]|stop|history|show <plugin>|<page>]");
            return;
        }
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        sender.sendMessage("JVM heap now " + MemoryReport.size(heap.getUsed()) + " / "
                + MemoryReport.size(heap.getMax()) + " max. Plugins share this heap.");
        if (session != null) sender.sendMessage(session.progress());
        else if (snapshot.failed()) sender.sendMessage(FAILURE);
        if (snapshot.report() != null) {
            snapshot.report().lines(page).forEach(line -> sender.sendMessage(Component.text(line)));
            sender.sendMessage("Compare post-GC lows with /superintendent memory history");
        }
        if (session == null) sender.sendMessage("Run /superintendent memory start 120 to sample for two minutes.");
    }

    private void start(Plugin owner, CommandSender sender, int seconds) {
        if (seconds < 30 || seconds > 600) {
            sender.sendMessage("Choose 30 to 600 seconds for /superintendent memory start.");
            return;
        }
        if (active != null) {
            sender.sendMessage("A capture is already running or finishing. Use /superintendent memory.");
            return;
        }
        Map<String, Class<?>> plugins = new LinkedHashMap<>();
        for (Plugin plugin : owner.getServer().getPluginManager().getPlugins()) {
            if (plugin.isEnabled()) plugins.put(plugin.getName(), plugin.getClass());
        }
        int players = owner.getServer().getOnlinePlayers().size();
        Logger logger = owner.getLogger();
        Path folder = owner.getDataFolder().toPath();
        Session session = new Session(seconds);
        try {
            session.worker = Thread.ofPlatform().daemon().inheritInheritableThreadLocals(false)
                    .name("Superintendent-memory")
                    .unstarted(() -> sample(session, plugins, seconds, players, folder, logger));
            active = session;
            session.worker.start();
        } catch (RuntimeException | LinkageError failure) {
            active = null;
            logger.log(Level.WARNING, FAILURE, failure);
            sender.sendMessage(FAILURE);
            return;
        }
        sender.sendMessage("Starting a " + seconds + "s sample. Run /superintendent memory for results.");
    }

    private void sample(Session session, Map<String, Class<?>> plugins, int seconds, int players,
                        Path folder, Logger logger) {
        try {
            var report = capture.run(plugins, seconds, folder, session.stop);
            if (publish(session, results.append(report, players))) {
                logger.info("Memory sample complete. Use /superintendent memory for results.");
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
        } catch (Exception | LinkageError failure) {
            if (publish(session, new Results(results.report(), results.history(), true))) {
                logger.log(Level.WARNING, FAILURE, failure);
            }
        } finally {
            synchronized (this) {
                if (active == session) active = null;
            }
        }
    }

    private synchronized boolean publish(Session session, Results next) {
        if (active != session) return false;
        results = next;
        active = null;
        return true;
    }

    private static int number(String value) {
        try { return Integer.parseInt(value); }
        catch (NumberFormatException invalid) { return -1; }
    }

    synchronized void close() {
        Session session = active;
        active = null;
        results = Results.EMPTY;
        if (session != null) session.worker.interrupt();
    }
}
