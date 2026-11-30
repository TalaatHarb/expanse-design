# Expanse Design

A local-first JavaFX EDA workbench with a separate Spring server and an MCP
bridge that lets AI agents inspect and edit designs. The
[product plan](project-plan.md) remains the long-term specification; this is an
early but end-to-end slice.

The built-in *555 blinker with JK divider* sample (*File > New from sample...*)
followed through every view of the workbench:

<table>
  <tr>
    <td width="50%"><a href="img/Schematic.PNG"><img src="img/Schematic.PNG" alt="Schematic of the 555 blinker driving a 74HC107 JK divider and two LEDs, with the parts palette and property panel"></a></td>
    <td width="50%"><a href="img/Simulation.PNG"><img src="img/Simulation.PNG" alt="Transient simulation of the 555 blinker: timing capacitor charging curve, control and output voltages and a table of node voltages, power and currents"></a></td>
  </tr>
  <tr>
    <td align="center"><b>Schematic</b>: place parts, wire pins, edit values, run ERC</td>
    <td align="center"><b>Simulation</b>: DC operating point, transient, AC and logic analyses</td>
  </tr>
  <tr>
    <td width="50%"><a href="img/PCB.PNG"><img src="img/PCB.PNG" alt="Two-layer PCB of the 555 blinker with silkscreen component outlines, top and mirrored bottom silkscreen text, layer toggles and a clean design rule check"></a></td>
    <td width="50%"><a href="img/Model3D.PNG"><img src="img/Model3D.PNG" alt="Orthographic 3D view of the assembled 555 blinker board with resistor, capacitor, LED and DIP bodies and traces"></a></td>
  </tr>
  <tr>
    <td align="center"><b>PCB</b>: layers, autoroute, silkscreen, DRC, fabrication and exchange exports</td>
    <td align="center"><b>3D</b>: assembled board, mechanical checks, STL/OBJ and PNG export</td>
  </tr>
  <tr>
    <td colspan="2"><a href="img/LiveSimulation.PNG"><img src="img/LiveSimulation.PNG" alt="Live simulation of the 555 blinker: the red LED glows on the schematic, net voltages are annotated, a scrolling scope shows the 555 output and the halved JK output, and an event log lists LED current changes"></a></td>
  </tr>
  <tr>
    <td colspan="2" align="center"><b>Live simulation</b>: press play to watch LEDs, probes and net voltages update in real time, with a scrolling scope and an event log; click switches and push buttons to interact</td>
  </tr>
</table>

Implemented for **resistors, capacitors, inductors, DC sources, power rails,
ground, SPST switches, diodes, LEDs, op-amps, NPN/PNP BJTs, N/P-channel MOSFETs,
logic gates/sources, D/JK/T flip-flops and an SR latch, sample 74HC ICs (00, 04, 08, 32, 86, 74,
107) and the 555 timer** across every layer:

- **Schematic**: palette placement, drag/rotate/delete, drawn wires with bends,
  tees and junction dots (saved in the project), net labels (pins with the same
  label are connected without wires), multi-select (box or Shift/Ctrl-click) with
  group move/rotate/delete, cut/copy/paste/duplicate, net rename/disconnect,
  property editing, electrical rule checks.
- **Multi-sheet schematics**: add, rename and delete sheets and move parts between
  them (*Sheets* menu and selector). Nets are project-wide: equal net labels on
  different sheets connect, and labels of nets that span sheets are drawn purple.
- **Hierarchical sheets**: *Sheets > Add child sheet...* nests a sheet (up to 8 levels) and
  draws it on its parent as a sheet symbol; double-click the symbol to open the child and
  *Open parent sheet* to go back. Net labels marked *Hierarchical port* on the child become
  the symbol's pins; click a sheet pin, then a pin, to wire the parent to the port. Deleting
  a sheet deletes its child sheets. Nets stay project-wide (single-instance hierarchy).
