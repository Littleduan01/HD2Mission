package com.myhd2.hd2mission.client.armory;

import com.google.gson.*;
import com.myhd2.hd2mission.client.armory.ArmorStandModel.Vertex;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Data-only subset of YSM spec 2. No scripts, native packages, sync cache or external resources. */
record LocalModel(Vertex[][] parts, byte[] png, List<Path> files) {
    boolean available() { return files.stream().allMatch(f -> Files.isRegularFile(f,LinkOption.NOFOLLOW_LINKS)); }
    static final String[] BONES = {
            "Root", "MAllBody", "AllBody",
            "UpBody", "UpperBody",
            "AllHead", "MHead", "Head",
            "Arm", "LeftArm", "LeftForeArm", "RightArm", "RightForeArm",
            "DownBody", "LeftLeg", "LeftLowerLeg", "RightLeg", "RightLowerLeg"
    };
    // Same order as BONES. Bind extra clothing/hair to the nearest driven ancestor.
    static final int[] PARENTS = {-1,0,1,2,3,4,5,6,4,8,9,8,11,2,13,14,13,16};
    private static final float[][] PIVOTS = {{0,0},{0,12},{0,12},{0,12},{0,18},{0,24},{0,24},{0,24},
            {0,22},{5,21.5f},{6,17.5f},{-5,21.5f},{-6,17.5f},{-1.9f,12},{1.9f,12},{2,6},{-1.9f,12},{-2,6}};
    record Entry(String id, String label, Path folder) {}

    static List<Entry> discover(Path config) throws IOException {
        List<Entry> out = new ArrayList<>();
        Path own = config.resolve("hd2mission/transmog/models");
        Files.createDirectories(own);
        scan(own, "private", out);
        scan(config.resolve("yes_steve_model/custom"), "custom", out);
        scan(config.resolve("yes_steve_model/builtin"), "builtin", out);
        return List.copyOf(out);
    }

    private static void scan(Path root, String source, List<Entry> out) {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return;
        try (var walk = Files.walk(root, 4)) {
            for (Path f : walk.limit(4096).filter(p -> p.endsWith("ysm.json")
                    && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).sorted().toList()) {
                if (out.size() >= 128) break;
                try {
                    Path folder = f.getParent();
                    String id = source + "/" + root.relativize(folder).toString().replace('\\','/');
                    if (id.length() > 240 || id.chars().anyMatch(Character::isISOControl)) continue;
                    var meta = json(folder, "ysm.json", 256_000);
                    var player = meta.getAsJsonObject("files").getAsJsonObject("player");
                    // Do not offer incompatible rigs as usable appearances.
                    skeleton(geometry(folder, player));
                    texture(player);
                    String name = folder.getFileName().toString();
                    var info = meta.getAsJsonObject("metadata");
                    if (info != null && info.has("name") && info.get("name").isJsonPrimitive())
                        name = info.get("name").getAsString();
                    name = name.replaceAll("[\\p{Cntrl}§]", "").strip();
                    if (name.isEmpty()) name = folder.getFileName().toString();
                    out.add(new Entry(id, name.substring(0, Math.min(64, name.length())), folder));
                } catch (IOException | RuntimeException | StackOverflowError invalid) { /* skip this folder */ }
            }
        } catch (IOException | java.io.UncheckedIOException ignored) { /* optional root */ }
    }

