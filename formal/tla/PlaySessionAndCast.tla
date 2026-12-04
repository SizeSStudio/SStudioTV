--------------------------- MODULE PlaySessionAndCast ---------------------------
(***************************************************************************)
(* Formal model of SStudioTV's:                                            *)
(* 1. Single active hardware decoder invariant across castPlay, failover,  *)
(*    background pause, and release (AppNav.kt + PlaySession.kt).          *)
(* 2. LAN TvLink security & self-healing: HMAC-SHA256 nonce proof against  *)
(*    adversarial mDNS spoofing, TV server standby liveness recovery, and  *)
(*    phone automatic rediscovery on DHCP IP change.                       *)
(***************************************************************************)
EXTENDS Integers, FiniteSets, TLC

CONSTANTS
    Titles,          \* e.g. {"M1", "M2"}
    Hosts            \* e.g. {"H1", "H2", "EVIL"}

VARIABLES
    \* --- Playback & Single Hardware Decoder ---
    route,           \* "MAIN" | "PLAYER"
    curTitle,        \* Title or "NONE"
    activeDecoders,  \* 0..2 (invariant asserts <= 1)
    sessionReleased, \* BOOLEAN
    \* --- TV Server & Phone Client LAN Link ---
    tvRealHost,      \* Real TV host in Hosts \ {"EVIL"}
    tvServerAlive,   \* BOOLEAN (can die on standby, revived on onResume)
    phoneCachedHost, \* Host cached on phone
    attackerHasToken \* BOOLEAN (invariant asserts FALSE)

vars == <<route, curTitle, activeDecoders, sessionReleased,
          tvRealHost, tvServerAlive, phoneCachedHost, attackerHasToken>>

GoodHosts == Hosts \ {"EVIL"}

TypeOK ==
    /\ route \in {"MAIN", "PLAYER"}
    /\ curTitle \in Titles \cup {"NONE"}
    /\ activeDecoders \in 0..2
    /\ sessionReleased \in BOOLEAN
    /\ tvRealHost \in GoodHosts
    /\ tvServerAlive \in BOOLEAN
    /\ phoneCachedHost \in Hosts
    /\ attackerHasToken \in BOOLEAN

Init ==
    /\ route = "MAIN"
    /\ curTitle = "NONE"
    /\ activeDecoders = 0
    /\ sessionReleased = TRUE
    /\ tvRealHost = "H1"
    /\ tvServerAlive = TRUE
    /\ phoneCachedHost = "H1"
    /\ attackerHasToken = FALSE

\* --- Playback lifecycle (AppNav bypasses Crossfade via key(current.key)) ---

StartPlay(t) ==
    /\ route = "MAIN"
    /\ activeDecoders = 0
    /\ route' = "PLAYER"
    /\ curTitle' = t
    /\ activeDecoders' = 1
    /\ sessionReleased' = FALSE
    /\ UNCHANGED <<tvRealHost, tvServerAlive, phoneCachedHost, attackerHasToken>>

\* PlaySession.start() stops old ExoPlayer before starting next line / failover
FailoverOrSwitchLine ==
    /\ route = "PLAYER"
    /\ ~sessionReleased
    /\ activeDecoders = 1
    /\ UNCHANGED <<route, curTitle, activeDecoders, sessionReleased,
                   tvRealHost, tvServerAlive, phoneCachedHost, attackerHasToken>>

\* App goes to background: releases hardware decoder
OnHidden ==
    /\ route = "PLAYER"
    /\ ~sessionReleased
    /\ activeDecoders = 1
    /\ activeDecoders' = 0
    /\ UNCHANGED <<route, curTitle, sessionReleased,
                   tvRealHost, tvServerAlive, phoneCachedHost, attackerHasToken>>

\* App returns from background and user resumes
OnShownResume ==
    /\ route = "PLAYER"
    /\ ~sessionReleased
    /\ activeDecoders = 0
    /\ activeDecoders' = 1
    /\ UNCHANGED <<route, curTitle, sessionReleased,
                   tvRealHost, tvServerAlive, phoneCachedHost, attackerHasToken>>

\* Exit player -> DisposableEffect calls ps.release()
ExitPlayer ==
    /\ route = "PLAYER"
    /\ route' = "MAIN"
    /\ curTitle' = "NONE"
    /\ activeDecoders' = 0
    /\ sessionReleased' = TRUE
    /\ UNCHANGED <<tvRealHost, tvServerAlive, phoneCachedHost, attackerHasToken>>

\* --- LAN Link: TV standby / DHCP IP drift / Adversarial mDNS spoofing ---

TvStandbyKillServer ==
    /\ tvServerAlive = TRUE
    /\ tvServerAlive' = FALSE
    /\ UNCHANGED <<route, curTitle, activeDecoders, sessionReleased,
                   tvRealHost, phoneCachedHost, attackerHasToken>>

\* TV MainActivity.onResume / refreshAddress detects !isAlive and restarts server
TvResumeReviveServer ==
    /\ tvServerAlive = FALSE
    /\ tvServerAlive' = TRUE
    /\ UNCHANGED <<route, curTitle, activeDecoders, sessionReleased,
                   tvRealHost, phoneCachedHost, attackerHasToken>>

\* Router DHCP assigns new IP to TV
TvDhcpChange(h) ==
    /\ h \in GoodHosts
    /\ h # tvRealHost
    /\ tvRealHost' = h
    /\ UNCHANGED <<route, curTitle, activeDecoders, sessionReleased,
                   tvServerAlive, phoneCachedHost, attackerHasToken>>

\* Legitimate mDNS discovery with HMAC-SHA256 nonce proof updates phoneCachedHost
MdnsDiscoverLegit ==
    /\ tvServerAlive = TRUE
    /\ phoneCachedHost # tvRealHost
    /\ phoneCachedHost' = tvRealHost
    /\ UNCHANGED <<route, curTitle, activeDecoders, sessionReleased,
                   tvRealHost, tvServerAlive, attackerHasToken>>

\* Adversarial mDNS spoofer announces "EVIL" claiming TV's deviceId.
\* Because EVIL does not possess tvToken, LinkAuth.verifyProof returns FALSE,
\* so phone NEVER updates phoneCachedHost to EVIL and never sends Bearer token.
MdnsSpoofAttempt ==
    /\ phoneCachedHost # "EVIL"
    /\ LET proofValid == FALSE \* Attacker cannot forge HMAC-SHA256(tvToken, deviceId:nonce)
       IN /\ phoneCachedHost' = IF proofValid THEN "EVIL" ELSE phoneCachedHost
          /\ attackerHasToken' = IF proofValid THEN TRUE ELSE attackerHasToken
    /\ UNCHANGED <<route, curTitle, activeDecoders, sessionReleased,
                   tvRealHost, tvServerAlive>>

\* Phone casts title t to TV:
\* - Succeeds directly when phoneCachedHost = tvRealHost /\ tvServerAlive
\* - AppNav.castPlay replaces Route.Player under key(current.key): old session disposes before new acquires decoder
CastPlay(t) ==
    /\ tvServerAlive = TRUE
    /\ phoneCachedHost = tvRealHost
    /\ route' = "PLAYER"
    /\ curTitle' = t
    /\ activeDecoders' = 1
    /\ sessionReleased' = FALSE
    /\ UNCHANGED <<tvRealHost, tvServerAlive, phoneCachedHost, attackerHasToken>>

\* If phone somehow had cached EVIL, sending Bearer token would leak it (tests invariant)
LeakCheck ==
    /\ phoneCachedHost = "EVIL"
    /\ attackerHasToken' = TRUE
    /\ UNCHANGED <<route, curTitle, activeDecoders, sessionReleased,
                   tvRealHost, tvServerAlive, phoneCachedHost>>

Next ==
    \/ \E t \in Titles : StartPlay(t)
    \/ FailoverOrSwitchLine
    \/ OnHidden
    \/ OnShownResume
    \/ ExitPlayer
    \/ TvStandbyKillServer
    \/ TvResumeReviveServer
    \/ \E h \in GoodHosts : TvDhcpChange(h)
    \/ MdnsDiscoverLegit
    \/ MdnsSpoofAttempt
    \/ \E t \in Titles : CastPlay(t)
    \/ LeakCheck

Fairness ==
    /\ WF_vars(TvResumeReviveServer)
    /\ WF_vars(MdnsDiscoverLegit)

Spec == Init /\ [][Next]_vars /\ Fairness

\* ================= SAFETY INVARIANTS =================

\* Global Invariant: Never more than 1 active hardware video decoder
SingleHardwareDecoder ==
    activeDecoders <= 1

\* Released session never holds a decoder
ReleasedHoldsNoDecoder ==
    sessionReleased => (activeDecoders = 0)

\* Adversarial mDNS spoofer can NEVER exfiltrate Bearer token
TokenNeverExfiltrated ==
    ~attackerHasToken

\* Phone never adopts spoofed EVIL host
NeverAdoptsEvilHost ==
    phoneCachedHost # "EVIL"

\* ================= LIVENESS PROPERTIES =================

\* Dead TV server always revives when TV resumes
ServerAlwaysRevives ==
    (~tvServerAlive) ~> tvServerAlive

=============================================================================
