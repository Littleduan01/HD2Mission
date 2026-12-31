package com.myhd2.hd2mission.launch;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import com.myhd2.hd2protocol.OperationBinding;

final class OperationAdmissionTest {
    private final UUID mission = UUID.randomUUID(), creator = UUID.randomUUID(), member = UUID.randomUUID();
    private final UUID layout = UUID.randomUUID();
    private final String digest = "2a".repeat(32);
    private final OperationBinding op = new OperationBinding(UUID.randomUUID(),3,2,layout,"M01",1,10,null,0,digest);

    private LaunchManifest row(UUID owner, String booster, OperationBinding binding) {
        return new LaunchManifest(mission,owner,UUID.randomUUID(),"cinder","cinder_shelf",0,LaunchManifest.BLANK,
                new LaunchManifest.Drop(3,5),new Equipment("pack:a","pack:b"),"frag",booster,binding);
    }

    @Test void onlyTheFrozenCrewCanUseAnOperationLayout() {
        var captain = row(creator,null,op);
        var pilot = row(member,"vitality",op);
        String raw = captain.encode()+"~"+pilot.encode();
        assertTrue(LaunchManifest.needsOperationLayout(raw));
        assertEquals(captain,LaunchManifest.operationMember(raw,mission,creator,creator,layout,"M01",1,digest));
        assertEquals(pilot,LaunchManifest.operationMember(raw,mission,creator,member,layout,"M01",1,digest));
        assertEquals("vitality",LaunchManifest.teamBooster(raw,mission,creator));
        UUID outsider = UUID.randomUUID();
        assertNull(LaunchManifest.teamBooster(raw,mission,outsider));
        assertNull(LaunchManifest.operationMember(raw,mission,creator,outsider,layout,"M01",1,digest));
        assertNull(LaunchManifest.operationMember(raw,mission,member,creator,layout,"M01",1,digest));
        assertNull(LaunchManifest.operationMember(raw,mission,creator,member,UUID.randomUUID(),"M01",1,digest));
        assertNull(LaunchManifest.operationMember(raw,mission,creator,member,layout,"M01",2,digest));
        assertNull(LaunchManifest.operationMember(raw,mission,creator,member,layout,"M02",1,digest));
        assertNull(LaunchManifest.operationMember(raw,mission,creator,member,layout,"M01",1,"33".repeat(32)));
        assertNull(LaunchManifest.squad(raw,mission,mission+"/"+creator));
        assertNull(LaunchManifest.squad(raw,mission,mission+"/"+member));
        assertNull(LaunchManifest.operationMember(null,mission,creator,member,layout,"M01",1,digest));
    }

    @Test void legacyInsertionRetainsItsCreatorOnlyFallback() {
        var captain = row(creator,null,null);
        var pilot = row(member,"vitality",null);
        String raw = captain.encode()+"~"+pilot.encode();
        assertFalse(LaunchManifest.needsOperationLayout(raw));
        assertFalse(LaunchManifest.needsOperationLayout(null));
        assertEquals(captain,LaunchManifest.squad(raw,mission,mission+"/"+creator));
        assertNull(LaunchManifest.squad(raw,mission,mission+"/"+member));
        assertNull(LaunchManifest.operationMember(raw,mission,creator,member,layout,"M01",1,digest));
    }
}
