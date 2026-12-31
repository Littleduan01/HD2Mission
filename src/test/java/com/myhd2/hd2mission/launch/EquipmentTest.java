package com.myhd2.hd2mission.launch;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EquipmentTest {
    private final Equipment gear = new Equipment("pack:first","pack:second");
    private final List<Equipment.Choice> options = List.of(
            new Equipment.Choice(gear.primary(),"主手",true),
            new Equipment.Choice(gear.secondary(),"副手",false),
            new Equipment.Choice("pack:another","其他主手",true));

    @Test void requiresBothSlotsFromCurrentCatalog() {
        assertEquals(gear,Equipment.resolve(options,gear.primary(),gear.secondary()));
        assertNull(Equipment.resolve(options,"",""));
        assertNull(Equipment.resolve(options,"",gear.secondary()));
        assertNull(Equipment.resolve(options,gear.primary(),""));
        assertNull(Equipment.resolve(options,gear.secondary(),gear.primary()));
        assertNull(Equipment.resolve(options,gear.primary(),"pack:another"));
        assertNull(Equipment.resolve(options,"pack:unknown",gear.secondary()));
        assertNull(Equipment.resolve(List.of(),gear.primary(),gear.secondary()));
    }

    @Test void manifestPreservesDropOwnerAndStratagems() {
        var mission=UUID.randomUUID();
        var player=UUID.randomUUID();
        var visit=UUID.randomUUID();
        var slots=List.of("-", LaunchManifest.OPTIONS.getFirst(), "-", "-");
        var m=new LaunchManifest(mission,player,visit,"cinder","cinder_rift",2,slots,
                new LaunchManifest.Drop(12,-15),gear);
        var wire=m.encode();
        assertEquals(m,LaunchManifest.read(wire,mission,player));
        assertNull(LaunchManifest.read(wire,mission,visit));
        assertNull(LaunchManifest.read(wire,visit,player));
        for (String bad: List.of("", "pack:first","pack:bad,slot","pack:bad|slot",
                "slots","INVALID:value","pack:"+"a".repeat(60)))
            assertNull(LaunchManifest.read(wire.replace(gear.secondary(),bad),mission,player));
        var withoutGrenade=LaunchManifest.read(wire.substring(0,wire.lastIndexOf('|')),mission,player);
        assertNotNull(withoutGrenade);
        assertEquals(LaunchManifest.DEFAULT_GRENADE,withoutGrenade.grenade());
        assertEquals(LaunchManifest.DEFAULT_GRENADE,m.grenade());
        var carried=new LaunchManifest(mission,player,visit,"cinder","cinder_rift",2,slots,
                new LaunchManifest.Drop(12,-15),gear,"impact");
        assertEquals(carried,LaunchManifest.read(carried.encode(),mission,player));
        assertNull(LaunchManifest.read(wire+"|smoke",mission,player));
        var legacy=LaunchManifest.read(wire.substring(0,wire.indexOf("|pack:")),mission,player);
        assertNotNull(legacy);
        assertNull(legacy.equipment());
    }
}
