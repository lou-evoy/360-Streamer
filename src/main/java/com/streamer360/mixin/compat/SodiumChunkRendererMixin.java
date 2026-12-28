package com.streamer360.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.streamer360.compat.SodiumCompat;
import java.util.Iterator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** Each face draws only the terrain it can see. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer", remap = false)
public abstract class SodiumChunkRendererMixin {
	@ModifyExpressionValue(method = {"prepare", "render"}, at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/lists/ChunkRenderListIterable;iterator(Z)Ljava/util/Iterator;"))
	private Iterator<?> s360$cullToFace(Iterator<?> regions) {
		return SodiumCompat.cull(regions);
	}
}
