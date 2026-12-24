/*
 * Trakorama - most za aplikacijo Android.
 * WebView nima Web Bluetooth in govora; tu ju zgradimo nad AndroidBle in AndroidTts (Java),
 * tako da trakorama.html ostane enak kot v Chromu.
 */
(function () {
  'use strict';
  if (!window.AndroidBle) return;
  try { if (AndroidBle.setLang) AndroidBle.setLang(localStorage.getItem('domyos-trail:lang') || 'en'); } catch (_) {}

  var ALIAS = {
    heart_rate: '0000180d-0000-1000-8000-00805f9b34fb',
    heart_rate_measurement: '00002a37-0000-1000-8000-00805f9b34fb',
  };
  function uu(x) {
    if (typeof x === 'number') return ('0000' + x.toString(16)).slice(-4).padStart(8, '0') + '-0000-1000-8000-00805f9b34fb';
    return ALIAS[x] || String(x).toLowerCase();
  }
  function err(name, msg) { var e = new Error(msg || name); e.name = name || 'NetworkError'; return e; }
  function toHex(u8) { var s = ''; for (var i = 0; i < u8.length; i++) s += (u8[i] < 16 ? '0' : '') + u8[i].toString(16); return s; }
  function fromHex(h) { var b = new Uint8Array(h.length / 2); for (var i = 0; i < b.length; i++) b[i] = parseInt(h.substr(2 * i, 2), 16); return b; }

  var seq = 0, pend = new Map(), devices = new Map(), chars = new Map();
  function call(fn) {
    var args = Array.prototype.slice.call(arguments, 1);
    return new Promise(function (res, rej) {
      var id = 'c' + (++seq);
      pend.set(id, { res: res, rej: rej });
      try { AndroidBle[fn].apply(AndroidBle, [id].concat(args)); }
      catch (e) { pend.delete(id); rej(err('NetworkError', String(e && e.message || e))); }
    });
  }

  window.__ble = {
    _res: function (id, ok, data) {
      var p = pend.get(id); if (!p) return; pend.delete(id);
      if (ok) p.res(data); else p.rej(err(data && data.name, data && data.message));
    },
    _notify: function (devId, ch, hex) {
      var c = chars.get(devId + '|' + ch); if (!c) return;
      var b = fromHex(hex);
      c.value = new DataView(b.buffer);
      c.dispatchEvent(new Event('characteristicvaluechanged'));
    },
    _disc: function (devId) {
      var d = devices.get(devId); if (!d) return;
      d.gatt.connected = false;
      d.dispatchEvent(new Event('gattserverdisconnected'));
    },
  };

  class Characteristic extends EventTarget {
    constructor(dev, svc, uuid, props) {
      super();
      this.service = { uuid: svc, device: dev }; this.uuid = uuid; this.value = null; this._dev = dev;
      this.properties = { notify: !!(props & 16), indicate: !!(props & 32), write: !!(props & 8), writeWithoutResponse: !!(props & 4), read: !!(props & 2) };
      chars.set(dev.id + '|' + uuid, this);                               // obvestila gredo zadnjemu (po ponovni povezavi nov objekt)
    }
    startNotifications() { var self = this; return call('startNotify', this._dev.id, this.service.uuid, this.uuid).then(function () { return self; }); }
    stopNotifications() { return Promise.resolve(this); }
    _write(data, withResponse) {
      var u8 = data instanceof ArrayBuffer ? new Uint8Array(data) : new Uint8Array(data.buffer, data.byteOffset || 0, data.byteLength);
      return call('write', this._dev.id, this.service.uuid, this.uuid, toHex(u8), !!withResponse).then(function () {});
    }
    writeValueWithResponse(d) { return this._write(d, true); }
    writeValueWithoutResponse(d) { return this._write(d, false); }
    writeValue(d) { return this._write(d, true); }
  }

  class Service {
    constructor(dev, uuid) { this.device = dev; this.uuid = uuid; this.isPrimary = true; }
    getCharacteristic(c) {
      var u = uu(c), p = AndroidBle.charProps(this.device.id, this.uuid, u);
      if (p < 0) return Promise.reject(err('NotFoundError', 'Karakteristika ' + u + ' ni najdena'));
      return Promise.resolve(new Characteristic(this.device, this.uuid, u, p));
    }
  }

  class Server {
    constructor(dev) { this.device = dev; this.connected = false; }
    connect() { var self = this; return call('connect', this.device.id).then(function () { self.connected = true; return self; }); }
    disconnect() { this.connected = false; try { AndroidBle.disconnect(this.device.id); } catch (_) {} }
    getPrimaryService(s) {
      var u = uu(s);
      return AndroidBle.hasService(this.device.id, u) ? Promise.resolve(new Service(this.device, u)) : Promise.reject(err('NotFoundError', 'Storitev ' + u + ' ni najdena'));
    }
  }

  class Device extends EventTarget {
    constructor(id, name) { super(); this.id = id; this.name = name || ''; this.gatt = new Server(this); devices.set(id, this); }
  }
  function dev(id, name) { var d = devices.get(id); if (d) { if (name) d.name = name; return d; } return new Device(id, name); }

  var bluetooth = {
    requestDevice: function (opts) {
      opts = opts || {};
      var o = {
        acceptAllDevices: !!opts.acceptAllDevices,
        filters: (opts.filters || []).map(function (f) {
          return { namePrefix: f.namePrefix || null, name: f.name || null, services: (f.services || []).map(uu) };
        }),
      };
      return call('requestDevice', JSON.stringify(o)).then(function (d) { return dev(d.id, d.name); });
    },
    getDevices: function () {
      try { return Promise.resolve(JSON.parse(AndroidBle.getDevices()).map(function (d) { return dev(d.id, d.name); })); }
      catch (_) { return Promise.resolve([]); }
    },
    getAvailability: function () { return Promise.resolve(true); },
  };
  try { Object.defineProperty(navigator, 'bluetooth', { value: bluetooth, configurable: true }); } catch (_) { navigator.bluetooth = bluetooth; }

  // ---------- govor
  if (window.AndroidTts) {
    var Utt = function (t) { this.text = String(t == null ? '' : t); this.lang = 'en-US'; this.rate = 1; this.pitch = 1; this.volume = 1; };
    var synth = {
      speaking: false, pending: false, paused: false,
      speak: function (u) { try { AndroidTts.speak(String(u.text || ''), String(u.lang || 'en-US'), +u.rate || 1); } catch (_) {} },
      cancel: function () { try { AndroidTts.cancel(); } catch (_) {} },
      pause: function () {}, resume: function () {}, getVoices: function () { return []; },
      addEventListener: function () {}, removeEventListener: function () {},
    };
    try { Object.defineProperty(window, 'SpeechSynthesisUtterance', { value: Utt, configurable: true, writable: true }); } catch (_) { window.SpeechSynthesisUtterance = Utt; }
    try { Object.defineProperty(window, 'speechSynthesis', { value: synth, configurable: true, writable: true }); } catch (_) { window.speechSynthesis = synth; }
  }

  // ---------- video: aplikacija si zapomni datoteko in jo predvaja neposredno z ključa/mape
  if (window.AndroidApp && AndroidApp.pickMedia) {
    var aseq = 0, apend = new Map();
    window.__app = { _res: function (id, ok, data) { var p = apend.get(id); if (!p) return; apend.delete(id); if (ok) p.res(data); else p.rej(err(data && data.name, data && data.message)); } };
    window.AndroidMedia = {
      pick: function (kind, lang) {
        return new Promise(function (res, rej) {
          var id = 'm' + (++aseq); apend.set(id, { res: res, rej: rej });
          try { AndroidApp.pickMedia(id, kind || 'video', lang || 'en'); } catch (e) { apend.delete(id); rej(e); }
        });
      },
      url: function (uri) {                                                // lokalni strežnik (zanesljivo); rezerva: prestrezanje zahtev
        var base = ''; try { base = AndroidApp.mediaBase ? AndroidApp.mediaBase() : ''; } catch (_) {}
        return (base || '/__media?u=') + encodeURIComponent(uri);
      },
      ok: function (uri) { try { return !!AndroidApp.mediaOk(uri); } catch (_) { return false; } },
    };
  }

  // ---------- »Zapri aplikacijo« zapre aplikacijo
  window.close = function () { try { AndroidApp.exit(); } catch (_) {} };
})();
