package net.talaatharb.expanse.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Digital behaviour of the built-in logic parts, shared by the logic simulator, the analog behavioural models and
 * the electrical rule checks. Levels are the characters {@code 0}, {@code 1}, {@code X} (unknown) and {@code Z}
 * (undriven). Pins are referenced by definition pin number.
 */
public final class Logic {
    public static final char LOW = '0';
    public static final char HIGH = '1';
    public static final char UNKNOWN = 'X';
    public static final char FLOATING = 'Z';

    public enum Function { AND, OR, NAND, NOR, XOR, NOT, DFF, JKFF, TFF, SRLATCH, CONSTANT, CLOCK }

    /**
     * One gate, flip-flop or latch inside a part. Sequential units drive {@code Q, QN} and take:
     * <ul>
     *   <li>D flip-flop: {@code D, CLK} plus optional active-low {@code PRE, CLR};</li>
     *   <li>JK flip-flop: {@code J, CLK, K} plus an optional active-low {@code CLR};</li>
     *   <li>T flip-flop: {@code T, CLK} (toggles on the clock edge while T is high);</li>
     *   <li>SR latch: {@code S, R}, level sensitive and active high; S = R = 1 drives both outputs low (NOR
     *   latch) and leaves the stored state unknown.</li>
     * </ul>
     * Flip-flops capture on the rising clock edge unless {@code fallingEdge} is set.
     */
    public record Unit(Function function, List<String> inputs, List<String> outputs, boolean fallingEdge) {
        public Unit {
            inputs = List.copyOf(inputs);
            outputs = List.copyOf(outputs);
        }

        public Unit(Function function, List<String> inputs, List<String> outputs) {
            this(function, inputs, outputs, false);
        }
    }

    /** Supply pins are {@code null} for virtual parts, which are implicitly powered at their highVoltage. */
    public record Part(String kind, List<Unit> units, String vccPin, String gndPin) {
        public Part {
            units = List.copyOf(units);
        }

        public boolean powered() {
            return vccPin != null;
        }

        public boolean source() {
            return units.stream().anyMatch(u -> u.function() == Function.CONSTANT || u.function() == Function.CLOCK);
        }

        public List<String> outputPins() {
            return units.stream().flatMap(u -> u.outputs().stream()).toList();
        }

        public List<String> inputPins() {
            return units.stream().flatMap(u -> u.inputs().stream()).toList();
        }
    }

    private static final Map<String, Part> PARTS;

    static {
        var parts = new java.util.LinkedHashMap<String, Part>();
        parts.put("logic-input", new Part("logic-input",
                List.of(new Unit(Function.CONSTANT, List.of(), List.of("1"))), null, null));
        parts.put("logic-clock", new Part("logic-clock",
                List.of(new Unit(Function.CLOCK, List.of(), List.of("1"))), null, null));
        for (var gate : List.of(Function.AND, Function.OR, Function.NAND, Function.NOR, Function.XOR)) {
            String kind = "logic-" + gate.name().toLowerCase(java.util.Locale.ROOT);
            parts.put(kind, new Part(kind, List.of(new Unit(gate, List.of("1", "2"), List.of("3"))), null, null));
        }
        parts.put("logic-not", new Part("logic-not", List.of(new Unit(Function.NOT, List.of("1"), List.of("2"))),
                null, null));
        parts.put("logic-74hc00", quad("logic-74hc00", Function.NAND));
        parts.put("logic-74hc08", quad("logic-74hc08", Function.AND));
        parts.put("logic-74hc32", quad("logic-74hc32", Function.OR));
        parts.put("logic-74hc86", quad("logic-74hc86", Function.XOR));
        parts.put("logic-74hc04", new Part("logic-74hc04", List.of(
                inverter("1", "2"), inverter("3", "4"), inverter("5", "6"),
                inverter("9", "8"), inverter("11", "10"), inverter("13", "12")), "14", "7"));
        parts.put("logic-74hc74", new Part("logic-74hc74", List.of(
                new Unit(Function.DFF, List.of("2", "3", "4", "1"), List.of("5", "6")),
                new Unit(Function.DFF, List.of("12", "11", "10", "13"), List.of("9", "8"))), "14", "7"));
        parts.put("logic-dff", new Part("logic-dff",
                List.of(new Unit(Function.DFF, List.of("1", "2"), List.of("3", "4"))), null, null));
        parts.put("logic-jkff", new Part("logic-jkff",
                List.of(new Unit(Function.JKFF, List.of("1", "2", "3"), List.of("4", "5"))), null, null));
        parts.put("logic-tff", new Part("logic-tff",
                List.of(new Unit(Function.TFF, List.of("1", "2"), List.of("3", "4"))), null, null));
        parts.put("logic-srlatch", new Part("logic-srlatch",
                List.of(new Unit(Function.SRLATCH, List.of("1", "2"), List.of("3", "4"))), null, null));
        // 74HC107: 1J 1QN 1Q 1K 2Q 2QN GND 2J 2CLK 2CLR 2K 1CLK 1CLR VCC, negative-edge triggered
        parts.put("logic-74hc107", new Part("logic-74hc107", List.of(
                new Unit(Function.JKFF, List.of("1", "12", "4", "13"), List.of("3", "2"), true),
                new Unit(Function.JKFF, List.of("8", "9", "11", "10"), List.of("5", "6"), true)), "14", "7"));
        // 74HC02 NOR has its own pinout: 1Y 1A 1B 2Y 2A 2B GND 3A 3B 3Y 4A 4B 4Y VCC
        parts.put("logic-74hc02", new Part("logic-74hc02", List.of(
                new Unit(Function.NOR, List.of("2", "3"), List.of("1")),
                new Unit(Function.NOR, List.of("5", "6"), List.of("4")),
                new Unit(Function.NOR, List.of("8", "9"), List.of("10")),
                new Unit(Function.NOR, List.of("11", "12"), List.of("13"))), "14", "7"));
        // 74HC14 Schmitt-trigger inverters share the 74HC04 pinout; hysteresis is not modelled
        parts.put("logic-74hc14", new Part("logic-74hc14", List.of(
                inverter("1", "2"), inverter("3", "4"), inverter("5", "6"),
                inverter("9", "8"), inverter("11", "10"), inverter("13", "12")), "14", "7"));
        PARTS = java.util.Collections.unmodifiableMap(parts);
    }

