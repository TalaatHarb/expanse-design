package net.talaatharb.expanse.application;

import static org.assertj.core.api.Assertions.*;

import java.util.List;
import java.util.Map;
import net.talaatharb.expanse.domain.DesignException;
import net.talaatharb.expanse.dto.ApiModels.*;
import net.talaatharb.expanse.library.ComponentLibrary;
import net.talaatharb.expanse.schematic.SchematicEditor;
import net.talaatharb.expanse.validation.DesignValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SampleProjectsTest {
    private final ProjectWorkflowTest.MemoryRepository repository = new ProjectWorkflowTest.MemoryRepository();
    private final ProjectService service = new ProjectService(repository, new ProjectJson(), new ComponentLibrary(),
            new SchematicEditor(), new DesignValidator());

    @ParameterizedTest
    @ValueSource(strings = {"basic-rlc", "bjt-led-switch", "opamp-amplifier", "logic-half-adder", "timer-555-blinker",
            "live-interactive", "light-alarm"})
    void everySampleIsAValidRoutedBoardWithSilkscreen(String id) {
        Snapshot sample = service.createFromSample(id);

        assertThat(sample.revision()).isZero();
        assertThat(service.validate(sample.id()).diagnostics()).noneMatch(d -> d.severity().equals("ERROR"));
        var analysis = service.analyzeBoard(sample.id());
        assertThat(analysis.findings()).as("board findings of %s", id)
                .noneMatch(d -> d.severity().equals("ERROR"));
        assertThat(analysis.airwires()).as("unrouted connections of %s", id).isEmpty();
        assertThat(sample.board().texts()).extracting(TextView::layer).containsExactly("top", "bottom");
        assertThat(sample.board().zones()).singleElement().satisfies(z -> assertThat(z.fill()).isNotEmpty());
        assertThat(service.fabrication(sample.id()).files()).extracting(FabricationFileView::name)
                .anyMatch(n -> n.endsWith("-B_SilkS.gbr"));
    }

    @Test
    void analogSamplesSimulateToTheirDocumentedOperatingPoints() {
        var opamp = op(service.createFromSample("opamp-amplifier"));
        assertThat(opamp.get("VOUT")).isCloseTo(5.5, within(0.05));

        var bjt = op(service.createFromSample("bjt-led-switch"));
        assertThat(bjt.get("COLLECTOR")).as("saturated transistor").isLessThan(0.4);
        assertThat(bjt.get("LED_A") - bjt.get("COLLECTOR")).as("LED forward voltage").isGreaterThan(1.5);

        var alarm = op(service.createFromSample("light-alarm"));
        assertThat(alarm.get("SENSE")).isLessThan(alarm.get("REF"));
        assertThat(alarm.get("ALARM")).as("comparator output high").isGreaterThan(7);
        assertThat(alarm.get("LED_K")).as("alarm LED on").isLessThan(0.4);

        var rlc = op(service.createFromSample("basic-rlc"));
        assertThat(rlc.get("OUT")).as("capacitor charged at DC").isCloseTo(10, within(0.01));
    }

    @Test
    void logicSampleAddsTheSwitchInputs() {
        Snapshot adder = service.createFromSample("logic-half-adder");
        var report = service.simulate(adder.id(), new SimulationRequest("logic", 1e-6, null, null, null));
        assertThat(report.logicLevels()).containsEntry("A", "1").containsEntry("B", "0")
                .containsEntry("SUM", "1").containsEntry("CARRY", "0");
    }

    @Test
    void timerSampleBlinksAndTheJkFlipFlopHalvesTheRate() {
        Snapshot blinker = service.createFromSample("timer-555-blinker");
        var report = service.simulate(blinker.id(), new SimulationRequest("transient", 60e-3, 10e-6, true,
                List.of()));
        int outEdges = risingEdges(report.time(), report.voltageSeries().get("OUT"));
        int halfEdges = risingEdges(report.time(), report.voltageSeries().get("HALF"));
        // f = 1.44 / ((1k + 2 * 10k) * 1u) = 69 Hz: four periods in 60 ms (the first one is longer).
        assertThat(outEdges).isBetween(4, 5);
        assertThat(halfEdges).isBetween(outEdges / 2 - 1, outEdges / 2 + 1).isPositive();
        assertThat(report.voltageSeries().get("CAP").subList(report.time().size() / 2, report.time().size()))
                .allSatisfy(v -> assertThat(v).isBetween(1.5, 3.5));
    }

    private static int risingEdges(List<Double> time, List<Double> series) {
        int edges = 0;
        for (int i = 1; i < time.size(); i++) {
            if (series.get(i - 1) < 2.5 && series.get(i) >= 2.5) {
                edges++;
            }
        }
        return edges;
    }

    @Test
    void seedingOnlyHappensOnAnEmptyStoreAndUnknownSamplesFail() {
        assertThat(service.seedSamples()).isEqualTo(7);
        assertThat(service.list(0, 100)).extracting(Summary::name).containsExactlyInAnyOrderElementsOf(
                service.samples().stream().map(SampleView::name).toList());
        assertThat(service.seedSamples()).isZero();
        assertThatThrownBy(() -> service.createFromSample("nope")).isInstanceOf(DesignException.class)
                .hasMessageContaining("basic-rlc");
    }

    private Map<String, Double> op(Snapshot snapshot) {
        return service.simulate(snapshot.id(), new SimulationRequest("op", null, null, null, List.of()))
                .nodeVoltages();
    }
}
