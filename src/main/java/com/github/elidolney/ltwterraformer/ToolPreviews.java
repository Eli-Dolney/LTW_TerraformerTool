package com.github.elidolney.ltwterraformer;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RenderHighlightEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/** Draws what the held tool is about to do, at any distance the tool works at. */
final class ToolPreviews {
    private static final float[] WAND = {0.25F, 0.85F, 1.0F, 0.95F};
    private static final float[] SWAP = {1.0F, 0.6F, 0.9F, 0.95F};
    private static final float[] SHORT = {1.0F, 0.35F, 0.35F, 0.95F};
    private static final float[] EDITOR = {0.25F, 0.95F, 0.85F, 0.95F};
    private static final float[] PINNED = {1.0F, 0.82F, 0.3F, 0.95F};

    private static WandPlan wandPlan;
    private static Outline outline;

    /** What the next wand click would do, worked out at most once per tick. */
    record WandPlan(long tick, BlockHitResult hit, List<BlockPos> targets, @Nullable WandMaterialSource material,
                    int available, @Nullable BlockPos corner, @Nullable BlockPos opposite) {
    }

    /** Rim of a surface brush, following the ground. */
    private record Outline(long tick, BlockPos center, int radius, BrushShape shape, boolean trees, List<Vec3> points) {
    }

    private ToolPreviews() {
    }

    static void register(IEventBus bus) {
        bus.addListener(ToolPreviews::hideBlockOutline);
        bus.addListener(ToolPreviews::render);
    }

