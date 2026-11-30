package net.talaatharb.expanse.schematic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.talaatharb.expanse.domain.Design;
import net.talaatharb.expanse.domain.Design.Component;
import net.talaatharb.expanse.domain.Design.Definition;
import net.talaatharb.expanse.domain.Design.Net;
import net.talaatharb.expanse.domain.Design.NetLabel;
import net.talaatharb.expanse.domain.Design.Point;
import net.talaatharb.expanse.domain.Design.Pin;
import net.talaatharb.expanse.domain.Design.Position;
import net.talaatharb.expanse.domain.Design.Project;
import net.talaatharb.expanse.domain.Design.Trace;
import net.talaatharb.expanse.domain.Design.Wire;
import net.talaatharb.expanse.domain.DesignException;

/** Pure schematic commands. Every method returns a new, fully validated project at the next revision. */
public final class SchematicEditor {
    public Project place(Project project, UUID sheetId, Definition definition, String reference,
                         double xMm, double yMm, int rotation, Map<String, String> properties) {
        require(project.components().stream().noneMatch(c -> c.reference().equals(reference)),
                "REFERENCE_EXISTS", "Reference " + reference + " is already used");
        Map<String, String> values = new HashMap<>(definition.defaults());
        properties.forEach((key, value) -> {
            definition.parameter(key);
            values.put(key, value);
        });
        var components = new ArrayList<>(project.components());
        components.add(new Component(UUID.randomUUID(), sheetId, reference, definition,
                new Position(xMm, yMm, "mm"), rotation, values, definition.pins().stream()
                .map(p -> new Pin(UUID.randomUUID(), p.number())).toList()));
        return project.edited(components, project.nets(), project.board());
    }

    public Project move(Project project, UUID componentId, double xMm, double yMm, int rotation) {
        return replace(project, componentId, c -> new Component(c.id(), c.sheetId(), c.reference(), c.definition(),
                new Position(xMm, yMm, "mm"), rotation, c.properties(), c.pins()));
    }

    public Project setProperties(Project project, UUID componentId, Map<String, String> properties) {
        Design.require(!properties.isEmpty(), "Supply at least one property");
        return replace(project, componentId, c -> {
            Map<String, String> values = new HashMap<>(c.properties());
            properties.forEach((key, value) -> {
                c.definition().parameter(key);
                values.put(key, value);
            });
            return new Component(c.id(), c.sheetId(), c.reference(), c.definition(), c.position(), c.rotation(),
                    values, c.pins());
        });
    }

    public Project setReference(Project project, UUID componentId, String reference) {
        require(project.components().stream().noneMatch(c -> c.reference().equals(reference)
                && !c.id().equals(componentId)), "REFERENCE_EXISTS", "Reference " + reference + " is already used");
        return replace(project, componentId, c -> new Component(c.id(), c.sheetId(), reference, c.definition(),
                c.position(), c.rotation(), c.properties(), c.pins()));
    }

    public Project delete(Project project, UUID componentId) {
        Component removed = project.component(componentId);
        Set<UUID> pins = new HashSet<>(removed.pins().stream().map(Pin::id).toList());
        var components = project.components().stream().filter(c -> !c.id().equals(componentId)).toList();
        var placements = project.board().placements().stream()
                .filter(p -> !p.componentId().equals(componentId)).toList();
        return withNets(project, components, shrink(project.nets(), pins), placements);
    }

    // ---- Sheets (nets are project-wide; equal labels connect across sheets; child sheets nest under a parent) ----

    public Project addSheet(Project project, UUID sheetId, String name) {
        return addSheet(project, sheetId, name, null, null);
    }

    /** Adds a root sheet, or a child of {@code parentId} drawn on it as {@code symbol} (a default box when null). */
    public Project addSheet(Project project, UUID sheetId, String name, UUID parentId, Design.SheetSymbol symbol) {
        if (parentId != null) {
            project.sheet(parentId);
            if (symbol == null) {
                symbol = new Design.SheetSymbol(new Point(20, 20), 30, 20);
            }
        } else {
            Design.require(symbol == null, "A root sheet has no sheet symbol");
        }
        var sheets = new ArrayList<>(project.sheets());
        sheets.add(new Design.Sheet(sheetId, name, parentId, symbol));
        return project.withSheets(sheets, project.components(), project.nets(), project.board());
    }

    public Project renameSheet(Project project, UUID sheetId, String name) {
        project.sheet(sheetId);
        var sheets = project.sheets().stream()
                .map(s -> s.id().equals(sheetId) ? s.renamed(name) : s).toList();
        return project.withSheets(sheets, project.components(), project.nets(), project.board());
    }

