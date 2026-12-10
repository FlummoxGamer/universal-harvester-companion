---
name: jetpack-compose-performance
description: Diagnose and optimize Android Jetpack Compose UI code. Use this skill
  when analyzing performance bottlenecks of existing code to minimize recomposition
  overhead and prevent dropped frames and UI lag.
license: Complete terms in LICENSE.txt
metadata:
  author: Google LLC
  last-updated: '2026-12-02'
  keywords:
  - Jetpack Compose
  - performance
  - UI development
  - optimization
  - recomposition
  - lazy layouts
  - graphics
  - stability
  - memory
  - allocation
  - jank
  - rendering
  - state computation
  - state derivation
  - snapshotFlow
  - produceState
  - derivedStateOf
  - computedStateOf
  - sharedElement
  - sharedBounds
  - CompositionLocal
---

## Foundational prerequisites

Before micro-optimizing composables, ensure standard production flags are in
place:

1. **Release Build**: Never profile or benchmark debuggable builds; ART runtime verification severely degrades performance.
2. **R8 Minification**: Keep R8 enabled to optimize bytecode and coroutine dispatch.
3. **Baseline Profiles**: Generate baseline profiles for critical user journeys (cold start, key scrolling feeds) so the ART VM pre-compiles and preloads classes ahead of time.

## Optimization audit workflow

1. **Exhaustive Scan** : Scan the target code against all 7 core categories in the following sections. Evaluate every `@Composable` function, modifier chain, and lazy-layout data model against all checklist rules rather than stopping after the first issue found.
2. **Mandatory Reference Read Before Flagging or Editing** : Whenever a file matches a rule in Categories 1--7, you **MUST** open and read the corresponding `references/*.md` file for the approved fix pattern and full scope guards **before** reporting a finding or editing code. Never rely on the summary bullets alone to write fixes.

## 1. State, snapshots, and stability ([references/state-and-stability.md](#ref-references-state-and-stability-md))

