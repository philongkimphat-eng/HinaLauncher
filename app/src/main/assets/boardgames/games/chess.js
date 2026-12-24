(function (global) {
  'use strict';

  const lib = global.ChessJS;
  if (!lib || !lib.Chess || !lib.validateFen) {
    console.error('[HinaChess] Chưa nạp vendor/chess_lib.js (window.ChessJS).');
    return;
  }

  const Chess = lib.Chess;
  const libValidateFen = lib.validateFen;
  const START_FEN = lib.DEFAULT_POSITION || 'rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1';

  const FILES = 'abcdefgh';
  const TYPE_MAP = { p: 1, n: 2, b: 3, r: 4, q: 5, k: 6 };
  const PROMO_CHARS = { 2: 'n', 3: 'b', 4: 'r', 5: 'q' };
  const PROMO_TYPES = { n: 2, b: 3, r: 4, q: 5 };
  const CHAR_TO_PIECE = {
    P: 1, N: 2, B: 3, R: 4, Q: 5, K: 6,
    p: -1, n: -2, b: -3, r: -4, q: -5, k: -6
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
      desc: 'Trắng đi — chiếu bí 1 nước (Rxd8#)',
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
  function pieceColor(p) { return p > 0 ? 0 : (p < 0 ? 1 : -1); }
  function uciOf(from, to, promo) {
    return sqToAlg(from) + sqToAlg(to) + (promo ? (PROMO_CHARS[promo] || '') : '');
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

  // ────────── PeSTO EVALUATION & OPENING BOOK (CHO AI) ──────────
  const MG_VAL = [0, 82, 337, 365, 477, 1025, 0];
  const EG_VAL = [0, 94, 281, 297, 512, 936, 0];
  const PHASE_W = [0, 0, 1, 1, 2, 4, 0];
  const MATE_SCORE = 30000;

  const PST_MG = [
    null,
    [0,0,0,0,0,0,0,0,98,134,61,95,68,126,34,-11,-6,7,26,31,65,56,25,-20,-14,13,6,21,23,12,17,-23,-27,-2,-5,12,17,6,10,-25,-26,-4,-4,-10,3,3,33,-12,-35,-1,-20,-23,-15,24,38,-22,0,0,0,0,0,0,0,0],
    [-167,-89,-34,-49,61,-97,-15,-107,-73,-41,72,36,23,62,7,-17,-47,60,37,65,84,129,73,44,-9,17,19,53,37,69,18,22,-13,4,16,13,28,19,21,-8,-23,-9,12,10,19,17,25,-16,-29,-53,-12,-3,-1,18,-14,-19,-105,-21,-58,-33,-17,-28,-19,-23],
    [-29,4,-82,-37,-25,-42,7,-8,-26,16,-18,-13,30,59,18,-47,-16,37,43,40,35,50,37,-2,-4,5,19,50,37,37,7,-2,-6,13,13,26,34,12,10,4,0,15,15,15,14,27,18,10,4,15,16,0,7,21,33,1,-33,-3,-14,-21,-13,-12,-39,-21],
    [32,42,32,51,63,9,31,43,27,32,58,62,80,67,26,44,-5,19,26,36,17,45,61,16,-24,-11,7,26,24,35,-8,-20,-36,-26,-12,-1,9,-7,6,-23,-45,-25,-16,-17,3,0,-5,-33,-44,-16,-20,-9,-1,11,-6,-71,-19,-13,1,17,16,7,-37,-26],
    [-28,0,29,12,59,44,43,45,-24,-39,-5,1,-16,57,28,54,-13,-17,7,8,29,56,47,57,-27,-27,-16,-16,-1,17,-2,1,-9,-26,-9,-10,-2,-4,3,-3,-14,2,-11,-2,-5,2,14,5,-35,-8,11,2,8,15,-3,1,-1,-18,-9,10,-15,-25,-31,-50],
    [-65,23,16,-15,-56,-34,2,13,29,-1,-20,-7,-8,-4,-38,-29,-9,24,2,-16,-20,6,22,-22,-17,-20,-12,-27,-30,-25,-14,-36,-49,-1,-27,-39,-46,-44,-33,-51,-14,-14,-22,-46,-44,-30,-15,-27,1,7,-8,-64,-43,-16,9,8,-15,36,12,-54,8,-28,24,14]
  ];

  const PST_EG = [
    null,
    [0,0,0,0,0,0,0,0,178,173,158,134,147,132,165,187,94,100,85,67,56,53,82,84,32,24,13,5,-2,4,17,17,13,9,-3,-7,-7,-8,3,-1,4,7,-6,1,0,-5,-1,-8,13,8,8,10,13,0,2,-7,0,0,0,0,0,0,0,0],
    [-58,-38,-13,-28,-31,-27,-63,-99,-25,-8,-25,-2,-9,-25,-24,-52,-24,-20,10,9,-1,-9,-19,-41,-17,3,22,22,22,11,8,-18,-18,-6,16,25,16,17,4,-18,-23,-3,-1,15,10,-3,-20,-22,-42,-20,-10,-5,-2,-20,-23,-44,-29,-51,-23,-15,-22,-18,-50,-64],
    [-14,-21,-11,-8,-7,-9,-17,-24,-8,-4,7,-12,-3,-13,-4,-14,2,-8,0,-1,-2,6,0,4,-3,9,12,9,14,10,3,2,-6,3,13,19,7,10,-3,-9,-12,-3,8,10,13,3,-7,-15,-14,-18,-7,-1,4,-9,-15,-27,-23,-9,-23,-5,-9,-16,-5,-17],
    [13,10,18,15,12,12,8,5,11,13,13,11,-3,3,8,3,7,7,7,5,4,-3,-5,-3,4,3,13,1,2,1,-1,2,3,5,8,4,-5,-6,-8,-11,-4,0,-5,-1,-7,-12,-8,-16,-6,-6,0,2,-9,-9,-11,-3,-9,2,3,-1,-5,-13,4,-20],
    [-9,22,22,27,27,19,10,20,-17,20,32,41,58,25,30,0,-20,6,9,49,47,35,19,9,3,22,24,45,57,40,57,36,-18,28,19,47,31,34,39,23,-16,-27,15,6,9,17,10,5,-22,-23,-30,-16,-16,-23,-36,-32,-33,-28,-22,-43,-5,-32,-20,-41],
    [-74,-35,-18,-18,-11,15,4,-17,-12,17,14,17,17,38,23,11,10,17,23,15,20,45,44,13,-8,22,24,27,26,33,26,3,-18,-4,21,24,27,23,9,-11,-19,-3,11,21,23,16,7,-9,-27,-11,4,13,14,4,-5,-17,-53,-34,-21,-11,-28,-14,-24,-43]
  ];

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

  const KNIGHT_DIRS = [[-2,-1],[-2,1],[-1,-2],[-1,2],[1,-2],[1,2],[2,-1],[2,1]];
  const BISHOP_DIRS = [[-1,-1],[-1,1],[1,-1],[1,1]];
  const ROOK_DIRS   = [[-1,0],[1,0],[0,-1],[0,1]];
  const QUEEN_DIRS  = [[-1,-1],[-1,1],[1,-1],[1,1],[-1,0],[1,0],[0,-1],[0,1]];

  // ────────── FAST SEARCH BOARD (CHỈ PHỤC VỤ AI & EVAL BAR) ──────────
  class FastSearchBoard {
    constructor(fen, historyFens) {
      this.board = new Int8Array(64);
      this.turn = 0;
      this.castling = 0;
      this.ep = -1;
      this.half = 0;
      this.kingSq = [60, 4];
      this.repMap = Object.create(null);

      this.loadFen(fen);
      if (Array.isArray(historyFens)) {
        for (let i = 0; i < historyFens.length; i++) {
          const p = historyFens[i].split(' ');
          const k = p[0] + ' ' + p[1] + ' ' + (p[2] || '-');
          this.repMap[k] = (this.repMap[k] || 0) + 1;
        }
      }
      const curKey = this.posKey();
      if (!this.repMap[curKey]) this.repMap[curKey] = 1;
    }

    loadFen(fen) {
      const parts = String(fen).trim().split(/\s+/);
      const rows = parts[0].split('/');
      this.board.fill(0);
      for (let r = 0; r < 8; r++) {
        let c = 0;
        for (let i = 0; i < rows[r].length; i++) {
          const ch = rows[r][i];
          if (ch >= '1' && ch <= '8') c += parseInt(ch, 10);
          else {
            const p = CHAR_TO_PIECE[ch];
            const sq = (r << 3) | c;
            this.board[sq] = p;
            if (p === 6) this.kingSq[0] = sq;
            else if (p === -6) this.kingSq[1] = sq;
            c++;
          }
        }
      }
      this.turn = parts[1] === 'b' ? 1 : 0;
      const cs = parts[2] || '-';
      let m = 0;
      if (cs.indexOf('K') >= 0) m |= 1;
      if (cs.indexOf('Q') >= 0) m |= 2;
      if (cs.indexOf('k') >= 0) m |= 4;
      if (cs.indexOf('q') >= 0) m |= 8;
      this.castling = m;
      this.ep = (parts[3] && parts[3] !== '-') ? algToSq(parts[3]) : -1;
      this.half = Math.max(0, parseInt(parts[4] || '0', 10) || 0);
    }

    posKey() {
      let s = '';
      for (let r = 0; r < 8; r++) {
        let empty = 0;
        for (let c = 0; c < 8; c++) {
          const p = this.board[(r << 3) | c];
          if (p === 0) empty++;
          else {
            if (empty) { s += empty; empty = 0; }
            s += 'kqrbnp.PNBRQK'[p + 6];
          }
        }
        if (empty) s += empty;
        if (r < 7) s += '/';
      }
      let cs = '';
      if (this.castling & 1) cs += 'K';
      if (this.castling & 2) cs += 'Q';
      if (this.castling & 4) cs += 'k';
      if (this.castling & 8) cs += 'q';
      return s + ' ' + (this.turn === 0 ? 'w' : 'b') + ' ' + (cs || '-');
    }

    isSquareAttacked(sq, byColor) {
      const r = sq >> 3, c = sq & 7;
      const s = byColor === 0 ? 1 : -1;
      const pr = r + (byColor === 0 ? 1 : -1);
      if (pr >= 0 && pr < 8) {
        if (c > 0 && this.board[(pr << 3) | (c - 1)] === s) return true;
        if (c < 7 && this.board[(pr << 3) | (c + 1)] === s) return true;
      }
      const kn = 2 * s;
      for (let i = 0; i < 8; i++) {
        const nr = r + KNIGHT_DIRS[i][0], nc = c + KNIGHT_DIRS[i][1];
        if (nr >= 0 && nr < 8 && nc >= 0 && nc < 8 && this.board[(nr << 3) | nc] === kn) return true;
      }
      const kg = 6 * s;
      for (let i = 0; i < 8; i++) {
        const nr = r + QUEEN_DIRS[i][0], nc = c + QUEEN_DIRS[i][1];
        if (nr >= 0 && nr < 8 && nc >= 0 && nc < 8 && this.board[(nr << 3) | nc] === kg) return true;
      }
      const bi = 3 * s, qu = 5 * s;
      for (let i = 0; i < 4; i++) {
        let nr = r + BISHOP_DIRS[i][0], nc = c + BISHOP_DIRS[i][1];
        while (nr >= 0 && nr < 8 && nc >= 0 && nc < 8) {
          const p = this.board[(nr << 3) | nc];
          if (p !== 0) { if (p === bi || p === qu) return true; break; }
          nr += BISHOP_DIRS[i][0]; nc += BISHOP_DIRS[i][1];
        }
      }
      const rk = 4 * s;
      for (let i = 0; i < 4; i++) {
        let nr = r + ROOK_DIRS[i][0], nc = c + ROOK_DIRS[i][1];
        while (nr >= 0 && nr < 8 && nc >= 0 && nc < 8) {
          const p = this.board[(nr << 3) | nc];
          if (p !== 0) { if (p === rk || p === qu) return true; break; }
          nr += ROOK_DIRS[i][0]; nc += ROOK_DIRS[i][1];
        }
      }
      return false;
    }

    isInCheck(color) {
      return this.isSquareAttacked(this.kingSq[color], 1 - color);
    }

    genPseudo(capturesOnly) {
      const moves = [];
      const side = this.turn;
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
            for (let d = -1; d <= 1; d += 2) {
              const nc = c + d;
              if (nc < 0 || nc >= 8) continue;
              const to = (r1 << 3) | nc;
              const target = this.board[to];
              if (target !== 0 && pieceColor(target) !== side) {
                if (r1 === promoRank) {
                  moves.push({ from: sq, to: to, promo: 5, flags: 'cp' });
                  if (!capturesOnly) {
                    moves.push({ from: sq, to: to, promo: 4, flags: 'cp' });
                    moves.push({ from: sq, to: to, promo: 3, flags: 'cp' });
                    moves.push({ from: sq, to: to, promo: 2, flags: 'cp' });
                  }
                } else {
                  moves.push({ from: sq, to: to, promo: 0, flags: 'c' });
                }
              } else if (to === this.ep) {
                moves.push({ from: sq, to: to, promo: 0, flags: 'ce' });
              }
            }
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
                  if (this.board[to2] === 0) moves.push({ from: sq, to: to2, promo: 0, flags: 'b' });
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
            if (t === 0) { if (!capturesOnly) moves.push({ from: sq, to: to, promo: 0, flags: '' }); }
            else if (pieceColor(t) !== side) moves.push({ from: sq, to: to, promo: 0, flags: 'c' });
          }
        } else if (type === 3 || type === 4 || type === 5) {
          const dirs = type === 3 ? BISHOP_DIRS : (type === 4 ? ROOK_DIRS : QUEEN_DIRS);
          for (let i = 0; i < dirs.length; i++) {
            let nr = r + dirs[i][0], nc = c + dirs[i][1];
            while (nr >= 0 && nr < 8 && nc >= 0 && nc < 8) {
              const to = (nr << 3) | nc;
              const t = this.board[to];
              if (t === 0) { if (!capturesOnly) moves.push({ from: sq, to: to, promo: 0, flags: '' }); }
              else {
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
            if (t === 0) { if (!capturesOnly) moves.push({ from: sq, to: to, promo: 0, flags: '' }); }
            else if (pieceColor(t) !== side) moves.push({ from: sq, to: to, promo: 0, flags: 'c' });
          }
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

    make(m) {
      const from = m.from, to = m.to;
      const piece = this.board[from];
      const side = this.turn;
      const sign = side === 0 ? 1 : -1;
      const isEp = m.flags.indexOf('e') >= 0;
      const capSq = isEp ? (side === 0 ? to + 8 : to - 8) : to;
      const cap = this.board[capSq];

      const rec = {
        from: from, to: to, piece: piece, cap: cap, capSq: capSq,
        castling: this.castling, ep: this.ep, half: this.half,
        wk: this.kingSq[0], bk: this.kingSq[1], flags: m.flags
      };

      this.board[from] = 0;
      if (cap !== 0) this.board[capSq] = 0;
      this.board[to] = m.promo ? (m.promo * sign) : piece;

      if (Math.abs(piece) === 6) {
        this.kingSq[side] = to;
        if (side === 0) this.castling &= ~3; else this.castling &= ~12;
        if (m.flags === 'k' || m.flags === 'q') {
          let rFrom, rTo;
          if (side === 0 && m.flags === 'k') { rFrom = 63; rTo = 61; }
          else if (side === 0 && m.flags === 'q') { rFrom = 56; rTo = 59; }
          else if (side === 1 && m.flags === 'k') { rFrom = 7; rTo = 5; }
          else { rFrom = 0; rTo = 3; }
          this.board[rTo] = this.board[rFrom];
          this.board[rFrom] = 0;
        }
      }
      if (from === 63 || to === 63) this.castling &= ~1;
      if (from === 56 || to === 56) this.castling &= ~2;
      if (from === 7  || to === 7)  this.castling &= ~4;
      if (from === 0  || to === 0)  this.castling &= ~8;

      this.ep = m.flags === 'b' ? ((from + to) >> 1) : -1;
      this.half = (Math.abs(piece) === 1 || cap !== 0) ? 0 : this.half + 1;
      this.turn = 1 - side;
      return rec;
    }

    undo(rec) {
      this.turn = 1 - this.turn;
      this.castling = rec.castling;
      this.ep = rec.ep;
      this.half = rec.half;
      this.kingSq[0] = rec.wk;
      this.kingSq[1] = rec.bk;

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
      const pseudo = this.genPseudo(Boolean(capturesOnly));
      const mover = this.turn;
      const legal = [];
      for (let i = 0; i < pseudo.length; i++) {
        const m = pseudo[i];
        const rec = this.make(m);
        if (!this.isSquareAttacked(this.kingSq[mover], 1 - mover)) legal.push(m);
        this.undo(rec);
      }
      return legal;
    }

    evalWhiteCp() {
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

    scoreMove(m, ttUci, killersPly) {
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

    qsearch(alpha, beta, qply, ply, ctx) {
      if ((++ctx.nodes & 1023) === 0 && Date.now() >= ctx.deadline) {
        ctx.aborted = true;
        return 0;
      }
      const inChk = this.isInCheck(this.turn);
      if (!inChk) {
        const standPat = (this.turn === 0 ? 1 : -1) * this.evalWhiteCp();
        if (standPat >= beta) return beta;
        if (standPat > alpha) alpha = standPat;
        if (qply <= 0) return alpha;
      } else if (qply <= -3) {
        return (this.turn === 0 ? 1 : -1) * this.evalWhiteCp();
      }

      // Khi đang bị chiếu bắt buộc phải xét mọi nước thoát chiếu (không bỏ qua như trước)
      const list = inChk ? this.getLegalMoves(false) : this.getLegalMoves(true);
      if (inChk && list.length === 0) return -(MATE_SCORE - ply);

      list.sort((a, b) => this.scoreMove(b, null, null) - this.scoreMove(a, null, null));
      for (let i = 0; i < list.length; i++) {
        const rec = this.make(list[i]);
        const sc = -this.qsearch(-beta, -alpha, qply - 1, ply + 1, ctx);
        this.undo(rec);
        if (ctx.aborted) return 0;
        if (sc >= beta) return beta;
        if (sc > alpha) alpha = sc;
      }
      return alpha;
    }

    negamax(depth, alpha, beta, ply, ctx) {
      if ((++ctx.nodes & 1023) === 0 && Date.now() >= ctx.deadline) {
        ctx.aborted = true;
        return 0;
      }
      if (ply > 0) {
        if (this.half >= 100) return 0;
        if (this.repMap[this.posKey()] >= 2) return 0;
      }
      const legal = this.getLegalMoves(false);
      if (legal.length === 0) {
        return this.isInCheck(this.turn) ? -(MATE_SCORE - ply) : 0;
      }
      if (depth <= 0) {
        return this.qsearch(alpha, beta, 4, ply, ctx);
      }

      const kp = ctx.killers[ply] || null;
      const ttMove = ply === 0 ? ctx.bestRootUci : null;
      legal.sort((a, b) => this.scoreMove(b, ttMove, kp) - this.scoreMove(a, ttMove, kp));

      let bestScore = -MATE_SCORE * 2;
      for (let i = 0; i < legal.length; i++) {
        const m = legal[i];
        const rec = this.make(m);
        const k = this.posKey();
        this.repMap[k] = (this.repMap[k] || 0) + 1;
        const sc = -this.negamax(depth - 1, -beta, -alpha, ply + 1, ctx);
        if (this.repMap[k] > 1) this.repMap[k]--; else delete this.repMap[k];
        this.undo(rec);
        if (ctx.aborted) return 0;

        if (sc > bestScore) {
          bestScore = sc;
          if (ply === 0) ctx.iterBest = m;
        }
        if (sc > alpha) alpha = sc;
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

    search(level) {
      const legal = this.getLegalMoves(false);
      if (legal.length === 0) return null;
      if (legal.length === 1) return { move: legal[0], score: 0 };

      if (level === 'easy') {
        const scored = legal.map(m => {
          const rec = this.make(m);
          const sc = -(this.turn === 0 ? 1 : -1) * this.evalWhiteCp() + (Math.random() * 140 - 70);
          this.undo(rec);
          return { m: m, sc: sc };
        }).sort((a, b) => b.sc - a.sc);
        const pick = scored[Math.floor(Math.random() * Math.min(4, scored.length))];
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
        const sc = this.negamax(d, -MATE_SCORE * 2, MATE_SCORE * 2, 0, ctx);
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
  }

  // ────────── CHESS ENGINE (LUẬT 100% TỪ CHESS.JS 1.4.0) ──────────
  class ChessEngine {
    constructor() {
      this.chess = new Chess();
      this.initialFen = START_FEN;
      this.clocks = null;
      this.reset({});
    }

    reset(opts) {
      const o = opts || {};
      const reqFen = (o.fen && String(o.fen).trim()) || START_FEN;
      const check = libValidateFen(reqFen);
      const validFen = check.ok ? reqFen : START_FEN;
      this.chess = new Chess(validFen);
      this.initialFen = this.chess.fen();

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

    getFen() { return this.chess.fen(); }
    getTurn() { return this.chess.turn() === 'b' ? 1 : 0; }

    getBoard() {
      const mat = this.chess.board();
      const out = new Array(64).fill(0);
      for (let r = 0; r < 8; r++) {
        for (let c = 0; c < 8; c++) {
          const cell = mat[r][c];
          if (!cell) continue;
          const t = TYPE_MAP[cell.type];
          out[(r << 3) | c] = cell.color === 'w' ? t : -t;
        }
      }
      return out;
    }

    getKingSq(color) {
      const targetColor = color === 0 ? 'w' : 'b';
      const mat = this.chess.board();
      for (let r = 0; r < 8; r++) {
        for (let c = 0; c < 8; c++) {
          const cell = mat[r][c];
          if (cell && cell.type === 'k' && cell.color === targetColor) {
            return (r << 3) | c;
          }
        }
      }
      return -1;
    }

    isInCheck(color) {
      if (color !== this.getTurn()) return false;
      return typeof this.chess.isCheck === 'function'
        ? this.chess.isCheck()
        : this.chess.inCheck();
    }

    getLegalMovesFrom(sq) {
      const alg = sqToAlg(sq);
      if (alg === '-') return [];
      const list = this.chess.moves({ square: alg, verbose: true });
      return list.map(function (m) {
        return {
          from: algToSq(m.from),
          to: algToSq(m.to),
          promo: m.promotion ? (PROMO_TYPES[m.promotion] || 0) : 0,
          flags: m.flags || ''
        };
      });
    }

    getState() {
      const hist = this.chess.history({ verbose: true });
      const compact = hist.map(function (m) {
        return [m.from + m.to + (m.promotion || ''), m.san];
      });
      return {
        initialFen: this.initialFen,
        fen: this.chess.fen(),
        hist: compact,
        clocks: this.getClocks()
      };
    }

    loadState(state) {
      if (!state) return;
      const initFen = (state.initialFen && libValidateFen(state.initialFen).ok)
        ? state.initialFen
        : START_FEN;

      const rebuilt = new Chess(initFen);
      let ok = true;
      if (Array.isArray(state.hist)) {
        for (let i = 0; i < state.hist.length; i++) {
          const entry = state.hist[i];
          const uci = Array.isArray(entry) ? entry[0] : (entry && entry.uci);
          const parsed = parseUci(uci);
          if (!parsed) { ok = false; break; }
          try {
            const arg = { from: sqToAlg(parsed.from), to: sqToAlg(parsed.to) };
            if (parsed.promo) arg.promotion = PROMO_CHARS[parsed.promo];
            rebuilt.move(arg);
          } catch (_) {
            ok = false;
            break;
          }
        }
      }

      if (ok && (!state.fen || rebuilt.fen() === state.fen)) {
        this.chess = rebuilt;
        this.initialFen = initFen;
      } else if (state.fen && libValidateFen(state.fen).ok) {
        this.chess = new Chess(state.fen);
        this.initialFen = initFen;
      } else {
        this.chess = new Chess(START_FEN);
        this.initialFen = START_FEN;
      }

      this.clocks = state.clocks ? {
        baseMs: state.clocks.baseMs,
        incMs: state.clocks.incMs || 0,
        w: state.clocks.w,
        b: state.clocks.b
      } : null;
    }

    applyMove(moveObj) {
      if (!moveObj || this.isFinished()) return { ok: false, reason: 'Ván đấu đã kết thúc' };
      const fromAlg = typeof moveObj.from === 'number' ? sqToAlg(moveObj.from) : String(moveObj.from || '').trim().toLowerCase();
      const toAlg = typeof moveObj.to === 'number' ? sqToAlg(moveObj.to) : String(moveObj.to || '').trim().toLowerCase();

      let promoCh = '';
      if (typeof moveObj.promo === 'number' && moveObj.promo > 0) promoCh = PROMO_CHARS[moveObj.promo] || '';
      else if (moveObj.promo || moveObj.promotion) promoCh = String(moveObj.promo || moveObj.promotion).trim().toLowerCase();

      const legalFrom = this.chess.moves({ square: fromAlg, verbose: true });
      const needsPromo = legalFrom.some(function (m) { return m.to === toAlg && Boolean(m.promotion); });

      const arg = { from: fromAlg, to: toAlg };
      if (needsPromo) arg.promotion = promoCh || 'q';
      else if (promoCh) arg.promotion = promoCh;

      const moverColor = this.getTurn();
      let mv;
      try {
        mv = this.chess.move(arg);
      } catch (e) {
        return { ok: false, reason: 'Nước đi không hợp lệ' };
      }
      if (!mv) return { ok: false, reason: 'Nước đi không hợp lệ' };

      if (this.clocks) {
        if (typeof moveObj.clk === 'number' && moveObj.clk >= 0) {
          if (moverColor === 0) this.clocks.w = Math.floor(moveObj.clk);
          else this.clocks.b = Math.floor(moveObj.clk);
        } else {
          if (moverColor === 0) this.clocks.w += this.clocks.incMs;
          else this.clocks.b += this.clocks.incMs;
        }
      }

      const flags = mv.flags || '';
      const isEp = flags.indexOf('e') >= 0;
      const isCastleK = flags.indexOf('k') >= 0;
      const isCastleQ = flags.indexOf('q') >= 0;
      const fromSq = algToSq(mv.from);
      const toSq = algToSq(mv.to);
      const rawType = TYPE_MAP[mv.piece] || 0;
      let capSq = -1;
      if (mv.captured) {
        capSq = isEp ? (moverColor === 0 ? toSq + 8 : toSq - 8) : toSq;
      }
      let rookFrom = -1, rookTo = -1;
      if (isCastleK) {
        rookFrom = moverColor === 0 ? 63 : 7;
        rookTo = moverColor === 0 ? 61 : 5;
      } else if (isCastleQ) {
        rookFrom = moverColor === 0 ? 56 : 0;
        rookTo = moverColor === 0 ? 59 : 3;
      }

      return {
        ok: true,
        san: mv.san,
        from: fromSq,
        to: toSq,
        fromAlg: mv.from,
        toAlg: mv.to,
        color: moverColor,
        piece: moverColor === 0 ? rawType : -rawType,
        cap: mv.captured ? (TYPE_MAP[mv.captured] || 0) : 0,
        capSq: capSq,
        promo: mv.promotion ? (PROMO_TYPES[mv.promotion] || 0) : 0,
        flags: flags,
        ep: isEp,
        castle: isCastleK ? 'k' : (isCastleQ ? 'q' : ''),
        rookFrom: rookFrom,
        rookTo: rookTo,
        check: this.isInCheck(this.getTurn()),
        checkmate: this.chess.isCheckmate()
      };
    }

    undo() {
      return this.chess.undo() !== null;
    }

    getResult() {
      const c = this.chess;
      if (c.isCheckmate()) {
        return { winner: 1 - this.getTurn(), draw: false, reason: 'checkmate' };
      }
      if (c.isStalemate()) {
        return { winner: null, draw: true, reason: 'stalemate' };
      }
      if (c.isThreefoldRepetition()) {
        return { winner: null, draw: true, reason: 'repetition' };
      }
      if (c.isInsufficientMaterial()) {
        return { winner: null, draw: true, reason: 'insufficient' };
      }
      const isFifty = typeof c.isDrawByFiftyMoves === 'function'
        ? c.isDrawByFiftyMoves()
        : (parseInt(c.fen().split(' ')[4], 10) || 0) >= 100;
      if (isFifty) {
        return { winner: null, draw: true, reason: 'fifty_move' };
      }
      if (c.isDraw()) {
        return { winner: null, draw: true, reason: 'draw' };
      }
      return null;
    }

    isFinished() {
      return this.getResult() !== null;
    }

    // Kiểm tra bên còn giờ có thể chiếu bí được hay không (Điều 6.9 FIDE)
    canSeatCheckmate(seat) {
      const me = seat === 0 ? 'w' : 'b';
      const opp = seat === 0 ? 'b' : 'w';
      const mat = this.chess.board();

      let myMajorOrPawn = 0;
      let myN = 0;
      const myBCols = new Set();
      let oppOtherCount = 0;
      let oppHasNonBishop = false;
      const oppBCols = new Set();

      for (let r = 0; r < 8; r++) {
        for (let c = 0; c < 8; c++) {
          const cell = mat[r][c];
          if (!cell || cell.type === 'k') continue;
          const sqColor = (r + c) & 1;
          if (cell.color === me) {
            if (cell.type === 'p' || cell.type === 'r' || cell.type === 'q') myMajorOrPawn++;
            else if (cell.type === 'n') myN++;
            else if (cell.type === 'b') myBCols.add(sqColor);
          } else if (cell.color === opp) {
            oppOtherCount++;
            if (cell.type === 'b') oppBCols.add(sqColor);
            else oppHasNonBishop = true;
          }
        }
      }

      if (myMajorOrPawn > 0) return true;
      if (myN >= 2) return true;
      if (myN >= 1 && myBCols.size >= 1) return true;
      if (myBCols.size === 2) return true;
      if (myN === 1) return oppOtherCount > 0;
      if (myBCols.size === 1) {
        const onlyCol = myBCols.values().next().value;
        return oppHasNonBishop || oppBCols.has(1 - onlyCol);
      }
      return false; // Chỉ còn Vua trần
    }

    getHistory() {
      const verbose = this.chess.history({ verbose: true });
      return verbose.map(function (m) {
        return {
          from: m.from,
          to: m.to,
          promo: m.promotion || '',
          uci: m.from + m.to + (m.promotion || ''),
          san: m.san,
          color: m.color === 'b' ? 1 : 0,
          cap: m.captured ? (TYPE_MAP[m.captured] || 0) : 0,
          flags: m.flags || '',
          fenAfter: m.after
        };
      });
    }

    getLastMove() {
      const h = this.chess.history({ verbose: true });
      if (h.length === 0) return null;
      const last = h[h.length - 1];
      return { from: algToSq(last.from), to: algToSq(last.to) };
    }

    getCaptured() {
      const byWhite = [];
      const byBlack = [];
      const h = this.chess.history({ verbose: true });
      for (let i = 0; i < h.length; i++) {
        const m = h[i];
        if (!m.captured) continue;
        const ct = TYPE_MAP[m.captured] || 0;
        if (ct > 0) {
          if (m.color === 'w') byWhite.push(ct);
          else byBlack.push(ct);
        }
      }
      let wMat = 0, bMat = 0;
      const b = this.getBoard();
      for (let sq = 0; sq < 64; sq++) {
        const p = b[sq];
        if (p > 0) wMat += MAT_VAL[p];
        else if (p < 0) bMat += MAT_VAL[-p];
      }
      return {
        byWhite: byWhite.sort(function (a, b2) { return MAT_VAL[b2] - MAT_VAL[a]; }),
        byBlack: byBlack.sort(function (a, b2) { return MAT_VAL[b2] - MAT_VAL[a]; }),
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

      const hist = this.chess.history();
      let body = '';
      for (let i = 0; i < hist.length; i++) {
        if (i % 2 === 0) body += (Math.floor(i / 2) + 1) + '. ';
        body += hist[i] + ' ';
      }
      body += resStr;
      lines.push(body.trim());
      return lines.join('\n');
    }

    // ────────── AI / GỢI Ý / EVAL BAR (ĐỐI CHIẾU LẠI VỚI CHESS.JS) ──────────
    _buildHistoryFens() {
      const h = this.chess.history({ verbose: true });
      const out = [];
      for (let i = 0; i < h.length; i++) {
        if (h[i].before) out.push(h[i].before);
      }
      return out;
    }

    _pickValidatedMove(level) {
      const legal = this.chess.moves({ verbose: true });
      if (legal.length === 0) return null;
      if (legal.length === 1) return { mv: legal[0], score: 0 };

      // Opening book
      if (level !== 'easy' && this.chess.history().length < 10) {
        const parts = this.chess.fen().split(' ');
        const bookKey = parts[0] + ' ' + parts[1] + ' ' + parts[2];
        const bookList = OPENING_BOOK[bookKey];
        if (bookList && bookList.length > 0) {
          const pick = bookList[Math.floor(Math.random() * bookList.length)];
          const parsed = parseUci(pick);
          if (parsed) {
            const fAlg = sqToAlg(parsed.from), tAlg = sqToAlg(parsed.to);
            const pCh = parsed.promo ? PROMO_CHARS[parsed.promo] : '';
            const hit = legal.find(m => m.from === fAlg && m.to === tAlg && (m.promotion || '') === pCh);
            if (hit) return { mv: hit, score: 15 };
          }
        }
      }

      const searcher = new FastSearchBoard(this.chess.fen(), this._buildHistoryFens());
      const res = searcher.search(level || 'medium');
      if (res && res.move) {
        const fAlg = sqToAlg(res.move.from);
        const tAlg = sqToAlg(res.move.to);
        const pCh = res.move.promo ? PROMO_CHARS[res.move.promo] : '';
        const matched = legal.find(m => m.from === fAlg && m.to === tAlg && (m.promotion || '') === pCh);
        if (matched) return { mv: matched, score: res.score };
      }

      // Chốt an toàn cuối cùng: luôn chọn 1 nước chắc chắn hợp lệ từ chess.js
      return { mv: legal[0], score: 0 };
    }

    getEval() {
      const r = this.getResult();
      if (r) {
        if (r.draw) return { cp: 0, mate: 0, text: '0.0' };
        return r.winner === 0
          ? { cp: MATE_SCORE, mate: 1, text: '1-0' }
          : { cp: -MATE_SCORE, mate: -1, text: '0-1' };
      }
      const fb = new FastSearchBoard(this.chess.fen(), null);
      const cp = fb.evalWhiteCp();
      const val = cp / 100;
      return { cp: cp, mate: 0, text: (val > 0 ? '+' : '') + val.toFixed(1) };
    }

    computeAiMove(level) {
      const pick = this._pickValidatedMove(level || 'medium');
      if (!pick) return null;
      return {
        from: pick.mv.from,
        to: pick.mv.to,
        promo: pick.mv.promotion || ''
      };
    }

    getHint(level) {
      const pick = this._pickValidatedMove(level || 'hard');
      if (!pick) return null;
      return {
        from: algToSq(pick.mv.from),
        to: algToSq(pick.mv.to),
        promo: pick.mv.promotion || '',
        san: pick.mv.san,
        score: pick.score
      };
    }
  }

  global.HinaChessMeta = {
    START_FEN: START_FEN,
    PRESETS: PRESETS,
    sqToAlg: sqToAlg,
    algToSq: algToSq,
    validateFen: function (fen) {
      return Boolean(libValidateFen(String(fen || '').trim()).ok);
    },
    validateFenDetail: function (fen) {
      return libValidateFen(String(fen || '').trim());
    }
  };

  if (global.HinaBoardCore && global.HinaBoardCore.registerGame) {
    global.HinaBoardCore.registerGame({
      id: 'chess',
      name: 'Cờ Vua',
      subtitle: 'Chuẩn FIDE (chess.js) • AI 4 cấp',
      createEngine: function () { return new ChessEngine(); }
    });
  }
})(window);
