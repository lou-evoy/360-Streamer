package com.streamer360.output;

import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import net.fabricmc.loader.api.FabricLoader;

/** Binding to s360.dll (native/src/s360.h), which owns the shared textures and publishes them. */
public final class NativeOutput implements AutoCloseable {
	public static final int SLOTS = 3;
	private static final int ABI = 2;
	private static final int ERROR_SIZE = 256;
	private static final int STATS_SIZE = 1104;
	private static final ValueLayout.OfInt I32 = ValueLayout.JAVA_INT;
	private static final ValueLayout.OfLong I64 = ValueLayout.JAVA_LONG;
	private static final ValueLayout.OfFloat F32 = ValueLayout.JAVA_FLOAT;

	private static Functions functions;

	private final MemorySegment context;
	private final Arena arena = Arena.ofShared();
	private final MemorySegment statsBuffer = arena.allocate(STATS_SIZE, 8);

	private record Functions(MethodHandle create, MethodHandle destroy, MethodHandle configure, MethodHandle textureHandle,
			MethodHandle fenceHandle, MethodHandle acquire, MethodHandle submit, MethodHandle cancel, MethodHandle setSpout,
			MethodHandle setNdi, MethodHandle healthy, MethodHandle stats) {
	}

	private NativeOutput(MemorySegment context) {
		this.context = context;
	}

	/** @param luid the 8 bytes identifying the GPU the game renders on, or null when unknown */
	public static NativeOutput create(byte[] luid) throws OutputException {
		Functions f = load();
		try (Arena arena = Arena.ofConfined()) {
			MemorySegment error = arena.allocate(ERROR_SIZE);
			MemorySegment id = luid == null ? MemorySegment.NULL : arena.allocateFrom(ValueLayout.JAVA_BYTE, luid);
			MemorySegment context = (MemorySegment) f.create.invokeExact(id, error, ERROR_SIZE);
			if (context.address() == 0) throw new OutputException(error.getString(0));
			return new NativeOutput(context);
		} catch (OutputException e) {
			throw e;
		} catch (Throwable e) {
			throw rethrow(e);
		}
	}

	public void configure(int width, int height) throws OutputException {
		try (Arena arena = Arena.ofConfined()) {
			MemorySegment error = arena.allocate(ERROR_SIZE);
			int ok = (int) functions.configure.invokeExact(context, width, height, error, ERROR_SIZE);
			if (ok == 0) throw new OutputException(error.getString(0));
		} catch (OutputException e) {
			throw e;
		} catch (Throwable e) {
			throw rethrow(e);
		}
	}

	public long textureHandle(int slot) {
		try {
			return (long) functions.textureHandle.invokeExact(context, slot);
		} catch (Throwable e) {
			throw rethrow(e);
		}
	}

	public long fenceHandle() {
		try {
			return (long) functions.fenceHandle.invokeExact(context);
		} catch (Throwable e) {
			throw rethrow(e);
		}
	}

	/** A slot to render into, or -1 when the outputs are still busy with every one. */
	public int acquire() {
		try {
			return (int) functions.acquire.invokeExact(context);
		} catch (Throwable e) {
			throw rethrow(e);
		}
	}

	public void submit(int slot, long fenceValue) {
		try {
			functions.submit.invokeExact(context, slot, fenceValue);
		} catch (Throwable e) {
			throw rethrow(e);
		}
	}

	public void cancel(int slot) {
		try {
			functions.cancel.invokeExact(context, slot);
		} catch (Throwable e) {
			throw rethrow(e);
		}
	}

	public void setSpout(boolean enabled, String name) {
		try (Arena arena = Arena.ofConfined()) {
			functions.setSpout.invokeExact(context, enabled ? 1 : 0, arena.allocateFrom(name));
		} catch (Throwable e) {
			throw rethrow(e);
		}
	}

	public void setNdi(boolean enabled, String name, int maxWidth, int fps) {
		try (Arena arena = Arena.ofConfined()) {
			functions.setNdi.invokeExact(context, enabled ? 1 : 0, arena.allocateFrom(name), maxWidth, fps);
		} catch (Throwable e) {
			throw rethrow(e);
		}
	}

	/** False once the graphics connection is beyond repair and a new output has to be made. */
	public boolean healthy() {
		try {
			return (int) functions.healthy.invokeExact(context) != 0;
		} catch (Throwable e) {
			throw rethrow(e);
		}
	}

