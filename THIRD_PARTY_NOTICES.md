# Third-party notices

## Stockfish.js 19.0.1 Lite, single-threaded

ChessPilot downloads the unmodified browser/WebAssembly build of Stockfish.js 19.0.1 Lite single-threaded at build time and packages it in the APK as local assets.

- Project: https://github.com/nmrugg/stockfish.js
- Package: https://www.npmjs.com/package/stockfish
- Version: 19.0.1
- Engine files: `stockfish-19-lite-single.js` and `stockfish-19-lite-single.wasm`
- SHA-256 (JS): `ccb130d7ff29408531c47d859a49f91d59d4f482d05a53eb1a3231a4f624c91a`
- SHA-256 (WASM): `ee4f115bdb2d32cadf96cada104a05b5ec257d7ad6f57582190b49bc71f096de`
- License: GNU General Public License v3.0 (GPL-3.0)
- License text is packaged at `app/src/main/assets/engine/GPL-3.0.txt`.

The engine runs offline in a dedicated single-threaded Web Worker. It communicates with the Kotlin adapter only through UCI text commands and output lines. The lite network is smaller and weaker than the full Stockfish network. The single-threaded build does not require cross-origin isolation or `SharedArrayBuffer`.

The exact corresponding source is available from the upstream project and the pinned npm package version above. Stockfish.js is distributed under GPL-3.0; comply with its source and redistribution requirements when distributing the APK.

## Lichess Chess Openings Catalog

`app/src/main/assets/openings/opening_catalog.json.gz` contains opening names, ECO codes, and PGN-derived UCI/FEN position paths from `lichess-org/chess-openings` (https://github.com/lichess-org/chess-openings). The source dataset is dedicated to the public domain under CC0 1.0. Strategic descriptions are ChessPilot-authored family-level metadata and are not part of the Lichess dataset.
