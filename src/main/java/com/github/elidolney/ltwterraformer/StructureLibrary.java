package com.github.elidolney.ltwterraformer;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.network.PacketDistributor;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

public final class StructureLibrary {
    /** Largest selection or blueprint, in blocks including air (for example 80 x 80 x 80). */
    public static final int MAX_VOLUME = TerrainOperations.MAX_AREA_CHANGES;
    public static final int MAX_LISTED_BLUEPRINTS = 200;
    public static final int MAX_MATERIAL_LINES = 64;
    public static final String CLIPBOARD_NAME = "__clipboard";
    private static final int FORMAT_VERSION = 2;
    private static final String AUTHOR = "author";
    private static final long MAX_FILE_BYTES = 256L * 1024L * 1024L;

    private StructureLibrary() {
    }

    /** The shared blueprint folder: every world and every player on this installation sees the same files. */
    public static Path blueprintFolder() {
        return FMLPaths.GAMEDIR.get().resolve("ltwterraformer").resolve("blueprints");
    }

    public static boolean captureClipboard(ServerPlayer player, ItemStack stack) {
        StoredStructure structure = captureSelection(player, stack);
        if (structure == null || !write(player, CLIPBOARD_NAME, structure)) {
            return false;
        }
        activate(stack, CLIPBOARD_NAME, structure);
        player.displayClientMessage(Component.translatable(
                "message.ltwterraformer.structure_copied",
                structure.size().getX(), structure.size().getY(), structure.size().getZ(), solidBlockCount(structure)), true);
        return true;
    }

