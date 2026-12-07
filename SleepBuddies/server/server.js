// SleepBuddies server - zero dependencies. Run: node server.js
const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const PORT = process.env.PORT || 3000;
const DATA_FILE = process.env.DATA_FILE || path.join(__dirname, 'data.json');

function hash(pw, salt) {
  return crypto.scryptSync(pw, salt, 32).toString('hex');
}

function seedUser(name, display, emoji, pw) {
  const salt = crypto.randomBytes(8).toString('hex');
  return { username: name, display, emoji, salt, hash: hash(pw, salt) };
}

function load() {
  try {
    return JSON.parse(fs.readFileSync(DATA_FILE, 'utf8'));
  } catch (e) {
    const db = {
      users: [
        seedUser('robert', 'Robert', '🐻', 'robert1'),
        seedUser('ana', 'Ana', '🦊', 'ana1'),
      ],
      friends: [['robert', 'ana']], // friends automatically
      sleep: [], // {username, date, bedtime, wake, quality, note, minutes}
      tokens: {},
    };
    save(db);
    return db;
  }
}
function save(db) {
  fs.writeFileSync(DATA_FILE, JSON.stringify(db, null, 2));
}
let db = load();

function minutesBetween(bed, wake) {
  const [bh, bm] = bed.split(':').map(Number);
  const [wh, wm] = wake.split(':').map(Number);
  let m = (wh * 60 + wm) - (bh * 60 + bm);
  if (m <= 0) m += 24 * 60;
  return m;
}

function friendsOf(u) {
  return db.friends.filter(p => p.includes(u)).map(p => p.find(x => x !== u));
}

function sleepFor(u, limit = 7) {
  return db.sleep
    .filter(s => s.username === u)
    .sort((a, b) => b.date.localeCompare(a.date))
    .slice(0, limit);
}

function send(res, code, body) {
  res.writeHead(code, {
    'Content-Type': 'application/json',
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Headers': 'Content-Type, Authorization',
    'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
  });
  res.end(JSON.stringify(body));
}

function readBody(req) {
  return new Promise(resolve => {
    let d = '';
    req.on('data', c => { d += c; if (d.length > 1e5) req.destroy(); });
    req.on('end', () => { try { resolve(JSON.parse(d || '{}')); } catch { resolve({}); } });
  });
}

const server = http.createServer(async (req, res) => {
  if (req.method === 'OPTIONS') return send(res, 204, {});
  const url = new URL(req.url, 'http://x');
  const auth = (req.headers.authorization || '').replace('Bearer ', '');
  const me = db.tokens[auth];

  if (url.pathname === '/health') return send(res, 200, { ok: true });

  if (url.pathname === '/login' && req.method === 'POST') {
    const { username, password } = await readBody(req);
    const u = db.users.find(x => x.username === String(username || '').toLowerCase().trim());
    if (!u || hash(String(password || ''), u.salt) !== u.hash) {
      return send(res, 401, { error: 'Wrong username or password' });
    }
    const token = crypto.randomBytes(24).toString('hex');
    db.tokens[token] = u.username;
    save(db);
    return send(res, 200, { token, username: u.username, display: u.display, emoji: u.emoji });
  }

  if (!me) return send(res, 401, { error: 'Not logged in' });

  if (url.pathname === '/sleep' && req.method === 'POST') {
    const b = await readBody(req);
    const ok = /^\d{4}-\d{2}-\d{2}$/.test(b.date) && /^\d{2}:\d{2}$/.test(b.bedtime) && /^\d{2}:\d{2}$/.test(b.wake);
    if (!ok) return send(res, 400, { error: 'Invalid date or times' });
    const quality = Math.min(5, Math.max(1, parseInt(b.quality, 10) || 3));
    const entry = {
      username: me, date: b.date, bedtime: b.bedtime, wake: b.wake, quality,
      note: String(b.note || '').slice(0, 120),
      minutes: minutesBetween(b.bedtime, b.wake),
    };
    db.sleep = db.sleep.filter(s => !(s.username === me && s.date === b.date));
    db.sleep.push(entry);
    save(db);
    return send(res, 200, entry);
  }

  if (url.pathname === '/me' && req.method === 'GET') {
    return send(res, 200, { username: me, sleep: sleepFor(me, 14) });
  }

  if (url.pathname === '/friends' && req.method === 'GET') {
    const list = friendsOf(me).map(f => {
      const u = db.users.find(x => x.username === f);
      return { username: f, display: u.display, emoji: u.emoji, sleep: sleepFor(f, 7) };
    });
    return send(res, 200, list);
  }

  send(res, 404, { error: 'Not found' });
});

server.listen(PORT, () => console.log('SleepBuddies server on port ' + PORT));
