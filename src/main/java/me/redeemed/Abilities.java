package me.redeemed;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.util.*;

public class Abilities {
    private static final int LEFT = 0, MIDDLE = 1, RIGHT = 2;
    private static final String[] SECTION = {"left", "middle", "right"};
    private static final int GOLD = 0xFFC400, PALE = 0xFFF3B0, RED = 0xFF2020;
    private final RedeemedGemPlugin plugin;
    private final Map<UUID, long[]> cooldowns = new HashMap<>();
    private final Map<UUID, Long> frozen = new HashMap<>();
    private final Map<UUID, UUID> markedBy = new HashMap<>();
    private final Map<UUID, Long> markedUntil = new HashMap<>();
    private final Set<Display> displays = new HashSet<>();
    final Map<UUID, UUID> tracked = new HashMap<>(); // True Sight target chosen by each holder

    Abilities(RedeemedGemPlugin plugin) { this.plugin = plugin; }

    // ---------- helpers ----------
    long remaining(Player p, int slot) {
        long[] c = cooldowns.get(p.getUniqueId());
        return c == null ? 0 : Math.max(0, c[slot] - System.currentTimeMillis());
    }

    private void use(Player p, int slot, String name) {
        cooldowns.computeIfAbsent(p.getUniqueId(), k -> new long[3])[slot] =
                System.currentTimeMillis() + (long) (plugin.num(SECTION[slot] + ".cooldown") * 1000);
        // the ability's own icon follows its name
        Component icon = Component.text(String.valueOf((char) (0xE100 + slot)), NamedTextColor.WHITE)
                .font(net.kyori.adventure.key.Key.key("redeemedgem", "hud"));
        p.sendMessage(Component.text("You have activated ", NamedTextColor.WHITE)
                .append(Component.text(name, NamedTextColor.GOLD)).append(Component.text(" ")).append(icon));
    }

    void resetCooldowns(Player p) { cooldowns.remove(p.getUniqueId()); }

    private boolean enemy(Player owner, Entity e) {
        if (!(e instanceof LivingEntity) || e instanceof ArmorStand || e.equals(owner) || e.isDead()) return false;
        if (e instanceof Player) {
            Player t = (Player) e;
            return t.getGameMode() != GameMode.CREATIVE && t.getGameMode() != GameMode.SPECTATOR
                    && !plugin.trusts(owner, t.getUniqueId()) && !plugin.wisp.isWisp(t);
        }
        return true;
    }

    private List<LivingEntity> enemiesNear(Player owner, Location c, double radius) {
        List<LivingEntity> list = new ArrayList<>();
        for (Entity e : c.getWorld().getNearbyEntities(c, radius, radius, radius))
            if (enemy(owner, e) && e.getLocation().distanceSquared(c) <= radius * radius) list.add((LivingEntity) e);
        return list;
    }

    // Real damage that ignores armor, so the target gets the hurt sound and, if wanted, knockback.
    // A lethal hit goes through the damage event, so totems and Second Chance still work.
    private void hurt(Player by, LivingEntity t, double hearts, boolean knockback) {
        if (hearts <= 0 || t.isDead()) return;
        Vector before = t.getVelocity();
        t.setNoDamageTicks(0);
        t.damage(hearts * 2, DamageSource.builder(DamageType.MAGIC).withCausingEntity(by).withDirectEntity(by).build());
        if (!knockback) t.setVelocity(before);
    }

    private ItemDisplay display(Location at, String model, float scale, Quaternionf rotation) {
        Location l = new Location(at.getWorld(), at.getX(), at.getY(), at.getZ());
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        meta.setItemModel(new NamespacedKey("redeemedgem", "fx/" + model));
        item.setItemMeta(meta);
        ItemDisplay d = l.getWorld().spawn(l, ItemDisplay.class, x -> {
            x.setItemStack(item);
            x.setPersistent(false);
            x.setBrightness(new Display.Brightness(15, 15));
            x.setTeleportDuration(3);
            x.setTransformation(new Transformation(new Vector3f(), rotation, new Vector3f(scale, scale, scale), new Quaternionf()));
        });
        displays.add(d);
        return d;
    }

    private void remove(Display d) {
        d.remove();
        displays.remove(d);
    }

