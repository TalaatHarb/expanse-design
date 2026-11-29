package net.talaatharb.expanse.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.talaatharb.expanse.domain.DesignException;
import net.talaatharb.expanse.dto.ApiModels.AddBoardTextOp;
import net.talaatharb.expanse.dto.ApiModels.AddZoneOp;
import net.talaatharb.expanse.dto.ApiModels.AutorouteOp;
import net.talaatharb.expanse.dto.ApiModels.DrawWireOp;
import net.talaatharb.expanse.dto.ApiModels.Operation;
import net.talaatharb.expanse.dto.ApiModels.PlaceFootprintOp;
import net.talaatharb.expanse.dto.ApiModels.PlaceOp;
import net.talaatharb.expanse.dto.ApiModels.PointView;
import net.talaatharb.expanse.dto.ApiModels.SampleView;
import net.talaatharb.expanse.dto.ApiModels.SetBoardOp;

/**
 * Built-in example projects. Each sample is a list of ordinary change-set operations (place, draw_wire, board
 * placement, autoroute, ground pour and silkscreen), so it exercises exactly the same paths as a user or an AI agent.
 */
public final class SampleProjects {
    private static final double G = 2.54;

    /** A sample: its catalogue entry and the operations that build it on an empty project. */
    public record Sample(SampleView view, List<Operation> operations) {
    }

    private static final Map<String, Sample> SAMPLES = build();

    private SampleProjects() {
    }

    public static List<SampleView> list() {
        return SAMPLES.values().stream().map(Sample::view).toList();
    }

    public static Sample get(String id) {
        Sample sample = SAMPLES.get(id);
        if (sample == null) {
            throw new DesignException("SAMPLE_NOT_FOUND", "Unknown sample: " + id + "; available: "
                    + String.join(", ", SAMPLES.keySet()));
        }
        return sample;
    }

    private static Map<String, Sample> build() {
        Map<String, Sample> samples = new LinkedHashMap<>();
        for (Sample s : List.of(rlc(), bjt(), opamp(), logic(), timer(), interactive(), complex())) {
            samples.put(s.view().id(), s);
        }
        return samples;
    }

    /** Series RLC driven by a switched 10 V source: try a transient run to see the ringing on OUT. */
    private static Sample rlc() {
        Ops o = new Ops();
        o.place("builtin.dc-source", "V1", 4, 12, 0, "voltage", "10");
        o.place("builtin.switch-spst", "S1", 12, 6, 0, "state", "closed");
        o.place("builtin.resistor", "R1", 22, 6, 0, "resistance", "10");
        o.place("builtin.inductor", "L1", 32, 6, 0, "inductance", "1m");
        o.place("builtin.capacitor", "C1", 40, 12, 90, "capacitance", "10u");
        o.place("builtin.ground", "GND1", 22, 20, 0);
        o.wire("V1.1", "S1.1", "VIN");
        o.wire("S1.2", "R1.1", "SW");
        o.wire("R1.2", "L1.1", "N1");
        o.wire("L1.2", "C1.1", "OUT");
        o.wire("C1.2", "GND1.1", "GND");
        o.wire("V1.2", "GND1.1", null);
        o.board(60, 40);
        o.foot("V1", 9, 20, 90);
        o.foot("S1", 21, 31, 0);
        o.foot("R1", 37, 31, 0);
        o.foot("L1", 37, 19, 0);
        o.foot("C1", 52, 19, 0);
        o.finish("BASIC RLC", 60, 40);
        return o.sample("basic-rlc", "Basic RLC",
                "Series RLC circuit switched onto a 10 V source; run a transient analysis to see the damped "
                        + "ringing on OUT (f0 about 1.6 kHz).");
    }

