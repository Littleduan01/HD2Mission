package com.myhd2.hd2mission.client.armory;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.myhd2.hd2mission.HD2Mission;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Shared R3.1 display geometry, with an optional vanilla player pose for boarding. */
@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class ArmorStandModel {
    private ArmorStandModel() {}

    record Vertex(float x, float y, float z, float u, float v, float nx, float ny, float nz) {}
    record Mesh(Vertex[] helmet, Vertex[] body, Map<Joint, Vertex[]> parts,
                Map<Joint, Vertex[]> partBlood, Map<String, Vertex[]> boneBlood) {}
    private record Models(Mesh basic, Mesh scout) {
        Mesh select(String id) { return "scout".equals(id) ? scout : basic; }
    }

    private static final float BLOOD_OFFSET = 0.0028f;
    private static final Mesh EMPTY = new Mesh(new Vertex[0], new Vertex[0], Map.of(), Map.of(), Map.of());
    private static volatile Models loaded = new Models(EMPTY, EMPTY);

    private static ResourceLocation asset(String name) {
        return ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "armory/" + name);
    }
    private static final ResourceLocation ATLAS = asset("alloy.png");
    private static final RenderType[] BLOOD_TYPES = {
            RenderType.entityTranslucent(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "textures/entity/blood_body_1.png")),
            RenderType.entityTranslucent(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "textures/entity/blood_body_2.png")),
            RenderType.entityTranslucent(ResourceLocation.fromNamespaceAndPath(HD2Mission.MOD_ID, "textures/entity/blood_body_3.png"))
    };

    @SubscribeEvent
    public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new SimplePreparableReloadListener<Models>() {
            @Override protected Models prepare(ResourceManager resources, ProfilerFiller profiler) {
                try (var basic = resources.openAsReader(asset("basic.json"));
                     var scout = resources.openAsReader(asset("scout.json"))) {
                    return new Models(bake(basic), bake(scout));
                } catch (IOException | RuntimeException e) {
                    HD2Mission.logger().error("Cannot load the armory display geometry", e);
                    return new Models(EMPTY, EMPTY);
                }
            }

            @Override protected void apply(Models next, ResourceManager resources, ProfilerFiller profiler) {
                loaded = next;
            }
        });
    }

    /** Feet at the origin, Y up, visor facing -Z, 16 model units per block. */
    public static void draw(PoseStack pose, MultiBufferSource buffers, int light, String helmet, String armor) {
        Models models = loaded;
        VertexConsumer output = buffers.getBuffer(RenderType.entityCutoutNoCull(ATLAS));
        emit(models.select(armor).body, pose.last(), output, light);
        emit(models.select(helmet).helmet, pose.last(), output, light);
    }

    /** The roster can include players in other private worlds. Draw their frozen outfit without a live entity. */
    public static void portrait(PoseStack pose, MultiBufferSource buffers, int light,
                                com.myhd2.hd2mission.armory.Outfit outfit) {
        draw(pose,buffers,light,outfit.helmet(),outfit.armor());
        var cape=com.myhd2.hd2mission.client.cape.CapeRenderer.capeMaterial(outfit.cape(),0);
        if(cape!=null)drawRagdollCape(pose.last(),buffers.getBuffer(cape),light);
    }

    // Normal adult PlayerModel bind pivots, in pixels in its Y-down frame.
    // The left forearm also has a child pivot for reading the wrist instrument.
    enum Joint {
        HEAD(0,0), BODY(0,0), LEFT_ARM(5,2), LEFT_FOREARM(5,2), RIGHT_ARM(-5,2),
        LEFT_LEG(1.9f,12), RIGHT_LEG(-1.9f,12);

        private final float x, y;
        Joint(float x, float y) {
            this.x = x;
            this.y = y;
        }

        static Joint forBone(String bone) {
            return switch (bone) {
                case "Head" -> HEAD;
                case "LeftArm" -> LEFT_ARM;
                case "LeftForeArm" -> LEFT_FOREARM;
                case "RightArm", "RightForeArm" -> RIGHT_ARM;
                case "LeftLeg", "LeftLowerLeg" -> LEFT_LEG;
                case "RightLeg", "RightLowerLeg" -> RIGHT_LEG;
                default -> BODY;
            };
        }

        void align(PoseStack pose, ModelPart part) {
            // Convert feet-origin, Y-up data into part-local space, then
            // apply the live pose. In particular never subtract part.y here:
            // BoardingScene raises each foot by moving its hip independently.
            part.translateAndRotate(pose);
            pose.translate(-x/16f, (24-y)/16f, 0);
            pose.scale(-1,-1,1);
        }
    }

    /** The caller supplies the player's renderer transform and a posed adult model. */
    public static void drawPosed(PoseStack pose, MultiBufferSource buffers, int light,
                                 String helmet, String armor, PlayerModel<?> model) {
        drawPosed(pose,buffers,light,helmet,armor,model,0);
    }

    static void drawPosed(PoseStack pose, MultiBufferSource buffers, int light,
                          String helmet, String armor, PlayerModel<?> model, float wrist) {
        drawPosed(pose, buffers, light, helmet, armor, model, wrist > 0 ? p -> WristActor.bend(p, wrist) : null);
    }

    static void drawPosed(PoseStack pose, MultiBufferSource buffers, int light,
                          String helmet, String armor, PlayerModel<?> model, java.util.function.Consumer<PoseStack> elbow) {
        Models models = loaded;
        var body = models.select(armor).parts;
        if (body.isEmpty()) return;
        var out = buffers.getBuffer(RenderType.entityCutoutNoCull(ATLAS));
        drawPart(pose,out,light,Joint.HEAD,model.head,models.select(helmet).helmet);
        drawPart(pose,out,light,Joint.BODY,model.body,body.get(Joint.BODY));
        drawPart(pose,out,light,Joint.LEFT_ARM,model.leftArm,body.get(Joint.LEFT_ARM));
        pose.pushPose();
        try {
            Joint.LEFT_FOREARM.align(pose, model.leftArm);
            if (elbow != null) elbow.accept(pose);
            emit(body.get(Joint.LEFT_FOREARM),pose.last(),out,light);
        } finally {
            pose.popPose();
        }
        drawPart(pose,out,light,Joint.RIGHT_ARM,model.rightArm,body.get(Joint.RIGHT_ARM));
        drawPart(pose,out,light,Joint.LEFT_LEG,model.leftLeg,body.get(Joint.LEFT_LEG));
        drawPart(pose,out,light,Joint.RIGHT_LEG,model.rightLeg,body.get(Joint.RIGHT_LEG));
    }

    public static void drawLeftArm(PoseStack pose, MultiBufferSource buffers, int light, String armor) {
        var parts = loaded.select(armor).parts;
        if (parts.isEmpty()) return;
        var out = buffers.getBuffer(RenderType.entityCutoutNoCull(ATLAS));
        // Include the sleeve: the elbow can be inside a wide first-person field of view.
        emit(parts.get(Joint.LEFT_ARM),pose.last(),out,light);
        emit(parts.get(Joint.LEFT_FOREARM),pose.last(),out,light);
    }

    public static void drawRightArm(PoseStack pose, MultiBufferSource buffers, int light, String armor) {
        var parts = loaded.select(armor).parts;
        if (parts.isEmpty()) return;
        var out = buffers.getBuffer(RenderType.entityCutoutNoCull(ATLAS));
        emit(parts.get(Joint.RIGHT_ARM), pose.last(), out, light);
    }

    public static void drawFirstPersonArmBlood(PoseStack pose, MultiBufferSource buffers, int light,
                                               String armor, boolean left, int bloodLevel) {
        RenderType rt = bloodRenderType(bloodLevel);
        if (rt == null) return;
        var parts = loaded.select(armor).partBlood;
        if (parts.isEmpty()) return;
        var out = buffers.getBuffer(rt);
        if (left) {
            emit(parts.get(Joint.LEFT_ARM), pose.last(), out, light);
            emit(parts.get(Joint.LEFT_FOREARM), pose.last(), out, light);
        } else {
            emit(parts.get(Joint.RIGHT_ARM), pose.last(), out, light);
        }
    }

    public static RenderType bloodRenderType(int bloodLevel) {
        return bloodLevel <= 0 ? null : BLOOD_TYPES[Math.clamp(bloodLevel - 1, 0, 2)];
    }

    public static boolean hasModels() {
        return !loaded.basic.parts.isEmpty();
    }

    public static boolean hasBloodGeometry() {
        return !loaded.basic.boneBlood.isEmpty();
    }

    /**
     * Draw a single Helldiver YSM armor limb (with optional cape on TORSO and skin-tight Terminid blood)
     * in ArmorStandModel's feet-origin Y-up coordinate space for Sable Ragdolls / death corpses.
     */
    public static void drawRagdollPart(PoseStack pose, MultiBufferSource buffers, int light,
                                       String partName, String helmet, String armor,
                                       String cape, int bloodLevel) {
        Models models = loaded;
        Mesh bodyMesh = models.select(armor);
        Mesh headMesh = models.select(helmet);
        if (bodyMesh.parts.isEmpty() || headMesh.helmet.length == 0) return;

        RenderType armorType = RenderType.entityCutoutNoCull(ATLAS);
        VertexConsumer out = buffers.getBuffer(armorType);
        switch (partName) {
            case "HEAD" -> emit(headMesh.helmet, pose.last(), out, light);
            case "TORSO" -> emit(bodyMesh.parts.get(Joint.BODY), pose.last(), out, light);
            case "LEFT_ARM" -> {
                emit(bodyMesh.parts.get(Joint.LEFT_ARM), pose.last(), out, light);
                emit(bodyMesh.parts.get(Joint.LEFT_FOREARM), pose.last(), out, light);
            }
            case "RIGHT_ARM" -> emit(bodyMesh.parts.get(Joint.RIGHT_ARM), pose.last(), out, light);
            case "LEFT_LEG" -> emit(bodyMesh.parts.get(Joint.LEFT_LEG), pose.last(), out, light);
            case "RIGHT_LEG" -> emit(bodyMesh.parts.get(Joint.RIGHT_LEG), pose.last(), out, light);
            default -> { return; }
        }

        if ("TORSO".equals(partName) && cape != null && !cape.isEmpty()) {
            RenderType capeType = com.myhd2.hd2mission.client.cape.CapeRenderer.capeMaterial(cape, bloodLevel);
            if (capeType != null) {
                drawRagdollCape(pose.last(), buffers.getBuffer(capeType), light);
            }
        }

        if (bloodLevel > 0) {
            RenderType rt = bloodRenderType(bloodLevel);
            if (rt != null) {
                if (buffers instanceof MultiBufferSource.BufferSource bs) {
                    bs.endBatch(armorType);
                }
                VertexConsumer bloodOut = buffers.getBuffer(rt);
                switch (partName) {
                    case "HEAD" -> {
                        Vertex[] v = headMesh.partBlood.get(Joint.HEAD);
                        if (v != null && v.length > 0) emit(v, pose.last(), bloodOut, light);
                    }
                    case "TORSO" -> {
                        Vertex[] v = bodyMesh.partBlood.get(Joint.BODY);
                        if (v != null && v.length > 0) emit(v, pose.last(), bloodOut, light);
                    }
                    case "LEFT_ARM" -> {
                        Vertex[] v1 = bodyMesh.partBlood.get(Joint.LEFT_ARM);
                        Vertex[] v2 = bodyMesh.partBlood.get(Joint.LEFT_FOREARM);
                        if (v1 != null && v1.length > 0) emit(v1, pose.last(), bloodOut, light);
                        if (v2 != null && v2.length > 0) emit(v2, pose.last(), bloodOut, light);
                    }
                    case "RIGHT_ARM" -> {
                        Vertex[] v = bodyMesh.partBlood.get(Joint.RIGHT_ARM);
                        if (v != null && v.length > 0) emit(v, pose.last(), bloodOut, light);
                    }
                    case "LEFT_LEG" -> {
                        Vertex[] v = bodyMesh.partBlood.get(Joint.LEFT_LEG);
                        if (v != null && v.length > 0) emit(v, pose.last(), bloodOut, light);
                    }
                    case "RIGHT_LEG" -> {
                        Vertex[] v = bodyMesh.partBlood.get(Joint.RIGHT_LEG);
                        if (v != null && v.length > 0) emit(v, pose.last(), bloodOut, light);
                    }
                    default -> {}
                }
                if (buffers instanceof MultiBufferSource.BufferSource bs) {
                    bs.endBatch(rt);
                }
            }
        }
    }

    /** Draped Helldiver cape on the +Z back of the ragdoll/corpse torso (matches CapeCloth proportions). */
    private static void drawRagdollCape(PoseStack.Pose pose, VertexConsumer mesh, int light) {
        // Short shoulder yoke tucking into upper back armor
        float yokeTopY = 1.44f, yokeBotY = 1.38f;
        float yokeTopZ = 0.10f, yokeBotZ = 0.21f;
        float yokeHalfW = 0.33f;
        capeQuad(pose, mesh, light,
                -yokeHalfW, yokeTopY, yokeTopZ, 0f, 0f,
                 yokeHalfW, yokeTopY, yokeTopZ, 1f, 0f,
                 yokeHalfW, yokeBotY, yokeBotZ, 1f, 0.04f,
                -yokeHalfW, yokeBotY, yokeBotZ, 0f, 0.04f,
                0f, 0.92f, 0.39f);

        // 4 gently curved panels hanging behind the torso (+Z clears back plate at z=+0.186)
        int segs = 4;
        for (int i = 0; i < segs; i++) {
            float t0 = i / (float) segs;
            float t1 = (i + 1) / (float) segs;
            float y0 = Mth.lerp(t0, 1.38f, 0.30f);
            float y1 = Mth.lerp(t1, 1.38f, 0.30f);
            float z0 = 0.21f + 0.085f * t0 + 0.02f * Mth.sin(t0 * Mth.PI);
            float z1 = 0.21f + 0.085f * t1 + 0.02f * Mth.sin(t1 * Mth.PI);
            float w0 = Mth.lerp(t0, 0.33f, 0.39f);
            float w1 = Mth.lerp(t1, 0.33f, 0.39f);
            float v0 = 0.04f + 0.96f * t0;
            float v1 = 0.04f + 0.96f * t1;
            capeQuad(pose, mesh, light,
                    -w0, y0, z0, 0f, v0,
                     w0, y0, z0, 1f, v0,
                     w1, y1, z1, 1f, v1,
                    -w1, y1, z1, 0f, v1,
                    0f, 0.08f, 0.996f);
        }
    }

    private static void capeQuad(PoseStack.Pose pose, VertexConsumer mesh, int light,
                                 float x0, float y0, float z0, float u0, float v0,
                                 float x1, float y1, float z1, float u1, float v1,
                                 float x2, float y2, float z2, float u2, float v2,
                                 float x3, float y3, float z3, float u3, float v3,
                                 float nx, float ny, float nz) {
        mesh.addVertex(pose.pose(), x0, y0, z0).setColor(-1).setUv(u0, v0)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
        mesh.addVertex(pose.pose(), x3, y3, z3).setColor(-1).setUv(u3, v3)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
        mesh.addVertex(pose.pose(), x2, y2, z2).setColor(-1).setUv(u2, v2)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
        mesh.addVertex(pose.pose(), x1, y1, z1).setColor(-1).setUv(u1, v1)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
    }

    public static void emitBoneBlood(PoseStack pose, VertexConsumer out, int light,
                                     String helmet, String armor, String boneName) {
        Models models = loaded;
        Mesh mesh = "Head".equals(boneName) ? models.select(helmet) : models.select(armor);
        Vertex[] verts = mesh.boneBlood.get(boneName);
        if (verts != null && verts.length > 0) emit(verts, pose.last(), out, light);
    }

    /** Draw skin-tight Terminid blood over a posed SuitActor (stim, climb, wrist, or non-YSM fallback). */
    public static void drawPosedBlood(PoseStack pose, MultiBufferSource buffers, int light,
                                      String helmet, String armor, PlayerModel<?> model,
                                      float wrist, int bloodLevel) {
        drawPosedBlood(pose, buffers, light, helmet, armor, model,
                wrist > 0 ? p -> WristActor.bend(p, wrist) : null, bloodLevel);
    }

    static void drawPosedBlood(PoseStack pose, MultiBufferSource buffers, int light,
                               String helmet, String armor, PlayerModel<?> model,
                               java.util.function.Consumer<PoseStack> elbow, int bloodLevel) {
        RenderType rt = bloodRenderType(bloodLevel);
        if (rt == null) return;
        Models models = loaded;
        var body = models.select(armor).partBlood;
        var head = models.select(helmet).partBlood.get(Joint.HEAD);
        if (body.isEmpty() || head == null) return;
        // Ensure opaque armor writes depth before translucent blood composites over it.
        if (buffers instanceof MultiBufferSource.BufferSource bs) {
            bs.endBatch(RenderType.entityCutoutNoCull(ATLAS));
        }
        var out = buffers.getBuffer(rt);
        drawPart(pose, out, light, Joint.HEAD, model.head, head);
        drawPart(pose, out, light, Joint.BODY, model.body, body.get(Joint.BODY));
        drawPart(pose, out, light, Joint.LEFT_ARM, model.leftArm, body.get(Joint.LEFT_ARM));
        pose.pushPose();
        try {
            Joint.LEFT_FOREARM.align(pose, model.leftArm);
            if (elbow != null) elbow.accept(pose);
            emit(body.get(Joint.LEFT_FOREARM), pose.last(), out, light);
        } finally {
            pose.popPose();
        }
        drawPart(pose, out, light, Joint.RIGHT_ARM, model.rightArm, body.get(Joint.RIGHT_ARM));
        drawPart(pose, out, light, Joint.LEFT_LEG, model.leftLeg, body.get(Joint.LEFT_LEG));
        drawPart(pose, out, light, Joint.RIGHT_LEG, model.rightLeg, body.get(Joint.RIGHT_LEG));
    }

    private static void drawPart(PoseStack pose, VertexConsumer out, int light,
                                 Joint joint, ModelPart part, Vertex[] vertices) {
        pose.pushPose();
        try {
            joint.align(pose, part);
            emit(vertices, pose.last(), out, light);
        } finally {
            pose.popPose();
        }
    }

    /** Bake another unrotated Blockbench bone using the same face and UV conventions. */
    public static final class PropPart {
        private final Vertex[] mesh;
        public PropPart(JsonObject bone, int width, int height) {
            List<Vertex> points=new ArrayList<>();
            for (var box : bone.getAsJsonArray("cubes")) bakeCube(box.getAsJsonObject(),width,height,points);
            if (points.isEmpty()) throw new IllegalArgumentException("Empty prop part");
            mesh=points.toArray(Vertex[]::new);
        }
        public void draw(PoseStack pose,VertexConsumer out,int light) {emit(mesh,pose.last(),out,light);}
    }

    private static void emit(Vertex[] mesh, PoseStack.Pose pose, VertexConsumer out, int light) {
        for (Vertex v : mesh) {
            out.addVertex(pose.pose(), v.x, v.y, v.z).setColor(-1).setUv(v.u, v.v)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, v.nx, v.ny, v.nz);
        }
    }

    // The shipped Blockbench rigs have unrotated bones in model space and
    // explicit per-face UVs. Only the Head bone is swapped independently.
    static Mesh bake(Reader input) {
        var root = JsonParser.parseReader(input).getAsJsonObject();
        var geometry = root.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        var description = geometry.getAsJsonObject("description");
        float width = description.get("texture_width").getAsFloat();
        float height = description.get("texture_height").getAsFloat();
        var groups = new EnumMap<Joint,List<Vertex>>(Joint.class);
        var bloodGroups = new EnumMap<Joint,List<Vertex>>(Joint.class);
        var boneBloodLists = new HashMap<String,List<Vertex>>();
        for (Joint joint : Joint.values()) {
            groups.put(joint, new ArrayList<>());
            bloodGroups.put(joint, new ArrayList<>());
        }
        for (var value : geometry.getAsJsonArray("bones")) {
            var bone = value.getAsJsonObject();
            if (bone.has("rotation") && vector(bone.getAsJsonArray("rotation")).lengthSquared() != 0)
                throw new IllegalArgumentException("Mannequin requires an unrotated rest skeleton");
            if (!bone.has("cubes")) continue;
            String boneName = bone.get("name").getAsString();
            Joint joint = Joint.forBone(boneName);
            var vertices = groups.get(joint);
            var jointBlood = bloodGroups.get(joint);
            var perBone = boneBloodLists.computeIfAbsent(boneName, ignored -> new ArrayList<>());
            for (var cube : bone.getAsJsonArray("cubes")) {
                var box = cube.getAsJsonObject();
                bakeCube(box, width, height, vertices);
                bakeBloodCube(box, boneName, jointBlood, perBone);
            }
        }
        var parts = new EnumMap<Joint,Vertex[]>(Joint.class);
        var partBlood = new EnumMap<Joint,Vertex[]>(Joint.class);
        List<Vertex> body = new ArrayList<>();
        groups.forEach((joint, vertices) -> {
            if (vertices.isEmpty()) throw new IllegalArgumentException("Missing armor part: " + joint);
            parts.put(joint, vertices.toArray(Vertex[]::new));
            partBlood.put(joint, bloodGroups.get(joint).toArray(Vertex[]::new));
            if (joint != Joint.HEAD) body.addAll(vertices);
        });
        var boneBlood = new HashMap<String,Vertex[]>(boneBloodLists.size());
        boneBloodLists.forEach((name, verts) -> boneBlood.put(name, verts.toArray(Vertex[]::new)));
        return new Mesh(parts.get(Joint.HEAD), body.toArray(Vertex[]::new),
                Map.copyOf(parts), Map.copyOf(partBlood), Map.copyOf(boneBlood));
    }

    private static Vector3f vector(JsonArray a) {
        return new Vector3f(a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat());
    }

    // Corner bits are high X, high Y and high Z respectively. Vertices run
    // from UV top left down the left edge and around, with outward winding.
    // The negative extents on the exported top and bottom UVs are intentional.
    private enum Face {
        NORTH(3,1,0,2), SOUTH(6,4,5,7), EAST(7,5,1,3), WEST(2,0,4,6),
        UP(7,3,2,6), DOWN(1,5,4,0);
        final int[] corners;
        final String key;
        Face(int... corners) {
            this.corners = corners;
            this.key = name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    static void bakeCube(JsonObject cube, float width, float height, List<Vertex> output) {
        Vector3f min = vector(cube.getAsJsonArray("origin"));
        Vector3f size = vector(cube.getAsJsonArray("size"));
        // Restore Blockbench's right-handed coordinates from Bedrock export.
        min.x = -min.x - size.x;
        Vector3f max = new Vector3f(min).add(size);
        Vector3f pivot = new Vector3f();
        Quaternionf rotation = new Quaternionf();
        if (cube.has("rotation")) {
            pivot.set(vector(cube.getAsJsonArray("pivot")));
            pivot.x = -pivot.x;
            var angle = vector(cube.getAsJsonArray("rotation")).mul((float)(Math.PI/180));
            rotation.rotationZYX(angle.z, -angle.y, -angle.x);
        }
        Vector3f[] points = new Vector3f[8];
        for (int i=0; i<8; i++) {
            points[i] = new Vector3f((i&1)==0 ? min.x : max.x, (i&2)==0 ? min.y : max.y,
                    (i&4)==0 ? min.z : max.z).sub(pivot).rotate(rotation).add(pivot).div(16);
        }
        JsonObject mapping = cube.getAsJsonObject("uv");
        for (Face face : Face.values()) {
            var rect = mapping.getAsJsonObject(face.key);
            if (rect == null) continue;
            JsonArray uv = rect.getAsJsonArray("uv"), extent = rect.getAsJsonArray("uv_size");
            int[] idx = face.corners;
            Vector3f normal = new Vector3f(points[idx[1]]).sub(points[idx[0]])
                    .cross(new Vector3f(points[idx[3]]).sub(points[idx[0]]));
            if (normal.lengthSquared() == 0) continue;
            normal.normalize();
            for (int k=0; k<4; k++) {
                Vector3f p = points[idx[k]];
                float u = uv.get(0).getAsFloat() + (k>=2 ? extent.get(0).getAsFloat() : 0);
                float v = uv.get(1).getAsFloat() + (k==1 || k==2 ? extent.get(1).getAsFloat() : 0);
                output.add(new Vertex(p.x,p.y,p.z,u/width,v/height,normal.x,normal.y,normal.z));
            }
        }
    }

    private static float boneBloodPhase(String bone) {
        return switch (bone) {
            case "UpBody" -> 0.08f;
            case "UpperBody" -> 0.21f;
            case "Head" -> 0.36f;
            case "LeftArm" -> 0.49f;
            case "LeftForeArm" -> 0.55f;
            case "RightArm" -> 0.69f;
            case "RightForeArm" -> 0.74f;
            case "LeftLeg" -> 0.29f;
            case "LeftLowerLeg" -> 0.33f;
            case "RightLeg" -> 0.83f;
            case "RightLowerLeg" -> 0.87f;
            default -> 0.50f;
        };
    }

    private static void bakeBloodCube(JsonObject cube, String boneName,
                                      List<Vertex> jointOut, List<Vertex> boneOut) {
        Vector3f min = vector(cube.getAsJsonArray("origin"));
        Vector3f size = vector(cube.getAsJsonArray("size"));
        min.x = -min.x - size.x;
        Vector3f max = new Vector3f(min).add(size);
        Vector3f pivot = new Vector3f();
        Quaternionf rotation = new Quaternionf();
        if (cube.has("rotation")) {
            pivot.set(vector(cube.getAsJsonArray("pivot")));
            pivot.x = -pivot.x;
            var angle = vector(cube.getAsJsonArray("rotation")).mul((float) (Math.PI / 180));
            rotation.rotationZYX(angle.z, -angle.y, -angle.x);
        }
        Vector3f[] points = new Vector3f[8];
        for (int i = 0; i < 8; i++) {
            points[i] = new Vector3f((i & 1) == 0 ? min.x : max.x, (i & 2) == 0 ? min.y : max.y,
                    (i & 4) == 0 ? min.z : max.z).sub(pivot).rotate(rotation).add(pivot).div(16);
        }
        JsonObject mapping = cube.getAsJsonObject("uv");
        float bonePhase = boneBloodPhase(boneName);
        for (Face face : Face.values()) {
            if (mapping.getAsJsonObject(face.key) == null) continue;
            int[] idx = face.corners;
            Vector3f normal = new Vector3f(points[idx[1]]).sub(points[idx[0]])
                    .cross(new Vector3f(points[idx[3]]).sub(points[idx[0]]));
            if (normal.lengthSquared() == 0) continue;
            normal.normalize();
            float ax = Math.abs(normal.x), ay = Math.abs(normal.y), az = Math.abs(normal.z);
            float sideShift = (normal.z > 0.2f ? 0.17f : 0f) + (normal.x > 0.2f ? 0.11f : 0f)
                    + (normal.y < -0.2f ? 0.23f : 0f);
            float rawShift = bonePhase + sideShift;
            rawShift -= (float) Math.floor(rawShift);
            float uCenter = 0.24f + rawShift * 0.52f;
            for (int k = 0; k < 4; k++) {
                Vector3f p = points[idx[k]];
                float h = (az >= ax && az >= ay) ? p.x : (ax >= ay ? p.z : (p.x + p.z * 0.65f));
                float u = Mth.clamp(uCenter + h * 0.42f, 0.01f, 0.99f);
                float v = Mth.clamp(1.0f - p.y / 2.08f, 0.01f, 0.99f);
                Vertex vert = new Vertex(
                        p.x + normal.x * BLOOD_OFFSET,
                        p.y + normal.y * BLOOD_OFFSET,
                        p.z + normal.z * BLOOD_OFFSET,
                        u, v, normal.x, normal.y, normal.z);
                jointOut.add(vert);
                boneOut.add(vert);
            }
        }
    }
}
