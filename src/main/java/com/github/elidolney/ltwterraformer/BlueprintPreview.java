package com.github.elidolney.ltwterraformer;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.Vec3i;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.BitSet;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/**
 * The part of a blueprint the client needs to draw it. Blueprints live on the server, so the client asks for the one
 * active on the held Structure Editor and gets its visible blocks.
 *
 * @param blocks pairs of cell index and block state id; empty when the build is too large to draw
 * @param solid  bit set of every full, opaque cell, so faces buried inside the build can be left out
 */
public record BlueprintPreview(long revision, Vec3i size, int[] blocks, byte[] solid) implements CustomPacketPayload {
    /** Keeps the packet below the 1 MiB limit for custom packets and the mesh quick to build. */
    static final int MAX_BLOCKS = 60_000;
    private static final int REQUEST_COOLDOWN_TICKS = 10;

    /** Set by the client half of the mod; stays unused on a dedicated server. */
    static Consumer<BlueprintPreview> receiver = preview -> {
    };

    public static final Type<BlueprintPreview> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(LTWTerraformerTool.MOD_ID, "blueprint_preview"));
    public static final StreamCodec<ByteBuf, BlueprintPreview> CODEC = StreamCodec.of(BlueprintPreview::write, BlueprintPreview::read);

    /** Client to server: send me the blueprint on the editor I am holding. */
    public record Request() implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(LTWTerraformerTool.MOD_ID, "blueprint_preview_request"));
        public static final StreamCodec<ByteBuf, Request> CODEC = StreamCodec.unit(new Request());
        private static final Map<ServerPlayer, Integer> LAST = new WeakHashMap<>();

        @Override
        public Type<Request> type() {
            return TYPE;
        }

        private static void handle(ServerPlayer player) {
            ItemStack stack = player.getMainHandItem().is(ModItems.STRUCTURE_EDITOR.get())
                    ? player.getMainHandItem() : player.getOffhandItem();
            int now = player.getServer().getTickCount();
            Integer last = LAST.get(player);
            if (!stack.is(ModItems.STRUCTURE_EDITOR.get()) || last != null && now - last < REQUEST_COOLDOWN_TICKS) {
                return;
            }
            LAST.put(player, now);
            StructureLibrary.sendPreview(player, stack);
        }
    }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional()
                .playToClient(TYPE, CODEC, (preview, context) -> receiver.accept(preview))
                .playToServer(Request.TYPE, Request.CODEC,
                        (request, context) -> Request.handle((ServerPlayer) context.player()));
    }

    @Override
    public Type<BlueprintPreview> type() {
        return TYPE;
    }

    static int index(int x, int y, int z, Vec3i size) {
        return x + z * size.getX() + y * size.getX() * size.getZ();
    }

    /** True when all six neighbours are full opaque blocks, so nothing of this cell can be seen. */
    static boolean enclosed(int index, Vec3i size, BitSet solid) {
        int layer = size.getX() * size.getZ();
        int x = index % size.getX();
        int z = index / size.getX() % size.getZ();
        int y = index / layer;
        return x > 0 && x < size.getX() - 1 && y > 0 && y < size.getY() - 1 && z > 0 && z < size.getZ() - 1
                && solid.get(index - 1) && solid.get(index + 1)
                && solid.get(index - size.getX()) && solid.get(index + size.getX())
                && solid.get(index - layer) && solid.get(index + layer);
    }

    private static void write(ByteBuf buffer, BlueprintPreview preview) {
        buffer.writeLong(preview.revision);
        ByteBufCodecs.VAR_INT.encode(buffer, preview.size.getX());
        ByteBufCodecs.VAR_INT.encode(buffer, preview.size.getY());
        ByteBufCodecs.VAR_INT.encode(buffer, preview.size.getZ());
        ByteBufCodecs.VAR_INT.encode(buffer, preview.blocks.length);
        for (int value : preview.blocks) {
            ByteBufCodecs.VAR_INT.encode(buffer, value);
        }
        ByteBufCodecs.BYTE_ARRAY.encode(buffer, preview.solid);
    }

    private static BlueprintPreview read(ByteBuf buffer) {
        long revision = buffer.readLong();
        Vec3i size = new Vec3i(ByteBufCodecs.VAR_INT.decode(buffer), ByteBufCodecs.VAR_INT.decode(buffer),
                ByteBufCodecs.VAR_INT.decode(buffer));
        int length = ByteBufCodecs.VAR_INT.decode(buffer);
        if (length < 0 || length > MAX_BLOCKS * 2) {
            throw new IllegalArgumentException("Blueprint preview has " + length + " values");
        }
        int[] blocks = new int[length];
        for (int i = 0; i < length; i++) {
            blocks[i] = ByteBufCodecs.VAR_INT.decode(buffer);
        }
        return new BlueprintPreview(revision, size, blocks, ByteBufCodecs.BYTE_ARRAY.decode(buffer));
    }
}