    /** NPN low-side switch driving an LED; open S1 to switch the LED off. */
    private static Sample bjt() {
        Ops o = new Ops();
        o.place("builtin.dc-source", "V1", 4, 14, 0, "voltage", "5");
        o.place("builtin.switch-spst", "S1", 12, 4, 0, "state", "closed");
        o.place("builtin.resistor", "R1", 18, 14, 0, "resistance", "10k");
        o.place("builtin.resistor", "R3", 24, 20, 90, "resistance", "100k");
        o.place("builtin.npn", "Q1", 30, 14, 0, "beta", "100");
        o.place("builtin.resistor", "R2", 31, 0, 90, "resistance", "330");
        o.place("builtin.led", "D1", 31, 6, 90, "color", "green");
        o.place("builtin.ground", "GND1", 18, 26, 0);
        o.wire("V1.1", "S1.1", "VCC");
        o.wire("S1.2", "R1.1", "SW");
        o.wire("R1.2", "Q1.2", "BASE");
        o.wire("R3.1", "Q1.2", null);
        o.wire("S1.1", "R2.1", null);
        o.wire("R2.2", "D1.1", "LED_A");
        o.wire("D1.2", "Q1.3", "COLLECTOR");
        o.wire("Q1.1", "GND1.1", "GND");
        o.wire("R3.2", "GND1.1", null);
        o.wire("V1.2", "GND1.1", null);
        o.board(60, 45);
        o.foot("V1", 9, 22, 90);
        o.foot("S1", 21, 35, 0);
        o.foot("R1", 37, 35, 0);
        o.foot("R3", 24, 10, 0);
        o.foot("R2", 37, 24, 0);
        o.foot("Q1", 52, 14, 0);
        o.foot("D1", 52, 35, 0);
        o.finish("BJT LED SWITCH", 60, 45);
        return o.sample("bjt-led-switch", "BJT LED switch",
                "An NPN transistor switches a green LED from a 5 V supply; S1 drives the base through 10 kOhm. "
                        + "Run an operating point and open S1 to turn the LED off.");
    }

    /** Non-inverting amplifier with a gain of 11: 0.5 V in, 5.5 V out. */
    private static Sample opamp() {
        Ops o = new Ops();
        o.place("builtin.dc-source", "V1", 4, 6, 0, "voltage", "12");
        o.place("builtin.dc-source", "V2", 12, 14, 0, "voltage", "500m");
        o.place("builtin.opamp", "U1", 24, 10, 0);
        o.place("builtin.resistor", "R2", 18, 20, 90, "resistance", "1k");
        o.place("builtin.resistor", "R1", 24, 2, 0, "resistance", "10k");
        o.place("builtin.resistor", "RL", 32, 16, 90, "resistance", "10k");
        o.place("builtin.ground", "GND1", 24, 28, 0);
        o.wire("V1.1", "U1.7", "VSUPPLY");
        o.wire("V2.1", "U1.3", "VIN");
        o.wire("U1.2", "R2.1", "FB");
        o.wire("R1.1", "U1.2", null);
        o.wire("U1.6", "R1.2", "VOUT");
        o.wire("RL.1", "U1.6", null);
        o.wire("U1.4", "GND1.1", "GND");
        o.wire("R2.2", "GND1.1", null);
        o.wire("RL.2", "GND1.1", null);
        o.wire("V1.2", "GND1.1", null);
        o.wire("V2.2", "GND1.1", null);
        o.board(65, 45);
        o.foot("V1", 9, 32, 90);
        o.foot("V2", 9, 13, 90);
        o.foot("U1", 31, 22, 0);
        o.foot("R1", 52, 35, 0);
        o.foot("R2", 52, 22, 0);
        o.foot("RL", 52, 9, 0);
        o.finish("OPAMP X11", 65, 45);
        return o.sample("opamp-amplifier", "Op-amp amplifier",
                "Single-supply non-inverting amplifier: R1/R2 set a gain of 1 + 10k/1k = 11, so the 0.5 V input "
                        + "gives 5.5 V on VOUT.");
    }

