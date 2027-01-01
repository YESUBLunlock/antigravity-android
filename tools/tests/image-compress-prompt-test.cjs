#!/usr/bin/env node
'use strict';

const assert = require('assert');
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const repoRoot = path.resolve(__dirname, '../..');
const patchedMainPath = process.argv[2];
const promptSrcPath = path.join(repoRoot, 'web/src/core/image-compress-prompt.js');

// 1. Verify patched main.js hook if provided
if (patchedMainPath) {
  const mainJs = fs.readFileSync(patchedMainPath, 'utf8');
  const hook = '(typeof window!=="undefined"&&typeof window.__agHandleImageFiles==="function"?window.__agHandleImageFiles(f,a):a(f));d.value=""';
  const count = mainJs.split(hook).length - 1;
  assert.strictEqual(count, 1, `Expected fSb hook once in ${patchedMainPath}, got ${count}`);
}

// 2. Minimal DOM sandbox
function createSandbox() {
  let urlSeq = 0;
  const revokedUrls = [];
  const docListeners = new Map();

  class FakeEl {
    constructor(tag) {
      this.tagName = String(tag).toUpperCase();
      this.children = [];
      this.parentNode = null;
      this.attrs = {};
      this.listeners = new Map();
      this.className = '';
      this.textContent = '';
      this.id = '';
      this.type = '';
      this.disabled = false;
      this.src = '';
      this.alt = '';
    }
    setAttribute(k, v) { this.attrs[k] = String(v); }
    getAttribute(k) { return this.attrs[k] ?? null; }
    appendChild(child) {
      child.parentNode = this;
      this.children.push(child);
      return child;
    }
    removeChild(child) {
      const idx = this.children.indexOf(child);
      if (idx >= 0) {
        this.children.splice(idx, 1);
        child.parentNode = null;
      }
      return child;
    }
    addEventListener(type, fn) {
      if (!this.listeners.has(type)) this.listeners.set(type, []);
      this.listeners.get(type).push(fn);
    }
    dispatchClick(targetOverride) {
      const fns = (this.listeners.get('click') || []).slice();
      for (const fn of fns) fn({ target: targetOverride || this, preventDefault() {} });
    }
    findByTestId(tid) {
      if (this.attrs['data-testid'] === tid) return this;
      for (const c of this.children) {
        const hit = c.findByTestId(tid);
        if (hit) return hit;
      }
      return null;
    }
  }

  const head = new FakeEl('head');
  const body = new FakeEl('body');
  const document = {
    head,
    body,
    documentElement: { lang: 'zh-CN' },
    createElement(tag) { return new FakeEl(tag); },
    getElementById(id) {
      return [...head.children, ...body.children].find(c => c.id === id) || null;
    },
    addEventListener(type, fn) {
      if (!docListeners.has(type)) docListeners.set(type, []);
      docListeners.get(type).push(fn);
    },
    removeEventListener(type, fn) {
      const arr = docListeners.get(type);
      if (!arr) return;
      const idx = arr.indexOf(fn);
      if (idx >= 0) arr.splice(idx, 1);
    },
    dispatchKeydown(key) {
      const fns = (docListeners.get('keydown') || []).slice();
      for (const fn of fns) fn({ key, preventDefault() {} });
    }
  };

  class FakeDataTransfer {
    constructor() {
      this._list = [];
      this.items = { add: (f) => { this._list.push(f); } };
    }
    get files() {
      return this._list;
    }
  }

  const sandbox = {
    window: null,
    document,
    navigator: { language: 'zh-CN' },
    DataTransfer: FakeDataTransfer,
    URL: {
      createObjectURL() { return `blob:mock-${++urlSeq}`; },
      revokeObjectURL(u) { revokedUrls.push(u); }
    },
    console,
    Promise,
    setTimeout,
    clearTimeout
  };
  sandbox.window = sandbox;
  vm.runInNewContext(fs.readFileSync(promptSrcPath, 'utf8'), sandbox, { filename: promptSrcPath });
  return { window: sandbox, document, revokedUrls };
}

function flush() {
  return new Promise(r => setImmediate(r));
}

