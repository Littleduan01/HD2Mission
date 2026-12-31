package com.myhd2.hd2mission.client.armory;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.myhd2.hd2mission.client.HomecomingClient;
import com.myhd2.hd2mission.client.cape.CapeRenderer;
import com.myhd2.hd2mission.client.launch.BoardingScene;
import com.myhd2.hd2mission.client.medic.*;
import com.myhd2.hd2mission.client.starmap.StarCamera;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Client-only. Two independent texture slots. Preview never writes the applied choice. */
@EventBusSubscriber(modid="hd2mission", value=Dist.CLIENT)
public final class LocalAppearance {
    private LocalAppearance() {}
    private static final String PLAYER_RENDERER = YsmCompatFacade.PLAYER_RENDERER_CLASS;
    private static final ResourceLocation LIVE = id("live"), PREVIEW = id("preview");
    private static ResourceLocation id(String slot) {
        return ResourceLocation.fromNamespaceAndPath("hd2mission","local_appearance/"+slot);
    }
    private record Skin(LocalModel.Entry entry, LocalModel model, ResourceLocation texture) {
        void release() { Minecraft.getInstance().getTextureManager().release(texture); }
        void emit(PoseStack.Pose rest, PoseStack.Pose[] bones, MultiBufferSource buffers, int light, int overlay) {
            var out = buffers.getBuffer(RenderType.entityCutoutNoCull(texture));
            var parts = model.parts();
            for (int i = 0; i < parts.length; i++) {
                var at = bones == null ? rest : bones[i];
                for (var v : parts[i]) out.addVertex(at.pose(),v.x(),v.y(),v.z()).setColor(-1)
                        .setUv(v.u(),v.v()).setOverlay(overlay).setLight(light).setNormal(at,v.nx(),v.ny(),v.nz());
            }
        }
    }
    private static UUID owner;
    private static int entityId, levelId, generation, request, selected;
    private static boolean drawn, browsing, loading, reading, unavailable, writeFailed, enabled;
    private static String choice = "";
    private static Skin active, preview;
    private static List<LocalModel.Entry> entries = List.of();
    private static CompletableFuture<Void> writes = CompletableFuture.completedFuture(null);

