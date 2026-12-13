import { packageApp } from './generate.mjs';
import https from 'node:https';
import { randomBytes, createHash, timingSafeEqual } from 'node:crypto';
import { readFile, writeFile, mkdir } from 'node:fs/promises';
import path from 'node:path';
import selfsigned from 'selfsigned';
import { WebSocketServer } from 'ws';

export async function createPublisher({ directory, port = 9443, host = '0.0.0.0', advertisedHost = 'localhost', generate, onStatus = () => {} }) {
  await mkdir(directory, { recursive: true, mode: 0o700 });
  let identity;
  try { identity = JSON.parse(await readFile(path.join(directory, 'identity.json'), 'utf8')); }
  catch (e) {
    if (e.code !== 'ENOENT') throw e;
    const pair = selfsigned.generate([{ name: 'commonName', value: 'PocketSubstrate publisher' }], { days: 365, keySize: 2048, algorithm: 'sha256' });
    identity = { key: pair.private, cert: pair.cert };
    await writeFile(path.join(directory, 'identity.json'), JSON.stringify(identity), { mode: 0o600, flag: 'wx' });
  }
  let clients;
  try { clients = JSON.parse(await readFile(path.join(directory, 'clients.json'), 'utf8')); } catch (e) { if (e.code !== 'ENOENT') throw e; clients = []; }
  const tokenHash = token => createHash('sha256').update(token).digest('hex');
  const valid = token => typeof token === 'string' && clients.includes(tokenHash(token));
  const secret = randomBytes(32).toString('hex'), expires = Date.now() + 5 * 60_000;
  let paired = false, latest;
  // Only the phone paired during this Studio run can spend API credits.
  let studioClient;
  const draft = { state: 'idle' };
  const sockets = new WebSocketServer({ noServer: true, maxPayload: 65536 });
  const server = https.createServer(identity, async (req, res) => {
    if (req.method !== 'POST' || req.url !== '/pair') { res.writeHead(404).end(); return; }
    const auth = req.headers.authorization?.replace(/^Bearer /, '') || '';
    if (paired || Date.now() > expires || !/^[a-f0-9]{64}$/.test(auth) || !timingSafeEqual(Buffer.from(auth), Buffer.from(secret))) { res.writeHead(401).end(); return; }
    paired = true;
    try {
      const token = randomBytes(32).toString('hex');
      if (generate) studioClient = tokenHash(token);
      else {
        clients.push(tokenHash(token));
        await writeFile(path.join(directory, 'clients.json'), JSON.stringify(clients), { mode: 0o600 });
      }
      res.writeHead(200, { 'content-type': 'application/json' }).end(JSON.stringify({ protocol: 1, token }));
    } catch { res.writeHead(500).end(); }
  });
  server.on('upgrade', (req, socket, head) => {
    const token = req.headers.authorization?.replace(/^Bearer /, '');
    if (req.url !== '/session' || (generate ? !token || tokenHash(token) !== studioClient : !valid(token))) { socket.write('HTTP/1.1 401 Unauthorized\r\nConnection: close\r\n\r\n'); socket.destroy(); return; }
    sockets.handleUpgrade(req, socket, head, ws => sockets.emit('connection', ws, req));
  });
  function sendState(ws) {
    if (ws.readyState === 1) ws.send(JSON.stringify({ protocol: 1, type: 'studio', state: draft.state,
      name: draft.source?.name, appId: draft.id, detail: draft.detail }));
  }
  function announce(state, detail = '') {
    draft.state = state;
    draft.detail = detail;
    for (const peer of sockets.clients) sendState(peer);
  }
  async function run(msg) {
    if (msg.type === 'cancel') {
      if (draft.job) {
        draft.job.abort();
        draft.job = null;
        announce('cancelled');
      }
      return;
    }
    if (draft.job || msg.type !== 'generate') return;
    if (typeof msg.prompt !== 'string' || !msg.prompt.trim() || msg.prompt.length > 2000 ||
        (msg.edit && (!draft.source || msg.edit !== draft.id))) {
      announce('failed', 'Check the prompt and selected app.');
      return;
    }
    const job = draft.job = new AbortController();
    const id = msg.edit || 'studio-' + randomBytes(8).toString('hex');
    announce('generating');
    try {
      const source = await generate({ prompt: msg.prompt, previous: msg.edit ? draft.source : undefined,
        signal: AbortSignal.any([job.signal, AbortSignal.timeout(180000)]) });
      if (draft.job !== job) return;
      const bundle = packageApp(id, source);
      draft.source = source;
      draft.id = id;
      latest = bundle;
      for (const peer of sockets.clients) if (peer.readyState === 1) peer.send(JSON.stringify(bundle));
      announce('sent');
    } catch (err) {
      if (draft.job === job) announce('failed', /^OpenAI HTTP \d+$/.test(err.message) ? err.message :
        'Generation failed. Check the endpoint or try a smaller app.');
    } finally {
      if (draft.job === job) draft.job = null;
    }
  }
  sockets.on('connection', ws => {
    ws.send(JSON.stringify({ protocol: 1, type: 'hello' }));
    if (generate) sendState(ws);
    if (latest) ws.send(JSON.stringify(latest));
    ws.on('message', data => {
      try { const msg = JSON.parse(data.toString()); if (generate && msg.protocol === 1 && ['generate','cancel'].includes(msg.type)) void run(msg);
        else if (['status', 'diagnostic'].includes(msg.type)) { console.log(JSON.stringify(msg)); onStatus(msg); } } catch { ws.close(1008); }
    });
    ws.on('error', () => {});
  });
  await new Promise((resolve, reject) => { server.once('error', reject); server.listen(port, host, resolve); });
  const { X509Certificate } = await import('node:crypto');
  const fingerprint = createHash('sha256').update(new X509Certificate(identity.cert).raw).digest('hex');
  const actualPort = server.address().port;
  const pairing = `pocketsubstrate://pair?endpoint=${encodeURIComponent(`https://${advertisedHost}:${actualPort}`)}&fingerprint=${fingerprint}&secret=${secret}`;
  return {
    pairing, port: actualPort, fingerprint, cert: identity.cert,
    publish(envelope) { latest = envelope; for (const ws of sockets.clients) if (ws.readyState === 1) ws.send(JSON.stringify(envelope)); },
    async close() { draft.job?.abort(); draft.job = null; for (const ws of sockets.clients) ws.terminate(); sockets.close(); await new Promise(resolve => server.close(resolve)); }
  };
}
