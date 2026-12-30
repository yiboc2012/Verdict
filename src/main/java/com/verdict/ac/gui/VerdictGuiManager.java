package com.verdict.ac.gui;

import com.verdict.ac.VerdictPlugin;
import com.verdict.ac.alert.ViolationStore;
import com.verdict.ac.check.CheckCategory;
import com.verdict.ac.check.CheckRegistry;
import com.verdict.ac.data.PlayerData;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Interactive Chest GUI Control Center (/verdict gui) & Live Forensic Player Inspector (/verdict inspect <player>).
 */
public final class VerdictGuiManager {

    private enum GuiType { MAIN_DASHBOARD, CATEGORY_CHECKS, PLAYER_INSPECT }

    private record VerdictGuiHolder(GuiType type, CheckCategory category, UUID targetUuid) implements InventoryHolder {
        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private final VerdictPlugin plugin;

    public VerdictGuiManager(VerdictPlugin plugin) {
        this.plugin = plugin;
    }

    public void openMainDashboard(Player admin) {
        Inventory inv = Bukkit.createInventory(
                new VerdictGuiHolder(GuiType.MAIN_DASHBOARD, null, null),
                54,
                Component.text("Verdict Anti-Cheat Control Center", NamedTextColor.DARK_RED, TextDecoration.BOLD)
        );

        fillBorder(inv, Material.GRAY_STAINED_GLASS_PANE);

        long enabledChecks = plugin.getCheckRegistry().getAll().stream()
                .filter(CheckRegistry.CheckInfo::isEnabled).count();
        int totalChecks = plugin.getCheckRegistry().getAll().size();

        // Slot 4: Engine Telemetry Overview
        inv.setItem(4, createItem(Material.BEACON,
                Component.text("Verdict v2.0.0 — PaperMC 26.4.1", NamedTextColor.RED, TextDecoration.BOLD),
                List.of(
                        noItalic(Component.text("Engine Status: ", NamedTextColor.GRAY)
                                .append(Component.text(plugin.getVerdictConfig().enabled ? "ACTIVE" : "PAUSED",
                                        plugin.getVerdictConfig().enabled ? NamedTextColor.GREEN : NamedTextColor.RED))),
                        noItalic(Component.text("Active Checks: ", NamedTextColor.GRAY)
                                .append(Component.text(enabledChecks + " / " + totalChecks, NamedTextColor.GOLD))),
                        noItalic(Component.text("Server TPS: ", NamedTextColor.GRAY)
                                .append(Component.text(String.format("%.2f TPS", plugin.getTpsMonitor().getCurrentTps()),
                                        NamedTextColor.AQUA))),
                        noItalic(Component.text("Auto Perm-Ban Threshold: ", NamedTextColor.GRAY)
                                .append(Component.text("> " + plugin.getVerdictConfig().maxFlags + " Flags (PERM BAN)",
                                        NamedTextColor.DARK_RED, TextDecoration.BOLD)))
                )));

        // Row 2 (Slots 19, 20, 21, 22, 23): The 5 Check Category Cards
        int[] catSlots = new int[]{19, 20, 21, 22, 23};
        CheckCategory[] categories = CheckCategory.values();
        for (int i = 0; i < categories.length; i++) {
            CheckCategory cat = categories[i];
            List<CheckRegistry.CheckInfo> list = plugin.getCheckRegistry().getByCategory(cat);
            long onCount = list.stream().filter(CheckRegistry.CheckInfo::isEnabled).count();
            inv.setItem(catSlots[i], createItem(cat.getIcon(),
                    Component.text(cat.getDisplayName() + " Checks", cat.getColor(), TextDecoration.BOLD),
                    List.of(
                            noItalic(Component.text("Enabled: ", NamedTextColor.GRAY)
                                    .append(Component.text(onCount + " / " + list.size(), NamedTextColor.GREEN))),
                            Component.empty(),
                            noItalic(Component.text("Click to configure checks", NamedTextColor.YELLOW))
                    )));
        }

        // Slot 25: Toggle Personal Alerts
        boolean alertsOn = plugin.getAlertManager().hasAlertsEnabled(admin.getUniqueId());
        inv.setItem(25, createItem(alertsOn ? Material.LIME_DYE : Material.GRAY_DYE,
                Component.text("Live Violation Alerts: " + (alertsOn ? "ON" : "MUTED"),
                        alertsOn ? NamedTextColor.GREEN : NamedTextColor.RED, TextDecoration.BOLD),
                List.of(noItalic(Component.text("Click to toggle chat alerts", NamedTextColor.YELLOW)))));

        // Row 4 (Slots 28..34): Top Flagged Online Players
        List<Player> sortedPlayers = new ArrayList<>(Bukkit.getOnlinePlayers());
        sortedPlayers.sort(Comparator.comparingInt(
                (Player p) -> plugin.getViolationStore().getTotalFlags(p.getUniqueId())).reversed());

        int headSlot = 28;
        for (Player p : sortedPlayers) {
            if (headSlot > 34) break;
            int flags = plugin.getViolationStore().getTotalFlags(p.getUniqueId());
            inv.setItem(headSlot++, createPlayerHead(p, flags, plugin.getVerdictConfig().maxFlags));
        }

        // Slot 49: Hot-Reload Config
        inv.setItem(49, createItem(Material.REDSTONE_TORCH,
                Component.text("Hot-Reload Configuration", NamedTextColor.GOLD, TextDecoration.BOLD),
                List.of(noItalic(Component.text("Click to reload config.yml", NamedTextColor.YELLOW)))));

        admin.openInventory(inv);
    }

