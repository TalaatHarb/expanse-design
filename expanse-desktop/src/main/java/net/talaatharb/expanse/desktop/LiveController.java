package net.talaatharb.expanse.desktop;

import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.util.Duration;
import net.talaatharb.expanse.connector.ConnectorException;
import net.talaatharb.expanse.dto.ApiModels.LiveControl;
import net.talaatharb.expanse.dto.ApiModels.LiveEventView;
import net.talaatharb.expanse.dto.ApiModels.LiveFrame;
import net.talaatharb.expanse.dto.ApiModels.LiveInput;
import net.talaatharb.expanse.dto.ApiModels.LivePartView;
import net.talaatharb.expanse.dto.ApiModels.LiveSampleView;
import net.talaatharb.expanse.dto.ApiModels.LiveStart;
import net.talaatharb.expanse.dto.ApiModels.Snapshot;

/**
 * Client side of a live simulation: the server runs the loop, this polls its frames (~10 Hz) with event and sample
 * cursors, keeps a rolling buffer for the scope and forwards clicks on interactive parts. Calls run on a private
 * thread so polling never blocks the editor or shows the busy indicator.
 */
final class LiveController implements AutoCloseable {
    static final List<Double> SPEEDS = List.of(1.0, 0.1, 0.01, 1e-3, 1e-4, 1e-5);
    static final double DEFAULT_SPEED = 0.01;
    static final int MAX_SAMPLES = 3000;
    static final int MAX_EVENTS = 300;
    private static final Duration POLL = Duration.millis(100);