    /** Moves and/or resizes a child sheet's symbol on its parent. */
    public Project moveSheetSymbol(Project project, UUID sheetId, Design.SheetSymbol symbol) {
        Design.Sheet sheet = project.sheet(sheetId);
        require(sheet.parentId() != null, "ROOT_SHEET", "Sheet " + sheet.name() + " is a root sheet without a symbol");
        var sheets = project.sheets().stream().map(s -> s.id().equals(sheetId)
                ? new Design.Sheet(s.id(), s.name(), s.parentId(), symbol) : s).toList();
        return project.withSheets(sheets, project.components(), project.nets(), project.board());
    }

    /**
     * Deletes a sheet and every sheet nested below it, with their components and the wires and labels drawn on them;
     * the last root sheet cannot go.
     */
    public Project deleteSheet(Project project, UUID sheetId) {
        project.sheet(sheetId);
        Set<UUID> doomed = new HashSet<>(project.subtree(sheetId));
        require(project.sheets().stream().anyMatch(s -> !doomed.contains(s.id()) && s.parentId() == null),
                "LAST_SHEET", "A project needs at least one root sheet");
        Project next = project;
        for (var c : project.components()) {
            if (doomed.contains(c.sheetId())) {
                next = delete(next, c.id());
            }
        }
        final Project trimmed = next;
        var nets = new ArrayList<Net>();
        for (Net n : trimmed.nets()) {
            var wires = n.wires().stream().filter(w -> !doomed.contains(trimmed.sheetOf(w))).toList();
            var labels = n.labels().stream().filter(l -> !doomed.contains(trimmed.sheetOf(l))).toList();
            if (n.pinIds().size() >= 2 || (n.pinIds().size() == 1 && !labels.isEmpty())) {
                nets.add(new Net(n.id(), n.name(), n.pinIds(), wires, labels));
            }
        }
        var sheets = trimmed.sheets().stream().filter(s -> !doomed.contains(s.id())).toList();
        Set<UUID> netIds = new HashSet<>(nets.stream().map(Net::id).toList());
        var withNets = trimmed.withSheets(sheets, trimmed.components(), nets,
                trimmed.board().onlyNets(netIds));
        return withNets.committed(project.revision());
    }

    /**
     * Moves components to another sheet. Their nets are unchanged; wires attached to their pins are removed because a
     * wire cannot span sheets (equal net labels connect across sheets instead).
     */
    public Project moveToSheet(Project project, List<UUID> componentIds, UUID sheetId) {
        project.sheet(sheetId);
        Set<UUID> moved = new HashSet<>(componentIds);
        componentIds.forEach(project::component);
        Set<UUID> pins = new HashSet<>();
        var components = project.components().stream().map(c -> {
            if (!moved.contains(c.id()) || c.sheetId().equals(sheetId)) {
                return c;
            }
            c.pins().forEach(p -> pins.add(p.id()));
            return new Component(c.id(), sheetId, c.reference(), c.definition(), c.position(), c.rotation(),
                    c.properties(), c.pins());
        }).toList();
        var nets = project.nets().stream().map(n -> n.withWires(n.wires().stream()
                .filter(w -> pins.stream().noneMatch(w::touches)).toList())).toList();
        return project.withSheets(project.sheets(), components, nets, project.board());
    }

    public Project connect(Project project, String name, List<UUID> selectedPins) {
        Design.require(selectedPins != null && selectedPins.size() >= 2, "Select at least two pins");
        var members = new LinkedHashSet<>(selectedPins);
        Design.require(members.size() == selectedPins.size(), "Select distinct pins");
        var merged = project.nets().stream()
                .filter(n -> n.pinIds().stream().anyMatch(members::contains)).toList();
        merged.forEach(n -> members.addAll(n.pinIds()));
        var nets = new ArrayList<>(project.nets());
        nets.removeAll(merged);
        UUID id = merged.isEmpty() ? UUID.randomUUID() : merged.getFirst().id();
        nets.add(new Net(id, name, members.stream().sorted().toList(),
                merged.stream().flatMap(n -> n.wires().stream()).toList(),
                merged.stream().flatMap(n -> n.labels().stream()).toList()));
        return project.edited(project.components(), nets, retarget(project, merged, id));
    }

    /**
     * Places a label showing {@code name} on a pin ({@code pinId}) or at a point on an existing net ({@code netId}
     * plus {@code at}). The labelled net takes the name; when another net already has that name the two merge, which
     * is how labels connect pins without drawn wires. A labelled pin that is not yet connected forms a one-pin net.
     */
    public Project placeLabel(Project project, UUID labelId, String name, UUID pinId, UUID netId, Point at) {
        return placeLabel(project, labelId, name, pinId, netId, at, null);
    }

