(function (global) {
  'use strict';

  var STORAGE_KEY = 'hina_chess_custom_pieces_v1';
  var VALID_IMG_RE = /^data:image\/(png|jpeg|jpg|webp|gif);base64,[A-Za-z0-9+/=]+$/i;
  var VALID_FRAMES = { none: 1, rounded: 1, circle: 1 };

  var PIECE_META = [
    { type: 6, code: 'k', name: 'Vua' },
    { type: 5, code: 'q', name: 'Hậu' },
    { type: 4, code: 'r', name: 'Xe' },
    { type: 3, code: 'b', name: 'Tượng' },
    { type: 2, code: 'n', name: 'Mã' },
    { type: 1, code: 'p', name: 'Tốt' }
  ];

  function wrap(inner) {
    return '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 45 45" width="100%" height="100%">' + inner + '</svg>';
  }

  function palette(isWhite) {
    return isWhite
      ? { fill: '#FFFFFF', shade: '#DCEAF8', stroke: '#24446B', detail: '#4C82BA', cross: '#38BDF8' }
      : { fill: '#263C5A', shade: '#16253A', stroke: '#0D1827', detail: '#9CD2FA', cross: '#7DD3FC' };
  }

  function pawnSvg(isWhite) {
    var p = palette(isWhite);
    return wrap(
      '<circle cx="22.5" cy="13.5" r="4.8" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6"/>' +
      '<path d="M24.2 9.4 A4.8 4.8 0 0 1 20.2 17.8 A4.8 4.8 0 0 0 24.2 9.4 Z" fill="' + p.shade + '"/>' +
      '<path d="M16.2 20.4 Q22.5 18 28.8 20.4 Q25.3 23.6 26.8 26.8 H18.2 Q19.7 23.6 16.2 20.4 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6" stroke-linejoin="round"/>' +
      '<path d="M18.2 26.8 C13.2 29.8 10.8 33.4 11.4 38.2 H33.6 C34.2 33.4 31.8 29.8 26.8 26.8 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6" stroke-linejoin="round"/>' +
      '<path d="M26.8 26.8 C31.8 29.8 34.2 33.4 33.6 38.2 H26.2 C27.2 34.2 26.2 30.2 23.8 26.8 Z" fill="' + p.shade + '" opacity="0.72"/>' +
      '<path d="M13.5 34.8 Q22.5 33.4 31.5 34.8" fill="none" stroke="' + p.detail + '" stroke-width="1.2" stroke-linecap="round" opacity="0.75"/>'
    );
  }

  function rookSvg(isWhite) {
    var p = palette(isWhite);
    return wrap(
      '<path d="M10.5 14.5 V8.8 H15 V11.8 H20 V8.8 H25 V11.8 H30 V8.8 H34.5 V14.5 L30.8 17.5 V29.8 L34.2 33.6 V38.2 H10.8 V33.6 L14.2 29.8 V17.5 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6" stroke-linejoin="round"/>' +
      '<path d="M27.8 8.8 H30 V11.8 H30 V8.8 H34.5 V14.5 L30.8 17.5 V29.8 L34.2 33.6 V38.2 H27.2 L26.2 33.6 V17.5 Z" fill="' + p.shade + '" opacity="0.65"/>' +
      '<path d="M11.2 14.5 H33.8 M14.2 17.5 H30.8 M14.2 29.8 H30.8 M11.2 33.6 H33.8" fill="none" stroke="' + p.detail + '" stroke-width="1.25" opacity="0.82"/>'
    );
  }

  function knightSvg(isWhite) {
    var p = palette(isWhite);
    return wrap(
      '<path d="M11 38.2 V34.8 H34 V38.2 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6" stroke-linejoin="round"/>' +
      '<path d="M14.5 34.8 C15 29.5 17.2 26.2 21.5 22.8 C19.5 21.8 17.6 22.5 16.3 24.1 C14.5 25.5 12.1 24.8 11.4 22.6 C10.8 20.5 12.2 18.8 14.2 17.2 C16.6 15.2 19 12.8 21.2 10.6 L21.8 7.5 L25.4 10.3 C30.8 11.5 33.8 17.2 33.4 25.5 L31.2 34.8 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6" stroke-linejoin="round"/>' +
      '<path d="M25.4 10.3 C30.8 11.5 33.8 17.2 33.4 25.5 L31.2 34.8 H25.6 C27.8 26.8 28.4 18.6 24.8 12.2 Z" fill="' + p.shade + '" opacity="0.72"/>' +
      '<circle cx="17.8" cy="17.2" r="1.25" fill="' + p.detail + '"/>' +
      '<circle cx="13.8" cy="22.1" r="0.85" fill="' + p.detail + '"/>' +
      '<path d="M25.6 11.6 C29.8 13.6 31.6 18.6 31.2 25.5" fill="none" stroke="' + p.detail + '" stroke-width="1.25" stroke-linecap="round" opacity="0.8"/>'
    );
  }

  function bishopSvg(isWhite) {
    var p = palette(isWhite);
    return wrap(
      '<circle cx="22.5" cy="7.8" r="2.3" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.55"/>' +
      '<path d="M15.4 27.6 C11.8 22 14.4 14.2 22.5 10.2 C30.6 14.2 33.2 22 29.6 27.6 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6" stroke-linejoin="round"/>' +
      '<path d="M22.5 10.2 C30.6 14.2 33.2 22 29.6 27.6 H24.2 C26.6 21.8 26.4 15.8 22.5 10.2 Z" fill="' + p.shade + '" opacity="0.68"/>' +
      '<path d="M15.5 27.6 H29.5 V31.2 H15.5 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6" stroke-linejoin="round"/>' +
      '<path d="M9 36.8 C13.5 33.5 18.8 33.2 22.5 35.4 C26.2 33.2 31.5 33.5 36 36.8 L34.2 39 C29.8 36.2 25.6 36 22.5 38 C19.4 36 15.2 36.2 10.8 39 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.55" stroke-linejoin="round"/>' +
      '<path d="M22.5 15.8 V23 M19 19.4 H26" fill="none" stroke="' + p.detail + '" stroke-width="1.45" stroke-linecap="round"/>'
    );
  }

  function queenSvg(isWhite) {
    var p = palette(isWhite);
    return wrap(
      '<path d="M10.5 32.5 L7.5 14.5 L14.8 23.6 L15.5 11.2 L20.8 23.2 L22.5 9.8 L24.2 23.2 L29.5 11.2 L30.2 23.6 L37.5 14.5 L34.5 32.5 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6" stroke-linejoin="round"/>' +
      '<path d="M24.2 23.2 L29.5 11.2 L30.2 23.6 L37.5 14.5 L34.5 32.5 H25.2 Z" fill="' + p.shade + '" opacity="0.62"/>' +
      '<circle cx="7.2" cy="12.2" r="2.0" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.45"/>' +
      '<circle cx="15" cy="9.2" r="2.0" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.45"/>' +
      '<circle cx="22.5" cy="7.6" r="2.15" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.45"/>' +
      '<circle cx="30" cy="9.2" r="2.0" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.45"/>' +
      '<circle cx="37.8" cy="12.2" r="2.0" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.45"/>' +
      '<path d="M10.2 32.2 Q22.5 28.4 34.8 32.2 L33.8 38.2 Q22.5 34.8 11.2 38.2 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6" stroke-linejoin="round"/>' +
      '<path d="M11.6 35 Q22.5 31.8 33.4 35" fill="none" stroke="' + p.detail + '" stroke-width="1.2" opacity="0.82"/>'
    );
  }

  function kingSvg(isWhite) {
    var p = palette(isWhite);
    return wrap(
      '<path d="M22.5 6.2 V13.2 M18.6 9.6 H26.4" fill="none" stroke="' + p.stroke + '" stroke-width="2.8" stroke-linecap="round"/>' +
      '<path d="M22.5 6.2 V13.2 M18.6 9.6 H26.4" fill="none" stroke="' + p.cross + '" stroke-width="1.25" stroke-linecap="round"/>' +
      '<path d="M22.5 12.6 C19 12.8 18.6 17.5 22.5 19.2 C26.4 17.5 26 12.8 22.5 12.6 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.55"/>' +
      '<path d="M11.5 30.8 C6.8 21.8 13.8 14.5 22.5 19.8 C31.2 14.5 38.2 21.8 33.5 30.8 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6" stroke-linejoin="round"/>' +
      '<path d="M22.5 19.8 C31.2 14.5 38.2 21.8 33.5 30.8 H25.2 C28.2 24.4 26.8 20.6 22.5 19.8 Z" fill="' + p.shade + '" opacity="0.65"/>' +
      '<path d="M11.2 30.8 Q22.5 27.2 33.8 30.8 L33.2 37.8 Q22.5 34.4 11.8 37.8 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6" stroke-linejoin="round"/>' +
      '<path d="M22.5 20.5 V29.2 M12 34.2 Q22.5 30.8 33 34.2" fill="none" stroke="' + p.detail + '" stroke-width="1.25" opacity="0.82"/>'
    );
  }

  var DEFAULT_CACHE = {};
  DEFAULT_CACHE[1] = pawnSvg(true);
  DEFAULT_CACHE[2] = knightSvg(true);
  DEFAULT_CACHE[3] = bishopSvg(true);
  DEFAULT_CACHE[4] = rookSvg(true);
  DEFAULT_CACHE[5] = queenSvg(true);
  DEFAULT_CACHE[6] = kingSvg(true);
  DEFAULT_CACHE[-1] = pawnSvg(false);
  DEFAULT_CACHE[-2] = knightSvg(false);
  DEFAULT_CACHE[-3] = bishopSvg(false);
  DEFAULT_CACHE[-4] = rookSvg(false);
  DEFAULT_CACHE[-5] = queenSvg(false);
  DEFAULT_CACHE[-6] = kingSvg(false);

  function isValidPieceCode(code) {
    var n = Number(code);
    return n !== 0 && n >= -6 && n <= 6 && Math.floor(n) === n;
  }

  function isValidDataUrl(url) {
    return typeof url === 'string' && VALID_IMG_RE.test(url);
  }

  var customs = {};
  function loadCustoms() {
    customs = {};
    try {
      var raw = global.localStorage && global.localStorage.getItem(STORAGE_KEY);
      if (!raw) return;
      var parsed = JSON.parse(raw);
      if (!parsed || typeof parsed !== 'object') return;
      Object.keys(parsed).forEach(function (k) {
        var code = Number(k);
        if (!isValidPieceCode(code)) return;
        var entry = parsed[k];
        if (typeof entry === 'string' && isValidDataUrl(entry)) {
          customs[code] = { url: entry, frame: 'none' };
        } else if (entry && typeof entry === 'object' && isValidDataUrl(entry.url)) {
          var f = VALID_FRAMES[entry.frame] ? entry.frame : 'none';
          customs[code] = { url: entry.url, frame: f };
        }
      });
    } catch (_) {}
  }

  function saveCustoms() {
    try {
      if (!global.localStorage) return false;
      global.localStorage.setItem(STORAGE_KEY, JSON.stringify(customs));
      return true;
    } catch (_) {
      return false;
    }
  }

  function buildCustomHtml(pieceCode, entry) {
    var isWhite = pieceCode > 0;
    var f = entry.frame || 'none';
    var base = 'width:100%;height:100%;pointer-events:none;display:block;';
    if (f === 'circle' || f === 'rounded') {
      var br = f === 'circle' ? '50%' : '18%';
      var ring = isWhite
        ? 'box-shadow:0 0 0 2px #FFFFFF,0 0 0 3.2px #24446B,0 2px 5px rgba(15,23,42,0.36);'
        : 'box-shadow:0 0 0 2px #1B2E48,0 0 0 3.2px #8EC5F0,0 2px 5px rgba(15,23,42,0.44);';
      return '<img class="hina-custom-piece" src="' + entry.url + '" alt="" draggable="false" style="' +
        base + 'object-fit:cover;border-radius:' + br + ';' + ring + '" />';
    }
    return '<img class="hina-custom-piece" src="' + entry.url + '" alt="" draggable="false" style="' +
      base + 'object-fit:contain;filter:drop-shadow(0 1.5px 2px rgba(15,23,42,0.36));" />';
  }

  loadCustoms();

  global.HinaChessPieces = {
    PIECE_META: PIECE_META,
    pieceVal: { 1: 1, 2: 3, 3: 3, 4: 5, 5: 9, 6: 0 },
    getDefaultSvg: function (piece) {
      return DEFAULT_CACHE[piece] || '';
    },
    getSvg: function (piece) {
      var entry = customs[piece];
      if (entry && entry.url) return buildCustomHtml(piece, entry);
      return DEFAULT_CACHE[piece] || '';
    },
    hasCustom: function (piece) {
      return Boolean(customs[piece] && customs[piece].url);
    },
    getCustomMeta: function (piece) {
      var e = customs[piece];
      return e ? { url: e.url, frame: e.frame || 'none' } : null;
    },
    listCustomCodes: function () {
      return Object.keys(customs).map(Number);
    },
    setCustom: function (piece, dataUrl, frame) {
      var code = Number(piece);
      if (!isValidPieceCode(code)) return { ok: false, error: 'Mã quân không hợp lệ' };
      if (!isValidDataUrl(dataUrl)) return { ok: false, error: 'Định dạng ảnh không hợp lệ' };
      var f = VALID_FRAMES[frame] ? frame : 'none';
      var prev = customs[code];
      customs[code] = { url: dataUrl, frame: f };
      if (!saveCustoms()) {
        if (prev) customs[code] = prev;
        else delete customs[code];
        return { ok: false, error: 'Bộ nhớ đầy, hãy chọn ảnh nhỏ hơn hoặc xóa bớt ảnh cũ' };
      }
      return { ok: true };
    },
    clearCustom: function (piece) {
      var code = Number(piece);
      if (!customs[code]) return;
      delete customs[code];
      saveCustoms();
    },
    clearAllCustoms: function () {
      customs = {};
      saveCustoms();
    },
    reloadCustoms: loadCustoms
  };
})(window);