    public static boolean savePreset(ServerPlayer player, ItemStack stack, String requestedName) {
        String name = normalizeName(requestedName);
        if (name.isEmpty()) {
            player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_invalid_name")
                    .withStyle(ChatFormatting.RED), false);
            return false;
        }
        if (!mayChange(player, name)) {
            return false;
        }
        StoredStructure structure = captureSelection(player, stack);
        if (structure == null || !write(player, name, structure)) {
            return false;
        }
        ToolData.addStructureName(stack, name);
        activate(stack, name, structure);
        player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_saved", name), false);
        return true;
    }

    public static boolean loadPreset(ServerPlayer player, ItemStack stack, String requestedName) {
        String name = normalizeName(requestedName);
        StoredStructure structure = read(player, name);
        if (structure == null) {
            player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_missing", name)
                    .withStyle(ChatFormatting.RED), false);
            return false;
        }
        ToolData.addStructureName(stack, name);
        activate(stack, name, structure);
        ToolData.setEditorMode(stack, StructureEditorMode.PASTE);
        player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_loaded", name), false);
        return true;
    }

    public static boolean deletePreset(ServerPlayer player, ItemStack stack, String requestedName) {
        String name = normalizeName(requestedName);
        if (name.isEmpty()) {
            return false;
        }
        if (!mayChange(player, name)) {
            return false;
        }
        try {
            boolean deleted = Files.deleteIfExists(sharedPath(name));
            deleted |= Files.deleteIfExists(playerPath(player, name));
            ToolData.removeStructureName(stack, name);
            if (ToolData.activeStructure(stack).equals(name)) {
                ToolData.clearActiveStructure(stack);
                ToolData.setEditorMode(stack, StructureEditorMode.SELECT);
            }
            player.displayClientMessage(Component.translatable(
                    deleted ? "message.ltwterraformer.structure_deleted" : "message.ltwterraformer.structure_missing", name), false);
            return deleted;
        } catch (IOException exception) {
            LTWTerraformerTool.LOGGER.error("Failed to delete structure preset {}", name, exception);
            player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_io_error")
                    .withStyle(ChatFormatting.RED), false);
            return false;
        }
    }

    /**
     * The blueprint folder is shared by everyone on a server, so players may only overwrite or delete their own
     * files. Operators and the owner of a singleplayer world may change all of them.
     */
    private static boolean mayChange(ServerPlayer player, String name) {
        if (player.hasPermissions(2) || player.getServer().isSingleplayerOwner(player.getGameProfile())) {
            return true;
        }
        Path file = sharedPath(name);
        String problem = null;
        if (Files.isRegularFile(file)) {
            try {
                CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.create(MAX_FILE_BYTES));
                if (!root.hasUUID(AUTHOR) || !root.getUUID(AUTHOR).equals(player.getUUID())) {
                    problem = "message.ltwterraformer.structure_not_yours";
                }
            } catch (IOException | RuntimeException exception) {
                problem = "message.ltwterraformer.structure_not_yours";
            }
        } else {
            Set<String> names = new TreeSet<>();
            collectNames(blueprintFolder(), names, false);
            if (names.size() >= MAX_LISTED_BLUEPRINTS) {
                problem = "message.ltwterraformer.structure_library_full";
            }
        }
        if (problem != null) {
            player.displayClientMessage(Component.translatable(problem, name).withStyle(ChatFormatting.RED), false);
        }
        return problem == null;
    }

    /**
     * Rebuilds the tool's blueprint list from disk so files dropped into the blueprint folder show up in the
     * library. Returns the number of blueprints found.
     */
    public static int refreshNames(ServerPlayer player, ItemStack stack) {
        Set<String> names = new TreeSet<>();
        collectNames(blueprintFolder(), names, true);
        collectNames(playerFolder(player), names, false);
        List<String> listed = new ArrayList<>(names);
        if (listed.size() > MAX_LISTED_BLUEPRINTS) {
            listed = listed.subList(0, MAX_LISTED_BLUEPRINTS);
        }
        ToolData.setStructureNames(stack, listed);
        return listed.size();
    }

    private static void collectNames(Path folder, Set<String> names, boolean tidyFileNames) {
        if (!Files.isDirectory(folder)) {
            return;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*.nbt")) {
            for (Path file : files) {
                String fileName = file.getFileName().toString();
                String base = fileName.substring(0, fileName.length() - ".nbt".length());
                if (base.equals(CLIPBOARD_NAME)) {
                    continue;
                }
                String normalized = normalizeName(base);
                if (normalized.isEmpty()) {
                    continue;
                }
                if (!normalized.equals(base)) {
                    if (!tidyFileNames) {
                        continue;
                    }
                    // "My Castle.nbt" becomes "my_castle.nbt" so commands and the library can address it.
                    Path renamed = folder.resolve(normalized + ".nbt");
                    if (Files.exists(renamed)) {
                        if (!Files.isSameFile(file, renamed)) {
                            continue;
                        }
                    } else {
                        Files.move(file, renamed);
                    }
                }
                names.add(normalized);
            }
        } catch (IOException exception) {
            LTWTerraformerTool.LOGGER.error("Failed to list blueprints in {}", folder, exception);
        }
    }

    public static int paste(ServerPlayer player, ItemStack stack, BlockPos origin) {
        String name = ToolData.activeStructure(stack);
        if (name.isEmpty()) {
            player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_nothing_loaded")
                    .withStyle(ChatFormatting.YELLOW), true);
            return 0;
        }
        StoredStructure structure = read(player, name);
        if (structure == null) {
            player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_missing", displayName(name))
                    .withStyle(ChatFormatting.RED), true);
            return 0;
        }

        int rotation = ToolData.pasteRotation(stack);
        Rotation stateRotation = Rotation.values()[rotation];
        boolean mirror = ToolData.pasteMirror(stack);
        boolean survival = !player.getAbilities().instabuild;
        boolean partial = survival && ToolData.pastePartial(stack);
        boolean skipAir = survival || ToolData.pasteSkipAir(stack);
        Vec3i source = structure.size();
        boolean quarterTurn = (rotation & 1) == 1;
        BlockPos end = origin.offset(
                (quarterTurn ? source.getZ() : source.getX()) - 1,
                source.getY() - 1,
                (quarterTurn ? source.getX() : source.getZ()) - 1);
        ServerLevel level = player.serverLevel();
        if (!level.hasChunksAt(origin, end)) {
            player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_chunks")
                    .withStyle(ChatFormatting.YELLOW), true);
            return 0;
        }

        List<BlockEntry> planned = new ArrayList<>();
        Map<Item, Integer> needed = new LinkedHashMap<>();
        for (BlockEntry entry : structure.blocks()) {
            BlockState state = transform(entry.state(), mirror, stateRotation);
            if (state.is(Blocks.STRUCTURE_VOID)) {
                continue;
            }
            if (survival) {
                state = BlockCost.survivalState(state);
            }
            if (state.isAir() && skipAir) {
                continue;
            }
            BlockPos relative = transform(entry.relative(), source, mirror, rotation);
            BlockPos target = origin.offset(relative);
            BlockState old = level.getBlockState(target);
            if (survival) {
                // Survival never digs or overwrites: it only adds blocks the player can pay for into open space.
                if (!old.isAir() && !old.canBeReplaced() || level.getBlockEntity(target) != null) {
                    continue;
                }
                if (BlockCost.item(state) == null && !BlockCost.isSecondHalf(state)) {
                    continue;
                }
            }
            if (!level.isOutsideBuildHeight(target) && (!level.getWorldBorder().isWithinBounds(target)
                    || !level.mayInteract(player, target) || old.getDestroySpeed(level, target) < 0)) {
                player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_blocked",
                        target.getX(), target.getY(), target.getZ()).withStyle(ChatFormatting.RED), true);
                return 0;
            }
            if (level.isOutsideBuildHeight(target)) {
                continue;
            }
            Item cost = survival ? BlockCost.item(state) : null;
            if (cost != null) {
                needed.merge(cost, BlockCost.count(state), Integer::sum);
            }
            planned.add(new BlockEntry(relative, state, survival ? null : entry.blockEntityData()));
        }

        String missing = survival ? describeMissing(player, needed) : "";
        if (!missing.isEmpty() && !partial) {
            player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_missing_materials",
                    missing).withStyle(ChatFormatting.RED), false);
            return 0;
        }

        Map<Item, Integer> stock = new HashMap<>();
        needed.keySet().forEach(item -> stock.put(item, MaterialStock.count(player, item)));
        List<UndoManager.Change> changes = new ArrayList<>();
        planned.sort(Comparator.comparingInt(entry -> placementPriority(level, origin.offset(entry.relative()), entry)));
        Map<Item, Integer> spent = new HashMap<>();
        List<BlockEntry> placed = new ArrayList<>();
        for (BlockEntry entry : planned) {
            BlockPos target = origin.offset(entry.relative());
            BlockState state = entry.state();
            Item cost = survival ? BlockCost.item(state) : null;
            int count = cost == null ? 0 : BlockCost.count(state);
            if (survival && (cost != null && stock.get(cost) < count || cost == null
                    && !level.getBlockState(BlockCost.firstHalf(target, state)).is(state.getBlock()))) {
                // Out of this block, or the half of the door or bed that pays for this one is not standing.
                continue;
            }
            if (TerrainOperations.setCopiedBlock(level, player, target, state, changes,
                    entry.blockEntityData() != null, cost, count)) {
                placed.add(entry);
                if (cost != null) {
                    stock.merge(cost, -count, Integer::sum);
                    spent.merge(cost, count, Integer::sum);
                }
            }
        }
        for (BlockEntry entry : placed) {
            BlockEntity blockEntity = entry.blockEntityData() == null
                    ? null : level.getBlockEntity(origin.offset(entry.relative()));
            if (blockEntity != null) {
                UndoManager.loadBlockEntity(level, blockEntity, entry.blockEntityData());
            }
        }
        spent.forEach((item, count) -> MaterialStock.take(player, item, count));
        if (!changes.isEmpty()) {
            TerrainOperations.settle(level, changes, true, survival, survival);
            UndoManager.remember(player, level, changes);
            level.playSound(null, origin, SoundEvents.STONE_PLACE, SoundSource.BLOCKS, 1.0F, 0.8F);
        }
        if (!missing.isEmpty()) {
            if (!placed.isEmpty()) {
                // Keep the spot, so the next click carries on with the same building.
                ToolData.setPastePin(stack, origin, level.dimension().location().toString());
            }
            player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_partial",
                    placed.size(), missing).withStyle(ChatFormatting.GOLD), false);
        } else {
            player.displayClientMessage(Component.translatable(
                    "message.ltwterraformer.structure_pasted", displayName(name), placed.size()), true);
        }
        return placed.size();
    }

    static BlockState transform(BlockState state, boolean mirror, Rotation rotation) {
        BlockState flipped = mirror ? state.mirror(Mirror.FRONT_BACK) : state;
        return rotation == Rotation.NONE ? flipped : flipped.rotate(rotation);
    }

    static BlockPos transform(BlockPos relative, Vec3i size, boolean mirror, int rotation) {
        int x = mirror ? size.getX() - 1 - relative.getX() : relative.getX();
        return new BlockPos(
                TerrainMath.rotatedX(x, relative.getZ(), size.getX(), size.getZ(), rotation),
                relative.getY(),
                TerrainMath.rotatedZ(x, relative.getZ(), size.getX(), size.getZ(), rotation));
    }

    /** Sends the active blueprint's visible blocks to the player so the paste can be previewed. */
    static void sendPreview(ServerPlayer player, ItemStack stack) {
        StoredStructure structure = read(player, ToolData.activeStructure(stack));
        if (structure == null) {
            return;
        }
        Vec3i size = structure.size();
        int volume = size.getX() * size.getY() * size.getZ();
        BlockState[] cells = new BlockState[volume];
        BitSet solid = new BitSet(volume);
        for (BlockEntry entry : structure.blocks()) {
            int index = BlueprintPreview.index(entry.relative().getX(), entry.relative().getY(), entry.relative().getZ(), size);
            cells[index] = entry.state();
            if (entry.state().canOcclude()
                    && entry.state().isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
                solid.set(index);
            }
        }
        IntArrayList visible = new IntArrayList();
        for (int index = 0; index < volume; index++) {
            if (cells[index] == null || cells[index].isAir() || cells[index].is(Blocks.STRUCTURE_VOID)
                    || BlueprintPreview.enclosed(index, size, solid)) {
                continue;
            }
            if (visible.size() >= BlueprintPreview.MAX_BLOCKS * 2) {
                // Too large to draw block by block; the client keeps to the outline.
                visible.clear();
                break;
            }
            visible.add(index);
            visible.add(Block.getId(cells[index]));
        }
        PacketDistributor.sendToPlayer(player, new BlueprintPreview(
                ToolData.activeRevision(stack), size, visible.toIntArray(), solid.toByteArray()));
    }

    public static String normalizeName(String input) {
        String normalized = input.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_-]+", "_")
                .replaceAll("^_+|_+$", "");
        if (normalized.length() > 48) {
            normalized = normalized.substring(0, 48);
        }
        return normalized.equals(CLIPBOARD_NAME) ? "" : normalized;
    }

    public static String displayName(String name) {
        return CLIPBOARD_NAME.equals(name) ? "Clipboard" : name;
    }

    private static void activate(ItemStack stack, String name, StoredStructure structure) {
        ToolData.setActiveStructure(stack, name, structure.size());
        ToolData.setActiveMaterials(stack, materialLines(structure), solidBlockCount(structure));
        ToolData.setActiveRevision(stack, System.nanoTime());
        ToolData.clearPastePin(stack);
    }

    private static int solidBlockCount(StoredStructure structure) {
        int count = 0;
        for (BlockEntry entry : structure.blocks()) {
            if (!entry.state().isAir()) {
                count++;
            }
        }
        return count;
    }

    /** The shopping list for a blueprint: one {@code item_id=count} line per item, most-used first. */
    private static List<String> materialLines(StoredStructure structure) {
        Map<Item, Integer> counts = new HashMap<>();
        for (BlockEntry entry : structure.blocks()) {
            BlockState state = BlockCost.survivalState(entry.state());
            Item cost = BlockCost.item(state);
            if (cost != null) {
                counts.merge(cost, BlockCost.count(state), Integer::sum);
            }
        }
        List<Map.Entry<Item, Integer>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort((first, second) -> {
            int byCount = Integer.compare(second.getValue(), first.getValue());
            return byCount != 0 ? byCount : BuiltInRegistries.ITEM.getKey(first.getKey()).toString()
                    .compareTo(BuiltInRegistries.ITEM.getKey(second.getKey()).toString());
        });
        List<String> lines = new ArrayList<>();
        for (Map.Entry<Item, Integer> entry : sorted) {
            if (lines.size() >= MAX_MATERIAL_LINES) {
                break;
            }
            lines.add(BuiltInRegistries.ITEM.getKey(entry.getKey()) + "=" + entry.getValue());
        }
        return lines;
    }

    private static String describeMissing(ServerPlayer player, Map<Item, Integer> needed) {
        List<String> missing = new ArrayList<>();
        int more = 0;
        for (Map.Entry<Item, Integer> entry : needed.entrySet()) {
            int shortBy = entry.getValue() - MaterialStock.count(player, entry.getKey());
            if (shortBy <= 0) {
                continue;
            }
            if (missing.size() < 5) {
                missing.add(shortBy + " x " + new ItemStack(entry.getKey()).getHoverName().getString());
            } else {
                more++;
            }
        }
        if (missing.isEmpty()) {
            return "";
        }
        return String.join(", ", missing) + (more > 0 ? ", +" + more + " more" : "");
    }

    private static StoredStructure captureSelection(ServerPlayer player, ItemStack stack) {
        Optional<BlockPos> first = ToolData.cornerOne(stack);
        Optional<BlockPos> second = ToolData.cornerTwo(stack);
        if (first.isEmpty() || second.isEmpty()) {
            player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_select_two")
                    .withStyle(ChatFormatting.YELLOW), true);
            return null;
        }
        String selectedDimension = ToolData.selectionDimension(stack);
        if (!selectedDimension.equals(player.level().dimension().location().toString())) {
            player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_wrong_dimension")
                    .withStyle(ChatFormatting.RED), true);
            return null;
        }

        BlockPos min = min(first.get(), second.get());
        BlockPos max = max(first.get(), second.get());
        Vec3i size = new Vec3i(max.getX() - min.getX() + 1, max.getY() - min.getY() + 1, max.getZ() - min.getZ() + 1);
        long volume = (long) size.getX() * size.getY() * size.getZ();
        if (volume > MAX_VOLUME) {
            player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_too_large", volume, MAX_VOLUME)
                    .withStyle(ChatFormatting.RED), true);
            return null;
        }

        ServerLevel level = player.serverLevel();
        if (!level.hasChunksAt(min, max)) {
            player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_chunks")
                    .withStyle(ChatFormatting.YELLOW), true);
            return null;
        }

        // Stored bottom layer first, then by Z, then by X: index = x + z * sizeX + y * sizeX * sizeZ.
        List<BlockEntry> blocks = new ArrayList<>((int) volume);
        for (int y = 0; y < size.getY(); y++) {
            for (int z = 0; z < size.getZ(); z++) {
                for (int x = 0; x < size.getX(); x++) {
                    BlockPos pos = min.offset(x, y, z);
                    BlockEntity blockEntity = level.getBlockEntity(pos);
                    CompoundTag blockEntityData = blockEntity == null
                            ? null : blockEntity.saveWithFullMetadata(level.registryAccess());
                    blocks.add(new BlockEntry(new BlockPos(x, y, z), level.getBlockState(pos), blockEntityData));
                }
            }
        }
        return new StoredStructure(size, List.copyOf(blocks));
    }

    /** Writes the compact palette format: one palette of block states plus an index per block. */
    private static boolean write(ServerPlayer player, String name, StoredStructure structure) {
        CompoundTag root = new CompoundTag();
        root.putInt("format", FORMAT_VERSION);
        root.putUUID(AUTHOR, player.getUUID());
        root.putInt("size_x", structure.size().getX());
        root.putInt("size_y", structure.size().getY());
        root.putInt("size_z", structure.size().getZ());
        Map<BlockState, Integer> paletteIndex = new HashMap<>();
        ListTag palette = new ListTag();
        ListTag blockEntities = new ListTag();
        int[] states = new int[structure.blocks().size()];
        for (int i = 0; i < states.length; i++) {
            BlockEntry block = structure.blocks().get(i);
            Integer index = paletteIndex.get(block.state());
            if (index == null) {
                index = palette.size();
                paletteIndex.put(block.state(), index);
                palette.add(NbtUtils.writeBlockState(block.state()));
            }
            states[i] = index;
            if (block.blockEntityData() != null) {
                CompoundTag entry = new CompoundTag();
                entry.putInt("index", i);
                entry.put("data", block.blockEntityData().copy());
                blockEntities.add(entry);
            }
        }
        root.put("palette", palette);
        root.putIntArray("states", states);
        root.put("block_entities", blockEntities);
        try {
            Path target = CLIPBOARD_NAME.equals(name) ? playerPath(player, name) : sharedPath(name);
            Files.createDirectories(target.getParent());
            NbtIo.writeCompressed(root, target);
            return true;
        } catch (IOException exception) {
            LTWTerraformerTool.LOGGER.error("Failed to save structure {}", name, exception);
            player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_io_error")
                    .withStyle(ChatFormatting.RED), false);
            return false;
        }
    }

    private static StoredStructure read(ServerPlayer player, String name) {
        if (name.isEmpty()) {
            return null;
        }
        Path source = CLIPBOARD_NAME.equals(name) ? playerPath(player, name) : sharedPath(name);
        if (!Files.isRegularFile(source)) {
            // Presets saved before the shared blueprint folder existed live in the world's per-player folder.
            source = playerPath(player, name);
            if (!Files.isRegularFile(source)) {
                return null;
            }
        }
        try {
            CompoundTag root = NbtIo.readCompressed(source, NbtAccounter.create(MAX_FILE_BYTES));
            var blockLookup = player.serverLevel().holderLookup(Registries.BLOCK);
            if (root.getInt("format") == FORMAT_VERSION) {
                return readPaletteFormat(root, blockLookup);
            }
            if (root.contains("palette", Tag.TAG_LIST) && root.contains("size", Tag.TAG_LIST)) {
                return readVanillaTemplate(root, blockLookup);
            }
            return readLegacyFormat(root, blockLookup);
        } catch (IOException | RuntimeException exception) {
            LTWTerraformerTool.LOGGER.error("Failed to load structure {}", name, exception);
            return null;
        }
    }

    private static StoredStructure readPaletteFormat(CompoundTag root,
                                                     net.minecraft.core.HolderGetter<net.minecraft.world.level.block.Block> blockLookup) {
        Vec3i size = new Vec3i(root.getInt("size_x"), root.getInt("size_y"), root.getInt("size_z"));
        if (!validSize(size)) {
            return null;
        }
        ListTag paletteTag = root.getList("palette", Tag.TAG_COMPOUND);
        List<BlockState> palette = new ArrayList<>(paletteTag.size());
        for (int i = 0; i < paletteTag.size(); i++) {
            palette.add(NbtUtils.readBlockState(blockLookup, paletteTag.getCompound(i)));
        }
        int[] states = root.getIntArray("states");
        if (states.length != size.getX() * size.getY() * size.getZ()) {
            return null;
        }
        Map<Integer, CompoundTag> blockEntities = new HashMap<>();
        ListTag blockEntityTag = root.getList("block_entities", Tag.TAG_COMPOUND);
        for (int i = 0; i < blockEntityTag.size(); i++) {
            CompoundTag entry = blockEntityTag.getCompound(i);
            blockEntities.put(entry.getInt("index"), entry.getCompound("data").copy());
        }
        List<BlockEntry> blocks = new ArrayList<>(states.length);
        int layer = size.getX() * size.getZ();
        for (int i = 0; i < states.length; i++) {
            if (states[i] < 0 || states[i] >= palette.size()) {
                return null;
            }
            BlockPos relative = new BlockPos(i % size.getX(), i / layer, (i / size.getX()) % size.getZ());
            blocks.add(new BlockEntry(relative, palette.get(states[i]), blockEntities.get(i)));
        }
        return new StoredStructure(size, List.copyOf(blocks));
    }

    /** Reads files saved by vanilla structure blocks (and tools that export the same format). */
    private static StoredStructure readVanillaTemplate(CompoundTag root,
                                                       net.minecraft.core.HolderGetter<net.minecraft.world.level.block.Block> blockLookup) {
        ListTag sizeTag = root.getList("size", Tag.TAG_INT);
        if (sizeTag.size() != 3) {
            return null;
        }
        Vec3i size = new Vec3i(sizeTag.getInt(0), sizeTag.getInt(1), sizeTag.getInt(2));
        if (!validSize(size)) {
            return null;
        }
        ListTag paletteTag = root.getList("palette", Tag.TAG_COMPOUND);
        List<BlockState> palette = new ArrayList<>(paletteTag.size());
        for (int i = 0; i < paletteTag.size(); i++) {
            palette.add(NbtUtils.readBlockState(blockLookup, paletteTag.getCompound(i)));
        }
        ListTag blockTag = root.getList("blocks", Tag.TAG_COMPOUND);
        List<BlockEntry> blocks = new ArrayList<>(blockTag.size());
        for (int i = 0; i < blockTag.size(); i++) {
            CompoundTag entry = blockTag.getCompound(i);
            ListTag pos = entry.getList("pos", Tag.TAG_INT);
            int state = entry.getInt("state");
            if (pos.size() != 3 || state < 0 || state >= palette.size()) {
                return null;
            }
            BlockPos relative = new BlockPos(pos.getInt(0), pos.getInt(1), pos.getInt(2));
            if (!inside(relative, size)) {
                return null;
            }
            CompoundTag blockEntityData = entry.contains("nbt", Tag.TAG_COMPOUND) ? entry.getCompound("nbt").copy() : null;
            blocks.add(new BlockEntry(relative, palette.get(state), blockEntityData));
        }
        return new StoredStructure(size, List.copyOf(blocks));
    }

    /** Reads presets written by versions before 0.6.0: one compound per block. */
    private static StoredStructure readLegacyFormat(CompoundTag root,
                                                    net.minecraft.core.HolderGetter<net.minecraft.world.level.block.Block> blockLookup) {
        Vec3i size = new Vec3i(root.getInt("size_x"), root.getInt("size_y"), root.getInt("size_z"));
        if (!validSize(size)) {
            return null;
        }
        ListTag list = root.getList("blocks", Tag.TAG_COMPOUND);
        if (list.size() != size.getX() * size.getY() * size.getZ()) {
            return null;
        }
        List<BlockEntry> blocks = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            BlockPos relative = new BlockPos(entry.getInt("x"), entry.getInt("y"), entry.getInt("z"));
            if (!inside(relative, size)) {
                return null;
            }
            BlockState state = NbtUtils.readBlockState(blockLookup, entry.getCompound("state"));
            CompoundTag blockEntityData = entry.contains("block_entity", Tag.TAG_COMPOUND)
                    ? entry.getCompound("block_entity").copy() : null;
            blocks.add(new BlockEntry(relative, state, blockEntityData));
        }
        return new StoredStructure(size, List.copyOf(blocks));
    }

    private static boolean validSize(Vec3i size) {
        long volume = (long) size.getX() * size.getY() * size.getZ();
        return size.getX() >= 1 && size.getY() >= 1 && size.getZ() >= 1 && volume <= MAX_VOLUME;
    }

    private static boolean inside(BlockPos relative, Vec3i size) {
        return relative.getX() >= 0 && relative.getY() >= 0 && relative.getZ() >= 0
                && relative.getX() < size.getX() && relative.getY() < size.getY() && relative.getZ() < size.getZ();
    }

    private static Path sharedPath(String name) {
        String safeName = normalizeName(name);
        return blueprintFolder().resolve((safeName.isEmpty() ? "__invalid" : safeName) + ".nbt").normalize();
    }

    private static Path playerFolder(ServerPlayer player) {
        return player.getServer().getWorldPath(LevelResource.ROOT)
                .resolve("ltwterraformer")
                .resolve("structures")
                .resolve(player.getUUID().toString());
    }

    private static Path playerPath(ServerPlayer player, String name) {
        String safeName = CLIPBOARD_NAME.equals(name) ? CLIPBOARD_NAME : normalizeName(name);
        safeName = safeName.isEmpty() ? "__invalid" : safeName;
        return playerFolder(player).resolve(safeName + ".nbt").normalize();
    }

    private static int placementPriority(ServerLevel level, BlockPos target, BlockEntry entry) {
        if (BlockCost.isSecondHalf(entry.state())) {
            return 3;
        }
        if (entry.blockEntityData() != null) {
            return 1;
        }
        return !entry.state().isSolidRender(level, target)
                && !entry.state().isCollisionShapeFullBlock(level, target) ? 2 : 0;
    }

    private static BlockPos min(BlockPos first, BlockPos second) {
        return new BlockPos(
                Math.min(first.getX(), second.getX()),
                Math.min(first.getY(), second.getY()),
                Math.min(first.getZ(), second.getZ()));
    }

    private static BlockPos max(BlockPos first, BlockPos second) {
        return new BlockPos(
                Math.max(first.getX(), second.getX()),
                Math.max(first.getY(), second.getY()),
                Math.max(first.getZ(), second.getZ()));
    }

    private record BlockEntry(BlockPos relative, BlockState state, CompoundTag blockEntityData) {
    }

    private record StoredStructure(Vec3i size, List<BlockEntry> blocks) {
    }
}
