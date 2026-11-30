package net.talaatharb.expanse.desktop;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.stage.Modality;
import javafx.stage.Window;
import net.talaatharb.expanse.dto.ApiModels.CommentUpdate;
import net.talaatharb.expanse.dto.ApiModels.CommentView;
import net.talaatharb.expanse.dto.ApiModels.ComponentView;
import net.talaatharb.expanse.dto.ApiModels.NewComment;

/**
 * Review threads of the open project (Design > Comments, or a component's comment badge): threads pinned to a
 * component or to the whole project, replies, edits, resolve/reopen and delete. Non-modal, so the schematic stays
 * usable; the shell feeds it every comment poll. The server enforces who may edit, resolve and delete.
 */
final class CommentsDialog {
    private static final String ALL = "All threads";
    private static final String PROJECT = "Whole project";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private final Workbench workbench;
    private final String me;
    private final Runnable changed;
    private final Dialog<Void> dialog = new Dialog<>();
    private final ComboBox<String> scope = new ComboBox<>();
    private final CheckBox showResolved = new CheckBox("Show resolved");
    private final TreeView<CommentView> threads = new TreeView<>(new TreeItem<>());
    private final TextArea compose = new TextArea();
    private final Button comment = new Button("Comment");
    private final Button reply = new Button("Reply");
    private final Button edit = new Button("Edit...");
    private final Button resolve = new Button("Resolve");
    private final Button delete = new Button("Delete");
    private final Label info = new Label();
    private final Map<String, UUID> references = new LinkedHashMap<>();
    private List<CommentView> all = List.of();

    /** {@code me} is the caller's principal ID, or {@code null} when unknown; {@code changed} re-polls comments. */
    CommentsDialog(Window owner, Workbench workbench, String me, Runnable changed) {
        this.workbench = workbench;
        this.me = me;
        this.changed = changed;
        dialog.initOwner(owner);
        dialog.initModality(Modality.NONE);
        dialog.setResizable(true);
        dialog.setHeaderText("Comments are shared with everyone who can open the project, including AI agents over "
                + "MCP. They do not change the design.");
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);

        scope.setId("comments-scope");
        scope.valueProperty().addListener(o -> rebuild(null));
        showResolved.setId("comments-show-resolved");
        showResolved.selectedProperty().addListener(o -> rebuild(null));
        threads.setId("comments-threads");
        threads.setShowRoot(false);
        threads.setPrefSize(560, 320);
        threads.setCellFactory(t -> new CommentCell());
        threads.getSelectionModel().selectedItemProperty().addListener(o -> updateControls());

        compose.setId("comments-compose");
        compose.setPromptText("Write a comment, or select a thread and reply");
        compose.setPrefRowCount(3);
        compose.setWrapText(true);
        compose.textProperty().addListener(o -> updateControls());
        comment.setId("comments-add");
        comment.setOnAction(e -> add(null));
        reply.setId("comments-reply");
        reply.setOnAction(e -> add(thread(selected()).id()));
        edit.setId("comments-edit");
        edit.setOnAction(e -> edit(selected()));
        resolve.setId("comments-resolve");
        resolve.setOnAction(e -> {
            CommentView root = thread(selected());
            call(() -> workbench.api().updateComment(root.projectId(), root.id(),
                    new CommentUpdate(null, !root.resolved())), root.resolved() ? "Thread reopened" : "Thread resolved");
        });
        delete.setId("comments-delete");
        delete.setOnAction(e -> delete(selected()));
        info.setWrapText(true);

