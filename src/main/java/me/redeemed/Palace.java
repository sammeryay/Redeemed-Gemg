package me.redeemed;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.inventory.ItemStack;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

// A private quartz and gold palace in its own world. Only one chosen player can enter it.
public class Palace implements Listener {
    static final String NAME = "redeemed_palace";
    private static final int FLOOR = 64;

    // Void world: the default ChunkGenerator generates nothing
    static class VoidGenerator extends ChunkGenerator {
        @Override
        public Location getFixedSpawnLocation(World world, Random random) {
            return new Location(world, 0.5, FLOOR + 1, 12.5);
        }
    }

    private final RedeemedGemPlugin plugin;

    Palace(RedeemedGemPlugin plugin) { this.plugin = plugin; }

    UUID owner() {
        String id = plugin.getConfig().getString("dimension.owner", "");
        try {
            return id.isEmpty() ? null : UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private boolean isOwner(Player p) {
    return p.isOp() || p.getUniqueId().equals(owner());
}

    World world() { return Bukkit.getWorld(NAME); }

    // Loads the world on startup if it was made before
    void load() {
        if (plugin.getConfig().getBoolean("dimension.built")) createWorld(false);
    }

    private World createWorld(boolean build) {
        World w = world();
        if (w == null) {
            w = new WorldCreator(NAME).environment(World.Environment.NORMAL)
                    .generator(new VoidGenerator()).generateStructures(false).createWorld();
        }
        if (w == null) return null;
        w.setDifficulty(Difficulty.PEACEFUL);
        w.setSpawnFlags(false, false);
        w.setStorm(false);
        w.setTime(6000);
        w.setSpawnLocation(0, FLOOR + 1, 12);
        if (build || !plugin.getConfig().getBoolean("dimension.built")) {
            buildPalace(w);
            plugin.getConfig().set("dimension.built", true);
            plugin.saveConfig();
        }
        return w;
    }

    // ---------- commands ----------
    // /rg dimension [enter|leave] for anyone, set|clear|rebuild <player> for admins
    void command(CommandSender sender, String[] args) {
        String action = args.length > 1 ? args[1].toLowerCase() : "enter";
        if (action.equals("enter") || action.equals("leave")) {
            if (!(sender instanceof Player)) { sender.sendMessage("Players only."); return; }
            Player p = (Player) sender;
            if (action.equals("enter")) enter(p); else leave(p);
            return;
        }
        if (!sender.hasPermission("redeemedgem.admin")) { sender.sendMessage("Usage: /rg dimension enter|leave"); return; }
        if (action.equals("set") && args.length > 2) {
            Player target = Bukkit.getPlayerExact(args[2]);
            if (target == null) { sender.sendMessage(args[2] + " is not online."); return; }
            sender.sendMessage("Building the palace if needed. This can take a few seconds...");
            plugin.getConfig().set("dimension.owner", target.getUniqueId().toString());
            plugin.saveConfig();
            createWorld(false);
            ejectStrangers();
            sender.sendMessage(target.getName() + " is now the only player who can enter the palace.");
        } else if (action.equals("clear")) {
            plugin.getConfig().set("dimension.owner", "");
            plugin.saveConfig();
            ejectStrangers();
            sender.sendMessage("Nobody can enter the palace now.");
        } else if (action.equals("rebuild")) {
            createWorld(true);
            sender.sendMessage("The palace was rebuilt.");
        } else {
            sender.sendMessage("Usage: /rg dimension enter|leave|set <player>|clear|rebuild");
        }
    }

    private void enter(Player p) {
        if (!isOwner(p)) {
            p.sendMessage(Component.text("The palace does not open for you.", NamedTextColor.RED));
            return;
        }
        World w = createWorld(false);
        if (w == null) return;
        if (!p.getWorld().equals(w)) saveReturn(p);
        p.teleport(new Location(w, 0.5, FLOOR + 1, 12.5, 180f, 0f));
        p.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.5f);
    }

    private void leave(Player p) {
        World w = world();
        if (w == null || !p.getWorld().equals(w)) { p.sendMessage("You are not in the palace."); return; }
        sendOut(p);
    }

    // Remembers where the player stood before entering; kept in their data so it survives restarts
    private void saveReturn(Player p) {
        Location l = p.getLocation();
        p.getPersistentDataContainer().set(plugin.key("palace_return"), PersistentDataType.STRING,
                l.getWorld().getName() + ";" + l.getX() + ";" + l.getY() + ";" + l.getZ() + ";" + l.getYaw() + ";" + l.getPitch());
    }

    private void sendOut(Player p) {
        Location back = null;
        String saved = p.getPersistentDataContainer().get(plugin.key("palace_return"), PersistentDataType.STRING);
        if (saved != null) {
            String[] a = saved.split(";");
            World w = Bukkit.getWorld(a[0]);
            if (w != null && !w.getName().equals(NAME)) {
                try {
                    back = new Location(w, Double.parseDouble(a[1]), Double.parseDouble(a[2]), Double.parseDouble(a[3]),
                            Float.parseFloat(a[4]), Float.parseFloat(a[5]));
                } catch (NumberFormatException ignored) {
                    back = null;
                }
            }
        }
        if (back == null) back = Bukkit.getWorlds().get(0).getSpawnLocation();
        p.setFallDistance(0);
        p.setVelocity(new org.bukkit.util.Vector());
        p.teleport(back);
    }

    // Jumping off the palace into the void brings you back to where you came from
    @EventHandler(ignoreCancelled = true)
    public void voidFall(PlayerMoveEvent e) {
        if (e.getTo().getY() > FLOOR - 25 || !e.getTo().getWorld().getName().equals(NAME)) return;
        Player p = e.getPlayer();
        sendOut(p);
        p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
        p.sendMessage(Component.text("The void returned you.", NamedTextColor.GRAY));
    }

    private void ejectStrangers() {
        World w = world();
        if (w == null) return;
        for (Player p : w.getPlayers()) if (!isOwner(p)) sendOut(p);
    }

    // ---------- keeping everyone else out ----------
    @EventHandler(ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent e) {
        World to = e.getTo() == null ? null : e.getTo().getWorld();
        if (to != null && to.getName().equals(NAME) && !isOwner(e.getPlayer())) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(Component.text("The palace does not open for you.", NamedTextColor.RED));
        }
    }

