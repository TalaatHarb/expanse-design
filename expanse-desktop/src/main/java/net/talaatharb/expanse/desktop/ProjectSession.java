package net.talaatharb.expanse.desktop;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.talaatharb.expanse.api.WorkbenchApi;
import net.talaatharb.expanse.connector.ConnectorException;
import net.talaatharb.expanse.dto.ApiModels.*;

/**
 * The open project, its backing file and unsaved-change tracking. The server persists every revision in its
 * database; "saving" writes the canonical project document to the user's file. Methods block and must run off the
 * JavaFX thread; the class is confined to a single worker thread.
 */
final class ProjectSession {
    enum OpenChoice {
        /** Overwrite the server copy with the file contents (new revision). */
        REPLACE,
        /** Import the file as a new project with fresh IDs. */
        COPY,
        /** Ignore the file contents and open the server copy. */
        EXISTING
    }

    /** A file that was read and inspected but not yet opened. */
    record OpenPlan(Path file, String json, ProjectFiles.DocumentInfo info, Optional<Snapshot> existing) {
    }

    private final WorkbenchApi api;
    private final Autosave autosave;
    private Snapshot snapshot;
    private Path file;
    private long savedRevision = -1;
    private long autosavedRevision = -1;

    ProjectSession(WorkbenchApi api) {
        this(api, null);
    }

    ProjectSession(WorkbenchApi api, Autosave autosave) {
        this.api = api;
        this.autosave = autosave;
    }

    Snapshot snapshot() {
        return snapshot;
    }

    Path file() {
        return file;
    }

    boolean isOpen() {
        return snapshot != null;
    }

    /** True when the project has revisions not yet written to its file (or was never saved to a file). */
    boolean dirty() {
        return snapshot != null && (file == null ? snapshot.revision() > 0 && snapshot.revision() != savedRevision
                : snapshot.revision() != savedRevision);
    }

    Snapshot create(String name) {
        return attach(api.create(new CreateProject(name)), null, -1);
    }

    /** Opens a project that already lives on the server, without a backing file. */
    Snapshot openFromServer(java.util.UUID id) {
        Snapshot opened = api.project(id);
        return attach(opened, null, opened.revision());
    }

    Snapshot reload() {
        snapshot = api.project(snapshot.id());
        return snapshot;
    }

    void close() {
        discardAutosave();
        snapshot = null;
        file = null;
        savedRevision = -1;
    }

    /**
     * Writes a recovery copy when the project has changes not saved to its file and the revision moved since the
     * last copy; returns true when a copy was written.
     */
    boolean autosave() throws IOException {
        if (autosave == null || !dirty() || snapshot.revision() == autosavedRevision) {
            return false;
        }
        Document document = api.exportProject(snapshot.id());
        autosave.write(snapshot.id(), snapshot.name(), snapshot.revision(), file, document.json());
        autosavedRevision = snapshot.revision();
        return true;
    }

    List<Autosave.Entry> pendingAutosaves() throws IOException {
        return autosave == null ? List.of() : autosave.pending();
    }

    /**
     * Reopens an interrupted session: the server copy when it is at least as new as the autosave, otherwise the
     * autosaved document (imported, or replacing an older server copy). The original file is re-attached and the
     * project stays dirty until it is saved.
     */
    Snapshot recover(Autosave.Entry entry) throws IOException {
        OpenPlan plan = inspect(entry.document());
        Snapshot opened;
        if (plan.existing().isPresent() && plan.existing().get().revision() >= entry.revision()) {
            opened = plan.existing().get();
        } else if (plan.existing().isPresent()) {
            opened = api.replaceDocument(entry.projectId(),
                    new ReplaceDocument(plan.existing().get().revision(), plan.json()));
        } else {
            opened = api.importProject(new Document(plan.json()));
        }
        attach(opened, entry.originalFile(), -1);
        autosavedRevision = -1;
        return opened;
    }

    void discardAutosave(UUID projectId) throws IOException {
        if (autosave != null) {
            autosave.discard(projectId);
        }
    }

