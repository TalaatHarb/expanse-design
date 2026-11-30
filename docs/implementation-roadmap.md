# Implementation roadmap

The 1,806-line product plan is the product baseline, not a claim that every
capability is implemented. This roadmap records the initial implementation scope
without changing that user-authored plan.

## R0a: implemented technical foundation

- [x] Maven reactor with separate domain/DTO, feature logic, persistence,
  shared HTTP API, web controllers, OpenFeign connector, server, desktop, and MCP.
- [x] Spring dependency injection in all runtime composition roots.
- [x] Desktop local-server startup/readiness/ownership and explicit remote mode.
- [x] Version `0.1` canonical JSON, strict decoding, published schema and fixture.
- [x] Project/sheet/component/pin/net identities and pinned definition snapshots.
- [x] Required-pin diagnostics; explicit net membership and deterministic merging.
- [x] H2 file storage, PostgreSQL configuration, Flyway, atomic revision checks.
- [x] JavaFX creation/reopening, placement, pin selection, connectivity guides,
  validation, asynchronous requests, JSON import/export with backup.
- [x] Ten read-only SDK-based stdio MCP tools through the same server API.
- [x] Owner/reader credentials, loopback defaults, strict remote HTTPS connector.
- [x] Windows/Linux Java 21/25 CI definitions and opt-in PostgreSQL contract.
- [x] Release workflow on `v*` tags: headless server and MCP JARs, per-OS
  client + embedded local-server JARs (`bundle-local-server` profile), a
  jpackage Windows portable zip smoke-tested in capture mode, a smoke-tested
  multi-arch server Docker image on GHCR, and checksums.
- [x] Zero-configuration local runtime: generated owner token in the data
  directory and embedded server extraction, both covered by `LocalServerTest`.

## R0c: implemented all-parts vertical slice (schema 0.2)

- [x] Eleven built-in kinds (R, L, C, DC source, power rail, ground, SPST switch,
  NPN, PNP, NMOS, PMOS) with parameters, footprints and 3D bodies.
- [x] Schema 0.2 with board data; 0.1 documents migrate on read preserving IDs.
- [x] One transactional change-set engine (16 operation types, preview/apply,
  readable selectors) shared by desktop, REST and MCP.
- [x] Electrical rule checks per kind (floating gates/bases, shorted parts,
  missing ground/source).
- [x] MNA simulator: DC operating point and transient with switch events.
- [x] Logic: virtual gates (AND/OR/NAND/NOR/XOR/NOT), constant and clock sources,
  sample 74HC00/04/08/32/86/74 DIP-14 ICs with footprints and bodies; behavioural
  analog models, event-driven four-state `logic` analysis, logic ERC, desktop
  symbols and timing diagram, MCP `simulation.run` with `analysis=logic`.
- [x] PCB: sync, placement, two-layer orthogonal routing, ratsnest, DRC.
- [x] 3D assembly: parametric bodies, collisions/overhang, JavaFX 3D viewer with
  Oracle's camera rig and an orthographic ParallelCamera; STL/OBJ overlay import behind a `ModelImporter` interface.
- [x] Desktop: tabbed schematic/simulation/PCB/3D editors; New/Open/Save/Save As
  with dirty tracking, conflict reload and file-vs-server choices on open.
- [x] MCP: 27 annotated tools gated by `McpPolicy` (read, edit, destructive).
- [x] Capture mode (`expanse.desktop.capture-dir`) for screenshot-based checks.

## R0d: implemented undo/redo, wire graphics and project parts (schema 0.3)

- [x] Undo/redo: every revision's document is kept (`project_revisions`, Flyway
  V2); undo/redo restore an earlier state as a new revision, so clients see it
  like any edit. REST `/history`, `/history/undo`, `/history/redo`; MCP
  `project.get_history`, `project.undo`, `project.redo`; desktop Edit menu.
- [x] Schema 0.3: nets carry drawn wires (pin or free ends plus bend points) and
  projects carry custom part definitions; 0.2 documents migrate losslessly.