- **Keyboard and screen readers**: Page Up/Down cycle through parts, arrow keys
  nudge the selection (Shift: four steps), R/Delete/S/P/W/L/F shortcuts, menu
  mnemonics (Alt+F/E/D/H), and the schematic, PCB and scope canvases describe
  their contents to assistive technology.
- **Part editor**: project-specific parts with pins, parameters, DIP/SIP pad
  generator, courtyard and 3D body; `generic` parts or parts that reuse a
  built-in simulation model. A *Symbol* tab draws the schematic symbol (lines,
  rectangles, circles, text, start from a box) and places each pin's wire end; a
  *Footprint* tab shows the pads and courtyard and drags, adds and deletes pads.
  Parts are stored inside the project file.
- **Library**: 44 built-in parts, including Zener diodes, 78xx and LM317
  regulators and 74HC00/02/04/08/14/32/74/86/107 logic ICs.
- **Autosave and crash recovery**: unsaved projects are copied every 30 s
  (`-Dexpanse.autosave.interval-seconds`) to the local data folder; after a crash
  the desktop offers to restore them on the next start.
- **Undo/redo** (Ctrl+Z, Ctrl+Y / Ctrl+Shift+Z) for every edit, from the desktop,
  REST or MCP; each step is a new revision so other clients see it.
- **Simulation**: in-house MNA engine (DC operating point and transient with
  switch events, and a small-signal AC sweep around the operating point with
  magnitude in dB and phase per net); node voltages, pin currents, power and waveforms. Diodes and
  LEDs use a Shockley model (LED saturation current derived from its forward
  voltage); op-amps have a tanh-limited open-loop gain to their supply rails and
  work in negative and positive feedback (amplifiers, integrators, log amps,
  Schmitt triggers and relaxation oscillators, which regenerate to a rail instead
  of resting on their unstable equilibrium). The 555 is a behavioural model
  (CTRL divider, threshold/trigger comparators, reset, OUT and DIS switches).
  Logic parts and flip-flops have behavioural analog models, and a separate
  event-driven four-state (0/1/X/Z) logic analysis produces timing diagrams.
- **Live simulation**: *Run live* (F10) on the schematic runs the circuit
  continuously on the server like a game loop while the desktop polls it
  (~10 Hz) for state, events and waveform samples. Click switches and logic
  inputs, hold push buttons; LEDs glow with their current, buzzers sound, wires
  are coloured by voltage, voltage/current/logic probes show read-outs and feed
  a rolling scope, and alerts flag LED overcurrent, resistor overpower and
  short circuits. Pause, step and speed (real time down to 10 µs/s) controls;
  edits restart the session. Live clicks never change the saved design.
  New parts: push button, buzzer, voltage/current/logic probes.
- **PCB**: board outline and rules, footprint sync/placement, two-layer
  routing, vias, copper zones (pours) filled around foreign copper with
  clearance, a grid autorouter that uses both layers and vias, ratsnest,
  shorts/clearance/outline DRC. Copper, silkscreen, via and ratsnest layers can be
  shown or hidden; traces move between layers one at a time or per net.
- **Silkscreen legend**: every footprint gets a component outline on the top silkscreen
  (courtyard, axial body with leads, diode cathode band, capacitor/LED circle, TO-92 "D",
  DIP notch, pin-1 dot, "+" marks) kept clear of the pads; it is drawn in the PCB view and
  plotted into Gerbers, artwork, DXF and KiCad exports.
- **Silkscreen text**: vector stroke-font text on the top or bottom silkscreen
  (mirrored on the bottom), with height and rotation, plotted into the Gerbers.
- **Sample projects**: seven built-in, fully laid-out circuits (Basic RLC, BJT LED
  switch, op-amp amplifier, logic half adder, 555 blinker with a JK divider,
  interactive live demo, light-activated alarm) are seeded
  into an empty local store and can be created any time from *File > New from
  sample...*, REST or MCP.