(async () => {
  const { window, document, revokedUrls } = createSandbox();
  assert.strictEqual(typeof window.__agHandleImageFiles, 'function');

  // Test A: non-image and GIF bypass prompt synchronously
  {
    const delivered = [];
    const batch = [
      { name: 'doc.pdf', type: 'application/pdf', size: 500000 },
      { name: 'anim.gif', type: 'image/gif', size: 900000 },
      { name: 'clip.mp4', type: 'video/mp4', size: 4000000 }
    ];
    window.__agHandleImageFiles(batch, f => delivered.push(f));
    assert.strictEqual(delivered.length, 1);
    assert.strictEqual(delivered[0], batch);
    assert.strictEqual(document.body.findByTestId('agy-img-compress-modal'), null);
  }

  // Test B: image opens modal, updates compressed size, and Original Upload delivers untouched original
  {
    const origPng = { name: 'photo.png', type: 'image/png', size: 4 * 1024 * 1024 };
    const smallJpg = { name: 'photo.jpg', type: 'image/jpeg', size: 160 * 1024 };
    window.__agImageCompressor = async () => smallJpg;

    const delivered = [];
    const rawBatch = [origPng];
    window.__agHandleImageFiles(rawBatch, f => delivered.push(f));
    assert.strictEqual(delivered.length, 0, 'Must not deliver before user choice');

    const modal = document.body.findByTestId('agy-img-compress-modal');
    assert.ok(modal, 'Modal should be mounted');
    await flush();
    const compressBtn = modal.findByTestId('agy-img-compress-upload');
    const origBtn = modal.findByTestId('agy-img-original-upload');
    assert.ok(compressBtn.textContent.includes('160 KB'), `Expected compressed size in "${compressBtn.textContent}"`);
    assert.ok(compressBtn.textContent.includes('-96%'), `Expected savings % in "${compressBtn.textContent}"`);
    assert.ok(origBtn.textContent.includes('4.00 MB'), `Expected original size in "${origBtn.textContent}"`);

    const revokedBefore = revokedUrls.length;
    origBtn.dispatchClick();
    assert.strictEqual(delivered.length, 1);
    assert.strictEqual(delivered[0], rawBatch, 'Original upload must deliver original batch untouched');
    assert.strictEqual(document.body.findByTestId('agy-img-compress-modal'), null);
    assert.ok(revokedUrls.length > revokedBefore, 'Preview blob URLs must be revoked on close');
  }

  // Test C: Compress & Upload in mixed batch compresses image and preserves PDF untouched
  {
    const origPng = { name: 'screen.png', type: 'image/png', size: 2 * 1024 * 1024 };
    const pdfFile = { name: 'spec.pdf', type: 'application/pdf', size: 300 * 1024 };
    const compressedJpg = { name: 'screen.jpg', type: 'image/jpeg', size: 120 * 1024 };
    window.__agImageCompressor = async () => compressedJpg;

    const delivered = [];
    window.__agHandleImageFiles([origPng, pdfFile], f => delivered.push(f));
    await flush();
    const modal = document.body.findByTestId('agy-img-compress-modal');
    modal.findByTestId('agy-img-compress-upload').dispatchClick();

    assert.strictEqual(delivered.length, 1);
    assert.strictEqual(delivered[0].length, 2);
    assert.strictEqual(delivered[0][0], compressedJpg);
    assert.strictEqual(delivered[0][1], pdfFile);
    assert.strictEqual(document.body.findByTestId('agy-img-compress-modal'), null);
  }

  // Test D: Clicking Compress & Upload while compression is still in-flight awaits then delivers once
  {
    const origPng = { name: 'slow.png', type: 'image/png', size: 3 * 1024 * 1024 };
    const compressedJpg = { name: 'slow.jpg', type: 'image/jpeg', size: 180 * 1024 };
    let resolveCompress;
    window.__agImageCompressor = () => new Promise(r => { resolveCompress = r; });

    const delivered = [];
    window.__agHandleImageFiles([origPng], f => delivered.push(f));
    const modal = document.body.findByTestId('agy-img-compress-modal');
    const compressBtn = modal.findByTestId('agy-img-compress-upload');
    const origBtn = modal.findByTestId('agy-img-original-upload');

    compressBtn.dispatchClick();
    assert.strictEqual(compressBtn.disabled, true);
    assert.strictEqual(origBtn.disabled, true);
    assert.strictEqual(delivered.length, 0);

    await flush();
    resolveCompress(compressedJpg);
    await flush();
    await flush();
    assert.strictEqual(delivered.length, 1);
    assert.strictEqual(delivered[0][0], compressedJpg);
    assert.strictEqual(document.body.findByTestId('agy-img-compress-modal'), null);
  }

  // Test E: When compressed blob is NOT smaller, keep original file
  {
    const tinyJpg = { name: 'tiny.jpg', type: 'image/jpeg', size: 40 * 1024 };
    const biggerJpg = { name: 'tiny.jpg', type: 'image/jpeg', size: 60 * 1024 };
    window.__agImageCompressor = async () => biggerJpg;

    const delivered = [];
    window.__agHandleImageFiles([tinyJpg], f => delivered.push(f));
    await flush();
    const modal = document.body.findByTestId('agy-img-compress-modal');
    const compressBtn = modal.findByTestId('agy-img-compress-upload');
    assert.ok(compressBtn.textContent.includes('已最优'), `Expected optimal label, got "${compressBtn.textContent}"`);
    compressBtn.dispatchClick();
    assert.strictEqual(delivered.length, 1);
    assert.strictEqual(delivered[0][0], tinyJpg);
  }

  // Test F: Cancel button & Escape close without delivering; overlapping selection cancels prior
  {
    const img1 = { name: 'a.png', type: 'image/png', size: 1024 * 1024 };
    let resolveSlow;
    window.__agImageCompressor = () => new Promise(r => { resolveSlow = r; });

    const delivered1 = [];
    window.__agHandleImageFiles([img1], f => delivered1.push(f));
    const modal1 = document.body.findByTestId('agy-img-compress-modal');
    modal1.findByTestId('agy-img-cancel-upload').dispatchClick();
    assert.strictEqual(document.body.findByTestId('agy-img-compress-modal'), null);
    await flush();
    resolveSlow({ name: 'a.jpg', type: 'image/jpeg', size: 100 * 1024 });
    await flush();
    assert.strictEqual(delivered1.length, 0);

    // Escape closes without delivering
    window.__agImageCompressor = async () => ({ name: 'a.jpg', type: 'image/jpeg', size: 100 * 1024 });
    const delivered2 = [];
    window.__agHandleImageFiles([img1], f => delivered2.push(f));
    assert.ok(document.body.findByTestId('agy-img-compress-modal'));
    document.dispatchKeydown('Escape');
    assert.strictEqual(document.body.findByTestId('agy-img-compress-modal'), null);
    assert.strictEqual(delivered2.length, 0);

    // Overlapping second open cancels first pending compress click
    let resolveFirst;
    window.__agImageCompressor = () => new Promise(r => { resolveFirst = r; });
    const staleDelivered = [];
    window.__agHandleImageFiles([img1], f => staleDelivered.push(f));
    document.body.findByTestId('agy-img-compress-upload').dispatchClick();

    const img2 = { name: 'b.png', type: 'image/png', size: 512 * 1024 };
    const freshDelivered = [];
    window.__agImageCompressor = async () => ({ name: 'b.jpg', type: 'image/jpeg', size: 50 * 1024 });
    window.__agHandleImageFiles([img2], f => freshDelivered.push(f));
    await flush();
    resolveFirst({ name: 'a.jpg', type: 'image/jpeg', size: 50 * 1024 });
    await flush();
    await flush();
    assert.strictEqual(staleDelivered.length, 0, 'Stale first prompt must never deliver after replacement');
    document.body.findByTestId('agy-img-original-upload').dispatchClick();
    assert.strictEqual(freshDelivered.length, 1);
    assert.strictEqual(freshDelivered[0][0], img2);
  }

  console.log('image-compress-prompt-test: PASS');
})().catch(err => {
  console.error(err);
  process.exit(1);
});
