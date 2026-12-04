# Auto Move 3.0 — shared intelligence core and dual execution adapters

## Scope and safety boundary

Auto Move 3.0 is available through two execution adapters that use the same
intelligence implementation:

1. **ChessPilot app adapter** (`ChessComActivity`) for board-position analysis,
   the existing Auto Move control, and the existing Human Mode profiles.
2. **Local Lab adapter** (`TimedChessSolverActivity`) for offline positions and
   Stockfish-vs-profile simulation.

Each game owns an independent coordinator, phase history, search identity, and
budget state. The adapters share algorithms, not mutable game state. The
Chess.com adapter keeps its existing board monitor, turn validation, move
submission guard, and Human Mode profile definitions; Auto Move 3.0 now supplies
the phase-aware search allocation and analysis events to that flow. It does not
add concealment or detection-evasion behavior.

## Ownership and flow

`AutoMove3Coordinator` is the shared intelligence core. `ChessComActivity`
and `TimedChessSolver` each own their own lifecycle, Stockfish request sequence,
and coordinator instance. The coordinator coordinates:

- `GamePhaseIntelligence`: six position-derived product phases, confidence,
  evidence, and hysteresis.
- `PositionComplexityAnalyzer`: deterministic static position features plus
  optional engine-derived signals.
- `AdaptiveBudgetEngine`: phase range × complexity × existing profile multiplier,
  constrained by the global remaining computation budget and future reserve.
- `MateIntelligence`: structured cp/mate distinction, legal PV replay, and
  terminal board-state validation.
- `MoveQualityAnalyzer`: configurable cp-loss bands; mate-score comparisons are
  never converted into synthetic cp values. Brilliant Move is deliberately
  conservative: a non-top MultiPV candidate must be close to the top candidate,
  the position must be complex, and the resulting opponent-to-move analysis
  must validate a forced mate for the mover.
- `ThinkingEventManager`: event identity, priority, deduplication, and lifecycle.
- `HumanModeIntelligence`: benchmark aggregation across all six phases, with a
  fixed six-position smoke suite and an outcome-ingestion API. Its `calibrated`
  field remains false; one position per phase is not enough to establish real
  Elo calibration.
- `SearchResultManager`: generation/FEN guard against stale search callbacks.

## Six phase defaults

| Phase | Search budget range |
|---|---:|
| AWAL GAME | 2–9 s |
| MEDIUM GAME | 4–8 s |
| PERTENGAHAN GAME | 3 s–2 min |
| PERTENGAHAN-AKHIR GAME | 2 s–2 min |
| WELL GAME | 1–60 s |
| END GAME | 2 s–2 min |

`WELL GAME` is a ChessPilot-specific advanced late-game label. The initial
classifier uses material, queen count, developed minor pieces, pawn advancement,
move progression, and legal mobility. The score weights and thresholds are
heuristics, not a chess-theoretic oracle. Ambiguous transitions are held by
confidence thresholds; strong evidence is required to move backward in phase.

## Budget domains

Both adapters use the phase range, complexity category, existing profile
multiplier, remaining global computation budget, and future reserve. The local
adapter uses `SearchBudgetLedger`; the Chess.com adapter charges the existing
`AdaptiveSearchBudgetManager`. `StockfishEngine` now records elapsed time for
cancelled and failed searches. Cancelled work is charged on the next budget
update; a failed search returns its measured duration directly.

Search and event playback remain separate in both adapters. A special event
uses an independent monotonic, event-specific playback interval. Its duration
is capped by the remaining search budget at event start: depleted budgets skip
playback, and small remaining budgets shorten it. Playback itself is not debited
from Stockfish compute time. After playback, the next analysis is capped to 1.5
seconds, then the pre-event allocation is restored for the following search.
Pause/resume freezes the playback countdown. In the Chess.com adapter the board
monitor remains active during playback, so a changed position cancels the stale
event; the platform clock continues running during the pause.

## Complexity and events

Complexity combines legal mobility, optional tactical-threat count, evaluation
volatility, MultiPV score spread, king-safety risk, material imbalance, forced
variation, and search stability. The static analyzer cannot prove pins, forks,
or tactical combinations by itself; those signals must come from validated
engine or chess-rule analysis.

The event manager supports all ten specified event categories. Automatic
triggers are connected to current signals: forced mate (validated PV), critical
complexity, MultiPV/complexity tactical opportunities, constrained high-risk
defensive positions, validated Brilliant Move, large evaluation swings,
material simplification, transition into late/endgame, recovered local fallback
search (or a successful retry in the app adapter), and terminal states. These
are conservative heuristics, not a claim that every tactical motif is detected.
Mate-valued MultiPV entries are excluded from centipawn spread calculations.
The coordinator retains up to 256 phase transitions per game for audit.

## Review Game compatibility

Recorded moves accept optional analysis metadata. The JSON store writes version
2 and decodes version-1 records with null metadata defaults. Review Game stores
phase, complexity, engine score, mate distance, search depth, computation time,
and analysis profile after a completed move review. Standard PGN movetext
remains unchanged; ChessPilot metadata stays in its private JSON archive.

## Calibration and limitations

Existing Elo profile IDs, labels, MultiPV counts, candidate weights, and search
multipliers are reused unchanged. The benchmark aggregator reports per-phase
best-move rate, mean cp loss, tactical/positional rates, consistency, and
reproducibility. It does not claim that these values equal certified Elo.
Move-quality cp thresholds are configurable starting values and must be
benchmarked before being treated as universal thresholds.

## Local Lab integration

`TimedSolverActivity` exposes the five existing Human Mode profiles without
changing their identifiers or candidate-selection configuration. Every local
profile and the Chess.com adapter uses the shared phase/complexity allocator
and MultiPV analysis. The local adapter uses the existing `HumanMoveSelector`
for non-Stockfish profiles, validates the chosen UCI move against the legal move
list, and applies it to the local Chesslib board. The Chess.com adapter continues
to validate board metadata, selected side, current FEN, and move legality before
submitting a move through its existing guarded execution path. Event intelligence
is visible in both adapters. Both adapters use event-specific playback durations
that are capped by remaining search budget, followed by the short search and
allocation restoration sequence.

## Local simulation recording

`LocalSimulationRecorder` writes each confirmed local board transition to the
same Review Game archive, using `RecordedMoveResolver` to prove exactly one
legal ply and derive SAN/UCI. It tags records with `source=LOCAL_SIMULATION`;
the existing board monitor only claims `source=LIVE_BOARD`, so the two
recording pipelines cannot consume one another's active session. Each move is
atomically upserted with its FEN and available analysis metadata. Checkmate,
stalemate, and draw states are finalized; manual stop or budget exhaustion
marks the session interrupted without deleting its moves. A later local start
marks abandoned local `RECORDING` sessions as interrupted. Legacy records
without a source field decode as `LIVE_BOARD`.

## Archive corruption handling

`GameRecordingStore.load()` returns an empty list only when the archive file is
absent. Malformed JSON, invalid entries, and I/O failures are surfaced as read
errors. `upsert`, `delete`, and metadata updates must not replace an unreadable
archive with an empty list. The app's live recorder enters read-only mode when
startup loading fails, and Review Game shows a recovery warning instead of
claiming that no games exist.
