package com.pixeltv.client;

import com.pixeltv.ClientHooks;
import com.pixeltv.PixelTv;
import com.pixeltv.block.TvBlock;
import com.pixeltv.block.TvBlockEntity;
import com.pixeltv.client.camera.TvZoom;
import com.pixeltv.client.mcef.McefGate;
import com.pixeltv.client.render.ScreenFx;
import com.pixeltv.client.render.TvRenderer;
import com.pixeltv.client.render.WorldCapture;
import com.pixeltv.client.screen.TvControlScreen;
import com.pixeltv.client.screen.TvMenuScreen;
import com.pixeltv.net.Payloads;
import com.pixeltv.registry.ModRegistry;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientBlockEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.block.entity.BlockEntityRendererFactories;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.GlobalPos;
import net.minecraft.util.math.Vec3d;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

public class PixelTvClient implements ClientModInitializer {
    private static boolean mcef = false;
    private static KeyBinding remoteKey;

    /** Whether the MCEF mod (in-game Chromium) is installed and started. */
    public static boolean hasMcef() {
        return mcef;
    }

    @Override
    public void onInitializeClient() {
        ClientConfig.load();
        mcef = FabricLoader.getInstance().isModLoaded("mcef");
        if (mcef) {
            try {
                McefGate.init();
            } catch (Throwable t) {
                PixelTv.LOGGER.error("Couldn't hook into MCEF; TVs will show a placeholder picture", t);
                mcef = false;
            }
        } else {
            PixelTv.LOGGER.warn("MCEF is not installed: TVs work, but can't show a picture. Get it at https://modrinth.com/mod/mcef");
        }

        // New releases from GitHub: TV screens update live, the jar is swapped when Minecraft closes.
        try {
            com.pixeltv.client.update.ClientUpdater.init();
        } catch (Throwable t) {
            PixelTv.LOGGER.warn("JudeTV updater couldn't start", t);
        }

        BlockEntityRendererFactories.register(ModRegistry.TV_BLOCK_ENTITY, TvRenderer::new);
        PixelTv.clientHooks = new Hooks();

        // The server asks which JudeTV we have while we connect (too old = turned away with how to update).
        net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking.registerGlobalReceiver(
                com.pixeltv.net.VersionCheck.QueryS2C.ID, (payload, context) -> context.responseSender().sendPacket(
                        new com.pixeltv.net.VersionCheck.ReplyC2S(com.pixeltv.update.Updates.installedVersion())));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.ClockPongS2C.ID,
                (p, ctx) -> ClientClock.onPong(p.clientMs(), p.serverMs()));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.WebInputS2C.ID, (p, ctx) -> TvClientManager.onWebInput(p));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.FullStateS2C.ID, (p, ctx) -> {
            TvBlockEntity be = TvClientManager.get(p.pos());
            if (be != null) be.applyFullState(p.nbt());
        });

        ClientBlockEntityEvents.BLOCK_ENTITY_LOAD.register((be, world) -> {
            if (be instanceof TvBlockEntity tv) TvClientManager.track(tv);
        });
        ClientBlockEntityEvents.BLOCK_ENTITY_UNLOAD.register((be, world) -> {
            if (be instanceof TvBlockEntity tv) TvClientManager.untrack(tv);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            TvClientManager.clear();
            ClientClock.reset();
            TvZoom.stop();
        }));

        // Picture quality: mipmaps are rebuilt at most once per rendered frame.
        WorldRenderEvents.START.register(ctx -> {
            ScreenFx.newFrame();
            TvClientManager.onFrame();
        });
        // Remember the camera so "Zoom to TV" can dim everything around the screen.
        WorldRenderEvents.LAST.register(ctx -> WorldCapture.capture(ctx.positionMatrix(), ctx.projectionMatrix(), ctx.camera().getPos()));
        // No black selection outline over the TV (the crack overlay still shows while you mine it).
        WorldRenderEvents.BEFORE_BLOCK_OUTLINE.register((ctx, hit) -> {
            if (!(hit instanceof BlockHitResult bhr) || hit.getType() != HitResult.Type.BLOCK) return true;
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.world == null || !(mc.world.getBlockState(bhr.getBlockPos()).getBlock() instanceof TvBlock)) return true;
            return mc.interactionManager != null && mc.interactionManager.isBreakingBlock();
        });

        remoteKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.pixeltv.remote", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_U, "key.categories.pixeltv"));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            TvClientManager.tick(client);
            TvZoom.tick(client);
            while (remoteKey.wasPressed()) {
                BlockPos tv = lookedAtTv(client);
                if (tv == null) tv = nearestTv(client, 32);
                if (tv != null) client.setScreen(new TvControlScreen(tv, TvControlScreen.Mode.REMOTE));
                else if (client.player != null) client.player.sendMessage(Text.literal("No JudeTV nearby").formatted(Formatting.GRAY), true);
            }
        });
    }

    @Nullable
    static BlockPos lookedAtTv(MinecraftClient client) {
        if (client.world == null || !(client.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return null;
        BlockState st = client.world.getBlockState(hit.getBlockPos());
        return st.getBlock() instanceof TvBlock ? TvBlock.masterPos(st, hit.getBlockPos()) : null;
    }

    @Nullable
    static BlockPos nearestTv(MinecraftClient client, double maxDistance) {
        if (client.player == null || client.world == null) return null;
        Vec3d eye = client.player.getEyePos();
        BlockPos best = null;
        double bestD = maxDistance * maxDistance;
        for (BlockPos p : TvClientManager.trackedPositions()) {
            double d = Vec3d.ofCenter(p).squaredDistanceTo(eye);
            if (d < bestD) {
                bestD = d;
                best = p;
            }
        }
        return best;
    }

    private static final class Hooks implements ClientHooks {
        @Override
        public void openTvMenu(BlockPos master) {
            MinecraftClient.getInstance().setScreen(new TvMenuScreen(master));
        }

        @Override
        public void openRemote(BlockPos master) {
            MinecraftClient.getInstance().setScreen(new TvControlScreen(master, TvControlScreen.Mode.REMOTE));
        }

        @Override
        public void openRemoteFromItem(ItemStack remote) {
            MinecraftClient client = MinecraftClient.getInstance();
            if (client.player == null || client.world == null) return;
            GlobalPos linked = remote.get(ModRegistry.LINKED_TV);
            BlockPos target = null;
            if (linked != null && linked.dimension().equals(client.world.getRegistryKey())
                    && TvClientManager.get(linked.pos()) != null
                    && client.player.squaredDistanceTo(Vec3d.ofCenter(linked.pos())) < 64 * 64) {
                target = linked.pos();
            }
            if (target == null) target = lookedAtTv(client);
            if (target == null) target = nearestTv(client, 32);
            if (target != null) {
                client.setScreen(new TvControlScreen(target, TvControlScreen.Mode.REMOTE));
            } else {
                client.player.sendMessage(Text.literal("No TV in range. Sneak + right-click a TV to pair this remote.")
                        .formatted(Formatting.GRAY), true);
            }
        }

        @Override
        public void onTvStateChanged(TvBlockEntity tv) {
            TvClientManager.onStateChanged(tv);
        }
    }
}
