# Human Mode Elo presets

These presets are training-strength simulations, not certified tournament Elo
calibration. Actual playing strength depends on Stockfish 19 Lite, device speed,
search budget, game position, and how many MultiPV candidates finish in time.

| Preset | MultiPV | Candidate loss window | Selection behavior |
|---|---:|---:|---|
| 100 | 16 | 900 cp | Weighted across ranks 1–16; rank 1 has only 3% weight. Frequent inaccuracies and large mistakes are possible. |
| 1000 | 8 | 250 cp | Strong preference for rank 1 (75%), with occasional lower-ranked choices. |
| 2000 | 2 | 25 cp | 90% rank 1 and 10% rank 2, only when within 25 cp. No intentional large blunders. |
| 3000 | 1 | 0 cp | Uses the top engine line only. |
| Stockfish | 1 | N/A | Bypasses human selection and uses native Stockfish `bestmove`. |

The selector validates candidates against legal moves in the current FEN. It
uses MultiPV rank as the primary ordering and the score-loss window as a safety
filter. The random choice is not seeded from the FEN, so replaying the same
position does not force the same human-style mistake every time.

Elo 100 and 1000 can only choose inferior moves that Stockfish actually returned
within the selected search time. If the search returns fewer candidates, the
selector does not fabricate or invent moves. Elo 2000 and 3000 avoid deliberate
blunders, but finite search and Stockfish's evaluation still mean that neither
is a mathematical guarantee of perfect chess. Stockfish mode remains separate
and uses the engine's native best move.
