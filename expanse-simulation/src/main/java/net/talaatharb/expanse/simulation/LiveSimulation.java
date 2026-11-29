package net.talaatharb.expanse.simulation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.talaatharb.expanse.domain.Design.Component;
import net.talaatharb.expanse.domain.Design.Project;
import net.talaatharb.expanse.domain.DesignException;
import net.talaatharb.expanse.domain.Logic;
import net.talaatharb.expanse.domain.Quantity;

/**
 * An interactive transient simulation that advances on demand, like a game loop: the owner calls
 * {@link #advance(double, int)} with the simulated time to cover, users flip switches, press buttons and set logic
 * inputs between steps, and clients poll {@link #state(long, long)} for the latest values plus the events and probe
 * samples recorded since their last poll. Each step is the same backward-Euler step the batch transient uses. The
 * class is thread-safe.
 */
public final class LiveSimulation {
    public static final int MAX_SAMPLES = 4_000;
    public static final int MAX_EVENTS = 500;
    /** Probes beyond this count are not sampled; without probes the first node voltages are sampled instead. */
    public static final int MAX_TRACES = 8;
    public static final double LED_ON_CURRENT_A = 1e-3;
    public static final double LED_MAX_CURRENT_A = 0.03;
    public static final double RESISTOR_MAX_POWER_W = 0.25;
    public static final double SOURCE_WARNING_CURRENT_A = 1;
    public static final double SOURCE_SHORT_CURRENT_A = 10;
    private static final Set<String> SOURCES = Set.of("voltage-source", "power-rail");

    public enum Status { RUNNING, ERROR }

    /** A live input or output change, alert onset or clearance. */
    public record Event(long seq, double timeS, String reference, String type, String message) {
    }

    /** One waveform point: trace name to value (volts, amperes or 0/1 for logic probes). */
    public record Sample(long seq, double timeS, Map<String, Double> values) {
    }

    /**
     * Live state of one interactive or indicating part: {@code active} means lit, closed, pressed, sounding or high;
     * {@code level} is 0..1 (LED brightness) or the measured value for probes.
     */
    public record PartState(String reference, String kind, boolean active, double level, String text) {
    }

    public record Alert(String reference, String severity, String code, String message) {
    }

    public record State(Status status, String message, double timeS, long steps, boolean lagging, long lastEvent,
                        long lastSample, Map<String, Double> nodeVoltages, Map<String, PartState> parts,
                        List<Alert> alerts, List<Event> events, List<Sample> samples, List<String> traces,
                        List<String> warnings) {
    }

    private final CircuitSimulator.Circuit circuit;
    private final double h;
    private final boolean[] states;
    private final Map<String, Integer> switchIndex = new HashMap<>();
    private final Map<String, Component> components = new LinkedHashMap<>();
    private final List<String> traces = new ArrayList<>();
    private final Deque<Event> events = new ArrayDeque<>();
    private final Deque<Sample> samples = new ArrayDeque<>();
    private Map<String, PartState> parts = Map.of();
    private Map<String, Alert> alerts = Map.of();
    private double[] x;
    private double[] previous;
    private double t;
    private long steps;
    private double pending;
    private double sampleIntervalS;
    private double nextSample;
    private long eventSeq;
    private long sampleSeq;
    private boolean lagging;
    private Status status = Status.RUNNING;
    private String message = "";

    public LiveSimulation(Project project, double timeStepS, boolean zeroInitialConditions) {
        if (!Double.isFinite(timeStepS) || !(timeStepS > 0)) {
            throw new DesignException("SIM_INVALID_REQUEST", "Live simulation needs timeStepS > 0");
        }
        this.h = timeStepS;
        this.sampleIntervalS = timeStepS;
        this.circuit = new CircuitSimulator.Circuit(project);
        project.components().forEach(c -> components.put(c.reference(), c));
        states = new boolean[circuit.switches.size()];
        for (var sw : circuit.switches) {
            switchIndex.put(sw.component().reference(), sw.index());
            states[sw.index()] = "closed".equals(sw.component().properties().get("state"));
        }
        for (Component c : project.components()) {
            if (c.definition().kind().startsWith("probe-") && traces.size() < MAX_TRACES) {
                traces.add(c.reference());
            }
        }
        if (traces.isEmpty()) {
            circuit.nodeIndex.keySet().stream().filter(name -> !name.contains("."))
                    .limit(MAX_TRACES).forEach(traces::add);
        }
        if (zeroInitialConditions) {
            x = new double[circuit.size()];
            circuit.updateLogic(x, 0);
        } else {
            x = circuit.settledOperatingPoint(states);
        }
        evaluate(false);
        record(true);
        event("", "started", "Live simulation started (time step " + Quantity.format(h, "s") + ")");
    }

    public double timeStepS() {
        return h;
    }

    /** Waveform resolution in simulated seconds; at least one time step. */
    public synchronized void sampleInterval(double seconds) {
        sampleIntervalS = Math.max(h, Double.isFinite(seconds) ? seconds : h);
    }

