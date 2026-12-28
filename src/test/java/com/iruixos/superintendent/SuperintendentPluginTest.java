package com.iruixos.superintendent;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import com.iruixos.superintendent.api.SuperintendentService;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SuperintendentPluginTest {
    private final SuperintendentPlugin plugin = mock(SuperintendentPlugin.class, CALLS_REAL_METHODS);
    private final Server server = mock(Server.class);
    private final PluginManager plugins = mock(PluginManager.class);
    private final ServicesManager services = mock(ServicesManager.class);
    private final YamlConfiguration config = new YamlConfiguration();
    private final Logger logger = mock(Logger.class);
    private final Player player = mock(Player.class);
    private final UUID id = UUID.randomUUID();
    private final PersistentDataContainer data = mock(PersistentDataContainer.class);
    private final NamespacedKey key = new NamespacedKey("superintendent", "reduced_ambient");

    @BeforeEach void setUp() {
        doNothing().when(plugin).saveDefaultConfig();
        doReturn(server).when(plugin).getServer();
        doReturn("Superintendent").when(plugin).getName();
        doReturn("superintendent").when(plugin).namespace();
        doReturn(config).when(plugin).getConfig();
        doReturn(true).when(plugin).isEnabled();
        doReturn(logger).when(plugin).getLogger();
        when(server.getPluginManager()).thenReturn(plugins);
        when(server.getServicesManager()).thenReturn(services);
        when(server.getPlayer(id)).thenReturn(player);
        when(player.isOnline()).thenReturn(true);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getPersistentDataContainer()).thenReturn(data);
        when(player.hasPermission("superintendent.effects")).thenReturn(true);
    }

    private void ticks(int count, double ms) {
        var event = mock(ServerTickEndEvent.class);
        when(event.getTickDuration()).thenReturn(ms);
        for (int i = 0; i < count; i++) plugin.onTickEnd(event);
    }

    private void command(CommandSender sender, String... args) {
        assertTrue(plugin.onCommand(sender, null, "superintendent", args));
    }

    private static ServerLoadEvent loadEvent(ServerLoadEvent.LoadType type) {
        var event = mock(ServerLoadEvent.class);
        when(event.getType()).thenReturn(type);
        return event;
    }

    @Test void warmsOneDetachedSignOnlyAtStartupWithWayBridge() {
        when(plugins.isPluginEnabled("WayBridge")).thenReturn(true);
        plugin.onEnable();
        plugin.onServerLoad(loadEvent(ServerLoadEvent.LoadType.RELOAD));
        verify(server, never()).createBlockData(any(Material.class));
        plugin.onServerLoad(loadEvent(ServerLoadEvent.LoadType.STARTUP));
        plugin.onServerLoad(loadEvent(ServerLoadEvent.LoadType.STARTUP));
        verify(server).createBlockData(Material.OAK_WALL_SIGN);
        verify(server, never()).getWorlds();
    }

    @Test void noWarmupForStandaloneOrDisabledInstallations() {
        var startup = loadEvent(ServerLoadEvent.LoadType.STARTUP);
        plugin.onEnable();
        plugin.onServerLoad(startup);
        plugin.onDisable();
        when(plugins.isPluginEnabled("WayBridge")).thenReturn(true);
        config.set("travel-preparation.warm-block-data", false);
        plugin.onEnable();
        plugin.onServerLoad(startup);
        plugin.onDisable();
        config.set("travel-preparation.warm-block-data", true);
        config.set("travel-preparation.enabled", false);
        plugin.onEnable();
        plugin.onServerLoad(startup);
        verify(server, never()).createBlockData(any(Material.class));
    }

    @Test void warmupSkipsOnlinePlayers() {
        when(plugins.isPluginEnabled("WayBridge")).thenReturn(true);
        doReturn(List.of(player)).when(server).getOnlinePlayers();
        plugin.onEnable();
        plugin.onServerLoad(loadEvent(ServerLoadEvent.LoadType.STARTUP));
        verify(server, never()).createBlockData(any(Material.class));
    }

    @Test void warmupFailureLeavesTravelServiceAvailable() {
        when(plugins.isPluginEnabled("WayBridge")).thenReturn(true);
        when(server.createBlockData(Material.OAK_WALL_SIGN)).thenThrow(new IllegalStateException("fixture"));
        plugin.onEnable();
        plugin.onServerLoad(loadEvent(ServerLoadEvent.LoadType.STARTUP));
        ticks(20, 10);
        plugin.tryAcquireTravelPreparation().orElseThrow().close();
        verify(logger).log(eq(java.util.logging.Level.WARNING), contains("warm-up"), any(Throwable.class));
    }

    @Test void serviceWaitsForHealthyTicksAndReleasesOnDisable() {
        plugin.onEnable();
        verify(services).register(SuperintendentService.class, plugin, plugin, ServicePriority.Normal);
        assertTrue(plugin.isAmbientAudienceEnabled());
        assertTrue(plugin.tryAcquireTravelPreparation().isEmpty());
        ticks(20, 40);
        var first = plugin.tryAcquireTravelPreparation().orElseThrow();
        var second = plugin.tryAcquireTravelPreparation().orElseThrow();
        assertTrue(plugin.tryAcquireTravelPreparation().isEmpty());
        var admin = mock(CommandSender.class);
        when(admin.hasPermission("superintendent.status")).thenReturn(true);
        command(admin, "status");
        verify(admin).sendMessage(contains("at capacity. Active 2/2"));
        ticks(1, 45);
        first.close();
        assertTrue(plugin.tryAcquireTravelPreparation().isEmpty());
        ticks(20, 10);
        var next = plugin.tryAcquireTravelPreparation().orElseThrow();
        plugin.onDisable();
        doReturn(false).when(plugin).isEnabled();
        verify(services).unregisterAll(plugin);
        second.close();
        next.close();
        assertTrue(plugin.tryAcquireTravelPreparation().isEmpty());
        assertFalse(plugin.isAmbientAudienceEnabled());
        assertFalse(plugin.allowsAmbientEffects(id));
    }

    @Test void invalidFlagsDisableOnlyTheirFeatureAndLargeLimitsClampBeforeNarrowing() {
        config.set("travel-preparation.enabled", "invalid");
        config.set("ambient-audience.enabled", false);
        config.set("travel-preparation.max-concurrent", 4294967297L);
        plugin.onEnable();
        ticks(20, 1);
        assertTrue(plugin.tryAcquireTravelPreparation().isEmpty());
        assertFalse(plugin.isAmbientAudienceEnabled());
        verify(logger).warning(contains("travel-preparation.enabled"));
        verify(logger).warning(contains("limit 8"));
        command(player, "effects", "reduced");
        verify(data).set(key, PersistentDataType.BYTE, (byte) 1);
        verify(player).sendMessage(contains("turned off"));
    }

    @Test void repeatedGateChecksReadStorageOnceAndCommandsTakeEffectImmediately() {
        plugin.onEnable();
        for (int i = 0; i < 100; i++) assertTrue(plugin.allowsAmbientEffects(id));
        verify(server).getPlayer(id);
        verify(data).has(key, PersistentDataType.BYTE);
        when(data.has(key, PersistentDataType.BYTE)).thenReturn(true);
        command(player, "effects", "reduced");
        verify(data).set(key, PersistentDataType.BYTE, (byte) 1);
        for (int i = 0; i < 100; i++) assertFalse(plugin.allowsAmbientEffects(id));
        when(data.has(key, PersistentDataType.BYTE)).thenReturn(false);
        command(player, "effects", "normal");
        verify(data).remove(key);
        assertTrue(plugin.allowsAmbientEffects(id));
        verify(server, times(3)).getPlayer(id);
    }

    @Test void storedPreferenceSurvivesReconnectionAndOfflineLookupsAreNeverCached() {
        plugin.onEnable();
        assertTrue(plugin.allowsAmbientEffects(id));
        var quit = mock(PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(player);
        plugin.onQuit(quit);
        when(server.getPlayer(id)).thenReturn(null);
        assertFalse(plugin.allowsAmbientEffects(id));
        when(server.getPlayer(id)).thenReturn(player);
        when(data.has(key, PersistentDataType.BYTE)).thenReturn(true);
        assertFalse(plugin.allowsAmbientEffects(id));
        var join = mock(PlayerJoinEvent.class);
        when(join.getPlayer()).thenReturn(player);
        plugin.onJoin(join);
        assertFalse(plugin.allowsAmbientEffects(id));
        when(data.has(key, PersistentDataType.BYTE)).thenReturn(false);
        var respawn = mock(PlayerRespawnEvent.class);
        when(respawn.getPlayer()).thenReturn(player);
        plugin.onRespawn(respawn);
        assertTrue(plugin.allowsAmbientEffects(id));
        verify(server, times(5)).getPlayer(id);
    }

    @Test void ordinaryPlayersCannotCaptureViewOrCompleteAdminCommands() {
        plugin.onEnable();
        assertEquals(List.of("effects"), plugin.onTabComplete(player, null, "", new String[]{""}));
        assertEquals(List.of(), plugin.onTabComplete(player, null, "", new String[]{"memory", ""}));
        command(player, "status");
        command(player, "memory", "start");
        verify(player).sendMessage(Component.text("You need superintendent.status to view server metrics."));
        verify(player).sendMessage(Component.text("You need superintendent.memory to view memory diagnostics."));
        verify(server, never()).getOnlinePlayers();
        when(player.hasPermission("superintendent.effects")).thenReturn(false);
        command(player, "effects", "reduced");
        verify(player).sendMessage(Component.text("You need superintendent.effects to choose effects."));
        verifyNoInteractions(data);
    }
}