    private static void hideBlockOutline(RenderHighlightEvent.Block event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null && !LTWTerraformerClient.heldTool(minecraft).isEmpty()) {
            event.setCanceled(true);
        }
    }

    private static void render(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || minecraft.player == null
                || minecraft.level == null || minecraft.options.hideGui) {
            return;
        }
        ItemStack held = LTWTerraformerClient.heldTool(minecraft);
        if (held.isEmpty()) {
            return;
        }
        BlockHitResult hit = target(minecraft, held);
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        Vec3 camera = event.getCamera().getPosition();
        // Drawn twice: faintly through terrain so a buried box can be found, then properly where it is visible.
        for (boolean hidden : new boolean[]{true, false}) {
            RenderType type = hidden ? ThroughWalls.LINES : RenderType.lines();
            Pen pen = new Pen(event.getPoseStack(), buffers.getBuffer(type), camera, hidden ? 0.25F : 1.0F);
            if (held.is(ModItems.CREATIVE_TERRAFORMER.get())) {
                terraformer(minecraft, held, hit, pen);
            } else if (held.is(ModItems.SURVIVAL_BUILDER_WAND.get())) {
                wand(minecraft, held, pen);
            } else {
                editor(minecraft, held, hit, pen);
            }
            buffers.endBatch(type);
        }
        if (held.is(ModItems.STRUCTURE_EDITOR.get()) && ToolData.editorMode(held) == StructureEditorMode.PASTE) {
            pasteOrigin(minecraft, held, hit).ifPresent(origin -> GhostPreview.render(minecraft, held, origin, event));
        }
    }

    @Nullable
    private static BlockHitResult target(Minecraft minecraft, ItemStack held) {
        if (held.is(ModItems.SURVIVAL_BUILDER_WAND.get())) {
            return minecraft.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK ? hit : null;
        }
        double reach = held.is(ModItems.CREATIVE_TERRAFORMER.get()) ? CreativeTerraformerItem.REMOTE_REACH
                : StructureEditorItem.reach(minecraft.player);
        return minecraft.player.pick(reach, 1.0F, false) instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK ? hit : null;
    }

    private static Optional<BlockPos> pasteOrigin(Minecraft minecraft, ItemStack held, @Nullable BlockHitResult hit) {
        return StructureEditorItem.pasteOrigin(minecraft.level, held, hit == null ? null : hit.getBlockPos(),
                hit == null ? null : hit.getDirection());
    }

    private static void terraformer(Minecraft minecraft, ItemStack held, @Nullable BlockHitResult hit, Pen pen) {
        TerraformMode mode = ToolData.mode(held);
        BrushShape shape = ToolData.shape(held);
        float[] color = modeColor(mode);
        if (shape == BrushShape.SELECTION) {
            Optional<BlockPos> first = ToolData.areaOne(held).filter(
                    pos -> minecraft.level.dimension().location().toString().equals(ToolData.areaDimension(held)));
            Optional<BlockPos> second = first.flatMap(pos -> ToolData.areaTwo(held));
            if (first.isPresent() && second.isPresent()) {
                pen.box(first.get(), second.get(), ToolData.areaExtraHeight(held), color);
            } else if (hit != null) {
                pen.box(first.orElse(hit.getBlockPos()), hit.getBlockPos(), 0, color);
            }
            return;
        }
        if (hit == null) {
            return;
        }
        int radius = ToolData.radius(held);
        if (!mode.editsVolume() && !mode.needsSelection()) {
            pen.loop(surfaceOutline(minecraft, hit.getBlockPos(), radius, shape).points(), color);
            pen.box(hit.getBlockPos(), hit.getBlockPos(), 0, color);
            return;
        }
        BlockPos center = mode == TerraformMode.REPLACE ? hit.getBlockPos() : hit.getBlockPos().relative(hit.getDirection());
        if (mode.needsSelection()) {
            pen.box(hit.getBlockPos(), hit.getBlockPos(), 0, color);
            return;
        }
        Vec3 middle = Vec3.atCenterOf(center);
        double size = radius + 0.5;
        switch (shape) {
            case SPHERE -> {
                for (Direction.Axis axis : Direction.Axis.values()) {
                    pen.loop(circle(middle, size, axis), color);
                }
            }
            case CUBE -> pen.box(center.offset(-radius, -radius, -radius), center.offset(radius, radius, radius), 0, color);
            case CYLINDER -> {
                pen.loop(circle(middle.add(0, -size, 0), size, Direction.Axis.Y), color);
                pen.loop(circle(middle.add(0, size, 0), size, Direction.Axis.Y), color);
                for (Direction direction : Direction.Plane.HORIZONTAL) {
                    Vec3 side = middle.add(direction.getStepX() * size, 0, direction.getStepZ() * size);
                    pen.line(side.add(0, -size, 0), side.add(0, size, 0), color);
                }
            }
            case SELECTION -> {
            }
        }
    }

    private static Outline surfaceOutline(Minecraft minecraft, BlockPos center, int radius, BrushShape shape) {
        long tick = minecraft.level.getGameTime();
        boolean trees = TerrainOperations.isTree(minecraft.level.getBlockState(center));
        if (outline != null && outline.tick / 4 == tick / 4 && outline.center.equals(center) && outline.radius == radius
                && outline.shape == shape && outline.trees == trees) {
            return outline;
        }
        List<Vec3> flat;
        double size = radius + 0.5;
        Vec3 middle = Vec3.atCenterOf(center);
        if (shape == BrushShape.CUBE) {
            flat = new ArrayList<>();
            int steps = radius * 2 + 1;
            for (int side = 0; side < 4; side++) {
                for (int i = 0; i < steps; i++) {
                    double along = -size + i + 0.5;
                    flat.add(switch (side) {
                        case 0 -> middle.add(along, 0, -size);
                        case 1 -> middle.add(size, 0, along);
                        case 2 -> middle.add(-along, 0, size);
                        default -> middle.add(-size, 0, -along);
                    });
                }
            }
        } else {
            flat = circle(middle, size, Direction.Axis.Y);
        }
        List<Vec3> points = new ArrayList<>(flat.size());
        double last = center.getY();
        for (Vec3 point : flat) {
            // Sample just inside the rim, where the brush really edits.
            int x = (int) Math.floor(middle.x + (point.x - middle.x) * (radius / size));
            int z = (int) Math.floor(middle.z + (point.z - middle.z) * (radius / size));
            int top = TerrainOperations.surface(minecraft.level, x, z, center.getY(), radius + 8, trees);
            last = top == TerrainOperations.NO_SURFACE ? last : top;
            points.add(new Vec3(point.x, last + 1.06, point.z));
        }
        outline = new Outline(tick, center, radius, shape, trees, points);
        return outline;
    }

    /** What clicking right now would do, or null when the wand is not aimed at a block. */
    @Nullable
    static WandPlan wandPlan(Minecraft minecraft, ItemStack held) {
        BlockHitResult hit = target(minecraft, held);
        if (hit == null || minecraft.level == null) {
            return null;
        }
        long tick = minecraft.level.getGameTime();
        if (wandPlan != null && wandPlan.tick == tick && wandPlan.hit.getBlockPos().equals(hit.getBlockPos())
                && wandPlan.hit.getDirection() == hit.getDirection()) {
            return wandPlan;
        }
        WandRestriction pattern = ToolData.restriction(held);
        List<BlockPos> targets;
        BlockPos corner = null;
        BlockPos opposite = null;
        if (pattern.twoPoint()) {
            opposite = hit.getBlockPos().relative(hit.getDirection());
            corner = ToolData.wandCorner(held).filter(pos -> minecraft.level.dimension().location().toString()
                    .equals(ToolData.wandCornerDimension(held))).orElse(opposite);
            targets = WandPlacementPlanner.planBox(minecraft.level, corner, opposite, ToolData.wandExtraHeight(held),
                    pattern == WandRestriction.WALLS);
        } else {
            targets = WandPlacementPlanner.plan(minecraft.level, hit.getBlockPos(), hit.getDirection(), pattern,
                    minecraft.player.getDirection(), ToolData.wandLimit(held));
        }
        WandMaterialSource material = WandMaterialSource.select(minecraft.player, minecraft.level.getBlockState(hit.getBlockPos()));
        if (pattern == WandRestriction.SWAP && material != null
                && minecraft.level.getBlockState(hit.getBlockPos()).is(material.blockItem().getBlock())) {
            material = null;
        }
        int available = material == null ? 0 : material.availableCount(minecraft.player);
        wandPlan = new WandPlan(tick, hit, targets, material, available, corner, opposite);
        return wandPlan;
    }

    private static void wand(Minecraft minecraft, ItemStack held, Pen pen) {
        WandPlan plan = wandPlan(minecraft, held);
        if (plan == null) {
            ToolData.wandCorner(held).ifPresent(corner -> pen.box(corner, corner, ToolData.wandExtraHeight(held), WAND));
            return;
        }
        WandRestriction pattern = ToolData.restriction(held);
        if (pattern.twoPoint()) {
            pen.box(plan.corner, plan.opposite, ToolData.wandExtraHeight(held),
                    plan.targets.isEmpty() || plan.available < plan.targets.size() ? SHORT : WAND);
            return;
        }
        // Blocks past what the player carries are shown in red instead of left out.
        int shown = Math.min(plan.targets.size(), WandPlacementPlanner.MAX_PREVIEW_BLOCKS);
        float[] color = pattern == WandRestriction.SWAP ? SWAP : WAND;
        for (int i = 0; i < shown; i++) {
            pen.box(plan.targets.get(i), plan.targets.get(i), 0, i < plan.available ? color : SHORT);
        }
    }

    private static void editor(Minecraft minecraft, ItemStack stack, @Nullable BlockHitResult hit, Pen pen) {
        String dimension = minecraft.level.dimension().location().toString();
        if (ToolData.editorMode(stack) == StructureEditorMode.PASTE) {
            Vec3i size = ToolData.rotatedActiveStructureSize(stack);
            if (size.getX() > 0 && size.getY() > 0 && size.getZ() > 0) {
                boolean pinned = ToolData.pastePin(stack, dimension).isPresent();
                pasteOrigin(minecraft, stack, hit).ifPresent(origin -> pen.box(origin,
                        origin.offset(size.getX() - 1, size.getY() - 1, size.getZ() - 1), 0, pinned ? PINNED : EDITOR));
            }
            return;
        }
        Optional<BlockPos> first = ToolData.selectionDimension(stack).equals(dimension)
                ? ToolData.cornerOne(stack) : Optional.empty();
        Optional<BlockPos> second = ToolData.cornerTwo(stack);
        Optional<BlockPos> footprint = ToolData.footprintCorner(stack);
        if (first.isPresent() && second.isPresent()) {
            pen.box(first.get(), second.get(), 0, EDITOR);
        } else if (first.isPresent() && footprint.isPresent()) {
            int floor = Math.min(first.get().getY(), footprint.get().getY());
            int ceiling = Math.max(first.get().getY(), footprint.get().getY());
            if (hit != null) {
                floor = Math.min(floor, hit.getBlockPos().getY());
                ceiling = Math.max(ceiling, hit.getBlockPos().getY());
            }
            pen.box(first.get().atY(floor), footprint.get().atY(ceiling), 0, EDITOR);
        } else if (hit != null) {
            pen.box(first.orElse(hit.getBlockPos()), hit.getBlockPos(), 0, EDITOR);
        } else {
            first.ifPresent(pos -> pen.box(pos, pos, 0, EDITOR));
        }
    }

    private static List<Vec3> circle(Vec3 center, double radius, Direction.Axis axis) {
        int segments = Math.clamp((int) (radius * 6), 32, 256);
        List<Vec3> points = new ArrayList<>(segments);
        for (int i = 0; i < segments; i++) {
            double angle = Math.PI * 2.0 * i / segments;
            double a = Math.cos(angle) * radius;
            double b = Math.sin(angle) * radius;
            points.add(switch (axis) {
                case X -> center.add(0, a, b);
                case Y -> center.add(a, 0, b);
                case Z -> center.add(a, b, 0);
            });
        }
        return points;
    }

    private static float[] modeColor(TerraformMode mode) {
        return switch (mode) {
            case FLATTEN -> new float[]{0.2F, 0.85F, 1.0F, 0.95F};
            case FILL -> new float[]{0.25F, 1.0F, 0.45F, 0.95F};
            case SMOOTH -> new float[]{1.0F, 0.72F, 0.2F, 0.95F};
            case CLEAR -> new float[]{1.0F, 0.25F, 0.25F, 0.95F};
            case RAISE -> new float[]{0.55F, 1.0F, 0.2F, 0.95F};
            case LOWER -> new float[]{1.0F, 0.45F, 0.15F, 0.95F};
            case PAINT -> new float[]{0.7F, 0.35F, 1.0F, 0.95F};
            case REPLACE -> new float[]{1.0F, 0.25F, 0.8F, 0.95F};
            case HILL -> new float[]{0.4F, 0.9F, 0.35F, 0.95F};
            case VALLEY -> new float[]{0.95F, 0.6F, 0.3F, 0.95F};
            case ROUGHEN -> new float[]{0.85F, 0.85F, 0.45F, 0.95F};
            case GRADE -> new float[]{0.3F, 0.7F, 1.0F, 0.95F};
            case WALLS -> new float[]{0.9F, 0.9F, 0.95F, 0.95F};
            case NATURALIZE -> new float[]{0.45F, 0.8F, 0.3F, 0.95F};
            case SCATTER -> new float[]{1.0F, 0.55F, 0.75F, 0.95F};
            case DRAIN -> new float[]{0.35F, 0.55F, 1.0F, 0.95F};
        };
    }

    private record Pen(PoseStack poses, VertexConsumer lines, Vec3 camera, float strength) {
        private void box(BlockPos first, BlockPos second, int extraHeight, float[] color) {
            AABB box = new AABB(
                    Math.min(first.getX(), second.getX()), Math.min(first.getY(), second.getY()),
                    Math.min(first.getZ(), second.getZ()),
                    Math.max(first.getX(), second.getX()) + 1, Math.max(first.getY(), second.getY()) + 1 + extraHeight,
                    Math.max(first.getZ(), second.getZ()) + 1
            ).inflate(0.003).move(-camera.x, -camera.y, -camera.z);
            LevelRenderer.renderLineBox(poses, lines, box, color[0], color[1], color[2], color[3] * strength);
        }

        private void loop(List<Vec3> points, float[] color) {
            for (int i = 0; i < points.size(); i++) {
                line(points.get(i), points.get((i + 1) % points.size()), color);
            }
        }

        private void line(Vec3 from, Vec3 to, float[] color) {
            PoseStack.Pose pose = poses.last();
            Vec3 along = to.subtract(from).normalize();
            for (Vec3 point : new Vec3[]{from, to}) {
                lines.addVertex(pose, (float) (point.x - camera.x), (float) (point.y - camera.y), (float) (point.z - camera.z))
                        .setColor(color[0], color[1], color[2], color[3] * strength)
                        .setNormal(pose, (float) along.x, (float) along.y, (float) along.z);
            }
        }
    }

    /** Vanilla lines without the depth test. Extends RenderStateShard only to reach its protected constants. */
    private static final class ThroughWalls extends RenderStateShard {
        private static final RenderType LINES = RenderType.create("ltwterraformer_lines_through",
                DefaultVertexFormat.POSITION_COLOR_NORMAL, VertexFormat.Mode.LINES, 1536, false, false,
                RenderType.CompositeState.builder()
                        .setShaderState(RENDERTYPE_LINES_SHADER)
                        .setLineState(new LineStateShard(OptionalDouble.empty()))
                        .setLayeringState(VIEW_OFFSET_Z_LAYERING)
                        .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                        .setDepthTestState(NO_DEPTH_TEST)
                        .setWriteMaskState(COLOR_WRITE)
                        .setCullState(NO_CULL)
                        .createCompositeState(false));

        private ThroughWalls() {
            super("", () -> {
            }, () -> {
            });
        }
    }
}