    /** As above; a free label ({@code at}) is shown on {@code sheetId}, or the first sheet when null. */
    public Project placeLabel(Project project, UUID labelId, String name, UUID pinId, UUID netId, Point at,
                              UUID sheetId) {
        return placeLabel(project, labelId, name, pinId, netId, at, sheetId, false);
    }

    /** As above; {@code port} makes the label a hierarchical port, shown as a sheet pin on the sheet's symbol. */
    public Project placeLabel(Project project, UUID labelId, String name, UUID pinId, UUID netId, Point at,
                              UUID sheetId, boolean port) {
        Design.require((pinId == null) != (netId == null), "Label a pin, or a point on a net");
        Design.require(netId == null || at != null, "A label on a net needs a point");
        Net source;
        List<UUID> sourcePins;
        if (pinId != null) {
            require(project.components().stream().anyMatch(c -> c.pins().stream().anyMatch(p -> p.id().equals(pinId))),
                    "PIN_NOT_FOUND", "Pin not found: " + pinId);
            source = project.nets().stream().filter(n -> n.pinIds().contains(pinId)).findFirst().orElse(null);
            sourcePins = source == null ? List.of(pinId) : source.pinIds();
        } else {
            source = net(project, netId);
            sourcePins = source.pinIds();
        }
        if (sheetId != null) {
            project.sheet(sheetId);
        }
        var label = new NetLabel(labelId, pinId, pinId == null ? at : null, pinId == null ? sheetId : null, port);
        Net target = project.nets().stream().filter(n -> n.name().equals(name) && n != source).findFirst()
                .orElse(null);
        var merged = new ArrayList<Net>();
        if (source != null) {
            merged.add(source);
        }
        if (target != null) {
            merged.addFirst(target);
        }
        var members = new LinkedHashSet<UUID>();
        merged.forEach(n -> members.addAll(n.pinIds()));
        members.addAll(sourcePins);
        var labels = new ArrayList<>(merged.stream().flatMap(n -> n.labels().stream()).toList());
        labels.add(label);
        UUID id = merged.isEmpty() ? UUID.randomUUID() : merged.getFirst().id();
        var nets = new ArrayList<>(project.nets());
        nets.removeAll(merged);
        nets.add(new Net(id, name, members.stream().sorted().toList(),
                merged.stream().flatMap(n -> n.wires().stream()).toList(), labels));
        return project.edited(project.components(), nets, retarget(project, merged, id));
    }

    /** Removes a label; a net left with a single pin and no labels is dissolved together with its traces. */
    public Project deleteLabel(Project project, UUID labelId) {
        Net owner = project.nets().stream().filter(n -> n.labels().stream().anyMatch(l -> l.id().equals(labelId)))
                .findFirst().orElseThrow(() -> new DesignException("LABEL_NOT_FOUND", "Net label not found: " + labelId));
        var labels = owner.labels().stream().filter(l -> !l.id().equals(labelId)).toList();
        var nets = project.nets().stream().map(n -> n != owner ? n
                : n.pinIds().size() < 2 && labels.isEmpty() ? null : n.withLabels(labels))
                .filter(n -> n != null).toList();
        return withNets(project, project.components(), nets, project.board().placements());
    }

    private static Net net(Project project, UUID netId) {
        return project.nets().stream().filter(n -> n.id().equals(netId)).findFirst()
                .orElseThrow(() -> new DesignException("NET_NOT_FOUND", "Net not found: " + netId));
    }

    /** Points traces of {@code merged} nets at the surviving net {@code id}. */
    private static Design.Board retarget(Project project, List<Net> merged, UUID id) {
        return project.board().retarget(new HashSet<>(merged.stream().map(Net::id).toList()), id);
    }

    public Project disconnect(Project project, UUID pinId) {
        require(project.nets().stream().anyMatch(n -> n.pinIds().contains(pinId)), "PIN_NOT_CONNECTED",
                "The pin is not connected to a net");
        return withNets(project, project.components(), shrink(project.nets(), Set.of(pinId)),
                project.board().placements());
    }

    public Project renameNet(Project project, UUID netId, String name) {
        require(project.nets().stream().anyMatch(n -> n.id().equals(netId)), "NET_NOT_FOUND", "Net not found: " + netId);
        var nets = project.nets().stream().map(n -> n.id().equals(netId)
                ? new Net(n.id(), name, n.pinIds(), n.wires(), n.labels()) : n).toList();
        return project.edited(project.components(), nets, project.board());
    }

