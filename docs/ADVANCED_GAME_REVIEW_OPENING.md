# Advanced Game Review & Adaptive Opening — implementation notes

## Opening catalog

- The bundled catalog contains 3,865 Lichess ECO/name/PGN-derived lines, converted to UCI and four-field position keys at build-preparation time.
- The source opening dataset is CC0 1.0; see `THIRD_PARTY_NOTICES.md`.
- Position matching includes piece placement, side to move, castling rights, and en-passant field. It is independent of SAN spelling and therefore recognizes a matching transposed position.
- The selected repertoire constrains only positions that still match a catalog path. A deviation returns an empty repertoire candidate set so normal engine selection resumes.
- Manual cancellation is sticky until the user selects a repertoire again. `No Opening` clears the selection; `Cancelled` preserves it as separate metadata.
- Opening strength/weakness/plan descriptions are ChessPilot-authored family-level metadata. Unmapped rare lines receive deliberately neutral descriptions rather than invented strategic claims.
- Gradle task `generateOpeningVariations` replays and validates every catalog UCI line before APK packaging. It writes compressed family shards and a global position index under `opening_variation/`; the APK contains both precomputed representations.
- Runtime strict-repertoire selection reads only the relevant family shard(s) on a background worker. Live discovery reads one SHA-256-prefix position-index shard and does not need to preload every family.
- The global index maps the exact four-field position key to all catalog entry IDs, variation plies, and next UCI moves. Position keys retain piece placement, side to move, castling rights, and en-passant state.
- Multi-match discovery validates each proposed next move against the current legal move set, filters by the selected player's color/turn, deduplicates by opening ID and move, and sorts deterministically.
- Actual-opening identification uses the global position index, so it can identify matches even when the corresponding family shard has not been loaded.
- Runtime caches are bounded: at most 8 family shards are retained (the active manual repertoire is pinned), and at most 16 position-index shards are retained with LRU eviction. Evicted family paths are removed from the path cache; the catalog metadata and small entry-ID map remain resident.
- Color compatibility is derived from the actual FEN turn and a legal indexed continuation, not the display name or `OpeningEntry.side`. Related alternatives are discovered by shared catalog family; the Caro-Kann/Alien Gambit relationship is one catalog example, not a hardcoded special case.
- The Opening Picker has a persisted ON/OFF setting. When ON and an opening position is reached (including the initial position), Auto Move pauses on compatible suggestions until the user selects an opening or turns the picker OFF. The board monitor continues, changed FENs invalidate old picker generations, and stale dialog selections are rejected.
- `OpeningSessionController` owns the typed live session state and generation token. It distinguishes matching, waiting-for-turn, waiting-for-selection, locked, executing, completed, deviated, and cancelled states. Session state is in-memory; durable restoration after process death is not implemented.
- Human Mode automatic opening policy is catalog-root-ID based and color-aware. Elo 100 uses only the one-ply `e4` King's Pawn starter for White; Black receives no automatic book policy and follows the opponent before normal Elo 100 selection. Elo 1000 uses King's Pawn and Réti families for either color, but only returns a legal move when the selected color is actually to move (for example, `...e5` after `1.e4` or `...d5` after `1.Nf3`). Elo 2000 uses King's Pawn/Réti/English for White and Caro-Kann/Sicilian/French for Black. Elo 3000 uses Ruy Lopez/Italian/Scotch for White and Caro-Kann/Sicilian/King's Indian for Black. The book-depth limit is checked against the matched catalog ply, so allowed transpositions are not accidentally rejected merely because the live game has more plies. Stockfish receives no automatic Elo policy. A manual locked opening takes precedence, and `No Opening` suppresses automatic policy for the current game.

## Elo-specific opening policy