        HBox.setHgrow(compose, Priority.ALWAYS);
        var content = new VBox(8, new HBox(8, new Label("Show"), scope, showResolved), threads, compose,
                new HBox(6, comment, reply, new Separator(javafx.geometry.Orientation.VERTICAL), edit, resolve, delete),
                info);
        VBox.setVgrow(threads, Priority.ALWAYS);
        content.setPadding(new Insets(4));
        dialog.getDialogPane().setContent(content);
        Icons.decorate(content);
        comment.setGraphic(Icons.icon("mdi2c-comment-plus-outline"));
        reply.setGraphic(Icons.icon("mdi2r-reply"));
        resolve.setGraphic(Icons.icon("mdi2c-check-circle-outline"));
        refreshScopes();
        scope.setValue(ALL);
        updateControls();
    }

    boolean isShowing() {
        return dialog.isShowing();
    }

    /** Shows the dialog focused on a component's threads ({@code null}: every thread). */
    void open(UUID componentId) {
        refreshScopes();
        String reference = componentId == null ? null : references.entrySet().stream()
                .filter(e -> e.getValue().equals(componentId)).map(Map.Entry::getKey).findFirst().orElse(null);
        scope.setValue(reference == null ? ALL : reference);
        updateTitle();
        if (!dialog.isShowing()) {
            dialog.show();
        }
        dialog.getDialogPane().getScene().getWindow().requestFocus();
        compose.requestFocus();
    }

    void close() {
        dialog.close();
    }

    /** Latest comments of the project (from the shell's poll or after a change here). */
    void show(List<CommentView> comments) {
        all = List.copyOf(comments);
        refreshScopes();
        rebuild(selected() == null ? null : selected().id());
    }

    private void refreshScopes() {
        references.clear();
        var project = workbench.project();
        if (project != null) {
            project.components().stream().sorted(Comparator.comparing(ComponentView::reference))
                    .forEach(c -> references.put(c.reference(), c.id()));
        }
        var items = new ArrayList<String>(List.of(ALL, PROJECT));
        items.addAll(references.keySet());
        String value = scope.getValue();
        if (!items.equals(scope.getItems())) {
            scope.getItems().setAll(items);
            scope.setValue(items.contains(value) ? value : ALL);
        }
        updateTitle();
    }

    private void updateTitle() {
        var project = workbench.project();
        dialog.setTitle("Comments" + (project == null ? "" : " \u2014 " + project.name()));
    }

    private void rebuild(UUID keepSelected) {
        String filter = scope.getValue() == null ? ALL : scope.getValue();
        UUID component = references.get(filter);
        var replies = new LinkedHashMap<UUID, List<CommentView>>();
        for (CommentView c : all) {
            if (c.parentId() != null) {
                replies.computeIfAbsent(c.parentId(), k -> new ArrayList<>()).add(c);
            }
        }
        var root = threads.getRoot();
        root.getChildren().clear();
        TreeItem<CommentView> select = null;
        int hidden = 0;
        for (CommentView c : all) {
            if (c.parentId() != null) {
                continue;
            }
            boolean inScope = switch (filter) {
                case ALL -> true;
                case PROJECT -> c.componentId() == null;
                default -> Objects.equals(c.componentId(), component);
            };
            if (!inScope) {
                continue;
            }
            if (c.resolved() && !showResolved.isSelected()) {
                hidden++;
                continue;
            }
            var item = new TreeItem<>(c);
            item.setExpanded(true);
            for (CommentView r : replies.getOrDefault(c.id(), List.of())) {
                var child = new TreeItem<>(r);
                item.getChildren().add(child);
                if (r.id().equals(keepSelected)) {
                    select = child;
                }
            }
            if (c.id().equals(keepSelected)) {
                select = item;
            }
            root.getChildren().add(item);
        }
        if (select != null) {
            threads.getSelectionModel().select(select);
        } else {
            threads.getSelectionModel().clearSelection();
        }
        info.setText(root.getChildren().isEmpty() ? "No comments here yet." : root.getChildren().size()
                + " thread(s)" + (hidden > 0 ? ", " + hidden + " resolved hidden" : ""));
        updateControls();
    }

    private CommentView selected() {
        var item = threads.getSelectionModel().getSelectedItem();
        return item == null ? null : item.getValue();
    }

    private CommentView thread(CommentView comment) {
        if (comment == null || comment.parentId() == null) {
            return comment;
        }
        return all.stream().filter(c -> c.id().equals(comment.parentId())).findFirst().orElse(comment);
    }

    private boolean mine(CommentView comment) {
        return me == null || me.equals(comment.authorId());
    }

    private void updateControls() {
        CommentView selected = selected();
        boolean text = !compose.getText().isBlank();
        comment.setDisable(!text || workbench.project() == null);
        String filter = scope.getValue();
        comment.setText(references.containsKey(filter) ? "Comment on " + filter : "Comment on project");
        reply.setDisable(!text || selected == null);
        edit.setDisable(selected == null || !mine(selected));
        CommentView root = thread(selected);
        resolve.setDisable(root == null);
        resolve.setText(root != null && root.resolved() ? "Reopen" : "Resolve");
        delete.setDisable(selected == null);
    }

    private void add(UUID parentId) {
        var project = workbench.project();
        if (project == null) {
            return;
        }
        String body = compose.getText().strip();
        UUID component = parentId == null ? references.get(scope.getValue()) : null;
        call(() -> workbench.api().addComment(project.id(), new NewComment(component, parentId, body)),
                parentId == null ? "Comment added" : "Reply added", compose::clear);
    }

    private void edit(CommentView target) {
        var area = new TextArea(target.body());
        area.setWrapText(true);
        area.setPrefRowCount(5);
        var editor = new Dialog<String>();
        editor.initOwner(dialog.getDialogPane().getScene().getWindow());
        editor.setTitle("Edit comment");
        editor.getDialogPane().setContent(area);
        editor.getDialogPane().getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
        editor.setResultConverter(b -> b == ButtonType.OK ? area.getText().strip() : null);
        editor.showAndWait().filter(t -> !t.isEmpty() && !t.equals(target.body())).ifPresent(body ->
                call(() -> workbench.api().updateComment(target.projectId(), target.id(), new CommentUpdate(body,
                        null)), "Comment edited"));
    }

    private void delete(CommentView target) {
        boolean root = target.parentId() == null;
        var confirm = new Alert(Alert.AlertType.CONFIRMATION, root
                ? "Delete this thread and all its replies?" : "Delete this reply?", ButtonType.OK, ButtonType.CANCEL);
        confirm.initOwner(dialog.getDialogPane().getScene().getWindow());
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
            return;
        }
        call(() -> {
            workbench.api().deleteComment(target.projectId(), target.id());
            return target;
        }, root ? "Thread deleted" : "Reply deleted");
    }

    private void call(Callable<?> request, String done) {
        call(request, done, () -> {
        });
    }

    private void call(Callable<?> request, String done, Runnable onSuccess) {
        workbench.run(request, result -> {
            onSuccess.run();
            workbench.status(done);
            changed.run();
        });
    }

    private String reference(UUID componentId) {
        return references.entrySet().stream().filter(e -> e.getValue().equals(componentId)).map(Map.Entry::getKey)
                .findFirst().orElse("removed component");
    }

    private final class CommentCell extends TreeCell<CommentView> {
        private final Label header = new Label();
        private final Label body = new Label();
        private final VBox box = new VBox(2, header, body);

        CommentCell() {
            header.setFont(Font.font(null, FontWeight.BOLD, 11));
            header.setStyle("-fx-text-fill: -fx-mid-text-color;");
            body.setWrapText(true);
            body.setMaxWidth(480);
        }

        @Override
        protected void updateItem(CommentView item, boolean empty) {
            super.updateItem(item, empty);
            if (empty || item == null) {
                setGraphic(null);
                setText(null);
                return;
            }
            var parts = new ArrayList<String>();
            if (item.parentId() == null) {
                parts.add(item.componentId() == null ? "Project" : reference(item.componentId()));
            }
            parts.add(item.authorName());
            parts.add(time(item.createdAt()) + (item.editedAt() == null ? "" : " (edited)"));
            if (item.resolved()) {
                parts.add("resolved" + (item.resolvedBy() == null ? "" : " by " + item.resolvedBy()));
            }
            header.setText(String.join(" \u00b7 ", parts));
            body.setText(item.body());
            body.setOpacity(item.resolved() ? 0.6 : 1);
            setText(null);
            setGraphic(box);
        }
    }

    static String time(Instant at) {
        return at == null ? "" : TIME.format(at);
    }
}
