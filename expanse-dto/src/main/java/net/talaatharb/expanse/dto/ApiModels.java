package net.talaatharb.expanse.dto;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The shared client/server contract. Units are millimetres, seconds, volts, amperes and watts. */
public final class ApiModels {
    private ApiModels() {
    }

    public record CreateProject(@NotBlank @Size(max = 200) String name) {
    }

    /** Legacy single-operation request; equivalent to a change set with one {@link PlaceOp}. */
    public record PlaceComponent(@PositiveOrZero long expectedRevision, @NotNull UUID sheetId,
                                 @NotBlank String definitionId, @NotBlank @Size(max = 200) String reference,
                                 double xMm, double yMm) {
    }

    public record ConnectPins(@PositiveOrZero long expectedRevision, @NotBlank @Size(max = 200) String name,
                              @NotNull @Size(min = 2, max = 1000) List<@NotNull UUID> pinIds) {
    }

    public record Document(@NotBlank @Size(max = 8_388_608) String json) {
    }

    public record ReplaceDocument(@PositiveOrZero long expectedRevision, @NotBlank @Size(max = 8_388_608) String json) {
    }

    public record Summary(UUID id, String name, long revision, int components, int nets) {
    }

    /**
     * A schematic sheet. A child sheet has a {@code parentId} and is drawn on its parent as {@code symbol}, whose
     * {@code pins} are derived from the child's hierarchical ports (one per net). Root sheets have neither.
     */
    public record SheetView(UUID id, String name, UUID parentId, SheetSymbolView symbol, List<SheetPinView> pins) {
        public SheetView(UUID id, String name) {
            this(id, name, null, null, List.of());
        }
    }

    /** The sheet symbol's top-left corner and size on the parent sheet. */
    public record SheetSymbolView(PointView at, double widthMm, double heightMm) {
    }

    /** A sheet pin on the symbol edge ({@code side} left or right); wire a parent pin to {@code point} on {@code net}. */
    public record SheetPinView(UUID netId, String net, PointView point, String side) {
    }

    public record PinView(UUID id, String number, String name, boolean required) {
    }

    public record ParameterView(String name, String unit, String defaultValue, List<String> allowedValues) {
    }

    public record ComponentView(UUID id, UUID sheetId, String reference, String definitionId,
                                String definitionVersion, String name, String kind, double xMm, double yMm,
                                int rotation, Map<String, String> properties, List<ParameterView> parameters,
                                boolean physical, List<PinView> pins) {
    }

    public record NetView(UUID id, String name, List<UUID> pinIds, List<WireView> wires, List<NetLabelView> labels) {
        public NetView(UUID id, String name, List<UUID> pinIds, List<WireView> wires) {
            this(id, name, pinIds, wires, List.of());
        }
    }

    /** A net-name label on a pin ({@code pinId}) or at a free {@code point}; exactly one is set. */
    /** {@code sheetId} is the sheet the label is shown on. */
    /** {@code port} marks a hierarchical port, shown as a sheet pin on the parent's sheet symbol. */
    public record NetLabelView(UUID id, UUID pinId, PointView point, UUID sheetId, boolean port) {
        public NetLabelView(UUID id, UUID pinId, PointView point, UUID sheetId) {
            this(id, pinId, point, sheetId, false);
        }

        public NetLabelView(UUID id, UUID pinId, PointView point) {
            this(id, pinId, point, null, false);
        }
    }

    public record PointView(double xMm, double yMm) {
    }

    /** Attached ends reference pins; a null pin means the first/last point is a free end. Other points are bends. */
    /** {@code sheetId} is the sheet the wire is drawn on. */
    public record WireView(UUID id, UUID fromPinId, UUID toPinId, List<PointView> points, UUID sheetId) {
        public WireView(UUID id, UUID fromPinId, UUID toPinId, List<PointView> points) {
            this(id, fromPinId, toPinId, points, null);
        }
    }

    /** {@code legend} holds the top silkscreen polylines in board millimetres; the first is the courtyard. */
    public record PlacementView(UUID componentId, String reference, double xMm, double yMm, int rotation,
                                double courtyardWidthMm, double courtyardHeightMm, List<List<PointView>> legend) {
    }

    public record TraceView(UUID id, UUID netId, String layer, double widthMm, List<PointView> points) {
    }

    public record PadView(UUID componentId, String reference, UUID pinId, String pinNumber, UUID netId,
                          double xMm, double yMm, double widthMm, double heightMm, double drillMm) {
    }

    public record ViaView(UUID id, UUID netId, double xMm, double yMm, double diameterMm, double drillMm) {
    }

