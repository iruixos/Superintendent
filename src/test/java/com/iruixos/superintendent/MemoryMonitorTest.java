package com.iruixos.superintendent;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MemoryMonitorTest {
    private final Plugin owner = mock(Plugin.class);
    private final Plugin disabled = mock(Plugin.class);
    private final Server server = mock(Server.class);
    private final Logger log = mock(Logger.class);
    private final CommandSender sender = mock(CommandSender.class);
    private MemoryMonitor monitor;

    @BeforeEach void setUp(@TempDir Path dir) {
        var manager = mock(PluginManager.class);
        when(owner.getDataFolder()).thenReturn(dir.toFile());
        when(owner.getLogger()).thenReturn(log);
        when(owner.getName()).thenReturn("Fixture");
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(manager);
        when(manager.getPlugins()).thenReturn(new Plugin[]{owner, disabled});
    }

    @AfterEach void shutdown() {
        if (monitor != null) monitor.close();
    }

    private static MemoryReport report(int id) {
        return new MemoryReport(Instant.EPOCH.plusSeconds(id), 30, List.of(
                new MemoryReport.Row("WayBridge", 512, 700, 2, 0, 0, 0, "")),
                0, 1, 300, 300, 300, false);
    }

    private void command(String... args) {
        monitor.command(owner, sender, args);
    }

    @Test void refusesBadDurationsBeforeDiscovery() {
        monitor = new MemoryMonitor();
        for (var seconds : List.of("29", "601", "-1", "oops", "9999999999999")) {
            command("memory", "start", seconds);
        }
        verify(sender, times(5)).sendMessage(contains("30 to 600"));
        verify(server, never()).getPluginManager();
        command("memory", "stop");
        verify(sender).sendMessage("No active memory capture.");
    }

    @Test void oneWorkerPerCaptureAndStopFinishesEarly() throws Exception {
        var entered = new CountDownLatch(1);
        monitor = new MemoryMonitor((plugins, seconds, folder, stop) -> {
            entered.countDown();
            if (seconds != 120 || !List.copyOf(plugins.keySet()).equals(List.of("Fixture"))) {
                throw new IOException("Unexpected capture input");
            }
            if (!stop.await(5, TimeUnit.SECONDS)) throw new IOException("Did not stop");
            return report(1);
        });
        command("memory", "start");
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        command("memory", "start", "30");
        verify(sender).sendMessage(contains("already running"));
        command("memory");
        verify(sender).sendMessage(contains("Sampling"));
        command("memory", "stop");
        verify(log, timeout(5000)).info(contains("complete"));
        assertEquals(List.of("WayBridge"), monitor.names());
        command("memory", "show", "waybridge");
        verify(sender).sendMessage(argThat((TextComponent text) ->
                text.content().contains("WayBridge |")));
    }

    @Test void onlySixSuccessfulSummariesSurviveAndFailureIsRecoverable() {
        var sequence = new AtomicInteger();
        monitor = new MemoryMonitor((plugins, seconds, folder, stop) -> {
            int n = sequence.incrementAndGet();
            if (n == 8) throw new NoClassDefFoundError("Unavailable JFR");
            return report(n);
        });
        for (int i = 1; i <= 7; i++) {
            command("memory", "start", "30");
            verify(log, timeout(5000).times(i)).info(contains("complete"));
        }
        command("memory", "start", "30");
        verify(log, timeout(5000)).log(eq(Level.WARNING), contains("Capture failed"), any(Throwable.class));
        command("memory");
        verify(sender).sendMessage(contains("Capture failed"));
        verify(sender).sendMessage(argThat((TextComponent text) ->
                text.content().contains("Last sample 1970-01-01T00:00:07Z")));
        command("memory", "history");
        verify(sender, times(6)).sendMessage(contains("online at start"));
        verify(sender, never()).sendMessage(contains("00:00:01Z"));
        command("memory", "start", "600");
        verify(log, timeout(5000).times(8)).info(contains("complete"));
        clearInvocations(sender);
        command("memory");
        verify(sender, never()).sendMessage(contains("Capture failed"));
        verify(sender).sendMessage(argThat((TextComponent text) ->
                text.content().contains("Last sample 1970-01-01T00:00:09Z")));
    }

    @Test void shutdownCancelsAndRejectsEvenALateResult() throws Exception {
        var entered = new CountDownLatch(1);
        var worker = new java.util.concurrent.atomic.AtomicReference<Thread>();
        monitor = new MemoryMonitor((plugins, seconds, folder, stop) -> {
            worker.set(Thread.currentThread());
            entered.countDown();
            try {
                stop.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException expected) {
                return report(3);
            }
            throw new IOException("Expected cancellation");
        });
        command("memory", "start");
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        monitor.close();
        worker.get().join(5000);
        assertFalse(worker.get().isAlive());
        assertTrue(monitor.names().isEmpty());
        verifyNoInteractions(log);
        command("memory", "history");
        verify(sender).sendMessage(contains("No completed capture"));
    }
}
