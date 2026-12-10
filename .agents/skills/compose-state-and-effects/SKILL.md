---
name: compose-state-and-effects
description: Use when writing or reviewing Jetpack Compose state ownership, remember state, state hoisting, screen state holders, LaunchedEffect, DisposableEffect, SideEffect, Flow collection, navigation, snackbar, analytics, or focus requests.
---

# Compose state and effects

## Core principle

Give every piece of UI state one lowest responsible owner, then run imperative
work through the effect whose lifecycle follows that owner. Composition renders;
state and effects make rendering change safely.

A screen-ownership review is incomplete until it names the plain, previewable
content composable that receives immutable state and event callbacks separately
from app wiring and composition-owned runtime objects.

## Procedure

1. Establish the requested scope and visible behavioral requirements. Treat an
   ownership change as a finding only when code or task evidence shows a
   lifecycle, testability, business, or coordination need. In a focused
   contract or correctness review, a missing provider, owner, or writer that
   the code never needs is at most a noted risk; do not recommend ownership,
   default-value, or API-surface changes for it, even as optional.
2. Inventory mutable UI state, app state, event streams, app dependencies, and
   imperative work in the affected screen or component.
3. Place each state value at its lowest necessary owner: local UI state,
   hoisted state, a plain UI state holder, or a screen state holder.
