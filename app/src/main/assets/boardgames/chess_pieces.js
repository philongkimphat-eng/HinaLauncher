(function (global) {
  'use strict';

  function wrap(inner) {
    return '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 45 45" width="100%" height="100%">' + inner + '</svg>';
  }

  function palette(isWhite) {
    return isWhite
      ? { fill: '#FFFFFF', stroke: '#1E293B', detail: '#334155', hi: '#E2E8F0' }
      : { fill: '#1E293B', stroke: '#0F172A', detail: '#E2E8F0', hi: '#475569' };
  }

  function pawnSvg(isWhite) {
    const p = palette(isWhite);
    return wrap(
      '<circle cx="22.5" cy="13.5" r="4.8" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.8"/>' +
      '<path d="M16.2 20.5 Q22.5 18 28.8 20.5 Q25.2 23.6 26.8 26.8 H18.2 Q19.8 23.6 16.2 20.5 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.8" stroke-linejoin="round"/>' +
      '<path d="M18.2 26.8 C13.2 29.8 10.8 33.4 11.4 38.2 H33.6 C34.2 33.4 31.8 29.8 26.8 26.8 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.8" stroke-linejoin="round"/>' +
      '<path d="M13.5 34.8 Q22.5 33.4 31.5 34.8" fill="none" stroke="' + p.detail + '" stroke-width="1.2" opacity="0.55"/>'
    );
  }

  function rookSvg(isWhite) {
    const p = palette(isWhite);
    return wrap(
      '<path d="M10.5 14.5 V8.8 H15 V11.8 H20 V8.8 H25 V11.8 H30 V8.8 H34.5 V14.5 L30.8 17.5 V29.8 L34.2 33.6 V38.2 H10.8 V33.6 L14.2 29.8 V17.5 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.8" stroke-linejoin="round"/>' +
      '<path d="M11.2 14.5 H33.8 M14.2 17.5 H30.8 M14.2 29.8 H30.8 M11.2 33.6 H33.8" fill="none" stroke="' + p.detail + '" stroke-width="1.35" opacity="0.8"/>'
    );
  }

  function knightSvg(isWhite) {
    const p = palette(isWhite);
    return wrap(
      '<path d="M11 38.2 V34.8 H34 V38.2 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.8" stroke-linejoin="round"/>' +
      '<path d="M14.5 34.8 C15 29.5 17.2 26.2 21.5 22.8 C19.5 21.8 17.6 22.5 16.3 24.1 C14.5 25.5 12.1 24.8 11.4 22.6 C10.8 20.5 12.2 18.8 14.2 17.2 C16.6 15.2 19 12.8 21.2 10.6 L21.8 7.5 L25.4 10.3 C30.8 11.5 33.8 17.2 33.4 25.5 L31.2 34.8 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.8" stroke-linejoin="round"/>' +
      '<circle cx="17.8" cy="17.2" r="1.25" fill="' + p.detail + '"/>' +
      '<circle cx="13.8" cy="22.1" r="0.85" fill="' + p.detail + '"/>' +
      '<path d="M25.6 11.6 C29.8 13.6 31.6 18.6 31.2 25.5" fill="none" stroke="' + p.detail + '" stroke-width="1.3" stroke-linecap="round" opacity="0.72"/>'
    );
  }

  function bishopSvg(isWhite) {
    const p = palette(isWhite);
    return wrap(
      '<circle cx="22.5" cy="7.8" r="2.3" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.7"/>' +
      '<path d="M15.4 27.6 C11.8 22 14.4 14.2 22.5 10.2 C30.6 14.2 33.2 22 29.6 27.6 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.8" stroke-linejoin="round"/>' +
      '<path d="M15.5 27.6 H29.5 V31.2 H15.5 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.8" stroke-linejoin="round"/>' +
      '<path d="M9 36.8 C13.5 33.5 18.8 33.2 22.5 35.4 C26.2 33.2 31.5 33.5 36 36.8 L34.2 39 C29.8 36.2 25.6 36 22.5 38 C19.4 36 15.2 36.2 10.8 39 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.7" stroke-linejoin="round"/>' +
      '<path d="M22.5 16 V23 M19 19.5 H26" fill="none" stroke="' + p.detail + '" stroke-width="1.5" stroke-linecap="round"/>'
    );
  }

  function queenSvg(isWhite) {
    const p = palette(isWhite);
    return wrap(
      '<path d="M10.5 32.5 L7.5 14.5 L14.8 23.6 L15.5 11.2 L20.8 23.2 L22.5 9.8 L24.2 23.2 L29.5 11.2 L30.2 23.6 L37.5 14.5 L34.5 32.5 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.8" stroke-linejoin="round"/>' +
      '<circle cx="7.2" cy="12.2" r="2.1" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6"/>' +
      '<circle cx="15" cy="9.2" r="2.1" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6"/>' +
      '<circle cx="22.5" cy="7.6" r="2.2" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6"/>' +
      '<circle cx="30" cy="9.2" r="2.1" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6"/>' +
      '<circle cx="37.8" cy="12.2" r="2.1" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.6"/>' +
      '<path d="M10.2 32.2 Q22.5 28.4 34.8 32.2 L33.8 38.2 Q22.5 34.8 11.2 38.2 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.8" stroke-linejoin="round"/>' +
      '<path d="M11.6 35 Q22.5 31.8 33.4 35" fill="none" stroke="' + p.detail + '" stroke-width="1.25" opacity="0.75"/>'
    );
  }

  function kingSvg(isWhite) {
    const p = palette(isWhite);
    return wrap(
      '<path d="M22.5 6.2 V13.2 M18.6 9.6 H26.4" fill="none" stroke="' + p.stroke + '" stroke-width="2.6" stroke-linecap="round"/>' +
      '<path d="M22.5 6.2 V13.2 M18.6 9.6 H26.4" fill="none" stroke="' + (isWhite ? '#F8FAFC' : '#CBD5E1') + '" stroke-width="1.0" stroke-linecap="round"/>' +
      '<path d="M22.5 12.6 C19 12.8 18.6 17.5 22.5 19.2 C26.4 17.5 26 12.8 22.5 12.6 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.7"/>' +
      '<path d="M11.5 30.8 C6.8 21.8 13.8 14.5 22.5 19.8 C31.2 14.5 38.2 21.8 33.5 30.8 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.8" stroke-linejoin="round"/>' +
      '<path d="M11.2 30.8 Q22.5 27.2 33.8 30.8 L33.2 37.8 Q22.5 34.4 11.8 37.8 Z" fill="' + p.fill + '" stroke="' + p.stroke + '" stroke-width="1.8" stroke-linejoin="round"/>' +
      '<path d="M22.5 20.5 V29.2 M12 34.2 Q22.5 30.8 33 34.2" fill="none" stroke="' + p.detail + '" stroke-width="1.25" opacity="0.72"/>'
    );
  }

  const CACHE = {};
  CACHE[1] = pawnSvg(true);
  CACHE[2] = knightSvg(true);
  CACHE[3] = bishopSvg(true);
  CACHE[4] = rookSvg(true);
  CACHE[5] = queenSvg(true);
  CACHE[6] = kingSvg(true);
  CACHE[-1] = pawnSvg(false);
  CACHE[-2] = knightSvg(false);
  CACHE[-3] = bishopSvg(false);
  CACHE[-4] = rookSvg(false);
  CACHE[-5] = queenSvg(false);
  CACHE[-6] = kingSvg(false);

  global.HinaChessPieces = {
    getSvg: function (piece) { return CACHE[piece] || ''; },
    pieceVal: { 1: 1, 2: 3, 3: 3, 4: 5, 5: 9, 6: 0 }
  };
})(window);
