package net.talaatharb.expanse.application;

import static org.assertj.core.api.Assertions.*;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.talaatharb.expanse.domain.DesignException;
import net.talaatharb.expanse.dto.ApiModels.*;
import net.talaatharb.expanse.library.ComponentLibrary;
import net.talaatharb.expanse.schematic.SchematicEditor;
import net.talaatharb.expanse.validation.DesignValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class LiveSimulationServiceTest {
    private final ProjectWorkflowTest.MemoryRepository repository = new ProjectWorkflowTest.MemoryRepository();
    private final ProjectService service = new ProjectService(repository, new ProjectJson(), new ComponentLibrary(),
            new SchematicEditor(), new DesignValidator());
    private final AtomicLong clock = new AtomicLong();
    private final LiveSimulationService live = new LiveSimulationService(repository, 0, clock::get);

    @AfterEach
    void close() {
        live.close();
    }

    @Test
    void theLoopAdvancesWithWallTimeAndSwitchesDriveTheHalfAdderLeds() {
        Snapshot adder = service.createFromSample("logic-half-adder");
        LiveFrame first = live.start(adder.id(), new LiveStart(1e-5, 1e-3, null, null));
        assertThat(first.status()).isEqualTo("running");
        assertThat(first.revision()).isEqualTo(adder.revision());
        assertThat(first.parts().get("D1").active()).as("SUM lit").isTrue();
        assertThat(first.parts().get("D2").active()).as("CARRY dark").isFalse();
        assertThat(first.events()).extracting(LiveEventView::type).containsExactly("started");

        live.input(first.sessionId(), new LiveInput("S2", "toggle"));
        tick(100);
        LiveFrame next = live.frame(first.sessionId(), first.lastEvent(), first.lastSample());
        assertThat(next.simTimeS()).isCloseTo(1e-4, within(1e-9));
        assertThat(next.parts().get("S2").text()).isEqualTo("closed");
        assertThat(next.parts().get("D1").active()).isFalse();
        assertThat(next.parts().get("D2").active()).isTrue();
        assertThat(next.events()).extracting(LiveEventView::message).contains("S2 closed", "D2 " + next.parts()
                .get("D2").text());
        assertThat(next.traces()).isNotEmpty();
        assertThat(next.samples()).isNotEmpty().allSatisfy(s ->
                assertThat(s.values()).hasSameSizeAs(next.traces()));
        assertThat(live.frame(first.sessionId(), next.lastEvent(), next.lastSample()).events()).isEmpty();
    }

    @Test
    void interactiveSampleLightsTheLedWhileTheButtonIsHeldAndSoundsTheBuzzer() {
        Snapshot demo = service.createFromSample("live-interactive");
        LiveFrame frame = live.start(demo.id(), new LiveStart(null, null, null, null));
        assertThat(frame.traces()).containsExactly("PI", "PV", "PL");
        assertThat(frame.parts().get("D1").active()).isFalse();
        assertThat(frame.parts().get("BZ1").active()).isFalse();

        live.input(frame.sessionId(), new LiveInput("B1", "press"));
        live.input(frame.sessionId(), new LiveInput("S1", "toggle"));
        tick(100);
        LiveFrame pressed = live.frame(frame.sessionId(), frame.lastEvent(), frame.lastSample());
        assertThat(pressed.parts().get("D1").active()).isTrue();
        assertThat(pressed.parts().get("PI").level()).isBetween(0.01, 0.02);
        assertThat(pressed.parts().get("BZ1").text()).isEqualTo("sounding");
        assertThat(pressed.parts().get("PL").text()).isEqualTo("H");
        assertThat(pressed.alerts()).isEmpty();

        live.input(frame.sessionId(), new LiveInput("B1", "release"));
        tick(100);
        assertThat(live.frame(frame.sessionId(), 0, 0).parts().get("D1").active()).isFalse();
    }

    @Test
    void pauseStepSpeedAndStaleSessions() {
        Snapshot adder = service.createFromSample("logic-half-adder");
        LiveFrame frame = live.start(adder.id(), new LiveStart(1e-5, null, null, true));
        assertThat(frame.status()).isEqualTo("paused");
        tick(100);
        assertThat(live.frame(frame.sessionId(), 0, 0).simTimeS()).isZero();
        LiveFrame stepped = live.control(frame.sessionId(), new LiveControl("step", null, 5e-5));
        assertThat(stepped.simTimeS()).isCloseTo(5e-5, within(1e-12));
        assertThat(live.control(frame.sessionId(), new LiveControl("speed", 0.1, null)).timeScale()).isEqualTo(0.1);
        live.control(frame.sessionId(), new LiveControl("resume", null, null));
        tick(50);
        assertThat(live.frame(frame.sessionId(), 0, 0).simTimeS()).isCloseTo(5e-5 + 5e-3, within(1e-8));

        service.place(adder.id(), new PlaceComponent(adder.revision(), adder.sheets().getFirst().id(),
                "builtin.resistor", "R9", 60, 60));
        LiveFrame stale = live.frame(frame.sessionId(), 0, 0);
        assertThat(stale.status()).isEqualTo("stale");
        assertThat(stale.message()).contains("restart");
        assertThatThrownBy(() -> live.control(frame.sessionId(), new LiveControl("step", null, null)))
                .isInstanceOfSatisfying(DesignException.class, e -> assertThat(e.code()).isEqualTo("LIVE_STALE"));
    }

    @Test
    void sessionsExpireWithoutPollingAndRequestsAreValidated() {
        Snapshot adder = service.createFromSample("logic-half-adder");
        LiveFrame frame = live.start(adder.id(), new LiveStart(null, null, null, null));
        assertThat(frame.timeStepS()).isEqualTo(LiveSimulationService.DEFAULT_TIME_STEP_S);
        assertThat(live.sessions()).singleElement().satisfies(s -> assertThat(s.projectId()).isEqualTo(adder.id()));
        assertThatThrownBy(() -> live.input(frame.sessionId(), new LiveInput("S1", "explode")))
                .isInstanceOfSatisfying(DesignException.class, e -> assertThat(e.code())
                        .isEqualTo("LIVE_INVALID_REQUEST"));
        assertThatThrownBy(() -> live.input(frame.sessionId(), new LiveInput("U1", "toggle")))
                .isInstanceOf(DesignException.class);
        assertThatThrownBy(() -> live.start(adder.id(), new LiveStart(null, 100.0, null, null)))
                .isInstanceOf(DesignException.class);

        clock.addAndGet(TimeUnit.SECONDS.toNanos(61));
        live.tick();
        assertThat(live.sessions()).isEmpty();
        assertThatThrownBy(() -> live.frame(frame.sessionId(), 0, 0))
                .isInstanceOfSatisfying(DesignException.class, e -> assertThat(e.code())
                        .isEqualTo("LIVE_SESSION_NOT_FOUND"));
        assertThatThrownBy(() -> live.stop(frame.sessionId())).isInstanceOf(DesignException.class);
    }

    private void tick(long millis) {
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(millis));
        live.tick();
    }
}