    /** Half adder from a 74HC86 (sum) and a 74HC08 (carry) with switch inputs and LED outputs. */
    private static Sample logic() {
        Ops o = new Ops();
        o.place("builtin.dc-source", "V1", 2, 14, 0, "voltage", "5");
        o.place("builtin.switch-spst", "S1", 10, 4, 0, "state", "closed");
        o.place("builtin.switch-spst", "S2", 10, 24, 0, "state", "open");
        o.place("builtin.resistor", "R3", 16, 10, 90, "resistance", "10k");
        o.place("builtin.resistor", "R4", 16, 30, 90, "resistance", "10k");
        o.place("builtin.74hc86", "U1", 28, 6, 0);
        o.place("builtin.74hc08", "U2", 28, 24, 0);
        o.place("builtin.resistor", "R1", 38, 2, 0, "resistance", "330");
        o.place("builtin.resistor", "R2", 38, 20, 0, "resistance", "330");
        o.place("builtin.led", "D1", 46, 6, 90, "color", "green");
        o.place("builtin.led", "D2", 46, 24, 90, "color", "red");
        o.place("builtin.ground", "GND1", 28, 38, 0);
        o.wire("V1.1", "S1.1", "VCC");
        o.wire("S1.1", "S2.1", null);
        o.wire("S1.1", "U1.14", null);
        o.wire("S2.1", "U2.14", null);
        o.wire("S1.2", "R3.1", "A");
        o.wire("R3.1", "U1.1", null);
        o.wire("U1.1", "U2.1", null);
        o.wire("S2.2", "R4.1", "B");
        o.wire("R4.1", "U1.2", null);
        o.wire("U1.2", "U2.2", null);
        o.wire("U1.3", "R1.1", "SUM");
        o.wire("R1.2", "D1.1", "SUM_LED");
        o.wire("U2.3", "R2.1", "CARRY");
        o.wire("R2.2", "D2.1", "CARRY_LED");
        o.wire("V1.2", "GND1.1", "GND");
        o.wire("R3.2", "GND1.1", null);
        o.wire("R4.2", "GND1.1", null);
        o.wire("U1.7", "GND1.1", null);
        o.wire("U2.7", "GND1.1", null);
        o.wire("D1.2", "GND1.1", null);
        o.wire("D2.2", "GND1.1", null);
        o.board(85, 60);
        o.foot("V1", 9, 30, 90);
        o.foot("S1", 24, 48, 0);
        o.foot("R3", 24, 38, 0);
        o.foot("R4", 24, 24, 0);
        o.foot("S2", 24, 13, 0);
        o.foot("U1", 45, 41, 0);
        o.foot("U2", 45, 18, 0);
        o.foot("R1", 64, 45, 0);
        o.foot("R2", 64, 18, 0);
        o.foot("D1", 78, 45, 0);
        o.foot("D2", 78, 18, 0);
        o.finish("HALF ADDER", 85, 60);
        return o.sample("logic-half-adder", "Logic half adder",
                "A 74HC86 XOR gives SUM and a 74HC08 AND gives CARRY of the switch inputs A and B, shown on LEDs. "
                        + "Run the logic analysis and toggle S1/S2.");
    }

    /**
     * 555 astable (RA 1k, RB 10k, C 1u, about 69 Hz) blinking an LED, with a 74HC107 JK flip-flop (J = K = 1)
     * toggling on each falling edge of the 555 output to blink a second LED at half the rate.
     */
    private static Sample timer() {
        Ops o = new Ops();
        o.place("builtin.dc-source", "V1", 2, 14, 0, "voltage", "5");
        o.place("builtin.resistor", "RA", 12, 4, 90, "resistance", "1k");
        o.place("builtin.resistor", "RB", 12, 12, 90, "resistance", "10k");
        o.place("builtin.capacitor", "C1", 12, 20, 90, "capacitance", "1u");
        o.place("builtin.timer-555", "U1", 22, 12, 0);
        o.place("builtin.capacitor", "C2", 28, 22, 90, "capacitance", "10n");
        o.place("builtin.74hc107", "U2", 40, 12, 0);
        o.place("builtin.resistor", "R1", 30, 2, 0, "resistance", "330");
        o.place("builtin.led", "D1", 36, 4, 90, "color", "red");
        o.place("builtin.resistor", "R2", 50, 8, 0, "resistance", "330");
        o.place("builtin.led", "D2", 56, 12, 90, "color", "green");
        o.place("builtin.ground", "GND1", 28, 30, 0);
        o.wire("V1.1", "RA.1", "VCC");
        o.wire("RA.1", "U1.8", null);
        o.wire("U1.8", "U1.4", null);
        o.wire("U1.8", "U2.14", null);
        o.wire("U2.14", "U2.1", null);
        o.wire("U2.1", "U2.4", null);
        o.wire("U2.4", "U2.13", null);
        o.wire("RA.2", "RB.1", "DIS");
        o.wire("RB.1", "U1.7", null);
        o.wire("RB.2", "C1.1", "CAP");
        o.wire("C1.1", "U1.6", null);
        o.wire("U1.6", "U1.2", null);
        o.wire("U1.5", "C2.1", "CTRL");
        o.wire("U1.3", "R1.1", "OUT");
        o.wire("R1.1", "U2.12", null);
        o.wire("R1.2", "D1.1", "OUT_LED");
        o.wire("U2.3", "R2.1", "HALF");
        o.wire("R2.2", "D2.1", "HALF_LED");
        o.wire("V1.2", "GND1.1", "GND");
        o.wire("C1.2", "GND1.1", null);
        o.wire("C2.2", "GND1.1", null);
        o.wire("U1.1", "GND1.1", null);
        o.wire("U2.7", "GND1.1", null);
        o.wire("D1.2", "GND1.1", null);
        o.wire("D2.2", "GND1.1", null);
        for (String pin : List.of("U2.8", "U2.9", "U2.10", "U2.11")) {
            o.wire(pin, "GND1.1", null);
        }
        o.board(95, 65);
        o.foot("V1", 9, 32, 90);
        o.foot("RA", 26, 54, 0);
        o.foot("RB", 26, 42, 0);
        o.foot("C1", 26, 30, 0);
        o.foot("C2", 26, 18, 0);
        o.foot("U1", 46, 44, 0);
        o.foot("U2", 48, 18, 0);
        o.foot("R1", 70, 54, 0);
        o.foot("D1", 86, 54, 0);
        o.foot("R2", 70, 40, 0);
        o.foot("D2", 86, 40, 0);
        o.finish("555 BLINKER", 95, 65);
        return o.sample("timer-555-blinker", "555 blinker with JK divider",
                "A 555 astable (RA 1k, RB 10k, C1 1u, about 69 Hz) blinks the red LED; a 74HC107 JK flip-flop with "
                        + "J = K = 1 toggles on each falling edge of OUT and blinks the green LED at half the rate. "
                        + "Run a 60 ms transient analysis and plot OUT, CAP and HALF.");
    }

