package me.redeemed;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scoreboard.Team;
import java.time.Duration;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

// Mythic titles are stored silently in the player's data. Nothing is shown (no name tag, no tab
// change, no chat prefix) until the holder dies to the Redeemed Gem.
public class Mythic implements Listener, TabExecutor {
    enum Type {
        ETERNITY("Eternity", 0x555555, 0x8C8C8C),
        WRAITH("Wraith", 0xFFFFFF, 0x9A9A9A),
        DRAGON("Dragon", 0xC45CFF, 0x6E1FB5);

        final String label;
        final int from, to;

        Type(String label, int from, int to) {
            this.label = label;
            this.from = from;
            this.to = to;
        }

        static Type of(String name) {
            for (Type t : values()) if (t.label.equalsIgnoreCase(name)) return t;
            return null;
        }
    }

    private final RedeemedGemPlugin plugin;
    private final Random random = new Random();

    Mythic(RedeemedGemPlugin plugin) {
        this.plugin = plugin;
        // remove the name-tag teams created by the earlier version
        for (Type t : Type.values()) {
            Team old = Bukkit.getScoreboardManager().getMainScoreboard().getTeam("rg_" + t.name());
            if (old != null) old.unregister();
        }
    }

    private Type typeOf(Player p) {
        String name = p.getPersistentDataContainer().get(plugin.key("mythic"), PersistentDataType.STRING);
        return name == null ? null : Type.of(name);
    }

    // Called when the Redeemed Gem holder kills someone
    void repurpose(Player victim) {
        Type type = typeOf(victim);
        if (type == null) return;
        victim.getPersistentDataContainer().remove(plugin.key("mythic"));
        victim.getPersistentDataContainer().set(plugin.key("repurposed"), PersistentDataType.STRING, type.name());
    }

    // The death screen would cover the text, so it plays right after respawning
    private void showPending(Player p) {
        String name = p.getPersistentDataContainer().get(plugin.key("repurposed"), PersistentDataType.STRING);
        if (name == null || p.isDead()) return;
        p.getPersistentDataContainer().remove(plugin.key("repurposed"));
        Type type = Type.valueOf(name);
        p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.7f, 0.6f);
        new BukkitRunnable() {
            int frame = 0;
            public void run() {
                if (!p.isOnline() || frame++ >= 40) { cancel(); return; }
                p.showTitle(Title.title(
                        shaking(type.label.toUpperCase() + " GEM", type),
                        shaking("HAS BEEN REPURPOSED", type),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(500), Duration.ofMillis(700))));
            }
        }.runTaskTimer(plugin, 0, 2);
    }

    private Component shaking(String text, Type type) {
        Component out = Component.empty();
        for (int i = 0; i < text.length(); i++) {
            float f = (float) i / (text.length() - 1);
            out = out.append(Component.text(String.valueOf(text.charAt(i)),
                            TextColor.lerp(f, TextColor.color(type.from), TextColor.color(type.to)))
                    .font(Key.key("redeemedgem", "shake" + random.nextInt(5))));
        }
        return out;
    }

    @EventHandler
    public void respawn(PlayerRespawnEvent e) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> showPending(e.getPlayer()), 10L);
    }

    @EventHandler
    public void join(PlayerJoinEvent e) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> showPending(e.getPlayer()), 40L);
    }

    // /redeemed mythic <type> set|clear <player>, and /redeemed wisp ...
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("wisp")) {
            plugin.wisp.command(sender, args);
            return true;
        }
        Type type = args.length == 4 ? Type.of(args[1]) : null;
        Player target = args.length == 4 ? Bukkit.getPlayerExact(args[3]) : null;
        if (type == null || target == null || !args[0].equalsIgnoreCase("mythic")
                || !(args[2].equalsIgnoreCase("set") || args[2].equalsIgnoreCase("clear"))) {
            sender.sendMessage("Usage: /redeemed mythic Eternity|Wraith|Dragon set|clear <online player>");
            return true;
        }
        if (args[2].equalsIgnoreCase("set")) {
            target.getPersistentDataContainer().set(plugin.key("mythic"), PersistentDataType.STRING, type.label);
            sender.sendMessage(target.getName() + " now holds the " + type.label + " Gem title (hidden).");
        } else if (typeOf(target) == type) {
            target.getPersistentDataContainer().remove(plugin.key("mythic"));
            sender.sendMessage("Removed the " + type.label + " Gem title from " + target.getName() + ".");
        } else {
            sender.sendMessage(target.getName() + " does not have that title.");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return plugin.complete(args, true);
    }
}
