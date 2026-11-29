package net.talaatharb.expanse.desktop;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Crash-recovery copies of projects with changes not yet saved to their file: {@code <id>.json} holds the canonical
 * document and {@code <id>.properties} the name, revision, backing file and time. A copy is removed when the project
 * is saved or deliberately abandoned, so anything left at start-up was interrupted.
 */
final class Autosave {
    static final Duration DEFAULT_INTERVAL = Duration.ofSeconds(30);
    static final String INTERVAL_PROPERTY = "expanse.autosave.interval-seconds";

    record Entry(UUID projectId, String name, long revision, Path document, Path originalFile, Instant savedAt) {
    }

    private final Path directory;

    Autosave(Path directory) {
        this.directory = directory.toAbsolutePath();
    }

    Path directory() {
        return directory;
    }

    synchronized void write(UUID projectId, String name, long revision, Path originalFile, String json)
            throws IOException {
        Files.createDirectories(directory);
        Properties meta = new Properties();
        meta.setProperty("name", name);
        meta.setProperty("revision", String.valueOf(revision));
        meta.setProperty("savedAt", Instant.now().toString());
        if (originalFile != null) {
            meta.setProperty("file", originalFile.toAbsolutePath().toString());
        }
        replace(directory.resolve(projectId + ".json"), json);
        var text = new java.io.StringWriter();
        meta.store(text, "Expanse Design autosave");
        replace(directory.resolve(projectId + ".properties"), text.toString());
    }

    synchronized void discard(UUID projectId) throws IOException {
        Files.deleteIfExists(directory.resolve(projectId + ".json"));
        Files.deleteIfExists(directory.resolve(projectId + ".properties"));
    }

    /** Interrupted sessions, newest first; incomplete or unreadable pairs are skipped. */
    synchronized List<Entry> pending() throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        List<Entry> entries = new ArrayList<>();
        try (Stream<Path> files = Files.list(directory)) {
            for (Path meta : files.filter(p -> p.getFileName().toString().endsWith(".properties")).toList()) {
                String base = meta.getFileName().toString().replace(".properties", "");
                Path document = directory.resolve(base + ".json");
                if (!Files.isRegularFile(document)) {
                    continue;
                }
                try (Reader reader = Files.newBufferedReader(meta, StandardCharsets.UTF_8)) {
                    Properties p = new Properties();
                    p.load(reader);
                    String file = p.getProperty("file");
                    entries.add(new Entry(UUID.fromString(base), p.getProperty("name", base),
                            Long.parseLong(p.getProperty("revision", "0")), document,
                            file == null ? null : Path.of(file), Instant.parse(p.getProperty("savedAt"))));
                } catch (RuntimeException e) {
                    // a half-written or foreign file is not a recoverable autosave
                }
            }
        }
        entries.sort(Comparator.comparing(Entry::savedAt).reversed());
        return List.copyOf(entries);
    }

    private static void replace(Path target, String text) throws IOException {
        Path temporary = Files.createTempFile(target.getParent(), ".autosave-", ".tmp");
        try {
            try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                writer.write(text);
            }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