    private static byte[] read(Path folder, String relative, int max) throws IOException {
        if (relative.isBlank() || relative.contains(":") || relative.startsWith("/") || relative.contains("\\"))
            throw new IOException();
        Path file = folder;
        for (Path part : Path.of(relative)) {
            if (part.toString().equals("..")) throw new IOException();
            file = file.resolve(part);
            if (Files.isSymbolicLink(file)) throw new IOException();
        }
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                || !file.toRealPath().startsWith(folder.toRealPath())) throw new IOException();
        try (var in = Files.newInputStream(file)) {
            byte[] bytes = in.readNBytes(max + 1);
            if (bytes.length > max) throw new IOException();
            return bytes;
        }
    }

    private static JsonObject json(Path folder, String file, int limit) throws IOException {
        return JsonParser.parseString(new String(read(folder, file, limit), StandardCharsets.UTF_8)).getAsJsonObject();
    }
    private static JsonObject geometry(Path folder, JsonObject player) throws IOException {
        String main = player.getAsJsonObject("model").get("main").getAsString();
        return json(folder, main, 2_000_000).getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
    }
    private static String texture(JsonObject player) {
        var t = player.getAsJsonArray("texture").get(0);
        return (t.isJsonObject() ? t.getAsJsonObject().get("uv") : t).getAsString();
    }

    private static Map<String,JsonObject> skeleton(JsonObject g) {
        var byName = new LinkedHashMap<String,JsonObject>();
        var bones = g.getAsJsonArray("bones");
        require(bones.size() <= 512);
        for (var element : bones) {
            var b = element.getAsJsonObject();
            require(byName.put(b.get("name").getAsString(), b) == null);
        }
        String[] names = BONES;
        for (int i = 0; i < names.length; i++) {
            var b = byName.get(names[i]);
            require(b != null && (i == 0 ? !b.has("parent")
                    : names[PARENTS[i]].equals(b.get("parent").getAsString())));
            var pivot = b.getAsJsonArray("pivot");
            for (int k = 0; k < 3; k++)
                require(Math.abs(pivot.get(k).getAsFloat() - (k == 2 ? 0 : PIVOTS[i][k])) < .55f);
        }
        return byName;
    }

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("Unsupported local geometry");
    }

    static LocalModel load(Entry entry) throws IOException {
        Path folder = entry.folder();
        var player = json(folder,"ysm.json",256_000).getAsJsonObject("files").getAsJsonObject("player");
        var g = geometry(folder, player);
        var desc = g.getAsJsonObject("description");
        int w = desc.get("texture_width").getAsInt(), h = desc.get("texture_height").getAsInt();
        require(w > 0 && h > 0 && w <= 4096 && h <= 4096);
        byte[] png = read(folder,texture(player),8_388_608);
        var header = ByteBuffer.wrap(png);
        require(header.getLong() == 0x89504e470d0a1a0aL && header.getInt(12) == 0x49484452);
        int width = header.getInt(16), height = header.getInt(20);
        require(width > 0 && height > 0 && width <= 2048 && height <= 2048 && width*h == height*w);
        var byName = skeleton(g);
        var names = List.of(BONES);
        List<List<Vertex>> parts = new ArrayList<>();
        for (String ignored : names) parts.add(new ArrayList<>());
        int cubes = 0;
        for (var bone : byName.values()) {
            if (!bone.has("cubes")) continue;
            var parent = bone;
            int i, depth = 0;
            while (true) {
                require(++depth <= 48);
                if (parent.has("rotation")) for (var v : parent.getAsJsonArray("rotation")) require(v.getAsFloat() == 0);
                i = names.indexOf(parent.get("name").getAsString());
                if (i >= 0) break;
                parent = byName.get(parent.get("parent").getAsString());
            }
            for (var c : bone.getAsJsonArray("cubes")) {
                require(++cubes <= 2048);
                var cube = c.getAsJsonObject();
                var size = cube.getAsJsonArray("size");
                var origin = cube.getAsJsonArray("origin");
                if (cube.get("uv").isJsonArray()) unpackUv(cube, size);
                float inflate = cube.has("inflate") ? cube.get("inflate").getAsFloat() : 0;
                for (int k = 0; k < 3; k++) {
                    origin.set(k,new JsonPrimitive(origin.get(k).getAsFloat()-inflate));
                    size.set(k,new JsonPrimitive(size.get(k).getAsFloat()+2*inflate));
                }
                ArmorStandModel.bakeCube(cube,w,h,parts.get(i));
            }
        }
        for (int i : new int[]{7,9,11,14,16}) require(!parts.get(i).isEmpty());
        require(!parts.get(3).isEmpty() || !parts.get(4).isEmpty());
        for (var part : parts) for (var v : part)
            require(Math.abs(v.x()) < 4 && Math.abs(v.y()) < 4 && Math.abs(v.z()) < 4
                    && Float.isFinite(v.u()+v.v()+v.nx()+v.ny()+v.nz()));
        return new LocalModel(parts.stream().map(p -> p.toArray(Vertex[]::new)).toArray(Vertex[][]::new), png,
                List.of(folder.resolve("ysm.json"),folder.resolve(player.getAsJsonObject("model").get("main").getAsString()),
                        folder.resolve(texture(player))));
    }

    private static void unpackUv(JsonObject cube, JsonArray size) {
        JsonArray uv = cube.getAsJsonArray("uv");
        float u = uv.get(0).getAsFloat(), v = uv.get(1).getAsFloat();
        float x = size.get(0).getAsFloat(), y = size.get(1).getAsFloat(), z = size.get(2).getAsFloat();
        boolean mirror = cube.has("mirror") && cube.get("mirror").getAsBoolean();
        var map = new JsonObject();
        face(map,"north",u+z,v+z,x,y,mirror);
        face(map,"south",u+2*z+x,v+z,x,y,mirror);
        face(map,mirror?"west":"east",u,v+z,z,y,mirror);
        face(map,mirror?"east":"west",u+z+x,v+z,z,y,mirror);
        face(map,"up",u+z+x,v+z,-x,-z,mirror);
        face(map,"down",u+z+2*x,v,-x,z,mirror);
        cube.add("uv",map);
    }

    private static void face(JsonObject map, String name, float u, float v, float w, float h, boolean flip) {
        var rect = new JsonObject();
        JsonArray start = new JsonArray(), extent = new JsonArray();
        start.add(flip ? u+w : u); start.add(v);
        extent.add(flip ? -w : w); extent.add(h);
        rect.add("uv",start); rect.add("uv_size",extent); map.add(name,rect);
    }
}