    private Logic() {
    }

    /** Standard 74-series quad 2-input pinout: 1A 1B 1Y 2A 2B 2Y GND 3Y 3A 3B 4Y 4A 4B VCC. */
    private static Part quad(String kind, Function function) {
        return new Part(kind, List.of(
                new Unit(function, List.of("1", "2"), List.of("3")),
                new Unit(function, List.of("4", "5"), List.of("6")),
                new Unit(function, List.of("9", "10"), List.of("8")),
                new Unit(function, List.of("12", "13"), List.of("11"))), "14", "7");
    }

    private static Unit inverter(String input, String output) {
        return new Unit(Function.NOT, List.of(input), List.of(output));
    }

    public static Optional<Part> part(String kind) {
        return Optional.ofNullable(PARTS.get(kind));
    }

    public static boolean isLogic(String kind) {
        return PARTS.containsKey(kind);
    }

    public static List<String> kinds() {
        return List.copyOf(PARTS.keySet());
    }

    /** Inputs read as Z (undriven) are treated as unknown. */
    public static char read(char level) {
        return level == LOW || level == HIGH ? level : UNKNOWN;
    }

    public static char not(char level) {
        return switch (read(level)) {
            case LOW -> HIGH;
            case HIGH -> LOW;
            default -> UNKNOWN;
        };
    }

    /**
     * Evaluates a unit. {@code memory} holds per-unit state for flip-flops and latches as {@code [Q, previous CLK]}
     * and is updated in place; flip-flops act only on a clean 0 → 1 (or, for falling-edge units, 1 → 0) clock edge.
     */
    public static char[] evaluate(Unit unit, char[] inputs, char[] memory) {
        char[] in = new char[inputs.length];
        for (int i = 0; i < in.length; i++) {
            in[i] = read(inputs[i]);
        }
        return switch (unit.function()) {
            case AND -> new char[]{and(in)};
            case NAND -> new char[]{not(and(in))};
            case OR -> new char[]{or(in)};
            case NOR -> new char[]{not(or(in))};
            case XOR -> new char[]{xor(in)};
            case NOT -> new char[]{not(in[0])};
            case DFF -> flipFlop(in, memory);
            case JKFF -> jk(in, memory, unit.fallingEdge());
            case TFF -> toggle(in, memory, unit.fallingEdge());
            case SRLATCH -> latch(in, memory);
            case CONSTANT, CLOCK -> throw new IllegalArgumentException("Sources are driven by time, not inputs");
        };
    }