    /** An axis-aligned rectangle; {@code xMm}/{@code yMm} is the minimum corner. */
    public record RectView(double xMm, double yMm, double widthMm, double heightMm) {
    }

    /** A copper pour; {@code fill} is derived from the board (other-net copper is kept at the clearance). */
    public record ZoneView(UUID id, UUID netId, String layer, List<PointView> outline, double clearanceMm,
                           List<RectView> fill) {
    }

    public record BoardView(double widthMm, double heightMm, double thicknessMm, double clearanceMm,
                            List<PlacementView> placements, List<TraceView> traces, List<PadView> pads,
                            List<ViaView> vias, List<ZoneView> zones, List<TextView> texts) {
    }

    /**
     * Silkscreen text; {@code layer} is the silkscreen side. {@code strokes} are the plotted polylines in board
     * millimetres (already rotated and, for the bottom side, mirrored) drawn with a pen of {@code strokeWidthMm}.
     */
    public record TextView(UUID id, String text, String layer, double xMm, double yMm, double heightMm, int rotation,
                           double strokeWidthMm, List<List<PointView>> strokes) {
    }

    /** A built-in example project that can be copied into a new project. */
    public record SampleView(String id, String name, String description) {
    }

    public record Snapshot(UUID id, String name, long revision, List<SheetView> sheets,
                           List<ComponentView> components, List<NetView> nets, BoardView board,
                           List<PartSpec> parts) {
    }

    // ---- Custom (project-local) parts ----

    public record PinSpec(@NotBlank @Size(max = 200) String number, @NotBlank @Size(max = 200) String name,
                          boolean required) {
    }

    public record PadSpec(@NotBlank @Size(max = 200) String number, double xMm, double yMm, double widthMm,
                          double heightMm, double drillMm) {
    }

    /** Shape is box, cylinder, axial or none; colour is #RRGGBB. */
    public record BodySpec(@NotBlank String shape, double widthMm, double depthMm, double heightMm,
                           @NotBlank String color) {
    }

    /**
     * A drawn symbol element in mm (Y down): line (x1,y1)-(x2,y2), rect with opposite corners, circle centred on
     * (x1,y1) through (x2,y2), or text at (x1,y1). Text is empty except for text elements.
     */
    public record SymbolShapeSpec(@NotBlank String type, double x1, double y1, double x2, double y2,
                                  @Size(max = 100) String text) {
    }

    /** A pin's wire end on a drawn symbol, in mm. Keep pins on the 2.54 mm grid so wires snap to them. */
    public record SymbolPinSpec(@NotBlank @Size(max = 200) String number, double xMm, double yMm) {
    }

    /** A custom schematic symbol; pins must list every part pin exactly once. */
    public record SymbolSpec(@NotNull @Size(max = 500) List<@NotNull @Valid SymbolShapeSpec> shapes,
                             @NotNull @Size(max = 500) List<@NotNull @Valid SymbolPinSpec> pins) {
    }

    /**
     * A project-local part definition. IDs start with {@code project.}; a bare name is prefixed automatically.
     * Kind defaults to {@code generic} (schematic box symbol, no simulation model); a built-in kind may be used when
     * the pins and parameters match what its simulation model expects. Without pads the part is schematic-only.
     * Version defaults to 1, footprint name to the part name and body to a grey box over the courtyard. A null
     * symbol uses the kind's built-in symbol (a pin box for generic parts).
     */
    public record PartSpec(@NotBlank @Size(max = 200) String id, String version, @NotBlank @Size(max = 200) String name,
                           String kind, @NotNull @Size(min = 1, max = 500) List<@NotNull @Valid PinSpec> pins,
                           @Size(max = 100) List<@NotNull ParameterView> parameters, String footprintName,
                           @Size(max = 500) List<@NotNull @Valid PadSpec> pads, double courtyardWidthMm,
                           double courtyardHeightMm, @Valid BodySpec body, @Valid SymbolSpec symbol) {
    }

    public record DefinitionView(String id, String version, String name, String kind, List<PinView> pins,
                                 List<ParameterView> parameters, boolean schematicReady, boolean pcbReady,
                                 boolean simulationReady) {
    }

    public record Diagnostic(String code, String severity, String message, List<UUID> affectedIds) {
    }

    public record ValidationReport(UUID projectId, long revision, List<Diagnostic> diagnostics) {
    }

    /**
     * The authenticated caller: {@code id} is the stable principal ID (OIDC subject in OAuth2 mode,
     * {@code token:owner}/{@code token:reader} in token mode); {@code authentication} is {@code token} or
     * {@code oauth2}; {@code issuer} is set in OAuth2 mode only. {@code projectSharing} is true when projects are
     * private to their members (OAuth2 mode); {@code admin} callers see and manage every project.
     */
    public record CallerView(String id, String name, String email, String authentication, String issuer,
                             boolean canWrite, boolean admin, boolean projectSharing) {
    }

