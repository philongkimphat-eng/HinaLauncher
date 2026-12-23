(function (global) {
  'use strict';

  const te = new TextEncoder();
  const td = new TextDecoder('utf-8');

  function concat(chunks) {
    let total = 0;
    for (let i = 0; i < chunks.length; i++) total += chunks[i].length;
    const out = new Uint8Array(total);
    let offset = 0;
    for (let i = 0; i < chunks.length; i++) {
      out.set(chunks[i], offset);
      offset += chunks[i].length;
    }
    return out;
  }

  function encodeVarLen(len) {
    const out = [];
    let x = len;
    do {
      let b = x % 128;
      x = Math.floor(x / 128);
      if (x > 0) b |= 0x80;
      out.push(b);
    } while (x > 0);
    return new Uint8Array(out);
  }

  function decodeVarLen(buf, offset) {
    let multiplier = 1;
    let value = 0;
    let pos = offset;
    while (true) {
      if (pos >= buf.length) return null;
      const byte = buf[pos++];
      value += (byte & 0x7f) * multiplier;
      if ((byte & 0x80) === 0) return { value: value, next: pos };
      multiplier *= 128;
      if (multiplier > 128 * 128 * 128) {
        throw new Error('MQTT remaining length khong hop le');
      }
    }
  }

  function encodeStr(str) {
    const b = te.encode(String(str));
    const out = new Uint8Array(2 + b.length);
    out[0] = (b.length >> 8) & 0xff;
    out[1] = b.length & 0xff;
    out.set(b, 2);
    return out;
  }

  function buildPacket(typeAndFlags, body) {
    const lenBytes = encodeVarLen(body.length);
    const out = new Uint8Array(1 + lenBytes.length + body.length);
    out[0] = typeAndFlags;
    out.set(lenBytes, 1);
    out.set(body, 1 + lenBytes.length);
    return out;
  }

  function randomClientId() {
    const chars = 'abcdefghijklmnopqrstuvwxyz0123456789';
    let s = 'hina_';
    for (let i = 0; i < 12; i++) {
      s += chars.charAt(Math.floor(Math.random() * chars.length));
    }
    return s;
  }

  class MqttWssAdapter {
    constructor(opts) {
      const o = opts || {};
      this.brokerUrl = o.brokerUrl || 'wss://broker.emqx.io:8084/mqtt';
      this.topicPrefix = o.topicPrefix || 'hinalauncher/bg/v1';
      this.ws = null;
      this.rxBuf = new Uint8Array(0);
      this.activeTopic = null;
      this.connected = false;
      this.manualClose = false;
      this.pktId = 1;
      this.pingTimer = null;
      this.retryTimer = null;
      this.retryMs = 1200;
      this.hasConnectedOnce = false;

      this.onMessage = null;
      this.onStatus = null;
      this.onReconnect = null;
    }

    _topicFor(gameId, roomCode) {
      const g = String(gameId || '').replace(/[^a-z0-9_-]/gi, '').toLowerCase();
      const r = String(roomCode || '').replace(/[^A-Z0-9]/gi, '').toUpperCase();
      return this.topicPrefix + '/' + g + '/' + r;
    }

    _nextId() {
      const id = this.pktId;
      this.pktId = (this.pktId % 65535) + 1;
      return id;
    }

    _emitStatus(status, detail) {
      if (typeof this.onStatus === 'function') this.onStatus(status, detail || '');
    }

    connect(gameId, roomCode) {
      this.disconnect();
      this.manualClose = false;
      this.hasConnectedOnce = false;
      this.retryMs = 1200;
      this.activeTopic = this._topicFor(gameId, roomCode);
      this._openSocket();
    }

    _openSocket() {
      if (this.manualClose || !this.activeTopic) return;
      this._emitStatus('connecting');

      let ws;
      try {
        ws = new WebSocket(this.brokerUrl, ['mqtt']);
      } catch (e) {
        this._scheduleReconnect(String(e && e.message || e));
        return;
      }
      ws.binaryType = 'arraybuffer';
      this.ws = ws;
      this.rxBuf = new Uint8Array(0);

      ws.onopen = () => {
        if (this.ws !== ws) return;
        const header = concat([
          encodeStr('MQTT'),
          new Uint8Array([0x04, 0x02, 0x00, 0x1e]) // MQTT 3.1.1, Clean Session, KeepAlive 30s
        ]);
        const payload = encodeStr(randomClientId());
        ws.send(buildPacket(0x10, concat([header, payload])));
      };

      ws.onmessage = (ev) => {
        if (this.ws !== ws || !(ev.data instanceof ArrayBuffer)) return;
        const chunk = new Uint8Array(ev.data);
        this.rxBuf = this.rxBuf.length ? concat([this.rxBuf, chunk]) : chunk;
        this._drainRx(ws);
      };

      ws.onerror = () => {
        if (this.ws !== ws) return;
        this._emitStatus('error', 'Loi ket noi mang/broker');
      };

      ws.onclose = () => {
        if (this.ws !== ws) return;
        this._clearPing();
        this.connected = false;
        this.ws = null;
        if (!this.manualClose) {
          this._scheduleReconnect('Mat ket noi, dang thu lai...');
        } else {
          this._emitStatus('closed');
        }
      };
    }

    _drainRx(ws) {
      try {
        while (this.rxBuf.length >= 2) {
          const headerByte = this.rxBuf[0];
          const lenInfo = decodeVarLen(this.rxBuf, 1);
          if (!lenInfo) break;
          const end = lenInfo.next + lenInfo.value;
          if (this.rxBuf.length < end) break;
          this._handlePacket(ws, headerByte, lenInfo.next, end);
          this.rxBuf = this.rxBuf.subarray(end);
        }
      } catch (e) {
        this.rxBuf = new Uint8Array(0);
        try { ws.close(); } catch (_) {}
      }
    }

    _handlePacket(ws, headerByte, bodyStart, packetEnd) {
      const type = headerByte >> 4;

      // CONNACK
      if (type === 2 && packetEnd - bodyStart >= 2) {
        const rc = this.rxBuf[bodyStart + 1];
        if (rc !== 0) {
          this._emitStatus('error', 'Broker tu choi ket noi (code ' + rc + ')');
          this.manualClose = true;
          try { ws.close(); } catch (_) {}
          return;
        }
        const isReconnect = this.hasConnectedOnce;
        this.hasConnectedOnce = true;
        this.connected = true;
        this.retryMs = 1200;
        this._subscribe(ws, this.activeTopic);
        this._startPing(ws);
        this._emitStatus('connected');
        if (isReconnect && typeof this.onReconnect === 'function') {
          this.onReconnect();
        }
        return;
      }

      // PUBLISH
      if (type === 3) {
        const qos = (headerByte >> 1) & 0x03;
        if (bodyStart + 2 > packetEnd) return;
        const tLen = (this.rxBuf[bodyStart] << 8) | this.rxBuf[bodyStart + 1];
        const tStart = bodyStart + 2;
        const tEnd = tStart + tLen;
        if (tEnd > packetEnd) return;
        const topic = td.decode(this.rxBuf.subarray(tStart, tEnd));
        if (topic !== this.activeTopic) return;

        const payloadStart = qos > 0 ? tEnd + 2 : tEnd;
        if (payloadStart > packetEnd) return;
        const text = td.decode(this.rxBuf.subarray(payloadStart, packetEnd));
        if (typeof this.onMessage === 'function') {
          try {
            this.onMessage(JSON.parse(text));
          } catch (_) {}
        }
      }
    }

    _subscribe(ws, topic) {
      const pid = this._nextId();
      const body = concat([
        new Uint8Array([(pid >> 8) & 0xff, pid & 0xff]),
        encodeStr(topic),
        new Uint8Array([0x00]) // QoS 0
      ]);
      ws.send(buildPacket(0x82, body));
    }

    _startPing(ws) {
      this._clearPing();
      this.pingTimer = setInterval(() => {
        if (this.ws === ws && ws.readyState === WebSocket.OPEN) {
          ws.send(new Uint8Array([0xc0, 0x00])); // PINGREQ
        }
      }, 20000);
    }

    _clearPing() {
      if (this.pingTimer) {
        clearInterval(this.pingTimer);
        this.pingTimer = null;
      }
    }

    _scheduleReconnect(reason) {
      if (this.retryTimer) clearTimeout(this.retryTimer);
      this._emitStatus('reconnecting', reason);
      const wait = this.retryMs;
      this.retryMs = Math.min(this.retryMs * 1.6, 6000);
      this.retryTimer = setTimeout(() => {
        this.retryTimer = null;
        this._openSocket();
      }, wait);
    }

    send(envelopeObj) {
      if (!this.connected || !this.ws || this.ws.readyState !== WebSocket.OPEN || !this.activeTopic) {
        return false;
      }
      const body = concat([
        encodeStr(this.activeTopic),
        te.encode(JSON.stringify(envelopeObj))
      ]);
      this.ws.send(buildPacket(0x30, body));
      return true;
    }

    disconnect() {
      this.manualClose = true;
      this._clearPing();
      if (this.retryTimer) {
        clearTimeout(this.retryTimer);
        this.retryTimer = null;
      }
      const ws = this.ws;
      this.ws = null;
      this.connected = false;
      if (ws) {
        try {
          if (ws.readyState === WebSocket.OPEN) {
            if (this.activeTopic) {
              const pid = this._nextId();
              ws.send(buildPacket(0xa2, concat([
                new Uint8Array([(pid >> 8) & 0xff, pid & 0xff]),
                encodeStr(this.activeTopic)
              ])));
            }
            ws.send(new Uint8Array([0xe0, 0x00])); // DISCONNECT
          }
        } catch (_) {}
        try { ws.close(); } catch (_) {}
      }
    }
  }

  class LocalNoopAdapter {
    connect() {}
    send() { return true; }
    disconnect() {}
  }

  global.HinaNet = {
    MqttWssAdapter: MqttWssAdapter,
    LocalNoopAdapter: LocalNoopAdapter
  };
})(window);
