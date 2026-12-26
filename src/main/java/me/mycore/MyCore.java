package me.mycore;

import java.io.File;
import java.io.IOException;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;

public class MyCore extends JavaPlugin implements Listener {
    private File file;
    private YamlConfiguration data;

    private static class Menu implements InventoryHolder {
        final boolean shop;
        Inventory inv;
        Menu(boolean shop, int size, String title) {
            this.shop = shop;
            inv = Bukkit.createInventory(this, size, Component.text(title));
        }
        public Inventory getInventory() { return inv; }
    }

    @Override public void onEnable() {
        saveDefaultConfig();
        file = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(file);
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override public void onDisable() {
        // close sell menus so nobody loses items on reload or restart
        for (Player p : Bukkit.getOnlinePlayers())
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Menu m) {
                if (!m.shop) sellAll(p, m.inv);
                p.closeInventory();
            }
    }

    private void save() {
        try { data.save(file); } catch (IOException e) { getLogger().severe("Could not save data: " + e.getMessage()); }
    }

    private long bal(UUID id) { return data.getLong("money." + id, getConfig().getLong("starting-balance")); }

    private void setBal(UUID id, long amount) { data.set("money." + id, amount); save(); }

    private long price(Material m, String type) { return getConfig().getLong("shop." + m.name() + "." + type, 0); }

    @Override public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
        UUID id = p.getUniqueId();
        switch (cmd.getName()) {
            case "bal" -> p.sendMessage("Balance: $" + bal(id));
            case "pay" -> {
                if (args.length != 2) return false;
                Player to = Bukkit.getPlayerExact(args[0]);
                long amount;
                try { amount = Long.parseLong(args[1]); } catch (NumberFormatException e) { return false; }
                if (to == null || to.equals(p)) p.sendMessage("Pick another online player.");
                else if (amount <= 0 || amount > bal(id)) p.sendMessage("You can't pay that amount.");
                else {
                    setBal(id, bal(id) - amount);
                    setBal(to.getUniqueId(), bal(to.getUniqueId()) + amount);
                    p.sendMessage("Paid " + to.getName() + " $" + amount);
                    to.sendMessage(p.getName() + " paid you $" + amount);
                }
            }
            case "baltop" -> {
                var money = data.getConfigurationSection("money");
                if (money == null) { p.sendMessage("No balances yet."); return true; }
                money.getKeys(false).stream()
                    .sorted(Comparator.comparingLong((String k) -> money.getLong(k)).reversed())
                    .limit(10)
                    .forEach(k -> p.sendMessage(Bukkit.getOfflinePlayer(UUID.fromString(k)).getName() + ": $" + money.getLong(k)));
            }
            case "shop" -> openShop(p);
            case "sell" -> p.openInventory(new Menu(false, 54, "Sell (close to confirm)").inv);
            case "sethome" -> { data.set("home." + id, p.getLocation()); save(); p.sendMessage("Home set."); }
            case "home" -> go(p, "home." + id, "Use /sethome first.");
            case "setspawn" -> { data.set("spawn", p.getLocation()); save(); p.sendMessage("Spawn set."); }
            case "spawn" -> go(p, "spawn", "Spawn isn't set yet.");
            default -> { return false; }
        }
        return true;
    }

    private void go(Player p, String path, String missing) {
        Location loc = data.getLocation(path);
        if (loc == null) p.sendMessage(missing); else p.teleport(loc);
    }

    private void openShop(Player p) {
        Menu menu = new Menu(true, 54, "Shop");
        var section = getConfig().getConfigurationSection("shop");
        if (section != null) for (String key : section.getKeys(false)) {
            Material m = Material.matchMaterial(key);
            if (m == null || menu.inv.firstEmpty() < 0) continue;
            ItemStack item = new ItemStack(m);
            item.editMeta(meta -> meta.lore(List.of(
                Component.text("Buy 1: $" + price(m, "buy")),
                Component.text("Sell 1: $" + price(m, "sell")))));
            menu.inv.addItem(item);
        }
        p.openInventory(menu.inv);
    }

    @EventHandler public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Menu m) || !m.shop) return;
        e.setCancelled(true);
        if (e.getClickedInventory() != m.inv || e.getCurrentItem() == null || !e.isLeftClick()) return;
        Player p = (Player) e.getWhoClicked();
        Material type = e.getCurrentItem().getType();
        long cost = price(type, "buy");
        if (cost <= 0) return;
        if (bal(p.getUniqueId()) < cost) { p.sendMessage("Not enough money."); return; }
        if (!p.getInventory().addItem(new ItemStack(type)).isEmpty()) { p.sendMessage("Inventory full."); return; }
        setBal(p.getUniqueId(), bal(p.getUniqueId()) - cost);
    }

    @EventHandler public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu m && m.shop) e.setCancelled(true);
    }

    @EventHandler public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof Menu m && !m.shop) sellAll((Player) e.getPlayer(), m.inv);
    }

    private void sellAll(Player p, Inventory inv) {
        long total = 0;
        for (ItemStack item : inv.getContents()) {
            if (item == null) continue;
            long each = price(item.getType(), "sell");
            // only plain items sell, so named or enchanted gear is returned
            if (each > 0 && item.isSimilar(new ItemStack(item.getType()))) total += each * item.getAmount();
            else p.getInventory().addItem(item).values().forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
        }
        inv.clear();
        if (total > 0) { setBal(p.getUniqueId(), bal(p.getUniqueId()) + total); p.sendMessage("Sold for $" + total); }
    }
}
