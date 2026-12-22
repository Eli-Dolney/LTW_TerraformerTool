package com.github.elidolney.ltwterraformer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.Clearable;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import org.jetbrains.annotations.Nullable;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

public final class TerrainOperations {
    /** Largest brush radius; a radius-64 cube footprint covers 129 x 129 columns. */
    public static final int MAX_RADIUS = 64;
    /** Change budget for ordinary brushes and structure pastes. */
    public static final int MAX_CHANGES = 65536;
    /** Change budget for selections and brushes wider than {@link #FINE_RADIUS}. */
    public static final int MAX_AREA_CHANGES = 524288;
    /** Longest horizontal side of a two-corner selection. */
    public static final int MAX_SELECTION_SPAN = 128;
    /** Brushes up to this radius keep full neighbour updates; larger edits skip them for speed. */
    public static final int FINE_RADIUS = 16;
    /** How far above and below the reference height selection-wide operations look. */
    public static final int AREA_REACH = 48;

    static final int NO_SURFACE = Integer.MIN_VALUE;
    /** Send to clients, but let {@link #settle} deal with the neighbours once the whole edit is in place. */
    static final int EDIT_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final int NATURAL_DEPTH = 10;
    private static final double SCATTER_CHANCE = 0.125;

    private TerrainOperations() {
    }

    /** The change budget that applies to the tool's current shape and radius. */
    public static int changeLimit(ItemStack stack) {
        return ToolData.shape(stack) == BrushShape.SELECTION || ToolData.radius(stack) > FINE_RADIUS
                ? MAX_AREA_CHANGES : MAX_CHANGES;
    }

    public static int apply(UseOnContext context, TerraformMode mode, int radius) {
        if (!(context.getLevel() instanceof ServerLevel level) || !(context.getPlayer() instanceof ServerPlayer player)) {
            return 0;
        }

        ItemStack stack = context.getItemInHand();
        BlockPos clicked = context.getClickedPos();
        BlockState target = level.getBlockState(clicked);
        Brush brush = Brush.of(stack, player, target);
        BrushShape shape = ToolData.shape(stack);

        Selection selection = null;
        if (shape == BrushShape.SELECTION) {
            selection = Selection.of(stack, level);
            if (selection == null) {
                return 0;
            }
        } else if (mode.needsSelection()) {
            return 0;
        }

        boolean large = selection != null || radius > FINE_RADIUS;
        // Trees are normally left out of the ground shape; clicking one directly means the player wants to edit it.
        Edit edit = new Edit(level, player, large ? MAX_AREA_CHANGES : MAX_CHANGES, isTree(target));
        Footprint footprint = selection != null
                ? selection.footprint()
                : Footprint.brush(clicked, radius, shape != BrushShape.CUBE);
        BlockPos volumeCenter = clicked.relative(context.getClickedFace());
        int reach = selection != null ? AREA_REACH : radius;
        int scan = selection != null ? AREA_REACH : radius + 8;

        switch (mode) {
            case FLATTEN -> flatten(edit, footprint, clicked.getY(), reach, brush);
            case FILL -> fill(edit, selection, volumeCenter, radius, shape, brush);
            case SMOOTH -> smooth(edit, footprint, clicked.getY(), selection != null ? AREA_REACH : radius + 4, brush);
            case CLEAR -> clear(edit, selection, volumeCenter, radius, shape);
            case RAISE -> raise(edit, footprint, clicked.getY(), scan, brush);
            case LOWER -> lower(edit, footprint, clicked.getY(), scan);
            case PAINT -> paint(edit, footprint, clicked.getY(), scan, brush);
            case REPLACE -> replace(edit, selection, clicked, radius, shape, target, brush);
            case HILL -> sculpt(edit, footprint, clicked.getY(), scan, brush, true);
            case VALLEY -> sculpt(edit, footprint, clicked.getY(), scan, brush, false);
            case ROUGHEN -> roughen(edit, footprint, clicked.getY(), scan, brush);
            case GRADE -> grade(edit, selection, brush);
            case WALLS -> walls(edit, selection, brush);
            case NATURALIZE -> naturalize(edit, footprint, clicked.getY(), scan, target);
            case SCATTER -> scatter(edit, footprint, clicked.getY(), scan, brush);
            case DRAIN -> drain(edit, selection, volumeCenter, radius, shape);
        }

        int edited = edit.changes.size();
        if (edited > 0) {
            settle(level, edit.changes, !large, true, false);
            UndoManager.remember(player, level, edit.changes);
        }
        return edited;
    }

