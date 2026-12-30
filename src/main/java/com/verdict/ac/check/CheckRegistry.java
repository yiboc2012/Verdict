package com.verdict.ac.check;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Central registry of every security check and server-side countermeasure in Verdict.
 * Covers all 57 cheat modules across Combat, Movement, Player & World, Render/Visual, and Exploits.
 */
public final class CheckRegistry {

    public static final class CheckInfo {
        private final String id;
        private final String displayName;
        private final CheckCategory category;
        private final double defaultThreshold;
        private final boolean defaultMitigate;
        private final String description;
        private volatile boolean enabled = true;
        private volatile double threshold;
        private volatile boolean mitigate;

        public CheckInfo(String id, String displayName, CheckCategory category,
                         double defaultThreshold, boolean defaultMitigate, String description) {
            this.id = id;
            this.displayName = displayName;
            this.category = category;
            this.defaultThreshold = defaultThreshold;
            this.threshold = defaultThreshold;
            this.defaultMitigate = defaultMitigate;
            this.mitigate = defaultMitigate;
            this.description = description;
        }

        public String getId() { return id; }
        public String getDisplayName() { return displayName; }
        public CheckCategory getCategory() { return category; }
        public double getDefaultThreshold() { return defaultThreshold; }
        public boolean isDefaultMitigate() { return defaultMitigate; }
        public String getDescription() { return description; }
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public double getThreshold() { return threshold; }
        public void setThreshold(double threshold) { this.threshold = threshold; }
        public boolean isMitigate() { return mitigate; }
        public void setMitigate(boolean mitigate) { this.mitigate = mitigate; }
    }

    private final Map<String, CheckInfo> checks = new LinkedHashMap<>();

    // =========================================================================
    // 1. COMBAT CHECK IDS (15 Cheat Families)
    // =========================================================================
    public static final String COMBAT_KILLAURA = "combat.killaura";
    public static final String COMBAT_AIMASSIST = "combat.aimassist";
    public static final String COMBAT_TRIGGERBOT = "combat.triggerbot";
    public static final String COMBAT_REACH = "combat.reach";
    public static final String COMBAT_HITBOXES = "combat.hitboxes";
    public static final String COMBAT_AUTOCLICKER = "combat.autoclicker";
    public static final String COMBAT_VELOCITY = "combat.velocity";
    public static final String COMBAT_CRITICALS = "combat.criticals";
    public static final String COMBAT_WTAP_BLOCKHIT = "combat.wtap_blockhit";
    public static final String COMBAT_FASTBOW_AIMBOT = "combat.fastbow_aimbot";
    public static final String COMBAT_AUTOTOTEM = "combat.autototem";
    public static final String COMBAT_AUTOARMOR = "combat.autoarmor";
    public static final String COMBAT_CRYSTALAURA = "combat.crystalaura";
    public static final String COMBAT_ANCHORMACRO = "combat.anchormacro";
    public static final String COMBAT_TPAURA = "combat.tpaura";
    public static final String COMBAT_ANTIBOT = "combat.antibot";

    // =========================================================================
    // 2. MOVEMENT CHECK IDS (18 Cheat Families)
    // =========================================================================
    public static final String MOVE_FLY = "movement.fly";
    public static final String MOVE_JETPACK = "movement.jetpack";
    public static final String MOVE_ELYTRAFLY = "movement.elytrafly";
    public static final String MOVE_SPEED = "movement.speed";
    public static final String MOVE_BHOP = "movement.bhop";
    public static final String MOVE_STEP = "movement.step";
    public static final String MOVE_SPIDER = "movement.spider";
    public static final String MOVE_NOFALL = "movement.nofall";
    public static final String MOVE_JESUS = "movement.jesus";
    public static final String MOVE_BOATFLY = "movement.boatfly";
    public static final String MOVE_SAFEWALK = "movement.safewalk";
    public static final String MOVE_SCAFFOLD = "movement.scaffold";
    public static final String MOVE_EAGLE = "movement.eagle";
    public static final String MOVE_LONGJUMP = "movement.longjump";
    public static final String MOVE_HIGHJUMP = "movement.highjump";
    public static final String MOVE_PHASE_VCLIP = "movement.phase_vclip";
    public static final String MOVE_NOSLOW = "movement.noslow";
    public static final String MOVE_NOWEB = "movement.noweb";
    public static final String MOVE_STRAFE = "movement.strafe";
    public static final String MOVE_AIRJUMP = "movement.airjump";
    public static final String MOVE_PARKOUR = "movement.parkour";

