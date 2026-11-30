package net.talaatharb.expanse.web;

import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import net.talaatharb.expanse.api.WorkbenchApi;
import net.talaatharb.expanse.application.CommentService;
import net.talaatharb.expanse.application.LiveSimulationService;
import net.talaatharb.expanse.application.PresenceService;
import net.talaatharb.expanse.application.ProjectAccess;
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
    private final ProjectAccess access;
    private final CommentService comments;
    private final PresenceService presence;

    @Override
    public List<Capability> capabilities() {
        return service.capabilities();
    }

    @Override
    public CallerView me() {
        var current = access.current();
        return new CallerView(current.id(), current.name(), current.email(), current.authentication(),
                current.issuer(), current.canWrite(), current.isAdmin(), access.enabled());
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
    public List<ProjectMemberView> members(UUID id) {
        return view(access.members(id));
    }

    @Override
    public List<ProjectMemberView> grantMember(UUID id, MemberGrant request) {
        return view(access.grant(id, request.principalId(), ProjectAccess.Role.parse(request.role())));
    }

    @Override
    public List<ProjectMemberView> revokeMember(UUID id, String principalId) {
        return view(access.revoke(id, principalId));
    }

    @Override
    public List<UserView> users(String query) {
        return access.users(query).stream().map(u -> new UserView(u.id(), u.name(), u.email())).toList();
    }

    @Override
    public List<RevisionView> revisions(UUID id, int limit) {
        return service.revisions(id, limit);
    }

    @Override
    public List<CommentView> comments(UUID id) {
        return comments.list(id);
    }

    @Override
    public CommentView addComment(UUID id, NewComment request) {
        return comments.add(id, request);
    }

    @Override
    public CommentView updateComment(UUID id, UUID commentId, CommentUpdate request) {
        return comments.update(id, commentId, request);
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteComment(UUID id, UUID commentId) {
        comments.delete(id, commentId);
    }

    @Override
    public PresenceView presence(UUID id) {
        return presence.get(id);
    }

    @Override
    public PresenceView heartbeat(UUID id, String clientId) {
        return presence.heartbeat(id, clientId);
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void leave(UUID id, String clientId) {
        presence.leave(id, clientId);
    }

    private static List<ProjectMemberView> view(List<ProjectAccess.Member> members) {
        return members.stream().map(m -> new ProjectMemberView(m.user().id(), m.user().name(), m.user().email(),
                m.role().name(), m.grantedBy(), m.grantedAt())).toList();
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
