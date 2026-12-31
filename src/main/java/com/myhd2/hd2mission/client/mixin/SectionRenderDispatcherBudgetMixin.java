package com.myhd2.hd2mission.client.mixin;

import com.myhd2.hd2mission.client.launch.LaunchClient;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Queue;

/** Caps per-frame GPU chunk uploads to a bounded frame budget during LaunchCinema chunk warmup. */
@Mixin(SectionRenderDispatcher.class)
abstract class SectionRenderDispatcherBudgetMixin {
    @Shadow @Final private Queue<Runnable> toUpload;

    @Inject(method = "uploadAllPendingUploads()V", at = @At("HEAD"), cancellable = true)
    private void hd2mission$budgetedUpload(CallbackInfo ci) {
        if (!LaunchClient.isChunkUploadBudgeted()) return;
        long deadline = LaunchClient.chunkUploadDeadlineNanos();
        int ran = 0;
        Runnable task;
        while ((task = this.toUpload.poll()) != null) {
            task.run();
            ran++;
            if (ran >= 1 && System.nanoTime() >= deadline) {
                break;
            }
        }
        ci.cancel();
    }
}
