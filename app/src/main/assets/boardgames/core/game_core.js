(function (global) {
  'use strict';

  const bridge = global.HinaBridge || null;

  function loadPref(key, fallback) {
    try {
      if (bridge && typeof bridge.loadPref === 'function') {
        const v = bridge.loadPref(key);
        if (v !== null && v !== undefined && v !== '') return v;
      }
      const lv = global.localStorage && global.localStorage.getItem('hina_bg_' + key);
      return lv != null && lv !== '' ? lv : (fallback || '');
    } catch (_) {
      return fallback || '';
    }
  }

  function savePref(key, val) {
    const s = String(val == null ? '' : val);
    try {
      if (bridge && typeof bridge.savePref === 'function') bridge.savePref(key, s);
      if (global.localStorage) global.localStorage.setItem('hina_bg_' + key, s);
    } catch (_) {}
  }

  function copyText(text) {
    if (bridge && typeof bridge.copyText === 'function') {
      bridge.copyText(String(text));
      return true;
    }
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(String(text)).catch(() => {});
      return true;
    }
    return false;
  }

  function toast(msg) {
    if (bridge && typeof bridge.toast === 'function') bridge.toast(String(msg));
  }

  function getOrCreatePeerId() {
    let id = loadPref('peer_id', '');
    if (!id) {
      id = 'p_' + Math.random().toString(36).slice(2, 10) + Date.now().toString(36).slice(-4);
      savePref('peer_id', id);
    }
    return id;
  }

  function sanitizeCode(raw) {
    return String(raw || '').toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 10);
  }

  function generateRoomCode(len) {
    const n = len || 6;
    const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
    let out = '';
    for (let i = 0; i < n; i++) {
      out += alphabet.charAt(Math.floor(Math.random() * alphabet.length));
    }
    return out;
  }

  // ────────── GAME REGISTRY (HOP DONG CHUNG CHO MOI TRO CO) ──────────
  /*
    Mot game plugin dang ky qua registerGame({
      id: 'caro',
      name: 'Cờ Caro',
      subtitle: '15x15 • 5 quân',
      createEngine: () => ({
        reset(opts) {},             // khoi tao van moi
        getState() {},              // tra ve JSON-serializable snapshot (FEN / mang ban co)
        loadState(state) {},        // khoi phuc tu snapshot
        getTurn() {},               // 0 (ben di truoc) | 1 (ben di sau)
        isFinished() {},            // true | false
        getResult() {},             // { winner: 0|1|null, draw: bool, reason: string } | null
        applyMove(move) {},         // tra ve { ok: true } hoac { ok: false, reason }
        undo() {},                  // (tuy chon, cho offline) tra ve true/false
        computeAiMove(level) {}     // tra ve move hop le hoac null (level: 'easy'|'medium'|'hard')
      })
    })
  */
  const registry = new Map();

  function registerGame(spec) {
    if (!spec || !spec.id || typeof spec.createEngine !== 'function') {
      throw new Error('Game plugin thieu id hoac createEngine()');
    }
    registry.set(spec.id, spec);
  }

  function listGames() {
    return Array.from(registry.values());
  }

  function getGame(id) {
    return registry.get(id) || null;
  }

  // ────────── ROOM & MATCH CONTROLLER ──────────
  class RoomController {
    constructor(opts) {
      const o = opts || {};
      this.peerId = getOrCreatePeerId();
      this.playerName = loadPref('player_name', 'Người chơi');
      this.adapterFactory = o.adapterFactory || (() => new global.HinaNet.MqttWssAdapter());
      this.onUpdate = o.onUpdate || (() => {});
      this.onEvent = o.onEvent || (() => {});

      this.adapter = null;
      this.spec = null;
      this.engine = null;

      this.mode = 'lobby';      // 'lobby' | 'ai' | 'local_2p' | 'online'
      this.phase = 'idle';      // 'idle' | 'waiting' | 'joining' | 'playing' | 'finished'
      this.role = null;         // 'host' | 'guest' | null
      this.roomCode = '';
      this.mySeat = 0;          // 0 = di truoc, 1 = di sau
      this.hostId = '';
      this.guestId = '';
      this.hostName = '';
      this.guestName = '';
      this.aiLevel = 'medium';
      this.gameOpts = {};
      this.seq = 0;
      this.netStatus = 'idle';
      this.endOverride = null;  // { winner, draw, reason } khi dau hang
      this.myRematch = false;
      this.oppRematch = false;
      this.lastOpponentSeen = 0;
      this.chatLog = [];

      this._joinRetryTimer = null;
      this._joinAttempts = 0;
      this._pingTimer = null;
      this._aiTimer = null;
    }

    setPlayerName(name) {
      const clean = String(name || '').trim().slice(0, 20) || 'Người chơi';
      this.playerName = clean;
      savePref('player_name', clean);
    }

    getSnapshot() {
      const engineResult = this.engine && this.engine.isFinished() ? this.engine.getResult() : null;
      const result = this.endOverride || engineResult;
      const seatNames = this.mode === 'online'
        ? (this.role === 'host'
            ? (this.mySeat === 0 ? [this.hostName, this.guestName] : [this.guestName, this.hostName])
            : (this.mySeat === 1 ? [this.hostName, this.guestName] : [this.guestName, this.hostName]))
        : (this.mode === 'ai'
            ? (this.mySeat === 0 ? [this.playerName, 'Máy (' + this.aiLevel + ')'] : ['Máy (' + this.aiLevel + ')', this.playerName])
            : ['Người 1', 'Người 2']);

      return {
        gameId: this.spec ? this.spec.id : '',
        gameName: this.spec ? this.spec.name : '',
        mode: this.mode,
        phase: this.phase,
        role: this.role,
        roomCode: this.roomCode,
        mySeat: this.mySeat,
        turn: this.engine ? this.engine.getTurn() : 0,
        seatNames: seatNames,
        seq: this.seq,
        netStatus: this.netStatus,
        result: result,
        myRematch: this.myRematch,
        oppRematch: this.oppRematch,
        opponentOnline: this.mode !== 'online' || (Date.now() - this.lastOpponentSeen < 22000),
        state: this.engine ? this.engine.getState() : null,
        chatLog: this.chatLog.slice(-40)
      };
    }

    _notify() {
      this.onUpdate(this.getSnapshot());
    }

    _emit(type, data) {
      this.onEvent(type, data || {});
    }

    _bindAdapter(adapter) {
      this._teardownNet();
      this.adapter = adapter;
      adapter.onStatus = (st, detail) => {
        this.netStatus = st;
        this._emit('net_status', { status: st, detail: detail });
        this._notify();
      };
      adapter.onMessage = (env) => this._handleEnvelope(env);
      adapter.onReconnect = () => {
        if (this.mode === 'online' && this.role === 'guest' && this.phase === 'playing') {
          this._send('sync_req', {});
        } else if (this.mode === 'online' && this.role === 'guest' && this.phase === 'joining') {
          this._send('join', {});
        }
      };
    }

    _send(type, payload) {
      if (!this.adapter) return false;
      return this.adapter.send({
        v: 1,
        room: this.roomCode,
        from: this.peerId,
        name: this.playerName,
        type: type,
        payload: payload || {},
        ts: Date.now()
      });
    }

    startLocal(gameId, mode, opts) {
      const spec = getGame(gameId);
      if (!spec) return { ok: false, reason: 'Khong tim thay tro choi: ' + gameId };
      this.leave();

      const o = opts || {};
      this.spec = spec;
      this.engine = spec.createEngine();
      this.gameOpts = o.gameOpts || {};
      this.engine.reset(this.gameOpts);

      this.mode = mode === 'ai' ? 'ai' : 'local_2p';
      this.role = null;
      this.roomCode = '';
      this.aiLevel = o.aiLevel || 'medium';
      this.mySeat = this.mode === 'ai' ? (o.humanSeat === 1 ? 1 : 0) : 0;
      this.seq = 0;
      this.phase = 'playing';
      this.netStatus = 'local';
      this.endOverride = null;
      this.myRematch = false;
      this.oppRematch = false;
      this.chatLog = [];

      this._notify();
      if (this.mode === 'ai' && this.engine.getTurn() !== this.mySeat) {
        this._scheduleAiTurn();
      }
      return { ok: true };
    }

    createOnlineRoom(gameId, playerName, opts) {
      const spec = getGame(gameId);
      if (!spec) return { ok: false, reason: 'Khong tim thay tro choi: ' + gameId };
      this.leave();
      if (playerName) this.setPlayerName(playerName);

      const o = opts || {};
      this.spec = spec;
      this.engine = spec.createEngine();
      this.gameOpts = o.gameOpts || {};
      this.engine.reset(this.gameOpts);

      this.mode = 'online';
      this.role = 'host';
      this.roomCode = sanitizeCode(o.roomCode) || generateRoomCode(6);
      this.mySeat = o.hostSeat === 1 ? 1 : 0;
      this.hostId = this.peerId;
      this.hostName = this.playerName;
      this.guestId = '';
      this.guestName = 'Đang chờ...';
      this.seq = 0;
      this.phase = 'waiting';
      this.endOverride = null;
      this.myRematch = false;
      this.oppRematch = false;
      this.chatLog = [];

      const adapter = this.adapterFactory();
      this._bindAdapter(adapter);
      adapter.connect(spec.id, this.roomCode);
      this._startPingLoop();
      this._notify();
      return { ok: true, roomCode: this.roomCode };
    }

    joinOnlineRoom(gameId, roomCode, playerName) {
      const spec = getGame(gameId);
      const code = sanitizeCode(roomCode);
      if (!spec) return { ok: false, reason: 'Khong tim thay tro choi: ' + gameId };
      if (code.length < 4) return { ok: false, reason: 'Ma phong phai tu 4 ky tu tro len' };
      this.leave();
      if (playerName) this.setPlayerName(playerName);

      this.spec = spec;
      this.engine = spec.createEngine();
      this.engine.reset({});

      this.mode = 'online';
      this.role = 'guest';
      this.roomCode = code;
      this.mySeat = -1;
      this.hostId = '';
      this.guestId = this.peerId;
      this.guestName = this.playerName;
      this.hostName = 'Chủ phòng';
      this.seq = 0;
      this.phase = 'joining';
      this.endOverride = null;
      this.myRematch = false;
      this.oppRematch = false;
      this.chatLog = [];

      const adapter = this.adapterFactory();
      this._bindAdapter(adapter);
      adapter.connect(spec.id, this.roomCode);

      this._joinAttempts = 0;
      this._joinRetryTimer = setInterval(() => {
        if (this.phase !== 'joining') {
          this._clearJoinRetry();
          return;
        }
        if (this.netStatus === 'connected') {
          this._joinAttempts++;
          this._send('join', {});
          if (this._joinAttempts >= 8) {
            this._clearJoinRetry();
            this._emit('error', { message: 'Không thấy chủ phòng phản hồi mã ' + this.roomCode });
          }
        }
      }, 1500);

      this._startPingLoop();
      this._notify();
      return { ok: true, roomCode: this.roomCode };
    }

    submitMove(move) {
      if (!this.engine || this.phase !== 'playing') {
        return { ok: false, reason: 'Van dau chua bat dau hoac da ket thuc' };
      }
      if ((this.mode === 'online' || this.mode === 'ai') && this.engine.getTurn() !== this.mySeat) {
        return { ok: false, reason: 'Chua toi luot cua ban' };
      }
      const res = this.engine.applyMove(move);
      if (!res || !res.ok) return res || { ok: false, reason: 'Nuoc di khong hop le' };

      this.seq++;
      if (this.engine.isFinished()) {
        this.phase = 'finished';
      }
      if (this.mode === 'online') {
        this._send('move', { move: move, seq: this.seq });
      }
      this._notify();

      if (this.mode === 'ai' && this.phase === 'playing' && this.engine.getTurn() !== this.mySeat) {
        this._scheduleAiTurn();
      }
      return { ok: true };
    }

    undo() {
      if (!this.engine || this.mode === 'online' || typeof this.engine.undo !== 'function') {
        return false;
      }
      if (this.mode === 'ai') {
        this._clearAiTimer();
        const u1 = this.engine.undo();
        if (this.engine.getTurn() !== this.mySeat) this.engine.undo();
        if (!u1) return false;
      } else {
        if (!this.engine.undo()) return false;
      }
      this.endOverride = null;
      this.phase = this.engine.isFinished() ? 'finished' : 'playing';
      this.seq = Math.max(0, this.seq - 1);
      this._notify();
      return true;
    }

    resign() {
      if (this.phase !== 'playing') return;
      const loser = this.mode === 'local_2p' ? this.engine.getTurn() : this.mySeat;
      this.endOverride = { winner: 1 - loser, draw: false, reason: 'resign' };
      this.phase = 'finished';
      this._clearAiTimer();
      if (this.mode === 'online') {
        this._send('resign', { seat: this.mySeat });
      }
      this._notify();
    }

    requestRematch() {
      if (this.phase !== 'finished' || !this.engine) return;
      if (this.mode !== 'online') {
        this.engine.reset(this.gameOpts);
        this.seq = 0;
        this.endOverride = null;
        this.phase = 'playing';
        this._notify();
        if (this.mode === 'ai' && this.engine.getTurn() !== this.mySeat) {
          this._scheduleAiTurn();
        }
        return;
      }
      this.myRematch = true;
      if (this.role === 'host' && this.oppRematch) {
        this._hostStartRematch();
      } else {
        this._send('rematch_req', {});
        this._notify();
      }
    }

    _hostStartRematch() {
      this.mySeat = 1 - this.mySeat; // doi ben di truoc
      this.engine.reset(this.gameOpts);
      this.seq = 0;
      this.endOverride = null;
      this.myRematch = false;
      this.oppRematch = false;
      this.phase = 'playing';
      this._send('rematch_start', { hostSeat: this.mySeat, gameOpts: this.gameOpts });
      this._notify();
    }

    sendChat(text) {
      const clean = String(text || '').trim().slice(0, 140);
      if (!clean) return;
      const item = { fromName: this.playerName, text: clean, mine: true, ts: Date.now() };
      this.chatLog.push(item);
      if (this.mode === 'online') this._send('chat', { text: clean });
      this._notify();
    }

    leave() {
      if (this.mode === 'online' && this.adapter && this.netStatus === 'connected') {
        this._send('leave', {});
      }
      this._clearJoinRetry();
      this._clearPingLoop();
      this._clearAiTimer();
      this._teardownNet();
      this.mode = 'lobby';
      this.phase = 'idle';
      this.role = null;
      this.roomCode = '';
      this.endOverride = null;
      this.myRematch = false;
      this.oppRematch = false;
      this._notify();
    }

    _handleEnvelope(env) {
      if (!env || env.v !== 1 || env.room !== this.roomCode || env.from === this.peerId) return;
      this.lastOpponentSeen = Date.now();
      const p = env.payload || {};

      switch (env.type) {
        case 'join':
          if (this.role !== 'host') return;
          if (!this.guestId || this.guestId === env.from) {
            this.guestId = env.from;
            this.guestName = String(env.name || 'Khách').slice(0, 20);
            if (this.phase === 'waiting') this.phase = 'playing';
            this._send('welcome', {
              to: env.from,
              hostName: this.hostName,
              guestName: this.guestName,
              hostSeat: this.mySeat,
              gameOpts: this.gameOpts,
              state: this.engine.getState(),
              seq: this.seq
            });
            this._emit('opponent_joined', { name: this.guestName });
            this._notify();
          } else {
            this._send('room_full', { to: env.from });
          }
          break;

        case 'welcome':
          if (this.role !== 'guest' || p.to !== this.peerId) return;
          this._clearJoinRetry();
          this.hostId = env.from;
          this.hostName = String(p.hostName || 'Chủ phòng').slice(0, 20);
          this.guestName = String(p.guestName || this.playerName).slice(0, 20);
          this.mySeat = p.hostSeat === 0 ? 1 : 0;
          this.gameOpts = p.gameOpts || {};
          this.engine.reset(this.gameOpts);
          if (p.state != null) this.engine.loadState(p.state);
          this.seq = p.seq || 0;
          this.phase = this.engine.isFinished() ? 'finished' : 'playing';
          this._emit('joined', { hostName: this.hostName });
          this._notify();
          break;

        case 'room_full':
          if (this.role !== 'guest' || p.to !== this.peerId) return;
          this._clearJoinRetry();
          this._emit('error', { message: 'Phòng ' + this.roomCode + ' đã đủ 2 người!' });
          this.leave();
          break;

        case 'move': {
          if (this.role === 'host' && env.from !== this.guestId) return;
          if (this.role === 'guest' && env.from !== this.hostId) return;
          if (this.phase !== 'playing') return;
          const mSeq = Number(p.seq || 0);
          if (mSeq <= this.seq) return; // trung goi tin
          if (mSeq > this.seq + 1) {
            this._send('sync_req', {});
            return;
          }
          if (this.engine.getTurn() === this.mySeat) {
            this._send('sync_req', {});
            return;
          }
          const res = this.engine.applyMove(p.move);
          if (res && res.ok) {
            this.seq = mSeq;
            if (this.engine.isFinished()) this.phase = 'finished';
            this._notify();
          } else {
            this._send('sync_req', {});
          }
          break;
        }

        case 'sync_req':
          if (this.role === 'host' && env.from === this.guestId) {
            this._send('sync_res', {
              to: env.from,
              hostSeat: this.mySeat,
              hostName: this.hostName,
              guestName: this.guestName,
              gameOpts: this.gameOpts,
              state: this.engine.getState(),
              seq: this.seq
            });
          }
          break;

        case 'sync_res':
          if (this.role !== 'guest' || p.to !== this.peerId) return;
          this.mySeat = p.hostSeat === 0 ? 1 : 0;
          this.gameOpts = p.gameOpts || this.gameOpts;
          this.engine.loadState(p.state);
          this.seq = p.seq || 0;
          this.phase = this.engine.isFinished() ? 'finished' : 'playing';
          this._notify();
          break;

        case 'resign':
          if (this.phase !== 'playing') return;
          this.endOverride = { winner: this.mySeat, draw: false, reason: 'opponent_resign' };
          this.phase = 'finished';
          this._notify();
          break;

        case 'rematch_req':
          this.oppRematch = true;
          if (this.role === 'host' && this.myRematch) {
            this._hostStartRematch();
          } else {
            this._notify();
          }
          break;

        case 'rematch_start':
          if (this.role !== 'guest') return;
          this.mySeat = p.hostSeat === 0 ? 1 : 0;
          this.gameOpts = p.gameOpts || this.gameOpts;
          this.engine.reset(this.gameOpts);
          this.seq = 0;
          this.endOverride = null;
          this.myRematch = false;
          this.oppRematch = false;
          this.phase = 'playing';
          this._notify();
          break;

        case 'chat':
          this.chatLog.push({
            fromName: String(env.name || 'Đối thủ').slice(0, 20),
            text: String(p.text || '').slice(0, 140),
            mine: false,
            ts: env.ts || Date.now()
          });
          this._notify();
          break;

        case 'leave':
          this._emit('opponent_left', { name: env.name || 'Đối thủ' });
          this._notify();
          break;

        case 'ping':
          this._send('pong', {});
          break;

        case 'pong':
          this._notify();
          break;
      }
    }

    _scheduleAiTurn() {
      this._clearAiTimer();
      this._aiTimer = setTimeout(() => {
        if (this.mode !== 'ai' || this.phase !== 'playing' || !this.engine) return;
        if (this.engine.getTurn() === this.mySeat) return;
        const move = typeof this.engine.computeAiMove === 'function'
          ? this.engine.computeAiMove(this.aiLevel)
          : null;
        if (!move) return;
        const res = this.engine.applyMove(move);
        if (res && res.ok) {
          this.seq++;
          if (this.engine.isFinished()) this.phase = 'finished';
          this._notify();
        }
      }, 280);
    }

    _startPingLoop() {
      this._clearPingLoop();
      this._pingTimer = setInterval(() => {
        if (this.mode === 'online' && this.netStatus === 'connected' && this.phase === 'playing') {
          this._send('ping', {});
        }
      }, 8000);
    }

    _clearPingLoop() {
      if (this._pingTimer) { clearInterval(this._pingTimer); this._pingTimer = null; }
    }

    _clearJoinRetry() {
      if (this._joinRetryTimer) { clearInterval(this._joinRetryTimer); this._joinRetryTimer = null; }
    }

    _clearAiTimer() {
      if (this._aiTimer) { clearTimeout(this._aiTimer); this._aiTimer = null; }
    }

    _teardownNet() {
      if (this.adapter) {
        try { this.adapter.disconnect(); } catch (_) {}
        this.adapter = null;
      }
    }
  }

  let backHandler = null;
  let destroyHandler = null;

  global.HinaBoardCore = {
    registerGame: registerGame,
    listGames: listGames,
    getGame: getGame,
    RoomController: RoomController,
    prefs: { load: loadPref, save: savePref },
    copyText: copyText,
    toast: toast,
    closeHub: () => { if (bridge && bridge.closeHub) bridge.closeHub(); },
    setBackHandler: (fn) => { backHandler = fn; },
    handleBack: () => (typeof backHandler === 'function' ? Boolean(backHandler()) : false),
    setDestroyHandler: (fn) => { destroyHandler = fn; },
    destroy: () => { if (typeof destroyHandler === 'function') destroyHandler(); }
  };
})(window);
