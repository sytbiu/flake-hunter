package io.github.sytbiu.flakehunter.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.sytbiu.flakehunter.harness.Wire;

/**
 * Global state written just before a test: entries like {@code STATIC com.x.Config.mode = "prod"}.
 *
 * @param entries kind and key mapped to the rendered value
 * @param notes things the harness could not read
 */
public record Snapshot(Map<Key, String> entries, List<String> notes) {

	/** The kind of state (PROPERTY, TIMEZONE, LOCALE, THREAD, FILE, STATIC) and its name. */
	public record Key(String kind, String name) {
	}

	public static Snapshot read(Path file) throws IOException {
		Map<Key, String> entries = new LinkedHashMap<>();
		List<String> notes = new ArrayList<>();
		for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
			if (line.isEmpty()) {
				continue;
			}
			List<String> fields = Wire.split(line);
			if (fields.size() < 3) {
				continue;
			}
			if ("NOTE".equals(fields.get(0))) {
				notes.add(fields.get(2));
			}
			else {
				entries.put(new Key(fields.get(0), fields.get(1)), fields.get(2));
			}
		}
		return new Snapshot(entries, notes);
	}

}
