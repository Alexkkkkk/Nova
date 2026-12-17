import http from 'node:http';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

const port = Number(process.env.NOVA_RELAY_PORT || 8787);
const dbPath = process.env.NOVA_RELAY_DB || path.resolve('nova-network.json');
const maxBody = 256 * 1024;
const state = loadState();

function loadState() {
  try { return JSON.parse(fs.readFileSync(dbPath, 'utf8')); }
  catch { return { devices: {}, networks: {}, events: [], acks: {} }; }
}
function saveState() {
  fs.mkdirSync(path.dirname(dbPath), { recursive: true });
  const tmp = `${dbPath}.tmp`;
  fs.writeFileSync(tmp, JSON.stringify(state));
  fs.renameSync(tmp, dbPath);
}
function json(res, status, body) {
  res.writeHead(status, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
  res.end(JSON.stringify(body));
}
function readBody(req) {
  return new Promise((resolve, reject) => {
    let data = '';
    req.on('data', chunk => { data += chunk; if (data.length > maxBody) reject(new Error('body too large')); });
    req.on('end', () => { try { resolve(JSON.parse(data || '{}')); } catch { reject(new Error('invalid json')); } });
    req.on('error', reject);
  });
}
function id() { return crypto.randomUUID(); }
function validId(value) { return typeof value === 'string' && /^[A-Za-z0-9._:-]{1,160}$/.test(value); }
function bearer(req) { return (req.headers.authorization || '').replace(/^Bearer\s+/i, '').trim(); }
function requireDevice(req, deviceId) {
  const token = bearer(req);
  return validId(deviceId) && state.devices[deviceId]?.token === token;
}
function cleanup() {
  const cutoff = Date.now() - 30 * 24 * 60 * 60 * 1000;
  state.events = state.events.filter(e => e.createdAt > cutoff && !state.acks[e.eventId]);
  saveState();
}

const server = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
    if (req.method === 'GET' && url.pathname === '/health') return json(res, 200, { ok: true, service: 'nova-network-relay', events: state.events.length });

    if (req.method === 'POST' && url.pathname === '/v1/devices/register') {
      const body = await readBody(req);
      if (!validId(body.deviceId)) return json(res, 400, { error: 'invalid deviceId' });
      const token = crypto.randomBytes(32).toString('base64url');
      state.devices[body.deviceId] = { token, createdAt: Date.now(), label: String(body.label || '').slice(0, 80) };
      saveState();
      return json(res, 201, { deviceId: body.deviceId, token });
    }

    if (req.method === 'POST' && url.pathname === '/v1/networks') {
      const body = await readBody(req);
      if (!requireDevice(req, body.deviceId)) return json(res, 401, { error: 'unauthorized device' });
      const networkId = id();
      const inviteCode = crypto.randomBytes(12).toString('base64url');
      state.networks[networkId] = { networkId, type: body.type === 'public' ? 'public' : 'private', inviteHash: crypto.createHash('sha256').update(inviteCode).digest('hex'), members: { [body.deviceId]: Date.now() } };
      saveState();
      return json(res, 201, { networkId, inviteCode, type: state.networks[networkId].type });
    }

    if (req.method === 'POST' && url.pathname === '/v1/networks/join') {
      const body = await readBody(req);
      if (!requireDevice(req, body.deviceId) || !validId(body.networkId) || typeof body.inviteCode !== 'string') return json(res, 401, { error: 'unauthorized or invalid request' });
      const network = state.networks[body.networkId];
      const hash = crypto.createHash('sha256').update(body.inviteCode).digest('hex');
      if (!network || network.inviteHash !== hash) return json(res, 403, { error: 'invalid invite' });
      network.members[body.deviceId] = Date.now(); saveState();
      return json(res, 200, { networkId: body.networkId, joined: true });
    }

    if (req.method === 'POST' && url.pathname === '/v1/events') {
      const body = await readBody(req);
      const network = state.networks[body.networkId];
      if (!requireDevice(req, body.senderDeviceId) || !network?.members[body.senderDeviceId]) return json(res, 403, { error: 'not a network member' });
      if (!validId(body.eventId) || !['memory', 'training_example', 'message'].includes(body.kind) || typeof body.ciphertext !== 'string' || typeof body.nonce !== 'string') return json(res, 400, { error: 'invalid encrypted event' });
      if (body.ciphertext.length > maxBody) return json(res, 413, { error: 'event too large' });
      if (state.events.some(e => e.eventId === body.eventId)) return json(res, 200, { accepted: true, duplicate: true });
      state.events.push({ eventId: body.eventId, networkId: body.networkId, senderDeviceId: body.senderDeviceId, kind: body.kind, ciphertext: body.ciphertext, nonce: body.nonce, createdAt: Number(body.createdAt) || Date.now() });
      saveState(); return json(res, 201, { accepted: true });
    }

    if (req.method === 'GET' && url.pathname === '/v1/events') {
      const deviceId = url.searchParams.get('deviceId');
      const networkId = url.searchParams.get('networkId');
      if (!requireDevice(req, deviceId)) return json(res, 401, { error: 'unauthorized device' });
      const network = state.networks[networkId];
      if (!network?.members[deviceId]) return json(res, 403, { error: 'not a network member' });
      const after = Number(url.searchParams.get('after') || 0);
      const events = state.events.filter(e => e.networkId === networkId && e.createdAt > after && e.senderDeviceId !== deviceId && !state.acks[`${deviceId}:${e.eventId}`]).slice(-100);
      return json(res, 200, { events, cursor: events.at(-1)?.createdAt || after });
    }

    if (req.method === 'POST' && url.pathname === '/v1/events/ack') {
      const body = await readBody(req);
      if (!requireDevice(req, body.deviceId) || !validId(body.eventId)) return json(res, 401, { error: 'unauthorized request' });
      state.acks[`${body.deviceId}:${body.eventId}`] = Date.now(); saveState(); return json(res, 200, { acknowledged: true });
    }

    return json(res, 404, { error: 'not found' });
  } catch (error) {
    return json(res, error.message === 'body too large' ? 413 : 400, { error: error.message || 'request failed' });
  }
});

setInterval(cleanup, 60 * 60 * 1000).unref();
server.listen(port, '0.0.0.0', () => console.log(`Nova Network relay listening on :${port}`));