    private final Workbench workbench;
    private final Runnable changed;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "expanse-live-poll");
        thread.setDaemon(true);
        return thread;
    });
    private final Timeline timeline = new Timeline(new KeyFrame(POLL, e -> poll()));
    private final ArrayDeque<LiveSampleView> samples = new ArrayDeque<>();
    private final ArrayDeque<LiveEventView> events = new ArrayDeque<>();
    private List<String> traces = List.of();
    private UUID sessionId;
    private UUID projectId;
    private LiveFrame frame;
    private long lastEvent;
    private long lastSample;
    private long generation;
    private boolean starting;
    private boolean inFlight;
    private double timeScale = DEFAULT_SPEED;

    LiveController(Workbench workbench, Runnable changed) {
        this.workbench = workbench;
        this.changed = changed;
        timeline.setCycleCount(Animation.INDEFINITE);
    }

    /** Parts a click drives while the simulation runs. */
    static boolean interactive(String kind) {
        return kind.equals("switch") || kind.equals("push-button") || kind.equals("logic-input");
    }

    boolean active() {
        return sessionId != null || starting;
    }

    boolean paused() {
        return frame != null && frame.status().equals("paused");
    }

    LiveFrame frame() {
        return frame;
    }

    LivePartView part(String reference) {
        return frame == null ? null : frame.parts().get(reference);
    }

    Double voltage(String net) {
        return frame == null ? null : frame.nodeVoltages().get(net);
    }

    List<String> traces() {
        return traces;
    }

    List<LiveSampleView> samples() {
        return List.copyOf(samples);
    }

    List<LiveEventView> events() {
        return List.copyOf(events);
    }

    double timeScale() {
        return timeScale;
    }

    void start() {
        Snapshot project = workbench.project();
        if (project == null) {
            workbench.status("Open or create a project first");
            return;
        }
        reset();
        starting = true;
        projectId = project.id();
        long gen = generation;
        call(() -> workbench.api().startLive(project.id(), new LiveStart(null, timeScale, null, null)), gen, started -> {
            starting = false;
            sessionId = started.sessionId();
            accept(started, true);
            timeline.play();
            workbench.status("Live simulation running at " + speedLabel(timeScale)
                    + " - click switches, push buttons and logic inputs to interact");
        }, failure -> {
            starting = false;
            changed.run();
            workbench.error("Could not start the live simulation: " + WorkbenchApplication.message(failure));
        });
        changed.run();
    }

    void stop() {
        UUID id = sessionId;
        boolean wasActive = active();
        reset();
        if (id != null) {
            executor.submit(() -> {
                try {
                    workbench.api().stopLive(id);
                } catch (RuntimeException ignored) {
                    // the session may already have expired on the server
                }
            });
        }
        if (wasActive) {
            changed.run();
        }
    }

    private void reset() {
        generation++;
        timeline.stop();
        sessionId = null;
        projectId = null;
        frame = null;
        starting = false;
        inFlight = false;
        lastEvent = 0;
        lastSample = 0;
        samples.clear();
        events.clear();
        traces = List.of();
    }

    void togglePause() {
        control(new LiveControl(paused() ? "resume" : "pause", null, null));
    }

    /** Advances a paused (or running) session by a tenth of a second of wall time at the current speed. */
    void step() {
        control(new LiveControl("step", null, timeScale / 10));
    }

    void speed(double scale) {
        timeScale = scale;
        control(new LiveControl("speed", scale, null));
    }

    void input(String reference, String action) {
        if (sessionId == null) {
            return;
        }
        UUID id = sessionId;
        call(() -> workbench.api().liveInput(id, new LiveInput(reference, action)), generation,
                result -> accept(result, false), this::failed);
    }

    private void control(LiveControl control) {
        if (sessionId == null) {
            return;
        }
        UUID id = sessionId;
        call(() -> workbench.api().liveControl(id, control), generation, result -> accept(result, false),
                this::failed);
    }

    /** Restarts after an edit (the server marks the old session stale) and stops when the project goes away. */
    void projectChanged(Snapshot project) {
        if (!active()) {
            return;
        }
        if (project == null || !project.id().equals(projectId)) {
            stop();
        } else if (frame != null && project.revision() != frame.revision()) {
            start();
        }
    }

    private void poll() {
        if (sessionId == null || inFlight) {
            return;
        }
        inFlight = true;
        UUID id = sessionId;
        long sinceEvent = lastEvent;
        long sinceSample = lastSample;
        call(() -> workbench.api().liveFrame(id, sinceEvent, sinceSample), generation, result -> {
            inFlight = false;
            accept(result, true);
            if (result.status().equals("stale")) {
                projectChanged(workbench.project());
            }
        }, failure -> {
            inFlight = false;
            failed(failure);
        });
    }

    /** Frames from input/control calls carry the state but no events or samples, so they leave the cursors alone. */
    private void accept(LiveFrame next, boolean streams) {
        frame = next;
        if (!next.traces().equals(traces)) {
            traces = List.copyOf(next.traces());
            samples.clear();
        }
        if (streams) {
            for (LiveEventView event : next.events()) {
                if (event.seq() > lastEvent) {
                    events.addLast(event);
                    if (event.type().equals("alert") || event.type().equals("error")) {
                        workbench.status("Live: " + event.message());
                    }
                }
            }
            for (LiveSampleView sample : next.samples()) {
                if (sample.seq() > lastSample) {
                    samples.addLast(sample);
                }
            }
            while (events.size() > MAX_EVENTS) {
                events.removeFirst();
            }
            while (samples.size() > MAX_SAMPLES) {
                samples.removeFirst();
            }
            lastEvent = Math.max(lastEvent, next.lastEvent());
            lastSample = Math.max(lastSample, next.lastSample());
        }
        timeScale = next.timeScale();
        changed.run();
    }

    private void failed(Throwable failure) {
        if (failure instanceof ConnectorException e && e.status() == 404) {
            reset();
            changed.run();
            workbench.status("The live session ended on the server (idle timeout or server restart)");
            return;
        }
        workbench.error("Live simulation: " + WorkbenchApplication.message(failure));
    }

    private <T> void call(Callable<T> request, long gen, Consumer<T> onSuccess, Consumer<Throwable> onFailure) {
        executor.submit(() -> {
            try {
                T value = request.call();
                Platform.runLater(() -> {
                    if (gen == generation) {
                        onSuccess.accept(value);
                    }
                });
            } catch (Exception | Error failure) {
                Platform.runLater(() -> {
                    if (gen == generation) {
                        onFailure.accept(failure);
                    }
                });
            }
        });
    }

    static String speedLabel(double scale) {
        if (scale >= 1) {
            return "real time";
        }
        return SimulationPane.format(scale, "s").replaceAll("\\.0+ ", " ").replaceAll("(\\.\\d*?)0+ ", "$1 ")
                + "/s";
    }

    @Override
    public void close() {
        stop();
        executor.shutdown();
    }
}
