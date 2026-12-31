package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

@EventBusSubscriber(modid = HD2Mission.MOD_ID)
public final class ExtractionCommands {
    private ExtractionCommands() {}

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("hd2extraction")
                .then(Commands.literal("status").executes(ctx -> output(ctx.getSource(), null,
                        ExtractionServer.status(ctx.getSource().getLevel()))))
                .then(Commands.literal("call").executes(ctx -> output(ctx.getSource(),
                        ExtractionServer.call(ctx.getSource().getPlayerOrException()), "Pelican called")))
                .then(Commands.literal("board").executes(ctx -> output(ctx.getSource(),
                        ExtractionServer.board(ctx.getSource().getPlayerOrException()), "Board request received")))
                .then(Commands.literal("setup").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("origin", BlockPosArgument.blockPos()).executes(ctx -> output(
                                ctx.getSource(), ExtractionServer.configure(ctx.getSource().getLevel(),
                                        BlockPosArgument.getBlockPos(ctx, "origin"), false),
                                ExtractionServer.status(ctx.getSource().getLevel())))))
                .then(Commands.literal("setupquick").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("origin", BlockPosArgument.blockPos())
                                .executes(ctx -> output(ctx.getSource(),
                                        ExtractionServer.configure(ctx.getSource().getLevel(),
                                                BlockPosArgument.getBlockPos(ctx, "origin"), true),
                                        ExtractionServer.status(ctx.getSource().getLevel())))
                                .then(Commands.argument("testOwner", UuidArgument.uuid()).executes(ctx ->
                                        output(ctx.getSource(), ExtractionServer.configure(ctx.getSource().getLevel(),
                                                BlockPosArgument.getBlockPos(ctx, "origin"), true,
                                                UuidArgument.getUuid(ctx, "testOwner")),
                                                ExtractionServer.status(ctx.getSource().getLevel()))))))
                .then(Commands.literal("smoke").requires(source -> source.hasPermission(2))
                        .executes(ctx -> output(ctx.getSource(), ExtractionServer.smoke(ctx.getSource().getLevel()),
                                "Empty-ship smoke started")))
                .then(Commands.literal("cancel").requires(source -> source.hasPermission(2))
                        .executes(ctx -> {
                            ExtractionServer.cancel(ctx.getSource().getLevel());
                            return output(ctx.getSource(), null, ExtractionServer.status(ctx.getSource().getLevel()));
                        })));
    }

    private static int output(CommandSourceStack source, String error, String success) {
        if (error != null) {
            source.sendFailure(Component.literal(error));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(success), false);
        return 1;
    }
}
