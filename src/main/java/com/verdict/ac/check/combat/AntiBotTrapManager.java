package com.verdict.ac.check.combat;

import com.verdict.ac.VerdictPlugin;
import com.verdict.ac.check.CheckRegistry;
import com.verdict.ac.data.PlayerData;
import com.verdict.ac.packet.PacketBridge;
import io.netty.channel.Channel;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Packet-only invisible/behind-camera Decoy Entity Trap (AntiBot).
 *
 * Sends a fleeting, Tab-List-unlisted fake player entity packet ONLY to the suspected player's
 * Netty channel, positioned 1.65 blocks directly behind their camera (>140 degrees out of FOV).
 * Zero world entities are spawned, zero other players see it, and legitimate players cannot hit
 * behind their own head — any attack packet targeting activeDecoyEntityId is 100% KillAura proof.
 */
public final class AntiBotTrapManager {

    private static final AtomicInteger DECOY_ID_SEQ = new AtomicInteger(1_950_000_000);

    private final VerdictPlugin plugin;

    public AntiBotTrapManager(VerdictPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Deploys a packet-only behind-camera decoy entity to the target player.
     */
    public boolean deployProbe(Player suspect, PlayerData data, boolean force) {
        if (!PacketBridge.isAvailable()) return false;
        if (!force && (!plugin.getVerdictConfig().antiBotEnabled
                || !plugin.getCheckRegistry().isEnabled(CheckRegistry.COMBAT_ANTIBOT))) {
            return false;
        }
        if (data.activeDecoyEntityId != -1) return false;
        if (!force && data.antiBotCooldownTicks > 0) return false;

        Channel channel = PacketBridge.getChannel(suspect);
        if (channel == null || !channel.isActive()) return false;

        int decoyId = DECOY_ID_SEQ.incrementAndGet();
        if (decoyId > 2_100_000_000) {
            DECOY_ID_SEQ.set(1_950_000_000);
        }
        UUID decoyUuid = UUID.randomUUID();
        String fakeName = "S_" + Integer.toHexString(ThreadLocalRandom.current().nextInt(0x10000, 0xFFFFF));

        Location decoyLoc = computeBehindHeadPosition(suspect);

        data.activeDecoyEntityId = decoyId;
        data.activeDecoyUuid = decoyUuid;
        data.decoyTicksRemaining = Math.max(8, plugin.getVerdictConfig().antiBotProbeDurationTicks);
        data.antiBotCooldownTicks = 120; // 6-second cooldown between automatic probes

        PacketBridge.sendInvisiblePlayerDecoySpawn(
                channel, decoyId, decoyUuid, fakeName,
                decoyLoc.getX(), decoyLoc.getY(), decoyLoc.getZ(),
                decoyLoc.getPitch(), decoyLoc.getYaw()
        );
        return true;
    }

    /**
     * Keeps active decoys locked directly behind the suspect's camera and cleans them up on expiry.
     */
    public void tickPlayerDecoy(Player player, PlayerData data) {
        if (data.activeDecoyEntityId == -1) return;

        Channel channel = PacketBridge.getChannel(player);
        data.decoyTicksRemaining--;

        if (data.decoyTicksRemaining <= 0 || !player.isOnline()) {
            destroyProbe(channel, data);
            return;
        }

        // Reposition every 3 ticks so even spinning players keep the decoy behind their head
        if (data.decoyTicksRemaining % 3 == 0 && channel != null) {
            Location behind = computeBehindHeadPosition(player);
            PacketBridge.sendDecoyMoveOrRespawn(
                    channel, data.activeDecoyEntityId, data.activeDecoyUuid,
                    behind.getX(), behind.getY(), behind.getZ(),
                    behind.getPitch(), behind.getYaw()
            );
        }
    }

    public void destroyProbe(Player player, PlayerData data) {
        destroyProbe(PacketBridge.getChannel(player), data);
    }

    private void destroyProbe(Channel channel, PlayerData data) {
        int id = data.activeDecoyEntityId;
        UUID uuid = data.activeDecoyUuid;
        data.activeDecoyEntityId = -1;
        data.activeDecoyUuid = null;
        data.decoyTicksRemaining = 0;
        if (id != -1 && uuid != null && channel != null) {
            PacketBridge.sendDecoyDestroy(channel, id, uuid);
        }
    }

    /**
     * Called on the Netty IO thread for incoming packets. Returns true if the packet attacked our decoy!
     */
    public boolean inspectInboundAttackPacket(Player player, PlayerData data, Object packet) {
        int decoyId = data.activeDecoyEntityId;
        if (decoyId == -1 || packet == null) return false;

        try {
            int targetId = -1;
            if (PacketBridge.CLS_ATTACK_PACKET != null && PacketBridge.CLS_ATTACK_PACKET.isInstance(packet)) {
                targetId = (int) PacketBridge.MH_ATTACK_ENTITY_ID.invoke(packet);
            } else if (PacketBridge.CLS_INTERACT_PACKET != null && PacketBridge.CLS_INTERACT_PACKET.isInstance(packet)
                    && PacketBridge.MH_INTERACT_ENTITY_ID != null) {
                targetId = (int) PacketBridge.MH_INTERACT_ENTITY_ID.invoke(packet);
            }

            if (targetId == decoyId) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    destroyProbe(player, data);
                    plugin.getAlertManager().flag(
                            player, data,
                            CheckRegistry.COMBAT_ANTIBOT,
                            "DecoyHit",
                            "Attacked invisible behind-camera packet decoy #" + decoyId,
                            2.5
                    );
                });
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private Location computeBehindHeadPosition(Player player) {
        Location eye = player.getEyeLocation();
        float yaw = eye.getYaw();
        double rad = Math.toRadians(yaw);
        // Horizontal forward unit vector: (-sin(yaw), 0, cos(yaw)) -> behind is (+sin(yaw), 0, -cos(yaw))
        double bx = eye.getX() + Math.sin(rad) * 1.65;
        double bz = eye.getZ() - Math.cos(rad) * 1.65;
        double by = player.getLocation().getY() + 0.85;
        return new Location(player.getWorld(), bx, by, bz, yaw, 0.0f);
    }
}