    // =========================================================================
    // 3. PLAYER & WORLD CHECK IDS (15 Cheat Families)
    // =========================================================================
    public static final String WORLD_NOSWING = "world.noswing";
    public static final String WORLD_FASTBREAK = "world.fastbreak";
    public static final String WORLD_NUKER = "world.nuker";
    public static final String WORLD_FASTPLACE = "world.fastplace";
    public static final String WORLD_AUTOTOOL = "world.autotool";
    public static final String WORLD_AUTOEAT = "world.autoeat";
    public static final String WORLD_XRAY_CAVEFINDER = "world.xray_cavefinder";
    public static final String WORLD_FREECAM = "world.freecam";
    public static final String WORLD_BLINK_FAKELAG = "world.blink_fakelag";
    public static final String WORLD_ANTIHUNGER = "world.antihunger";
    public static final String WORLD_NOROTATE = "world.norotate";
    public static final String WORLD_CHESTSTEALER = "world.cheststealer";
    public static final String WORLD_INVENTORYMANAGER = "world.inventorymanager";
    public static final String WORLD_AUTORESPAWN = "world.autorespawn";
    public static final String WORLD_TIMER = "world.timer";

    // =========================================================================
    // 4. RENDER / VISUAL COUNTERMEASURES & DETECTORS (8 Cheat Families)
    // =========================================================================
    public static final String RENDER_ESP_OCCLUSION = "render.esp_boxesp";
    public static final String RENDER_TRACERS = "render.tracers";
    public static final String RENDER_NAMETAGS = "render.nametags";
    public static final String RENDER_CHAMS = "render.chams";
    public static final String RENDER_FULLBRIGHT = "render.fullbright";
    public static final String RENDER_NOWEATHER_NOFOG = "render.noweather_nofog";
    public static final String RENDER_RADAR_MINIMAP = "render.radar_minimap";
    public static final String RENDER_STORAGE_ESP = "render.storage_esp";

    // =========================================================================
    // 5. EXPLOITS & PACKET ABUSE CHECK IDS (6 Cheat Families)
    // =========================================================================
    public static final String EXPLOIT_BADPACKETS = "exploit.badpackets";
    public static final String EXPLOIT_PACKETMINE = "exploit.packetmine";
    public static final String EXPLOIT_CRASHERS_BOOK = "exploit.crashers_book";
    public static final String EXPLOIT_DUPE_DESYNC = "exploit.dupe_desync";
    public static final String EXPLOIT_SELFDAMAGE_REGEN = "exploit.selfdamage_regen";
    public static final String EXPLOIT_BOATDROP_ENTITYCONTROL = "exploit.boatdrop_entitycontrol";

