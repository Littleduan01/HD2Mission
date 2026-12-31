package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.client.hud.BreachBannerHud;
import com.myhd2.hd2mission.client.launch.LaunchClient;
import com.myhd2.hd2mission.core.Score;
import com.myhd2.hd2mission.core.Score.Cue;
import com.myhd2.hd2mission.core.Score.Scene;
import com.myhd2.hd2mission.network.ScorePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.EnumMap;
import java.util.Locale;

@EventBusSubscriber(modid=HD2Mission.MOD_ID,value=Dist.CLIENT)
public final class MissionScore {
    private static ResourceLocation world;
    private static Score.Playback playback=new Score.Playback();
    private static Scene scene=Scene.SILENCE;
    private static Track main, fading;
    // 场景/子状态音乐分组表：
    // - drop: MC 05 主主题（9.55s 起剪至 54.80s）：舱内镜头向前推进 t=0.00s 即起播，
    //   t=5.65s 精确卡上舱外镜头空投舱发射出舱瞬间（15.20s 高涨），跨服/加载全程不中断，
    //   进入任务可控制空投舱时接着当前进度平滑淡出。
    // - EVAC: 完整 11 号《No Diver Left Behind》（从 0:00 起一轨连续播放，不按 hold 切段）。
    // - takeoff: 完整 08 号《The Right Side of History》，登上鹈鹕瞬间起播，跨返航/结算界面延续。
    // - BRIDGE: 舰桥整首循环原版 03；地表场景多段轮播。
    private static final java.util.Map<String,String[]> GROUPS=new java.util.HashMap<>();
    static {
        GROUPS.put("drop",new String[]{"music.deploy"});
        GROUPS.put("takeoff",new String[]{"music.takeoff"});
        GROUPS.put("BRIDGE",new String[]{"music.bridge"});
        GROUPS.put("FRONTIER",new String[]{"music.frontier","music.frontier2"});
        GROUPS.put("ALERT",new String[]{"music.alert","music.alert2"});
        GROUPS.put("COMBAT",new String[]{"music.combat","music.combat2"});
        GROUPS.put("BREACH",new String[]{"music.breach","music.breach2"});
        GROUPS.put("EVAC",new String[]{"music.evac"});
    }
    private static int playlistIndex;
    private static Vec3 rampOrigin=Vec3.ZERO;
    private static long nextEcho,nextPass;
    // 空投曲与登机撤离曲会话锁存：不依赖跨服转接时会被重置的 LaunchClient.film/departing()。
    // dropStarted 一旦置真，整趟只许这一轨 05，绝不重头再播；dropEnded 置真后平滑淡出且本趟不再回到 drop。
    // takeoffStarted 在登上鹈鹕瞬间置真，播放 08 并跨返航/结算界面无缝延续至回舰结束。
    private static long nullLevelSinceMs, takeoffDeckSinceMs;
    private static boolean lastDeparting, dropStarted, dropTrackLaunched, dropEnded, podDescendingSeen;
    private static boolean takeoffStarted, takeoffHomecomingSeen;
    private static final EnumMap<Cue,SoundInstance> effects=new EnumMap<>(Cue.class);

    public static void duck(int ticks) {
        com.myhd2.hd2mission.client.audio.MusicDuck.set(ticks);
    }