4. For a screen boundary, keep durable data and intents in the wiring owner,
   Compose runtime objects in composition or a plain UI state holder, and
   rendering in a previewable content composable that takes immutable state
   and callbacks. Read [State hoisting](#ref-references-state-hoisting-md) for the
   implementation shape; naming only state and intents is not that boundary.
   Keep this content callable with sample state and callbacks; an `@Preview`
   wrapper is optional and is not required for the state-driven boundary.
   Before adding it, confirm the module declares its tooling; do not assume
   Compose runtime or UI dependencies provide it. Respect the task's file
   scope: do not add tooling or change build files unless authorized. If
   Preview tooling is needed but unavailable within scope, omit the wrapper
   and report the setup gap.
5. Choose an effect API whose lifecycle matches the work, and key it by the
   semantic input that should restart or dispose it.
6. Load the focused reference for every material concern below. Do not use a
   reference merely because its topic is adjacent.
7. Route frame-rate reads, cross-phase back-writing, and
   `@ReadOnlyComposable` contracts to [Compose performance](../compose-performance/SKILL.md).
   For that contract, distinguish a read of snapshot `State.value` from an
   operation that changes the composer; the state read alone is not a violation.
8. In an ownership review, name the owner and boundary for each concrete
   concern. Keep durable screen data in its state holder and say how the
   composable observes and renders it. Keep UI runtime objects such as
   `LazyListState` with the composition coordinating them. When moving one
   of those objects out of a model, distinguish it from the durable screen
   data that belongs in the model. Apply the
   previewable rendering seam in step 4 where the screen needs that split.
9. Finish when every state value has one owner, every effect has a justified
   lifecycle and key, and the UI can be previewed and tested without app
   dependencies. For review-only work, report no change when no evidence-backed
   issue remains; do not invent product requirements.

## Topic router

| Signal | Read |
|---|---|
| Bare local `var`, `remember { mutableStateOf(...) }`, state lists/maps, or reset state | [Local state](#ref-references-local-state-md) |
| State shared by siblings, UI state holders, ViewModel/component wiring, or previewable screen boundaries | [State hoisting](#ref-references-state-hoisting-md) |
| `LaunchedEffect`, `DisposableEffect`, `SideEffect`, `snapshotFlow`, `rememberCoroutineScope`, `rememberUpdatedState`, `produceState`, imperative `requestFocus`, callbacks, event Flow collection, snackbar, navigation, or analytics | [Side effects](#ref-references-side-effects-md) |
| Focus ownership and keyboard/TV/D-pad behavior | [Compose focus navigation](../compose-focus-navigation/SKILL.md) |
| Tests or previews for the resulting UI contract | [Compose UI testing patterns](../compose-ui-testing-patterns/SKILL.md) |

---

## Consolidated Reference Docs

> Consolidated from local skill reference files to keep repository file count compact. Read the sections above first; consult specific sections below only when needed.

<a id="ref-references-local-state-md"></a>
### Reference: `references/local-state.md`

# Compose state authoring

## Core principle

Mutable local UI state must survive recomposition and notify Compose when it changes.

## Procedure

1. For a mutable value in a composable scope, use `remember { mutableStateOf(...) }` (or `rememberSaveable` when recreation must preserve it). A bare local `var` resets on recomposition and does not invalidate UI.
2. Use `mutableStateListOf`/`mutableStateMapOf` for in-place observable collection changes. With `mutableStateOf(List)`, replace the list rather than mutating it.
3. Derive read-only results by reading snapshot collection contents during composition. Use `remember(keys) { ... }` for immutable inputs that change by replacement. Keep snapshot mutations in events and effects.
4. Route layout measurement consumed by sibling composition to [Compose performance](../../compose-performance/SKILL.md), and effect capture/lifecycle to [Side effects](side-effects.md).
5. Finish when local state has one composable owner, survives the required lifecycle, and changes invalidate the correct UI.

```kotlin
@Composable
fun Counter() {
    var count by remember { mutableStateOf(0) }
    Button(onClick = { count++ }) { Text("$count") }
}
```

```kotlin
val merged = parent + overlay
```

This reads both maps during composition, including when either is a snapshot
map mutated in place. Pass immutable maps by replacement and let overlay
entries take precedence on matching keys.

## Exceptions

- A local `var` inside `remember`'s producer, a non-composable callback, or a plain helper function is ordinary Kotlin state.
- Tests using `setContent` are composable scopes and follow the same rules.
- `produceState` has its own coroutine producer; do not add an inner `LaunchedEffect` just to produce it.

## Related

Focus behavior belongs in [Compose focus navigation](../../compose-focus-navigation/SKILL.md); `rememberUpdatedState` is effect-capture state, not a replacement for ordinary local UI state.

<a id="ref-references-side-effects-md"></a>
### Reference: `references/side-effects.md`

# Compose side effects

## Core principle

Composable bodies render; external work belongs to the smallest effect whose lifecycle matches that work.

## Procedure

1. Choose the effect from the table and keep network/business work in the appropriate screen holder unless the UI itself owns the keyed lifecycle.
2. Key an effect by the semantic input that should restart or dispose it. Do not use `Unit` to hide a changing identity, or a broad state object when one property owns the lifecycle.
3. For a long-lived effect that needs the latest callback without restarting, read a `rememberUpdatedState` value lazily inside the effect or a later callback. If a changed value should recreate work, use it as a key instead.
4. Collect event/side-effect flows in `LaunchedEffect`; collect render state near the state holder and render it as plain state. A `snapshotFlow` needs a terminal `collect`.
5. Pair every registration in `DisposableEffect` with `onDispose`; start click/gesture coroutines through `rememberCoroutineScope` rather than an event flag.
6. Route focus navigation semantics to [Compose focus navigation](../../compose-focus-navigation/SKILL.md) and measurement phase work to [Compose performance](../../compose-performance/SKILL.md).
7. Finish when work cannot run from composition, its restart/cleanup identity is explicit, and the current lifecycle owns cancellation.

| Need | API |
|---|---|
| Publish Compose state after successful recomposition | `SideEffect` |
| Register and unregister a listener/resource | `DisposableEffect(keys...)` |
| Suspending, deferred, or keyed work | `LaunchedEffect(keys...)` |
| Suspend work caused by a user event | `rememberCoroutineScope()` |
| Turn snapshot reads into a Flow | `snapshotFlow { ... }` in `LaunchedEffect` |

```kotlin
import androidx.compose.runtime.getValue // required by `by`; add setValue for `var`

val latestOnTimeout by rememberUpdatedState(onTimeout)
LaunchedEffect(Unit) {
    delay(1_000)
    latestOnTimeout()
}
```

Do not read `latestOnTimeout` eagerly in `remember { ... }`: that snapshots its initial value. Either key `remember` on the changing value or defer the read in a lambda. Likewise, do not use `rememberUpdatedState(userId)` to avoid restarting a collection that should follow `userId`.

```kotlin
DisposableEffect(owner, observer) {
    owner.lifecycle.addObserver(observer)
    onDispose { owner.lifecycle.removeObserver(observer) }
}
```

## Exceptions

- `SideEffect` publishes after every successful recomposition; use a keyed `LaunchedEffect` for one-shot work.
- Use lifecycle-aware state collection on Android where available; use `collectAsState()` where it is not.
- For focus-derived side work, use a keyed effect or `snapshotFlow`, never an `if` in the composable body.

<a id="ref-references-state-hoisting-md"></a>
### Reference: `references/state-hoisting.md`

# Compose state hoisting

## Core principle

Hoist state only as far as its logic needs it; screen wiring and plain rendering are separate owners.

## Procedure

1. List the state, operations, app dependencies, event streams, and effects that need coordination.
2. Choose the lowest owner from the table.
3. Extract a plain state holder only when coordinated UI behavior is a concept; keep a lone boolean or trivial text field local.
4. At a screen boundary, implement the three seams defined in the parent skill: small wiring owns app dependencies, durable data, and effects; composition or a plain UI state holder owns runtime UI objects; a plain composable receives immutable UI state and event callbacks. Do not make that content require runtime objects such as `LazyListState` or `FocusRequester`; it creates them or gives them remembered defaults so sample state alone renders it.
5. Keep frame-clock operations such as scrolling or drawer animation in a composition-scoped coroutine, not `viewModelScope`.
6. Save serializable values with `rememberSaveable`/a `Saver`, never runtime objects or callbacks.
7. Finish by stating the concrete boundary for an ownership review, or make no change when the existing owner already matches the evidence.

| Situation | Owner |
|---|---|
| One composable owns simple UI state | Local `remember` / `rememberSaveable` |
| Siblings or a parent share it | Lowest common composable owner |
| Related UI mechanics need named operations or coordinated state | Plain state holder remembered in composition |
| Repository calls, persistence, business rules, or screen state production | Screen-level holder such as `ViewModel` or component |
| App wiring and layout are mixed | Small wiring composable plus plain UI composable |

```kotlin
@Composable
fun ProfileScreen(component: ProfileComponent, modifier: Modifier = Modifier) {
    val state by component.state.collectAsStateWithLifecycle()
    ProfileContent(
        state = state,
        onNameChange = component::onNameChange,
        onSaveClick = component::save,
        onBackClick = component::back,
        modifier = modifier,
    )
}
```

A plain state holder can retain `LazyListState`, `FocusRequester`, `PagerState`, drawer state, and other UI mechanics created in composition. Pass business-relevant derived values across the screen boundary, but do not expose those runtime objects to the screen holder. When a child must coordinate the holder, accept it deliberately; otherwise pass plain values and callbacks.

## Exceptions

- Do not split a tiny one-off composable that already receives plain values and callbacks.
- Do not create a state-holder/UI overload for structural symmetry or a design-system primitive; use slots and modifiers for those APIs.
- If UI input drives repository-backed data, keep that input with the screen holder that produces the data.

## Related

- [Local state](local-state.md) for correct `remember` and snapshot-state authoring.
- [Side effects](side-effects.md) for effect APIs, keys, and cleanup.
- [Compose UI testing patterns](../../compose-ui-testing-patterns/SKILL.md) for testing plain UI without the app graph.
