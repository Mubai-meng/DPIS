# Shared Boundaries

Use this reference when a task adds or changes shared code under
`app/src/main/java/io/github/kwensiu/dpis/`, or when a new shared helper is proposed.

## Goal

Extract only the semantics that are truly framework-independent. Do not move
libxposed callback types, registration objects, or lifecycle entry types into
common code just because shared helpers and modern code ultimately mutate
similar runtime state.

## Boundary Order

1. State what behavior is shared at the product level.
2. State what remains libxposed-specific at the hook level.
3. Move only the shared semantic rule into common code.
4. Keep framework-owned registration, callback, and framework object handling in
   `app/src/modern/java/`.
5. Add comments where the shared code intentionally stops and flavor-specific
   code resumes.

## Good Shared Targets

- capability-independent config interpretation
- app/package scoping rules
- mutation policies
- route planner decisions
- value translation between stored config and runtime target

## Bad Shared Targets

- fake common hook interfaces that erase framework boundaries
- giant adapters whose only job is to hide libxposed types behind neutral wrappers
- helper layers that hide which layer owns install, callback, or fallback
- helpers that smuggle framework lifecycle timing into shared code

## Boundary Questions

- Is the extracted helper independent of hook framework types?
- Would this abstraction remain understandable if libxposed API changes?
- Does the abstraction reduce real duplication, or does it only flatten visual
  differences?
- Can fallback behavior still be explained clearly after the refactor?
- Has the lifecycle timing ownership between `modern` and shared code been
  called out explicitly?
