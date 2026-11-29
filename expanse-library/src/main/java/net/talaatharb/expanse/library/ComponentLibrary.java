package net.talaatharb.expanse.library;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import net.talaatharb.expanse.domain.Design.Body;
import net.talaatharb.expanse.domain.Design.Definition;
import net.talaatharb.expanse.domain.Design.Footprint;
import net.talaatharb.expanse.domain.Design.Pad;
import net.talaatharb.expanse.domain.Design.ParameterDefinition;
import net.talaatharb.expanse.domain.Design.PinDefinition;
import net.talaatharb.expanse.domain.DesignException;

/** Built-in, versioned component definitions. Projects keep a snapshot of the definition they were placed with. */
public final class ComponentLibrary {
    /** LED colours; {@code color} only changes the 3D body and symbol tint, not the electrical model. */
    public static final List<String> LED_COLORS = List.of("red", "yellow", "green", "blue", "white");
    private static final Footprint VIRTUAL = new Footprint("virtual", List.of(), 0, 0);
    private static final Body NO_BODY = new Body("none", 0, 0, 0, "#000000");
    private final List<Definition> definitions = List.of(
            new Definition("builtin.resistor", "2.0", "Resistor", "resistor", twoPin("A", "B"),
                    List.of(numeric("resistance", "ohm", "1k")),
                    axial("R_Axial_P10.16mm", 10.16), new Body("axial", 6.3, 2.5, 2.5, "#d2b48c")),
            new Definition("builtin.capacitor", "2.0", "Capacitor", "capacitor", twoPin("A", "B"),
                    List.of(numeric("capacitance", "F", "10u")),
                    new Footprint("C_Radial_P2.50mm", List.of(pad("1", -1.25, 0, 1.6, 0.8), pad("2", 1.25, 0, 1.6, 0.8)),
                            6, 6), new Body("cylinder", 5, 5, 11, "#1f3a93")),
            new Definition("builtin.inductor", "2.0", "Inductor", "inductor", twoPin("A", "B"),
                    List.of(numeric("inductance", "H", "1m")),
                    axial("L_Axial_P10.16mm", 10.16), new Body("axial", 9, 3.5, 3.5, "#3a7d44")),
            new Definition("builtin.dc-source", "2.0", "DC voltage source", "voltage-source", twoPin("+", "-"),
                    List.of(numeric("voltage", "V", "5")),
                    new Footprint("TerminalBlock_2P_P5.08mm",
                            List.of(pad("1", -2.54, 0, 2.2, 1.1), pad("2", 2.54, 0, 2.2, 1.1)), 11, 9),
                    new Body("box", 10.2, 8, 10, "#2e86de")),
            new Definition("builtin.power-rail", "2.0", "Power rail", "power-rail",
                    List.of(new PinDefinition("1", "VCC", true)), List.of(numeric("voltage", "V", "5")),
                    VIRTUAL, NO_BODY),
            new Definition("builtin.ground", "2.0", "Ground", "ground",
                    List.of(new PinDefinition("1", "GND", true)), List.of(), VIRTUAL, NO_BODY),
            new Definition("builtin.switch-spst", "2.0", "Switch (SPST)", "switch", twoPin("A", "B"),
                    List.of(new ParameterDefinition("state", "", "open", List.of("open", "closed")),
                            numeric("onResistance", "ohm", "10m")),
                    new Footprint("SW_SPST_P5.00mm", List.of(pad("1", -2.5, 0, 1.8, 1.0), pad("2", 2.5, 0, 1.8, 1.0)),
                            8, 7), new Body("box", 6, 6, 5, "#333333")),
            transistor("builtin.npn", "NPN transistor (TO-92)", "npn", bjtPins(), bjtParameters()),
            transistor("builtin.pnp", "PNP transistor (TO-92)", "pnp", bjtPins(), bjtParameters()),
            transistor("builtin.nmos", "N-channel MOSFET (TO-92)", "nmos", mosPins(),
                    List.of(numeric("thresholdVoltage", "V", "2"), numeric("transconductance", "A/V^2", "100m"))),
            transistor("builtin.pmos", "P-channel MOSFET (TO-92)", "pmos", mosPins(),
                    List.of(numeric("thresholdVoltage", "V", "-2"), numeric("transconductance", "A/V^2", "100m"))),
            new Definition("builtin.diode", "1.0", "Diode (small signal, DO-35)", "diode", twoPin("A", "K"),
                    List.of(numeric("saturationCurrent", "A", "2.5n"), numeric("emissionCoefficient", "", "1.75")),
                    axial("D_DO-35_P7.62mm", 7.62), new Body("axial", 4, 1.9, 1.9, "#c0392b")),
            new Definition("builtin.zener", "1.0", "Zener diode (DO-35)", "zener", twoPin("A", "K"),
                    List.of(numeric("zenerVoltage", "V", "5.1"), numeric("saturationCurrent", "A", "2.5n"),
                            numeric("emissionCoefficient", "", "1.75")),
                    axial("D_DO-35_P7.62mm", 7.62), new Body("axial", 4, 1.9, 1.9, "#d35400")),
            new Definition("builtin.led", "1.0", "LED (5 mm)", "led", twoPin("A", "K"),
                    List.of(new ParameterDefinition("color", "", "red", LED_COLORS),
                            numeric("forwardVoltage", "V", "2"), numeric("emissionCoefficient", "", "2")),
                    new Footprint("LED_D5.0mm", List.of(pad("1", -1.27, 0, 1.8, 0.9), pad("2", 1.27, 0, 1.8, 0.9)),
                            6, 6), new Body("cylinder", 5, 5, 8.6, "#e53935")),
            dip("builtin.opamp", "1.0", "Op-amp (single, DIP-8)", "opamp",
                    List.of("NULL1", "IN-", "IN+", "V-", "NULL2", "OUT", "V+", "NC"),
                    Set.of("IN-", "IN+", "V-", "OUT", "V+"),
                    List.of(numeric("openLoopGain", "", "100k"), numeric("outputResistance", "ohm", "75"))),
            new Definition("builtin.logic-input", "1.0", "Logic input (constant)", "logic-input",
                    List.of(new PinDefinition("1", "OUT", true)),
                    List.of(new ParameterDefinition("level", "", "low", List.of("low", "high")),
                            numeric("highVoltage", "V", "5")), VIRTUAL, NO_BODY),
            new Definition("builtin.logic-clock", "1.0", "Logic clock", "logic-clock",
                    List.of(new PinDefinition("1", "CLK", true)),
                    List.of(numeric("frequency", "Hz", "1k"), numeric("dutyCycle", "", "0.5"),
                            numeric("highVoltage", "V", "5")), VIRTUAL, NO_BODY),
            gate("and", "AND gate"),
            gate("or", "OR gate"),
            gate("nand", "NAND gate"),
            gate("nor", "NOR gate"),
            gate("xor", "XOR gate"),
            new Definition("builtin.logic-not", "1.0", "NOT gate (inverter)", "logic-not",
                    List.of(new PinDefinition("1", "A", true), new PinDefinition("2", "Y", true)),
                    gateParameters(), VIRTUAL, NO_BODY),
            dip14("builtin.74hc00", "74HC00 quad 2-input NAND", "logic-74hc00", quadPins()),
            dip14("builtin.74hc04", "74HC04 hex inverter", "logic-74hc04",
                    List.of("1A", "1Y", "2A", "2Y", "3A", "3Y", "GND", "4Y", "4A", "5Y", "5A", "6Y", "6A", "VCC")),
            dip14("builtin.74hc08", "74HC08 quad 2-input AND", "logic-74hc08", quadPins()),
            dip14("builtin.74hc32", "74HC32 quad 2-input OR", "logic-74hc32", quadPins()),
            dip14("builtin.74hc86", "74HC86 quad 2-input XOR", "logic-74hc86", quadPins()),
            dip14("builtin.74hc74", "74HC74 dual D flip-flop", "logic-74hc74",
                    List.of("1CLR", "1D", "1CLK", "1PRE", "1Q", "1QN", "GND", "2QN", "2Q", "2PRE", "2CLK", "2D",
                            "2CLR", "VCC")),
            flipFlop("dff", "D flip-flop", "D", "CLK"),
            flipFlop("jkff", "JK flip-flop", "J", "CLK", "K"),
            flipFlop("tff", "T flip-flop (toggle)", "T", "CLK"),
            flipFlop("srlatch", "SR latch", "S", "R"),
            dip14("builtin.74hc107", "74HC107 dual JK flip-flop (clear, negative edge)", "logic-74hc107",
                    List.of("1J", "1QN", "1Q", "1K", "2Q", "2QN", "GND", "2J", "2CLK", "2CLR", "2K", "1CLK", "1CLR",
                            "VCC")),
            dip14("builtin.74hc02", "74HC02 quad 2-input NOR", "logic-74hc02",
                    List.of("1Y", "1A", "1B", "2Y", "2A", "2B", "GND", "3A", "3B", "3Y", "4A", "4B", "4Y", "VCC")),
            dip14("builtin.74hc14", "74HC14 hex Schmitt-trigger inverter", "logic-74hc14",
                    List.of("1A", "1Y", "2A", "2Y", "3A", "3Y", "GND", "4Y", "4A", "5Y", "5A", "6Y", "6A", "VCC")),
            dip("builtin.timer-555", "1.0", "555 timer (DIP-8)", "timer-555",
                    List.of("GND", "TRIG", "OUT", "RESET", "CTRL", "THR", "DIS", "VCC"),
                    Set.of("GND", "TRIG", "OUT", "RESET", "THR", "VCC"), List.of()),
            new Definition("builtin.push-button", "1.0", "Push button (momentary, normally open)", "push-button",
                    twoPin("A", "B"), List.of(numeric("onResistance", "ohm", "10m")),
                    new Footprint("SW_PUSH_6mm", List.of(pad("1", -3.25, 0, 1.8, 1.0), pad("2", 3.25, 0, 1.8, 1.0)),
                            8, 8), new Body("box", 6, 6, 4.3, "#424242")),
            new Definition("builtin.buzzer", "1.0", "Buzzer (active)", "buzzer", twoPin("+", "-"),
                    List.of(numeric("resistance", "ohm", "100"), numeric("thresholdVoltage", "V", "2")),
                    new Footprint("Buzzer_12mm_P7.6mm",
                            List.of(pad("1", -3.8, 0, 2, 1.0), pad("2", 3.8, 0, 2, 1.0)), 12.5, 12.5),
                    new Body("cylinder", 12, 12, 9.5, "#212121")),
            new Definition("builtin.probe-voltage", "1.0", "Voltage probe", "probe-voltage",
                    List.of(new PinDefinition("1", "IN", true)), List.of(), VIRTUAL, NO_BODY),
            new Definition("builtin.probe-current", "1.0", "Current probe (ammeter)", "probe-current",
                    twoPin("IN", "OUT"), List.of(), VIRTUAL, NO_BODY),
            new Definition("builtin.probe-logic", "1.0", "Logic probe", "probe-logic",
                    List.of(new PinDefinition("1", "IN", true)), List.of(numeric("thresholdVoltage", "V", "2.5")),
                    VIRTUAL, NO_BODY),
            to220("builtin.regulator-7805", "78xx positive regulator (TO-220, 7805)", "regulator-78xx",
                    List.of("IN", "GND", "OUT"), List.of(numeric("outputVoltage", "V", "5"),
                            numeric("dropoutVoltage", "V", "2"))),
            to220("builtin.regulator-lm317", "LM317 adjustable regulator (TO-220)", "regulator-lm317",
                    List.of("ADJ", "OUT", "IN"), List.of(numeric("dropoutVoltage", "V", "1.5"))));