    public void openCategoryMenu(Player admin, CheckCategory category) {
        Inventory inv = Bukkit.createInventory(
                new VerdictGuiHolder(GuiType.CATEGORY_CHECKS, category, null),
                54,
                Component.text("Verdict — " + category.getDisplayName(), category.getColor(), TextDecoration.BOLD)
        );
        fillBorder(inv, Material.BLACK_STAINED_GLASS_PANE);

        List<CheckRegistry.CheckInfo> checks = plugin.getCheckRegistry().getByCategory(category);
        int[] innerSlots = new int[]{
                10, 11, 12, 13, 14, 15, 16,
                19, 20, 21, 22, 23, 24, 25,
                28, 29, 30, 31, 32, 33, 34,
                37, 38, 39, 40, 41, 42, 43
        };

        for (int i = 0; i < checks.size() && i < innerSlots.length; i++) {
            CheckRegistry.CheckInfo info = checks.get(i);
            boolean on = info.isEnabled();
            inv.setItem(innerSlots[i], createItem(
                    on ? Material.EMERALD_BLOCK : Material.REDSTONE_BLOCK,
                    Component.text(info.getDisplayName() + (on ? " [ENABLED]" : " [DISABLED]"),
                            on ? NamedTextColor.GREEN : NamedTextColor.RED, TextDecoration.BOLD),
                    List.of(
                            noItalic(Component.text("ID: ", NamedTextColor.DARK_GRAY)
                                    .append(Component.text(info.getId(), NamedTextColor.GRAY))),
                            noItalic(Component.text("VL Threshold: ", NamedTextColor.GRAY)
                                    .append(Component.text(String.format("%.1f", info.getThreshold()), NamedTextColor.GOLD))),
                            noItalic(Component.text("Mitigation: ", NamedTextColor.GRAY)
                                    .append(Component.text(info.isMitigate() ? "Cancel/Setback" : "Alert Only",
                                            NamedTextColor.AQUA))),
                            noItalic(Component.text(info.getDescription(), NamedTextColor.WHITE)),
                            Component.empty(),
                            noItalic(Component.text("Click to toggle ON/OFF", NamedTextColor.YELLOW))
                    )
            ));
        }

        inv.setItem(49, createItem(Material.ARROW,
                Component.text("Back to Main Dashboard", NamedTextColor.YELLOW, TextDecoration.BOLD),
                List.of()));

        admin.openInventory(inv);
    }

