package net.talaatharb.expanse.api;

import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import net.talaatharb.expanse.dto.ApiModels.*;
import org.springframework.web.bind.annotation.*;

public interface WorkbenchApi {
    @GetMapping("/api/v1/capabilities")
    List<Capability> capabilities();

    @GetMapping("/api/v1/projects")
    List<Summary> projects(@RequestParam("offset") int offset, @RequestParam("limit") int limit);

    @PostMapping("/api/v1/projects")
    Snapshot create(@Valid @RequestBody CreateProject request);

    @GetMapping("/api/v1/projects/{id}")
    Snapshot project(@PathVariable("id") UUID id);

    @PostMapping("/api/v1/projects/{id}/components")
    Snapshot place(@PathVariable("id") UUID id, @Valid @RequestBody PlaceComponent request);

    @PostMapping("/api/v1/projects/{id}/nets")
    Snapshot connect(@PathVariable("id") UUID id, @Valid @RequestBody ConnectPins request);

    @GetMapping("/api/v1/projects/{id}/diagnostics")
    ValidationReport validate(@PathVariable("id") UUID id);

    @GetMapping("/api/v1/library")
    List<DefinitionView> search(@RequestParam("query") String query);

    @GetMapping("/api/v1/projects/{id}/document")
    Document exportProject(@PathVariable("id") UUID id);

    @PostMapping("/api/v1/projects/import")
    Snapshot importProject(@Valid @RequestBody Document document);

    @PostMapping("/api/v1/projects/{id}/changes/preview")
    ChangeResult previewChanges(@PathVariable("id") UUID id, @Valid @RequestBody ChangeSet changes);

    @PostMapping("/api/v1/projects/{id}/changes")
    ChangeResult applyChanges(@PathVariable("id") UUID id, @Valid @RequestBody ChangeSet changes);

    @GetMapping("/api/v1/projects/{id}/history")
    HistoryView history(@PathVariable("id") UUID id);

    @PostMapping("/api/v1/projects/{id}/history/undo")
    ChangeResult undo(@PathVariable("id") UUID id, @Valid @RequestBody HistoryStep request);

    @PostMapping("/api/v1/projects/{id}/history/redo")
    ChangeResult redo(@PathVariable("id") UUID id, @Valid @RequestBody HistoryStep request);

    @PostMapping("/api/v1/projects/{id}/simulations")
    SimulationReport simulate(@PathVariable("id") UUID id, @Valid @RequestBody SimulationRequest request);

    @PostMapping("/api/v1/projects/{id}/live")
    LiveFrame startLive(@PathVariable("id") UUID id, @Valid @RequestBody LiveStart request);

    @GetMapping("/api/v1/live")
    List<LiveSessionView> liveSessions();

    @GetMapping("/api/v1/live/{sessionId}")
    LiveFrame liveFrame(@PathVariable("sessionId") UUID sessionId, @RequestParam("sinceEvent") long sinceEvent,
                        @RequestParam("sinceSample") long sinceSample);

    @PostMapping("/api/v1/live/{sessionId}/input")
    LiveFrame liveInput(@PathVariable("sessionId") UUID sessionId, @Valid @RequestBody LiveInput request);

    @PostMapping("/api/v1/live/{sessionId}/control")
    LiveFrame liveControl(@PathVariable("sessionId") UUID sessionId, @Valid @RequestBody LiveControl request);

    @DeleteMapping("/api/v1/live/{sessionId}")
    void stopLive(@PathVariable("sessionId") UUID sessionId);

    @GetMapping("/api/v1/projects/{id}/board/analysis")
    BoardAnalysis analyzeBoard(@PathVariable("id") UUID id);

    @GetMapping("/api/v1/projects/{id}/assembly")
    AssemblyView assembly(@PathVariable("id") UUID id);

    @GetMapping("/api/v1/projects/{id}/fabrication")
    FabricationView fabrication(@PathVariable("id") UUID id);

    @PostMapping("/api/v1/projects/{id}/artwork")
    ArtworkView artwork(@PathVariable("id") UUID id, @Valid @RequestBody ArtworkRequest request);

    @GetMapping("/api/v1/projects/{id}/exports/{format}")
    BoardExportView exportBoard(@PathVariable("id") UUID id, @PathVariable("format") String format);

    @PostMapping("/api/v1/projects/{id}/import-kicad")
    KiCadImportResult importKiCad(@PathVariable("id") UUID id, @Valid @RequestBody KiCadImport request);

    @GetMapping("/api/v1/projects/{id}/spice")
    SpiceView exportSpice(@PathVariable("id") UUID id);

    @PostMapping("/api/v1/projects/import-spice")
    SpiceImportResult importSpice(@Valid @RequestBody SpiceImport request);

    @GetMapping("/api/v1/samples")
    List<SampleView> samples();

    @PostMapping("/api/v1/samples/{sampleId}/projects")
    Snapshot createFromSample(@PathVariable("sampleId") String sampleId);

    @PutMapping("/api/v1/projects/{id}/document")
    Snapshot replaceDocument(@PathVariable("id") UUID id, @Valid @RequestBody ReplaceDocument request);

    @PostMapping("/api/v1/projects/import-copy")
    Snapshot importCopy(@Valid @RequestBody Document document);

    @DeleteMapping("/api/v1/projects/{id}")
    void delete(@PathVariable("id") UUID id, @RequestParam("expectedRevision") long expectedRevision);
}