package com.github.elidolney.ltwterraformer;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.BitSet;

/** A see-through copy of the active blueprint, standing where it is about to be pasted. */
final class GhostPreview {
    private static final float OPACITY = 0.6F;
    private static final long RETRY_MILLIS = 5000;
    private static final long MIN_REQUEST_MILLIS = 600;

    @Nullable
    private static BlueprintPreview preview;
    private static long requestedRevision;
    private static long requestedAt;
    @Nullable
    private static VertexBuffer mesh;
    private static String meshKey = "";

    private GhostPreview() {
    }

    static void receive(BlueprintPreview received) {
        preview = received;
        discardMesh();
    }

    static void forget() {
        preview = null;
        requestedRevision = 0;
        discardMesh();
    }

    private static void discardMesh() {
        meshKey = "";
        if (mesh != null) {
            VertexBuffer old = mesh;
            mesh = null;
            RenderSystem.recordRenderCall(old::close);
        }
    }

    static void render(Minecraft minecraft, ItemStack editor, BlockPos origin, RenderLevelStageEvent event) {
        long revision = ToolData.activeRevision(editor);
        if (ToolData.activeStructure(editor).isEmpty()) {
            return;
        }
        if (preview == null || preview.revision() != revision) {
            // Ask once per blueprint, and again now and then in case the server was busy with the last request.
            long now = System.currentTimeMillis();
            long wait = requestedRevision == revision ? RETRY_MILLIS : MIN_REQUEST_MILLIS;
            if (now - requestedAt > wait && minecraft.getConnection().hasChannel(BlueprintPreview.Request.TYPE)) {
                requestedRevision = revision;
                requestedAt = now;
                PacketDistributor.sendToServer(new BlueprintPreview.Request());
            }
            return;
        }
        if (preview.blocks().length == 0) {
            return;
        }
        String key = revision + ":" + ToolData.pasteRotation(editor) + ":" + ToolData.pasteMirror(editor);
        if (!key.equals(meshKey)) {
            discardMesh();
            mesh = build(minecraft, preview, ToolData.pasteMirror(editor), ToolData.pasteRotation(editor), origin);
            meshKey = key;
        }
        if (mesh == null) {
            return;
        }
        Vec3 camera = event.getCamera().getPosition();
        Matrix4f pose = new Matrix4f(event.getModelViewMatrix()).translate((float) (origin.getX() - camera.x),
                (float) (origin.getY() - camera.y), (float) (origin.getZ() - camera.z));
        RenderType type = RenderType.translucent();
        type.setupRenderState();
        RenderSystem.setShaderColor(0.85F, 0.95F, 1.0F, OPACITY);
        mesh.bind();
        mesh.drawWithShader(pose, event.getProjectionMatrix(), RenderSystem.getShader());
        VertexBuffer.unbind();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        type.clearRenderState();
    }

    @Nullable
    private static VertexBuffer build(Minecraft minecraft, BlueprintPreview source, boolean mirror, int turns,
                                      BlockPos origin) {
        Rotation rotation = Rotation.values()[turns];
        Vec3i size = source.size();
        GhostLevel level = new GhostLevel(minecraft.level, origin);
        BitSet solid = BitSet.valueOf(source.solid());
        // Cells the server left out are fully enclosed; standing stone in for them hides the faces around them.
        for (int index = solid.nextSetBit(0); index >= 0; index = solid.nextSetBit(index + 1)) {
            level.put(StructureLibrary.transform(cell(index, size), size, mirror, turns), Blocks.STONE.defaultBlockState());
        }
        for (int i = 0; i + 1 < source.blocks().length; i += 2) {
            level.put(StructureLibrary.transform(cell(source.blocks()[i], size), size, mirror, turns),
                    StructureLibrary.transform(Block.stateById(source.blocks()[i + 1]), mirror, rotation));
        }
        BlockRenderDispatcher renderer = minecraft.getBlockRenderer();
        RandomSource random = RandomSource.create();
        PoseStack poses = new PoseStack();
        try (ByteBufferBuilder bytes = new ByteBufferBuilder(1 << 20)) {
            BufferBuilder buffer = new BufferBuilder(bytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
            for (int i = 0; i + 1 < source.blocks().length; i += 2) {
                BlockPos pos = StructureLibrary.transform(cell(source.blocks()[i], size), size, mirror, turns);
                BlockState state = level.getBlockState(pos);
                if (state.getRenderShape() != RenderShape.MODEL) {
                    continue;
                }
                BakedModel model = renderer.getBlockModel(state);
                ModelData data = model.getModelData(level, pos, state, ModelData.EMPTY);
                poses.pushPose();
                poses.translate(pos.getX(), pos.getY(), pos.getZ());
                random.setSeed(state.getSeed(pos));
                for (RenderType layer : model.getRenderTypes(state, random, data)) {
                    renderer.renderBatched(state, pos, level, poses, buffer, true, random, data, layer);
                }
                poses.popPose();
            }
            MeshData built = buffer.build();
            if (built == null) {
                return null;
            }
            VertexBuffer result = new VertexBuffer(VertexBuffer.Usage.STATIC);
            result.bind();
            result.upload(built);
            VertexBuffer.unbind();
            return result;
        } catch (RuntimeException exception) {
            LTWTerraformerTool.LOGGER.error("Could not draw the blueprint preview; showing its outline only", exception);
            return null;
        }
    }

    private static BlockPos cell(int index, Vec3i size) {
        return new BlockPos(index % size.getX(), index / (size.getX() * size.getZ()), index / size.getX() % size.getZ());
    }

    /** The blueprint as a tiny world of its own, evenly lit and tinted like the place it will stand. */
    private record GhostLevel(BlockAndTintGetter real, BlockPos origin, Long2ObjectOpenHashMap<BlockState> blocks)
            implements BlockAndTintGetter {
        private GhostLevel(BlockAndTintGetter real, BlockPos origin) {
            this(real, origin, new Long2ObjectOpenHashMap<>());
        }

        private void put(BlockPos pos, BlockState state) {
            blocks.put(pos.asLong(), state);
        }

        @Override
        public float getShade(Direction direction, boolean shade) {
            return real.getShade(direction, shade);
        }

        @Override
        public LevelLightEngine getLightEngine() {
            return real.getLightEngine();
        }

        @Override
        public int getBrightness(LightLayer layer, BlockPos pos) {
            return 15;
        }

        @Override
        public int getRawBrightness(BlockPos pos, int darkening) {
            return 15;
        }

        @Override
        public int getBlockTint(BlockPos pos, ColorResolver resolver) {
            return real.getBlockTint(origin, resolver);
        }

        @Nullable
        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            BlockState state = blocks.get(pos.asLong());
            return state == null ? Blocks.AIR.defaultBlockState() : state;
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return real.getHeight();
        }

        @Override
        public int getMinBuildHeight() {
            return real.getMinBuildHeight();
        }
    }
}
