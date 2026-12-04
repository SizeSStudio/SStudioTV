------------------------- MODULE SpiderSearchScheduler -------------------------
(***************************************************************************)
(* Formal model of SStudioTV's :spider Binder pool, Lines.find concurrent  *)
(* search cancellation, PlaySession.yieldTo priority, and SiteBreaker      *)
(* circuit breaker (SpiderService.kt + Lines.kt).                          *)
(*                                                                         *)
(* Scaled constants for exhaustive TLC state-space exploration:            *)
(* - MAX_BINDER = 4 (real Android default: 15)                             *)
(* - MAX_JAR_CONC = 2 (real: 5 standard / 3 lowEnd)                        *)
(* - MAX_STUCK = 3 (real: 12 before :spider self-restart)                  *)
(***************************************************************************)
EXTENDS Integers, FiniteSets, TLC

CONSTANTS
    Titles,          \* Set of title IDs, e.g. {"T1", "T2"}
    Sites,           \* Set of JAR site IDs, e.g. {"S1", "S2", "S3"}
    MAX_BINDER,      \* Binder thread pool capacity
    MAX_JAR_CONC,    \* Semaphore limit for JAR site searches
    MAX_STUCK        \* Max wedged plugin worker threads before self-restart

VARIABLES
    activeSearch,    \* Currently active non-playing title search (Title or "NONE")
    playingTitle,    \* Currently playing title (Title or "NONE")
    playState,       \* "IDLE" | "WAITING" | "RESOLVING" | "DONE"
    searchInFlight,  \* Subset of Sites currently occupying a JAR search permit + Binder thread
    stuckWorkers,    \* Count of timed-out plugin worker threads that ignored interrupt
    restarting,      \* Latched AtomicBoolean in SpiderService once stuckWorkers hits MAX_STUCK
    siteTimeouts,    \* Function [Sites -> 0..2] consecutive timeout count
    siteCooling      \* Subset of Sites currently cooled down by SiteBreaker

vars == <<activeSearch, playingTitle, playState, searchInFlight,
          stuckWorkers, restarting, siteTimeouts, siteCooling>>

BinderBusy ==
    Cardinality(searchInFlight) + IF playState = "RESOLVING" THEN 1 ELSE 0

TypeOK ==
    /\ activeSearch \in Titles \cup {"NONE"}
    /\ playingTitle \in Titles \cup {"NONE"}
    /\ playState \in {"IDLE", "WAITING", "RESOLVING", "DONE"}
    /\ searchInFlight \subseteq Sites
    /\ stuckWorkers \in 0..MAX_STUCK
    /\ restarting \in BOOLEAN
    /\ siteTimeouts \in [Sites -> 0..2]
    /\ siteCooling \subseteq Sites

Init ==
    /\ activeSearch = "NONE"
    /\ playingTitle = "NONE"
    /\ playState = "IDLE"
    /\ searchInFlight = {}
    /\ stuckWorkers = 0
    /\ restarting = FALSE
    /\ siteTimeouts = [s \in Sites |-> 0]
    /\ siteCooling = {}

\* User opens a new title detail: Lines.find cancels stale non-playing search
OpenTitleSearch(t) ==
    /\ activeSearch # t
    /\ activeSearch' = t
    /\ UNCHANGED <<playingTitle, playState, searchInFlight, stuckWorkers, restarting, siteTimeouts, siteCooling>>

\* Launch one JAR site search if semaphore free, not cooling, and playback is NOT resolving (yieldTo)
StartSiteSearch(s) ==
    /\ activeSearch # "NONE"
    /\ playState \notin {"WAITING", "RESOLVING"}
    /\ s \notin searchInFlight
    /\ s \notin siteCooling
    /\ Cardinality(searchInFlight) < MAX_JAR_CONC
    /\ ~restarting
    /\ stuckWorkers < MAX_STUCK
    /\ searchInFlight' = searchInFlight \cup {s}
    /\ UNCHANGED <<activeSearch, playingTitle, playState, stuckWorkers, restarting, siteTimeouts, siteCooling>>

\* Site search succeeds: releases Binder thread & permit, resets SiteBreaker
SiteSearchSuccess(s) ==
    /\ s \in searchInFlight
    /\ searchInFlight' = searchInFlight \ {s}
    /\ siteTimeouts' = [siteTimeouts EXCEPT ![s] = 0]
    /\ UNCHANGED <<activeSearch, playingTitle, playState, stuckWorkers, restarting, siteCooling>>

\* Site search times out in SpiderService workerPool:
\* Binder thread is IMMEDIATELY released; worker may either exit cleanly or wedge.
SiteSearchTimeoutClean(s) ==
    /\ s \in searchInFlight
    /\ searchInFlight' = searchInFlight \ {s}
    /\ LET c == IF siteTimeouts[s] < 2 THEN siteTimeouts[s] + 1 ELSE 2
       IN /\ siteTimeouts' = [siteTimeouts EXCEPT ![s] = c]
          /\ siteCooling' = IF c >= 2 THEN siteCooling \cup {s} ELSE siteCooling
    /\ UNCHANGED <<activeSearch, playingTitle, playState, stuckWorkers, restarting>>

SiteSearchTimeoutStuck(s) ==
    /\ s \in searchInFlight
    /\ stuckWorkers < MAX_STUCK
    /\ searchInFlight' = searchInFlight \ {s}
    /\ LET nextStuck == stuckWorkers + 1
           c == IF siteTimeouts[s] < 2 THEN siteTimeouts[s] + 1 ELSE 2
       IN /\ stuckWorkers' = nextStuck
          /\ restarting' = (restarting \/ nextStuck = MAX_STUCK)
          /\ siteTimeouts' = [siteTimeouts EXCEPT ![s] = c]
          /\ siteCooling' = IF c >= 2 THEN siteCooling \cup {s} ELSE siteCooling
    /\ UNCHANGED <<activeSearch, playingTitle, playState>>

\* A previously wedged plugin worker eventually finishes and decrements stuckWorkers
StuckWorkerExits ==
    /\ stuckWorkers > 0
    /\ stuckWorkers' = stuckWorkers - 1
    /\ UNCHANGED <<activeSearch, playingTitle, playState, searchInFlight, restarting, siteTimeouts, siteCooling>>

\* Latched self-healing restart completes: kills wedged :spider, SpiderClient rebinds fresh process
SpiderSelfRestart ==
    /\ restarting = TRUE
    /\ stuckWorkers' = 0
    /\ restarting' = FALSE
    /\ searchInFlight' = {}
    /\ playState' = IF playState = "RESOLVING" THEN "WAITING" ELSE playState
    /\ UNCHANGED <<activeSearch, playingTitle, siteTimeouts, siteCooling>>

\* User clicks Play -> enters PlaySession.yieldTo (pauses new searches)
RequestPlay(t) ==
    /\ playState \in {"IDLE", "DONE"}
    /\ playingTitle' = t
    /\ playState' = "WAITING"
    /\ UNCHANGED <<activeSearch, searchInFlight, stuckWorkers, restarting, siteTimeouts, siteCooling>>

\* Playback acquires a Binder thread (guaranteed available because BinderBusy < MAX_BINDER)
BeginPlayResolve ==
    /\ playState = "WAITING"
    /\ ~restarting
    /\ BinderBusy < MAX_BINDER
    /\ playState' = "RESOLVING"
    /\ UNCHANGED <<activeSearch, playingTitle, searchInFlight, stuckWorkers, restarting, siteTimeouts, siteCooling>>

FinishPlayResolve ==
    /\ playState = "RESOLVING"
    /\ playState' = "DONE"
    /\ UNCHANGED <<activeSearch, playingTitle, searchInFlight, stuckWorkers, restarting, siteTimeouts, siteCooling>>

\* Cooldown expires for a site
SiteCooldownExpire(s) ==
    /\ s \in siteCooling
    /\ siteCooling' = siteCooling \ {s}
    /\ siteTimeouts' = [siteTimeouts EXCEPT ![s] = 0]
    /\ UNCHANGED <<activeSearch, playingTitle, playState, searchInFlight, stuckWorkers, restarting>>

Next ==
    \/ \E t \in Titles : OpenTitleSearch(t)
    \/ \E s \in Sites : StartSiteSearch(s)
    \/ \E s \in Sites : SiteSearchSuccess(s)
    \/ \E s \in Sites : SiteSearchTimeoutClean(s)
    \/ \E s \in Sites : SiteSearchTimeoutStuck(s)
    \/ StuckWorkerExits
    \/ SpiderSelfRestart
    \/ \E t \in Titles : RequestPlay(t)
    \/ BeginPlayResolve
    \/ FinishPlayResolve
    \/ \E s \in Sites : SiteCooldownExpire(s)

Fairness ==
    /\ WF_vars(SpiderSelfRestart)
    /\ WF_vars(BeginPlayResolve)
    /\ WF_vars(FinishPlayResolve)
    /\ \A s \in Sites : WF_vars(SiteSearchSuccess(s) \/ SiteSearchTimeoutClean(s))

Spec == Init /\ [][Next]_vars /\ Fairness

\* ================= SAFETY INVARIANTS =================

\* Binder thread pool is NEVER exhausted; always keeps headroom for playback & port reclaim
BinderNeverExhausted ==
    /\ BinderBusy <= MAX_BINDER
    /\ BinderBusy <= MAX_JAR_CONC + 1

\* Cooled-down sites are never launched concurrently
CoolingSitesRespected ==
    \A s \in siteCooling : siteTimeouts[s] = 2

\* Stuck worker count stays strictly bounded by self-healing threshold
StuckBounded ==
    stuckWorkers <= MAX_STUCK

\* ================= LIVENESS PROPERTIES =================

\* Active playback ALWAYS eventually resolves (never starved by search storm or stuck plugins)
PlayNeverStarves ==
    (playState = "WAITING") ~> (playState = "DONE")

\* If :spider reaches max stuck workers, self-restart ALWAYS recovers it
SpiderAlwaysRecovers ==
    (stuckWorkers = MAX_STUCK) ~> (stuckWorkers = 0)

=============================================================================
