package com.myhd2.hd2mission.network;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.MissionBannerState;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.function.Consumer;

/**
 * Server -> Client HUD banner cues:
 * - KIND_DEATH (0): "阵亡" + killer/cause subtitle
 * - KIND_OBJECTIVE (1): "目标达成" + objective/mission subtitle + requisition & XP display badges
 * - KIND_CLEAR_DEATH (2): dismisses active death banner early on reinforcement/respawn
 */
public record MissionBannerPayload(ResourceLocation world, byte kind, String title, String subtitle,
                                   int requisition, int xp) implements CustomPacketPayload {
    public static final byte KIND_DEATH = 0;
    public static final byte KIND_OBJECTIVE = 1;
    public static final byte KIND_CLEAR_DEATH = 2;

    private static final Type<MissionBannerPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "mission_banner"));

    static final StreamCodec<FriendlyByteBuf, MissionBannerPayload> CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeResourceLocation(p.world);
                buf.writeByte(p.kind);
                buf.writeUtf(p.title == null ? "" : p.title, MissionBannerState.MAX_TEXT_LENGTH);
                buf.writeUtf(p.subtitle == null ? "" : p.subtitle, MissionBannerState.MAX_TEXT_LENGTH);
                buf.writeVarInt(Math.max(0, p.requisition));
                buf.writeVarInt(Math.max(0, p.xp));
            },
            buf -> new MissionBannerPayload(
                    buf.readResourceLocation(),
                    buf.readByte(),
                    buf.readUtf(MissionBannerState.MAX_TEXT_LENGTH),
                    buf.readUtf(MissionBannerState.MAX_TEXT_LENGTH),
                    Math.max(0, buf.readVarInt()),
                    Math.max(0, buf.readVarInt())));

    public static MissionBannerPayload death(ResourceLocation world, String cause) {
        return new MissionBannerPayload(world, KIND_DEATH, "阵亡",
                MissionBannerState.sanitize(cause, "敌方火力"), 0, 0);
    }

    public static MissionBannerPayload objective(ResourceLocation world, String title, String subtitle,
                                                 int requisition, int xp) {
        return new MissionBannerPayload(world, KIND_OBJECTIVE,
                MissionBannerState.sanitize(title, "目标达成"),
                MissionBannerState.sanitize(subtitle, ""),
                Math.max(0, requisition), Math.max(0, xp));
    }

    public static MissionBannerPayload clearDeath(ResourceLocation world) {
        return new MissionBannerPayload(world, KIND_CLEAR_DEATH, "", "", 0, 0);
    }

    @Override
    public Type<MissionBannerPayload> type() {
        return TYPE;
    }

    private static volatile Consumer<MissionBannerPayload> client = ignored -> {};

    @EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
    public static final class Registration {
        @SubscribeEvent
        public static void setup(FMLClientSetupEvent event) {
            client = com.myhd2.hd2mission.client.MissionBannerClient::accept;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(TYPE, CODEC, (payload, ctx) ->
                ctx.enqueueWork(() -> client.accept(payload)));
    }
}