    public List<Definition> all() {
        return definitions;
    }

    public List<Definition> search(String query) {
        String normalized = query == null ? "" : query.toLowerCase(Locale.ROOT);
        return definitions.stream().filter(d -> d.name().toLowerCase(Locale.ROOT).contains(normalized)
                || d.id().contains(normalized) || d.kind().contains(normalized)).toList();
    }

    public Definition get(String id) {
        return find(id).orElseThrow(() -> new DesignException("DEFINITION_NOT_FOUND",
                "Unknown component definition: " + id));
    }

    public Optional<Definition> find(String id) {
        return definitions.stream().filter(d -> d.id().equals(id)).findFirst();
    }

    private static List<PinDefinition> twoPin(String first, String second) {
        return List.of(new PinDefinition("1", first, true), new PinDefinition("2", second, true));
    }

    private static List<PinDefinition> bjtPins() {
        return List.of(new PinDefinition("1", "E", true), new PinDefinition("2", "B", true),
                new PinDefinition("3", "C", true));
    }

    private static List<PinDefinition> mosPins() {
        return List.of(new PinDefinition("1", "S", true), new PinDefinition("2", "G", true),
                new PinDefinition("3", "D", true));
    }

    private static List<ParameterDefinition> bjtParameters() {
        return List.of(numeric("beta", "", "100"), numeric("saturationCurrent", "A", "10f"));
    }