    public void openPlayerInspector(Player admin, Player target) {
        Inventory inv = Bukkit.createInventory(
                new VerdictGuiHolder(GuiType.PLAYER_INSPECT, null, target.getUniqueId()),
                45,
                Component.text("Inspect: " + target.getName(), NamedTextColor.RED, TextDecoration.BOLD)
        );
        fillBorder(inv, Material.GRAY_STAINED_GLASS_PANE);

        PlayerData data = plugin.getDataManager().getOrCreate(target);
        int totalFlags = plugin.getViolationStore().getTotalFlags(target.getUniqueId());
        int maxFlags = plugin.getVerdictConfig().maxFlags;

        inv.setItem(4, createPlayerHead(target, totalFlags, maxFlags));

        // Category breakdown cards (Slots 19..23)
        CheckCategory[] cats = CheckCategory.values();
        for (int i = 0; i < cats.length; i++) {
            CheckCategory c = cats[i];
            int catFlags = plugin.getViolationStore().getCategoryFlags(target.getUniqueId(), c);
            double activeVl = data.getCategoryVlSum(plugin.getCheckRegistry(), c);
            inv.setItem(19 + i, createItem(c.getIcon(),
                    Component.text(c.getDisplayName(), c.getColor(), TextDecoration.BOLD),
                    List.of(
                            noItalic(Component.text("Historical Flags: ", NamedTextColor.GRAY)
                                    .append(Component.text(String.valueOf(catFlags), NamedTextColor.GOLD))),
                            noItalic(Component.text("Active Live VL: ", NamedTextColor.GRAY)
                                    .append(Component.text(String.format("%.1f", activeVl), NamedTextColor.RED)))
                    )));
        }

        // Recent Violations card (Slot 25)
        List<ViolationStore.ViolationRecord> recs = plugin.getViolationStore().getRecentRecords(target.getUniqueId());
        List<Component> recLore = new ArrayList<>();
        if (recs.isEmpty()) {
            recLore.add(noItalic(Component.text("Clean — zero violations recorded.", NamedTextColor.GREEN)));
        } else {
            for (int i = 0; i < Math.min(6, recs.size()); i++) {
                ViolationStore.ViolationRecord r = recs.get(i);
                recLore.add(noItalic(Component.text("#" + r.flagNumber() + " ", NamedTextColor.GOLD)
                        .append(Component.text(r.checkName(), NamedTextColor.RED))
                        .append(Component.text(" (" + r.details() + ")", NamedTextColor.GRAY))));
            }
        }
        inv.setItem(25, createItem(Material.PAPER,
                Component.text("Recent Forensic Flags", NamedTextColor.YELLOW, TextDecoration.BOLD), recLore));

        // Action buttons: Deploy AntiBot Probe (Slot 30), Reset Flags (Slot 31), Immediate Perm-Ban (Slot 32)
        inv.setItem(30, createItem(Material.ARMOR_STAND,
                Component.text("Deploy Invisible AntiBot Probe", NamedTextColor.AQUA, TextDecoration.BOLD),
                List.of(noItalic(Component.text("Spawns a 16-tick packet-only decoy behind their head", NamedTextColor.GRAY)))));

        inv.setItem(31, createItem(Material.MILK_BUCKET,
                Component.text("Reset All Flags & VLs", NamedTextColor.GREEN, TextDecoration.BOLD),
                List.of(noItalic(Component.text("Clears persistent flag count and active VLs", NamedTextColor.GRAY)))));

        inv.setItem(32, createItem(Material.ANVIL,
                Component.text("Execute Immediate Permanent Ban", NamedTextColor.DARK_RED, TextDecoration.BOLD),
                List.of(noItalic(Component.text("Permanently bans and kicks this player now", NamedTextColor.RED)))));

        inv.setItem(40, createItem(Material.ARROW,
                Component.text("Back to Main Dashboard", NamedTextColor.YELLOW, TextDecoration.BOLD), List.of()));

        admin.openInventory(inv);
    }

