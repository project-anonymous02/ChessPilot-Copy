# Adaptive Auto Move Search Budget

## Meaning of the budget

The selected value is the total accumulated Stockfish search time for the
current Auto Move session. It is not an artificial delay timer. Only the
engine's measured interval from the UCI `go` command until `bestmove` is charged;
WebView startup, UI scheduling, and the opponent's thinking time are excluded.

A zero-minute budget selects Fast mode: Stockfish receives a short 90 ms search
window and the move is dispatched immediately after analysis. When a positive
budget is exhausted, later positions also fall back to Fast mode rather than
waiting or becoming stuck.

## Adaptive allocation

Before each position, the allocator divides the remaining search budget across
an estimated remaining engine-ply horizon (35 plies when one side is selected,
70 when both sides are selected). It weights that share using a lightweight FEN phase and legal-mobility heuristic:

- Low-material endgames receive a smaller allocation.
- A full opening position is treated as an opening, not automatically as a
  tactical position just because it contains queens and many pieces.
- Queen middlegames receive a larger allocation.
- Very low or unusually high legal-move counts modestly adjust the allocation.
- Other middlegames and open positions receive intermediate allocations.
- A bounded random factor (0.88–1.13) avoids identical search durations.
- Human Mode Elo presets scale the allocation modestly; higher target Elo can
  use more of the available search time. These multipliers are defined on the
  profile itself so the selector and search budget cannot silently drift apart.

Each search is capped at 12 seconds and never receives more than the remaining
session budget. Stockfish uses UCI `go movetime`, so its iterative-deepening
search can reach a deeper result when the allocated window is longer. The
engine's existing UCI parser recognizes both centipawn and mate scores.

## Limits

The FEN heuristic is a material/phase and legal-mobility heuristic, not a
full tactical evaluator. A queen-heavy opening is not necessarily tactically
difficult, and a quiet-looking position may contain a forced tactic. Therefore
its complexity labels are estimates, not proof of difficulty. It does not predict a forced mate
or guarantee finding checkmate within the selected budget. A forced-mate search
may require much more time than the budget allows. The random factor changes
search duration, not move legality or chess rules.

Only successful completed engine-turn searches are charged using Stockfish's
own measured `go`-to-`bestmove` interval. When Auto Move is waiting for the
opponent, ChessPilot performs only a 120 ms preview search; that preview is not
charged to the selected budget and no human profile move is selected for it.
Search requests cancelled by a newer board position do not count as completed
searches. The budget manager resets when
Auto Move is enabled, the board page reloads, the side selection changes, or
the budget preset changes.