    /**
     * Advances by {@code simSeconds} of simulated time (fractions of a step carry over), taking at most
     * {@code maxSteps} steps; the remainder is dropped and the state reports {@code lagging}. Returns the steps taken.
     */
    public synchronized int advance(double simSeconds, int maxSteps) {
        if (status != Status.RUNNING || !(simSeconds > 0)) {
            return 0;
        }
        pending += simSeconds;
        long wanted = (long) Math.floor(pending / h + 1e-9);
        int count = (int) Math.min(wanted, Math.max(0, maxSteps));
        lagging = wanted > count;
        pending = lagging ? 0 : pending - count * h;
        for (int i = 0; i < count; i++) {
            try {
                step();
            } catch (DesignException e) {
                status = Status.ERROR;
                message = e.getMessage();
                event("", "error", "Simulation stopped: " + e.getMessage());
                return i;
            }
        }
        return count;
    }

    private void step() {
        t += h;
        steps++;
        previous = x;
        circuit.updateLogic(previous, t);
        x = circuit.regenerate(circuit.solve(previous, previous, h, states, 1.0), previous, h, states);
        evaluate(true);
        record(false);
    }

    /** Opens or closes a switch or push button (pressed = closed). */
    public synchronized void setSwitch(String reference, boolean closed) {
        Integer index = switchIndex.get(reference);
        if (index == null) {
            throw new DesignException("SIM_INVALID_REQUEST", reference + " is not a switch or push button");
        }
        if (states[index] != closed) {
            states[index] = closed;
            boolean button = components.get(reference).definition().kind().equals("push-button");
            event(reference, "input", reference + (button ? closed ? " pressed" : " released"
                    : closed ? " closed" : " opened"));
            evaluate(false);
        }
    }

    /** Drives a logic input high or low. */
    public synchronized void setLevel(String reference, boolean high) {
        Component c = components.get(reference);
        if (c == null || !c.definition().kind().equals("logic-input")) {
            throw new DesignException("SIM_INVALID_REQUEST", reference + " is not a logic input");
        }
        if (level(reference) != high) {
            circuit.levelOverrides.put(reference, high);
            circuit.updateLogic(x, t);
            event(reference, "input", reference + " set " + (high ? "high" : "low"));
            evaluate(false);
        }
    }

    /** Toggles a switch or a logic input; a push button is pressed by {@link #setSwitch}. */
    public synchronized void toggle(String reference) {
        Component c = components.get(reference);
        if (c != null && c.definition().kind().equals("logic-input")) {
            setLevel(reference, !level(reference));
        } else if (switchIndex.containsKey(reference)) {
            setSwitch(reference, !states[switchIndex.get(reference)]);
        } else {
            throw new DesignException("SIM_INVALID_REQUEST", reference + " is not an interactive part");
        }
    }

    private boolean level(String reference) {
        return circuit.levelOverrides.getOrDefault(reference,
                "high".equals(components.get(reference).properties().get("level")));
    }

    /** Current values plus the events and samples with sequence numbers above the given cursors. */
    public synchronized State state(long sinceEvent, long sinceSample) {
        return new State(status, message, t, steps, lagging, eventSeq, sampleSeq, circuit.voltages(x), parts,
                List.copyOf(alerts.values()), events.stream().filter(e -> e.seq() > sinceEvent).toList(),
                samples.stream().filter(s -> s.seq() > sinceSample).toList(), List.copyOf(traces),
                List.copyOf(circuit.warnings));
    }

