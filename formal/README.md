# SStudioTV Formal Verification & E2E Suite

Three complementary verification layers for SStudioTV:

1. **Lean 4 Architecture Proofs (`formal/lean/SStudioArchitecture.lean`)**
   Machine-checked algebraic and structural invariants (0 `sorry`):
   - `LinkSync` CRDT semilattice (`mergeOp` commutative, associative, idempotent), `wish`/`hidden` strict mutual exclusion + idempotence, and deterministic total-order `Progress` tie-break commutativity.
   - `Updater.verify` strict monotonic partial order (irreflexive, asymmetric, transitive).
   - `:spider` vs. main process capability isolation (`App.kt`).
   - `SiteBreaker` circuit-breaker threshold opening, cooldown expiration recovery, and success reset.

   Run:
   ```bash
   lean formal/lean/SStudioArchitecture.lean
   ```

2. **TLA+ / TLC Concurrency & Security Model Checking (`formal/tla/`)**
   Exhaustive state-space verification of asynchronous state machines:
   - `SpiderSearchScheduler.tla`: `:spider` Binder pool headroom, `Lines.find` stale search cancellation, `PlaySession.yieldTo` starvation freedom, `SiteBreaker` cooldown, and latched `:spider` self-healing restart.
   - `PlaySessionAndCast.tla`: single active hardware decoder invariant across rapid `castPlay`/failover/background transitions, HMAC-SHA256 `nonce` proof resisting adversarial mDNS spoofing, and TV server standby auto-revival.

   Run (requires `tla2tools.jar` and JDK 17+):
   ```bash
   java -cp tla2tools.jar tlc2.TLC -config formal/tla/SpiderSearchScheduler.cfg formal/tla/SpiderSearchScheduler.tla
   java -cp tla2tools.jar tlc2.TLC -config formal/tla/PlaySessionAndCast.cfg formal/tla/PlaySessionAndCast.tla
   ```

3. **Android TV E2E Verification (`scripts/e2e-tv.sh`)**
   Real emulator/device end-to-end check covering cold-start health & Dalvik heap budget, UIAutomator accessibility tree assertions across Home/Find/Search/Settings, and live HTTP LAN Link (`pair` → HMAC-SHA256 `info` proof → unauthorized 401 → `cast` → `control` → `sync` mutual exclusion).

   Run (with an Android TV emulator/device connected via `adb`):
   ```bash
   bash scripts/e2e-tv.sh app/build/outputs/apk/debug/app-debug.apk
   ```
