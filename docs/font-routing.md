# Font Routing Semantics

This document defines the stable language for DPIS font scaling routes. It is
about product and runtime semantics, not app-specific investigation notes.

## Mode Tree

```text
requested font mode
  |
  +-- system
  |     |
  |     +-- DPIS owns scheduling across internal runtime domains
  |     +-- system_server_font may write Configuration.fontScale at launch
  |     +-- activity_thread_font may supplement app bind configuration
  |     +-- Resources / WebView semantic supplements may remain available
  |     +-- custom hook-chain UI state is ignored
  |
  +-- compat
  |     |
  |     +-- custom hook-chain UI state may select field-rewrite domains
  |     +-- Resources / TextView / Paint / WebView field routes apply in app process
  |
  +-- off
        |
        +-- no DPIS font route
```

A positive configured percentage, including `100%`, is an absolute target on
routes that support an absolute override. With an enabled font mode, `100%`
can override a non-default system scale; with `off`, the system scale is left
alone. Multiplication-only routes still treat a factor of `1.0` as a no-op.

## Ownership Boundaries

- User-facing font mode selects the high-level strategy: `system`, `compat`, or
  `off`.
- The custom font hook-chain dialog configures only compat / field-rewrite
  routes.
- Each customizable hook domain can carry its own optional scale percentage
  (`50..300`). A missing value follows the app-wide target font scale. The
  custom override persists these values as `domainId=percent` CSV tokens beside
  the enabled domain list; disabled domains, malformed tokens, and out-of-range
  percentages are ignored, and unknown tokens are preserved. Restoring the
  recommended hook-chain defaults clears both the domain selection and its
  per-domain scales. System font mode ignores custom hook-chain state, including
  per-domain scales.
- Source ownership mirrors that semantic split: hook-domain planning and font
  settings/library UI live under `fonts`; font property delivery and font hook
  installers live under `runtime.font`. `runtime.resources` owns resource hooks
  and projection writes; its `FontMetricsRead` adapter consumes font policy and
  scheduling decisions without owning them.
- `system_server_font` and `activity_thread_font` are internal scheduler
  domains. They are not user-customizable hook-chain switches and are not saved
  in custom hook-chain overrides.
- The Tools workspace "系统字体大小" card writes Android
  `Settings.System.font_scale`. That is a global system setting, not a DPIS
  font route, and it is outside this mode tree.
- Restoring the custom hook-chain defaults returns to the compat recommended
  template. It must not rewrite the system-mode internal scheduler state.

## System Mode Scheduling

System mode should be stable even when an internal domain is risky for a
particular runtime entry. Prefer scheduler policy over user-facing package
recommendations.

- `FONT_SCALE` is launch-only in `system_server`.
- Later lifecycle entries such as `config-dispatch` must not receive font-only
  configs.
- Viewport mutation remains multi-entry because Activity-level and display-level
  viewport state may need later lifecycle synchronization.
- Package selection in `system_server` is entry-aware and field-aware:
  font-only configs can enter `launch-activity-item`; viewport configs can
  enter viewport hot paths such as `config-dispatch` and `display-manager-info`.

### Why FONT_SCALE is launch-only (and the runtime tradeoff)

Writing `Configuration.fontScale` during `config-dispatch`
(`ActivityRecord.updateReportedConfigurationAndSend`, the authoritative path
that delivers configuration to a running app) can flip the reported
`CONFIG_FONT_SCALE` bit and trigger an Activity relaunch (window recreation).
That relaunch is heavier and more visible than the residual cost of leaving the
config untouched, so system mode deliberately keeps `FONT_SCALE` writes on the
launch entry only.

The accepted consequence is a runtime split that some apps can observe:

- `launch-activity-item` and `activity_thread_font` set `fontScale` to the
  target at bind time, but every later `config-dispatch` re-delivers the
  system's base `fontScale`. `system_server` does not re-assert the target there.
- The app-process `resources_font` read path then sees the target only on
  `DisplayMetrics.scaledDensity` (which it may fill), while
  `Configuration.fontScale` stays at the system base (system mode does not force
  config on every read; see the Resources Font Event Gate section).
- Apps that size layout from `DisplayMetrics`/sp scale correctly. Apps that read
  `Configuration.fontScale` directly may keep recomputing against the base/target
  mismatch, which shows up as light residual jank rather than a relaunch.

