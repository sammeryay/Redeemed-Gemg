package me.redeemed;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.time.Duration;
import java.util.*;

public class Wisp implements Listener {
    private static final int SMALL = 0, BIG = 1, SHAKE = 2; // text styles

    private static class State {
        UUID viewer;            // null = everyone can see and hear the wisp
        boolean big, couldFly, closing;
        int text;               // 0 = follow the form, 1 = big text, 2 = small text
        int age, closeTicks;
        ItemDisplay star;
    }

    private static class Line {
        final String text;
        final int style;
        double progress;
        int hold = -1;
        Line(String text, int style) { this.text = text; this.style = style; }
    }

    private final RedeemedGemPlugin plugin;
    private final Map<UUID, State> wisps = new HashMap<>();
    private final Map<UUID, Deque<Line>> speech = new HashMap<>();
    private final Random random = new Random();
    private int ticks;

    Wisp(RedeemedGemPlugin plugin) { this.plugin = plugin; }

    boolean isWisp(Player p) { return wisps.containsKey(p.getUniqueId()); }

    boolean isHearing(Player p) { return speech.containsKey(p.getUniqueId()); }

    private boolean canSee(State s, Player wisp, Player other) {
        return !other.equals(wisp) && (s.viewer == null || s.viewer.equals(other.getUniqueId()));
    }

    private List<Player> audience(State s, Player wisp) {
        List<Player> list = new ArrayList<>();
        for (Player other : wisp.getWorld().getPlayers()) if (canSee(s, wisp, other)) list.add(other);
        return list;
    }

    private static TextColor color(float f) {
        return TextColor.lerp(f, TextColor.color(0xF0BC10), TextColor.color(0xFFF6A8));
    }

    // ---------- appearing and disappearing ----------
    private void scream(Player wisp, State s) {
        float vol = (float) plugin.num("wisp.voice-volume");
        Location at = wisp.getLocation();
        wisp.playSound(at, "redeemedgem:wisp.scream", vol, 1f);
        for (Player other : audience(s, wisp)) other.playSound(at, "redeemedgem:wisp.scream", vol, 1f);
    }

    private void awaken(Player wisp, State s) {
        float vol = (float) plugin.num("wisp.voice-volume");
        Location at = wisp.getLocation();
        wisp.playSound(at, "eternity:wisp.awaken", vol, 1f);
        for (Player other : audience(s, wisp)) other.playSound(at, "eternity:wisp.awaken", vol, 1f);
    }

    // small -> big plays the scream, big -> small keeps the old flap
    private void changeForm(Player p, State s, boolean big) {
        if (s.big == big) return;
        s.big = big;
        burst(p, s, 0.2);
        if (big) scream(p, s);
        else p.playSound(p.getLocation(), "eternity:wisp.flap", 1f, 1f);
    }

