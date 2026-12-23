package de.ryze;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class RyzeCombat extends JavaPlugin implements Listener {
    /** Spieler -> (Gegner -> Zeitpunkt, an dem der Kampf endet) */
    private final Map<UUID, Map<UUID, Long>> combat = new HashMap<>();
    /** Wer hat welchen End-Kristall zuletzt geschlagen */
    private final Map<UUID, UUID> crystals = new HashMap<>();
    private NamespacedKey logged;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        logged = new NamespacedKey(this, "combatlog");
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 20, 10);
    }

    private void tick() {
        long now = System.currentTimeMillis();
        combat.entrySet().removeIf(entry -> {
            Map<UUID, Long> enemies = entry.getValue();
            enemies.values().removeIf(end -> end <= now);
            Player p = Bukkit.getPlayer(entry.getKey());
            if (enemies.isEmpty()) {
                if (p != null) {
                    p.sendActionBar(Component.empty());
                    p.sendMessage("§aDu bist nicht mehr im Kampf.");
                }
                return true;
            }
            long end = enemies.values().stream().mapToLong(Long::longValue).max().orElse(now);
            if (p != null) p.sendActionBar(Component.text("§cCombat §7» §f" + ((end - now + 999) / 1000) + "s"));
            return false;
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void damage(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof EnderCrystal crystal) {
            Player hitter = attacker(e.getDamager());
            if (hitter != null) crystals.put(crystal.getUniqueId(), hitter.getUniqueId());
            return;
        }
        if (!(e.getEntity() instanceof Player victim)) return;
        Player attacker = attacker(e.getDamager());
        if (attacker == null || attacker.equals(victim)) return;
        if (!fights(victim) || !fights(attacker)) return;
        tag(victim, attacker);
        tag(attacker, victim);
    }

    private static boolean fights(Player p) {
        return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
    }

    private Player attacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) return p;
        if (damager instanceof AreaEffectCloud cloud && cloud.getSource() instanceof Player p) return p;
        if (damager instanceof Tameable pet && pet.getOwner() instanceof Player p) return p;
        if (damager instanceof EnderCrystal) {
            UUID id = crystals.get(damager.getUniqueId());
            return id == null ? null : Bukkit.getPlayer(id);
        }
        return null;
    }

    private void tag(Player p, Player enemy) {
        if (!combat.containsKey(p.getUniqueId()))
            p.sendMessage("§cDu bist im Kampf! Nicht ausloggen.");
        long end = System.currentTimeMillis() + getConfig().getLong("sekunden", 20) * 1000;
        combat.computeIfAbsent(p.getUniqueId(), id -> new HashMap<>()).put(enemy.getUniqueId(), end);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void quit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        boolean inCombat = combat.remove(id) != null;

        // Beim Gegner den Kampf beenden (ausser er kaempft noch mit jemand anderem)
        combat.entrySet().removeIf(entry -> {
            if (entry.getValue().remove(id) == null || !entry.getValue().isEmpty()) return false;
            Player other = Bukkit.getPlayer(entry.getKey());
            if (other != null) other.sendActionBar(Component.empty());
            return true;
        });

        // Kein Tod bei Server-Neustart oder Kick
        if (!inCombat || p.isDead() || Bukkit.isStopping()
                || e.getReason() == PlayerQuitEvent.QuitReason.KICKED) return;
        p.getPersistentDataContainer().set(logged, PersistentDataType.BYTE, (byte) 1);
        p.setHealth(0); // stirbt und droppt den Loot
    }

    @EventHandler
    public void death(PlayerDeathEvent e) {
        combat.remove(e.getEntity().getUniqueId());
        e.getEntity().sendActionBar(Component.empty());
    }

    @EventHandler
    public void join(PlayerJoinEvent e) {
        warn(e.getPlayer());
    }

    @EventHandler
    public void respawn(PlayerRespawnEvent e) {
        warn(e.getPlayer());
    }

    /** Zeigt die Meldung; gemerkt bleibt sie, bis der Spieler wieder lebt und sie gesehen hat. */
    private void warn(Player p) {
        getServer().getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline() || !p.getPersistentDataContainer().has(logged, PersistentDataType.BYTE)) return;
            p.sendMessage("§4§lCOMBAT LOG! §cDu hast im Kampf den Server verlassen. Du bist gestorben und hast deinen Loot verloren.");
            if (p.isDead()) return;
            p.sendTitle("§4§lCOMBAT LOG", "§cDu bist im Kampf geleavt", 10, 80, 20);
            p.getPersistentDataContainer().remove(logged);
        }, 20);
    }
}