    private static ResourceLocation id(String key) {
        return ResourceLocation.fromNamespaceAndPath("myhd2audio",key.toLowerCase(Locale.ROOT));
    }
    private static String[] playlist(String group) {
        return GROUPS.getOrDefault(group,new String[]{"music."+group.toLowerCase(Locale.ROOT)});
    }
    private static boolean dropSessionInFlight() {
        return LaunchClient.departing() || (dropStarted && !dropEnded);
    }
    private static boolean persistentMusicInFlight() {
        return dropSessionInFlight() || takeoffStarted;
    }
    /** True if {@code sound} is an active or fading cross-server music track (05 drop / 08 takeoff). */
    public static boolean isProtectedSound(SoundInstance sound) {
        if (sound == null) return false;
        if ((sound == main || sound == fading) && sound instanceof Track track) {
            if ("drop".equals(track.group)) {
                return LaunchClient.departing() || (dropStarted && !dropEnded) || sound == fading;
            }
            if ("takeoff".equals(track.group)) {
                return takeoffStarted || sound == fading;
            }
        }
        return false;
    }
    /** Checked by {@code PersistentScoreSoundMixin} before vanilla {@code SoundEngine.stopAll()}. */
    public static boolean hasSurvivingSound() {
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof net.minecraft.client.gui.screens.TitleScreen
                || mc.screen instanceof net.minecraft.client.gui.screens.DisconnectedScreen) {
            return false;
        }
        return isProtectedSound(main) || isProtectedSound(fading);
    }
    /** Called immediately on {@code LaunchPayload.State.FLY} so 05 starts at exact t=0.00s of cabin push-in. */
    public static void onLaunchStarted() {
        var mc = Minecraft.getInstance();
        dropStarted = true;
        dropTrackLaunched = false;
        dropEnded = false;
        podDescendingSeen = false;
        lastDeparting = true;
        takeoffStarted = false;
        takeoffHomecomingSeen = false;
        takeoffDeckSinceMs = 0L;
        if (mc.options.getSoundSourceVolume(SoundSource.MUSIC) <= 0
                || mc.options.getSoundSourceVolume(SoundSource.MASTER) <= 0) {
            return;
        }
        var sounds = mc.getSoundManager();
        if (main != null && "drop".equals(main.group) && sounds.isActive(main)) {
            dropTrackLaunched = true;
            return;
        }
        if (main != null) {
            if (fading != null) sounds.stop(fading);
            fading = main;
            main = null;
        } else {
            mc.getMusicManager().stopPlaying();
        }
        playlistIndex = 0;
        main = new Track("drop", 0);
        dropTrackLaunched = true;
        sounds.play(main);
    }
    private static String groupFor(Minecraft mc, Scene next, boolean drop, boolean takeoff) {
        if (drop) return "drop";
        if (takeoff) return "takeoff";
        if (next == Scene.SILENCE) return "SILENCE";
        // 舰桥直接整首循环原版《03 The Super Destroyer》，从 0:00 开始播，不与 04 混播。
        if (mc.level != null && mc.level.dimension().location().getPath().startsWith("hd2deck_r31_")) return "BRIDGE";
        // 撤离等待与战斗统一连续播放完整 11 号，避免进入 APPROACH 时跳轨打断。
        if (next == Scene.EVAC) return "EVAC";
        // DEPLOY 与 FRONTIER 合并同组：落地后的 14s 窗口切回探索不会打断正在播的地表曲。
        return next == Scene.DEPLOY ? "FRONTIER" : next.name();
    }
    private static final class Track extends AbstractTickableSoundInstance {
        final String group;
        final int index;
        Track(String group, int index) {
            super(SoundEvent.createVariableRangeEvent(id(playlist(group)[Math.floorMod(index, playlist(group).length)])),SoundSource.MUSIC,SoundInstance.createUnseededRandom());
            this.group=group;
            this.index=Math.floorMod(index, playlist(group).length);
            attenuation=Attenuation.NONE;
            relative=true;
            looping=playlist(group).length==1;
            // drop / takeoff / EVAC 从首拍直接清晰切入，不让慢淡入吃掉起拍与铜管爆发。
            volume=switch (group) {
                case "drop" -> .38f;
                case "takeoff" -> .48f;
                case "EVAC" -> .42f;
                default -> .02f;
            };
        }
        @Override public void tick() {
            float target=this!=main ? 0 : com.myhd2.hd2mission.client.audio.MusicDuck.get()>0 ? .12f : .58f;
            // 空投曲在进入任务可控空投舱后顺势平滑淡出（约 2.6s），绝不硬停也不重播。
            float down="drop".equals(group) ? .011f : .06f;
            volume+=Math.clamp(target-volume,-down,.027f);
            if (volume<=0) stop();
        }
    }
    private static void clear() {
        var sounds=Minecraft.getInstance().getSoundManager();
        if (main!=null) sounds.stop(main);
        if (fading!=null) sounds.stop(fading);
        effects.values().forEach(sounds::stop);
        effects.clear();
        main=fading=null;
        scene=Scene.SILENCE;
        playback=new Score.Playback();
        playlistIndex=0;
        com.myhd2.hd2mission.client.audio.MusicDuck.set(0);
        nextEcho=nextPass=0;
        BreachBannerHud.reset();
        world=null;
        nullLevelSinceMs=takeoffDeckSinceMs=0L;
        lastDeparting=dropStarted=dropTrackLaunched=dropEnded=podDescendingSeen=false;
        takeoffStarted=takeoffHomecomingSeen=false;
    }
    private static void enter(ResourceLocation next) {
        if (next.equals(world)) return;
        // 换维度/跨服时保留正在播（或正在淡出）的空投曲 05 与登机返航曲 08，绝不中断重播。
        boolean keepDropMain = main!=null && "drop".equals(main.group) && !dropEnded;
        boolean keepTakeoffMain = main!=null && "takeoff".equals(main.group) && takeoffStarted;
        Track keepMain=(keepDropMain || keepTakeoffMain) ? main : null;
        boolean keepFade = fading!=null && ("drop".equals(fading.group) || "takeoff".equals(fading.group));
        Track keepFading=keepFade ? fading : null;
        var sounds=Minecraft.getInstance().getSoundManager();
        if (main!=null && main!=keepMain) sounds.stop(main);
        if (fading!=null && fading!=keepFading) sounds.stop(fading);
        effects.values().forEach(sounds::stop);
        effects.clear();
        scene=Scene.SILENCE;
        playback=new Score.Playback();
        if (keepMain==null) playlistIndex=0;
        com.myhd2.hd2mission.client.audio.MusicDuck.set(0);
        nextEcho=nextPass=0;
        BreachBannerHud.reset();
        main=keepMain;
        fading=keepFading;
        world=next;
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        // Velocity 跨服转接（舰桥 -> worker 或 worker -> 舰桥）会触发 LoggingOut 但底层连接仍存活；
        // 空投或登机返航音乐进行中保留原轨继续播，真正断连回主菜单则清空。
        boolean stillConnected = event.getConnection() != null && event.getConnection().isConnected();
        if (stillConnected && persistentMusicInFlight()) return;
        clear();
    }

    // Throttle after range filtering. Distant salvos cannot suppress a nearby impact for another listener.
    @SubscribeEvent public static void limit(net.neoforged.neoforge.client.event.sound.PlaySoundEvent event) {
        if (event.getSound()==null) return;
        var id=event.getSound().getLocation();
        if (main!=null && event.getSound().getSource()==SoundSource.MUSIC && id.getNamespace().equals("minecraft")) {
            event.setSound(null);
            return;
        }
        if (!id.getNamespace().equals("myhd2audio")) return;
        long now=net.minecraft.Util.getMillis();
        switch(id.getPath()) {
            case "sfx.shell_pass" -> {
                if (now<nextPass) event.setSound(null);
                else nextPass=now+300;
            }
            case "sfx.rock_echo","sfx.valley_echo","sfx.distant_boom" -> {
                if (now<nextEcho) event.setSound(null);
                else nextEcho=now+450;
            }
        }
    }

    public static void accept(ScorePayload event) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || !event.world().equals(mc.level.dimension().location())) return;
        enter(event.world());
        if (!playback.accept(event.visit(),event.sequence(),event.cue())) return;
        scene=event.scene();
        if (event.cue()==Cue.EVAC_TOUCHDOWN) rampOrigin=event.origin();
        if (event.cue()==Cue.EVAC_DEPART) {
            takeoffStarted=true;
            takeoffHomecomingSeen=false;
            takeoffDeckSinceMs=0L;
        } else if (event.cue()==Cue.EVAC_ABORT) {
            takeoffStarted=false;
            takeoffHomecomingSeen=false;
            takeoffDeckSinceMs=0L;
        }
        BreachBannerHud.update(event.invasion());
        play(event.cue(),event.origin());
    }

    private static void play(Cue cue,Vec3 origin) {
        if (cue==Cue.NONE) return;
        var sounds=Minecraft.getInstance().getSoundManager();
        boolean spatial=switch(cue) {
            case SUPPLY_TAKEN,SUPPLY_LAND,EVAC_TOUCHDOWN,RAMP_OPEN,BUG_ALERT,BUG_BREACH -> true;
            default -> false;
        };
        if (cue==Cue.EVAC_ABORT || cue==Cue.EVAC_DEPART || cue==Cue.EVAC_ACK) {
            for (Cue other:Cue.values()) {
                if (other.name().startsWith("EVAC_") || other==Cue.RAMP_OPEN || other==Cue.BOARD_TICK) {
                    var old=effects.remove(other);
                    if (old!=null) sounds.stop(old);
                }
            }
        }
        if ((cue==Cue.BOARD_TICK && !takeoffStarted)
                || (cue.name().startsWith("EVAC_") && cue!=Cue.EVAC_DEPART)) com.myhd2.hd2mission.client.audio.MusicDuck.set(18);
        var sound=new SimpleSoundInstance(id("sfx."+cue),spatial ? SoundSource.BLOCKS : SoundSource.PLAYERS,
                cue==Cue.EVAC_TOUCHDOWN || cue==Cue.RAMP_OPEN ? 2.2f : .9f,1,SoundInstance.createUnseededRandom(),
                false,0,spatial ? SoundInstance.Attenuation.LINEAR : SoundInstance.Attenuation.NONE,
                spatial ? origin.x : 0,spatial ? origin.y : 0,spatial ? origin.z : 0,!spatial);
        var old=effects.put(cue,sound);
        if (old!=null) sounds.stop(old);
        sounds.play(sound);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc=Minecraft.getInstance();
        long nowMs=net.minecraft.Util.getMillis();
        if (mc.level==null || mc.player==null) {
            // “连接服务器”界面跨服切换（Destroyer <-> Worker）时 mc.level 会短暂为 null：
            // 空投曲 05 或登机返航曲 08 进行中保持 main 原样播放，绝不清空重开；退回主菜单/断连或超时 45s 才清理。
            boolean exitScreen = mc.screen instanceof net.minecraft.client.gui.screens.TitleScreen
                    || mc.screen instanceof net.minecraft.client.gui.screens.DisconnectedScreen;
            if (persistentMusicInFlight() && !exitScreen) {
                if (nullLevelSinceMs==0L) nullLevelSinceMs=nowMs;
                if (nowMs-nullLevelSinceMs<45000L) return;
            }
            if (world!=null) clear();
            return;
        }
        nullLevelSinceMs=0L;
        enter(mc.level.dimension().location());
        if (mc.isPaused()) return;
        com.myhd2.hd2mission.client.audio.MusicDuck.tickDown();
        if (playback.rampReady()) play(Cue.RAMP_OPEN,rampOrigin);

        boolean onDeck = world.getPath().startsWith("hd2deck_r31_");
        boolean inMission = world.getPath().startsWith("mission_");
        boolean departing=LaunchClient.departing();
        if (departing && !lastDeparting) {
            // 兜底：若尚未经 onLaunchStarted() 触发，则在此立即锁存本趟空投曲会话。
            if (!dropStarted) {
                dropStarted=true;
                dropTrackLaunched=false;
                dropEnded=false;
                podDescendingSeen=false;
                takeoffStarted=false;
                takeoffHomecomingSeen=false;
                takeoffDeckSinceMs=0L;
            }
        }
        lastDeparting=departing;
        if (onDeck && !departing && !(main!=null && "drop".equals(main.group))) {
            dropStarted=dropTrackLaunched=dropEnded=podDescendingSeen=false;
        }

        // 登上鹈鹕瞬间触发 08 号《The Right Side of History》，并一路延续过升空、跨服回舰与结算画面。
        if (inMission && mc.player.getVehicle() instanceof com.myhd2.hd2mission.entity.PelicanEntity) {
            takeoffStarted=true;
            takeoffHomecomingSeen=false;
            takeoffDeckSinceMs=0L;
        }
        if (takeoffStarted && onDeck) {
            if (HomecomingClient.inSequence()) {
                takeoffHomecomingSeen=true;
                takeoffDeckSinceMs=0L;
            } else if (takeoffHomecomingSeen) {
                takeoffStarted=false;
                takeoffHomecomingSeen=false;
                takeoffDeckSinceMs=0L;
            } else {
                if (takeoffDeckSinceMs==0L) takeoffDeckSinceMs=nowMs;
                if (nowMs-takeoffDeckSinceMs>=5000L) {
                    takeoffStarted=false;
                    takeoffDeckSinceMs=0L;
                }
            }
        }

        boolean drop;
        if (dropEnded) {
            drop=false;
        } else if (!dropStarted) {
            drop=false;
        } else {
            // 05 从舱内镜头前推一路连播穿过舱外发射、“连接服务器”与世界加载；
            // 一旦进入任务且 LaunchCinema 移交操控权、玩家可以控制下坠空投舱时，立刻切 dropEnded=true 顺势平滑淡出。
            com.myhd2.hd2mission.entity.HellpodEntity pod=null;
            if (mc.player.getVehicle() instanceof com.myhd2.hd2mission.entity.HellpodEntity p) pod=p;
            else if (mc.getCameraEntity() instanceof com.myhd2.hd2mission.entity.HellpodEntity p) pod=p;
            if (inMission && pod!=null && pod.podState().descending()) podDescendingSeen=true;
            boolean canSteerPod=inMission && !departing && mc.screen==null
                    && pod!=null && pod.podState().descending();
            boolean unlockedInMission=inMission && !departing && scene!=Scene.SILENCE;
            boolean finishedFall=inMission && !departing && podDescendingSeen
                    && (pod==null || !pod.podState().descending());
            if (canSteerPod || unlockedInMission || finishedFall) {
                dropEnded=true;
                drop=false;
            } else {
                drop=true;
            }
        }
        Scene next=onDeck ? (departing?Scene.SILENCE:Scene.BRIDGE) : scene;
        var sounds=mc.getSoundManager();
        String group=groupFor(mc,next,drop,takeoffStarted);
        if (main!=null && !main.group.equals(group)) {
            if (fading!=null) sounds.stop(fading);
            fading=main;
            main=null;
            playlistIndex=0;
        }
        // Multi-part playlist: advance immediately when a non-looping segment finishes naturally.
        if (main!=null && !main.isLooping() && !sounds.isActive(main)) {
            String[] list=playlist(group);
            if (list.length>1) {
                playlistIndex=(main.index+1)%list.length;
                main=null;
            }
        }
        boolean canStartDrop = !"drop".equals(group) || !dropTrackLaunched;
        if (!"SILENCE".equals(group) && canStartDrop
                && (main==null || mc.player.tickCount%40==0 && !sounds.isActive(main))
                && mc.options.getSoundSourceVolume(SoundSource.MUSIC)>0
                && mc.options.getSoundSourceVolume(SoundSource.MASTER)>0) {
            // Vanilla adds 100 ticks to its next-song timer on every stopPlaying call.
            if (main==null && fading==null) mc.getMusicManager().stopPlaying();
            String[] list=playlist(group);
            playlistIndex=Math.floorMod(playlistIndex,list.length);
            main=new Track(group,playlistIndex);
            if ("drop".equals(group)) dropTrackLaunched=true;
            sounds.play(main);
        }
        if (fading!=null && fading.isStopped()) fading=null;
    }

    /** Renders the breach alert via {@link BreachBannerHud} at the original HUD pass position. */
    @SubscribeEvent public static void renderBreachBanner(
            net.neoforged.neoforge.client.event.RenderGuiEvent.Post event) {
        var g = event.getGuiGraphics();
        BreachBannerHud.render(g, Minecraft.getInstance().font);
    }
    private MissionScore(){}
}
