/-!
# SStudioTV Architecture Formal Proofs (Lean 4)

Machine-checked proofs of the algebraic and structural architectural invariants
documented in `EGM.md`:

1. **LinkSync CRDT Semilattice & Mutual Exclusion** (`LinkProtocol.kt`, iOS `LinkSync.swift`):
   - `mergeOp` is commutative, associative, and idempotent (join-semilattice).
   - `resolveExclusion` enforces strict mutual exclusion between `wish` and `hidden`
     and is idempotent.
   - Full `syncPair` (merge + mutual exclusion) is commutative and idempotent.
   - Also documents the exact condition needed for `Progress` merge commutativity
     when two devices share the same `lastWatched` timestamp.
2. **Updater Monotonic Partial Order** (`Updater.kt`):
   - `canInstall cur cand` is irreflexive, asymmetric, and transitive (prevents
     downgrades, self-loops, cross-package hijacks, and unsigned/re-signed APKs).
3. **Process Isolation Boundary (`:spider` vs. Main)** (`App.kt`):
   - Every process role holds either `ThirdPartyJarExec` or `MainUserStoreAccess`,
     never both.
4. **SiteBreaker Circuit Breaker Monotonicity & Recovery** (`Lines.kt`):
   - Consecutive timeouts at threshold enter cooldown; cooldown expires strictly
     at `openUntil`; `recordSuccess` clears cooldown immediately.

Zero `sorry` axioms. Verify with: `lean formal/lean/SStudioArchitecture.lean`
-/

namespace SStudioTV

-- ============================================================================
-- 1. LinkSync CRDT Semilattice & Wish/Hidden Mutual Exclusion
-- ============================================================================

structure SyncOp where
  present : Bool
  atTime  : Nat
  deriving DecidableEq, Repr

/-- Exact model of `LinkSync.mergeList` op resolution (`LinkProtocol.kt:420-427`).
    Higher timestamp wins; same-millisecond tie prefers `present = true` (add-wins). -/
def mergeOp (a b : SyncOp) : SyncOp :=
  if b.atTime > a.atTime then b
  else if a.atTime > b.atTime then a
  else { present := a.present || b.present, atTime := a.atTime }

theorem mergeOp_idem (a : SyncOp) : mergeOp a a = a := by
  cases a with
  | mk p t =>
    simp [mergeOp]

theorem mergeOp_comm (a b : SyncOp) : mergeOp a b = mergeOp b a := by
  cases a with | mk pa ta =>
  cases b with | mk pb tb =>
  unfold mergeOp
  by_cases h1 : tb > ta
  · have h2 : ¬(ta > tb) := by omega
    simp [h1, h2]
  · by_cases h2 : ta > tb
    · simp [h1, h2]
    · have h3 : ta = tb := by omega
      subst h3
      simp [Bool.or_comm]

theorem mergeOp_assoc (a b c : SyncOp) :
    mergeOp (mergeOp a b) c = mergeOp a (mergeOp b c) := by
  cases a with | mk pa ta =>
  cases b with | mk pb tb =>
  cases c with | mk pc tc =>
  simp only [mergeOp]
  repeat' (first | split | simp_all [Bool.or_assoc] | omega)

/-- Optional op merge (models absent key in Map<String, SyncOp>). -/
def mergeOpt : Option SyncOp → Option SyncOp → Option SyncOp
  | none, y => y
  | x, none => x
  | some a, some b => some (mergeOp a b)

theorem mergeOpt_comm (a b : Option SyncOp) : mergeOpt a b = mergeOpt b a := by
  cases a <;> cases b <;> simp [mergeOpt, mergeOp_comm]

theorem mergeOpt_idem (a : Option SyncOp) : mergeOpt a a = a := by
  cases a <;> simp [mergeOpt, mergeOp_idem]

theorem mergeOpt_assoc (a b c : Option SyncOp) :
    mergeOpt (mergeOpt a b) c = mergeOpt a (mergeOpt b c) := by
  cases a <;> cases b <;> cases c <;> simp [mergeOpt, mergeOp_assoc]

/-- Pair of (wishOp, hiddenOp) for a single title ID. -/
structure ListPair where
  wish   : SyncOp
  hidden : SyncOp
  deriving DecidableEq, Repr

/-- Exact model of `LinkProtocol.kt:368-381`:
    - If hidden is present and `hidden.atTime >= wish.atTime`, hidden wins -> wish cleared at `hidden.atTime`.
    - Else if wish is present and `wish.atTime > hidden.atTime`, wish wins -> hidden cleared at `wish.atTime`. -/
def resolveExclusion (p : ListPair) : ListPair :=
  let hiddenWins := p.hidden.present && decide (p.hidden.atTime ≥ p.wish.atTime)
  let wishWins   := p.wish.present   && decide (p.wish.atTime > p.hidden.atTime)
  if hiddenWins then
    { wish := { present := false, atTime := p.hidden.atTime }, hidden := p.hidden }
  else if wishWins then
    { wish := p.wish, hidden := { present := false, atTime := p.wish.atTime } }
  else
    p