    /**
     * Dark detector: a comparator watches a light-sensor divider against a reference divider and drives an alarm
     * LED through an NPN transistor.
     */
    private static Sample complex() {
        Ops o = new Ops();
        o.place("builtin.dc-source", "V1", 2, 16, 0, "voltage", "9");
        o.place("builtin.switch-spst", "S1", 8, 4, 0, "state", "closed");
        o.place("builtin.capacitor", "C1", 14, 16, 90, "capacitance", "100n");
        o.place("builtin.resistor", "R1", 20, 10, 90, "resistance", "10k");
        o.place("builtin.resistor", "R2", 20, 22, 90, "resistance", "4.7k");
        o.place("builtin.resistor", "R3", 26, 10, 90, "resistance", "10k");
        o.place("builtin.resistor", "R4", 26, 22, 90, "resistance", "10k");
        o.place("builtin.opamp", "U1", 34, 16, 0);
        o.place("builtin.resistor", "R5", 42, 16, 0, "resistance", "10k");
        o.place("builtin.npn", "Q1", 50, 16, 0, "beta", "100");
        o.place("builtin.resistor", "R6", 51, 2, 90, "resistance", "470");
        o.place("builtin.led", "D1", 51, 8, 90, "color", "yellow");
        o.place("builtin.ground", "GND1", 26, 32, 0);
        o.wire("V1.1", "S1.1", "VBAT");
        o.wire("S1.2", "C1.1", "VCC");
        o.wire("C1.1", "R1.1", null);
        o.wire("R1.1", "R3.1", null);
        o.wire("R3.1", "U1.7", null);
        o.wire("U1.7", "R6.1", null);
        o.wire("R1.2", "R2.1", "SENSE");
        o.wire("R2.1", "U1.2", null);
        o.wire("R3.2", "R4.1", "REF");
        o.wire("R4.1", "U1.3", null);
        o.wire("U1.6", "R5.1", "ALARM");
        o.wire("R5.2", "Q1.2", "BASE");
        o.wire("R6.2", "D1.1", "LED_A");
        o.wire("D1.2", "Q1.3", "LED_K");
        o.wire("V1.2", "GND1.1", "GND");
        o.wire("C1.2", "GND1.1", null);
        o.wire("R2.2", "GND1.1", null);
        o.wire("R4.2", "GND1.1", null);
        o.wire("U1.4", "GND1.1", null);
        o.wire("Q1.1", "GND1.1", null);
        o.board(90, 60);
        o.foot("V1", 9, 30, 90);
        o.foot("S1", 24, 50, 0);
        o.foot("C1", 24, 38, 0);
        o.foot("R1", 24, 26, 0);
        o.foot("R2", 24, 14, 0);
        o.foot("R3", 43, 50, 0);
        o.foot("R4", 43, 38, 0);
        o.foot("U1", 46, 20, 0);
        o.foot("R5", 66, 38, 0);
        o.foot("Q1", 80, 26, 0);
        o.foot("R6", 66, 50, 0);
        o.foot("D1", 82, 50, 0);
        o.finish("DARK ALARM", 90, 60);
        return o.sample("light-alarm", "Dark detector alarm (complex)",
                "A 9 V comparator circuit: when the sensor divider (R1/R2, R2 standing in for a light-dependent "
                        + "resistor) falls below the reference (R3/R4), the op-amp output turns Q1 on and lights the "
                        + "alarm LED. Includes decoupling, a ground pour, autorouted copper and silkscreen.");
    }

