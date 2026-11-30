package net.talaatharb.expanse.desktop;

import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javafx.application.Platform;
import net.talaatharb.expanse.api.WorkbenchApi;
import net.talaatharb.expanse.dto.ApiModels.CommentView;
import net.talaatharb.expanse.dto.ApiModels.PresenceView;

/**
 * Polls the server while a project is open: a presence heartbeat (which also reports the server's revision) and the
 * project's comments. Runs on its own daemon thread so it never shows the busy indicator or queues behind edits;
 * failures are ignored (an older server or a dropped connection simply shows nothing).
 */
final class Collaboration implements AutoCloseable {
    static final Duration INTERVAL = Duration.ofSeconds(10);

    /** One poll result; a part is {@code null} when its request failed. */
    record Update(UUID projectId, PresenceView presence, List<CommentView> comments) {
    }

    private record Target(WorkbenchApi api, UUID projectId) {
    }

    private final String clientId = "desktop-" + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
    private final Consumer<Update> sink;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "collaboration");
        thread.setDaemon(true);
        return thread;
    });
    private volatile Target target;

    /** {@code sink} receives every update on the FX thread. */
    Collaboration(Consumer<Update> sink) {
        this.sink = sink;
        timer.scheduleWithFixedDelay(this::poll, INTERVAL.toMillis(), INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
    }

    String clientId() {
        return clientId;
    }

    /** Follows the open project; {@code null} project or api stops polling (and leaves the previous project). */
    void track(WorkbenchApi api, UUID projectId) {
        Target next = api == null || projectId == null ? null : new Target(api, projectId);
        Target previous = target;
        if (Objects.equals(previous, next)) {
            return;
        }
        target = next;
        if (timer.isShutdown()) {
            return;
        }
        timer.execute(() -> {
            if (previous != null) {
                leave(previous);
            }
            poll();
        });
    }

    /** Polls now instead of waiting for the next interval (after the user changed a comment). */
    void refresh() {
        if (!timer.isShutdown()) {
            timer.execute(this::poll);
        }
    }

    private void poll() {
        Target current = target;
        if (current == null) {
            return;
        }
        PresenceView presence;
        List<CommentView> comments;
        try {
            presence = current.api().heartbeat(current.projectId(), clientId);
        } catch (RuntimeException e) {
            presence = null;
        }
        try {
            comments = current.api().comments(current.projectId());
        } catch (RuntimeException e) {
            comments = null;
        }
        if (presence == null && comments == null) {
            return;
        }
        var update = new Update(current.projectId(), presence, comments);
        Platform.runLater(() -> {
            if (current.equals(target)) {
                sink.accept(update);
            }
        });
    }

    private void leave(Target previous) {
        try {
            previous.api().leave(previous.projectId(), clientId);
        } catch (RuntimeException ignored) {
            // the server forgets the client after the presence timeout anyway
        }
    }

    /** Leaves the open project (waiting briefly) and stops polling. */
    @Override
    public void close() {
        Target last = target;
        target = null;
        if (last != null && !timer.isShutdown()) {
            timer.execute(() -> leave(last));
        }
        timer.shutdown();
        try {
            timer.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        timer.shutdownNow();
    }
}
