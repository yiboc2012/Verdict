package com.verdict.ac.listener;

import com.verdict.ac.VerdictPlugin;
import com.verdict.ac.data.PlayerData;
import com.verdict.ac.packet.VerdictPacketHandler;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.RespawnAnchor;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPortalEnterEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import io.papermc.paper.event.packet.PlayerChunkLoadEvent;
import io.papermc.paper.event.packet.PlayerChunkUnloadEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * Unified PaperMC 26.4.1 Event Bridge routing gameplay events to all 5 Verdict check engines.
 */
public final class BukkitEventListener implements Listener {

    private final VerdictPlugin plugin;

    public BukkitEventListener(VerdictPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (plugin.getViolationStore().isMarkedPermanentlyBanned(event.getUniqueId())) {
            Component msg = Component.empty()
                    .append(Component.text("VERDICT ANTI-CHEAT\n", NamedTextColor.DARK_RED, TextDecoration.BOLD))
                    .append(Component.text("PERMANENTLY BANNED\n\n", NamedTextColor.RED, TextDecoration.BOLD))
                    .append(Component.text(plugin.getVerdictConfig().banReason, NamedTextColor.GRAY));
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, msg);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);
        data.onServerTeleport(player.getLocation(), false);

        VerdictPacketHandler.inject(plugin, player, data);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) return;
            String brand = player.getClientBrandName();
            if (brand != null) {
                data.clientBrand = brand;
                plugin.getExploitEngine().checkClientIdentifierForBannedCheats(
                        player, data, plugin.getVerdictConfig(), "Brand", brand);
            }
            plugin.getRenderEngine().sendMinimapFairPlayPayloads(player);
            plugin.getAntiXrayEngine().queueSurroundingChunks(player, data);
            int existingFlags = plugin.getViolationStore().getTotalFlags(player.getUniqueId());
            if (existingFlags >= plugin.getVerdictConfig().warningBossBarStartFlags) {
                plugin.getAlertManager().updateWarningBossBar(player, existingFlags);
            }
            plugin.getExploitEngine().startAnvilTranslationProbe(player, data);
        }, 15L);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onAsyncChat(AsyncChatEvent event) {
        var cfg = plugin.getVerdictConfig();
        if (!cfg.enabled || !cfg.antiChatSpamEnabled || cfg.chatCooldownMs <= 0L) return;

        Player player = event.getPlayer();
        if (cfg.enableBypassPermission && player.hasPermission("verdict.bypass")) return;

        PlayerData data = plugin.getDataManager().getOrCreate(player);
        long now = System.currentTimeMillis();
        long elapsed = now - data.lastChatMessageMs;
        if (data.lastChatMessageMs > 0L && elapsed < cfg.chatCooldownMs) {
            event.setCancelled(true);
            double remainingSec = (cfg.chatCooldownMs - elapsed) / 1000.0;
            player.sendMessage(Component.text(
                    String.format("[Verdict] Chat cooldown! Please wait %.1fs before sending another message.", remainingSec),
                    NamedTextColor.RED
            ));
            if (cfg.flagOnChatSpam) {
                Bukkit.getScheduler().runTask(plugin, () ->
                        plugin.getAlertManager().flag(player, data, com.verdict.ac.check.CheckRegistry.EXPLOIT_BADPACKETS,
                                "ChatSpam", String.format("Sent chat message after %dms (min %dms)", elapsed, cfg.chatCooldownMs), 1.0));
            }
            return;
        }
        data.lastChatMessageMs = now;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().get(player.getUniqueId());
        if (data != null) {
            plugin.getAntiBotManager().destroyProbe(player, data);
        }
        plugin.getAlertManager().hideWarningBossBar(player);
        VerdictPacketHandler.uninject(player);
        plugin.getDataManager().remove(player.getUniqueId());
        plugin.getViolationStore().saveIfDirty();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);
        data.onServerTeleport(player.getLocation(), false);
        data.disguisedStorageBlocks.clear();
        data.occludedHiddenEntities.clear();
        data.obfuscatedXrayByChunk.clear();
        data.pendingXrayChunks.clear();
        data.pendingXrayChunkSet.clear();
        data.lastXrayRevealX = Integer.MIN_VALUE;
        plugin.getRenderEngine().sendMinimapFairPlayPayloads(player);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) plugin.getAntiXrayEngine().queueSurroundingChunks(player, data);
        }, 10L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getTo() == null) return;
        PlayerData data = plugin.getDataManager().getOrCreate(event.getPlayer());
        data.onServerTeleport(event.getTo(), data.isSetbackTeleporting);
        if (!data.isSetbackTeleporting && event.getFrom().getWorld() == event.getTo().getWorld()
                && event.getFrom().distanceSquared(event.getTo()) > 1024.0) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (event.getPlayer().isOnline()) {
                    plugin.getAntiXrayEngine().queueSurroundingChunks(event.getPlayer(), data);
                }
            }, 5L);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChunkLoad(PlayerChunkLoadEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);
        plugin.getAntiXrayEngine().onPlayerChunkLoad(player, data, event.getChunk());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChunkUnload(PlayerChunkUnloadEvent event) {
        PlayerData data = plugin.getDataManager().get(event.getPlayer().getUniqueId());
        if (data != null) {
            plugin.getAntiXrayEngine().onPlayerChunkUnload(data, event.getChunk());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        plugin.getAntiXrayEngine().onPistonBlocks(event.getBlocks());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        plugin.getAntiXrayEngine().onPistonBlocks(event.getBlocks());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        PlayerData data = plugin.getDataManager().getOrCreate(event.getPlayer());
        data.onServerTeleport(event.getRespawnLocation(), false);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);
        data.portalTicks = 30;
        player.closeInventory(); // Blocks portal container desync dupes!
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPortalEnter(EntityPortalEnterEvent event) {
        if (event.getEntity() instanceof Player player) {
            PlayerData data = plugin.getDataManager().getOrCreate(player);
            if (data.portalTicks == 0) {
                player.closeInventory();
            }
            data.portalTicks = 15;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onRegisterChannel(PlayerRegisterChannelEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);
        plugin.getExploitEngine().inspectRegisteredChannel(player, data, event.getChannel());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) return;

        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);

        Location setback = plugin.getMovementEngine().handlePlayerMove(player, data, from, to);
        if (setback != null) {
            data.isSetbackTeleporting = true;
            try {
                data.onServerTeleport(setback, true);
                event.setTo(setback);
            } finally {
                data.isSetbackTeleporting = false;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onVehicleMove(VehicleMoveEvent event) {
        List<Entity> passengers = event.getVehicle().getPassengers();
        if (passengers.isEmpty() || !(passengers.getFirst() instanceof Player driver)) return;
        PlayerData data = plugin.getDataManager().getOrCreate(driver);
        plugin.getMovementEngine().handleVehicleMove(
                event.getVehicle(), driver, data, event.getFrom(), event.getTo());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVehicleExit(VehicleExitEvent event) {
        if (event.getExited() instanceof Player player) {
            PlayerData data = plugin.getDataManager().getOrCreate(player);
            data.vehicleExitTicks = 15;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSneakToggle(PlayerToggleSneakEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);
        plugin.getMovementEngine().onSneakToggle(player, data, event.isSneaking());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onArmAnimation(PlayerAnimationEvent event) {
        PlayerData data = plugin.getDataManager().getOrCreate(event.getPlayer());
        data.swungSinceLastAttack = true;
        data.swungSinceLastBreak = true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHotbarSwitch(PlayerItemHeldEvent event) {
        PlayerData data = plugin.getDataManager().getOrCreate(event.getPlayer());
        data.lastHotbarSwitchMs = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        // Only run melee attack checks on direct ENTITY_ATTACK (exempts Sweeping Edge AoE, Thorns, Projectiles!)
        if (event.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK
                && event.getDamager() instanceof Player attacker) {
            PlayerData data = plugin.getDataManager().getOrCreate(attacker);
            long tick = Bukkit.getCurrentTick();
            if (plugin.getCombatEngine().handleEntityAttack(attacker, data, event.getEntity(), tick)) {
                event.setCancelled(true);
                return;
            }
        }

        if (event.getEntity() instanceof Player victim) {
            PlayerData vData = plugin.getDataManager().getOrCreate(victim);
            vData.damageGraceTicks = 28;
            vData.velocityGraceTicks = 20;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player victim) {
            EntityDamageEvent.DamageCause cause = event.getCause();
            if (cause == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION
                    || cause == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
                    || cause == EntityDamageEvent.DamageCause.PROJECTILE
                    || cause == EntityDamageEvent.DamageCause.ENTITY_ATTACK
                    || cause == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) {
                PlayerData vData = plugin.getDataManager().getOrCreate(victim);
                vData.damageGraceTicks = 30;
                vData.velocityGraceTicks = 22;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerVelocity(PlayerVelocityEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);
        data.velocityGraceTicks = 20;
        plugin.getCombatEngine().onPlayerVelocityApplied(player, data, event.getVelocity());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBowShoot(EntityShootBowEvent event) {
        if (event.getEntity() instanceof Player shooter) {
            PlayerData data = plugin.getDataManager().getOrCreate(shooter);
            if (plugin.getCombatEngine().handleBowShoot(shooter, data, event.getForce())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);
        ItemStack item = event.getItem();
        Action action = event.getAction();

        if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) {
            if (item != null) {
                Material mat = item.getType();
                // Legitimate Elytra firework rocket boost grace
                if (mat == Material.FIREWORK_ROCKET && player.isGliding()) {
                    data.fireworkBoostTicks = 55;
                }
                // Legitimate Wind Charge / Trident impulse grace
                if (mat == Material.WIND_CHARGE || mat == Material.TRIDENT) {
                    data.riptideWindTicks = 25;
                }
                // CrystalAura placement tracking
                if (mat == Material.END_CRYSTAL && action == Action.RIGHT_CLICK_BLOCK) {
                    Block clicked = event.getClickedBlock();
                    if (clicked != null && (clicked.getType() == Material.OBSIDIAN
                            || clicked.getType() == Material.BEDROCK)) {
                        data.lastCrystalPlaceMs = System.currentTimeMillis();
                    }
                }
                // Bow / Crossbow / Food draw start
                if (mat == Material.BOW || mat == Material.CROSSBOW || mat.isEdible()) {
                    data.itemUseStartMs = System.currentTimeMillis();
                    if (mat.isEdible() && plugin.getWorldPlayerEngine().handleConsumeOrEatStart(player, data, item)) {
                        event.setCancelled(true);
                        return;
                    }
                }
            }

            // Respawn Anchor Macro & Freecam block interaction checks
            if (action == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null) {
                Block clicked = event.getClickedBlock();
                if (!event.isCancelled() && plugin.getWorldPlayerEngine().handleBlockInteract(player, data, clicked)) {
                    event.setCancelled(true);
                    return;
                }

                if (clicked.getType() == Material.RESPAWN_ANCHOR
                        && clicked.getBlockData() instanceof RespawnAnchor anchorData) {
                    boolean holdingGlowstone = item != null && item.getType() == Material.GLOWSTONE;
                    if (plugin.getCombatEngine().handleRespawnAnchorInteract(
                            player, data, holdingGlowstone, anchorData.getCharges())) {
                        event.setCancelled(true);
                    }
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockDamage(BlockDamageEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);
        plugin.getWorldPlayerEngine().handleBlockDamageStart(player, data, event.getBlock());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);
        if (plugin.getWorldPlayerEngine().handleBlockBreak(player, data, event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBlockBreakGhostSync(BlockBreakEvent event) {
        if (!event.isCancelled() || !plugin.getVerdictConfig().antiGhostBlockEnabled) return;
        Player player = event.getPlayer();
        Block block = event.getBlock();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline() && player.getWorld() == block.getWorld()) {
                player.sendBlockChange(block.getLocation(), block.getBlockData());
            }
        }, 1L);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);
        if (plugin.getWorldPlayerEngine().handleBlockPlace(
                player, data, event.getBlockPlaced(), event.getBlockAgainst())) {
            event.setCancelled(true);
            return;
        }
        plugin.getRenderEngine().onLightBlockPlaced(data, event.getBlockPlaced().getType());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBlockPlaceGhostSync(BlockPlaceEvent event) {
        if (!event.isCancelled() || !plugin.getVerdictConfig().antiGhostBlockEnabled) return;
        Player player = event.getPlayer();
        Block placed = event.getBlockPlaced();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline() && player.getWorld() == placed.getWorld()) {
                player.sendBlockChange(placed.getLocation(), placed.getBlockData());
            }
        }, 1L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        plugin.getAntiXrayEngine().onExplosionBlocks(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        plugin.getAntiXrayEngine().onExplosionBlocks(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTotemPop(EntityResurrectEvent event) {
        if (event.getEntity() instanceof Player player) {
            PlayerData data = plugin.getDataManager().getOrCreate(player);
            data.lastTotemPopMs = System.currentTimeMillis();
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwapHandItems(PlayerSwapHandItemsEvent event) {
        ItemStack toOffhand = event.getOffHandItem();
        if (toOffhand != null && toOffhand.getType() == Material.TOTEM_OF_UNDYING) {
            Player player = event.getPlayer();
            PlayerData data = plugin.getDataManager().getOrCreate(player);
            if (plugin.getCombatEngine().handleTotemEquip(
                    player, data, player.getInventory().getHeldItemSlot(), true)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        // Intercept Verdict Admin GUI clicks first!
        if (plugin.getGuiManager().handleGuiClick(player, event)) {
            return;
        }

        PlayerData data = plugin.getDataManager().getOrCreate(player);

        if (data.awaitingModProbe) {
            event.setCancelled(true);
            return;
        }

        if (plugin.getExploitEngine().checkContainerDesyncOnMainThread(player, data, event.getView().getTopInventory())) {
            event.setCancelled(true);
            return;
        }

        if (plugin.getWorldPlayerEngine().handleInventoryClick(
                player, data,
                event.getView().getTopInventory(),
                event.getClickedInventory(),
                event.getRawSlot(),
                event.getSlot(),
                event.getClick(),
                event.getAction(),
                event.getCurrentItem(),
                event.getCursor())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            PlayerData data = plugin.getDataManager().getOrCreate(player);
            if (data.awaitingModProbe) {
                event.getView().getTopInventory().setItem(0, null);
                data.awaitingModProbe = false;
            }
            plugin.getWorldPlayerEngine().handleInventoryClose(player, data, event.getView().getTopInventory());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFoodLevelChange(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && event.getFoodLevel() < player.getFoodLevel()) {
            PlayerData data = plugin.getDataManager().getOrCreate(player);
            data.lastHungerDropMs = System.currentTimeMillis();
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onItemConsume(PlayerItemConsumeEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);
        if (plugin.getWorldPlayerEngine().handleConsumeOrEatStart(player, data, event.getItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHealthRegen(EntityRegainHealthEvent event) {
        if (event.getEntity() instanceof Player player) {
            PlayerData data = plugin.getDataManager().getOrCreate(player);
            if (plugin.getExploitEngine().handleHealthRegen(player, data, event.getRegainReason())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getPlayer();
        PlayerData data = plugin.getDataManager().getOrCreate(player);
        data.lastDeathMs = System.currentTimeMillis();
        player.closeInventory();
    }
}
