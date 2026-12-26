package me.turbocore;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Mob;
import org.bukkit.entity.SpawnCategory;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class TurboCore extends JavaPlugin implements Listener {

    private static final SpawnCategory[] CATEGORIES = {
        SpawnCategory.MONSTER, SpawnCategory.ANIMAL, SpawnCategory.AMBIENT,
        SpawnCategory.WATER_ANIMAL, SpawnCategory.WATER_AMBIENT,
        SpawnCategory.WATER_UNDERGROUND_CREATURE, SpawnCategory.AXOLOTL
    };

    private record Original(int view, int simulation, Map<SpawnCategory, Integer> limits) {}

    private final Map<UUID, Original> originals = new HashMap<>();
    private int level = 0;
    private int healthy = 0;
    private int maxMobs;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getWorlds().forEach(this::remember);
        start();
    }

    @Override
    public void onDisable() {
        level = 0;
        Bukkit.getWorlds().forEach(this::apply);
    }

    private void start() {
        maxMobs = getConfig().getInt("max-mobs-per-chunk", 20);
        long period = Math.max(5, getConfig().getInt("check-seconds", 10)) * 20L;
        Bukkit.getScheduler().runTaskTimer(this, this::check, period, period);
    }

    private void remember(World world) {
        Map<SpawnCategory, Integer> limits = new HashMap<>();
        for (SpawnCategory c : CATEGORIES) limits.put(c, world.getSpawnLimit(c));
        originals.put(world.getUID(),
            new Original(world.getViewDistance(), world.getSimulationDistance(), limits));
    }

    private void check() {
        double mspt = Bukkit.getAverageTickTime();
        if (mspt > getConfig().getDouble("lag-mspt", 45)) {
            healthy = 0;
            if (level < 3) setLevel(level + 1, mspt);
        } else if (mspt < getConfig().getDouble("healthy-mspt", 30)) {
            if (level > 0 && ++healthy >= getConfig().getInt("healthy-checks-before-recover", 6)) {
                healthy = 0;
                setLevel(level - 1, mspt);
            }
        } else {
            healthy = 0;
        }
    }

    private void setLevel(int newLevel, double mspt) {
        level = newLevel;
        Bukkit.getWorlds().forEach(this::apply);
        getLogger().info("Optimization level " + level + " (MSPT " + Math.round(mspt) + ")");
    }

    private void apply(World world) {
        Original o = originals.get(world.getUID());
        if (o == null) return;
        String path = "levels." + level + ".";
        // Level 0 restores the originals. Other levels never raise a setting.
        int view = level == 0 ? o.view() : Math.min(o.view(), getConfig().getInt(path + "view", 6));
        int sim = level == 0 ? o.simulation()
            : Math.min(o.simulation(), getConfig().getInt(path + "simulation", 4));
        double mult = level == 0 ? 1.0 : getConfig().getDouble(path + "mob-multiplier", 0.5);
        world.setViewDistance(Math.clamp(view, 2, 32));
        world.setSimulationDistance(Math.clamp(sim, 2, 32));
        o.limits().forEach((category, limit) ->
            world.setSpawnLimit(category, (int) Math.ceil(limit * Math.min(mult, 1.0))));
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        remember(event.getWorld());
        apply(event.getWorld());
    }

    @EventHandler(ignoreCancelled = true)
    public void onWorldUnload(WorldUnloadEvent event) {
        originals.remove(event.getWorld().getUID());
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent event) {
        if (maxMobs <= 0 || event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.NATURAL) return;
        int count = 0;
        for (var entity : event.getLocation().getChunk().getEntities()) {
            if (entity instanceof Mob && ++count >= maxMobs) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            Bukkit.getScheduler().cancelTasks(this);
            start();
            Bukkit.getWorlds().forEach(this::apply);
            sender.sendMessage("TurboCore reloaded.");
            return true;
        }
        sender.sendMessage(String.format("TPS %.1f | MSPT %.1f | level %d | players %d",
            Bukkit.getTPS()[0], Bukkit.getAverageTickTime(), level, Bukkit.getOnlinePlayers().size()));
        return true;
    }
}
