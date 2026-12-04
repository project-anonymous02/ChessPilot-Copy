# ChessPilot

ChessPilot is an Android chess training companion for Chess.com, using the local Stockfish 19 Lite single-threaded JS/WASM engine.

## Current app experience
- Chess.com is the primary screen, opened in an Android WebView restricted to HTTPS Chess.com pages; other HTTPS sites are opened externally.
- The live board monitor first reads a complete six-field FEN from Chess.com's game state or board attributes.
- When a complete FEN is unavailable, a DOM piece-placement fallback remains available. Because board placement alone cannot reveal castling rights, en-passant history, or move counters, recommendations from this fallback are explicitly labelled as estimates.
- Stockfish runs in a local Web Worker hosted by WebView; Kotlin retains the UCI analysis API and result parser.
- A native analysis workspace is available for user-supplied training/review FEN positions.

## Auto Move and training controls
- Chess.com screen includes a persistent Auto Move ON/OFF toggle, default OFF.
- Side selection: **Putih**, **Hitam**, or **Abaikan Bidak** (allow either side).
- Configurable total time budget allocates a delay per move. The scheduler checks that the position and side-to-move are still current before submitting; a 0-second budget means submit immediately after analysis completes.
- Human Mode can select training profiles **100 / 1000 / 2000 / 3000 / Stockfish**. It is active only while Auto Move is ON; Elo presets are approximations for training, not calibrated ratings.
- Auto Move skips incomplete-FEN positions and promotions that require manual piece selection instead of blindly submitting them.
- **Auto Move 3.0 • Local Lab** runs a local Stockfish-vs-profile simulation with six position-derived phases, a complexity-aware search budget, structured mate analysis, event lifecycle, move-quality estimates, and pause/resume/stop controls. Its computation budget charges measured Stockfish search time; special local event playback has a separate clock. It does not submit moves to Chess.com.

## Fair play
Auto Move is disabled by default. Use engine assistance only in permitted practice, bot, or training contexts. Do not use engine recommendations or automated moves during live games against human opponents; this can violate Chess.com Fair Play rules and lead to account sanctions. The user remains responsible for following the applicable platform rules.

## Current limitations
- DOM fallback analysis cannot recover game-history metadata. Its results may miss castling or en-passant options and are marked as estimates; prefer a complete Chess.com FEN for accurate analysis.
- Screenshot/vision recognition is not implemented.
- PGN parsing/replay exists in the chess core but is not yet wired into a user-facing import/replay flow.
- Completed-game detection for Chess.com is not inferred from resignation/timeout UI alone; terminal chess positions are validated from board state.
- Auto Move 3.0 phase and complexity classifiers are deterministic heuristics, not chess-theoretic proofs. Human Mode benchmark output is not certified Elo calibration.
- Cancelled Stockfish searches do not currently report partial elapsed time to the computation ledger; only completed search time is charged.
- Automated move submission depends on Chess.com's current board DOM/input behavior and still requires physical Android WebView testing across supported device/WebView versions. Promotion is intentionally left for manual selection.
- Stockfish Worker execution also requires physical Android device runtime verification; CI does not replace this test.

## Build
Run the Android CI workflow. Gradle downloads the pinned Stockfish 19 Lite JS/WASM artifacts and verifies their SHA-256 hashes before packaging, then runs unit tests and assembles the debug APK. The first build requires network access to fetch the pinned engine assets.

## Third-party notices
Stockfish is GPL-3.0. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
