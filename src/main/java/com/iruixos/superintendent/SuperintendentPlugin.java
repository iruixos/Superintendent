package com.iruixos.superintendent;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import com.iruixos.superintendent.api.SuperintendentService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

public final class SuperintendentPlugin extends JavaPlugin implements Listener, SuperintendentService {
    private MemoryMonitor memory;
    // Server thread only. Retain no Player objects and never cache an offline lookup.
    private Map<UUID, Boolean> ambientPreferences;
    private TickWindow ticks;
    private TravelAdmission admission;
    private NamespacedKey reducedAmbient;
    private boolean travelEnabled;
    private boolean warmOnStartup;
    private boolean ambientEnabled;

    @Override
    public void onEnable() {
        memory = new MemoryMonitor();
        ambientPreferences = new HashMap<>();
        saveDefaultConfig();
        travelEnabled = enabled("travel-preparation.enabled");
        warmOnStartup = travelEnabled && enabled("travel-preparation.warm-block-data");
        ambientEnabled = enabled("ambient-audience.enabled");
        ticks = new TickWindow();
        admission = new TravelAdmission(travelLimit());
        reducedAmbient = new NamespacedKey(this, "reduced_ambient");
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(SuperintendentService.class, this, this, ServicePriority.Normal);
    }

    private boolean enabled(String path) {
        Object value = getConfig().get(path, true);
        if (value instanceof Boolean flag) return flag;
        getLogger().warning("Expected true or false for " + path + ". Disabling this feature until corrected.");
        return false;
    }

    private int travelLimit() {
        Object configured = getConfig().get("travel-preparation.max-concurrent", 2);
        if (!(configured instanceof Integer || configured instanceof Long)) {
            getLogger().warning("Expected a whole number for travel-preparation.max-concurrent. Using 2.");
            return 2;
        }
        long value = ((Number) configured).longValue();
        int limit = Math.clamp(value, 1, 8);
        if (value != limit) getLogger().warning("Using travel preparation limit " + limit
                + " for configured value " + value);
        return limit;
    }