	public OutputStats stats() {
		try {
			functions.stats.invokeExact(context, statsBuffer);
		} catch (Throwable e) {
			throw rethrow(e);
		}
		return new OutputStats(statsBuffer.get(I64, 0), statsBuffer.get(I64, 8), channel(16), channel(560));
	}

	private OutputStats.Channel channel(long at) {
		int state = Math.clamp(statsBuffer.get(I32, at), 0, OutputStats.State.values().length - 1);
		return new OutputStats.Channel(OutputStats.State.values()[state], statsBuffer.get(I32, at + 4),
			statsBuffer.get(I32, at + 8), statsBuffer.get(I32, at + 12), statsBuffer.get(F32, at + 16),
			statsBuffer.get(I64, at + 24), statsBuffer.getString(at + 32), statsBuffer.getString(at + 288));
	}

	@Override
	public void close() {
		try {
			functions.destroy.invokeExact(context);
		} catch (Throwable e) {
			throw rethrow(e);
		} finally {
			arena.close();
		}
	}

	private static synchronized Functions load() throws OutputException {
		if (functions != null) return functions;
		if (!System.getProperty("os.name", "").startsWith("Windows")) {
			throw new OutputException("Spout and NDI output need Windows");
		}
		SymbolLookup library;
		try {
			library = SymbolLookup.libraryLookup(extract(), Arena.global());
		} catch (IOException | IllegalArgumentException e) {
			throw new OutputException("Could not load s360.dll: " + e.getMessage());
		}
		try {
			int abi = (int) handle(library, "s360_abi", FunctionDescriptor.of(I32)).invokeExact();
			if (abi != ABI) throw new OutputException("s360.dll does not match this version of the mod");
		} catch (OutputException e) {
			throw e;
		} catch (Throwable e) {
			throw rethrow(e);
		}
		ValueLayout p = ValueLayout.ADDRESS;
		functions = new Functions(
			handle(library, "s360_create", FunctionDescriptor.of(p, p, p, I32)),
			handle(library, "s360_destroy", FunctionDescriptor.ofVoid(p)),
			handle(library, "s360_configure", FunctionDescriptor.of(I32, p, I32, I32, p, I32)),
			handle(library, "s360_texture_handle", FunctionDescriptor.of(I64, p, I32)),
			handle(library, "s360_fence_handle", FunctionDescriptor.of(I64, p)),
			handle(library, "s360_acquire", FunctionDescriptor.of(I32, p)),
			handle(library, "s360_submit", FunctionDescriptor.ofVoid(p, I32, I64)),
			handle(library, "s360_cancel", FunctionDescriptor.ofVoid(p, I32)),
			handle(library, "s360_set_spout", FunctionDescriptor.ofVoid(p, I32, p)),
			handle(library, "s360_set_ndi", FunctionDescriptor.ofVoid(p, I32, p, I32, I32)),
			handle(library, "s360_healthy", FunctionDescriptor.of(I32, p)),
			handle(library, "s360_stats", FunctionDescriptor.ofVoid(p, p)));
		return functions;
	}

	private static MethodHandle handle(SymbolLookup library, String name, FunctionDescriptor type) {
		return Linker.nativeLinker().downcallHandle(library.find(name).orElseThrow(), type);
	}

	/** The DLL is written once per version, named after its contents, so a second running game never fights over it. */
	private static Path extract() throws IOException {
		byte[] bytes;
		try (InputStream in = NativeOutput.class.getResourceAsStream("/natives/s360.dll")) {
			if (in == null) throw new IOException("it is missing from the mod's jar");
			bytes = in.readAllBytes();
		}
		String hash;
		try {
			hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes), 0, 8);
		} catch (NoSuchAlgorithmException e) {
			throw new IOException(e);
		}
		Path folder = FabricLoader.getInstance().getGameDir().resolve("360-streamer").resolve("native");
		Path file = folder.resolve("s360-" + hash + ".dll");
		if (!Files.isRegularFile(file) || Files.size(file) != bytes.length) {
			Files.createDirectories(folder);
			Files.write(file, bytes);
		}
		return file.toAbsolutePath();
	}

	private static RuntimeException rethrow(Throwable e) {
		if (e instanceof RuntimeException r) return r;
		if (e instanceof Error r) throw r;
		return new IllegalStateException(e);
	}
}
