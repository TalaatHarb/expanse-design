# MCP and security boundary

The `expanse-mcp` executable uses the official MCP Java SDK, not a custom
JSON-RPC implementation. Its only transport is stdio. The SDK negotiates the
stdio protocol (currently `2024-11-05` in the pinned SDK); capabilities must not
claim support for newer protocol features merely because the SDK contains other
transport implementations.

Every tool calls the same authenticated REST interface used by JavaFX.
Controllers delegate to shared application services. There are no direct
database, filesystem, shell, or engine operations in the bridge.

Tools are registered according to a policy (`McpPolicy`): read tools are always
present; editing tools need `expanse.mcp.allow-mutations=true` (default); delete
tools and destructive operations inside change sets need
`expanse.mcp.allow-destructive=true` (default false). Each tool carries MCP
annotations (`readOnlyHint`, `destructiveHint`, `idempotentHint`,
`openWorldHint=false`) so clients can ask for approval appropriately.

Preview-bound approvals: `project.preview_changes` returns a `previewToken`, an
HMAC (per-bridge random key) of the project id, `expectedRevision` and the
canonical operation list. `project.apply_changes` rejects a change set that
contains destructive operations with `POLICY_DENIED` unless it carries the token
of an identical preview, so the agent must show the user exactly what will be
removed before applying it. A stale revision or any changed operation
invalidates the token. `expanse.mcp.require-preview=true` (default false)
extends the preview-then-apply step to every `project.apply_changes` call.

| Kind | Tools |
| --- | --- |
| Read (29) | design.get_capabilities, design.whoami, project.list_members, user.search, project.list, project.list_samples, project.get_summary, project.get_snapshot, schematic.list_components, schematic.get_component, schematic.list_nets, schematic.get_net, library.search_components, parts.list, design.get_violations, simulation.run, pcb.get_board, pcb.get_analysis, assembly.get_scene, assembly.check, project.get_history, project.preview_changes, pcb.export_fabrication, pcb.export_artwork, pcb.export_file, simulation.export_spice, project.list_revisions, comment.list, project.get_presence |
| Live session (5) | simulation.live_start, simulation.live_state (read-only), simulation.live_input, simulation.live_control, simulation.live_stop |
| Edit (23) | project.create, project.create_from_sample, project.apply_changes, schematic.place_component, schematic.move_component, schematic.connect_pins, schematic.set_properties, schematic.draw_wire, schematic.place_net_label, parts.define, pcb.sync_board, pcb.place_footprint, pcb.route, pcb.add_via, pcb.add_zone, pcb.autoroute, pcb.set_trace_layer, pcb.add_text, project.import_spice, project.undo, project.redo, comment.add, comment.update |
| Destructive (6) | schematic.delete_component, project.delete, pcb.import_kicad, comment.delete, project.share, project.unshare |

