package com.verdict.ac.check;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;

/**
 * High-level anti-cheat check categories covering all 5 security domains.
 */
public enum CheckCategory {
    COMBAT("Combat", NamedTextColor.RED, Material.NETHERITE_SWORD),
    MOVEMENT("Movement", NamedTextColor.AQUA, Material.FEATHER),
    PLAYER_WORLD("Player & World", NamedTextColor.GOLD, Material.DIAMOND_PICKAXE),
    RENDER_VISUAL("Render & Visual", NamedTextColor.LIGHT_PURPLE, Material.ENDER_EYE),
    EXPLOIT("Exploits & Packets", NamedTextColor.DARK_RED, Material.TNT);

    private final String displayName;
    private final NamedTextColor color;
    private final Material icon;

    CheckCategory(String displayName, NamedTextColor color, Material icon) {
        this.displayName = displayName;
        this.color = color;
        this.icon = icon;
    }

    public String getDisplayName() {
        return displayName;
    }

    public NamedTextColor getColor() {
        return color;
    }

    public Material getIcon() {
        return icon;
    }
}
