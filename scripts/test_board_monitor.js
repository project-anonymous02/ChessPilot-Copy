const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const source = fs.readFileSync('app/src/main/assets/board_monitor.js', 'utf8');
const START_FEN = 'rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1';

function createMonitor() {
  const events = [];
  const statuses = [];
  let boardPresent = true;
  let board;

  const document = {
    documentElement: { appendChild() {} },
    querySelectorAll() { return boardPresent ? [board] : []; },
    getElementById() { return null; },
    querySelector() { return null; },
    createElementNS() {
      return { setAttribute() {}, querySelector() { return { setAttribute() {} }; } };
    },
    elementFromPoint() { return board; },
    dispatchEvent(event) { events.push(`document:${event.type}`); },
  };

  board = {
    isConnected: true,
    classList: { contains() { return false; } },
    game: { getFEN() { return START_FEN; } },
    getBoundingClientRect() { return { left: 0, top: 0, width: 480, height: 480 }; },
    getAttribute() { return null; },
    dispatchEvent(event) { events.push(`board:${event.type}`); },
  };

  class MutationObserver {
    observe() {}
    disconnect() {}
  }

  const window = {
    addEventListener() {},
    ChessPilotNative: {
      onMonitorStatus(message) { statuses.push(message); },
      onGameStateCandidate() {},
      onBoardState() {},
    },
  };
  const context = {
    window,
    document,
    MutationObserver,
    PointerEvent: class { constructor(type) { this.type = type; } },
    MouseEvent: class { constructor(type) { this.type = type; } },
    setTimeout,
    clearTimeout,
    setInterval() { return 1; },
    requestAnimationFrame(callback) { callback(); },
    Date,
    Map,
    Set,
    Math,
    Number,
    String,
    Array,
    JSON,
  };
  vm.runInNewContext(source, context, { filename: 'board_monitor.js' });
  return {
    automation: window.ChessPilotAutomation,
    events,
    statuses,
    removeBoard() { boardPresent = false; board.isConnected = false; },
    restoreBoard() { boardPresent = true; board.isConnected = true; },
  };
}

const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

(async () => {
  {
    const monitor = createMonitor();
    monitor.automation.setEnabled(true);
    monitor.automation.play(START_FEN, 'e2', 'e4', null);
    await wait(25);
    monitor.automation.setEnabled(false);
    await wait(140);
    assert.equal(monitor.events.some((event) => event.endsWith(':mousedown')), false,
      'disabling Auto Move must cancel the pending mouse fallback');
    assert.equal(monitor.events.some((event) => event.endsWith(':mouseup')), false,
      'disabling Auto Move must prevent stale mouse-up dispatch');
  }

  {
    const monitor = createMonitor();
    monitor.automation.setEnabled(true);
    monitor.automation.play(START_FEN, 'e2', 'e4', null);
    await wait(20);
    monitor.removeBoard();
    await wait(120);
    monitor.restoreBoard();
    const pointerDownsBeforeRetry = monitor.events.filter((event) => event.endsWith(':pointerdown')).length;
    monitor.automation.play(START_FEN, 'd2', 'd4', null);
    const pointerDownsAfterRetry = monitor.events.filter((event) => event.endsWith(':pointerdown')).length;
    assert.equal(pointerDownsAfterRetry, pointerDownsBeforeRetry + 1,
      'a missing board during verification must release the in-progress lock');
    await wait(130);
    monitor.automation.setEnabled(false);
  }

  console.log('board_monitor tests passed');
})().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