    void cleanup() {
        displays.forEach(Entity::remove);
        displays.clear();
    }

    private Location clean(Location l) {
        return new Location(l.getWorld(), l.getX(), l.getY(), l.getZ());
    }

    // ---------- True Sight ----------
    private Player pickTarget(Player p) {
        UUID chosen = tracked.get(p.getUniqueId());
        if (chosen != null) {
            Player c = Bukkit.getPlayer(chosen);
            if (c != null && c.isOnline() && c.getGameMode() != GameMode.SPECTATOR) return c;
            p.sendMessage(Component.text("Your chosen target is offline. Tracking the nearest player instead.", NamedTextColor.GRAY));
        }
        Player best = null;
        double dist = Double.MAX_VALUE;
        for (Player o : p.getWorld().getPlayers()) {
            if (!enemy(p, o)) continue;
            double d = o.getLocation().distanceSquared(p.getLocation());
            if (d < dist) { dist = d; best = o; }
        }
        return best;
    }

    void trueSight(Player p) {
        Player target = pickTarget(p);
        if (target == null) { p.sendMessage(Component.text("No one to find.", NamedTextColor.GRAY)); return; }
        if (!target.getWorld().equals(p.getWorld())) {
            p.sendMessage(Component.text(target.getName() + " is in another dimension.", NamedTextColor.GRAY));
            return;
        }
        int cost = (int) plugin.num("passives.sight-cost");
        if (cost > 0) {
            if (!p.getInventory().containsAtLeast(new ItemStack(Material.DIAMOND_BLOCK), cost)) {
                p.sendMessage(Component.text("True Sight needs " + cost + " diamond block(s).", NamedTextColor.RED));
                return;
            }
            p.getInventory().removeItem(new ItemStack(Material.DIAMOND_BLOCK, cost));
        }
        final Player found = target;
        Vector first = found.getEyeLocation().toVector().subtract(p.getEyeLocation().toVector());
        long dy = Math.round(first.getY());
        p.sendMessage(Component.text("Tracking " + found.getName() + ": " + Math.round(first.length()) + " blocks away, "
                + Math.abs(dy) + (dy >= 0 ? " above you." : " below you."), NamedTextColor.YELLOW));
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 1.6f);
        int runs = (int) (plugin.num("passives.sight-duration") * 4);
        new BukkitRunnable() {
            int i = 0;
            public void run() {
                if (i++ >= runs || !p.isOnline() || !found.isOnline() || !found.getWorld().equals(p.getWorld())) { cancel(); return; }
                // A compass needle that points up or down as well as sideways, so it also tracks height
                Location eye = p.getEyeLocation().subtract(0, 0.35, 0);
                Vector dir = found.getEyeLocation().toVector().subtract(p.getEyeLocation().toVector());
                if (dir.lengthSquared() < 1) return;
                dir.normalize();
                for (double d = 1.2; d <= 3.4; d += 0.2)
                    p.spawnParticle(Particle.DUST, eye.clone().add(dir.clone().multiply(d)), 1, Fx.dust(0xFFE600, 1.1f));
                Vector side = dir.clone().crossProduct(new Vector(0, 1, 0));
                if (side.lengthSquared() < 1e-4) side = new Vector(1, 0, 0);
                side.normalize();
                Vector up = side.clone().crossProduct(dir).normalize();
                Location base = eye.clone().add(dir.clone().multiply(3.1));
                for (int s = -1; s <= 1; s += 2) {
                    p.spawnParticle(Particle.DUST, base.clone().add(side.clone().multiply(0.22 * s)), 1, Fx.dust(0xFFC400, 1.1f));
                    p.spawnParticle(Particle.DUST, base.clone().add(up.clone().multiply(0.22 * s)), 1, Fx.dust(0xFFC400, 1.1f));
                }
                p.spawnParticle(Particle.END_ROD, eye.clone().add(dir.clone().multiply(3.6)), 1, 0, 0, 0, 0);
            }
        }.runTaskTimer(plugin, 0, 5);
    }

    // ---------- Left ----------
    void mark(Player p, Player t) {
        if (remaining(p, LEFT) > 0 || !enemy(p, t)) return;
        use(p, LEFT, "Mark of Judgement");
        int ticks = (int) (plugin.num("left.mark-duration") * 20);
        long until = System.currentTimeMillis() + ticks * 50L;
        markedBy.put(t.getUniqueId(), p.getUniqueId());
        markedUntil.put(t.getUniqueId(), until);
        t.getWorld().playSound(t.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 0.6f);
        t.getWorld().playSound(t.getLocation(), Sound.ENTITY_EVOKER_CAST_SPELL, 0.8f, 1.5f);
        new BukkitRunnable() {
            int i = 0;
            public void run() {
                if (i++ > 24 || !t.isOnline()) { cancel(); return; }
                for (int strand = 0; strand < 2; strand++) {
                    double a = i * 0.55 + strand * Math.PI;
                    Location l = t.getLocation().add(Math.cos(a) * 0.9, i * 0.1, Math.sin(a) * 0.9);
                    t.getWorld().spawnParticle(Particle.DUST, l, 2, 0.02, 0.02, 0.02, 0, Fx.dust(RED, 1.3f));
                }
            }
        }.runTaskTimer(plugin, 0, 1);
        new BukkitRunnable() {
            public void run() {
                if (System.currentTimeMillis() > until || !t.isOnline() || t.isDead()) {
                    markedBy.remove(t.getUniqueId());
                    cancel();
                    return;
                }
                t.getWorld().spawnParticle(Particle.DUST, t.getLocation().add(0, 2.6, 0), 8, 0.1, 0.1, 0.1, 0, Fx.dust(RED, 1.4f));
            }
        }.runTaskTimer(plugin, 0, 4);
    }

    double markMultiplier(Player attacker, LivingEntity target) {
        UUID owner = markedBy.get(target.getUniqueId());
        if (owner == null || System.currentTimeMillis() > markedUntil.getOrDefault(target.getUniqueId(), 0L)) return 1;
        Player marker = Bukkit.getPlayer(owner);
        boolean allowed = attacker.getUniqueId().equals(owner) || marker != null && plugin.trusts(marker, attacker.getUniqueId());
        return allowed ? 1 + plugin.num("left.mark-bonus") / 100 : 1;
    }

    void burst(Player p) {
        if (remaining(p, LEFT) > 0) return;
        use(p, LEFT, "Seraphic Burst");
        double radius = plugin.num("left.burst-radius");
        Location c = p.getLocation();
        c.getWorld().playSound(c, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.7f, 1.6f);
        c.getWorld().playSound(c, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 0.6f);
        c.getWorld().playSound(c, Sound.BLOCK_BEACON_POWER_SELECT, 0.8f, 1.8f);
        Fx.burst(c.clone().add(0, 1, 0), Particle.END_ROD, 40, 0.4);
        for (LivingEntity t : enemiesNear(p, c, radius)) {
            hurt(p, t, plugin.num("left.burst-damage"), false);
            Vector away = t.getLocation().toVector().subtract(c.toVector()).setY(0);
            if (away.lengthSquared() < 0.01) away = c.getDirection().setY(0);
            t.setVelocity(away.normalize().multiply(1.5).setY(0.6));
            if (t instanceof Player) ((Player) t).setCooldown(Material.WIND_CHARGE, 100);
        }
        new BukkitRunnable() {
            double r = 1;
            public void run() {
                if (r > radius) { cancel(); return; }
                Fx.ring(c.clone().add(0, 0.6, 0), r, 48, Fx.dust(0xFFDC5A, 1.6f));
                Fx.ring(c.clone().add(0, 1.2, 0), r * 0.9, 24, Fx.dust(0xFFFFFF, 1.1f));
                for (int i = 0; i < 6; i++) {
                    double a = i * Math.PI / 3 + r;
                    Location l = c.clone().add(Math.cos(a) * r, 0.8, Math.sin(a) * r);
                    c.getWorld().spawnParticle(Particle.END_ROD, l, 0, Math.cos(a), 0.05, Math.sin(a), 0.25);
                }
                r += 1;
            }
        }.runTaskTimer(plugin, 0, 1);
    }

    // ---------- Middle ----------
    void ascension(Player p) {
        if (remaining(p, MIDDLE) > 0) return;
        List<LivingEntity> targets = enemiesNear(p, p.getLocation(), plugin.num("middle.radius"));
        if (targets.isEmpty()) { p.sendMessage(Component.text("No one is close enough.", NamedTextColor.GRAY)); return; }
        use(p, MIDDLE, "Ascension");
        int seconds = (int) plugin.num("middle.duration");
        double radius = plugin.num("middle.radius");
        for (LivingEntity t : targets) t.addPotionEffect(new PotionEffect(PotionEffectType.LEVITATION, seconds * 20, 0));
        p.getWorld().playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1.5f, 1.4f);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ILLUSIONER_CAST_SPELL, 1f, 1.3f);
        Fx.burst(p.getLocation().add(0, 1, 0), Particle.END_ROD, 50, 0.3);
        new BukkitRunnable() {
            int tick = 0;
            public void run() {
                tick += 4;
                Location c = p.getLocation();
                Fx.ring(c.clone().add(0, 0.1, 0), radius, 60, Fx.dust(GOLD, 1.4f));
                for (int k = 0; k < 3; k++) {
                    double a = tick * 0.35 + k * Math.PI * 2 / 3;
                    for (double h = 0; h <= 3; h += 0.5) {
                        double r = 0.8 + h * 0.5;
                        c.getWorld().spawnParticle(Particle.DUST, c.clone().add(Math.cos(a + h) * r, h, Math.sin(a + h) * r),
                                1, 0, 0, 0, 0, Fx.dust(PALE, 1.2f));
                    }
                }
                for (LivingEntity t : targets) {
                    if (t.isDead()) continue;
                    Location tl = t.getLocation();
                    tl.getWorld().spawnParticle(Particle.DUST, tl.clone().add(0, 1, 0), 10, 0.4, 0.5, 0.4, 0, Fx.dust(0xFFE600, 1.3f));
                    tl.getWorld().spawnParticle(Particle.END_ROD, tl.clone().add(0, 0.2, 0), 2, 0.3, 0.1, 0.3, 0.04);
                }
                if (tick % 20 == 0) {
                    p.getWorld().playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.2f);
                    targets.forEach(t -> hurt(p, t, plugin.num("middle.damage"), false));
                    if (p.isOnline() && !p.isDead()) {
                        p.setHealth(Math.min(p.getAttribute(Attribute.MAX_HEALTH).getValue(), p.getHealth() + plugin.num("middle.heal") * 2));
                        repair(p, (int) plugin.num("middle.armor-repair"));
                        p.getWorld().spawnParticle(Particle.HEART, p.getLocation().add(0, 2, 0), 2, 0.3, 0.2, 0.3, 0);
                    }
                }
                if (tick >= seconds * 20) {
                    p.getWorld().playSound(p.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, 1.5f, 0.9f);
                    for (LivingEntity t : targets) {
                        if (t.isDead()) continue;
                        t.removePotionEffect(PotionEffectType.LEVITATION);
                        Vector back = t.getLocation().getDirection().setY(0);
                        if (back.lengthSquared() < 0.01) back = new Vector(1, 0, 0);
                        t.setVelocity(back.normalize().multiply(-1.8).setY(0.5));
                        Fx.burst(t.getLocation().add(0, 1, 0), Particle.CLOUD, 25, 0.2);
                        if (t instanceof Player) ((Player) t).setCooldown(Material.ENDER_PEARL, 100);
                    }
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 4, 4);
    }

    private void repair(Player p, int amount) {
        ItemStack[] armor = p.getInventory().getArmorContents();
        for (ItemStack piece : armor) {
            if (piece == null || !(piece.getItemMeta() instanceof Damageable)) continue;
            Damageable meta = (Damageable) piece.getItemMeta();
            meta.setDamage(Math.max(0, meta.getDamage() - amount));
            piece.setItemMeta(meta);
        }
        p.getInventory().setArmorContents(armor);
    }

    // ---------- Right ----------
    boolean isFrozen(Player p) {
        return frozen.getOrDefault(p.getUniqueId(), 0L) > System.currentTimeMillis();
    }

    // Sword model points down; turn it to point along dir
    private Quaternionf swordRotation(Vector dir) {
        return new Quaternionf().rotationTo(0, -1, 0, (float) dir.getX(), (float) dir.getY(), (float) dir.getZ());
    }

    void impale(Player p, Player t) {
        if (remaining(p, RIGHT) > 0 || !enemy(p, t)) return;
        use(p, RIGHT, "Sacred Impalement");
        frozen.put(t.getUniqueId(), System.currentTimeMillis() + 1500);
        t.setVelocity(new Vector());
        ItemDisplay sword = display(t.getLocation().add(0, 7, 0), "sword", 4f, new Quaternionf());
        t.getWorld().playSound(t.getLocation(), Sound.BLOCK_BELL_RESONATE, 1f, 1.5f);
        t.getWorld().playSound(t.getLocation(), Sound.ENTITY_ILLUSIONER_PREPARE_BLINDNESS, 1f, 1.4f);
        new BukkitRunnable() {
            int tick = 0;
            public void run() {
                tick += 2;
                if (!t.isOnline() || t.isDead()) { end(); return; }
                Location base = t.getLocation();
                if (tick < 20) {
                    Fx.ring(base.clone().add(0, 0.1, 0), 1.4 - tick * 0.02, 20, Fx.dust(GOLD, 1.3f));
                    base.getWorld().spawnParticle(Particle.END_ROD, base.clone().add(0, 7, 0), 1, 0.3, 0.3, 0.3, 0.01);
                } else if (tick == 20) {
                    sword.teleport(clean(base.clone().add(0, 2, 0)));
                    for (double y = 2; y <= 7; y += 0.4)
                        base.getWorld().spawnParticle(Particle.END_ROD, base.clone().add(0, y, 0), 1, 0.05, 0, 0.05, 0);
                    base.getWorld().playSound(base, Sound.ITEM_TRIDENT_RIPTIDE_3, 1f, 1.8f);
                } else if (tick == 24) {
                    hurt(p, t, plugin.num("right.impale-damage"), false);
                    base.getWorld().playSound(base, Sound.ITEM_TRIDENT_THUNDER, 1f, 1.5f);
                    base.getWorld().playSound(base, Sound.ENTITY_IRON_GOLEM_DAMAGE, 1f, 0.7f);
                    Fx.burst(base.clone().add(0, 1, 0), Particle.END_ROD, 50, 0.35);
                    base.getWorld().spawnParticle(Particle.DUST, base.clone().add(0, 1, 0), 60, 0.6, 0.8, 0.6, 0, Fx.dust(0xFFE600, 1.6f));
                } else if (tick >= 30) end();
            }
            private void end() {
                frozen.remove(t.getUniqueId());
                remove(sword);
                cancel();
            }
        }.runTaskTimer(plugin, 2, 2);
    }

    void swordRain(Player p, Location center) {
        if (remaining(p, RIGHT) > 0) return;
        use(p, RIGHT, "Swords of Temptation");
        double radius = plugin.num("right.rain-radius");
        int ticks = (int) (plugin.num("right.rain-duration") * 20);
        ItemDisplay floor = display(center, "circle", (float) radius * 2, new Quaternionf());
        ItemDisplay sky = display(center.clone().add(0, 8, 0), "circle", (float) radius * 2, new Quaternionf());
        Random random = new Random();
        center.getWorld().playSound(center, Sound.BLOCK_END_PORTAL_SPAWN, 0.5f, 1.8f);
        center.getWorld().playSound(center, Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.7f);
        Fx.burst(center.clone().add(0, 0.5, 0), Particle.END_ROD, 40, 0.3);
        new BukkitRunnable() {
            int tick = 0;
            final List<ItemDisplay> falling = new ArrayList<>();
            public void run() {
                falling.removeIf(s -> {
                    if (s.getLocation().getY() <= center.getY() + 0.8) {
                        Location hit = s.getLocation();
                        hit.getWorld().spawnParticle(Particle.END_ROD, hit, 4, 0.15, 0.05, 0.15, 0.05);
                        if (random.nextInt(3) == 0) hit.getWorld().playSound(hit, Sound.ITEM_TRIDENT_HIT_GROUND, 0.3f, 1.6f);
                        remove(s);
                        return true;
                    }
                    s.teleport(s.getLocation().subtract(0, 1.4, 0));
                    return false;
                });
                if (tick >= ticks) {
                    falling.forEach(Abilities.this::remove);
                    remove(floor);
                    remove(sky);
                    Fx.burst(center.clone().add(0, 1, 0), Particle.END_ROD, 30, 0.25);
                    cancel();
                    return;
                }
                if (tick % 4 == 0) {
                    for (int h = 0; h < 3; h++)
                        Fx.ring(center.clone().add(0, 0.1 + h * 2.7 + (tick % 12) * 0.05, 0), radius, 36, Fx.dust(GOLD, 1.3f));
                }
                for (int i = 0; i < 2; i++) {
                    double a = random.nextDouble() * Math.PI * 2, r = Math.sqrt(random.nextDouble()) * (radius - 0.5);
                    falling.add(display(center.clone().add(Math.cos(a) * r, 7.5, Math.sin(a) * r), "sword", 1.5f, new Quaternionf()));
                }
                if (tick % 20 == 0) {
                    center.getWorld().playSound(center, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.4f);
                    for (Entity e : center.getWorld().getNearbyEntities(center, radius, 8, radius)) {
                        double dx = e.getLocation().getX() - center.getX(), dz = e.getLocation().getZ() - center.getZ();
                        double dy = e.getLocation().getY() - center.getY();
                        if (enemy(p, e) && dx * dx + dz * dz <= radius * radius && dy > -1.5 && dy < 8)
                            hurt(p, (LivingEntity) e, plugin.num("right.rain-damage"), false);
                    }
                }
                tick += 2;
            }
        }.runTaskTimer(plugin, 0, 2);
    }

    void seraphicThrow(Player p) {
        if (remaining(p, RIGHT) > 0) return;
        use(p, RIGHT, "Seraphic Throw");
        Vector dir = p.getEyeLocation().getDirection().normalize();
        Location start = p.getEyeLocation().add(dir.clone().multiply(2.5));
        Quaternionf facing = new Quaternionf().rotationTo(0, 1, 0, (float) dir.getX(), (float) dir.getY(), (float) dir.getZ());
        ItemDisplay portal = display(start, "circle", 3.5f, facing);
        ItemDisplay sword = display(start, "sword", 3.5f, swordRotation(dir));
        double range = plugin.num("right.throw-range");
        Set<UUID> hit = new HashSet<>();
        p.getWorld().playSound(start, Sound.ITEM_TRIDENT_RIPTIDE_3, 1f, 1.3f);
        p.getWorld().playSound(start, Sound.BLOCK_BEACON_POWER_SELECT, 1f, 1.5f);
        new BukkitRunnable() {
            int charge = 0;
            public void run() {
                if (charge++ > 9) { cancel(); return; }
                Fx.ringFacing(start, dir, 1.7 - charge * 0.05, 30, Fx.dust(GOLD, 1.4f));
                start.getWorld().spawnParticle(Particle.END_ROD, start, 2, 0.5, 0.5, 0.5, 0.03);
            }
        }.runTaskTimer(plugin, 0, 1);
        new BukkitRunnable() {
            double travelled = 0;
            public void run() {
                travelled += 1;
                Location at = start.clone().add(dir.clone().multiply(travelled));
                sword.teleport(clean(at));
                at.getWorld().spawnParticle(Particle.DUST, at, 8, 0.3, 0.3, 0.3, 0, Fx.dust(0xFFE600, 1.4f));
                at.getWorld().spawnParticle(Particle.END_ROD, at, 2, 0.15, 0.15, 0.15, 0.02);
                for (LivingEntity t : enemiesNear(p, at.clone().subtract(0, 1, 0), 2)) {
                    if (!hit.add(t.getUniqueId())) continue;
                    hurt(p, t, plugin.num("right.throw-damage"), true);
                    t.getWorld().playSound(t.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 0.8f);
                    t.getWorld().playSound(t.getLocation(), Sound.ITEM_TRIDENT_HIT, 1f, 1.2f);
                    Fx.burst(t.getLocation().add(0, 1, 0), Particle.END_ROD, 30, 0.3);
                }
                if (travelled >= range) {
                    remove(sword);
                    remove(portal);
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 10, 1);
    }
}
