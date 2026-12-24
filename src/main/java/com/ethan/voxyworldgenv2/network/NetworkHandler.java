package com.ethan.voxyworldgenv2.network;

import com.ethan.voxyworldgenv2.VoxyWorldGenV2;
import com.ethan.voxyworldgenv2.core.PlayerTracker;
import com.ethan.voxyworldgenv2.integration.VoxyIntegration;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayList;
import java.util.List;

public class NetworkHandler {
    public static final Identifier HANDSHAKE_ID = Identifier.parse(VoxyWorldGenV2.MOD_ID + ":handshake");
    public static final Identifier LOD_DATA_ID = Identifier.parse(VoxyWorldGenV2.MOD_ID + ":lod_data");

    // keep individual packets well under Netty's 2MB limit to prevent connection resets on public servers
    private static final int MAX_PACKET_BYTES = 32_768;

    public record HandshakePayload(boolean serverHasMod) implements CustomPacketPayload {
        public static final Type<HandshakePayload> TYPE = new Type<>(HANDSHAKE_ID);
        public static final StreamCodec<FriendlyByteBuf, HandshakePayload> CODEC = CustomPacketPayload.codec(HandshakePayload::write, HandshakePayload::new);

        public HandshakePayload(FriendlyByteBuf buf) {
            this(buf.readBoolean());
        }