Tool input schemas are generated with the registrations and reject unknown
arguments. Components, pins and nets accept UUIDs or readable selectors (`R1`,
`Q1.B`, net names). `project.preview_changes`/`project.apply_changes` take an
`operations` array whose `oneOf` schema is derived from the shared
`ApiModels.Operation` subtypes, so REST, desktop and MCP cannot drift. Every edit
requires `expectedRevision`; a stale revision fails with `REVISION_CONFLICT` and
nothing is applied. Change results omit the full snapshot unless
`includeSnapshot` is true; `simulation.run` (`op`, `transient`, `ac` or `logic`; `ac` takes `acSource`, `startFrequencyHz`, `stopFrequencyHz` and `pointsPerDecade`)
down-samples waveforms and truncates logic transition lists (`maxPoints`,
default 200), naming truncated nets in the warnings. Live tools work on
server-side sessions (`/api/v1/live`), are exposed in every policy because they
never change the stored design (only `live_state` is `readOnlyHint`), and
`simulation.live_state` thins samples to `maxSamples` (default 50). For
reproducible experiments an agent starts paused, applies inputs and advances
with `live_control action=step`. Project-derived responses include the source revision. Errors use
`isError` with stable codes: `POLICY_DENIED`, `INVALID_ARGUMENT`,
`SERVER_UNAVAILABLE`, or the server's API error code.
Wires are drawing objects: `schematic.draw_wire` (and the `draw_wire` operation)
draws a polyline from a pin or a free point on a net to a pin or a free point,
connecting the end pins as a side effect, so connectivity is always the net's pin
membership. `schematic.place_net_label` (and `place_net_label`) labels a pin or
a free point with a net name; a pin labelled with an existing net's name joins
that net, so labels connect pins without wires (`delete_net_label` is
destructive and never disconnects pins). Schematics can have several sheets:
the `add_sheet`, `rename_sheet`, `move_to_sheet` and `delete_sheet` (destructive)
operations manage them, and `schematic.draw_wire`/`schematic.place_net_label`
take an optional `sheet` (ID or name) for free-ended wires and point labels.
Nets are project-wide, so equal labels on different sheets connect.
`add_sheet` with a `parent` creates a child sheet drawn on the parent as a sheet
symbol (`xMm`, `yMm`, `widthMm`, `heightMm`; `move_sheet_symbol` moves or resizes
it), and `delete_sheet` removes the whole subtree. A label placed with
`port=true` on a child sheet is a hierarchical port and appears as a sheet pin
(`SheetView.pins`); connect the parent with `draw_wire` from a pin with
`net=<port net>`. The validator warns `SCH_PORT_UNCONNECTED` for ports with
nothing outside the child's subtree.
`parts.define` creates or updates a project part (`project.` ID
prefix): `generic` parts are boxes ignored by simulation, while parts of a
built-in kind must keep that kind's pin numbers and parameters and simulate like
it. An optional `symbol` draws the part (`line`/`rect`/`circle`/`text` shapes in
mm) and must place every pin exactly once; without it the kind's built-in symbol
is used. Redefining a placed part updates its instances in the same revision;
`delete_part` (destructive) fails with `PART_IN_USE` while instances exist.
`project.undo`/`project.redo` restore earlier document states as new revisions,
so they also need `expectedRevision`; `project.get_history` reports what can be
undone or redone. `pcb.autoroute` routes unrouted connections (optionally only
named nets) with traces and vias in one revision and lists what it could not
route; zones are re-filled whenever the board is read. `pcb.export_fabrication`
returns Gerber/Excellon/CSV file contents (`includeContent=false` for names and
sizes only) plus DRC findings. `pcb.export_artwork` renders chosen layers as a
1:1 SVG for home etching (`mirror`, `negative`, `drillHoles`, `marginMm`) and
returns the SVG with a shape count (`includeShapes=true` adds the primitives). `pcb.export_file` returns the board as `kicad`, `dxf`, `ipc356`, `gbrjob` or
`fabrication-zip` (base64) content, or the 3D assembly as `stl` (binary, base64), `obj` or its `mtl` materials, or only its size with `includeContent=false`.
`pcb.import_kicad` replaces the placements, copper, zones and silk text of the
project with a `.kicad_pcb` layout (matched by reference and net name) in one
undoable revision and returns the import warnings. `delete_via`/`delete_zone` are destructive
operations available through `project.apply_changes`.
`pcb.set_trace_layer` moves explicit traces or every trace of one net to `top`
or `bottom`; `pcb.add_text` places silkscreen text (bottom text is mirrored).
`update_board_text` and the destructive `delete_board_text` are change-set
operations. `pcb.get_board` returns each text's plotted strokes. `project.list_samples`
and `project.create_from_sample` expose the built-in sample circuits, each
created as a new, fully laid-out project.

## Credentials and deployment

- The REST server binds to loopback by default and requires an explicitly
  configured owner token (token mode) or an identity provider (OAuth2 mode, see
  [security.md](security.md)); there is no default password or unauthenticated API.
- Against an OAuth2-mode server the bridge authenticates as a service account
  with client credentials (`EXPANSE_AUTH_MODE=client-credentials`,
  `EXPANSE_AUTH_ISSUER_URI`, `EXPANSE_AUTH_CLIENT_ID`, `EXPANSE_AUTH_CLIENT_SECRET`);
  access tokens are cached in memory and renewed before they expire.
  `design.whoami` reports the identity the server sees.
- In local mode without a configured token, the desktop generates a random
  64-hex owner token once, stores it in `<data dir>/local-api-token` (owner-only
  permissions on POSIX) and passes it to its server child. The headless server
  and the MCP bridge never generate tokens; copy this file's value to the bridge.
- An optional distinct reader token can perform GET requests, previews and
  simulations but cannot apply changes, import or delete. Give the bridge the
  reader token when the agent should only inspect.
- Both client launchers reject non-loopback HTTP endpoints; remote endpoints
  require HTTPS. Redirect following and automatic mutation retries are disabled.
- Credentials belong in environment variables or an external secret store, not
  project files, version control, or MCP tool arguments.
- Server logs identify caller role, action, project/revision where applicable,
  and mutation outcome without logging authorization headers or project contents.
  Logs are operational audit evidence, not an immutable compliance audit trail.
- MCP logs go to stderr, with the Spring banner disabled. Stdout is protocol only.
- Local mode stops only its own server child; it never terminates another
  application by process name. A pre-existing server is not owned by the desktop.

In token mode the tokens identify **owner** and **reader**, not individual users;
OAuth2 mode identifies individual users and service accounts by their subject.
There is no multi-tenant isolation, per-project ACL, token rotation UI or rate
limiting yet. Do not expose this development server directly to an
untrusted network. A remote deployment needs TLS termination, access controls,
protected DB backups, appropriate OS permissions on local state, and independent
deployment review.

## Mutations

Implemented safeguards: typed all-or-nothing change sets with preview, preview-bound approval
tokens for destructive (or, by policy, all) change sets, expected
revision checks (optimistic concurrency shared with the desktop), policy-gated
tool registration, destructive-operation flags, server-side authorization (the
reader token cannot apply), and operational audit logging of caller role,
project, revision and outcome.

Every revision's document is stored, so `project.undo`/`project.redo` revert
any MCP edit as a new revision.

Still open: persisted change events,
per-user identities, and an independent MCP client acceptance journey on Windows
and Linux. Cancellation/progress, resources, prompts and Streamable HTTP are not
implemented.