- [x] Wire graphics: `draw_wire`/`delete_wire` operations, tees onto existing
  wires, wires kept through net merges and removed with their pins; desktop
  bends, orthogonal elbows, junction dots, wire selection/deletion and dashed
  lines for pins not yet reached by wires. Connectivity stays pin membership.
- [x] Part editor: `define_part`/`delete_part` operations (`PART_IN_USE`), MCP
  `parts.list`/`parts.define`; `generic` parts (box symbol, ignored by
  simulation with a warning) or parts compatible with a built-in kind's model;
  redefinition updates placed instances (pins by number, values kept when
  valid, board placement dropped if the part becomes virtual). Desktop dialog
  with pins/parameters/pads text forms, DIP/SIP pad generator, courtyard and 3D
  body; project parts lead the palette.
- [x] Change engine now has 20 operation types; MCP has 33 tools.

## R0e: implemented tooling, health and settings

- [x] Lombok (`@Slf4j`, `@RequiredArgsConstructor`, fluent `@Getter`) and a
  MapStruct `DesignViewMapper` replacing hand-written domain-to-DTO mapping;
  processors configured in the parent POM, Lombok excluded from runtime jars.
- [x] Server Actuator: anonymous `/actuator/health` (status only, liveness and
  readiness groups) and `/actuator/info`; all other actuator endpoints denied.
- [x] springdoc-openapi: `/v3/api-docs` and `/swagger-ui.html` with the bearer
  scheme and a discriminator mapping for every change-set `op`.
- [x] Desktop health dot (5 s polling, tooltip, click for settings) and
  *File > Settings* (mode, URL, token, data directory) persisted to
  `settings.properties` below CLI/env precedence, with in-place reconnect and
  rollback, and a settings prompt instead of a failed launch.

## R0f: implemented editing UX, more parts and GUI journeys (schema 0.4)

- [x] Diode, LED and op-amp parts in the library, simulator (Shockley diode/LED,
  tanh-limited open-loop op-amp to its rails), validation, symbols,
  footprints and 3D bodies.
- [x] Schema 0.4 net labels: `place_net_label`/`delete_net_label` operations
  (22 operation types), MCP `schematic.place_net_label` (34 tools), 0.3
  migration; desktop Label tool, label flags, rename/delete.
- [x] Desktop multi-select (box, Shift/Ctrl-click, Select all), group
  move/rotate/delete, cut/copy/paste/duplicate keeping internal nets, labels and
  wires with renumbered references; Space/middle-drag pan.
- [x] Automated TestFX/Monocle GUI journeys against the real local server:
  build/simulate/save/reopen, undo/redo, net labels, group editing.

## R0g: implemented copper, autorouting, fabrication and SPICE (schema 0.5)

- [x] Schema 0.5 vias and copper zones on the board (0.4 migration adds empty
  lists); zones are filled on demand around foreign copper with clearance, and
  vias join both layers for connectivity and DRC.
- [x] Grid A* autorouter (45° moves, turn and via costs) on both layers
  honouring board clearance; reports unrouted connections.
- [x] Fabrication export: Gerber RS-274X copper/mask/silkscreen/outline, Excellon
  drill, BOM and pick-and-place CSV, with DRC findings.
- [x] SPICE netlist export (`.op` deck, device models, warnings for approximated
  parts) and import (R/C/L/V/D/Q/M) into a new laid-out project.
- [x] Operations `add_via`, `delete_via`, `add_zone`, `delete_zone`,
  `autoroute` (27 operation types); REST `fabrication`, `spice`, `import-spice`;
  MCP `pcb.add_via`, `pcb.add_zone`, `pcb.autoroute`, `pcb.export_fabrication`,
  `simulation.export_spice`, `project.import_spice` (40 tools).
