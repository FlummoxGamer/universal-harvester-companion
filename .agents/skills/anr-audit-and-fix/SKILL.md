---
name: anr-audit-and-fix
description: Audits Android codebases for ANR risks and diagnoses ANR stack dumps.
  Use this skill when scanning Android code for ANR risks or triaging ANR stack dumps.
  Don't use for non-ANR crashes, dropped frames, general CPU profiling, or Perfetto
  system traces.
license: Complete terms in LICENSE.txt
metadata:
  author: Google LLC
  last-updated: '2026-11-10'
  keywords:
  - Android
  - ANR
  - Application Not Responding
  - responsiveness
  - main thread
  - ANR stack dump
  - Sync Barrier Leak
---

Select the execution path matching the user's request:

## 1. Path A: Static codebase ANR risk audit

When auditing source files or scanning for thread-blocking operations:

- Follow [references/risk_analysis_guide.md](#ref-references-risk-analysis-guide-md) step by step: list candidates, **prove the executing thread** (trace callers when the thread depends on them), **prove the call blocks**, then attribute and grade. Report only candidates that pass these checks; list the dismissed ones separately with a one-line reason.
- Evaluate off-main-thread mutations of attached Views not merely as crash risks (`CalledFromWrongThreadException`), but as **Sync Barrier Leak ANR** risks with their own proof (off-main execution plus an attached View).

## 2. Path B: Trace-driven diagnosis and remediation

When analyzing ANR traces or stack dumps:

- Diagnose systematically using [references/trace_analysis_guide.md](#ref-references-trace-analysis-guide-md) and format the report with [references/anr_trace_report_template.md](#ref-references-anr-trace-report-template-md).
- Base findings strictly on log evidence. Propose application fixes **only** for `APP_DEFECT` or `APP_RESOURCE_OVERLOAD` (never for `EXTERNAL_BOTTLENECK`).

---

## Consolidated Reference Docs

> Consolidated from local skill reference files to keep repository file count compact. Read the sections above first; consult specific sections below only when needed.

<a id="ref-references-anr-trace-report-template-md"></a>
### Reference: `references/anr_trace_report_template.md`

```markdown
> **Overview**: **`<APP_DEFECT | APP_RESOURCE_OVERLOAD | EXTERNAL_BOTTLENECK>`**<>/span>
 (`<Diagnosis>`) -- `<1-line conclusion and exact trace evidence to inspect>`

### 1. Trace validity and context
- **Process**: `<package or unknown>` (PID: `<pid>`, Foreground: `<Yes/No>`)
- **ANR Trigger**: `<Subject>`
- **Unresponsive Thread**: `<tid=1 | binder:<tid> (ContentProvider) | <handler
  or goAsync worker thread> (BroadcastReceiver)>`
- **User-Perceived ANR**: **`<Yes | No>`** (`<Foreground UI freeze / Foreground
  termination | Silent background term>ination`)
- **Capture Delay**: `<Immediate | Delayed Snapshot>` (`<stack trustworthy |
  b>ypassed`)

### 2. System health assessment
- **Metrics**: `<Key PSI avg10, CPU %, iowait %, page faults, or lock state>`
- **Verdict**: **`<APP_DEFECT | APP_RESOURCE_OVERLOAD | EXTERNAL_BOTTLENECK>`**
- **Contributing Factor**: `<None | EXTERNAL (<process or metric>) | APP (<thread or workload>)>`

### 3. Root cause analysis
- **Unresponsive Thread State**: `<Thread state and top blocking frame>`
- **Blocking Chain / Mechanism**: `<Lock holder tid=N / UI race / Sync I/O /
  Binder target>`
- **Secondary / Compounding Threads**: `<state=D I/O, native hooks, or None>`
- **Diagnosis**: **`<Concise root-cause label, e.g., View Threading Violation
  (Sync Barrier Leak [Confirmed | probable]), Lock Contention, Deadlock,
  Main-Thread Blocking Call / I/O / Compute, IPC Stall, Async Lifecycle
  Timeout, External Starvation, or Indeterminate (Delayed Snapshot)>`**

### 4. Remediation
1. **Code Fix**: `<Concrete fix for APP_DEFECT / APP_RESOURCE_OVERLOAD, or "N/A
   -- No application code change required (External system bottleneck)">`
2. **Prevention**: `<Architectural safeguard, or "N/A -- No application code
   change required (External system bottleneck)">`
```

<a id="ref-references-risk-analysis-guide-md"></a>
### Reference: `references/risk_analysis_guide.md`

Goal: decide whether code **in the file under review** stalls the main thread
(or a Binder thread that a caller waits on synchronously) long enough to cause
an ANR, and point to the exact lines. Work through the steps in order. A
candidate becomes a finding only if it passes Steps 2, 3, and 5. The one
exception is Step 4 (View threading): its proof is off-main execution on an
attached View, followed by Step 5.

## Step 1: List candidates in the file

- **Blocking primitives and locks** : `runBlocking`, blocking futures, latches, monitors, `Thread.sleep`, RxJava `blocking*` operators, or locks contended with background work.
- **Synchronous I/O or heavy compute** : network, disk, file, or database reads and writes (`SharedPreferences.Editor.commit()`, `ContentResolver.query`, non-suspend DAO calls), bitmap decoding, JSON or XML payload parsing, `MediaPlayer.prepare()`, or unbounded loops.
- **Synchronous IPC or slow component lifecycle** : cross-process Binder or `ContentProvider` calls, or heavy work inside `Application`, `Activity`, `Service`, `BroadcastReceiver`, or `ContentProvider` lifecycle callbacks.
- **Off-main mutation of attached Views** (Step 4).

## Step 2: Prove the executing thread (mandatory)

Establish which thread actually executes each candidate rather than assuming:

- **Inspect the enclosing scope** : check coroutine dispatchers (`lifecycleScope` and `viewModelScope` default to Main), reactive schedulers, executors or handlers, and Android component callbacks (`ContentProvider` queries run on a Binder thread cross-process, or the caller's thread in-process).
- **Trace callers when the thread depends on the caller**: locate callers in the project (1 to 2 hops) to verify the dispatching thread, and state the verified call chain.
- **Listeners and callbacks**: verify which thread or executor dispatches the callback before assuming it runs on a worker thread.
- **Dismiss unproven candidates**: if you can't show that the candidate runs on the main thread or a synchronously awaited Binder thread (or off the main thread for Step 4 candidates), list it under dismissed as "thread not established".

## Step 3: Prove the call blocks

- **Seeded in-memory reactive reads return immediately** : `blockingFirst()` or `getValue()` on a seeded `BehaviorRelay` or `BehaviorSubject`, `StateFlow.value`, or `first()` on a `StateFlow` / populated `SharedFlow` (`replay >= 1`) return in-memory state immediately. Check how the source is initialized before flagging.
- **Suspension isn't blocking** : suspend functions, `delay`, and coroutine `Mutex`/`Semaphore` suspend the coroutine without blocking the underlying thread.
- **`runBlocking` blocks only its calling thread** : `runBlocking` called on a background thread (even with `Dispatchers.Main` inside) doesn't block the main thread unless the main thread is waiting on that worker.
- **Short bounded waits aren't findings**: a single sleep or wait of roughly a frame to a few frames (tens of milliseconds to about a hundred), not in a loop and not on a hot path, causes minor frame drops, not an ANR. Don't report it as a finding; mention it under dismissed candidates at most.
- **Latent hazard** : a blocking primitive on the main thread whose inner work completes in memory without I/O or suspension is a `LOW` finding. Explain why it doesn't block today and what change would make it block.

## Step 4: View threading violations (sync barrier leak)

Treat off-main-thread UI access on an **attached** View as a **Sync Barrier
Leak ANR** risk, not merely a `CalledFromWrongThreadException` crash risk.

- **Mechanism** : `ViewRootImpl.requestLayout()` calls `checkThread()`, but invalidation paths (`invalidate()` -\> `onDescendantInvalidated()` -\> `scheduleTraversals()`) don't, allowing a background thread to enter `scheduleTraversals()` concurrently with the main thread. Both call `mHandler.getLooper().getQueue().postSyncBarrier()` and overwrite the unsynchronized `mTraversalBarrier` token; `doTraversal()` removes only one token, leaking an orphaned synchronization barrier in `MessageQueue` (freezing synchronous main-thread messages between VSYNC frames or throwing `IllegalStateException` at `MessageQueue.removeSyncBarrier`). Android 17 fixed this platform race; Android 16 and older remain vulnerable, so apps shipping to those versions must still remove the violation. Creating or configuring a *detached* View off-main doesn't trigger this race.
- **What to check** : View or adapter mutations inside background coroutine scopes (`Dispatchers.Default`/`IO`), background Rx schedulers, executors or threads, or asynchronous callbacks invoked on worker threads (such as network, image-loading, media, sensor, or Binder listeners).
- **Detection** : Android 17's `View#registerCalledFromWrongThreadListener` (requires `compileSdk 37`; guard calls with `Build.VERSION.SDK_INT >= 37`), `adb shell am compat enable ENFORCE_THREAD_CHECKS_ON_VIEW_ROOT_IMPL_APIS
  <package>` (debuggable builds), or the Robolectric unit-test flag `-Drobolectric.enforceViewMethodsCalledOnMainThread=true`.
- **Remediation** : fix the threading context at the **root scope** :
  - *Coroutines* : start UI flows on `Dispatchers.Main` (`lifecycleScope` or `viewModelScope`) and wrap only slow I/O or compute work in `withContext(Dispatchers.IO)` or `Dispatchers.Default`.
  - *Threads, executors, and callbacks* : keep in-memory UI reads and mutations on the main thread before submitting background work, or configure the upstream stream, callback executor, or target API to deliver results on the main thread (`AndroidSchedulers.mainThread()`, main-thread UI targets, or main executor).

## Step 5: Attribute and grade

- **Attribute to the file that owns the defect**: report a finding only if the blocking statement or off-main View mutation originates in the file under review (or in a concrete dependency that unconditionally blocks when called on the main thread from this file). If this file invokes an abstract callback or listener interface and an external caller or host class chooses to block inside its callback implementation, attribute the defect to that external file and dismiss it here as "owned by caller or host file".
- **Severity** :
  - `HIGH`: main-thread I/O or long waits on primary paths (startup, lifecycle, input), or off-main mutation of attached Views.
  - `MEDIUM`: main-thread blocking on secondary paths, or bounded work stalling for hundreds of milliseconds.
  - `LOW`: latent hazards that complete in memory today, or Binder-thread blocking reached only from external processes.

## Output

1. One-line verdict first: `ANR risk: yes (<highest severity>)` or `ANR risk:
   none found in this file`.
2. For each finding: line range, executing thread and verified call chain, why it blocks (or, for Step 4, why it leaks the sync barrier), severity, and suggested fix.
3. **Dismissed candidates**: one line each with the reason (for example, "thread not established", "seeded relay, returns immediately", "runs on IO through caller X", "owned by caller or host file").

<a id="ref-references-trace-analysis-guide-md"></a>
### Reference: `references/trace_analysis_guide.md`

Diagnose ANR traces using the following rules and format the output with
[references/anr_trace_report_template.md](https://developer.android.com/agents/skills/performance/anr-audit-and-fix/references/anr_trace_report_template).

*** ** * ** ***

## 1. Pre-flight context checks

- **Process match** : confirm that the dumped process (`--- pid N at ...` / `Cmd line:` header) matches the ANR `Subject`. `Input dispatching timed out` subjects often carry no package or PID; record `unknown` rather than aborting.
- **Capture delay (`Immediate` vs. `Delayed Snapshot`)** :
  - `Immediate`: dump captured at the ANR timestamp (the unresponsive thread's stack reflects the freeze).
  - `Delayed Snapshot (unresponsive thread stack bypassed)`: significant lag between the ANR and dump timestamps, OR `Debug Store` records a slow main-thread `LooperMsg` that finished right before the dump while the unresponsive thread is now idle in `nativePollOnce`. **Don't dismiss as
    bug-free or misclassify a completed slow transaction as a Sync Barrier
    Leak.**
  - `Debug Store` exists only on Android 15+ (absence on older devices is not a signal). Its `LooperMsg` entry logs slow (over 2 seconds) `ActivityThread$H` messages (such as Activity lifecycle transactions or `BIND_APPLICATION`), whereas receiver and service start or bind callbacks use separate `Debug
    Store` tags and generic `Handler.post` runnables are not logged. A completed `LooperMsg` therefore directly identifies a slow main-thread callback: report `Indeterminate (Delayed Snapshot)` and attribute it using Section 2 (`APP_DEFECT` unless external starvation holds).
- **User-perceived ANR** :
  - **`Yes` (`Foreground UI freeze / Foreground termination`)** : any `Input
    dispatching timed out` ANR, OR any component, service, job, or startup ANR when **`Foreground: Yes`** (killing a foreground process terminates the user's visible app).
  - **`No` (`Silent background termination`)** : background component or watchdog ANRs when **`Foreground: No`**.

*** ** * ** ***

## 2. Attribution verdict

Always commit to a single primary **`Verdict`** (never output `"Shared"` or
`"Mixed"`). Record any secondary environmental or app contention in
**`Contributing Factor`** (`None | EXTERNAL (<process or metric>) | APP
(<thread or workload>)`).

The verdict's job is to tell the developer whether there is something in the
app to fix. Evaluate the verdicts **in the following order** and stop at the
first one whose evidence is present; record the lower-ranked explanation, if
any, as a one-line `Contributing Factor`. Precedence never promotes a verdict
without real app-side evidence.

1. **`APP_DEFECT`** (application code, lock, lifecycle contract, or threading bug). Applies when the unresponsive thread (`tid=1`, the `binder:` thread for ContentProvider ANRs, or the custom-`Handler` or `goAsync()` worker thread for broadcast receivers) has a concrete app-side blocking dependency or contract violation, regardless of background system load:
   - Direct I/O or heavy computation on the unresponsive thread, a synchronous wait on in-process or cross-process work (such as `Future.get()`, a latch, synchronous SDK initialization, an avoidable synchronous Binder call, a lock, monitor, or futex whose holder is **actively executing** app work on the CPU, or a deadlock where the holder waits on a resource the unresponsive thread owns), or a View threading violation that leaked a sync barrier (Section 3). This is `APP_DEFECT` even when the waited-on work is slow because of app-driven CPU, GC, or memory pressure; the primary fix is removing the blocking dependency and the overload goes in `Contributing Factor: APP (<thread or workload>)`. *(Distinguish `Blocked`
     on `<0x...>` from normal `Native` idle polling in
     `MessageQueue.nativePollOnce`.)*
   - **Guard** : a lock or GC wait whose target thread (the lock holder or GC daemon, when the app's own heap is not exhausted) is itself starved by external load (waiting on the run queue or in kernel I/O `state=D`) is not app-side evidence **only if the device is actually saturated** ; fall through to the following verdicts. If total CPU has headroom and the holder still can't get scheduled because the app runs it at a much lower priority than the waiting unresponsive thread, that is a priority inversion the app created: stay with `APP_DEFECT`.
2. **`APP_RESOURCE_OVERLOAD`** (system resource contention driven by the target app). Applies when device CPU, memory, or I/O is saturated (or thrashing on major page faults) AND the target app is a dominant resource driver (for example, a top CPU consumer alongside heavy major page faults, GC thrashing, or excessive thread creation in the hundreds). If the target app has a low share of total CPU while `kswapd0` or other processes dominate---even if cold-start code paging produces several hundred major faults or standard framework/SDK thread pools---fall through to `EXTERNAL_BOTTLENECK`. Other processes being loaded when the target app is a dominant driver does not downgrade this verdict; note them in `Contributing Factor: EXTERNAL (<process or metric>)`.
3. **`EXTERNAL_BOTTLENECK`** (`External Starvation`; target app is a passive victim). Applies only when neither verdict 1 nor verdict 2 holds: other processes or the kernel saturate CPU, memory, or I/O while the target app consumes negligible or low CPU and has no blocking app-side dependency (including cold-start class, library, or provider initialization stalled in disk wait or starved under system I/O and memory pressure, or app threads suspended in kernel cgroup freezer channels).
   - **Strict no-fix rule** : when Verdict is `EXTERNAL_BOTTLENECK`, **never
     propose app code fixes or defensive workarounds** . Fill both Section 4 fields with `N/A -- No application code change required (External system
     bottleneck)`.

*** ** * ** ***

## 3. Root cause and special forensic patterns

- **`Sync Barrier Leak` vs. `Indeterminate` vs. `Async Lifecycle Timeout`** (when `tid=1` is in `nativePollOnce`, `dispatchVsync`, or rendering VSYNC frames):
  - *Exclusions first*:
  - All threads suspended in kernel cgroup freezer channels -\> **`EXTERNAL_BOTTLENECK`** (`External Starvation`).
  - `Debug Store` shows a completed slow `LooperMsg` covering the ANR window, or dump capture was significantly delayed -\> **`Indeterminate (Delayed
    Snapshot)`** (with the Verdict from Section 2 evidence, or `APP_DEFECT` when no external or resource-overload evidence is present).
  - Uncompleted async component contract (`BroadcastReceiver.goAsync()` without `PendingResult.finish()`, `JobService` timeout, or `SHORT_SERVICE` exceeding its deadline without `Service.stopSelf()`) -\> **`Async Lifecycle Timeout`** . Only claim this when the trace shows it (for example, `GoAsync` or job-stop records in `Debug Store`, or a `SHORT_SERVICE` timeout named in the `Subject:` line); **never infer an
    async contract leak from an empty `Debug Store`**.
  - *Mechanism* : `ViewRootImpl.requestLayout()` calls `checkThread()`, but invalidation paths (`invalidate()` -\> `onDescendantInvalidated()` -\> `scheduleTraversals()`) don't, allowing a background thread to enter `scheduleTraversals()` concurrently with the main thread. Both call `mHandler.getLooper().getQueue().postSyncBarrier()` and overwrite the unsynchronized `mTraversalBarrier` token; `doTraversal()` removes only the latest token, leaking an orphaned sync barrier (`Message.target == null`) in `MessageQueue`. Synchronous messages starve behind the barrier while asynchronous VSYNC frames continue to run. Android 17 fixed this platform race; Android 16 and older remain vulnerable, so check the trace's Android version when weighing this pattern.
  - *ANR subject signatures* : background component timeouts (`Broadcast of
    Intent`, `executing service`) and `Input dispatching timed out (Application
    does not have a focused window)`, because the window-focus request is also a synchronous main-thread message that starves behind the leaked barrier. A no-focused-window subject alone is not evidence of a sync barrier (for example, if companion code or window state explicitly sets `FLAG_NOT_FOCUSABLE`); apply the criteria that follow.
  - **`View Threading Violation (Sync Barrier Leak [Confirmed])`** : background thread caught mutating UI views/`ViewRootImpl` in the dump, OR `tid=1` is actively rendering a VSYNC frame (`doFrame -> doTraversal`) while a synchronous message (`SchRcv` in `Debug Store`) starves alongside a spinning background worker.
  - **`View Threading Violation (Sync Barrier Leak [probable])`** : when the offending background thread has already exited, **don't** diagnose by elimination alone. Require **corroborating VSYNC rendering evidence** (such as `tid=1` caught in `dispatchVsync`, or elevated context switches and CPU ticks on `main` and `RenderThread` showing asynchronous rendering continued while the synchronous message starved), immediate capture, `tid=1` in `nativePollOnce` (idle or dispatching VSYNC), an empty or absent `Debug
    Store`, and no lock, IPC, or `state=D` I/O wait on `tid=1`.
  - *Remediation and detection* : confine all View mutations to the main thread at the **root scope** (launching on `Dispatchers.Main` or `lifecycleScope` and wrapping only slow I/O in `withContext(Dispatchers.IO)`). When the offending call site isn't on the stack, audit background callbacks and pinpoint it using Android 17's compatibility check (`adb shell am compat
    enable ENFORCE_THREAD_CHECKS_ON_VIEW_ROOT_IMPL_APIS <package>`, debuggable builds only), Android 17's `View#registerCalledFromWrongThreadListener` (requires `compileSdk 37`; guard calls with `Build.VERSION.SDK_INT >= 37`) for production telemetry, the Robolectric unit-test flag `-Drobolectric.enforceViewMethodsCalledOnMainThread=true`, or crash logs for `IllegalStateException` at `MessageQueue.removeSyncBarrier`.
- **Blocked or missing unresponsive thread** :
  - If the unresponsive thread is `Blocked` on a lock, identify the holder thread and diagnose what it is doing (app work, GC, I/O, waiting on a lock the unresponsive thread owns, or a lower-priority thread being starved) rather than the waiting thread's own frames; the remediation follows from the holder's workload.
  - If `tid=1` is absent from `DALVIK THREADS`, locate the main thread among the `(not attached)` entries in `DALVIK THREADS` (`sysTid == PID`) before concluding anything; its frames (such as VM teardown waiting on other threads) reveal the actual stall.
- **Stackless traces (stack-dump timeout or missing thread stacks)** :
  - Distinguish using kernel `Waiting Channels` (`sysTid=<tid> <wchan>` lines) and `/proc` stats:
  - **External starvation (`EXTERNAL_BOTTLENECK`)** : severe system I/O or memory pressure with the main thread (`sysTid == PID`) in kernel disk or file system wait and negligible app CPU.
  - **Internal futex contention (`APP_DEFECT` / `Lock Contention`)** : the main thread and a convoy of app worker threads parked in `futex_*` wait channels while the app actively consumes CPU.
  - **App-driven overload (`APP_RESOURCE_OVERLOAD`)**: the app dominates CPU or major page faults without an internal futex convoy.
  - **ART `Signal Catcher` vs. custom `SIGQUIT` interception** : ART's built-in `Signal Catcher` thread normally waits in `sigtimedwait` / `do_sigtimedwait`. **Never** flag it alone; only flag custom `SIGQUIT` interception when an additional app thread also appears in a signal-wait channel.
- **Secondary or compounding threads (`Secondary / Compounding Threads`)** :
  - Scan worker threads and report concurrent aggravators (or `None`): kernel disk sync (`state=D` in `fsync`/`fdatasync`), third-party JNI or C/C++ hooks in ART/GC/signal paths, custom signal-wait threads, unbounded thread pools, or thread priority abuse.