    /**
     * Handles clicks inside Verdict admin GUIs. Returns true if the inventory belongs to Verdict.
     */
    public boolean handleGuiClick(Player admin, InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof VerdictGuiHolder holder)) {
            return false;
        }
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= event.getView().getTopInventory().getSize()) return true;

        switch (holder.type()) {
            case MAIN_DASHBOARD -> {
                CheckCategory[] cats = CheckCategory.values();
                if (slot >= 19 && slot <= 23) {
                    openCategoryMenu(admin, cats[slot - 19]);
                } else if (slot == 25) {
                    boolean nowOn = plugin.getAlertManager().toggleAlerts(admin.getUniqueId());
                    admin.sendMessage(Component.text("[Verdict] Live alerts " + (nowOn ? "ENABLED." : "MUTED."),
                            nowOn ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
                    openMainDashboard(admin);
                } else if (slot >= 28 && slot <= 34) {
                    ItemStack clicked = event.getCurrentItem();
                    if (clicked != null && clicked.getType() == Material.PLAYER_HEAD
                            && clicked.getItemMeta() instanceof SkullMeta sm && sm.getOwningPlayer() != null
                            && sm.getOwningPlayer().getPlayer() != null) {
                        openPlayerInspector(admin, sm.getOwningPlayer().getPlayer());
                    }
                } else if (slot == 49) {
                    plugin.reloadVerdictConfig();
                    admin.sendMessage(Component.text("[Verdict] Configuration reloaded.", NamedTextColor.GREEN));
                    openMainDashboard(admin);
                }
            }
            case CATEGORY_CHECKS -> {
                if (slot == 49) {
                    openMainDashboard(admin);
                    return true;
                }
                List<CheckRegistry.CheckInfo> list = plugin.getCheckRegistry().getByCategory(holder.category());
                int[] innerSlots = new int[]{
                        10, 11, 12, 13, 14, 15, 16,
                        19, 20, 21, 22, 23, 24, 25,
                        28, 29, 30, 31, 32, 33, 34,
                        37, 38, 39, 40, 41, 42, 43
                };
                for (int i = 0; i < innerSlots.length && i < list.size(); i++) {
                    if (innerSlots[i] == slot) {
                        CheckRegistry.CheckInfo info = list.get(i);
                        info.setEnabled(!info.isEnabled());
                        openCategoryMenu(admin, holder.category());
                        return true;
                    }
                }
            }
            case PLAYER_INSPECT -> {
                if (slot == 40) {
                    openMainDashboard(admin);
                    return true;
                }
                Player target = holder.targetUuid() != null ? Bukkit.getPlayer(holder.targetUuid()) : null;
                if (target == null) {
                    admin.closeInventory();
                    return true;
                }
                PlayerData data = plugin.getDataManager().getOrCreate(target);
                if (slot == 30) {
                    boolean ok = plugin.getAntiBotManager().deployProbe(target, data, true);
                    admin.sendMessage(Component.text(ok
                                    ? "[Verdict] Deployed behind-camera packet decoy probe on " + target.getName()
                                    : "[Verdict] Probe already active or unavailable.",
                            ok ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
                } else if (slot == 31) {
                    data.resetAllVls();
                    plugin.getViolationStore().resetPlayer(target.getUniqueId());
                    admin.sendMessage(Component.text("[Verdict] Reset all flags & VLs for " + target.getName(),
                            NamedTextColor.GREEN));
                    openPlayerInspector(admin, target);
                } else if (slot == 32) {
                    admin.closeInventory();
                    int flags = plugin.getViolationStore().getTotalFlags(target.getUniqueId());
                    plugin.getAlertManager().executePermanentBan(target, flags, "Manual Staff Inspector Ban",
                            "Banned by " + admin.getName());
                }
            }
        }
        return true;
    }

    private ItemStack createPlayerHead(Player target, int flags, int maxFlags) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) head.getItemMeta();
        meta.setOwningPlayer(target);
        PlayerData data = plugin.getDataManager().getOrCreate(target);
        NamedTextColor flagColor = flags > maxFlags * 0.75 ? NamedTextColor.DARK_RED
                : (flags > 0 ? NamedTextColor.GOLD : NamedTextColor.GREEN);

        meta.displayName(noItalic(Component.text(target.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD)));
        meta.lore(List.of(
                noItalic(Component.text("Flags: ", NamedTextColor.GRAY)
                        .append(Component.text(flags + " / " + maxFlags + " (> " + maxFlags + " = PERM BAN)", flagColor))),
                noItalic(Component.text("Ping: ", NamedTextColor.GRAY)
                        .append(Component.text(target.getPing() + " ms", NamedTextColor.AQUA))),
                noItalic(Component.text("Client Brand: ", NamedTextColor.GRAY)
                        .append(Component.text(data.clientBrand, NamedTextColor.WHITE))),
                noItalic(Component.text("Detected Mods: ", NamedTextColor.GRAY)
                        .append(Component.text(data.detectedMods.isEmpty()
                                ? "None reported" : String.join(", ", data.detectedMods), NamedTextColor.GRAY))),
                Component.empty(),
                noItalic(Component.text("Click to inspect player", NamedTextColor.GREEN))
        ));
        head.setItemMeta(meta);
        return head;
    }

    private ItemStack createItem(Material mat, Component title, List<Component> lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(noItalic(title));
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private void fillBorder(Inventory inv, Material pane) {
        ItemStack filler = createItem(pane, Component.text(" "), List.of());
        int size = inv.getSize();
        for (int i = 0; i < size; i++) {
            if (i < 9 || i >= size - 9 || i % 9 == 0 || i % 9 == 8) {
                inv.setItem(i, filler);
            }
        }
    }

    private static Component noItalic(Component c) {
        return c.decoration(TextDecoration.ITALIC, false);
    }
}
