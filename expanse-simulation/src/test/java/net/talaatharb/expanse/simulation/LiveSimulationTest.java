package net.talaatharb.expanse.simulation;

import static org.assertj.core.api.Assertions.*;

import java.util.List;
import java.util.Map;
import net.talaatharb.expanse.domain.Design.Project;
import net.talaatharb.expanse.domain.DesignException;
import net.talaatharb.expanse.library.ComponentLibrary;
import net.talaatharb.expanse.schematic.SchematicEditor;
import net.talaatharb.expanse.simulation.CircuitSimulator.Options;
import org.junit.jupiter.api.Test;

class LiveSimulationTest {
    private final ComponentLibrary library = new ComponentLibrary();
    private final SchematicEditor editor = new SchematicEditor();
    private Project project = Project.create("live");

    @Test
    void steppingMatchesTheBatchTransient() {
        place("V1", "builtin.dc-source", Map.of("voltage", "5"));
        place("R1", "builtin.resistor", Map.of("resistance", "1k"));
        place("C1", "builtin.capacitor", Map.of("capacitance", "1u"));
        place("G1", "builtin.ground", Map.of());
        connect("VIN", "V1.+", "R1.1");
        connect("OUT", "R1.2", "C1.1");
        connect("GND", "C1.2", "V1.-", "G1.1");
        var batch = new CircuitSimulator().simulate(project, new Options("transient", 1e-3, 1e-6, true, List.of()));
        var live = new LiveSimulation(project, 1e-6, true);
        for (int i = 0; i < 10; i++) {
            live.advance(1e-4, 1000);
        }
        var state = live.state(0, 0);
        assertThat(state.timeS()).isCloseTo(1e-3, within(1e-9));
        assertThat(state.steps()).isEqualTo(1000);
        assertThat(state.nodeVoltages().get("OUT")).isCloseTo(batch.nodeVoltages().get("OUT"), within(1e-9));
        assertThat(state.traces()).contains("VIN", "OUT");
        assertThat(state.samples()).isNotEmpty();
    }

    @Test
    void pushButtonLightsTheLedAndProbesMeasureIt() {
        place("V1", "builtin.dc-source", Map.of("voltage", "5"));
        place("SW1", "builtin.push-button", Map.of());
        place("PI", "builtin.probe-current", Map.of());
        place("R1", "builtin.resistor", Map.of("resistance", "220"));
        place("D1", "builtin.led", Map.of());
        place("PV", "builtin.probe-voltage", Map.of());
        place("G1", "builtin.ground", Map.of());
        connect("VIN", "V1.+", "SW1.1");
        connect("SW", "SW1.2", "PI.IN");
        connect("M", "PI.OUT", "R1.1");
        connect("A", "R1.2", "D1.A", "PV.IN");
        connect("GND", "D1.K", "V1.-", "G1.1");
        var live = new LiveSimulation(project, 1e-5, false);
        live.advance(1e-4, 100);
        var off = live.state(0, 0);
        assertThat(off.parts().get("D1").active()).isFalse();
        assertThat(off.parts().get("SW1").text()).isEqualTo("released");
        assertThat(off.traces()).containsExactly("PI", "PV");

        live.setSwitch("SW1", true);
        live.advance(1e-4, 100);
        var on = live.state(off.lastEvent(), off.lastSample());
        assertThat(on.parts().get("D1").active()).isTrue();
        assertThat(on.parts().get("D1").level()).isBetween(0.3, 1.0);
        double current = on.parts().get("PI").level();
        assertThat(current).isCloseTo((5 - on.parts().get("PV").level()) / 220, within(1e-4));
        assertThat(current).isBetween(0.01, 0.02);
        assertThat(on.events()).extracting(LiveSimulation.Event::type).containsExactly("input", "on");
        assertThat(on.samples()).allSatisfy(s -> assertThat(s.seq()).isGreaterThan(off.lastSample()));

        live.setSwitch("SW1", false);
        live.advance(1e-4, 100);
        assertThat(live.state(0, 0).parts().get("D1").active()).isFalse();
    }

    @Test
    void logicInputsCanBeDrivenWhileRunning() {
        place("IN1", "builtin.logic-input", Map.of("level", "low"));
        place("U1", "builtin.logic-not", Map.of());
        place("P1", "builtin.probe-logic", Map.of());
        connect("A", "IN1.1", "U1.A");
        connect("Y", "U1.Y", "P1.IN");
        var live = new LiveSimulation(project, 1e-6, false);
        live.advance(5e-6, 10);
        assertThat(live.state(0, 0).parts().get("P1").text()).isEqualTo("H");
        live.toggle("IN1");
        live.advance(5e-6, 10);
        var state = live.state(0, 0);
        assertThat(state.parts().get("IN1").active()).isTrue();
        assertThat(state.parts().get("P1").text()).isEqualTo("L");
        assertThat(state.events()).extracting(LiveSimulation.Event::message).contains("IN1 set high", "P1 L");
        assertThatThrownBy(() -> live.toggle("U1")).isInstanceOf(DesignException.class);
        assertThatThrownBy(() -> live.setLevel("P1", true)).isInstanceOf(DesignException.class);
    }

