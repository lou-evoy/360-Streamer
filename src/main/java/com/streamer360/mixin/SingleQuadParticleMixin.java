package com.streamer360.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.streamer360.Streamer360;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.SingleQuadParticle;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SingleQuadParticle.class)
public abstract class SingleQuadParticleMixin extends net.minecraft.client.particle.Particle {
	private SingleQuadParticleMixin() {
		super(null, 0, 0, 0);
	}

	/**
	 * Particles are flat pictures turned to the camera's plane, which one direction of view shares. Seen all around,
	 * each faces the camera's position instead, so it is neither thin at the sides nor broken where two faces meet.
	 */
	@WrapOperation(method = "extract", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/particle/SingleQuadParticle$FacingCameraMode;setRotation(Lorg/joml/Quaternionf;Lnet/minecraft/client/Camera;F)V"))
	private void s360$faceCamera(SingleQuadParticle.FacingCameraMode mode, Quaternionf rotation, Camera camera, float partialTick, Operation<Void> original) {
		original.call(mode, rotation, camera, partialTick);
		if (!Streamer360.capture().wanted()) return;
		boolean upright = mode == SingleQuadParticle.FacingCameraMode.LOOKAT_Y;
		if (!upright && mode != SingleQuadParticle.FacingCameraMode.LOOKAT_XYZ) return;
		double dx = camera.position().x - (this.xo + (this.x - this.xo) * partialTick);
		double dy = camera.position().y - (this.yo + (this.y - this.yo) * partialTick);
		double dz = camera.position().z - (this.zo + (this.z - this.zo) * partialTick);
		double flat = Math.sqrt(dx * dx + dz * dz);
		if (flat < 1.0E-4) return;
		rotation.rotationY((float) Math.atan2(dx, dz));
		if (!upright) rotation.rotateX((float) -Math.atan2(dy, flat));
	}
}
