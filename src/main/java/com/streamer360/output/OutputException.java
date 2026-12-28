package com.streamer360.output;

/** Why an output cannot run, in words meant for the player. */
public final class OutputException extends Exception {
	public OutputException(String message) {
		super(message == null || message.isBlank() ? "Unknown error" : message);
	}
}
