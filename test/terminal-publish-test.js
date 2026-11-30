#!/usr/bin/env node
/*
 * Device-free check of terminal.html's publish contract (issue #31).
 *
 * The page reports its screen and the geometry of its last line four times a
 * second, but only when the report changed. The tail is measured from the rows
 * the renderer has painted, which lag the buffer by a frame: after a reused
 * page is reset, filled and re-fitted, `screenText()` already holds the filler
 * while `.xterm-rows` is still empty. The empty tail must not be the last word:
 * once the renderer paints, the page has to publish the real one even though
 * the buffer text and the grid did not change again.
 *
 * The inline script is loaded unchanged into a small stub DOM and xterm, so
 * this exercises the real publish() rather than a copy of it. Node is already
 * on the CI runners; no package is installed.
 *
 *   node test/terminal-publish-test.js
 */

'use strict';

const fs = require('fs');
const path = require('path');
const vm = require('vm');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(
  path.join(root, 'android', 'app', 'src', 'main', 'assets', 'terminal.html'),
  'utf8'
);
const inline = html.match(/<script>([\s\S]*?)<\/script>/);
if (!inline) {
  fail('terminal.html has no inline script');
}
const pageSource = inline[1];

const failures = [];

function fail(message) {
  failures.push(message);
  console.error(`  FAIL  ${message}`);
}

function ok(message) {
  console.log(`  ok    ${message}`);
}

function check(condition, message) {
  if (condition) {
    ok(message);
  } else {
    fail(message);
  }
}

/**
 * Loads the real page script into a stub: one screen element, a buffer, the
 * renderer's rows, and the bridge the app implements. Returns the handles a
 * test needs to move the page the way a reuse does.
 */
function bootPage() {
  const area = { width: 412, height: 567, top: 0, bottom: 567 };
  const screen = {
    style: {},
    getBoundingClientRect: () => area,
  };

  const page = {
    buffer: '',
    rows: [],
    screens: [],
    tails: [],
    resizes: [],
    tick: null,
    run: null,
  };

  const bufferLines = () => page.buffer.split('\n');
  const term = {
    cols: 52,
    rows: 37,
    textarea: null,
    buffer: {
      active: {
        viewportY: 0,
        baseY: 0,
        get length() {
          return bufferLines().length;
        },
        getLine: (index) => ({
          translateToString: () => bufferLines()[index] || '',
        }),
      },
    },
    loadAddon() {},
    open() {},
    write(bytes, callback) {
      page.buffer += Buffer.from(bytes).toString('utf8');
      if (callback) {
        callback();
      }
    },
    reset() {
      page.buffer = '';
    },
    resize(cols, rows) {
      this.cols = cols;
      this.rows = rows;
    },
    scrollToBottom() {},
    onData() {},
  };

  // xterm constructs with `new Terminal(...)`; returning the stub overrides the
  // object the constructor made.
  function Terminal() {
    return term;
  }

  function FitAddon() {}
  // The real addon measures the area; this test only needs the grid the page
  // is already laid out at, so fit leaves it alone.
  FitAddon.prototype.fit = function () {};

  function ResizeObserver() {}
  ResizeObserver.prototype.observe = function () {};

  const bridge = {
    onScreen: (text) => page.screens.push(text),
    onTail: (json) => page.tails.push(JSON.parse(json)),
    onResize: (json) => page.resizes.push(JSON.parse(json)),
    onInput() {},
  };

  const document = {
    getElementById: (id) => (id === 'screen' ? screen : null),
    querySelectorAll: (selector) =>
      selector === '.xterm-rows > div' ? page.rows : [],
    querySelector: (selector) => {
      if (selector === '.xterm-screen') {
        return { getBoundingClientRect: () => ({ width: 412, height: 555 }) };
      }
      if (selector === '.xterm') {
        return { style: {} };
      }
      return null;
    },
    fonts: { load: () => Promise.resolve() },
  };

  const window = {
    location: { search: '' },
    AndroidBridge: bridge,
    addEventListener() {},
    btoa: (binary) => Buffer.from(binary, 'binary').toString('base64'),
    atob: (base64) => Buffer.from(base64, 'base64').toString('binary'),
  };

  const context = vm.createContext({
    window,
    document,
    Terminal,
    FitAddon: { FitAddon },
    ResizeObserver,
    // The page's timers are pulled out so a test can tick the 250 ms publisher
    // without waiting for it. boot() is still reached through document.fonts.
    setInterval: (callback) => {
      page.tick = callback;
      return 1;
    },
    setTimeout: () => 0,
    clearTimeout() {},
    TextEncoder,
    Uint8Array,
    Buffer,
    console,
  });

  vm.runInContext(pageSource, context, { filename: 'terminal.html' });
  page.run = (javascript) => vm.runInContext(javascript, context);

  // document.fonts.load(...).then(boot) runs on the microtask queue.
  return new Promise((resolve) => setImmediate(() => resolve(page)));
}

function domRow(text, top) {
  return {
    textContent: text,
    getBoundingClientRect: () => ({ height: 15, top, bottom: top + 15 }),
  };
}

function filler(lines) {
  let text = '';
  for (let line = 1; line <= lines; line++) {
    text += `line ${line} of ${lines}\n`;
  }
  return text;
}

function lastTail(page) {
  return page.tails[page.tails.length - 1];
}

function hasTextTail(page) {
  return page.tails.some((tail) => tail.chars > 0);
}

(async () => {
  console.log('terminal publish contract');

  const page = await bootPage();
  check(page.tick !== null, 'the page starts its 250 ms publisher');
  check(page.tails.length > 0, 'the page reports itself once it is laid out');

  const text = filler(300);
  // The reuse path: reset, then fill, then re-fit at the new height. The buffer
  // gets the filler at once; the renderer's rows are cleared by the fit and are
  // still empty when the first tick after the write runs.
  page.run('window.resetTerm()');
  page.run(`window.writeB64('${Buffer.from(text).toString('base64')}')`);
  page.rows = [];
  page.tick();

  const first = lastTail(page);
  check(first.chars === 0, 'the pre-paint report measures no row (chars:0)');
  check(
    page.screens[page.screens.length - 1].endsWith('line 300 of 300'),
    'the same report already has the filler in the buffer text'
  );

  // The renderer paints the rows. Nothing in the buffer or the grid changes
  // now: only the DOM the tail is measured from.
  const painted = 37;
  page.rows = [];
  for (let row = 0; row < painted; row++) {
    const number = 300 - painted + 1 + row;
    page.rows.push(domRow(number > 0 ? `line ${number} of 300` : '', 15 * row));
  }
  page.tick();

  const afterPaint = lastTail(page);
  check(
    afterPaint !== first,
    'the page publishes again once the rows are painted'
  );
  check(
    afterPaint.chars > 0,
    `that report carries the last line (chars:${afterPaint.chars})`
  );
  check(afterPaint.fits === true, 'the last line ends inside the terminal');
  check(
    afterPaint.terminal === 567,
    'the report keeps the height the page was fitted to'
  );

  // A fill that genuinely produces no text must not fabricate a tail either.
  const empty = await bootPage();
  empty.rows = [];
  empty.run('window.resetTerm()');
  for (let tick = 0; tick < 4; tick++) {
    empty.tick();
  }
  check(!hasTextTail(empty), 'an empty terminal never reports a line with text');

  if (failures.length) {
    console.error(`${failures.length} failed`);
    process.exit(1);
  }
  console.log('OK');
})().catch((error) => {
  console.error(error);
  process.exit(1);
});
