package com.verdict.ac.packet;

import io.netty.channel.Channel;
import org.bukkit.entity.Player;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Zero-dependency MethodHandle reflection bridge to PaperMC 26.4.1's Mojang-mapped
 * NMS packet classes and Netty Channel pipeline.
 */
public final class PacketBridge {

    private static boolean initialized = false;
    private static boolean available = false;

    // Player -> Netty Channel handles
    private static MethodHandle craftPlayerGetHandle;
    private static MethodHandle serverPlayerConnectionGetter;
    private static MethodHandle listenerConnectionGetter;
    private static MethodHandle connectionChannelGetter;

    // Packet classes (MC 26.4.1 Mojang mappings)
    public static Class<?> CLS_MOVE_PACKET;
    public static Class<?> CLS_ATTACK_PACKET;
    public static Class<?> CLS_INTERACT_PACKET;
    public static Class<?> CLS_PUNCH_PACKET;
    public static Class<?> CLS_PLAYER_ACTION_PACKET;
    public static Class<?> CLS_PLAYER_COMMAND_PACKET;
    public static Class<?> CLS_CONTAINER_CLICK_PACKET;
    public static Class<?> CLS_EDIT_BOOK_PACKET;
    public static Class<?> CLS_USE_ITEM_ON_PACKET;
    public static Class<?> CLS_USE_ITEM_PACKET;
    public static Class<?> CLS_CLIENT_COMMAND_PACKET;
    public static Class<?> CLS_MOVE_VEHICLE_PACKET;
    public static Class<?> CLS_SET_CARRIED_ITEM_PACKET;
    public static Class<?> CLS_SET_CREATIVE_SLOT_PACKET;
    public static Class<?> CLS_COMMAND_SUGGESTION_PACKET;
    public static Class<?> CLS_RENAME_ITEM_PACKET;
    public static Class<?> CLS_PLAYER_ABILITIES_PACKET;
    public static Class<?> CLS_CLIENT_TICK_END_PACKET;
    public static Class<?> CLS_ACCEPT_TELEPORT_PACKET;
    public static Class<?> CLS_CUSTOM_PAYLOAD_PACKET;
    public static Class<?> CLS_MOD_LIST_PAYLOAD;
    public static Class<?> CLS_BRAND_PAYLOAD;

    // Outbound packet classes
    public static Class<?> CLS_OUT_SET_ENTITY_DATA;
    public static Class<?> CLS_OUT_TRACKED_WAYPOINT;
    public static Class<?> CLS_OUT_ADD_ENTITY;
    public static Class<?> CLS_OUT_REMOVE_ENTITIES;
    public static Class<?> CLS_OUT_PLAYER_INFO_UPDATE;
    public static Class<?> CLS_OUT_PLAYER_INFO_REMOVE;

    // Inbound packet field/method accessors
    public static MethodHandle MH_MOVE_HAS_POS;
    public static MethodHandle MH_MOVE_HAS_ROT;
    public static MethodHandle MH_MOVE_IS_ON_GROUND;
    public static MethodHandle MH_MOVE_GET_X;
    public static MethodHandle MH_MOVE_GET_Y;
    public static MethodHandle MH_MOVE_GET_Z;
    public static MethodHandle MH_MOVE_GET_YROT;
    public static MethodHandle MH_MOVE_GET_XROT;

    public static MethodHandle MH_ATTACK_ENTITY_ID;
    public static MethodHandle MH_INTERACT_ENTITY_ID;

    public static MethodHandle MH_ACTION_GET_POS;
    public static MethodHandle MH_ACTION_GET_ACTION;
    public static MethodHandle MH_BLOCKPOS_X;
    public static MethodHandle MH_BLOCKPOS_Y;
    public static MethodHandle MH_BLOCKPOS_Z;

    public static MethodHandle MH_PLAYER_CMD_ACTION;
    public static MethodHandle MH_CLIENT_CMD_ACTION;

    public static MethodHandle MH_CLICK_CONTAINER_ID;
    public static MethodHandle MH_CLICK_SLOT_NUM;
    public static MethodHandle MH_CLICK_CHANGED_SLOTS;

    public static MethodHandle MH_BOOK_SLOT;
    public static MethodHandle MH_BOOK_PAGES;
    public static MethodHandle MH_BOOK_TITLE;

    public static MethodHandle MH_USE_ON_HIT_RESULT;
    public static MethodHandle MH_HIT_GET_BLOCK_POS;
    public static MethodHandle MH_HIT_GET_LOCATION;
    public static MethodHandle MH_VEC3_X;
    public static MethodHandle MH_VEC3_Y;
    public static MethodHandle MH_VEC3_Z;