        public void write(FriendlyByteBuf buf) {
            buf.writeBoolean(this.serverHasMod);
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record LODDataPayload(ResourceKey<Level> dimension, ChunkPos pos, int minY, List<SectionData> sections) implements CustomPacketPayload {
        public static final Type<LODDataPayload> TYPE = new Type<>(LOD_DATA_ID);
        public static final StreamCodec<RegistryFriendlyByteBuf, LODDataPayload> CODEC = CustomPacketPayload.codec(LODDataPayload::write, LODDataPayload::new);

        public record SectionData(int y, byte[] states, byte[] biomes, byte[] blockLight, byte[] skyLight) {
            public void write(RegistryFriendlyByteBuf buf) {
                buf.writeInt(y);
                buf.writeByteArray(states);
                buf.writeByteArray(biomes);
                buf.writeNullable(blockLight, (b, a) -> b.writeByteArray(a));
                buf.writeNullable(skyLight, (b, a) -> b.writeByteArray(a));
            }

            public static SectionData read(RegistryFriendlyByteBuf buf) {
                return new SectionData(
                    buf.readInt(),
                    buf.readByteArray(),
                    buf.readByteArray(),
                    buf.readNullable(b -> b.readByteArray()),
                    buf.readNullable(b -> b.readByteArray())
                );
            }
        }

        public LODDataPayload(RegistryFriendlyByteBuf buf) {
            this(
                ResourceKey.create(Registries.DIMENSION, Identifier.parse(buf.readUtf())),
                buf.readChunkPos(),
                buf.readInt(),
                buf.readCollection(ArrayList::new, b -> SectionData.read((RegistryFriendlyByteBuf) b))
            );
        }

        public void write(RegistryFriendlyByteBuf buf) {
            buf.writeUtf(dimension.identifier().toString());
            buf.writeChunkPos(pos);
            buf.writeInt(minY);
            // cast to avoid ambiguous writeCollection / BiConsumer type issues
            buf.writeCollection(sections, (b, s) -> s.write((RegistryFriendlyByteBuf) b));
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void init() {
        PayloadTypeRegistry.playC2S().register(HandshakePayload.TYPE, HandshakePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(HandshakePayload.TYPE, HandshakePayload.CODEC);
        
        PayloadTypeRegistry.playS2C().register(LODDataPayload.TYPE, LODDataPayload.CODEC);
        
        VoxyWorldGenV2.LOGGER.info("voxy networking initialized");
    }

    private static void setSyncedState(ServerPlayer player, ChunkPos pos, boolean isSynced) {
        var synced = PlayerTracker.getInstance().getSyncedChunks(player.getUUID());
        if (synced != null) {
            if (isSynced) {
                synced.add(pos.toLong());
            } else {
                synced.remove(pos.toLong());
            }
        }
    }

    private static boolean canReceiveLod(ServerPlayer player) {
        return ServerPlayNetworking.canSend(player, LODDataPayload.TYPE);
    }

    public static boolean isLocalSingleplayerPlayer(ServerPlayer player, Level level) {
        if (!(level instanceof ServerLevel serverLevel)) return false;
        MinecraftServer server = serverLevel.getServer();
        if (server == null || !server.isSingleplayer()) return false;
        var profile = server.getSingleplayerProfile();
        return profile != null && player.getUUID().equals(profile.id());
    }

    /**
     * Whether the server has to stream background chunks to this player over the network.
     * Unmodded clients and the local singleplayer player (when the integrated server
     * already ingested the chunk into Voxy) are skipped before any section is serialized.
     */
    public static boolean needsClientSync(ServerPlayer player, Level level) {
        if (!canReceiveLod(player)) return false;
        return !(VoxyIntegration.isLocalIngestAvailable() && isLocalSingleplayerPlayer(player, level));
    }

    public static void broadcastLODData(LevelChunk chunk, boolean ingestedIntoServersideVoxy) {
        ChunkPos pos = chunk.getPos();
        Level level = chunk.getLevel();
        double maxDistSq = 4096.0 * 4096.0;
        boolean skipLocalPlayer = ingestedIntoServersideVoxy && VoxyIntegration.isLocalIngestAvailable();

        // Select recipients first: serializing a chunk for nobody was pure main-thread overhead.
        List<ServerPlayer> recipients = null;
        for (ServerPlayer player : PlayerTracker.getInstance().getPlayers()) {
            double dx = player.getX() - (pos.getMiddleBlockX());
            double dz = player.getZ() - (pos.getMiddleBlockZ());

            if (player.level() != level || (dx * dx + dz * dz > maxDistSq)) {
                setSyncedState(player, pos, false);
                continue;
            }
            if (!canReceiveLod(player)) {
                setSyncedState(player, pos, true);
                continue;
            }
            if (skipLocalPlayer && isLocalSingleplayerPlayer(player, level)) {
                // Integrated server already enqueued this chunk into the shared Voxy engine:
                // avoid a loopback packet, a second decode and a duplicate Voxy ingest.
                setSyncedState(player, pos, true);
                continue;
            }
            if (recipients == null) recipients = new ArrayList<>(2);
            recipients.add(player);
        }

        if (recipients == null || recipients.isEmpty()) return;

        List<LODDataPayload.SectionData> sections = buildSections(chunk);
        if (sections.isEmpty()) {
            for (ServerPlayer player : recipients) setSyncedState(player, pos, false);
            return;
        }

        int minY = chunk.getMinSectionY();
        ResourceKey<Level> dimension = level.dimension();
        for (ServerPlayer player : recipients) {
            sendSectionsInBatches(player, dimension, pos, minY, sections);
            setSyncedState(player, pos, true);
        }
    }

    public static void sendLODData(ServerPlayer player, LevelChunk chunk) {
        ChunkPos pos = chunk.getPos();
        if (!canReceiveLod(player)) {
            setSyncedState(player, pos, true);
            return;
        }
        int minY = chunk.getMinSectionY();
        List<LODDataPayload.SectionData> sections = buildSections(chunk);

        if (sections.isEmpty()) {
            setSyncedState(player, pos, false);
            return;
        }

        sendSectionsInBatches(player, chunk.getLevel().dimension(), pos, minY, sections);
        setSyncedState(player, pos, true);
    }

    private static List<LODDataPayload.SectionData> buildSections(LevelChunk chunk) {
        ChunkPos pos = chunk.getPos();
        int minY = chunk.getMinSectionY();
        LevelChunkSection[] chunkSections = chunk.getSections();
        List<LODDataPayload.SectionData> sections = new ArrayList<>(chunkSections.length);
        var lightEngine = chunk.getLevel().getLightEngine();
        var registryAccess = chunk.getLevel().registryAccess();

        // One scratch buffer per chunk instead of two buffers and two wrappers per section.
        ByteBuf scratch = Unpooled.buffer(1024);
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(scratch, registryAccess);
        try {
            for (int i = 0; i < chunkSections.length; i++) {
                LevelChunkSection section = chunkSections[i];
                if (section == null || section.hasOnlyAir()) continue;

                scratch.clear();
                section.getStates().write(buf);
                byte[] states = new byte[scratch.readableBytes()];
                scratch.readBytes(states);

                scratch.clear();
                section.getBiomes().write(buf);
                byte[] biomes = new byte[scratch.readableBytes()];
                scratch.readBytes(biomes);

                SectionPos sectionPos = SectionPos.of(pos, minY + i);
                DataLayer bl = lightEngine.getLayerListener(LightLayer.BLOCK).getDataLayerData(sectionPos);
                DataLayer sl = lightEngine.getLayerListener(LightLayer.SKY).getDataLayerData(sectionPos);

                sections.add(new LODDataPayload.SectionData(
                    minY + i,
                    states,
                    biomes,
                    bl != null && !bl.isEmpty() ? bl.getData().clone() : null,
                    sl != null && !sl.isEmpty() ? sl.getData().clone() : null
                ));
            }
        } finally {
            scratch.release();
        }

        return sections;
    }

    private static void sendSectionsInBatches(ServerPlayer player, ResourceKey<Level> dimension, ChunkPos pos, int minY, List<LODDataPayload.SectionData> sections) {
        List<LODDataPayload.SectionData> batch = new ArrayList<>();
        int batchBytes = 0;

        for (LODDataPayload.SectionData sd : sections) {
            int sectionBytes = sd.states().length + sd.biomes().length
                + (sd.blockLight() != null ? sd.blockLight().length : 0)
                + (sd.skyLight() != null ? sd.skyLight().length : 0);

            if (!batch.isEmpty() && batchBytes + sectionBytes > MAX_PACKET_BYTES) {
                ServerPlayNetworking.send(player, new LODDataPayload(dimension, pos, minY, batch));
                batch = new ArrayList<>();
                batchBytes = 0;
            }

            batch.add(sd);
            batchBytes += sectionBytes;
        }

        if (!batch.isEmpty()) {
            ServerPlayNetworking.send(player, new LODDataPayload(dimension, pos, minY, batch));
        }
    }

    public static void sendHandshake(ServerPlayer player) {
        ServerPlayNetworking.send(player, new HandshakePayload(true));
    }
}