    /** Adds wire graphics to an existing net. Every attached wire end must be a pin of that net. */
    public Project addWire(Project project, UUID netId, Wire wire) {
        require(project.nets().stream().anyMatch(n -> n.id().equals(netId)), "NET_NOT_FOUND", "Net not found: " + netId);
        var nets = project.nets().stream().map(n -> {
            if (!n.id().equals(netId)) {
                return n;
            }
            var wires = new ArrayList<>(n.wires());
            wires.add(wire);
            return n.withWires(wires);
        }).toList();
        return project.edited(project.components(), nets, project.board());
    }

    /** Removes wire graphics only; the net's connectivity is unchanged. */
    public Project deleteWire(Project project, UUID wireId) {
        require(project.nets().stream().anyMatch(n -> n.wires().stream().anyMatch(w -> w.id().equals(wireId))),
                "WIRE_NOT_FOUND", "Wire not found: " + wireId);
        var nets = project.nets().stream().map(n -> n.wires().stream().anyMatch(w -> w.id().equals(wireId))
                ? n.withWires(n.wires().stream().filter(w -> !w.id().equals(wireId)).toList()) : n).toList();
        return project.edited(project.components(), nets, project.board());
    }

    /**
     * Stores the project's custom parts and re-pins every instance of {@code definition} to it. Pin IDs are kept by
     * pin number, pins that no longer exist leave their nets (dropping attached wires), property values that remain
     * valid are kept and board placements are dropped when the footprint becomes schematic-only.
     */
    public Project redefine(Project project, List<Definition> parts, Definition definition) {
        Set<UUID> removedPins = new HashSet<>();
        Set<UUID> unplaced = new HashSet<>();
        var components = project.components().stream().map(c -> {
            if (!c.definition().id().equals(definition.id())) {
                return c;
            }
            Map<String, UUID> byNumber = new HashMap<>();
            c.pins().forEach(p -> byNumber.put(p.number(), p.id()));
            var pins = definition.pins().stream().map(d -> new Pin(byNumber.getOrDefault(d.number(), UUID.randomUUID()),
                    d.number())).toList();
            Set<String> kept = new HashSet<>(definition.pins().stream().map(Design.PinDefinition::number).toList());
            c.pins().stream().filter(p -> !kept.contains(p.number())).forEach(p -> removedPins.add(p.id()));
            Map<String, String> values = new HashMap<>(definition.defaults());
            for (var parameter : definition.parameters()) {
                String old = c.properties().get(parameter.name());
                if (old != null && valid(parameter, old)) {
                    values.put(parameter.name(), old);
                }
            }
            if (!definition.footprint().physical()) {
                unplaced.add(c.id());
            }
            return new Component(c.id(), c.sheetId(), c.reference(), definition, c.position(), c.rotation(), values,
                    pins);
        }).toList();
        var nets = shrink(project.nets(), removedPins);
        Set<UUID> netIds = new HashSet<>(nets.stream().map(Net::id).toList());
        var placements = project.board().placements().stream().filter(p -> !unplaced.contains(p.componentId()))
                .toList();
        return project.withParts(parts, components, nets,
                project.board().with(placements, project.board().traces()).onlyNets(netIds));
    }

    private static boolean valid(Design.ParameterDefinition parameter, String value) {
        try {
            parameter.check(value);
            return true;
        } catch (DesignException e) {
            return false;
        }
    }

    private static List<Net> shrink(List<Net> nets, Set<UUID> removedPins) {
        return nets.stream().map(n -> {
            var remaining = n.pinIds().stream().filter(p -> !removedPins.contains(p)).toList();
            if (remaining.size() == n.pinIds().size()) {
                return n;
            }
            var labels = n.labels().stream().filter(l -> l.pinId() == null || !removedPins.contains(l.pinId()))
                    .toList();
            boolean kept = remaining.size() >= 2 || (remaining.size() == 1 && !labels.isEmpty());
            return kept ? new Net(n.id(), n.name(), remaining, n.wires().stream()
                    .filter(w -> removedPins.stream().noneMatch(w::touches)).toList(), labels) : null;
        }).filter(n -> n != null).toList();
    }

    private static Project withNets(Project project, List<Component> components, List<Net> nets,
                                    List<Design.Placement> placements) {
        Set<UUID> netIds = new HashSet<>(nets.stream().map(Net::id).toList());
        return project.edited(components, nets,
                project.board().with(placements, project.board().traces()).onlyNets(netIds));
    }

    private static Project replace(Project project, UUID componentId,
                                   java.util.function.UnaryOperator<Component> change) {
        Component current = project.component(componentId);
        var components = project.components().stream().map(c -> c == current ? change.apply(c) : c).toList();
        return project.edited(components, project.nets(), project.board());
    }

    private static void require(boolean condition, String code, String message) {
        if (!condition) {
            throw new DesignException(code, message);
        }
    }
}