    public static MethodHandle MH_VEHICLE_MOVING_TO;
    public static MethodHandle MH_POSROT_POSITION;
    public static MethodHandle MH_POSROT_YROT;
    public static MethodHandle MH_POSROT_XROT;

    public static MethodHandle MH_CARRIED_SLOT;
    public static MethodHandle MH_ABILITIES_IS_FLYING;
    public static MethodHandle MH_SUGGESTION_COMMAND;
    public static MethodHandle MH_RENAME_NAME;

    public static MethodHandle MH_CUSTOM_PAYLOAD_GET;
    public static MethodHandle MH_BRAND_GET;
    public static MethodHandle MH_MODLIST_ENTRIES;

    // Outbound health masking accessors
    public static int LIVING_HEALTH_DATA_ID = -1;
    public static MethodHandle MH_ENTITY_DATA_ID;
    public static MethodHandle MH_ENTITY_DATA_ITEMS;
    public static Constructor<?> CTOR_ENTITY_DATA_PACKET;
    public static MethodHandle MH_DATAVALUE_ID;
    public static MethodHandle MH_DATAVALUE_SERIALIZER;
    public static MethodHandle MH_DATAVALUE_VALUE;
    public static Constructor<?> CTOR_DATAVALUE;

    // Outbound AntiBot packet constructors
    private static Constructor<?> ctorAddEntity;
    private static Constructor<?> ctorRemoveEntities;
    private static Constructor<?> ctorVec3;
    private static Object entityTypePlayer;
    private static Object entityTypeZombie;
    private static Class<?> clsPlayerInfoAction;
    private static Constructor<?> ctorGameProfile;
    private static Constructor<?> ctorPlayerInfoEntry;
    private static Constructor<?> ctorPlayerInfoUpdate;
    private static Constructor<?> ctorPlayerInfoRemove;
    private static Object gameTypeSurvival;

    private PacketBridge() {}

