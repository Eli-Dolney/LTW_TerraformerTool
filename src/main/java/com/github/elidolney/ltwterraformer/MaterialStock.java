package com.github.elidolney.ltwterraformer;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.EntityBlock;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.ComponentItemHandler;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * The blocks a survival player can build with: everything carried directly, then everything inside carried
 * shulker boxes and other items that expose an inventory.
 */
final class MaterialStock {
    private MaterialStock() {
    }

    static int count(Player player, Item item) {
        long total = 0;
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            if (!buildSlot(player, slot)) {
                continue;
            }
            ItemStack stack = player.getInventory().getItem(slot);
            if (usable(stack, item)) {
                total += stack.getCount();
            }
            IItemHandler contents = contents(stack);
            if (contents != null) {
                for (int i = 0; i < contents.getSlots(); i++) {
                    ItemStack inside = contents.getStackInSlot(i);
                    if (usable(inside, item)) {
                        total += inside.getCount();
                    }
                }
            }
        }
        return (int) Math.min(total, Integer.MAX_VALUE);
    }

    /** Removes up to {@code amount} of the item, offhand first, and returns how many were taken. */
    static int take(Player player, Item item, int amount) {
        int taken = 0;
        ItemStack offhand = player.getOffhandItem();
        if (usable(offhand, item)) {
            taken = Math.min(amount, offhand.getCount());
            offhand.shrink(taken);
        }
        for (ItemStack stack : player.getInventory().items) {
            if (taken >= amount) {
                return taken;
            }
            if (usable(stack, item)) {
                int part = Math.min(amount - taken, stack.getCount());
                stack.shrink(part);
                taken += part;
            }
        }
        for (int slot = 0; slot < player.getInventory().getContainerSize() && taken < amount; slot++) {
            IItemHandler contents = buildSlot(player, slot) ? contents(player.getInventory().getItem(slot)) : null;
            if (contents == null) {
                continue;
            }
            for (int i = 0; i < contents.getSlots() && taken < amount; i++) {
                if (usable(contents.getStackInSlot(i), item)) {
                    taken += contents.extractItem(i, amount - taken, false).getCount();
                }
            }
        }
        return taken;
    }

    /** Filled shulker boxes, named banners and the like are never spent: placing them would lose what they hold. */
    static boolean usable(ItemStack stack, Item item) {
        return !stack.isEmpty() && stack.getItem() == item && !(item instanceof BlockItem blockItem
                && blockItem.getBlock() instanceof EntityBlock && !stack.getComponentsPatch().isEmpty());
    }

    private static boolean buildSlot(Player player, int slot) {
        int main = player.getInventory().items.size();
        return slot < main || slot >= main + player.getInventory().armor.size();
    }

    private static IItemHandler contents(ItemStack stack) {
        if (stack.isEmpty() || stack.getCount() != 1) {
            return null;
        }
        IItemHandler handler = stack.getCapability(Capabilities.ItemHandler.ITEM);
        ItemContainerContents stored = stack.get(DataComponents.CONTAINER);
        // Backpacks such as LTW Essentials' keep vanilla container contents without offering an item handler.
        return handler == null && stored != null && stored.getSlots() > 0
                ? new ComponentItemHandler(stack, DataComponents.CONTAINER, stored.getSlots()) : handler;
    }
}
