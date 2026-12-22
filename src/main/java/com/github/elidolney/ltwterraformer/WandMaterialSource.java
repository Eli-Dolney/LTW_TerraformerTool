package com.github.elidolney.ltwterraformer;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import org.jetbrains.annotations.Nullable;

/** The one block type a wand click builds with. */
record WandMaterialSource(BlockItem blockItem, boolean offhandSelected) {
    @Nullable
    static WandMaterialSource select(Player player, BlockState target) {
        ItemStack offhand = player.getOffhandItem();
        if (offhand.getItem() instanceof BlockItem blockItem && MaterialStock.usable(offhand, blockItem)) {
            return new WandMaterialSource(blockItem, true);
        }
        if (target.getBlock().asItem() instanceof BlockItem blockItem
                && (player.getAbilities().instabuild || MaterialStock.count(player, blockItem) > 0)) {
            return new WandMaterialSource(blockItem, false);
        }
        return null;
    }

    int availableCount(Player player) {
        return player.getAbilities().instabuild ? WandPlacementPlanner.MAX_BOX_BLOCKS
                : Math.min(MaterialStock.count(player, blockItem), WandPlacementPlanner.MAX_BOX_BLOCKS);
    }

    /** Pays for a block; false when the player ran out. */
    boolean consume(Player player, int amount) {
        return player.getAbilities().instabuild || MaterialStock.count(player, blockItem) >= amount
                && MaterialStock.take(player, blockItem, amount) == amount;
    }
}
