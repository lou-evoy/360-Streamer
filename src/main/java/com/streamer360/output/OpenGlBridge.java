package com.streamer360.output;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.opengl.GlTextureView;
import java.nio.ByteBuffer;
import org.lwjgl.opengl.EXTMemoryObject;
import org.lwjgl.opengl.EXTMemoryObjectWin32;
import org.lwjgl.opengl.EXTSemaphore;
import org.lwjgl.opengl.EXTSemaphoreWin32;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryStack;

final class OpenGlBridge implements GpuBridge {
	private final int[] textures = new int[NativeOutput.SLOTS];
	private final int[] memories = new int[NativeOutput.SLOTS];
	private int semaphore;
	private int width;
	private int height;

	@Override
	public byte[] luid() {
		if (!GL.getCapabilities().GL_EXT_memory_object_win32) return null;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			ByteBuffer id = stack.calloc(8);
			EXTMemoryObject.glGetUnsignedBytevEXT(EXTMemoryObjectWin32.GL_DEVICE_LUID_EXT, id);
			byte[] luid = new byte[8];
			id.get(0, luid);
			return luid;
		}
	}

	@Override
	public void open(NativeOutput output, int width, int height) throws OutputException {
		GLCapabilities caps = GL.getCapabilities();
		if (!caps.GL_EXT_memory_object_win32 || !caps.GL_EXT_semaphore_win32
				// The game asks for OpenGL 3.3; what is newer comes as extensions.
				|| !caps.OpenGL45 && !(caps.GL_ARB_direct_state_access && caps.GL_ARB_copy_image)) {
			throw new OutputException("The graphics driver cannot share OpenGL textures with other programs");
		}
		this.width = width;
		this.height = height;
		while (GL11C.glGetError() != GL11C.GL_NO_ERROR) {
			// Only errors of the calls below count.
		}
		semaphore = EXTSemaphore.glGenSemaphoresEXT();
		EXTSemaphoreWin32.glImportSemaphoreWin32HandleEXT(semaphore, EXTSemaphoreWin32.GL_HANDLE_TYPE_D3D12_FENCE_EXT,
			output.fenceHandle());
		for (int i = 0; i < NativeOutput.SLOTS; i++) {
			memories[i] = EXTMemoryObject.glCreateMemoryObjectsEXT();
			EXTMemoryObject.glMemoryObjectParameteriEXT(memories[i], EXTMemoryObject.GL_DEDICATED_MEMORY_OBJECT_EXT, 1);
			EXTMemoryObjectWin32.glImportMemoryWin32HandleEXT(memories[i], (long) width * height * 4,
				EXTMemoryObjectWin32.GL_HANDLE_TYPE_D3D11_IMAGE_EXT, output.textureHandle(i));
			textures[i] = GL45C.glCreateTextures(GL11C.GL_TEXTURE_2D);
			EXTMemoryObject.glTextureStorageMem2DEXT(textures[i], 1, GL11C.GL_RGBA8, width, height, memories[i], 0);
		}
		int error = GL11C.glGetError();
		if (error != GL11C.GL_NO_ERROR) {
			throw new OutputException("OpenGL could not import the shared textures (error 0x" + Integer.toHexString(error) + ")");
		}
	}

	@Override
	public void copy(GpuTextureView source, int slot, long fenceValue) {
		GL43C.glCopyImageSubData(((GlTextureView) source).glId(), GL11C.GL_TEXTURE_2D, 0, 0, 0, 0, textures[slot],
			GL11C.GL_TEXTURE_2D, 0, 0, 0, 0, width, height, 1);
		EXTSemaphore.glSemaphoreParameterui64EXT(semaphore, EXTSemaphoreWin32.GL_D3D12_FENCE_VALUE_EXT, fenceValue);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			EXTSemaphore.glSignalSemaphoreEXT(semaphore, stack.mallocInt(0), stack.ints(textures[slot]),
				stack.ints(EXTSemaphore.GL_LAYOUT_TRANSFER_DST_EXT));
		}
		// The output thread waits for this signal, so it must not sit in the driver's queue.
		GL11C.glFlush();
	}

	@Override
	public void close() {
		GL11C.glFinish();
		for (int i = 0; i < NativeOutput.SLOTS; i++) {
			if (textures[i] != 0) GL11C.glDeleteTextures(textures[i]);
			if (memories[i] != 0) EXTMemoryObject.glDeleteMemoryObjectsEXT(memories[i]);
			textures[i] = memories[i] = 0;
		}
		if (semaphore != 0) EXTSemaphore.glDeleteSemaphoresEXT(semaphore);
		semaphore = 0;
	}
}
