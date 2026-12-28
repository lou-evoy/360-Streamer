package com.streamer360.output;

/** What the outputs are really doing, as counted by the thread that delivers the frames. */
public record OutputStats(long submitted, long dropped, Channel spout, Channel ndi) {
	/** In the order of S360OutputState. */
	public enum State { OFF, STARTING, LIVE, STALLED, ERROR }

	/** @param receivers how many are connected, or -1 where that cannot be known */
	public record Channel(State state, int receivers, int width, int height, float fps, long frames, String name, String error) {
		public static final Channel OFF = new Channel(State.OFF, -1, 0, 0, 0, 0, "", "");

		public static Channel failed(String error) {
			return new Channel(State.ERROR, -1, 0, 0, 0, 0, "", error);
		}
	}

	public static final OutputStats NONE = new OutputStats(0, 0, Channel.OFF, Channel.OFF);
}
