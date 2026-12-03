package cn.satori.mahjong.client.turntest;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import net.fabricmc.fabric.impl.client.gametest.threading.ThreadingImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The test thread must register before the client reaches its first test-phase semaphore. */
@Pseudo
@Mixin(targets = "net.fabricmc.fabric.impl.client.gametest.FabricClientGameTestRunner", remap = false)
abstract class GameTestStartup {
    @Inject(method = "start", at = @At("RETURN"))
    private static void awaitTestParticipant(CallbackInfo ci) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (ThreadingImpl.PHASER.getRegisteredParties() < 2) {
            if (System.nanoTime() >= deadline) throw new AssertionError("Fabric game test thread failed to register");
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
        }
    }
}
