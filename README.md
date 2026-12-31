<p align="center">
  <img src="assets/icon.png" alt="Verdict Anti-Cheat Icon" width="180" />
</p>

# Verdict Anti-Cheat v2.0.0 (PaperMC 26.4.1)

**Verdict** is an enterprise-grade, **100% server-side** anti-cheat plugin engineered specifically for **PaperMC 26.4.1** (`api-version: '26.4'`, Java 25+). It combines a direct Netty `ChannelDuplexHandler` packet interceptor (inbound & outbound) with a lag-compensated physics engine, 24-tick historical bounding-box rewind, active server-side visual occlusion, and persistent **> 150 Flag Permanent-Ban** enforcement.

---

## Automatic Permanent Ban Policy
- Every confirmed check violation increments the player's persistent flag counter in `plugins/Verdict/violations.json` (survives relogs and server restarts).
- **When a player is flagged MORE than 150 times (`> 150`, i.e., flag #151)**, Verdict executes an authoritative **Permanent Ban** via Paper's `ProfileBanList` (`expires = null`), kicks the cheater with a detailed ban screen, logs forensic evidence to `plugins/Verdict/logs/punishments.log`, and announces the ban.

---

## Complete 66-Check Coverage Across All 5 Domains

### 1. Combat (16 Checks covering all 15 Cheat Families)
- **KillAura / Aura** (`combat.killaura`): Same-tick Multi-Target, Post-`ClientTickEnd` packet ordering, Through-Wall raycast occlusion, FOV angle limit, Switch-Aura cadence, and KeepSprint slowdown check.
- **AimAssist / Aimbot** (`combat.aimassist`): Mouse sensitivity GCD quantization math, exact `0.000f` pitch horizontal sweep lock, silent-aim snap, and constant angular-velocity entropy.
- **TriggerBot** (`combat.triggerbot`): Crosshair ray entry-to-attack reaction latency and robotic variance.
- **Reach** (`combat.reach`): 24-tick ping-compensated historical AABB 3D eye-to-box reach check (`Attribute.ENTITY_INTERACTION_RANGE`).
- **Hitboxes** (`combat.hitboxes`): Exact 3D Slab-Method Ray-AABB intersection against historical target hitboxes.
- **AutoClicker** (`combat.autoclicker`): Rolling CPS limit, sub-tick click spam, StdDev, excess kurtosis, and 5ms bucket duplicate ratio.
- **Velocity / AntiKnockback** (`combat.velocity`): Ping-window vertical & horizontal knockback response ratios with wall/ceiling/fluid collision exemptions.
- **Criticals** (`combat.criticals`): Packet micro-hop critical spoofing and fake-airborne critical state detection.
- **WTap / STap / BlockHit** (`combat.wtap_blockhit`): 0-tick sprint-reset packet macros, zero-variance WTap timing, and attacking while actively blocking/using items.
- **BowAimbot / FastBow** (`combat.fastbow_aimbot`): Wall-clock bow charge duration validation (`t^2 + 2t`) and release-tick ballistic snap detection.
- **AutoTotem** (`combat.autototem`): Sub-human totem refill timing, moving/sprinting GuiMove swap, and closed-inventory inner-slot swap.
- **AutoArmor** (`combat.autoarmor`): Rapid multi-slot armor equip macros and sprinting inventory armor swaps.
- **CrystalAura / AutoCrystal** (`combat.crystalaura`): 0-tick End Crystal place-break loops, crystal CPS cap, out-of-FOV break, and through-wall break.
- **AnchorMacro** (`combat.anchormacro`): Automated Respawn Anchor place -> glowstone charge -> detonate macro timing.
- **TPAura** (`combat.tpaura`): Packet-burst position dash + long-range strike + snapback detection.
- **AntiBot** (`combat.antibot`): Packet-only, Tab-List-unlisted (`listed = false`) behind-camera decoy entity trap sent directly over Netty.

### 2. Movement (21 Checks covering all 18 Cheat Families)
- **Fly / Flight** (`movement.fly`): Post-apex ascent, mid-air hover, glide slow-fall, and packetless server-tick hover check with instant ground setback.
- **Jetpack** (`movement.jetpack`): Mid-air upward thrust acceleration pulses.
- **ElytraFly** (`movement.elytrafly`): Unboosted Elytra climb/hover, aerodynamic speed limits, and `START_FALL_FLYING` recast packet spam.
- **Speed** (`movement.speed`): Vanilla friction, ice/slime momentum, ceiling-jump boost, fluid efficiency, and `MOVEMENT_SPEED` attribute predictor.
- **BunnyHop / Bhop** (`movement.bhop`): LowHop takeoff (`< 0.385 dy`) and excessive mid-air horizontal acceleration.
- **Step** (`movement.step`): Single-tick ground upward step exceeding `Attribute.STEP_HEIGHT`.
- **Spider** (`movement.spider`): Sustained vertical wall-climbing on non-climbable solid blocks.
- **NoFall** (`movement.nofall`): Mid-air `onGround` spoofing (position & `StatusOnly` packets), `NoGround` landing spoofing, and authoritative `fallDistance` restoration.
- **Jesus** (`movement.jesus`): Water/lava surface walking, flat hovering, and micro-bobbing.
- **BoatFly** (`movement.boatfly`): Airborne vehicle ascent/hover and excessive boat horizontal speed.
- **SafeWalk** (`movement.safewalk`): Repeated non-sneaking exact `0.30` AABB overhang clamp stops at high speed.
- **Scaffold** (`movement.scaffold`): Sprint-bridging, 1-tick downward pitch snap (Tower/Telly), and occluded far-face placement.
- **Eagle / FastBridge** (`movement.eagle`): Robotic 1-tick sneak-unsneak bridging macro variance.
- **LongJump** (`movement.longjump`): Excessive takeoff impulse and total jump-arc horizontal span.
- **HighJump** (`movement.highjump`): Single-tick `dy` and total jump apex exceeding `Attribute.JUMP_STRENGTH` + Jump Boost.
- **Phase / Clip / VClip** (`movement.phase_vclip`): Swept-segment solid wall traversal and floor/ceiling vertical clipping.
- **NoSlow** (`movement.noslow`) & **NoWeb** (`movement.noweb`): Moving fast while using items or inside cobwebs/berry bushes (with `WEAVING` support).
- **Strafe** (`movement.strafe`): Mid-air horizontal velocity vector reversal exceeding `0.026` air-strafe physics.
- **AirJump** (`movement.airjump`): Fresh upward jump impulse initiated in mid-air.
- **Parkour** (`movement.parkour`): Zero-variance pixel-perfect block-edge jump takeoff macro.

### 3. Player & World (15 Checks)
- **NoSwing** (`world.noswing`), **FastBreak / SpeedMine** (`world.fastbreak` via native `block.getBreakSpeed`), **Nuker** (`world.nuker`), **FastPlace** (`world.fastplace`), **AutoTool** (`world.autotool`), **AutoEat** (`world.autoeat`), **Xray / CaveFinder** (`world.xray_cavefinder` — active buried ore disguise + real-time adjacent reveal + rare-ore ratio telemetry), **Freecam** (`world.freecam`), **Blink / FakeLag** (`world.blink_fakelag`), **AntiHunger** (`world.antihunger`), **NoRotate** (`world.norotate`), **ChestStealer** (`world.cheststealer`), **InventoryManager** (`world.inventorymanager` — GuiMove, SilentInv, AutoSort), **AutoRespawn** (`world.autorespawn`), **Timer** (`world.timer` — Fast & Slow game speed).

### 4. Render & Visual (8 Server-Side Countermeasures & Detectors)
- **ESP / BoxESP** (`render.esp_boxesp`), **Tracers** (`render.tracers`), **Chams** (`render.chams`): Staggered raycast LOS + velocity-lookahead entity occlusion (`hideEntity` / `showEntity`) removes wall-hidden entities from client memory.
- **Nametags** (`render.nametags`): Netty outbound `ClientboundSetEntityDataPacket` health sanitizer (`LivingEntity.DATA_HEALTH_ID` masked to `20.0f` while alive) + sneak wall occlusion.
- **Fullbright** (`render.fullbright`): Behavioral detector for sustained `lightLevel == 0` underground mining without torches or Night Vision.
- **NoWeather / NoFog** (`render.noweather_nofog`): Dynamic server-side entity visibility clamping during rainstorms, thunderstorms, Blindness, and Darkness.
- **Radar / Minimap** (`render.radar_minimap`): Sends Xaero's Minimap & VoxelMap fair-play cave/radar disable payloads + `ModListPayload` / channel scanner.
- **StorageESP** (`render.storage_esp`): Fast `Chunk.getTileEntities()` wall-occlusion disguiser hides chests, barrels, shulkers, hoppers, furnaces, and vaults behind walls until LOS or proximity.

### 5. Exploits & Packet Abuse (6 Checks)
- **BadPackets** (`exploit.badpackets`): NaN/Inf/30M coords, `|pitch| > 90°`, self-attack/interact, invalid hotbar slot, spoofed flight ability, and MC 26.4.1 `ModListPayload` / `BrandPayload` cheat mod detection.
- **PacketMine** (`exploit.packetmine`): Out-of-range dig packets and out-of-sequence `STOP_DESTROY_BLOCK` without `START_DESTROY_BLOCK`.
- **Crashers / BookExploits** (`exploit.crashers_book`): Pre-main-thread Netty packet flood limiter, UTF-8 byte-capped `EditBookPacket` validator, out-of-bounds `BlockHitResult` cursor guard, non-creative `SetCreativeModeSlotPacket` blocker, and nested Brigadier tab-complete/anvil overflow protection.
- **Dupe / ContainerDesync** (`exploit.dupe_desync`): Blocks container clicks while dead, sleeping, inside portals, out-of-range (`> 7.5b`), unloaded chunks, invalid/dead storage mounts, and OOB slot indices.
- **SelfDamage / Regen** (`exploit.selfdamage_regen`): Blocks packet-flood FastRegen (`< 370ms` saturation heal interval) and self-attack packets.
- **BoatDrop / EntityControl** (`exploit.boatdrop_entitycontrol`): Blocks non-driver vehicle control packets, ghost vehicle packets, NaN vehicle coords, and extreme `BoatDrop` / `BoatClip` deltas.

---

## Commands (`/verdict`, `/ac`, `/anticheat`, `/vac`)
- `/verdict gui` — Open the 54-slot interactive Admin Control Center GUI
- `/verdict inspect <player>` — Open the Live Forensic Player Inspector GUI
- `/verdict status <player>` — Chat summary of flags (`X / 150`), active VLs, ping, brand, and reported mods
- `/verdict logs <player>` — Timestamped recent violation records
- `/verdict checks [category]` — List all 66 security checks and live state
- `/verdict toggle <checkId>` — Toggle any check live
- `/verdict testbot <player>` — Deploy a 16-tick behind-camera packet-only AntiBot decoy
- `/verdict reset <player>` — Clear VLs and persistent flag count
- `/verdict alerts` — Toggle live staff chat alerts
- `/verdict reload` — Hot-reload `config.yml`

## Building
```bash
./gradlew clean build
```
Output JAR: `build/libs/Verdict-2.0.0-mc26.4.1.jar`