    @Test
    void ledWithoutASeriesResistorRaisesAnAlertThatClearsWhenSwitchedOff() {
        place("V1", "builtin.dc-source", Map.of("voltage", "5"));
        place("S1", "builtin.switch-spst", Map.of("state", "closed"));
        place("R1", "builtin.resistor", Map.of("resistance", "10"));
        place("D1", "builtin.led", Map.of());
        place("G1", "builtin.ground", Map.of());
        connect("VIN", "V1.+", "S1.1");
        connect("S", "S1.2", "R1.1");
        connect("A", "R1.2", "D1.A");
        connect("GND", "D1.K", "V1.-", "G1.1");
        var live = new LiveSimulation(project, 1e-5, false);
        live.advance(1e-4, 100);
        var state = live.state(0, 0);
        assertThat(state.alerts()).extracting(LiveSimulation.Alert::code).contains("LED_OVERCURRENT");
        assertThat(state.events()).extracting(LiveSimulation.Event::type).contains("alert");
        live.toggle("S1");
        live.advance(1e-4, 100);
        state = live.state(state.lastEvent(), state.lastSample());
        assertThat(state.alerts()).isEmpty();
        assertThat(state.events()).extracting(LiveSimulation.Event::type).contains("alert-cleared");
    }

    @Test
    void timer555BlinksAndTheBuzzerFollowsItsOutput() {
        place("VP", "builtin.power-rail", Map.of("voltage", "5"));
        place("G1", "builtin.ground", Map.of());
        place("U1", "builtin.timer-555", Map.of());
        place("RA", "builtin.resistor", Map.of("resistance", "1k"));
        place("RB", "builtin.resistor", Map.of("resistance", "10k"));
        place("C1", "builtin.capacitor", Map.of("capacitance", "100n"));
        place("BZ1", "builtin.buzzer", Map.of());
        connect("VCC", "VP.1", "U1.VCC", "RA.1", "U1.RESET");
        connect("DIS", "RA.2", "U1.DIS", "RB.1");
        connect("CAP", "RB.2", "U1.THR", "U1.TRIG", "C1.1");
        connect("OUT", "U1.OUT", "BZ1.+");
        connect("GND", "G1.1", "U1.GND", "C1.2", "BZ1.-");
        var live = new LiveSimulation(project, 2e-6, true);
        live.sampleInterval(1e-5);
        for (int i = 0; i < 20; i++) {
            live.advance(5e-4, 1000);
        }
        var state = live.state(0, 0);
        long toggles = state.events().stream().filter(e -> e.reference().equals("BZ1")).count();
        // About 690 Hz for 10 ms: roughly 7 cycles, two buzzer events each.
        assertThat(toggles).isBetween(8L, 20L);
        assertThat(state.samples()).hasSizeBetween(900, 1100);
    }

    @Test
    void stepBudgetDropsTheBacklogAndReportsLag() {
        place("V1", "builtin.dc-source", Map.of("voltage", "1"));
        place("R1", "builtin.resistor", Map.of());
        place("G1", "builtin.ground", Map.of());
        connect("VIN", "V1.+", "R1.1");
        connect("GND", "R1.2", "V1.-", "G1.1");
        var live = new LiveSimulation(project, 1e-6, false);
        assertThat(live.advance(1, 10)).isEqualTo(10);
        assertThat(live.state(0, 0).lagging()).isTrue();
        assertThat(live.advance(2.5e-6, 10)).isEqualTo(2);
        assertThat(live.advance(0.5e-6, 10)).isEqualTo(1);
        assertThat(live.state(0, 0).lagging()).isFalse();
        assertThat(live.state(0, 0).steps()).isEqualTo(13);
        assertThatThrownBy(() -> new LiveSimulation(project, 0, false)).isInstanceOf(DesignException.class);
    }

    private void place(String reference, String definition, Map<String, String> properties) {
        project = editor.place(project, project.sheets().getFirst().id(), library.get(definition), reference,
                project.components().size() * 20.0, 0, 0, properties);
    }

    private void connect(String name, String... pins) {
        project = editor.connect(project, name, java.util.Arrays.stream(pins).map(pin -> {
            int dot = pin.lastIndexOf('.');
            return project.component(pin.substring(0, dot)).pin(pin.substring(dot + 1)).id();
        }).toList());
    }
}
