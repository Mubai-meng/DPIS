---
name: dpis-hook-api-routing
description: Project-local DPIS hook implementation and diagnosis workflow for libxposed API 102 routing. Use when implementing, reviewing, or debugging modern libxposed hooks, API 102 capability gating, modern flavor hook wiring, hook entry selection, or fallback behavior between libxposed framework capabilities.
---

# DPIS Hook API Routing

This is a project-local skill bundle. It keeps DPIS hook work aligned with the
repository's Modern libxposed API 102 behavior, while making capability
decisions explicit.

## Trigger

Use this skill before work involving:

- hook implementation under `app/src/modern/java/` or shared hook infrastructure under `app/src/main/java/io/github/kwensiu/dpis/`
- changes to shared runtime code that affects hook installation, callbacks, or capability gating
- deciding whether a new libxposed API or capability should be used or gated off
- diagnosing why a hook works on one framework/API level but not another
- reviewing branch changes whose main risk is hook entry, install, callback, or
  framework API compatibility
- adding or changing hooks on overloads that may forward to other hooked
  overloads

## Do Not Use

Do not use this skill for:

- ordinary UI changes unrelated to runtime hooks
- pure localization or documentation edits
- general Java cleanup that does not alter hook behavior or API routing
- route-policy diagnosis already covered by
  `docs/agents/skills/dpis-runtime-route-diagnose/SKILL.md` unless the task
  also requires API routing or capability selection

## Required Reads

Read only what applies to the task:

- Always read `AGENTS.md` and `CONTEXT.md`.
- For Modern/libxposed work, read
  [references/libxposed.md](references/libxposed.md).
- For shared-code boundaries or shared abstractions, read
  [references/migration.md](references/migration.md).
- For diagnosis or sign-off, read
  [references/verification-checklist.md](references/verification-checklist.md).
- For runtime route semantics, also read
  `docs/agents/skills/dpis-runtime-route-diagnose/SKILL.md` and the relevant
  living route document.

## Current baseline

DPIS ships a single Modern flavor requiring libxposed API 102. The former API 101
baseline and the Legacy Xposed82 flavor are retired. Historical API 101
references are comparison material only; do not add an API 101 or Legacy
fallback.

## Core Rule

Treat libxposed hook families inside `modern` with explicit capability
contracts.

- Keep framework-owned hook registration and callbacks within the modern hook
  infrastructure boundaries.
- Do not use a newer libxposed API only because the source compiles. First
  prove that the target framework API level and capability surface permit it.
- Every use of a newer API must have a fallback or a deliberate unsupported
  decision that is documented in code comments and the task summary.
- Unsupported framework API versions are rejected rather than silently
  downgraded.

## Workflow

1. Classify the touched code as `modern` or shared.
2. Identify the hook kind: method, resource, app-process, `system_server`,
   entry-point registration, or framework capability detection.
3. Pick the owning route:
   - Modern-specific: use the libxposed family route in
     `references/libxposed.md`.
   - Shared: define the framework boundary first, then read
     `references/migration.md`.
4. Prove the capability boundary before selecting a higher-capability behavior.
5. If a capability is absent, choose a behavior supported by the API 102
   baseline, a manual validation step, or documented non-support; do not revive
   API 101 or a Legacy fallback.
6. Implement the narrowest hook shape that preserves the framework boundary.
7. Verify entry, install, callback, visible effect, and fallback behavior with
   `references/verification-checklist.md`.

## Decision Order

Make decisions in this order:

1. Does this behavior belong in flavor-specific `modern` code or shared code?
2. What is the minimum API surface needed for the desired behavior?
3. Is that API surface guaranteed on the target framework?
4. If not, what is the fallback within libxposed API 102, manual validation, or
   explicit non-support?

Do not invert this order by starting from a preferred new API and searching for
somewhere to force it in.

## Implementation Rules

- Prefer `app/src/modern/java/` code over shared branching when the behavior is
  truly framework-specific.
- Prefer shared helpers only for stable concepts such as capability detection,
  planner decisions, or common config parsing.
- If a helper mentions framework callback types, hook registration objects, or
  framework-owned lifecycle entry types, it is no longer semantic-only shared
  code.
- Leave comments where the code chooses between API families or intentionally
  avoids a newer API. State the reason, not the obvious syntax.
- When a higher API path is optional, make the fallback path readable and test
  worthy. Do not hide it behind reflection-heavy indirection unless the
  framework contract requires it.
- When a hooked overload can forward into another hooked overload, preserve the
  reentrancy/depth guard across every pass-through call to the original method.
  Verify direct and forwarded call paths so nested hooks neither recurse nor
  suppress the intended outer behavior.
- When a framework or LSPosed UI exposes only one primary API version, do not
  assume that all runtime capability questions collapse to that label. Prove the
  capability actually used by the hook.
- Shared code must stay framework-neutral; do not leak libxposed callback types
  or lifecycle entry types into semantic-only helpers.

## Capability Proof

Treat `capability proven` as a task-level gate, not a vibe.

For a newer libxposed API path or a capability-gated feature, require all of
these before enabling it:

1. The framework exposes the required API version or capability signal.
2. The exact feature used by the newer path is identified in the task or code
   comments.
3. The modern flavor preserves its API 102 baseline or explicitly rejects an
   unsupported capability; API 101 and Legacy fallbacks are not reintroduced.
4. There is a concrete reason the newer path improves correctness, safety, or
   maintainability beyond style.
5. Verification covers both the chosen higher-capability path and the fallback
   path, at least by tests, logs, or an explicit unsupported decision.

Version number alone is acceptable only when the newer feature is fully defined
by that version boundary and the task does not rely on extra runtime probing for
that specific API. If feature-specific runtime probing exists and is cheap, use
it.
If a capability is absent, do not silently continue through a partial
higher-capability path.

## Templates

Use the template snippets only as starting points:

- [assets/libxposed-102-gated-hook-template.java](assets/libxposed-102-gated-hook-template.java)
- [assets/shared-capability-gate-template.java](assets/shared-capability-gate-template.java)

Adapt naming, ownership, and comments to the touched module instead of copying
the template shape verbatim.

## Output

When finishing hook work or review, report:

- flavor and hook family touched
- whether the change is modern-only or shared
- which libxposed capability boundary was assumed or proven
- fallback behavior when a newer API is unavailable
- tests, runtime checks, or log evidence used
- docs or route records updated
