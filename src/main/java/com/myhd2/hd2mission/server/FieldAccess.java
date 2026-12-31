package com.myhd2.hd2mission.server;

import com.myhd2.hd2core.mission.MissionWorldLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import java.util.List;
import java.util.UUID;

/** Synchronous view of one Worker attempt. Only passed during callbacks. Never retain it or a player. */
public interface FieldAccess {
    interface Task {
        default void tick(FieldAccess ctx) {}
        boolean use(FieldAccess ctx, ServerPlayer actor, String slot);
        default void close(FieldAccess ctx) {}
    }
    ServerLevel level();
    MissionWorldLayout layout();
    String template();
    long seed();
    long now();
    UUID attempt();
    List<ServerPlayer> members();
    BlockPos at(String slot);
    String facing(String slot);
    boolean has(String slot);
    boolean done(String slot);
    boolean visible(String slot);
    void reveal(String slot);
    /** Update the instruction and invalidate stale input when the step changes.
     * Use a stable, short ASCII step key and a Chinese hint, {key} means bound interaction. */
    void stage(String slot, String key, String hint);
    /** Integer percent, 0..99. Does not move the input generation. */
    void progress(String slot, int percent);
    /** Single successful site transition, including the local guard signal. */
    boolean finish(String slot);
    /** Complete the logical main line. Only a main handler can call this. */
    void victory();
    /** Request a bounded guard wave at a loaded point. A stable key is used only once. */
    void wave(String slot, String key);
    default void closeLane(BlockPos point){}
    default void waveAt(String slot,String key,BlockPos point){wave(slot,key);}
    /** J: reserve a step. The task calls this once, then polls the other methods. */
    void requestUpload(String slot, int radius, int durationTicks);
    boolean uploaded(String slot);
    /** Supported ids: stabilizer at M08 C and seal at S13. */
    void requestModule(String slot, String module);
    boolean deployed(String slot);
    /** Seal module only. Held in an independent quest slot. */
    UUID holder(String slot);
    boolean consume(String slot, UUID player);
    /** Reveal one point on the wrist map and keep it within this mission's nine-site budget. */
    void pinpoint(String slot, BlockPos point);
    default void clearPin(String slot){pinpoint(slot,null);}
    default boolean near(ServerPlayer p, String slot, double radius) {
        return p.level()==level() && p.distanceToSqr(net.minecraft.world.phys.Vec3.atBottomCenterOf(at(slot)))<=radius*radius;
    }
    default void message(ServerPlayer p, String text) {
        p.displayClientMessage(net.minecraft.network.chat.Component.literal(text),true);
    }
}
