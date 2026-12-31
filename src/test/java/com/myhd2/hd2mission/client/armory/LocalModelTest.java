package com.myhd2.hd2mission.client.armory;

import java.io.IOException;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LocalModelTest {
    @TempDir Path config;

    private Path fixture(String name, String main) throws IOException {
        Path dir = Files.createDirectories(config.resolve(name));
        Files.writeString(dir.resolve("ysm.json"),"""
                {"spec":2,"metadata":{"name":"Test"},"files":{"player":{
                "model":{"main":"%s"},"texture":[{"uv":"local.png"}]}}}
                """.formatted(main));
        try (var in = getClass().getResourceAsStream("/assets/hd2mission/armory/basic.json")) {
            Files.copy(in,dir.resolve("main.json"));
        }
        return dir;
    }

    @Test void noImplicitServerCacheOrExport() throws IOException {
        fixture("yes_steve_model/cache/test","main.json");
        fixture("yes_steve_model/export/test","main.json");
        assertTrue(LocalModel.discover(config).isEmpty());
    }

    @Test void uniqueLocalKeysAndStableOrderEvenForEqualLabels() throws IOException {
        fixture("yes_steve_model/custom/suit","main.json");
        fixture("hd2mission/transmog/models/suit","main.json");
        fixture("yes_steve_model/builtin/group/suit","main.json");
        var list = LocalModel.discover(config);
        assertEquals(java.util.List.of("private/suit","custom/suit","builtin/group/suit"),
                list.stream().map(LocalModel.Entry::id).toList());
        assertThrows(IOException.class, () -> LocalModel.load(list.getFirst()));
    }

    @Test void rejectBrokenPathAndSkeletonWithoutLosingValidNeighbor() throws IOException {
        fixture("hd2mission/transmog/models/good","main.json");
        fixture("hd2mission/transmog/models/out","../good/main.json");
        fixture("hd2mission/transmog/models/abs","C:/outside.json");
        var bad = fixture("hd2mission/transmog/models/bad","main.json").resolve("main.json");
        Files.writeString(bad,Files.readString(bad).replace("\"LeftArm\"","\"OtherArm\""));
        Files.writeString(fixture("hd2mission/transmog/models/broken","main.json").resolve("ysm.json"),"{");
        var list = LocalModel.discover(config);
        assertEquals(1,list.size());
        assertEquals("private/good",list.getFirst().id());
    }
}
