package com.pixeltv.block;

import com.mojang.serialization.MapCodec;
import com.pixeltv.PixelTv;
import com.pixeltv.registry.ModRegistry;
import net.minecraft.block.Block;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.Blocks;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityTicker;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.DirectionProperty;
import net.minecraft.state.property.IntProperty;
import net.minecraft.state.property.Properties;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.ItemActionResult;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;
import net.minecraft.world.WorldAccess;
import org.jetbrains.annotations.Nullable;

/**
 * The TV: a 3-wide, 2-tall multiblock (like a bed, but six parts).
 * The bottom-middle part (col 1, row 0) is the "master" and holds the {@link TvBlockEntity};
 * the other five parts just forward clicks to it. Everything visible is drawn by the
 * block entity renderer so the panel can be tilted to any angle.
 */
public class TvBlock extends BlockWithEntity {
    public static final MapCodec<TvBlock> CODEC = createCodec(TvBlock::new);
    public static final DirectionProperty FACING = Properties.HORIZONTAL_FACING;
    public static final IntProperty COL = IntProperty.of("col", 0, 2);
    public static final IntProperty ROW = IntProperty.of("row", 0, 1);

    public TvBlock(Settings settings) {
        super(settings);
        setDefaultState(getStateManager().getDefaultState()
                .with(FACING, Direction.NORTH).with(COL, 1).with(ROW, 0));
    }

    @Override
    protected MapCodec<? extends BlockWithEntity> getCodec() {
        return CODEC;
    }

    @Override
    protected void appendProperties(StateManager.Builder<Block, BlockState> builder) {
        builder.add(FACING, COL, ROW);
    }

    // ------------------------------------------------------------------ structure helpers

    /** The viewer's right-hand side when looking at the screen. */
    public static Direction rightOf(Direction facing) {
        return facing.rotateYCounterclockwise();
    }

    public static boolean isMaster(BlockState state) {
        return state.get(COL) == 1 && state.get(ROW) == 0;
    }

    public static BlockPos masterPos(BlockState state, BlockPos pos) {
        Direction right = rightOf(state.get(FACING));
        return pos.offset(right, 1 - state.get(COL)).down(state.get(ROW));
    }

    public static BlockPos partPos(BlockPos master, Direction facing, int col, int row) {
        return master.offset(rightOf(facing), col - 1).up(row);
    }

    // ------------------------------------------------------------------ placement / breaking

    @Nullable
    @Override
    public BlockState getPlacementState(ItemPlacementContext ctx) {
        Direction facing = ctx.getHorizontalPlayerFacing().getOpposite();
        BlockPos master = ctx.getBlockPos();
        World world = ctx.getWorld();
        for (int col = 0; col < 3; col++) {
            for (int row = 0; row < 2; row++) {
                BlockPos p = partPos(master, facing, col, row);
                if (p.getY() >= world.getTopY() || !world.getWorldBorder().contains(p)) return null;
                if (!world.getBlockState(p).canReplace(ctx)) return null;
            }
        }
        return getDefaultState().with(FACING, facing).with(COL, 1).with(ROW, 0);
    }

    @Override
    public void onPlaced(World world, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.onPlaced(world, pos, state, placer, stack);
        if (world.isClient) return;
        Direction facing = state.get(FACING);
        for (int col = 0; col < 3; col++) {
            for (int row = 0; row < 2; row++) {
                if (col == 1 && row == 0) continue;
                world.setBlockState(partPos(pos, facing, col, row),
                        state.with(COL, col).with(ROW, row), Block.NOTIFY_ALL);
            }
        }
        if (placer instanceof PlayerEntity player && world.getBlockEntity(pos) instanceof TvBlockEntity tv) {
            tv.setOwner(player);
        }
    }

    /**
     * Only the master part has a loot entry. When any part breaks, the others follow through
     * neighbour updates, and the master drops the TV. In creative mode we remove the master
     * silently first so breaking a TV doesn't hand you a free one.
     */
    @Override
    public BlockState onBreak(World world, BlockPos pos, BlockState state, PlayerEntity player) {
        if (!world.isClient && player.isCreative() && !isMaster(state)) {
            BlockPos master = masterPos(state, pos);
            if (world.getBlockState(master).isOf(this)) {
                world.setBlockState(master, Blocks.AIR.getDefaultState(), Block.NOTIFY_ALL | Block.SKIP_DROPS);
            }
        }
        return super.onBreak(world, pos, state, player);
    }

