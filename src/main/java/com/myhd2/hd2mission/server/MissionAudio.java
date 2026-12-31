package com.myhd2.hd2mission.server;

import com.myhd2.hd2mission.core.ExtractionRun;
import com.myhd2.hd2mission.core.Score;
import com.myhd2.hd2mission.core.Score.Cue;
import com.myhd2.hd2mission.core.Score.Scene;
import com.myhd2.hd2mission.network.ScorePayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.HashSet;
import java.util.UUID;

/** Lives in FieldMedic.Crew, so no second mission registry or client-supplied sound ids. */
@EventBusSubscriber(modid = com.myhd2.hd2mission.HD2Mission.MOD_ID)
public final class MissionAudio {
    private final Score score=new Score();
    private long sequence;
    private boolean closed;
    private boolean deployMarked;
    private Objectives objectives;
    private final HashSet<UUID> completed=new HashSet<>();

    @SubscribeEvent
    public static void onCombatAudio(com.myhd2.hd2weapons.audio.CombatAudioEvent e) {
        var level = e.level();
        var audio = FieldMedic.audio(level);
        if (audio == null || audio.closed) return;
        long now = level.getGameTime();
        switch (e.kind()) {
            case BREACH -> {
                audio.score.markBreach(now);
                if (e.triggerCue()) audio.broadcast(level, Cue.BUG_BREACH, e.origin());
            }
            case INVASION_ACTIVE, INVASION_ENDED -> {
                boolean active = e.kind() == com.myhd2.hd2weapons.audio.CombatAudioEvent.Kind.INVASION_ACTIVE;
                if (audio.score.setInvasion(active)) audio.broadcast(level, Cue.NONE, Vec3.ZERO);
            }
            case COMBAT -> audio.score.markCombat(now);
            case ALERT -> {
                audio.score.markAlert(now);
                if (e.triggerCue()) audio.broadcast(level, Cue.BUG_ALERT, e.origin());
            }
            case CALM -> audio.score.markCalm();
        }
    }

    static void extraction(ServerLevel level,ExtractionRun run,long now,Vec3 origin) {
        var audio=FieldMedic.audio(level);
        if (audio==null) return;
        var cue=audio.score.update(run.id(),run.phase(),run.hasBoarded(),run.remaining(now));
        if (cue!=Cue.NONE) audio.broadcast(level,cue,origin);
    }
    static void close(ServerLevel level) {
        var audio=FieldMedic.audio(level);
        if (audio!=null) {
            audio.closed=true;
            if (audio.score.setInvasion(false)) audio.broadcast(level,Cue.NONE,Vec3.ZERO);
        }
    }
    void detach(ServerLevel level) {
        if (objectives!=null) objectives.detach(level);
        completed.clear();
    }
    private Scene scene(ServerPlayer player) {
        return score.scene(!InitialMissionInsertion.locked(player), closed, player.serverLevel().getGameTime());
    }
    Scene tick(ServerPlayer player,Scene previous,boolean consumed) {
        if (!closed && objectives==null && ModList.get().isLoaded("hd2objectives"))
            objectives=Objectives.attach(player.serverLevel(),this);
        if (!deployMarked && !InitialMissionInsertion.locked(player)) {
            deployMarked = true;
            score.markDeploy(player.serverLevel().getGameTime());
        }
        Scene next=scene(player);
        if (consumed) {
            send(player, Cue.STIM_INJECT, player.position());
            send(player, Cue.STIM_READY, player.position());
        } else if (next!=previous || player.tickCount%80==0) {
            send(player, Cue.NONE, player.position());
        }
        return next;
    }
    public static void dive(ServerPlayer player) {
        var audio=FieldMedic.audio(player.serverLevel());
        if (audio!=null) audio.send(player,Cue.DIVE_LAND,player.position());
    }
    public static void supply(ServerLevel level,Vec3 at,boolean taken) {
        var audio=FieldMedic.audio(level);
        if (audio!=null) audio.broadcast(level,taken ? Cue.SUPPLY_TAKEN : Cue.SUPPLY_LAND,at);
    }
    private void broadcast(ServerLevel level,Cue cue,Vec3 origin) {
        for (var player:level.players()) send(player,cue,origin);
    }
    private void send(ServerPlayer p,Cue cue,Vec3 origin) {
        long visit=FieldMedic.audioVisit(p);
        if (visit==0 || p.connection==null || !p.connection.isAcceptingMessages()) return;
        PacketDistributor.sendToPlayer(p,new ScorePayload(p.level().dimension().location(),visit,
                ++sequence,scene(p),cue,origin,score.invasion()));
    }

    /** Optional integration. No director, level or player stored in the listener. */
    private record Objectives(ResourceKey<Level> key,MissionAudio owner)
            implements com.myhd2.hd2objectives.core.ObjectiveEvent.Listener {
        static Objectives attach(ServerLevel level,MissionAudio owner) {
            var director=com.myhd2.hd2objectives.server.ObjectiveDirectors.peek(level);
            if (director==null) return null;
            var hook=new Objectives(level.dimension(),owner);
            director.addListener(hook);
            return hook;
        }
        void detach(ServerLevel level) {
            var director=com.myhd2.hd2objectives.server.ObjectiveDirectors.peek(level);
            if (director!=null) director.removeListener(this);
        }
        public void onObjectiveEvent(com.myhd2.hd2objectives.core.ObjectiveEvent event) {
            if (!(event instanceof com.myhd2.hd2objectives.core.ObjectiveEvent.ObjectiveCompleted done)
                    || owner.closed || !owner.completed.add(done.instanceId())) return;
            var server=ServerLifecycleHooks.getCurrentServer();
            var level=server==null ? null : server.getLevel(key);
            if (level!=null && FieldMedic.audio(level)==owner) {
                owner.broadcast(level,Cue.OBJECTIVE_DONE,Vec3.ZERO);
                MissionBannerServer.broadcastObjectiveCompleted(level, done.instanceId(), done.definitionId());
            }
        }
    }
}
