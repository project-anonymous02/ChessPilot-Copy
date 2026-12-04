# Review Game

## Recording boundary

A recording session starts when Auto Move is enabled and the board monitor supplies a complete six-field FEN. It remains active if Auto Move is toggled off, so opponent replies and manually played moves are also included after the session starts.

The recorder does not store engine recommendations. For every newly observed stable board state, it reconstructs the previous board with Chesslib, enumerates legal moves, and accepts a ply only when exactly one legal move produces the observed resulting FEN. This provides SAN, UCI, side-to-move, and the resulting FEN from confirmed board state. Repeated FEN events are idempotent. A non-adjacent or inconsistent transition is not fabricated; the prior session is preserved as interrupted and a new recoverable session begins at the observed position.

## Persistence

`GameRecordingStore` stores active and completed sessions in app-private JSON using Android `AtomicFile`. Every accepted move is persisted immediately. Process death therefore leaves an in-progress session available instead of discarding it. The initial FEN is the first complete position observed after recording begins; if Auto Move is enabled mid-game, earlier plies are not retroactively reconstructed.

## Completion

Terminal positions are finalized only after repeated stable observations. Chesslib identifies checkmate, stalemate, no-legal-move states, and FEN-detectable draws (including insufficient material and the fifty-move counter). Threefold repetition cannot be inferred from a standalone FEN because it requires prior position history. Resignation and timeout results are not inferred from a transient UI element; those outcomes remain in progress unless the board state itself confirms a terminal position.

## Review and analysis

The native Review Game activity provides a saved-game list, deletion confirmation, position replay, autoplay speed, move history, FEN display, and PGN text export. Non-standard initial positions are exported with the PGN `SetUp` and `FEN` tags, and move numbering respects the initial side to move and fullmove counter. Position and move analysis use the existing Stockfish 19 Lite adapter with MultiPV candidates; no second engine is added.

## Chess.com concept references

The interaction model is informed by Chess.com's public descriptions of move-by-move review, analysis navigation, and PGN export. ChessPilot uses its own layout and implementation:
- https://support.chess.com/en/articles/8584089-how-does-game-review-work
- https://support.chess.com/en/articles/8583757-how-do-i-use-game-analysis
- https://support.chess.com/en/articles/8705305-how-do-i-get-a-pgn-of-my-game
- https://support.chess.com/en/articles/8583825-how-do-i-use-the-analysis-board

## Optional analysis metadata (schema v2)

The recording store now writes schema version 2 and accepts version-1 records
without migration loss. Records carry a source discriminator (`LIVE_BOARD` or
`LOCAL_SIMULATION`); legacy records default to `LIVE_BOARD`, and the live board
monitor never claims a local simulation session. Each move may carry optional analysis metadata: phase,
complexity, engine score, mate distance, search depth, budget allocation and
consumption, analysis profile, event IDs, and move-quality label. Review
analysis writes metadata only after a completed Stockfish result; fields that
cannot be established are left absent. Existing records remain valid.