    /** If a neighbouring part of this TV disappears, this part disappears too (only the master part has a loot entry, so you get exactly one TV back). */
    @Override
    public BlockState getStateForNeighborUpdate(BlockState state, Direction direction, BlockState neighborState,
                                                   WorldAccess world, BlockPos pos, BlockPos neighborPos) {
        Direction facing = state.get(FACING);
        Direction right = rightOf(facing);
        int col = state.get(COL), row = state.get(ROW);
        int expCol = col, expRow = row;
        boolean structural = false;
        if (direction == right && col < 2) { expCol = col + 1; structural = true; }
        else if (direction == right.getOpposite() && col > 0) { expCol = col - 1; structural = true; }
        else if (direction == Direction.UP && row == 0) { expRow = 1; structural = true; }
        else if (direction == Direction.DOWN && row == 1) { expRow = 0; structural = true; }

        if (structural && !(neighborState.isOf(this)
                && neighborState.get(FACING) == facing
                && neighborState.get(COL) == expCol
                && neighborState.get(ROW) == expRow)) {
            return Blocks.AIR.getDefaultState();
        }
        return super.getStateForNeighborUpdate(state, direction, neighborState, world, pos, neighborPos);
    }

    // ------------------------------------------------------------------ interaction

    @Override
    public ActionResult onUse(BlockState state, World world, BlockPos pos, PlayerEntity player, BlockHitResult hit) {
        if (world.isClient) PixelTv.clientHooks.openTvMenu(masterPos(state, pos));
        return ActionResult.success(world.isClient);
    }

    @Override
    public ItemActionResult onUseWithItem(ItemStack stack, BlockState state, World world, BlockPos pos,
                                             PlayerEntity player, Hand hand, BlockHitResult hit) {
        if (stack.isOf(ModRegistry.REMOTE)) {
            // Pointing the remote at the TV goes straight to "watching" mode.
            if (world.isClient) PixelTv.clientHooks.openRemote(masterPos(state, pos));
            return ItemActionResult.success(world.isClient);
        }
        return ItemActionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    // ------------------------------------------------------------------ shapes

    @Override
    public VoxelShape getOutlineShape(BlockState state, BlockView world, BlockPos pos, ShapeContext context) {
        Direction facing = state.get(FACING);
        int row = state.get(ROW);
        BlockPos master = masterPos(state, pos);
        float tilt = 0;
        boolean wall = true;
        BlockEntity be = world.getBlockEntity(master);
        if (be instanceof TvBlockEntity tv) {
            tilt = tv.getState().tilt;
        }
        try {
            wall = TvGeometry.isWallMounted(world, master, facing);
        } catch (RuntimeException ignored) {
            // Some BlockViews (chunk builders) can't answer neighbour queries; fall back to wall-mounted.
        }
        float back = wall ? TvGeometry.WALL_BACK_Z : TvGeometry.STAND_BACK_Z;
        float y0 = row * 16f, y1 = row * 16f + 16f;
        float bodyY0 = Math.max(y0, TvGeometry.BODY_BOTTOM);
        float forward = Math.max(TvGeometry.forwardAt(bodyY0, tilt), TvGeometry.forwardAt(y1, tilt));
        float zFront = Math.min(16f, back + TvGeometry.BODY_DEPTH + forward + 0.5f);
        float zBack = wall ? 0f : back - 0.5f;
        float yBottom = row == 0 ? (wall ? TvGeometry.BODY_BOTTOM : 0f) : y0;
        return rotated(facing, 0, yBottom - y0, zBack, 16, 16, zFront);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockView world, BlockPos pos, ShapeContext context) {
        return getOutlineShape(state, world, pos, context);
    }

    @Override
    public VoxelShape getCullingShape(BlockState state, BlockView world, BlockPos pos) {
        return VoxelShapes.empty();
    }

    /** A box given in the TV's frame (z = 0 at the wall) rotated into block coordinates. */
    private static VoxelShape rotated(Direction facing, float x0, float y0, float z0, float x1, float y1, float z1) {
        // Frame for SOUTH-facing TVs: wall at z=0 (north side), screen faces +z, viewer's right = +x.
        double ax, az, bx, bz;
        switch (facing) {
            case NORTH -> { ax = 16 - x1; bx = 16 - x0; az = 16 - z1; bz = 16 - z0; }
            case EAST -> { ax = z0; bx = z1; az = 16 - x1; bz = 16 - x0; }
            case WEST -> { ax = 16 - z1; bx = 16 - z0; az = x0; bz = x1; }
            default -> { ax = x0; bx = x1; az = z0; bz = z1; }
        }
        return Block.createCuboidShape(ax, y0, az, bx, y1, bz);
    }

    // ------------------------------------------------------------------ block entity

    @Override
    public BlockRenderType getRenderType(BlockState state) {
        // The block entity renderer draws the whole TV (so it can tilt freely).
        return BlockRenderType.INVISIBLE;
    }

    @Nullable
    @Override
    public BlockEntity createBlockEntity(BlockPos pos, BlockState state) {
        return isMaster(state) ? new TvBlockEntity(pos, state) : null;
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(World world, BlockState state, BlockEntityType<T> type) {
        if (world.isClient || !isMaster(state)) return null;
        return validateTicker(type, ModRegistry.TV_BLOCK_ENTITY, TvBlockEntity::serverTick);
    }
}
