package com.verdict.ac.packet;

import com.verdict.ac.VerdictPlugin;
import com.verdict.ac.data.PlayerData;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-player Netty ChannelDuplexHandler injected directly before Minecraft's "packet_handler".
 *
 * Inbound:
 *   - Enforces packet flood limits and drops crasher/bad packets BEFORE they hit the main server thread.
 *   - Captures sub-tick packet timing (Timer, Blink/FakeLag, NoSwing, PacketMine, AutoRespawn, AntiBot hits, ModList).
 * Outbound:
 *   - Sanitizes ClientboundSetEntityDataPacket health values on other living entities to block Nametags/Health-ESP.
 */
public final class VerdictPacketHandler extends ChannelDuplexHandler {

    public static final String HANDLER_NAME = "verdict_packet_guard";

    private final VerdictPlugin plugin;
    private final Player player;
    private final PlayerData data;

    public VerdictPacketHandler(VerdictPlugin plugin, Player player, PlayerData data) {
        this.plugin = plugin;
        this.player = player;
        this.data = data;
    }

    public static void inject(VerdictPlugin plugin, Player player, PlayerData data) {
        Channel channel = PacketBridge.getChannel(player);
        if (channel == null) return;
        channel.eventLoop().execute(() -> {
            try {
                if (channel.pipeline().get(HANDLER_NAME) != null) {
                    channel.pipeline().remove(HANDLER_NAME);
                }
                if (channel.pipeline().get("packet_handler") != null) {
                    channel.pipeline().addBefore("packet_handler", HANDLER_NAME,
                            new VerdictPacketHandler(plugin, player, data));
                }
            } catch (Throwable ignored) {}
        });
    }

    public static void uninject(Player player) {
        Channel channel = PacketBridge.getChannel(player);
        if (channel == null) return;
        channel.eventLoop().execute(() -> {
            try {
                if (channel.pipeline().get(HANDLER_NAME) != null) {
                    channel.pipeline().remove(HANDLER_NAME);
                }
            } catch (Throwable ignored) {}
        });
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        if (!plugin.getVerdictConfig().enabled) {
            super.channelRead(ctx, msg);
            return;
        }

        // 1. Pre-main-thread Exploit, Crasher & BadPacket inspection
        boolean dropPacket = plugin.getExploitEngine().inspectInboundPacket(player, data, msg);
        if (dropPacket) {
            return; // Dropped right on Netty IO thread before touching main server thread!
        }

        // 2. AntiBot packet-only decoy attack check
        if (plugin.getAntiBotManager().inspectInboundAttackPacket(player, data, msg)) {
            return; // Attacked our invisible behind-camera decoy; swallow packet!
        }

        // 3. Sub-tick World/Player/Combat packet telemetry (Timer, Blink, NoSwing, PacketMine, AutoRespawn)
        if (plugin.getWorldPlayerEngine().inspectInboundPacket(player, data, msg)) {
            return;
        }

        super.channelRead(ctx, msg);
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        if (plugin.getVerdictConfig().enabled && PacketBridge.isAvailable()) {
            msg = sanitizeOutboundPacket(msg);
        }
        super.write(ctx, msg, promise);
    }

    /**
     * Masks exact health values on other living entities in ClientboundSetEntityDataPacket
     * so hacked Nametags / Health-ESP overlays cannot see enemy HP.
     */
    private Object sanitizeOutboundPacket(Object msg) {
        if (!plugin.getVerdictConfig().maskEntityHealthNametags) return msg;
        if (!plugin.getCheckRegistry().isEnabled(com.verdict.ac.check.CheckRegistry.RENDER_NAMETAGS)) return msg;
        if (PacketBridge.CLS_OUT_SET_ENTITY_DATA == null || PacketBridge.LIVING_HEALTH_DATA_ID < 0) return msg;

        if (PacketBridge.CLS_OUT_SET_ENTITY_DATA.isInstance(msg)) {
            try {
                int entityId = (int) PacketBridge.MH_ENTITY_DATA_ID.invoke(msg);
                // Never mask the player's own health or their currently ridden mount's health (thread-safe cache)
                if (entityId == player.getEntityId() || entityId == data.currentVehicleEntityId) return msg;

                List<?> items = (List<?>) PacketBridge.MH_ENTITY_DATA_ITEMS.invoke(msg);
                if (items == null || items.isEmpty()) return msg;

                boolean modified = false;
                List<Object> rewritten = null;
                for (int i = 0; i < items.size(); i++) {
                    Object dv = items.get(i);
                    int id = (int) PacketBridge.MH_DATAVALUE_ID.invoke(dv);
                    if (id == PacketBridge.LIVING_HEALTH_DATA_ID) {
                        Object val = PacketBridge.MH_DATAVALUE_VALUE.invoke(dv);
                        if (val instanceof Float health && health > 0.0f && health != 20.0f) {
                            if (rewritten == null) {
                                rewritten = new ArrayList<>(items.subList(0, i));
                            }
                            Object ser = PacketBridge.MH_DATAVALUE_SERIALIZER.invoke(dv);
                            Object masked = PacketBridge.CTOR_DATAVALUE.newInstance(id, ser, 20.0f);
                            rewritten.add(masked);
                            modified = true;
                            continue;
                        }
                    }
                    if (rewritten != null) {
                        rewritten.add(dv);
                    }
                }
                if (modified && rewritten != null) {
                    return PacketBridge.CTOR_ENTITY_DATA_PACKET.newInstance(entityId, rewritten);
                }
            } catch (Throwable ignored) {}
        }
        return msg;
    }
}