- [x] Desktop PCB tools (Autoroute, Via, Zone, Pour board, net picker, via/zone
  rendering and deletion), File menu SPICE import/export and fabrication export;
  GUI journey covering layout, autoroute, pour, fabrication, SPICE and 3D.

## R0h: implemented PCB layers, silkscreen text and sample projects (schema 0.6)

- [x] Schema 0.6 board silkscreen texts (0.5 migration adds an empty list);
  built-in stroke font (printable ASCII), mirrored bottom text, off-board
  silkscreen warning.
- [x] Fabrication: F_SilkS (courtyards, reference designators, top text) and
  B_SilkS (bottom text) Gerbers, 10 files in total.
- [x] Operations `set_trace_layer` (traces or a whole net), `add_board_text`,
  `update_board_text`, `delete_board_text` (31 operation types); MCP
  `pcb.set_trace_layer`, `pcb.add_text`, `project.list_samples`,
  `project.create_from_sample` (44 tools).
- [x] Five (now six, see R0i) built-in sample projects (REST `GET /api/v1/samples`,
  `POST /api/v1/samples/{id}/projects`), seeded into an empty store at server
  start (`expanse.samples.seed`, default true); each validates, simulates and
  is fully routed with a ground pour and silkscreen.
- [x] Desktop layers panel (show/hide copper, silkscreen, vias, ratsnest; active
  layer on top; hidden objects not pickable), *Flip layer*, *Move net to layer*,
  text tool with drag/edit/delete, *File > New from sample...*; GUI journey.

## R0i: implemented flip-flops, 555 timer and op-amp feedback fixes

- [x] Flip-flops and latches: virtual D, JK, T flip-flops and SR latch
  (`logic-dff`, `logic-jkff`, `logic-tff`, `logic-srlatch`) and the 74HC107
  dual negative-edge JK flip-flop with clear, in the logic analysis and the
  analog simulator; flip-flop units can trigger on the falling edge.
- [x] 555 timer (`timer-555`, DIP-8): behavioural analog model (5k/10k CTRL
  divider, THR/TRIG comparators with set priority, RESET below 0.7 V with a
  100k pull-up, 10 ohm OUT and DIS switches) checked against the astable
  frequency 1.44 / ((RA + 2 RB) C); symbols for the new kinds (DIP-8 layout).
- [x] Op-amp feedback investigation: negative feedback (followers, inverting
  and non-inverting amplifiers, active filters, log amps) already worked.
  Integrators failed with `SIM_NO_CONVERGENCE` once the output saturated
  (the Newton Jacobian floor made the iteration crawl), and positive-feedback
  circuits (Schmitt triggers, relaxation oscillators) sat on their unstable
  0 V equilibrium. The solver now fades the Jacobian floor during long Newton
  runs and regenerates op-amps found in their linear region to the rail they
  lean toward when that rail is self-consistent, so integrators ramp,
  saturate and recover and relaxation oscillators oscillate at
  2RC ln(1 + 2 R1/R2).
- [x] Sixth sample project: 555 blinker with a 74HC107 divide-by-two.

## R0j: implemented live (interactive) simulation

- [x] Phase 1, engine and API: `LiveSimulation` (incremental transient with
  runtime switch/push-button/logic-input changes, events, samples, part states,
  alerts for LED overcurrent, resistor overpower, source overcurrent and short
  circuits), `LiveSimulationService` (server game loop, sessions, pause/resume/
  step/speed, idle expiry, stale detection), REST `POST /api/v1/projects/{id}/live`,
  `GET /api/v1/live`, `GET /api/v1/live/{id}` (polling with cursors),
  `POST .../input`, `POST .../control`, `DELETE /api/v1/live/{id}`; Feign client;
  capability `simulation.live`; read tokens may run live sessions.
- [x] Phase 2, interactive parts: push button, buzzer and voltage/current/logic
  probes across domain, schema 0.6, library (39 parts), analog/logic
  simulators, SPICE export and desktop symbols; seventh sample
  "Interactive live demo".
