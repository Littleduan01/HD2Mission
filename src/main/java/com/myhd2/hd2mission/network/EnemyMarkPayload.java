package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.server.EnemyMarkServer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Q-key enemy tagging and teammate confirmation payloads.
 * Server owns mark lifetimes (25s), display names, squad badges, and live fallback positions.
 */
public final class EnemyMarkPayload {
    public static final int MAX_SYNC_MARKS = 128;
    public static final int MAX_CONFIRMERS = 4;

    private EnemyMarkPayload() {}

    public record Request(int entityId, boolean confirm) implements CustomPacketPayload {
        public static final Type<Request> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "enemy_mark_req"));
        public static final StreamCodec<FriendlyByteBuf, Request> CODEC = StreamCodec.of(
                (b, p) -> {
                    b.writeVarInt(p.entityId);
                    b.writeBoolean(p.confirm);
                },
                b -> new Request(b.readVarInt(), b.readBoolean())
        );

        @Override
        public Type<Request> type() {
            return TYPE;
        }
    }

    public record Entry(UUID enemyId, int entityId, double x, double y, double z,
                        String name, UUID markerId, String markerTag, List<String> confirmTags,
                        boolean friendly) {
        public Entry {
            confirmTags = List.copyOf(confirmTags);
        }
    }

    public record Sync(List<Entry> marks) implements CustomPacketPayload {
        public static final Type<Sync> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "enemy_mark_sync"));
        public static final StreamCodec<FriendlyByteBuf, Sync> CODEC = StreamCodec.of(
                (b, p) -> {
                    int n = Math.min(p.marks.size(), MAX_SYNC_MARKS);
                    b.writeVarInt(n);
                    for (int i = 0; i < n; i++) {
                        Entry e = p.marks.get(i);
                        b.writeUUID(e.enemyId);
                        b.writeVarInt(e.entityId);
                        b.writeDouble(e.x);
                        b.writeDouble(e.y);
                        b.writeDouble(e.z);
                        b.writeUtf(e.name, 48);
                        b.writeUUID(e.markerId);
                        b.writeUtf(e.markerTag, 8);
                        int c = Math.min(e.confirmTags.size(), MAX_CONFIRMERS);
                        b.writeByte(c);
                        for (int j = 0; j < c; j++) {
                            b.writeUtf(e.confirmTags.get(j), 8);
                        }
                        b.writeBoolean(e.friendly);
                    }
                },
                b -> {
                    int n = b.readVarInt();
                    if (n < 0 || n > MAX_SYNC_MARKS) throw new IllegalArgumentException("enemy mark count: " + n);
                    List<Entry> list = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) {
                        UUID enemyId = b.readUUID();
                        int entityId = b.readVarInt();
                        double x = b.readDouble(), y = b.readDouble(), z = b.readDouble();
                        String name = b.readUtf(48);
                        UUID markerId = b.readUUID();
                        String markerTag = b.readUtf(8);
                        int c = b.readUnsignedByte();
                        if (c > MAX_CONFIRMERS) throw new IllegalArgumentException("confirmer count: " + c);
                        List<String> tags = new ArrayList<>(c);
                        for (int j = 0; j < c; j++) {
                            tags.add(b.readUtf(8));
                        }
                        boolean friendly = b.readBoolean();
                        list.add(new Entry(enemyId, entityId, x, y, z, name, markerId, markerTag, tags, friendly));
                    }
                    return new Sync(list);
                }
        );

        public Sync {
            marks = List.copyOf(marks);
        }

        @Override
        public Type<Sync> type() {
            return TYPE;
        }
    }

    private static volatile Consumer<Sync> clientHandler = ignored -> {};

    @EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent
        public static void setup(FMLClientSetupEvent event) {
            clientHandler = com.myhd2.hd2mission.client.EnemyMarkClient::accept;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var r = event.registrar("1");
        r.playToServer(Request.TYPE, Request.CODEC, (p, c) -> c.enqueueWork(() -> {
            if (c.player() instanceof ServerPlayer sender) {
                EnemyMarkServer.handle(sender, p);
            }
        }));
        r.playToClient(Sync.TYPE, Sync.CODEC, (p, c) -> c.enqueueWork(() -> clientHandler.accept(p)));
    }
}
