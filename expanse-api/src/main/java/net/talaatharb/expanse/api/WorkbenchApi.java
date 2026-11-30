package net.talaatharb.expanse.api;

import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import net.talaatharb.expanse.dto.ApiModels.*;
import org.springframework.web.bind.annotation.*;

public interface WorkbenchApi {
    @GetMapping("/api/v1/capabilities")
    List<Capability> capabilities();

    /** Who the server authenticated this request as. */
    @GetMapping("/api/v1/me")
    CallerView me();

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

    /** Project members (empty in token mode, where projects are not private). */
    @GetMapping("/api/v1/projects/{id}/members")
    List<ProjectMemberView> members(@PathVariable("id") UUID id);

    /** Adds a user or changes their role; owners only, OAuth2 mode only. Returns the updated members. */
    @PutMapping("/api/v1/projects/{id}/members")
    List<ProjectMemberView> grantMember(@PathVariable("id") UUID id, @Valid @RequestBody MemberGrant request);

    /** Removes a member (owners), or leaves the project (any member, own ID). Returns the remaining members. */
    @DeleteMapping("/api/v1/projects/{id}/members")
    List<ProjectMemberView> revokeMember(@PathVariable("id") UUID id,
                                         @RequestParam("principalId") String principalId);

    /** Searches users who signed in at least once (at least two characters; empty in token mode). */
    @GetMapping("/api/v1/users")
    List<UserView> users(@RequestParam("query") String query);

    /** Who stored each revision and what it changed, newest first. */
    @GetMapping("/api/v1/projects/{id}/revisions")
    List<RevisionView> revisions(@PathVariable("id") UUID id, @RequestParam("limit") int limit);

    /** Every comment of the project, oldest first; group replies by {@code parentId}. */
    @GetMapping("/api/v1/projects/{id}/comments")
    List<CommentView> comments(@PathVariable("id") UUID id);

    /** Adds a comment (viewers may comment). */
    @PostMapping("/api/v1/projects/{id}/comments")
    CommentView addComment(@PathVariable("id") UUID id, @Valid @RequestBody NewComment request);

    /** Edits the text (author) and/or resolves or reopens the thread (author or editor). */
    @PutMapping("/api/v1/projects/{id}/comments/{commentId}")
    CommentView updateComment(@PathVariable("id") UUID id, @PathVariable("commentId") UUID commentId,
                              @Valid @RequestBody CommentUpdate request);

    /** Deletes a comment and its replies (author or owner). */
    @DeleteMapping("/api/v1/projects/{id}/comments/{commentId}")
    void deleteComment(@PathVariable("id") UUID id, @PathVariable("commentId") UUID commentId);

    /** Who has the project open, without registering the caller. */
    @GetMapping("/api/v1/projects/{id}/presence")
    PresenceView presence(@PathVariable("id") UUID id);

    /** Heartbeat of a client that has the project open (every few seconds); returns everyone present. */
    @PostMapping("/api/v1/projects/{id}/presence")
    PresenceView heartbeat(@PathVariable("id") UUID id, @RequestParam("clientId") String clientId);

    /** The client closed the project. */
    @DeleteMapping("/api/v1/projects/{id}/presence")
    void leave(@PathVariable("id") UUID id, @RequestParam("clientId") String clientId);
}