    /** Recomputes indicator states and alerts; with {@code notify} their changes become events. */
    private void evaluate(boolean notify) {
        var pins = circuit.pinCurrents(x, previous, previous == null ? 0 : h, states);
        Map<String, PartState> next = new LinkedHashMap<>();
        Map<String, Alert> raised = new LinkedHashMap<>();
        for (Component c : components.values()) {
            String ref = c.reference();
            String kind = c.definition().kind();
            Map<String, Double> current = pins.getOrDefault(ref, Map.of());
            PartState state = switch (kind) {
                case "led" -> {
                    double i = current.getOrDefault("1", 0.0);
                    if (i > LED_MAX_CURRENT_A) {
                        raised.put(ref, new Alert(ref, "ERROR", "LED_OVERCURRENT", ref + " carries "
                                + Quantity.format(i, "A") + "; the limit is " + Quantity.format(LED_MAX_CURRENT_A, "A")
                                + " (add or increase a series resistor)"));
                    }
                    yield new PartState(ref, kind, i > LED_ON_CURRENT_A, clamp(i / CircuitSimulator.LED_REFERENCE_CURRENT),
                            Quantity.format(Math.max(0, i), "A"));
                }
                case "switch", "push-button" -> {
                    boolean closed = states[switchIndex.get(ref)];
                    yield new PartState(ref, kind, closed, closed ? 1 : 0, kind.equals("switch")
                            ? closed ? "closed" : "open" : closed ? "pressed" : "released");
                }
                case "buzzer" -> {
                    double v = pinVoltage(ref, "1") - pinVoltage(ref, "2");
                    boolean on = v >= c.value("thresholdVoltage");
                    yield new PartState(ref, kind, on, on ? 1 : 0, on ? "sounding" : "silent");
                }
                case "logic-input", "logic-clock" -> {
                    var element = circuit.logicParts.stream().filter(l -> l.component() == c).findFirst();
                    boolean high = element.isPresent() && circuit.logicLevels[element.get().index()][0] == Logic.HIGH;
                    yield new PartState(ref, kind, high, high ? 1 : 0, high ? "high" : "low");
                }
                case "probe-voltage" -> {
                    double v = pinVoltage(ref, "1");
                    yield new PartState(ref, kind, false, v, Quantity.format(v, "V"));
                }
                case "probe-current" -> {
                    double i = current.getOrDefault("1", 0.0);
                    yield new PartState(ref, kind, false, i, Quantity.format(i, "A"));
                }
                case "regulator-78xx", "regulator-lm317" -> {
                    boolean fixed = kind.equals("regulator-78xx");
                    double in = pinVoltage(ref, fixed ? "1" : "3");
                    double setpoint = pinVoltage(ref, fixed ? "2" : "1")
                            + (fixed ? c.value("outputVoltage") : CircuitSimulator.LM317_REFERENCE_VOLTS);
                    double out = pinVoltage(ref, fixed ? "3" : "2");
                    boolean regulating = in - c.value("dropoutVoltage") >= setpoint;
                    if (!regulating) {
                        raised.put(ref, new Alert(ref, "WARNING", "REGULATOR_DROPOUT", ref + " is in dropout: IN is "
                                + Quantity.format(in, "V") + " but needs " + Quantity.format(setpoint
                                + c.value("dropoutVoltage"), "V") + " to hold " + Quantity.format(setpoint, "V")));
                    }
                    yield new PartState(ref, kind, regulating, out, Quantity.format(out, "V"));
                }
                case "probe-logic" -> {
                    boolean high = pinVoltage(ref, "1") >= c.value("thresholdVoltage");
                    yield new PartState(ref, kind, high, high ? 1 : 0, high ? "H" : "L");
                }
                default -> null;
            };
            if (state != null) {
                next.put(ref, state);
            }
            if (kind.equals("resistor") && current.containsKey("1")) {
                double power = Math.abs(current.get("1") * (pinVoltage(ref, "1") - pinVoltage(ref, "2")));
                if (power > RESISTOR_MAX_POWER_W) {
                    raised.put(ref, new Alert(ref, "WARNING", "RESISTOR_OVERPOWER", ref + " dissipates "
                            + Quantity.format(power, "W") + "; a standard resistor is rated "
                            + Quantity.format(RESISTOR_MAX_POWER_W, "W")));
                }
            }
            if (SOURCES.contains(kind) && current.containsKey("1")) {
                double i = Math.abs(current.get("1"));
                if (i > SOURCE_SHORT_CURRENT_A) {
                    raised.put(ref, new Alert(ref, "ERROR", "SHORT_CIRCUIT", ref + " supplies "
                            + Quantity.format(i, "A") + "; this looks like a short circuit"));
                } else if (i > SOURCE_WARNING_CURRENT_A) {
                    raised.put(ref, new Alert(ref, "WARNING", "SOURCE_OVERCURRENT", ref + " supplies "
                            + Quantity.format(i, "A")));
                }
            }
        }
        if (notify) {
            next.forEach((ref, state) -> {
                PartState before = parts.get(ref);
                if (before != null && before.active() != state.active() && !state.kind().equals("logic-clock")
                        && !state.kind().equals("switch") && !state.kind().equals("push-button")
                        && !state.kind().equals("logic-input")) {
                    event(ref, state.active() ? "on" : "off", ref + " " + state.text());
                }
            });
        }
        var all = new LinkedHashSet<>(alerts.keySet());
        all.addAll(raised.keySet());
        for (String ref : all) {
            Alert before = alerts.get(ref);
            Alert now = raised.get(ref);
            if (now != null && (before == null || !before.code().equals(now.code()))) {
                event(ref, "alert", now.message());
            } else if (now == null) {
                event(ref, "alert-cleared", ref + " is back within limits");
            }
        }
        parts = next;
        alerts = raised;
    }

    private double pinVoltage(String reference, String pin) {
        return circuit.pinVoltage(x, reference, pin);
    }

    private void record(boolean force) {
        if (!force && t + 1e-15 < nextSample) {
            return;
        }
        nextSample = t + sampleIntervalS;
        Map<String, Double> values = new LinkedHashMap<>();
        for (String trace : traces) {
            PartState probe = parts.get(trace);
            if (probe != null) {
                values.put(trace, probe.level());
            } else {
                Integer node = circuit.nodeIndex.get(trace);
                values.put(trace, node == null ? 0 : CircuitSimulator.Circuit.clean(x[node]));
            }
        }
        samples.addLast(new Sample(++sampleSeq, t, values));
        while (samples.size() > MAX_SAMPLES) {
            samples.removeFirst();
        }
    }

    private void event(String reference, String type, String text) {
        events.addLast(new Event(++eventSeq, t, reference, type, text));
        while (events.size() > MAX_EVENTS) {
            events.removeFirst();
        }
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(1, value));
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "LiveSimulation[t=%gs, steps=%d, %s]", t, steps, status);
    }
}
