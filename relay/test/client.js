const crypto = require('crypto');
const WebSocket = require('ws');
const b64u = b => b.toString('base64').replace(/\+/g,'-').replace(/\//g,'_').replace(/=+$/,'');
const unb64u = s => Buffer.from(s.replace(/-/g,'+').replace(/_/g,'/'), 'base64');
function kp(){
  const {publicKey, privateKey} = crypto.generateKeyPairSync('ed25519');
  const pub = publicKey.export({type:'spki',format:'der'}).slice(-32);
  return {privateKey, id: b64u(pub)};
}
const URL = 'ws://127.0.0.1:8787/ws?id=';
function connect(k){
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(URL + k.id);
    const log = [];
    ws.on('message', raw => {
      const m = JSON.parse(raw.toString());
      log.push(m);
      if (m.t === 'challenge') {
        const sig = crypto.sign(null, unb64u(m.n), k.privateKey);
        ws.send(JSON.stringify({t:'auth', id:k.id, sig: b64u(sig)}));
      }
      if (m.t === 'ready') resolve({ws, log});
      if (m.t === 'error') reject(new Error('auth error ' + m.m));
    });
    ws.on('error', reject);
    setTimeout(() => reject(new Error('timeout waiting ready')), 8000);
  });
}
const wait = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  const A = kp(), B = kp();
  const a = await connect(A);
  console.log('A ready:', a.log.some(m => m.t === 'ready'));
  const b = await connect(B);
  console.log('B ready:', b.log.some(m => m.t === 'ready'));

  a.ws.send(JSON.stringify({t:'send', to: B.id, e:{id:'m1', ct:'ciphertext-one'}}));
  await wait(600);
  const got1 = b.log.filter(m => m.t === 'env');
  console.log('B got while online:', got1.length, JSON.stringify(got1[0] || null));
  console.log('A saw sent/presence:', JSON.stringify(a.log.filter(m => m.t === 'sent' || m.t === 'presence')));

  b.ws.send(JSON.stringify({t:'got', ids:['m1']}));
  b.ws.close();
  await wait(500);

  a.ws.send(JSON.stringify({t:'send', to: B.id, e:{id:'m2', ct:'ciphertext-two'}}));
  await wait(600);
  const b2 = await connect(B);
  await wait(700);
  const queued = b2.log.filter(m => m.t === 'env');
  console.log('B got on reconnect (queued):', queued.length, JSON.stringify(queued[0] || null));
  b2.ws.send(JSON.stringify({t:'got', ids:['m2']}));
  await wait(300);
  b2.ws.close();

  const b3 = await connect(B);
  await wait(600);
  console.log('after ack, nothing redelivered:', b3.log.filter(m => m.t === 'env').length);
  b3.ws.close(); a.ws.close();
  process.exit(0);
})().catch(e => { console.log('FAIL', e.message); process.exit(1); });
