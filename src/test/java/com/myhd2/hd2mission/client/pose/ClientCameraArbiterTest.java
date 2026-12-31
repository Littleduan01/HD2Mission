package com.myhd2.hd2mission.client.pose;

import com.myhd2.hd2core.client.camera.ClientCameraArbiter;
import net.minecraft.client.CameraType;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ClientCameraArbiterTest {
    private final Object tokenA = new Object();
    private final Object tokenB = new Object();

    @AfterEach
    void cleanSources() {
        ClientCameraArbiter.registerSource(ClientCameraArbiter.CameraOwner.STAR_MAP, null);
        ClientCameraArbiter.registerSource(ClientCameraArbiter.CameraOwner.BOARDING, null);
        ClientCameraArbiter.registerSource(ClientCameraArbiter.CameraOwner.PELICAN, null);
    }

    @Test
    void cameraTypeStackSavesBottomAndIsIdempotentPerToken() {
        var stack = new ClientCameraArbiter.CameraTypeStack();
        // First push captures user's FIRST_PERSON and switches to THIRD_PERSON_BACK.
        assertEquals(CameraType.THIRD_PERSON_BACK,
                stack.onPush(tokenA, CameraType.THIRD_PERSON_BACK, CameraType.FIRST_PERSON));
        assertEquals(1, stack.size());

        // Duplicate push of same token does not stack duplicates.
        assertNull(stack.onPush(tokenA, CameraType.THIRD_PERSON_BACK, CameraType.THIRD_PERSON_BACK));
        assertEquals(1, stack.size());
        assertNull(stack.onPop(new Object(), CameraType.THIRD_PERSON_BACK));

        // Second owner pushes THIRD_PERSON_FRONT; order top is latest pushed.
        assertEquals(CameraType.THIRD_PERSON_FRONT,
                stack.onPush(tokenB, CameraType.THIRD_PERSON_FRONT, CameraType.THIRD_PERSON_BACK));
        assertEquals(2, stack.size());

        // Popping non-top owner keeps top active.
        assertNull(stack.onPop(tokenA, CameraType.THIRD_PERSON_FRONT));
        assertEquals(1, stack.size());

        // Popping last owner restores the user's original FIRST_PERSON captured at stack bottom.
        assertEquals(CameraType.FIRST_PERSON,
                stack.onPop(tokenB, CameraType.THIRD_PERSON_FRONT));
        assertTrue(stack.isEmpty());
    }

    @Test
    void lensFramePriorityAndPelicanTwoArgRotationPreserved() {
        ClientCameraArbiter.registerSource(ClientCameraArbiter.CameraOwner.PELICAN,
                (cam, ent, pt) -> ClientCameraArbiter.LensFrame.pelican(new Vec3(1, 2, 3), 180f, 12f));
        ClientCameraArbiter.registerSource(ClientCameraArbiter.CameraOwner.BOARDING,
                (cam, ent, pt) -> ClientCameraArbiter.LensFrame.detached(new Vec3(4, 5, 6), 30f, -5f));
        ClientCameraArbiter.registerSource(ClientCameraArbiter.CameraOwner.STAR_MAP,
                (cam, ent, pt) -> ClientCameraArbiter.LensFrame.detached(new Vec3(7, 8, 9), 45f, 10f));

        List<String> calls = new ArrayList<>();
        var sink = new ClientCameraArbiter.CameraFrameSink() {
            @Override public void applyDetached(boolean detached) { calls.add("detached:" + detached); }
            @Override public void applyPosition(Vec3 position) { calls.add("pos:" + position.x); }
            @Override public void applyRotation(float yaw, float pitch) { calls.add("rot2:" + yaw + ":" + pitch); }
            @Override public void applyRotation(float yaw, float pitch, float roll) { calls.add("rot3:" + yaw + ":" + pitch + ":" + roll); }
        };

        // STAR_MAP wins over BOARDING and PELICAN.
        ClientCameraArbiter.applyCameraFrame(null, null, 0.5f, sink);
        assertEquals(List.of("detached:true", "pos:7.0", "rot3:45.0:10.0:0.0"), calls);

        // BOARDING wins when STAR_MAP absent.
        calls.clear();
        ClientCameraArbiter.registerSource(ClientCameraArbiter.CameraOwner.STAR_MAP, null);
        ClientCameraArbiter.applyCameraFrame(null, null, 0.5f, sink);
        assertEquals(List.of("detached:true", "pos:4.0", "rot3:30.0:-5.0:0.0"), calls);

        // PELICAN alone: must NOT touch detached and must call 2-arg setRotation.
        calls.clear();
        ClientCameraArbiter.registerSource(ClientCameraArbiter.CameraOwner.BOARDING, null);
        ClientCameraArbiter.applyCameraFrame(null, null, 0.5f, sink);
        assertEquals(List.of("pos:1.0", "rot2:180.0:12.0"), calls);

        // None active: sink untouched.
        calls.clear();
        ClientCameraArbiter.registerSource(ClientCameraArbiter.CameraOwner.PELICAN, null);
        ClientCameraArbiter.applyCameraFrame(null, null, 0.5f, sink);
        assertTrue(calls.isEmpty());
    }
}
