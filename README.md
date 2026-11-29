# ChessPilot

ChessPilot is an Android chess training and review companion. It includes a native FEN workspace, chess-position validation, move-history utilities, and an optional Chess.com board monitor. Engine analysis is powered by Stockfish.js 19.0.1 Lite single-threaded WebAssembly, packaged locally and usable offline after installation.

## Engine runtime

- Stockfish.js 19.0.1 Lite single-threaded (`stockfish-19-lite-single.js` + matching `.wasm`).
- A dedicated local WebView Worker hosts the engine; Kotlin retains the existing UCI analysis API and result parser.
- The Lite build is single-threaded and does not require `SharedArrayBuffer` or cross-origin isolation.
- Gradle downloads the pinned upstream artifacts and verifies SHA-256 before packaging. The first build therefore requires network access; subsequent builds reuse the verified local assets.
- License and provenance: see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Fair play

Use engine analysis for your own training positions, completed-game review, and bot-game analysis where permitted. Do not use engine recommendations during live games against human opponents; this can violate Chess.com fair-play rules and lead to account sanctions.

## Build

```bash
gradle --no-daemon :app:testDebugUnitTest :app:assembleDebug
```