- [x] Phase 3, desktop and MCP: *Run live* (F10) with pause/step/speed, 10 Hz
  polling on a private thread, clickable switches/inputs and hold-to-press
  buttons, LED glow, buzzer waves, voltage-coloured wires and net read-outs,
  probe tags, alert badges, a rolling scope and event log; automatic restart
  after edits. MCP `simulation.live_start/state/input/control/stop` (49 tools).
  Engine, service, Feign contract, MCP and GUI journey tests.

## R0k: implemented image export and printable PCB artwork

- [x] `ArtworkRenderer`: selected layers (top/bottom copper, top/bottom silk,
  outline) as 1:1 primitives and SVG with mirror, negative, drill centre marks and
  margin; REST `POST /api/v1/projects/{id}/artwork` (read tokens allowed), Feign,
  capability `pcb.artwork`, MCP `pcb.export_artwork` (50 tools).
- [x] Desktop artwork dialog with toner transfer / photoresist presets, live
  preview, 1:1 vector printing (portrait or landscape, refuses to shrink), SVG
  and DPI-tagged PNG export.
- [x] PNG export of the full schematic, simulation charts/timing diagrams and the
  live scope.
- [x] Renderer unit test, Feign and MCP contract tests and a GUI journey that
  checks the exported files.

## R0l: implemented standard PCB exchange formats

- [x] `KiCadExporter` (KiCad 8 `.kicad_pcb`: nets, footprints with pads, tracks,
  vias, zones, outline, silkscreen text) and `KiCadImporter` on a small
  `SExpression` parser: placements by reference (90-degree snapping), tracks and
  arcs joined into traces, vias, zones and silk text by net name, outline origin;
  unsupported content becomes warnings. Exported boards round-trip exactly.
- [x] `DxfExporter` (R12, one layer per copper side, silk, outline and drills),
  `IpcD356Writer` (IPC-D-356A netlist), `GerberJobWriter` (Gerber X2 job file);
  fabrication output grows to 12 files and is also available as a deterministic zip.
- [x] REST `GET /api/v1/projects/{id}/exports/{format}` and
  `POST /api/v1/projects/{id}/import-kicad` (undoable, revision checked), Feign,
  capability `pcb.exchange`, MCP `pcb.export_file` (read) and `pcb.import_kicad`
  (destructive, 52 tools); desktop *File > Export board as* and *Import KiCad board layout...*.
- [x] Unit tests (round trip, foreign board import, DXF/zip well-formedness),
  Feign/MCP contract tests and a GUI journey exporting and re-importing a KiCad board.

## R0m: implemented visual polish, silkscreen legend and 3D model export

- [x] Ikonli Material Design 2 icons on menu items, toolbar buttons and tabs
  (`Icons`, mapped by control text), symbol thumbnails in the part palette, a
  `workbench.css` accent stylesheet and a drawn application icon.
- [x] `FootprintLegend` (expanse-pcb): body graphics per footprint (courtyard,
  axial body and leads, cathode band, circles, TO-92, DIP notch, pin-1 dot, "+"
  marks) clipped clear of pads; used by Gerber silk, artwork, DXF, KiCad export,
  `PlacementView.legend` and the PCB view's top silkscreen layer.
- [x] `AssemblyMeshExporter` (expanse-assembly): closed outward-wound meshes for
  box/cylinder/axial solids, binary STL and OBJ + MTL; formats `stl`, `obj`, `mtl`
  on the board export endpoint and MCP `pcb.export_file`; desktop *Export model...*
  and *Save render...* (PNG snapshot of the 3D view).
- [x] Unit tests (legend clearance/rotation, mesh volume/orientation, STL/OBJ
  structure), server contract checks and a GUI journey exporting OBJ/STL/PNG.

## R0n: implemented release-gate features

- [x] Library: Zener diode (reverse breakdown), 78xx and LM317 regulators
  (TO-220, dropout-limited behavioural models) and 74HC02/14 ICs (44 parts).
