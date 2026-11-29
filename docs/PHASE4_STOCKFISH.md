# Phase 4 — Stockfish.js 19 Lite UCI integration

## Runtime
- Pinned upstream package: `stockfish@19.0.1`.
- Engine flavor: `stockfish-19-lite-single.js` with its matching `stockfish-19-lite-single.wasm`.
- The pair is downloaded by Gradle into `app/src/main/assets/engine/` and SHA-256 checked before packaging.
- A dedicated, hidden local WebView loads `engine-host.html` through AndroidX WebViewAssetLoader. The host starts a single-threaded Worker from the packaged assets; no remote engine/CDN request occurs at runtime.
- The Kotlin `StockfishEngine` public API, validation paths, request supersession, stop behavior, callbacks, and `UciInfoParser` result format are retained.
- Lite single-threaded does not require cross-origin isolation or `SharedArrayBuffer`; `Threads` is intentionally not configured because it has no effect for this build.
- Hash is bounded to 16 MB for mobile devices.

## UCI contract
1. Load the local asset host and start the Worker.
2. Send `uci`; wait for `uciok`.
3. Set a bounded hash and send `isready`; wait for `readyok`.
4. Send `position fen <six-field-fen>`.
5. Send `go depth <bounded-depth>`.
6. Parse info depth, score cp/mate, PV and bestmove/ponder using the existing parser.
7. Send `stop` when a newer request supersedes an active search; terminate the Worker and WebView during shutdown.

## Build verification
- Gradle verifies SHA-256 for the JS worker, WASM binary, and GPL license text before APK packaging.
- Unit tests continue to cover UCI parsing, FEN, chess rules, SAN replay, and host policy.
- CI runs unit tests and assembles the debug APK.

## Runtime verification still required
A successful Android build does not prove WebView Worker execution on every device ROM. Verify the APK on physical Android devices, especially worker startup, `uciok`/`readyok`, a known FEN bestmove, request cancellation, and activity shutdown. Lite uses a smaller neural network and is weaker than the full Stockfish build.
