(function (global) {
  'use strict';

  const ICON_BASE = '../intellectualIcons/Chess_Icons/';
  const SFX_BASE = '../sfx/';
  const MUSIC_BASE = '../Music2/';

  // Dán link thư mục GitHub Release chứa 15 file bgm_*.mp3 (kết thúc bằng "/")
  const MUSIC_RELEASE_BASE = '';

  const DEFAULT_ELO = 200;
  const MIN_ELO = 100;

  const IMG_EXTS = ['png', 'webp', 'jpg', 'jpeg', 'gif'];
  const AUDIO_EXTS = ['ogg', 'mp3', 'wav', 'm4a'];

  // ────────── 10 BẬC RANK (300 Elo / bậc) ──────────
  const RANKS = [
    { id: 'null',        tier: 1,  name: 'Null',        minElo: 0,    maxElo: 299,  fileStem: 'rank_01_null',        meaning: 'Giá trị rỗng',         color: '#64748b' },
    { id: 'scalar',      tier: 2,  name: 'Scalar',      minElo: 300,  maxElo: 599,  fileStem: 'rank_02_scalar',      meaning: 'Đại lượng vô hướng',   color: '#0284c7' },
    { id: 'vector',      tier: 3,  name: 'Vector',      minElo: 600,  maxElo: 899,  fileStem: 'rank_03_vector',      meaning: 'Đại lượng có hướng',   color: '#0d9488' },
    { id: 'matrix',      tier: 4,  name: 'Matrix',      minElo: 900,  maxElo: 1199, fileStem: 'rank_04_matrix',      meaning: 'Ma trận',              color: '#16a34a' },
    { id: 'tensor',      tier: 5,  name: 'Tensor',      minElo: 1200, maxElo: 1499, fileStem: 'rank_05_tensor',      meaning: 'Tenxơ đa chiều',       color: '#ca8a04' },
    { id: 'integral',    tier: 6,  name: 'Integral',    minElo: 1500, maxElo: 1799, fileStem: 'rank_06_integral',    meaning: 'Tích phân',            color: '#ea580c' },
    { id: 'fractal',     tier: 7,  name: 'Fractal',     minElo: 1800, maxElo: 2099, fileStem: 'rank_07_fractal',     meaning: 'Tự đồng dạng',         color: '#e11d48' },
    { id: 'continuum',   tier: 8,  name: 'Continuum',   minElo: 2100, maxElo: 2399, fileStem: 'rank_08_continuum',   meaning: 'Không gian liên tục',  color: '#9333ea' },
    { id: 'singularity', tier: 9,  name: 'Singularity', minElo: 2400, maxElo: 2699, fileStem: 'rank_09_singularity', meaning: 'Điểm kỳ dị',           color: '#db2777' },
    { id: 'infinity',    tier: 10, name: 'Infinity',    minElo: 2700, maxElo: 99999, fileStem: 'rank_10_infinity',    meaning: 'Vô cực',               color: '#1d4ed8' }
  ];

  // ────────── 15 BOT STOCKFISH ──────────
  // exprPrefix: tiền tố tên ảnh biểu cảm đặt trong app/src/main/assets/intellectualIcons/Chess_Icons/
  // Ví dụ: marin_normal.png, sophia_serious.png (hỗ trợ png, webp, jpg, jpeg, gif)
  const BOTS = [
    {
      id: 'bot_01_miyan_hina', num: 1, name: 'Miyan Hina', levelLabel: 'B1', elo: 250, rankId: 'null',
      fileStem: 'bot_01_miyan_hina', exprPrefix: 'mhina', altExprPrefix: 'miyan_hina', bgmStem: 'bgm_01_miyan_hina',
      unlockAfter: null, hideAllWhenLocked: false, vnMode: 'tabs',
      fallbackLevel: 'easy',
      tagline: 'Cô bé hướng dẫn mở màn — hãy để Hina chỉ cho bạn từng nước đầu tiên!',
      sfConfig: { skill: 0, depth: 1, movetimeMs: 120, multiPv: 5, pickWeights: [0.05, 0.12, 0.23, 0.30, 0.30] }
    },
    {
      id: 'bot_02_marin', num: 2, name: 'Marin', levelLabel: 'B2', elo: 400, rankId: 'scalar',
      fileStem: 'bot_02_marin', exprPrefix: 'marin', bgmStem: 'bgm_02_marin',
      unlockAfter: null, hideAllWhenLocked: false, vnMode: 'full', fallbackLevel: 'easy',
      tagline: 'Đánh thoáng tay, dễ hở quân nếu bạn kiên nhẫn rình lỗi.',
      sfConfig: { skill: 0, depth: 1, movetimeMs: 130, multiPv: 3, pickWeights: [0.15, 0.35, 0.50] }
    },
    {
      id: 'bot_03_lunasha', num: 3, name: 'Lunasha', levelLabel: 'B3', elo: 550, rankId: 'scalar',
      fileStem: 'bot_03_lunasha', exprPrefix: 'lunasha', bgmStem: 'bgm_03_lunasha',
      unlockAfter: null, hideAllWhenLocked: false, vnMode: 'full', fallbackLevel: 'easy',
      tagline: 'Ưa đẩy Tốt chậm rãi nhưng còn lúng túng khi bị chiếu liên hoàn.',
      sfConfig: { skill: 1, depth: 2, movetimeMs: 150, multiPv: 3, pickWeights: [0.25, 0.40, 0.35] }
    },
    {
      id: 'bot_04_shinzo', num: 4, name: 'Shinzo', levelLabel: 'B4', elo: 700, rankId: 'vector',
      fileStem: 'bot_04_shinzo', exprPrefix: 'shinzo', bgmStem: 'bgm_04_shinzo',
      unlockAfter: null, hideAllWhenLocked: false, vnMode: 'full', fallbackLevel: 'easy',
      tagline: 'Bắt đầu biết giữ quân treo và đổi quân khi có lợi.',
      sfConfig: { skill: 2, depth: 2, movetimeMs: 180, multiPv: 2, pickWeights: [0.45, 0.55] }
    },
    {
      id: 'bot_05_luminous', num: 5, name: 'Luminous', levelLabel: 'B5', elo: 850, rankId: 'vector',
      fileStem: 'bot_05_luminous', exprPrefix: 'luminous', bgmStem: 'bgm_05_luminous',
      unlockAfter: null, hideAllWhenLocked: false, vnMode: 'full', fallbackLevel: 'medium',
      tagline: 'Tấn công trực diện vào cột giữa, cẩn thận bẫy bắt đôi sớm.',
      sfConfig: { skill: 4, depth: 3, movetimeMs: 200, multiPv: 1 }
    },
    {
      id: 'bot_06_marinas_evoraness', num: 6, name: 'Marinas Evoraness', levelLabel: 'B6', elo: 1000, rankId: 'matrix',
      fileStem: 'bot_06_marinas_evoraness', exprPrefix: 'marinas', bgmStem: 'bgm_06_marinas_evoraness',
      unlockAfter: null, hideAllWhenLocked: false, vnMode: 'full', fallbackLevel: 'medium',
      tagline: 'Biết phát triển quân bài bản và nhập thành an toàn.',
      sfConfig: { skill: 5, depth: 4, movetimeMs: 250, multiPv: 1 }
    },
    {
      id: 'bot_07_niaania', num: 7, name: 'NiaANia', levelLabel: 'B7', elo: 1150, rankId: 'matrix',
      fileStem: 'bot_07_niaania', exprPrefix: 'niaania', bgmStem: 'bgm_07_niaania',
      unlockAfter: null, hideAllWhenLocked: false, vnMode: 'full', fallbackLevel: 'medium',
      tagline: 'Khá nhạy với các nước giăng bẫy Hậu và Mã.',
      sfConfig: { skill: 7, depth: 5, movetimeMs: 300, multiPv: 1 }
    },
    {
      id: 'bot_08_yumina', num: 8, name: 'Yumina', levelLabel: 'B8', elo: 1300, rankId: 'tensor',
      fileStem: 'bot_08_yumina', exprPrefix: 'yumina', bgmStem: 'bgm_08_yumina',
      unlockAfter: null, hideAllWhenLocked: false, vnMode: 'full', fallbackLevel: 'medium',
      tagline: 'Chắc tay ở trung cuộc, không ngại thí Tốt để mở đường Xe.',
      sfConfig: { skill: 8, depth: 6, movetimeMs: 350, multiPv: 1 }
    },
    {
      id: 'bot_09_ankha', num: 9, name: 'Ankha', levelLabel: 'B9', elo: 1450, rankId: 'tensor',
      fileStem: 'bot_09_ankha', exprPrefix: 'ankha', bgmStem: 'bgm_09_ankha',
      unlockAfter: null, hideAllWhenLocked: false, vnMode: 'full', fallbackLevel: 'hard',
      tagline: 'Phòng thủ kín kẽ, rất giỏi tận dụng nước đi thiếu kiên nhẫn.',
      sfConfig: { skill: 10, depth: 7, movetimeMs: 400, multiPv: 1 }
    },
    {
      id: 'bot_10_hanko_mayha', num: 10, name: 'Hanko Mayha', levelLabel: 'B10', elo: 1600, rankId: 'integral',
      fileStem: 'bot_10_hanko_mayha', exprPrefix: 'hanko', bgmStem: 'bgm_10_hanko_mayha',
      unlockAfter: null, hideAllWhenLocked: false, vnMode: 'full', fallbackLevel: 'hard',
      tagline: 'Ngưỡng cửa cuối cùng của nhóm mở sẵn — thắng cô ấy để phá phong ấn tầng trên!',
      sfConfig: { skill: 11, depth: 8, movetimeMs: 450, multiPv: 1 }
    },
    {
      id: 'bot_11_meidori_mlk', num: 11, name: 'Meidori MLK', levelLabel: 'B11', elo: 1900, rankId: 'fractal',
      fileStem: 'bot_11_meidori_mlk', exprPrefix: 'meidori', bgmStem: 'bgm_11_meidori_mlk',
      unlockAfter: 'bot_10_hanko_mayha', hideAllWhenLocked: false, vnMode: 'full', fallbackLevel: 'hard',
      tagline: 'Nhìn sâu chiến thuật và rất ít khi bỏ sót nước phản công.',
      sfConfig: { skill: 13, depth: 10, movetimeMs: 550, multiPv: 1 }
    },
    {
      id: 'bot_12_nova', num: 12, name: 'Nova', levelLabel: 'B12', elo: 2200, rankId: 'continuum',
      fileStem: 'bot_12_nova', exprPrefix: 'nova', bgmStem: 'bgm_12_nova',
      unlockAfter: 'bot_11_meidori_mlk', hideAllWhenLocked: false, vnMode: 'full', fallbackLevel: 'master',
      tagline: 'Áp lực thế trận liên tục từ khai cuộc cho tới tàn cuộc.',
      sfConfig: { skill: 15, depth: 12, movetimeMs: 750, multiPv: 1 }
    },
    {
      id: 'bot_13_moririn', num: 13, name: 'Moririn', levelLabel: 'B13', elo: 2500, rankId: 'singularity',
      fileStem: 'bot_13_moririn', exprPrefix: 'moririn', bgmStem: 'bgm_13_moririn',
      unlockAfter: 'bot_12_nova', hideAllWhenLocked: false, vnMode: 'full', fallbackLevel: 'master',
      tagline: 'Điềm tĩnh lạnh lùng, trừng phạt gần như mọi sai lầm nhỏ.',
      sfConfig: { skill: 17, depth: 14, movetimeMs: 900, multiPv: 1 }
    },
    {
      id: 'bot_14_mhina', num: 14, name: 'MHina', levelLabel: 'B14', elo: 2800, rankId: 'infinity',
      fileStem: 'bot_14_mhina', exprPrefix: 'mhina', bgmStem: 'bgm_14_mhina',
      unlockAfter: 'bot_13_moririn', hideAllWhenLocked: false, vnMode: 'full', fallbackLevel: 'master',
      tagline: 'Người gác cổng trước Sophia. Muốn bước qua, hãy đánh bại tôi!',
      sfConfig: { skill: 19, depth: 0, movetimeMs: 1100, multiPv: 1 }
    },
    {
      id: 'bot_15_sophia', num: 15, name: 'Sophia', levelLabel: 'B15', elo: 3100, rankId: 'infinity',
      fileStem: 'bot_15_sophia', exprPrefix: 'sophia', bgmStem: 'bgm_15_sophia',
      unlockAfter: 'bot_14_mhina', hideAllWhenLocked: true, vnMode: 'full', fallbackLevel: 'master',
      tagline: 'Đỉnh cao tuyệt đối — toàn lực của Stockfish.',
      sfConfig: { skill: 20, depth: 0, movetimeMs: 1500, multiPv: 1 }
    }
  ];

  // ────────── 6 SFX BLUE ARCHIVE & 16 BIỂU CẢM CHUẨN ──────────
  const SFX_KEYS = {
    respond:  'emo_respond',
    twinkle:  'emo_twinkle',
    dot:      'emo_dot',
    sweat:    'emo_sweat',
    music:    'emo_music',
    surprise: 'emo_surprise'
  };

  const EMO_TO_SFX = {
    normal:   'respond',
    smug:     'respond',
    serious:  'respond',
    happy:    'twinkle',
    idea:     'twinkle',
    accept:   'twinkle',
    laugh:    'music',
    think:    'dot',
    confused: 'dot',
    pout:     'dot',
    gloom:    'dot',
    tease:    'sweat',
    panic:    'sweat',
    cry:      'sweat',
    shock:    'surprise',
    angry:    'surprise'
  };

  const EXPRESSIONS = Object.keys(EMO_TO_SFX).map(function (id) {
    return { id: id, fileStem: 'mhina_' + id, defaultSfx: EMO_TO_SFX[id] };
  });

  // ────────── QUÉT & TỰ DÒ ĐUÔI FILE (ICON / BIỂU CẢM / SFX / NHẠC) ──────────
  const assetCache = {
    loaded: false,
    icons: [],
    iconMap: Object.create(null),
    sfx: [],
    sfxMap: Object.create(null),
    music: [],
    musicMap: Object.create(null)
  };

  function stripExt(rel) {
    const idx = rel.lastIndexOf('.');
    return idx >= 0 ? rel.slice(0, idx) : rel;
  }

  function baseName(rel) {
    const parts = rel.split('/');
    return parts[parts.length - 1];
  }

  function callBridgeList(fnName) {
    try {
      const b = global.HinaBridge;
      if (b && typeof b[fnName] === 'function') {
        const arr = JSON.parse(b[fnName]() || '[]');
        return Array.isArray(arr) ? arr : [];
      }
      const core = global.HinaBoardCore;
      if (fnName === 'listChessIcons' && core && typeof core.listChessIcons === 'function') {
        return core.listChessIcons();
      }
    } catch (_) {}
    return [];
  }

  function indexByStem(list, targetMap) {
    for (let i = 0; i < list.length; i++) {
      const rel = String(list[i] || '');
      if (!rel) continue;
      const lowerFull = stripExt(rel).toLowerCase();
      const lowerBase = stripExt(baseName(rel)).toLowerCase();
      if (!targetMap[lowerFull]) targetMap[lowerFull] = rel;
      if (!targetMap[lowerBase]) targetMap[lowerBase] = rel;
    }
  }

  function refreshAssetIndex() {
    assetCache.icons = callBridgeList('listChessIcons');
    assetCache.sfx = callBridgeList('listSfx');
    assetCache.music = callBridgeList('listMusic');

    assetCache.iconMap = Object.create(null);
    assetCache.sfxMap = Object.create(null);
    assetCache.musicMap = Object.create(null);

    indexByStem(assetCache.icons, assetCache.iconMap);
    indexByStem(assetCache.sfx, assetCache.sfxMap);
    indexByStem(assetCache.music, assetCache.musicMap);
    assetCache.loaded = true;
    return assetCache;
  }

  function ensureIndex() {
    if (!assetCache.loaded) refreshAssetIndex();
  }

  function resolveIconUrl(stem, fallbackUrl) {
    ensureIndex();
    const key = String(stem || '').toLowerCase();
    if (assetCache.iconMap[key]) return ICON_BASE + assetCache.iconMap[key];
    // Dự phòng khi chạy trên trình duyệt máy tính (không có HinaBridge)
    if (!global.HinaBridge && key) return ICON_BASE + key + '.' + IMG_EXTS[0];
    return fallbackUrl || '';
  }

  // Hỗ trợ resolveExprUrl(exprId, botOrId) — giữ tương thích ngược khi chỉ truyền exprId
  function resolveExprUrl(exprId, botOrId) {
    ensureIndex();
    const clean = String(exprId || 'normal').toLowerCase();
    const bot = typeof botOrId === 'string' ? getBotById(botOrId) : (botOrId || null);

    const prefixes = [];
    if (bot) {
      if (bot.altExprPrefix) prefixes.push(String(bot.altExprPrefix).toLowerCase());
      if (bot.exprPrefix) prefixes.push(String(bot.exprPrefix).toLowerCase());
    } else {
      prefixes.push('mhina');
    }

    // 1. Tìm đúng biểu cảm (<prefix>_<expr> hoặc <prefix>/<prefix>_<expr>)
    for (let i = 0; i < prefixes.length; i++) {
      const p = prefixes[i];
      const stem = p + '_' + clean;
      if (assetCache.iconMap[stem]) return ICON_BASE + assetCache.iconMap[stem];
      if (assetCache.iconMap[p + '/' + stem]) return ICON_BASE + assetCache.iconMap[p + '/' + stem];
    }

    // 2. Chưa có biểu cảm đó thì lùi về <prefix>_normal
    for (let i = 0; i < prefixes.length; i++) {
      const p = prefixes[i];
      const normalStem = p + '_normal';
      if (assetCache.iconMap[normalStem]) return ICON_BASE + assetCache.iconMap[normalStem];
      if (assetCache.iconMap[p + '/' + normalStem]) return ICON_BASE + assetCache.iconMap[p + '/' + normalStem];
    }

    // 3. Chưa có bộ biểu cảm nào thì lùi về ảnh chân dung chính của bot
    if (bot && bot.fileStem) {
      const portrait = resolveIconUrl(bot.fileStem, '');
      if (portrait) return portrait;
      if (bot.id === 'bot_11_meidori_mlk') {
        const oldPortrait = resolveIconUrl('bot_11_the_tales', '');
        if (oldPortrait) return oldPortrait;
      }
    }

    if (!global.HinaBridge && prefixes.length) {
      return ICON_BASE + prefixes[0] + '_' + clean + '.' + IMG_EXTS[0];
    }
    return '';
  }

  function getBotExpressions(botOrId) {
    const bot = typeof botOrId === 'string' ? getBotById(botOrId) : botOrId;
    const prefix = (bot && bot.exprPrefix) ? bot.exprPrefix : 'mhina';
    return EXPRESSIONS.map(function (ex) {
      return { id: ex.id, fileStem: prefix + '_' + ex.id, defaultSfx: ex.defaultSfx };
    });
  }

  function getBotIntroMeta(botOrId) {
    const bot = typeof botOrId === 'string' ? getBotById(botOrId) : botOrId;
    if (!bot) return null;
    const code = 'B' + bot.num;
    const eloText = bot.elo + ' ELO';
    return {
      code: code,
      eloText: eloText,
      headerText: code + ' • ' + eloText,
      name: bot.name
    };
  }

  function resolveSfxUrl(sfxKey) {
    ensureIndex();
    const stem = (SFX_KEYS[sfxKey] || String(sfxKey || '')).toLowerCase();
    if (!stem) return '';
    if (assetCache.sfxMap[stem]) return SFX_BASE + assetCache.sfxMap[stem];
    if (!global.HinaBridge) return SFX_BASE + stem + '.' + AUDIO_EXTS[0];
    return '';
  }

  function resolveBgmUrl(bgmStem) {
    ensureIndex();
    const key = String(bgmStem || '').toLowerCase();
    if (!key) return '';
    if (assetCache.musicMap[key]) return MUSIC_BASE + assetCache.musicMap[key];
    return '';
  }

  function getMusicReleaseBase() {
    try {
      const core = global.HinaBoardCore;
      const saved = core && core.prefs ? core.prefs.load('music_release_base', '') : '';
      const raw = String(saved || MUSIC_RELEASE_BASE || '').trim();
      if (!raw) return '';
      return raw.endsWith('/') ? raw : (raw + '/');
    } catch (_) {
      return MUSIC_RELEASE_BASE;
    }
  }

  function getBotMusicUrl(bot) {
    if (!bot) return '';
    return resolveBgmUrl(bot.bgmStem);
  }

  function getBotRemoteMusicUrl(bot, ext) {
    const base = getMusicReleaseBase();
    if (!base || !bot || !bot.bgmStem) return '';
    return base + bot.bgmStem + '.' + (ext || 'mp3');
  }

  function hasBotMusic(bot) {
    return Boolean(getBotMusicUrl(bot));
  }

  function getMissingBotsMusic() {
    ensureIndex();
    return BOTS.filter(function (b) { return !hasBotMusic(b); });
  }

  function requestBotMusicDownload(bot, ext) {
    const b = global.HinaBridge;
    if (!b || typeof b.downloadBotMusic !== 'function') return { ok: false, reason: 'Không có trình tải native.' };
    if (!bot) return { ok: false, reason: 'Thiếu thông tin bot.' };
    if (hasBotMusic(bot)) return { ok: true, cached: true };
    const url = getBotRemoteMusicUrl(bot, ext || 'mp3');
    if (!url) return { ok: false, reason: 'Chưa cấu hình link GitHub Release (MUSIC_RELEASE_BASE).' };
    b.downloadBotMusic(bot.bgmStem + '.' + (ext || 'mp3'), url);
    return { ok: true, cached: false, url: url };
  }

  // ────────── RANK & ELO HELPERS ──────────
  function getRankById(id) {
    for (let i = 0; i < RANKS.length; i++) {
      if (RANKS[i].id === id) return RANKS[i];
    }
    return RANKS[0];
  }

  function getRankByElo(elo) {
    const val = Math.max(0, Math.round(Number(elo) || 0));
    for (let i = RANKS.length - 1; i >= 0; i--) {
      if (val >= RANKS[i].minElo) return RANKS[i];
    }
    return RANKS[0];
  }

  function getBotById(id) {
    for (let i = 0; i < BOTS.length; i++) {
      if (BOTS[i].id === id) return BOTS[i];
    }
    return null;
  }

  function isBotUnlocked(bot, beatenMap) {
    if (!bot) return false;
    if (!bot.unlockAfter) return true;
    if (!beatenMap) return false;
    return Boolean(beatenMap[bot.unlockAfter]);
  }

  function getKFactor(elo, gamesPlayed) {
    if ((Number(gamesPlayed) || 0) < 10) return 40;
    if ((Number(elo) || 0) >= 2400) return 24;
    return 32;
  }

  function computeEloDelta(myElo, oppElo, score, gamesPlayed) {
    const rA = Number.isFinite(Number(myElo)) ? Number(myElo) : DEFAULT_ELO;
    const rB = Number.isFinite(Number(oppElo)) ? Number(oppElo) : DEFAULT_ELO;
    const expected = 1 / (1 + Math.pow(10, (rB - rA) / 400));
    const k = getKFactor(rA, gamesPlayed);
    const delta = Math.round(k * (score - expected));
    const newElo = Math.max(MIN_ELO, rA + delta);
    return {
      delta: newElo - rA,
      rawDelta: delta,
      newElo: newElo,
      expected: expected,
      k: k
    };
  }

  // Tạo khung hội thoại rỗng cho các bot chưa có kịch bản riêng
  function createEmptyDialoguePack(speakerName) {
    return {
      speaker: speakerName,
      intro: [],
      playerMove: [],
      playerCapture: [],
      playerCheck: [],
      botCapture: [],
      botCheck: [],
      playerBlunder: [],
      botBlunder: [],
      playerPromo: [],
      botAdvantage: [],
      playerAdvantage: [],
      poke: [],
      win: [],
      loss: [],
      draw: []
    };
  }

  // ────────── KỊCH BẢN HỘI THOẠI (ĐỦ 15 BOT) ──────────
  const DIALOGUE = {
    bot_01_miyan_hina: {
      speaker: 'Miyan Hina',
      intro: [
        { expr: 'happy', sfx: 'music', text: 'Chào mừng đến với trận xếp hạng đầu tiên! Mình là Miyan Hina, hướng dẫn viên của bạn đây~' },
        { expr: 'normal', sfx: 'respond', text: 'Đừng căng thẳng nhé! Mình chỉ đánh nhẹ nhàng, chậm rãi để bạn làm quen cảm giác thôi.' },
        { expr: 'idea', sfx: 'twinkle', text: 'Mẹo nhỏ: hãy đưa Tốt ra chiếm trung tâm (e4 hoặc d4), phát triển Mã và Tượng sớm rồi nhập thành bảo vệ Vua!' }
      ],
      playerMove: [
        { expr: 'normal', text: 'Ổn lắm! Giờ cứ giữ thế quân liên kết với nhau nhé.' },
        { expr: 'happy', text: 'Đi gọn ghẽ đấy~ Mình theo kịp rồi nè!' },
        { expr: 'think', text: 'Ưm... mình nên trả lời thế nào để bạn dễ luyện tiếp nhỉ?' }
      ],
      playerCapture: [
        { expr: 'shock', text: 'Á, bạn ăn mất quân mình rồi! Tốt lắm, cứ thấy quân hớ là chớp thời cơ ngay!' },
        { expr: 'tease', text: 'Hì, mình lỡ hớ mất rồi~ Bạn quan sát tinh ý ghê!' }
      ],
      playerCheck: [
        { expr: 'shock', text: 'Chiếu rồi kìa! Giỏi quá, nhớ luôn kiểm tra xem có quân nào đang bảo vệ Vua không nhé.' },
        { expr: 'panic', text: 'Ái da, Vua mình chạy không kịp mất!' }
      ],
      botCapture: [
        { expr: 'smug', text: 'Hì hì, bạn sơ ý để hở ô này nè~ Lần sau liếc kiểm tra lại trước khi bấm nhé!' },
        { expr: 'tease', text: 'Mình ăn nhẹ một miếng nha~ Không sao, còn cơ hội gỡ mà!' }
      ],
      botCheck: [
        { expr: 'normal', text: 'Chiếu nè! Bạn có thể chặn đường, ăn quân chiếu, hoặc đưa Vua sang ô an toàn.' },
        { expr: 'idea', text: 'Thử nhìn xem nước nào thoát chiếu mà không mất thêm quân nhé!' }
      ],
      playerBlunder: [
        { expr: 'confused', text: 'Khoan đã... ô đó hình như mình ăn lại được đấy, bạn thấy chưa?' },
        { expr: 'tease', text: 'Ồ ồ, hơi vội rồi nè~ Lượt sau cứ dừng lại 2 giây kiểm tra quân treo nha!' }
      ],
      botBlunder: [
        { expr: 'panic', text: 'Ơ kìa! Mình lỡ đi ẩu quá rồi, bạn thấy chỗ hở đó không?' },
        { expr: 'tease', text: 'Lêu lêu, cơ hội vàng mở toang trước mắt bạn đấy~' }
      ],
      playerPromo: [
        { expr: 'happy', sfx: 'twinkle', text: 'Oa! Phong cấp thành công luôn! Đưa Tốt tới cuối bàn đỉnh quá!' }
      ],
      botAdvantage: [
        { expr: 'smug', text: 'Mình đang nhỉnh hơn chút xíu rồi đó, đừng nản nha!' }
      ],
      playerAdvantage: [
        { expr: 'happy', text: 'Bạn làm chủ thế cờ rồi đấy! Cứ siết dần tới chiếu bí thôi!' },
        { expr: 'laugh', text: 'Quá dữ luôn! Hina sắp chịu hết nổi rồi nè~' }
      ],
      poke: [
        { expr: 'tease', sfx: 'music', text: 'Này~ tập trung vào bàn cờ đi chứ, đừng chọc mình hoài mà!' },
        { expr: 'happy', text: 'Cần gợi ý? Mình gợi ý không mất phí đâu: nhìn vào các quân chưa rời hàng xuất phát nhé!' },
        { expr: 'pout', text: 'Hmph... chọc thêm là mình đánh nghiêm túc hơn một chút luôn đó!' }
      ],
      win: [
        { expr: 'cry', sfx: 'sweat', text: 'Hu hu... thua thật rồi! Nhưng mà bạn thắng đẹp lắm luôn!' },
        { expr: 'happy', sfx: 'twinkle', text: 'Giờ bạn đã sẵn sàng leo hạng rồi. Chúc may mắn nhé... và đừng quên "cô ấy" ở tầng trên cùng!' }
      ],
      loss: [
        { expr: 'tease', text: 'Hì, lần này Hina thắng mất rồi~ Không sao đâu, trận đầu mà!' },
        { expr: 'idea', text: 'Thử lại ván nữa nhé: ưu tiên ra Mã, Tượng sớm và đừng đẩy Hậu ra quá vội!' }
      ],
      draw: [
        { expr: 'pout', text: 'Hòa rồi nè! Hai đứa ngang tài ngang sức luôn ha~' }
      ]
    },

    bot_02_marin:             createEmptyDialoguePack('Marin'),
    bot_03_lunasha:           createEmptyDialoguePack('Lunasha'),
    bot_04_shinzo:            createEmptyDialoguePack('Shinzo'),
    bot_05_luminous:          createEmptyDialoguePack('Luminous'),
    bot_06_marinas_evoraness: createEmptyDialoguePack('Marinas Evoraness'),
    bot_07_niaania:           createEmptyDialoguePack('NiaANia'),
    bot_08_yumina:            createEmptyDialoguePack('Yumina'),
    bot_09_ankha:             createEmptyDialoguePack('Ankha'),
    bot_10_hanko_mayha:       createEmptyDialoguePack('Hanko Mayha'),
    bot_11_meidori_mlk:       createEmptyDialoguePack('Meidori MLK'),
    bot_12_nova:              createEmptyDialoguePack('Nova'),
    bot_13_moririn:           createEmptyDialoguePack('Moririn'),

    bot_14_mhina: {
      speaker: 'MHina',
      intro: [
        { expr: 'serious', sfx: 'respond', text: 'Dừng lại. Đằng sau cánh cửa này là nơi của Sophia.' },
        { expr: 'angry', sfx: 'surprise', text: 'Đừng tưởng vượt qua 13 kẻ kia là có quyền diện kiến cô ấy. Bản thể mềm yếu ở tầng 1 chẳng liên quan gì đến tôi.' },
        { expr: 'smug', sfx: 'respond', text: 'Hãy đối mặt với sức mạnh thật sự của tôi... chứng minh bạn đủ tư cách đi tiếp bằng bàn cờ này đi.' }
      ],
      playerMove: [
        { expr: 'serious', text: 'Nước đi khá gọn, nhưng thế vẫn chưa đủ làm lung lay phòng tuyến của tôi.' },
        { expr: 'think', text: '...Được thôi, để xem bạn tính toán được tới độ sâu nào.' },
        { expr: 'smug', text: 'Chỉ vậy thôi sao? Tôi đang chờ một đòn sắc hơn đấy.' }
      ],
      playerCapture: [
        { expr: 'shock', text: 'Cái—? Bạn nhìn thấy điểm yếu đó thật à?' },
        { expr: 'angry', text: 'Tch... chỉ là một quân cờ. Đừng vội đắc ý!' }
      ],
      playerCheck: [
        { expr: 'shock', text: 'Chiếu?! Không thể nào, rõ ràng tôi đã tính kỹ—' },
        { expr: 'angry', text: 'Phiền phức thật... đừng nghĩ dồn được tôi vào chân tường!' }
      ],
      botCapture: [
        { expr: 'smug', text: 'Sơ hở quá rõ ràng. Quân này thuộc về tôi.' },
        { expr: 'laugh', sfx: 'twinkle', text: 'Ha! Bạn tưởng mình vượt qua tôi dễ dàng thế sao?' }
      ],
      botCheck: [
        { expr: 'serious', text: 'Chiếu. Kiểm tra lại đường lui của bạn đi.' },
        { expr: 'smug', text: 'Cửa gặp Sophia khép lại dần rồi đấy.' }
      ],
      playerBlunder: [
        { expr: 'confused', text: '...Nước vừa rồi thật sự là lựa chọn của bạn à?' },
        { expr: 'smug', text: 'Một sai lầm chí mạng trước sức mạnh này là kết thúc ngay đấy.' }
      ],
      botBlunder: [
        { expr: 'panic', text: 'Khoan... không, nước đó hơi lỏng tay rồi...!' },
        { expr: 'pout', text: 'Đừng nhìn tôi kiểu đó! Tôi chỉ... đang thử phản ứng của bạn thôi!' }
      ],
      playerPromo: [
        { expr: 'panic', text: 'Phong cấp ngay trước mặt tôi sao?! Phải chặn lại lập tức!' }
      ],
      botAdvantage: [
        { expr: 'smug', text: 'Thế trận đã nghiêng hẳn rồi. Quay đầu bây giờ còn kịp đấy.' },
        { expr: 'serious', text: 'Từng ô cờ đang bị khóa chặt. Bạn định làm gì tiếp?' }
      ],
      playerAdvantage: [
        { expr: 'panic', text: 'Tại sao thế cờ của tôi lại vỡ thế này...? Không thể tin nổi...' },
        { expr: 'angry', text: 'Chưa xong đâu! Tôi tuyệt đối không nhường bước!' }
      ],
      poke: [
        { expr: 'angry', text: 'Đừng có chạm linh tinh khi đang đấu! Lo giữ Vua của bạn đi!' },
        { expr: 'pout', text: 'Hmph... dù bản thể kia có thân thiết với bạn thế nào, tôi cũng không nhân nhượng đâu.' },
        { expr: 'serious', text: 'Sophia ở một đẳng cấp hoàn toàn khác. Tôi chặn bạn là có lý do của mình.' }
      ],
      win: [
        { expr: 'gloom', sfx: 'dot', text: '...Thua rồi. Hoàn toàn không còn đường phản kháng.' },
        { expr: 'shock', sfx: 'surprise', text: 'Kể cả khi tôi dốc gần hết sức... bạn vẫn bẻ gãy được phòng tuyến của tôi.' },
        { expr: 'accept', sfx: 'twinkle', text: 'Tôi hiểu rồi. Tôi công nhận thực lực của bạn — phong ấn cuối cùng đã mở. Hãy đến gặp Sophia đi.' }
      ],
      loss: [
        { expr: 'serious', text: 'Vẫn chưa đủ. Trước mắt tôi bạn còn không qua được thì Sophia sẽ nghiền nát bạn trong chớp mắt.' },
        { expr: 'smug', text: 'Về mài giũa thêm rồi quay lại đây bất cứ lúc nào.' }
      ],
      draw: [
        { expr: 'confused', text: 'Cầm hòa được cả tôi...?! Lần tới sẽ không có chuyện may mắn thế đâu.' }
      ]
    },

    bot_15_sophia: {
      speaker: 'Sophia',
      intro: [
        { expr: 'serious', sfx: 'dot', text: '...' },
        { expr: 'normal', sfx: 'respond', text: 'Đi đi.' }
      ],
      playerMove: [
        { expr: 'normal', text: '...' },
        { expr: 'serious', text: 'Ừ.' },
        { expr: 'think', text: 'Nhạt.' },
        { expr: 'normal', text: 'Tiếp.' },
        { expr: 'smug', text: 'Tạm.' },
        { expr: 'serious', text: 'Vô nghĩa.' },
        { expr: 'think', text: 'Chậm.' }
      ],
      playerCapture: [
        { expr: 'normal', text: 'Cứ lấy.' },
        { expr: 'serious', text: '...' },
        { expr: 'smug', text: 'Mồi.' },
        { expr: 'normal', text: 'Ừ. Đổi.' }
      ],
      playerCheck: [
        { expr: 'serious', text: 'Ồ.' },
        { expr: 'normal', text: 'Không.' },
        { expr: 'think', text: 'Gần.' },
        { expr: 'shock', text: '...' }
      ],
      botCapture: [
        { expr: 'smug', text: 'Chết.' },
        { expr: 'serious', text: 'Rơi.' },
        { expr: 'normal', text: 'Thiếu.' },
        { expr: 'smug', text: 'Mất.' },
        { expr: 'serious', text: 'Xóa.' }
      ],
      botCheck: [
        { expr: 'serious', text: 'Chạy.' },
        { expr: 'smug', text: 'Giam.' },
        { expr: 'normal', text: 'Chiếu.' },
        { expr: 'serious', text: 'Đóng.' }
      ],
      playerBlunder: [
        { expr: 'smug', text: 'Chết.' },
        { expr: 'serious', text: 'Hỏng.' },
        { expr: 'confused', text: 'Vậy à?' },
        { expr: 'smug', text: 'Đủ rồi.' },
        { expr: 'serious', text: 'Dại.' }
      ],
      botBlunder: [
        { expr: 'normal', text: '...Lạ.' },
        { expr: 'think', text: 'Thử.' },
        { expr: 'serious', text: 'Không sao.' }
      ],
      playerPromo: [
        { expr: 'serious', text: 'Ồ.' },
        { expr: 'normal', text: 'Vô ích.' },
        { expr: 'accept', text: 'Tốt.' }
      ],
      botAdvantage: [
        { expr: 'serious', text: 'Xong rồi.' },
        { expr: 'smug', text: 'Sập.' },
        { expr: 'normal', text: 'Đừng cố.' },
        { expr: 'serious', text: 'Quá muộn.' }
      ],
      playerAdvantage: [
        { expr: 'shock', text: '...Hửm.' },
        { expr: 'serious', text: 'Khá.' },
        { expr: 'think', text: 'Thật sao?' },
        { expr: 'normal', text: 'Tiếp tục.' }
      ],
      poke: [
        { expr: 'serious', text: '...' },
        { expr: 'angry', text: 'Đừng.' },
        { expr: 'normal', text: 'Im lặng.' },
        { expr: 'serious', text: 'Nhìn cờ.' },
        { expr: 'gloom', text: 'Phiền.' }
      ],
      win: [
        { expr: 'shock', sfx: 'dot', text: '...' },
        { expr: 'accept', sfx: 'respond', text: 'Ừ.' },
        { expr: 'normal', sfx: 'twinkle', text: 'Ngươi thắng.' }
      ],
      loss: [
        { expr: 'serious', sfx: 'dot', text: 'Hết.' },
        { expr: 'normal', text: 'Về đi.' }
      ],
      draw: [
        { expr: 'shock', sfx: 'dot', text: '...Hòa.' },
        { expr: 'accept', text: 'Tạm được.' }
      ]
    }
  };

  const lastPickedIdx = Object.create(null);

  function getDialoguePack(botId) {
    return DIALOGUE[botId] || null;
  }

  function pickDialogue(botId, eventKey) {
    const pack = DIALOGUE[botId];
    if (!pack || !pack[eventKey]) return null;
    const arr = pack[eventKey];
    if (!Array.isArray(arr) || !arr.length) return null;
    if (eventKey === 'intro' || eventKey === 'win' || eventKey === 'loss') {
      return arr.slice();
    }
    const cacheKey = botId + ':' + eventKey;
    let idx = Math.floor(Math.random() * arr.length);
    if (arr.length > 1 && lastPickedIdx[cacheKey] === idx) {
      idx = (idx + 1) % arr.length;
    }
    lastPickedIdx[cacheKey] = idx;
    return [arr[idx]];
  }

  function getLineSfxKey(line) {
    if (!line) return '';
    if (line.sfx && SFX_KEYS[line.sfx]) return line.sfx;
    const e = String(line.expr || 'normal').toLowerCase();
    return EMO_TO_SFX[e] || 'respond';
  }

  // Khởi tạo cache ngay khi tải file
  refreshAssetIndex();

  global.HinaChessRank = {
    ICON_BASE: ICON_BASE,
    SFX_BASE: SFX_BASE,
    MUSIC_BASE: MUSIC_BASE,
    MUSIC_RELEASE_BASE: MUSIC_RELEASE_BASE,
    DEFAULT_ELO: DEFAULT_ELO,
    MIN_ELO: MIN_ELO,
    RANKS: RANKS,
    BOTS: BOTS,
    EXPRESSIONS: EXPRESSIONS,
    SFX_KEYS: SFX_KEYS,
    EMO_TO_SFX: EMO_TO_SFX,
    DIALOGUE: DIALOGUE,
    refreshAssetIndex: refreshAssetIndex,
    resolveIconUrl: resolveIconUrl,
    resolveExprUrl: resolveExprUrl,
    getBotExpressions: getBotExpressions,
    getBotIntroMeta: getBotIntroMeta,
    resolveSfxUrl: resolveSfxUrl,
    resolveBgmUrl: resolveBgmUrl,
    getMusicReleaseBase: getMusicReleaseBase,
    getBotMusicUrl: getBotMusicUrl,
    getBotRemoteMusicUrl: getBotRemoteMusicUrl,
    hasBotMusic: hasBotMusic,
    getMissingBotsMusic: getMissingBotsMusic,
    requestBotMusicDownload: requestBotMusicDownload,
    getRankById: getRankById,
    getRankByElo: getRankByElo,
    getBotById: getBotById,
    isBotUnlocked: isBotUnlocked,
    getKFactor: getKFactor,
    computeEloDelta: computeEloDelta,
    getDialoguePack: getDialoguePack,
    pickDialogue: pickDialogue,
    getLineSfxKey: getLineSfxKey
  };
})(window);
