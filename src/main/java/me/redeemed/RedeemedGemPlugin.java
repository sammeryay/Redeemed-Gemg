package me.redeemed;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class RedeemedGemPlugin extends JavaPlugin {
    static final String[] SECTIONS = {"passives", "left", "middle", "right", "wisp"};
    // min, max, step for sliders in the config menu
    private static final Map<String, float[]> RANGES = Map.ofEntries(
            Map.entry("extra-hearts", new float[]{0, 20, 1}),
            Map.entry("second-chance-lockout", new float[]{0, 900, 10}),
            Map.entry("sight-cost", new float[]{0, 10, 1}),
            Map.entry("sight-duration", new float[]{1, 120, 1}),
            Map.entry("mark-bonus", new float[]{0, 200, 5}),
            Map.entry("armor-repair", new float[]{0, 100, 1}),
            Map.entry("big-scale", new float[]{1, 20, 0.5f}),
            Map.entry("orbit-orbs", new float[]{0, 16, 1}),
            Map.entry("orbit-radius", new float[]{0.5f, 8, 0.5f}),
            Map.entry("speech-speed", new float[]{2, 40, 1}),
            Map.entry("speech-words", new float[]{1, 30, 1}),
            Map.entry("speech-hold", new float[]{1, 15, 0.5f}),
            Map.entry("voice-volume", new float[]{0, 2, 0.1f}));

    Abilities abilities;
    Mythic mythic;
    Wisp wisp;
    Palace palace;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getConfig().options().copyDefaults(true); // adds any new settings to an older config.yml
        saveConfig();
        abilities = new Abilities(this);
        mythic = new Mythic(this);
        wisp = new Wisp(this);
        getServer().getPluginManager().registerEvents(mythic, this);
        getServer().getPluginManager().registerEvents(wisp, this);
        palace = new Palace(this);
        getServer().getPluginManager().registerEvents(palace, this);
        palace.load();
        getServer().getScheduler().runTaskTimer(this, wisp::tick, 2L, 2L);
        getCommand("redeemed").setExecutor(mythic);
        GemListener listener = new GemListener(this);
        getServer().getPluginManager().registerEvents(listener, this);
        getServer().getScheduler().runTaskTimer(this, listener::tick, 10L, 10L);
    }

    @Override
    public void onDisable() {
        if (abilities != null) abilities.cleanup();
        if (wisp != null) wisp.cleanup();
    }

    NamespacedKey key(String name) { return new NamespacedKey(this, name); }

    double num(String path) { return getConfig().getDouble(path); }

    boolean flag(String path) { return getConfig().getBoolean(path); }

    // ---------- the gem item ----------
    private static final String SMALL = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀѕᴛᴜᴠᴡxʏᴢ";

    static String caps(String text) {
        StringBuilder out = new StringBuilder();
        for (char c : text.toCharArray()) {
            char l = Character.toLowerCase(c);
            out.append(l >= 'a' && l <= 'z' ? SMALL.charAt(l - 'a') : c);
        }
        return out.toString();
    }

    private Component t(String text, int rgb) {
        return Component.text(text, TextColor.color(rgb)).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
    }

    private Component icon(char glyph) {
        return Component.text(String.valueOf(glyph), NamedTextColor.WHITE).font(Key.key("redeemedgem", "hud"))
                .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
    }

    private Component gradient(String text, int from, int to) {
        Component out = Component.empty();
        for (int i = 0; i < text.length(); i++) {
            float f = text.length() < 2 ? 0 : (float) i / (text.length() - 1);
            out = out.append(Component.text(String.valueOf(text.charAt(i)), TextColor.lerp(f, TextColor.color(from), TextColor.color(to))));
        }
        return out.decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
    }

    // middle ability icon, then the section name in gradient text
    private Component header(String text, int from, int to) {
        return icon('\uE101').append(Component.text(" ")).append(gradient(text.toUpperCase(), from, to));
    }

    // the slot icon sits on the left of the power name
    private Component power(String name, char slotIcon) {
        return t("- ", 0xAAAAAA).append(icon(slotIcon)).append(Component.text(" "))
                .append(t(caps(name), 0xFFFFFF));
    }

    ItemStack createGem() {
        ItemStack item = new ItemStack(Material.PRISMARINE_SHARD);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(t(caps("Redeemed "), 0xFFC400).append(t(caps("Gem"), 0xFFF08A)));
        List<Component> lore = new ArrayList<>();
        lore.add(t(" (Mythic)", 0xB57BFF));
        lore.add(t(caps("Repurposes the fallen"), 0xFFFFFF).decorate(net.kyori.adventure.text.format.TextDecoration.BOLD));
        lore.add(Component.empty());
        lore.add(header("Passives", 0xFFC400, 0xFFF3B0));
        for (String s : new String[]{"Redemption", "Redeeming Hearts", "Second Chance", "Soulbound", "Sustenance", "True Sight"})
            lore.add(t("- " + s, 0xAAAAAA));
        lore.add(Component.empty());
        lore.add(header("Ability", 0x2FE0D0, 0xB8FFF6));
        lore.add(t("- ", 0xAAAAAA).append(t("Ascension", 0xFFC400)).append(Component.text(" ")).append(icon('\uE101')));
        lore.add(Component.empty());
        lore.add(header("Powers", 0x2FE0D0, 0xB8FFF6));
        lore.add(power("Mark of Judgement", '\uE100'));
        lore.add(power("Seraphic Burst", '\uE100'));
        lore.add(Component.empty());
        lore.add(power("Sacred Impalement", '\uE102'));
        lore.add(power("Swords of Temptation", '\uE102'));
        lore.add(power("Seraphic Throw", '\uE102'));
        meta.lore(lore);
        meta.setItemModel(new NamespacedKey("redeemedgem", "redeemed_gem"));
        meta.setEnchantmentGlintOverride(true);
        meta.setMaxStackSize(1);
        meta.getPersistentDataContainer().set(key("gem"), PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    boolean isGem(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(key("gem"), PersistentDataType.BYTE);
    }

    boolean hasGem(Player p) {
        for (ItemStack item : p.getInventory().getContents()) if (isGem(item)) return true;
        return isGem(p.getItemOnCursor());
    }

    boolean trusts(Player owner, UUID other) {
        String list = owner.getPersistentDataContainer().getOrDefault(key("trust"), PersistentDataType.STRING, "");
        return list.contains(other.toString());
    }

    private void setTrust(Player owner, UUID other, boolean trusted) {
        String list = owner.getPersistentDataContainer().getOrDefault(key("trust"), PersistentDataType.STRING, "");
        list = list.replace(other + ";", "");
        if (trusted) list += other + ";";
        owner.getPersistentDataContainer().set(key("trust"), PersistentDataType.STRING, list);
    }

    // ---------- commands ----------
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase() : "";
        Player target = args.length > 1 ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player ? (Player) sender : null);
        if (sub.equals("trust") || sub.equals("untrust")) {
            if (!(sender instanceof Player) || target == null || args.length < 2) {
                sender.sendMessage("Usage: /rg " + sub + " <online player>");
                return true;
            }
            setTrust((Player) sender, target.getUniqueId(), sub.equals("trust"));
            sender.sendMessage(Component.text(target.getName() + " is now " + sub + "ed.", NamedTextColor.YELLOW));
            return true;
        }
        if (sub.equals("track") && sender instanceof Player) {
            Player me = (Player) sender;
            if (args.length < 2) {
                openTrackMenu(me);
            } else if (args[1].equalsIgnoreCase("nearest")) {
                abilities.tracked.remove(me.getUniqueId());
                me.sendMessage(Component.text("True Sight will track the nearest player.", NamedTextColor.YELLOW));
            } else if (target != null && !target.equals(me)) {
                abilities.tracked.put(me.getUniqueId(), target.getUniqueId());
                me.sendMessage(Component.text("True Sight will track " + target.getName() + ".", NamedTextColor.YELLOW));
            } else {
                me.sendMessage("Usage: /rg track <online player|nearest>");
            }
            return true;
        }
        if (sub.equals("dimension")) {
            palace.command(sender, args);
            return true;
        }
        if (!sender.hasPermission("redeemedgem.admin")) {
            sender.sendMessage("Usage: /rg trust|untrust|track <player>, dimension enter|leave");
            return true;
        }
        if (sub.equals("give") && target != null) {
            target.getInventory().addItem(createGem());
        } else if (sub.equals("cooldown") && target != null) {
            abilities.resetCooldowns(target);
        } else if (sub.equals("reload")) {
            reloadConfig();
        } else if (sub.equals("wisp")) {
            wisp.command(sender, args);
        } else if (sub.equals("config") && sender instanceof Player) {
            if (args.length > 1 && getConfig().isConfigurationSection(args[1].toLowerCase())) openSection((Player) sender, args[1].toLowerCase());
            else openMainMenu((Player) sender);
        } else {
            sender.sendMessage("/rg give|cooldown [player], trust|untrust|track <player>, wisp set|form|text|clear, config, reload");
        }
        return true;
    }

    List<String> complete(String[] args, boolean redeemedCommand) {
        List<String> players = Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        List<String> options = List.of();
        if (redeemedCommand) {
            if (args.length == 1) options = List.of("mythic", "wisp");
            else if (args[0].equalsIgnoreCase("wisp")) options = wispOptions(args, players);
            else if (args[0].equalsIgnoreCase("mythic"))
                options = args.length == 2 ? List.of("Eternity", "Wraith", "Dragon") : args.length == 3 ? List.of("set", "clear") : players;
        } else if (args.length == 1) {
            options = List.of("give", "cooldown", "trust", "untrust", "track", "wisp", "dimension", "config", "reload");
        } else if (args[0].equalsIgnoreCase("wisp")) {
            options = wispOptions(args, players);
        } else if (args[0].equalsIgnoreCase("dimension")) {
            options = args.length == 2 ? List.of("enter", "leave", "set", "clear", "rebuild") : args.length == 3 && args[1].equalsIgnoreCase("set") ? players : List.of();
        } else if (args[0].equalsIgnoreCase("config") && args.length == 2) {
            options = List.of(SECTIONS);
        } else if (args.length == 2) {
            options = args[0].equalsIgnoreCase("track") ? java.util.stream.Stream.concat(java.util.stream.Stream.of("nearest"), players.stream()).toList() : players;
        }
        String typed = args[args.length - 1].toLowerCase();
        return options.stream().filter(s -> s.toLowerCase().startsWith(typed)).toList();
    }

    // wisp <set|form|text|clear> <player> <big|small> [viewer]
    private List<String> wispOptions(String[] args, List<String> players) {
        int n = args.length - 1;
        if (n == 1) return List.of("set", "form", "text", "clear");
        if (n == 2) return players;
        String action = args[1].toLowerCase();
        if (n == 3 && action.equals("text")) return List.of("big", "small", "auto");
        if (n == 3 && (action.equals("set") || action.equals("form"))) return List.of("big", "small");
        if (n == 4 && action.equals("set")) return players;
        return List.of();
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return complete(args, false);
    }

    // ---------- config menu (dialogs) ----------
    void openMainMenu(Player player) {
        List<ActionButton> buttons = new ArrayList<>();
        for (String section : SECTIONS) {
            buttons.add(ActionButton.create(Component.text(section.substring(0, 1).toUpperCase() + section.substring(1)),
                    Component.text("Edit the " + section + " settings"), 150,
                    DialogAction.customClick((view, audience) -> openSection(player, section), ClickCallback.Options.builder().build())));
        }
        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(Component.text("Redeemed Gem Config")).build())
                .type(DialogType.multiAction(buttons, ActionButton.create(Component.text("Close"), null, 100, null), 2)));
        player.showDialog(dialog);
    }

    private void openSection(Player player, String section) {
        List<String> keys = new ArrayList<>();
        List<DialogInput> inputs = new ArrayList<>();
        for (String k : getConfig().getConfigurationSection(section).getKeys(false)) {
            Object value = getConfig().get(section + "." + k);
            String id = k.replace('-', '_');
            Component label = Component.text(k.replace('-', ' '));
            if (value instanceof Boolean) {
                keys.add(k);
                inputs.add(DialogInput.bool(id, label).initial((Boolean) value).build());
            } else if (value instanceof Number) {
                float v = ((Number) value).floatValue();
                float[] range = RANGES.getOrDefault(k, k.contains("cooldown") ? new float[]{0, 600, 5} : new float[]{0, 40, 0.5f});
                keys.add(k);
                inputs.add(DialogInput.numberRange(id, label, range[0], Math.max(range[1], v)).step(range[2]).initial(v).width(300).build());
            }
        }
        DialogAction save = DialogAction.customClick((view, audience) -> {
            for (String k : keys) {
                String id = k.replace('-', '_');
                Object old = getConfig().get(section + "." + k);
                if (old instanceof Boolean) {
                    Boolean b = view.getBoolean(id);
                    if (b != null) getConfig().set(section + "." + k, b);
                } else {
                    Float f = view.getFloat(id);
                    if (f != null) getConfig().set(section + "." + k, f.doubleValue());
                }
            }
            saveConfig();
            player.sendMessage(Component.text("Saved the " + section + " settings.", NamedTextColor.GREEN));
            openMainMenu(player);
        }, ClickCallback.Options.builder().build());
        DialogAction back = DialogAction.customClick((view, audience) -> openMainMenu(player), ClickCallback.Options.builder().build());
        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(Component.text("Config: " + section)).inputs(inputs).build())
                .type(DialogType.confirmation(
                        ActionButton.create(Component.text("Save"), null, 100, save),
                        ActionButton.create(Component.text("Back"), null, 100, back))));
        player.showDialog(dialog);
    }

    // ---------- True Sight target menu ----------
    void openTrackMenu(Player player) {
        List<ActionButton> buttons = new ArrayList<>();
        buttons.add(ActionButton.create(Component.text("Nearest player"), null, 150,
                DialogAction.customClick((view, audience) -> {
                    abilities.tracked.remove(player.getUniqueId());
                    player.sendMessage(Component.text("True Sight will track the nearest player.", NamedTextColor.YELLOW));
                }, ClickCallback.Options.builder().build())));
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.equals(player)) continue;
            UUID id = other.getUniqueId();
            String name = other.getName();
            buttons.add(ActionButton.create(Component.text(name), null, 150,
                    DialogAction.customClick((view, audience) -> {
                        abilities.tracked.put(player.getUniqueId(), id);
                        player.sendMessage(Component.text("True Sight will track " + name + ".", NamedTextColor.YELLOW));
                    }, ClickCallback.Options.builder().build())));
        }
        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(Component.text("True Sight: who to track?")).build())
                .type(DialogType.multiAction(buttons, ActionButton.create(Component.text("Cancel"), null, 100, null), 2)));
        player.showDialog(dialog);
    }
}
