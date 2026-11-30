package net.talaatharb.expanse.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.expanse.domain.Design;
import net.talaatharb.expanse.domain.DesignException;
import net.talaatharb.expanse.dto.ApiModels.*;
import net.talaatharb.expanse.simulation.LiveSimulation;

/**
 * Live simulation sessions driven by a server-side loop, like a game server: a ticker advances every running session
 * by {@code timeScale} simulated seconds per wall-clock second, and clients poll {@link #frame} for the latest state
 * and the events and samples since their cursors. Sessions are bound to the project revision they started on, report
 * {@code stale} once the project changes and expire when nobody polls them for {@link #IDLE_TIMEOUT_NANOS}.
 */
@Slf4j
public final class LiveSimulationService implements AutoCloseable {
    public static final int MAX_SESSIONS = 8;
    public static final double DEFAULT_TIME_STEP_S = 1e-5;
    public static final double DEFAULT_TIME_SCALE = 0.01;
    public static final double MIN_TIME_SCALE = 1e-7;
    public static final double MAX_TIME_SCALE = 10;
    /** Wall-clock budget of the loop: more steps than this per second and the session reports lag. */
    public static final int MAX_STEPS_PER_SECOND = 60_000;
    /** Upper bound of one explicit step request. */
    public static final int MAX_STEPS_PER_REQUEST = 100_000;
    /** Waveform resolution: samples per wall-clock second at the current speed. */
    static final int SAMPLES_PER_SECOND = 100;
    static final long IDLE_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(60);
    static final long REVISION_CHECK_NANOS = TimeUnit.SECONDS.toNanos(1);
    private static final long MAX_TICK_NANOS = TimeUnit.MILLISECONDS.toNanos(250);

    private final ProjectRepository repository;
    private final LongSupplier clock;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final ScheduledExecutorService ticker;
    private final ProjectAccess access;

    private static final class Session {
        final UUID id = UUID.randomUUID();
        final UUID projectId;
        final long revision;
        final LiveSimulation simulation;
        volatile double timeScale;
        volatile boolean paused;
        volatile boolean stale;
        volatile long lastTick;
        volatile long lastSeen;
        volatile long lastRevisionCheck;

        Session(UUID projectId, long revision, LiveSimulation simulation, long now) {
            this.projectId = projectId;
            this.revision = revision;
            this.simulation = simulation;
            lastTick = now;
            lastSeen = now;
            lastRevisionCheck = now;
        }
    }

    /** With {@code tickMillis > 0} a daemon thread runs the loop; otherwise call {@link #tick()} yourself. */
    public LiveSimulationService(ProjectRepository repository, long tickMillis, LongSupplier nanoClock) {
        this(repository, ProjectAccess.unrestricted(), tickMillis, nanoClock);
    }

