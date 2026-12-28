package com.streamer360.output;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture;
import com.mojang.renderpearl.frontend.FrontendCommandEncoder;
import java.nio.LongBuffer;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

final class VulkanBridge implements GpuBridge {
	private static final int HANDLE_D3D11_TEXTURE = VK11.VK_EXTERNAL_MEMORY_HANDLE_TYPE_D3D11_TEXTURE_BIT;
	private static final int HANDLE_D3D12_FENCE = VK11.VK_EXTERNAL_SEMAPHORE_HANDLE_TYPE_D3D12_FENCE_BIT;

	private final VulkanDevice device;
	private final VkDevice vk;
	private final long[] images = new long[NativeOutput.SLOTS];
	private final long[] memories = new long[NativeOutput.SLOTS];
	private long semaphore;
	private int width;
	private int height;

	VulkanBridge(VulkanDevice device) {
		this.device = device;
		this.vk = device.vkDevice();
	}

	static long videoMemory(VkDevice vk) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkPhysicalDeviceMemoryProperties memory = VkPhysicalDeviceMemoryProperties.calloc(stack);
			VK10.vkGetPhysicalDeviceMemoryProperties(vk.getPhysicalDevice(), memory);
			long most = 0;
			for (int i = 0; i < memory.memoryHeapCount(); i++) {
				VkMemoryHeap heap = memory.memoryHeaps(i);
				if ((heap.flags() & VK10.VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) != 0) most = Math.max(most, heap.size());
			}
			return most;
		}
	}

	@Override
	public byte[] luid() {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkPhysicalDeviceIDProperties id = VkPhysicalDeviceIDProperties.calloc(stack).sType$Default();
			VK11.vkGetPhysicalDeviceProperties2(vk.getPhysicalDevice(),
				VkPhysicalDeviceProperties2.calloc(stack).sType$Default().pNext(id));
			if (!id.deviceLUIDValid()) return null;
			byte[] luid = new byte[8];
			id.deviceLUID().get(0, luid);
			return luid;
		}
	}

	@Override
	public void open(NativeOutput output, int width, int height) throws OutputException {
		if (vk.getCapabilities().vkImportSemaphoreWin32HandleKHR == 0
			|| vk.getCapabilities().vkGetMemoryWin32HandlePropertiesKHR == 0) {
			throw new OutputException("The graphics driver cannot share Vulkan textures with other programs");
		}
		this.width = width;
		this.height = height;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			LongBuffer result = stack.callocLong(1);
			importFence(stack, result, output.fenceHandle());
			for (int i = 0; i < NativeOutput.SLOTS; i++) importTexture(stack, result, i, output.textureHandle(i));
		}
	}

	private void importFence(MemoryStack stack, LongBuffer result, long handle) throws OutputException {
		VkSemaphoreTypeCreateInfo type = VkSemaphoreTypeCreateInfo.calloc(stack).sType$Default()
			.semaphoreType(VK12.VK_SEMAPHORE_TYPE_TIMELINE);
		check(VK10.vkCreateSemaphore(vk, VkSemaphoreCreateInfo.calloc(stack).sType$Default().pNext(type), null, result),
			"create the frame fence");
		semaphore = result.get(0);
		VkImportSemaphoreWin32HandleInfoKHR info = VkImportSemaphoreWin32HandleInfoKHR.calloc(stack).sType$Default()
			.semaphore(semaphore).handleType(HANDLE_D3D12_FENCE).handle(handle);
		check(JNI.callPPI(vk.address(), info.address(), vk.getCapabilities().vkImportSemaphoreWin32HandleKHR),
			"share the frame fence");
	}

	private void importTexture(MemoryStack parent, LongBuffer result, int slot, long handle) throws OutputException {
		try (MemoryStack stack = parent.push()) {
			VkExternalMemoryImageCreateInfo external = VkExternalMemoryImageCreateInfo.calloc(stack).sType$Default()
				.handleTypes(HANDLE_D3D11_TEXTURE);
			VkImageCreateInfo info = VkImageCreateInfo.calloc(stack).sType$Default().pNext(external)
				.imageType(VK10.VK_IMAGE_TYPE_2D).format(VK10.VK_FORMAT_R8G8B8A8_UNORM).mipLevels(1).arrayLayers(1)
				.samples(VK10.VK_SAMPLE_COUNT_1_BIT).tiling(VK10.VK_IMAGE_TILING_OPTIMAL)
				.usage(VK10.VK_IMAGE_USAGE_TRANSFER_DST_BIT);
			info.extent().set(width, height, 1);
			check(VK10.vkCreateImage(vk, info, null, result), "create the shared image");
			images[slot] = result.get(0);

			VkMemoryWin32HandlePropertiesKHR properties = VkMemoryWin32HandlePropertiesKHR.calloc(stack).sType$Default();
			check(KHRExternalMemoryWin32.vkGetMemoryWin32HandlePropertiesKHR(vk, HANDLE_D3D11_TEXTURE, handle, properties),
				"read the shared texture");
			VkMemoryRequirements requirements = VkMemoryRequirements.calloc(stack);
			VK10.vkGetImageMemoryRequirements(vk, images[slot], requirements);
			int types = properties.memoryTypeBits() & requirements.memoryTypeBits();
			if (types == 0) throw new OutputException("The graphics driver offers no memory for the shared texture");

			VkMemoryAllocateInfo allocate = VkMemoryAllocateInfo.calloc(stack).sType$Default()
				.allocationSize(requirements.size()).memoryTypeIndex(Integer.numberOfTrailingZeros(types))
				.pNext(VkImportMemoryWin32HandleInfoKHR.calloc(stack).sType$Default()
					.handleType(HANDLE_D3D11_TEXTURE).handle(handle))
				.pNext(VkMemoryDedicatedAllocateInfo.calloc(stack).sType$Default().image(images[slot]));
			check(VK10.vkAllocateMemory(vk, allocate, null, result), "import the shared texture");
			memories[slot] = result.get(0);
			check(VK10.vkBindImageMemory(vk, images[slot], memories[slot], 0), "bind the shared texture");
		}
	}

	@Override
	public void copy(GpuTextureView source, int slot, long fenceValue) {
		VulkanCommandEncoder encoder = (VulkanCommandEncoder)
			((FrontendCommandEncoder) RenderSystem.getDevice().createCommandEncoder()).backend();
		VkCommandBuffer commands = encoder.allocateAndBeginTransientCommandBuffer();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			// Wait for the pass that drew the picture; the shared image's old contents are not needed.
			VkMemoryBarrier.Buffer drawn = VkMemoryBarrier.calloc(1, stack).sType$Default()
				.srcAccessMask(VK10.VK_ACCESS_MEMORY_WRITE_BIT).dstAccessMask(VK10.VK_ACCESS_TRANSFER_READ_BIT);
			VkImageMemoryBarrier.Buffer image = barrier(stack, slot).srcAccessMask(0)
				.dstAccessMask(VK10.VK_ACCESS_TRANSFER_WRITE_BIT).oldLayout(VK10.VK_IMAGE_LAYOUT_UNDEFINED)
				.newLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
				.srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED);
			VK10.vkCmdPipelineBarrier(commands, VK10.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK10.VK_PIPELINE_STAGE_TRANSFER_BIT,
				0, drawn, null, image);

			VkImageCopy.Buffer region = VkImageCopy.calloc(1, stack);
			region.srcSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
			region.dstSubresource().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
			region.extent().set(width, height, 1);
			VK10.vkCmdCopyImage(commands, ((VulkanGpuTexture) source.texture()).vkImage(), VK10.VK_IMAGE_LAYOUT_GENERAL, images[slot],
				VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);

			// Hand the image over to Direct3D, and let the game draw into its own texture again.
			VkMemoryBarrier.Buffer read = VkMemoryBarrier.calloc(1, stack).sType$Default()
				.srcAccessMask(VK10.VK_ACCESS_TRANSFER_READ_BIT)
				.dstAccessMask(VK10.VK_ACCESS_MEMORY_READ_BIT | VK10.VK_ACCESS_MEMORY_WRITE_BIT);
			image = barrier(stack, slot).srcAccessMask(VK10.VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(0)
				.oldLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL).newLayout(VK10.VK_IMAGE_LAYOUT_GENERAL)
				.srcQueueFamilyIndex(device.graphicsQueue().queueFamilyIndex())
				.dstQueueFamilyIndex(VK11.VK_QUEUE_FAMILY_EXTERNAL);
			VK10.vkCmdPipelineBarrier(commands, VK10.VK_PIPELINE_STAGE_TRANSFER_BIT, VK10.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
				0, read, null, image);
		}
		int ended = VK10.vkEndCommandBuffer(commands);
		if (ended != VK10.VK_SUCCESS) throw new IllegalStateException("vkEndCommandBuffer failed: " + ended);
		encoder.execute(commands);
		encoder.signalSemaphore(semaphore, fenceValue, KHRSynchronization2.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT_KHR);
	}

	private VkImageMemoryBarrier.Buffer barrier(MemoryStack stack, int slot) {
		VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack).sType$Default().image(images[slot]);
		barrier.subresourceRange().aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
		return barrier;
	}

	@Override
	public void close() {
		VK10.vkDeviceWaitIdle(vk);
		for (int i = 0; i < NativeOutput.SLOTS; i++) {
			if (images[i] != 0) VK10.vkDestroyImage(vk, images[i], null);
			if (memories[i] != 0) VK10.vkFreeMemory(vk, memories[i], null);
			images[i] = memories[i] = 0;
		}
		if (semaphore != 0) VK10.vkDestroySemaphore(vk, semaphore, null);
		semaphore = 0;
	}

	private static void check(int result, String what) throws OutputException {
		if (result != VK10.VK_SUCCESS) throw new OutputException("Vulkan could not " + what + " (error " + result + ")");
	}
}
