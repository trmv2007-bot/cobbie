package com.rishi.cobbie.metrics;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bytes the mod's own files moved, so "what touched the disk per message" can be answered with a
 * number instead of a guess.
 *
 * <p>This is deliberately the mod's file API and not the JVM's total: Minecraft loads textures,
 * chunks and sounds all the time, and a whole-process counter would hide the one thing the claim is
 * about — whether a message reads a large file. Every persistence path goes through these three
 * methods, so the delta across one message is the mod's contribution, in bytes.
 *
 * <p>The counters are process-wide and monotonic. {@link #snapshot()} before and after the work; the
 * difference is the measurement. Nothing here reads a file itself, throws anything new, or keeps the
 * content.
 */
public final class DiskIO {

	/**
	 * One reading of the counters. {@code reads}/{@code writes} are call counts, the byte fields are
	 * what moved, so a caller can tell "one 4 KB write" from "twenty small appends".
	 */
	public record Snapshot(long readBytes, long writtenBytes, int reads, int writes) {

		public long readDelta(Snapshot before) {
			return Math.max(0L, readBytes - (before == null ? 0L : before.readBytes()));
		}

		public long writeDelta(Snapshot before) {
			return Math.max(0L, writtenBytes - (before == null ? 0L : before.writtenBytes()));
		}

		public int readCalls(Snapshot before) {
			return Math.max(0, reads - (before == null ? 0 : before.reads()));
		}

		public int writeCalls(Snapshot before) {
			return Math.max(0, writes - (before == null ? 0 : before.writes()));
		}
	}

	private static final AtomicLong READ_BYTES = new AtomicLong();
	private static final AtomicLong WRITTEN_BYTES = new AtomicLong();
	private static final AtomicLong READS = new AtomicLong();
	private static final AtomicLong WRITES = new AtomicLong();

	private DiskIO() {}

	/** Read a text file through the counted path. The size is sampled before the read. */
	public static String readString(Path file) throws IOException {
		long size = 0L;
		try {
			size = java.nio.file.Files.size(file);
		} catch (IOException ignored) {
			// The read below will fail with the real reason; a size we cannot see is zero bytes.
		}
		String text = java.nio.file.Files.readString(file);
		READ_BYTES.addAndGet(Math.max(0L, size));
		READS.incrementAndGet();
		return text;
	}

	/** Write a text file through the counted path, UTF-8, default create/truncate semantics. */
	public static void writeString(Path file, String text) throws IOException {
		byte[] bytes = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
		java.nio.file.Files.writeString(file, text == null ? "" : text, StandardCharsets.UTF_8);
		WRITTEN_BYTES.addAndGet(bytes.length);
		WRITES.incrementAndGet();
	}

	/** Append one line through the counted path. */
	public static void appendString(Path file, String text) throws IOException {
		byte[] bytes = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
		java.nio.file.Files.writeString(file, text == null ? "" : text, StandardCharsets.UTF_8,
				StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		WRITTEN_BYTES.addAndGet(bytes.length);
		WRITES.incrementAndGet();
	}

	public static Snapshot snapshot() {
		return new Snapshot(READ_BYTES.get(), WRITTEN_BYTES.get(), (int) READS.get(),
				(int) WRITES.get());
	}

	/** For a log line or a release note: "0 B", "4.2 KB", "5.0 MB". */
	public static String human(long bytes) {
		if (bytes < 1024) return bytes + " B";
		if (bytes < 1024L * 1024L) return String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0);
		return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
	}
}
