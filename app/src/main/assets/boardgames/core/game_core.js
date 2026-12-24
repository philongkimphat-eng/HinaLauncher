(function (global) {
  'use strict';

  const bridge = global.HinaBridge || null;

  const AI_LEVEL_LABELS = {
    easy: 'Tập sự',
    medium: 'Trung bình',
    hard: 'Khó',
    master: 'Bậc thầy'
  };

  const MAX_AVATAR_LEN = 40000;
  const AVATAR_DATA_RE = /^data:image\/(png|jpeg|jpg|webp);base64,[A-Za-z0-9+/=]+$/i;
  const AVATAR_PRESET_RE = /^preset:[a-z0-9_-]{1,24}$/i;

  function sanitizeAvatar(raw) {
    const s = String(raw || '').trim();
    if (!s) return '';
    if (AVATAR_PRESET_RE.test(s)) return s;
    if (s.length <= MAX_AVATAR_LEN && AVATAR_DATA_RE.test(s)) return s;
    return '';
  }

  function sanitizeRankInfo(raw) {
    if (!raw || typeof raw !== 'object') return null;
    const num = Number(raw.elo);
    const elo = Number.isFinite(num) ? Math.max(0, Math.min(9999, Math.round(num))) : 200;
    const id = String(raw.id || '').replace(/[^a-z0-9_]/gi, '').slice(0, 28);
    const name = String(raw.name || '').trim().slice(0, 24);
    return { elo: elo, id: id, name: name };
  }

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

  function removePref(key) {
    try {
      if (bridge && typeof bridge.removePref === 'function') bridge.removePref(key);
      if (global.localStorage) global.localStorage.removeItem('hina_bg_' + key);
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

  function haptic(kind) {
    try {
      if (bridge && typeof bridge.haptic === 'function') {
        bridge.haptic(String(kind || 'tap'));
      }
    } catch (_) {}
  }

  function isOnline() {
    try {
      if (bridge && typeof bridge.isOnline === 'function') {
        return Boolean(bridge.isOnline());
      }
    } catch (_) {}
    return typeof navigator !== 'undefined' ? navigator.onLine !== false : true;
  }

  function listChessIcons() {
    try {
      if (bridge && typeof bridge.listChessIcons === 'function') {
        const parsed = JSON.parse(bridge.listChessIcons() || '[]');
        return Array.isArray(parsed) ? parsed : [];
      }
    } catch (_) {}
    return [];
  }

  function hasAsset(relPath) {
    try {
      if (bridge && typeof bridge.hasAsset === 'function') {
        return Boolean(bridge.hasAsset(String(relPath || '')));
      }
    } catch (_) {}
    return null;
  }

  function getOrCreatePeerId() {
    let id = loadPref('peer_id', '');
    if (!id) {
      id = 'p_' + Math.random().toString(36).slice(2, 10) + Date.now().toString(36).slice(-4);
      savePref('peer_id', id);
    }
    return id;
  }

  function newMatchId() {
    return 'm_' + Date.now().toString(36) + '_' + Math.random().toString(36).slice(2, 7);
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

  // ────────── GAME REGISTRY ──────────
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
      this.playerName = loadPref('player_name', 'Sensei');
      this.playerAvatar = sanitizeAvatar(loadPref('player_avatar', ''));
      this.playerRank = null;
      this.adapterFactory = o.adapterFactory || (() => new global.HinaNet.MqttWssAdapter());
      this.onUpdate = o.onUpdate || (() => {});
      this.onEvent = o.onEvent || (() => {});
      this.aiMoveProvider = typeof o.aiMoveProvider === 'function' ? o.aiMoveProvider : null;
      this.onAiCancel = typeof o.onAiCancel === 'function' ? o.onAiCancel : null;
      this.aiDelayMs = typeof o.aiDelayMs === 'number' ? Math.max(0, o.aiDelayMs) : 440;

      this.adapter = null;
      this.spec = null;
      this.engine = null;

      this.mode = 'lobby';      // 'lobby' | 'ai' | 'local_2p' | 'online'
      this.subMode = '';        // '' | 'ranked' | 'practice' | 'puzzle'
      this.opponentMeta = null; // { id, num, name, avatar, elo, rankId, rankName, sfConfig, ... }
      this.phase = 'idle';      // 'idle' | 'waiting' | 'joining' | 'playing' | 'finished'
      this.role = null;         // 'host' | 'guest' | null
      this.roomCode = '';
      this.mySeat = 0;          // 0 = đi trước (Trắng), 1 = đi sau (Đen)
      this.hostId = '';
      this.guestId = '';
      this.hostName = '';
      this.guestName = '';
      this.hostAvatar = '';
      this.guestAvatar = '';
      this.hostRank = null;
      this.guestRank = null;
      this.aiLevel = 'medium';
      this.aiThinking = false;
      this.gameOpts = {};
      this.matchId = '';
      this.startedAt = 0;
      this.seq = 0;
      this.netStatus = 'idle';
      this.endOverride = null;  // { winner, draw, reason }
      this.myRematch = false;
      this.oppRematch = false;
      this.drawOfferBy = -1;
      this.lastOpponentSeen = 0;
      this.chatLog = [];
      this.lastAction = 'init';
      this.lastMoveInfo = null;

      this._joinRetryTimer = null;
      this._joinAttempts = 0;
      this._pingTimer = null;
      this._aiTimer = null;
      this._aiReqId = 0;
    }

    setAiDelay(ms) {
      this.aiDelayMs = Math.max(0, Math.min(2000, Number(ms) || 0));
    }

    setAiMoveProvider(fn, cancelFn) {
      this.aiMoveProvider = typeof fn === 'function' ? fn : null;
      if (typeof cancelFn === 'function') this.onAiCancel = cancelFn;
    }

    setPlayerRank(rankObj, notifyRoom) {
      const clean = sanitizeRankInfo(rankObj);
      this.playerRank = clean;
      if (this.mode === 'online') {
        if (this.role === 'host') this.hostRank = clean;
        else if (this.role === 'guest') this.guestRank = clean;
        if (notifyRoom !== false && this.netStatus === 'connected') {
          this._send('profile', {
            name: this.playerName,
            avatar: this.playerAvatar,
            rank: clean
          });
        }
      }
      if (notifyRoom !== false) {
        this.lastAction = 'profile';
        this._notify();
      }
      return clean;
    }

    setPlayerName(name, notifyRoom) {
      const clean = String(name || '').trim().slice(0, 20) || 'Sensei';
      this.playerName = clean;
      savePref('player_name', clean);
      if (this.mode === 'online') {
        if (this.role === 'host') this.hostName = clean;
        else if (this.role === 'guest') this.guestName = clean;
        if (notifyRoom !== false && this.netStatus === 'connected') {
          this._send('profile', {
            name: clean,
            avatar: this.playerAvatar,
            rank: this.playerRank
          });
        }
      }
      if (notifyRoom !== false) {
        this.lastAction = 'profile';
        this._notify();
      }
    }

    setPlayerAvatar(avatar, notifyRoom) {
      const clean = sanitizeAvatar(avatar);
      this.playerAvatar = clean;
      if (clean) savePref('player_avatar', clean);
      else removePref('player_avatar');

      if (this.mode === 'online') {
        if (this.role === 'host') this.hostAvatar = clean;
        else if (this.role === 'guest') this.guestAvatar = clean;
        if (notifyRoom !== false && this.netStatus === 'connected') {
          this._send('profile', {
            name: this.playerName,
            avatar: clean,
            rank: this.playerRank
          });
        }
      }
      if (notifyRoom !== false) {
        this.lastAction = 'profile';
        this._notify();
      }
      return clean;
    }

    getSnapshot() {
      const engineResult = this.engine && this.engine.isFinished() ? this.engine.getResult() : null;
      const result = this.endOverride || engineResult;
      const aiLabel = AI_LEVEL_LABELS[this.aiLevel] || this.aiLevel;
      const om = this.opponentMeta;

      const seatNames = this.mode === 'online'
        ? (this.role === 'host'
            ? (this.mySeat === 0 ? [this.hostName, this.guestName] : [this.guestName, this.hostName])
            : (this.mySeat === 0 ? [this.guestName, this.hostName] : [this.hostName, this.guestName]))
        : (this.mode === 'ai'
            ? (() => {
                const botName = (om && om.name) ? om.name : ('Máy (' + aiLabel + ')');
                return this.mySeat === 0 ? [this.playerName, botName] : [botName, this.playerName];
              })()
            : ['Người 1', 'Người 2']);

      const seatAvatars = this.mode === 'online'
        ? (this.role === 'host'
            ? (this.mySeat === 0 ? [this.hostAvatar, this.guestAvatar] : [this.guestAvatar, this.hostAvatar])
            : (this.mySeat === 0 ? [this.guestAvatar, this.hostAvatar] : [this.hostAvatar, this.guestAvatar]))
        : (this.mode === 'ai'
            ? (() => {
                const botAv = (om && om.avatar) ? om.avatar : ('preset:ai_' + this.aiLevel);
                return this.mySeat === 0 ? [this.playerAvatar, botAv] : [botAv, this.playerAvatar];
              })()
            : ['preset:p1', 'preset:p2']);

      const seatRanks = this.mode === 'online'
        ? (this.role === 'host'
            ? (this.mySeat === 0 ? [this.hostRank, this.guestRank] : [this.guestRank, this.hostRank])
            : (this.mySeat === 0 ? [this.guestRank, this.hostRank] : [this.hostRank, this.guestRank]))
        : (this.mode === 'ai' && this.subMode === 'ranked' && om
            ? (() => {
                const botRank = { elo: om.elo, id: om.rankId || '', name: om.rankName || '' };
                return this.mySeat === 0 ? [this.playerRank, botRank] : [botRank, this.playerRank];
              })()
            : [null, null]);

      return {
        gameId: this.spec ? this.spec.id : '',
        gameName: this.spec ? this.spec.name : '',
        mode: this.mode,
        subMode: this.subMode,
        opponentMeta: om ? Object.assign({}, om) : null,
        phase: this.phase,
        role: this.role,
        roomCode: this.roomCode,
        mySeat: this.mySeat,
        turn: this.engine ? this.engine.getTurn() : 0,
        seatNames: seatNames,
        seatAvatars: seatAvatars,
        seatRanks: seatRanks,
        aiLevel: this.aiLevel,
        aiLevelLabel: aiLabel,
        aiThinking: this.aiThinking,
        matchId: this.matchId,
        startedAt: this.startedAt,
        seq: this.seq,
        netStatus: this.netStatus,
        result: result,
        myRematch: this.myRematch,
        oppRematch: this.oppRematch,
        drawOfferBy: this.drawOfferBy,
        opponentOnline: this.mode !== 'online' || (this.lastOpponentSeen > 0 && (Date.now() - this.lastOpponentSeen < 22000)),
        lastAction: this.lastAction,
        lastMoveInfo: this.lastMoveInfo,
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

    _isOpponent(fromId) {
      if (this.role === 'host') return Boolean(this.guestId) && fromId === this.guestId;
      if (this.role === 'guest') return Boolean(this.hostId) && fromId === this.hostId;
      return false;
    }

    _bindAdapter(adapter) {
      this._teardownNet();
      this.adapter = adapter;
      adapter.onStatus = (st, detail) => {
        this.netStatus = st;
        this._emit('net_status', { status: st, detail: detail });
        this.lastAction = 'status';
        this._notify();
      };
      adapter.onMessage = (env) => this._handleEnvelope(env);
      adapter.onReconnect = () => {
        if (this.mode === 'online' && this.role === 'guest' && (this.phase === 'playing' || this.phase === 'finished')) {
          this._send('sync_req', {});
        } else if (this.mode === 'online' && this.role === 'guest' && this.phase === 'joining') {
          this._send('join', { avatar: this.playerAvatar, rank: this.playerRank });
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
      if (!spec) return { ok: false, reason: 'Không tìm thấy trò chơi: ' + gameId };
      this.leave(true);

      const o = opts || {};
      this.spec = spec;
      this.engine = spec.createEngine();
      this.gameOpts = o.gameOpts || {};
      this.engine.reset(this.gameOpts);

      this.mode = mode === 'ai' ? 'ai' : 'local_2p';
      this.subMode = o.subMode || '';
      this.opponentMeta = o.opponentMeta ? Object.assign({}, o.opponentMeta) : null;
      this.role = null;
      this.roomCode = '';
      this.aiLevel = o.aiLevel || 'medium';
      this.aiThinking = false;
      this.mySeat = this.mode === 'ai' ? (o.humanSeat === 1 ? 1 : 0) : 0;
      this.matchId = newMatchId();
      this.startedAt = Date.now();
      this.seq = 0;
      this.phase = 'playing';
      this.netStatus = 'local';
      this.endOverride = null;
      this.myRematch = false;
      this.oppRematch = false;
      this.drawOfferBy = -1;
      this.chatLog = [];
      this.lastMoveInfo = null;
      this.lastAction = 'reset';

      this._notify();
      if (this.mode === 'ai' && this.engine.getTurn() !== this.mySeat) {
        this._scheduleAiTurn();
      }
      return { ok: true };
    }

    createOnlineRoom(gameId, playerName, opts) {
      const spec = getGame(gameId);
      if (!spec) return { ok: false, reason: 'Không tìm thấy trò chơi: ' + gameId };
      this.leave(true);
      if (playerName) this.setPlayerName(playerName, false);

      const o = opts || {};
      if (o.playerRank) this.playerRank = sanitizeRankInfo(o.playerRank);

      this.spec = spec;
      this.engine = spec.createEngine();
      this.gameOpts = o.gameOpts || {};
      this.engine.reset(this.gameOpts);

      this.mode = 'online';
      this.subMode = '';
      this.opponentMeta = null;
      this.role = 'host';
      this.roomCode = sanitizeCode(o.roomCode) || generateRoomCode(6);
      this.mySeat = o.hostSeat === 1 ? 1 : 0;
      this.hostId = this.peerId;
      this.hostName = this.playerName;
      this.hostAvatar = this.playerAvatar;
      this.hostRank = this.playerRank;
      this.guestId = '';
      this.guestName = 'Đang chờ...';
      this.guestAvatar = '';
      this.guestRank = null;
      this.matchId = newMatchId();
      this.startedAt = Date.now();
      this.lastOpponentSeen = 0;
      this.seq = 0;
      this.phase = 'waiting';
      this.endOverride = null;
      this.myRematch = false;
      this.oppRematch = false;
      this.drawOfferBy = -1;
      this.chatLog = [];
      this.lastMoveInfo = null;
      this.lastAction = 'reset';

      const adapter = this.adapterFactory();
      this._bindAdapter(adapter);
      adapter.connect(spec.id, this.roomCode);
      this._startPingLoop();
      this._notify();
      return { ok: true, roomCode: this.roomCode };
    }

    joinOnlineRoom(gameId, roomCode, playerName, opts) {
      const spec = getGame(gameId);
      const code = sanitizeCode(roomCode);
      if (!spec) return { ok: false, reason: 'Không tìm thấy trò chơi: ' + gameId };
      if (code.length < 4) return { ok: false, reason: 'Mã phòng phải từ 4 ký tự trở lên' };
      this.leave(true);
      if (playerName) this.setPlayerName(playerName, false);

      const o = opts || {};
      if (o.playerRank) this.playerRank = sanitizeRankInfo(o.playerRank);

      this.spec = spec;
      this.engine = spec.createEngine();
      this.engine.reset({});

      this.mode = 'online';
      this.subMode = '';
      this.opponentMeta = null;
      this.role = 'guest';
      this.roomCode = code;
      this.mySeat = -1;
      this.hostId = '';
      this.guestId = this.peerId;
      this.guestName = this.playerName;
      this.guestAvatar = this.playerAvatar;
      this.guestRank = this.playerRank;
      this.hostName = 'Chủ phòng';
      this.hostAvatar = '';
      this.hostRank = null;
      this.matchId = newMatchId();
      this.startedAt = Date.now();
      this.lastOpponentSeen = 0;
      this.seq = 0;
      this.phase = 'joining';
      this.endOverride = null;
      this.myRematch = false;
      this.oppRematch = false;
      this.drawOfferBy = -1;
      this.chatLog = [];
      this.lastMoveInfo = null;
      this.lastAction = 'reset';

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
          this._send('join', { avatar: this.playerAvatar, rank: this.playerRank });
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
        return { ok: false, reason: 'Ván đấu chưa bắt đầu hoặc đã kết thúc' };
      }
      if ((this.mode === 'online' || this.mode === 'ai') && this.engine.getTurn() !== this.mySeat) {
        return { ok: false, reason: 'Chưa tới lượt của bạn' };
      }
      const res = this.engine.applyMove(move);
      if (!res || !res.ok) return res || { ok: false, reason: 'Nước đi không hợp lệ' };

      this.seq++;
      this.drawOfferBy = -1;
      this.lastMoveInfo = res;
      this.lastAction = 'move';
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
      return { ok: true, moveInfo: res };
    }

    undo() {
      if (!this.engine || this.mode === 'online' || this.subMode === 'ranked' || typeof this.engine.undo !== 'function') {
        return false;
      }
      if (this.mode === 'ai') {
        this._cancelAi();
        const histLen = typeof this.engine.getHistory === 'function' ? this.engine.getHistory().length : -1;
        if (this.engine.getTurn() === this.mySeat) {
          if (histLen >= 0 && histLen < 2) return false;
          const u1 = this.engine.undo();
          if (!u1) return false;
          const u2 = this.engine.undo();
          if (!u2) {
            this.seq = Math.max(0, this.seq - 1);
            this.endOverride = null;
            this.drawOfferBy = -1;
            this.phase = 'playing';
            this.lastMoveInfo = null;
            this.lastAction = 'undo';
            this._notify();
            if (this.engine.getTurn() !== this.mySeat) this._scheduleAiTurn();
            return true;
          }
          this.seq = Math.max(0, this.seq - 2);
        } else {
          const u1 = this.engine.undo();
          if (!u1) return false;
          this.seq = Math.max(0, this.seq - 1);
        }
      } else {
        if (!this.engine.undo()) return false;
        this.seq = Math.max(0, this.seq - 1);
      }

      this.endOverride = null;
      this.drawOfferBy = -1;
      this.phase = this.engine.isFinished() ? 'finished' : 'playing';
      this.lastMoveInfo = null;
      this.lastAction = 'undo';
      this._notify();
      return true;
    }

    resign() {
      if (this.phase !== 'playing') return;
      const loser = this.mode === 'local_2p' ? this.engine.getTurn() : this.mySeat;
      this.endOverride = { winner: 1 - loser, draw: false, reason: 'resign' };
      this.phase = 'finished';
      this.drawOfferBy = -1;
      this._cancelAi();
      if (this.mode === 'online') {
        this._send('resign', { seat: this.mySeat });
      }
      this.lastAction = 'result';
      this._notify();
    }

    offerDraw() {
      if (this.phase !== 'playing' || this.mode !== 'online') return;
      if (this.mySeat < 0 || this.drawOfferBy !== -1) return;
      this.drawOfferBy = this.mySeat;
      this._send('draw_offer', { seat: this.mySeat, seq: this.seq });
      this.lastAction = 'draw';
      this._notify();
    }

    respondDraw(accept) {
      if (this.phase !== 'playing' || this.mode !== 'online') return;
      if (this.drawOfferBy === -1 || this.drawOfferBy === this.mySeat) return;
      this.drawOfferBy = -1;
      this._send('draw_resp', { accept: Boolean(accept) });
      if (accept) {
        this.endOverride = { winner: null, draw: true, reason: 'agreement' };
        this.phase = 'finished';
        this._cancelAi();
        this.lastAction = 'result';
      } else {
        this.lastAction = 'draw';
      }
      this._notify();
    }

    _resolveTimeout(loserSeat) {
      const winnerSeat = 1 - loserSeat;
      const canMate = this.engine && typeof this.engine.canSeatCheckmate === 'function'
        ? this.engine.canSeatCheckmate(winnerSeat)
        : true;
      this.endOverride = canMate
        ? { winner: winnerSeat, draw: false, reason: 'timeout' }
        : { winner: null, draw: true, reason: 'timeout_insufficient' };
      this.phase = 'finished';
      this.drawOfferBy = -1;
      this._cancelAi();
    }

    reportTimeout(loserSeat) {
      if (this.phase !== 'playing') return;
      const loser = loserSeat === 0 ? 0 : 1;
      this._resolveTimeout(loser);
      if (this.mode === 'online') {
        this._send('timeout', { loser: loser });
      }
      this.lastAction = 'result';
      this._notify();
    }

    requestRematch() {
      if (!this.engine) return;
      if (this.mode !== 'online') {
        if (this.phase !== 'playing' && this.phase !== 'finished') return;
        this._cancelAi();
        this.engine.reset(this.gameOpts);
        this.matchId = newMatchId();
        this.startedAt = Date.now();
        this.seq = 0;
        this.endOverride = null;
        this.drawOfferBy = -1;
        this.phase = 'playing';
        this.lastMoveInfo = null;
        this.lastAction = 'reset';
        this._notify();
        if (this.mode === 'ai' && this.engine.getTurn() !== this.mySeat) {
          this._scheduleAiTurn();
        }
        return;
      }
      if (this.phase !== 'finished') return;
      this.myRematch = true;
      if (this.role === 'host' && this.oppRematch) {
        this._hostStartRematch();
      } else {
        this._send('rematch_req', {});
        this.lastAction = 'status';
        this._notify();
      }
    }

    _hostStartRematch() {
      this.mySeat = 1 - this.mySeat;
      this.engine.reset(this.gameOpts);
      this.matchId = newMatchId();
      this.startedAt = Date.now();
      this.seq = 0;
      this.endOverride = null;
      this.myRematch = false;
      this.oppRematch = false;
      this.drawOfferBy = -1;
      this.phase = 'playing';
      this.lastMoveInfo = null;
      this.lastAction = 'reset';
      this._send('rematch_start', {
        hostSeat: this.mySeat,
        gameOpts: this.gameOpts,
        matchId: this.matchId,
        startedAt: this.startedAt
      });
      this._notify();
    }

    sendChat(text) {
      const clean = String(text || '').trim().slice(0, 140);
      if (!clean) return;
      const item = { fromName: this.playerName, text: clean, mine: true, ts: Date.now() };
      this.chatLog.push(item);
      if (this.mode === 'online') this._send('chat', { text: clean });
      this.lastAction = 'chat';
      this._notify();
    }

    leave(silent) {
      if (this.mode === 'online' && this.adapter && this.netStatus === 'connected') {
        this._send('leave', {});
      }
      this._clearJoinRetry();
      this._clearPingLoop();
      this._cancelAi();
      this._teardownNet();
      this.mode = 'lobby';
      this.subMode = '';
      this.opponentMeta = null;
      this.phase = 'idle';
      this.role = null;
      this.roomCode = '';
      this.hostId = '';
      this.guestId = '';
      this.hostName = '';
      this.guestName = '';
      this.hostAvatar = '';
      this.guestAvatar = '';
      this.hostRank = null;
      this.guestRank = null;
      this.matchId = '';
      this.startedAt = 0;
      this.lastOpponentSeen = 0;
      this.endOverride = null;
      this.myRematch = false;
      this.oppRematch = false;
      this.drawOfferBy = -1;
      this.lastMoveInfo = null;
      this.lastAction = 'leave';
      if (!silent) this._notify();
    }

    _handleEnvelope(env) {
      if (!env || env.v !== 1 || env.room !== this.roomCode || env.from === this.peerId) return;
      const p = env.payload || {};

      if (env.type === 'join') {
        if (this.role !== 'host') return;
        if (!this.guestId || this.guestId === env.from) {
          this.lastOpponentSeen = Date.now();
          this.guestId = env.from;
          this.guestName = String(env.name || 'Khách').slice(0, 20);
          this.guestAvatar = sanitizeAvatar(p.avatar);
          this.guestRank = sanitizeRankInfo(p.rank);
          if (this.phase === 'waiting') {
            this.phase = 'playing';
            this.startedAt = Date.now();
          }
          this._send('welcome', {
            to: env.from,
            hostName: this.hostName,
            guestName: this.guestName,
            hostAvatar: this.hostAvatar,
            guestAvatar: this.guestAvatar,
            hostRank: this.hostRank,
            guestRank: this.guestRank,
            hostSeat: this.mySeat,
            gameOpts: this.gameOpts,
            matchId: this.matchId,
            startedAt: this.startedAt,
            state: this.engine.getState(),
            seq: this.seq,
            drawOfferBy: this.drawOfferBy,
            endOverride: this.endOverride
          });
          this._emit('opponent_joined', { name: this.guestName });
          this.lastAction = 'status';
          this._notify();
        } else {
          this._send('room_full', { to: env.from });
        }
        return;
      }

      if (env.type === 'welcome') {
        if (this.role !== 'guest' || p.to !== this.peerId) return;
        this._clearJoinRetry();
        this.lastOpponentSeen = Date.now();
        this.hostId = env.from;
        this.hostName = String(p.hostName || 'Chủ phòng').slice(0, 20);
        this.guestName = String(p.guestName || this.playerName).slice(0, 20);
        this.hostAvatar = sanitizeAvatar(p.hostAvatar);
        this.guestAvatar = sanitizeAvatar(p.guestAvatar || this.playerAvatar);
        this.hostRank = sanitizeRankInfo(p.hostRank);
        this.guestRank = sanitizeRankInfo(p.guestRank) || this.playerRank;
        this.mySeat = p.hostSeat === 0 ? 1 : 0;
        this.gameOpts = p.gameOpts || {};
        this.matchId = p.matchId || newMatchId();
        this.startedAt = p.startedAt || Date.now();
        this.engine.reset(this.gameOpts);
        if (p.state != null) this.engine.loadState(p.state);
        this.seq = p.seq || 0;
        this.endOverride = p.endOverride || null;
        this.drawOfferBy = typeof p.drawOfferBy === 'number' ? p.drawOfferBy : -1;
        this.phase = (this.endOverride || this.engine.isFinished()) ? 'finished' : 'playing';
        this.lastMoveInfo = null;
        this.lastAction = 'sync';
        this._emit('joined', { hostName: this.hostName });
        this._notify();
        return;
      }

      if (env.type === 'room_full') {
        if (this.role !== 'guest' || p.to !== this.peerId) return;
        this._clearJoinRetry();
        this._emit('error', { message: 'Phòng ' + this.roomCode + ' đã đủ 2 người!' });
        this.leave();
        return;
      }

      if (!this._isOpponent(env.from)) return;
      this.lastOpponentSeen = Date.now();

      switch (env.type) {
        case 'move': {
          if (this.phase !== 'playing') return;
          const mSeq = Number(p.seq || 0);
          if (mSeq <= this.seq) return;
          if (mSeq > this.seq + 1 || this.engine.getTurn() === this.mySeat) {
            this._send('sync_req', {});
            return;
          }
          const res = this.engine.applyMove(p.move);
          if (res && res.ok) {
            this.seq = mSeq;
            this.drawOfferBy = -1;
            this.lastMoveInfo = res;
            this.lastAction = 'move';
            if (this.engine.isFinished()) this.phase = 'finished';
            this._notify();
          } else {
            this._send('sync_req', {});
          }
          break;
        }

        case 'sync_req':
          if (this.role === 'host') {
            this._send('sync_res', {
              to: env.from,
              hostSeat: this.mySeat,
              hostName: this.hostName,
              guestName: this.guestName,
              hostAvatar: this.hostAvatar,
              guestAvatar: this.guestAvatar,
              hostRank: this.hostRank,
              guestRank: this.guestRank,
              gameOpts: this.gameOpts,
              matchId: this.matchId,
              startedAt: this.startedAt,
              state: this.engine.getState(),
              seq: this.seq,
              drawOfferBy: this.drawOfferBy,
              endOverride: this.endOverride
            });
          }
          break;

        case 'sync_res':
          if (this.role !== 'guest' || p.to !== this.peerId) return;
          this.mySeat = p.hostSeat === 0 ? 1 : 0;
          this.hostName = String(p.hostName || this.hostName).slice(0, 20);
          this.guestName = String(p.guestName || this.guestName).slice(0, 20);
          this.hostAvatar = sanitizeAvatar(p.hostAvatar);
          this.guestAvatar = sanitizeAvatar(p.guestAvatar || this.playerAvatar);
          this.hostRank = sanitizeRankInfo(p.hostRank);
          this.guestRank = sanitizeRankInfo(p.guestRank) || this.playerRank;
          this.gameOpts = p.gameOpts || this.gameOpts;
          this.matchId = p.matchId || this.matchId || newMatchId();
          this.startedAt = p.startedAt || this.startedAt || Date.now();
          this.engine.loadState(p.state);
          this.seq = p.seq || 0;
          this.endOverride = p.endOverride || null;
          this.drawOfferBy = typeof p.drawOfferBy === 'number' ? p.drawOfferBy : -1;
          this.phase = (this.endOverride || this.engine.isFinished()) ? 'finished' : 'playing';
          this.lastMoveInfo = null;
          this.lastAction = 'sync';
          this._notify();
          break;

        case 'profile': {
          const oppName = String(p.name || env.name || '').trim().slice(0, 20);
          const oppAv = sanitizeAvatar(p.avatar);
          const hasRank = p.rank !== undefined;
          const oppRank = hasRank ? sanitizeRankInfo(p.rank) : undefined;
          if (this.role === 'host') {
            if (oppName) this.guestName = oppName;
            this.guestAvatar = oppAv;
            if (hasRank) this.guestRank = oppRank;
          } else {
            if (oppName) this.hostName = oppName;
            this.hostAvatar = oppAv;
            if (hasRank) this.hostRank = oppRank;
          }
          this.lastAction = 'profile';
          this._notify();
          break;
        }

        case 'resign':
          if (this.phase !== 'playing') return;
          this.endOverride = { winner: this.mySeat, draw: false, reason: 'opponent_resign' };
          this.phase = 'finished';
          this.drawOfferBy = -1;
          this.lastAction = 'result';
          this._notify();
          break;

        case 'draw_offer':
          if (this.phase !== 'playing' || this.mySeat < 0) return;
          if (p.seq !== undefined && Number(p.seq) < this.seq) return;
          if (this.drawOfferBy === this.mySeat) {
            this.drawOfferBy = -1;
            this.endOverride = { winner: null, draw: true, reason: 'agreement' };
            this.phase = 'finished';
            this._send('draw_resp', { accept: true });
            this.lastAction = 'result';
          } else {
            this.drawOfferBy = 1 - this.mySeat;
            this.lastAction = 'draw';
          }
          this._notify();
          break;

        case 'draw_resp':
          if (this.phase !== 'playing' || this.drawOfferBy !== this.mySeat) return;
          this.drawOfferBy = -1;
          if (p.accept) {
            this.endOverride = { winner: null, draw: true, reason: 'agreement' };
            this.phase = 'finished';
            this.lastAction = 'result';
          } else {
            this._emit('info', { message: 'Đối thủ từ chối cầu hòa.' });
            this.lastAction = 'draw';
          }
          this._notify();
          break;

        case 'timeout': {
          if (this.phase !== 'playing') return;
          const loser = p.loser === 0 ? 0 : 1;
          this._resolveTimeout(loser);
          this.lastAction = 'result';
          this._notify();
          break;
        }

        case 'rematch_req':
          if (this.phase !== 'finished') return;
          this.oppRematch = true;
          if (this.role === 'host' && this.myRematch) {
            this._hostStartRematch();
          } else {
            this.lastAction = 'status';
            this._notify();
          }
          break;

        case 'rematch_start':
          if (this.role !== 'guest') return;
          this.mySeat = p.hostSeat === 0 ? 1 : 0;
          this.gameOpts = p.gameOpts || this.gameOpts;
          this.matchId = p.matchId || newMatchId();
          this.startedAt = p.startedAt || Date.now();
          this.engine.reset(this.gameOpts);
          this.seq = 0;
          this.endOverride = null;
          this.myRematch = false;
          this.oppRematch = false;
          this.drawOfferBy = -1;
          this.phase = 'playing';
          this.lastMoveInfo = null;
          this.lastAction = 'reset';
          this._notify();
          break;

        case 'chat':
          this.chatLog.push({
            fromName: String(env.name || 'Đối thủ').slice(0, 20),
            text: String(p.text || '').slice(0, 140),
            mine: false,
            ts: env.ts || Date.now()
          });
          this.lastAction = 'chat';
          this._notify();
          break;

        case 'leave':
          this._emit('opponent_left', { name: env.name || 'Đối thủ' });
          this.lastAction = 'status';
          this._notify();
          break;

        case 'ping':
          this._send('pong', {});
          break;

        case 'pong':
          this.lastAction = 'pong';
          this._notify();
          break;
      }
    }

    _cancelAi() {
      this._clearAiTimer();
      this._aiReqId++;
      this.aiThinking = false;
      if (typeof this.onAiCancel === 'function') {
        try { this.onAiCancel(); } catch (_) {}
      }
      if (this.engine && typeof this.engine.cancelAi === 'function') {
        try { this.engine.cancelAi(); } catch (_) {}
      }
    }

    _applyAiResult(move, reqId) {
      if (reqId !== this._aiReqId) return;
      if (this.mode !== 'ai' || this.phase !== 'playing' || !this.engine) {
        this.aiThinking = false;
        return;
      }
      if (this.engine.getTurn() === this.mySeat) {
        this.aiThinking = false;
        return;
      }
      this.aiThinking = false;
      if (!move) {
        this.lastAction = 'status';
        this._notify();
        return;
      }

      const evalMeta = (typeof move === 'object' && move.evalMeta) ? move.evalMeta : null;
      const cleanMove = (typeof move === 'object' && evalMeta)
        ? { from: move.from, to: move.to, promo: move.promo || '' }
        : move;

      const res = this.engine.applyMove(cleanMove);
      if (res && res.ok) {
        this.seq++;
        this.lastMoveInfo = evalMeta ? Object.assign({}, res, { evalMeta: evalMeta }) : res;
        this.lastAction = 'move';
        if (this.engine.isFinished()) this.phase = 'finished';
        this._notify();
        return;
      }

      // Dự phòng nếu engine bất đồng bộ trả nước không khớp bàn cờ hiện tại
      if (typeof this.engine.computeAiMove === 'function') {
        const fb = this.engine.computeAiMove(this.aiLevel);
        if (fb) {
          const r2 = this.engine.applyMove(fb);
          if (r2 && r2.ok) {
            this.seq++;
            this.lastMoveInfo = r2;
            this.lastAction = 'move';
            if (this.engine.isFinished()) this.phase = 'finished';
            this._notify();
            return;
          }
        }
      }
      this.lastAction = 'status';
      this._notify();
    }

    _scheduleAiTurn() {
      this._cancelAi();
      const reqId = this._aiReqId;
      const startTs = Date.now();
      this.aiThinking = true;
      this.lastAction = 'status';
      this._notify();

      const finishAfterMinDelay = (move) => {
        if (reqId !== this._aiReqId) return;
        const elapsed = Date.now() - startTs;
        const wait = Math.max(0, this.aiDelayMs - elapsed);
        if (wait <= 16) {
          this._applyAiResult(move, reqId);
        } else {
          this._aiTimer = setTimeout(() => {
            this._aiTimer = null;
            this._applyAiResult(move, reqId);
          }, wait);
        }
      };

      const useProvider = typeof this.aiMoveProvider === 'function' &&
        this.subMode === 'ranked' &&
        this.opponentMeta;

      if (useProvider) {
        Promise.resolve()
          .then(() => this.aiMoveProvider(this.engine, this.opponentMeta, this.aiLevel, () => reqId === this._aiReqId))
          .then((mv) => finishAfterMinDelay(mv))
          .catch(() => {
            if (reqId !== this._aiReqId) return;
            const fb = (this.engine && typeof this.engine.computeAiMove === 'function')
              ? this.engine.computeAiMove(this.aiLevel)
              : null;
            finishAfterMinDelay(fb);
          });
        return;
      }

      this._aiTimer = setTimeout(() => {
        this._aiTimer = null;
        if (reqId !== this._aiReqId) return;
        if (this.mode !== 'ai' || this.phase !== 'playing' || !this.engine) {
          this.aiThinking = false;
          return;
        }
        if (this.engine.getTurn() === this.mySeat) {
          this.aiThinking = false;
          return;
        }
        const mv = typeof this.engine.computeAiMove === 'function'
          ? this.engine.computeAiMove(this.aiLevel)
          : null;
        if (mv && typeof mv.then === 'function') {
          mv.then((resolved) => this._applyAiResult(resolved, reqId))
            .catch(() => this._applyAiResult(null, reqId));
        } else {
          this._applyAiResult(mv, reqId);
        }
      }, this.aiDelayMs);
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
    AI_LEVEL_LABELS: AI_LEVEL_LABELS,
    sanitizeAvatar: sanitizeAvatar,
    sanitizeRankInfo: sanitizeRankInfo,
    prefs: { load: loadPref, save: savePref, remove: removePref },
    copyText: copyText,
    toast: toast,
    haptic: haptic,
    isOnline: isOnline,
    listChessIcons: listChessIcons,
    hasAsset: hasAsset,
    closeHub: () => { if (bridge && bridge.closeHub) bridge.closeHub(); },
    setBackHandler: (fn) => { backHandler = fn; },
    handleBack: () => (typeof backHandler === 'function' ? Boolean(backHandler()) : false),
    setDestroyHandler: (fn) => { destroyHandler = fn; },
    destroy: () => { if (typeof destroyHandler === 'function') destroyHandler(); }
  };
})(window);
