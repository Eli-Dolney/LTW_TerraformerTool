package com.github.elidolney.ltwterraformer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

public final class ToolData {
    private static final String MODE = "TerraformMode";
    private static final String RADIUS = "BrushRadius";
    private static final String SHAPE = "BrushShape";
    private static final String RESTRICTION = "WandRestriction";
    private static final String EDITOR_MODE = "StructureEditorMode";
    private static final String CORNER_ONE = "StructureCornerOne";
    private static final String CORNER_TWO = "StructureCornerTwo";
    private static final String FOOTPRINT_CORNER = "StructureFootprintCorner";
    private static final String SELECTION_DIMENSION = "StructureSelectionDimension";
    private static final String ACTIVE_STRUCTURE = "ActiveStructure";
    private static final String ACTIVE_SIZE_X = "ActiveStructureSizeX";
    private static final String ACTIVE_SIZE_Y = "ActiveStructureSizeY";
    private static final String ACTIVE_SIZE_Z = "ActiveStructureSizeZ";
    private static final String STRUCTURE_NAMES = "StructureNames";
    private static final String ACTIVE_MATERIALS = "ActiveStructureMaterials";
    private static final String ACTIVE_BLOCK_COUNT = "ActiveStructureBlocks";
    private static final String PASTE_ROTATION = "PasteRotation";
    private static final String PASTE_SKIP_AIR = "PasteSkipAir";
    private static final String AREA_ONE = "AreaCornerOne";
    private static final String AREA_TWO = "AreaCornerTwo";
    private static final String AREA_DIMENSION = "AreaDimension";
    private static final String AREA_EXTRA_HEIGHT = "AreaExtraHeight";
    private static final String WAND_CORNER = "WandBoxCorner";
    private static final String WAND_DIMENSION = "WandBoxDimension";
    private static final String WAND_EXTRA_HEIGHT = "WandBoxExtraHeight";

    private static final String PALETTE = "BrushPalette";
    private static final String WAND_LIMIT = "WandLimit";
    private static final String PASTE_MIRROR = "PasteMirror";
    private static final String PASTE_OFFSET_Y = "PasteOffsetY";
    private static final String PASTE_PIN = "PastePin";
    private static final String PASTE_PIN_DIMENSION = "PastePinDimension";
    private static final String PASTE_PARTIAL = "PastePartial";
    private static final String ACTIVE_REVISION = "ActiveStructureRevision";

    /** Blocks a mixed brush can hold; repeating one makes it more common. */
    public static final int MAX_PALETTE = 16;
    public static final int MAX_PASTE_OFFSET = 64;
    private static final int[] WAND_LIMITS = {1, 2, 3, 5, 9, 16, 25, 32, 49, 64, 81, 128, 256};
    public static final int MAX_AREA_EXTRA_HEIGHT = 255;
    public static final int MAX_WAND_EXTRA_HEIGHT = 63;

    private ToolData() {
    }

    public static TerraformMode mode(ItemStack stack) {
        return TerraformMode.fromId(tag(stack).getString(MODE));
    }

    public static void setMode(ItemStack stack, TerraformMode mode) {
        CompoundTag tag = tag(stack);
        tag.putString(MODE, mode.id());
        write(stack, tag);
    }

    public static int radius(ItemStack stack) {
        int value = tag(stack).getInt(RADIUS);
        return value == 0 ? 3 : Math.clamp(value, 1, TerrainOperations.MAX_RADIUS);
    }

    public static void setRadius(ItemStack stack, int radius) {
        CompoundTag tag = tag(stack);
        tag.putInt(RADIUS, Math.clamp(radius, 1, TerrainOperations.MAX_RADIUS));
        write(stack, tag);
    }

    public static BrushShape shape(ItemStack stack) {
        return BrushShape.fromId(tag(stack).getString(SHAPE));
    }

    public static void setShape(ItemStack stack, BrushShape shape) {
        CompoundTag tag = tag(stack);
        tag.putString(SHAPE, shape.id());
        write(stack, tag);
    }