- **Fabrication**: Gerber RS-274X (copper, mask, top/bottom silkscreen with text, outline), Excellon
  drill, BOM, pick-and-place CSV, IPC-D-356 netlist and Gerber X2 job file, from the desktop
  (File > Export fabrication files...), REST or MCP.
- **Board exchange formats**: export the board as a KiCad 8 `.kicad_pcb`, an R12 DXF
  (one layer per copper/silk/outline/drill), an IPC-D-356 netlist, a Gerber job file
  or a fabrication zip (*File > Export board as*, `GET /api/v1/projects/{id}/exports/{format}`,
  MCP `pcb.export_file`). *File > Import KiCad board layout...* (REST `import-kicad`, MCP
  `pcb.import_kicad`) applies a KiCad layout to the open project as one undoable revision:
  footprints by reference, tracks/arcs/vias/zones by net name, silkscreen text, board outline;
  anything unsupported (inner layers, keepouts, unknown references) is reported as a warning.
- **Home etching artwork**: print selected layers (top/bottom copper, silkscreen,
  outline) at exact 1:1 scale, mirrored and/or negative, with drill centre marks,
  for toner transfer or positive/negative photoresist. The same artwork can be saved as
  millimetre SVG or as PNG at 300/600/1200 DPI (resolution embedded), and is available over
  REST (`POST /api/v1/projects/{id}/artwork`) and MCP (`pcb.export_artwork`).
- **Image export**: the whole schematic (white background, no grid/selection, live
  state included while running), simulation waveforms/timing diagrams and the live
  scope can be saved as PNG.
- **SPICE**: export a netlist (`.op` deck with diode/BJT/MOSFET models, op-amps as
  controlled sources) and import R/C/L/V/D/Q/M netlists as a new laid-out project.