    private static Path config() { return Minecraft.getInstance().gameDirectory.toPath().resolve("config"); }
    private static Path preference(Path config, UUID owner) {
        return config.resolve("hd2mission/transmog").resolve(owner+".txt");
    }
    private static String read(Path path) {
        try {
            if (Files.isRegularFile(path) && Files.size(path) <= 1024) return Files.readString(path).strip();
        } catch (IOException ignored) {}
        return "";
    }
    private static void save(String id, boolean enable) {
        choice = id;
        enabled = enable;
        unavailable = writeFailed = false;
        var path = preference(config(),owner);
        int epoch = generation;
        writes = writes.handleAsync((v,err) -> {
            try {
                Files.createDirectories(path.getParent());
                var temp = Files.createTempFile(path.getParent(),"appearance-", ".tmp");
                try {
                    Files.writeString(temp,(enable ? "on\n" : "off\n")+id);
                    Files.move(temp,path,StandardCopyOption.REPLACE_EXISTING);
                } finally { Files.deleteIfExists(temp); }
            } catch (IOException | RuntimeException ex) {
                Minecraft.getInstance().execute(() -> { if (epoch == generation) writeFailed = true; });
            }
            return null;
        },Util.ioPool());
    }
    private static void reset() {
        generation++;
        cancel();
        owner = null;
        choice = "";
        drawn = reading = loading = unavailable = writeFailed = enabled = false;
        if (active != null) active.release();
        active = null;
        entries = List.of();
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        // Keep active skin & discovered catalog warm across Velocity server transfers;
        // only destroy GPU texture and cached catalog on true disconnect.
        if (e.getConnection() == null || !e.getConnection().isConnected()) {
            reset();
        } else {
            cancel();
            drawn = false;
        }
    }
    @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent e) {
        e.registerReloadListener((ResourceManagerReloadListener) resources -> {
            boolean resume = browsing;
            reset();
            browsing = resume;
        });
    }
    @SubscribeEvent public static void frame(RenderLevelStageEvent e) {
        if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) drawn = false;
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post e) {
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof net.minecraft.client.gui.screens.TitleScreen
                || mc.screen instanceof net.minecraft.client.gui.screens.DisconnectedScreen) {
            if (owner != null) reset();
            return;
        }
        if (mc.player == null || mc.level == null) {
            // Transient null level during Velocity transfer: keep active skin & entries alive.
            drawn = false;
            return;
        }
        var p = mc.player;
        int curEntity = System.identityHashCode(p);
        int curLevel = System.identityHashCode(mc.level);
        if (p.getUUID().equals(owner)) {
            // Same player across dimension/server switch: rebind identity without re-scanning disk or rebuilding texture!
            if (entityId != curEntity || levelId != curLevel) {
                entityId = curEntity;
                levelId = curLevel;
                drawn = false;
            }
            if (active != null && !loading && !browsing && p.tickCount % 100 == 0) {
                var skin = active;
                CompletableFuture.supplyAsync(() -> skin.model().available(),Util.ioPool()).thenAcceptAsync(ok -> {
                    if (!ok && active == skin) {
                        active.release();
                        active = null;
                        unavailable = true;
                    }
                },mc);
            }
            return;
        }
        boolean resume = browsing;
        reset();
        browsing = resume;
        owner = p.getUUID();
        entityId = curEntity;
        levelId = curLevel;
        int epoch = generation;
        Path file = preference(config(),owner);
        reading = true;
        writes.thenApplyAsync(v -> read(file),Util.ioPool()).exceptionally(err -> "").thenAcceptAsync(id -> {
            if (epoch != generation || !reading) return;
            reading = false;
            enabled = id.startsWith("on\n");
            choice = id.substring(id.indexOf('\n')+1);
            if (browsing || enabled) refresh();
        },mc);
    }

    private record Decoded(LocalModel model, NativeImage image) {
        void closeImage() { if (image != null) image.close(); }
    }
    private record Catalog(List<LocalModel.Entry> list, LocalModel.Entry match, Decoded decoded) {}
    private static Decoded loadDecoded(LocalModel.Entry entry) {
        try {
            LocalModel model = LocalModel.load(entry);
            NativeImage image = NativeImage.read(model.png());
            return new Decoded(model, image);
        } catch (IOException | RuntimeException | StackOverflowError invalid) {
            return null;
        }
    }
    private static Skin upload(LocalModel.Entry entry, Decoded decoded, ResourceLocation slot) {
        if (decoded == null || decoded.model() == null || decoded.image() == null) {
            if (decoded != null) decoded.closeImage();
            return null;
        }
        try {
            var pixels = new DynamicTexture(decoded.image());
            Minecraft.getInstance().getTextureManager().register(slot,pixels);
            return new Skin(entry,decoded.model(),slot);
        } catch (RuntimeException ex) {
            decoded.closeImage();
            return null;
        }
    }

    public static void open() { browsing = true; if (!reading) refresh(); }
    private static void refresh() {
        int epoch = generation, ticket = ++request;
        Path root = config();
        String current = choice;
        boolean restore = enabled;
        loading = true;
        CompletableFuture.supplyAsync(() -> {
            try {
                var list = LocalModel.discover(root);
                var match = list.stream().filter(e -> e.id().equals(current)).findFirst().orElse(null);
                return new Catalog(list,match,!restore || match == null ? null : loadDecoded(match));
            } catch (IOException | RuntimeException ex) { return new Catalog(List.of(),null,null); }
        },Util.ioPool()).exceptionally(err -> new Catalog(List.of(),null,null)).thenAcceptAsync(c -> {
            if (generation != epoch || ticket != request) {
                if (c.decoded() != null) c.decoded().closeImage();
                return;
            }
            entries = c.list();
            selected = c.match() == null ? 0 : Math.max(0,entries.indexOf(c.match()));
            if (active != null) active.release();
            active = upload(c.match(),c.decoded(),LIVE);
            unavailable = enabled && active == null;
            loading = false;
            if (browsing && !entries.isEmpty()) select(0);
        },Minecraft.getInstance());
    }
    public static void select(int delta) {
        if (!browsing || reading || loading || entries.isEmpty()) return;
        selected = Math.floorMod(selected+delta, entries.size());
        if (preview != null) preview.release();
        preview = null;
        int ticket = ++request;
        var entry = entries.get(selected);
        loading = true;
        CompletableFuture.supplyAsync(() -> loadDecoded(entry),Util.ioPool()).exceptionally(err -> null).thenAcceptAsync(data -> {
            if (ticket != request || !browsing) {
                if (data != null) data.closeImage();
                if (ticket == request) loading = false;
                return;
            }
            loading = false;
            preview = upload(entry,data,active != null && active.texture().equals(PREVIEW) ? LIVE : PREVIEW);
        },Minecraft.getInstance());
    }
    public static void cancel() {
        browsing = false;
        if (preview != null) preview.release();
        preview = null;
    }
    public static boolean apply() {
        if (!browsing || loading || preview == null || owner == null) return false;
        if (active != null) active.release();
        active = preview;
        preview = null;
        save(active.entry().id(),true);
        cancel();
        return true;
    }
    public static void disable() {
        request++;
        loading = reading = drawn = false;
        if (active != null) active.release();
        active = null;
        if (owner != null) save(choice,false);
        cancel();
    }
    public static String current() {
        if (writeFailed) return "本机保存失败";
        if (unavailable) return "模型失效 · 已恢复装备";
        return active == null ? "关闭" : active.entry().label();
    }
    public static String label() {
        if (reading || loading) return "正在读取本机模型…";
        if (entries.isEmpty()) return "未找到兼容模型";
        return (selected+1)+" / "+entries.size()+"  "+entries.get(selected).label();
    }
    public static boolean ready() { return browsing && !loading && preview != null; }
    public static boolean empty() { return entries.isEmpty(); }
    public static boolean busy() { return reading || loading; }
    public static void preview(PoseStack pose, MultiBufferSource buffers) {
        if (ready()) preview.emit(pose.last(),null,buffers,0xf000f0,OverlayTexture.NO_OVERLAY);
    }

    public static boolean replaced(Entity player) { return drawn && player == Minecraft.getInstance().player; }
    public static boolean draw(Object renderer,Object attachment,Object rig,PoseStack pose,
                               MultiBufferSource buffers,int light,int overlay) {
        if (active == null || !renderer.getClass().getName().equals(PLAYER_RENDERER)) return false;
        var mc = Minecraft.getInstance();
        var p = mc.player;
        if (!com.myhd2.hd2mission.client.pose.ClientPoseArbiter.shouldDrawLocalAppearance(
                p, renderer.getClass().getName().equals(PLAYER_RENDERER), active != null,
                p != null && p.getUUID().equals(owner) && System.identityHashCode(p) == entityId,
                p != null && mc.getCameraEntity() == p, mc.options.getCameraType().isFirstPerson(),
                ArmoryClient.self() != null)) return false;
        try {
            var bones = YsmArmorBlood.sampleSelf(p,attachment,rig,pose);
            if (bones == null) return false;
            active.emit(null,bones,buffers,light,overlay);
            drawn = true;
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) {
            active.release();
            active = null;
            unavailable = true;
            return false;
        }
    }
}
