package khoa.additional.moved.oregen;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Set;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Remembers which simulated ore positions turned out NOT to hold that ore (mined, replaced, or simply never there), per seed / version / dimension, so the
 * overlay never draws them again, also after a restart. Stored as a flat list of packed block positions in {@code <game dir>/khoatools/oregen/}.
 */
final class OreMemory {
	private static final long SAVE_INTERVAL_MS = 3000L;

	private final Set<Long> cleared = new HashSet<>();
	private String key = "";
	private boolean dirty;
	private long lastSave;

	boolean contains(long pos) {
		return cleared.contains(pos);
	}

	void add(long pos) {
		if (cleared.add(pos)) {
			dirty = true;
		}
	}

	int size() {
		return cleared.size();
	}

	/** Switch to another seed / version / dimension: saves the old set and loads the one for {@code newKey}. */
	void select(String newKey) {
		if (newKey.equals(key)) {
			return;
		}
		save();
		key = newKey;
		cleared.clear();
		dirty = false;
		Path file = file();
		if (!Files.isRegularFile(file)) {
			return;
		}
		try (InputStream in = Files.newInputStream(file); DataInputStream data = new DataInputStream(new java.io.BufferedInputStream(in))) {
			int count = data.readInt();
			for (int i = 0; i < count; i++) {
				cleared.add(data.readLong());
			}
		} catch (IOException e) {
			System.err.println("[KhoaTools] Ore Gen: could not read " + file + ": " + e);
		}
	}

	/** Forget everything for the current key, also on disk. */
	void reset() {
		cleared.clear();
		dirty = true;
		save();
	}

	void saveIfDue() {
		if (dirty && System.currentTimeMillis() - lastSave >= SAVE_INTERVAL_MS) {
			save();
		}
	}

	void save() {
		lastSave = System.currentTimeMillis();
		if (!dirty || key.isEmpty()) {
			return;
		}
		Path file = file();
		Path temp = file.resolveSibling(file.getFileName() + ".tmp");
		try {
			Files.createDirectories(file.getParent());
			try (OutputStream out = Files.newOutputStream(temp); DataOutputStream data = new DataOutputStream(new java.io.BufferedOutputStream(out))) {
				data.writeInt(cleared.size());
				for (long pos : cleared) {
					data.writeLong(pos);
				}
			}
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
			dirty = false;
		} catch (IOException e) {
			System.err.println("[KhoaTools] Ore Gen: could not save " + file + ": " + e);
		}
	}

	private Path file() {
		String safe = key.replaceAll("[^A-Za-z0-9._-]", "_");
		return FabricLoader.getInstance().getGameDir().resolve("khoatools").resolve("oregen").resolve(safe + ".bin");
	}
}