    private void burst(Player wisp, State s, double speed) {
        if (!plugin.flag("wisp.animations")) return;
        Location at = wisp.getLocation().add(0, 1.3, 0);
        for (Player other : audience(s, wisp)) {
            for (int i = 0; i < 70; i++) {
                Vector v = new Vector(random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
                if (v.lengthSquared() < 1e-6) continue;
                v.normalize();
                other.spawnParticle(i % 3 == 0 ? Particle.FIREWORK : Particle.END_ROD, at, 0, v.getX(), v.getY(), v.getZ(), speed);
            }
            for (int i = 0; i < 40; i++) {
                double a = i * Math.PI / 20;
                other.spawnParticle(Particle.DUST, at.clone().add(Math.cos(a) * 1.5, 0, Math.sin(a) * 1.5), 1, 0, 0, 0, 0,
                        Fx.dust(0xFFD21E, 1.6f));
            }
        }
    }

    void set(Player p, boolean big, Player viewer) {
        State s = wisps.get(p.getUniqueId());
        boolean fresh = s == null || s.closing;
        if (fresh) {
            if (s != null) finishState(p, s);
            s = new State();
            s.couldFly = p.getAllowFlight();
            wisps.put(p.getUniqueId(), s);
            p.setAllowFlight(true);
            for (Player other : Bukkit.getOnlinePlayers()) if (!other.equals(p)) other.hidePlayer(plugin, p);
        } else if (s.star != null) {
            s.star.remove(); // re-created for the new viewer or form
            s.star = null;
        }
        s.viewer = viewer == null ? null : viewer.getUniqueId();
        if (fresh) {
            s.big = big;
            awaken(p, s);
            burst(p, s, 0.35);
            p.sendMessage(Component.text("You are now the wisp.", color(0.7f)));
        } else if (s.big != big) {
            changeForm(p, s, big);
        } else {
            burst(p, s, 0.2);
        }
    }

    // Starts the closing animation, or removes the wisp at once when animations are off
    void clear(Player p) {
        State s = wisps.get(p.getUniqueId());
        if (s == null || s.closing) return;
        if (!plugin.flag("wisp.animations")) { finish(p); return; }
        s.closing = true;
        scream(p, s);
        burst(p, s, 0.35);
    }

    private void finish(Player p) {
        State s = wisps.remove(p.getUniqueId());
        if (s != null) finishState(p, s);
    }

    private void finishState(Player p, State s) {
        if (s.star != null) s.star.remove();
        p.setAllowFlight(s.couldFly);
        if (!s.couldFly) {
            p.setFlying(false);
            p.setFallDistance(0);
        }
        for (Player other : Bukkit.getOnlinePlayers()) if (!other.equals(p)) other.showPlayer(plugin, p);
    }

    void cleanup() {
        for (UUID id : new ArrayList<>(wisps.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) finish(p);
        }
    }

    private ItemDisplay spawnStar(State s, Player wisp, Location at) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        meta.setItemModel(new NamespacedKey("redeemedgem", "fx/wisp"));
        item.setItemMeta(meta);
        ItemDisplay star = at.getWorld().spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(item);
            d.setPersistent(false);
            d.setVisibleByDefault(false);
            d.setBillboard(Display.Billboard.CENTER); // turns to face whoever is looking
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTeleportDuration(2);
        });
        for (Player other : Bukkit.getOnlinePlayers()) if (canSee(s, wisp, other)) other.showEntity(plugin, star);
        return star;
    }

    // Runs every 2 ticks
    void tick() {
        ticks += 2;
        Iterator<Map.Entry<UUID, State>> it = wisps.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, State> entry = it.next();
            Player p = Bukkit.getPlayer(entry.getKey());
            State s = entry.getValue();
            if (p == null) {
                if (s.star != null) s.star.remove();
                it.remove();
                continue;
            }
            float factor;
            if (s.closing) {
                s.closeTicks++;
                if (s.closeTicks > 6) {
                    finishState(p, s);
                    it.remove();
                    continue;
                }
                factor = Math.max(0f, 1f - s.closeTicks / 6f);
            } else {
                s.age++;
                factor = plugin.flag("wisp.animations") ? Math.min(1f, s.age / 6f) : 1f;
            }
            Location at = p.getLocation().add(0, 1.3, 0);
            at.setYaw(0);
            at.setPitch(0);
            if (s.star != null && (!s.big || !s.star.isValid() || !s.star.getWorld().equals(at.getWorld()))) {
                s.star.remove();
                s.star = null;
            }
            List<Player> watchers = audience(s, p);
            if (s.big) {
                if (s.star == null) s.star = spawnStar(s, p, at);
                float size = (float) plugin.num("wisp.big-scale") * factor + (float) Math.sin(ticks / 8.0) * 0.3f * factor;
                size = Math.max(0.01f, size);
                s.star.setInterpolationDelay(0);
                s.star.setInterpolationDuration(2);
                s.star.setTransformation(new Transformation(new Vector3f(), new Quaternionf(),
                        new Vector3f(size, size, size), new Quaternionf()));
                s.star.teleport(at);
                orbit(watchers, at, factor);
            } else {
                for (Player other : watchers) {
                    other.spawnParticle(Particle.DUST, at, 14, 0.12, 0.12, 0.12, 0, Fx.dust(0xFFD63C, 0.9f));
                    other.spawnParticle(Particle.DUST, at, 6, 0.06, 0.06, 0.06, 0, Fx.dust(0xFFF8B4, 0.8f));
                }
            }
        }
        type();
    }

    // Small yellow balls circling the big wisp, each on its own tilted orbit
    private void orbit(List<Player> watchers, Location at, float factor) {
        int n = (int) plugin.num("wisp.orbit-orbs");
        double radius = plugin.num("wisp.orbit-radius") * factor;
        for (int i = 0; i < n; i++) {
            double a = ticks * 0.14 + i * Math.PI * 2 / Math.max(1, n);
            double tilt = 0.5 + i * 0.45;
            double x = Math.cos(a) * radius, y = Math.sin(a) * radius;
            Location o = at.clone().add(x, y * Math.sin(tilt), y * Math.cos(tilt));
            for (Player other : watchers) {
                other.spawnParticle(Particle.DUST, o, 5, 0.07, 0.07, 0.07, 0, Fx.dust(0xFFD21E, 1.1f));
                other.spawnParticle(Particle.DUST, o, 2, 0.03, 0.03, 0.03, 0, Fx.dust(0xFFF6A8, 0.9f));
            }
        }
    }

    // ---------- speech ----------
    private int styleOf(State s) {
        boolean big = s.text == 1 || (s.text == 0 && s.big);
        return big ? (plugin.flag("wisp.shake") ? SHAKE : BIG) : SMALL;
    }

    private void say(Player to, String text, int style, boolean voice) {
        // a line holds up to "speech-words" words, but never more characters than fit on screen
        int maxWords = Math.max(1, (int) plugin.num("wisp.speech-words"));
        int maxChars = style == SMALL ? 100 : style == BIG ? 40 : 28;
        Deque<Line> queue = speech.computeIfAbsent(to.getUniqueId(), k -> new ArrayDeque<>());
        String all = (style == SMALL ? text : text.toUpperCase()).trim();
        StringBuilder current = new StringBuilder();
        int words = 0;
        for (String word : all.split("\\s+")) {
            if (word.isEmpty()) continue;
            if (words > 0 && (words >= maxWords || current.length() + 1 + word.length() > maxChars)) {
                queue.add(new Line(current.toString(), style));
                current.setLength(0);
                words = 0;
            }
            if (words > 0) current.append(' ');
            current.append(word);
            words++;
        }
        if (words > 0) queue.add(new Line(current.toString(), style));
        if (queue.isEmpty()) {
            speech.remove(to.getUniqueId());
        } else if (voice && plugin.flag("wisp.voice-sound")) {
            // once per message
            to.playSound(to.getLocation(), "redeemedgem:wisp.voice", (float) plugin.num("wisp.voice-volume"), 1f);
        }
    }

    private Component render(Line line) {
        int shown = Math.min(line.text.length(), (int) line.progress);
        Component out = Component.empty();
        for (int i = 0; i < shown; i++) {
            Component letter = Component.text(String.valueOf(line.text.charAt(i)),
                    color((float) i / Math.max(1, line.text.length() - 1)));
            if (line.style == BIG) letter = letter.font(Key.key("redeemedgem", "wisp_big"));
            if (line.style == SHAKE) letter = letter.font(Key.key("redeemedgem", "wshake" + random.nextInt(5)));
            out = out.append(letter);
        }
        return out;
    }

    private void type() {
        double perUpdate = plugin.num("wisp.speech-speed") / 10.0;
        int hold = (int) (plugin.num("wisp.speech-hold") * 10);
        Iterator<Map.Entry<UUID, Deque<Line>>> it = speech.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Deque<Line>> entry = it.next();
            Player p = Bukkit.getPlayer(entry.getKey());
            Line line = entry.getValue().peek();
            if (p == null || line == null) { it.remove(); continue; }
            if (line.progress < line.text.length()) {
                int before = (int) line.progress;
                line.progress += perUpdate;
                if (Math.min(line.text.length(), (int) line.progress) > before)
                    p.playSound(p.getLocation(), "eternity:wisp.type", 0.6f, 1f);
            } else {
                if (line.hold < 0) line.hold = hold;
                if (--line.hold <= 0) {
                    entry.getValue().poll();
                    continue;
                }
            }
            Component out = render(line);
            if (line.style == SHAKE) {
                // shaking text appears in the middle of the screen
                p.showTitle(Title.title(Component.empty(), out,
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(400), Duration.ofMillis(300))));
            } else {
                p.sendActionBar(out);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void chat(AsyncChatEvent e) {
        String text = PlainTextComponentSerializer.plainText().serialize(e.message());
        Player p = e.getPlayer();
        if (!wisps.containsKey(p.getUniqueId())) return;
        e.setCancelled(true);
        Bukkit.getScheduler().runTask(plugin, () -> {
            State s = wisps.get(p.getUniqueId());
            if (s == null || s.closing) return;
            int style = styleOf(s);
            say(p, text, style, s.big);
            for (Player other : Bukkit.getOnlinePlayers()) if (canSee(s, p, other)) say(other, text, style, s.big);
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void message(PlayerCommandPreprocessEvent e) {
        State s = wisps.get(e.getPlayer().getUniqueId());
        if (s == null) return;
        String[] parts = e.getMessage().split(" ", 3);
        if (!parts[0].toLowerCase().matches("/(minecraft:)?(msg|tell|w|whisper)")) return;
        e.setCancelled(true);
        Player target = parts.length == 3 ? Bukkit.getPlayerExact(parts[1]) : null;
        if (target == null) {
            e.getPlayer().sendMessage("Usage: /msg <online player> <message>");
            return;
        }
        int style = styleOf(s);
        say(target, parts[2], style, s.big);
        if (!target.equals(e.getPlayer())) say(e.getPlayer(), parts[2], style, s.big);
    }

    // ---------- while transformed ----------
    @EventHandler
    public void swap(PlayerSwapHandItemsEvent e) {
        State s = wisps.get(e.getPlayer().getUniqueId());
        if (s == null) return;
        e.setCancelled(true);
        if (s.closing) return;
        changeForm(e.getPlayer(), s, !s.big);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void damage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player && isWisp((Player) e.getEntity())
                && e.getCause() != EntityDamageEvent.DamageCause.KILL) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void attack(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player && isWisp((Player) e.getDamager())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void target(EntityTargetEvent e) {
        if (e.getTarget() instanceof Player && isWisp((Player) e.getTarget())) e.setCancelled(true);
    }

    @EventHandler
    public void join(PlayerJoinEvent e) {
        Player joined = e.getPlayer();
        for (Map.Entry<UUID, State> entry : wisps.entrySet()) {
            Player wisp = Bukkit.getPlayer(entry.getKey());
            if (wisp == null) continue;
            joined.hidePlayer(plugin, wisp);
            State s = entry.getValue();
            if (s.star != null && canSee(s, wisp, joined)) joined.showEntity(plugin, s.star);
        }
    }

    @EventHandler
    public void quit(PlayerQuitEvent e) {
        finish(e.getPlayer());
        speech.remove(e.getPlayer().getUniqueId());
    }

    // ---------- commands ----------
    // /rg wisp set <player> [big|small] [viewer] | form <player> big|small | text <player> big|small|auto | clear <player>
    void command(CommandSender sender, String[] args) {
        String action = args.length > 1 ? args[1].toLowerCase() : "";
        Player p = args.length > 2 ? Bukkit.getPlayerExact(args[2]) : null;
        String usage = "Usage: /rg wisp set <player> [big|small] [viewer], form <player> big|small, text <player> big|small|auto, clear <player>";
        if (p == null) { sender.sendMessage(usage); return; }
        boolean big = false;
        Player viewer = null;
        for (int i = 3; i < args.length; i++) {
            if (args[i].equalsIgnoreCase("big")) big = true;
            else if (!args[i].equalsIgnoreCase("small")) {
                viewer = Bukkit.getPlayerExact(args[i]);
                if (viewer == null) {
                    sender.sendMessage(args[i] + " is not online.");
                    return;
                }
            }
        }
        if (action.equals("set") && !p.equals(viewer)) {
            set(p, big, viewer);
            sender.sendMessage(p.getName() + " is now a " + (big ? "big" : "small") + " wisp, visible to "
                    + (viewer == null ? "everyone" : viewer.getName()) + ".");
        } else if (action.equals("clear")) {
            clear(p);
            sender.sendMessage(p.getName() + " is no longer a wisp.");
        } else if (isWisp(p) && action.equals("form") && args.length > 3) {
            changeForm(p, wisps.get(p.getUniqueId()), big);
            sender.sendMessage(p.getName() + " is now the " + (big ? "big" : "small") + " wisp.");
        } else if (isWisp(p) && action.equals("text") && args.length > 3) {
            wisps.get(p.getUniqueId()).text = args[3].equalsIgnoreCase("big") ? 1 : args[3].equalsIgnoreCase("small") ? 2 : 0;
            sender.sendMessage(p.getName() + "'s text is now " + args[3].toLowerCase() + ".");
        } else {
            sender.sendMessage(usage);
        }
    }
}