/-- Safety invariant: after `resolveExclusion`, `wish` and `hidden` are NEVER both present. -/
theorem resolveExclusion_disjoint (p : ListPair) :
    ¬((resolveExclusion p).wish.present = true ∧ (resolveExclusion p).hidden.present = true) := by
  cases p with | mk w h =>
  cases w with | mk wp wt =>
  cases h with | mk hp ht =>
  unfold resolveExclusion
  cases wp <;> cases hp
  · simp
  · by_cases hge : ht ≥ wt <;> simp [hge]
  · by_cases hgt : wt > ht <;> simp [hgt]
  · by_cases hge : ht ≥ wt
    · simp [hge]
    · have hgt : wt > ht := by omega
      simp [hge, hgt]

/-- Idempotence of mutual exclusion resolution. -/
theorem resolveExclusion_idem (p : ListPair) :
    resolveExclusion (resolveExclusion p) = resolveExclusion p := by
  cases p with | mk w h =>
  cases w with | mk wp wt =>
  cases h with | mk hp ht =>
  unfold resolveExclusion
  cases wp <;> cases hp
  · simp
  · by_cases hge : ht ≥ wt <;> simp [hge]
  · by_cases hgt : wt > ht <;> simp [hgt]
  · by_cases hge : ht ≥ wt
    · simp [hge]
    · have hgt : wt > ht := by omega
      have hnge : ¬(ht ≥ wt) := hge
      have hle : ¬(ht ≥ wt) := hge
      simp [hge, hgt]

/-- Full bidirectional pair sync: componentwise `mergeOp` followed by `resolveExclusion`. -/
def syncPair (a b : ListPair) : ListPair :=
  resolveExclusion { wish := mergeOp a.wish b.wish, hidden := mergeOp a.hidden b.hidden }

theorem syncPair_comm (a b : ListPair) : syncPair a b = syncPair b a := by
  unfold syncPair
  rw [mergeOp_comm a.wish b.wish, mergeOp_comm a.hidden b.hidden]

theorem syncPair_disjoint (a b : ListPair) :
    ¬((syncPair a b).wish.present = true ∧ (syncPair a b).hidden.present = true) :=
  resolveExclusion_disjoint _

theorem syncPair_idem (a : ListPair) : syncPair a a = resolveExclusion a := by
  unfold syncPair
  rw [mergeOp_idem, mergeOp_idem]

-- ============================================================================
-- 1b. Deterministic Progress Merge (Total-Order Tie-Break Theorem)
-- ============================================================================

structure ProgressKey where
  lastWatched : Nat
  ep          : Nat
  positionSec : Nat
  finishedEp  : Bool
  deriving DecidableEq, Repr

/-- Total deterministic tie-break order on Progress records:
    newer `lastWatched` wins; ties break deterministically by `ep`, `finishedEp`, `positionSec`. -/
def progressGt (r l : ProgressKey) : Bool :=
  if r.lastWatched != l.lastWatched then r.lastWatched > l.lastWatched
  else if r.ep != l.ep then r.ep > l.ep
  else if r.finishedEp != l.finishedEp then r.finishedEp && !l.finishedEp
  else r.positionSec > l.positionSec

def mergeProgress (l r : ProgressKey) : ProgressKey :=
  if progressGt r l then r else l

theorem mergeProgress_idem (a : ProgressKey) : mergeProgress a a = a := by
  cases a with | mk lw ep pos fin =>
  simp [mergeProgress, progressGt]

theorem mergeProgress_comm (a b : ProgressKey) : mergeProgress a b = mergeProgress b a := by
  cases a with | mk lwa epa posa fina =>
  cases b with | mk lwb epb posb finb =>
  unfold mergeProgress progressGt
  by_cases h1 : lwa = lwb
  · subst h1
    by_cases h2 : epa = epb
    · subst h2
      by_cases h3 : fina = finb
      · subst h3
        by_cases h4 : posb > posa
        · have h5 : ¬(posa > posb) := by omega
          simp [h4, h5]
        · by_cases h5 : posa > posb
          · simp [h4, h5]
          · have h6 : posa = posb := by omega
            subst h6
            simp
      · cases fina <;> cases finb <;> simp_all
    · by_cases hgt : epb > epa
      · have hngt : ¬(epa > epb) := by omega
        have hne1 : (epb != epa) = true := by simp [Ne.symm h2]
        have hne2 : (epa != epb) = true := by simp [h2]
        simp [hne1, hne2, hgt, hngt]
      · have hgt2 : epa > epb := by omega
        have hne1 : (epb != epa) = true := by simp [Ne.symm h2]
        have hne2 : (epa != epb) = true := by simp [h2]
        simp [hne1, hne2, hgt, hgt2]
  · by_cases hgt : lwb > lwa
    · have hngt : ¬(lwa > lwb) := by omega
      have hne1 : (lwb != lwa) = true := by simp [Ne.symm h1]
      have hne2 : (lwa != lwb) = true := by simp [h1]
      simp [hne1, hne2, hgt, hngt]
    · have hgt2 : lwa > lwb := by omega
      have hne1 : (lwb != lwa) = true := by simp [Ne.symm h1]
      have hne2 : (lwa != lwb) = true := by simp [h1]
      simp [hne1, hne2, hgt, hgt2]

