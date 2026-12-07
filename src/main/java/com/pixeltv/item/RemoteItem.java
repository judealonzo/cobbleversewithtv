package com.pixeltv.item;

import com.pixeltv.PixelTv;
import com.pixeltv.block.TvBlock;
import com.pixeltv.registry.ModRegistry;
import net.minecraft.block.BlockState;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.GlobalPos;
import net.minecraft.world.World;

import java.util.List;

/**
 * The TV remote.
 * <ul>
 *   <li>Right-click a TV: start watching/controlling it.</li>
 *   <li>Sneak + right-click a TV: pair the remote with that TV.</li>
 *   <li>Right-click the air: control the paired TV (or the nearest one).</li>
 * </ul>
 */
public class RemoteItem extends Item {
    public RemoteItem(Settings settings) {
        super(settings);
    }

    @Override
    public ActionResult useOnBlock(ItemUsageContext ctx) {
        World world = ctx.getWorld();
        BlockState state = world.getBlockState(ctx.getBlockPos());
        PlayerEntity player = ctx.getPlayer();
        if (!(state.getBlock() instanceof TvBlock) || player == null) return ActionResult.PASS;
        BlockPos master = TvBlock.masterPos(state, ctx.getBlockPos());
        // Only reached while sneaking (otherwise the TV block handles the click itself).
        if (!world.isClient) {
            ctx.getStack().set(ModRegistry.LINKED_TV, GlobalPos.create(world.getRegistryKey(), master));
            player.sendMessage(Text.literal("Remote paired with the TV at "
                    + master.getX() + ", " + master.getY() + ", " + master.getZ()).formatted(Formatting.GREEN), true);
        }
        return ActionResult.success(world.isClient);
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) PixelTv.clientHooks.openRemoteFromItem(stack);
        return TypedActionResult.success(stack, world.isClient);
    }

    @Override
    public void appendTooltip(ItemStack stack, TooltipContext context, List<Text> tooltip, TooltipType type) {
        GlobalPos linked = stack.get(ModRegistry.LINKED_TV);
        if (linked != null) {
            BlockPos p = linked.pos();
            tooltip.add(Text.literal("Paired: " + p.getX() + ", " + p.getY() + ", " + p.getZ()).formatted(Formatting.GRAY));
        } else {
            tooltip.add(Text.literal("Sneak + right-click a TV to pair").formatted(Formatting.GRAY));
        }
    }
}
