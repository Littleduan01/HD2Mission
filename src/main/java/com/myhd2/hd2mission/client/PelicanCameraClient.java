package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.HD2Mission;
import com.myhd2.hd2mission.entity.PelicanEntity;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import com.myhd2.hd2mission.core.PelicanFlight;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = HD2Mission.MOD_ID, value = Dist.CLIENT)
public final class PelicanCameraClient {
    private static final Object CAMERA_TOKEN = new Object();
    private static boolean cameraPushed;
    private static int flight = -1;
    private static Vec3 previousAircraft, eye;

    /** Integrate only the followed fraction of each displacement. Once the tracking
     * weight reaches zero the camera stays at one world point, even at low frame rates. */
    public static Vec3 departureEye(PelicanEntity ship, Vec3 aircraft, float partialTick) {
        double h = Math.toRadians(ship.homeHeading());
        Vec3 offset = new Vec3(8*Math.cos(h)-16*Math.sin(h), 5.7, 8*Math.sin(h)+16*Math.cos(h));
        if (flight != ship.getId() || previousAircraft == null || ship.phase() == 2) {
            flight = ship.getId();
            eye = aircraft.add(offset);
        } else {
            double follow = 1 - PelicanFlight.smooth((ship.phaseAge()+partialTick-18)/22.0);
            eye = eye.add(aircraft.subtract(previousAircraft).scale(follow));
        }
        previousAircraft = aircraft;
        return eye;
    }

    private PelicanCameraClient() {}

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        boolean cinematic = mc.player != null && !mc.player.isSpectator()
                && mc.player.getVehicle() instanceof PelicanEntity ship
                && (ship.isDepartureLocked() || ship.boardingProgress(mc.player, 0) < 1);
        if (cinematic && !cameraPushed) {
            cameraPushed = true;
            com.myhd2.hd2core.client.camera.ClientCameraArbiter.pushCameraType(CAMERA_TOKEN, CameraType.THIRD_PERSON_BACK);
        } else if (!cinematic && cameraPushed) {
            cameraPushed = false;
            com.myhd2.hd2core.client.camera.ClientCameraArbiter.popCameraType(CAMERA_TOKEN);
            previousAircraft = eye = null;
            flight = -1;
        }
    }
}