    private static ParameterDefinition numeric(String name, String unit, String value) {
        return new ParameterDefinition(name, unit, value, List.of());
    }

    private static Pad pad(String number, double x, double y, double size, double drill) {
        return new Pad(number, x, y, size, size, drill);
    }

    private static Footprint axial(String name, double pitch) {
        return new Footprint(name, List.of(pad("1", -pitch / 2, 0, 1.6, 0.8), pad("2", pitch / 2, 0, 1.6, 0.8)),
                pitch + 2.4, 3.5);
    }

    private static List<ParameterDefinition> gateParameters() {
        return List.of(numeric("propagationDelay", "s", "10n"), numeric("highVoltage", "V", "5"));
    }

    /** Single schematic-only gate, implicitly powered at highVoltage. */
    private static Definition gate(String function, String name) {
        return new Definition("builtin.logic-" + function, "1.0", name, "logic-" + function,
                List.of(new PinDefinition("1", "A", true), new PinDefinition("2", "B", true),
                        new PinDefinition("3", "Y", true)), gateParameters(), VIRTUAL, NO_BODY);
    }

    /** Single schematic-only flip-flop or latch with outputs Q and QN after the inputs, implicitly powered. */
    private static Definition flipFlop(String function, String name, String... inputs) {
        List<PinDefinition> pins = new java.util.ArrayList<>();
        for (String input : inputs) {
            pins.add(new PinDefinition(String.valueOf(pins.size() + 1), input, true));
        }
        pins.add(new PinDefinition(String.valueOf(pins.size() + 1), "Q", true));
        pins.add(new PinDefinition(String.valueOf(pins.size() + 1), "QN", false));
        return new Definition("builtin.logic-" + function, "1.0", name, "logic-" + function, pins, gateParameters(),
                VIRTUAL, NO_BODY);
    }

