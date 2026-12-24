(function (global) {
  'use strict';

  // Thứ tự ưu tiên tên file Stockfish trong app/src/main/assets/boardgames/vendor/
  const CANDIDATE_SCRIPTS = [
    'vendor/stockfish-19-lite-single.js',
    'vendor/stockfish-18-lite-single.js',
    'vendor/stockfish-17.1-lite-single.js',
    'vendor/stockfish-nnue-16-single.js',
    'vendor/stockfish.js'
  ];

  const UCI_RE = /^([a-h][1-8])([a-h][1-8])([qrbn]?)$/i;
  const INFO_MULTIPV_RE = /\bmultipv\s+(\d+)/;
  const INFO_DEPTH_RE = /\bdepth\s+(\d+)/;
  const INFO_SCORE_CP_RE = /\bscore\s+cp\s+(-?\d+)/;
  const INFO_SCORE_MATE_RE = /\bscore\s+mate\s+(-?\d+)/;
  const INFO_PV_RE = /\bpv\s+([a-h][1-8][a-h][1-8][qrbn]?)/i;

  function hasRelAsset(relPath) {
    try {
      const b = global.HinaBridge;
      if (b && typeof b.hasAsset === 'function') {
        return Boolean(b.hasAsset(relPath));
      }
      const core = global.HinaBoardCore;
      if (core && typeof core.hasAsset === 'function') {
        return core.hasAsset(relPath);
      }
    } catch (_) {}
    return null;
  }

  function findAvailableScript() {
    for (let i = 0; i < CANDIDATE_SCRIPTS.length; i++) {
      const rel = CANDIDATE_SCRIPTS[i];
      const exists = hasRelAsset('boardgames/' + rel);
      if (exists === true) return rel;
    }
    return '';
  }

  function weightedPick(lines, weights) {
    if (!lines.length) return null;
    if (lines.length === 1) return lines[0];
    const ws = [];
    let sum = 0;
    for (let i = 0; i < lines.length; i++) {
      const w = (Array.isArray(weights) && typeof weights[i] === 'number') ? Math.max(0, weights[i]) : (1 / (i + 1));
      ws.push(w);
      sum += w;
    }
    if (sum <= 0) return lines[0];
    let r = Math.random() * sum;
    for (let i = 0; i < lines.length; i++) {
      r -= ws[i];
      if (r <= 0) return lines[i];
    }
    return lines[lines.length - 1];
  }

  function parseUci(uci) {
    const m = UCI_RE.exec(String(uci || '').trim());
    if (!m) return null;
    return { from: m[1].toLowerCase(), to: m[2].toLowerCase(), promo: (m[3] || '').toLowerCase() };
  }

  class StockfishManager {
    constructor() {
      this.worker = null;
      this.scriptUrl = '';
      this.status = 'idle'; // 'idle' | 'loading' | 'ready' | 'missing' | 'error'
      this.lastError = '';

      this._initPromise = null;
      this._uciResolve = null;
      this._readyQueue = [];
      this._currentJob = null;
      this._jobSeq = 0;
      this._lastSkill = -1;
      this._lastMultiPv = -1;
    }

    isAvailable() {
      if (this.status === 'ready') return true;
      if (this.status === 'missing') return false;
      return Boolean(findAvailableScript());
    }

    getStatus() {
      return {
        status: this.status,
        scriptUrl: this.scriptUrl,
        error: this.lastError
      };
    }

    init() {
      if (this.status === 'ready' && this.worker) return Promise.resolve(true);
      if (this.status === 'missing') return Promise.resolve(false);
      if (this._initPromise) return this._initPromise;

      const script = findAvailableScript();
      if (!script) {
        this.status = 'missing';
        this.lastError = 'Chưa tìm thấy file Stockfish trong vendor/';
        return Promise.resolve(false);
      }

      this.scriptUrl = script;
      this.status = 'loading';
      this._initPromise = new Promise((resolve) => {
        let settled = false;
        const finish = (ok, err) => {
          if (settled) return;
          settled = true;
          clearTimeout(timer);
          if (!ok) {
            this.status = 'error';
            this.lastError = err || 'Không khởi tạo được Worker Stockfish';
            this.dispose(true);
            resolve(false);
          } else {
            this.status = 'ready';
            this.lastError = '';
            resolve(true);
          }
          this._initPromise = null;
        };

        const timer = setTimeout(() => {
          finish(false, 'Stockfish khởi tạo quá thời gian (10s)');
        }, 10000);

        try {
          const w = new Worker(script);
          this.worker = w;
          w.onmessage = (e) => {
            const raw = (typeof e.data === 'string') ? e.data : (e.data ? String(e.data) : '');
            const lines = raw.split(/\r?\n/);
            for (let i = 0; i < lines.length; i++) {
              const line = lines[i].trim();
              if (line) this._onLine(line);
            }
          };
          w.onerror = (err) => {
            finish(false, (err && err.message) ? err.message : 'Lỗi tải Worker/WASM');
          };

          this._uciResolve = () => {
            this._send('setoption name Threads value 1');
            this._send('setoption name Hash value 16');
            this._waitReady(4000).then((ok) => finish(ok, ok ? '' : 'Stockfish không phản hồi readyok'));
          };
          this._send('uci');
        } catch (err) {
          finish(false, err && err.message ? err.message : 'Worker bị chặn');
        }
      });

      return this._initPromise;
    }

    _send(cmd) {
      if (this.worker) {
        try { this.worker.postMessage(cmd); } catch (_) {}
      }
    }

    _waitReady(timeoutMs) {
      return new Promise((resolve) => {
        if (!this.worker) { resolve(false); return; }
        let done = false;
        const entry = (ok) => {
          if (done) return;
          done = true;
          clearTimeout(t);
          resolve(ok);
        };
        const t = setTimeout(() => {
          const idx = this._readyQueue.indexOf(entry);
          if (idx >= 0) this._readyQueue.splice(idx, 1);
          entry(false);
        }, timeoutMs || 3500);
        this._readyQueue.push(entry);
        this._send('isready');
      });
    }

    _onLine(line) {
      if (line === 'uciok') {
        const fn = this._uciResolve;
        this._uciResolve = null;
        if (fn) fn();
        return;
      }
      if (line === 'readyok') {
        const fn = this._readyQueue.shift();
        if (fn) fn(true);
        return;
      }

      const job = this._currentJob;
      if (!job) return;

      if (line.indexOf('info ') === 0 && line.indexOf(' pv ') >= 0) {
        // Bỏ qua các dòng bound tạm nếu không chứa giá trị chính xác
        if (line.indexOf('upperbound') >= 0 || line.indexOf('lowerbound') >= 0) return;
        const mpvM = INFO_MULTIPV_RE.exec(line);
        const mpv = mpvM ? parseInt(mpvM[1], 10) : 1;
        const depthM = INFO_DEPTH_RE.exec(line);
        const depth = depthM ? parseInt(depthM[1], 10) : 0;
        const pvM = INFO_PV_RE.exec(line);
        if (!pvM) return;

        let cp = null;
        let mate = null;
        const cpM = INFO_SCORE_CP_RE.exec(line);
        const mateM = INFO_SCORE_MATE_RE.exec(line);
        if (mateM) {
          mate = parseInt(mateM[1], 10);
          cp = mate > 0 ? (30000 - mate * 100) : (-30000 - mate * 100);
        } else if (cpM) {
          cp = parseInt(cpM[1], 10);
        }

        const prev = job.pvMap[mpv];
        if (!prev || depth >= prev.depth) {
          job.pvMap[mpv] = { mpv: mpv, depth: depth, uci: pvM[1].toLowerCase(), cp: cp, mate: mate };
        }
        return;
      }

      if (line.indexOf('bestmove ') === 0) {
        const parts = line.split(/\s+/);
        const bestUci = (parts[1] && parts[1] !== '(none)') ? parts[1].toLowerCase() : '';
        this._currentJob = null;
        clearTimeout(job.timer);
        job.resolve({ bestUci: bestUci, pvMap: job.pvMap });
      }
    }

    cancel() {
      const job = this._currentJob;
      this._currentJob = null;
      if (job) {
        clearTimeout(job.timer);
        this._send('stop');
        job.resolve(null);
      }
    }

    dispose(keepStatus) {
      this.cancel();
      while (this._readyQueue.length) {
        const fn = this._readyQueue.shift();
        try { fn(false); } catch (_) {}
      }
      if (this.worker) {
        try { this.worker.terminate(); } catch (_) {}
        this.worker = null;
      }
      this._lastSkill = -1;
      this._lastMultiPv = -1;
      if (!keepStatus) this.status = 'idle';
    }

    async _runSearch(fen, cfg) {
      const ready = await this.init();
      if (!ready || !this.worker) return null;

      if (this._currentJob) this.cancel();
      const barrierOk = await this._waitReady(3500);
      if (!barrierOk || !this.worker) return null;

      const skill = Math.max(0, Math.min(20, Math.round(Number(cfg.skill != null ? cfg.skill : 10))));
      const multiPv = Math.max(1, Math.min(5, Math.round(Number(cfg.multiPv || 1))));
      const depth = Math.max(0, Math.round(Number(cfg.depth || 0)));
      const movetimeMs = Math.max(0, Math.round(Number(cfg.movetimeMs || 0)));

      if (this._lastSkill !== skill) {
        this._send('setoption name Skill Level value ' + skill);
        this._lastSkill = skill;
      }
      if (this._lastMultiPv !== multiPv) {
        this._send('setoption name MultiPV value ' + multiPv);
        this._lastMultiPv = multiPv;
      }
      this._send('position fen ' + fen);

      let goCmd = 'go';
      if (depth > 0 && movetimeMs > 0) goCmd = 'go depth ' + depth + ' movetime ' + movetimeMs;
      else if (depth > 0) goCmd = 'go depth ' + depth;
      else if (movetimeMs > 0) goCmd = 'go movetime ' + movetimeMs;
      else goCmd = 'go movetime 500';

      const jobId = ++this._jobSeq;
      const hardTimeout = Math.max(4500, (movetimeMs || 1500) + 4000);

      return new Promise((resolve) => {
        const job = {
          id: jobId,
          pvMap: Object.create(null),
          resolve: resolve,
          timer: setTimeout(() => {
            if (this._currentJob && this._currentJob.id === jobId) {
              this._send('stop');
              setTimeout(() => {
                if (this._currentJob && this._currentJob.id === jobId) {
                  this._currentJob = null;
                  resolve(null);
                }
              }, 1200);
            }
          }, hardTimeout)
        };
        this._currentJob = job;
        this._send(goCmd);
      });
    }

    async pickMove(engine, botMeta, fallbackLevel, isValidFn) {
      const valid = typeof isValidFn === 'function' ? isValidFn : (() => true);
      const fb = (botMeta && botMeta.fallbackLevel) || fallbackLevel || 'medium';
      const fallbackMove = () => {
        if (!valid() || !engine || typeof engine.computeAiMove !== 'function') return null;
        return engine.computeAiMove(fb);
      };

      const cfg = (botMeta && botMeta.sfConfig) ? botMeta.sfConfig : { skill: 10, depth: 6, movetimeMs: 400, multiPv: 1 };
      const fen = engine && typeof engine.getFen === 'function' ? engine.getFen() : '';
      if (!fen) return fallbackMove();

      const res = await this._runSearch(fen, cfg);
      if (!valid()) return null;
      if (!res) return fallbackMove();

      const keys = Object.keys(res.pvMap).map(Number).sort((a, b) => a - b);
      const lines = keys.map((k) => res.pvMap[k]).filter(Boolean);

      let chosenUci = res.bestUci;
      let chosenInfo = lines[0] || null;
      if ((cfg.multiPv || 1) > 1 && lines.length > 1) {
        const pick = weightedPick(lines, cfg.pickWeights);
        if (pick && pick.uci) {
          chosenUci = pick.uci;
          chosenInfo = pick;
        }
      }

      const parsed = parseUci(chosenUci);
      if (!parsed) return fallbackMove();

      return {
        from: parsed.from,
        to: parsed.to,
        promo: parsed.promo || '',
        evalMeta: chosenInfo ? {
          botCp: chosenInfo.cp,
          botMate: chosenInfo.mate,
          depth: chosenInfo.depth,
          uci: chosenUci
        } : null
      };
    }

    async analyzeFen(fen, movetimeMs) {
      if (!fen || !this.isAvailable()) return null;
      const res = await this._runSearch(fen, {
        skill: 20,
        depth: 0,
        movetimeMs: Math.max(120, Math.min(1200, Number(movetimeMs) || 260)),
        multiPv: 1
      });
      if (!res || !res.pvMap[1]) return null;
      return res.pvMap[1];
    }
  }

  global.HinaStockfish = new StockfishManager();
})(window);