    private static void flatten(Edit edit, Footprint footprint, int targetY, int reach, Brush brush) {
        footprint.forEach((x, z, t) -> levelColumn(edit, x, z, targetY, reach, reach, brush));
    }

    /** Clears everything above {@code targetY}, then fills downward until solid ground is reached. */
    private static void levelColumn(Edit edit, int x, int z, int targetY, int up, int down, Brush brush) {
        for (int y = targetY + up; y > targetY && edit.room(); y--) {
            edit.set(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), true, false);
        }
        for (int y = targetY; y >= targetY - down && edit.room(); y--) {
            BlockPos pos = new BlockPos(x, y, z);
            BlockState state = edit.level.getBlockState(pos);
            if (!isOpen(state)) {
                if (y == targetY && !brush.contains(state.getBlock())) {
                    edit.set(pos, brush.at(pos), false, true);
                }
                break;
            }
            edit.set(pos, y == targetY ? brush.at(pos) : brush.below(pos), false, false);
        }
    }

    private static void fill(Edit edit, Selection selection, BlockPos center, int radius, BrushShape shape,
                             Brush brush) {
        forEachVolume(selection, center, radius, shape, pos -> {
            if (edit.room()) {
                edit.set(pos, brush.at(pos), false, false);
            }
        });
    }

    private static void clear(Edit edit, Selection selection, BlockPos center, int radius, BrushShape shape) {
        forEachVolume(selection, center, radius, shape, pos -> {
            if (edit.room()) {
                edit.set(pos, Blocks.AIR.defaultBlockState(), true, false);
            }
        });
    }

    private static void smooth(Edit edit, Footprint footprint, int referenceY, int scan, Brush brush) {
        Map<Long, Integer> heights = new HashMap<>();
        for (int x = footprint.minX() - 1; x <= footprint.maxX() + 1; x++) {
            for (int z = footprint.minZ() - 1; z <= footprint.maxZ() + 1; z++) {
                int height = surface(edit.level, x, z, referenceY, scan, edit.trees);
                heights.put(BlockPos.asLong(x, 0, z), height);
            }
        }

        footprint.forEach((x, z, t) -> {
            int current = heights.get(BlockPos.asLong(x, 0, z));
            if (current == NO_SURFACE || !edit.room()) {
                return;
            }
            int sum = 0;
            int count = 0;
            for (int nx = -1; nx <= 1; nx++) {
                for (int nz = -1; nz <= 1; nz++) {
                    int neighbour = heights.get(BlockPos.asLong(x + nx, 0, z + nz));
                    sum += neighbour == NO_SURFACE ? current : neighbour;
                    count++;
                }
            }
            int target = TerrainMath.smoothTarget(current, sum, count);
            if (target > current) {
                raiseColumn(edit, x, z, current, target - current, brush);
            } else if (target < current) {
                lowerColumn(edit, x, z, current, current - target);
            }
        });
    }

    private static void raise(Edit edit, Footprint footprint, int referenceY, int scan, Brush brush) {
        footprint.forEach((x, z, t) -> {
            int top = surface(edit.level, x, z, referenceY, scan, edit.trees);
            if (top != NO_SURFACE && edit.room()) {
                raiseColumn(edit, x, z, top, 1, brush);
            }
        });
    }

    private static void lower(Edit edit, Footprint footprint, int referenceY, int scan) {
        footprint.forEach((x, z, t) -> {
            int top = surface(edit.level, x, z, referenceY, scan, edit.trees);
            if (top != NO_SURFACE && edit.room()) {
                lowerColumn(edit, x, z, top, 1);
            }
        });
    }

    /**
     * Adds {@code amount} blocks on top of a column. With no material chosen the ground keeps its own look: the
     * surface block moves up. Buried grass always turns to dirt here, because the game would do it later on its own,
     * out of reach of undo.
     */
    private static void raiseColumn(Edit edit, int x, int z, int top, int amount, Brush brush) {
        BlockPos surfacePos = new BlockPos(x, top, z);
        if (!isOpen(edit.level.getBlockState(surfacePos.above()))) {
            return;
        }
        BlockState cover = edit.level.getBlockState(surfacePos);
        boolean natural = brush.natural() && cover.isCollisionShapeFullBlock(edit.level, surfacePos)
                && !cover.hasBlockEntity();
        if (natural && cover.hasProperty(BlockStateProperties.SNOWY)) {
            cover = cover.setValue(BlockStateProperties.SNOWY, false);
        }
        BlockState buried = Brush.buried(cover);
        if (buried != cover) {
            edit.set(surfacePos, buried, false, true);
        }
        for (int y = top + 1; y <= top + amount && edit.room(); y++) {
            BlockPos pos = new BlockPos(x, y, z);
            BlockState state = !natural ? brush.at(pos) : y == top + amount ? cover : buried;
            edit.set(pos, state, false, false);
        }
    }

    /** Digs {@code amount} blocks off a column, taking plants with it and carrying a grass surface down. */
    private static void lowerColumn(Edit edit, int x, int z, int top, int amount) {
        BlockPos surfacePos = new BlockPos(x, top, z);
        if (edit.level.getBlockState(surfacePos.above()).is(BlockTags.LOGS) && !edit.trees) {
            return;
        }
        BlockState cover = edit.level.getBlockState(surfacePos);
        for (int y = top + 2; y > top; y--) {
            BlockPos above = new BlockPos(x, y, z);
            BlockState plant = edit.level.getBlockState(above);
            if (plant.getBlock() instanceof BushBlock || plant.is(Blocks.SNOW)) {
                edit.set(above, Blocks.AIR.defaultBlockState(), true, false);
            }
        }
        for (int y = top; y > top - amount && edit.room(); y--) {
            edit.set(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), true, false);
        }
        BlockPos exposed = new BlockPos(x, top - amount, z);
        if (Brush.buried(cover) != cover && edit.level.getBlockState(exposed).is(Blocks.DIRT)
                && edit.level.getBlockState(exposed.above()).isAir()) {
            edit.set(exposed, cover.getBlock().defaultBlockState(), false, true);
        }
    }

    private static void paint(Edit edit, Footprint footprint, int referenceY, int scan, Brush brush) {
        footprint.forEach((x, z, t) -> {
            int top = surface(edit.level, x, z, referenceY, scan, edit.trees);
            if (top != NO_SURFACE && edit.room()) {
                BlockPos pos = new BlockPos(x, top, z);
                edit.set(pos, brush.at(pos), false, true);
            }
        });
    }

    /** Turns bare or painted terrain into grass over three blocks of dirt over stone. Built blocks are left alone. */
    private static void naturalize(Edit edit, Footprint footprint, int referenceY, int scan, BlockState target) {
        footprint.forEach((x, z, t) -> {
            int top = surface(edit.level, x, z, referenceY, scan, false);
            if (top == NO_SURFACE) {
                return;
            }
            boolean underwater = !edit.level.getFluidState(new BlockPos(x, top + 1, z)).isEmpty();
            for (int depth = 0; depth < NATURAL_DEPTH && edit.room(); depth++) {
                BlockPos pos = new BlockPos(x, top - depth, z);
                BlockState old = edit.level.getBlockState(pos);
                if (!isNaturalGround(old) && !old.is(target.getBlock())) {
                    return;
                }
                BlockState layer = depth == 0 && !underwater ? Blocks.GRASS_BLOCK.defaultBlockState()
                        : depth <= 3 ? Blocks.DIRT.defaultBlockState() : Blocks.STONE.defaultBlockState();
                if (!old.is(layer.getBlock())) {
                    edit.set(pos, layer, false, true);
                }
            }
        });
    }

    private static boolean isNaturalGround(BlockState state) {
        return state.is(BlockTags.DIRT) || state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(BlockTags.SAND)
                || state.is(BlockTags.TERRACOTTA) || state.is(Blocks.GRAVEL) || state.is(Blocks.CLAY)
                || state.is(Blocks.SANDSTONE) || state.is(Blocks.RED_SANDSTONE) || state.is(Blocks.SNOW_BLOCK)
                || state.is(Blocks.CALCITE) || state.is(Blocks.DIRT_PATH);
    }

    /** Sprinkles the brush material, or wild grass and flowers, over about one open column in eight. */
    private static void scatter(Edit edit, Footprint footprint, int referenceY, int scan, Brush brush) {
        long salt = edit.level.getGameTime() * 31 + edit.level.random.nextInt();
        footprint.forEach((x, z, t) -> {
            if (!edit.room() || TerrainMath.scatterRoll(x, z, salt) >= SCATTER_CHANCE) {
                return;
            }
            int top = surface(edit.level, x, z, referenceY, scan, edit.trees);
            if (top == NO_SURFACE) {
                return;
            }
            BlockPos pos = new BlockPos(x, top + 1, z);
            BlockState state = brush.natural() ? Brush.wildPlant(pos, salt) : brush.at(pos);
            if (!edit.level.getBlockState(pos).isAir() || !state.canSurvive(edit.level, pos)) {
                return;
            }
            if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
                if (!edit.level.getBlockState(pos.above()).isAir()) {
                    return;
                }
                edit.set(pos, state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER), false, false);
                edit.set(pos.above(), state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), false, false);
                return;
            }
            edit.set(pos, state, false, false);
        });
    }

    /** Removes water, lava and water plants, and dries waterlogged blocks. */
    private static void drain(Edit edit, Selection selection, BlockPos center, int radius, BrushShape shape) {
        forEachVolume(selection, center, radius, shape, pos -> {
            if (!edit.room()) {
                return;
            }
            BlockState old = edit.level.getBlockState(pos);
            if (old.getFluidState().isEmpty()) {
                return;
            }
            if (old.hasProperty(BlockStateProperties.WATERLOGGED)) {
                edit.set(pos, old.setValue(BlockStateProperties.WATERLOGGED, false), false, true);
            } else if (old.canBeReplaced() || old.getBlock() instanceof LiquidBlockContainer) {
                edit.set(pos, Blocks.AIR.defaultBlockState(), true, false);
            }
        });
    }

    private static void replace(Edit edit, Selection selection, BlockPos center, int radius, BrushShape shape,
                                BlockState target, Brush brush) {
        if (brush.isOnly(target.getBlock())) {
            return;
        }
        forEachVolume(selection, center, radius, shape, pos -> {
            if (edit.room() && edit.level.getBlockState(pos).is(target.getBlock())) {
                edit.set(pos, brush.at(pos), false, true);
            }
        });
    }

    /** Hill and Valley: move each column by a height that eases from full strength at the centre to zero at the rim. */
    private static void sculpt(Edit edit, Footprint footprint, int referenceY, int scan, Brush brush,
                               boolean upward) {
        int strength = TerrainMath.sculptStrength(footprint.halfWidth());
        footprint.forEach((x, z, t) -> {
            int amount = TerrainMath.falloffHeight(t, strength);
            if (amount <= 0 || !edit.room()) {
                return;
            }
            int top = surface(edit.level, x, z, referenceY, scan, edit.trees);
            if (top == NO_SURFACE) {
                return;
            }
            if (upward) {
                raiseColumn(edit, x, z, top, amount, brush);
            } else {
                lowerColumn(edit, x, z, top, amount);
            }
        });
    }

    /** Adds natural one-block variation so large flat or graded areas stop looking machine-made. */
    private static void roughen(Edit edit, Footprint footprint, int referenceY, int scan, Brush brush) {
        long salt = edit.level.getGameTime();
        footprint.forEach((x, z, t) -> {
            int offset = TerrainMath.roughenOffset(x, z, salt);
            if (offset == 0 || !edit.room()) {
                return;
            }
            int top = surface(edit.level, x, z, referenceY, scan, edit.trees);
            if (top == NO_SURFACE) {
                return;
            }
            if (offset > 0) {
                raiseColumn(edit, x, z, top, 1, brush);
            } else {
                lowerColumn(edit, x, z, top, 1);
            }
        });
    }

    /** Builds an even slope from the first selection corner's height to the second corner's height. */
    private static void grade(Edit edit, Selection selection, Brush brush) {
        if (selection == null) {
            return;
        }
        BlockPos one = selection.one();
        BlockPos two = selection.two();
        boolean alongX = Math.abs(two.getX() - one.getX()) >= Math.abs(two.getZ() - one.getZ());
        selection.footprint().forEach((x, z, t) -> {
            int targetY = alongX
                    ? TerrainMath.gradeHeight(one.getY(), two.getY(), one.getX(), two.getX(), x)
                    : TerrainMath.gradeHeight(one.getY(), two.getY(), one.getZ(), two.getZ(), z);
            levelColumn(edit, x, z, targetY, AREA_REACH, AREA_REACH, brush);
        });
    }

    /** Places the four outer walls of the selection box, leaving the inside untouched. */
    private static void walls(Edit edit, Selection selection, Brush brush) {
        if (selection == null) {
            return;
        }
        for (int y = selection.minY(); y <= selection.maxY() && edit.room(); y++) {
            for (int x = selection.minX(); x <= selection.maxX() && edit.room(); x++) {
                for (int z = selection.minZ(); z <= selection.maxZ() && edit.room(); z++) {
                    if (x == selection.minX() || x == selection.maxX()
                            || z == selection.minZ() || z == selection.maxZ()) {
                        BlockPos pos = new BlockPos(x, y, z);
                        edit.set(pos, brush.at(pos), false, false);
                    }
                }
            }
        }
    }

    /**
     * Nearest exposed ground block to {@code centerY} in this column, or {@link #NO_SURFACE}. Plants never count as
     * ground, and trees only do when {@code trees} is set, so sculpting works underneath a forest.
     */
    static int surface(LevelReader level, int x, int z, int centerY, int scan, boolean trees) {
        if (!level.hasChunk(x >> 4, z >> 4)) {
            return NO_SURFACE;
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int distance = 0; distance <= scan; distance++) {
            if (isSurface(level, pos, x, centerY + distance, z, trees)) {
                return centerY + distance;
            }
            if (distance > 0 && isSurface(level, pos, x, centerY - distance, z, trees)) {
                return centerY - distance;
            }
        }
        return NO_SURFACE;
    }

    private static boolean isSurface(LevelReader level, BlockPos.MutableBlockPos pos, int x, int y, int z, boolean trees) {
        return isGround(level.getBlockState(pos.set(x, y, z)), trees)
                && !isGround(level.getBlockState(pos.set(x, y + 1, z)), trees);
    }

    private static boolean isGround(BlockState state, boolean trees) {
        return !isOpen(state) && !state.is(Blocks.BARRIER) && state.blocksMotion() && (trees || !isTree(state));
    }

    static boolean isTree(BlockState state) {
        return state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES);
    }

    /** Space a brush may build into: air, fluids, and wild plants. */
    private static boolean isOpen(BlockState state) {
        return state.isAir() || state.canBeReplaced() || state.getBlock() instanceof BushBlock;
    }

    static boolean setCopiedBlock(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState replacement,
                                  List<UndoManager.Change> changes, boolean force, @Nullable Item refund, int refundCount) {
        if (changes.size() >= MAX_AREA_CHANGES || !level.getWorldBorder().isWithinBounds(pos) || !level.mayInteract(player, pos)) {
            return false;
        }
        BlockState old = level.getBlockState(pos);
        if (!force && old.equals(replacement) || old.getDestroySpeed(level, pos) < 0) {
            return false;
        }
        BlockEntity oldBlockEntity = level.getBlockEntity(pos);
        CompoundTag oldBlockEntityData = oldBlockEntity == null
                ? null : oldBlockEntity.saveWithFullMetadata(level.registryAccess());
        boolean clearing = replacement.isAir();
        boolean removesSolid = !old.isAir() && (clearing || !old.canBeReplaced());
        if (removesSolid && CommonHooks.fireBlockBreak(
                level, player.gameMode.getGameModeForPlayer(), player, pos, old).isCanceled()) {
            return false;
        }
        BlockSnapshot snapshot = BlockSnapshot.create(level.dimension(), level, pos, 3);
        Clearable.tryClear(oldBlockEntity);
        boolean changedState = level.setBlock(pos, replacement, EDIT_FLAGS);
        if (!changedState && !force) {
            return false;
        }
        if (!clearing && EventHooks.onBlockPlace(player, snapshot, Direction.UP)) {
            snapshot.restore(3);
            return false;
        }
        changes.add(new UndoManager.Change(pos.immutable(), old, oldBlockEntityData, replacement, refund, refundCount));
        return true;
    }

    /**
     * Lets the world react once an edit is complete. Edits are written without neighbour reactions so nothing pops
     * off halfway through; afterwards fences reconnect, water flows and unsupported plants go. Anything outside the
     * edit that reacts is added to {@code changes}, so undo brings it back too.
     *
     * @param drops whether blocks that lose their support drop as items, as they should in survival
     */
    static void settle(ServerLevel level, List<UndoManager.Change> changes, boolean notifyNeighbours, boolean insideToo,
                       boolean drops) {
        LongOpenHashSet edited = new LongOpenHashSet(changes.size());
        for (UndoManager.Change change : changes) {
            edited.add(change.pos().asLong());
        }
        BlockPos.MutableBlockPos next = new BlockPos.MutableBlockPos();
        int count = changes.size();
        for (int i = 0; i < count; i++) {
            BlockPos pos = changes.get(i).pos();
            BlockState state = level.getBlockState(pos);
            for (Direction direction : Direction.values()) {
                next.setWithOffset(pos, direction);
                if (!level.isLoaded(next)) {
                    continue;
                }
                BlockState before = level.getBlockState(next);
                boolean inside = edited.contains(next.asLong());
                if (before.isAir() || inside && !insideToo) {
                    continue;
                }
                level.neighborShapeChanged(direction.getOpposite(), state, next, pos,
                        drops ? Block.UPDATE_CLIENTS : Block.UPDATE_CLIENTS | Block.UPDATE_SUPPRESS_DROPS, 512);
                if (!inside && !before.hasBlockEntity() && level.getBlockState(next) != before) {
                    edited.add(next.asLong());
                    changes.add(new UndoManager.Change(next.immutable(), before));
                }
            }
        }
        if (notifyNeighbours) {
            for (int i = 0; i < count; i++) {
                level.blockUpdated(changes.get(i).pos(), changes.get(i).oldState().getBlock());
            }
        }
    }

    private static void forEachVolume(Selection selection, BlockPos center, int radius, BrushShape shape,
                                      Consumer<BlockPos> consumer) {
        if (selection == null) {
            forEachShape(center, radius, shape, consumer);
            return;
        }
        for (int y = selection.minY(); y <= selection.maxY(); y++) {
            for (int x = selection.minX(); x <= selection.maxX(); x++) {
                for (int z = selection.minZ(); z <= selection.maxZ(); z++) {
                    consumer.accept(new BlockPos(x, y, z));
                }
            }
        }
    }

    private static void forEachShape(BlockPos center, int radius, BrushShape shape, Consumer<BlockPos> consumer) {
        int radiusSquared = radius * radius;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    boolean inside = switch (shape) {
                        case SPHERE -> dx * dx + dy * dy + dz * dz <= radiusSquared;
                        case CUBE, SELECTION -> true;
                        case CYLINDER -> dx * dx + dz * dz <= radiusSquared;
                    };
                    if (inside) {
                        consumer.accept(center.offset(dx, dy, dz));
                    }
                }
            }
        }
    }

    @FunctionalInterface
    private interface ColumnConsumer {
        /** @param t normalised distance from the footprint centre: 0 at the centre, 1 at the rim */
        void accept(int x, int z, double t);
    }

    /** The set of columns a surface operation covers: a disc, a square brush, or a selection rectangle. */
    private record Footprint(int minX, int minZ, int maxX, int maxZ, boolean round) {
        static Footprint brush(BlockPos center, int radius, boolean round) {
            return new Footprint(center.getX() - radius, center.getZ() - radius,
                    center.getX() + radius, center.getZ() + radius, round);
        }

        int halfWidth() {
            return Math.max(1, Math.min(maxX - minX, maxZ - minZ) / 2);
        }

        void forEach(ColumnConsumer consumer) {
            double centerX = (minX + maxX) / 2.0;
            double centerZ = (minZ + maxZ) / 2.0;
            double halfX = (maxX - minX) / 2.0;
            double halfZ = (maxZ - minZ) / 2.0;
            double radiusSquared = halfX * halfX;
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    double dx = x - centerX;
                    double dz = z - centerZ;
                    double t;
                    if (round) {
                        double distanceSquared = dx * dx + dz * dz;
                        if (distanceSquared > radiusSquared) {
                            continue;
                        }
                        t = Math.sqrt(distanceSquared) / (halfX + 0.5);
                    } else {
                        t = Math.max(Math.abs(dx) / (halfX + 0.5), Math.abs(dz) / (halfZ + 0.5));
                    }
                    consumer.accept(x, z, t);
                }
            }
        }
    }

    /** A completed two-corner selection, including any extra height added with the radius keys. */
    private record Selection(BlockPos one, BlockPos two, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        static Selection of(ItemStack stack, ServerLevel level) {
            Optional<BlockPos> first = ToolData.areaOne(stack);
            Optional<BlockPos> second = ToolData.areaTwo(stack);
            if (first.isEmpty() || second.isEmpty()
                    || !ToolData.areaDimension(stack).equals(level.dimension().location().toString())) {
                return null;
            }
            BlockPos one = first.get();
            BlockPos two = second.get();
            return new Selection(one, two,
                    Math.min(one.getX(), two.getX()), Math.min(one.getY(), two.getY()), Math.min(one.getZ(), two.getZ()),
                    Math.max(one.getX(), two.getX()),
                    Math.max(one.getY(), two.getY()) + ToolData.areaExtraHeight(stack),
                    Math.max(one.getZ(), two.getZ()));
        }

        Footprint footprint() {
            return new Footprint(minX, minZ, maxX, maxZ, false);
        }
    }

    /** One in-progress operation: where it runs, who runs it, what it has changed and how much it may change. */
    private static final class Edit {
        private final ServerLevel level;
        private final ServerPlayer player;
        private final List<UndoManager.Change> changes = new ArrayList<>();
        private final int limit;
        private final boolean trees;

        private Edit(ServerLevel level, ServerPlayer player, int limit, boolean trees) {
            this.level = level;
            this.player = player;
            this.limit = limit;
            this.trees = trees;
        }

        private boolean room() {
            return changes.size() < limit;
        }

        private void set(BlockPos pos, BlockState replacement, boolean clearing, boolean replaceSolid) {
            if (!room() || !level.isLoaded(pos) || !level.getWorldBorder().isWithinBounds(pos) || !level.mayInteract(player, pos)
                    || level.getBlockEntity(pos) != null) {
                return;
            }
            BlockState old = level.getBlockState(pos);
            if (old.equals(replacement) || old.getDestroySpeed(level, pos) < 0) {
                return;
            }
            if (clearing) {
                if (old.isAir()) {
                    return;
                }
            } else if (!replaceSolid && !isOpen(old)) {
                return;
            }

            boolean removesSolid = clearing || !old.isAir() && !old.canBeReplaced();
            if (removesSolid && CommonHooks.fireBlockBreak(
                    level, player.gameMode.getGameModeForPlayer(), player, pos, old).isCanceled()) {
                return;
            }

            BlockSnapshot snapshot = BlockSnapshot.create(level.dimension(), level, pos, 3);
            if (!level.setBlock(pos, replacement, EDIT_FLAGS)) {
                return;
            }
            if (!clearing && EventHooks.onBlockPlace(player, snapshot, Direction.UP)) {
                snapshot.restore(3);
                return;
            }
            changes.add(new UndoManager.Change(pos.immutable(), old));
        }
    }
}