    private static List<String> quadPins() {
        return List.of("1A", "1B", "1Y", "2A", "2B", "2Y", "GND", "3Y", "3A", "3B", "4Y", "4A", "4B", "VCC");
    }

    /**
     * 74-series DIP-14: pins 1-7 run down the left column and 8-14 up the right column (top view, Y up),
     * 2.54 mm pitch and 7.62 mm row spacing. Only the supply pins are required; unused gates may stay open.
     */
    private static Definition dip14(String id, String name, String kind, List<String> pinNames) {
        return dip(id, "1.0", name, kind, pinNames, Set.of("VCC", "GND"),
                List.of(numeric("propagationDelay", "s", "10n")));
    }

    /** DIP package with pins down the left column and back up the right column (top view, Y up). */
    private static Definition dip(String id, String version, String name, String kind, List<String> pinNames,
                                  Set<String> required, List<ParameterDefinition> parameters) {
        int count = pinNames.size();
        int half = count / 2;
        double top = (half - 1) * 127 / 100.0;
        List<PinDefinition> pins = new java.util.ArrayList<>();
        List<Pad> pads = new java.util.ArrayList<>();
        for (int i = 0; i < count; i++) {
            String number = String.valueOf(i + 1);
            String pinName = pinNames.get(i);
            pins.add(new PinDefinition(number, pinName, required.contains(pinName)));
            double x = i < half ? -3.81 : 3.81;
            double y = i < half ? top - i * 2.54 : -top + (i - half) * 2.54;
            pads.add(new Pad(number, x, y, 1.6, 1.6, 0.8));
        }
        double length = half * 2.54;
        return new Definition(id, version, name, kind, pins, parameters,
                new Footprint("DIP-" + count + "_W7.62mm", pads, 10.2, Math.round((length + 1.82) * 100) / 100.0),
                new Body("box", 6.35, Math.round((length + 1.22) * 100) / 100.0, 3.3, "#1c1c1c"));
    }

    /** Vertical TO-220 with three inline pads at 2.54 mm pitch. */
    private static Definition to220(String id, String name, String kind, List<String> pinNames,
                                    List<ParameterDefinition> parameters) {
        List<PinDefinition> pins = new java.util.ArrayList<>();
        List<Pad> pads = new java.util.ArrayList<>();
        for (int i = 0; i < pinNames.size(); i++) {
            String number = String.valueOf(i + 1);
            pins.add(new PinDefinition(number, pinNames.get(i), true));
            pads.add(new Pad(number, (i - 1) * 2.54, 0, 1.9, 1.9, 1.0));
        }
        return new Definition(id, "1.0", name, kind, pins, parameters,
                new Footprint("TO-220-3_Vertical", pads, 10.5, 5), new Body("box", 10, 4.5, 15, "#2b2b2b"));
    }

    private static Definition transistor(String id, String name, String kind, List<PinDefinition> pins,
                                         List<ParameterDefinition> parameters) {
        return new Definition(id, "2.0", name, kind, pins, parameters,
                new Footprint("TO-92_Inline", List.of(new Pad("1", -1.27, 0, 1.05, 1.5, 0.6),
                        new Pad("2", 0, 0, 1.05, 1.5, 0.6), new Pad("3", 1.27, 0, 1.05, 1.5, 0.6)), 5.5, 4.5),
                new Body("box", 4.8, 3.8, 4.8, "#222222"));
    }
}
