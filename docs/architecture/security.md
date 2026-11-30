# Security: authentication modes and project authorization

The server always requires a bearer token on `/api/v1/**`; only health, info and
the API documentation are public. Two interchangeable **authentication modes**
produce the same access rules and the same principal abstraction, so features
never depend on which one is active.

| | `token` (default) | `oauth2` (opt-in) |
| --- | --- | --- |
| Enable | nothing; `EXPANSE_API_TOKEN` (+ optional `EXPANSE_READ_TOKEN`) | `EXPANSE_SECURITY_MODE=oauth2` + `EXPANSE_OAUTH2_ISSUER_URI` |
| Who | one trusted owner, optional read-only token (e.g. an inspecting agent) | individual users and service accounts of an OIDC identity provider (Keycloak, Entra ID, Auth0, ...) |
| Principal ID | `token:owner` / `token:reader` | the `sub` claim (configurable) |
| Edit permission | owner token | every user, or only users with `EXPANSE_OAUTH2_WRITE_ROLE` |
| Project access | every project | only projects shared with the user (see [Project authorization](#project-authorization-oauth2-mode)) |
| Best for | the local desktop server, scripts, MCP on one machine | shared servers and collaboration |

Static tokens are rejected in `oauth2` mode, and an unknown mode fails startup.
The desktop's own local server is always started in `token` mode
(`EXPANSE_SECURITY_MODE=token` is forced for the child process), so local work
stays setup-free whatever the shell environment contains.

## Access rules (both modes)

- `GET /api/v1/**`, change previews, simulations, artwork, live-simulation
  sessions, comments and presence heartbeats: any authenticated caller
  (comments do not change the design, so reader tokens and viewers may comment).
- Every other `/api/v1/**` request (apply changes, create, import, delete, ...):
  authority `WRITE` (owner token, or an OAuth2 user per the write-role rule).
- Everything else: denied. Errors are JSON `ApiError`s: `401 UNAUTHORIZED`,
  `403 FORBIDDEN`.
- Every non-GET request is logged with the principal ID, method, path and status.

These rules are the global cap. In `oauth2` mode a second, per-project check
runs in the application layer (below), so a user needs both `WRITE` and an
editor role on the project to change it.

## Project authorization (OAuth2 mode)

Token mode is unchanged: every caller sees every project. In `oauth2` mode
projects are **private by default** and access is granted per project through
the `project_members` link table (Flyway `V3`):

| Role | Can |
| --- | --- |
| `VIEWER` | open, list, preview, validate, simulate (also live), analyse, export, history |
| `EDITOR` | viewer + apply changes, place/connect, undo/redo, imports into the project |
| `OWNER` | editor + share (add, change roles, remove members) and delete |

- Creating, importing or creating-from-sample a project makes the caller its
  `OWNER` in the same transaction.
- A caller with no membership gets `404 PROJECT_NOT_FOUND`, so other users'
  projects are not revealed; a member whose role is too low gets
  `403 PROJECT_FORBIDDEN`. Lists only contain the caller's projects.
- The global `WRITE` cap still applies: a project `EDITOR` without
  `EXPANSE_OAUTH2_WRITE_ROLE` (when set) stays read-only.
- A project always keeps at least one owner (`409 LAST_OWNER`). Any member may
  remove themselves (leave).
- Users with `EXPANSE_OAUTH2_ADMIN_ROLE` bypass membership: they see every
  project and may share any of them. Use it to adopt projects that existed
  before OAuth2 mode was enabled (they have no members), by adding an owner.
- Sample projects are not seeded in OAuth2 mode (they would have no owner);
  use *create from sample* instead.
- Enforcement lives in `ProjectAccess` (application layer), used by
  `ProjectService` and `LiveSimulationService`, so REST, Feign and MCP share
  it. Live-simulation sessions are visible only to readers of their project.
- Known caveat: importing a project with an ID that already exists returns
  `409 PROJECT_EXISTS` even if the caller cannot see it.

### User directory

Owners pick users from a server-side directory (`app_users`) that records
`id`, name, email and issuer whenever a user calls the API (at most every 10
minutes per user). A user must therefore **sign in to the server once** before
they can be added. Search matches ID, name or email (case-insensitive, at least
two characters, 20 results).

### API, MCP and desktop

| Endpoint | Role |
| --- | --- |
| `GET /api/v1/projects/{id}/members` | viewer |
| `PUT /api/v1/projects/{id}/members` (`{"principalId": ..., "role": "EDITOR"}`) | owner; adds or changes a role |
| `DELETE /api/v1/projects/{id}/members?principalId=...` | owner, or the member themselves |
| `GET /api/v1/users?query=...` | any authenticated user |

`GET /api/v1/me` reports `projectSharing` (true in OAuth2 mode) and `admin`.
Sharing calls in token mode return `409 AUTHORIZATION_DISABLED`; member lists
and searches are empty. MCP tools: `project.list_members`, `user.search`
(read), `project.share`, `project.unshare` (destructive policy). Desktop:
**Design > Share project...** (enabled when the server supports sharing).

## Collaboration: attribution, comments, presence

These work in both modes; in token mode every caller is either `token:owner`
or `token:reader`, so attribution only tells the owner token from the reader.

- **Attribution**: each stored revision records the caller's principal ID and
  name (`project_activity`, Flyway `V4`). `GET /projects/{id}/revisions` needs
  viewer access.
- **Comments** (`/projects/{id}/comments`): viewers list and add comments and
  replies; only the author edits a comment's text; the author or an editor
  resolves/reopens a thread; the author or an owner deletes. In token mode the
  editor/owner rights require the owner token. Violations return
  `403 COMMENT_FORBIDDEN`; non-members get `404 PROJECT_NOT_FOUND`. Bodies are
  1-4000 characters, at most 5000 comments per project (`409 TOO_MANY_COMMENTS`).
- **Presence** (`/projects/{id}/presence`): viewers send heartbeats with a
  client ID and see who else has the project open. It is in memory only, expires
  after 30 s and reveals principal IDs and names to the project's members.

## Principal ID

`net.talaatharb.expanse.application.CurrentCaller` resolves a transport-neutral
`Caller(id, name, email, authentication, issuer, permissions)` for the current request;
the server implements it from the Spring Security context
(`SecurityCurrentCaller`). Application services and authorization guards
should depend on `CurrentCaller`, never on Spring Security or JWT types. The ID is
stable per principal: the OIDC subject is unique and never reassigned within one
issuer (one server trusts exactly one issuer).

`GET /api/v1/me` returns the caller as `CallerView`; the MCP tool
`design.whoami` and the desktop's server-status tooltip show it.

## OAuth2 mode configuration (server)

| Variable | Default | Meaning |
| --- | --- | --- |
| `EXPANSE_SECURITY_MODE` | `token` | `token` or `oauth2` |
| `EXPANSE_OAUTH2_ISSUER_URI` | - | Required. Must equal the tokens' `iss`; discovery and keys are read from it |
| `EXPANSE_OAUTH2_JWK_SET_URI` | - | Fetch signing keys here instead (e.g. `http://keycloak:8081/...` inside a container network) |
| `EXPANSE_OAUTH2_AUDIENCE` | `expanse-server` | Required `aud` value; tokens minted for other services are rejected |
| `EXPANSE_OAUTH2_PRINCIPAL_CLAIM` | `sub` | Claim used as the principal ID; tokens without it are rejected |
| `EXPANSE_OAUTH2_ROLES_CLAIM` | `realm_access.roles` | Dotted path to the role list (Keycloak realm roles) |
| `EXPANSE_OAUTH2_WRITE_ROLE` | blank | Blank: every authenticated user may edit. Set: users without the role are read-only |
| `EXPANSE_OAUTH2_ADMIN_ROLE` | blank | Users with this role see and manage every project (support, migration). Blank: no admins |
| `EXPANSE_OAUTH2_REQUIRE_HTTPS` | `true` | Issuer and JWK URLs must be HTTPS unless loopback; `false` only on development networks |

Tokens are validated for signature (keys from the issuer, fetched lazily so the
server starts before the identity provider), issuer, audience, expiry/not-before
and the principal claim. The server is stateless: no sessions, no cookies, no
CSRF surface.

## Clients

The connector (shared by the desktop and the MCP bridge) selects how it obtains
the bearer token with `EXPANSE_AUTH_MODE` / `expanse.auth.mode`:

| Mode | Used by | Settings |
| --- | --- | --- |
| `token` (default) | desktop local mode, scripts, MCP with a static token | `EXPANSE_API_TOKEN` |
| `client-credentials` | MCP bridge and automation as a service account | `EXPANSE_AUTH_ISSUER_URI`, `EXPANSE_AUTH_CLIENT_ID` (default `expanse-mcp`), `EXPANSE_AUTH_CLIENT_SECRET`, optional `EXPANSE_AUTH_SCOPE` |
| `oidc-login` | desktop remote mode (**File > Settings > Sign-in: OpenID Connect**) | issuer, client ID (default `expanse-desktop`), optional `EXPANSE_AUTH_REDIRECT_PORT` |

`oidc-login` is the OAuth 2.0 for Native Apps flow (RFC 8252): the system
browser opens the provider's login page, and the authorization code returns to
a one-shot listener on `http://127.0.0.1:<free port>/callback`, protected by PKCE
(S256) and a random `state`. Endpoints come from the issuer's discovery
document, whose `issuer` must match exactly. Access tokens are cached in memory
until 30 s before expiry and refreshed with the refresh token; nothing is
written to disk. The identity provider must accept any port for the loopback
redirect (Keycloak does for a port-less `http://127.0.0.1/*`); otherwise set a
fixed `EXPANSE_AUTH_REDIRECT_PORT` and register that exact URI. Issuer and
token endpoints must use HTTPS unless they are on loopback.

## Development identity provider (Keycloak)

[`infrastructure/docker-compose.yml`](../../infrastructure/docker-compose.yml)
runs Keycloak 26 on `http://localhost:8081` and imports the `expanse` realm
([`infrastructure/keycloak/realm-export.json`](../../infrastructure/keycloak/realm-export.json)):

- `expanse-desktop`: public client, standard flow with PKCE S256 only, loopback redirects.
- `expanse-mcp`: confidential client with a service account (secret
  `expanse-mcp-dev-secret`) holding `expanse-editor`.
- Users `demo`/`demo` (`expanse-editor`, may edit) and `viewer`/`viewer` (read-only
  with `EXPANSE_OAUTH2_WRITE_ROLE=expanse-editor`), and `support`/`support`
  (`expanse-admin`: sees every project with `EXPANSE_OAUTH2_ADMIN_ROLE=expanse-admin`).
- An audience mapper adds `expanse-server` to every access token.
- `KC_HOSTNAME=http://localhost:8081` keeps the issuer identical for host and
  container clients.

```powershell
docker compose -f infrastructure/docker-compose.yml up -d keycloak
$env:EXPANSE_SECURITY_MODE = "oauth2"
$env:EXPANSE_OAUTH2_ISSUER_URI = "http://localhost:8081/realms/expanse"
$env:EXPANSE_OAUTH2_WRITE_ROLE = "expanse-editor"
$env:EXPANSE_OAUTH2_ADMIN_ROLE = "expanse-admin"
java -jar .\expanse-server\target\expanse-server-0.1.0-SNAPSHOT.jar
```

Then start the desktop in remote mode (`http://127.0.0.1:8765`, sign-in OpenID
Connect, issuer `http://localhost:8081/realms/expanse`) and sign in as `demo`.
To try sharing, sign in once as `viewer` too (so the directory knows the user),
then as `demo` use **Design > Share project...** to add `viewer`.
For the MCP bridge use the client-credentials variables in
[`infrastructure/.env.example`](../../infrastructure/.env.example). The
`server` compose profile runs the server image in OAuth2 mode next to Keycloak.
All of these credentials are for development only.

## Configuring Keycloak by hand

Use this when you set up a shared or production Keycloak instead of importing
the development realm. Menu paths refer to the Keycloak 26 admin console; the
same values appear in `realm-export.json` if you prefer importing a trimmed copy.

### 1. Realm and issuer

- Create a realm (for example `expanse`). The issuer is then
  `https://<keycloak-host>/realms/expanse`.
- The issuer string must be **identical** everywhere: Keycloak's `iss` claim,
  the server's `EXPANSE_OAUTH2_ISSUER_URI`, and the issuer entered in the desktop
  or `EXPANSE_AUTH_ISSUER_URI`. Scheme, host, port and the absence of a trailing
  slash all count. Behind a proxy or in containers, pin it with the Keycloak
  `KC_HOSTNAME` option (and `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true` if the server
  reaches Keycloak on an internal address; or set `EXPANSE_OAUTH2_JWK_SET_URI`).
- Use HTTPS for anything that is not loopback (the realm's *Require SSL:
  external requests* default is fine). The desktop and MCP clients always refuse
  plain-HTTP issuers on non-loopback hosts. The server does too unless
  `EXPANSE_OAUTH2_REQUIRE_HTTPS=false`.
- Keep *Access token lifespan* short (the dev realm uses 5 minutes). The server
  does not introspect or revoke tokens, and the desktop refreshes silently.
  *SSO Session Idle/Max* decide how long the desktop stays signed in without the
  browser reappearing.

### 2. Desktop client (`expanse-desktop`)

*Clients > Create client*, type **OpenID Connect**:

| Setting | Value | Why |
| --- | --- | --- |
| Client ID | `expanse-desktop` (or your own; enter it in **Settings > Client ID**) | Sent as `client_id` |
| Client authentication | **Off** (public client) | A desktop app cannot keep a secret; PKCE protects the code instead |
| Authentication flow: Standard flow | **On** | Authorization Code flow |
| Direct access grants | **Off** | No password grant; the app never sees passwords |
| Implicit flow, Service accounts, Device grant, CIBA | Off | Not used |
| Valid redirect URIs | `http://127.0.0.1/*` | Loopback callback. Keycloak ignores the port for loopback redirects registered without one (RFC 8252 §7.3), so the random port works |
| Valid post logout redirect URIs | empty (or `+`) | Not used yet |
| Web origins | **empty** | The token request is made by Java, not by a web page, so no CORS is involved |
| Advanced > Proof Key for Code Exchange Code Challenge Method | **S256** | Rejects requests without PKCE |
| Login settings > Consent required | Off (optional) | Avoids an extra page |

Notes:

- Register `http://127.0.0.1/*`, not only `http://localhost/*`. The desktop
  always uses `http://127.0.0.1:<port>/callback`. The dev realm lists both.
- If your provider requires an exact redirect URI including the port, set a
  fixed `EXPANSE_AUTH_REDIRECT_PORT` (for example `53682`) and register
  `http://127.0.0.1:53682/callback`. The port must be free on every desktop.
- The requested scope is `openid` (change it with `EXPANSE_AUTH_SCOPE`). The
  refresh token comes with the normal session; `offline_access` is not needed.

### 3. Audience mapper (required)

The server only accepts tokens whose `aud` contains `EXPANSE_OAUTH2_AUDIENCE`
(default `expanse-server`). Keycloak does not add it by default:

- *Clients > expanse-desktop > Client scopes > expanse-desktop-dedicated >
  Configure a new mapper > Audience*
- *Included Custom Audience* = `expanse-server`, *Add to access token* = On,
  *Add to ID token* = Off.
- Repeat for every client that calls the server (e.g. `expanse-mcp`), or put the
  mapper in a shared client scope assigned as *Default* to those clients.

Without it every request fails with `401` and `invalid_token` (audience).

### 4. Roles (optional: read-only users, admins)

- *Realm roles > Create role* `expanse-editor`, and assign it to users or groups
  who may change projects.
- Server: `EXPANSE_OAUTH2_WRITE_ROLE=expanse-editor`. Leave it blank to let every
  authenticated user edit.
- Realm roles reach the token as `realm_access.roles`, the default
  `EXPANSE_OAUTH2_ROLES_CLAIM`. For client roles use
  `resource_access.<client-id>.roles`.
- Optional *Realm roles > Create role* `expanse-admin` for support staff who
  must see every project; server: `EXPANSE_OAUTH2_ADMIN_ROLE=expanse-admin`.
- Add an *email* mapper (default client scope `email`) so the share dialog can
  show and search by email.
- The principal ID is `sub` by default (a stable Keycloak user UUID). Keep it:
  `preferred_username` can be renamed.

### 5. MCP / automation client (`expanse-mcp`, optional)

| Setting | Value |
| --- | --- |
| Client authentication | **On** (confidential) |
| Standard flow, Direct access grants | Off |
| Service accounts roles | **On** (client credentials grant) |
| Credentials | copy the secret into `EXPANSE_AUTH_CLIENT_SECRET` |
| Service account roles | assign `expanse-editor` if the agent may edit |
| Audience mapper | as in step 3 |

The agent then shows up with principal ID `sub` of the
`service-account-expanse-mcp` user.

### 6. Server and client settings

```powershell
# server
$env:EXPANSE_SECURITY_MODE = "oauth2"
$env:EXPANSE_OAUTH2_ISSUER_URI = "https://id.example.com/realms/expanse"
$env:EXPANSE_OAUTH2_AUDIENCE = "expanse-server"
$env:EXPANSE_OAUTH2_WRITE_ROLE = "expanse-editor"

# MCP bridge (client credentials)
$env:EXPANSE_AUTH_MODE = "client-credentials"
$env:EXPANSE_AUTH_ISSUER_URI = "https://id.example.com/realms/expanse"
$env:EXPANSE_AUTH_CLIENT_ID = "expanse-mcp"
$env:EXPANSE_AUTH_CLIENT_SECRET = "<secret>"
```

Desktop: **File > Settings**, mode *Remote*, server URL, *Sign-in: OpenID
Connect*, issuer `https://id.example.com/realms/expanse`, client ID
`expanse-desktop`.

### Other providers

Any OIDC provider works if it offers discovery, public clients with PKCE, a
loopback redirect, an audience you can control and JWT access tokens. Map the
settings above to it: for example on Entra ID register a *Mobile and desktop*
platform with redirect `http://localhost` and use the app ID URI as
`EXPANSE_OAUTH2_AUDIENCE`. On Auth0 create a *Native* application plus an API
whose identifier is the audience. Adjust `EXPANSE_OAUTH2_ROLES_CLAIM` to the
provider's role claim.

### Troubleshooting

| Symptom | Cause |
| --- | --- |
| Keycloak page "Invalid parameter: redirect_uri" | `http://127.0.0.1/*` missing from *Valid redirect URIs* (or a fixed port mismatch) |
| "Missing parameter: code_challenge_method" / PKCE error | Client expects PKCE: the desktop always sends S256, so check the client ID points at the right client |
| "unauthorized_client" at sign-in | *Standard flow* is off, or *Client authentication* is on for the desktop client |
| Desktop: discovered issuer does not match | Issuer entered differs from Keycloak's (`KC_HOSTNAME`, http vs https, trailing slash) |
| `401` after a successful sign-in | Missing audience mapper, issuer mismatch on the server, or clock skew |
| Signed in but edits are rejected (`403`) | User lacks `EXPANSE_OAUTH2_WRITE_ROLE` |
| Browser shows nothing after login | A firewall or another program blocks the loopback port; set `EXPANSE_AUTH_REDIRECT_PORT` |

## Not yet implemented

Group/team sharing, token revocation/introspection (JWTs are
trusted until they expire, so keep lifetimes short), sign-out UI and remembered
desktop sessions (sign-in is per desktop session), multiple trusted issuers,
rate limiting, and user/role management inside the product.