    private static char and(char[] in) {
        boolean unknown = false;
        for (char c : in) {
            if (c == LOW) {
                return LOW;
            }
            unknown |= c != HIGH;
        }
        return unknown ? UNKNOWN : HIGH;
    }

    private static char or(char[] in) {
        boolean unknown = false;
        for (char c : in) {
            if (c == HIGH) {
                return HIGH;
            }
            unknown |= c != LOW;
        }
        return unknown ? UNKNOWN : LOW;
    }

    private static char xor(char[] in) {
        int ones = 0;
        for (char c : in) {
            if (c == UNKNOWN) {
                return UNKNOWN;
            }
            ones += c == HIGH ? 1 : 0;
        }
        return ones % 2 == 1 ? HIGH : LOW;
    }

    private static char[] flipFlop(char[] in, char[] memory) {
        char d = in[0];
        char clk = in[1];
        char preset = in.length > 2 ? in[2] : HIGH;
        char clear = in.length > 3 ? in[3] : HIGH;
        char previousClock = memory[1];
        memory[1] = clk;
        if (preset == LOW && clear == LOW) {
            return new char[]{HIGH, HIGH};
        }
        if (preset == LOW) {
            memory[0] = HIGH;
        } else if (clear == LOW) {
            memory[0] = LOW;
        } else if (preset != HIGH || clear != HIGH) {
            memory[0] = UNKNOWN;
        } else if (previousClock == LOW && clk == HIGH) {
            memory[0] = d;
        }
        return new char[]{memory[0], not(memory[0])};
    }

    /** Records the clock level and reports whether this evaluation sees the active edge. */
    private static boolean edge(char[] memory, char clk, boolean falling) {
        char previous = memory[1];
        memory[1] = clk;
        return falling ? previous == HIGH && clk == LOW : previous == LOW && clk == HIGH;
    }

    private static char[] jk(char[] in, char[] memory, boolean falling) {
        char j = in[0];
        char k = in[2];
        char clear = in.length > 3 ? in[3] : HIGH;
        boolean edge = edge(memory, in[1], falling);
        if (clear == LOW) {
            memory[0] = LOW;
        } else if (clear != HIGH) {
            memory[0] = UNKNOWN;
        } else if (edge) {
            memory[0] = j == LOW && k == LOW ? memory[0]
                    : j == HIGH && k == LOW ? HIGH
                    : j == LOW && k == HIGH ? LOW
                    : j == HIGH && k == HIGH ? not(memory[0]) : UNKNOWN;
        }
        return new char[]{memory[0], not(memory[0])};
    }

    private static char[] toggle(char[] in, char[] memory, boolean falling) {
        char t = in[0];
        if (edge(memory, in[1], falling)) {
            memory[0] = t == HIGH ? not(memory[0]) : t == LOW ? memory[0] : UNKNOWN;
        }
        return new char[]{memory[0], not(memory[0])};
    }

    private static char[] latch(char[] in, char[] memory) {
        char set = in[0];
        char reset = in[1];
        if (set == HIGH && reset == HIGH) {
            memory[0] = UNKNOWN;
            return new char[]{LOW, LOW};
        }
        if (set == HIGH && reset == LOW) {
            memory[0] = HIGH;
        } else if (set == LOW && reset == HIGH) {
            memory[0] = LOW;
        } else if (set != LOW || reset != LOW) {
            memory[0] = UNKNOWN;
        }
        return new char[]{memory[0], not(memory[0])};
    }

    /** Clock level at time t: low for the first {@code (1 - duty)} of each period, then high. */
    public static char clock(double t, double frequencyHz, double duty) {
        double phase = t * frequencyHz - Math.floor(t * frequencyHz + 1e-9);
        if (phase < 0) {
            phase = 0;
        }
        return phase + 1e-9 >= 1 - duty ? HIGH : LOW;
    }

    /** Times of clock transitions in (from, to]. */
    public static List<Double> clockEdges(double from, double to, double frequencyHz, double duty) {
        List<Double> edges = new ArrayList<>();
        double period = 1 / frequencyHz;
        long first = (long) Math.floor(from * frequencyHz) - 1;
        for (long k = Math.max(0, first); ; k++) {
            double rise = (k + 1 - duty) * period;
            double fall = (k + 1) * period;
            if (rise > to + 1e-15) {
                break;
            }
            if (rise > from + 1e-15) {
                edges.add(rise);
            }
            if (fall > from + 1e-15 && fall <= to + 1e-15) {
                edges.add(fall);
            }
        }
        return edges;
    }
}