- [x] Autosave/crash recovery: unsaved projects are copied every 30 s to the
  local data folder (`expanse.autosave.interval-seconds`) and offered for
  restore on the next start; saving or discarding removes the copy.
- [x] MCP approvals bound to previews: destructive change sets need the
  `previewToken` (HMAC of project, revision and operations) of an identical
  `project.preview_changes`; `expanse.mcp.require-preview` extends it to all.
- [x] Release supply chain: CycloneDX SBOM (JSON/XML) and grouped third-party
  licence notices attached to every release.
- [x] Accessibility: keyboard selection/nudging on the schematic, menu
  mnemonics, accessible roles/text/help on the schematic, PCB, scope and
  editor canvases; GUI journey for keyboard-only editing.
- [x] Multi-sheet schematics with global labels: `add_sheet`, `rename_sheet`,
  `move_to_sheet`, `delete_sheet` (35 operation types), sheet-aware wires and
  point labels, sheet selector/menu, cross-sheet nets highlighted.
- [x] Graphical symbol and footprint editors in the part editor: drawn symbols
  (line/rect/circle/text, pin placement, box from pins) saved with the part in
  schema 0.6 and used by the schematic; pad drag/add/delete on the footprint.

## R0o: implemented authentication modes (token default, opt-in OAuth2)

- [x] Server `EXPANSE_SECURITY_MODE`: `token` (default, unchanged static owner
  and reader tokens) or `oauth2` (JWT resource server: issuer, audience,
  expiry and principal-claim validation; optional write role from
  `realm_access.roles`; static tokens rejected). Shared access rules, JSON
  401/403 errors and audit logging with the principal ID in both modes.
- [x] Transport-neutral principal: `Caller`/`CurrentCaller` in the application
  layer, `GET /api/v1/me` (`CallerView`), MCP `design.whoami` (53 tools),
  desktop status tooltip. IDs are the OIDC `sub` or `token:owner|reader`.
- [x] Connector credentials (`EXPANSE_AUTH_MODE`): static token, OAuth2 client
  credentials (MCP/service accounts) and interactive OIDC login (Authorization
  Code + PKCE S256, loopback redirect, state check, in-memory token cache and
  refresh).
- [x] Desktop settings: sign-in (API token / OpenID Connect), issuer, client ID;
  the local server and local mode always use the generated token.
- [x] Development Keycloak (`infrastructure/docker-compose.yml`, realm
  `expanse`: desktop and MCP clients, audience mapper, editor role, demo users).
- [ ] Sign-out UI and token revocation.

## R0p: implemented per-project authorization (OAuth2 mode only)

- [x] `project_members` link table (OWNER/EDITOR/VIEWER) and `app_users`
  directory (Flyway V3); creators become owners; last-owner protection.
- [x] `ProjectAccess` guards in `ProjectService` and `LiveSimulationService`:
  404 for non-members, 403 for insufficient roles, scoped project lists;
  unrestricted in token mode.
- [x] Optional `EXPANSE_OAUTH2_ADMIN_ROLE` that sees and manages all projects.
- [x] Members/users REST endpoints, Feign, MCP `project.list_members`,
  `user.search`, `project.share`, `project.unshare` (57 tools), desktop
  *Design > Share project...* dialog.
- [ ] Group/team sharing and audit history of membership changes.

## R0q: implemented collaboration basics

- [x] Revision attribution: `project_activity` (Flyway V4) records the author
  and a change summary of every stored revision in the same transaction;
  `GET /projects/{id}/revisions`, MCP `project.list_revisions`, desktop
  *Design > Project activity...*.
- [x] Review comments pinned to a component or the whole project, one level of
  replies, edit (author), resolve/reopen (author or editor), delete (author or
  owner); viewers may comment. REST `/projects/{id}/comments`, MCP
  `comment.list`, `comment.add`, `comment.update`, `comment.delete` (63 tools),
  desktop *Design > Comments...*, component context menu and schematic badges.
