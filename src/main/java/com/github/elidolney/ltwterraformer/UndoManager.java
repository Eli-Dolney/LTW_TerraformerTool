package com.github.elidolney.ltwterraformer;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Clearable;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-player undo and redo. Creative operations restore exactly what was there. Survival operations only take back
 * blocks that are still standing where they were placed, and hand each of those back to the player: a block is
 * either in the world or in the inventory, never both.
 */
public final class UndoManager {
    public static final int MAX_HISTORY = 20;
    private static final int MAX_STORED_CHANGES = 1_500_000;
    private static final Map<UUID, Deque<Operation>> HISTORY = new ConcurrentHashMap<>();
    private static final Map<UUID, Deque<Operation>> REDO = new ConcurrentHashMap<>();

    private UndoManager() {
    }

    /** Forgets everything. History names positions, not worlds, so it must not outlive the server it was made on. */
    static void clear() {
        HISTORY.clear();
        REDO.clear();
    }

    public static void remember(ServerPlayer player, ServerLevel level, List<Change> changes) {
        REDO.remove(player.getUUID());
        boolean survival = !player.getAbilities().instabuild;
        push(HISTORY, player, new Operation(level.dimension(), List.copyOf(changes), survival));
    }

    private static void push(Map<UUID, Deque<Operation>> stacks, ServerPlayer player, Operation added) {
        Deque<Operation> history = stacks.computeIfAbsent(player.getUUID(), id -> new ArrayDeque<>());
        history.addLast(added);
        long stored = 0;
        for (Operation operation : history) {
            stored += operation.changes().size();
        }
        while (history.size() > 1 && (history.size() > MAX_HISTORY || stored > MAX_STORED_CHANGES)) {
            stored -= history.removeFirst().changes().size();
        }
    }

    /** Number of operations the player can still undo. */
    public static int depth(ServerPlayer player) {
        Deque<Operation> history = HISTORY.get(player.getUUID());
        return history == null ? 0 : history.size();
    }

    public static int undo(ServerPlayer player) {
        Operation operation = take(HISTORY, player);
        if (operation == null) {
            return 0;
        }
        ServerLevel level = player.serverLevel();
        List<Change> changes = operation.changes();
        if (operation.survival()) {
            // Decide everything before touching the world: removing one half of a door changes the other half.
            changes = changes.stream().filter(change -> stillPlaced(player, level, change)).toList();
            Map<Item, Integer> refunds = new LinkedHashMap<>();
            for (Change change : changes) {
                if (change.refund() != null && !eaten(level.getBlockState(change.pos()))) {
                    refunds.merge(change.refund(), change.refundCount(), Integer::sum);
                }
            }
            restore(level, changes, true);
            if (!player.getAbilities().instabuild) {
                refunds.forEach((item, count) -> refund(player, item, count));
            }
            return changes.size();
        }
        List<Change> inverse = capture(level, changes);
        restore(level, changes, false);
        push(REDO, player, new Operation(operation.dimension(), inverse, false));
        return changes.size();
    }

    /** Repeats the last undone creative operation. Survival builds are refunded instead, so they are not repeated. */
    public static int redo(ServerPlayer player) {
        if (!player.getAbilities().instabuild) {
            return 0;
        }
        Operation operation = take(REDO, player);
        if (operation == null) {
            return 0;
        }
        List<Change> inverse = capture(player.serverLevel(), operation.changes());
        restore(player.serverLevel(), operation.changes(), false);
        push(HISTORY, player, new Operation(operation.dimension(), inverse, false));
        return operation.changes().size();
    }

    @Nullable
    private static Operation take(Map<UUID, Deque<Operation>> stacks, ServerPlayer player) {
        Deque<Operation> history = stacks.get(player.getUUID());
        Operation operation = history == null ? null : history.peekLast();
        if (operation == null || !operation.dimension().equals(player.level().dimension())) {
            return null;
        }
        return history.removeLast();
    }

    private static boolean stillPlaced(ServerPlayer player, ServerLevel level, Change change) {
        if (change.placed() == null) {
            return false;
        }
        return level.getBlockState(change.pos()).is(change.placed().getBlock())
                && level.mayInteract(player, change.pos())
                && !(level.getBlockEntity(change.pos()) instanceof Container container && !container.isEmpty());
    }

    private static boolean eaten(BlockState state) {
        return state.hasProperty(BlockStateProperties.BITES) && state.getValue(BlockStateProperties.BITES) > 0;
    }

    private static void refund(ServerPlayer player, Item item, int count) {
        int remaining = count;
        while (remaining > 0) {
            ItemStack stack = new ItemStack(item);
            stack.setCount(Math.min(remaining, stack.getMaxStackSize()));
            remaining -= stack.getCount();
            ItemHandlerHelper.giveItemToPlayer(player, stack);
        }
    }

    /** The reverse of {@link #restore} for these positions, listed so that restoring it replays the same order. */
    private static List<Change> capture(ServerLevel level, List<Change> changes) {
        List<Change> inverse = new ArrayList<>(changes.size());
        for (int i = changes.size() - 1; i >= 0; i--) {
            BlockPos pos = changes.get(i).pos();
            BlockEntity blockEntity = level.getBlockEntity(pos);
            inverse.add(new Change(pos, level.getBlockState(pos),
                    blockEntity == null ? null : blockEntity.saveWithFullMetadata(level.registryAccess())));
        }
        return inverse;
    }

    private static void restore(ServerLevel level, List<Change> changes, boolean drops) {
        for (int i = changes.size() - 1; i >= 0; i--) {
            Change change = changes.get(i);
            Clearable.tryClear(level.getBlockEntity(change.pos()));
            level.setBlock(change.pos(), change.oldState(), TerrainOperations.EDIT_FLAGS);
            if (change.oldBlockEntityData() != null) {
                BlockEntity blockEntity = level.getBlockEntity(change.pos());
                if (blockEntity != null) {
                    loadBlockEntity(level, blockEntity, change.oldBlockEntityData());
                }
            }
        }
        TerrainOperations.settle(level, new ArrayList<>(changes), true, false, drops);
    }

    /** Fills a block entity from saved data, fixing up its position and showing it to nearby players. */
    static void loadBlockEntity(ServerLevel level, BlockEntity blockEntity, CompoundTag saved) {
        BlockPos pos = blockEntity.getBlockPos();
        CompoundTag data = saved.copy();
        data.putInt("x", pos.getX());
        data.putInt("y", pos.getY());
        data.putInt("z", pos.getZ());
        blockEntity.loadWithComponents(data, level.registryAccess());
        blockEntity.setChanged();
        level.sendBlockUpdated(pos, blockEntity.getBlockState(), blockEntity.getBlockState(), Block.UPDATE_CLIENTS);
    }

    /**
     * One edited position.
     *
     * @param placed what the edit put there, or null when it is only a side effect
     * @param refund the item a survival player paid for it, or null when it was free
     */
    public record Change(BlockPos pos, BlockState oldState, @Nullable CompoundTag oldBlockEntityData,
                         @Nullable BlockState placed, @Nullable Item refund, int refundCount) {
        public Change(BlockPos pos, BlockState oldState) {
            this(pos, oldState, null, null, null, 0);
        }

        public Change(BlockPos pos, BlockState oldState, @Nullable CompoundTag oldBlockEntityData) {
            this(pos, oldState, oldBlockEntityData, null, null, 0);
        }
    }

    private record Operation(ResourceKey<Level> dimension, List<Change> changes, boolean survival) {
    }
}