This is an intentional system-mode tradeoff, not a bug: it prioritizes low
invasiveness and relaunch avoidance over runtime config/metrics consistency.
The supported exit for an app that needs both values consistent is `compat`
mode, which unifies `Configuration.fontScale` and `DisplayMetrics` on the
app-process read path without going through `system_server` `config-dispatch`,
so it removes the mismatch without provoking a relaunch.

The app-process `ActivityThread.handleConfigurationChanged` write keeps the
target on later dispatches, so an app that re-reads `Configuration.fontScale`
after a configuration change no longer falls back to the base value. The
launch-only rule therefore applies to `system_server` only; the process-local
copy is still owned by system emulation.

## The Three Copies of the Font Value

One physical fact (how large a glyph is drawn) is described by three separate copies
inside a target process. They are normally synchronized by the system; a DPIS font
route can only be correct if it knows which copy it owns.

| Copy | Owner | Read by |
| --- | --- | --- |
| `Settings.System.font_scale` | system setting (source value) | app font settings pages, apps that branch on "system font size" |
| `Configuration.fontScale` | framework configuration copy | `Resources.getConfiguration()`, `Resources.getSystem()`, app layout math |
| `DisplayMetrics.scaledDensity` | derived per-process metrics | `TypedValue.applyDimension(SP)`, default `setTextSize` sizing |

System emulation rewrites the framework copies only. Without a settings supplement an
app renders at the target while still reporting the system base to itself, which shows
up as a settings page that disagrees with the rendered size and as layout math computed
from the wrong value.

### Settings value sync (`settings_value_sync`)

- A per-app switch, default on, stored per package
  (`font.<pkg>.settings_value_sync` / `package_config.<pkg>.font.settings_value_sync`);
  only the disabled decision is persisted, so an absent key means enabled.
- It is emulation-only. Compat mode keeps the source value untouched: reporting the
  target there would let an app derive its own size from the target and then be scaled
  again by the field routes.
- The read override answers `font_scale` reads inside the target process with the target
  factor. The delegates are not what their names suggest: `getString` reaches
  `getStringForUser`, but `getInt` / `getFloat` / `getLong` call `getStringForUser`
  directly and never pass through `getString` (verified in the dumped ColorOS
  `framework`). Writes mirror that shape: `putString` goes to `putStringForUser` while
  `putInt` / `putFloat` / `putLong` reach `putStringForUser` without touching
  `putString`. The hooks therefore sit on the `*ForUser` funnel, and the plain
  `getString` / `putString` entries are hooked as a second net in case a build moves
  the funnel.
- Writes to the same key are swallowed and reported as successful. An app that reads the
  target and writes it back would otherwise change the real global setting and scale
  every application on the device.
- The value is captured at install time, matching every other font route: a
  configuration change needs a target process restart.

## Runtime Configuration Dispatches

`system_server` still writes `FONT_SCALE` at launch only. To keep the copies consistent
without asking `system_server` to touch a running config, the app process re-asserts the
target before the new configuration is applied. That write is process-local: it cannot
change the relaunch decision `system_server` already made, and it removes the base/target
split described above.

The re-assert is installed on both dispatch owners, because the dispatch moved in recent
frameworks: `ActivityThread` keeps `handleConfigurationChanged` only as a thin entry,
while the actual dispatch runs through the configuration controller, which is what every
`Configuration` callback is derived from (verified in the dumped ColorOS `framework`).
The controller's class name is not stable across releases: Android 14/15 declare it as
`ActivityThread$ConfigurationController`, while Android 16 (the ColorOS build on the
device used for this verification) extracted it into the package-private
`android.app.ConfigurationController`. The installer probes both names and hooks every
matching owner, because a single fixed name silently skipped the real dispatch with
`ClassNotFoundException` and left the re-assert unreachable.
The hook rewrites the incoming configuration before `chain.proceed()`, so the ColorOS
configuration extension and the app's own `onConfigurationChanged` receivers already
observe the target.

The re-assert resolves the value with the same call the Resources write route uses, so a
package that Compose suppression deliberately pins to its base keeps that decision here
too. Two writers that resolved differently would reintroduce the split in the opposite
direction.

`Resources.getSystem().configuration` is the process-wide system Resources copy. System
emulation overrides its `fontScale` as well, so an app that reads the system Resources
instead of its own does not fall back to the base value.

## App-Specific Evidence