- [x] Presence: in-memory client heartbeats (30 s timeout) grouped by user;
  the heartbeat also returns the server revision so the desktop hints "server
  has N, F5 to reload". Status-bar indicator with a tooltip of who is present.
- [x] Desktop polls every 10 s; always on in remote mode, opt-in in local mode
  (*File > Settings > Collaboration*, `expanse.collaboration.local=true`).
- [x] Automatic refresh: when the heartbeat reports a newer server revision the
  desktop reloads it as soon as no request, wire, drag or rubber band is in
  progress (edits are always already on the server, so nothing is lost); F5
  remains as a manual reload.
- [ ] Full change feed (operation-level events), mentions and notifications,
  presence per sheet/tab and MCP agent presence.

## R0r: implemented hierarchical sheets and AC analysis

- [x] Schema 0.7: child sheets (`parentId`, sheet `symbol`) and hierarchical
  port labels; 0.6 migration; depth limit 8, cycle and orphan rejection.
- [x] `add_sheet parent=...`, new `move_sheet_symbol` (36 operation types),
  subtree delete, sheet pins derived from port labels, validator warning
  `SCH_PORT_UNCONNECTED`; REST/Feign/MCP (`place_net_label port=true`).
- [x] Desktop: tree-ordered sheet selector, *Add child sheet* / *Open parent
  sheet*, drawn sheet symbols (double-click opens, drag moves, context menu
  resize/rename/delete), wiring to sheet pins, port checkbox on labels.
- [x] Small-signal AC analysis around the operating point (log sweep, dB and
  phase per net) in the engine, REST, MCP `simulation.run analysis=ac` and the
  simulation tab with a log-frequency chart.
- [ ] Reusable multi-instance hierarchical blocks with per-instance net names.

## Current state

All R0a and R0c-R0r slices are implemented and covered by the `verify` build:
44 library parts, schema 0.7, 36 change-set operation types, 63 MCP tools,
op/transient/AC/logic and live simulation, hierarchical sheets, a two-layer PCB with autorouting,
zones, silkscreen and fabrication/exchange/artwork exports, a 3D view with
model and render export, and thirteen TestFX GUI journeys against the real local
server. The remaining R0 work is the release gate below.

## R0b: complete the foundation release gate

1. Manually validate accessibility with real screen readers (NVDA/Orca),
   contrast and focus order, and rendering on both first-class platforms. GUI
   journeys already cover keyboard-only schematic editing, simulation, live
   simulation, PCB, 3D and every export.
2. Exercise an independent production MCP client on each supported OS. The
   existing wire-level protocol peer is a contract test, not that acceptance gate.
3. Add asset manifests, general extension JSON, and
   explicit compatibility reports for imports (KiCad and SPICE imports already
   report unsupported content as warnings).
4. Persist full change events (the operations, not just a summary) and audit
   membership changes (revision attribution, per-project authorization,
   preview-bound approvals and undo/redo of any edit exist).
5. Add shared library authoring beyond project parts and explicit library
   migration previews.
6. Introduce server-side component/net pagination and caching keyed to revision
   once project sizes warrant it.
7. Produce signed native installers, a manual licence review of the generated
   notices, source provenance, and macOS feasibility evidence (unsigned portable/JAR
   releases and a server Docker image exist).
8. Verify KiCad, IPC-D-356 and Gerber output in the target tools and with a
   fabricator (only structural and round-trip tests exist today).

No R0 release claim should be made before these applicable exit criteria are
verified on both first-class platforms.

## Acceptance evidence

