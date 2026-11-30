package net.talaatharb.expanse.desktop;

import java.util.function.Function;
import javafx.beans.property.SimpleStringProperty;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.stage.Modality;
import javafx.stage.Window;
import net.talaatharb.expanse.dto.ApiModels.RevisionView;

/** Design > Project activity: who stored each revision of the open project and what it changed, newest first. */
final class ActivityDialog {
    static final int LIMIT = 200;

    private ActivityDialog() {
    }

    static void open(Window owner, Workbench workbench) {
        var project = workbench.project();
        if (project == null) {
            return;
        }
        var table = new TableView<RevisionView>();
        table.setId("activity-table");
        table.setPlaceholder(new Label("No recorded activity (revisions stored before attribution are not listed)"));
        table.getColumns().add(column("Revision", r -> Long.toString(r.revision()), 70));
        table.getColumns().add(column("Author", r -> r.authorName() == null ? "unknown" : r.authorName(), 140));
        table.getColumns().add(column("When", r -> CommentsDialog.time(r.at()), 130));
        table.getColumns().add(column("Change", RevisionView::summary, 420));
        table.setPrefSize(780, 420);
        var dialog = new Dialog<Void>();
        dialog.initOwner(owner);
        dialog.initModality(Modality.NONE);
        dialog.setResizable(true);
        dialog.setTitle("Project activity \u2014 " + project.name());
        dialog.setHeaderText("Latest " + LIMIT + " revisions with their author. Undo and redo are listed as their own "
                + "revisions.");
        dialog.getDialogPane().setContent(table);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.show();
        workbench.run(() -> workbench.api().revisions(project.id(), LIMIT), table.getItems()::setAll);
    }

    private static TableColumn<RevisionView, String> column(String title, Function<RevisionView, String> value,
                                                            double width) {
        var column = new TableColumn<RevisionView, String>(title);
        column.setCellValueFactory(c -> new SimpleStringProperty(value.apply(c.getValue())));
        column.setPrefWidth(width);
        return column;
    }
}
