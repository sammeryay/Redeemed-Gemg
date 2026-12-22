package me.redeemed;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class GemListener implements Listener {
    private final RedeemedGemPlugin plugin;
    private final Map<UUID, Integer> lastDrop = new HashMap<>();
    private final Map<UUID, Integer> lastUse = new HashMap<>();
    private final Map<UUID, Long> offhandClick = new HashMap<>();

    GemListener(RedeemedGemPlugin plugin) { this.plugin = plugin; }

    private boolean recent(Map<UUID, Integer> map, Player p) {
        Integer tick = map.get(p.getUniqueId());
        return tick != null && Bukkit.getCurrentTick() - tick < 3;
    }

    // ---------- passives and action bar ----------
    private final java.util.Set<UUID> hudShown = new java.util.HashSet<>();

    void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            updateHearts(p);
            hud(p);
        }
    }

    // The ability bar only shows while the gem is in the main hand or offhand, and is wiped as soon as it isn't
    void hud(Player p) {
        boolean holding = plugin.isGem(p.getInventory().getItemInMainHand()) || plugin.isGem(p.getInventory().getItemInOffHand());
        if (!holding) {
            if (hudShown.remove(p.getUniqueId())) p.sendActionBar(Component.empty());
            return;
        }
        if (plugin.wisp.isHearing(p)) return;
        hudShown.add(p.getUniqueId());
        Component bar = Component.empty();
        for (int slot = 0; slot < 3; slot++) {
            long left = plugin.abilities.remaining(p, slot);
            String icon = String.valueOf((char) ((left > 0 ? 0xE110 : 0xE100) + slot));
            bar = bar.append(Component.text(icon, NamedTextColor.WHITE).font(Key.key("redeemedgem", "hud")));
            bar = bar.append(left > 0
                    ? Component.text(" " + time(left) + "   ", NamedTextColor.AQUA)
                    : Component.text(" Ready!   ", NamedTextColor.GREEN));
        }
        p.sendActionBar(bar);
    }

    @EventHandler
    public void heldChanged(PlayerItemHeldEvent e) {
        Bukkit.getScheduler().runTask(plugin, () -> hud(e.getPlayer()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void swapped(PlayerSwapHandItemsEvent e) {
        Bukkit.getScheduler().runTask(plugin, () -> hud(e.getPlayer()));
    }

    @EventHandler
    public void hudQuit(PlayerQuitEvent e) {
        hudShown.remove(e.getPlayer().getUniqueId());
    }

    private String time(long millis) {
        long s = (millis + 999) / 1000;
        return s >= 60 ? (s / 60) + "m " + (s % 60) + "s" : s + "s";
    }

    private long lockedUntil(Player p) {
        return p.getPersistentDataContainer().getOrDefault(plugin.key("lockout"), PersistentDataType.LONG, 0L);
    }

    private void updateHearts(Player p) {
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        if (max == null) return;
        NamespacedKey key = plugin.key("hearts");
        max.removeModifier(key);
        if (plugin.hasGem(p) && System.currentTimeMillis() >= lockedUntil(p)) {
            max.addTransientModifier(new AttributeModifier(key, plugin.num("passives.extra-hearts") * 2,
                    AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void secondChance(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player)) return;
        Player p = (Player) e.getEntity();
        EntityDamageEvent.DamageCause cause = e.getCause();
        if (cause == EntityDamageEvent.DamageCause.VOID || cause == EntityDamageEvent.DamageCause.KILL) return;
        if (e.getFinalDamage() < p.getHealth() || !plugin.hasGem(p)) return;
        if (System.currentTimeMillis() < lockedUntil(p)) return;
        if (p.getInventory().getItemInMainHand().getType() == Material.TOTEM_OF_UNDYING
                || p.getInventory().getItemInOffHand().getType() == Material.TOTEM_OF_UNDYING) return;
        e.setCancelled(true);
        long until = System.currentTimeMillis() + (long) (plugin.num("passives.second-chance-lockout") * 1000);
        p.getPersistentDataContainer().set(plugin.key("lockout"), PersistentDataType.LONG, until);
        updateHearts(p);
        p.setHealth(p.getAttribute(Attribute.MAX_HEALTH).getValue());
        p.setFireTicks(0);
        p.setNoDamageTicks(40);
        p.setVelocity(new Vector(0, 1.6, 0));
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 160, 0));
        p.getWorld().spawnParticle(Particle.END_ROD, p.getLocation().add(0, 1, 0), 80, 0.5, 1, 0.5, 0.15);
        p.getWorld().playSound(p.getLocation(), Sound.ITEM_TOTEM_USE, 1f, 1.4f);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void death(PlayerDeathEvent e) {
        Player p = e.getPlayer();
        p.getPersistentDataContainer().remove(plugin.key("lockout"));
        if (!e.getKeepInventory()) {
            for (ItemStack item : e.getDrops()) if (plugin.isGem(item)) e.getItemsToKeep().add(item);
            e.getDrops().removeIf(plugin::isGem);
        }
        // Redemption: a kill with the gem in hand repurposes the victim's mythic title
        Player killer = p.getKiller();
        if (killer != null && !killer.equals(p) && (plugin.isGem(killer.getInventory().getItemInMainHand())
                || plugin.isGem(killer.getInventory().getItemInOffHand()))) plugin.mythic.repurpose(p);
    }

    @EventHandler(ignoreCancelled = true)
    public void sustenance(PlayerItemConsumeEvent e) {
        Player p = e.getPlayer();
        if (!e.getItem().getType().isEdible() || e.getItem().getType() == Material.POTION || !plugin.hasGem(p)) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            p.setFoodLevel(20);
            p.setSaturation(20f);
        });
    }

    // ---------- True Sight and soulbound ----------
    @EventHandler
    public void drop(PlayerDropItemEvent e) {
        if (!plugin.isGem(e.getItemDrop().getItemStack())) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        lastDrop.put(p.getUniqueId(), Bukkit.getCurrentTick());
        if (p.getInventory().getItemInMainHand().getType() == Material.AIR) {
            // drop = track, sneak + drop = choose who to track
            if (p.isSneaking()) plugin.openTrackMenu(p);
            else plugin.abilities.trueSight(p);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void click(InventoryClickEvent e) {
        InventoryType top = e.getView().getTopInventory().getType();
        if (top == InventoryType.CRAFTING || top == InventoryType.CREATIVE) return;
        ItemStack hotbar = e.getHotbarButton() >= 0 ? e.getWhoClicked().getInventory().getItem(e.getHotbarButton()) : null;
        ItemStack offhand = e.getClick().name().equals("SWAP_OFFHAND") ? e.getWhoClicked().getInventory().getItemInOffHand() : null;
        if (plugin.isGem(e.getCurrentItem()) || plugin.isGem(e.getCursor()) || plugin.isGem(hotbar) || plugin.isGem(offhand))
            e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void drag(InventoryDragEvent e) {
        if (plugin.isGem(e.getOldCursor())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void frame(PlayerInteractEntityEvent e) {
        ItemStack held = e.getPlayer().getInventory().getItem(e.getHand());
        if (plugin.isGem(held) && e.getRightClicked().getType().name().matches(".*(ITEM_FRAME|ALLAY|ARMOR_STAND)"))
            e.setCancelled(true);
    }

    // ---------- ability inputs ----------
    @EventHandler
    public void rightClickPlayer(PlayerInteractEntityEvent e) {
        Player p = e.getPlayer();
        if (plugin.wisp.isWisp(p) || e.getHand() != EquipmentSlot.HAND || !plugin.isGem(p.getInventory().getItemInMainHand())) return;
        if (!(e.getRightClicked() instanceof Player)) return;
        lastUse.put(p.getUniqueId(), Bukkit.getCurrentTick());
        plugin.abilities.impale(p, (Player) e.getRightClicked());
    }

    @EventHandler
    public void interact(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (plugin.wisp.isWisp(p)) return;
        Action a = e.getAction();
        boolean right = a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK;
        // Middle: double right click with the gem in the offhand
        if (right && plugin.isGem(p.getInventory().getItemInOffHand())) {
            if (recent(lastUse, p)) return;
            lastUse.put(p.getUniqueId(), Bukkit.getCurrentTick());
            long now = System.currentTimeMillis();
            Long before = offhandClick.put(p.getUniqueId(), now);
            if (before != null && now - before < 500) {
                offhandClick.remove(p.getUniqueId());
                plugin.abilities.ascension(p);
            }
            return;
        }
        if (e.getHand() != EquipmentSlot.HAND || !plugin.isGem(p.getInventory().getItemInMainHand())) return;
        if (right) {
            if (recent(lastUse, p)) return;
            lastUse.put(p.getUniqueId(), Bukkit.getCurrentTick());
            if (a == Action.RIGHT_CLICK_AIR) plugin.abilities.seraphicThrow(p);
            else if (!e.getClickedBlock().getType().isInteractable())
                plugin.abilities.swordRain(p, e.getClickedBlock().getLocation().add(0.5, 1.05, 0.5));
        } else if (a == Action.LEFT_CLICK_AIR) {
            // Dropping and right clicking also swing the arm, so wait a tick before firing
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!recent(lastDrop, p) && !recent(lastUse, p)) plugin.abilities.burst(p);
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void melee(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player) || !(e.getEntity() instanceof LivingEntity)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        Player p = (Player) e.getDamager();
        LivingEntity target = (LivingEntity) e.getEntity();
        e.setDamage(e.getDamage() * plugin.abilities.markMultiplier(p, target));
        if (plugin.isGem(p.getInventory().getItemInMainHand()) && target instanceof Player)
            plugin.abilities.mark(p, (Player) target);
    }

    // ---------- impalement freeze ----------
    @EventHandler(ignoreCancelled = true)
    public void frozenMove(PlayerMoveEvent e) {
        if (plugin.abilities.isFrozen(e.getPlayer()) && e.getFrom().distanceSquared(e.getTo()) > 0) {
            Location held = e.getFrom().clone();
            held.setDirection(e.getTo().getDirection());
            e.setTo(held);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void frozenTeleport(PlayerTeleportEvent e) {
        PlayerTeleportEvent.TeleportCause c = e.getCause();
        if (plugin.abilities.isFrozen(e.getPlayer()) && (c == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || c == PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT)) e.setCancelled(true);
    }
}