App-specific repros, such as flicker in a video app or social app, are evidence
for route behavior. They are not enough by themselves to create built-in
recommended route lists.

DPIS route fixes should prefer this order:

1. Express the behavior as a scheduler or field policy.
2. Document the route boundary and evidence.
3. Add a package list only when a reusable policy cannot express the behavior.
4. Add a new independent route only when the existing route model cannot safely
   represent the behavior.

## Runtime Property Identity And Upgrade

Font scale/mode, typeface, custom hook domains, native font overrides and Rust
binary paths use `debug.dpis.<field>.<userId>.<packageHash>` (and persistent
mirrors where applicable). User 0 also has an explicit prefix. Store-backed
publishing uses the DPIS archive owner; system_server uses the target Activity
or app UID. Native consumers use their process UID's Android user, not the
system-server publisher's identity.

Unscoped legacy font properties are ignored and left untouched: their writer's
user cannot be recovered safely. Opening each user's DPIS republishes that
user's saved configuration. Missing properties must not copy another user's
settings. Explicit zero/off prevents persistent positive values reappearing;
clearing font scale does not clear the independently selected typeface.

The native proxy uses the same scoped naming contract. Process-local JNI and
Rust environment/cmdline values remain usable without inventing a shared
property owner. Scoped forcefont, including zero, has priority over a JNI target;
absence does not replace JNI state. Previously deployed proxy copies need to
be refreshed from the upgraded module before testing native effectiveness.

### Per-domain scale transport

- The hook-domain property keeps its existing `v2:<packageCheck>:<mask+1>`
  encoding when no enabled domain carries a valid scale. When at least one
  enabled domain has a per-domain scale, it uses
  `v3:<packageCheck>:<mask+1>:<index=percent,...>`, where `index` is the
  domain's position in the ordered customizable domain list. Readers reject a
  mismatched package check and drop out-of-range values, out-of-order or
  invalid indexes, and percentages for domains not present in the mask.
- The app-process snapshot exposes the resources route with the
  `resources_font` domain scale and falls back to the app-wide target when the
  domain is absent. TextView SP, absolute, current-px fallback, and Paint
  fallback routes resolve their own domain percentage independently; WebView
  text zoom and Flutter settings resolve their domain percentage against the
  active app target.
- An SP `setTextSize` conversion divides out the current
  `scaledDensity / density` ratio before applying the SP domain factor, so a
  `resources_font` scale cannot compound with the SP domain scale. SP rewriting
  still stops when the view's metrics already match the SP domain factor.
- Paint/current-px provenance treats a size already applied at another factor
  as already handled rather than rescaling it. A value already produced by a
  stronger TextView domain also blocks the current-px fallback even when the
  two domains carry different percentages; resubmitting the base size under a
  new factor still scales to the new target.
- HyperOS native Flutter publishes its domain percentage through
  `debug.dpis.nativefont.<userId>.<packageHash>` (and the persistent mirror).
  A positive nativefont value takes precedence over scoped forcefont in the
  native property reader; zero, absent, or non-positive values fall back to
  forcefont. Clearing a font target writes nativefont zero alongside the other
  font mirrors, and first-install cleanup resets existing nativefont mirrors.

Native policy regression test: compile
`app/src/test/cpp/font_property_keys_test.cpp` with C++17 and
`-I app/src/main/cpp`; run the executable locally with a C++ toolchain, or build
it with the Android NDK's target clang++ and run it through ADB. The test uses
in-memory property readers, needs no Root, and does not mutate system properties.

## Imported Typeface Transport

Typeface replacement is independent from font-scale mode selection. A configured
`Face` is loaded once when the target process installs its typeface hooks;
the selected face is then retained for that process lifetime.

TTF, OTF, and TTC are all supported font-library inputs. A TTC is inspected as
a collection: every face that passes preflight is registered, with its embedded
family/style name and original collection index. The app configuration sheet
owns face selection. An invalid selected face must leave the target app's
original Typeface in place; it must not fall back to face zero. This is stable
font-library behavior, not a Laboratory feature.

Collection aliases are collection metadata, not face names. They identify the
imported file in library management and archives; face selection always uses
the embedded face family/style label.

- The primary transport is the exported DPIS font provider. It opens DPIS-private
  font files as read-only, seekable descriptors after proving that the Binder
  caller owns a package currently configured for that exact face.