    public static synchronized void init(Logger logger) {
        if (initialized) return;
        initialized = true;
        try {
            MethodHandles.Lookup lookup = MethodHandles.lookup();

            Class<?> clsCraftPlayer = loadClass("org.bukkit.craftbukkit.entity.CraftPlayer");
            Class<?> clsServerPlayer = loadClass("net.minecraft.server.level.ServerPlayer");
            Class<?> clsCommonListener = loadClass("net.minecraft.server.network.ServerCommonPacketListenerImpl");
            Class<?> clsConnection = loadClass("net.minecraft.network.Connection");

            craftPlayerGetHandle = lookup.unreflect(clsCraftPlayer.getMethod("getHandle"));
            Field fPlayerConn = clsServerPlayer.getField("connection");
            serverPlayerConnectionGetter = lookup.unreflectGetter(fPlayerConn);
            Field fNetConn = clsCommonListener.getField("connection");
            listenerConnectionGetter = lookup.unreflectGetter(fNetConn);
            Field fChannel = clsConnection.getField("channel");
            connectionChannelGetter = lookup.unreflectGetter(fChannel);

            // Inbound packets
            CLS_MOVE_PACKET = loadClass("net.minecraft.network.protocol.game.ServerboundMovePlayerPacket");
            MH_MOVE_HAS_POS = lookup.unreflect(CLS_MOVE_PACKET.getMethod("hasPosition"));
            MH_MOVE_HAS_ROT = lookup.unreflect(CLS_MOVE_PACKET.getMethod("hasRotation"));
            MH_MOVE_IS_ON_GROUND = lookup.unreflect(CLS_MOVE_PACKET.getMethod("isOnGround"));
            MH_MOVE_GET_X = lookup.unreflect(CLS_MOVE_PACKET.getMethod("getX", double.class));
            MH_MOVE_GET_Y = lookup.unreflect(CLS_MOVE_PACKET.getMethod("getY", double.class));
            MH_MOVE_GET_Z = lookup.unreflect(CLS_MOVE_PACKET.getMethod("getZ", double.class));
            MH_MOVE_GET_YROT = lookup.unreflect(CLS_MOVE_PACKET.getMethod("getYRot", float.class));
            MH_MOVE_GET_XROT = lookup.unreflect(CLS_MOVE_PACKET.getMethod("getXRot", float.class));

            CLS_ATTACK_PACKET = tryClass("net.minecraft.network.protocol.game.ServerboundAttackPacket");
            if (CLS_ATTACK_PACKET != null) {
                MH_ATTACK_ENTITY_ID = lookup.unreflect(CLS_ATTACK_PACKET.getMethod("entityId"));
            }

            CLS_INTERACT_PACKET = tryClass("net.minecraft.network.protocol.game.ServerboundInteractPacket");
            if (CLS_INTERACT_PACKET != null) {
                Method mId = findNoArgMethod(CLS_INTERACT_PACKET, "entityId", "getEntityId");
                if (mId != null) MH_INTERACT_ENTITY_ID = lookup.unreflect(mId);
            }

            CLS_PUNCH_PACKET = tryClass("net.minecraft.network.protocol.game.ServerboundPunchPacket");
            if (CLS_PUNCH_PACKET == null) {
                CLS_PUNCH_PACKET = tryClass("net.minecraft.network.protocol.game.ServerboundSwingPacket");
            }

            CLS_PLAYER_ACTION_PACKET = loadClass("net.minecraft.network.protocol.game.ServerboundPlayerActionPacket");
            MH_ACTION_GET_POS = lookup.unreflect(CLS_PLAYER_ACTION_PACKET.getMethod("getPos"));
            MH_ACTION_GET_ACTION = lookup.unreflect(CLS_PLAYER_ACTION_PACKET.getMethod("getAction"));

            Class<?> clsVec3i = loadClass("net.minecraft.core.Vec3i");
            MH_BLOCKPOS_X = lookup.unreflect(clsVec3i.getMethod("getX"));
            MH_BLOCKPOS_Y = lookup.unreflect(clsVec3i.getMethod("getY"));
            MH_BLOCKPOS_Z = lookup.unreflect(clsVec3i.getMethod("getZ"));

            CLS_PLAYER_COMMAND_PACKET = loadClass("net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket");
            MH_PLAYER_CMD_ACTION = lookup.unreflect(CLS_PLAYER_COMMAND_PACKET.getMethod("getAction"));

            CLS_CLIENT_COMMAND_PACKET = loadClass("net.minecraft.network.protocol.game.ServerboundClientCommandPacket");
            MH_CLIENT_CMD_ACTION = lookup.unreflect(CLS_CLIENT_COMMAND_PACKET.getMethod("getAction"));

            CLS_CONTAINER_CLICK_PACKET = loadClass("net.minecraft.network.protocol.game.ServerboundContainerClickPacket");
            MH_CLICK_CONTAINER_ID = lookup.unreflect(findNoArgMethod(CLS_CONTAINER_CLICK_PACKET, "containerId", "getContainerId"));
            MH_CLICK_SLOT_NUM = lookup.unreflect(findNoArgMethod(CLS_CONTAINER_CLICK_PACKET, "slotNum", "getSlotNum"));
            Method mChanged = findNoArgMethod(CLS_CONTAINER_CLICK_PACKET, "changedSlots", "getChangedSlots");
            if (mChanged != null) MH_CLICK_CHANGED_SLOTS = lookup.unreflect(mChanged);

            CLS_EDIT_BOOK_PACKET = loadClass("net.minecraft.network.protocol.game.ServerboundEditBookPacket");
            MH_BOOK_SLOT = lookup.unreflect(findNoArgMethod(CLS_EDIT_BOOK_PACKET, "slot", "getSlot"));
            MH_BOOK_PAGES = lookup.unreflect(findNoArgMethod(CLS_EDIT_BOOK_PACKET, "pages", "getPages"));
            MH_BOOK_TITLE = lookup.unreflect(findNoArgMethod(CLS_EDIT_BOOK_PACKET, "title", "getTitle"));

            CLS_USE_ITEM_ON_PACKET = loadClass("net.minecraft.network.protocol.game.ServerboundUseItemOnPacket");
            Method mHit = findNoArgMethod(CLS_USE_ITEM_ON_PACKET, "hitResult", "getHitResult");
            if (mHit != null) {
                MH_USE_ON_HIT_RESULT = lookup.unreflect(mHit);
                Class<?> clsBlockHit = loadClass("net.minecraft.world.phys.BlockHitResult");
                Class<?> clsHitResult = loadClass("net.minecraft.world.phys.HitResult");
                MH_HIT_GET_BLOCK_POS = lookup.unreflect(clsBlockHit.getMethod("getBlockPos"));
                MH_HIT_GET_LOCATION = lookup.unreflect(clsHitResult.getMethod("getLocation"));
            }

            Class<?> clsVec3 = loadClass("net.minecraft.world.phys.Vec3");
            MH_VEC3_X = lookup.unreflectGetter(clsVec3.getField("x"));
            MH_VEC3_Y = lookup.unreflectGetter(clsVec3.getField("y"));
            MH_VEC3_Z = lookup.unreflectGetter(clsVec3.getField("z"));
            ctorVec3 = clsVec3.getConstructor(double.class, double.class, double.class);

            CLS_USE_ITEM_PACKET = tryClass("net.minecraft.network.protocol.game.ServerboundUseItemPacket");
            CLS_MOVE_VEHICLE_PACKET = tryClass("net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket");
            if (CLS_MOVE_VEHICLE_PACKET != null) {
                Method mMovingTo = findNoArgMethod(CLS_MOVE_VEHICLE_PACKET, "movingTo");
                if (mMovingTo != null) {
                    MH_VEHICLE_MOVING_TO = lookup.unreflect(mMovingTo);
                    Class<?> clsPosRot = loadClass("net.minecraft.core.PositionAndRotation");
                    MH_POSROT_POSITION = lookup.unreflect(clsPosRot.getMethod("position"));
                    MH_POSROT_YROT = lookup.unreflect(clsPosRot.getMethod("yRot"));
                    MH_POSROT_XROT = lookup.unreflect(clsPosRot.getMethod("xRot"));
                }
            }

            CLS_SET_CARRIED_ITEM_PACKET = tryClass("net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket");
            if (CLS_SET_CARRIED_ITEM_PACKET != null) {
                Method mSlot = findNoArgMethod(CLS_SET_CARRIED_ITEM_PACKET, "getSlot", "slot");
                if (mSlot != null) MH_CARRIED_SLOT = lookup.unreflect(mSlot);
            }

            CLS_SET_CREATIVE_SLOT_PACKET = tryClass("net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket");

            CLS_COMMAND_SUGGESTION_PACKET = tryClass("net.minecraft.network.protocol.game.ServerboundCommandSuggestionPacket");
            if (CLS_COMMAND_SUGGESTION_PACKET != null) {
                Method mCmd = findNoArgMethod(CLS_COMMAND_SUGGESTION_PACKET, "getCommand", "command");
                if (mCmd != null) MH_SUGGESTION_COMMAND = lookup.unreflect(mCmd);
            }

            CLS_RENAME_ITEM_PACKET = tryClass("net.minecraft.network.protocol.game.ServerboundRenameItemPacket");
            if (CLS_RENAME_ITEM_PACKET != null) {
                Method mName = findNoArgMethod(CLS_RENAME_ITEM_PACKET, "getName", "name");
                if (mName != null) MH_RENAME_NAME = lookup.unreflect(mName);
            }

            CLS_PLAYER_ABILITIES_PACKET = tryClass("net.minecraft.network.protocol.game.ServerboundPlayerAbilitiesPacket");
            if (CLS_PLAYER_ABILITIES_PACKET != null) {
                Method mFly = findNoArgMethod(CLS_PLAYER_ABILITIES_PACKET, "isFlying", "flying");
                if (mFly != null) MH_ABILITIES_IS_FLYING = lookup.unreflect(mFly);
            }

            CLS_CLIENT_TICK_END_PACKET = tryClass("net.minecraft.network.protocol.game.ServerboundClientTickEndPacket");
            CLS_ACCEPT_TELEPORT_PACKET = tryClass("net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket");

            CLS_CUSTOM_PAYLOAD_PACKET = tryClass("net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket");
            if (CLS_CUSTOM_PAYLOAD_PACKET != null) {
                Method mPayload = findNoArgMethod(CLS_CUSTOM_PAYLOAD_PACKET, "payload");
                if (mPayload != null) MH_CUSTOM_PAYLOAD_GET = lookup.unreflect(mPayload);
            }
            CLS_BRAND_PAYLOAD = tryClass("net.minecraft.network.protocol.common.custom.BrandPayload");
            if (CLS_BRAND_PAYLOAD != null) {
                MH_BRAND_GET = lookup.unreflect(CLS_BRAND_PAYLOAD.getMethod("brand"));
            }
            CLS_MOD_LIST_PAYLOAD = tryClass("net.minecraft.network.protocol.common.custom.ModListPayload");
            if (CLS_MOD_LIST_PAYLOAD != null) {
                MH_MODLIST_ENTRIES = lookup.unreflect(CLS_MOD_LIST_PAYLOAD.getMethod("entries"));
            }

            // Outbound Entity Metadata Health Sanitizer (Anti-Nametags)
            try {
                CLS_OUT_SET_ENTITY_DATA = tryClass("net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket");
                CLS_OUT_TRACKED_WAYPOINT = tryClass("net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket");
                if (CLS_OUT_SET_ENTITY_DATA != null) {
                    MH_ENTITY_DATA_ID = lookup.unreflect(CLS_OUT_SET_ENTITY_DATA.getMethod("id"));
                    MH_ENTITY_DATA_ITEMS = lookup.unreflect(CLS_OUT_SET_ENTITY_DATA.getMethod("packedItems"));
                    CTOR_ENTITY_DATA_PACKET = CLS_OUT_SET_ENTITY_DATA.getConstructor(int.class, List.class);

                    Class<?> clsDataVal = Class.forName("net.minecraft.network.syncher.SynchedEntityData$DataValue");
                    Class<?> clsSerializer = Class.forName("net.minecraft.network.syncher.EntityDataSerializer");
                    MH_DATAVALUE_ID = lookup.unreflect(clsDataVal.getMethod("id"));
                    MH_DATAVALUE_SERIALIZER = lookup.unreflect(clsDataVal.getMethod("serializer"));
                    MH_DATAVALUE_VALUE = lookup.unreflect(clsDataVal.getMethod("value"));
                    CTOR_DATAVALUE = clsDataVal.getConstructor(int.class, clsSerializer, Object.class);

                    Class<?> clsLiving = Class.forName("net.minecraft.world.entity.LivingEntity");
                    Field fHealthId = clsLiving.getField("DATA_HEALTH_ID");
                    Object healthAccessor = fHealthId.get(null);
                    Method mAccId = healthAccessor.getClass().getMethod("id");
                    LIVING_HEALTH_DATA_ID = (int) mAccId.invoke(healthAccessor);
                }
            } catch (Throwable ht) {
                if (logger != null) {
                    logger.warning("[Verdict] Outbound Health Masking init warning: " + ht);
                }
            }

            // Outbound AntiBot Decoy Packet Constructors
            try {
                initAntiBotPackets();
            } catch (Throwable abt) {
                if (logger != null) {
                    logger.warning("[Verdict] Outbound AntiBot packet init warning: " + abt);
                }
            }

            available = true;
            if (logger != null) {
                logger.info("[Verdict] Netty & PaperMC 26.4.1 PacketBridge bound successfully (HealthDataId="
                        + LIVING_HEALTH_DATA_ID + ", AntiBot=" + (ctorAddEntity != null) + ").");
            }
        } catch (Throwable t) {
            available = false;
            if (logger != null) {
                logger.warning("[Verdict] PacketBridge partial/fallback mode: " + t);
            }
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void initAntiBotPackets() throws Exception {
        CLS_OUT_ADD_ENTITY = Class.forName("net.minecraft.network.protocol.game.ClientboundAddEntityPacket");
        CLS_OUT_REMOVE_ENTITIES = Class.forName("net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket");
        Class<?> clsEntityType = Class.forName("net.minecraft.world.entity.EntityType");
        Class<?> clsEntityTypesHolder = tryClass("net.minecraft.world.entity.EntityTypes");
        if (clsEntityTypesHolder == null) {
            clsEntityTypesHolder = clsEntityType;
        }
        Class<?> clsVec3 = Class.forName("net.minecraft.world.phys.Vec3");

        entityTypePlayer = clsEntityTypesHolder.getField("PLAYER").get(null);
        entityTypeZombie = clsEntityTypesHolder.getField("ZOMBIE").get(null);

        ctorAddEntity = CLS_OUT_ADD_ENTITY.getConstructor(
                int.class, UUID.class, double.class, double.class, double.class,
                float.class, float.class, clsEntityType, int.class, clsVec3, double.class
        );
        ctorRemoveEntities = CLS_OUT_REMOVE_ENTITIES.getConstructor(int[].class);

        CLS_OUT_PLAYER_INFO_UPDATE = Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket");
        CLS_OUT_PLAYER_INFO_REMOVE = Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket");
        clsPlayerInfoAction = Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket$Action");
        Class<?> clsEntry = Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket$Entry");
        Class<?> clsProfile = Class.forName("com.mojang.authlib.GameProfile");
        Class<?> clsGameType = Class.forName("net.minecraft.world.level.GameType");
        Class<?> clsComponent = Class.forName("net.minecraft.network.chat.Component");
        Class<?> clsChatData = Class.forName("net.minecraft.network.chat.RemoteChatSession$Data");

        ctorGameProfile = clsProfile.getConstructor(UUID.class, String.class);
        gameTypeSurvival = Enum.valueOf((Class<Enum>) clsGameType, "SURVIVAL");
        ctorPlayerInfoEntry = clsEntry.getConstructor(
                UUID.class, clsProfile, boolean.class, int.class, clsGameType,
                clsComponent, boolean.class, int.class, clsChatData
        );
        ctorPlayerInfoUpdate = CLS_OUT_PLAYER_INFO_UPDATE.getConstructor(EnumSet.class, clsEntry);
        ctorPlayerInfoRemove = CLS_OUT_PLAYER_INFO_REMOVE.getConstructor(List.class);
    }

    public static boolean isAvailable() {
        return available;
    }

    public static Channel getChannel(Player player) {
        if (!available || player == null) return null;
        try {
            Object serverPlayer = craftPlayerGetHandle.invoke(player);
            Object listener = serverPlayerConnectionGetter.invoke(serverPlayer);
            if (listener == null) return null;
            Object netConn = listenerConnectionGetter.invoke(listener);
            if (netConn == null) return null;
            return (Channel) connectionChannelGetter.invoke(netConn);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void sendInvisiblePlayerDecoySpawn(Channel channel, int entityId, UUID uuid, String fakeName,
                                                     double x, double y, double z, float pitch, float yaw) {
        if (!available || channel == null || !channel.isActive()) return;
        try {
            Object profile = ctorGameProfile.newInstance(uuid, fakeName);
            // listed = false so decoy NEVER shows in the player's Tab List!
            Object entry = ctorPlayerInfoEntry.newInstance(
                    uuid, profile, false, 42, gameTypeSurvival, null, true, 0, null
            );
            Enum addPlayerAction = Enum.valueOf((Class<Enum>) clsPlayerInfoAction, "ADD_PLAYER");
            EnumSet actions = EnumSet.of(addPlayerAction);
            Object infoPkt = ctorPlayerInfoUpdate.newInstance(actions, entry);

            Object zeroVec = ctorVec3.newInstance(0.0, 0.0, 0.0);
            Object addEntityPkt = ctorAddEntity.newInstance(
                    entityId, uuid, x, y, z, pitch, yaw, entityTypePlayer, 0, zeroVec, (double) yaw
            );

            channel.write(infoPkt);
            channel.writeAndFlush(addEntityPkt);
        } catch (Throwable ignored) {}
    }

    public static void sendDecoyMoveOrRespawn(Channel channel, int entityId, UUID uuid,
                                              double x, double y, double z, float pitch, float yaw) {
        if (!available || channel == null || !channel.isActive()) return;
        try {
            Object rmPkt = ctorRemoveEntities.newInstance((Object) new int[]{entityId});
            Object zeroVec = ctorVec3.newInstance(0.0, 0.0, 0.0);
            Object addPkt = ctorAddEntity.newInstance(
                    entityId, uuid, x, y, z, pitch, yaw, entityTypePlayer, 0, zeroVec, (double) yaw
            );
            channel.write(rmPkt);
            channel.writeAndFlush(addPkt);
        } catch (Throwable ignored) {}
    }

    public static void sendDecoyDestroy(Channel channel, int entityId, UUID uuid) {
        if (!available || channel == null || !channel.isActive()) return;
        try {
            Object rmEntityPkt = ctorRemoveEntities.newInstance((Object) new int[]{entityId});
            Object rmInfoPkt = ctorPlayerInfoRemove.newInstance(List.of(uuid));
            channel.write(rmEntityPkt);
            channel.writeAndFlush(rmInfoPkt);
        } catch (Throwable ignored) {}
    }

    private static Class<?> loadClass(String name) throws ClassNotFoundException {
        return Class.forName(name, false, PacketBridge.class.getClassLoader());
    }

    private static Class<?> tryClass(String name) {
        try {
            return Class.forName(name, false, PacketBridge.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    private static Method findNoArgMethod(Class<?> cls, String... names) {
        for (String n : names) {
            try {
                return cls.getMethod(n);
            } catch (NoSuchMethodException ignored) {}
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static Optional<String> unwrapOptionalString(Object optObj) {
        if (optObj instanceof Optional<?> opt) {
            return (Optional<String>) opt;
        }
        return Optional.empty();
    }

    @SuppressWarnings("unchecked")
    public static Map<?, ?> unwrapMap(Object mapObj) {
        if (mapObj instanceof Map<?, ?> m) return m;
        return Map.of();
    }
}
