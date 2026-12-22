package com.github.elidolney.ltwterraformer;

import net.minecraft.network.chat.Component;

public enum WandRestriction {
    FACE("face"),
    ROW("row"),
    COLUMN("column"),
    LINE("line"),
    STAIR_UP("stair_up"),
    STAIR_DOWN("stair_down"),
    HOLE_FILL("hole_fill"),
    BOX("box"),
    WALLS("walls"),
    SWAP("swap");

    private final String id;

    WandRestriction(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public Component displayName() {
        return Component.translatable("restriction.ltwterraformer." + id);
    }

    public WandRestriction next() {
        WandRestriction[] restrictions = values();
        return restrictions[(ordinal() + 1) % restrictions.length];
    }

    public WandRestriction previous() {
        WandRestriction[] restrictions = values();
        return restrictions[(ordinal() + restrictions.length - 1) % restrictions.length];
    }

    /** Patterns built from two clicked corners instead of a single click. */
    public boolean twoPoint() {
        return this == BOX || this == WALLS;
    }

    /** Patterns whose size is set with the radius keys. */
    public boolean limited() {
        return !twoPoint() && this != HOLE_FILL;
    }

    /** Largest number of blocks one click places before the player changes it. */
    public int defaultLimit() {
        return this == LINE || this == STAIR_UP || this == STAIR_DOWN
                ? WandPlacementPlanner.MAX_PROJECTED_BLOCKS : WandPlacementPlanner.MAX_BLOCKS;
    }

    public int maxLimit() {
        return this == LINE || this == STAIR_UP || this == STAIR_DOWN ? 64 : WandPlacementPlanner.MAX_BLOCKS;
    }

    public static WandRestriction fromId(String id) {
        for (WandRestriction restriction : values()) {
            if (restriction.id.equals(id)) {
                return restriction;
            }
        }
        return FACE;
    }
}