    /** A user known to the server (signed in at least once), as offered when sharing a project. */
    public record UserView(String id, String name, String email) {
    }

    /** One project membership; {@code role} is OWNER, EDITOR or VIEWER. */
    public record ProjectMemberView(String principalId, String name, String email, String role, String grantedBy,
                                    Instant grantedAt) {
    }

    /** Adds a user to a project or changes their role. */
    public record MemberGrant(@NotBlank @Size(max = 255) String principalId,
                              @NotBlank @Pattern(regexp = "(?i)OWNER|EDITOR|VIEWER") String role) {
    }

    /** Who stored a revision, when, and what it changed. */
    public record RevisionView(long revision, String authorId, String authorName, String summary, Instant at) {
    }

    /**
     * A review comment. Root comments are pinned to {@code componentId} (null: the whole project); replies carry the
     * root's ID in {@code parentId} and no component. {@code resolved} applies to the root's thread.
     */
    public record CommentView(UUID id, UUID projectId, UUID parentId, UUID componentId, String authorId,
                              String authorName, String body, Instant createdAt, Instant editedAt, boolean resolved,
                              String resolvedBy) {
    }

    /** A new comment: pinned to a component, to the project (both IDs null) or a reply ({@code parentId}). */
    public record NewComment(UUID componentId, UUID parentId, @NotBlank @Size(max = 4000) String body) {
    }

    /** Edits a comment's text (author only) and/or resolves or reopens its thread; null leaves a field unchanged. */
    public record CommentUpdate(@Size(min = 1, max = 4000) String body, Boolean resolved) {
    }

    /** A principal with the project open in at least one client. */
    public record PresentUser(String principalId, String name, int clients, Instant since) {
    }

    /** Who has a project open (heartbeats within the presence timeout) and its latest revision. */
    public record PresenceView(UUID projectId, long revision, List<PresentUser> users) {
    }

    public record Capability(String id, boolean available, String reason) {
    }

    public record ApiError(String code, String message, Long currentRevision) {
    }

    // ---- Transactional change sets (shared by desktop, REST and MCP) ----