- Policy roots are stable catalog IDs, not display-name substring matches. CI verifies each root ID, family, and canonical UCI starter/line against the bundled source catalog.
- The selected color is part of the policy. A policy cannot be applied to a different controlled color, and the global index must still return a legal continuation for the actual side to move.
- `maxBookPly` is an exclusive limit on the matched catalog variation ply. It is not compared to the live game ply; this preserves legitimate transpositions when enabled.
- Elo 100 is White-only for the `e4` starter and has no Black book policy. Elo 1000 uses King's Pawn/Réti identities for either color, with color-specific legal responses. Elo 2000 and 3000 have distinct curated three-family repertoires and increasing book depth.
- If a configured root is missing from the current catalog, policy matching fails closed instead of silently applying a partial repertoire.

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
- Live recorded moves now persist before/after FEN, move quality, best move, CP loss, expected-score accuracy contribution, missed-opportunity flags, opening identity, variation identity, book-move status, and deviation status.
- Review UI shows selected/actual opening metadata, opening policy, book-move count, first deviation, per-move BOOK/DEVIATION markers, Human Mode profile, separate White/Black summaries, and partial-analysis coverage.
- New recording fields are nullable/defaulted so old archives without opening metadata remain readable.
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
- Each compressed family shard contains validated UCI-to-position paths for one opening family. `position_index/` contains 256-prefix-hash-sharded exact-position maps with every matching catalog line and next move. A manifest records family/index shard and validation counts.
- `scripts/verify_opening_assets.py` independently compares the generated global index against every generated family path and then verifies all runtime index shards inside the assembled APK.
- A normal APK build regenerates the assets whenever the source catalog changes. The app reads the generated files directly; it does not need to decompile its own APK (which would add an unnecessary, circular build step).

## Shared move-quality and strict-book safeguards

- `MoveScoreNormalizer` is the shared score-perspective conversion used by live
  move classification and Review Game. Both before/after evaluations are
  converted to the mover's perspective before centipawn loss is calculated.
- Mate scores remain typed. They are never mixed into centipawn loss, and a
  player who was already facing a forced mate is not automatically assigned a
  new blunder merely because the mate remains present.
- `MoveQualityAnalyzer` is now the shared primary quality classifier for live
  Auto Move and Review Game. Book remains a separate Review label, and missed
  win/mate flags remain independent metadata.
- Human Mode has an in-memory per-game tracker with idempotent confirmed-move
  recording and profile target ranges. Candidate targets adjust selection
  weights only when an eligible candidate exists; they do not override legal
  move validation or tactical constraints.
- When a manually selected repertoire is still in SELECTED, ACTIVE, or
  TRANSPOSITION state, Auto Move resolves a legal book move from the current
  FEN. If the expected book move is absent from MultiPV, a legal catalog move
  may be played directly. If no legal repertoire move can be resolved, move
  submission is paused instead of falling back to unrestricted Stockfish
  bestmove.

## Not implemented by this change

- Opening-session generation is protected in memory, but session state is not restored after process death or archived-game resume.
- The ON/OFF picker and board-monitor race behavior still require physical-device/browser runtime testing; CI and source-level tests cannot prove every live timing condition.
- Human Mode target counts are not persisted/restored across process death or
  archived-game resume.
- Android physical-device testing remains required; CI build/test results alone
  do not prove browser automation or runtime behavior on a device.

### Color compatibility and alternative selection

- Alternative discovery is not a Caro-Kann-only special case. It evaluates every indexed candidate at the exact current FEN, validates the next move for the selected color, and relates candidates through shared catalog family, shared UCI move prefix, or a same-position transposition.
- Catalog family/name metadata alone never makes a candidate selectable. The global position index and legal-move resolver must both agree.
- The Caro-Kann: Alien Gambit entry is retained as a verified catalog example (`B15-1166`), but it does not define the algorithm. Other opening families use the same resolver.
- The picker revalidates the current FEN and selected entry immediately before committing a selection. If the board changed while a confirmation was open, the stale choice is rejected and the picker is refreshed.
- YES commits only the revalidated candidate. NO dismisses the alternative confirmation and leaves the original picker and previous selected repertoire unchanged.
- Enabling the picker from an already-open manual picker promotes that same dialog to the live waiting state when current-position suggestions exist; it cancels a pending Auto Move submission without opening a duplicate dialog. Disabling it invalidates the waiting generation before Auto Move is resumed.

### Review Game and recording integrity audit

- Game-level opening metadata synchronization includes the live recording ID, preventing identical FEN/settings in a later game from suppressing its metadata write.
- A selected repertoire's deviation marker is attached only to the first non-book move after the session becomes DEVIATED; later moves are not mislabeled as the first deviation.
- Review Game distinguishes the selected opening from the actual opening identified in the recorded game.
- Existing archives may omit the new opening fields, but a game record missing its core `moves` array, or containing a non-object move / missing UCI / missing `fenAfter`, is rejected as corrupt rather than silently shortened or rewritten as an empty history.
