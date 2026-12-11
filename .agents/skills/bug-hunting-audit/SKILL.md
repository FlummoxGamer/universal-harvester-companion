---
name: bug-hunting-audit
description: Proactive multi-pass static bug-hunting and regression audit across Kotlin, Compose, GeckoView, XML, and WebExtension JS. Load when hunting bugs, auditing after refactors/merges, or checking codebase health.
---

# Proactive Bug-Hunting & Static Regression Audit

Use this 5-pass audit automatically on every code batch, after major refactors/merges, and before releases to catch silent bugs, compile breaks, leaks, and runtime crashes alongside out-of-tree `/tmp/uh-*` Kotlin compile verification.

## Pass 1 — Kotlin Compile & Type-Safety Traps
- **Expression-form LUB trap**: Grep for `return try` / `return if` / `return when` containing `while`/`for` loops (loops evaluate to `Unit`, causing `LUB(Unit, T) = Any`).
- **Import & symbol integrity**: Check for unresolved imports, duplicate imports, import simple-name collisions, unused `import app.harvester.companion.R`, or missing `UhIconId` / `uhIconPainter` imports.
- **Resource & Manifest sync**: Verify every remaining `R.drawable.*`, `@drawable/*`, `@style/*`, and every `android:name` class in `AndroidManifest.xml` exists (keep XML files strictly limited to Android OS requirements).
- **Exhaustive `when` & nullability**: Audit modified sealed classes/enums and nullable chains (`!!` usage on runtime/tab/context state).

## Pass 2 — Lifecycle & Memory Leak Audit
- **Static / Singleton Context leaks**: Flag any `object` holding `Activity`, `Fragment`, `View`, or `GeckoSession` references instead of `context.applicationContext` or `WeakReference`.
- **Observer/Receiver symmetry**: Every `registerReceiver`, `registerNetworkCallback`, `registerComponentCallbacks`, `addObserver`, or listener registered in `onStart`/`onResume`/`DisposableEffect` must have a matching unregister in `onStop`/`onPause`/`onDispose`.
- **Unmanaged threads & scopes**: Flag raw `Thread {}` or `GlobalScope.launch` that ignore cancellation or touch views after destroy.

## Pass 3 — Concurrency, Main-Thread & ANR Traps
- **Main-thread IO**: Flag `File`, `BitmapFactory`, `SharedPreferences.commit()`, Room queries, or network calls invoked directly inside `@Composable` bodies or `onCreate`/click handlers without `Dispatchers.IO`.
- **Shared mutable state**: Flag `mutableMapOf`/`mutableListOf` mutated from background threads without synchronization or `ConcurrentHashMap`.
- **Silent exception swallowing**: Ensure `catch (t: Throwable)` does not swallow `CancellationException` inside suspend functions (always rethrow `CancellationException`).

## Pass 4 — Compose State, Performance & UI Integrity
- **State inside composition**: Flag object/paint/bitmap allocations or side effects executed directly during composition instead of `remember` / `LaunchedEffect`.
- **Stale `remember` keys**: Check `remember(key)` captures every input read inside the block; check `LazyColumn`/`LazyGrid` use unique stable `key = { ... }`.
- **Icon rendering**: Confirm ALL Compose icons use `uhIconPainter(id = UhIconId.*)` (never raw `painterResource` on negative `UhIconId.*` constants) and ALL Notification/PiP icons use `UhSystemIconHelper` (pure Kotlin `IconCompat` / `android.graphics.drawable.Icon` rendering from `UhIconId.*`, zero custom XML vector drawables).

## Pass 5 — Security, Privacy & WebExtension JS Audit
- **JS syntax gate**: Run `node --check` on every `.js` file under `app/src/main/assets/`.
- **XML well-formedness**: Parse every `.xml` file under `app/src/` with an XML parser.
- **Intent & bridge safety**: Verify external intents validate scheme (`http`/`https`), block `javascript:`/`file://`/internal extension URLs, use `PendingIntent.FLAG_IMMUTABLE`, and isolate Private-tab data.

## Severity & Reporting
Rank every confirmed issue `P0` (crash/compile/security) → `P1` (broken flow/leak) → `P2` (edge-case/ANR/warning) with exact `file:line` evidence. Never report guesses—verify every suspect line before listing or fixing it.