| Plan IDs | Current executable coverage | Remaining gap |
| --- | --- | --- |
| ARC-001 | Headless domain/application tests; client dependency bans | Broader architecture rules as modules grow |
| PRJ-001/002 | JSON round-trip, 0.1→0.7 migration, undo/redo history, H2 reopen, future-schema rejection, desktop session open/save/conflict tests, GUI save/reopen journey | Remote-mode GUI journey |
| PRJ-003 / XPL-002 | Atomic file save, retained backup, Unicode/spaced paths, dirty tracking, autosave copies and recovery offers | Interrupted-save fault injection |
| SCH-001/002/004 | Change-set placement/move/wire/delete, validation purity, GUI journeys for place/wire/group move/copy/paste/delete/undo, keyboard-only editing and image export | Screen-reader review |
| SCH-003 | Co-located components never infer connectivity; wires and net labels drawn/merged/cleaned up with nets, 0.2→0.3→0.4 migration, GUI net-label journey, sheet add/rename/move/delete with labels connecting across sheets, child sheets with ports/sheet pins over REST/Feign and a GUI hierarchy journey | Multi-instance hierarchical blocks |
| LIB-002 | Exact definition snapshot/version round-trip | Library update/migration workflow |
| VAL-001/002 | Structured stable findings per part kind; unchanged revisions | More electrical rules |
| SIM (R1) | Reference circuits: dividers, RC/RL transients, switch events, BJT/MOS operating points, diode/LED, op-amp feedback (integrator, Schmitt, relaxation oscillator), 555 astable frequency, four-state logic and flip-flops, live sessions (engine, service, REST/MCP, GUI), AC sweeps (engine, REST/MCP, GUI), SPICE export/import | Engine evaluation vs ngspice/Xyce; cancellation |
| PCB (R2) | Sync/place/route, vias, zone fill, autorouter, layer moves, silkscreen text and footprint legend, ratsnest, shorts/clearance/outline DRC; Gerber/drill/BOM/placement/IPC-D-356/job files, fabrication zip, DXF, KiCad export/import round trip, printable artwork; GUI layout/export journeys | Validation in KiCad and real fabricator output; footprint library breadth |
| 3D (R3) | Body derivation, collisions/overhang, STL/OBJ importer tests, STL/OBJ/MTL export (closed outward meshes), GUI model and render export | STEP import/export, true solid clearance |
| MCP-001/005/006 | Stdio handshake, discovery under each policy, annotations, operation schema (36 operation types) | Real-client OS acceptance |
| MCP-003 | Shared change engine, stale-revision rejection, reader token cannot apply, undo/redo of any edit, preview-bound approval tokens | Persisted change events |
| XPL-001 | CI configuration for Windows/Linux and Java 21/25 | CI results must be observed after push |
| SEC-001 | Strict schema/size/identity checks, read-only token tests, SPICE and KiCad importers that reject or report unsupported content | Fuzzing of importers; general asset import |
| SEC-002 | Token-mode contract (`/me`, reader 403); OAuth2 mode end to end with a test identity provider: client-credentials connector, wrong audience/issuer, expired, unsigned-by-issuer and subject-less tokens rejected, role-less users read-only; PKCE login, state check and refresh against a fake provider; desktop sign-in validation | Live Keycloak interoperability run |

The PostgreSQL test is skipped unless `expanse.postgres.tests=true`; enabling it
requires Docker and tests the same Flyway migration and compare-and-swap adapter.
The Linux/Java 21 CI job enables it. A skipped test is not PostgreSQL verification.

## R1-R4: retain the product decision gates

R1 compares the in-house MNA engine against established engines (ngspice,
Xyce) on reference circuits, licensing, headless Windows/Linux execution,
provenance and cancellation, then decides whether to adopt one behind the
existing simulation port (AC, SPICE models, larger circuits).

R2 scores established, custom and hybrid PCB engines using the original
weighted criteria before adding autorouting, footprint libraries and
fabrication exports with loss reports.

R3 evaluates geometry kernels independently of rendering, then adds STEP import
and honest solid-vs-envelope clearance diagnostics on top of the current
parametric bodies and units/axes conventions.

R4 selects firmware, mixed-signal, autorouting and advanced analyses from actual
user demand. Rust remains conditional on measured performance or a concrete
safety/integration need. No empty feature modules or pretend engine adapters are
introduced ahead of these decisions.