**MANDATORY** : Before flagging or fixing any issue in this category, you
**MUST** read [references/state-and-stability.md](#ref-references-state-and-stability-md).

- **Phase Deferral (Lambdas)** : Wrap frequently changing state reads in lambdas (such as `Modifier.offset` or `Modifier.graphicsLayer`) so reads occur in Layout or Draw phase rather than Composition.
- **Prohibit Backwards Writes (Verify Read-Before-Write Order)** : Never modify state in a later phase or after it has already been read in the same composition pass (`Read -> Write`, or `Composition Read -> Layout or Draw
  Write`). Prevent backwards writes across phases to avoid first-frame popping, jank, and infinite recomposition loops ([Backwards Write](#ref-references-android-develop-ui-compose-performance-backwards-write-md)). Do **not** flag a state assignment at the start of a composable (`Write ->
  Read` or `Composition Write -> Draw Read`) as a backwards write---a backwards write strictly requires a read of that state to precede the write.
- **Avoid Redundant State Wrapping in Composition (`Write -> Read`)** : Do not wrap synchronous values in `remember { mutableStateOf(...) }` only to overwrite them immediately at the top of composition before reading them (for example, `var path by remember { mutableStateOf(Path()) }; path =
  viewModel.getPath()`). While not a backwards write, this adds unnecessary slot table and `MutableState` snapshot overhead (and risks becoming a backwards write if a read is later added preceding the assignment); use a plain local `val` or read the value directly inside the target phase (such as `Modifier.drawWithCache`).
- **Explicit `remember` Keys \& Slot Overhead** : Always pass all input variables and composable parameters referenced inside `remember` as calculation keys. Remember that `remember` stores `keys + 1` objects in the slot table and checks key equality on every recomposition; only `remember` when allocations are heavy or identity must be preserved. Do **not** pass snapshot state values/properties (e.g. `state.value`) as keys when wrapping `derivedStateOf` (passing the `State` instance itself is fine if the instance reference can change).
- **`computedStateOf` vs `derivedStateOf` (Compose 1.13+)** : On Compose 1.13+, use `computedStateOf` for simple condition checks and filtered state from fast-changing inputs (such as `scrollState.value > 0`), which provides significantly faster invalidation than `derivedStateOf` (on Compose `< 1.13`, use `remember { derivedStateOf { ... } }`). Reserve `derivedStateOf` for heavy calculations that benefit from multi-read caching, or trivial calculations read frequently enough per composition (roughly `10 / numberOfStatesReadPerCalculation` times without invalidating between reads) to make up for the invalidation cost.
- **Synchronous State Derivation** : Audit for asynchronous `produceState` + `snapshotFlow` blocks observing Compose states (such as scroll positions or collection sizes); replace them with synchronous `remember { derivedStateOf
  { ... } }` (or `computedStateOf` on Compose 1.13+).
- **Trivial Primitives** : Prefer plain custom Kotlin getters (`get()`) over `derivedStateOf` or `computedStateOf` for simple boolean expressions and property lookups.
- **Snapshot Collections** : Use `SnapshotStateList.toList()` for repeated queries or iterations to avoid per-element read observation overhead.
- **Repeated State Reads** : Extract repeated Compose `State` property reads into a local variable at the top of the block.
- **State in Setters** : Avoid reading Compose `State` inside custom property setters; use a raw backing field when triggering change side-effects and batch multi-property updates.
- **Stability \& Skipping Trade-Offs (Skipping Isn't Free)** : Do not fixate on stability or treat `@Immutable`, `@Stable`, or `ImmutableList` as default solutions. Skipping a composable is not free: each parameter is stored in the slot table as if remembered, and all inputs must be compared on recomposition. [Strong Skipping Mode](#ref-references-android-develop-ui-compose-performance-stability-strongskipping-md) already skips composables with unstable parameters (including standard `kotlin.collections.List`) when instance equality (`===`) matches. Annotating models or using `ImmutableList` forces structural equality (`.equals()`), which can be significantly more expensive than recomposition itself for large collections or complex classes.
- **Never Add `@Stable`, `@Immutable`, or `ImmutableList` to Collection
  Models** : When writing or optimizing code, never add `@Immutable` or `@Stable` to models containing collections (`List`, `Set`, `Map`), and **never** recommend replacing `kotlin.collections.List<T>` with `ImmutableList<T>` (or adding `ImmutableList` to `stability_config.txt`). Calling `O(N)` `.equals()` on collections on every recomposition pass is more expensive than `O(1)` instance equality (`===`) under Strong Skipping Mode.
- **Scope Guard for Removing Existing `@Stable` / `@Immutable` Annotations
  (Large Lazy Datasets Only)** :
  - **When to Remove** : **Only** recommend removing existing `@Stable` or `@Immutable` annotations from data models when **both** conditions are met: (1) the model is used within a **lazy layout** (`LazyColumn`, `LazyRow`, `LazyGrid`, `Pager`, `ScalingLazyColumn`) as the input feed or item model, **and** (2) it contains a **large dataset or deep nested
    collection hierarchy** (e.g., feed streams, large lists of tags/items, or multi-level nested lists like `Post` with `List<Paragraph>` and `List<Markup>`), where recursive `O(N)` `.equals()` checks degrade scrolling and recomposition performance.
  - **When to Leave Untouched** : For all other existing `@Stable`, `@Immutable`, or `ImmutableList` usages in a codebase---such as non-lazy UI models, standalone components, or models with small/bounded collections (e.g., a card with a few badges, thumbnails, or metadata rows) where dataset size is small or unknown---**leave the existing
    annotations untouched and do not flag them** . Never blindly grep and flag all `@Stable`/`@Immutable` classes across a codebase without verifying they feed a lazy layout with a large dataset.
- **When to Add `@Stable` / `@Immutable` Under Strong Skipping Mode** : Flat `data class`es with `val` primitive/`String` properties in Compose modules are **already inferred as stable** by the compiler and use `.equals()` automatically---do not add redundant `@Immutable` annotations to them. Only add `@Stable` or `@Immutable` when the compiler cannot infer stability (e.g. classes from non-Compose modules or interfaces) **and** a data source (such as Room or MVI reducers) allocates new object instances for unchanged items on every emission, **provided** the class is small, flat, has no collections (`List`, `Set`, `Map`), and its `.equals()` check is trivial `O(1)`.
- **Make Composables Cheaper Instead of Forcing Skipping**: Do not overindex on recomposition counts. Skipping one composable during an active recomposition pass saves little time once composition is scheduled (scheduling and starting the recomposition pass is the bulk of the cost). Focus on making composables cheap to execute, deferring state reads to Layout/Draw, and verifying with benchmarks rather than assuming skipping improves performance.

## 2. Layouts and measurement optimization ([references/layouts.md](#ref-references-layouts-md))

**MANDATORY** : Before flagging or fixing any issue in this category, you
**MUST** read [references/layouts.md](#ref-references-layouts-md).

- **Coordinates \& Placement** : Avoid `onGloballyPositioned`; use `Modifier.onVisibilityChanged` for viewport tracking, `Modifier.onPlaced` or `Modifier.onLayoutRectChanged` for local bounds, and query `requireLayoutCoordinates()` on demand inside `Modifier.Node` event handlers.
- **Anchor Floating Content via Custom `Layout`** : When attaching floating labels or tooltips to a component, use a custom `Layout` measuring and placing both children relative to each other. Never track `onGloballyPositioned` coordinates in `MutableState` to position floating content with `offset`, which causes a 1-frame lag and schedules a second composition pass.
- **Phase Deferral for Offsets** : Wrap dynamic offsets in lambdas (`Modifier.offset { IntOffset(...) }`) to skip Composition straight to Layout.
- **Tree Depth \& Decorative Wrappers** : Avoid redundant wrapper `Box`es and decorative `Canvas` nodes; attach modifiers directly or use `Modifier.drawBehind`.
- **Subcomposition Overhead** : Avoid `BoxWithConstraints` / `SubcomposeLayout` inside hot paths and lazy items; prefer standard modifiers, `Modifier.layout`, or `LayoutModifierNode`.
- **Intrinsic Measurements**: Use intrinsic measurements judiciously and avoid deeply nested intrinsic chains.

## 3. Lazy layouts optimization ([references/lazy-layouts.md](#ref-references-lazy-layouts-md))

**MANDATORY** : Before flagging or fixing any issue in this category, you
**MUST** read [references/lazy-layouts.md](#ref-references-lazy-layouts-md).

- **Lazy Layout Scope Guard** : Directives for `key` and `contentType` apply **strictly** to Lazy containers (`LazyColumn`, `LazyRow`, `LazyGrid`). Never flag standard non-lazy containers (`Column`, `Row`, `Box`) iterating over collections.
- **Mandatory `contentType` and Primitive `key`** : Always specify both primitive `key`s (`Int`, `Long`, `String`) **and** `contentType`s for all items in lazy layouts (`LazyColumn`, `LazyRow`, `LazyGrid`). Never omit `contentType`: use `contentType = { item -> item.type }` with `items` and `contentType = { _, item -> item.type }` with `itemsIndexed`. Omitting `contentType` prevents Compose from reusing composition slots during scrolling.
- **In-Item Index Lookups** : Replace `list.indexOf(item)` with `itemsIndexed` to eliminate `O(N²)` lookups during layout passes.
- **Observable Selection \& State Queries** : Convert selection tracking from `mutableStateListOf` to an immutable `Set` in `MutableState` (`mutableStateOf(emptySet<String>())`), `mutableStateSetOf()`, or Map for `O(1)` lookups. Pass lambda providers (`isSelected: () -> Boolean`) to leaf composables to isolate recomposition from parent `items` scopes.
- **Propagate CompositionLocals in Lazy Items** : Avoid querying `CompositionLocal`s (`LocalContext.current`, `LocalDensity.current`, `LocalSharedTransitionScope.current`, scopes, etc.) inside individual lazy item composables; resolve them once in the parent container or screen and propagate the resolved values down as parameters.
- **Defer Shared Transitions in Lazy Items** : Put `Modifier.sharedBounds` or `Modifier.sharedElement` on lazy items behind visibility indicators (such as `Modifier.onVisibilityChanged` or viewport visibility checks) so offscreen or pre-fetched items do not instantiate transition scopes.
- **Item Count Derivations** : Read collection `.size` directly instead of wrapping list counts in `derivedStateOf`.
- **Small \& Bounded Lists** : Use standard `Row` or `Column` with `for` or `forEach` loops for small or bounded collections (e.g. 1 to 10 items) to eliminate lazy virtualization, measuring, and pre-fetching overhead.
- **Hoist Shared Flows** : Collect shared `Flow`s once in the parent container preceding lazy layouts; never call `collectAsStateWithLifecycle()` per visible item.
- **Avoid Side Effects in Pre-Fetched Items** : Never trigger analytics in `LaunchedEffect(Unit)` inside lazy items; use `Modifier.onVisibilityChanged` with dwell thresholds instead.

## 4. Animation and shared transitions ([references/animation.md](#ref-references-animation-md))

**MANDATORY** : Before flagging or fixing any issue in this category, you
**MUST** read [references/animation.md](#ref-references-animation-md).

- **Phase Deferral for Animated Properties** : Wrap fast-changing animated state reads (alpha, scale, rotation, color) in `Modifier.graphicsLayer { ...
  }` to bypass Composition and evaluate directly in the Draw phase.
- **Phase Deferral for Offsets \& Size** : Wrap animated offsets in `Modifier.offset { IntOffset(...) }` and animate constraints using `Modifier.layout { ... }` or `Modifier.animateBounds` to bypass recomposition during size transitions.
- **Defer Shared Transitions in Fast-Scrolling Lists** : Attach `Modifier.sharedBounds` or `Modifier.sharedElement` only when visible using `Modifier.onVisibilityChanged` to avoid modifier and observation instantiation costs on discarded pre-fetched items.
- **Lambda Providers** : Pass lambda providers (`() -> Float`) instead of raw animated values to child composables to keep state reads deferred to Draw or Layout.
- **Persistent `Animatable` in Nodes** : Store `Animatable` as a persistent member property on `Modifier.Node` and launch in `onAttach()` using `coroutineScope.launch`.

## 5. Effects, lifecycle, and threading ([references/effects-and-threading.md](#ref-references-effects-and-threading-md))

**MANDATORY** : Before flagging or fixing any issue in this category, you
**MUST** read [references/effects-and-threading.md](#ref-references-effects-and-threading-md).

- **Prohibit Direct Side-Effects in Body** : Never perform side-effects directly in the Composable body during composition; wrap them in `SideEffect`, `LaunchedEffect`, or user event callbacks.
- **Prohibit Non-Suspending `LaunchedEffect` \& Empty `DisposableEffect`** : Never use `LaunchedEffect` for synchronous operations (e.g. logging views or updating objects). Never use `DisposableEffect` with an empty `onDispose {}` block as a workaround. Use `SideEffect` instead (in Compose 1.12+, `SideEffect(keys) { ... }` supports keys directly; on Compose `<
  1.12`, `SideEffect` takes no arguments, so check the project's Compose version and track key changes with a `remember`ed holder inside `SideEffect { ... }`).
- **Cache Allocations in Body** : Wrap heavy object allocations (such as date formatters or complex paths) and expensive computations in `remember`.
- **Combine Related `LaunchedEffect`s** : Combine multiple `LaunchedEffect(Unit)` calls into a single `LaunchedEffect` with nested `launch { ... }` blocks to reduce effect node allocations and coroutine launcher overhead.
- **Effect Ordering \& Teardown Costs** : Understand effect execution order when composition changes are applied (`DisposableEffect` runs first, then `SideEffect`, while `LaunchedEffect` launches a coroutine on the composition's `CoroutineContext` that is dispatched asynchronously and is not guaranteed to wait until after Draw). Note that canceling a `LaunchedEffect` incurs coroutine cancellation and teardown overhead; avoid cycling `LaunchedEffect` keys frequently during animations or scrolling.
- **Main Thread Offloading** : Offload blocking I/O, heavy file parsing, and database operations to `withContext(Dispatchers.IO)` using `produceState`.
- **No Item-Level Impression Effects in Lazy Layouts** : Never use `LaunchedEffect` or `DisposableEffect` inside lazy items for impression logging. Lazy items are pre-composed before entering the viewport, causing premature or false impressions. Use `Modifier.onVisibilityChanged` with dwell thresholds instead.
- **Lifecycle-Aware Flow Collection** : Use `collectAsStateWithLifecycle()` for UI Flow collections that actively produce background work on Android, and `collectAsState()` for lightweight in-memory StateFlows or non-Android scopes.
- **Hoist Receivers \& Listeners** : Register system listeners and `BroadcastReceiver`s once at the screen level using `DisposableEffect`, not inside lazy list items.
- **Guard Optional Effects** : Guard effects with `if (callback != null)` before launching to prevent allocating empty coroutines and effect nodes.
- **Prevent Stale Captures** : Use `rememberUpdatedState` when long-running or looping coroutines in `LaunchedEffect` reference callbacks or parameters.
- **Replace Legacy Timers** : Replace `Handler.postDelayed` or `TimerTask` with `LaunchedEffect` and `delay()`.

## 6. Graphics and custom drawing ([references/graphics-performance.md](#ref-references-graphics-performance-md))

**MANDATORY** : Before flagging or fixing any issue in this category, you
**MUST** read [references/graphics-performance.md](#ref-references-graphics-performance-md).

- **Cache Drawing Allocations** : Replace decorative `Canvas` nodes with `Modifier.drawWithCache` to cache `Path`, `Paint`, and `Brush` allocations.
- **Prefer AsyncImage instead of Image** : Use Coil's `AsyncImage` for loading images from the internet and `painterResource` for drawables. `Image` is not optimized for caching and loading images and may cause performance issues.
- **Scope Fast-Changing Uniforms** : `remember` the `RuntimeShader` and `ShaderBrush` in composition, update size uniforms in `drawWithCache`, and per-frame uniforms in `onDrawBehind`.
- **Graphics Path Object Reuse** : Prefer `Path.rewind()` over `reset()` in hot draw loops to retain allocated buffers without reallocation.
- **Value Classes \& Primitive Collections** : Avoid generic tuples (`Pair`, `Triple`) and generic sets (`HashSet<Long>`); use `androidx.collection.MutableLongSet` and `androidx.compose.ui.util.packInts`.

## 7. Custom modifiers: `Modifier.Node` ([Custom modifiers guide](#ref-references-android-develop-ui-compose-custom-modifiers-md))

- **Modifier.Node Migration** : Migrate legacy `Modifier.composed` to
  `ModifierNodeElement` + `Modifier.Node` (or `DelegatingNode` when delegating
  to sub-nodes such as `SuspendingPointerInputModifierNode`) with capability
  interfaces (`DrawModifierNode`, `LayoutModifierNode`,
  `SemanticsModifierNode`, `CompositionLocalConsumerModifierNode` using
  `currentValueOf(...)`) to eliminate per-node subcomposition overhead and
  enable node reuse (see [Create custom modifiers with Modifier.Node](#ref-references-android-develop-ui-compose-custom-modifiers-md)):


  ```kotlin
  // Modifier factory
  fun Modifier.circle(color: Color) = this then CircleElement(color)

  // ModifierNodeElement
  private data class CircleElement(
      val color: Color
  ) : ModifierNodeElement<CircleNode>() {
      override fun create() = CircleNode(color)

      override fun update(node: CircleNode) {
          node.color = color
      }
  }

  // Modifier.Node
  private class CircleNode(
      var color: Color
  ) : DrawModifierNode, Modifier.Node() {
      override fun ContentDrawScope.draw() {
          drawCircle(color)
      }
  }
  ```

  <br />

- **On-Demand Coordinates** : Query `requireLayoutCoordinates()` on demand
  inside pointer or draw handlers in `Modifier.Node` rather than implementing
  `GlobalPositionAwareModifierNode.onGloballyPositioned`.

**IMPORTANT** : For more examples on how to migrate common modifiers to
Modifier.Node, you must read [Create custom modifiers with Modifier.Node](#ref-references-android-develop-ui-compose-custom-modifiers-md).

---

## Consolidated Reference Docs

> Consolidated from local skill reference files to keep repository file count compact. Read the sections above first; consult specific sections below only when needed.

<a id="ref-references-android-develop-ui-compose-custom-modifiers-md"></a>
### Reference: `references/android/develop/ui/compose/custom-modifiers.md`

Compose provides many [modifiers](https://developer.android.com/develop/ui/compose/modifiers) for common behaviors right out of the box,
but you can also create your own custom modifiers.

Modifiers have multiple parts:

- A modifier factory
  - This is an extension function on `Modifier`, which provides an idiomatic API for your modifier and allows modifiers to be chained together. The modifier factory produces the modifier elements used by Compose to modify your UI.
- A modifier element
  - This is where you can implement the behavior of your modifier.

There are multiple ways to implement a custom modifier depending on the
functionality needed. Often, the simplest way to implement a custom modifier is
to implement a custom modifier factory that combines other already defined
modifier factories. If you need more custom behavior, implement the modifier
element using the `Modifier.Node` APIs, which are lower level but provide more
flexibility.

## Chain existing modifiers together

It is often possible to create custom modifiers by using existing modifiers. For
example, [`Modifier.clip()`](https://developer.android.com/reference/kotlin/androidx/compose/ui/Modifier#(androidx.compose.ui.Modifier).clip(androidx.compose.ui.graphics.Shape)) is implemented using the `graphicsLayer`
modifier. This strategy uses existing modifier elements, and you provide your
own custom modifier factory.

Before implementing your own custom modifier, see if you can use the same
strategy.


```kotlin
fun Modifier.clip(shape: Shape) = graphicsLayer(shape = shape, clip = true)
```

<br />

Or, if you find you are repeating the same group of modifiers often, you can
wrap them into your own modifier:


```kotlin
fun Modifier.myBackground(color: Color) = padding(16.dp)
    .clip(RoundedCornerShape(8.dp))
    .background(color)
```

<br />

## Create a custom modifier using a composable modifier factory

You can also create a custom modifier using a composable function to pass values
to an existing modifier. This is known as a composable modifier factory.

> [!NOTE]
> **Note:** `composed {}` is no longer recommended due to performance concerns. See [Migrate from `Modifier.composed` to `Modifier.Node`](https://developer.android.com/develop/ui/compose/custom-modifiers-node) for details on how to migrate away from this modifier.

Using a composable modifier factory to create a modifier also lets you use
higher level compose APIs, such as [`animate*AsState`](https://developer.android.com/develop/ui/compose/animation/value-based#animate-as-state) and other [Compose
state backed animation APIs](https://developer.android.com/develop/ui/compose/animation/choose-api). For example, the following snippet shows a
modifier that animates an alpha change when enabled/disabled:


```kotlin
@Composable
fun Modifier.fade(enable: Boolean): Modifier {
    val alpha by animateFloatAsState(if (enable) 0.5f else 1.0f)
    return this then Modifier.graphicsLayer { this.alpha = alpha }
}
```

<br />

> [!WARNING]
> **Warning:** When creating custom modifiers, don't break the modifier chain. You must always reference `this` or else any modifiers previously added will be dropped. You can use `this then Modifier` as in the preceding example or implicitly using `return graphicsLayer { this.alpha = alpha }`.

If your custom modifier is a convenience method to provide default values from a
`CompositionLocal`, the easiest way to implement this is to use a composable
modifier factory:


```kotlin
@Composable
fun Modifier.fadedBackground(): Modifier {
    val color = LocalContentColor.current
    return this then Modifier.background(color.copy(alpha = 0.5f))
}
```

<br />

This approach has some caveats, which are detailed in the following sections.

#### `CompositionLocal` values are resolved at the call site of the modifier factory

When creating a custom modifier using a composable modifier factory, composition
locals take the value from the composition tree where they are created, not
used. This can lead to unexpected results. For example, consider the
composition local modifier example mentioned previously, implemented slightly
differently using a composable function:


```kotlin
@Composable
fun Modifier.myBackground(): Modifier {
    val color = LocalContentColor.current
    return this then Modifier.background(color.copy(alpha = 0.5f))
}

@Composable
fun MyScreen() {
    CompositionLocalProvider(LocalContentColor provides Color.Green) {
        // Background modifier created with green background
        val backgroundModifier = Modifier.myBackground()

        // LocalContentColor updated to red
        CompositionLocalProvider(LocalContentColor provides Color.Red) {

            // Box will have green background, not red as expected.
            Box(modifier = backgroundModifier)
        }
    }
}
```

<br />

If this is not how you expect your modifier to work, use a custom
[`Modifier.Node`](https://developer.android.com/develop/ui/compose/custom-modifiers#implement-custom) instead, as composition locals will be
correctly resolved at the usage site and can be safely hoisted.

#### Composable function modifiers are never skipped

Composable factory modifiers are never [skipped](https://developer.android.com/develop/ui/compose/mental-model#skips) because composable functions
that have return values cannot be skipped. This means your modifier function
will be called on every recomposition, which may be expensive if it recomposes
frequently.

#### Composable function modifiers must be called within a composable function

Like all composable functions, a composable factory modifier must be called from
within composition. This limits where a modifier can be hoisted to, as it can
never be hoisted out of composition. In comparison, non-composable modifier
factories can be hoisted out of composable functions to allow easier reuse and
improve performance:


```kotlin
val extractedModifier = Modifier.background(Color.Red) // Hoisted to save allocations

@Composable
fun Modifier.composableModifier(): Modifier {
    val color = LocalContentColor.current.copy(alpha = 0.5f)
    return this then Modifier.background(color)
}

@Composable
fun MyComposable() {
    val composedModifier = Modifier.composableModifier() // Cannot be extracted any higher
}
```

<br />

## Implement custom modifier behavior using `Modifier.Node`

[`Modifier.Node`](https://developer.android.com/reference/kotlin/androidx/compose/ui/Modifier.Node) is a lower level API for creating modifiers in Compose. It
is the same API that Compose implements its own modifiers in and is the most
performant way to create custom modifiers.

> [!NOTE]
> **Note:** There is another API for creating custom modifiers, [`composed {}`](https://developer.android.com/reference/kotlin/androidx/compose/ui/Modifier#(androidx.compose.ui.Modifier).composed(kotlin.Function1,kotlin.Function1)). This API is no longer recommended due to the performance issues it created. `Modifier.Node` was designed from the ground up to be far more performant than composed modifiers. For more details on the problems with composed modifiers, see the Android Dev Summit talk [Compose Modifiers Deep Dive](https://www.youtube.com/watch?v=BjGX2RftXsU).

### Implement a custom modifier using `Modifier.Node`

There are three parts to implementing a custom modifier using Modifier.Node:

- A [`Modifier.Node`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/Modifier.kt;l=184) implementation that holds the logic and state of your modifier.
- A [`ModifierNodeElement`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/ModifierNodeElement.kt;l=39) that creates and updates modifier node instances.
- An optional modifier factory, as detailed previously.

`ModifierNodeElement` classes are stateless and new instances are allocated each
recomposition, whereas `Modifier.Node` classes can be stateful and will survive
across multiple recompositions, and can even be reused.

The following section describes each part and shows an example of building a
custom modifier to draw a circle.

#### `Modifier.Node`

The `Modifier.Node` implementation (in this example, `CircleNode`) implements
the functionality of your custom modifier.


```kotlin
// Modifier.Node
private class CircleNode(var color: Color) : DrawModifierNode, Modifier.Node() {
    override fun ContentDrawScope.draw() {
        drawCircle(color)
    }
}
```

<br />

In this example, it draws the circle with the color passed in to the modifier
function.

A node implements `Modifier.Node` as well as zero or more node types. There are
different node types based on the functionality your modifier requires. The
preceding example needs to be able to draw, so it implements `DrawModifierNode`,
which lets it override the draw method.

The available types are as follows:

|---|---|---|
| **Node** | **Usage** | **Sample Link** |
| [`LayoutModifierNode`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/LayoutModifierNode.kt) | A `Modifier.Node` that changes how its wrapped content is measured and laid out. | [Sample](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/samples/src/main/java/androidx/compose/ui/samples/LayoutSample.kt;l=198) |
| [`DrawModifierNode`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/DrawModifierNode.kt) | A `Modifier.Node` that draws into the space of the layout. | [Sample](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/samples/src/main/java/androidx/compose/ui/samples/ModifierSamples.kt;l=313) |
| [`CompositionLocalConsumerModifierNode`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/CompositionLocalConsumerModifierNode.kt) | Implementing this interface lets your `Modifier.Node` read composition locals. | [Sample](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/samples/src/main/java/androidx/compose/ui/samples/ModifierCompositionLocalSample.kt;l=64) |
| [`SemanticsModifierNode`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/SemanticsModifierNode.kt) | A `Modifier.Node` that adds semantics key/value for use in testing, accessibility, and similar use cases. | [Sample](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/samples/src/main/java/androidx/compose/ui/samples/ModifierSamples.kt;l=338) |
| [`PointerInputModifierNode`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/PointerInputModifierNode.kt) | A `Modifier.Node` that receives [PointerInputChanges.](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/input/pointer/PointerEvent.kt) | [Sample](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/samples/src/main/java/androidx/compose/ui/samples/ModifierSamples.kt;l=366) |
| [`ParentDataModifierNode`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/ParentDataModifierNode.kt) | A `Modifier.Node` that provides data to the parent layout. | [Sample](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/foundation/foundation-layout/src/commonMain/kotlin/androidx/compose/foundation/layout/Box.kt;l=295) |
| [`LayoutAwareModifierNode`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/LayoutAwareModifierNode.kt) | A `Modifier.Node` which receives `onMeasured` and `onPlaced` callbacks. | [Sample](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/samples/src/main/java/androidx/compose/ui/samples/ModifierSamples.kt;l=405) |
| [`GlobalPositionAwareModifierNode`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/GlobalPositionAwareModifierNode.kt) | A `Modifier.Node` which receives an `onGloballyPositioned` callback with the final `LayoutCoordinates` of the layout when the global position of the content may have changed. | [Sample](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/samples/src/main/java/androidx/compose/ui/samples/ModifierSamples.kt;l=405) |
| [`ObserverModifierNode`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/ObserverModifierNode.kt) | `Modifier.Node`s that implement `ObserverNode` can provide their own implementation of `onObservedReadsChanged` that will be called in response to changes to snapshot objects read within an `observeReads` block. | [Sample](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/samples/src/main/java/androidx/compose/ui/samples/ModifierCompositionLocalSample.kt;l=64) |
| [`DelegatingNode`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/DelegatingNode.kt) | A `Modifier.Node` which is able to delegate work to other `Modifier.Node` instances. This can be useful to compose multiple node implementations into one. | [Sample](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/samples/src/main/java/androidx/compose/ui/samples/ModifierSamples.kt) |
| [`TraversableNode`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/TraversableNode.kt;l=28) | Allows `Modifier.Node` classes to traverse up/down the node tree for classes of the same type or for a particular key. | [Sample](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/integration-tests/ui-demos/src/main/java/androidx/compose/ui/demos/modifier/TraverseModifierDemo.kt;l=123) |

Nodes are automatically invalidated when update is called on their corresponding
element. Because our example is a `DrawModifierNode`, any time update is called
on the element, the node triggers a redraw and its color correctly updates. It
is possible to opt out of auto-invalidation, as detailed in the
[Opt out of node auto-invalidation](https://developer.android.com/develop/ui/compose/custom-modifiers#autoinvalidation) section.

#### `ModifierNodeElement`

A `ModifierNodeElement` is an immutable class that holds the data to create or
update your custom modifier:


```kotlin
// ModifierNodeElement
private data class CircleElement(val color: Color) : ModifierNodeElement<CircleNode>() {
    override fun create() = CircleNode(color)

    override fun update(node: CircleNode) {
        node.color = color
    }
}
```

<br />

`ModifierNodeElement` implementations need to override the following methods:

1. `create`: This is the function that instantiates your modifier node. This gets called to create the node when your modifier is first applied. Usually, this amounts to constructing the node and configuring it with the parameters that were passed in to the modifier factory.
2. `update`: This function is called whenever this modifier is provided in the same spot this node already exists, but a property has changed. This is determined by the `equals` method of the class. The modifier node that was previously created is sent as a parameter to the `update` call. At this point, you should update the nodes' properties to correspond with the updated parameters. The ability for nodes to be reused this way is key to the performance gains that `Modifier.Node` brings; therefore, you must update the existing node rather than creating a new one in the `update` method. In our circle example, the color of the node is updated.

Additionally, `ModifierNodeElement` implementations also need to implement
`equals` and `hashCode`. `update` will only get called if an equals comparison
with the previous element returns false.

> [!WARNING]
> **Warning:** Your `ModifierNodeElement` must implement `equals` and `hashCode` correctly and not rely on instance equality. Without this, your modifier node will be updated unnecessarily and perform poorly. Use a data class to achieve this automatically.

The preceding example uses a data class to achieve this. These methods are used
to check if a node needs updating or not. If your element has properties that
don't contribute to whether a node needs to be updated, or you want to avoid
data classes for binary compatibility reasons, then you can manually implement
`equals` and `hashCode`, for example, the
[padding modifier element](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/foundation/foundation-layout/src/commonMain/kotlin/androidx/compose/foundation/layout/Padding.kt;l=358).

#### Modifier factory

This is the public API surface of your modifier. Most implementations create the
modifier element and add it to the modifier chain:


```kotlin
// Modifier factory
fun Modifier.circle(color: Color) = this then CircleElement(color)
```

<br />

#### Complete example

These three parts come together to create the custom modifier to draw a circle
using the `Modifier.Node` APIs:


```kotlin
// Modifier factory
fun Modifier.circle(color: Color) = this then CircleElement(color)

// ModifierNodeElement
private data class CircleElement(val color: Color) : ModifierNodeElement<CircleNode>() {
    override fun create() = CircleNode(color)

    override fun update(node: CircleNode) {
        node.color = color
    }
}

// Modifier.Node
private class CircleNode(var color: Color) : DrawModifierNode, Modifier.Node() {
    override fun ContentDrawScope.draw() {
        drawCircle(color)
    }
}
```

<br />

## Common situations using `Modifier.Node`

When creating custom modifiers with `Modifier.Node`, here are some common
situations you might encounter.

### Zero parameters

If your modifier has no parameters, then it never needs to update and,
furthermore, doesn't need to be a data class. The following is a sample
implementation of a modifier that applies a fixed amount of padding to a
composable:


```kotlin
fun Modifier.fixedPadding() = this then FixedPaddingElement

data object FixedPaddingElement : ModifierNodeElement<FixedPaddingNode>() {
    override fun create() = FixedPaddingNode()
    override fun update(node: FixedPaddingNode) {}
}

class FixedPaddingNode : LayoutModifierNode, Modifier.Node() {
    private val PADDING = 16.dp

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints
    ): MeasureResult {
        val paddingPx = PADDING.roundToPx()
        val horizontal = paddingPx * 2
        val vertical = paddingPx * 2

        val placeable = measurable.measure(constraints.offset(-horizontal, -vertical))

        val width = constraints.constrainWidth(placeable.width + horizontal)
        val height = constraints.constrainHeight(placeable.height + vertical)
        return layout(width, height) {
            placeable.place(paddingPx, paddingPx)
        }
    }
}
```

<br />

### Reference composition locals

`Modifier.Node` modifiers don't automatically observe changes to Compose state
objects, like `CompositionLocal`. The advantage `Modifier.Node` modifiers have
over modifiers that are just created with a composable factory is that they can
read the value of the composition local from where the modifier is used in your
UI tree, not where the modifier is allocated, using [`currentValueOf`](https://developer.android.com/reference/kotlin/androidx/compose/ui/node/CompositionLocalConsumerModifierNode#(androidx.compose.ui.node.CompositionLocalConsumerModifierNode).currentValueOf(androidx.compose.runtime.CompositionLocal)).

However, modifier node instances don't automatically observe state changes. To
automatically react to a composition local changing, you can read its current
value inside a scope:

- `DrawModifierNode`: [`ContentDrawScope`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/DrawModifierNode.kt;l=31)
- `LayoutModifierNode`: [`MeasureScope`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/LayoutModifierNode.kt;l=64) \& [`IntrinsicMeasureScope`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/LayoutModifierNode.kt;l=87)
- `SemanticsModifierNode`: [`SemanticsPropertyReceiver`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/semantics/SemanticsProperties.kt;l=788)

This example observes the value of `LocalContentColor` to draw a background
based on its color. As `ContentDrawScope` does observe snapshot changes, this
automatically redraws when the value of `LocalContentColor` changes:


```kotlin
class BackgroundColorConsumerNode :
    Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {
    override fun ContentDrawScope.draw() {
        val currentColor = currentValueOf(LocalContentColor)
        drawRect(color = currentColor)
        drawContent()
    }
}
```

<br />

To react to state changes outside of a scope and automatically update your
modifier, use an [`ObserverModifierNode`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/ui/ui/src/commonMain/kotlin/androidx/compose/ui/node/ObserverModifierNode.kt).

For example, [`Modifier.scrollable`](https://cs.android.com/androidx/platform/frameworks/support/+/androidx-main:compose/foundation/foundation/src/commonMain/kotlin/androidx/compose/foundation/gestures/Scrollable.kt;l=269) uses this technique to
observe changes in `LocalDensity`. A simplified example is shown in the
following example:


```kotlin
class ScrollableNode :
    Modifier.Node(),
    ObserverModifierNode,
    CompositionLocalConsumerModifierNode {

    // Place holder fling behavior, we'll initialize it when the density is available.
    val defaultFlingBehavior = DefaultFlingBehavior(splineBasedDecay(UnityDensity))

    override fun onAttach() {
        updateDefaultFlingBehavior()
        observeReads { currentValueOf(LocalDensity) } // monitor change in Density
    }

    override fun onObservedReadsChanged() {
        // if density changes, update the default fling behavior.
        updateDefaultFlingBehavior()
    }

    private fun updateDefaultFlingBehavior() {
        val density = currentValueOf(LocalDensity)
        defaultFlingBehavior.flingDecay = splineBasedDecay(density)
    }
}
```

<br />

### Animate a modifier

`Modifier.Node` implementations have access to a `coroutineScope`. This allows
for use of the [Compose Animatable APIs](https://developer.android.com/develop/ui/compose/animation/value-based#animatable). For example, this snippet modifies
the `CircleNode` shown previously to fade in and out repeatedly:

> [!NOTE]
> **Note:** `Modifier.Node` can be reused in a composable. You can set the new state either by setting it in [`onAttach`](https://developer.android.com/reference/kotlin/androidx/compose/ui/Modifier.Node#onAttach()), or by resetting in [`onReset`](https://developer.android.com/reference/kotlin/androidx/compose/ui/Modifier.Node#onReset()).


```kotlin
class CircleNode(var color: Color) : Modifier.Node(), DrawModifierNode {
    private lateinit var alpha: Animatable<Float, AnimationVector1D>

    override fun ContentDrawScope.draw() {
        drawCircle(color = color, alpha = alpha.value)
        drawContent()
    }

    override fun onAttach() {
        alpha = Animatable(1f)
        coroutineScope.launch {
            alpha.animateTo(
                0f,
                infiniteRepeatable(tween(1000), RepeatMode.Reverse)
            ) {
            }
        }
    }
}
```

<br />

### Share state between modifiers using delegation

`Modifier.Node` modifiers can delegate to other nodes. There are many use cases
for this, such as extracting common implementations across different modifiers,
but it can also be used to share common state across modifiers.

For example, a basic implementation of a clickable modifier node that shares
interaction data:


```kotlin
class ClickableNode : DelegatingNode() {
    val interactionData = InteractionData()
    val focusableNode = delegate(
        FocusableNode(interactionData)
    )
    val indicationNode = delegate(
        IndicationNode(interactionData)
    )
}
```

<br />

### Opt out of node auto-invalidation

`Modifier.Node` nodes automatically invalidate when their corresponding
`ModifierNodeElement` calls update. For complex modifiers, you might want to opt
out of this behavior to gain more fine-grained control over when your modifier
invalidates phases.

This is particularly useful if your custom modifier modifies both layout and
draw. Opting out of auto-invalidation lets you just invalidate draw when only
draw-related properties, such as `color`, change. This avoids invalidating
layout and can improve your modifier's performance.

A hypothetical example of this is shown in the following example with a modifier
that has a `color`, `size`, and `onClick` lambda as properties. This modifier
invalidates only what is required, skipping any unneeded invalidation:


```kotlin
class SampleInvalidatingNode(
    var color: Color,
    var size: IntSize,
    var onClick: () -> Unit
) : DelegatingNode(), LayoutModifierNode, DrawModifierNode {
    override val shouldAutoInvalidate: Boolean
        get() = false

    private val clickableNode = delegate(
        ClickablePointerInputNode(onClick)
    )

    fun update(color: Color, size: IntSize, onClick: () -> Unit) {
        if (this.color != color) {
            this.color = color
            // Only invalidate draw when color changes
            invalidateDraw()
        }

        if (this.size != size) {
            this.size = size
            // Only invalidate layout when size changes
            invalidateMeasurement()
        }

        // If only onClick changes, we don't need to invalidate anything
        clickableNode.update(onClick)
    }

    override fun ContentDrawScope.draw() {
        drawRect(color)
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints
    ): MeasureResult {
        val size = constraints.constrain(size)
        val placeable = measurable.measure(constraints)
        return layout(size.width, size.height) {
            placeable.place(0, 0)
        }
    }
}
```

<br />

<a id="ref-references-android-develop-ui-compose-performance-backwards-write-md"></a>
### Reference: `references/android/develop/ui/compose/performance/backwards-write.md`

Compose executes a frame in three strictly ordered, forward-flowing phases:
![Three forward-flowing phases: 1. Composition, 2. Layout, 3. Drawing](https://developer.android.com/static/develop/ui/compose/performance/images/compose_phases.png) **Figure 1.** The three phases of a Compose frame

1. **Composition** : Runs `@Composable` functions to build and update the UI tree.
2. **Layout**: Measures children and then places them.
3. **Drawing**: Emits canvas draw commands to render pixels to the screen.

Whenever a Compose `State` is **read** during any phase, Compose automatically
**records a dependency** between that state and the corresponding phase.

*** ** * ** ***

## What makes a write "backwards"?

A **backwards write** occurs whenever **a state is modified in a later phase**
(or in a downstream scope---meaning a composable scope executed later in order
within the same composition pass) **than where it was read**, forcing Compose to
recompose by scheduling an earlier phase or composable to run again. A backwards
write is an unoptimized recomposition loop.
![Example of backwards write through the recomposition loop phases](https://developer.android.com/static/develop/ui/compose/performance/images/recomposition-loop.png) **Figure 2.** Example of backwards write through the recomposition loop phases

## Consequences of backwards writes

Backwards writes aren't necessarily a bad thing, and they don't always trigger
crashes, but they are inefficient and can harm app performance in several ways:

- **Extra frame rendering and dropped frames**: A backwards write forces Compose to execute redundant composition passes across consecutive frames, wasting CPU and GPU resources and potentially causing jank.
- **First-frame correctness issues**: If your component requires a backwards write to resolve its final dimensions or state, the first frame is rendered with invalid, default, or unsettled data (such as zero size or an incorrect offset). This causes visible visual popping or layout flashing when the second frame renders.
- **Infinite recomposition loops**: If a state change alters layout sizing, and layout sizing continuously writes back a new value to state, you can risk creating an infinite frame loop where the screen constantly recomposes every frame without ever stabilizing.

## Forward flow through phases

State changes should always flow **forward** through the phases:

| **Read Phase** | **Write Context** | **Acceptable?** | **Why** |
|---|---|---|---|
| **Layout** (`Modifier.offset { }`) | **Composition** | Yes | Composition updates the state → Layout reads it later in the same frame without recomposing. |
| **Draw** (`graphicsLayer { }`, `drawBehind { }`) | **Composition** | Yes | Composition updates the state → Draw reads it in the final phase. Composition and Layout are skipped entirely. |
| **Draw** | **Layout** | Yes | Layout updates the state, and draw reads it, valid flow. |
| **Composition** | Event Callback (`onClick`, `onValueChange`) driving state change. **Note**: layout callbacks do not count as events. | Yes | An event mutates state that is used to drive composition. If the event happens out-of-frame (not in Composition, Layout or Draw), this is valid. |
| **Composition** | Coroutine (`LaunchedEffect`) | Yes - with caution | Asynchronously updates state in response to lifecycle/events. Writes from effects can be valid, but can point to inefficient state layering. They should be avoided where possible. |
| **Placement (In Layout)** | **Measure (In Layout)** | Yes | In Layout, updating the state then reading that state in placement is acceptable. |
| **Measure (In Layout)** | **Placement (In Layout)** | **No - backwards write** | Writing to state in placement that's then further in the read state, causes remeasure loop. |
| **Composition** | **Layout** (`onSizeChanged`, `LayoutModifier`) | **No** - **Backwards write** | Layout invalidates Composition → Recomposition loop. |
| **Composition** | **Draw** (`drawWithContent`, `Canvas`) | **No - Backwards write** | Draw invalidates Composition → Recomposition loop. |

## Phase combinations: Backwards versus forward

The following are examples of backwards writes within Compose and how you can
resolve them.

### Backwards: Reading in Composition, writing in Layout

- **What happens** : Composition reads `componentHeight` to determine what UI to emit. Later in the frame, the Layout phase measures or places views and writes a new value to `componentHeight` (for example, using `onSizeChanged`, `onGloballyPositioned`, or custom `LayoutModifier`).
- **Result** : Modifying `componentHeight` in Layout invalidates the Composition phase that was just completed. Note that `onSizeChanged` reports size after the layout measurement pass completes. If the updated state value stabilizes on the next pass, the recomposition may halt after **one extra
  frame** ; however, if the new value continues to alter the size, it results in an infinite frame loop. Furthermore, `onGloballyPositioned` runs after both layout and placement, making state writes inside it even more susceptible to continuous recomposition and relayout loops across consecutive frames.


```kotlin
// ❌ BAD: Read in Composition, Written in Layout (onSizeChanged)
@Composable
fun BadAspectRatioImage(painter: Painter) {
    var calculatedHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current

    // State read during COMPOSITION:
    Image(
        painter = painter,
        contentDescription = "Dynamic Image",
        modifier = Modifier
            .fillMaxWidth()
            .height(calculatedHeight)
            .onSizeChanged { size ->
                // State write during LAYOUT phase!
                // Triggers backwards write and recomposition pass
                val aspectRatio = 16f / 9f
                val widthDp = with(density) { size.width.toDp() }
                calculatedHeight = widthDp / aspectRatio
            }
    )
}

// ✅ GOOD: Measure and calculate aspect ratio height in Phase 2 (Layout) without recomposition
@Composable
fun GoodAspectRatioImage(
    painter: Painter,
    aspectRatio: Float = 16f / 9f,
    modifier: Modifier = Modifier
) {
    Layout(
        content = {
            Image(
                painter = painter,
                contentDescription = "Dynamic Image"
            )
        },
        modifier = modifier
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = (width / aspectRatio).toInt() // Illustrative, you can use Modifier.aspectRatio()
        val imageConstraints = constraints.copy(
            minWidth = width,
            maxWidth = width,
            minHeight = height,
            maxHeight = height
        )
        val placeable = measurables.first().measure(imageConstraints)
        layout(width, height) {
            placeable.placeRelative(0, 0)
        }
    }
}
```

<br />

### Backwards: Reading in Composition, writing in Drawing

- **What happens** : State is read in the Composable body (Composition phase), but mutated inside `Modifier.drawWithContent`, `Modifier.drawBehind`, or `Canvas` (Draw phase).
- **Result**: Draw phase mutates state → Composition invalidated → endless loop.


```kotlin
// ❌ BAD: Read in Composition, Written in Draw ()
@Composable
fun BadBackwardsWriteDraw() {
    var componentHeight by remember { mutableStateOf(0.dp) }
    // State read during COMPOSITION:
    Text(
        text = "Height is: $componentHeight",
        modifier = Modifier.drawBehind {
            // State write during the DRAW phase!
            // Invalidates Composition -> triggers recomposition loop!
            componentHeight = size.height.dp
        }
    )
}
```

<br />

### Backwards: Reading in Composition, writing in Composition (same phase)

- **What happens** : Reading `count` in composable function, and modifying `count` directly in another composables content slot after reading it.
- **Result**: The snapshot system records the read and subsequent write within the same composition pass, immediately invalidating the current scope.


```kotlin
// ❌ BAD: Direct write in Composable body after read
@Composable
fun BadCounter() {
    var count by remember { mutableIntStateOf(0) }
    Text("Count: $count") // State read in Composition
    Button(onClick = {}) {
        count++ // State write in Composition (Backwards write!)
    }
}
// Acceptable - but error-prone as someone may add a read before the write : Direct write in Composable body before read
@Composable
fun OkCounter() {
    var count by remember { mutableIntStateOf(0) }
    Button(onClick = {}) {
        count++ // State  write in Composition
    }
    Text("Count: $count") // State read in Composition
}
```

<br />

> [!NOTE]
> **Note:** A backwards write strictly requires a state read to precede the state write (`Read -> Write`). Assigning to a `MutableState` at the start of a composable before any read occurs (`Write -> Read`, or writing in Composition and reading later in the Draw phase) is not a backwards write. However, wrapping a synchronous value in `remember { mutableStateOf(...) }` only to overwrite it immediately in Composition adds unnecessary `MutableState` and slot table overhead (and risks becoming a backwards write if a read is later added before the assignment)---prefer a plain local `val` or read the value directly in the target phase.

*** ** * ** ***

## Key rules to prevent backwards writes

1. **Don't write to state in `onGloballyPositioned`, `onSizeChanged`,
   `onPlaced`, `onLayoutRectChanged`, or `LayoutModifier` if that state is read
   in Composition** as this causes the first-frame-correctness problem.
   - If layout coordinates or sizes are only needed for custom drawing, read them directly in the Draw or Layout phase (for example, using `Modifier.drawWithCache` or `Modifier.layout`).
   - **For Window-Level Sizing (`WindowWidthSizeClass`):** Hoist size observation to the window level. Composition branches on window size classes before local measurement occurs.
   - **Keep Composition Uniform:** Use a single custom Layout or components like `FlowRow` or `LazyVerticalGrid` that adjust measurement and placement during Phase 2 without recomposing or altering state used in composition.
   - **Use Sub-composition:** Use `BoxWithConstraints` or `SubcomposeLayout` when child composables must branch based on local width or height. Use caution: Subcomposition carries a performance cost and can usually be avoided.
   - **As a last resort:** Allow the first frame to be wrong, storing size in `onSizeChanged` to trigger a second frame recomposition. This causes visible layout popping, jank, and risks infinite loops.
2. **Don't mutate state after it's read the first time in composition** :
   - Although you may safely write to `MutableState` objects during composition outside of a `SideEffect`, take special care to ensure that you don't write to a state that you may have previously read in composition. It's recommended to use `rememberUpdatedState` when this need for a state write in composition arises. Writing to a state during composition in another way is usually a sign of a missing effect or an inappropriately designed state or composable. Remember that composition is optimistic and always executes with the latest value of a state, so you may not see all state changes in recompositions. UI updates shouldn't be used as a way of handling one-time events, which makes it uncommon for a state's value to require being updated as a result of recomposing.
   - Avoid mutating states that are observed outside of composition (for example, `ViewModel` fields or `isVisible` flags). State writes that affect composition belong in event lambdas (`onClick`), coroutines (`LaunchedEffect`), or side effects (`SideEffect`). `rememberUpdatedState` is an exception as it is designed to mutate state that is only used in `@Composable` body.
3. **Defer state reads to the latest possible phase** :
   - Reading states in Draw (`Modifier.graphicsLayer { alpha = ... }`) or Layout (`Modifier.offset { IntOffset(...) }`) ensures that changes only invalidate Phase 2 or 3, completely skipping Phase 1 (Composition).

<a id="ref-references-android-develop-ui-compose-performance-stability-strongskipping-md"></a>
### Reference: `references/android/develop/ui/compose/performance/stability/strongskipping.md`

Strong Skipping is a mode available in the Compose compiler. When enabled, it
changes the compiler's behavior in two ways:

- Composables with unstable parameters become [skippable](https://developer.android.com/develop/ui/compose/performance/stability#functions)
- Lambdas with unstable captures are [remembered](https://developer.android.com/develop/ui/compose/state#state-in-composables)

> [!NOTE]
> **Note:** Strong Skipping is enabled by default in Kotlin 2.0.20. The full list of options are available in the [Compose Compiler Gradle Plugin reference](https://kotlinlang.org/docs/compose-compiler-options.html).

## Enable strong skipping mode

Strong skipping is enabled by default in Kotlin 2.0.20.

To enable strong skipping for a Gradle module in a release prior to 2.0.20,
include the following option in
the `composeCompiler` block of your Gradle configuration:

    android { ... }

    composeCompiler {
       enableStrongSkippingMode = true
    }

## Composable skippability

Strong skipping mode relaxes some of the [stability](https://developer.android.com/develop/ui/compose/performance/stability) rules normally applied
by the Compose compiler when it comes to skipping and composable functions. By
default, the Compose compiler marks a composable function as skippable if all of
its arguments have stable values. Strong skipping mode changes this.

With strong skipping enabled, all restartable composable functions become
skippable. This applies whether or not they have unstable parameters.
Non-restartable composable functions remain unskippable.

### When to skip

To determine whether to skip a composable during recomposition, Compose compares
the value of each parameter with their previous values. The type of comparison
depends on the [stability](https://developer.android.com/develop/ui/compose/performance/stability) of the parameter.

- Unstable parameters are compared using instance equality (`===`)
- Stable parameters are compared using object equality (`Object.equals()`)

If all parameters meet these requirements, Compose skips the composable during
recomposition.

You might want a composable to opt out of strong skipping. That is, you might
want a restartable but non-skippable composable. In this case, use the
`@NonSkippableComposable` annotation.


```kotlin
@NonSkippableComposable
@Composable
fun MyNonSkippableComposable() {}
```

<br />

### Annotate classes as stable

If you want an object to be compared using object equality (`Object.equals()`)
instead of instance equality (`===`), continue to annotate the given class with
`@Stable` or `@Immutable`.

Keep the following trade-offs in mind before adding `@Stable` or `@Immutable`:

- **Classes with stable properties in Compose modules are already stable** : A class with `val` properties of stable types in a module compiled with the Compose compiler is automatically inferred as stable and uses `.equals()` without needing `@Immutable` or `@Stable`.
- **Only annotate classes with cheap `.equals()` checks** : Add `@Stable` or `@Immutable` when the compiler can't infer stability (such as classes from non-Compose modules) and new instances with identical values are frequently allocated, provided the class's `.equals()` check is inexpensive.
- **Be cautious when annotating models with collections** : Adding `@Stable` or `@Immutable` to models containing collections (or replacing `List` with `ImmutableList`) causes Compose to compare every element in the collection with `.equals()` on each recomposition pass. For large collections or models used in lazy layouts (`LazyColumn`, `LazyRow`, `LazyGrid`), comparing every element can be slower than using instance equality (`===`) or recomposing directly.

## Lambda memoization

Strong skipping mode also enables more [memoization](https://en.wikipedia.org/wiki/Memoization) of lambdas
inside composables. With strong skipping enabled, every lambda inside a
composable function will be automatically remembered.

### Examples

To achieve memoization of lambdas inside composables when using strong skipping,
the compiler wraps your lambda with a `remember` call. It is keyed with the
captures of the lambda.

Consider a case where you have a lambda as in the following example:


```kotlin
@Composable
fun MyComposable(unstableObject: Unstable, stableObject: StableObject) {
    val lambda = {
        use(unstableObject)
        use(stableObject)
    }
}
```

<br />

With strong skipping enabled, the compiler memoizes the lambda by wrapping it in
a `remember` call:


```kotlin
@Composable
fun MyComposable(unstableObject: Unstable, stableObject: StableObject) {
    val lambda = remember(unstableObject, stableObject) {
        {
            use(unstableObject)
            use(stableObject)
        }
    }
}
```

<br />

The keys follow the same comparison rules as composable functions. The runtime
compares unstable keys using instance equality. It compares stable keys using
object equality.

> [!NOTE]
> **Note:** This is slightly different to a typical `remember` call where the Compose runtime compares all keys using object equality.

### Memoization and recomposition

This optimization greatly increases the number of composables that the runtime
skips during recomposition. Without memoization, the runtime is much more likely
to allocate a new lambda to any composable that takes a lambda parameter during
recomposition. As a result, the new lambda has parameters that are not equal to
the last composition. This results in recomposition.

> [!NOTE]
> **Note:** A common misconception is that lambdas with unstable captures are themselves unstable objects. This is not true. The Compose compiler always considers lambdas to be stable. However, with Strong skipping disabled, the compiler does not memoize them and the runtime allocates them during recomposition. As such, lambdas with unstable captures cause Compose not to skip composables because they have unequal parameters.

### Avoid memoization

If you have a lambda that you don't want to memoize, use the `@DontMemoize`
annotation.


```kotlin
val lambda = @DontMemoize {
    // ...
}
```

<br />

## APK Size

When compiled, skippable Composables result in more generated code than
composables that are not skippable. With strong skipping enabled, the compiler
marks nearly all composables as skippable and wraps all lambdas in a
`remember{...}`. Due to this, enabling strong skipping mode has a very small
impact on the APK size of your application.

Enabling strong skipping in [Now In Android](https://github.com/android/nowinandroid) increased the APK
size by 4kB. The difference in size largely depends on the number of previously
unskippable composables that were present in the given app but should be
relatively minor.

<a id="ref-references-animation-md"></a>
### Reference: `references/animation.md`

## 1. Phase deferral for animations (skip Composition to Draw and Layout)

When animating visual properties (such as alpha, scale, rotation, color, or
translation), never read the animated state directly in the Composable body
during the Composition phase. Reading state during composition causes the
reading recompose scope (and any non-skippable children) to recompose on every
animation tick (60 to 120 times per second).

Wrap animated state reads in lambdas so evaluation is deferred to the **Draw**
or
**Layout** phase.

### A. Alpha, rotation, and scale: defer to Draw with `graphicsLayer`

- **Bad (Recomposes on every animation frame)**:


  ```kotlin
  val alpha by animateFloatAsState(targetValue = targetAlpha, label = "Alpha")
  // Reading alpha here registers a composition dependency on every frame
  Box(modifier = Modifier.alpha(alpha))
  ```

  <br />

- **Optimized (Bypasses Composition and Layout, evaluates in Draw phase)**:


  ```kotlin
  val alpha by animateFloatAsState(targetValue = targetAlpha, label = "Alpha")
  // graphicsLayer with lambda skips composition and runs in the draw phase
  Box(
      modifier = Modifier.graphicsLayer {
          this.alpha = alpha
      }
  )
  ```

  <br />

### B. Animated offsets: defer to Layout with `Modifier.offset`

- **Bad (Recomposes on every pixel shift)**:


  ```kotlin
  val animatedOffset by animateDpAsState(
      targetValue = targetOffset,
      label = "Offset",
  )
  Box(modifier = Modifier.offset(x = animatedOffset, y = 0.dp))
  ```

  <br />

- **Optimized (Skips Composition, goes straight to Layout phase)**:


  ```kotlin
  val animatedOffset by animateIntAsState(
      targetValue = targetOffsetPx,
      label = "Offset",
  )
  Box(
      modifier = Modifier.offset {
          IntOffset(x = animatedOffset, y = 0)
      }
  )
  ```

  <br />

### C. Animated size: defer to Layout with `Modifier.layout` or `animateBounds`

Animating container dimensions using `animateDpAsState` and `Modifier.size(...)`
directly in the Composable body triggers recomposition of the composable and its
children on every animation tick.

Use layout-phase constraint animation or Lookahead bounds animation instead:

- **Bad (Recomposes entire subtree on every animation frame)**:


  ```kotlin
  val animatedSize by animateDpAsState(
      targetValue = targetSize,
      label = "Size",
  )
  Box(modifier = Modifier.size(animatedSize))
  ```

  <br />

- **Optimized (Phase Deferral with `Modifier.layout`)**: Animate constraints
  in the layout pass without re-triggering composition:


  ```kotlin
  val animatedWidth by animateIntAsState(
      targetValue = targetWidthPx,
      label = "Width",
  )
  Box(
      modifier = Modifier.layout { measurable, constraints ->
          val placeable = measurable.measure(
              constraints.copy(
                  minWidth = animatedWidth,
                  maxWidth = animatedWidth
              )
          )
          layout(placeable.width, placeable.height) {
              placeable.placeRelative(0, 0)
          }
      }
  )
  ```

  <br />

- **Optimized (Lookahead Scope with `animateBounds`)** : Inside a
  `LookaheadScope`, animate size changes smoothly using `animateBounds`:


  ```kotlin
  with(lookaheadScope) {
      Box(modifier = Modifier.animateBounds(this, Modifier.size(finalSize)))
  }
  ```

  <br />

### D. Custom composable parameters (lambda providers)

When creating custom composables that animate properties internally, pass a
lambda provider (`alphaProvider: () -> Float` or `offsetProvider: () ->
IntOffset`) instead of the raw animated value. This allows the caller to avoid
reading the state in Composition and allows the child to defer the read to
`graphicsLayer` or `offset`.

- **Bad (Caller must read state in Composition to pass Float)**:


  ```kotlin
  @Composable
  fun AnimatedCard(alpha: Float) {
      Box(modifier = Modifier.graphicsLayer { this.alpha = alpha })
  }
  ```

  <br />

- **Optimized (Caller passes lambda; read is deferred until child's Draw
  phase)**:


  ```kotlin
  @Composable
  fun AnimatedCard(alphaProvider: () -> Float) {
      Box(modifier = Modifier.graphicsLayer { this.alpha = alphaProvider() })
  }
  ```

  <br />

## 2. Shared transitions and shared elements (`SharedTransitionScope`)

`SharedTransitionScope` enables coordinated bounds and element transitions
across layouts and navigation destinations.

### 1. Defer `sharedBounds` and `sharedElement` in fast-scrolling lists

**Recommendation:** For long or fast-scrolling lists (`LazyColumn`, `LazyRow`,
`LazyVerticalGrid`, `HorizontalPager`), consider attaching
`Modifier.sharedBounds` or `Modifier.sharedElement` only when items enter the
visible viewport using `Modifier.onVisibilityChanged`.

While spatial coordinate tracking is only enabled when a match is found,
unconditionally attaching shared transition modifiers introduces modifier
instantiation and state observation overhead for **pre-fetched items that may
never end up on screen** during fast scroll flings. Deferring attachment until
visible avoids this instantiation cost for offscreen items.
> **Note:**
> This recommendation applies to current versions of Compose. Upstream platform
> performance optimizations to make `Modifier.sharedBounds` and
> `Modifier.sharedElement` lighter-weight and avoid prefetch overhead are in
> active development.

- **Before (Instantiation runs on all pre-fetched items even if never
  displayed)**:


  ```kotlin
  @Composable
  fun FeedItemRow(
      item: FeedItem,
      sharedTransitionScope: SharedTransitionScope,
      animatedVisibilityScope: AnimatedVisibilityScope,
  ) {
      with(sharedTransitionScope) {
          ItemContent(
              modifier = Modifier
                  .fillMaxWidth()
                  .sharedBounds(
                      rememberSharedContentState(key = item.id),
                      animatedVisibilityScope = animatedVisibilityScope,
                  )
          )
      }
  }
  ```

  <br />

- **Optimized (Shared transition modifier deferred until item enters
  viewport)**:


  ```kotlin
  @Composable
  fun FeedItemRow(
      item: FeedItem,
      sharedTransitionScope: SharedTransitionScope,
      animatedVisibilityScope: AnimatedVisibilityScope,
  ) {
      var isVisibleInWindow by remember { mutableStateOf(false) }

      with(sharedTransitionScope) {
          val sharedBoundsModifier = if (isVisibleInWindow) {
              Modifier.sharedBounds(
                  rememberSharedContentState(key = item.id),
                  animatedVisibilityScope = animatedVisibilityScope,
              )
          } else {
              Modifier
          }

          ItemContent(
              modifier = Modifier
                  .fillMaxWidth()
                  .onVisibilityChanged(
                      minFractionVisible = 0.001f,
                  ) { visible ->
                      isVisibleInWindow = visible
                  }
                  .then(sharedBoundsModifier)
          )
      }
  }
  ```

  <br />

## 3. Persistent `Animatable` in custom modifiers (`Modifier.Node`)

When building custom animated modifiers, do not use `composed { ... }` with
`remember { Animatable(...) }` and `LaunchedEffect`.

Store `Animatable` directly as a member property on the `Modifier.Node` and
launch the animation in `onAttach()` using the node's built-in `coroutineScope`:


```kotlin
private class FadeRevealNode(
    var targetAlpha: Float,
    var durationMillis: Int
) : Modifier.Node(), DrawModifierNode {
    // Persistent node property (avoids remember overhead)
    private val alpha = Animatable(0f)

    override fun onAttach() {
        // Launches animation tied directly to node lifecycle
        coroutineScope.launch {
            alpha.animateTo(targetAlpha, tween(durationMillis))
        }
    }

    override fun ContentDrawScope.draw() {
        drawContext.canvas.saveLayer(
            bounds = size.toRect(),
            paint = Paint().apply {
                this.alpha = this@FadeRevealNode.alpha.value
            }
        )
        drawContent()
        drawContext.canvas.restore()
    }
}
```

<br />

<a id="ref-references-effects-and-threading-md"></a>
### Reference: `references/effects-and-threading.md`

## 1. Main thread blocking, offloading, and caching

Move non-UI work off the main thread, avoid heavy object allocations directly
inside Composable bodies, and cache expensive calculations across recompositions
using `remember`.

### 1. Cache expensive computations in composable body

If a Composable body performs sorting, filtering, or heavy string manipulation
on a collection, wrap the calculation in `remember`:

- **Bad (Recalculated on every recomposition pass)**:


  ```kotlin
  @Composable
  fun FilteredFeed(rawList: List<Post>, query: String) {
      // Avoid: Heavy filtering and sorting on every recomposition
      val filteredList = rawList
          .filter { it.title.contains(query) }
          .sortedBy { it.timestamp }
      PostList(posts = filteredList)
  }
  ```

  <br />

- **Optimized (Cached calculation using remember)**:


  ```kotlin
  @Composable
  fun FilteredFeed(rawList: List<Post>, query: String) {
      val filteredList = remember(rawList, query) {
          rawList
              .filter { it.title.contains(query) }
              .sortedBy { it.timestamp }
      }
      PostList(posts = filteredList)
  }
  ```

  <br />

For collections with very few elements (3 to 5 items), wrapping calculations in
`remember` introduces allocation overhead without measurable benefit. Benchmark
caching changes using Macro benchmark.

### 2. Avoid heavy object allocations in composition

Never allocate or compute heavy objects (such as `RoundedPolygon`, complex
paths, `Paint`, or date formatters) directly in the Composable body. Wrap them
in `remember { ... }` or hoist them out of the Composable.

- **Bad (New date formatter allocated on every frame/recomposition)**:


  ```kotlin
  @Composable
  fun DateBadge(timestamp: Long) {
      val formatter = SimpleDateFormat("MMM dd, yyyy", LocalLocale.current.platformLocale)
      Text(text = formatter.format(Date(timestamp)))
  }
  ```

  <br />

- **Optimized (Formatter allocated once and reused across timestamp
  updates)**:


  ```kotlin
  // Reusable formatter allocated once at top-level or remembered
  private val dateFormatter =
      SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())

  @Composable
  fun DateBadge(timestamp: Long) {
      val formattedDate = dateFormatter.format(Date(timestamp))

      Text(text = formattedDate)
  }
  ```

  <br />

Conversion functions like `.toShape()` or `painterResource()` are `@Composable`
themselves and internally handle caching.

### 3. Offload I/O and heavy work to `Dispatchers.IO` with `produceState`

Never perform blocking operations (like database queries, disk I/O, heavy file
parsing, or blocking binder transactions) directly on the main thread. Offload
them to `Dispatchers.IO` using `produceState`:

- **Bad (Blocking I/O on main UI thread)**:


  ```kotlin
  @Composable
  fun ProfileScreen(fileUri: Uri) {
      var state by remember { mutableStateOf<Data?>(null) }
      LaunchedEffect(fileUri) {
          val data = parseJsonFromDisk(fileUri) // Blocks main dispatcher!
          state = data
      }
  }
  ```

  <br />

- **Optimized (Offloaded to IO dispatcher via `produceState`)**:


  ```kotlin
  @Composable
  fun ProfileScreen(fileUri: Uri) {
      val state by produceState<Data?>(initialValue = null, fileUri) {
          value = withContext(Dispatchers.IO) { parseJsonFromDisk(fileUri) }
      }
  }
  ```

  <br />

## 2. Side effect execution and lifecycle rules

Structure side effects to be lifecycle-aware, idempotent, and properly scoped.
Prohibit direct side-effects in the Composable body, prefer `SideEffect` for
non-suspending operations, hoist flow or receiver subscriptions out of item
composables, and always use `collectAsStateWithLifecycle()`.

### 1. Prohibit direct side-effects in composable bodies

The Composable body must remain idempotent and free of direct side effects. Side
effects placed directly in composition run on every recomposition attempt
(including speculative, interrupted, or discarded passes).

- **Bad (Side-effect runs directly in composition pass)**:


  ```kotlin
  @Composable
  fun UserProfile(userId: String, viewModel: ProfileViewModel) {
      // Avoid: Runs on every recomposition and speculative pass
      viewModel.trackProfileImpression(userId)
      Text(text = "User: $userId")
  }
  ```

  <br />

- **Optimized (Wrapped in SideEffect or user event handler)**:


  ```kotlin
  @Composable
  fun UserProfile(userId: String, viewModel: ProfileViewModel) {
      // Compose 1.12+: keyed SideEffect
      SideEffect(userId) {
          viewModel.trackProfileImpression(userId)
      }
      Text(text = "User: $userId")
  }
  ```

  <br />

### 2. Prohibit `LaunchedEffect` for non-suspend operations

Never wrap synchronous, non-suspending operations in `LaunchedEffect`.
`LaunchedEffect` creates a standalone coroutine, allocates coroutine context
machinery, and dispatches to a thread even when no suspension occurs.

- **Bad (Unnecessary coroutine allocation for synchronous call)**:


  ```kotlin
  LaunchedEffect(itemId) {
      analyticsTracker.trackScreenView(itemId) // Non-suspend function!
  }
  ```

  <br />

- **Optimized (Use `SideEffect` for synchronous execution on successful
  composition)**:


  ```kotlin
  // Compose 1.12+ (supports keys directly):
  SideEffect(itemId) {
      analyticsTracker.trackScreenView(itemId)
  }
  ```

  <br />

- **Warning** : Never use `DisposableEffect(keys) { ... onDispose {} }` with an
  empty `onDispose` block to trigger a keyed synchronous effect. Check the
  project's Compose version in `gradle/libs.versions.toml` or
  `build.gradle(.kts)`: use `SideEffect(keys)` on Compose 1.12+, or
  `SideEffect { ... }` with a `remember`ed key check on pre-1.12 versions.

### 3. Lifecycle-aware flow collection (`collectAsStateWithLifecycle`)

In Android UI development, use `collectAsStateWithLifecycle()` when collecting
Kotlin `Flow`s that actively produce background work.
`collectAsStateWithLifecycle` (from
`androidx.lifecycle:lifecycle-runtime-compose`) automatically subscribes and
cancels flow collection based on the Android `Lifecycle` state (defaulting to
`Lifecycle.State.STARTED`), preventing background CPU usage, battery drain,
resource leaks, and unnecessary UI updates when the app or screen is stopped.

- **Performance Nuance \& When to Prefer `collectAsState()`**:

  - **Benchmark Overhead** : `collectAsStateWithLifecycle()` is \~3-4x slower to subscribe and dispatch compared to `collectAsState()` due to Android `Lifecycle` observer registration and lifecycle-aware state machine overhead.
  - **In-Memory \& Scoped StateFlows** : For lightweight, in-memory `StateFlow`s (such as UI states emitted by a ViewModel already scoped with `SharingStarted.WhileSubscribed(5000)`), `collectAsState()` is often more performant and avoids this overhead.
  - **When to Require `collectAsStateWithLifecycle()`** : Reserve `collectAsStateWithLifecycle()` for cold flows, database observation streams, sensors, location updates, or external polling streams that must halt emission when the screen is not visible.
  - **Non-Android platforms** : In Compose Multiplatform (Desktop, Web, iOS) where the Android `Lifecycle` library is not present, use `collectAsState()`.
  - **Headless / Unit Test environments** : In non-UI scopes or pure unit tests where no `LifecycleOwner` is available.
- **Bad (Continues collecting in background on Android, leaking resources and
  CPU cycles)**:


  ```kotlin
  @Composable
  fun HomeFeed(viewModel: FeedViewModel) {
      // Avoid on Android: Flow stays active when activity is stopped
      val uiState by viewModel.feedState.collectAsState()
      FeedContent(uiState = uiState)
  }
  ```

  <br />

- **Optimized (Lifecycle-aware: pauses collection when backgrounded)**:


  ```kotlin
  // import androidx.lifecycle.compose.collectAsStateWithLifecycle

  @Composable
  fun HomeFeed(viewModel: FeedViewModel) {
      val uiState by viewModel.feedState.collectAsStateWithLifecycle()
      FeedContent(uiState = uiState)
  }
  ```

  <br />

### 4. Hoist `BroadcastReceiver`s and listeners to prevent per-item registration

Never register a `BroadcastReceiver` or system listener (such as
`ACTION_TIMEZONE_CHANGED` or network connectivity changes) inside list item
Composables. This registers a separate receiver for every visible item on the
main thread, causing severe scrolling latency, memory leaks, and frame drops.

Register a single receiver in a parent or screen-level Composable using
`DisposableEffect`, and propagate the state down using parameters or
`CompositionLocalProvider`.

- **Bad (Registers a separate BroadcastReceiver for every visible item in
  LazyColumn)**:


  ```kotlin
  @Composable
  fun TimeZoneListItem(timeZoneId: String) {
      val context = LocalContext.current
      DisposableEffect(Unit) {
          // Avoid: Multiplied BroadcastReceivers per visible item!
          val receiver = object : BroadcastReceiver() {
              // ...
          }
          context.registerReceiver(
              receiver,
              IntentFilter(Intent.ACTION_TIMEZONE_CHANGED),
          )
          onDispose { context.unregisterReceiver(receiver) }
      }
      ItemRow(timeZoneId)
  }
  ```

  <br />

- **Optimized (Single BroadcastReceiver hoisted to parent container)**:


  ```kotlin
  @Composable
  fun TimeZoneList(timeZoneIds: List<String>) {
      val context = LocalContext.current
      var currentTimeZone by remember {
          mutableStateOf(TimeZone.getDefault())
      }

      DisposableEffect(context) {
          val receiver = object : BroadcastReceiver() {
              override fun onReceive(c: Context?, intent: Intent?) {
                  currentTimeZone = TimeZone.getDefault()
              }
          }
          context.registerReceiver(
              receiver,
              IntentFilter(Intent.ACTION_TIMEZONE_CHANGED),
          )
          onDispose { context.unregisterReceiver(receiver) }
      }

      LazyColumn {
          items(timeZoneIds, key = { it }) { id ->
              TimeZoneListItem(
                  timeZoneId = id,
                  currentTimeZone = currentTimeZone,
              )
          }
      }
  }
  ```

  <br />

### 5. Guard optional effects and match effect type to work

Never spawn `LaunchedEffect` or `DisposableEffect` unconditionally if optional
callbacks or trigger handlers are `null`. Guard the effect with `if (callback !=
null)` to avoid allocating unnecessary coroutine jobs and snapshot effect
tracking structures. Furthermore, ensure the effect API matches the execution
type:

- **Synchronous Callbacks (`() -> Unit`)** : Use `SideEffect` or keyed `SideEffect(onInit)` rather than launching a coroutine job.
- **Suspending Callbacks (`suspend () -> Unit`)** : Use
  `LaunchedEffect(onInit)` guarded by `if (onInit != null)`.

- **Bad (Spawns empty coroutine and effect nodes when callback is null or
  synchronous)**:


  ```kotlin
  // Avoid: Launches coroutine for synchronous work, runs even if null
  LaunchedEffect(onInit) {
      onInit?.invoke()
  }
  ```

  <br />

- **Optimized (Synchronous work uses SideEffect; guarded if optional)**:


  ```kotlin
  if (onInit != null) {
      SideEffect(onInit) {
          onInit()
      }
  }
  ```

  <br />

### 6. Prevent stale captures with `rememberUpdatedState`

If a long-running, periodic, or looping coroutine inside `LaunchedEffect`
references a Composable parameter or callback, use `rememberUpdatedState` to
ensure it always uses the latest value without restarting the effect:

- **Bad (Stale capture if onTick parameter changes during loop lifetime)**:


  ```kotlin
  @Composable
  fun PeriodicTicker(intervalMs: Long, onTick: () -> Unit) {
      LaunchedEffect(intervalMs) {
          while (isActive) {
              delay(intervalMs)
              onTick() // Stale reference if onTick callback instance changes!
          }
      }
  }
  ```

  <br />

- **Optimized (rememberUpdatedState provides latest callback without
  cancelling timer loop)**:


  ```kotlin
  @Composable
  fun PeriodicTicker(intervalMs: Long, onTick: () -> Unit) {
      val currentOnTick by rememberUpdatedState(onTick)
      LaunchedEffect(intervalMs) {
          while (isActive) {
              delay(intervalMs)
              currentOnTick()
          }
      }
  }
  ```

  <br />

### 7. Replace legacy timers with coroutine delays

Avoid using legacy Android handlers like `Handler.postDelayed` or `TimerTask` in
UI code. Use `LaunchedEffect` combined with `delay()` for clean, lifecycle-aware
timing that is automatically cancelled when the Composable leaves the
composition.

- **Bad (Legacy Handler risks memory leak and out-of-lifecycle execution)**:


  ```kotlin
  DisposableEffect(Unit) {
      val handler = Handler(Looper.getMainLooper())
      val runnable = Runnable { showBanner = false }
      handler.postDelayed(runnable, 3000L)
      onDispose { handler.removeCallbacks(runnable) }
  }
  ```

  <br />

- **Optimized (Clean, lifecycle-aware coroutine delay)**:


  ```kotlin
  LaunchedEffect(Unit) {
      delay(3000L)
      showBanner = false
  }
  ```

  <br />

### 8. Combine related `LaunchedEffect`s (reduce number of effects)

Every `LaunchedEffect` attached to a composable allocates slot table records,
registers coroutine launcher machinery, and requires cancellation tracking
during teardown.

When multiple asynchronous tasks share the same trigger key (such as `Unit` on
initial screen load), combine them into a single `LaunchedEffect` block with
nested `launch { ... }` calls instead of declaring multiple standalone
`LaunchedEffect`s.

- **Bad (Multiple separate LaunchedEffects incur redundant effect overhead)**:


  ```kotlin
  @Composable
  fun ShoppingCartScreen(viewModel: CartViewModel) {
      // Avoid: 3 LaunchedEffects allocate 3 effect nodes and launchers
      LaunchedEffect(Unit) { viewModel.loadCart() }
      LaunchedEffect(Unit) { viewModel.loadPaymentMethods() }
      LaunchedEffect(Unit) { viewModel.loadDeliveryAddresses() }

      CartContent()
  }
  ```

  <br />

- **Optimized (Single LaunchedEffect manages multiple concurrent
  coroutines)**:


  ```kotlin
  @Composable
  fun ShoppingCartScreen(viewModel: CartViewModel) {
      // Optimized: 1 LaunchedEffect node launches concurrent jobs
      LaunchedEffect(Unit) {
          launch { viewModel.loadCart() }
          launch { viewModel.loadPaymentMethods() }
          launch { viewModel.loadDeliveryAddresses() }
      }

      CartContent()
  }
  ```

  <br />

### 9. Effect execution ordering and teardown costs

Understanding the execution lifecycle and performance costs of Compose effects
is critical when choosing between them:

#### A. Execution order when composition changes are applied

When composition changes are applied (`RememberObserver.onRemembered`), Compose
triggers effects in the following order:

1. **`DisposableEffect`**: Executes synchronously first as composition changes are applied, in the order declared in the composable.
2. **`SideEffect`** : Executes synchronously second, after `DisposableEffect`s have run, before layout and drawing occur.
3. **`LaunchedEffect`** : Launches its coroutine on the composition's `CoroutineContext` when composition changes are applied. Because it is dispatched asynchronously on that coroutine dispatcher, it does not run synchronously during the apply pass, and it is **not** guaranteed to run after Layout and Draw.

> **Warning:**
> Do not assume `LaunchedEffect` waits until after Layout and Draw to execute.
> If your code needs layout bounds or coordinates, observe them through layout
> modifiers (`onPlaced`, `onSizeChanged`, or `onLayoutRectChanged`) rather than
> relying on effect dispatch timing.

#### B. Effect allocation and teardown costs

Effects have substantially different overheads:

- **`SideEffect`**: Cheapest effect; executes synchronously on every successful composition pass without lifecycle registration or coroutine allocation.
- **`DisposableEffect`** : Moderate overhead; registers callbacks and runs `onDispose` synchronously upon key change or exit from composition.
- **`LaunchedEffect`**: Highest overhead; requires allocating a coroutine launcher, launching a new coroutine job on the composition dispatcher, and canceling or tearing down the coroutine job when keys change or the composable exits.

Because canceling a `LaunchedEffect` incurs coroutine job cancellation and
teardown overhead, avoid cycling `LaunchedEffect` keys frequently during
animations or fast scrolling. For synchronous keyed triggers without teardown,
always prefer keyed `SideEffect(keys)` over `LaunchedEffect(keys)`.

## 3. Side effects API selection guide

Choose the correct Side Effect API based on the execution context and lifecycle
requirements:

| Use Case | Recommended API | Example |
|---|---|---|
| **Coroutine tied to Composable lifecycle** | `LaunchedEffect(keys)` | Triggering network calls or animations when an ID changes |
| **Synchronous cleanup on exit** | `DisposableEffect(keys)` | Registering and unregistering lifecycle listeners or observers |
| **Launch coroutine from UI callback** | `rememberCoroutineScope()` | Triggering a scroll animation on button click or swipe |
| **Convert Compose State into Flow** | `snapshotFlow { state }` | Debouncing search queries derived from text field state |
| **Synchronous keyed triggers** | `SideEffect` or `SideEffect(keys)` | Updating external imperatively managed views or non-Compose state |
| **Viewport visibility or impression tracking** | `Modifier.onVisibilityChanged` | Sending analytics or : logging impressions when an item enters the viewport \| |

<a id="ref-references-graphics-performance-md"></a>
### Reference: `references/graphics-performance.md`

## 1. Custom drawing (`Canvas` versus `drawWithCache`)

- **Avoid Nested Canvas Nodes** : Avoid using the `Canvas` composable solely to add decorative drawings to an existing layout. Instead, use `Modifier.drawBehind` or `Modifier.drawWithCache` on the existing Composable to avoid creating an extra node in the layout tree.
- **Cache Allocations with `drawWithCache`** : If your drawing logic allocates objects that depend on the size of the drawing area (like `Path`, `Brush`, `Shader`, or `Paint`), use **`Modifier.drawWithCache`** to cache allocated objects and avoid GC pressure during the draw phase.

### A. Caching `Path` allocations

- **Bad (Allocates a new Path on every single draw frame or animation tick)**:


  ```kotlin
  Box(
      modifier = Modifier
          .fillMaxSize()
          .drawBehind {
              val path = Path().apply {
                  moveTo(0f, 0f)
                  lineTo(size.width, size.height)
              }
              drawPath(path, Color.Red)
          }
  )
  ```

  <br />

- **Optimized (Caches the Path, only recreates it if the Box size changes)**:


  ```kotlin
  Box(
      modifier = Modifier
          .fillMaxSize()
          .drawWithCache {
              val path = Path().apply {
                  moveTo(0f, 0f)
                  lineTo(size.width, size.height)
              }
              onDrawBehind {
                  drawPath(path, Color.Red)
              }
          }
  )
  ```

  <br />

## 2. Scope fast-changing uniforms inside `drawWithCache`

- **Remember the `RuntimeShader`** : Always `remember` the `RuntimeShader` (or lazily initialize it once at top-level / process scope) outside of `drawWithCache`. Although compiled shaders are cached internally by the runtime, parsing the AGSL shader source string incurs significant parsing overhead and should never be repeated inside `drawWithCache` size-change passes.
- **Remember the `ShaderBrush`** : `ShaderBrush` is a lightweight wrapper holding a reference to the shader. Remember it keyed on the shader: `remember(shader) { ShaderBrush(shader) }`.
- **Update layout- and size-dependent uniforms** (like viewport size or resolution using `size.width, size.height`) in the `drawWithCache` initialization block, as size changes only during layout passes.
- **Move dynamic, per-frame uniform updates** (such as updating time using `shader.setFloatUniform(...)`) inside the `onDrawBehind` or `onDrawWithContent` block without reallocating the shader or brush:


```kotlin
// RuntimeShader parsed once and cached in Composable scope
val shader = remember { RuntimeShader(SHADER_SRC) }
val brush = remember(shader) { ShaderBrush(shader) }

Box(
    modifier = modifier
        .fillMaxSize()
        .drawWithCache {
            // Layout/size-dependent uniforms updated in cache block (on resize)
            shader.setFloatUniform("u_resolution", size.width, size.height)

            onDrawBehind {
                // Per-frame uniforms updated in draw block without reallocating
                shader.setFloatUniform("u_time", timeState.value)
                drawRect(brush)
            }
        }
)
```

<br />

## 3. Graphics `Path` performance and object reuse

- **Prefer `Path.rewind()` over `Path.reset()` in Hot Draw Loops** :
  - **`rewind()`** : Clears lines and curves but **retains internal buffers
    and allocated capacity** in memory. Use `rewind()` when rebuilding a path on every frame with stable complexity (such as waveform monitors or custom charts) to avoid buffer reallocations.
  - **`reset()`** : Clears the path and **releases internal buffers** . Use `reset()` only when the path will not be reused soon or when its complexity is shrinking sharply.

## 4. Value classes, primitive collections, and packing

Avoid allocating short-lived objects (such as `Pair<Int, Int>`, `Pair<Float,
Float>`, `Point`, coordinate pairs, or dimensions) inside loops, animation
callbacks, measure blocks, or draw methods.

- **Avoid Generic Tuples (`Pair`, `Triple`)** : Allocating `Pair(row, col)` or `Pair(x, y)` in hot loops creates continuous heap allocations and GC pressure (e.g. `HashSet<Pair<Int, Int>>` allocates the `Pair` object, boxes both primitive `Int`s, and creates a `HashMap.Node` entry --- totaling 3+ heap allocations per element).
- **Standard Generic Sets Box Primitives** : `HashSet<Long>` or `HashSet<Int>` boxes every primitive to `java.lang.Long`/`java.lang.Integer` and allocates a `HashMap.Node`. For true zero-allocation collections, use **`androidx.collection.MutableLongSet`** or **`MutableIntSet`** from `androidx.collection:collection`.
- **Avoid Iterator Allocations in Loops** : `for (item in items)` allocates an `Iterator` object when `items` is a standard `List`. Use indexed loops (`for
  (i in items.indices)`) or `items.fastForEach { ... }` from `androidx.compose.ui.util`.
- **Value Class Boxing Traps** : Kotlin `@JvmInline value class` and primitive types box into heap objects when used as generic type arguments (e.g. `Set<Point>`), when declared as nullable (`Point?`), or when cast to `Any`/interface types.
- **Use Built-in Compose Packing Utilities** : Prefer the built-in primitive packing functions in `androidx.compose.ui.util` (`packInts`, `unpackInt1`, `unpackInt2`, `packFloats`, `unpackFloat1`, `unpackFloat2`) or Compose value classes (`IntOffset`, `Offset`, `IntSize`, `Size`) instead of custom bitwise operators.

### A. Primitive packing with `MutableLongSet` (grid or layout calculations)

- **Bad (Allocates Pair, boxed Ints, iterator, and HashMap.Node per
  element)**:


  ```kotlin
  val occupied = HashSet<Pair<Int, Int>>()
  for (item in items) {
      occupied.add(Pair(item.row, item.col))
  }
  ```

  <br />

- **Optimized (0 heap allocations using MutableLongSet, packInts, and
  fastForEach)**:


  ```kotlin
  // import androidx.collection.MutableLongSet
  // import androidx.compose.ui.util.fastForEach
  // import androidx.compose.ui.util.packInts

  val occupied = MutableLongSet()
  items.fastForEach { item ->
      occupied.add(packInts(item.row, item.col))
  }
  ```

  <br />

### B. Value class for coordinates

- **Bad (Creates heap Point objects on every iteration)**:


  ```kotlin
  class Point(val x: Float, val y: Float)
  var acc = Point(0f, 0f)
  for (i in 0 until 1000) {
      acc = Point(acc.x + i, acc.y - i)
  }
  ```

  <br />

- **Optimized (0 heap allocations, packs 2 floats into a Long primitive value
  class)**:


  ```kotlin
  // import androidx.compose.ui.util.packFloats
  // import androidx.compose.ui.util.unpackFloat1
  // import androidx.compose.ui.util.unpackFloat2

  @JvmInline
  value class Point private constructor(val packedValue: Long) {
      constructor(x: Float, y: Float) : this(packFloats(x, y))

      val x: Float get() = unpackFloat1(packedValue)
      val y: Float get() = unpackFloat2(packedValue)
  }

  var acc = Point(0f, 0f)
  for (i in 0 until 1000) {
      acc = Point(acc.x + i, acc.y - i)
  }
  // Alternatively, use Compose's built-in Offset class, which implements
  // this exact @JvmInline Long packing pattern under the hood.
  ```

  <br />

## 5. Image loading and decoding (`AsyncImage` versus `painterResource`)

Avoid using `Image(painter = painterResource(resId))` to render raster photos or
large bitmap assets---especially inside scrolling lists (`LazyColumn`, `LazyRow`,
`LazyGrid`). Reserve `painterResource` strictly for vector drawables (`xml`) and
small UI icons.

- **Synchronous Main-Thread Decoding** : `painterResource` decodes bitmaps synchronously on the main thread during composition (`Compose:recompose` -\> `ImageDecoder`), including during lazy list prefetch (`lazy:prefetch:compose`). Even a small compressed JPEG in the APK (e.g., 159 KB) can decompress into a large `2760x1840` bitmap, blocking the main thread and causing dropped frames.
- **No Target-Size Downsampling** : `painterResource` has no awareness of the layout size (such as `Modifier.size(160.dp)`) and decodes the image at full original resolution.
- **Prefer Async image loading like Coil's `AsyncImage` (from
  `io.coil-kt.coil3:coil-compose`, or Asynchronous Downsampling)** :
  - **Offloads Decoding** : `AsyncImage` decodes images asynchronously on a background thread, keeping the main thread free during scroll and prefetch.
  - **Automatic Downsampling (`ImageDecoder.setTargetSize`)** : `AsyncImage` measures the target layout bounds and configures `ImageDecoder.setTargetSize()` automatically so only the pixels actually displayed are decoded and uploaded to the GPU.
  - **Ship Appropriately Sized Assets**: If bundling static thumbnails in the APK, ship pre-scaled thumbnail assets matching the display bucket rather than full-resolution camera photos.

### A. Loading bitmap resources or photos in a fixed-size container

- **Bad (Synchronously decodes full `2760x1840` bitmap on the main thread and
  uploads the full texture to the GPU for a `160.dp` box)**:


  ```kotlin
  Image(
      painter = painterResource(id = R.drawable.donut),
      contentScale = ContentScale.Fit,
      modifier = Modifier.size(160.dp),
      contentDescription = stringResource(id = R.string.attached_image),
  )
  ```

  <br />

- **Optimized (Decodes off the main thread, automatically downsamples to the
  `160.dp` target dimensions via `ImageDecoder.setTargetSize`, and caches the
  result)**:


  ```kotlin
  // import coil3.compose.AsyncImage

  AsyncImage(
      model = R.drawable.donut,
      contentScale = ContentScale.Fit,
      modifier = Modifier.size(160.dp),
      contentDescription = stringResource(id = R.string.attached_image),
  )
  ```

  <br />

<a id="ref-references-layouts-md"></a>
### Reference: `references/layouts.md`

## 1. Layout coordinates, rects, and visibility tracking

`Modifier.onGloballyPositioned` fires for its node whenever that node's global
position in the window may have changed after a layout pass (for example, on
every frame during scrolling or animation when an ancestor moves), making it a
frequent source of frame drops, unnecessary callbacks, and layout feedback
loops. Use targeted modern APIs instead:

### 1. Viewport and dwell tracking: use `Modifier.onVisibilityChanged`

Avoid calculating viewport intersections manually inside `onGloballyPositioned`.
Use **`Modifier.onVisibilityChanged`** (with `minFractionVisible` and optional
`minDurationMs` dwell thresholds) for:

- **Impression Logging**: Ensures analytics fire only when an item actually enters the viewport and stays visible for a minimum duration (preventing premature logging on pre-fetched lazy items).
- **Deferring Lookahead Shared Transitions** : Attaches `Modifier.sharedBounds` or `Modifier.sharedElement` only when an item enters the viewport, eliminating Lookahead passes on offscreen items.


```kotlin
// Optimized: Viewport entry with dwell threshold
Box(
    modifier = Modifier.onVisibilityChanged(
        minFractionVisible = 0.5f,
        minDurationMs = 500L,
    ) { isVisible ->
        if (isVisible) {
            analytics.logImpression(itemId)
        }
    }
)
```

<br />

### 2. Local placement and throttled bounds: prefer `onPlaced` or `onLayoutRectChanged`

- **Dimensions Only (`IntSize`)** : If you only need width and height, use `Modifier.onSizeChanged`. It executes only when the node's dimensions change, ignoring position shifts.
- **Local Coordinates after Placement (`Modifier.onPlaced`)** : Use `Modifier.onPlaced` when you need placement coordinates relative to the parent after the node is placed, without subscribing to window or screen movement from ancestors.
- **Throttled Bounds Tracking (`Modifier.onLayoutRectChanged`)** : When you need root-, window-, or screen-relative bounds (`RelativeLayoutBounds`), prefer `Modifier.onLayoutRectChanged` over `onGloballyPositioned`; it supports built-in `throttleMillis` and `debounceMillis` parameters to avoid firing on every frame.

### 3. On-demand coordinate queries: avoid `MutableState` position tracking

Avoid continuously listening to coordinate callbacks (`onGloballyPositioned` or
`onPlaced`) solely to cache layout coordinates into a `MutableState` for later
use when an event occurs (such as showing a tooltip, menu, or handling a
gesture). Storing coordinates in state causes redundant callback executions on
every layout or scroll pass and risks recomposition trashing or backwards
writes.

#### A. In Custom Modifiers (`Modifier.Node`)

`requireLayoutCoordinates()` is an API on `Modifier.Node` (specifically
`DelegatableNode`), designed to pull coordinates on demand:

- **Query inside Event Handlers** : In custom modifier nodes (such as `PointerInputModifierNode` or `DrawModifierNode`), call `requireLayoutCoordinates()` directly inside gesture, touch, or draw callbacks at the moment the event occurs.
- **Eliminates continuous listeners** : You do not need to implement `LayoutAwareModifierNode` or listen to `onGloballyPositioned` continuously just to have coordinates available when an interaction happens.


```kotlin
// In a custom PointerInputModifierNode:
class InteractiveTooltipNode : Modifier.Node(), PointerInputModifierNode {
    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) {
        // Query coordinates on-demand at the exact moment of the interaction
        if (isAttached) {
            val coordinates = requireLayoutCoordinates()
            val bounds = coordinates.boundsInRoot()
            showTooltip(bounds)
        }
    }
}
```

<br />

#### B. In high-level composable code (versus `Modifier.clickable`)

`requireLayoutCoordinates()` is strictly a `Modifier.Node` API---it is **not**
available in high-level composables, and `Modifier.clickable` does not provide
coordinates to its `onClick: () -> Unit` lambda:

- **Standard clicks (`Modifier.clickable`)** : If your click handler does not require exact screen coordinates, use `Modifier.clickable` directly without attaching any coordinate listeners.
- **Position-aware gestures (`Modifier.pointerInput`)** : If you need the exact tap position in composable code (for example, to anchor a drop-down menu at the touch point), use `Modifier.pointerInput` with `detectTapGestures` to receive the tap `Offset` directly on the event, rather than storing `onGloballyPositioned` bounds in `MutableState`:


```kotlin
// Optimized: Captures touch offset on event without onGloballyPositioned
Box(
    modifier = Modifier.pointerInput(Unit) {
        detectTapGestures { offset ->
            showMenuAt(offset)
        }
    }
)
```

<br />

### 4. Prohibit layout feedback loops (back-writing during Layout)

Never write to `MutableState` inside `onPlaced`, `onSizeChanged`, or
`onGloballyPositioned` if reading that state invalidates the layout, size, or
placement of the node being measured.

Writing to state in the Layout phase that is read in Composition creates a
**backwards write** , which triggers the **first-frame correctness problem**: the
first frame is rendered with invalid, default, or unsettled dimensions (such as
zero size or an incorrect offset), followed by a second frame recomposition that
causes visible visual popping, layout flashing, and dropped frames. If the
layout sizing continuously writes back a new value to state, it results in an
infinite recomposition loop.

Similarly, within the Layout phase itself, state changes must flow forward:
updating state during measurement and reading it in placement is acceptable, but
writing to state in placement that is read during measurement causes a
continuous remeasure loop.

If sizes or coordinates are needed for custom drawing or placement, read them
directly in the Draw or Layout phase using `Modifier.drawWithCache` or
`Modifier.layout` instead of passing them back to Composition. For more
information on phase flow and eliminating recomposition loops, see the
[Backwards Write documentation](https://developer.android.com/develop/ui/compose/performance/backwards-write).

## 2. Phase deferral for layout offsets and constraints

Defer reading animated or scroll-driven state values to the **Layout** phase by
wrapping reads in lambda-based layout modifiers. This bypasses the Composition
phase entirely on state changes:

- **Bad (Recomposes on every offset change)**:


  ```kotlin
  val offset = scrollState.value
  Box(modifier = Modifier.offset(x = offset.dp, y = 0.dp))
  ```

  <br />

- **Optimized (Skips Composition, evaluates in Layout phase)**:


  ```kotlin
  Box(modifier = Modifier.offset { IntOffset(scrollState.value, 0) })
  ```

  <br />

## 3. Minimizing layout tree depth and wrapper nodes

Every layout node in Compose incurs measurement, placement, and snapshot
tracking costs. Minimize layout hierarchy depth:

- **Avoid Decorative Wrapper Layouts** : Do not wrap a composable in an extra `Box` solely to apply a background, border, padding, or clickable modifier. Attach modifiers directly to the child composable.
- **Avoid Canvas Nodes for Decorative Backgrounds** : Avoid using the `Canvas` composable solely to add decorative drawings behind content. Use `Modifier.drawBehind` or `Modifier.drawWithCache` on the existing layout node to avoid adding an extra node to the layout tree.

## 4. Subcomposition overhead (`SubcomposeLayout` and `BoxWithConstraints`)

`SubcomposeLayout` (and composables built on top of it, such as
`BoxWithConstraints`) defers composition until the measurement pass, breaking
Compose's standard single-pass layout pipeline into multiple subcomposition
passes:

- **Avoid `BoxWithConstraints` for Simple Responsiveness** : Do not use `BoxWithConstraints` when standard modifiers (`Modifier.fillMaxWidth()`, `Modifier.weight()`, or `Modifier.aspectRatio()`) or flow layouts can achieve the same visual layout.
- **Avoid `BoxWithConstraints` inside Lazy Items** : Using `BoxWithConstraints` inside `LazyColumn` or `LazyRow` items introduces subcomposition overhead for every recycled and pre-fetched item, increasing scroll jank.
- **Prefer `Modifier.layout` or `LayoutModifierNode`** : When custom measurement or placement rules depend on incoming constraints, prefer using `Modifier.layout { measurable, constraints -> ... }` or implementing `LayoutModifierNode` rather than spawning a `SubcomposeLayout` or `BoxWithConstraints`.

## 5. Intrinsic measurements

Intrinsic measurements (`IntrinsicSize.Min`, `IntrinsicSize.Max`) query children
for their preferred size before the final measurement pass, effectively running
a two-pass layout:

- Use intrinsic measurements judiciously and only when siblings must match dimensions (for example, a `Divider` matching the height of adjacent text).
- Avoid chaining nested intrinsic measurements across deep hierarchies.

<a id="ref-references-lazy-layouts-md"></a>
### Reference: `references/lazy-layouts.md`

## 1. Lazy layout directives

Implement strict item keying, content-type mapping, and index-lookup
optimizations to prevent unnecessary item recompositions, layout passes, and
dropped frames during scrolling.
> **Scope Guard (Virtualized Containers Only)** : The directives in this section
> apply **strictly** to lazy, virtualized layouts (`LazyColumn`, `LazyRow`,
> `LazyVerticalGrid`, `LazyHorizontalGrid`, `HorizontalPager`, `VerticalPager`).
> Standard non-virtualized containers (`Column`, `Row`, `Box`) iterating over
> collections using standard Kotlin `for` or `forEach` loops are **not** lazy
> layouts. Do **not** flag standard `Column`/`Row` loops for missing `key` or
> `contentType` parameters.

### 1. Require keys and content types

Always provide a stable `key` and a `contentType` for all items.

- **`key`**: Enables Compose to maintain item state across reorderings and list updates without recreating item compositions from scratch.
- **`contentType`**: Enables Compose to reuse item compositions and node slots when recycling items of the same visual type, significantly reducing layout inflation overhead during fast scrolling.


```kotlin
LazyColumn {
    items(
        items = itemList,
        key = { item -> item.id },
        contentType = { item -> item.type }
    ) { item ->
        ItemRow(item = item)
    }
}
```

<br />

- **Ensure Keys are Bundle-Saveable** : Keys must be saveable in an Android `Bundle` because `LazyColumn` uses `rememberSaveable` internally to persist scroll states and item state across configuration changes and process death.
  - **Do NOT** use custom data classes as keys unless they implement `Parcelable` or `Serializable`.
  - **Do** use unique primitive types (like `Int` or `Long`). If needed, combine fields into a unique string: `key = { "${it.id}_${it.timestamp}"
    }`. Prefer `Int` and `Long` over `String` for minimal memory and hashing overhead.
- **Avoid Duplicate and Unstable Keys** : Ensure keys are globally unique and deterministic. Never use `hashCode()` or list indexes as keys, as they change when items are reordered, inserted, or filtered.

### 2. Avoid in-item collection searches and observable state queries

Do not perform collection searches, linear index scans, or observable state
queries inside item layout blocks or outer list item scopes:

- **Linear Index Scans (`indexOf`, `find`)** : Searching the list for an item's
  index inside the layout block (for example, `list.indexOf(item)`) turns a
  linear layout pass into an `O(N²)` operation and causes
  `IndexOutOfBoundsException` during asynchronous mutations. Use
  `itemsIndexed` instead.

  - **Bad (`O(N²)` linear scan per item)**:


    ```kotlin
    LazyColumn {
        items(items = itemList, key = { it.id }) { item ->
            // O(N) lookup inside each item!
            val index = itemList.indexOf(item)
            ItemRow(index = index, item = item)
        }
    }
    ```

    <br />

  - **Optimized (Direct index passing with `itemsIndexed`)**:


    ```kotlin
    LazyColumn {
        itemsIndexed(
            items = itemList,
            key = { _, item -> item.id },
        ) { index, item ->
            ItemRow(index = index, item = item)
        }
    }
    ```

    <br />

- **Observable Selection \& State Queries** : Never use `mutableStateListOf`
  (`SnapshotStateList`) for tracking selected IDs where `.contains()` and
  `.remove()` perform `O(N)` linear scans; use an immutable `Set` in
  `MutableState` (`mutableStateOf(emptySet<String>())`) or
  `mutableStateSetOf` (`SnapshotStateSet` in Compose 1.8+) for `O(1)`
  lookups. Also, reading an observable collection state (like
  `selectedIds.contains(item.id)`) inside the outer `items(...) { ... }`
  block subscribes the entire list or section to changes in that collection.
  Toggling a single item invalidates the parent scope and forces a full
  recomposition of all visible items. Defer the state read to the leaf item
  composable by passing a lambda provider (`isSelected: () -> Boolean`).

  - **Bad (`mutableStateListOf` `O(N)` lookups and reading state in outer
    `items` scope triggers full list or grid recomposition on toggle)**:


    ```kotlin
    @Composable
    fun TopicGrid(sections: List<TopicSection>) {
        val selectedTopicIds = remember { mutableStateListOf<String>() }
        LazyColumn {
            items(sections, key = { it.id }) { section ->
                Column {
                    Text(text = section.title)
                    section.topics.forEach { topic ->
                        // Avoid: O(N) List.contains() read in items() scope
                        // invalidates the whole section!
                        val isSelected = selectedTopicIds.contains(topic.id)
                        TopicChip(
                            topic = topic,
                            isSelected = isSelected,
                            onToggle = {
                                if (isSelected) {
                                    selectedTopicIds.remove(topic.id)
                                } else {
                                    selectedTopicIds.add(topic.id)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
    ```

    <br />

  - **Optimized (Use `Set<String>` (`mutableStateOf(emptySet())` or
    `mutableStateSetOf()`) for `O(1)` lookup and pass lambda to leaf
    composable to isolate recomposition to the clicked item)**:


    ```kotlin
    @Composable
    fun TopicGrid(sections: List<TopicSection>) {
        var selectedTopicIds by remember {
            mutableStateOf(emptySet<String>())
        }
        LazyColumn {
            items(
                items = sections,
                key = { it.id },
                contentType = { "section" },
            ) { section ->
                Column {
                    Text(text = section.title)
                    section.topics.forEach { topic ->
                        TopicChip(
                            topic = topic,
                            // O(1) Set read deferred to TopicChip's scope
                            isSelectedProvider = {
                                selectedTopicIds.contains(topic.id)
                            },
                            onToggle = {
                                val selected =
                                    selectedTopicIds.contains(topic.id)
                                selectedTopicIds = if (selected) {
                                    selectedTopicIds - topic.id
                                } else {
                                    selectedTopicIds + topic.id
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun TopicChip(
        topic: Topic,
        isSelectedProvider: () -> Boolean,
        onToggle: () -> Unit
    ) {
        // Read occurs inside leaf scope
        val isSelected = isSelectedProvider()
        val status = if (isSelected) "Selected" else "Unselected"
        Box(modifier = Modifier.clickable { onToggle() }) {
            Text(text = "${topic.title} ($status)")
        }
    }
    ```

    <br />

### 3. Avoid `derivedStateOf` for direct collection sizes and counts

Do not wrap direct collection property accesses (such as `list.size` or
`list.isEmpty()`) in `derivedStateOf`. Accessing a property on an already
available list or snapshot collection is an `O(1)` read. Wrapping it in
`derivedStateOf` allocates a `DerivedState` wrapper object, snapshot record
tracking structures, and observer subscriptions that cost far more than reading
the integer property directly.

### 4. Avoid lazy layouts for small or bounded collections

**Tip:** For small static or bounded dynamic collections (e.g. 1 to 10 items
such as tags, buttons, form rows, or chips), prefer using a standard `Row` or
`Column` with a `for` or `forEach` loop instead of `LazyRow` or `LazyColumn`.
For small collections, composing all items eagerly reduces layout, prefetching,
and measurement overhead compared to lazy list virtualization machinery.
Benchmark this change before applying broad changes to code.

- **Bad (Lazy virtualization overhead for tiny static list)**:


  ```kotlin
  LazyRow {
      items(items = listOf("Work", "Personal", "Family")) { tag ->
          FilterChip(tag = tag)
      }
  }
  ```

  <br />

- **Optimized (Standard Row with forEach)**:


  ```kotlin
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      listOf("Work", "Personal", "Family").forEach { tag ->
          FilterChip(tag = tag)
      }
  }
  ```

  <br />

### 5. Hoist shared `Flow` and state collections out of lazy items

**Critical:** Never collect a shared `Flow`, `StateFlow`, or observable timer
directly inside list item composables using `collectAsState()` or
`collectAsStateWithLifecycle()`.

When a shared flow is collected inside item composables, every visible item in
the `LazyColumn` or `LazyRow` creates an independent subscription to that same
flow. When the flow emits an update (such as an idle timer tick or periodic
sync), it invalidates and recomposes all visible items simultaneously, creating
massive CPU spikes and dropped frames during scrolling.

Instead, **hoist the flow collection once** to the parent container above the
`LazyColumn`, derive the required state, and pass stable or primitive values
down to the individual item composables.

- **Bad (Each visible item creates an independent subscription to the shared
  timer)**:


  ```kotlin
  @Composable
  fun FeedItem(item: Post) {
      // Avoid: Multiplied subscriptions across all visible items!
      val secondsSinceLastScroll by MainFeedIdleTracker
          .secondsSinceLastScrollFlow
          .collectAsState(0L)
      val isDwellTriggered = secondsSinceLastScroll >= 5L
      PostActions(isDwellTriggered = isDwellTriggered)
  }

  @Composable
  fun FeedList(posts: List<Post>) {
      LazyColumn {
          items(posts, key = { it.id }) { post ->
              FeedItem(post)
          }
      }
  }
  ```

  <br />

- **Optimized (Hoist subscription once above LazyColumn, pass stable value
  down)**:


  ```kotlin
  @Composable
  fun FeedList(posts: List<Post>) {
      // Hoist once: Parent owns the single subscription
      val secondsSinceLastScroll by MainFeedIdleTracker
          .secondsSinceLastScrollFlow
          .collectAsStateWithLifecycle(0L)
      val isDwellTriggered = secondsSinceLastScroll >= 5L

      LazyColumn {
          items(posts, key = { it.id }) { post ->
              FeedItem(post = post, isDwellTriggered = isDwellTriggered)
          }
      }
  }

  @Composable
  fun FeedItem(post: Post, isDwellTriggered: Boolean) {
      PostActions(isDwellTriggered = isDwellTriggered)
  }
  ```

  <br />

### 6. Propagate `CompositionLocal`s down instead of reading in lazy items

Avoid querying `CompositionLocal`s (such as `LocalContext.current` or
`LocalDensity.current`) directly inside individual lazy item composables.

Querying a `CompositionLocal` inside every item adds repetitive map lookup
overhead during item composition and subscribes each individual item to the
CompositionLocal's updates. Instead, read the CompositionLocal once in the
parent screen or list container and pass the resolved values down as
parameters.

- **Bad (Querying scopes and context per item)**:


  ```kotlin
  @Composable
  fun SnackItem(snack: Snack) {
      val sharedScope = LocalSharedTransitionScope.current
          ?: error("No scope")
      val context = LocalContext.current
      // ...
  }
  ```

  <br />

- **Optimized (Pass resolved dependencies down as parameters)**:


  ```kotlin
  @Composable
  fun SnackList(
      snacks: List<Snack>,
      sharedScope: SharedTransitionScope,
  ) {
      val context = LocalContext.current
      LazyColumn {
          items(snacks, key = { it.id }, contentType = { "snack" }) { snack ->
              SnackItem(
                  snack = snack,
                  sharedScope = sharedScope,
                  context = context,
              )
          }
      }
  }
  ```

  <br />

### 7. Defer shared transitions behind visibility indicators

Attaching `Modifier.sharedBounds` or `Modifier.sharedElement` to every item in
a lazy layout adds significant modifier allocation, shared state tracking, and
snapshot record instantiation overhead---even for offscreen or pre-fetched items
that are not visible.

In fast-scrolling or large lazy lists, gate shared transitions behind
visibility indicators (such as `Modifier.onVisibilityChanged` or viewport
visibility checks) so only rendered, visible items instantiate transition
scopes and coordinate tracking.

<a id="ref-references-state-and-stability-md"></a>
### Reference: `references/state-and-stability.md`

## 1. Phase deferral and lambdas (Composition versus Layout versus Draw)

Defer reading animated, frequently changing, or scroll-driven state values until
the Layout or Draw phase by wrapping reads in lambdas. This bypasses the
expensive Composition phase entirely and avoids unnecessary recompositions.

### A. Modifier offsets

- **Bad (Recomposes on every pixel change)**:


  ```kotlin
  val offset = scrollState.value
  Box(modifier = Modifier.offset(x = offset.dp, y = 0.dp))
  ```

  <br />

- **Optimized (Skips Composition, goes straight to Layout)**:


  ```kotlin
  Box(modifier = Modifier.offset { IntOffset(scrollState.value, 0) })
  ```

  <br />

### B. Alpha and rotation animations

- **Bad (Recomposes on every animation frame)**:


  ```kotlin
  val alpha by animateFloatAsState(targetValue)
  Box(modifier = Modifier.alpha(alpha))
  ```

  <br />

- **Optimized (Skips Composition and Layout, goes straight to Draw)**:


  ```kotlin
  val alpha by animateFloatAsState(targetValue)
  Box(modifier = Modifier.graphicsLayer { this.alpha = alpha })
  ```

  <br />

### C. Custom composable parameters

Passing a lambda provider (`valueProvider: () -> Float`) is beneficial only when
the value is read in Layout or Draw. If read in Composition, pass the raw value
directly to avoid lambda allocation overhead.

- **Read in Composition (Pass value directly)**:


  ```kotlin
  @Composable
  fun TitleText(text: String) {
      Text(text = text)
  }
  ```

  <br />

- **Read in Layout or Draw (Pass lambda provider)**:


  ```kotlin
  @Composable
  fun FadingBox(alphaProvider: () -> Float) {
      Box(Modifier.graphicsLayer { alpha = alphaProvider() })
  }
  ```

  <br />

## 2. Preventing backwards writes across frame phases

A **backwards write** occurs whenever a Compose `State` is modified in a later
frame phase (or in a downstream composable scope within the same composition
pass) than where it was read.

Compose executes frames in three strictly forward-flowing phases:
**Composition \> Layout \> Drawing**. Modifying state in a later phase (or after
reading it) forces Compose to schedule an earlier phase to re-run, creating an
unoptimized recomposition loop.

### Consequences

- **Extra Frames \& Dropped Frames**: Forces redundant composition passes across consecutive frames, wasting CPU/GPU resources and dropping frames.
- **First-Frame Correctness Issues**: Initial frames render with invalid, default, or unsettled data (such as zero size or an incorrect offset), causing visible layout popping or flashing when the second frame renders.
- **Infinite Recomposition Loops**: Occurs when layout sizing or draw logic continuously writes back to state that drives composition.

### Core rules

1. **Verify Read-Before-Write Order** : A backwards write **strictly requires a
   state read to precede the state write** (`Read -> Write` in the same composition pass, or `Composition Read -> Layout or Draw Write` across frame phases). State writes belong in event callbacks (`onClick`), coroutines (`LaunchedEffect`), or side effects (`SideEffect`); layout callbacks (`onSizeChanged`, `onPlaced`) do not count as events.
2. **Do Not Confuse `Write -> Read` with Backwards Writes** : Assigning to a `MutableState` at the top of a composable **before** any read of that state occurs (or writing in Composition and reading later in the `Canvas` Draw phase) is **not** a backwards write, because no read observer has recorded the current composition scope prior to the write (and `Composition Write ->
   Draw Read` flows forward). Instead, classify `var x by remember {
   mutableStateOf(...) }; x = getValue()` as **Redundant State Wrapping** (unnecessary `MutableState` and slot table allocation that is also fragile if someone later adds a read preceding the write) and replace it with a plain `val` or read directly in the target phase.
3. **Never write to state in `onSizeChanged`, `onPlaced`, or `LayoutModifier`
   if read in Composition** : Read sizes directly in Draw or Layout phase (`Modifier.drawWithCache`, `Modifier.layout`), hoist window-level sizing (`WindowWidthSizeClass`), or use `FlowRow`/`LazyVerticalGrid`.
4. **Never mutate state after reading it in Composition** : Use `rememberUpdatedState` when you need to capture a changing value in composition without triggering recomposition.
5. **Defer state reads to the latest possible phase**: Reading state in Layout or Draw skips Composition entirely when the state changes.

### Common patterns: backwards writes versus event-driven updates

#### A. Direct mutation in Composition (`Read -> Write` versus `Write -> Read`)

- **Bad (`Read -> Write`: Mutating state after reading it triggers immediate
  recomposition loop)**:


  ```kotlin
  @Composable
  fun BadCounter() {
      var count by remember { mutableIntStateOf(0) }
      Text("Count: $count") // 1. State read in Composition
      Button(onClick = {}) {
          // 2. State write in Composition AFTER read (Backwards write!)
          count++
      }
  }
  ```

  <br />

- **Not a Backwards Write, but Redundant/Fragile (`Write -> Read` in
  Composition)**:


  ```kotlin
  // NOT a backwards write because the write happens BEFORE any read in
  // Composition (and before Canvas reads it in the Draw phase).
  // However, wrapping a synchronous value in mutableStateOf is redundant
  // and error-prone if a read is later added before the write.
  @Composable
  fun RedundantStateWrapper(viewModel: MyViewModel) {
      var path by remember { mutableStateOf(Path()) }
      // 1. Write occurs first (no prior read in scope)
      path = viewModel.getPath()
      Canvas(Modifier.fillMaxSize()) {
          // 2. Read occurs later in Draw phase (Forward flow)
          drawPath(path, Color.Red)
      }
  }

  // Optimized: Remove redundant mutableStateOf wrapper and read in Draw
  @Composable
  fun OptimizedWrapper(viewModel: MyViewModel) {
      Canvas(Modifier.fillMaxSize()) {
          val path = viewModel.getPath()
          drawPath(path, Color.Red)
      }
  }
  ```

  <br />

#### B. Reading in Composition, writing in Layout (phase backwards write)

- **Bad (Layout writes to state read in Composition, causing first-frame
  popping)**:


  ```kotlin
  @Composable
  fun BadLayout() {
      var componentHeight by remember { mutableStateOf(0.dp) }

      // Composition reads state before Layout measures it
      if (componentHeight > 100.dp) {
          Banner()
      }

      Box(
          modifier = Modifier.onSizeChanged { size ->
              // Backwards write: Layout -> Composition
              componentHeight = size.height.dp
          }
      )
  }
  ```

  <br />

- **Optimized (Defer sizing to Layout phase or hoist to Window level)**:


  ```kotlin
  @Composable
  fun OptimizedLayout(modifier: Modifier = Modifier) {
      // Measurement and placement handled in Layout without recomposition
      Box(
          modifier = modifier.layout { measurable, constraints ->
              val placeable = measurable.measure(constraints)
              layout(placeable.width, placeable.height) {
                  placeable.placeRelative(0, 0)
              }
          }
      )
  }
  ```

  <br />

For more information, see the [Backwards Write documentation](https://developer.android.com/develop/ui/compose/performance/backwards-write).

## 3. State and snapshot optimizations

### A. Use `SnapshotStateList.toList()` for repeated queries and iterations

Iterating or querying a `SnapshotStateList` (or `SnapshotStateMap`) repeatedly
inside a composable registers snapshot read observations on each accessed index
or element.

When performing repeated queries (such as checking `.contains()` in a loop),
filtering, sorting, or multi-step processing on a snapshot collection, take an
atomic snapshot using `.toList()` (or `.toSet()` / `.toMap()`) once at the start
of the scope and perform operations on that read-only snapshot:

- **Bad (Repeated contains queries inside loop register fine-grained
  dependencies on every element)**:


  ```kotlin
  @Composable
  fun ItemSelector(
      items: List<Item>,
      selectedIds: SnapshotStateList<String>,
  ) {
      Column {
          items.forEach { item ->
              // Avoid: Repeatedly querying the snapshot list inside the loop
              val isSelected = selectedIds.contains(item.id)
              ItemRow(item = item, isSelected = isSelected)
          }
      }
  }
  ```

  <br />

- **Optimized (Take a read-only snapshot Set once for `O(1)` queries)**:


  ```kotlin
  @Composable
  fun ItemSelector(
      items: List<Item>,
      selectedIds: SnapshotStateList<String>,
  ) {
      // Convert to a local Set once per recomposition for fast O(1) lookups
      val selectedSet = selectedIds.toSet()
      Column {
          items.forEach { item ->
              val isSelected = selectedSet.contains(item.id)
              ItemRow(item = item, isSelected = isSelected)
          }
      }
  }
  ```

  <br />

### B. Extract repeated state reads into local variables

Reading Compose `State` properties (such as `transition.currentState`,
`scrollState.value`, or `state.value`) multiple times in a function registers
redundant snapshot lookups. Cache the state read into a local variable at the
top of the block.

- **Bad (Repeated snapshot state reads)**:


  ```kotlin
  val label = when (transition.currentState) {
      State.Idle -> "Idle"
      State.Running -> "Running: ${transition.currentState}"
      State.Finished -> "Finished: ${transition.currentState}"
  }
  ```

  <br />

- **Optimized (Single read cached in local variable)**:


  ```kotlin
  val currentState = transition.currentState
  val label = when (currentState) {
      State.Idle -> "Idle"
      State.Running -> "Running: $currentState"
      State.Finished -> "Finished: $currentState"
  }
  ```

  <br />

### C. Use `computedStateOf` versus `derivedStateOf` (Compose 1.13+)

When deriving state from frequently changing inputs (such as checking
`scrollState.value > 0` on every scroll tick), reading the raw state directly in
composition invalidates the composable on every frame.

In Compose 1.13+, **`computedStateOf`** is introduced alongside
**`derivedStateOf`**:

- **`computedStateOf`** : Computes its calculation on **every read** without caching the value.
  - **First read** : Slightly faster than `derivedStateOf` because it avoids cache initialization and snapshot dependency bookkeeping.
  - **Second read** : Slightly slower than `derivedStateOf` because it re-executes the calculation.
  - **Read-after-write (invalidation)** : Significantly faster than `derivedStateOf` because it does not have the expensive cache invalidation path, cache write-back, and snapshot apply-listener dispatch.
- **`derivedStateOf`** : Caches the result of its calculation and returns the cached value as long as dependency states have not changed.
  - Has a slower invalidation path when its dependency states change frequently, due to cache clearing, re-computation, cache write-back, and advancing snapshots or triggering apply listeners.

#### When to use which

1. **Prefer `computedStateOf` (Compose 1.13+) or `remember { derivedStateOf {
   ... } }` (Compose \< 1.13)** for simple condition checks, boolean flags, or
   lightweight derivations driven by fast-changing states (such as scroll
   offsets or slider positions). Check `gradle/libs.versions.toml` or
   `build.gradle(.kts)` for the project's Compose version before using
   `computedStateOf`:


   ```kotlin
   @Composable
   fun ScrollToTopButton(scrollState: ScrollState) {
       // Compose 1.13+: Invalidates composition only when > 0 changes,
       // with minimal invalidation overhead compared to derivedStateOf.
       // On Compose < 1.13, use remember { derivedStateOf { ... } }.
       val showButton by remember { computedStateOf { scrollState.value > 0 } }

       if (showButton) {
           FloatingActionButton(onClick = { /* ... */ }) {
               Icon(Icons.Default.ArrowUpward, "Scroll to Top")
           }
       }
   }
   ```

   <br />

2. **Use `derivedStateOf`** when the calculation itself is computationally
   heavy and is read multiple times across the composition pass, so that the
   benefits of multi-read caching outweigh the invalidation cost.

   - *Read frequency nuance for trivial calculations* : `derivedStateOf` can also outperform `computedStateOf` for trivial calculations if read frequently enough per composition pass. Specifically, `derivedStateOf` starts to make up for the invalidation cost for trivial calculations when read about `10 / numberOfStatesReadPerCalculation` times per composition (assuming the calculation never invalidates between reads).
3. **Prefer plain Kotlin getters (`get()`)** for trivial property lookups or
   inverted booleans where invalidation dampening is not needed:


   ```kotlin
   var isLocked by mutableStateOf(false)
   val isReady: Boolean get() = !isLocked
   ```

   <br />

4. **Avoid `produceState` + `snapshotFlow`** for synchronous derivations:
   Wrapping `snapshotFlow` in `produceState` adds unnecessary coroutine
   allocation, context switching, and flow dispatch overhead compared to
   `computedStateOf` or `derivedStateOf`.

   - **Bad (Unnecessary coroutine and flow dispatch)**:


     ```kotlin
     val isScrolledToTop by produceState(initialValue = true, scrollState) {
         snapshotFlow { scrollState.firstVisibleItemIndex == 0 }
             .collect { value = it }
     }
     ```

     <br />

   - **Optimized (Synchronous snapshot derivation)**:


     ```kotlin
     // Compose 1.13+:
     val isScrolledToTop by remember {
         computedStateOf { scrollState.firstVisibleItemIndex == 0 }
     }
     // Compose < 1.13:
     val isScrolledToTop by remember {
         derivedStateOf { scrollState.firstVisibleItemIndex == 0 }
     }
     ```

     <br />

## 4. Strong skipping mode and stability

Don't annotate everything with `@Stable` or `@Immutable` (or wrap collections
in `ImmutableList`) in an attempt to force every composable to skip.

**Skipping a composable is not free**. Forcing stability can actually
degrade runtime performance instead of improving it.

### A. How Compose handles skipping under the hood

When a composable is made skippable, the Compose compiler generates slot table
storage and comparison logic for every parameter:

```kotlin
// What you write
@Composable
fun ContactCell(contact: Contact) {
    /* Your function body */
}

// What the Compose compiler generates (simplified)
@Composable
fun ContactCell(
    contact: Contact,
    $composer: Composer?,
    $changed: Int
) {
    val $dirty = $changed or $composer.changed(contact)

    if ($dirty) {
        /* Your function body */
    } else {
        $composer.skipToGroupEnd()
    }
}
```

Every parameter passed to a composable is effectively stored in the slot table
as if it were `remember`ed. On every recomposition pass:

1. Compose reads the previous parameter value from the slot table.
2. It executes an equality check between the old and new parameter values.
3. If any check fails, the composable executes its body; if all checks pass, it calls `$composer.skipToGroupEnd()`.

This slot table caching and comparison logic incurs memory and CPU overhead on
every recomposition attempt.

### B. Instance equality (`===`) versus structural equality (`.equals()`)

Under **Strong Skipping Mode** (enabled by default in modern Compose):

- **Unstable parameters** are compared using **instance equality** (`===` / `$composer.changedInstance(param)`).
- **Stable parameters** (primitives, `@Stable` / `@Immutable` annotated classes, or types with all stable properties) are compared using **structural equality** (`.equals()` / `$composer.changed(param)`).

#### Why `@Stable`, `@Immutable`, and `ImmutableList` can hurt performance

Unstable parameters are not prevented from skipping: if the same instance is
passed across recompositions (`param === oldParam`), Compose skips the
composable quickly with a fast `O(1)` pointer check.

When you annotate a class with `@Stable` or `@Immutable` (or replace
`kotlin.collections.List` with `ImmutableList`), Compose switches from fast
`===` pointer comparison to deep `.equals()` structural comparison.

- **Expensive Deep Comparisons** : In complex models or large collections (e.g. hundreds of items), running `equals()` on every recomposition can be far more expensive than executing the composable's body. Method traces often reveal that `Model.equals` consumes the vast majority of frame time.
- **Composition Counts != Benchmarks** : A composable that skips but spends 3ms evaluating a deep `.equals()` check is significantly slower than a composable that recomposes in 0.2ms.
- **Never Recommend Replacing `List<T>` with `ImmutableList<T>`** : Never recommend converting `kotlin.collections.List<T>` properties into `kotlinx.collections.immutable.ImmutableList<T>` (or Guava `ImmutableList` via `stability_config.txt`) on `@Stable` or `@Immutable` models. Standard `List<T>` already skips via `O(1)` reference equality (`===`) under Strong Skipping Mode, whereas `ImmutableList<T>` forces `O(N)` element-by-element `.equals()` traversal.

#### Scope guard: when to remove existing `@Stable` or `@Immutable`

When auditing or refactoring an existing codebase, apply a strict scope guard
before recommending changes to existing stability annotations:

1. **Only Recommend Removing `@Stable` / `@Immutable` for Large Datasets in
   Lazy Layouts** : Strongly recommend removing existing `@Stable` or `@Immutable` annotations from data models **only** when **both** conditions apply:
   - The model is used within a **lazy layout** (`LazyColumn`, `LazyRow`, `LazyVerticalGrid`, `LazyHorizontalGrid`, `Pager`, `ScalingLazyColumn`) as the input collection container or item model, **AND**
   - It holds a **large dataset or deep nested collection tree** (such as a full screen stream, hundreds of items/tags, or nested lists like `Post` containing `List<Paragraph>` and `List<Markup>`), where `O(N)` structural equality checks during scrolling or recomposition are expensive.
2. **Leave Existing Annotations Untouched Elsewhere** : For all other use cases where a codebase already has `@Stable`, `@Immutable`, or `ImmutableList`--- such as non-lazy screen/component models, standalone UI elements, or models with small/bounded collections (e.g. a card model holding 2--5 badges, thumbnails, or metadata rows) where dataset size is small or hard to estimate statically---**leave the existing annotations untouched**.

### C. Parameter unwrapping and equality propagation pitfall (`ImmutableList`)

The Compose compiler includes an optimization where propagating the exact same
object reference down the composable hierarchy allows Compose to reuse previous
equality results and skip redundant comparisons.

When a parent `@Composable` passes the exact same parameter reference to a child
`@Composable`, the Compose compiler propagates its dirty bitmask so the child
can skip re-evaluating `.equals()`.

However, when a parent `@Composable` receives a `data class` containing a large
`ImmutableList` and passes the unwrapped `ImmutableList` to a child
`@Composable`, **Compose runs `O(N)` structural equality twice**:


```kotlin
// Bad: Both HomeScreen (via data class .equals()) and HomeContent evaluate
// O(N) structural equality on the same ImmutableList in a single frame
data class HomeScreenModel(
    val header: String,
    val items: ImmutableList<ItemModel>
)

@Composable
private fun HomeScreen(model: HomeScreenModel) {
    TopAppBar(title = { Text(model.header) })
    // Unwrapping model.items to pass to a child @Composable
    HomeContent(model.items)
}

// Because contentList is an ImmutableList, HomeContent must re-evaluate O(N)
// .equals() on the list itself, even though HomeScreen already compared model
@Composable
private fun HomeContent(contentList: ImmutableList<ItemModel>) {
    LazyColumn {
        items(contentList) { /* ... */ }
    }
}
```

<br />

In the preceding example, because `items` is an `ImmutableList` (which the
compiler treats as stable and compares with `.equals()`) inside a `data class`:

1. `HomeScreen` evaluates `model.equals(oldModel)`, which traverses `model.items.equals(oldModel.items)` in `O(N)` time.
2. `HomeContent` receives `model.items` rather than `model`, so the compiler cannot propagate `model`'s `$dirty` flag and calls `contentList.equals(oldContentList)` a second time (`O(N)`).

#### Scope guard: when parameter unwrapping is *not* an issue

Do **not** flag parameter unwrapping unless **all** of the following conditions
are met:

1. **Both caller and callee are skippable `@Composable` functions** : Plain Kotlin functions, node-building helpers, and `LazyListScope` / `LazyGridScope` DSL extensions (for example, `fun verticalGridUi(itemList =
   content.itemList, ...)`) are not skippable composables and do not generate `$composer.changed(...)` equality checks in the slot table.
2. **The parent object is a `@Composable` parameter with structural
   `.equals()`** : If the container object is read from state inside the function body (such as `val content = model.contentState.value`) rather than passed as a `@Composable` parameter, or is a regular `class` without a deep `data class` `.equals()` implementation, no parent equality check occurred in the first place.
3. **The unwrapped property itself triggers expensive `O(N)` `.equals()`** : The unwrapped property must be an `ImmutableList` (or a collection marked stable in `stability_config.txt`). **Never** flag unwrapping a standard `kotlin.collections.List<T>` (`Set<T>`, `Map<K, V>`) or primitive/value-type properties (`Int`, `Dp`, `String`, `Boolean`, enums)---under Strong Skipping Mode, standard `List<T>` is compared via `O(1)` reference equality (`===`), so unwrapping `content.itemList: List<T>` has zero deep-comparison overhead.

### D. Don't over-index on recomposition counts

Recomposition counts are not a substitute for benchmarks. Once composition is
scheduled for a screen, skipping a single intermediate composable saves minimal
time while still incurring the overhead of remembering parameters and evaluating
equality checks. Rather than trying to eliminate every individual recomposition,
focus on **avoiding unnecessary compositions** altogether by deferring rapidly
changing state reads to the Layout or Draw phases (for example, using lambda
modifiers and `graphicsLayer`), and
**keep composables lightweight** so they execute quickly when recomposition
occurs.

### E. Guidelines for designing fast composables

1. **Prefer fewer, easy-to-compare arguments** : Pass primitives (`String`, `Int`, `Long`, `Dp`) or standard `List<T>` references (which compare via fast `===`) rather than large composite objects whenever practical.
2. **Avoid double `O(N)` comparisons on `ImmutableList`** : Do not wrap large collections in `ImmutableList` inside `data class` models where both parent and child `@Composable` functions will run `O(N)` `.equals()` on the list; use standard `List<T>` so Compose uses `O(1)` `===` reference equality.
3. **Merge related effects and state**: Minimize the number of remembered objects and dispatched effects to reduce slot table overhead.
4. **Be selective with `@Stable` / `@Immutable`** : Only add `@Stable` or `@Immutable` to small, flat UI models from non-Compose modules where instances are frequently recreated and `.equals()` is cheap `O(1)`. Never add `@Stable`, `@Immutable`, or `ImmutableList` to large collections or deep data graphs. When auditing existing code, only remove `@Stable` or `@Immutable` from models that feed lazy layouts (`LazyColumn`, `LazyRow`, `LazyGrid`) with large datasets or deep nested collections; leave existing annotations on non-lazy or small-collection models untouched.
5. **Always benchmark**: Use Macrobenchmark or Microbenchmark to measure real frame timing and CPU impact. Never rely solely on recomposition counts to judge performance.

- **Optimized (Remove `@Immutable` on large lazy-layout models to rely on fast
  `===` instance equality, and pass lightweight primitives)**:


  ```kotlin
  // Unstable model skips using === pointer check when instance is unchanged
  data class FeedState(
      val feedId: String,
      val items: List<FeedItem>
  )

  @Composable
  fun FeedScreen(state: FeedState) {
      // Pass only the primitive ID needed by the header
      FeedHeader(feedId = state.feedId)
      // Pass the state or items directly
      FeedList(items = state.items)
  }
  ```

  <br />

For more information, see the [Strong Skipping Mode documentation](https://developer.android.com/develop/ui/compose/performance/stability/strongskipping).

## 5. Using `remember` and calculation keys

While `remember` is essential for preserving state and caching expensive
operations across recompositions, each call stores its result and keys in the
slot table and checks key equality on every recomposition. Use `remember` when
object identity must be preserved or when caching nontrivial work (such as
formatters, shaders, paths, or list transformations), rather than wrapping
trivial expressions or cheap allocations whose key comparisons cost more than
the allocation itself.

### Require explicit calculation keys on `remember`

`remember { ... }` with no keys executes only on initial composition and caches
the result for the lifetime of the Composable. If the Composable recomposes with
new parameter values, omitting keys returns the stale cached value. For standard
Kotlin calculations and object instantiations, always pass every external
variable or parameter referenced inside the `remember` block as a key.

- **Exception for `derivedStateOf`** : When wrapping `derivedStateOf`, do
  **not** pass the snapshot state properties read inside the calculation
  lambda as `remember` keys:


  ```kotlin
  // Bad: passing snapshot state property as a key breaks derivedStateOf
  val showButton by remember(scrollState.firstVisibleItemIndex) {
      derivedStateOf { scrollState.firstVisibleItemIndex > 0 }
  }

  // Optimized: derivedStateOf tracks firstVisibleItemIndex internally
  val showButton by remember {
      derivedStateOf { scrollState.firstVisibleItemIndex > 0 }
  }
  ```

  <br />

  `derivedStateOf` dynamically tracks snapshot state reads internally and
  invalidates only when the derived result actually changes. Passing state
  values as `remember` keys forces the `remember` block to recreate on every
  single state mutation, completely destroying `derivedStateOf`'s ability to
  skip recompositions. Only pass the `State` holder instance as a key if the
  instance itself can change.
- **Bad (Omitting keys for standard calculation returns stale value upon
  parameter change)**:


  ```kotlin
  @Composable
  fun FormattedDateLabel(timestamp: Long, locale: Locale) {
      val formattedDate = remember {
          SimpleDateFormat("yyyy-MM-dd", locale).format(Date(timestamp))
      }
      Text(text = formattedDate)
  }
  ```

  <br />

- **Optimized (Pass referenced calculation parameters as keys)**:


  ```kotlin
  @Composable
  fun FormattedDateLabel(timestamp: Long, locale: Locale) {
      val formattedDate = remember(timestamp, locale) {
          SimpleDateFormat("yyyy-MM-dd", locale).format(Date(timestamp))
      }
      Text(text = formattedDate)
  }
  ```

  <br />