    @EventHandler
    public void changed(PlayerChangedWorldEvent e) {
        if (e.getPlayer().getWorld().getName().equals(NAME) && !isOwner(e.getPlayer())) sendOut(e.getPlayer());
    }

    @EventHandler
    public void join(PlayerJoinEvent e) {
        if (e.getPlayer().getWorld().getName().equals(NAME) && !isOwner(e.getPlayer())) sendOut(e.getPlayer());
    }

    // ---------- building ----------
    private void fill(World w, int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++)
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++)
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++)
                    w.getBlockAt(x, y, z).setType(m, false);
    }

    private void set(World w, int x, int y, int z, Material m) { w.getBlockAt(x, y, z).setType(m, false); }

    private void stairs(World w, int x, int y, int z, Material m, BlockFace facing, boolean top) {
        Block b = w.getBlockAt(x, y, z);
        b.setType(m, false);
        Stairs data = (Stairs) b.getBlockData();
        data.setFacing(facing);
        if (top) data.setHalf(org.bukkit.block.data.Bisected.Half.TOP);
        b.setBlockData(data, false);
    }

    private void buildPalace(World w) {
        Material Q = Material.QUARTZ_BLOCK, SQ = Material.SMOOTH_QUARTZ, QB = Material.QUARTZ_BRICKS,
                QP = Material.QUARTZ_PILLAR, CQ = Material.CHISELED_QUARTZ_BLOCK, G = Material.GOLD_BLOCK,
                GL = Material.SEA_LANTERN, AIR = Material.AIR;
        // clear any old palace
        fill(w, -26, FLOOR - 4, -26, 26, FLOOR + 30, 26, AIR);
        // foundation and terrace
        fill(w, -24, FLOOR - 3, -24, 24, FLOOR - 1, 24, SQ);
        fill(w, -24, FLOOR - 1, -24, 24, FLOOR - 1, 24, SQ);
        for (int i = -24; i <= 24; i++) {
            set(w, i, FLOOR - 1, -24, G); set(w, i, FLOOR - 1, 24, G);
            set(w, -24, FLOOR - 1, i, G); set(w, 24, FLOOR - 1, i, G);
        }
        // palace floor: quartz with a gold border, and a gold carpet down the middle
        fill(w, -16, FLOOR, -16, 16, FLOOR, 16, Q);
        for (int i = -15; i <= 15; i++) {
            set(w, i, FLOOR, -15, G); set(w, i, FLOOR, 15, G);
            set(w, -15, FLOOR, i, G); set(w, 15, FLOOR, i, G);
        }
        fill(w, -1, FLOOR, -15, 1, FLOOR, 16, G);
        for (int x = -13; x <= 13; x += 2) for (int z = -13; z <= 13; z += 2)
            if (Math.abs(x) > 2) set(w, x, FLOOR, z, CQ);
        // walls: quartz bricks, pillars every four blocks, glass windows between them
        for (int a = -16; a <= 16; a++) {
            for (int y = FLOOR + 1; y <= FLOOR + 12; y++) {
                Material m = (a % 4 == 0) ? QP : (y >= FLOOR + 4 && y <= FLOOR + 10 ? Material.GLASS : QB);
                set(w, a, y, -16, m); set(w, a, y, 16, m);
                set(w, -16, y, a, m); set(w, 16, y, a, m);
            }
        }
        for (int a = -16; a <= 16; a += 4) {
            for (int[] c : new int[][]{{a, -16}, {a, 16}, {-16, a}, {16, a}}) {
                set(w, c[0], FLOOR, c[1], G);
                set(w, c[0], FLOOR + 13, c[1], G);
            }
        }
        // ceiling with lanterns, trim, and a stepped roof
        fill(w, -16, FLOOR + 13, -16, 16, FLOOR + 13, 16, SQ);
        for (int x = -12; x <= 12; x += 6) for (int z = -12; z <= 12; z += 6) set(w, x, FLOOR + 13, z, GL);
        for (int k = 0; k <= 15; k++) {
            int h = 17 - k;
            Material m = (k % 4 == 3) ? G : (k % 2 == 0 ? Q : SQ);
            fill(w, -h, FLOOR + 14 + k, -h, h, FLOOR + 14 + k, h, m);
        }
        set(w, 0, FLOOR + 30, 0, GL);
        // entrance on the south side (z = 16) with a golden arch and steps
        fill(w, -3, FLOOR + 1, 16, 3, FLOOR + 8, 16, AIR);
        for (int y = FLOOR + 1; y <= FLOOR + 9; y++) { set(w, -4, y, 16, G); set(w, 4, y, 16, G); }
        fill(w, -4, FLOOR + 9, 16, 4, FLOOR + 9, 16, G);
        for (int x = -3; x <= 3; x++) {
            stairs(w, x, FLOOR, 17, Material.QUARTZ_STAIRS, BlockFace.NORTH, false);
            stairs(w, x, FLOOR - 1, 18, Material.QUARTZ_STAIRS, BlockFace.NORTH, false);
        }
        // columns inside the hall
        for (int z = -10; z <= 10; z += 5) for (int x : new int[]{-8, 8}) {
            fill(w, x, FLOOR + 1, z, x, FLOOR + 12, z, QP);
            set(w, x, FLOOR + 1, z, G); set(w, x, FLOOR + 12, z, G);
            set(w, x, FLOOR + 11, z, CQ);
        }
        // throne dais at the north end
        fill(w, -4, FLOOR + 1, -14, 4, FLOOR + 1, -11, G);
        fill(w, -3, FLOOR + 2, -14, 3, FLOOR + 2, -12, Q);
        stairs(w, 0, FLOOR + 3, -14, Material.QUARTZ_STAIRS, BlockFace.SOUTH, false);
        fill(w, -1, FLOOR + 3, -15, 1, FLOOR + 6, -15, G);
        fill(w, -2, FLOOR + 3, -14, -2, FLOOR + 4, -14, G);
        fill(w, 2, FLOOR + 3, -14, 2, FLOOR + 4, -14, G);
        // chests: four behind the throne room along the side walls, four by the entrance
        List<int[]> spots = List.of(new int[]{-14, -10, 0}, new int[]{-14, -4, 0}, new int[]{-14, 4, 0}, new int[]{-14, 10, 0},
                new int[]{14, -10, 1}, new int[]{14, -4, 1}, new int[]{14, 4, 1}, new int[]{14, 10, 1});
        for (int[] s : spots) {
            fill(w, s[0], FLOOR + 1, s[1], s[0], FLOOR + 1, s[1], AIR);
            Block b = w.getBlockAt(s[0], FLOOR + 1, s[1]);
            b.setType(Material.CHEST, false);
            Directional d = (Directional) b.getBlockData();
            d.setFacing(s[2] == 0 ? BlockFace.EAST : BlockFace.WEST);
            b.setBlockData(d, false);
            set(w, s[0], FLOOR, s[1], G);
            if (b.getState() instanceof Chest) fillChest((Chest) b.getState());
        }
    }

    private void fillChest(Chest chest) {
        Random r = new Random();
        List<String> loot = plugin.getConfig().getStringList("dimension.chest-loot");
        for (String entry : loot) {
            String[] parts = entry.split(":");
            Material m = Material.matchMaterial(parts[0]);
            if (m == null) continue;
            int amount = parts.length > 1 ? Integer.parseInt(parts[1].trim()) : 1;
            chest.getBlockInventory().setItem(r.nextInt(27), new ItemStack(m, Math.max(1, Math.min(amount, m.getMaxStackSize()))));
        }
        chest.update(true, false);
    }
}
