package net.talaatharb.expanse.desktop;

import java.util.List;
import java.util.UUID;
import javafx.beans.property.SimpleStringProperty;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import net.talaatharb.expanse.dto.ApiModels.CallerView;
import net.talaatharb.expanse.dto.ApiModels.MemberGrant;
import net.talaatharb.expanse.dto.ApiModels.ProjectMemberView;
import net.talaatharb.expanse.dto.ApiModels.UserView;

/**
 * Lists who can access the current project (OAuth2 servers only) and lets owners add users from the server's
 * directory, change roles and remove members. Every member can leave the project.
 */
final class ShareDialog {
    static final List<String> ROLES = List.of("VIEWER", "EDITOR", "OWNER");

    private final Workbench workbench;
    private final CallerView me;
    private final UUID projectId;
    private final Dialog<Void> dialog = new Dialog<>();
    private final TableView<ProjectMemberView> members = new TableView<>();
    private final ComboBox<String> memberRole = new ComboBox<>();
    private final Button setRole = new Button("Set role");
    private final Button remove = new Button("Remove");
    private final TextField query = new TextField();
    private final ComboBox<UserView> found = new ComboBox<>();
    private final ComboBox<String> newRole = new ComboBox<>();
    private final Button add = new Button("Add");
    private final Label info = new Label();
    private boolean owner;

    private ShareDialog(Window owner, Workbench workbench, CallerView me) {
        this.workbench = workbench;
        this.me = me;
        this.projectId = workbench.project().id();
        dialog.initOwner(owner);
        dialog.setTitle("Share \u2014 " + workbench.project().name());
        dialog.setHeaderText("Only members can open this project. Viewers read and simulate, editors also edit, "
                + "owners also share and delete.");
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.setResizable(true);

        members.setId("share-members");
        members.setPlaceholder(new Label("No members"));
        members.getColumns().add(column("Name", ProjectMemberView::name, 160));
        members.getColumns().add(column("Email", m -> m.email() == null ? "" : m.email(), 180));
        members.getColumns().add(column("Role", ProjectMemberView::role, 80));
        members.getColumns().add(column("Added by", ProjectMemberView::grantedBy, 140));
        members.setPrefHeight(220);
        members.getSelectionModel().selectedItemProperty().addListener((o, old, now) -> {
            if (now != null) {
                memberRole.setValue(now.role());
            }
            updateControls();
        });

        memberRole.getItems().setAll(ROLES);
        memberRole.setId("share-member-role");
        setRole.setId("share-set-role");
        setRole.setOnAction(e -> grant(members.getSelectionModel().getSelectedItem().principalId(),
                memberRole.getValue()));
        remove.setId("share-remove");
        remove.setOnAction(e -> revoke(members.getSelectionModel().getSelectedItem()));

        query.setId("share-query");
        query.setPromptText("Name, email or ID (2+ characters)");
        query.setOnAction(e -> search());
        var searchButton = new Button("Search");
        searchButton.setOnAction(e -> search());
        found.setId("share-found");
        found.setPrefWidth(260);
        found.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(UserView user) {
                return user == null ? "" : user.name() + (user.email() == null ? "" : " <" + user.email() + ">");
            }

            @Override
            public UserView fromString(String text) {
                return null;
            }
        });
        found.valueProperty().addListener(o -> updateControls());
        newRole.getItems().setAll(ROLES);
        newRole.setValue("EDITOR");
        newRole.setId("share-new-role");
        add.setId("share-add");
        add.setOnAction(e -> grant(found.getValue().id(), newRole.getValue()));
        info.setWrapText(true);
        info.setText("Users appear here after they sign in to this server once.");

        HBox.setHgrow(query, Priority.ALWAYS);
        var content = new VBox(8, members, new HBox(6, new Label("Selected member:"), memberRole, setRole, remove),
                new Separator(), new Label("Add people"), new HBox(6, query, searchButton),
                new HBox(6, found, newRole, add), info);
        content.setPadding(new Insets(4));
        content.setPrefWidth(620);
        dialog.getDialogPane().setContent(content);
        updateControls();
        workbench.run(() -> workbench.api().members(projectId), this::show);
    }

    static void open(Window owner, Workbench workbench, CallerView me) {
        new ShareDialog(owner, workbench, me).dialog.show();
    }

    private void search() {
        String text = query.getText() == null ? "" : query.getText().trim();
        if (text.length() < 2) {
            info.setText("Type at least two characters.");
            return;
        }
        workbench.run(() -> workbench.api().users(text), users -> {
            found.getItems().setAll(users);
            found.setValue(users.isEmpty() ? null : users.getFirst());
            info.setText(users.isEmpty() ? "No matching users. They must sign in to this server once first."
                    : users.size() + " match(es).");
        });
    }

    private void grant(String principalId, String role) {
        workbench.run(() -> workbench.api().grantMember(projectId, new MemberGrant(principalId, role)), list -> {
            show(list);
            workbench.status("Shared with " + principalId + " as " + role.toLowerCase());
        });
    }

    private void revoke(ProjectMemberView member) {
        boolean self = member.principalId().equals(me.id());
        var confirm = new Alert(Alert.AlertType.CONFIRMATION, self
                ? "Leave this project? You will lose access unless an owner adds you again."
                : "Remove " + member.name() + " from this project?", ButtonType.OK, ButtonType.CANCEL);
        confirm.initOwner(dialog.getDialogPane().getScene().getWindow());
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
            return;
        }
        workbench.run(() -> workbench.api().revokeMember(projectId, member.principalId()), list -> {
            show(list);
            workbench.status(self ? "You left the project" : "Removed " + member.name());
            if (self && !me.admin()) {
                dialog.close();
            }
        });
    }

    private void show(List<ProjectMemberView> list) {
        members.getItems().setAll(list);
        owner = me.admin() || list.stream().anyMatch(m -> m.principalId().equals(me.id())
                && "OWNER".equals(m.role()));
        updateControls();
    }

    private void updateControls() {
        var selected = members.getSelectionModel().getSelectedItem();
        boolean self = selected != null && selected.principalId().equals(me.id());
        setRole.setDisable(!owner || selected == null);
        memberRole.setDisable(!owner || selected == null);
        remove.setDisable(selected == null || !(owner || self));
        remove.setText(self ? "Leave" : "Remove");
        query.setDisable(!owner);
        found.setDisable(!owner);
        newRole.setDisable(!owner);
        add.setDisable(!owner || found.getValue() == null);
    }

    private static TableColumn<ProjectMemberView, String> column(String title,
            java.util.function.Function<ProjectMemberView, String> value, double width) {
        var column = new TableColumn<ProjectMemberView, String>(title);
        column.setCellValueFactory(c -> new SimpleStringProperty(value.apply(c.getValue())));
        column.setPrefWidth(width);
        return column;
    }
}