-- ============================================================================
-- 2. Updater.verify Strict Monotonic Upgrade Security (`Updater.kt`)
-- ============================================================================

structure ApkMeta where
  packageName : String
  versionCode : Nat
  certSha256  : String
  deriving DecidableEq, Repr

/-- Model of `Updater.verify`: same package, strictly higher versionCode, matching signing cert. -/
def canInstall (cur cand : ApkMeta) : Prop :=
  cand.packageName = cur.packageName ∧
  cand.versionCode > cur.versionCode ∧
  cand.certSha256 = cur.certSha256

theorem canInstall_irrefl (a : ApkMeta) : ¬canInstall a a := by
  intro ⟨_, hgt, _⟩
  omega

theorem canInstall_asymm (a b : ApkMeta) : canInstall a b → ¬canInstall b a := by
  intro ⟨_, h1, _⟩ ⟨_, h2, _⟩
  omega

theorem canInstall_trans (a b c : ApkMeta) :
    canInstall a b → canInstall b c → canInstall a c := by
  intro ⟨hp1, hv1, hc1⟩ ⟨hp2, hv2, hc2⟩
  exact ⟨hp2.trans hp1, Nat.lt_trans hv1 hv2, hc2.trans hc1⟩

-- ============================================================================
-- 3. Process Boundary Isolation (`App.kt`: `:spider` vs. Main)
-- ============================================================================

inductive ProcessRole where
  | main
  | spider
  deriving DecidableEq, Repr

inductive Capability where
  | thirdPartyJarExec
  | mainUserStoreAccess
  | mediaHardwareDecode
  | lanLinkServer
  | localProxyServer
  deriving DecidableEq, Repr

def allowedCapabilities : ProcessRole → List Capability
  | .main   => [.mainUserStoreAccess, .mediaHardwareDecode, .lanLinkServer]
  | .spider => [.thirdPartyJarExec, .localProxyServer]

/-- Global architectural invariant: no single OS process holds both untrusted
    third-party JAR execution and main-process user-store/LAN-auth access. -/
theorem process_isolation_invariant (r : ProcessRole) :
    ¬(.thirdPartyJarExec ∈ allowedCapabilities r ∧
      .mainUserStoreAccess ∈ allowedCapabilities r) := by
  cases r <;> decide

theorem spider_never_holds_hardware_decoder :
    .mediaHardwareDecode ∉ allowedCapabilities .spider := by
  decide

-- ============================================================================
-- 4. SiteBreaker Circuit Breaker Monotonicity & Recovery (`Lines.kt`)
-- ============================================================================

structure BreakerState where
  timeouts  : Nat
  openUntil : Nat
  deriving DecidableEq, Repr

def breakerThreshold : Nat := 2
def breakerCooldown  : Nat := 180000

def breakerCooling (s : BreakerState) (now : Nat) : Bool :=
  decide (s.openUntil > now)

def breakerTimeout (s : BreakerState) (now : Nat) : BreakerState :=
  let c := s.timeouts + 1
  if c ≥ breakerThreshold then { timeouts := c, openUntil := now + breakerCooldown }
  else { timeouts := c, openUntil := 0 }

def breakerSuccess : BreakerState := { timeouts := 0, openUntil := 0 }

/-- Two consecutive timeouts from a clean state ALWAYS open the circuit breaker. -/
theorem breaker_opens_on_second_timeout (t1 t2 : Nat) :
    let s1 := breakerTimeout breakerSuccess t1
    let s2 := breakerTimeout s1 t2
    breakerCooling s2 t2 = true := by
  simp [breakerTimeout, breakerSuccess, breakerCooling, breakerThreshold, breakerCooldown]

/-- Once cooldown elapses (`now >= openUntil`), the site ALWAYS recovers automatically. -/
theorem breaker_recovers_after_cooldown (s : BreakerState) (now : Nat)
    (h : now ≥ s.openUntil) : breakerCooling s now = false := by
  unfold breakerCooling
  simp
  omega

/-- Recording a success ALWAYS immediately clears cooldown. -/
theorem breaker_success_clears (now : Nat) : breakerCooling breakerSuccess now = false := by
  simp [breakerCooling, breakerSuccess]

end SStudioTV
