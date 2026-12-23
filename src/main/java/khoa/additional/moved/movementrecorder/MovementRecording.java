package khoa.additional.moved.movementrecorder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * One recorded movement: a time-ordered list of events, stored in milliseconds. Only what the player did is kept (keys, view angle OFFSETS from
 * where the recording started, hotbar slot, inventory clicks), never positions, so it can be replayed from anywhere.
 * File = gzip of: "MREC", version, name, created, duration, then per event a delta time + type + fields (varints, view deltas in 1/100 degree).
 */
final class MovementRecording {
	static final int W = 1, A = 2, S = 4, D = 8, JUMP = 16, SNEAK = 32, SPRINT = 64, ATTACK = 128, USE = 256, DROP = 512, SWAP = 1024;

	static final int STATE = 0;
	static final int OPEN_INVENTORY = 1;
	static final int CLOSE_SCREEN = 2;
	static final int CLICK = 3;

	/** STATE: a = key flags, b = hotbar slot, c = yaw offset (1/100 degree), d = pitch offset. CLICK: a = slot, b = button, c = ContainerInput ordinal. */
	record Ev(long t, int type, int a, int b, int c, int d) {
	}

	String name = "";
	long created = System.currentTimeMillis();
	long durationMs;
	final List<Ev> events = new ArrayList<>();

	int stateCount() {
		int n = 0;
		for (Ev e : events) {
			if (e.type() == STATE) {
				n++;
			}
		}
		return n;
	}

	// ------------------------------------------------------------------ encoding

	private static void varLong(DataOutputStream out, long value) throws IOException {
		while ((value & ~0x7FL) != 0) {
			out.writeByte((int) ((value & 0x7F) | 0x80));
			value >>>= 7;
		}
		out.writeByte((int) value);
	}

	private static long readVarLong(DataInputStream in) throws IOException {
		long result = 0;
		int shift = 0;
		while (true) {
			int b = in.readUnsignedByte();
			result |= (long) (b & 0x7F) << shift;
			if ((b & 0x80) == 0) {
				return result;
			}
			shift += 7;
			if (shift > 63) {
				throw new IOException("bad varint");
			}
		}
	}

	private static long zig(long v) {
		return (v << 1) ^ (v >> 63);
	}

	private static long unzig(long v) {
		return (v >>> 1) ^ -(v & 1);
	}

	byte[] encode() throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
			out.writeBytes("MREC");
			out.writeByte(1);
			out.writeUTF(name);
			out.writeLong(created);
			varLong(out, durationMs);
			varLong(out, events.size());
			long lastT = 0;
			int lastYaw = 0;
			int lastPitch = 0;
			for (Ev e : events) {
				varLong(out, e.t() - lastT);
				lastT = e.t();
				out.writeByte(e.type());
				switch (e.type()) {
					case STATE -> {
						varLong(out, e.a());
						out.writeByte(e.b());
						varLong(out, zig(e.c() - lastYaw));
						varLong(out, zig(e.d() - lastPitch));
						lastYaw = e.c();
						lastPitch = e.d();
					}
					case CLICK -> {
						varLong(out, zig(e.a()));
						out.writeByte(e.b());
						out.writeByte(e.c());
					}
					default -> {
					}
				}
			}
		}
		return bytes.toByteArray();
	}

	static MovementRecording decode(byte[] data) throws IOException {
		try (DataInputStream in = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(data)))) {
			byte[] magic = new byte[4];
			in.readFully(magic);
			if (!"MREC".equals(new String(magic, java.nio.charset.StandardCharsets.US_ASCII)) || in.readUnsignedByte() != 1) {
				throw new IOException("not a movement recording");
			}
			MovementRecording r = new MovementRecording();
			r.name = in.readUTF();
			r.created = in.readLong();
			r.durationMs = readVarLong(in);
			long count = readVarLong(in);
			if (count < 0 || count > 50_000_000L) {
				throw new IOException("bad event count");
			}
			long t = 0;
			int yaw = 0;
			int pitch = 0;
			for (long i = 0; i < count; i++) {
				t += readVarLong(in);
				int type = in.readUnsignedByte();
				switch (type) {
					case STATE -> {
						int flags = (int) readVarLong(in);
						int hotbar = in.readUnsignedByte();
						yaw += (int) unzig(readVarLong(in));
						pitch += (int) unzig(readVarLong(in));
						r.events.add(new Ev(t, STATE, flags, hotbar, yaw, pitch));
					}
					case CLICK -> {
						int slot = (int) unzig(readVarLong(in));
						int button = in.readUnsignedByte();
						int input = in.readUnsignedByte();
						r.events.add(new Ev(t, CLICK, slot, button, input, 0));
					}
					case OPEN_INVENTORY, CLOSE_SCREEN -> r.events.add(new Ev(t, type, 0, 0, 0, 0));
					default -> throw new IOException("unknown event " + type);
				}
			}
			return r;
		}
	}

	static String formatTime(long ms) {
		long total = Math.max(0, ms);
		return String.format("%d:%02d.%d", total / 60000, (total / 1000) % 60, (total % 1000) / 100);
	}
}
