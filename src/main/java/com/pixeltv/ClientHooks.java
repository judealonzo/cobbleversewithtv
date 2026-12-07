package com.pixeltv;

import com.pixeltv.block.TvBlockEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;

/**
 * Lets shared code (blocks, items) ask the client to do client-only things without loading
 * client classes on a dedicated server. The client initializer replaces {@link PixelTv#clientHooks}.
 */
public interface ClientHooks {
    default void openTvMenu(BlockPos master) { }

    default void openRemote(BlockPos master) { }

    default void openRemoteFromItem(ItemStack remote) { }

    default void onTvStateChanged(TvBlockEntity tv) { }
}
