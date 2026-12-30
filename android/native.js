// Gives the page the same Bluetooth functions a desktop browser has, backed by the Android app.
{
  const calls = new Map(); let n = 0, notify = null, gone = null;
  const call = (m, a = {}) => new Promise((ok, no) => { calls.set(++n, [ok, no]); HatNative.call(n, m, JSON.stringify(a)); });
  const hex = b => [...new Uint8Array(b.buffer || b)].map(v => v.toString(16).padStart(2, '0')).join('');
  window.__hatCb = (id, ok, v) => { const c = calls.get(id); if (!c) return; calls.delete(id); ok ? c[0](v) : c[1](Object.assign(new Error(v), { name: v === 'cancelled' ? 'NotFoundError' : 'NetworkError' })); };
  window.__hatEvent = (kind, v) => { if (kind === 'gone') { gone?.(); return; } if (kind === 'note') notify?.({ target: { value: new DataView(Uint8Array.from(v.match(/../g) || [], h => parseInt(h, 16)).buffer) } }); };
  const make = (address, name) => {
    const gatt = {
      connected: false, dropped: null,
      async connect() {
        const found = JSON.parse(await call('connect', { address })); gatt.connected = true;
        const chars = {};
        for (const [k, p] of Object.entries(found)) chars[k] = {
          properties: p, addEventListener(_, f) { notify = f; }, startNotifications: () => call('notify', {}),
          writeValueWithResponse: d => call('write', { c: k, d: hex(d), ack: true }),
          writeValueWithoutResponse: d => call('write', { c: k, d: hex(d), ack: false }) };
        return { getPrimaryService: async () => ({ getCharacteristic: async u => { const c = chars[u.slice(-2)]; if (!c) throw new Error('This is not a Magic Display device'); return c; } }) };
      },
      disconnect() { const was = gatt.connected; gatt.connected = false; call('disconnect').catch(() => {}); if (was) gatt.dropped?.(); } };
    gone = () => { if (gatt.connected) { gatt.connected = false; gatt.dropped?.(); } };
    return { id: address, name, gatt, addEventListener(_, f) { gatt.dropped = f; } };
  };
  Object.defineProperty(navigator, 'bluetooth', { configurable: true, value: { requestDevice: async o => { const d = JSON.parse(await call('pick', { all: !!o.acceptAllDevices })); return make(d.address, d.name); } } });
  window.hatApp = { known: make };
  for (const m of ['idle', 'keys', 'padSettings', 'padStatus', 'pocket', 'rumble', 'save', 'wiiPair', 'wiiStop', 'wiiFind', 'wiiMotion', 'wiiState', 'bluetooth']) hatApp[m] = a => call(m, a).catch(() => {});
}
