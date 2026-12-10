---
name: kotlin-api-design
description: Use when designing or reviewing Kotlin function ownership, member or extension functions, factories, single-field domain types, value classes, data classes, Kotlin Multiplatform expect/actual declarations, or platform service boundaries.
---

# Kotlin API design

## Core principle

Place behavior, types, and platform seams where their meaning is clearest to
callers; use the smallest public abstraction that preserves domain language and
platform independence.

## Procedure

1. Name the domain concept, its owning type or module, and the callers that
   need to depend on it.
2. Choose function ownership before adding an extension, factory, helper, or
   service layer. When rejecting one, name the owner callers should use instead.
3. When reviewing a public mapping over a sealed result, name every
   caller-visible outcome. Flag a catch-all `else` that hides a subtype and
   recommend explicit subtype branches so the contract stays exhaustive and
   preserves smart casts.
4. Represent a single-field domain concept with the smallest type that preserves
   its semantic and interop contract.
5. Keep shared code semantic; put native SDK and platform details behind an
   interface or a narrowly justified expect/actual boundary.
6. Read the focused reference for the selected decision below.
7. Finish when the public surface states domain intent, platform details remain
   at leaves, and callers do not depend on convenience abstractions with no
   clear owner.

## Topic router

| Signal | Read |
|---|---|
| Member vs top-level, extension, factory, service, or receiver choice | [Function ownership](#ref-references-functions-md) |
| Primitive obsession, one-field domain type, `@JvmInline value class`, data class, interop, or Compose stability | [Value classes](#ref-references-value-classes-md) |
| Source sets, platform services, native SDKs, files, sensors, permissions, Compose Multiplatform interop, or expect/actual | [Multiplatform boundaries](#ref-references-multiplatform-boundaries-md) |
| Branching, guard-condition shape, sealed-result mapping, or a catch-all `else` | [Kotlin control flow](../kotlin-control-flow/SKILL.md) |

---

## Consolidated Reference Docs

> Consolidated from local skill reference files to keep repository file count compact. Read the sections above first; consult specific sections below only when needed.

<a id="ref-references-functions-md"></a>
### Reference: `references/functions.md`

# Kotlin function ownership

## Core principle

Put a function on the smallest accurate semantic owner. Extension syntax changes
call shape, not ownership.

## Procedure

Apply in order.

1. Name the operation and its semantic owner. If ownership is unclear, stop.
   Preserve an existing private member when the behavior is intrinsic to that
   type and has no other caller; not reading instance state is not evidence that
   ownership belongs at file scope.

2. For `String`, primitives, collections, `Flow`, framework, or third-party
   receivers, require all of these before using an extension:

- Narrow `private`/`internal` cohesive scope.
- Valid for every receiver value.
- No policy, state, I/O, or dependency.
- Materially clearer receiver syntax.
- No better project-owned owner.

   Any failure forbids the extension; choose another form. A private,
   algorithm-local `MutableList.swap` can pass these gates.

| Meaning | Prefer |
|---|---|
| Project-owned intrinsic behavior | Member |
| Stateless operation spanning peers with no single semantic owner | Top-level function |
| Construction or parsing | Target factory or named top-level function |
| Retained policy, state, I/O, clock, locale, or dependencies | Injected service/collaborator |
| Type-native operation with a clearer receiver and every step-2 gate passed | Extension |

3. Use the table. A collaborator owns retained policy, state, I/O, clock/locale,
   or dependencies. Lack of retained state rules out that collaborator; it does
   not choose between a member and a top-level function. Keep the smallest
   accurate semantic owner, and make no change when the existing private owner
   is already correct.

4. Move the implementation, then update calls, imports, and references. Preserve
   or deprecate public entry points unless this is an explicit breaking release.

```kotlin
// Before: String falsely owns UserId construction.
fun String.toUserId(): UserId = UserId(this)

// After: UserId owns construction.
@JvmInline
value class UserId private constructor(val value: String) {
    companion object {
        fun parse(raw: String): UserId = UserId(raw)
    }
}

val id = UserId.parse(raw)
```

5. Check visibility, imports, collisions, and compatibility. For extensions,
   also check nullable receivers, generics, and future-member precedence.
   When an interface changes, check existing implementers as well as callers:
   a deprecated forwarding extension does not preserve source compatibility
   if an abstract interface member was renamed or removed. Compile and test;
   on failure, narrow the API or return to step 1.

Do not use an extension to hide parsing, repository access, or clock/locale
policy. Fluent syntax, Kotlin idiom, and existing code do not create ownership.

## Related

- [Value classes](value-classes.md)

<a id="ref-references-multiplatform-boundaries-md"></a>
### Reference: `references/multiplatform-boundaries.md`

# Kotlin Multiplatform: expect/actual boundaries

## Core principle

Keep common APIs semantic and stable. Put platform mechanics behind small
`expect`/`actual` declarations or interfaces.

## Boundary procedure

1. Name the capability in common terms.
2. Decide whether callers need fakes, injected dependencies, lifecycle ownership,
   or runtime implementation choice.
3. Pick the smallest boundary below and keep the common signature free of
   platform types and vocabulary.
4. Keep business branching in common code; keep actuals and bindings as
   translation layers.
5. Compile every affected source set and test common code with a fake where
   possible. On a platform leak, return to step 1 and rename the capability.

## Choose the boundary

| Situation | Prefer |
|---|---|
| Simple compile-time platform specialization | `expect`/`actual` function, value, typealias, or leaf composable |
| Implementation needs injected dependencies, lifecycle ownership, runtime choice, or test fakes | Common interface plus platform binding |
| UI is mostly shared, one leaf differs | Common composable calling an `expect` leaf |
| Entire screen differs by platform | Separate platform screens behind a common navigation contract |
| Only constants/resources differ | Common API exposing semantic values, actual values per platform |

## Semantic common APIs

```kotlin
// GOOD: common API is semantic
expect fun currentRegion(): Region
```

```kotlin
// BAD: common API leaks Android implementation
expect fun currentRegionFromAndroidLocale(context: Context): Region
```

Actuals may use platform APIs; common callers should not know. If an operation
needs an Activity, view controller, lifecycle owner, DI, or fakes, use a common
interface supplied by platform code instead of an `expect class`:

```kotlin
// commonMain
interface ShareSheet {
    suspend fun shareText(text: String)
}
```

```kotlin
// androidMain
class AndroidShareSheet(
    private val activity: Activity,
) : ShareSheet {
    override suspend fun shareText(text: String) {
        val intent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
        activity.startActivity(Intent.createChooser(intent, null))
    }
}
```

The Android implementation is Activity-owned; a generic `Context` often hides
that lifecycle. Define `suspend` precisely (for example, sheet launched versus
sharing completed). Move business rules out of an actual.

Use `expect`/`actual` for simple compile-time specialization. Use an interface
when common code needs fakes, multiple implementations, runtime selection, or
lifecycle ownership:

```kotlin
interface Clipboard {
    suspend fun setText(text: String)
}
```

Platform modules bind `Clipboard` to Android/iOS implementations. Common tests use a fake.

## Shared Compose UI

When shared UI reaches a platform leaf:

1. Keep platform-specific composables at leaf nodes.
2. Pass `Modifier` through every expected composable that emits UI.
3. Reject platform types in `commonMain` signatures (`Context`, `Activity`, Android resource IDs, `Uri`, `Bundle`, `UIViewController`, `NSBundle`, platform permission enums, etc.).
4. Hide native view lifecycle inside the platform actual and use the right interop container (`AndroidView`, `UIKitView`, etc.).
5. Do not launch platform work from a composable body; use remembered,
   lifecycle-aware effects with stable keys inside actual composables.
6. Preview/test the common plain UI composable with fake platform services where possible.

Reject a common platform type, one-platform parameter, broad `Platform` object,
or platform UI high in the tree. If a third platform changes common callers or
common tests require native runtime, return to the boundary choice.

## Related (Compose / shared UI)

Stay focused on platform boundaries in this skill; wire shared UI like any other Compose target:

- [Kotlin control flow](../../kotlin-control-flow/SKILL.md) — keeping common-code business branching explicit with `when`, guard conditions, exhaustiveness, and smart casts.
- [Compose state and effects](../../compose-state-and-effects/SKILL.md) — shared plain UI composables versus state-holder wiring and effect lifecycle.
- [Compose component design](../../compose-component-design/SKILL.md) — reusable shared Compose APIs (modifiers, slots).

<a id="ref-references-value-classes-md"></a>
### Reference: `references/value-classes.md`

# Kotlin value class vs data class

## Core principle

Prefer `@JvmInline value class` for a single-field domain distinction. Use a
data class for multiple fields or different equality.

## Review procedure

1. Find a single-property wrapper, primitive-heavy API, or `@Immutable` UI
   wrapper.
2. Keep the primitive or use a typealias unless the value is a real domain
   distinction.
3. Check equality, serialization, Java interop, and hot-path boxing.
4. Choose the type below, then compile and test. For a Compose performance
   change, re-check compiler or recomposition evidence. On contract drift, keep
   the existing type. When callers must stay untouched, change only the type
   declaration: keep the public constructor and property, and add no private
   constructor or factory.

## Decision flow

| Situation | Prefer |
|---|---|
| Single field + domain-meaningful (`UserId`, `EmailAddress`, `Percentage`) | `@JvmInline value class` |
| Single field + no domain meaning (just grouping) | Type alias or keep the primitive |
| Multiple fields | Data class |
| Needs custom `equals`/`hashCode` beyond the wrapped value | Data class (value classes delegate to the underlying type) |
| Used as a generic type argument or nullable in a proven hot path | Data class or primitive |

```kotlin
// GOOD: domain-meaningful single field
@JvmInline value class UserId(val value: String)
@JvmInline value class EmailAddress(val value: String)
@JvmInline value class Percentage(val value: Float)

// BAD: data class wrapping a single domain field
data class UserId(val value: String)

// BAD: value class with no domain meaning
@JvmInline value class Wrapper(val value: String) // just use the String, or a type alias

// BAD: value class needing custom equality
@JvmInline value class CaseInsensitiveString(val value: String)
// value class equals delegates to String equals, which IS case-sensitive
// Use a data class if you need different equality semantics
```

For a Compose stability report, first confirm a stable underlying type. Prefer a
value class over an `@Immutable` wrapper used only for type distinction; never
change public serialization or API contracts merely to silence a report.

```kotlin
// Before: primitive value can be mixed up with other strings
data class UiState(val userId: String)

// After: domain type is stable at the Compose boundary
@JvmInline value class UserId(val value: String)
data class UiState(val userId: UserId)
```

## Contract checks

| Check | Action |
|---|---|
| JSON/API format matters | Verify serialization. `@Serializable data class A(val value: String)` encodes as an object; a value class encodes as the wrapped value. |
| Custom equality or hashing is required | Keep a data class. Value-class equality follows the wrapped value. |
| Callers use `copy()` or destructuring | Keep a data class or update callers deliberately. Value classes do not provide data-class conveniences. |
| Java or reflection-heavy framework boundary | Verify interop. Java callers see the underlying type; generic/`Any` use boxes. |
| Nullable/generic/vararg hot path | Measure before converting; those uses box. |
| Constructor body, `lateinit`, delegated properties, backing fields | Keep a data class or redesign; value classes only store the constructor value. |

## Packed values

Do not replace a clear multi-field data class with bit-packing unless profiling
shows hot-path allocation cost. If needed, Compose provides `packFloats`,
`packInts`, and matching `unpack*` functions:

```kotlin
@JvmInline value class Offset(val packedValue: Long)

fun Offset(x: Float, y: Float): Offset = Offset(packFloats(x, y))
val Offset.x: Float get() = unpackFloat1(packedValue)
val Offset.y: Float get() = unpackFloat2(packedValue)
```

## Do not apply

Use a data class for multiple fields or custom equality. Measure before changing
a nullable, generic, or vararg hot path. Keep a primitive/typealias when no
type distinction is needed, and do not silently change JSON, Java, reflection,
or framework behavior.

## Related

- [Compose performance](../../compose-performance/SKILL.md) — diagnose unstable Compose parameters; value classes are one fix
