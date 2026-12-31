package com.myhd2.hd2mission.server;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.core.MissionSquadRuntime;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.UUID;

/**
 * Bounded acceptance/debug commands for .
 *
 * <p>Root is {@code /hd2life}, NOT {@code /hd2mission}: the HD2Game plugin registers a Bukkit
 * command on the {@code hd2mission} label (see its {@code plugin.yml}), and on the Youer hybrid a
 * plugin command takes over the whole root node - every mod child under it becomes unreachable.
 * First seen 2026-10-05: {@code /hd2mission life status} answered with the plugin's usage line.
 * Keep this root free of plugin-owned labels.
 */
@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class MissionLifeCommands {
    private MissionLifeCommands() {}

    @SubscribeEvent
    public static void onRegister(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("hd2life")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("life")
                                .then(Commands.literal("status").executes(ctx -> {
                                    ServerLevel level = ctx.getSource().getLevel();
                                    ctx.getSource().sendSuccess(() -> Component.literal(
                                            MissionLifeServer.statusLine(
                                                    MissionLifeServer.peek(level))), false);
                                    return 1;
                                }))
                                .then(Commands.literal("player")
                                        .then(Commands.argument("player", EntityArgument.player())
                                                .executes(ctx -> {
                                                    ServerPlayer player =
                                                            EntityArgument.getPlayer(ctx, "player");
                                                    MissionSquadRuntime rt =
                                                            MissionLifeServer.runtimeForPlayer(
                                                                    player.getUUID());
                                                    var state = rt == null ? null :
                                                            rt.playerLifeState(player.getUUID());
                                                    ctx.getSource().sendSuccess(() ->
                                                            Component.literal(player.getName()
                                                                    .getString() + " = " + state),
                                                            false);
                                                    return state == null ? 0 : 1;
                                                }))))
                        .then(Commands.literal("reinforce")
                                .then(Commands.literal("count").executes(ctx -> {
                                    MissionSquadRuntime rt =
                                            MissionLifeServer.peek(ctx.getSource().getLevel());
                                    int count = rt == null ? 0 : rt.reinforcementRemaining();
                                    ctx.getSource().sendSuccess(() -> Component.literal(
                                            "Reinforcements: " + count), false);
                                    return count;
                                }))
                                .then(Commands.literal("set")
                                        .then(Commands.argument("count",
                                                        IntegerArgumentType.integer(0, 1000))
                                                .executes(ctx -> {
                                                    MissionSquadRuntime rt =
                                                            MissionLifeServer.peek(
                                                                    ctx.getSource().getLevel());
                                                    if (rt == null) return 0;
                                                    int value = IntegerArgumentType.getInteger(
                                                            ctx, "count");
                                                    rt.debugSetReinforcements(value,
                                                            MissionLifeServer.now(
                                                                    ctx.getSource().getServer()));
                                                    ctx.getSource().sendSuccess(() ->
                                                            Component.literal(
                                                                    "Reinforcements set to "
                                                                            + value), true);
                                                    return 1;
                                                })))
                                .then(Commands.literal("queue").executes(ctx -> {
                                    MissionSquadRuntime rt =
                                            MissionLifeServer.peek(ctx.getSource().getLevel());
                                    String queue = rt == null ? "[]" :
                                            rt.deadQueueSnapshot().toString();
                                    ctx.getSource().sendSuccess(() -> Component.literal(
                                            "Dead queue: " + queue), false);
                                    return rt == null ? 0 : rt.queuedCount();
                                }))
                                .then(Commands.literal("auto").executes(ctx -> {
                                    var decision = MissionLifeServer.debugAutoReinforce(
                                            ctx.getSource().getLevel());
                                    ctx.getSource().sendSuccess(() -> Component.literal(
                                            "Auto reinforce: " + decision.status()
                                                    + " occupant=" + decision.occupantUuid()
                                                    + " remaining=" + decision.remaining()), true);
                                    return decision.accepted() ? 1 : 0;
                                })))
                        .then(Commands.literal("pod")
                                .then(Commands.literal("list").executes(ctx -> {
                                    ServerLevel level = ctx.getSource().getLevel();
                                    String pods = HellpodService.describePods(level).toString();
                                    ctx.getSource().sendSuccess(() -> Component.literal(
                                            "Active pods: " + pods), false);
                                    return HellpodService.activePods(level);
                                }))
                                .then(Commands.literal("abort")
                                        .then(Commands.argument("id", StringArgumentType.word())
                                                .executes(ctx -> {
                                                    UUID id;
                                                    try {
                                                        id = UUID.fromString(
                                                                StringArgumentType.getString(
                                                                        ctx, "id"));
                                                    } catch (IllegalArgumentException bad) {
                                                        ctx.getSource().sendFailure(
                                                                Component.literal(
                                                                        "Invalid pod UUID"));
                                                        return 0;
                                                    }
                                                    boolean ok =
                                                            MissionLifeServer.debugAbortPod(
                                                                    ctx.getSource().getLevel(), id);
                                                    if (!ok) {
                                                        ctx.getSource().sendFailure(
                                                                Component.literal(
                                                                        "Pod not found: " + id));
                                                        return 0;
                                                    }
                                                    ctx.getSource().sendSuccess(() ->
                                                            Component.literal(
                                                                    "Aborted pod " + id), true);
                                                    return 1;
                                                }))))
        );
    }
}