    private void discardAutosave() {
        if (snapshot != null) {
            try {
                discardAutosave(snapshot.id());
            } catch (IOException e) {
                // a stale copy only means an extra recovery prompt next time
            }
        }
        autosavedRevision = -1;
    }

    ChangeResult apply(List<Operation> operations) {
        try {
            ChangeResult result = api.applyChanges(snapshot.id(), new ChangeSet(snapshot.revision(), operations));
            snapshot = result.snapshot();
            return result;
        } catch (ConnectorException e) {
            if ("REVISION_CONFLICT".equals(e.error().code())) {
                snapshot = api.project(snapshot.id());
            }
            throw e;
        }
    }

    ChangeResult preview(List<Operation> operations) {
        return api.previewChanges(snapshot.id(), new ChangeSet(snapshot.revision(), operations));
    }

    /** Undo/redo availability of the open project, or null when nothing is open. */
    HistoryView history() {
        return snapshot == null ? null : api.history(snapshot.id());
    }

    ChangeResult undo() {
        return step(true);
    }

    ChangeResult redo() {
        return step(false);
    }

    /** Applies a KiCad board layout to the open project as one undoable revision. */
    KiCadImportResult importKiCad(String content) {
        try {
            KiCadImportResult result = api.importKiCad(snapshot.id(), new KiCadImport(snapshot.revision(), content));
            snapshot = result.result().snapshot();
            return result;
        } catch (ConnectorException e) {
            if ("REVISION_CONFLICT".equals(e.error().code())) {
                snapshot = api.project(snapshot.id());
            }
            throw e;
        }
    }

    private ChangeResult step(boolean undo) {
        try {
            var request = new HistoryStep(snapshot.revision());
            ChangeResult result = undo ? api.undo(snapshot.id(), request) : api.redo(snapshot.id(), request);
            snapshot = result.snapshot();
            return result;
        } catch (ConnectorException e) {
            if ("REVISION_CONFLICT".equals(e.error().code())) {
                snapshot = api.project(snapshot.id());
            }
            throw e;
        }
    }

    void save() throws IOException {
        if (file == null) {
            throw new IllegalStateException("Choose a file with Save As first");
        }
        saveAs(file);
    }

    void saveAs(Path target) throws IOException {
        Document document = api.exportProject(snapshot.id());
        ProjectFiles.save(target, document.json());
        file = target.toAbsolutePath();
        savedRevision = snapshot.revision();
        discardAutosave();
    }

    /** Reads a file and checks whether its project ID already exists on the server. */
    OpenPlan inspect(Path path) throws IOException {
        String json = ProjectFiles.read(path);
        var info = ProjectFiles.peek(json);
        Optional<Snapshot> existing;
        try {
            existing = Optional.of(api.project(info.id()));
        } catch (ConnectorException e) {
            if (e.status() != 404) {
                throw e;
            }
            existing = Optional.empty();
        }
        return new OpenPlan(path.toAbsolutePath(), json, info, existing);
    }

    /** Opens an inspected file; {@code choice} is required only when the project already exists on the server. */
    Snapshot open(OpenPlan plan, OpenChoice choice) {
        if (plan.existing().isEmpty()) {
            Snapshot imported = api.importProject(new Document(plan.json()));
            return attach(imported, plan.file(), imported.revision());
        }
        Snapshot existing = plan.existing().get();
        return switch (choice) {
            case REPLACE -> {
                Snapshot replaced = api.replaceDocument(existing.id(),
                        new ReplaceDocument(existing.revision(), plan.json()));
                yield attach(replaced, plan.file(), replaced.revision());
            }
            case COPY -> attach(api.importCopy(new Document(plan.json())), null, -1);
            case EXISTING -> attach(existing, plan.file(),
                    existing.revision() == plan.info().revision() ? existing.revision() : -1);
        };
    }

    private Snapshot attach(Snapshot opened, Path backingFile, long saved) {
        if (snapshot != null && !snapshot.id().equals(opened.id())) {
            discardAutosave();
        }
        snapshot = opened;
        file = backingFile;
        savedRevision = saved;
        return opened;
    }
}
