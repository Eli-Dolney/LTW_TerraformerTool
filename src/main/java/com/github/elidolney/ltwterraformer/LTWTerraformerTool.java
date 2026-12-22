package com.github.elidolney.ltwterraformer;

import com.mojang.logging.LogUtils;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.slf4j.Logger;

@Mod(LTWTerraformerTool.MOD_ID)
public final class LTWTerraformerTool {
    public static final String MOD_ID = "ltwterraformer";
    public static final Logger LOGGER = LogUtils.getLogger();

    public LTWTerraformerTool(IEventBus modBus, ModContainer container) {
        ModItems.ITEMS.register(modBus);
        modBus.addListener(this::addCreativeTabItems);
        modBus.addListener(BlueprintPreview::register);
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> UndoManager.clear());
        NeoForge.EVENT_BUS.addListener(this::keepBlocksOnLeftClick);
    }

    /**
     * Left-click picks brush material, and an editor would knock holes in the build being copied. This must not be done
     * with {@code Item.canAttackBlock}: NeoForge also consults that for the edits the tools make themselves.
     */
    private void keepBlocksOnLeftClick(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getItemStack().is(ModItems.CREATIVE_TERRAFORMER.get())
                || event.getItemStack().is(ModItems.STRUCTURE_EDITOR.get()) && event.getEntity().isCreative()) {
            event.setCanceled(true);
        }
    }

    private void addCreativeTabItems(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(ModItems.SURVIVAL_BUILDER_WAND);
            event.accept(ModItems.CREATIVE_TERRAFORMER);
            event.accept(ModItems.STRUCTURE_EDITOR);
        }
    }
}