    /**
     * Component, pin, net and trace selectors accept either a UUID or a human-readable form:
     * components by reference ({@code R1}), pins as {@code REF.PIN} using the pin number or name
     * ({@code Q1.B}), nets by name.
     */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "op")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = PlaceOp.class, name = "place_component"),
            @JsonSubTypes.Type(value = MoveOp.class, name = "move_component"),
            @JsonSubTypes.Type(value = SetPropertiesOp.class, name = "set_properties"),
            @JsonSubTypes.Type(value = SetReferenceOp.class, name = "set_reference"),
            @JsonSubTypes.Type(value = DeleteComponentOp.class, name = "delete_component"),
            @JsonSubTypes.Type(value = ConnectOp.class, name = "connect_pins"),
            @JsonSubTypes.Type(value = DisconnectOp.class, name = "disconnect_pin"),
            @JsonSubTypes.Type(value = RenameNetOp.class, name = "rename_net"),
            @JsonSubTypes.Type(value = RenameProjectOp.class, name = "rename_project"),
            @JsonSubTypes.Type(value = SyncBoardOp.class, name = "sync_board"),
            @JsonSubTypes.Type(value = PlaceFootprintOp.class, name = "place_footprint"),
            @JsonSubTypes.Type(value = UnplaceFootprintOp.class, name = "unplace_footprint"),
            @JsonSubTypes.Type(value = SetBoardOp.class, name = "set_board"),
            @JsonSubTypes.Type(value = RouteOp.class, name = "route"),
            @JsonSubTypes.Type(value = AddTraceOp.class, name = "add_trace"),
            @JsonSubTypes.Type(value = DeleteTraceOp.class, name = "delete_trace"),
            @JsonSubTypes.Type(value = DrawWireOp.class, name = "draw_wire"),
            @JsonSubTypes.Type(value = DeleteWireOp.class, name = "delete_wire"),
            @JsonSubTypes.Type(value = PlaceNetLabelOp.class, name = "place_net_label"),
            @JsonSubTypes.Type(value = DeleteNetLabelOp.class, name = "delete_net_label"),
            @JsonSubTypes.Type(value = DefinePartOp.class, name = "define_part"),
            @JsonSubTypes.Type(value = DeletePartOp.class, name = "delete_part"),
            @JsonSubTypes.Type(value = AddViaOp.class, name = "add_via"),
            @JsonSubTypes.Type(value = DeleteViaOp.class, name = "delete_via"),
            @JsonSubTypes.Type(value = AddZoneOp.class, name = "add_zone"),
            @JsonSubTypes.Type(value = DeleteZoneOp.class, name = "delete_zone"),
            @JsonSubTypes.Type(value = AutorouteOp.class, name = "autoroute"),
            @JsonSubTypes.Type(value = SetTraceLayerOp.class, name = "set_trace_layer"),
            @JsonSubTypes.Type(value = AddBoardTextOp.class, name = "add_board_text"),
            @JsonSubTypes.Type(value = UpdateBoardTextOp.class, name = "update_board_text"),
            @JsonSubTypes.Type(value = DeleteBoardTextOp.class, name = "delete_board_text"),
            @JsonSubTypes.Type(value = AddSheetOp.class, name = "add_sheet"),
            @JsonSubTypes.Type(value = RenameSheetOp.class, name = "rename_sheet"),
            @JsonSubTypes.Type(value = DeleteSheetOp.class, name = "delete_sheet"),
            @JsonSubTypes.Type(value = MoveToSheetOp.class, name = "move_to_sheet"),
            @JsonSubTypes.Type(value = MoveSheetSymbolOp.class, name = "move_sheet_symbol")})
    public sealed interface Operation permits PlaceOp, MoveOp, SetPropertiesOp, SetReferenceOp, DeleteComponentOp,
            ConnectOp, DisconnectOp, RenameNetOp, RenameProjectOp, SyncBoardOp, PlaceFootprintOp,
            UnplaceFootprintOp, SetBoardOp, RouteOp, AddTraceOp, DeleteTraceOp, DrawWireOp, DeleteWireOp,
            PlaceNetLabelOp, DeleteNetLabelOp, DefinePartOp, DeletePartOp, AddViaOp, DeleteViaOp, AddZoneOp,
            DeleteZoneOp, AutorouteOp, SetTraceLayerOp, AddBoardTextOp, UpdateBoardTextOp, DeleteBoardTextOp,
            AddSheetOp, RenameSheetOp, DeleteSheetOp, MoveToSheetOp, MoveSheetSymbolOp {
        /** True when the operation removes user data and may need explicit approval. */
        default boolean destructive() {
            return false;
        }
    }

    /** Rotation defaults to 0, properties to the definition defaults and sheet to the first sheet. */
    public record PlaceOp(@NotBlank String definitionId, @NotBlank @Size(max = 200) String reference,
                          double xMm, double yMm, Integer rotation, Map<String, String> properties,
                          UUID sheetId) implements Operation {
    }

    /** Omitted rotation keeps the current rotation. */
    public record MoveOp(@NotBlank String component, double xMm, double yMm, Integer rotation) implements Operation {
    }

    public record SetPropertiesOp(@NotBlank String component, @NotNull Map<String, String> properties)
            implements Operation {
    }

    public record SetReferenceOp(@NotBlank String component, @NotBlank @Size(max = 200) String reference)
            implements Operation {
    }

    public record DeleteComponentOp(@NotBlank String component) implements Operation {
        @Override
        public boolean destructive() {
            return true;
        }
    }

    /** Name may be omitted; an existing net keeps its name, a new one is named after the first pin. */
    public record ConnectOp(String name, @NotNull @Size(min = 2, max = 1000) List<@NotBlank String> pins)
            implements Operation {
    }

    public record DisconnectOp(@NotBlank String pin) implements Operation {
        @Override
        public boolean destructive() {
            return true;
        }
    }

    public record RenameNetOp(@NotBlank String net, @NotBlank @Size(max = 200) String name) implements Operation {
    }

    public record RenameProjectOp(@NotBlank @Size(max = 200) String name) implements Operation {
    }

    /** Places every physical component that is not yet on the board. */
    public record SyncBoardOp() implements Operation {
    }

    public record PlaceFootprintOp(@NotBlank String component, double xMm, double yMm, Integer rotation)
            implements Operation {
    }

    public record UnplaceFootprintOp(@NotBlank String component) implements Operation {
        @Override
        public boolean destructive() {
            return true;
        }
    }

    /** Omitted values keep the current board settings. */
    public record SetBoardOp(Double widthMm, Double heightMm, Double thicknessMm, Double clearanceMm)
            implements Operation {
    }

    /** Orthogonal route between two placed pads of the same net; layer defaults to top, width to 0.4 mm. */
    public record RouteOp(@NotBlank String from, @NotBlank String to, String layer, Double widthMm)
            implements Operation {
    }

    public record AddTraceOp(@NotBlank String net, String layer, Double widthMm,
                             @NotNull @Size(min = 2, max = 1000) List<@NotNull PointView> points) implements Operation {
    }

    public record DeleteTraceOp(@NotNull UUID traceId) implements Operation {
        @Override
        public boolean destructive() {
            return true;
        }
    }

    /**
     * Draws a schematic wire. {@code from}/{@code to} are optional pin selectors; a missing end is free and is the
     * first/last of {@code points} (for example a T on an existing wire of {@code net}). The pins and {@code net} are
     * connected as with connect_pins, so drawing between two pins also creates or merges their nets. Name applies
     * only when a new net is created. {@code sheet} (ID or name) places a wire with two free ends; otherwise the
     * wire is on the sheet of its pins.
     */
    public record DrawWireOp(String from, String to, String net, @Size(max = 1000) List<@NotNull PointView> points,
                             String name, String sheet) implements Operation {
        public DrawWireOp(String from, String to, String net, List<PointView> points, String name) {
            this(from, to, net, points, name, null);
        }
    }

    /** Removes wire graphics only; connectivity is unchanged. */
    public record DeleteWireOp(@NotNull UUID wireId) implements Operation {
        @Override
        public boolean destructive() {
            return true;
        }
    }

    /**
     * Labels a pin ({@code pin}) or a point ({@code xMm}/{@code yMm}) on {@code net} with {@code name}. The labelled
     * net is renamed to {@code name}, or merged into an existing net of that name, so equal labels connect pins
     * without wires, on the same or different sheets. An unconnected pin becomes a one-pin labelled net.
     * {@code sheet} (ID or name) is where a point label is shown; it defaults to the first sheet. {@code port} makes
     * the label a hierarchical port of a child sheet, shown as a sheet pin on its symbol in the parent.
     */
    public record PlaceNetLabelOp(@NotBlank @Size(max = 200) String name, String pin, String net, Double xMm,
                                  Double yMm, String sheet, Boolean port) implements Operation {
        public PlaceNetLabelOp(String name, String pin, String net, Double xMm, Double yMm, String sheet) {
            this(name, pin, net, xMm, yMm, sheet, null);
        }

        public PlaceNetLabelOp(String name, String pin, String net, Double xMm, Double yMm) {
            this(name, pin, net, xMm, yMm, null, null);
        }
    }

    /**
     * Adds an empty schematic sheet. Nets are project-wide: equal net labels connect pins across sheets. With a
     * {@code parent} (sheet ID or name) the sheet is a child drawn on the parent as a sheet symbol at
     * {@code xMm}/{@code yMm} (default 20, 20) sized {@code widthMm} x {@code heightMm} (default 30 x 20).
     */
    public record AddSheetOp(@NotBlank @Size(max = 200) String name, String parent, Double xMm, Double yMm,
                             Double widthMm, Double heightMm) implements Operation {
        public AddSheetOp(String name) {
            this(name, null, null, null, null, null);
        }

        public static AddSheetOp child(String name, String parent) {
            return new AddSheetOp(name, parent, null, null, null, null);
        }
    }

    /** Moves/resizes a child sheet's symbol on its parent; omitted values are kept. */
    public record MoveSheetSymbolOp(@NotBlank String sheet, Double xMm, Double yMm, Double widthMm, Double heightMm)
            implements Operation {
    }

    /** {@code sheet} is a sheet ID or name. */
    public record RenameSheetOp(@NotBlank String sheet, @NotBlank @Size(max = 200) String name) implements Operation {
    }

    /**
     * Deletes a sheet and its nested child sheets with their components and the wires and labels drawn on them; the
     * last root sheet cannot be deleted.
     */
    public record DeleteSheetOp(@NotBlank String sheet) implements Operation {
        @Override
        public boolean destructive() {
            return true;
        }
    }

    /** Moves components to a sheet; nets are kept, wires attached to the moved pins are removed. */
    public record MoveToSheetOp(@NotNull @Size(min = 1, max = 5000) List<@NotBlank String> components,
                                @NotBlank String sheet) implements Operation {
    }

    /** Removes a label; a net left with one pin and no labels is removed. */
    public record DeleteNetLabelOp(@NotNull UUID labelId) implements Operation {
        @Override
        public boolean destructive() {
            return true;
        }
    }

    /** Creates or replaces a project part; existing instances are re-pinned to the new definition. */
    public record DefinePartOp(@NotNull @Valid PartSpec part) implements Operation {
    }

    /** Removes an unused project part. Fails with PART_IN_USE while instances exist. */
    public record DeletePartOp(@NotBlank String partId) implements Operation {
        @Override
        public boolean destructive() {
            return true;
        }
    }

    /** A through via on a net; diameter defaults to 0.8 mm and drill to 0.4 mm. */
    public record AddViaOp(@NotBlank String net, double xMm, double yMm, Double diameterMm, Double drillMm)
            implements Operation {
    }

    public record DeleteViaOp(@NotNull UUID viaId) implements Operation {
        @Override
        public boolean destructive() {
            return true;
        }
    }

    /**
     * A copper pour on {@code net} bounded by the {@code outline} polygon; layer defaults to bottom and clearance to
     * 0.3 mm (never less than the board clearance). The fill is recomputed on every change.
     */
    public record AddZoneOp(@NotBlank String net, String layer,
                            @NotNull @Size(min = 3, max = 1000) List<@NotNull PointView> outline, Double clearanceMm)
            implements Operation {
    }

    public record DeleteZoneOp(@NotNull UUID zoneId) implements Operation {
        @Override
        public boolean destructive() {
            return true;
        }
    }

    /**
     * Routes the unrouted connections of {@code nets} (all nets when empty) on both layers with vias. Width defaults
     * to 0.4 mm, via diameter to 0.8 mm and drill to 0.4 mm. Connections that cannot be routed are reported in the
     * change list and left as airwires.
     */
    public record AutorouteOp(@Size(max = 1000) List<@NotBlank String> nets, Double widthMm, Double viaDiameterMm,
                              Double viaDrillMm) implements Operation {
    }

    /**
     * Moves traces to the {@code top} or {@code bottom} copper layer: either the listed {@code traces} (IDs) or every
     * trace of {@code net}. Existing vias are kept; check the design rules for connections that now need a via.
     */
    public record SetTraceLayerOp(@Size(max = 10_000) List<@NotNull UUID> traces, String net, @NotBlank String layer)
            implements Operation {
    }

    /**
     * Silkscreen text centred on ({@code xMm}, {@code yMm}); layer (silkscreen side) defaults to top, height to
     * 1.5 mm and rotation to 0. Printable ASCII, up to 100 characters; bottom-side text is mirrored.
     */
    public record AddBoardTextOp(@NotBlank @Size(max = 100) String text, String layer, double xMm, double yMm,
                                 Double heightMm, Integer rotation) implements Operation {
    }

    /** Changes the given fields of a board text; null fields are kept. */
    public record UpdateBoardTextOp(@NotNull UUID textId, @Size(max = 100) String text, String layer, Double xMm,
                                    Double yMm, Double heightMm, Integer rotation) implements Operation {
    }

    public record DeleteBoardTextOp(@NotNull UUID textId) implements Operation {
        @Override
        public boolean destructive() {
            return true;
        }
    }

    public record ChangeSet(@PositiveOrZero long expectedRevision,
                            @NotNull @Size(min = 1, max = 500) List<@NotNull @Valid Operation> operations) {
    }

    public record CreatedObject(String kind, String label, UUID id) {
    }

    /**
     * Preview returns the would-be snapshot and diagnostics without persisting; apply persists all operations as a
     * single revision or none of them. IDs created in a preview are illustrative and differ from those of apply.
     */
    public record ChangeResult(UUID projectId, long baseRevision, long revision, boolean applied,
                               List<String> changes, List<CreatedObject> created, List<Diagnostic> diagnostics,
                               Snapshot snapshot) {
    }

    // ---- Undo / redo ----

    public record HistoryStep(@PositiveOrZero long expectedRevision) {
    }

    /**
     * Undo and redo restore an earlier document as a new revision, so they are ordinary, revision-checked edits
     * shared by every client of the project. {@code undoRevision}/{@code redoRevision} name the revision whose
     * content would be restored.
     */
    public record HistoryView(UUID projectId, long revision, boolean canUndo, boolean canRedo, Long undoRevision,
                              Long redoRevision) {
    }

    // ---- Simulation ----

    public record SwitchEventView(@NotBlank String reference, double timeS, @NotBlank String state) {
    }

    /**
     * analysis is {@code op}, {@code transient} (requires stopTimeS and timeStepS), {@code ac} (small-signal sweep
     * from startFrequencyHz to stopFrequencyHz, default 1 Hz-1 MHz at 20 points per decade, with a 1 V stimulus on
     * acSource, default the first voltage source) or {@code logic} (event-driven digital simulation; requires
     * stopTimeS, ignores timeStepS and zeroInitialConditions).
     */
    public record SimulationRequest(@NotBlank String analysis, Double stopTimeS, Double timeStepS,
                                    Boolean zeroInitialConditions,
                                    @Size(max = 100) List<@NotNull @Valid SwitchEventView> switchEvents,
                                    @Size(max = 64) String acSource, Double startFrequencyHz,
                                    Double stopFrequencyHz, Integer pointsPerDecade) {
        public SimulationRequest(String analysis, Double stopTimeS, Double timeStepS, Boolean zeroInitialConditions,
                                 List<SwitchEventView> switchEvents) {
            this(analysis, stopTimeS, timeStepS, zeroInitialConditions, switchEvents, null, null, null, null);
        }

        public static SimulationRequest ac(String acSource, double startFrequencyHz, double stopFrequencyHz,
                                           int pointsPerDecade) {
            return new SimulationRequest("ac", null, null, null, null, acSource, startFrequencyHz, stopFrequencyHz,
                    pointsPerDecade);
        }
    }

    /** A net level change; level is {@code 0}, {@code 1}, {@code X} (unknown) or {@code Z} (undriven). */
    public record LogicTransitionView(double timeS, String level) {
    }

    /**
     * Analog analyses fill voltages, currents and series; the logic analysis fills {@code logicLevels} (final level
     * per net) and {@code logicSeries} (transitions per net, starting at t = 0) and leaves the analog fields empty.
     * The AC analysis fills nodeVoltages with the DC operating point it linearised around, names the stimulus in
     * {@code acSource} and reports per-net {@code magnitudeDb} (20 log10 of the response to 1 V, i.e. the transfer
     * function) and {@code phaseDeg} at each of {@code frequencyHz}.
     */
    public record SimulationReport(UUID projectId, long revision, String analysis, String engine, String models,
                                   Map<String, Double> nodeVoltages, Map<String, Map<String, Double>> pinCurrents,
                                   Map<String, Double> componentPower, List<Double> time,
                                   Map<String, List<Double>> voltageSeries, Map<String, List<Double>> currentSeries,
                                   Map<String, String> logicLevels,
                                   Map<String, List<LogicTransitionView>> logicSeries,
                                   List<String> warnings, List<Diagnostic> diagnostics, String acSource,
                                   List<Double> frequencyHz, Map<String, List<Double>> magnitudeDb,
                                   Map<String, List<Double>> phaseDeg) {
        public SimulationReport(UUID projectId, long revision, String analysis, String engine, String models,
                                Map<String, Double> nodeVoltages, Map<String, Map<String, Double>> pinCurrents,
                                Map<String, Double> componentPower, List<Double> time,
                                Map<String, List<Double>> voltageSeries, Map<String, List<Double>> currentSeries,
                                Map<String, String> logicLevels, Map<String, List<LogicTransitionView>> logicSeries,
                                List<String> warnings, List<Diagnostic> diagnostics) {
            this(projectId, revision, analysis, engine, models, nodeVoltages, pinCurrents, componentPower, time,
                    voltageSeries, currentSeries, logicLevels, logicSeries, warnings, diagnostics, null, List.of(),
                    Map.of(), Map.of());
        }
    }

    // ---- Live simulation (server-side loop, clients poll frames) ----

    /**
     * Starts a live session on the project's current revision. timeStepS defaults to 10 us; timeScale is simulated
     * seconds per wall-clock second (default 0.01, i.e. 100x slow motion); paused sessions advance only on step.
     */
    public record LiveStart(Double timeStepS, Double timeScale, Boolean zeroInitialConditions, Boolean paused) {
    }

    /**
     * An interaction with a running circuit. action: {@code toggle} (switch or logic input), {@code press}/{@code
     * release} (push button or switch), {@code open}/{@code close} (switch) or {@code high}/{@code low} (logic input).
     */
    public record LiveInput(@NotBlank @Size(max = 64) String reference, @NotBlank String action) {
    }

    /**
     * action: {@code pause}, {@code resume}, {@code step} (advance stepS simulated seconds, default one time step,
     * also when paused) or {@code speed} (set timeScale).
     */
    public record LiveControl(@NotBlank String action, Double timeScale, Double stepS) {
    }

    /** active = lit, closed, pressed, sounding or high; level = LED brightness 0..1 or a probe's measured value. */
    public record LivePartView(String reference, String kind, boolean active, double level, String text) {
    }

    public record LiveAlertView(String reference, String severity, String code, String message) {
    }

    /** type: started, input, on, off, alert, alert-cleared or error. */
    public record LiveEventView(long seq, double timeS, String reference, String type, String message) {
    }

    /** One waveform point; values follow the frame's traces order. */
    public record LiveSampleView(long seq, double timeS, List<Double> values) {
    }

    /**
     * The latest state of a live session plus the events and samples after the poll's cursors; pass lastEvent and
     * lastSample back as sinceEvent/sinceSample on the next poll. status is running, paused, error or stale (the
     * project changed since the session started; restart it to pick up the edit).
     */
    public record LiveFrame(UUID sessionId, UUID projectId, long revision, String status, String message,
                            double timeScale, double timeStepS, double simTimeS, long steps, boolean lagging,
                            long lastEvent, long lastSample, Map<String, Double> nodeVoltages,
                            Map<String, LivePartView> parts, List<LiveAlertView> alerts, List<LiveEventView> events,
                            List<String> traces, List<LiveSampleView> samples, List<String> warnings) {
    }

    public record LiveSessionView(UUID sessionId, UUID projectId, long revision, String status, double simTimeS,
                                  double timeScale) {
    }

    // ---- PCB and 3D assembly ----

    public record AirwireView(UUID netId, String netName, UUID fromPinId, String fromLabel, double fromXMm,
                              double fromYMm, UUID toPinId, String toLabel, double toXMm, double toYMm) {
    }

    public record BoardAnalysis(UUID projectId, long revision, List<PadView> pads, List<AirwireView> airwires,
                                List<Diagnostic> findings) {
    }

    /** Z is up from the top copper surface; the board spans {@code -thickness..0}. Rotation is about Z. */
    public record SolidView(String id, UUID ownerId, String label, String role, String shape, double xMm,
                            double yMm, double zMm, double sizeXMm, double sizeYMm, double sizeZMm,
                            double rotationDeg, String color) {
    }

    // ---- Manufacturing and SPICE ----

    public record FabricationFileView(String name, String mediaType, String content) {
    }

    /**
     * Gerber RS-274X layers (F_Cu, B_Cu, F_Mask, B_Mask, F_SilkS, Edge_Cuts), an Excellon drill file, a bill of
     * materials and a pick-and-place file, plus the current board findings so errors are visible before ordering.
     */
    public record FabricationView(UUID projectId, long revision, List<FabricationFileView> files,
                                  List<Diagnostic> findings) {
    }

    /** A SPICE netlist of the analog parts; warnings list parts that were approximated or left out. */
    public record SpiceView(UUID projectId, long revision, String netlist, List<String> warnings) {
    }

    /**
     * Printable 1:1 board artwork. layers: top-copper, bottom-copper, top-silk, bottom-silk, outline. mirror flips
     * left-right (toner transfer of the top side), negative inverts ink inside the board (negative photoresist),
     * drillHoles knocks out drill centres; marginMm defaults to 5.
     */
    public record ArtworkRequest(@NotNull @Size(min = 1, max = 5) List<@NotBlank String> layers, Boolean mirror,
                                 Boolean negative, Boolean drillHoles, Double marginMm) {
    }

    /** Paper millimetres, origin top-left, Y down. kind rect: x/y top-left; circle: x/y centre, width = diameter. */
    public record ArtworkShapeView(String kind, boolean clear, double xMm, double yMm, double widthMm,
                                   double heightMm, List<PointView> points) {
    }

    public record ArtworkView(UUID projectId, long revision, List<String> layers, boolean mirror, boolean negative,
                              double widthMm, double heightMm, double boardWidthMm, double boardHeightMm,
                              List<ArtworkShapeView> shapes, String svg) {
    }

    /**
     * A board file in a standard format: kicad (.kicad_pcb), dxf, ipc356 (IPC-D-356A netlist), gbrjob (Gerber job)
     * or fabrication-zip (every fabrication file). Binary content (the zip) is base64 encoded.
     */
    public record BoardExportView(UUID projectId, long revision, String format, String fileName, String mediaType,
                                  boolean base64, String content) {
    }

    /** A KiCad .kicad_pcb whose layout is applied to the project, matching footprints by reference and nets by name. */
    public record KiCadImport(long expectedRevision, @NotBlank @Size(max = 20_000_000) String content) {
    }

    public record KiCadImportResult(ChangeResult result, int placements, int traces, int vias, int zones, int texts,
                                    List<String> warnings) {
    }

    /** Name defaults to the netlist title line. */
    public record SpiceImport(@Size(max = 200) String name, @NotBlank @Size(max = 1_048_576) String netlist) {
    }

    public record SpiceImportResult(Snapshot snapshot, List<String> warnings) {
    }

    public record AssemblyView(UUID projectId, long revision, double boardWidthMm, double boardHeightMm,
                               double boardThicknessMm, double maxHeightMm, List<SolidView> solids,
                               List<Diagnostic> findings) {
    }
}
