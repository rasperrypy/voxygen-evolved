package com.ethan.voxyworldgenv2.core;

import com.ethan.voxyworldgenv2.VoxyWorldGenV2;
import com.ethan.voxyworldgenv2.integration.C2meIntegration;
import com.ethan.voxyworldgenv2.integration.VoxyIntegration;
import com.ethan.voxyworldgenv2.integration.tellus.TellusIntegration;
import com.ethan.voxyworldgenv2.mixin.MinecraftServerAccess;

import com.ethan.voxyworldgenv2.mixin.ServerChunkCacheMixin;
import com.ethan.voxyworldgenv2.network.NetworkHandler;
import com.ethan.voxyworldgenv2.stats.GenerationStats;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;

import java.util.UUID;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.ArrayList;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class ChunkGenerationManager {
    private static final ChunkGenerationManager INSTANCE = new ChunkGenerationManager();
    
    private static class DimensionState {
        final ServerLevel level;
        final LongSet completedChunks = LongSets.synchronize(new LongOpenHashSet());
        final LongSet trackedChunks = LongSets.synchronize(new LongOpenHashSet());
        final DistanceGraph distanceGraph = new DistanceGraph();
        final Set<Long> trackedBatches = ConcurrentHashMap.newKeySet();
        final AtomicInteger remainingInRadius = new AtomicInteger(0);
        boolean tellusActive = false;
        boolean loaded = false;

        DimensionState(ServerLevel level) {
            this.level = level;
        }
    }

    private final Map<ResourceKey<Level>, DimensionState> dimensionStates = new ConcurrentHashMap<>();
    
    // global state
    private final AtomicInteger activeTaskCount = new AtomicInteger(0);
    private final GenerationStats stats = new GenerationStats();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean configReloadScheduled = new AtomicBoolean(false);
    
    // components
    private final TpsMonitor tpsMonitor = new TpsMonitor();
    private AdjustableSemaphore throttle;
    private final Object capacityMonitor = new Object();
    private MinecraftServer server;
    private ResourceKey<Level> currentDimensionKey = null;
    private ServerLevel currentLevel = null;
    private final java.util.Map<java.util.UUID, ChunkPos> lastPlayerPositions = new java.util.concurrent.ConcurrentHashMap<>();
    private java.util.function.BooleanSupplier pauseCheck = () -> false;

    // worker
    private Thread workerThread;
    private final AtomicBoolean workerRunning = new AtomicBoolean(false);
    
    // c2me compatibility - queue ticket operations to process at safe time
    private record TicketOp(ServerLevel level, ChunkPos pos, boolean add) {}

    /** Semaphore whose in-flight limit can also be lowered on config reload. */
    private static final class AdjustableSemaphore extends Semaphore {
        AdjustableSemaphore(int permits) { super(permits); }
        void shrink(int reduction) { super.reducePermits(reduction); }
    }
    private final ConcurrentLinkedQueue<TicketOp> pendingTicketOps = new ConcurrentLinkedQueue<>();

    private ChunkGenerationManager() {}
    
    public static ChunkGenerationManager getInstance() {
        return INSTANCE;
    }

    private DimensionState getOrSetupState(ServerLevel level) {
        return dimensionStates.computeIfAbsent(level.dimension(), k -> {
            DimensionState state = new DimensionState(level);
            // Only use the direct Tellus -> Rust -> Voxy builder when the whole
            // fast path (Tellus, Voxy jar and native core) is available.
            // Otherwise fall back to Minecraft's normal generator tickets.
            state.tellusActive = TellusIntegration.isTellusWorld(level)
                    && TellusIntegration.isFastPathAvailable();
            return state;
        });
    }

    public ServerLevel getCurrentLevel() {
        return currentLevel;
    }
    
    public void initialize(MinecraftServer server) {
        this.server = server;
        this.running.set(true);
        // unpaused by default
        this.pauseCheck = () -> false; 
        Config.load();
        int effectiveTasks = effectiveMaxActiveTasks();
        this.throttle = new AdjustableSemaphore(effectiveTasks);
        C2meIntegration.logStartupStatus(effectiveTasks);
        startWorker();
        VoxyWorldGenV2.LOGGER.info("Voxygen Evolved generation manager initialized");
    }
    
    public void shutdown() {
        running.set(false);
        synchronized (capacityMonitor) { capacityMonitor.notifyAll(); }
        stopWorker();
        TellusIntegration.shutdown();
        
        for (var entry : dimensionStates.entrySet()) {
            DimensionState state = entry.getValue();
            if (state.loaded) {
                ChunkPersistence.save(state.level, entry.getKey(), state.completedChunks);
            }
        }
        
        dimensionStates.clear();
        pendingTicketOps.clear();
        server = null;
        stats.reset();
        com.ethan.voxyworldgenv2.stats.NativeStats.reset();
        activeTaskCount.set(0);
        tpsMonitor.reset();
        currentDimensionKey = null;
        currentLevel = null;
        lastPlayerPositions.clear();
    }

    private void startWorker() {
        if (workerRunning.getAndSet(true)) return;
        workerThread = new Thread(this::workerLoop, "Voxy-WorldGen-Worker");
        workerThread.setDaemon(true);
        workerThread.start();
    }

    private void stopWorker() {
        workerRunning.set(false);
        if (workerThread != null) {
            workerThread.interrupt();
            try {
                // wait up to 5 seconds for worker to die
                workerThread.join(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            workerThread = null;
        }
    }

    private void workerLoop() {
        while (workerRunning.get() && running.get()) {
            try {
                // Capture the server for this iteration: shutdown() clears the field while
                // already scheduled server tasks may still run and complete futures.
                final MinecraftServer activeServer = this.server;
                if (!Config.DATA.enabled || activeServer == null) { Thread.sleep(100); continue; }
                if (!VoxyIntegration.isVoxyRenderingEnabled()) { Thread.sleep(500); continue; }
                if (tpsMonitor.isThrottled() || pauseCheck.getAsBoolean()) { Thread.sleep(200); continue; }

                var players = new ArrayList<>(PlayerTracker.getInstance().getPlayers());
                if (players.isEmpty()) { Thread.sleep(1000); continue; }

                // Never select a batch until a permit is free. Acquired permits are
                // submitted to the server immediately and never held while waiting.
                if (throttle.availablePermits() == 0) {
                    synchronized (capacityMonitor) {
                        if (throttle.availablePermits() == 0) capacityMonitor.wait(50L);
                    }
                    continue;
                }

                List<ChunkPos> batch = null;
                DimensionState activeState = null;
                for (ServerPlayer player : players) {
                    DimensionState ds = getOrSetupState((ServerLevel) player.level());
                    int radius = ds.tellusActive ? Math.max(Config.DATA.generationRadius, 128) : Config.DATA.generationRadius;
                    batch = ds.distanceGraph.findWork(player.chunkPosition(), radius, ds.trackedBatches);
                    if (batch != null) { activeState = ds; break; }
                }

                if (batch == null) {
                    // if no generation work, try to catch up on syncing for any player
                    boolean workDispatched = false;
                    for (ServerPlayer player : players) {
                        var synced = PlayerTracker.getInstance().getSyncedChunks(player.getUUID());
                        if (synced == null) continue;
                        DimensionState ds = getOrSetupState((ServerLevel) player.level());
                        if (!NetworkHandler.needsClientSync(player, ds.level)) continue;
                        int radius = ds.tellusActive ? Math.max(Config.DATA.generationRadius, 128) : Config.DATA.generationRadius;
                        List<ChunkPos> syncBatch = new ArrayList<>();
                        ds.distanceGraph.collectCompletedInRange(player.chunkPosition(), radius, synced, syncBatch, 64);
                        if (!syncBatch.isEmpty()) {
                            workDispatched = true;
                            final List<ChunkPos> finalSyncBatch = new ArrayList<>(syncBatch);
                            final ServerLevel level = ds.level;
                            final UUID playerUUID = player.getUUID();
                            for (ChunkPos syncPos : finalSyncBatch) synced.add(syncPos.toLong());
                            activeServer.execute(() -> {
                                ServerPlayer p = activeServer.getPlayerList().getPlayer(playerUUID);
                                if (p != null) {
                                    for (ChunkPos syncPos : finalSyncBatch) {
                                        LevelChunk c = level.getChunkSource().getChunk(syncPos.x, syncPos.z, false);
                                        if (c != null) NetworkHandler.sendLODData(p, c);
                                    }
                                }
                            });
                            break;
                        }
                    }
                    if (workDispatched) { Thread.sleep(10); continue; }
                    Thread.sleep(100);
                    continue;
                }

                final DimensionState finalState = activeState;
                List<ChunkPos> preFiltered = new ArrayList<>(batch.size());
                for (ChunkPos pos : batch) {
                    long key = pos.toLong();
                    if (finalState.trackedChunks.contains(key)) continue;
                    if (finalState.completedChunks.contains(key)) onSuccess(finalState, pos);
                    else preFiltered.add(pos);
                }
                if (preFiltered.isEmpty()) {
                    releaseBatchIfIdle(finalState, batch.get(0));
                    continue;
                }

                List<ChunkPos> readyToGenerate = new ArrayList<>(Math.min(preFiltered.size(), 16));
                boolean aborted = false;
                for (ChunkPos pos : preFiltered) {
                    boolean acquired = false;
                    while (workerRunning.get() && running.get()) {
                        if (tpsMonitor.isThrottled() || pauseCheck.getAsBoolean()) { aborted = true; break; }
                        try {
                            if (throttle.tryAcquire(50L, java.util.concurrent.TimeUnit.MILLISECONDS)) { acquired = true; break; }
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            aborted = true;
                            break;
                        }
                    }
                    if (!acquired) { aborted = true; break; }
                    if (!finalState.trackedChunks.add(pos.toLong())) { throttle.release(); continue; }
                    activeTaskCount.incrementAndGet();
                    stats.incrementQueued();

                    if (finalState.tellusActive) {
                        TellusIntegration.enqueueGenerate(finalState.level, pos, () -> {
                            onSuccess(finalState, pos);
                            completeTask(finalState, pos);
                        });
                        continue;
                    }

                    readyToGenerate.add(pos);
                    // Submit immediately when a full batch is collected or the limiter is
                    // exhausted. Acquired work must never wait for more permits.
                    if (readyToGenerate.size() >= 16 || throttle.availablePermits() == 0) {
                        submitGeneration(activeServer, finalState, new ArrayList<>(readyToGenerate));
                        readyToGenerate.clear();
                    }
                }
                if (!readyToGenerate.isEmpty()) {
                    submitGeneration(activeServer, finalState, readyToGenerate);
                }
                if (aborted) {
                    // Let findWork pick the remaining chunks of this batch again.
                    releaseBatchIfIdle(finalState, batch.get(0));
                    Thread.sleep(5);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                VoxyWorldGenV2.LOGGER.error("error in worker loop", e);
                try { Thread.sleep(1000); } catch (InterruptedException ignored) {}
            }
        }
    }

    private void submitGeneration(MinecraftServer activeServer, DimensionState finalState, List<ChunkPos> readyToGenerate) {
        activeServer.execute(() -> {
            if (!running.get()) {
                for (ChunkPos pos : readyToGenerate) {
                    if (finalState.trackedChunks.remove(pos.toLong())) {
                        activeTaskCount.decrementAndGet();
                        throttle.release();
                    }
                }
                synchronized (capacityMonitor) { capacityMonitor.notifyAll(); }
                return;
            }
            ServerChunkCache cache = finalState.level.getChunkSource();
            List<ChunkPos> actuallyGenerate = new ArrayList<>();

            for (ChunkPos pos : readyToGenerate) {
                if (finalState.level.hasChunk(pos.x, pos.z)) {
                    LevelChunk existingChunk = finalState.level.getChunk(pos.x, pos.z);
                    if (existingChunk != null && !existingChunk.isEmpty()) {
                        boolean localIngest = VoxyIntegration.ingestChunk(existingChunk);
                        NetworkHandler.broadcastLODData(existingChunk, localIngest);
                    }
                    onSuccess(finalState, pos);
                    completeTask(finalState, pos);
                } else {
                    queueTicketAdd(finalState.level, pos);
                    actuallyGenerate.add(pos);
                }
            }

            if (!actuallyGenerate.isEmpty()) {
                processPendingTickets();
                for (ChunkPos pos : actuallyGenerate) {
                    ((ServerChunkCacheMixin) cache).invokeGetChunkFutureMainThread(pos.x, pos.z, ChunkStatus.FULL, true)
                        .whenCompleteAsync((result, throwable) -> {
                            if (!running.get()) return;
                            if (throwable == null && result != null && result.isSuccess() && result.orElse(null) instanceof LevelChunk chunk) {
                                onSuccess(finalState, pos);
                                if (!chunk.isEmpty()) {
                                    boolean localIngest = VoxyIntegration.ingestChunk(chunk);
                                    NetworkHandler.broadcastLODData(chunk, localIngest);
                                }
                            } else {
                                onFailure(finalState, pos);
                            }
                            cleanupTask(finalState.level, pos);
                        }, activeServer);
                }
            }
        });
    }

    public void tick() {
        if (!running.get() || server == null) return;
        
        processPendingTickets();
        
        if (configReloadScheduled.compareAndSet(true, false)) {
            Config.load();
            updateThrottleCapacity();
            restartScan();
        }
        
        tpsMonitor.tick();
        stats.tick();
        checkPlayerMovement();
        
        // broadcast changes for all active dimensions
        Set<ServerLevel> activeLevels = new HashSet<>();
        for (ServerPlayer player : PlayerTracker.getInstance().getPlayers()) {
            activeLevels.add((ServerLevel) player.level());
        }
        for (ServerLevel level : activeLevels) {
            ChunkUpdateTracker.getInstance().processDirty(level);
        }
    }
    
    private void checkPlayerMovement() {
        var players = PlayerTracker.getInstance().getPlayers();
        if (players.isEmpty()) {
            if (!lastPlayerPositions.isEmpty()) {
                lastPlayerPositions.clear();
            }
            return;
        }

        boolean shouldRescan = false;
        Map<ServerLevel, Integer> levelCounts = new HashMap<>();
        
        for (ServerPlayer player : players) {
            levelCounts.merge((ServerLevel) player.level(), 1, Integer::sum);
            ChunkPos currentPos = player.chunkPosition();
            ChunkPos lastPos = lastPlayerPositions.get(player.getUUID());
            
            if (lastPos == null || distSq(lastPos, currentPos) >= 4) {
                lastPlayerPositions.put(player.getUUID(), currentPos);
                shouldRescan = true;
            }
        }
        
        // majority check for currentLevel - only switch when a candidate strictly exceeds the current level's count...
        ServerLevel majorLevel = currentLevel;
        int maxCount = levelCounts.getOrDefault(currentLevel, 0);
        
        for (var entry : levelCounts.entrySet()) {
            if (entry.getValue() > maxCount) {
                maxCount = entry.getValue();
                majorLevel = entry.getKey();
            }
        }
        
        if (majorLevel != currentLevel && majorLevel != null) {
            setupLevel(majorLevel);
            return;
        }
        
        // clean up players who left
        Set<java.util.UUID> currentPlayerIds = new java.util.HashSet<>();
        for (ServerPlayer p : players) currentPlayerIds.add(p.getUUID());
        if (lastPlayerPositions.size() > currentPlayerIds.size()) {
            lastPlayerPositions.keySet().removeIf(uuid -> !currentPlayerIds.contains(uuid));
            shouldRescan = true;
        }

        if (shouldRescan) {
            restartScan();
        }
    }

    private double distSq(ChunkPos a, ChunkPos b) {
        int dx = a.x - b.x;
        int dz = a.z - b.z;
        return (double) dx * dx + dz * dz;
    }

    private void setupLevel(ServerLevel newLevel) {
        if (currentLevel != null && currentDimensionKey != null) {
            DimensionState oldState = dimensionStates.get(currentDimensionKey);
            if (oldState != null) {
                ChunkPersistence.save(currentLevel, currentDimensionKey, oldState.completedChunks);
            }
        }
        
        currentLevel = newLevel;
        currentDimensionKey = newLevel.dimension();
        DimensionState state = getOrSetupState(newLevel);
        
        if (!state.loaded) {
            if (state.tellusActive) {
                VoxyWorldGenV2.LOGGER.info("tellus world detected for {}, enabling Voxygen Evolved fast generation", currentDimensionKey);
            }
            ChunkPersistence.load(newLevel, currentDimensionKey, state.completedChunks);
            synchronized(state.completedChunks) {
                for (long pos : state.completedChunks) {
                    state.distanceGraph.markChunkCompleted(ChunkPos.getX(pos), ChunkPos.getZ(pos));
                }
            }
            state.loaded = true;
        }
        
        restartScan();
    }
    
    private void restartScan() {
        var players = PlayerTracker.getInstance().getPlayers();
        if (players.isEmpty()) return;
        
        java.util.Map<DimensionState, Integer> maxCounts = new java.util.HashMap<>();
        for (ServerPlayer player : players) {
            DimensionState state = getOrSetupState((ServerLevel) player.level());
            int radius = state.tellusActive ? Math.max(Config.DATA.generationRadius, 128) : Config.DATA.generationRadius;
            int missing = state.distanceGraph.countMissingInRange(player.chunkPosition(), radius);
            maxCounts.merge(state, missing, Math::max);
        }
        
        maxCounts.forEach((state, count) -> state.remainingInRadius.set(count));
    }

    private void updateThrottleCapacity() {
        if (throttle == null) return;
        int target = effectiveMaxActiveTasks();
        int capacity = throttle.availablePermits() + activeTaskCount.get();
        if (target > capacity) {
            throttle.release(target - capacity);
        } else if (target < capacity) {
            throttle.shrink(capacity - target);
        }
        synchronized (capacityMonitor) { capacityMonitor.notifyAll(); }
    }
    
    private void processPendingTickets() {
        TicketOp op;
        java.util.Set<ServerLevel> modifiedLevels = new java.util.HashSet<>();
        while ((op = pendingTicketOps.poll()) != null) {
            ServerChunkCache cache = op.level().getChunkSource();
            if (op.add()) {
                cache.addTicketWithRadius(TicketType.FORCED, op.pos(), 0);
            } else {
                cache.removeTicketWithRadius(TicketType.FORCED, op.pos(), 0);
            }
            modifiedLevels.add(op.level());
        }
        for (ServerLevel level : modifiedLevels) {
            ((ServerChunkCacheMixin) level.getChunkSource()).invokeRunDistanceManagerUpdates();
        }
    }
    
    private void queueTicketAdd(ServerLevel level, ChunkPos pos) {
        pendingTicketOps.add(new TicketOp(level, pos, true));
    }
    
    private void queueTicketRemove(ServerLevel level, ChunkPos pos) {
        pendingTicketOps.add(new TicketOp(level, pos, false));
    }
    
    private void cleanupTask(ServerLevel level, ChunkPos pos) {
        if (server != null) {
            ((MinecraftServerAccess) server).setEmptyTicks(0);
        }
        DimensionState state = dimensionStates.get(level.dimension());
        if (state != null) completeTask(state, pos);
    }

    private void onSuccess(DimensionState state, ChunkPos pos) {
        long key = pos.toLong();
        if (state.completedChunks.add(key)) {
            stats.incrementCompleted();
            state.distanceGraph.markChunkCompleted(pos.x, pos.z);
            state.remainingInRadius.decrementAndGet();
        } else {
            stats.incrementSkipped();
            state.distanceGraph.markChunkCompleted(pos.x, pos.z);
        }
    }
    
    private void onFailure(DimensionState state, ChunkPos pos) {
        stats.incrementFailed();
        state.remainingInRadius.updateAndGet(v -> Math.max(0, v - 1));
    }

    /** Releases the 4x4 batch slot and its tickets once none of its chunks are in flight anymore. */
    private void releaseBatchIfIdle(DimensionState state, ChunkPos pos) {
        int bx = pos.x >> 2;
        int bz = pos.z >> 2;
        for (int dz = 0; dz < 4; dz++) {
            for (int dx = 0; dx < 4; dx++) {
                if (state.trackedChunks.contains(ChunkPos.asLong((bx << 2) + dx, (bz << 2) + dz))) {
                    return;
                }
            }
        }
        long batchKey = DistanceGraph.getBatchKey(pos.x, pos.z);
        if (state.trackedBatches.remove(batchKey)) {
            // Keep the whole batch's tickets until every chunk of the batch is done,
            // so vanilla can reuse neighbouring proto-chunks while the batch generates.
            for (int dz = 0; dz < 4; dz++) {
                for (int dx = 0; dx < 4; dx++) {
                    queueTicketRemove(state.level, new ChunkPos((bx << 2) + dx, (bz << 2) + dz));
                }
            }
        }
    }
    
    private void completeTask(DimensionState state, ChunkPos pos) {
        if (state.trackedChunks.remove(pos.toLong())) {
            activeTaskCount.decrementAndGet();
            throttle.release();
            synchronized (capacityMonitor) { capacityMonitor.notifyAll(); }
        }
        releaseBatchIfIdle(state, pos);
    }
    
    public void scheduleConfigReload() {
        configReloadScheduled.set(true);
    }
    
    public boolean isChunkCompleted(net.minecraft.server.level.ServerLevel level, net.minecraft.world.level.ChunkPos pos) {
        DimensionState state = dimensionStates.get(level.dimension());
        return state != null && state.completedChunks.contains(pos.toLong());
    }

    private int effectiveMaxActiveTasks() {
        return C2meIntegration.effectiveMaxActiveTasks(
                Config.DATA.maxActiveTasks, Boolean.TRUE.equals(Config.DATA.c2meAutoTune));
    }

    public GenerationStats getStats() { return stats; }
    public int getActiveTaskCount() { return activeTaskCount.get(); }
    public int getEffectiveMaxActiveTasks() { return effectiveMaxActiveTasks(); }
    public int getRemainingInRadius() {
        if (currentDimensionKey == null) return 0;
        DimensionState state = dimensionStates.get(currentDimensionKey);
        return state != null ? state.remainingInRadius.get() : 0; 
    }
    public boolean isThrottled() { return tpsMonitor.isThrottled(); }
    public int getQueueSize() { return 0; }
    
    public void setPauseCheck(java.util.function.BooleanSupplier check) {
        this.pauseCheck = check;
    }
}