    @Override
    public void onDisable() {
        memory.close();
        ambientPreferences.clear();
        getServer().getServicesManager().unregisterAll(this);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onServerLoad(ServerLoadEvent event) {
        if (!warmOnStartup || event.getType() != ServerLoadEvent.LoadType.STARTUP) return;
        warmOnStartup = false;
        var server = getServer();
        if (!server.getPluginManager().isPluginEnabled("WayBridge") || !server.getOnlinePlayers().isEmpty()) return;

        // Paper builds its block-data cache on first use. Ask for a detached sign before players
        // join so a cold landing does not pay that cost. Never read a world or force a chunk here.
        long start = System.nanoTime();
        try {
            server.createBlockData(Material.OAK_WALL_SIGN);
            long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            getLogger().info("Prepared WayBridge sign data at startup in " + ms + " ms.");
        } catch (RuntimeException | LinkageError failure) {
            getLogger().log(Level.WARNING, "Skipping optional WayBridge sign data warm-up.", failure);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTickEnd(ServerTickEndEvent event) {
        ticks.record(event.getTickDuration());
    }

    @Override
    public Optional<Permit> tryAcquireTravelPreparation() {
        return admission.acquire(isEnabled() && travelEnabled && ticks.ready());
    }

    @Override
    public boolean isAmbientAudienceEnabled() {
        return isEnabled() && ambientEnabled;
    }

    @Override
    public boolean allowsAmbientEffects(UUID playerId) {
        if (!isEnabled()) return false;
        Boolean cached = ambientPreferences.get(playerId);
        if (cached != null) return cached;
        Player player = getServer().getPlayer(playerId);
        if (player == null || !player.isOnline()) return false;
        boolean allowed = !reduced(player);
        ambientPreferences.put(playerId, allowed);
        return allowed;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        ambientPreferences.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        ambientPreferences.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        ambientPreferences.remove(event.getPlayer().getUniqueId());
    }

    private boolean reduced(Player player) {
        return player.getPersistentDataContainer().has(reducedAmbient, PersistentDataType.BYTE);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("memory")) {
            if (!sender.hasPermission("superintendent.memory"))
                sender.sendMessage(Component.text("You need superintendent.memory to view memory diagnostics."));
            else memory.command(this, sender, args);
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("status")) {
            if (sender.hasPermission("superintendent.status")) showStatus(sender);
            else sender.sendMessage(Component.text("You need superintendent.status to view server metrics."));
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("effects")) {
            if (!(sender instanceof Player player)) sender.sendMessage("Run this command as a player to choose your effects.");
            else if (!player.hasPermission("superintendent.effects")) player.sendMessage(Component.text("You need superintendent.effects to choose effects."));
            else effectsCommand(player, args);
            return true;
        }
        if (sender.hasPermission("superintendent.status")) sender.sendMessage("/" + label + " status");
        if (sender.hasPermission("superintendent.memory")) sender.sendMessage("/" + label + " memory");
        if (sender instanceof Player && sender.hasPermission("superintendent.effects"))
            sender.sendMessage("/" + label + " effects [normal|reduced]");
        return true;
    }

    private void effectsCommand(Player player, String[] args) {
        if (args.length == 2 && args[1].equalsIgnoreCase("reduced")) {
            player.getPersistentDataContainer().set(reducedAmbient, PersistentDataType.BYTE, (byte) 1);
        } else if (args.length == 2 && args[1].equalsIgnoreCase("normal")) {
            player.getPersistentDataContainer().remove(reducedAmbient);
        } else if (args.length != 1) {
            player.sendMessage("Use /superintendent effects [normal|reduced].");
            return;
        }
        ambientPreferences.remove(player.getUniqueId());
        player.sendMessage("Your ambient effects preference is " + (reduced(player) ? "reduced." : "normal."));
        if (!ambientEnabled) player.sendMessage("The server has the ambient audience feature turned off.");
    }

    private void showStatus(CommandSender sender) {
        TickWindow.Summary summary = ticks.summarize();
        sender.sendMessage(String.format(Locale.ROOT,
                "Superintendent | Last %d ticks: p99 %.2f ms, peak %.2f ms, %d over 50 ms.",
                summary.count(), summary.p99(), summary.peak(), summary.overBudget()));
        TravelAdmission.Stats stats = admission.stats();
        String state = "disabled";
        if (travelEnabled) {
            if (!ticks.ready()) state = "waiting for healthy ticks";
            else state = stats.active() == stats.limit() ? "at capacity" : "ready";
        }
        sender.sendMessage("Travel preparation " + state + ". Active " + stats.active() + "/" + stats.limit()
                + ", granted " + stats.granted() + ", declined " + stats.declined() + " since enable.");
        sender.sendMessage("Targeted ambient effects " + (ambientEnabled ? "enabled." : "disabled."));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> choices = new ArrayList<>();
        if (args.length == 1) {
            if (sender.hasPermission("superintendent.memory")) choices.add("memory");
            if (sender.hasPermission("superintendent.status")) choices.add("status");
            if (sender instanceof Player && sender.hasPermission("superintendent.effects")) choices.add("effects");
        } else if (args.length > 1 && args[0].equalsIgnoreCase("memory") && sender.hasPermission("superintendent.memory")) {
            if (args.length == 2) choices.addAll(List.of("start", "stop", "history", "show", "1"));
            if (args.length == 3 && args[1].equalsIgnoreCase("show")) choices.addAll(memory.names());
            if (args.length == 3 && args[1].equalsIgnoreCase("start")) choices.addAll(List.of("30", "120", "600"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("effects")
                && sender instanceof Player && sender.hasPermission("superintendent.effects")) {
            choices.addAll(List.of("normal", "reduced"));
        }
        if (choices.isEmpty()) return choices;
        String prefix = args[args.length - 1];
        choices.removeIf(choice -> !choice.regionMatches(true, 0, prefix, 0, prefix.length()));
        return choices;
    }
}