    /** Block states of the mixed brush; repeats count as extra weight. Empty when no mix was picked. */
    public static List<BlockState> palette(ItemStack stack) {
        ListTag list = tag(stack).getList(PALETTE, Tag.TAG_COMPOUND);
        List<BlockState> states = new ArrayList<>(list.size());
        for (int i = 0; i < Math.min(list.size(), MAX_PALETTE); i++) {
            BlockState state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), list.getCompound(i));
            if (!state.isAir()) {
                states.add(state);
            }
        }
        return states;
    }

    public static void setPalette(ItemStack stack, List<BlockState> states) {
        CompoundTag tag = tag(stack);
        ListTag list = new ListTag();
        for (BlockState state : states.subList(0, Math.min(states.size(), MAX_PALETTE))) {
            list.add(NbtUtils.writeBlockState(state));
        }
        if (list.isEmpty()) {
            tag.remove(PALETTE);
        } else {
            tag.put(PALETTE, list);
        }
        write(stack, tag);
    }

    /** Most blocks one click of a wand pattern may place, within what that pattern allows. */
    public static int wandLimit(ItemStack stack) {
        WandRestriction restriction = restriction(stack);
        int chosen = tag(stack).getCompound(WAND_LIMIT).getInt(restriction.id());
        return chosen <= 0 ? restriction.defaultLimit() : Math.min(chosen, restriction.maxLimit());
    }

    /** Steps the current pattern's limit through a list of useful sizes. */
    public static int stepWandLimit(ItemStack stack, int direction) {
        WandRestriction restriction = restriction(stack);
        int current = wandLimit(stack);
        int next = current;
        for (int size : WAND_LIMITS) {
            if (direction > 0 && size > current) {
                next = size;
                break;
            }
            if (direction < 0 && size < current) {
                next = size;
            }
        }
        next = Math.min(next, restriction.maxLimit());
        CompoundTag tag = tag(stack);
        CompoundTag limits = tag.getCompound(WAND_LIMIT);
        limits.putInt(restriction.id(), next);
        tag.put(WAND_LIMIT, limits);
        write(stack, tag);
        return next;
    }

    public static WandRestriction restriction(ItemStack stack) {
        return WandRestriction.fromId(tag(stack).getString(RESTRICTION));
    }

    public static void setRestriction(ItemStack stack, WandRestriction restriction) {
        CompoundTag tag = tag(stack);
        tag.putString(RESTRICTION, restriction.id());
        tag.remove(WAND_CORNER);
        tag.remove(WAND_DIMENSION);
        write(stack, tag);
    }

    public static Optional<BlockPos> areaOne(ItemStack stack) {
        return position(stack, AREA_ONE);
    }

    public static Optional<BlockPos> areaTwo(ItemStack stack) {
        return position(stack, AREA_TWO);
    }

    public static String areaDimension(ItemStack stack) {
        return tag(stack).getString(AREA_DIMENSION);
    }

    public static void setAreaOne(ItemStack stack, BlockPos pos, String dimension) {
        CompoundTag tag = tag(stack);
        tag.putLong(AREA_ONE, pos.asLong());
        tag.remove(AREA_TWO);
        tag.remove(AREA_EXTRA_HEIGHT);
        tag.putString(AREA_DIMENSION, dimension);
        write(stack, tag);
    }

    public static void setAreaTwo(ItemStack stack, BlockPos pos) {
        CompoundTag tag = tag(stack);
        tag.putLong(AREA_TWO, pos.asLong());
        write(stack, tag);
    }

    public static int areaExtraHeight(ItemStack stack) {
        return Math.clamp(tag(stack).getInt(AREA_EXTRA_HEIGHT), 0, MAX_AREA_EXTRA_HEIGHT);
    }

    public static void setAreaExtraHeight(ItemStack stack, int extraHeight) {
        CompoundTag tag = tag(stack);
        tag.putInt(AREA_EXTRA_HEIGHT, Math.clamp(extraHeight, 0, MAX_AREA_EXTRA_HEIGHT));
        write(stack, tag);
    }

    public static void clearArea(ItemStack stack) {
        CompoundTag tag = tag(stack);
        tag.remove(AREA_ONE);
        tag.remove(AREA_TWO);
        tag.remove(AREA_DIMENSION);
        tag.remove(AREA_EXTRA_HEIGHT);
        write(stack, tag);
    }

    public static Optional<BlockPos> wandCorner(ItemStack stack) {
        return position(stack, WAND_CORNER);
    }

    public static String wandCornerDimension(ItemStack stack) {
        return tag(stack).getString(WAND_DIMENSION);
    }

    public static void setWandCorner(ItemStack stack, BlockPos pos, String dimension) {
        CompoundTag tag = tag(stack);
        tag.putLong(WAND_CORNER, pos.asLong());
        tag.putString(WAND_DIMENSION, dimension);
        write(stack, tag);
    }

    public static void clearWandCorner(ItemStack stack) {
        CompoundTag tag = tag(stack);
        tag.remove(WAND_CORNER);
        tag.remove(WAND_DIMENSION);
        write(stack, tag);
    }

    public static int wandExtraHeight(ItemStack stack) {
        return Math.clamp(tag(stack).getInt(WAND_EXTRA_HEIGHT), 0, MAX_WAND_EXTRA_HEIGHT);
    }

    public static void setWandExtraHeight(ItemStack stack, int extraHeight) {
        CompoundTag tag = tag(stack);
        tag.putInt(WAND_EXTRA_HEIGHT, Math.clamp(extraHeight, 0, MAX_WAND_EXTRA_HEIGHT));
        write(stack, tag);
    }

    private static Optional<BlockPos> position(ItemStack stack, String key) {
        CompoundTag tag = tag(stack);
        return tag.contains(key, Tag.TAG_LONG) ? Optional.of(BlockPos.of(tag.getLong(key))) : Optional.empty();
    }

    public static StructureEditorMode editorMode(ItemStack stack) {
        return StructureEditorMode.fromId(tag(stack).getString(EDITOR_MODE));
    }

    public static void setEditorMode(ItemStack stack, StructureEditorMode mode) {
        CompoundTag tag = tag(stack);
        tag.putString(EDITOR_MODE, mode.id());
        write(stack, tag);
    }

    public static Optional<BlockPos> cornerOne(ItemStack stack) {
        CompoundTag tag = tag(stack);
        return tag.contains(CORNER_ONE, Tag.TAG_LONG) ? Optional.of(BlockPos.of(tag.getLong(CORNER_ONE))) : Optional.empty();
    }

    public static Optional<BlockPos> cornerTwo(ItemStack stack) {
        CompoundTag tag = tag(stack);
        return tag.contains(CORNER_TWO, Tag.TAG_LONG) ? Optional.of(BlockPos.of(tag.getLong(CORNER_TWO))) : Optional.empty();
    }

    public static Optional<BlockPos> footprintCorner(ItemStack stack) {
        CompoundTag tag = tag(stack);
        return tag.contains(FOOTPRINT_CORNER, Tag.TAG_LONG)
                ? Optional.of(BlockPos.of(tag.getLong(FOOTPRINT_CORNER))) : Optional.empty();
    }

    public static void setCornerOne(ItemStack stack, BlockPos pos, String dimension) {
        CompoundTag tag = tag(stack);
        tag.putLong(CORNER_ONE, pos.asLong());
        tag.remove(CORNER_TWO);
        tag.remove(FOOTPRINT_CORNER);
        tag.putString(SELECTION_DIMENSION, dimension);
        write(stack, tag);
    }

    public static void setFootprintCorner(ItemStack stack, BlockPos pos) {
        CompoundTag tag = tag(stack);
        tag.putLong(FOOTPRINT_CORNER, pos.asLong());
        tag.remove(CORNER_TWO);
        write(stack, tag);
    }

    public static boolean finishThreePointSelection(ItemStack stack, int heightY) {
        Optional<BlockPos> first = cornerOne(stack);
        Optional<BlockPos> footprint = footprintCorner(stack);
        if (first.isEmpty() || footprint.isEmpty()) {
            return false;
        }
        BlockPos one = first.get();
        BlockPos two = footprint.get();
        int floorY = Math.min(heightY, Math.min(one.getY(), two.getY()));
        int ceilingY = Math.max(heightY, Math.max(one.getY(), two.getY()));
        CompoundTag tag = tag(stack);
        tag.putLong(CORNER_ONE, new BlockPos(one.getX(), floorY, one.getZ()).asLong());
        tag.putLong(CORNER_TWO, new BlockPos(two.getX(), ceilingY, two.getZ()).asLong());
        tag.remove(FOOTPRINT_CORNER);
        write(stack, tag);
        return true;
    }

    public static void setCornerTwo(ItemStack stack, BlockPos pos) {
        CompoundTag tag = tag(stack);
        tag.putLong(CORNER_TWO, pos.asLong());
        tag.remove(FOOTPRINT_CORNER);
        write(stack, tag);
    }

    public static OptionalInt adjustSelectionCeiling(ItemStack stack, int amount) {
        Optional<BlockPos> first = cornerOne(stack);
        Optional<BlockPos> second = cornerTwo(stack);
        if (first.isEmpty() || second.isEmpty()) {
            return OptionalInt.empty();
        }
        BlockPos one = first.get();
        BlockPos two = second.get();
        int floorY = Math.min(one.getY(), two.getY());
        boolean adjustFirst = one.getY() > two.getY();
        BlockPos ceiling = adjustFirst ? one : two;
        int nextY = Math.max(floorY, ceiling.getY() + amount);
        CompoundTag tag = tag(stack);
        if (adjustFirst) {
            tag.putLong(CORNER_ONE, new BlockPos(one.getX(), nextY, one.getZ()).asLong());
        } else {
            tag.putLong(CORNER_TWO, new BlockPos(two.getX(), nextY, two.getZ()).asLong());
        }
        write(stack, tag);
        return OptionalInt.of(nextY);
    }

    public static String selectionDimension(ItemStack stack) {
        return tag(stack).getString(SELECTION_DIMENSION);
    }

    public static void clearSelection(ItemStack stack) {
        CompoundTag tag = tag(stack);
        tag.remove(CORNER_ONE);
        tag.remove(CORNER_TWO);
        tag.remove(FOOTPRINT_CORNER);
        tag.remove(SELECTION_DIMENSION);
        write(stack, tag);
    }

    public static String activeStructure(ItemStack stack) {
        return tag(stack).getString(ACTIVE_STRUCTURE);
    }

    public static Vec3i activeStructureSize(ItemStack stack) {
        CompoundTag tag = tag(stack);
        return new Vec3i(
                Math.max(0, tag.getInt(ACTIVE_SIZE_X)),
                Math.max(0, tag.getInt(ACTIVE_SIZE_Y)),
                Math.max(0, tag.getInt(ACTIVE_SIZE_Z)));
    }

    public static void setActiveStructure(ItemStack stack, String name, Vec3i size) {
        CompoundTag tag = tag(stack);
        tag.putString(ACTIVE_STRUCTURE, name);
        tag.putInt(ACTIVE_SIZE_X, size.getX());
        tag.putInt(ACTIVE_SIZE_Y, size.getY());
        tag.putInt(ACTIVE_SIZE_Z, size.getZ());
        write(stack, tag);
    }

    public static void clearActiveStructure(ItemStack stack) {
        CompoundTag tag = tag(stack);
        tag.remove(ACTIVE_STRUCTURE);
        tag.remove(ACTIVE_SIZE_X);
        tag.remove(ACTIVE_SIZE_Y);
        tag.remove(ACTIVE_SIZE_Z);
        tag.remove(ACTIVE_MATERIALS);
        tag.remove(ACTIVE_BLOCK_COUNT);
        tag.remove(ACTIVE_REVISION);
        tag.remove(PASTE_PIN);
        tag.remove(PASTE_PIN_DIMENSION);
        write(stack, tag);
    }

    /** Material lines for the active blueprint, each formatted as {@code item_id=count}, most-used first. */
    public static List<String> activeMaterials(ItemStack stack) {
        ListTag list = tag(stack).getList(ACTIVE_MATERIALS, Tag.TAG_STRING);
        List<String> lines = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            lines.add(list.getString(i));
        }
        return List.copyOf(lines);
    }

    public static int activeBlockCount(ItemStack stack) {
        return Math.max(0, tag(stack).getInt(ACTIVE_BLOCK_COUNT));
    }

    public static void setActiveMaterials(ItemStack stack, List<String> lines, int blockCount) {
        CompoundTag tag = tag(stack);
        ListTag list = new ListTag();
        for (String line : lines) {
            list.add(StringTag.valueOf(line));
        }
        tag.put(ACTIVE_MATERIALS, list);
        tag.putInt(ACTIVE_BLOCK_COUNT, blockCount);
        write(stack, tag);
    }

    /** Clockwise quarter turns (0-3) applied when pasting. */
    public static int pasteRotation(ItemStack stack) {
        return tag(stack).getInt(PASTE_ROTATION) & 3;
    }

    public static void setPasteRotation(ItemStack stack, int quarterTurns) {
        CompoundTag tag = tag(stack);
        tag.putInt(PASTE_ROTATION, quarterTurns & 3);
        write(stack, tag);
    }

    /** When true, air in the blueprint leaves the existing world blocks alone. */
    public static boolean pasteSkipAir(ItemStack stack) {
        return tag(stack).getBoolean(PASTE_SKIP_AIR);
    }

    public static void setPasteSkipAir(ItemStack stack, boolean skipAir) {
        CompoundTag tag = tag(stack);
        tag.putBoolean(PASTE_SKIP_AIR, skipAir);
        write(stack, tag);
    }

    /** When true the blueprint is flipped left to right before it is rotated. */
    public static boolean pasteMirror(ItemStack stack) {
        return tag(stack).getBoolean(PASTE_MIRROR);
    }

    public static void setPasteMirror(ItemStack stack, boolean mirror) {
        CompoundTag tag = tag(stack);
        tag.putBoolean(PASTE_MIRROR, mirror);
        write(stack, tag);
    }

    /** Survival: place as much as the carried blocks allow instead of waiting until everything is there. */
    public static boolean pastePartial(ItemStack stack) {
        return tag(stack).getBoolean(PASTE_PARTIAL);
    }

    public static void setPastePartial(ItemStack stack, boolean partial) {
        CompoundTag tag = tag(stack);
        tag.putBoolean(PASTE_PARTIAL, partial);
        write(stack, tag);
    }

    /** How far above (or below) the aimed block an unpinned paste starts. */
    public static int pasteOffsetY(ItemStack stack) {
        return Math.clamp(tag(stack).getInt(PASTE_OFFSET_Y), -MAX_PASTE_OFFSET, MAX_PASTE_OFFSET);
    }

    public static void setPasteOffsetY(ItemStack stack, int offset) {
        CompoundTag tag = tag(stack);
        tag.putInt(PASTE_OFFSET_Y, Math.clamp(offset, -MAX_PASTE_OFFSET, MAX_PASTE_OFFSET));
        write(stack, tag);
    }

    /** The spot the paste is locked to, when it is locked in this dimension. */
    public static Optional<BlockPos> pastePin(ItemStack stack, String dimension) {
        return dimension.equals(tag(stack).getString(PASTE_PIN_DIMENSION)) ? position(stack, PASTE_PIN) : Optional.empty();
    }

    public static void setPastePin(ItemStack stack, BlockPos pos, String dimension) {
        CompoundTag tag = tag(stack);
        tag.putLong(PASTE_PIN, pos.asLong());
        tag.putString(PASTE_PIN_DIMENSION, dimension);
        write(stack, tag);
    }

    public static void clearPastePin(ItemStack stack) {
        CompoundTag tag = tag(stack);
        tag.remove(PASTE_PIN);
        tag.remove(PASTE_PIN_DIMENSION);
        write(stack, tag);
    }

    /** Changes whenever other blocks become active, so the client knows its preview is out of date. */
    public static long activeRevision(ItemStack stack) {
        return tag(stack).getLong(ACTIVE_REVISION);
    }

    public static void setActiveRevision(ItemStack stack, long revision) {
        CompoundTag tag = tag(stack);
        tag.putLong(ACTIVE_REVISION, revision);
        write(stack, tag);
    }

    /** Footprint of the active blueprint after the paste rotation is applied. */
    public static Vec3i rotatedActiveStructureSize(ItemStack stack) {
        Vec3i size = activeStructureSize(stack);
        return (pasteRotation(stack) & 1) == 0 ? size : new Vec3i(size.getZ(), size.getY(), size.getX());
    }

    public static List<String> structureNames(ItemStack stack) {
        ListTag list = tag(stack).getList(STRUCTURE_NAMES, Tag.TAG_STRING);
        List<String> names = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            String name = StructureLibrary.normalizeName(list.getString(i));
            if (!name.isEmpty() && !names.contains(name)) {
                names.add(name);
            }
        }
        names.sort(Comparator.naturalOrder());
        return List.copyOf(names);
    }

    public static void addStructureName(ItemStack stack, String requestedName) {
        String name = StructureLibrary.normalizeName(requestedName);
        if (name.isEmpty()) {
            return;
        }
        List<String> names = new ArrayList<>(structureNames(stack));
        if (!names.contains(name)) {
            names.add(name);
            names.sort(Comparator.naturalOrder());
            setStructureNames(stack, names);
        }
    }

    public static void removeStructureName(ItemStack stack, String requestedName) {
        String name = StructureLibrary.normalizeName(requestedName);
        List<String> names = new ArrayList<>(structureNames(stack));
        if (names.remove(name)) {
            setStructureNames(stack, names);
        }
    }

    public static void setStructureNames(ItemStack stack, List<String> names) {
        CompoundTag tag = tag(stack);
        ListTag list = new ListTag();
        for (String name : names) {
            list.add(StringTag.valueOf(name));
        }
        tag.put(STRUCTURE_NAMES, list);
        write(stack, tag);
    }

    private static CompoundTag tag(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
    }

    private static void write(ItemStack stack, CompoundTag tag) {
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }
}
