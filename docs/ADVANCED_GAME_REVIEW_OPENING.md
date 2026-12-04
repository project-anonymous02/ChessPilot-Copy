# Advanced Game Review & Adaptive Opening — implementation notes

## Opening catalog

- The bundled catalog contains 3,865 Lichess ECO/name/PGN-derived lines, converted to UCI and four-field position keys at build-preparation time.
- The source opening dataset is CC0 1.0; see `THIRD_PARTY_NOTICES.md`.
- Position matching includes piece placement, side to move, castling rights, and en-passant field. It is independent of SAN spelling and therefore recognizes a matching transposed position.
- The selected repertoire constrains only positions that still match a catalog path. A deviation returns an empty repertoire candidate set so normal engine selection resumes.
- Manual cancellation is sticky until the user selects a repertoire again. `No Opening` clears the selection; `Cancelled` preserves it as separate metadata.
- Opening strength/weakness/plan descriptions are ChessPilot-authored family-level metadata. Unmapped rare lines receive deliberately neutral descriptions rather than invented strategic claims.
- Gradle task `generateOpeningVariations` replays and validates every catalog UCI line before APK packaging. It writes compressed family shards under the generated asset directory `opening_variation/`; the APK contains these precomputed position paths.
- Runtime selection reads only the relevant family shard(s) from `opening_variation/` on a background worker. No move replay, decompilation, or full-catalog variation generation occurs on the device.
- Live-position matching reads the in-memory cache only. Actual-opening identification also avoids loading unrelated family shards; without a selected/prepared repertoire, it does not scan the entire variation directory.
- The source catalog remains the searchable metadata index. `opening_variation/` is the generated position-match index, keyed by a stable SHA-256 family shard name.

## Human Mode

- Human Elo profiles use Stockfish MultiPV candidates, legal-move validation, side-to-move score normalization, candidate score spread, and legal branching as difficulty signals.
- Profile thresholds and rank weights affect candidate choice; they do not force a quota of Best Move, Mistake, or Blunder labels.
- Stockfish mode bypasses HumanMoveSelector and uses the native engine best move.
- The rank-weight profiles target approximate best-candidate selection rates of 6%, 12%, 16%, and 22% for Elo 100/1000/2000/3000 respectively. These are selection weights, not guaranteed per-game move-count quotas.
- The Elo 2000/3000 loss windows are capped below the review classifier's blunder threshold to strongly suppress serious errors while preserving variation among top MultiPV candidates.
- Profiles are behavioral training presets, not verified Elo ratings. Calibration requires a larger match suite against rated opponents.

## Review analysis

- `ReviewAnalyzer` classifies moves from before/after engine scores and separates missed-win/missed-mate opportunity flags from the mutually exclusive primary label.
- `AccuracyCalculator` maps evaluations to expected score with a logistic curve and aggregates move-level expected-score retention using a geometric mean. This is a ChessPilot-defined metric, not a claim to reproduce another platform's proprietary accuracy formula.
- Live recorded moves now persist before/after FEN, move quality, best move, CP loss, expected-score accuracy contribution, and missed-opportunity flags.
- Review UI shows the actual opening metadata, Human Mode profile, separate White/Black summaries, and partial-analysis coverage.
- Brilliant is intentionally conservative: a forced mate alone is not enough evidence of a brilliant sacrifice. An explicit tactical/material validator is still required before assigning that label.
- Game Moves history now uses compact paired White/Black move controls, quality-color coding, tap-to-jump navigation, and a subtle selected-move transition.

## Thinking events

- `BRILLIANT_MOVE` displays as `FOUND_BRILLIANT` and pauses for a deterministic 30–60 seconds.
- `UNEXPECTED_MOVE` identifies very high-complexity positions and pauses for 20–46 seconds.
- Critical position, forced mate, tactical opportunity, and defensive resource events have shorter, event-specific playback windows.
- Unexpected-move event thresholds are stricter at Elo 2000/3000. Ordinary mistake-recovery events are suppressed at those profiles; confirmed high-confidence blunders remain eligible for review.
- Event playback does not debit Stockfish compute time, but its duration is capped by the remaining search budget. If the budget is exhausted, playback is skipped; if only a small amount remains, the event is shortened to fit. Pause/resume is preserved.

## Remaining validation work

- Full-game review now analyzes positions sequentially through one Stockfish instance, persists each completed move, and resumes from the first incomplete move after interruption. The analysis metadata is still nested with each recorded move; a fully separate durable analysis store remains future work.
- Full live-board integration testing and physical-device runtime testing are still required.
- Resignation, timeout, and draw-agreement detection depend on game-result signals from the source page; they are not inferred from FEN.

### Build-time opening variation generation

- Input: `app/src/main/assets/openings/opening_catalog.json.gz`.
- Generator: `buildSrc/src/main/groovy/OpeningVariationGenerator.groovy`, invoked by the Gradle `generateOpeningVariations` task and wired into `preBuild`.
- Output: `app/build/generated/assets/opening_variation/`, packaged into the APK as `opening_variation/`.
- Each compressed shard contains all validated UCI-to-position paths for one opening family. A manifest records shard and validation counts.
- A normal APK build regenerates the assets whenever the source catalog changes. The app reads the generated files directly; it does not need to decompile its own APK (which would add an unnecessary, circular build step).
