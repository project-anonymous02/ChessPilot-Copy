# Human Mode Elo profiles and per-game quality targets

These profiles are behavioral training simulations, not certified tournament Elo
ratings. Actual strength depends on Stockfish 19 Lite, search budget, device
performance, position complexity, and the candidates returned by MultiPV.

## Search profiles

| Profile | MultiPV | Maximum candidate loss (base) | Intended behavior |
|---|---:|---:|---|
| Elo 100 | 16 | 1,200 cp | Broad candidate pool and substantial inconsistency. Brilliant is disabled. |
| Elo 1000 | 12 | 220 cp | Mostly strong moves, with occasional weaker candidates. |
| Elo 2000 | 10 | 120 cp | Strong candidate preference and rare serious errors. |
| Elo 3000 | 10 | 70 cp | Near-engine candidate selection; no claim of certified 3000 Elo. |
| Stockfish | 1 | N/A | Bypasses HumanMoveSelector and preserves native bestmove behavior. |

The selector validates candidates against legal moves in the current FEN. It
normalizes candidate scores to the side to move, applies a position-dependent
loss window, and then uses profile rank weights. The per-game target tracker
adjusts weights when a predicted category is below or above its configured
range. Targets are statistical guidance, not hard quotas: unavailable or
unsafe categories are never fabricated to satisfy a count.

## Per-game quality target ranges

These are the current tracker ranges. They describe the intended counts for
moves made by the controlled side, not guaranteed outcomes in every game.

| Quality | Elo 100 | Elo 1000 | Elo 2000 | Elo 3000 |
|---|---:|---:|---:|---:|
| Brilliant | Disabled | 0–1 | 2–3 | 0–3 |
| Best | 1–2 | 2–3 | 5–20 | 20–100 |
| Excellent | 2–3 | 2–4 | 3–5 | 5–30 |
| Good | 2–3 | 2–5 | 5–8 | 5–30 |
| Inaccuracy | 1–3 | 2–5 | 1–3 | 0–3 |
| Mistake | 1–3 | 2–5 | 2–4 | 0–2 |
| Blunder | 0–3 | 2–3 | 0–1 | 0–1 |

Candidate quality is estimated from the candidate's score loss relative to the
best candidate. After a move is confirmed, the tracker records its evaluated
quality once using a position-and-UCI key. Opponent moves are excluded when a
specific side is selected. An unclassified move is not counted.

Brilliant is never synthesized from a rank, score gap, or material sacrifice
alone. The existing tactical/material validator must confirm it. Elo 100
explicitly suppresses Brilliant classification. Other profiles can only
receive Brilliant when the validator succeeds.

## Score classification and limitations

Live Auto Move and Review Game share `MoveScoreNormalizer` and
`MoveQualityAnalyzer` for mover-perspective score normalization and centipawn
loss thresholds. White, Black, and side-to-move score conventions are handled
explicitly. Mate scores remain typed; they are not converted into fake
centipawns. A lost forced mate can be classified as a blunder when the mover
was not already in a forced-mate-lost state; ambiguous mate transitions remain
unclassified.

The current session tracker is in-memory and resets when a new coordinator/game
session is created. It does not yet restore quality counts after process death
or resume an archived live game. The ranges are not statistical calibration
claims, and the candidate estimates are not a substitute for post-move review.

Stockfish mode remains separate: it does not use target weighting, randomized
candidate substitution, or Human Mode quality quotas.

## Automatic opening policy

When no manual opening is locked, Human Mode can use a catalog-backed automatic
repertoire. The policy is resolved from stable catalog root IDs and then expanded
to their actual family paths. It never relies on opening display names.

| Profile | White repertoire | Black repertoire | Maximum book ply |
|---|---|---|---:|
| Elo 100 | King's Pawn starter | King's Pawn response | 1 |
| Elo 1000 | King's Pawn, Réti | Caro-Kann, Sicilian | 8 |
| Elo 2000 | King's Pawn, Réti, English | Caro-Kann, Sicilian, French | 16 |
| Elo 3000 | King's Pawn, Réti, English | Caro-Kann, Sicilian, French | 24 |
| Stockfish | None automatically | None automatically | 0 |

All proposed book moves are looked up by exact current position and validated
against legal moves. Transpositions are enabled from Elo 1000 upward. When the
book is complete or no policy line matches, normal Human Mode selection resumes.
A manual locked opening has precedence; `No Opening` opts out of automatic
opening policy for the current game. The Opening Picker ON/OFF switch controls
whether the user is asked to choose among compatible catalog lines.
