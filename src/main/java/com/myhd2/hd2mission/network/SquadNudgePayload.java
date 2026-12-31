package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.server.MissionLifeServer;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**  #5: Space while waiting — nudge surviving squadmates on their action bar. */
public record SquadNudgePayload() implements CustomPacketPayload {
    public static final Type<SquadNudgePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("hd2mission", "squad_nudge"));
    public static final StreamCodec<ByteBuf, SquadNudgePayload> CODEC = StreamCodec.of(
            (buf, message) -> { },
            buf -> new SquadNudgePayload());
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, CODEC, SquadNudgePayload::handle);
    }
    private static void handle(SquadNudgePayload message, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player)
                MissionLifeServer.squadNudge(player);
        });
    }
}
