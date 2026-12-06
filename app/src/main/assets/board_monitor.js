(function () {
  if (window.__chessPilotMonitorInstalled) return;
  window.__chessPilotMonitorInstalled = true;
  const TOKEN = "__CP_TOKEN__";
  const notify = (s) => { try { window.ChessPilotNative.onMonitorStatus(s, TOKEN); } catch (_) {} };
  const notifyGameCandidate = (state) => { try { window.ChessPilotNative.onGameStateCandidate(state.fen, !!state.metadataComplete, TOKEN); } catch (_) {} };

  let cachedBoard=null;
  function boardElement() {
    if (cachedBoard && !cachedBoard.isConnected) cachedBoard=null;
    if (cachedBoard) {
      const current=cachedBoard.getBoundingClientRect();
      if (current.width<=100 || current.height<=100 || Math.abs(current.width-current.height)>=40) cachedBoard=null;
    }
    if (!cachedBoard) {
      const candidates=document.querySelectorAll('wc-chess-board');
      for (const candidate of candidates) {
        const r=candidate.getBoundingClientRect();
        if (r.width>100 && r.height>100 && Math.abs(r.width-r.height)<40) {
          cachedBoard=candidate;
          break;
        }
      }
    }
    if (!cachedBoard) return null;
    const r=cachedBoard.getBoundingClientRect();
    return r.width>100 && r.height>100 && Math.abs(r.width-r.height)<40 ? cachedBoard : null;
  }

  function normalizeFullFen(value) {
    if (typeof value !== 'string') return null;
    const fields = value.trim().split(/\s+/);
    return fields.length === 6 ? fields.join(' ') : null;
  }

  function getFullFen(board) {
    const candidates = [];
    try {
      const game = board.game;
      if (game && typeof game.getFEN === 'function') candidates.push(game.getFEN());
    } catch (_) {}
    try {
      const game = board.game;
      if (game && typeof game.getFen === 'function') candidates.push(game.getFen());
    } catch (_) {}
    try { candidates.push(board.getAttribute('game-fen')); } catch (_) {}
    try { candidates.push(board.getAttribute('fen')); } catch (_) {}
    for (const candidate of candidates) {
      const complete = normalizeFullFen(candidate);
      if (complete) return complete;
    }
    return null;
  }

  function getDomFen(board) {
    const scope = board.shadowRoot || board;
    const pieces = Array.from(scope.querySelectorAll('.piece'));
    const squares = new Map();
    for (const node of pieces) {
      const c = String(node.className || '');
      const p = c.match(/\b([wb])([pnbrqk])\b/i);
      const s = c.match(/\bsquare-([1-8])([1-8])\b/);
      if (!p || !s) continue;
      const key = s[1] + ',' + s[2];
      if (squares.has(key)) return null;
      const type = p[2].toLowerCase();
      squares.set(key, p[1].toLowerCase() === 'w' ? type.toUpperCase() : type);
    }
    if (squares.size < 2 || squares.size > 32) return null;
    let kingsW = 0, kingsB = 0;
    for (const p of squares.values()) { if (p === 'K') kingsW++; if (p === 'k') kingsB++; }
    if (kingsW !== 1 || kingsB !== 1) return null;

    let placement = '';
    for (let rank=8; rank>=1; rank--) {
      let empty=0;
      for (let file=1; file<=8; file++) {
        const p=squares.get(file+','+rank);
        if (!p) empty++;
        else { if (empty) placement+=empty; empty=0; placement+=p; }
      }
      if (empty) placement+=empty;
      if (rank>1) placement+='/';
    }
    let gameTurn = '';
    try {
      const game = board.game;
      if (game && typeof game.getTurn === 'function') gameTurn = game.getTurn();
      else if (game && typeof game.turn === 'function') gameTurn = game.turn();
    } catch (_) {}
    const rawTurn = board.getAttribute('data-turn') || gameTurn;
    const turn = rawTurn === 'white' ? 'w' : rawTurn === 'black' ? 'b' : rawTurn;
    if (turn !== 'w' && turn !== 'b') return null;
    // Approximation only: board placement cannot recover castling/en-passant history
    // or move counters. stateFor() marks this result as metadata-incomplete.
    return placement + ' ' + turn + ' - - 0 1';
  }

  function stateFor(board) {
    const fen = getFullFen(board);
    if (fen) return {fen,source:'Chess.com game state',metadataComplete:true};
    const fallback = getDomFen(board);
    // DOM placement alone cannot recover move-history metadata. Keep the fallback
    // available, but label its analysis as an estimate instead of a complete FEN.
    return fallback ? {fen:fallback,source:'DOM fallback',metadataComplete:false} : null;
  }

  function ensureOverlay() {
    let svg=document.getElementById('chesspilot-live-overlay');
    if (svg) return svg;
    svg=document.createElementNS('http://www.w3.org/2000/svg','svg');
    svg.id='chesspilot-live-overlay';
    svg.setAttribute('style','position:fixed;inset:0;width:100vw;height:100vh;pointer-events:none;z-index:2147483646;overflow:visible');
    svg.innerHTML='<defs><marker id="cp-arrow-head" markerWidth="7" markerHeight="7" refX="5" refY="3" orient="auto"><path d="M0,0 L6,3 L0,6 Z" fill="#20c878"/></marker></defs><path id="cp-arrow" d="" stroke="#20c878" stroke-width="7" stroke-linecap="round" marker-end="url(#cp-arrow-head)" opacity=".92" fill="none"/>';
    document.documentElement.appendChild(svg);
    return svg;
  }

  let autoMoveEnabled = false;
  let autoMoveInProgress = false;
  let autoMoveOperationGeneration = 0;
  const autoMoveTimeouts = new Set();
  let selectedSide = 'white';

  function clearAutoMoveTimeouts() {
    for (const timeoutId of autoMoveTimeouts) clearTimeout(timeoutId);
    autoMoveTimeouts.clear();
  }

  function cancelAutoMoveOperation() {
    autoMoveOperationGeneration++;
    clearAutoMoveTimeouts();
    autoMoveInProgress = false;
  }

  function scheduleAutoMoveTimeout(operationId, delayMs, callback) {
    const timeoutId = setTimeout(() => {
      autoMoveTimeouts.delete(timeoutId);
      if (operationId !== autoMoveOperationGeneration || !autoMoveEnabled) return;
      callback();
    }, delayMs);
    autoMoveTimeouts.add(timeoutId);
    return timeoutId;
  }

  window.ChessPilotAutomation = {
    setSide(value) {
      selectedSide = value === 'white' || value === 'black' || value === 'ignore' ? value : 'white';
    },
    setEnabled(value) {
      autoMoveEnabled = !!value;
      if (!autoMoveEnabled) cancelAutoMoveOperation();
    },
    play(expectedFen, from, to, promotion) {
      if (!autoMoveEnabled || autoMoveInProgress) return;
      if (!/^[a-h][1-8]$/.test(from) || !/^[a-h][1-8]$/.test(to)) {
        notify('Auto Move gagal: koordinat langkah tidak valid.');
        return;
      }
      if (promotion) {
        notify('Auto Move dilewati: promosi bidak belum didukung.');
        return;
      }
      const board = boardElement();
      const state = board && stateFor(board);
      if (!board || !state || !state.metadataComplete || state.fen !== expectedFen) {
        notify('Auto Move dibatalkan: posisi papan berubah atau FEN tidak lengkap.');
        return;
      }
      const turn = state.fen.split(/\s+/)[1];
      const selectedTurn = selectedSide === 'white' ? 'w' : selectedSide === 'black' ? 'b' : null;
      if (selectedTurn !== null && turn !== selectedTurn) {
        notify('Auto Move dilewati: bukan giliran warna yang dipilih.');
        return;
      }
      const rect = board.getBoundingClientRect();
      if (rect.width < 100 || rect.height < 100) {
        notify('Auto Move gagal: ukuran papan tidak valid.');
        return;
      }
      const flipped = board.classList.contains('flipped');
      const point = (square) => {
        let file = square.charCodeAt(0) - 97;
        let rank = Number(square[1]) - 1;
        if (flipped) { file = 7 - file; rank = 7 - rank; }
        const cell = rect.width / 8;
        return {x: rect.left + (file + 0.5) * cell, y: rect.top + (7 - rank + 0.5) * cell};
      };
      const start = point(from), end = point(to);
      const targetAt = (p) => {
        try {
          const inner = board.shadowRoot && board.shadowRoot.elementFromPoint(p.x, p.y);
          return inner || document.elementFromPoint(p.x, p.y) || board;
        } catch (_) { return board; }
      };
      const startTarget = targetAt(start), endTarget = targetAt(end);
      const pointerEvent = (name, p, buttons) => new PointerEvent(name, {
        bubbles: true, cancelable: true, composed: true, pointerId: 1,
        pointerType: 'mouse', isPrimary: true, clientX: p.x, clientY: p.y,
        button: 0, buttons
      });
      const mouseEvent = (name, p, buttons) => new MouseEvent(name, {
        bubbles: true, cancelable: true, composed: true,
        clientX: p.x, clientY: p.y, button: 0, buttons
      });
      const sendPointer = () => {
        startTarget.dispatchEvent(pointerEvent('pointerdown', start, 1));
        document.dispatchEvent(pointerEvent('pointermove', end, 1));
        endTarget.dispatchEvent(pointerEvent('pointerup', end, 0));
      };
      const sendMouse = () => {
        startTarget.dispatchEvent(mouseEvent('mousedown', start, 1));
        document.dispatchEvent(mouseEvent('mousemove', end, 1));
        endTarget.dispatchEvent(mouseEvent('mouseup', end, 0));
        endTarget.dispatchEvent(mouseEvent('click', end, 0));
      };
      autoMoveInProgress = true;
      const operationId = ++autoMoveOperationGeneration;
      const finish = (success) => {
        if (operationId !== autoMoveOperationGeneration) return;
        clearAutoMoveTimeouts();
        autoMoveInProgress = false;
        autoMoveOperationGeneration++;
        if (success) {
          if (window.ChessPilotOverlay) window.ChessPilotOverlay.clear();
          notify('Auto Move berhasil • ' + from + ' → ' + to);
        } else {
          notify('Auto Move gagal: papan tidak menerima input otomatis; langkah belum terkonfirmasi.');
        }
      };
      try {
        sendPointer();
      } catch (_) {
        finish(false);
        return;
      }
      // Pointer dispatch is synchronous. Give the board one short render window
      // before trying the compatibility mouse path. Each timeout belongs to this
      // operation and is invalidated when Auto Move is disabled or superseded.
      scheduleAutoMoveTimeout(operationId, 100, () => {
        const currentBoard = boardElement();
        if (!currentBoard || currentBoard !== board) { finish(false); return; }
        let afterPointer = null;
        try { afterPointer = stateFor(currentBoard); } catch (_) { finish(false); return; }
        if (afterPointer && afterPointer.fen !== expectedFen) { finish(true); return; }
        try {
          sendMouse();
        } catch (_) {
          finish(false);
          return;
        }
        scheduleAutoMoveTimeout(operationId, 200, () => {
          const finalBoard = boardElement();
          if (!finalBoard || finalBoard !== board) { finish(false); return; }
          let afterMouse = null;
          try { afterMouse = stateFor(finalBoard); } catch (_) { finish(false); return; }
          finish(!!afterMouse && afterMouse.fen !== expectedFen);
        });
      });
    }
  };

  window.ChessPilotOverlay = {
    draw(from,to) {
      const b=boardElement();
      if (!b || !/^[a-h][1-8]$/.test(from) || !/^[a-h][1-8]$/.test(to)) return;
      const r=b.getBoundingClientRect(), flipped=b.classList.contains('flipped');
      const center=(s) => {
        let f=s.charCodeAt(0)-97, rank=Number(s[1])-1;
        if (flipped) { f=7-f; rank=7-rank; }
        const t=r.width/8;
        return [r.left+(f+.5)*t,r.top+(7-rank+.5)*t];
      };
      const a=center(from),z=center(to),svg=ensureOverlay();
      svg.querySelector('#cp-arrow').setAttribute('d','M'+a[0]+' '+a[1]+' L'+z[0]+' '+z[1]);
      this.last={from,to};
    },
    clear() {
      const p=document.querySelector('#chesspilot-live-overlay #cp-arrow');
      if (p) p.setAttribute('d','');
      this.last=null;
    }
  };

  let previousKey='', stable=0, sentKey='', pendingKey='', retryCount=0, retryAfter=0;
  window.ChessPilotMonitor = {
    acknowledge(key, accepted) {
      if (pendingKey !== key) return;
      pendingKey = '';
      if (accepted) {
        sentKey = key;
        retryCount = 0;
        retryAfter = 0;
      } else {
        retryCount = Math.min(retryCount + 1, 4);
        retryAfter = Date.now() + Math.min(1000 * Math.pow(2, retryCount - 1), 8000);
      }
    }
  };

  function scan(boardHint) {
    const b=boardHint || boardElement();
    if (!b) { notify('Chess.com • papan belum ditemukan'); return; }
    const state=stateFor(b);
    if (!state) { stable=0; notify('Papan ditemukan • menunggu FEN lengkap dan giliran'); return; }
    const key = state.fen + (state.metadataComplete ? '|complete' : '|incomplete');
    if (key===previousKey) stable++; else {
      previousKey=key;
      stable=1;
      retryCount=0;
      retryAfter=0;
    }
    if (stable >= 3 && state.metadataComplete) notifyGameCandidate(state);
    // A different in-flight request must be superseded even when this position
    // matches the last successful one (for example A → B → A before B completes).
    if (stable<2 || pendingKey===key || (sentKey===key && !pendingKey) || Date.now()<retryAfter) return;
    pendingKey=key;
    // Keep the previous recommendation visible until Stockfish returns the next one.
    try {
      state.key=key;
      window.ChessPilotNative.onBoardState(JSON.stringify(state), TOKEN);
    } catch (_) {
      if (pendingKey===key) pendingKey='';
      retryCount=Math.min(retryCount+1,4);
      retryAfter=Date.now()+Math.min(1000*Math.pow(2,retryCount-1),8000);
    }
  }
  let redrawScheduled=false;
  const redraw=()=>{
    if(!window.ChessPilotOverlay.last || redrawScheduled) return;
    redrawScheduled=true;
    requestAnimationFrame(()=>{
      redrawScheduled=false;
      if(window.ChessPilotOverlay.last) window.ChessPilotOverlay.draw(window.ChessPilotOverlay.last.from,window.ChessPilotOverlay.last.to);
    });
  };
  let scanScheduled=false, observedBoard=null;
  const boardObserver=new MutationObserver((records)=>{
    // Flipping the board changes coordinates without necessarily changing FEN.
    if(records.some(record=>record.type==='attributes' && record.target===observedBoard && record.attributeName==='class')) redraw();
    if(scanScheduled) return;
    scanScheduled=true;
    requestAnimationFrame(()=>{scanScheduled=false;scan(observedBoard);});
  });
  function bindBoard(board) {
    if(board===observedBoard) return false;
    boardObserver.disconnect();
    observedBoard=board;
    if(!board) return true;
    const options={subtree:true,childList:true,attributes:true,attributeFilter:['class','data-turn','game-fen','fen']};
    boardObserver.observe(board,options);
    if(board.shadowRoot) boardObserver.observe(board.shadowRoot,options);
    return true;
  }
  // Attach the observer immediately when the board is already present. The
  // periodic scan remains as a recovery path for SPA navigation/replacement.
  const initialBoard = boardElement();
  bindBoard(initialBoard);
  setInterval(()=>{
    const board=boardElement();
    const boardChanged=bindBoard(board);
    scan(board);
    if(boardChanged) redraw();
  },1000);
  window.addEventListener('resize',redraw,{passive:true});
  window.addEventListener('scroll',redraw,{passive:true});
  scan(initialBoard);
  notify('Chess.com • DOM monitor aktif');
})();
