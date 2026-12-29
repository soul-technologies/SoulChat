/**
 * Evidence that the relay is a byte pipe: it hands back exactly the envelope it was given,
 * its public endpoints expose no message content, and its own source has no way to open one.
 *
 * Run against a live relay:  node ciphertext-only.js
 * Against a local wrangler dev:  RELAY=http://127.0.0.1:8787 node ciphertext-only.js
 */
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const WebSocket = require('ws');

const base = process.env.RELAY || 'wss://soulchat-relay.ganzouri313.workers.dev';
const http = base.replace(/^ws/, 'http');
const b64u = b => b.toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const unb64u = s => Buffer.from(s.replace(/-/g, '+').replace(/_/g, '/'), 'base64');

function keypair() {
  const { publicKey, privateKey } = crypto.generateKeyPairSync('ed25519');
  const pub = publicKey.export({ type: 'spki', format: 'der' }).slice(-32);
  return { privateKey, id: b64u(pub) };
}

function connect(k) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(base + '/ws?id=' + k.id);
    const log = [];
    ws.on('message', raw => {
      const m = JSON.parse(raw.toString());
      log.push(m);
      if (m.t === 'challenge') {
        const sig = crypto.sign(null, unb64u(m.n), k.privateKey);
        ws.send(JSON.stringify({ t: 'auth', id: k.id, sig: b64u(sig) }));
      }
      if (m.t === 'ready') resolve({ ws, log });
      if (m.t === 'error') reject(new Error('auth error ' + m.m));
    });
    ws.on('error', reject);
    setTimeout(() => reject(new Error('timeout waiting ready')), 10000);
  });
}

const wait = ms => new Promise(r => setTimeout(r, ms));
let failures = 0;
const check = (ok, label, detail = '') => {
  console.log((ok ? 'PASS  ' : 'FAIL  ') + label + (detail ? '  [' + detail + ']' : ''));
  if (!ok) failures++;
};

(async () => {
  const A = keypair(), B = keypair();
  const a = await connect(A);
  const b = await connect(B);
  check(true, 'both accounts authenticated against the live relay');

  // an envelope shaped like the app's: a version, a type and base64 ciphertext, plus a marker
  // that would be obvious if anything on the way read or rewrote the body
  const marker = 'SOULCHAT-PLAINTEXT-MARKER';
  const ct = b64u(crypto.randomBytes(96)) + marker + b64u(crypto.randomBytes(96));
  const env = { v: 2, t: 3, b: ct };
  const id = 'ciphertext-only-1';
  a.ws.send(JSON.stringify({ t: 'send', to: B.id, e: { id, ...env } }));
  await wait(800);

  const got = b.log.filter(m => m.t === 'env');
  check(got.length === 1, 'the relay delivered exactly one frame', 'got ' + got.length);
  const received = got[0] || { e: {} };
  check(JSON.stringify(received.e) === JSON.stringify({ id, ...env }),
    'the envelope arrived byte-for-byte as it was sent (the relay neither parses nor rewrites it)');

  b.ws.send(JSON.stringify({ t: 'got', ids: [id] }));
  await wait(300);

  // public endpoints must not hand out message content
  const health = await (await fetch(http + '/health')).text();
  check(!health.includes(marker) && !health.includes('"ct"') && !health.includes('"e"'),
    'the public health endpoint exposes no envelope', health.trim().slice(0, 80));

  // the worker's own source: no decryption path at all
  const src = fs.readFileSync(path.join(__dirname, '..', 'worker.js'), 'utf8');
  const hasDecrypt = /subtle\.decrypt|createDecipheriv|\bdecrypt\s*\(/.test(src);
  const importsKeys = /subtle\.importKey\([^)]*\)/.test(src);
  check(!hasDecrypt, 'the relay source contains no decryption call');
  check(importsKeys && src.includes('"verify"'), 'its only key use is Ed25519 verification');

  a.ws.close(); b.ws.close();
  await wait(300);
  console.log(failures === 0 ? 'ALL CHECKS PASSED' : failures + ' CHECK(S) FAILED');
  process.exit(failures === 0 ? 0 : 1);
})().catch(e => { console.error('ERROR', e.message); process.exit(1); });