    public CheckRegistry() {
        // --- COMBAT (16 checks covering all 15 families) ---
        register(COMBAT_KILLAURA, "KillAura", CheckCategory.COMBAT, 2.0, true,
                "Multi-target, through-wall raycast, post-tick packet order, KeepSprint, and switch cadence");
        register(COMBAT_AIMASSIST, "AimAssist/Aimbot", CheckCategory.COMBAT, 3.0, true,
                "Mouse sensitivity GCD quantization math, zero-pitch yaw lock, silent-aim snap, and jerk entropy");
        register(COMBAT_TRIGGERBOT, "TriggerBot", CheckCategory.COMBAT, 3.0, true,
                "Crosshair ray acquisition latency and zero-variance reaction timing");
        register(COMBAT_REACH, "Reach", CheckCategory.COMBAT, 2.0, true,
                "20-tick ping-compensated historical AABB 3D eye-to-box reach verification");
        register(COMBAT_HITBOXES, "Hitboxes", CheckCategory.COMBAT, 2.5, true,
                "3D slab ray-AABB intersection check against lag-compensated historical entity bounds");
        register(COMBAT_AUTOCLICKER, "AutoClicker", CheckCategory.COMBAT, 3.0, true,
                "CPS limit plus inter-click interval StdDev, kurtosis, and duplicate-delta entropy analysis");
        register(COMBAT_VELOCITY, "Velocity/AntiKB", CheckCategory.COMBAT, 3.0, true,
                "Ping-window vertical & horizontal knockback response ratio with wall/ceiling collision exemption");
        register(COMBAT_CRITICALS, "Criticals", CheckCategory.COMBAT, 2.0, true,
                "Packet micro-hop critical spoofing and fake-airborne critical hit verification");
        register(COMBAT_WTAP_BLOCKHIT, "WTap/STap/BlockHit", CheckCategory.COMBAT, 3.0, true,
                "Zero-tick sprint-reset macros, robotic WTap/STap intervals, and simultaneous sword/shield attack");
        register(COMBAT_FASTBOW_AIMBOT, "BowAimbot/FastBow", CheckCategory.COMBAT, 2.0, true,
                "Wall-clock bow charge duration validation and ballistic release snap detection");
        register(COMBAT_AUTOTOTEM, "AutoTotem", CheckCategory.COMBAT, 2.0, true,
                "Sub-human totem refill speed and sprinting/closed-inventory offhand totem swap detection");
        register(COMBAT_AUTOARMOR, "AutoArmor", CheckCategory.COMBAT, 2.5, true,
                "Rapid multi-slot armor equip macros and moving inventory armor swaps");
        register(COMBAT_CRYSTALAURA, "CrystalAura", CheckCategory.COMBAT, 2.0, true,
                "Sub-tick End Crystal place-break loops, wall-break, out-of-FOV break, and crystal CPS");
        register(COMBAT_ANCHORMACRO, "AnchorMacro", CheckCategory.COMBAT, 2.0, true,
                "Automated Respawn Anchor place-charge-switch-detonate macro timing check");
        register(COMBAT_TPAURA, "TPAura", CheckCategory.COMBAT, 1.5, true,
                "Packet-burst position dash + long-range strike + snapback detection");
        register(COMBAT_ANTIBOT, "AntiBot", CheckCategory.COMBAT, 1.0, true,
                "Packet-only behind-camera invisible decoy NPC trap for 100% mathematical KillAura confirmation");

        // --- MOVEMENT (21 checks covering all 18 families) ---
        register(MOVE_FLY, "Fly/Flight", CheckCategory.MOVEMENT, 2.0, true,
                "Post-apex ascent, mid-air hover, glide slow-fall, and server-tick packetless hover detection");
        register(MOVE_JETPACK, "Jetpack", CheckCategory.MOVEMENT, 2.0, true,
                "Repeated upward vertical thrust acceleration impulses in mid-air");
        register(MOVE_ELYTRAFLY, "ElytraFly", CheckCategory.MOVEMENT, 3.0, true,
                "Unboosted Elytra climb/hover, aerodynamic speed cap, and recast-float packet spam");
        register(MOVE_SPEED, "Speed", CheckCategory.MOVEMENT, 3.5, true,
                "Full vanilla friction, ice/ceiling/fluid momentum, and attribute speed predictor");
        register(MOVE_BHOP, "BunnyHop", CheckCategory.MOVEMENT, 3.0, true,
                "Low-hop impulse (<0.39 dy) and excessive airborne horizontal acceleration across hop chains");
        register(MOVE_STEP, "Step", CheckCategory.MOVEMENT, 1.5, true,
                "Single-tick ground vertical step exceeding Attribute.STEP_HEIGHT");
        register(MOVE_SPIDER, "Spider", CheckCategory.MOVEMENT, 2.0, true,
                "Sustained vertical ascent along non-climbable solid walls");
        register(MOVE_NOFALL, "NoFall", CheckCategory.MOVEMENT, 2.0, true,
                "Mid-air onGround spoofing, NoGround spoofing, and authoritative fall-damage restoration");
        register(MOVE_JESUS, "Jesus", CheckCategory.MOVEMENT, 2.5, true,
                "Walking, hovering, or micro-bobbing across water and lava surfaces");
        register(MOVE_BOATFLY, "BoatFly", CheckCategory.MOVEMENT, 2.0, true,
                "Airborne upward/hovering vehicle movement and excessive boat horizontal speed");
        register(MOVE_SAFEWALK, "SafeWalk", CheckCategory.MOVEMENT, 3.5, true,
                "Repeated non-sneaking exact AABB overhang clamp stops at high walking speed");
        register(MOVE_SCAFFOLD, "Scaffold", CheckCategory.MOVEMENT, 2.5, true,
                "Sprint-bridging, impossible block-face vectors, 1-tick pitch snap tower/telly scaffold");
        register(MOVE_EAGLE, "Eagle/FastBridge", CheckCategory.MOVEMENT, 3.5, true,
                "Robotic 1-tick sneak-unsneak bridging macro variance analysis");
        register(MOVE_LONGJUMP, "LongJump", CheckCategory.MOVEMENT, 2.5, true,
                "Excessive takeoff horizontal impulse and total jump-arc horizontal span");
        register(MOVE_HIGHJUMP, "HighJump", CheckCategory.MOVEMENT, 1.5, true,
                "Single-tick and total jump-apex vertical height exceeding JUMP_STRENGTH + Jump Boost");
        register(MOVE_PHASE_VCLIP, "Phase/Clip/VClip", CheckCategory.MOVEMENT, 1.5, true,
                "Swept-AABB solid wall traversal (HClip/Phase) and floor/ceiling vertical clipping (VClip)");
        register(MOVE_NOSLOW, "NoSlow", CheckCategory.MOVEMENT, 3.0, true,
                "Full walking/sprinting velocity while eating, drinking, blocking, or drawing a bow");
        register(MOVE_NOWEB, "NoWeb", CheckCategory.MOVEMENT, 2.5, true,
                "Bypassing movement slowdown inside cobwebs, sweet berry bushes, and powder snow");
        register(MOVE_STRAFE, "Strafe", CheckCategory.MOVEMENT, 3.0, true,
                "Mid-air horizontal velocity vector reversal exceeding vanilla 0.026 air-strafe physics");
        register(MOVE_AIRJUMP, "AirJump", CheckCategory.MOVEMENT, 1.5, true,
                "Fresh upward jump impulse initiated in mid-air without ground support");
        register(MOVE_PARKOUR, "Parkour", CheckCategory.MOVEMENT, 4.0, true,
                "Zero-variance pixel-perfect block-edge jump takeoff macro detection");

        // --- PLAYER & WORLD (15 checks covering all 15 families) ---
        register(WORLD_NOSWING, "NoSwing", CheckCategory.PLAYER_WORLD, 3.0, true,
                "Attacking entities or breaking blocks without ServerboundPunchPacket arm-swing");
        register(WORLD_FASTBREAK, "FastBreak/SpeedMine", CheckCategory.PLAYER_WORLD, 2.0, true,
                "Block break duration faster than Paper native block.getBreakSpeed(player) physics");
        register(WORLD_NUKER, "Nuker", CheckCategory.PLAYER_WORLD, 2.0, true,
                "Multi-block same-tick breaking, out-of-FOV mining, and wall-occluded block breaking");
        register(WORLD_FASTPLACE, "FastPlace", CheckCategory.PLAYER_WORLD, 3.0, true,
                "Sustained block placement rate exceeding human/vanilla right-click limits");
        register(WORLD_AUTOTOOL, "AutoTool", CheckCategory.PLAYER_WORLD, 3.5, true,
                "Zero-millisecond optimal tool hotbar switch synchronized with START_DESTROY_BLOCK");
        register(WORLD_AUTOEAT, "AutoEat", CheckCategory.PLAYER_WORLD, 3.0, true,
                "Zero-tick swap-eat-swap macro on hunger drop or eating during container clicks");
        register(WORLD_XRAY_CAVEFINDER, "Xray/CaveFinder", CheckCategory.PLAYER_WORLD, 2.0, true,
                "Buried ore disguise + real-time adjacent reveal + rare-ore ratio & vein-snap telemetry");
        register(WORLD_FREECAM, "Freecam", CheckCategory.PLAYER_WORLD, 2.0, true,
                "Out-of-range, through-wall, or movement-suppressed remote block/container interaction");
        register(WORLD_BLINK_FAKELAG, "Blink/FakeLag", CheckCategory.PLAYER_WORLD, 2.5, true,
                "Intentional packet-hold silence followed by high-density position packet burst");
        register(WORLD_ANTIHUNGER, "AntiHunger", CheckCategory.PLAYER_WORLD, 3.0, true,
                "Micro-hover ground spoofing and sprint-packet desync to evade hunger exhaustion");
        register(WORLD_NOROTATE, "NoRotate", CheckCategory.PLAYER_WORLD, 2.0, true,
                "Same-tick rotation snapback to pre-teleport yaw/pitch after server teleport");
        register(WORLD_CHESTSTEALER, "ChestStealer", CheckCategory.PLAYER_WORLD, 2.5, true,
                "Sub-human container looting speed, robotic click variance, and instant post-loot close");
        register(WORLD_INVENTORYMANAGER, "InventoryManager", CheckCategory.PLAYER_WORLD, 2.5, true,
                "GuiMove (clicking inventory while sprinting/jumping/fighting) and automated slot sorting");
        register(WORLD_AUTORESPAWN, "AutoRespawn", CheckCategory.PLAYER_WORLD, 2.0, false,
                "Sub-45ms PERFORM_RESPAWN packet sent before vanilla death screen interaction is possible");
        register(WORLD_TIMER, "Timer", CheckCategory.PLAYER_WORLD, 2.5, true,
                "Dual-mode fast (>1.03x) and slow (<0.72x) game-clock packet balance verification");

        // --- RENDER / VISUAL (8 server-side countermeasures & behavioral detectors) ---
        register(RENDER_ESP_OCCLUSION, "ESP/BoxESP", CheckCategory.RENDER_VISUAL, 1.0, true,
                "Server-side raycast LOS entity occlusion hides wall-occluded entities from client memory");
        register(RENDER_TRACERS, "Tracers", CheckCategory.RENDER_VISUAL, 1.0, true,
                "Entity occlusion culling + unauthorized waypoint packet filtering blocks Tracer lines");
        register(RENDER_NAMETAGS, "Nametags", CheckCategory.RENDER_VISUAL, 1.0, true,
                "Netty outbound ClientboundSetEntityDataPacket health/absorption masking + sneak culling");
        register(RENDER_CHAMS, "Chams", CheckCategory.RENDER_VISUAL, 1.0, true,
                "Wall-occlusion entity removal deprives OpenGL depth-hack Chams of hidden entity meshes");
        register(RENDER_FULLBRIGHT, "Fullbright", CheckCategory.RENDER_VISUAL, 3.0, false,
                "Behavioral detector for sustained light-level-0 cave mining & sprinting without light/NV");
        register(RENDER_NOWEATHER_NOFOG, "NoWeather/NoFog", CheckCategory.RENDER_VISUAL, 1.0, true,
                "Dynamic storm, thunder, Darkness, and Blindness server-side entity visibility clamping");
        register(RENDER_RADAR_MINIMAP, "Radar/Minimap", CheckCategory.RENDER_VISUAL, 1.5, true,
                "Xaero/VoxelMap/JourneyMap/Rei fair-play disable payloads + ModList/channel scanner");
        register(RENDER_STORAGE_ESP, "StorageESP", CheckCategory.RENDER_VISUAL, 1.0, true,
                "Disguises wall-occluded chests, barrels, shulkers, and stashes until LOS or proximity");

        // --- EXPLOITS & PACKET ABUSE (6 checks covering all 6 families) ---
        register(EXPLOIT_BADPACKETS, "BadPackets", CheckCategory.EXPLOIT, 1.0, true,
                "NaN/Inf coords, |pitch|>90, self-interact, invalid hotbar slot, spoofed flight, hacked ModList");
        register(EXPLOIT_PACKETMINE, "PacketMine", CheckCategory.EXPLOIT, 1.5, true,
                "Out-of-sequence STOP_DESTROY_BLOCK, silent CivBreak double-mine, and out-of-range dig packets");
        register(EXPLOIT_CRASHERS_BOOK, "Crashers/BookExploits", CheckCategory.EXPLOIT, 1.0, true,
                "Netty packet flood limiter, UTF-8 byte-capped book edit guard, cursor-OOB, and NBT/tab crashers");
        register(EXPLOIT_DUPE_DESYNC, "Dupe/ContainerDesync", CheckCategory.EXPLOIT, 1.0, true,
                "Dead/portal/cross-world/out-of-range container click guard, mount-chest lock, and slot bounds");
        register(EXPLOIT_SELFDAMAGE_REGEN, "SelfDamage/Regen", CheckCategory.EXPLOIT, 2.0, true,
                "Packet-flood 1.8 FastRegen, satiated heal interval validation, and self-damage spoof guard");
        register(EXPLOIT_BOATDROP_ENTITYCONTROL, "BoatDrop/EntityControl", CheckCategory.EXPLOIT, 1.5, true,
                "Non-driver vehicle control block, extreme vehicle delta clamp, and BoatDrop fall-trap guard");
    }

    private void register(String id, String displayName, CheckCategory category,
                          double threshold, boolean mitigate, String description) {
        checks.put(id.toLowerCase(Locale.ROOT), new CheckInfo(id, displayName, category, threshold, mitigate, description));
    }

    public CheckInfo get(String id) {
        if (id == null) return null;
        return checks.get(id.toLowerCase(Locale.ROOT));
    }

    public boolean isEnabled(String id) {
        CheckInfo info = get(id);
        return info != null && info.isEnabled();
    }

    public double getThreshold(String id) {
        CheckInfo info = get(id);
        return info != null ? info.getThreshold() : 2.0;
    }

    public boolean shouldMitigate(String id) {
        CheckInfo info = get(id);
        return info != null && info.isMitigate();
    }

    public Collection<CheckInfo> getAll() {
        return Collections.unmodifiableCollection(checks.values());
    }

    public List<CheckInfo> getByCategory(CheckCategory category) {
        return checks.values().stream()
                .filter(c -> c.getCategory() == category)
                .collect(Collectors.toList());
    }
}
