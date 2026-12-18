# Abrak protocol (v1)

All requests are JSON over HTTPS. Apps pin the private CA's SPKI
(`sha256/...` from discovery.json). Authentication is `Authorization: Bearer <token>`.
Tokens are 32 random bytes (hex); the server stores only their SHA-256.

## Discovery (abrak-config repo)

`discovery.json` is a signed envelope:

```json
{"payload": "<base64 payload bytes>", "sig": "<base64 Ed25519 sig over those bytes>", "key_id": "…"}
```

payload: `{"v":1,"issued_at":<unix s>,"servers":[{"url":"https://IP:8443","pin":"sha256/…"}]}`

App behaviour:

1. Try the cached server.
2. On connection failure, fetch discovery from these sources in order: GitHub raw → jsDelivr mirror → (later) DNS TXT.
3. Verify the signature with the embedded discovery public key.
4. Reject any `issued_at` older than the cached one (prevents rollback to an old file).
5. Never accept an unsigned or differently-signed file.

## Update index (abrak-config repo → mirrored by the server)

The update index is the same envelope format, signed with the *update* key (a different key from discovery). Payload:

```json
{"v":1,"issued_at":0,"apps":{"ir.abrak.kid":{
  "version_code":7,"version_name":"0.1.7","min_sdk":26,
  "apk":{"url":"…","sha256":"…","size":123},
  "patches":[{"from_version_code":6,"from_sha256":"<installed apk sha>","url":"…","sha256":"…","size":45}]}}}
```

Sources, in order: `https://<server>/updates/index.json`, then the GitHub raw URL.
Files: `https://<server>/updates/files/<sha256>` first, then the original `url`.

Each patch is BSDIFF40 from the installed APK (`ApplicationInfo.sourceDir`) to the new APK. The app:

1. Uses a patch only if the installed APK's SHA-256 equals `from_sha256`.
2. Applies the patch.
3. Checks that the result's SHA-256 equals `apk.sha256`, and otherwise downloads the full APK.
4. Installs through `PackageInstaller`. In Device Owner mode this is silent; in light mode the user confirms.

## Parent API (کودک‌بان)