- Provider authorization reads the per-app `typefaceId` configuration source;
  it must not use catalog metadata as an authorization fallback. The catalog is
  local-only data in the dedicated `font_library` preference store. Older
  catalog data in `dpi_config` is a one-time migration source only and is
  removed after a successful copy.
- The provider exposes one face URI only. It must not expose catalog enumeration,
  arbitrary paths, or write operations.
- The root-published `/data/local/tmp` copy is a fallback for Provider failure,
  not the catalog authority. Private catalog storage remains authoritative. A
  failed cleanup of that optional copy must be recorded, but must not prevent
  the user from deleting the private font and its catalog entry.
- The font route uses one descriptor/file loader and passes the TTC index.
  After Provider failure, it tries the catalog file and then the published
  candidates in order: exact-ID TTF, OTF, TTC, followed by the shared TTC for a
  face ID. An unavailable or unloadable candidate does not stop the search;
  the first successfully loaded candidate wins. All candidates retain the selected
  index. If none loads, the app's original Typeface remains; a failed requested
  TTC face must not silently use face zero.
- File loads use `Typeface.Builder` without a fallback family, so a failed build
  remains a failure rather than the compatibility `createFromFile` default-font
  result. The Flutter native route extracts the selected TTC face to a standalone
  SFNT before asset replacement because JNI accepts a path without a face index.
  Flutter/Skia rendering of that extracted face still requires device evidence.
- Saving a different face affects the next target process creation. Do not add
  cross-process config reads to TextView or Paint hot paths.
- Feedback diagnostics record the typeface route as stable boundaries:
  `source_provider_loaded`, `source_fallback_loaded`, `hook_installed`,
  `replacement_hit`, and `load_failed`. Loading and replacement events reuse
  the existing per-process log deduplication, so TextView/Paint hot paths do
  not repeatedly append diagnostic records.

## Resources Font Event Gate

## Synchronous Field Mutation Scheduling

Compat field-rewrite routes keep `TextView`, `Paint`, and `TextPaint` setters
synchronous because callers must observe the target size before layout and draw
continue. Their shared mutation scheduler is a decision boundary, not a
background executor:

- an object whose current size is already the recorded target keeps that value
  when the same recorded base size is submitted again;
- this `kept` outcome is exported separately from `skipped`, so a diagnostic
  can measure duplicate setter calls removed by the scheduler;
- an external size drift, factor change, or new base size re-enters normal
  arbitration and may write a new target;
- a stronger TextView/resource provenance remains observationally authoritative
  for the Paint fallback;
- the keep decision avoids a redundant native setter. It does not suppress a
  genuinely new user/app size or defer a required mutation.

This boundary exists because the runtime evidence from comment-heavy screens
showed repeated Paint fallback applications and TextView setter reinforcement.
The optimization targets duplicate synchronous writes and layout invalidation;
it does not claim that every remaining frame delay is caused by DPIS.

The synchronous field scheduler has three cooperating layers: per-object Paint
provenance slots, an in-flight thread-local mutation stack for nested setters,
and a layout-stack heuristic for stronger TextView/resource ownership. The
stack is identity-bound and is not a process-global `(px, factor)` rewrite
cache: an independent Paint may legitimately submit the same unscaled size
later and must still be scaled once. A nested setter matching the active
transaction target passes through the original argument and is counted as
`kept`, not as a second `applied` mutation.

The app-process `resources_font` route may see two different runtime meanings
for the same target factor:

- Compose evidence can show that Resources has already applied the target
  factor, so Compose-heavy roots should read the base font scale to avoid
  double scaling.
- Resources read-path conflict evidence can show the same Resources owner
  alternating between base and target font scales. Once that event is observed,
  the read path should stabilize to the target font scale.

Read-path conflict evidence has higher priority than Compose base suppression:

```text
read-conflict target suppression
  > compose base suppression
  > observed-only state
```

Negative Compose observations may clear Compose base suppression, but must not
clear an already established read-conflict target suppression for the same
package and target factor.

In compat / field-rewrite font mode, the automatic domain set does not include
`resources_font`. Users can still enable it manually from the custom hook-chain
font page when an app needs read-path `fontScale` / `scaledDensity` values to
match the target. An SP setter still converts through the view's current
`scaledDensity`. When that ratio already equals the target font factor, within
the same 0.001 factor match used by provenance, the SP route records the size
as already handled and does not multiply again. This stop follows the metrics
on the view, including a viewport write that placed the target factor in
`scaledDensity` while `resources_font` stays off. A system ratio such as 1.25
against a 1.30 target is not a match. Absolute, dp, and paint sizes still
scale once. When enabled in compat mode, `resources_font` uses a mixed
Resources route:

- `ResourcesImpl.updateConfiguration` is installed as a low-frequency metrics
  seed so `scaledDensity` can be initialized before hot resource reads.
- `Resources.getConfiguration()` and `Resources.getDisplayMetrics()` remain
  the read-side fallback and event-gate observation points.
- When the plan installs `ResourcesRead` only for `resources_font`, the read
  path skips viewport target resolution, runtime marker reads, and
  `VirtualDisplayState` reuse. It may still keep `DisplayMetrics.densityDpi` /
  `density` synchronized with the current configuration before applying the
  font `scaledDensity`.
- In system font emulation, `ResourcesRead(getConfiguration)` does not force
  the target `fontScale` on every read. The target font scale is owned by the
  system/ActivityThread/Resources write and seed routes; read-side
  configuration writes remain a compat `resources_font` fallback. The
  process-wide `Resources.getSystem()` copy is the exception: emulation also
  overrides its configuration, because an app may read the system Resources
  instead of its own.
- In system font emulation, `ResourcesRead(getDisplayMetrics)` may still fill
  `DisplayMetrics.scaledDensity` from the target font factor. It must not use a
  lower system `Configuration.fontScale` or Compose base suppression to
  downgrade metrics that already reached the target.
- Compose runtime diagnostics may detach their layout listener after the
  package/target reaches read-conflict target suppression; at that point the
  Resources route has already proven the target-stabilization event.
- `ResourcesManager` write-side hooks stay owned by viewport routes and system
  font emulation. Compat `resources_font` should not install them by itself.

## Diagnostic Evidence Semantics

Font route performance aggregates distinguish three outcomes:

- `applied`: the route synchronously changed the framework object.
- `kept`: the route owns the current target value and avoided a redundant
  setter call.
- `skipped`: the callback was observed, but the route yielded to a stronger
  provenance owner or could not establish a safe target.

`kept` remains full-fidelity in the performance aggregate, but is not emitted
as one timeline/transport event per callback because it performs no mutation;
this keeps repeated setter observations from becoming diagnostic work on the
target thread.

TextView target-state cache entries carry the factor that produced the target.
An entry is eligible for `kept` only when that factor still matches the active
factor; a factor change therefore re-enters normal arbitration instead of
reusing an old target size. Current-size drift and a new base size remain
value-based invalidation boundaries, while the weak-key map still lets dead
TextViews be collected.

The `textview_current_px_fallback` route follows the same distinction. A
known target-sized `TextView` is `kept`; a `Resources` / SP / absolute route
that owns the value remains `skipped` for the fallback route. This prevents
the aggregate from understating scheduler hits or treating route arbitration
as a redundant-write optimization.

`textview_current_px_fallback` applied, kept, and setText-reinforce details
include `in=` / `out=` like SP and absolute rewrites. Begin and end of the
same callback keep that same detail string so latency pairing stays valid.
Kept remains aggregate-only and is not one timeline row per callback.

Paint mutation counters and latency measurements remain full-fidelity during
diagnostics. Caller stack text is sampled per Paint type and input-size bucket
to keep repeated stack formatting and transport payloads from becoming a
second source of jank; the sample is evidence for attribution, not the source
of the aggregate counts.

The Paint fallback's layout-ownership probe walks the caller stack, which costs
more than the rest of the callback. It is bounded in both regimes instead of
running on every APPLY decision:

- without a capture, a fixed per-process budget covers the first decisions;
- with a capture open, `LayoutProbeSchedule` samples one decision out of
  `CAPTURE_PROBE_STRIDE` (64) and a capture-scoped budget caps the total.

Both regimes keep the walk behind the same gate, so an open capture no longer
turns a scroll-heavy route into one full stack symbolication per mutation. The
exported `begin` → `applied` percentiles cannot show that cost either way,
because the walk happens before `begin`: a flat p50 does not rule the probe out.

## Documentation Rules

- Public route semantics belong here or in the runtime resync documents.
- Raw logs, screenshots, device paths, and app-specific investigation notes
  belong under `docs/private/` and must stay uncommitted unless intentionally
  sanitized.
- When changing font runtime routes, update this document if the mode tree or
  ownership boundary changes.