    /** Sessions are visible to every caller who can read their project. */
    public LiveSimulationService(ProjectRepository repository, ProjectAccess access, long tickMillis,
                                 LongSupplier nanoClock) {
        this.access = access;
        this.repository = repository;
        this.clock = nanoClock;
        if (tickMillis > 0) {
            ticker = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "expanse-live-simulation");
                thread.setDaemon(true);
                return thread;
            });
            ticker.scheduleAtFixedRate(this::safeTick, tickMillis, tickMillis, TimeUnit.MILLISECONDS);
        } else {
            ticker = null;
        }
    }

    public LiveSimulationService(ProjectRepository repository, long tickMillis) {
        this(repository, tickMillis, System::nanoTime);
    }

    public LiveSimulationService(ProjectRepository repository, ProjectAccess access, long tickMillis) {
        this(repository, access, tickMillis, System::nanoTime);
    }

    public LiveFrame start(UUID projectId, LiveStart request) {
        access.require(projectId, ProjectAccess.Role.VIEWER);
        Design.Project project = repository.get(projectId);
        double h = request.timeStepS() == null ? DEFAULT_TIME_STEP_S : request.timeStepS();
        double scale = scale(request.timeScale() == null ? DEFAULT_TIME_SCALE : request.timeScale());
        if (sessions.size() >= MAX_SESSIONS) {
            throw new DesignException("LIVE_SESSION_LIMIT", "At most " + MAX_SESSIONS
                    + " live simulations can run at once; stop one first");
        }
        var simulation = new LiveSimulation(project, h, Boolean.TRUE.equals(request.zeroInitialConditions()));
        var session = new Session(projectId, project.revision(), simulation, clock.getAsLong());
        session.timeScale = scale;
        session.paused = Boolean.TRUE.equals(request.paused());
        simulation.sampleInterval(scale / SAMPLES_PER_SECOND);
        sessions.put(session.id, session);
        LOG.info("action=simulation.live_start project={} revision={} session={} timeStep={} timeScale={} "
                + "outcome=success", projectId, project.revision(), session.id, h, scale);
        return frame(session, 0, 0);
    }

    public List<LiveSessionView> sessions() {
        return sessions.values().stream().filter(s -> access.canRead(s.projectId))
                .sorted(Comparator.comparing(s -> s.id))
                .map(s -> new LiveSessionView(s.id, s.projectId, s.revision, status(s),
                        s.simulation.state(Long.MAX_VALUE, Long.MAX_VALUE).timeS(), s.timeScale)).toList();
    }

    public LiveFrame frame(UUID sessionId, long sinceEvent, long sinceSample) {
        Session session = session(sessionId);
        checkRevision(session, false);
        return frame(session, sinceEvent, sinceSample);
    }

    public LiveFrame input(UUID sessionId, LiveInput request) {
        Session session = session(sessionId);
        var simulation = session.simulation;
        String reference = request.reference();
        switch (request.action().toLowerCase(Locale.ROOT)) {
            case "toggle" -> simulation.toggle(reference);
            case "press", "close" -> simulation.setSwitch(reference, true);
            case "release", "open" -> simulation.setSwitch(reference, false);
            case "high" -> simulation.setLevel(reference, true);
            case "low" -> simulation.setLevel(reference, false);
            default -> throw new DesignException("LIVE_INVALID_REQUEST",
                    "Input action must be toggle, press, release, open, close, high or low");
        }
        return frame(session, Long.MAX_VALUE, Long.MAX_VALUE);
    }

    public LiveFrame control(UUID sessionId, LiveControl request) {
        Session session = session(sessionId);
        switch (request.action().toLowerCase(Locale.ROOT)) {
            case "pause" -> session.paused = true;
            case "resume" -> {
                session.lastTick = clock.getAsLong();
                session.paused = false;
            }
            case "speed" -> {
                if (request.timeScale() == null) {
                    throw new DesignException("LIVE_INVALID_REQUEST", "speed needs timeScale");
                }
                session.timeScale = scale(request.timeScale());
                session.simulation.sampleInterval(session.timeScale / SAMPLES_PER_SECOND);
            }
            case "step" -> {
                if (session.stale) {
                    throw new DesignException("LIVE_STALE", "The project changed; restart the live simulation");
                }
                double seconds = request.stepS() == null ? session.simulation.timeStepS() : request.stepS();
                if (!Double.isFinite(seconds) || !(seconds > 0)) {
                    throw new DesignException("LIVE_INVALID_REQUEST", "stepS must be > 0");
                }
                session.simulation.advance(seconds, MAX_STEPS_PER_REQUEST);
            }
            default -> throw new DesignException("LIVE_INVALID_REQUEST",
                    "Control action must be pause, resume, step or speed");
        }
        return frame(session, Long.MAX_VALUE, Long.MAX_VALUE);
    }

    public void stop(UUID sessionId) {
        session(sessionId);
        if (sessions.remove(sessionId) == null) {
            throw notFound(sessionId);
        }
        LOG.info("action=simulation.live_stop session={} outcome=success", sessionId);
    }

    /** One loop iteration: advances running sessions by their share of the elapsed wall time and expires idle ones. */
    public void tick() {
        long now = clock.getAsLong();
        for (Session session : new ArrayList<>(sessions.values())) {
            if (now - session.lastSeen > IDLE_TIMEOUT_NANOS) {
                sessions.remove(session.id);
                LOG.info("action=simulation.live_expire session={} outcome=success", session.id);
                continue;
            }
            long elapsed = Math.min(MAX_TICK_NANOS, Math.max(0, now - session.lastTick));
            session.lastTick = now;
            checkRevision(session, true);
            if (session.paused || session.stale || elapsed == 0) {
                continue;
            }
            double wallSeconds = elapsed / 1e9;
            session.simulation.advance(wallSeconds * session.timeScale,
                    (int) Math.max(1, Math.round(MAX_STEPS_PER_SECOND * wallSeconds)));
        }
    }

    private void safeTick() {
        try {
            tick();
        } catch (RuntimeException e) {
            LOG.warn("action=simulation.live_tick outcome=failure", e);
        }
    }

    @Override
    public void close() {
        if (ticker != null) {
            ticker.shutdownNow();
        }
        sessions.clear();
    }

    private void checkRevision(Session session, boolean throttled) {
        long now = clock.getAsLong();
        if (session.stale || (throttled && now - session.lastRevisionCheck < REVISION_CHECK_NANOS)) {
            return;
        }
        session.lastRevisionCheck = now;
        try {
            session.stale = repository.get(session.projectId).revision() != session.revision;
        } catch (DesignException e) {
            session.stale = true;
        }
    }

    private Session session(UUID sessionId) {
        Session session = sessions.get(sessionId);
        if (session == null || !access.canRead(session.projectId)) {
            throw notFound(sessionId);
        }
        session.lastSeen = clock.getAsLong();
        return session;
    }

    private static DesignException notFound(UUID sessionId) {
        return new DesignException("LIVE_SESSION_NOT_FOUND", "No live simulation " + sessionId
                + " (it was stopped or expired after 60 s without polling)");
    }

    private static double scale(double value) {
        if (!Double.isFinite(value) || value < MIN_TIME_SCALE || value > MAX_TIME_SCALE) {
            throw new DesignException("LIVE_INVALID_REQUEST", "timeScale must be between " + MIN_TIME_SCALE
                    + " and " + MAX_TIME_SCALE + " simulated seconds per second");
        }
        return value;
    }

    private static String status(Session session) {
        var state = session.simulation.state(Long.MAX_VALUE, Long.MAX_VALUE);
        if (state.status() == LiveSimulation.Status.ERROR) {
            return "error";
        }
        return session.stale ? "stale" : session.paused ? "paused" : "running";
    }

    private static LiveFrame frame(Session session, long sinceEvent, long sinceSample) {
        var state = session.simulation.state(sinceEvent, sinceSample);
        Map<String, LivePartView> parts = new LinkedHashMap<>();
        state.parts().forEach((ref, p) -> parts.put(ref,
                new LivePartView(p.reference(), p.kind(), p.active(), p.level(), p.text())));
        String message = state.status() == LiveSimulation.Status.ERROR ? state.message()
                : session.stale ? "The project changed since this simulation started; restart it" : "";
        return new LiveFrame(session.id, session.projectId, session.revision, status(session), message,
                session.timeScale, session.simulation.timeStepS(), state.timeS(), state.steps(), state.lagging(),
                state.lastEvent(), state.lastSample(), state.nodeVoltages(), parts,
                state.alerts().stream().map(a -> new LiveAlertView(a.reference(), a.severity(), a.code(),
                        a.message())).toList(),
                state.events().stream().map(e -> new LiveEventView(e.seq(), e.timeS(), e.reference(), e.type(),
                        e.message())).toList(),
                state.traces(),
                state.samples().stream().map(s -> new LiveSampleView(s.seq(), s.timeS(),
                        state.traces().stream().map(t -> s.values().getOrDefault(t, 0.0)).toList())).toList(),
                state.warnings());
    }
}