| Method | Path | Body | Notes |
|---|---|---|---|
| POST | /api/v1/parent/register | `{setup_code,name,family_name?}` | → `{token,parent_id,family_id}`; `setup_code` is the server log's setup code (first parent, becomes the server owner) or an invite code |
| GET | /api/v1/family | | dashboard: children summaries, pending requests, unacked alert count, `parents`, `me`, `owner`, `admin` (the family admin's parent id) |
| POST | /api/v1/family/invite | `{new_family?}` | → `{code,expires}` (8 digits, 24 h, single use), entered as `setup_code` in register. Default: another parent joins this family. `new_family` (server owner only, else 403): starts a separate family |
| PATCH | /api/v1/parent/me | `{name}` | rename yourself; the children's policies are bumped so their call buttons show the new name |
| DELETE | /api/v1/parents/{id} | | remove another parent of the family (not yourself); **family admin only** (else 403) |
| GET | /api/v1/server/version | `?check=1` | server owner only (else 403): `{version,version_code,available?,can_update}`; `check=1` syncs the update index first |
| POST | /api/v1/server/update | | server owner only: installs `ir.abrak.server` from the update mirror (hash-checked) and restarts into it after answering 202 |
| POST | /api/v1/children | `{name,birth_year?,kind?,daily_limit_min?}` | new child with default rules; `kind:"tv"` makes a shared TV profile (TV defaults: 2 h/day, sleep 22–07, no chat). Summaries and the policy carry `kind` |
| GET | /api/v1/children/{id} | | summary + rules |
| PATCH | /api/v1/children/{id} | `{name?,birth_year?}` | |
| PUT | /api/v1/children/{id}/rules | Rules | full replace, validated |
| POST | /api/v1/children/{id}/adjust | `{minutes}` | ±minutes for **today** only |
| POST | /api/v1/children/{id}/free | `{minutes:0..720}` | "parents watching" (meant for a TV): no limits until then, and that time isn't the child's. Sets `free_from`/`free_until` (unix ms) in the policy and `free_until` in the summary; `0` ends it now |
| POST | /api/v1/children/{id}/lock | `{on}` | instant lock |
| POST | /api/v1/children/{id}/internet | `{blocked}` | |
| POST | /api/v1/children/{id}/full-lock | `{on}` | phone pinned to ابرک: only chat and calls to `rules.contacts` |
| GET | /api/v1/children/{id}/messages | | chat, oldest first (newest 100) |
| POST | /api/v1/children/{id}/messages | `{text}` | ≤ 500 chars; also marks the child's messages read |
| POST | /api/v1/children/{id}/messages/read | | parent opened the chat |
| POST | /api/v1/children/{id}/photos?text= | raw image | jpeg/png/webp, ≤ 3 MB (apps shrink to ~1280 px); becomes a chat message with `photo` and optional caption |
| GET | /api/v1/children/{id}/photos/{photo} | | the picture of a message |
| POST | /api/v1/children/{id}/pairing | | → `{code,expires}` (6 digits, 10 min) |
| GET | /api/v1/children/{id}/usage | | last 90 days |
| DELETE | /api/v1/devices/{id} | | unpair; **family admin only** (else 403) |
| GET | /api/v1/calls/ice | | `{ice_servers}` (STUN/TURN with short-lived credentials) |
| POST | /api/v1/children/{id}/calls | | call the child: every phone of the child rings, the first to answer takes it → 201 `{call_id,ice_servers}` |
| POST | /api/v1/parents/{id}/calls | | call the other parent in the family → 201 `{call_id,ice_servers}` |
| POST | /api/v1/calls/{id}/signal | `{kind,data?}` | WebRTC signalling; see "Voice calls" |
| POST | /api/v1/children/{id}/locate | | "where is it now?" → 202 `{online,devices}`; pushes `{"type":"locate"}` to the phones; parents get `{"type":"location"}` when one answers |
| POST | /api/v1/devices/{id}/update | | ask the phone to update ابرک now → 202 `{online}`; pushes `{"type":"update"}`, or `update:true` in its next heartbeat reply |
| GET | /api/v1/requests[?status=all] | | |
| POST | /api/v1/requests/{id}/approve | `{minutes?}` | can grant less than asked |
| POST | /api/v1/requests/{id}/deny | | |
| GET | /api/v1/alerts | | newest 100 |
| POST | /api/v1/alerts/{id}/ack | | |
| GET | /api/v1/parent/events | | SSE: `status`, `request`, `alert`, `message`, `location`, `call`, `call_signal` |

**Messenger:** on every chat (a child's, from either side, and the parents'):

| Method | Path (parent; device: `/api/v1/device/…`) | Body | Notes |
|---|---|---|---|
| POST | …/messages | `{text, reply_to?}` | `reply_to` also as a query parameter on photos, voices and files |
| PATCH | …/messages/{mid} | `{text}` | edit your own text message → `edited` |
| DELETE | …/messages/{mid} | | delete your own message for everyone → `deleted`, text and file gone |
| POST | …/messages/{mid}/react | `{emoji}` | one reaction per person in `reactions` (`child` or a parent id → emoji); `""` takes it back |
| POST | …/files?name=&text= | raw file | a document or video, ≤ 25 MB; `file`, `file_name`, `file_size`, `file_mime` |
| GET | …/files/{file} | | the file (seekable, so a video can start at once) |
| POST | …/typing | | SSE `typing` event to the other side, with `name` (and `by` for a parent) |

(Parent paths are `/api/v1/children/{id}/…`, with `{id}` = `parents` for the parents' chat.)

**Parent-mode PIN reset:** `POST /api/v1/devices/{id}/pin {pin}` (4–8 digits). Held on the server only until the device's next heartbeat, which answers `new_pin` once; the SSE event `pin` makes the device send that heartbeat at once.

**Remove an app:** `POST /api/v1/children/{id}/uninstall {pkg}` queues the package on the child's devices; the heartbeat answers `uninstall: [pkg…]` and the SSE event `uninstall` makes the device ask at once.

**Confirming what was applied:** a heartbeat with `acks: true` (ابرک 112+) keeps `new_pin` and `uninstall` pending, answered again on every heartbeat, until a later heartbeat reports `pin_applied: true` / `uninstalled: [pkg…]`. A lost reply no longer loses them. Without `acks` they go out once, as before.

**Uploads** (photos, voices, files) may take up to 15 minutes to send; other requests must arrive within 30 seconds. Chat media on the server is capped at 500 MB in all; past it the oldest messages with a file are removed.

**Parents' chat:** the path id `parents` in place of a child id, on `messages`, `messages/read`, `photos` and `voices`, is the parents' own chat (children never see it). Each message carries `parent_id`; "read" means seen by the other parent. `GET /api/v1/family` reports `parents_unread`; the SSE `message` event has `child_id: "parents"`.

**Family admin:** the parent who set the family up (`Family.admin_id`; for older data the server owner, else the earliest parent). Only the admin removes parents or unpairs phones; every parent can do everything else.

Every change to a child increments `policy_version` and pushes `{"type":"policy","version":N}` to that child's devices. The summary's `policy_applied` becomes true once the phone reports that version in a heartbeat. This is how the parent app shows "applied on the phone".

## Device API (ابرک)

| Method | Path | Body | Notes |
|---|---|---|---|
| POST | /api/v1/device/pair | `{code,model,android_sdk,mode:"full"\|"light"}` | → `{token,device_id,policy}` |
| GET | /api/v1/device/policy | | full Policy (see below) |
| POST | /api/v1/device/heartbeat | see below | → `{server_time,policy_version,update?}` |
| POST | /api/v1/device/requests | `{minutes:5..240,reason}` | one pending request at a time |
| POST | /api/v1/device/alerts | `{type,detail}` | tamper and other events |
| PUT | /api/v1/device/apps | `{apps:[{package,label,system}]}` | launchable apps, for the parent's rules screen |
| GET | /api/v1/device/events | | SSE; first event carries the current version; `message` = new chat activity |
| GET | /api/v1/device/messages | | same list as the parent's |
| POST | /api/v1/device/messages | `{text}` | refused (400) after 30 unread messages in a row |
| POST | /api/v1/device/messages/read | | child opened the chat |
| POST | /api/v1/device/photos?text= | raw image | as the parent's |
| GET | /api/v1/device/photos/{photo} | | |
| POST | /api/v1/device/location | `{lat,lon,accuracy_m,provider,time}` or `{error}` | answer to a `locate` event |
| GET | /api/v1/device/calls/ice | | |
| POST | /api/v1/device/calls | `{parent_id}` | the child calls one parent (allowed even in full lock) |
| POST | /api/v1/device/calls/{id}/signal | `{kind,data?}` | |

A `401` on any device call means the device was unpaired.

Policy:

```json
{"version":3,"child_name":"آرین","timezone":"Asia/Tehran","date":"2026-11-12",
 "today_extra_min":30,"server_time":1794470000000,"requests_closed":false,
 "rules":{"daily_limit_min":180,"schedules":[{"name":"خواب","kind":"sleep","days":[],"start":"22:00","end":"07:00"}],
          "apps":[{"package":"com.google.android.youtube","mode":"limit","limit_min":60}],
          "locked":false,"internet_blocked":false,"approve_new_apps":true,"block_vpn_apps":true,
          "full_lock":false,"contacts":[{"name":"مامان","phone":"09121234567"}]},
 "kind":"phone","parents":[{"id":"…","name":"مامان"}],"free_from":0,"free_until":0}
```

- `kind` is `"phone"` or `"tv"`. `parents` feeds the child's in-app call buttons.
- `free_from`..`free_until` (server-clock unix ms): "parents watching". While now is inside it, nothing is limited (no lock, no blocked apps, internet open), and usage inside any such window isn't counted (the phone keeps the windows for two days, so ending one early still counts correctly).

- Effective limit today is `daily_limit_min + today_extra_min`, applied only when the device's local date equals `date`.
- App modes:
  - `always`: never counted and never blocked.
  - `block`: never opens.
  - `limit`: has its own cap and also counts toward the daily total.
  - `allow`: counts toward the daily total.
  - Apps not listed are treated as `allow`.
  - `block_vpn_apps` (default true) blocks VPN apps and, in full mode, also stops any VPN other than ابرک's own from starting (`DISALLOW_CONFIG_VPN`). False lets the parents run a VPN (e.g. on a TV). If `approve_new_apps` is true, apps installed after pairing are blocked until the parent decides.
- `full_lock` beats every other rule: in full mode the phone runs ابرک in lock task mode (home, recents, notifications and every other app unavailable) and ابرک is the home app until it is lifted. The child can chat with the parents and call `contacts` (at most 5, digits with optional `+`). The parent PIN on the phone lifts it for the current policy version only. `locked` is the milder lock: phone and `always` apps still open.
- A schedule of kind `sleep` is a full lock while it lasts (everything closes, "always" apps and messengers included; ابرک shows its bedtime screen with calls to `contacts` only). Other schedules are the milder lock.
- A schedule with `end` < `start` crosses midnight. `days` uses 0 = Sunday … 6 = Saturday; empty means every day.

Heartbeat (every minute while the screen is on, every 15 minutes otherwise):

```json
{"policy_version":3,"date":"2026-11-12","used_min":75,"apps":{"pkg":min},
 "foreground":"pkg","battery":64,"permissions_ok":true,"device_time":<unix ms>,
 "app_version":7,"mode":"full"}
```

The server never lowers a day's recorded `used_min`, so wiping app data doesn't give back minutes. It raises alerts for:

- clock skew greater than 10 minutes
- `offline` is not raised while a `sleep` schedule is on, nor in the first `OfflineAfter` after it ends: a phone dozing at night is expected.
- `permissions_ok` changing from true to false (a newly paired phone starts as "unknown", so the first heartbeat before usage access is granted doesn't count)
- returning online after an offline alert

## Voice calls

WebRTC audio, signalled through the server; media goes peer-to-peer, or through the server's built-in TURN relay when that fails.

- A call starts with one of the `…/calls` POSTs. The callee gets an SSE event `{"type":"call","call_id","name","ice"}` and its app rings (full-screen notification).
- Both sides then POST `{kind,data?}` to their `…/signal` endpoint; the server forwards it to the other side as an SSE `{"type":"call_signal","call_id","kind","data"}` event. Kinds: `accept`, `decline`, `offer`, `answer`, `ice`, `hangup`. The server itself sends `missed` (no answer within 45 s; also adds «📞 تماس بی‌پاسخ» to the chat) and `taken` (another phone of the same child answered).
- One call per person at a time: busy, or a child with no phone connected, → 409.
- ICE servers: STUN plus TURN at `turn:<ABRAK_PUBLIC_IP>:3478` with coturn-style time-limited credentials (`user = "<expiry>:<who>"`, `password = base64(HMAC-SHA1(secret, user))`). The relay is in the server itself (`internal/turn`, UDP 3478 and relay ports 49160–49200), enabled when `ABRAK_PUBLIC_IP` is set; see `docs/CALLS.md`.

## Server self-update

CI's `server` workflow publishes the server binary as app `ir.abrak.server` in the same signed index (`min_sdk` 0, no patches). The owner installs it from کودک‌بان; the server copies it to `<data>/bin/abrak-server` and `exec`s into it. The container image stays the entrypoint and, on start, execs the installed binary when its version code is higher. A binary that hasn't run for a minute leaves `<data>/bin/trying` behind; the next container start then rolls back to the image's version.