- **3D**: parametric component bodies on the board (orthographic JavaFX 3D view with a camera rig after
  Oracle's sample application), collision/overhang checks, STL/OBJ overlay import, and
  export of the assembly as binary STL or OBJ + MTL (millimetres, Z up; desktop, REST
  `exports/stl|obj|mtl`, MCP `pcb.export_file`) or of the current view as a PNG render.
- **Look and feel**: Material Design icons (Ikonli) on menus, toolbars and tabs, symbol
  thumbnails in the part palette, a light accent stylesheet and an application icon.
- **Persistence**: canonical JSON schema 0.7 (0.1-0.6 files migrate on open), H2 file
  or PostgreSQL storage, atomic file save with `.bak`, revision conflict detection.
- **MCP**: 63 policy-gated tools over stdio, including transactional change sets,
  live simulation sessions and review comments.
- **Collaboration**: every revision records its author and a change summary (*Design > Project
  activity*), review comments pinned to components or the whole project with replies and resolve
  (*Design > Comments*, badges on the schematic), and presence (who has the project open). Changes
  made elsewhere (another user, window or MCP agent) reload automatically within ~10 s once you
  are not in the middle of a wire, drag or request. Always on for remote servers; opt-in locally in *File > Settings*.
- **Security**: static owner/reader bearer tokens by default (zero setup locally), or opt-in
  OIDC/OAuth2 (Keycloak or any OpenID Connect provider) for shared servers: browser sign-in with
  PKCE in the desktop, client credentials for the MCP bridge, and a stable principal ID per user
  (`GET /api/v1/me`). See [Security](#security).

All edits from the desktop, REST and MCP go through one transactional change-set
engine: a batch of operations is previewed or applied as a single revision.
Not yet implemented: multi-instance (reused) hierarchical blocks, SPICE
transient/AC directives, STEP import and true solid clearance, and signed native
installers.

## Downloads

Every `v*` tag publishes a [GitHub release](../../releases) containing:

| Asset | Use |
| --- | --- |
| `expanse-design-<version>-windows-portable.zip` | Windows, no Java needed: unzip and run `ExpanseDesign\ExpanseDesign.exe`. |
| `expanse-desktop-<version>-<linux\|windows\|macos>.jar` | Client with the embedded local server (Java 21+): `java -jar expanse-desktop-<version>-<os>.jar`. JavaFX natives are per OS. |
| `expanse-server-<version>.jar` | Headless server for shared/remote use; requires `EXPANSE_API_TOKEN` (or OAuth2 mode, see [Security](#security)). |
| `expanse-mcp-<version>.jar` | MCP stdio bridge for AI agents (see [MCP](#mcp)). |
| `ghcr.io/talaatharb/expanse-server:<version>` | Docker image of the headless server (linux/amd64, linux/arm64). |
| `expanse-design-<version>-sbom.cdx.json` / `.xml` | CycloneDX SBOM of every runtime dependency. |
| `expanse-design-<version>-THIRD-PARTY-NOTICES.txt` | Third-party licences, grouped by licence. |
| `SHA256SUMS.txt` | Checksums. |

Run the server image with a persistent volume (it listens on all interfaces
inside the container; put TLS in front of it beyond a trusted network):

```powershell
docker run -d -p 8765:8765 -e EXPANSE_API_TOKEN=<32+ chars> -v expanse-data:/data `
  ghcr.io/talaatharb/expanse-server:<version>
```

Add `-e SPRING_PROFILES_ACTIVE=postgres -e EXPANSE_DB_URL=... -e EXPANSE_DB_USER=...
-e EXPANSE_DB_PASSWORD=...` to use PostgreSQL. Build locally from
[`expanse-server/Dockerfile`](expanse-server/Dockerfile) with a context
directory containing `expanse-server.jar`.

## Build and launch

Requires JDK 21+ and Maven 3.9+ (or the included Maven wrapper).
Run from the repository root in PowerShell:

```powershell
.\mvnw.cmd clean verify
java -jar .\expanse-desktop\target\expanse-desktop-0.1.0-SNAPSHOT.jar
```

By default the desktop starts a separate loopback-only server on port 8765,
waits for authenticated readiness, and stops only the server process it owns when
closed. It reuses an already-running server with matching credentials.
If neither `EXPANSE_API_TOKEN` nor `--expanse.api-token` is set, the desktop
generates a random token once and keeps it in `<data dir>\local-api-token`
(owner-only permissions where supported); copy it from there for MCP or scripts.
The server JAR is located in this order: `--expanse.local-server-jar`, a copy
embedded in the desktop JAR (extracted to `<data dir>\runtime`), then the
development path `expanse-server\target\`. Embed it with:

```powershell
.\mvnw.cmd -Pbundle-local-server -pl expanse-server,expanse-desktop -am package
# Optional: jpackage portable app image + zip (JDK with jpackage required)
.\.github\scripts\package-windows-portable.ps1 -Version 0.1.0-SNAPSHOT `
  -DesktopJar expanse-desktop\target\expanse-desktop-0.1.0-SNAPSHOT.jar -SmokeTest
```

Server startup errors are recorded in `%USERPROFILE%\.expanse-design\server.log`.
Override the data directory with `EXPANSE_DATA_DIR` or desktop
`--expanse.data-dir=...`. Only one server should own an H2 database file.

### Using the desktop

- **File > New / Open file / Open from server / Save / Save as** (Ctrl+N, Ctrl+O,
  Ctrl+S, Ctrl+Shift+S). The server stores every revision immediately; *Save*
  writes the project document to your file atomically and keeps the previous
  file as `.bak`. The title shows `*` while the file is behind the server, and
  closing asks to save. Opening a file whose project already exists on the server
  offers: use the file (replaces the server copy as a new revision), open as a
  copy (fresh IDs), or use the server version.
- **Schematic**: pick a part in the palette and click to place (Shift keeps
  placing). To wire, click a pin (or, with the Wire tool, an existing wire), click
  empty space to add bends (Backspace removes one), and finish on a pin or wire;
  Esc cancels. Click a wire to select it; Del deletes it (pins stay connected).
  With the Label tool (L), click a pin or wire and type a net name: every pin
  labelled with the same name joins that net. Right-click a label to rename or
  delete it.
  Nets without drawn wires are shown auto-routed; pins that a net's wires do not
  reach yet are joined by dashed lines. Drag to move, R rotates, Del deletes,
  wheel zooms; drag empty space to box-select, Shift/Ctrl-click to add or remove
  parts, and middle-drag or Space+drag to pan. R rotates a group around its
  centre. Esc cancels, leaves a tool, then clears the selection. Right-click pins or wires to disconnect or
  rename nets; edit values in the property sheet. *Check (ERC)* lists findings.
- **Part editor** (*Design > Part editor...*, Ctrl+E, or the button under the
  palette): define pins (`number, name[, optional]`), parameters, pads (or
  generate DIP/SIP pads), courtyard and 3D body. Project parts appear at the top
  of the palette; editing a placed part updates its instances.
- **Edit > Undo / Redo** (Ctrl+Z, Ctrl+Y or Ctrl+Shift+Z), **Cut / Copy /
  Paste / Duplicate / Select all** (Ctrl+X, C, V, D, A). Copies keep connections
  and labels between the copied parts and their wires, renumber references and
  bring along project parts; paste lands at the mouse pointer. Free-standing
  labels and wires with two free ends are not copied.
- **File > Settings...** (Ctrl+,): mode (local or remote), server URL, API token
  and data directory, saved to `%USERPROFILE%\.expanse-design\settings.properties`
  (move it with `--expanse.settings-file=...`). *Save and reconnect* switches
  servers in place (restoring the previous connection if the new one fails) and
  reopens the current project file; *Save* applies at the next start.
  Command-line options and environment variables override the file. If the
  desktop cannot connect at startup it offers the settings instead of exiting.
- **Server health**: the dot at the right of the status bar polls the server's
  anonymous `/actuator/health` every 5 s: green UP, amber reachable but not
  healthy, red unreachable. Hover for details; click to open the settings.
- **Simulation**: choose `op`, `transient`, `ac` or `logic`; values accept SI suffixes
  (`10m`, `2.2u`, `1meg`). Switch events are lines such as `S1 2m closed`.
  Logic shows a timing diagram (X shaded red, Z dashed) and final net levels. AC takes a
  source (default: the first voltage source), start/stop frequency and points per decade,
  and plots dB and phase on a log-frequency axis.
- **PCB**: *Sync from schematic* places footprints; drag parts, R rotates; click a
  pad then a pad on the same net to route on the chosen layer, or *Route all
  airwires*, or *Autoroute* (both layers with vias, keeps clearance). The *Via*
  tool drops a via on the chosen net; the *Zone* tool adds outline corners
  (double-click or Enter finishes) and *Pour board* covers the whole board on the
  chosen net and layer. Select a trace, via or zone and press Del to delete it, or
  *Delete all traces* (traces and vias, confirmed, one revision) to start over.
  *Board...* edits size, thickness and clearance. The *Layers* panel shows or
  hides top/bottom copper, top/bottom silkscreen, vias and the ratsnest (hidden
  objects cannot be picked); the active *Layer* is drawn on top. *Flip layer* (F)
  moves the selected trace to the other side and *Move net to layer* moves every
  trace of the chosen net to the active layer. The *Text* tool places silkscreen
  text on the active layer's side; drag text to move it, double-click to edit
  text/side/height/rotation, Del deletes it. The DRC list highlights
  offending objects. *File* has *Import/Export SPICE netlist...* and *Export
  fabrication files...* (Gerber, drill, BOM, pick-and-place, IPC-D-356, job file into a
  folder), *Export board as* (KiCad, DXF, IPC-D-356, Gerber job, fabrication zip) and
  *Import KiCad board layout...*.
  *Print artwork...* (toolbar or File > Print PCB artwork..., Ctrl+P) opens a 1:1
  preview with presets: toner transfer / positive resist (top mirrored, bottom as
  seen from the top), negative resist, silkscreen transfer and a full board view.
  Print at 100% (no fit-to-page) and check the size with a ruler; *Save SVG...* and
  *Save PNG...* write the same artwork.
- **Images**: *Image...* in the schematic toolbar (or File > Export schematic
  image...) saves the full schematic as PNG; *Save chart image...* in the
  simulation tab (or File > Export chart image...) saves the waveform or timing
  diagram; right-click the live scope to save it.
- **3D**: drag to orbit, scroll/right-drag to zoom, middle or Shift-drag to pan;
  Z resets, T is top view, X toggles axes, W toggles wireframe. *Import model...*
  overlays an STL or OBJ (millimetres, Z up) for visual reference only.
  *Export model...* (or File > Export 3D model...) saves the assembly as `.stl`
  or `.obj` (the `.mtl` materials are written next to it); *Save render...*
  (File > Export 3D render...) saves the current view as a PNG at 2x resolution.

Start with [the all-parts example](fixtures/projects/all-parts.json):
`java -jar .\expanse-desktop\target\expanse-desktop-0.1.0-SNAPSHOT.jar --expanse.open=fixtures\projects\all-parts.json`.
The [logic demo](fixtures/projects/logic-demo.json) has a 74HC74 divide-by-two,
XOR/AND gating and a switch with a pull-up; run a `logic` analysis for 3m with
`SW1 1.2m closed`.
Add `--expanse.desktop.capture-dir=<dir>` to save a PNG of every tab and exit
(useful for visual checks in CI or bug reports). Add
`"--expanse.desktop.capture-simulation=logic;3m;SW1 1.2m closed"` to choose the
captured analysis, stop time and `|`-separated switch events.

To keep a local server running independently of the desktop (the headless
server never generates a token; set the same one for the desktop):

```powershell
$env:EXPANSE_API_TOKEN = [guid]::NewGuid().ToString("N") + [guid]::NewGuid().ToString("N")
java -jar .\expanse-server\target\expanse-server-0.1.0-SNAPSHOT.jar
```

For a remote deployment, configure the same owner token on server and desktop:

```powershell
java -jar .\expanse-desktop\target\expanse-desktop-0.1.0-SNAPSHOT.jar `
  --expanse.mode=remote --expanse.server-url=https://eda.example.com
```

Remote mode never starts a local server or silently falls back to local data.
The same mode, URL and token can be set from **File > Settings...**.
Remote connections require HTTPS. The server binds to loopback by default;
place it behind a TLS reverse proxy for remote access. This initial owner/reader
token model is for a trusted single-owner deployment, not multi-tenant hosting.

## Health and API documentation

The server includes Spring Boot Actuator and springdoc-openapi. These GET
endpoints need no token and expose no project data:

| Path | Content |
| --- | --- |
| `/actuator/health` (and `/liveness`, `/readiness`) | `{"status":"UP"}` only; details are never shown |
| `/actuator/info` | Build and Java version |
| `/v3/api-docs` | OpenAPI 3.1 document for `/api/v1/**`: bearer security scheme and the `op` discriminator mapping of change-set operations |
| `/swagger-ui.html` | Swagger UI; *Authorize* with the owner or reader token to try calls |

Every other actuator endpoint is denied. To hide the documentation on a deployed
server, set `SPRINGDOC_API_DOCS_ENABLED=false` and
`SPRINGDOC_SWAGGER_UI_ENABLED=false`. Use `/actuator/health/readiness` for
container or load-balancer probes.

## PostgreSQL

H2 file storage is the default. Start the server with the PostgreSQL profile:

```powershell
$env:SPRING_PROFILES_ACTIVE = "postgres"
$env:EXPANSE_DB_URL = "jdbc:postgresql://localhost:5432/expanse"
$env:EXPANSE_DB_USER = "expanse"
$env:EXPANSE_DB_PASSWORD = "<database-password>"
java -jar .\expanse-server\target\expanse-server-0.1.0-SNAPSHOT.jar
```

Flyway applies the same versioned relational migration to both databases.
Changing databases does not migrate existing project data; use JSON export/import.

## MCP

The MCP bridge is a **separate, non-web process** connecting to the same REST
server as the desktop. Keep the desktop or standalone server running. Give the
bridge the owner token to let an agent edit, or configure a separate reader
token on the server with `EXPANSE_READ_TOKEN` and give the bridge that token for
inspection only (mutations are then rejected by the server with 403).

Example MCP client entry (replace the path and token):

```json
{
  "mcpServers": {
    "expanse-design": {
      "command": "java",
      "args": ["-jar", "D:\\workspace\\expanse-design\\expanse-mcp\\target\\expanse-mcp-0.1.0-SNAPSHOT.jar"],
      "env": {
        "EXPANSE_API_TOKEN": "<token-at-least-32-characters>",
        "EXPANSE_SERVER_URL": "http://127.0.0.1:8765"
      }
    }
  }
}
```

When the desktop generated the token, use the contents of
`%USERPROFILE%\.expanse-design\local-api-token`.
`EXPANSE_SERVER_URL` works for both client launchers through Spring relaxed
binding. Tokens must contain at least 32 URL-safe characters. MCP stdout contains
only protocol messages; logs go to stderr.

For a server in OAuth2 mode, replace `EXPANSE_API_TOKEN` with a service account:
`EXPANSE_AUTH_MODE=client-credentials`, `EXPANSE_AUTH_ISSUER_URI`, `EXPANSE_AUTH_CLIENT_ID` and
`EXPANSE_AUTH_CLIENT_SECRET` (see [infrastructure/.env.example](infrastructure/.env.example)).

The bridge exposes 29 read-only tools (identity, project members, user search, projects, samples, revision
attribution, comments, presence, components, nets, library,
project parts, diagnostics, simulation, PCB board/analysis, 3D scene/checks,
undo history, change preview, fabrication, board/3D file export, printable artwork and
SPICE export), 5 live simulation
tools (`simulation.live_start`, `live_state`, `live_input`, `live_control`,
`live_stop`; available in every policy because they never modify the design), 23 editing tools
(`project.create`, `project.create_from_sample`, `project.apply_changes`, placement, wiring, drawn wires, net
labels, part definitions, properties, board sync/placement/routing, vias, zones,
autorouting, trace layers, silkscreen text, SPICE import, undo/redo, add/edit/resolve comments) and 6
destructive tools (delete component, delete project, KiCad board import, delete comment, share/unshare a project). Policy
switches: `--expanse.mcp.allow-mutations=false` exposes only read and live tools;
`--expanse.mcp.allow-destructive=true` additionally exposes deletes and lets
`project.apply_changes` run destructive operations, but only with the `previewToken` from a matching
`project.preview_changes` call (an approval bound to that exact revision and operation list);
`--expanse.mcp.require-preview=true` requires that preview step for every change set. Every tool carries MCP
read-only/destructive/idempotent hints. See [MCP and security](docs/architecture/mcp.md).

## Security

Every `/api/v1` call needs a bearer token. The server has two authentication modes:

- **`token` (default)**: `EXPANSE_API_TOKEN` (owner, may edit) and optional `EXPANSE_READ_TOKEN`
  (read-only). The desktop's local server always uses this mode with a generated token, so
  working locally needs no setup.
- **`oauth2` (opt-in)**: set `EXPANSE_SECURITY_MODE=oauth2` and `EXPANSE_OAUTH2_ISSUER_URI`. The
  server then accepts only JWT access tokens from that issuer carrying the `expanse-server`
  audience; `EXPANSE_OAUTH2_WRITE_ROLE` makes users without that role read-only. The desktop signs
  in through the browser (**File > Settings**, remote mode, *Sign-in: OpenID Connect*), and the
  MCP bridge uses client credentials.

`GET /api/v1/me` (MCP `design.whoami`, desktop server-status tooltip) shows the authenticated
principal; its ID (the OIDC `sub`, or `token:owner`/`token:reader`) is what upcoming per-project
authorization will use. A development Keycloak with demo users is one command away:

```powershell
docker compose -f infrastructure/docker-compose.yml up -d keycloak
```

Details, every variable and the Keycloak realm: [Security](docs/architecture/security.md).

## Development

- [Architecture and decisions](docs/architecture/overview.md)
- [Security: token and OAuth2 modes](docs/architecture/security.md)
- [Implementation roadmap and acceptance coverage](docs/implementation-roadmap.md)
- [Project schema 0.7](schemas/project/0.7.schema.json),
  [all-parts fixture](fixtures/projects/all-parts.json), and the
  legacy [0.1](fixtures/projects/legacy/resistor-loop-0.1.json) and
  [0.2](fixtures/projects/legacy/logic-demo-0.2.json) fixtures used for migration tests

The REST API is strict: unknown JSON properties are rejected and every record
field must be present (send `null` for optional values). The Feign connector
always does this.

`verify` runs the headless domain, simulation, PCB, assembly, JSON/schema and
migration, persistence, REST/Feign, concurrency, file-save, desktop session and
model-import, local-runtime (token/embedded server), and stdio MCP contracts,
plus automated desktop GUI journeys (TestFX, headless Monocle) that start the
real local server and build, simulate, save and reopen a circuit, undo/redo,
connect pins by net labels, box-select/move/copy/paste/delete a group, lay out,
autoroute and pour a board and export fabrication/KiCad/SPICE/3D model/render files,
re-import a KiCad layout, open a sample and work with layers and silkscreen text,
drive a live simulation with buttons and switches, and export schematic/chart
images and printable artwork. Watch
them run on screen with:

```powershell
.\mvnw.cmd -pl expanse-server,expanse-desktop -am verify "-Dtest=WorkbenchGuiTest" "-Dsurefire.failIfNoSpecifiedTests=false" "-Dexpanse.ui-tests.headless=false"
```

The GUI tests are skipped when the server jar has not been built. PostgreSQL integration is opt-in locally and enabled in Linux/Java 21 CI
(requires Docker):

```powershell
.\mvnw.cmd verify "-Dexpanse.postgres.tests=true"
```

### CI and releases

- [`build.yml`](.github/workflows/build.yml) (push to `main`/`master`, pull
  requests, manual): `verify` on Windows/Linux × Java 21/25, then builds the
  bundled desktop and the Windows portable zip, launches it headlessly in capture
  mode as a smoke test and uploads snapshot packages (7-day retention); also
  builds the server Docker image and smoke-tests it (no push).
- [`release.yml`](.github/workflows/release.yml) (tag `v*`, e.g.
  `git tag v0.2.0 && git push origin v0.2.0`): stamps the tag version into all
  POMs, runs the full verify, builds the headless server and MCP JARs once, the
  client + local-server JAR on Linux/Windows/macOS, the Windows portable zip,
  builds the server Docker image from the verified jar, smoke-tests it and pushes
  it to GHCR (multi-arch), then publishes all assets with checksums. Tags
  containing `-` (e.g. `v0.2.0-rc1`) are marked as pre-releases and don't move
  the `<major>.<minor>` image tag.
- Every Maven invocation in CI runs a lifecycle phase (`verify`/`package`) in the
  same run as goals that need sibling modules, such as `dependency:list`, because
  the project's own artifacts are never installed to a repository.

Packaged desktop JARs are OS-specific because they include JavaFX natives; do not
copy a Windows desktop JAR to Linux. Signed native installers and a manual
accessibility/rendering review remain future work.
