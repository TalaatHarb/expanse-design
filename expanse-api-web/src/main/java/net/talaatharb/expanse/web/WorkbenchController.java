package net.talaatharb.expanse.web;

import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import net.talaatharb.expanse.api.WorkbenchApi;
import net.talaatharb.expanse.application.LiveSimulationService;
import net.talaatharb.expanse.application.ProjectService;
import net.talaatharb.expanse.dto.ApiModels.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public final class WorkbenchController implements WorkbenchApi {
    private final ProjectService service;
    private final LiveSimulationService live;

    @Override
    public List<Capability> capabilities() {
        return service.capabilities();
    }

    @Override
    public List<Summary> projects(int offset, int limit) {
        return service.list(offset, limit);
    }

    @Override
    public Snapshot create(CreateProject request) {
        return service.create(request);
    }

    @Override
    public Snapshot project(UUID id) {
        return service.get(id);
    }

    @Override
    public Snapshot place(UUID id, PlaceComponent request) {
        return service.place(id, request);
    }

    @Override
    public Snapshot connect(UUID id, ConnectPins request) {
        return service.connect(id, request);
    }

    @Override
    public ValidationReport validate(UUID id) {
        return service.validate(id);
    }

    @Override
    public List<DefinitionView> search(String query) {
        return service.search(query);
    }

    @Override
    public Document exportProject(UUID id) {
        return service.exportProject(id);
    }

    @Override
    public Snapshot importProject(Document document) {
        return service.importProject(document);
    }

    @Override
    public ChangeResult previewChanges(UUID id, ChangeSet changes) {
        return service.preview(id, changes);
    }

    @Override
    public ChangeResult applyChanges(UUID id, ChangeSet changes) {
        return service.apply(id, changes);
    }

    @Override
    public HistoryView history(UUID id) {
        return service.history(id);
    }

    @Override
    public ChangeResult undo(UUID id, HistoryStep request) {
        return service.undo(id, request);
    }

    @Override
    public ChangeResult redo(UUID id, HistoryStep request) {
        return service.redo(id, request);
    }

    @Override
    public SimulationReport simulate(UUID id, SimulationRequest request) {
        return service.simulate(id, request);
    }

    @Override
    public BoardAnalysis analyzeBoard(UUID id) {
        return service.analyzeBoard(id);
    }

    @Override
    public AssemblyView assembly(UUID id) {
        return service.assembly(id);
    }

    @Override
    public FabricationView fabrication(UUID id) {
        return service.fabrication(id);
    }

    @Override
    public ArtworkView artwork(UUID id, ArtworkRequest request) {
        return service.artwork(id, request);
    }

    @Override
    public SpiceView exportSpice(UUID id) {
        return service.exportSpice(id);
    }

    @Override
    public BoardExportView exportBoard(UUID id, String format) {
        return service.exportBoard(id, format);
    }

    @Override
    public KiCadImportResult importKiCad(UUID id, KiCadImport request) {
        return service.importKiCad(id, request);
    }

    @Override
    public SpiceImportResult importSpice(SpiceImport request) {
        return service.importSpice(request);
    }

    @Override
    public List<SampleView> samples() {
        return service.samples();
    }

    @Override
    public Snapshot createFromSample(String sampleId) {
        return service.createFromSample(sampleId);
    }

    @Override
    public Snapshot replaceDocument(UUID id, ReplaceDocument request) {
        return service.replaceDocument(id, request);
    }

    @Override
    public Snapshot importCopy(Document document) {
        return service.importCopy(document);
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(UUID id, long expectedRevision) {
        service.delete(id, expectedRevision);
    }

    @Override
    public LiveFrame startLive(UUID id, LiveStart request) {
        return live.start(id, request);
    }

    @Override
    public List<LiveSessionView> liveSessions() {
        return live.sessions();
    }

    @Override
    public LiveFrame liveFrame(UUID sessionId, long sinceEvent, long sinceSample) {
        return live.frame(sessionId, sinceEvent, sinceSample);
    }

    @Override
    public LiveFrame liveInput(UUID sessionId, LiveInput request) {
        return live.input(sessionId, request);
    }

    @Override
    public LiveFrame liveControl(UUID sessionId, LiveControl request) {
        return live.control(sessionId, request);
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void stopLive(UUID sessionId) {
        live.stop(sessionId);
    }
}
