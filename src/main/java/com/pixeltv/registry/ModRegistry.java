package com.pixeltv.registry;

import com.pixeltv.PixelTv;
import com.pixeltv.block.TvBlock;
import com.pixeltv.block.TvBlockEntity;
import com.pixeltv.item.RemoteItem;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.MapColor;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.block.piston.PistonBehavior;
import net.minecraft.component.ComponentType;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.util.math.GlobalPos;

public final class ModRegistry {
    public static final Block TV = Registry.register(Registries.BLOCK, PixelTv.id("tv"),
            new TvBlock(AbstractBlock.Settings.create()
                    .mapColor(MapColor.BLACK)
                    .strength(1.5f, 6f)
                    .sounds(BlockSoundGroup.METAL)
                    .nonOpaque()
                    .dynamicBounds()
                    .pistonBehavior(PistonBehavior.BLOCK)));

    public static final Item TV_ITEM = Registry.register(Registries.ITEM, PixelTv.id("tv"),
            new BlockItem(TV, new Item.Settings().maxCount(16)));

    /** Which TV a remote is paired with (sneak + right-click a TV with the remote). */
    public static final ComponentType<GlobalPos> LINKED_TV = Registry.register(Registries.DATA_COMPONENT_TYPE,
            PixelTv.id("linked_tv"),
            ComponentType.<GlobalPos>builder().codec(GlobalPos.CODEC).packetCodec(GlobalPos.PACKET_CODEC).build());

    public static final Item REMOTE = Registry.register(Registries.ITEM, PixelTv.id("remote"),
            new RemoteItem(new Item.Settings().maxCount(1)));

    public static final BlockEntityType<TvBlockEntity> TV_BLOCK_ENTITY = Registry.register(
            Registries.BLOCK_ENTITY_TYPE, PixelTv.id("tv"),
            BlockEntityType.Builder.create(TvBlockEntity::new, TV).build(null));

    public static void init() {
        ItemGroupEvents.modifyEntriesEvent(ItemGroups.FUNCTIONAL).register(entries -> {
            entries.add(TV_ITEM);
            entries.add(REMOTE);
        });
    }

    private ModRegistry() { }
}
