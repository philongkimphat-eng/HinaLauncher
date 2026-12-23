(function (global) {
  'use strict';

  const START_FEN = 'rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1';
  const FILES = 'abcdefgh';
  const PROMO_CHARS = { 2: 'n', 3: 'b', 4: 'r', 5: 'q' };
  const PROMO_TYPES = { n: 2, b: 3, r: 4, q: 5 };
  const PIECE_SAN = ['', '', 'N', 'B', 'R', 'Q', 'K'];
  const CHAR_TO_PIECE = {
    P: 1, N: 2, B: 3, R: 4, Q: 5, K: 6,
    p: -1, n: -2, b: -3, r: -4, q: -5, k: -6
  };
  const PIECE_TO_CHAR = {
    1: 'P', 2: 'N', 3: 'B', 4: 'R', 5: 'Q', 6: 'K',
    '-1': 'p', '-2': 'n', '-3': 'b', '-4': 'r', '-5': 'q', '-6': 'k'
  };
  const MAT_VAL = [0, 1, 3, 3, 5, 9, 0];

  // 6 thế cờ / khai cuộc / tàn cuộc luyện tập sẵn
  const PRESETS = [
    {
      id: 'standard',
      title: 'Ván chuẩn',
      desc: 'Khai cuộc tiêu chuẩn 32 quân',
      fen: START_FEN
    },
    {
      id: 'mate_in_1',
      title: 'Chiếu bí 1 nước',
      desc: 'Trắng đi — kết liễu ngay!',
      fen: '6k1/5ppp/8/8/8/8/4QPPP/6K1 w - - 0 1'
    },
    {
      id: 'back_rank',
      title: 'Bẫy hàng cuối',
      desc: 'Trắng đi — chiếu bí 2 nước',
      fen: '3r2k1/5ppp/8/8/8/5Q2/5PPP/3R2K1 w - - 0 1'
    },
    {
      id: 'italian',
      title: 'Khai cuộc Ý (Italian)',
      desc: '1.e4 e5 2.Nf3 Nc6 3.Bc4',
      fen: 'r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R b KQkq - 3 3'
    },
    {
      id: 'sicilian',
      title: 'Sicilian Defense',
      desc: '1.e4 c5 2.Nf3 d6 3.d4 cxd4 4.Nxd4',
      fen: 'rnbqkbnr/pp2pppp/3p4/8/3NP3/8/PPP2PPP/RNBQKB1R b KQkq - 0 4'
    },
    {
      id: 'lucena',
      title: 'Tàn cuộc Lucena',
      desc: 'Bài học kinh điển Xe + Tốt',
      fen: '1K1k4/1P6/8/8/8/8/r7/4R3 w - - 0 1'
    }
  ];

  // ────────── ZOBRIST DETERMINISTIC PRNG ──────────
  function mulberry32(seed) {
    let a = seed >>> 0;
    return function () {
      a |= 0;
      a = (a + 0x6D2B79F5) | 0;
      let t = Math.imul(a ^ (a >>> 15), 1 | a);
      t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
      return (t ^ (t >>> 14)) | 0;
    };
  }
  const rng = mulberry32(0x48494E41);
  const Z_PIECE = [];
  for (let p = 0; p < 13; p++) {
    const arr = [];
    for (let sq = 0; sq < 64; sq++) arr.push([rng(), rng()]);
    Z_PIECE.push(arr);
  }
  const Z_CASTLE = [];
  for (let i = 0; i < 16; i++) Z_CASTLE.push([rng(), rng()]);
  const Z_EP = [];
  for (let i = 0; i < 9; i++) Z_EP.push([rng(), rng()]);
  const Z_TURN = [rng(), rng()];

  function pIdx(piece) { return piece + 6; } // -6..6 -> 0..12

  // ────────── PIECE-SQUARE TABLES (PeSTO MG/EG, gop White) ──────────
  const MG_VAL = [0, 82, 337, 365, 477, 1025, 0];
  const EG_VAL = [0, 94, 281, 297, 512, 936, 0];
  const PHASE_W = [0, 0, 1, 1, 2, 4, 0];

  const PST_MG = [
    null,
    [ // P
        0,   0,   0,   0,   0,   0,  0,   0,
       98, 134,  61,  95,  68, 126, 34, -11,
       -6,   7,  26,  31,  65,  56, 25, -20,
      -14,  13,   6,  21,  23,  12, 17, -23,
      -27,  -2,  -5,  12,  17,   6, 10, -25,
      -26,  -4,  -4, -10,   3,   3, 33, -12,
      -35,  -1, -20, -23, -15,  24, 38, -22,
        0,   0,   0,   0,   0,   0,  0,   0
    ],
    [ // N
      -167, -89, -34, -49,  61, -97, -15, -107,
       -73, -41,  72,  36,  23,  62,   7,  -17,
       -47,  60,  37,  65,  84, 129,  73,   44,
        -9,  17,  19,  53,  37,  69,  18,   22,
       -13,   4,  16,  13,  28,  19,  21,   -8,
       -23,  -9,  12,  10,  19,  17,  25,  -16,
       -29, -53, -12,  -3,  -1,  18, -14,  -19,
      -105, -21, -58, -33, -17, -28, -19,  -23
    ],
    [ // B
      -29,   4, -82, -37, -25, -42,   7,  -8,
      -26,  16, -18, -13,  30,  59,  18, -47,
      -16,  37,  43,  40,  35,  50,  37,  -2,
       -4,   5,  19,  50,  37,  37,   7,  -2,
       -6,  13,  13,  26,  34,  12,  10,   4,
        0,  15,  15,  15,  14,  27,  18,  10,
        4,  15,  16,   0,   7,  21,  33,   1,
      -33,  -3, -14, -21, -13, -12, -39, -21
    ],
    [ // R
       32,  42,  32,  51, 63,  9,  31,  43,
       27,  32,  58,  62, 80, 67,  26,  44,
       -5,  19,  26,  36, 17, 45,  61,  16,
      -24, -11,   7,  26, 24, 35,  -8, -20,
      -36, -26, -12,  -1,  9, -7,   6, -23,
      -45, -25, -16, -17,  3,  0,  -5, -33,
      -44, -16, -20,  -9, -1, 11,  -6, -71,
      -19, -13,   1,  17, 16,  7, -37, -26
    ],
    [ // Q
      -28,   0,  29,  12,  59,  44,  43,  45,
      -24, -39,  -5,   1, -16,  57,  28,  54,
      -13, -17,   7,   8,  29,  56,  47,  57,
      -27, -27, -16, -16,  -1,  17,  -2,   1,
       -9, -26,  -9, -10,  -2,  -4,   3,  -3,
      -14,   2, -11,  -2,  -5,   2,  14,   5,
      -35,  -8,  11,   2,   8,  15,  -3,   1,
       -1, -18,  -9,  10, -15, -25, -31, -50
    ],
    [ // K
      -65,  23,  16, -15, -56, -34,   2,  13,
       29,  -1, -20,  -7,  -8,  -4, -38, -29,
       -9,  24,   2, -16, -20,   6,  22, -22,
      -17, -20, -12, -27, -30, -25, -14, -36,
      -49,  -1, -27, -39, -46, -44, -33, -51,
      -14, -14, -22, -46, -44, -30, -15, -27,
        1,   7,  -8, -64, -43, -16,   9,   8,
      -15,  36,  12, -54,   8, -28,  24,  14
    ]
  ];

  const PST_EG = [
    null,
    [ // P
        0,   0,   0,   0,   0,   0,   0,   0,
      178, 173, 158, 134, 147, 132, 165, 187,
       94, 100,  85,  67,  56,  53,  82,  84,
       32,  24,  13,   5,  -2,   4,  17,  17,
       13,   9,  -3,  -7,  -7,  -8,   3,  -1,
        4,   7,  -6,   1,   0,  -5,  -1,  -8,
       13,   8,   8,  10,  13,   0,   2,  -7,
        0,   0,   0,   0,   0,   0,   0,   0
    ],
    [ // N
      -58, -38, -13, -28, -31, -27, -63, -99,
      -25,  -8, -25,  -2,  -9, -25, -24, -52,
      -24, -20,  10,   9,  -1,  -9, -19, -41,
      -17,   3,  22,  22,  22,  11,   8, -18,
      -18,  -6,  16,  25,  16,  17,   4, -18,
      -23,  -3,  -1,  15,  10,  -3, -20, -22,
      -42, -20, -10,  -5,  -2, -20, -23, -44,
      -29, -51, -23, -15, -22, -18, -50, -64
    ],
    [ // B
      -14, -21, -11,  -8, -7,  -9, -17, -24,
       -8,  -4,   7, -12, -3, -13,  -4, -14,
        2,  -8,   0,  -1, -2,   6,   0,   4,
       -3,   9,  12,   9, 14,  10,   3,   2,
       -6,   3,  13,  19,  7,  10,  -3,  -9,
      -12,  -3,   8,  10, 13,   3,  -7, -15,
      -14, -18,  -7,  -1,  4,  -9, -15, -27,
      -23,  -9, -23,  -5, -9, -16,  -5, -17
    ],
    [ // R
      13, 10, 18, 15, 12,  12,   8,   5,
      11, 13, 13, 11, -3,   3,   8,   3,
       7,  7,  7,  5,  4,  -3,  -5,  -3,
       4,  3, 13,  1,  2,   1,  -1,   2,
       3,  5,  8,  4, -5,  -6,  -8, -11,
      -4,  0, -5, -1, -7, -12,  -8, -16,
      -6, -6,  0,  2, -9,  -9, -11,  -3,
      -9,  2,  3, -1, -5, -13,   4, -20
    ],
    [ // Q
       -9,  22,  22,  27,  27,  19,  10,  20,
      -17,  20,  32,  41,  58,  25,  30,   0,
      -20,   6,   9,  49,  47,  35,  19,   9,
        3,  22,  24,  45,  57,  40,  57,  36,
      -18,  28,  19,  47,  31,  34,  39,  23,
      -16, -27,  15,   6,   9,  17,  10,   5,
      -22, -23, -30, -16, -16, -23, -36, -32,
      -33, -28, -22, -43,  -5, -32, -20, -41
    ],
    [ // K
      -74, -35, -18, -18, -11,  15,   4, -17,
      -12,  17,  14,  17,  17,  38,  23,  11,
       10,  17,  23,  15,  20,  45,  44,  13,
       -8,  22,  24,  27,  26,  33,  26,   3,
      -18,  -4,  21,  24,  27,  23,   9, -11,
      -19,  -3,  11,  21,  23,  16,   7,  -9,
      -27, -11,   4,  13,  14,   4,  -5, -17,
      -53, -34, -21, -11, -28, -14, -24, -43
    ]
  ];

  // Sách khai cuộc cơ bản (khóa: "<placement> <turn> <castling>")
  const OPENING_BOOK = {
    'rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq': ['e2e4', 'd2d4', 'c2c4', 'g1f3'],
    'rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq': ['e7e5', 'c7c5', 'e7e6', 'c7c6', 'd7d5'],
    'rnbqkbnr/pppppppp/8/8/3P4/8/PPP1PPPP/RNBQKBNR b KQkq': ['d7d5', 'g8f6', 'e7e6'],
    'rnbqkbnr/pppp1ppp/8/4p3/4P3/8/PPPP1PPP/RNBQKBNR w KQkq': ['g1f3', 'f1c4', 'b1c3'],
    'rnbqkbnr/pppp1ppp/8/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R b KQkq': ['b8c6', 'g8f6'],
    'r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq': ['f1b5', 'f1c4', 'd2d4'],
    'r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R b KQkq': ['f8c5', 'g8f6'],
    'r1bqkbnr/pppp1ppp/2n5/1B2p3/4P3/5N2/PPPP1PPP/RNBQK2R b KQkq': ['a7a6', 'g8f6'],
    'rnbqkbnr/pp1ppppp/8/2p5/4P3/8/PPPP1PPP/RNBQKBNR w KQkq': ['g1f3', 'b1c3', 'c2c3'],
    'rnbqkbnr/pp1ppppp/8/2p5/4P3/5N2/PPPP1PPP/RNBQKB1R b KQkq': ['d7d6', 'b8c6', 'e7e6'],
    'rnbqkbnr/ppp1pppp/8/3p4/3P4/8/PPP1PPPP/RNBQKBNR w KQkq': ['c2c4', 'g1f3', 'c1f4'],
    'rnbqkbnr/ppp1pppp/8/3p4/2PP4/8/PP2PPPP/RNBQKBNR b KQkq': ['e7e6', 'c7c6', 'd5c4'],
    'rnbqkb1r/pppppppp/5n2/8/3P4/8/PPP1PPPP/RNBQKBNR w KQkq': ['c2c4', 'g1f3', 'c1f4'],
    'rnbqkb1r/pppppppp/5n2/8/2PP4/8/PP2PPPP/RNBQKBNR b KQkq': ['e7e6', 'g7g6', 'd7d5']
  };

  // ────────── HELPERS ──────────
  function sqToAlg(sq) {
    if (sq < 0 || sq > 63) return '-';
    return FILES[sq & 7] + (8 - (sq >> 3));
  }
  function algToSq(s) {
    if (!s || s.length < 2) return -1;
    const c = FILES.indexOf(s[0]);
    const r = 8 - parseInt(s[1], 10);
    if (c < 0 || r < 0 || r > 7) return -1;
    return (r << 3) | c;
  }
  function parseUci(uci) {
    const s = String(uci || '').trim().toLowerCase();
    if (s.length < 4) return null;
    const from = algToSq(s.slice(0, 2));
    const to = algToSq(s.slice(2, 4));
    const p = s[4] ? (PROMO_TYPES[s[4]] || 0) : 0;
    if (from < 0 || to < 0) return null;
    return { from: from, to: to, promo: p };
  }
  function uciOf(from, to, promo) {
    return sqToAlg(from) + sqToAlg(to) + (promo ? (PROMO_CHARS[promo] || '') : '');
  }
  function pieceColor(p) { return p > 0 ? 0 : (p < 0 ? 1 : -1); }

  const KNIGHT_DIRS = [[-2,-1],[-2,1],[-1,-2],[-1,2],[1,-2],[1,2],[2,-1],[2,1]];
  const BISHOP_DIRS = [[-1,-1],[-1,1],[1,-1],[1,1]];
  const ROOK_DIRS   = [[-1,0],[1,0],[0,-1],[0,1]];
  const QUEEN_DIRS  = [[-1,-1],[-1,1],[1,-1],[1,1],[-1,0],[1,0],[0,-1],[0,1]];

  const MATE_SCORE = 30000;

  // ────────── CHESS ENGINE ──────────
  class ChessEngine {
    constructor() {
      this.board = new Int8Array(64);
      this.turn = 0; // 0=White, 1=Black
      this.castling = 15; // 1=WK,2=WQ,4=BK,8=BQ
      this.ep = -1;
      this.half = 0;
      this.full = 1;
      this.kingSq = [60, 4];
      this.hLo = 0;
      this.hHi = 0;

      this.initialFen = START_FEN;
      this.history = []; // [{from,to,promo,san,uci,color,cap,flags,fenAfter}]
      this.undoStack = [];
      this.repCounts = Object.create(null);
      this.captured = { byWhite: [], byBlack: [] }; // piece types (1..5)
      this.clocks = null; // { baseMs, incMs, w, b }
      this.resultCache = null;

      this.reset({});
    }

    reset(opts) {
      const o = opts || {};
      const fen = (o.fen && String(o.fen).trim()) || START_FEN;
      this.initialFen = fen;
      this.history = [];
      this.undoStack = [];
      this.repCounts = Object.create(null);
      this.captured = { byWhite: [], byBlack: [] };
      this.resultCache = null;

      if (!this._loadFenRaw(fen)) {
        this.initialFen = START_FEN;
        this._loadFenRaw(START_FEN);
      }
      this._pushRep();

      if (o.timeControl && o.timeControl.baseMs > 0) {
        this.clocks = {
          baseMs: o.timeControl.baseMs,
          incMs: o.timeControl.incMs || 0,
          w: o.timeControl.baseMs,
          b: o.timeControl.baseMs
        };
      } else {
        this.clocks = null;
      }
      this._refreshResult();
    }

    setTimeControl(tc) {
      if (tc && tc.baseMs > 0) {
        this.clocks = { baseMs: tc.baseMs, incMs: tc.incMs || 0, w: tc.baseMs, b: tc.baseMs };
      } else {
        this.clocks = null;
      }
    }

    syncClock(color, ms) {
      if (!this.clocks) return;
      const v = Math.max(0, Math.floor(ms));
      if (color === 0) this.clocks.w = v;
      else this.clocks.b = v;
    }

    getClocks() {
      return this.clocks ? {
        baseMs: this.clocks.baseMs,
        incMs: this.clocks.incMs,
        w: this.clocks.w,
        b: this.clocks.b
      } : null;
    }

    _loadFenRaw(fen) {
      const parts = String(fen || '').trim().split(/\s+/);
      if (parts.length < 2) return false;
      const rows = parts[0].split('/');
      if (rows.length !== 8) return false;

      this.board.fill(0);
      let wk = -1, bk = -1;
      for (let r = 0; r < 8; r++) {
        let c = 0;
        const row = rows[r];
        for (let i = 0; i < row.length; i++) {
          const ch = row[i];
          if (ch >= '1' && ch <= '8') {
            c += parseInt(ch, 10);
          } else {
            const p = CHAR_TO_PIECE[ch];
            if (!p || c >= 8) return false;
            const sq = (r << 3) | c;
            this.board[sq] = p;
            if (p === 6) wk = sq;
            if (p === -6) bk = sq;
            c++;
          }
        }
        if (c !== 8) return false;
      }
      if (wk < 0 || bk < 0) return false;
      this.kingSq = [wk, bk];
      this.turn = parts[1] === 'b' ? 1 : 0;

      const cStr = parts[2] || '-';
      let mask = 0;
      if (cStr.indexOf('K') >= 0) mask |= 1;
      if (cStr.indexOf('Q') >= 0) mask |= 2;
      if (cStr.indexOf('k') >= 0) mask |= 4;
      if (cStr.indexOf('q') >= 0) mask |= 8;
      this.castling = mask;

      const epStr = parts[3] || '-';
      this.ep = epStr === '-' ? -1 : algToSq(epStr);
      this.half = Math.max(0, parseInt(parts[4] || '0', 10) || 0);
      this.full = Math.max(1, parseInt(parts[5] || '1', 10) || 1);
      this._recomputeHash();
      return true;
    }

    _recomputeHash() {
      let lo = 0, hi = 0;
      for (let sq = 0; sq < 64; sq++) {
        const p = this.board[sq];
        if (p !== 0) {
          const z = Z_PIECE[pIdx(p)][sq];
          lo ^= z[0]; hi ^= z[1];
        }
      }
      if (this.turn === 1) { lo ^= Z_TURN[0]; hi ^= Z_TURN[1]; }
      lo ^= Z_CASTLE[this.castling][0]; hi ^= Z_CASTLE[this.castling][1];
      const epF = this.ep >= 0 ? (this.ep & 7) : 8;
      lo ^= Z_EP[epF][0]; hi ^= Z_EP[epF][1];
      this.hLo = lo | 0;
      this.hHi = hi | 0;
    }

    _hashKey() {
      return ((this.hHi >>> 0).toString(36)) + '_' + ((this.hLo >>> 0).toString(36));
    }

    _pushRep() {
      const k = this._hashKey();
      this.repCounts[k] = (this.repCounts[k] || 0) + 1;
    }

    _popRep() {
      const k = this._hashKey();
      if (this.repCounts[k] > 1) this.repCounts[k]--;
      else delete this.repCounts[k];
    }

    getFen() {
      let s = '';
      for (let r = 0; r < 8; r++) {
        let empty = 0;
        for (let c = 0; c < 8; c++) {
          const p = this.board[(r << 3) | c];
          if (p === 0) empty++;
          else {
            if (empty > 0) { s += empty; empty = 0; }
            s += PIECE_TO_CHAR[p];
          }
        }
        if (empty > 0) s += empty;
        if (r < 7) s += '/';
      }
      let cs = '';
      if (this.castling & 1) cs += 'K';
      if (this.castling & 2) cs += 'Q';
      if (this.castling & 4) cs += 'k';
      if (this.castling & 8) cs += 'q';
      if (!cs) cs = '-';
      return s + ' ' + (this.turn === 0 ? 'w' : 'b') + ' ' + cs + ' ' +
        (this.ep >= 0 ? sqToAlg(this.ep) : '-') + ' ' + this.half + ' ' + this.full;
    }

    getBoard() {
      return Array.from(this.board);
    }

    getTurn() { return this.turn; }
    getKingSq(color) { return this.kingSq[color]; }

    getState() {
      const compactHist = [];
      for (let i = 0; i < this.history.length; i++) {
        compactHist.push([this.history[i].uci, this.history[i].san]);
      }
      return {
        initialFen: this.initialFen,
        fen: this.getFen(),
        hist: compactHist,
        clocks: this.getClocks()
      };
    }

    loadState(state) {
      if (!state) return;
      const initFen = state.initialFen || START_FEN;
      this.initialFen = initFen;
      this.history = [];
      this.undoStack = [];
      this.repCounts = Object.create(null);
      this.captured = { byWhite: [], byBlack: [] };
      this.resultCache = null;

      if (this._loadFenRaw(initFen) && Array.isArray(state.hist)) {
        this._pushRep();
        let ok = true;
        for (let i = 0; i < state.hist.length; i++) {
          const entry = state.hist[i];
          const uci = Array.isArray(entry) ? entry[0] : (entry && entry.uci);
          const parsed = parseUci(uci);
          if (!parsed) { ok = false; break; }
          const r = this.applyMove({
            from: sqToAlg(parsed.from),
            to: sqToAlg(parsed.to),
            promo: parsed.promo ? PROMO_CHARS[parsed.promo] : ''
          });
          if (!r.ok) { ok = false; break; }
        }
        if (!ok || (state.fen && this.getFen() !== state.fen)) {
          this.history = [];
          this.undoStack = [];
          this.repCounts = Object.create(null);
          this.captured = { byWhite: [], byBlack: [] };
          this._loadFenRaw(state.fen || START_FEN);
          this._pushRep();
        }
      } else {
        this._loadFenRaw(state.fen || START_FEN);
        this._pushRep();
      }
      this.clocks = state.clocks ? {
        baseMs: state.clocks.baseMs,
        incMs: state.clocks.incMs || 0,
        w: state.clocks.w,
        b: state.clocks.b
      } : null;
      this._refreshResult();
    }

    // ────────── ATTACK & CHECK ──────────
    isSquareAttacked(sq, byColor) {
      const r = sq >> 3, c = sq & 7;
      const s = byColor === 0 ? 1 : -1;

      // Tốt
      const pr = r + (byColor === 0 ? 1 : -1);
      if (pr >= 0 && pr < 8) {
        if (c > 0 && this.board[(pr << 3) | (c - 1)] === s) return true;
        if (c < 7 && this.board[(pr << 3) | (c + 1)] === s) return true;
      }
      // Mã
      const kn = 2 * s;
      for (let i = 0; i < 8; i++) {
        const nr = r + KNIGHT_DIRS[i][0], nc = c + KNIGHT_DIRS[i][1];
        if (nr >= 0 && nr < 8 && nc >= 0 && nc < 8 && this.board[(nr << 3) | nc] === kn) return true;
      }
      // Vua
      const kg = 6 * s;
      for (let i = 0; i < 8; i++) {
        const nr = r + QUEEN_DIRS[i][0], nc = c + QUEEN_DIRS[i][1];
        if (nr >= 0 && nr < 8 && nc >= 0 && nc < 8 && this.board[(nr << 3) | nc] === kg) return true;
      }
      // Tượng / Hậu (chéo)
      const bi = 3 * s, qu = 5 * s;
      for (let i = 0; i < 4; i++) {
        let nr = r + BISHOP_DIRS[i][0], nc = c + BISHOP_DIRS[i][1];
        while (nr >= 0 && nr < 8 && nc >= 0 && nc < 8) {
          const p = this.board[(nr << 3) | nc];
          if (p !== 0) {
            if (p === bi || p === qu) return true;
            break;
          }
          nr += BISHOP_DIRS[i][0]; nc += BISHOP_DIRS[i][1];
        }
      }
      // Xe / Hậu (thẳng)
      const rk = 4 * s;
      for (let i = 0; i < 4; i++) {
        let nr = r + ROOK_DIRS[i][0], nc = c + ROOK_DIRS[i][1];
        while (nr >= 0 && nr < 8 && nc >= 0 && nc < 8) {
          const p = this.board[(nr << 3) | nc];
          if (p !== 0) {
            if (p === rk || p === qu) return true;
            break;
          }
          nr += ROOK_DIRS[i][0]; nc += ROOK_DIRS[i][1];
        }
      }
      return false;
    }

    isInCheck(color) {
      return this.isSquareAttacked(this.kingSq[color], 1 - color);
    }

    // ────────── MOVE GEN & MAKE/UNDO ──────────
    _genPseudoMoves(capturesOnly) {
      const moves = [];
      const side = this.turn;
      const sign = side === 0 ? 1 : -1;
      const dir = side === 0 ? -1 : 1;
      const startRank = side === 0 ? 6 : 1;
      const promoRank = side === 0 ? 0 : 7;

      for (let sq = 0; sq < 64; sq++) {
        const p = this.board[sq];
        if (p === 0 || (side === 0 ? p < 0 : p > 0)) continue;
        const type = Math.abs(p);
        const r = sq >> 3, c = sq & 7;

        if (type === 1) {
          const r1 = r + dir;
          if (r1 >= 0 && r1 < 8) {
            // Ăn chéo & en passant
            for (let d = -1; d <= 1; d += 2) {
              const nc = c + d;
              if (nc < 0 || nc >= 8) continue;
              const to = (r1 << 3) | nc;
              const target = this.board[to];
              if (target !== 0 && pieceColor(target) !== side) {
                if (r1 === promoRank) {
                  moves.push({ from: sq, to: to, promo: 5, flags: 'cp' });
                  moves.push({ from: sq, to: to, promo: 4, flags: 'cp' });
                  moves.push({ from: sq, to: to, promo: 3, flags: 'cp' });
                  moves.push({ from: sq, to: to, promo: 2, flags: 'cp' });
                } else {
                  moves.push({ from: sq, to: to, promo: 0, flags: 'c' });
                }
              } else if (to === this.ep) {
                moves.push({ from: sq, to: to, promo: 0, flags: 'ce' });
              }
            }
            // Đi thẳng
            const to1 = (r1 << 3) | c;
            if (this.board[to1] === 0) {
              if (r1 === promoRank) {
                moves.push({ from: sq, to: to1, promo: 5, flags: 'p' });
                if (!capturesOnly) {
                  moves.push({ from: sq, to: to1, promo: 4, flags: 'p' });
                  moves.push({ from: sq, to: to1, promo: 3, flags: 'p' });
                  moves.push({ from: sq, to: to1, promo: 2, flags: 'p' });
                }
              } else if (!capturesOnly) {
                moves.push({ from: sq, to: to1, promo: 0, flags: '' });
                if (r === startRank) {
                  const to2 = ((r + dir * 2) << 3) | c;
                  if (this.board[to2] === 0) {
                    moves.push({ from: sq, to: to2, promo: 0, flags: 'b' });
                  }
                }
              }
            }
          }
        } else if (type === 2) {
          for (let i = 0; i < 8; i++) {
            const nr = r + KNIGHT_DIRS[i][0], nc = c + KNIGHT_DIRS[i][1];
            if (nr < 0 || nr >= 8 || nc < 0 || nc >= 8) continue;
            const to = (nr << 3) | nc;
            const t = this.board[to];
            if (t === 0) {
              if (!capturesOnly) moves.push({ from: sq, to: to, promo: 0, flags: '' });
            } else if (pieceColor(t) !== side) {
              moves.push({ from: sq, to: to, promo: 0, flags: 'c' });
            }
          }
        } else if (type === 3 || type === 4 || type === 5) {
          const dirs = type === 3 ? BISHOP_DIRS : (type === 4 ? ROOK_DIRS : QUEEN_DIRS);
          for (let i = 0; i < dirs.length; i++) {
            let nr = r + dirs[i][0], nc = c + dirs[i][1];
            while (nr >= 0 && nr < 8 && nc >= 0 && nc < 8) {
              const to = (nr << 3) | nc;
              const t = this.board[to];
              if (t === 0) {
                if (!capturesOnly) moves.push({ from: sq, to: to, promo: 0, flags: '' });
              } else {
                if (pieceColor(t) !== side) moves.push({ from: sq, to: to, promo: 0, flags: 'c' });
                break;
              }
              nr += dirs[i][0]; nc += dirs[i][1];
            }
          }
        } else if (type === 6) {
          for (let i = 0; i < 8; i++) {
            const nr = r + QUEEN_DIRS[i][0], nc = c + QUEEN_DIRS[i][1];
            if (nr < 0 || nr >= 8 || nc < 0 || nc >= 8) continue;
            const to = (nr << 3) | nc;
            const t = this.board[to];
            if (t === 0) {
              if (!capturesOnly) moves.push({ from: sq, to: to, promo: 0, flags: '' });
            } else if (pieceColor(t) !== side) {
              moves.push({ from: sq, to: to, promo: 0, flags: 'c' });
            }
          }
          // Nhập thành
          if (!capturesOnly) {
            if (side === 0 && sq === 60) {
              if ((this.castling & 1) && this.board[63] === 4 && !this.board[61] && !this.board[62] &&
                  !this.isSquareAttacked(60, 1) && !this.isSquareAttacked(61, 1) && !this.isSquareAttacked(62, 1)) {
                moves.push({ from: 60, to: 62, promo: 0, flags: 'k' });
              }
              if ((this.castling & 2) && this.board[56] === 4 && !this.board[59] && !this.board[58] && !this.board[57] &&
                  !this.isSquareAttacked(60, 1) && !this.isSquareAttacked(59, 1) && !this.isSquareAttacked(58, 1)) {
                moves.push({ from: 60, to: 58, promo: 0, flags: 'q' });
              }
            } else if (side === 1 && sq === 4) {
              if ((this.castling & 4) && this.board[7] === -4 && !this.board[5] && !this.board[6] &&
                  !this.isSquareAttacked(4, 0) && !this.isSquareAttacked(5, 0) && !this.isSquareAttacked(6, 0)) {
                moves.push({ from: 4, to: 6, promo: 0, flags: 'k' });
              }
              if ((this.castling & 8) && this.board[0] === -4 && !this.board[3] && !this.board[2] && !this.board[1] &&
                  !this.isSquareAttacked(4, 0) && !this.isSquareAttacked(3, 0) && !this.isSquareAttacked(2, 0)) {
                moves.push({ from: 4, to: 2, promo: 0, flags: 'q' });
              }
            }
          }
        }
      }
      return moves;
    }

    _makeInternal(m) {
      const from = m.from, to = m.to;
      const piece = this.board[from];
      const side = this.turn;
      const sign = side === 0 ? 1 : -1;
      const isEp = m.flags.indexOf('e') >= 0;
      const capSq = isEp ? (side === 0 ? to + 8 : to - 8) : to;
      const cap = this.board[capSq];

      const rec = {
        from: from, to: to, piece: piece, cap: cap, capSq: capSq,
        castling: this.castling, ep: this.ep, half: this.half, full: this.full,
        wk: this.kingSq[0], bk: this.kingSq[1],
        hLo: this.hLo, hHi: this.hHi, flags: m.flags, promo: m.promo || 0
      };

      // Cập nhật Zobrist
      let lo = this.hLo, hi = this.hHi;
      const oldEpF = this.ep >= 0 ? (this.ep & 7) : 8;
      lo ^= Z_EP[oldEpF][0]; hi ^= Z_EP[oldEpF][1];
      lo ^= Z_CASTLE[this.castling][0]; hi ^= Z_CASTLE[this.castling][1];
      lo ^= Z_TURN[0]; hi ^= Z_TURN[1];

      let z = Z_PIECE[pIdx(piece)][from];
      lo ^= z[0]; hi ^= z[1];
      this.board[from] = 0;

      if (cap !== 0) {
        z = Z_PIECE[pIdx(cap)][capSq];
        lo ^= z[0]; hi ^= z[1];
        this.board[capSq] = 0;
      }

      const placed = m.promo ? (m.promo * sign) : piece;
      this.board[to] = placed;
      z = Z_PIECE[pIdx(placed)][to];
      lo ^= z[0]; hi ^= z[1];

      if (Math.abs(piece) === 6) {
        this.kingSq[side] = to;
        if (side === 0) this.castling &= ~3;
        else this.castling &= ~12;
        if (m.flags === 'k' || m.flags === 'q') {
          let rFrom, rTo;
          if (side === 0 && m.flags === 'k') { rFrom = 63; rTo = 61; }
          else if (side === 0 && m.flags === 'q') { rFrom = 56; rTo = 59; }
          else if (side === 1 && m.flags === 'k') { rFrom = 7; rTo = 5; }
          else { rFrom = 0; rTo = 3; }
          const rk = this.board[rFrom];
          this.board[rFrom] = 0; this.board[rTo] = rk;
          z = Z_PIECE[pIdx(rk)][rFrom]; lo ^= z[0]; hi ^= z[1];
          z = Z_PIECE[pIdx(rk)][rTo];   lo ^= z[0]; hi ^= z[1];
        }
      }

      // Quyền nhập thành bị mất khi xe đi hoặc bị ăn ở góc
      if (from === 63 || to === 63) this.castling &= ~1;
      if (from === 56 || to === 56) this.castling &= ~2;
      if (from === 7  || to === 7)  this.castling &= ~4;
      if (from === 0  || to === 0)  this.castling &= ~8;

      this.ep = m.flags === 'b' ? ((from + to) >> 1) : -1;
      this.half = (Math.abs(piece) === 1 || cap !== 0) ? 0 : this.half + 1;
      if (side === 1) this.full++;
      this.turn = 1 - side;

      const newEpF = this.ep >= 0 ? (this.ep & 7) : 8;
      lo ^= Z_EP[newEpF][0]; hi ^= Z_EP[newEpF][1];
      lo ^= Z_CASTLE[this.castling][0]; hi ^= Z_CASTLE[this.castling][1];
      this.hLo = lo | 0;
      this.hHi = hi | 0;
      return rec;
    }

    _undoInternal(rec) {
      this.turn = 1 - this.turn;
      this.castling = rec.castling;
      this.ep = rec.ep;
      this.half = rec.half;
      this.full = rec.full;
      this.kingSq[0] = rec.wk;
      this.kingSq[1] = rec.bk;
      this.hLo = rec.hLo;
      this.hHi = rec.hHi;

      this.board[rec.from] = rec.piece;
      this.board[rec.to] = 0;
      if (rec.cap !== 0) this.board[rec.capSq] = rec.cap;

      if (rec.flags === 'k' || rec.flags === 'q') {
        const side = this.turn;
        let rFrom, rTo;
        if (side === 0 && rec.flags === 'k') { rFrom = 63; rTo = 61; }
        else if (side === 0 && rec.flags === 'q') { rFrom = 56; rTo = 59; }
        else if (side === 1 && rec.flags === 'k') { rFrom = 7; rTo = 5; }
        else { rFrom = 0; rTo = 3; }
        this.board[rFrom] = this.board[rTo];
        this.board[rTo] = 0;
      }
    }

    getLegalMoves(capturesOnly) {
      const pseudo = this._genPseudoMoves(Boolean(capturesOnly));
      const mover = this.turn;
      const legal = [];
      for (let i = 0; i < pseudo.length; i++) {
        const m = pseudo[i];
        const rec = this._makeInternal(m);
        if (!this.isSquareAttacked(this.kingSq[mover], 1 - mover)) {
          legal.push(m);
        }
        this._undoInternal(rec);
      }
      return legal;
    }

    getLegalMovesFrom(sq) {
      const all = this.getLegalMoves(false);
      return all.filter(function (m) { return m.from === sq; });
    }

    _formatSan(m, legalAll) {
      if (m.flags === 'k') return 'O-O';
      if (m.flags === 'q') return 'O-O-O';
      const piece = this.board[m.from];
      const type = Math.abs(piece);
      const isCap = m.flags.indexOf('c') >= 0;
      let san = '';
      if (type === 1) {
        if (isCap) san += FILES[m.from & 7] + 'x';
        san += sqToAlg(m.to);
        if (m.promo) san += '=' + PIECE_SAN[m.promo];
      } else {
        san += PIECE_SAN[type];
        let sameFile = false, sameRank = false, dup = false;
        const fr = m.from >> 3, fc = m.from & 7;
        for (let i = 0; i < legalAll.length; i++) {
          const o = legalAll[i];
          if (o.from === m.from || o.to !== m.to) continue;
          if (this.board[o.from] !== piece) continue;
          dup = true;
          if ((o.from & 7) === fc) sameFile = true;
          if ((o.from >> 3) === fr) sameRank = true;
        }
        if (dup) {
          if (!sameFile) san += FILES[fc];
          else if (!sameRank) san += (8 - fr);
          else san += FILES[fc] + (8 - fr);
        }
        if (isCap) san += 'x';
        san += sqToAlg(m.to);
      }
      return san;
    }

    applyMove(moveObj) {
      if (!moveObj || this.isFinished()) return { ok: false, reason: 'Van dau da ket thuc' };
      const fromSq = typeof moveObj.from === 'number' ? moveObj.from : algToSq(moveObj.from);
      const toSq = typeof moveObj.to === 'number' ? moveObj.to : algToSq(moveObj.to);
      const promoT = typeof moveObj.promo === 'number'
        ? moveObj.promo
        : (PROMO_TYPES[String(moveObj.promo || moveObj.promotion || '').toLowerCase()] || 0);

      const legalAll = this.getLegalMoves(false);
      let chosen = null;
      for (let i = 0; i < legalAll.length; i++) {
        const m = legalAll[i];
        if (m.from === fromSq && m.to === toSq) {
          if (m.promo) {
            if (m.promo === (promoT || 5)) { chosen = m; break; }
          } else { chosen = m; break; }
        }
      }
      if (!chosen) return { ok: false, reason: 'Nuoc di khong hop le' };

      const moverColor = this.turn;
      let san = this._formatSan(chosen, legalAll);
      const rec = this._makeInternal(chosen);
      this.undoStack.push(rec);
      this._pushRep();

      const oppInCheck = this.isInCheck(this.turn);
      const oppLegal = this.getLegalMoves(false);
      if (oppLegal.length === 0) san += oppInCheck ? '#' : '';
      else if (oppInCheck) san += '+';

      if (rec.cap !== 0) {
        const ct = Math.abs(rec.cap);
        if (moverColor === 0) this.captured.byWhite.push(ct);
        else this.captured.byBlack.push(ct);
      }

      if (this.clocks) {
        if (typeof moveObj.clk === 'number' && moveObj.clk >= 0) {
          if (moverColor === 0) this.clocks.w = Math.floor(moveObj.clk);
          else this.clocks.b = Math.floor(moveObj.clk);
        } else {
          if (moverColor === 0) this.clocks.w += this.clocks.incMs;
          else this.clocks.b += this.clocks.incMs;
        }
      }

      const histItem = {
        from: sqToAlg(chosen.from),
        to: sqToAlg(chosen.to),
        promo: chosen.promo ? PROMO_CHARS[chosen.promo] : '',
        uci: uciOf(chosen.from, chosen.to, chosen.promo),
        san: san,
        color: moverColor,
        cap: rec.cap ? Math.abs(rec.cap) : 0,
        flags: chosen.flags,
        fenAfter: this.getFen()
      };
      this.history.push(histItem);
      this._refreshResult(oppLegal, oppInCheck);
      return { ok: true, san: san, check: oppInCheck };
    }

    undo() {
      if (this.undoStack.length === 0) return false;
      this._popRep();
      const rec = this.undoStack.pop();
      const last = this.history.pop();
      if (rec.cap !== 0 && last) {
        const arr = last.color === 0 ? this.captured.byWhite : this.captured.byBlack;
        if (arr.length > 0) arr.pop();
      }
      this._undoInternal(rec);
      this._refreshResult();
      return true;
    }

    _isInsufficientMaterial() {
      let wb = 0, bb = 0, wn = 0, bn = 0, wbCol = -1, bbCol = -1;
      for (let sq = 0; sq < 64; sq++) {
        const p = this.board[sq];
        if (p === 0) continue;
        const t = Math.abs(p);
        if (t === 1 || t === 4 || t === 5) return false;
        if (t === 2) { if (p > 0) wn++; else bn++; }
        if (t === 3) {
          const sc = ((sq >> 3) + (sq & 7)) & 1;
          if (p > 0) { wb++; wbCol = sc; } else { bb++; bbCol = sc; }
        }
      }
      const total = wb + bb + wn + bn;
      if (total <= 1) return true;
      if (wn === 0 && bn === 0 && wb === 1 && bb === 1 && wbCol === bbCol) return true;
      return false;
    }

    _refreshResult(cachedLegal, cachedCheck) {
      const legal = cachedLegal || this.getLegalMoves(false);
      const inChk = cachedCheck !== undefined ? cachedCheck : this.isInCheck(this.turn);
      if (legal.length === 0) {
        this.resultCache = inChk
          ? { winner: 1 - this.turn, draw: false, reason: 'checkmate' }
          : { winner: null, draw: true, reason: 'stalemate' };
        return;
      }
      if (this.half >= 100) {
        this.resultCache = { winner: null, draw: true, reason: 'fifty_move' };
        return;
      }
      if (this.repCounts[this._hashKey()] >= 3) {
        this.resultCache = { winner: null, draw: true, reason: 'repetition' };
        return;
      }
      if (this._isInsufficientMaterial()) {
        this.resultCache = { winner: null, draw: true, reason: 'insufficient' };
        return;
      }
      this.resultCache = null;
    }

    isFinished() { return this.resultCache !== null; }
    getResult() { return this.resultCache; }
    getHistory() { return this.history.slice(); }
    getLastMove() {
      if (this.history.length === 0) return null;
      const h = this.history[this.history.length - 1];
      return { from: algToSq(h.from), to: algToSq(h.to) };
    }

    getCaptured() {
      let wMat = 0, bMat = 0;
      for (let sq = 0; sq < 64; sq++) {
        const p = this.board[sq];
        if (p > 0) wMat += MAT_VAL[p];
        else if (p < 0) bMat += MAT_VAL[-p];
      }
      return {
        byWhite: this.captured.byWhite.slice().sort(function (a, b) { return MAT_VAL[b] - MAT_VAL[a]; }),
        byBlack: this.captured.byBlack.slice().sort(function (a, b) { return MAT_VAL[b] - MAT_VAL[a]; }),
        adv: wMat - bMat
      };
    }

    getPgn(meta) {
      const m = meta || {};
      const lines = [
        '[Event "' + (m.event || 'HinaLauncher Chess') + '"]',
        '[White "' + (m.white || 'White') + '"]',
        '[Black "' + (m.black || 'Black') + '"]'
      ];
      if (this.initialFen !== START_FEN) {
        lines.push('[SetUp "1"]');
        lines.push('[FEN "' + this.initialFen + '"]');
      }
      let resStr = '*';
      if (m.result) {
        if (m.result.draw) resStr = '1/2-1/2';
        else if (m.result.winner === 0) resStr = '1-0';
        else if (m.result.winner === 1) resStr = '0-1';
      }
      lines.push('[Result "' + resStr + '"]');
      lines.push('');

      let body = '';
      for (let i = 0; i < this.history.length; i++) {
        if (i % 2 === 0) body += (Math.floor(i / 2) + 1) + '. ';
        body += this.history[i].san + ' ';
      }
      body += resStr;
      lines.push(body.trim());
      return lines.join('\n');
    }

    // ────────── EVALUATION & AI (ITERATIVE DEEPENING NEGAMAX) ──────────
    _evaluateWhiteCp() {
      let mg = 0, eg = 0, phase = 0;
      for (let sq = 0; sq < 64; sq++) {
        const p = this.board[sq];
        if (p === 0) continue;
        const t = Math.abs(p);
        const w = p > 0;
        const tblSq = w ? sq : (sq ^ 56);
        const s = w ? 1 : -1;
        mg += s * (MG_VAL[t] + PST_MG[t][tblSq]);
        eg += s * (EG_VAL[t] + PST_EG[t][tblSq]);
        phase += PHASE_W[t];
      }
      if (phase > 24) phase = 24;
      return Math.round((mg * phase + eg * (24 - phase)) / 24);
    }

    getEval() {
      if (this.resultCache) {
        if (this.resultCache.draw) return { cp: 0, mate: 0, text: '0.0' };
        return this.resultCache.winner === 0
          ? { cp: MATE_SCORE, mate: 1, text: '1-0' }
          : { cp: -MATE_SCORE, mate: -1, text: '0-1' };
      }
      const cp = this._evaluateWhiteCp();
      const val = (cp / 100);
      return {
        cp: cp,
        mate: 0,
        text: (val > 0 ? '+' : '') + val.toFixed(1)
      };
    }

    _scoreMove(m, ttUci, killersPly) {
      if (ttUci && uciOf(m.from, m.to, m.promo) === ttUci) return 2000000;
      let score = 0;
      if (m.promo) score += 500000 + MG_VAL[m.promo];
      if (m.flags.indexOf('c') >= 0) {
        const victim = m.flags.indexOf('e') >= 0 ? 1 : Math.abs(this.board[m.to]);
        const attacker = Math.abs(this.board[m.from]);
        score += 100000 + victim * 16 - attacker;
      } else if (killersPly) {
        const u = uciOf(m.from, m.to, m.promo);
        if (u === killersPly[0]) score += 60000;
        else if (u === killersPly[1]) score += 50000;
      }
      if (m.flags === 'k' || m.flags === 'q') score += 800;
      return score;
    }

    _qsearch(alpha, beta, qply, ctx) {
      if ((++ctx.nodes & 1023) === 0 && Date.now() >= ctx.deadline) {
        ctx.aborted = true;
        return 0;
      }
      const standPat = (this.turn === 0 ? 1 : -1) * this._evaluateWhiteCp();
      if (standPat >= beta) return beta;
      if (standPat > alpha) alpha = standPat;
      if (qply <= 0) return alpha;

      const caps = this.getLegalMoves(true);
      caps.sort((a, b) => this._scoreMove(b, null, null) - this._scoreMove(a, null, null));
      for (let i = 0; i < caps.length; i++) {
        const rec = this._makeInternal(caps[i]);
        const score = -this._qsearch(-beta, -alpha, qply - 1, ctx);
        this._undoInternal(rec);
        if (ctx.aborted) return 0;
        if (score >= beta) return beta;
        if (score > alpha) alpha = score;
      }
      return alpha;
    }

    _negamax(depth, alpha, beta, ply, ctx) {
      if ((++ctx.nodes & 1023) === 0 && Date.now() >= ctx.deadline) {
        ctx.aborted = true;
        return 0;
      }
      if (ply > 0) {
        if (this.half >= 100) return 0;
        if (this.repCounts[this._hashKey()] >= 2) return 0;
      }
      const legal = this.getLegalMoves(false);
      if (legal.length === 0) {
        return this.isInCheck(this.turn) ? -(MATE_SCORE - ply) : 0;
      }
      if (depth <= 0) {
        return this._qsearch(alpha, beta, 5, ctx);
      }

      const kp = ctx.killers[ply] || null;
      const ttMove = ply === 0 ? ctx.bestRootUci : null;
      legal.sort((a, b) => this._scoreMove(b, ttMove, kp) - this._scoreMove(a, ttMove, kp));

      let bestScore = -MATE_SCORE * 2;
      for (let i = 0; i < legal.length; i++) {
        const m = legal[i];
        const rec = this._makeInternal(m);
        this._pushRep();
        const score = -this._negamax(depth - 1, -beta, -alpha, ply + 1, ctx);
        this._popRep();
        this._undoInternal(rec);
        if (ctx.aborted) return 0;

        if (score > bestScore) {
          bestScore = score;
          if (ply === 0) ctx.iterBest = m;
        }
        if (score > alpha) alpha = score;
        if (alpha >= beta) {
          if (m.flags.indexOf('c') < 0 && !m.promo) {
            const u = uciOf(m.from, m.to, m.promo);
            if (!ctx.killers[ply]) ctx.killers[ply] = [u, null];
            else if (ctx.killers[ply][0] !== u) {
              ctx.killers[ply][1] = ctx.killers[ply][0];
              ctx.killers[ply][0] = u;
            }
          }
          break;
        }
      }
      return bestScore;
    }

    _searchBestMove(level) {
      const legal = this.getLegalMoves(false);
      if (legal.length === 0) return null;
      if (legal.length === 1) return { move: legal[0], score: 0 };

      // Sách khai cuộc cho medium/hard/master
      if (level !== 'easy' && this.history.length < 10) {
        const parts = this.getFen().split(' ');
        const bookKey = parts[0] + ' ' + parts[1] + ' ' + parts[2];
        const bookList = OPENING_BOOK[bookKey];
        if (bookList && bookList.length > 0) {
          const pick = bookList[Math.floor(Math.random() * bookList.length)];
          const parsed = parseUci(pick);
          if (parsed) {
            const found = legal.find(m => m.from === parsed.from && m.to === parsed.to && (m.promo || 0) === (parsed.promo || 0));
            if (found) return { move: found, score: 15 };
          }
        }
      }

      if (level === 'easy') {
        // Depth 1 + chọn ngẫu nhiên trong top 4 nước để dễ chơi
        const scored = legal.map(m => {
          const rec = this._makeInternal(m);
          const sc = -(this.turn === 0 ? 1 : -1) * this._evaluateWhiteCp() + (Math.random() * 140 - 70);
          this._undoInternal(rec);
          return { m: m, sc: sc };
        }).sort((a, b) => b.sc - a.sc);
        const topN = Math.min(4, scored.length);
        const pick = scored[Math.floor(Math.random() * topN)];
        return { move: pick.m, score: Math.round(pick.sc) };
      }

      const cfg = level === 'master'
        ? { maxDepth: 4, ms: 900 }
        : (level === 'hard'
            ? { maxDepth: 3, ms: 420 }
            : { maxDepth: 2, ms: 160 });

      const ctx = {
        nodes: 0,
        deadline: Date.now() + cfg.ms,
        aborted: false,
        killers: [],
        bestRootUci: null,
        iterBest: null
      };

      let bestMove = legal[0];
      let bestScore = 0;

      for (let d = 1; d <= cfg.maxDepth; d++) {
        ctx.iterBest = null;
        const sc = this._negamax(d, -MATE_SCORE * 2, MATE_SCORE * 2, 0, ctx);
        if (ctx.aborted) break;
        if (ctx.iterBest) {
          bestMove = ctx.iterBest;
          bestScore = sc;
          ctx.bestRootUci = uciOf(bestMove.from, bestMove.to, bestMove.promo);
        }
        if (Math.abs(sc) > MATE_SCORE - 100) break;
      }
      return { move: bestMove, score: bestScore };
    }

    computeAiMove(level) {
      const res = this._searchBestMove(level || 'medium');
      if (!res || !res.move) return null;
      return {
        from: sqToAlg(res.move.from),
        to: sqToAlg(res.move.to),
        promo: res.move.promo ? PROMO_CHARS[res.move.promo] : ''
      };
    }

    getHint(level) {
      const res = this._searchBestMove(level || 'hard');
      if (!res || !res.move) return null;
      const legalAll = this.getLegalMoves(false);
      return {
        from: res.move.from,
        to: res.move.to,
        promo: res.move.promo ? PROMO_CHARS[res.move.promo] : '',
        san: this._formatSan(res.move, legalAll),
        score: res.score
      };
    }
  }

  global.HinaChessMeta = {
    START_FEN: START_FEN,
    PRESETS: PRESETS,
    sqToAlg: sqToAlg,
    algToSq: algToSq,
    validateFen: function (fen) {
      const tmp = new ChessEngine();
      return tmp._loadFenRaw(fen);
    }
  };

  if (global.HinaBoardCore && global.HinaBoardCore.registerGame) {
    global.HinaBoardCore.registerGame({
      id: 'chess',
      name: 'Cờ Vua',
      subtitle: 'Chuẩn FIDE • AI 4 cấp',
      createEngine: function () { return new ChessEngine(); }
    });
  }
})(window);
