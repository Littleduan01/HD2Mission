package com.myhd2.hd2mission.client.mixin;

import com.myhd2.hd2core.client.camera.ClientCameraArbiter;
import com.myhd2.hd2mission.client.HomecomingClient;
import com.myhd2.hd2mission.client.PelicanCameraClient;
import com.myhd2.hd2mission.client.launch.BoardingScene;
import com.myhd2.hd2mission.client.starmap.StarCamera;
import com.myhd2.hd2mission.entity.PelicanEntity;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Single merged Camera.setup TAIL mixin replacing PelicanCameraMixin, StarCameraMixin and
 * BoardCameraMixin. Lens decisions and priority live in ClientCameraArbiter (hd2core).
 */
@Mixin(Camera.class)
abstract class CameraArbiterMixin implements ClientCameraArbiter.CameraFrameSink {
    @Shadow private boolean detached;

    @Shadow protected abstract void setPosition(Vec3 position);

    @Shadow protected abstract void setRotation(float yaw, float pitch);

    @Shadow protected abstract void setRotation(float yaw, float pitch, float roll);

    static {
        // StarCameraMixin (highest explicit priority): StarMapScreen shoulder frame.
        ClientCameraArbiter.registerSource(ClientCameraArbiter.CameraOwner.STAR_MAP, (camera, entity, partialTick) -> {
            StarCamera.Pose pose = StarCamera.frame(camera, entity, partialTick);
            if (pose == null) return null;
            return ClientCameraArbiter.LensFrame.detached(pose.position(), pose.yaw(), pose.pitch());
        });

        // Former BoardCameraMixin: Homecoming lift camera first, then BoardingScene camera.
        ClientCameraArbiter.registerSource(ClientCameraArbiter.CameraOwner.BOARDING, (camera, entity, partialTick) -> {
            Vec3 lift = HomecomingClient.camera(entity, partialTick);
            if (lift != null) {
                return ClientCameraArbiter.LensFrame.detached(lift, 0, HomecomingClient.pitch(partialTick));
            }
            var shot = BoardingScene.camera(camera, entity);
            if (shot == null) return null;
            return ClientCameraArbiter.LensFrame.detached(shot.eye(), shot.yaw(), shot.pitch());
        });

        // Former PelicanCameraMixin: never touches detached; uses 2-arg setRotation(yaw, pitch).
        ClientCameraArbiter.registerSource(ClientCameraArbiter.CameraOwner.PELICAN, (camera, entity, partialTick) -> {
            if (!(entity instanceof LocalPlayer player) || player != Minecraft.getInstance().player
                    || player.isSpectator() || !(player.getVehicle() instanceof PelicanEntity ship)) {
                return null;
            }
            boolean departing = ship.isDepartureLocked();
            float boarding = ship.boardingProgress(player, partialTick);
            if (!departing && boarding >= 1) return null;
            if (departing) {
                Vec3 aircraft = ship.getPosition(partialTick);
                Vec3 eye = PelicanCameraClient.departureEye(ship, aircraft, partialTick);
                Vec3 look = aircraft.add(0, 2.3, 0).subtract(eye);
                return ClientCameraArbiter.LensFrame.pelican(eye,
                        (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
                        (float) -Math.toDegrees(Math.atan2(look.y, look.horizontalDistance())));
            }
            return ClientCameraArbiter.LensFrame.pelican(player.getPosition(partialTick).add(0, 2.25, 3.1), 180, 12);
        });
    }

    @Override
    public void applyDetached(boolean value) {
        this.detached = value;
    }

    @Override
    public void applyPosition(Vec3 position) {
        setPosition(position);
    }

    @Override
    public void applyRotation(float yaw, float pitch) {
        setRotation(yaw, pitch);
    }

    @Override
    public void applyRotation(float yaw, float pitch, float roll) {
        setRotation(yaw, pitch, roll);
    }

    @Inject(method = "setup", at = @At("TAIL"))
    private void hd2mission$cameraArbiter(BlockGetter level, Entity cameraEntity, boolean detached,
            boolean reverse, float partialTick, CallbackInfo callback) {
        ClientCameraArbiter.applyCameraFrame((Camera) (Object) this, cameraEntity, partialTick, this);
    }
}
