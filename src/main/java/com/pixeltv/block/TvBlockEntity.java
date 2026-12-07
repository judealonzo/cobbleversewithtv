package com.pixeltv.block;

import com.pixeltv.PixelTv;
import com.pixeltv.config.ServerConfig;
import com.pixeltv.registry.ModRegistry;
import com.pixeltv.tv.TvOs;
import com.pixeltv.tv.TvState;
import com.pixeltv.tv.TvApps;
import com.pixeltv.tv.VideoEntry;
import com.pixeltv.tv.WeatherInfo;
import com.pixeltv.tv.WorldWeather;
import net.minecraft.server.world.ServerWorld;
import com.pixeltv.youtube.YouTubeService;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.listener.ClientPlayPacketListener;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.BlockEntityUpdateS2CPacket;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Holds the {@link TvState} for one TV and is its only writer (on the server).
 * <p>
 * <b>Sync:</b> every change calls {@link #changed}, which uses the vanilla block-entity update
 * packet to push the new state to every player who can see this chunk. Players who arrive
 * later get the full state with the chunk. Big lists (search results, history) are only resent
 * when they change; if a client ever notices it missed one it asks for a full resync.
 */
public class TvBlockEntity extends BlockEntity implements TvOs.Host {
    private final TvState state = new TvState();

    /** Server only: whether the next update packet must carry the big lists. */
    private boolean contentDirty = true;
    private int updatesSinceContent = 0;
    private int contentRev = 0;
    private long searchAt = 0;
    private int searchSeq = 0;
    private int shelvesPending = 0;
    private long shelvesFetchedAt = 0;

    /** Client only: set when we notice we've missed a content update. */
    public boolean needsResync = false;
    /** Client only: last content revision we received. */
    private int clientContentRev = -1;

    public TvBlockEntity(BlockPos pos, BlockState blockState) {
        super(ModRegistry.TV_BLOCK_ENTITY, pos, blockState);
    }

    public TvState getState() {
        return state;
    }

    // ================================================================== TvOs.Host

    @Override
    public TvState state() {
        return state;
    }

    @Override
    public long now() {
        return System.currentTimeMillis();
    }

    /** Publish a change to every player near the TV. */
    public void changed(boolean content) {
        state.rev++;
        if (content) {
            contentDirty = true;
            contentRev++;
        }
        markDirty();
        if (world != null && !world.isClient) {
            world.updateListeners(pos, getCachedState(), getCachedState(), Block.NOTIFY_LISTENERS);
        }
    }

    public void apply(TvOs.Result r) {
        if (r.changed() || r.content()) changed(r.content());
    }

    public void setOwner(PlayerEntity player) {
        state.owner = player.getUuid();
        state.ownerName = player.getName().getString();
        changed(false);
    }

    public boolean isAdmin(ServerPlayerEntity player) {
        return state.owner == null || state.owner.equals(player.getUuid()) || player.hasPermissionLevel(2);
    }

    public boolean canControl(ServerPlayerEntity player) {
        return !state.locked || isAdmin(player);
    }

    public TvOs.Actor actor(ServerPlayerEntity player) {
        return new TvOs.Actor(player.getName().getString(), player.getUuid(), isAdmin(player));
    }

    @Override
    public void tiltChanged() {
        // Hitboxes read the tilt straight from this block entity; nothing else to do.
    }

    @Override
    public void requestWeather() {
        if (!(world instanceof ServerWorld sw)) return;
        WeatherInfo w = WorldWeather.read(sw, pos, now());
        state.weather = w;
        changed(false);
    }

    @Override
    public void scheduleSearch() {
        searchAt = now() + 700;
    }

    @Override
    public void requestSearch(String query, boolean append, boolean focusResults) {
        MinecraftServer server = world == null ? null : world.getServer();
        if (server == null || query == null || query.isBlank()) return;
        int seq = ++searchSeq;
        searchAt = 0;
        String continuation = append ? state.searchContinuation : null;
        if (append && (continuation == null || continuation.isEmpty())) return;
        state.searchStatus = "loading";
        if (!append) state.searchedQuery = query;
        changed(false);
        YouTubeService.search(query, continuation).whenComplete((page, error) -> server.execute(() -> {
            if (isRemoved() || seq != searchSeq) return;
            if (error != null || page == null) {
                PixelTv.LOGGER.warn("YouTube search for '{}' failed: {}", query, error == null ? "no data" : error.getMessage());
                state.searchStatus = "error";
                changed(false);
                return;
            }
            if (append) {
                for (VideoEntry v : page.videos()) {
                    boolean dup = state.results.stream().anyMatch(r -> r.id().equals(v.id()));
                    if (!dup && state.results.size() < 150) state.results.add(v);
                }
            } else {
                state.results = new ArrayList<>(page.videos());
                state.resultIndex = 0;
                if (focusResults && !state.results.isEmpty()) state.searchInResults = true;
            }
            state.searchContinuation = page.continuation() == null ? "" : page.continuation();
            state.searchStatus = "done";
            changed(true);
        }));
    }

    @Override
    public void requestShelves(boolean force) {
        MinecraftServer server = world == null ? null : world.getServer();
        if (server == null || shelvesPending > 0) return;
        ServerConfig cfg = ServerConfig.get();
        List<ServerConfig.ShelfDef> defs = cfg.homeShelves.subList(0, Math.min(cfg.homeShelves.size(), TvState.MAX_SHELVES));
        boolean stale = now() - shelvesFetchedAt > Math.max(1, cfg.cacheMinutes) * 60_000L
                || state.shelves.size() != defs.size()
                || state.shelves.stream().anyMatch(s -> s.items().isEmpty());
        if (!force && !stale) return;

        List<TvState.Shelf> shelves = new ArrayList<>();
        for (int i = 0; i < defs.size(); i++) {
            ServerConfig.ShelfDef d = defs.get(i);
            List<VideoEntry> old = i < state.shelves.size() ? state.shelves.get(i).items() : List.of();
            shelves.add(new TvState.Shelf(d.title, d.query, old, old.isEmpty() ? "loading" : "done"));
        }
        state.shelves = shelves;
        changed(true);
        shelvesPending = defs.size();
        for (int i = 0; i < defs.size(); i++) {
            final int index = i;
            ServerConfig.ShelfDef d = defs.get(i);
            YouTubeService.search(d.query, null).whenComplete((page, error) -> server.execute(() -> {
                shelvesPending--;
                if (shelvesPending <= 0) shelvesFetchedAt = now();
                if (isRemoved() || index >= state.shelves.size()) return;
                TvState.Shelf cur = state.shelves.get(index);
                if (error != null || page == null) {
                    state.shelves.set(index, new TvState.Shelf(cur.title(), cur.query(), cur.items(), cur.items().isEmpty() ? "error" : "done"));
                } else {
                    List<VideoEntry> items = page.videos().subList(0, Math.min(page.videos().size(), 20));
                    state.shelves.set(index, new TvState.Shelf(cur.title(), cur.query(), new ArrayList<>(items), "done"));
                }
                changed(true);
            }));
        }
    }

    @Override
    public void requestDetails(String videoId) {
        MinecraftServer server = world == null ? null : world.getServer();
        if (server == null) return;
        YouTubeService.details(videoId).whenComplete((v, error) -> server.execute(() -> {
            if (isRemoved() || v == null || state.video == null || !state.video.id().equals(videoId)) return;
            setDuration(videoId, v.durationSec(), v.live());
        }));
    }

    /** Fills in a video's length once we know it (from YouTube or from a player's browser). */
    public void setDuration(String videoId, int seconds, boolean live) {
        if (state.video == null || !state.video.id().equals(videoId) || state.video.durationSec() > 0) return;
        if (seconds <= 0 && !live) return;
        state.video = new VideoEntry(state.video.id(), state.video.title(), state.video.channel(),
                live ? 0 : seconds, state.video.views(), state.video.age(), live);
        for (int i = 0; i < state.queue.size(); i++) {
            if (state.queue.get(i).id().equals(videoId)) state.queue.set(i, state.video);
        }
        changed(true);
    }

    // ================================================================== ticking

    public static void serverTick(World world, BlockPos pos, BlockState st, TvBlockEntity be) {
        be.apply(TvOs.tick(be));
        // Keep the Weather app live while someone has it open (every 5 seconds).
        if (be.state.powered && be.state.screen == TvState.Screen.APP && TvApps.WEATHER.equals(be.state.appId)
                && world.getTime() % 100 == 0 && world instanceof ServerWorld sw) {
            be.state.weather = WorldWeather.read(sw, pos, be.now());
            be.changed(false);
        }
        // Website apps: if the player leading the page left or went quiet, let someone else lead.
        if (be.state.webLeader != null && world.getTime() % 20 == 7 && world instanceof ServerWorld sw2) {
            ServerPlayerEntity leader = sw2.getServer().getPlayerManager().getPlayer(be.state.webLeader);
            boolean here = leader != null && leader.getWorld() == world
                    && leader.squaredDistanceTo(net.minecraft.util.math.Vec3d.ofCenter(pos)) < 64 * 64;
            be.apply(TvOs.webLeaderCheck(be, here));
        }
        if (be.searchAt > 0 && be.now() >= be.searchAt) {
            be.searchAt = 0;
            String q = be.state.searchText.strip();
            if (q.length() >= 2 && !q.equals(be.state.searchedQuery)) be.requestSearch(q, false, false);
        }
    }

    // ================================================================== saving & syncing

    @Override
    public void writeNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registryLookup) {
        super.writeNbt(nbt, registryLookup);
        state.writeNbt(nbt, true);
    }

    @Override
    public void readNbt(NbtCompound nbt, RegistryWrapper.WrapperLookup registryLookup) {
        super.readNbt(nbt, registryLookup);
        boolean hasContent = nbt.contains("content");
        int incomingContentRev = nbt.getInt("contentRev");
        state.readNbt(nbt);
        if (hasContent) {
            clientContentRev = incomingContentRev;
        } else if (world != null && world.isClient && incomingContentRev != clientContentRev) {
            needsResync = true;
        }
        if (world != null && world.isClient) PixelTv.clientHooks.onTvStateChanged(this);
    }

    /** Lets the client apply a full-state resync packet. */
    public void applyFullState(NbtCompound nbt) {
        state.readNbt(nbt);
        clientContentRev = nbt.getInt("contentRev");
        needsResync = false;
        PixelTv.clientHooks.onTvStateChanged(this);
    }

    public NbtCompound createFullStateNbt() {
        NbtCompound n = new NbtCompound();
        state.writeNbt(n, true);
        n.putInt("contentRev", contentRev);
        return n;
    }

    private NbtCompound createSyncNbt() {
        NbtCompound n = new NbtCompound();
        // Re-send the lists when they changed, plus every 40th update as a safety net.
        boolean withContent = contentDirty || ++updatesSinceContent >= 40;
        state.writeNbt(n, withContent);
        n.putInt("contentRev", contentRev);
        if (withContent) {
            contentDirty = false;
            updatesSinceContent = 0;
        }
        return n;
    }

    @Nullable
    @Override
    public Packet<ClientPlayPacketListener> toUpdatePacket() {
        return BlockEntityUpdateS2CPacket.create(this, (be, registries) -> ((TvBlockEntity) be).createSyncNbt());
    }

    @Override
    public NbtCompound toInitialChunkDataNbt(RegistryWrapper.WrapperLookup registryLookup) {
        return createFullStateNbt();
    }
}