    /** Push button, toggle switch, buzzer and probes for the live simulation (Simulate > Run live). */
    private static Sample interactive() {
        Ops o = new Ops();
        o.place("builtin.dc-source", "V1", 2, 14, 0, "voltage", "5");
        o.place("builtin.push-button", "B1", 10, 4, 0);
        o.place("builtin.probe-current", "PI", 18, 4, 0);
        o.place("builtin.resistor", "R1", 26, 4, 0, "resistance", "220");
        o.place("builtin.led", "D1", 34, 10, 90, "color", "red");
        o.place("builtin.probe-voltage", "PV", 40, 6, 0);
        o.place("builtin.switch-spst", "S1", 10, 24, 0, "state", "open");
        o.place("builtin.buzzer", "BZ1", 26, 28, 90);
        o.place("builtin.probe-logic", "PL", 32, 22, 0);
        o.place("builtin.ground", "GND1", 18, 36, 0);
        o.wire("V1.1", "B1.1", "VCC");
        o.wire("B1.2", "PI.1", "BTN");
        o.wire("PI.2", "R1.1", "SENSE");
        o.wire("R1.2", "D1.1", "LED_A");
        o.wire("PV.1", "D1.1", null);
        o.wire("D1.2", "GND1.1", "GND");
        o.wire("B1.1", "S1.1", null);
        o.wire("S1.2", "BZ1.1", "BUZZ");
        o.wire("PL.1", "BZ1.1", null);
        o.wire("BZ1.2", "GND1.1", null);
        o.wire("V1.2", "GND1.1", null);
        o.board(60, 45);
        o.foot("V1", 9, 22, 90);
        o.foot("B1", 22, 34, 0);
        o.foot("R1", 38, 34, 0);
        o.foot("D1", 52, 34, 0);
        o.foot("S1", 22, 12, 0);
        o.foot("BZ1", 44, 15, 0);
        o.finish("LIVE DEMO", 60, 45);
        return o.sample("live-interactive", "Interactive live demo",
                "Start Simulate > Run live, then hold the push button B1 to light the LED (the current probe PI "
                        + "and voltage probe PV show the LED current and voltage) and flip S1 to sound the buzzer "
                        + "(the logic probe PL follows it).");
    }

    /** Collects operations with schematic coordinates in 2.54 mm grid units. */
    private static final class Ops {
        private final List<Operation> operations = new ArrayList<>();

        void place(String definition, String reference, double gx, double gy, int rotation, String... properties) {
            Map<String, String> values = new LinkedHashMap<>();
            for (int i = 0; i + 1 < properties.length; i += 2) {
                values.put(properties[i], properties[i + 1]);
            }
            operations.add(new PlaceOp(definition, reference, gx * G, gy * G, rotation,
                    values.isEmpty() ? null : values, null));
        }

        void wire(String from, String to, String name) {
            operations.add(new DrawWireOp(from, to, null, null, name));
        }

        void board(double widthMm, double heightMm) {
            operations.add(new SetBoardOp(widthMm, heightMm, null, null));
        }

        void foot(String reference, double xMm, double yMm, int rotation) {
            operations.add(new PlaceFootprintOp(reference, xMm, yMm, rotation));
        }

        /** Autoroutes, pours a bottom ground plane and adds the title on the top silkscreen. */
        void finish(String title, double widthMm, double heightMm) {
            operations.add(new AutorouteOp(null, null, null, null));
            operations.add(new AddZoneOp("GND", "bottom", List.of(new PointView(1, 1),
                    new PointView(widthMm - 1, 1), new PointView(widthMm - 1, heightMm - 1),
                    new PointView(1, heightMm - 1)), null));
            operations.add(new AddBoardTextOp(title, "top", widthMm / 2, heightMm - 3, 2.0, 0));
            operations.add(new AddBoardTextOp("EXPANSE DESIGN", "bottom", widthMm / 2, 3, 1.5, 0));
        }

        Sample sample(String id, String name, String description) {
            return new Sample(new SampleView(id, name, description), List.copyOf(operations));
        }
    }
}
