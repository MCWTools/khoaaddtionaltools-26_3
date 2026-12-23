package khoa.additional.moved.movementrecorder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

import net.fabricmc.loader.api.FabricLoader;

/** The recordings folder (.minecraft/khoatools/movementrecorder/<name>.mrec) and safe file names. */
final class MovementStore {
	private static final Set<String> RESERVED = Set.of("con", "prn", "aux", "nul", "com1", "com2", "com3", "com4", "com5", "com6", "com7", "com8",
		"com9", "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9");
	private static final String EXT = ".mrec";

	private MovementStore() {
	}

	static Path dir() {
		return FabricLoader.getInstance().getGameDir().resolve("khoatools").resolve("movementrecorder");
	}

	/** Spaces become '_', anything that is not a letter, digit, '_' or '-' is dropped, at most 40 characters, never empty, never a Windows device name. */
	static String sanitize(String raw) {
		StringBuilder b = new StringBuilder();
		for (char c : raw.trim().toCharArray()) {
			if (c == ' ' || c == '_') {
				b.append('_');
			} else if (Character.isLetterOrDigit(c) || c == '-') {
				b.append(c);
			}
		}
		String s = b.toString().replaceAll("_+", "_").replaceAll("^[_.-]+", "");
		if (s.length() > 40) {
			s = s.substring(0, 40);
		}
		s = s.replaceAll("_+$", "");
		if (s.isEmpty()) {
			s = "recording";
		}
		if (RESERVED.contains(s.toLowerCase(Locale.ROOT))) {
			s = "rec_" + s;
		}
		return s;
	}

	/** The name that is free on disk: "walk", then "walk_2", "walk_3"... */
	static String unique(String base) throws IOException {
		Files.createDirectories(dir());
		String name = base;
		for (int i = 2; exists(name); i++) {
			name = base + "_" + i;
		}
		return name;
	}

	static boolean exists(String name) {
		return findFile(name) != null;
	}

	/** The file of a recording, matching the name without regard to case; null when there is none. */
	static Path findFile(String name) {
		Path dir = dir();
		if (!Files.isDirectory(dir)) {
			return null;
		}
		try (Stream<Path> s = Files.list(dir)) {
			return s.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).equals(name.toLowerCase(Locale.ROOT) + EXT)).findFirst().orElse(null);
		} catch (IOException e) {
			return null;
		}
	}

	static List<String> list() {
		List<String> out = new ArrayList<>();
		Path dir = dir();
		if (Files.isDirectory(dir)) {
			try (Stream<Path> s = Files.list(dir)) {
				s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(EXT)).forEach(n -> out.add(n.substring(0, n.length() - EXT.length())));
			} catch (IOException ignored) {
				// an unreadable folder = an empty list
			}
		}
		out.sort(String.CASE_INSENSITIVE_ORDER);
		return out;
	}

	/** Writes through a temp file so a crash never leaves half a recording. Returns the final name. */
	static String save(MovementRecording rec, String wantedName) throws IOException {
		String name = unique(sanitize(wantedName));
		rec.name = wantedName.trim();
		byte[] data = rec.encode();
		Path target = dir().resolve(name + EXT);
		Path tmp = dir().resolve(name + EXT + ".tmp");
		Files.write(tmp, data);
		Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
		return name;
	}

	static MovementRecording load(String name) throws IOException {
		Path file = findFile(name);
		if (file == null) {
			throw new IOException("no recording called " + name);
		}
		return MovementRecording.decode(Files.readAllBytes(file));
	}

	static long sizeOf(String name) {
		Path file = findFile(name);
		try {
			return file == null ? 0 : Files.size(file);
		} catch (IOException e) {
			return 0;
		}
	}
}
