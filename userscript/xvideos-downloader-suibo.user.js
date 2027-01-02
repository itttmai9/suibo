// ==UserScript==
// @name         XVideos 增强
// @namespace    local.xvideos.downloader
// @version      3.9.79
// @description  批量/单个下载转随播（批量可忽略几年前的旧视频）；分类/作者屏蔽、隐藏作者、RED/顶栏/菜单屏蔽；标签翻译；封面预览、跨站多重重复检测/已下载同步/待下标记、收藏作者；设置导入导出
// @author       itttmai
// @match        *://*.xvideos.com/*
// @match        *://xvideos.com/*
// @run-at       document-idle
// @grant        GM_download
// @grant        GM_xmlhttpRequest
// @grant        GM_notification
// @grant        unsafeWindow
// @connect      *
// @updateURL    https://raw.githubusercontent.com/itttmai9/suibo/main/userscript/xvideos-downloader-suibo.user.js
// @downloadURL  https://raw.githubusercontent.com/itttmai9/suibo/main/userscript/xvideos-downloader-suibo.user.js
// ==/UserScript==

(function () {
  'use strict';

  // 同一页面只跑一份：随播内置脚本和用户自己导入的脚本同时开着时，
  // 两份会互相抢着改封面和屏蔽，表现就是时生效时不生效。
  var xvdlOwnerToken = Math.random().toString(36).slice(2) + Date.now().toString(36);
  try {
    var xvdlPrev = parseInt(document.documentElement.dataset.xvdlLoaded || '0', 10);
    // 心跳每 2.5 秒刷新这个时间戳：还活着就别重复跑；上一份中途
    // 出错死掉（心跳停了超过 6 秒）时允许重新注入恢复，不被守卫挡死。
    // 未来时间戳（时钟跳变/别的脚本乱写）不算活着，否则会挡死很久。
    var xvdlAge = Date.now() - xvdlPrev;
    if (xvdlPrev && xvdlAge >= 0 && xvdlAge < 6000) return;
    document.documentElement.dataset.xvdlLoaded = String(Date.now());
    document.documentElement.dataset.xvdlOwner = xvdlOwnerToken;
  } catch (e) {}

  /* ================= 通用小工具 ================= */

  function cleanUrl(u) {
    if (!u || typeof u !== 'string') return '';
    u = u.trim().replace(/\\\//g, '/').replace(/\\u0026/gi, '&').replace(/&amp;/g, '&');
    if (u.startsWith('//')) u = 'https:' + u;
    return /^https?:\/\//i.test(u) ? u : '';
  }

  function sanitize(name, max) {
    return String(name || '')
      .replace(/[\\/:*?"<>|]/g, '_')
      .replace(/\s+/g, ' ')
      .trim()
      .slice(0, max || 100) || 'video';
  }

  function sleep(ms) { return new Promise(function (r) { setTimeout(r, ms); }); }

  // 分段保护：某一步出错只跳过这一步，不连累后面的封面控件和标记
  var xvWarned = {};
  function safe(fn, label) {
    try { return fn(); } catch (e) {
      if (label && !xvWarned[label]) {
        xvWarned[label] = 1;
        try { console.warn('[随播脚本] ' + label + ' 出错，已跳过', e); } catch (err) {}
      }
      return undefined;
    }
  }

  function fetchText(url, noStore) {
    var ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
    var timer = ctrl ? setTimeout(function () { ctrl.abort(); }, 20000) : null;
    return fetch(url, { credentials: 'include', signal: ctrl ? ctrl.signal : undefined,
      cache: noStore ? 'no-store' : undefined,
      headers: { 'Accept': 'text/html,application/json' } })
      .then(function (res) {
        if (!res.ok) { var e = new Error('HTTP ' + res.status); e.status = res.status; throw e; }
        return res.text(); // 超时计时到正文读完才清：只清在响应头会让正文挂起时永不结束
      }).then(function (t) { if (timer) clearTimeout(timer); return t; })
      .catch(function (e) { if (timer) clearTimeout(timer); throw e; });
  }
  function scanErrorReason(e) {
    var st = e && e.status;
    if (st === 429 || st === 403) return '网站限流了（请求太密被拦），等一会儿再重试';
    if (st === 401) return '可能要先登录才能扫';
    if (st) return '网站返回了错误 ' + st;
    if (e && e.name === 'AbortError') return '请求超时，网络太慢';
    if (e && e.message === 'not-json') return '网站返回的不是视频列表，可能被验证页拦了，刷新页面过一下验证再试';
    return '网络连不上，检查网络或代理后重试';
  }

  /* ================= 判断当前是什么页面 ================= */

  var path = location.pathname.replace(/\/+$/, '') || '/';
  var isVideoPage = /^\/video\.?[a-z0-9]+/i.test(path);

  var AUTHOR_PREFIX = /^\/(profiles|channels|amateur-channels|pornstar-channels|model-channels|pornstars|models|amateurs)\/([^/]+)/i;
  var RESERVED = ['new', 'best', 'tags', 'categories', 'channels', 'profiles', 'pornstars',
    'models', 'amateurs', 'verified-videos', 'search', 'account', 'upload', 'login',
    'signup', 'favorite', 'c', 'lang', 'gay', 'trans', 'red', 'premium', 'pornstar-channels', 'amateur-channels', 'model-channels',
    'live', 'games', 'dating', 'favorites', 'favourites', 'history', 'playlists',
    'playlist', 'videos', 'photos', 'community', 'forum', 'help', 'support',
    'terms', 'privacy', 'dmca', 'advertising', 'partners', 'api', 'rss',
    'sitemap', 'settings', 'notifications', 'messages', 'inbox',
    'subscriptions', 'watch-later', 'liked', 'downloads', 'collections',
    'albums', 'galleries', 'cam', 'cams', 'webcams', 'creators', 'verified',
    'profileslist', 'pornstars-index', 'channels-index', 'switch-sexual-orientation'];

  function authorInfo() {
    var m = path.match(AUTHOR_PREFIX);
    if (m) return { slug: decodeURIComponent(m[2]), base: location.origin + '/' + m[1] + '/' + m[2] };
    // 有些作者主页是 xvideos.com/作者名 这种短地址
    var seg = path.split('/').filter(Boolean);
    if (seg.length === 1 && RESERVED.indexOf(seg[0].toLowerCase()) === -1 && !isVideoPage) {
      var slug = decodeURIComponent(seg[0]);
      // 页面上有视频列表才认，避免在别的页面乱出按钮
      if (document.querySelector('a[href*="/video"]')) {
        return { slug: slug, base: location.origin + '/channels/' + seg[0], vanity: location.origin + '/' + seg[0] };
      }
    }
    return null;
  }

  var author = isVideoPage ? null : authorInfo();

  /* ================= 界面 ================= */

  var wrap, mainBtn, panel, blockBtn;
  var panelMode = 'other';
  var settingsTab = 'block'; // 屏蔽设置 B 式标签页：block/mark/filter/list，刷新后留在当前页
  var downloadPanelNodes = null;
  var state = 'idle'; // idle / scanning / ready / downloading / paused / done
  var allVideos = [];    // 作者全部视频 [{id, url, title, thumb, duration}]
  var lastScanStats = null; // 上次扫描的对账信息（接口总数/重复/失败页/补齐数）
  var queue = [];        // 本次要下载的（勾选出来的）
  var failed = [];
  var doneCount = 0, skipCount = 0, currentIndex = 0, handedCount = 0;
  var pauseAfterCurrent = false, stopRequested = false;
  var currentDownload = null;
  var quality = 'high';
  // 清晰度选择：highest 最高 / 720 优先720p没有就1080p(再没有最高可用) / low 低清，记住选择
  function qualityChoice() {
    try {
      var q = localStorage.getItem('xvdl_quality');
      if (q === '720' || q === 'low' || q === 'highest') return q;
    } catch (e) {}
    return 'highest';
  }
  function saveQualityChoice(q) {
    try { localStorage.setItem('xvdl_quality', q); } catch (e) {}
  }
  function qualityTargetHeight(q) {
    return q === '720' ? 720 : (q === 'low' ? 360 : 0);
  }
  function urlHeightHint(url) {
    var m = String(url || '').match(/(2160|1440|1080|720|540|480|360|240)\s*p/i);
    return m ? parseInt(m[1], 10) : 0;
  }
  // 从候选直链里按清晰度挑：720 档优先不超过720的最高档，都超过选最低的更高档(通常1080)
  function pickQualityUrl(info, q) {
    if (!info) return '';
    if (q === 'low') return info.low || info.high || '';
    if (q !== '720') return info.high || info.low || '';
    var cands = [];
    (info.candidates || []).forEach(function (u) {
      if (u && cands.indexOf(u) === -1) cands.push(u);
    });
    if (info.high && cands.indexOf(info.high) === -1) cands.push(info.high);
    if (info.low && cands.indexOf(info.low) === -1) cands.push(info.low);
    var known = cands.map(function (u) { return { url: u, h: urlHeightHint(u) }; })
      .filter(function (c) { return c.h > 0; })
      .sort(function (a, b) { return a.h - b.h; });
    if (known.length) {
      var within = known.filter(function (c) { return c.h <= 720; });
      return within.length ? within[within.length - 1].url : known[0].url;
    }
    // 地址里看不出分辨率：站点高清直链一般不超过720，优先它，没有才低清
    return info.high || info.low || '';
  }
  // 720 候选只认同视频的直链：页面里混着相关视频的 mp4，
  // 全收进来会把别人的视频当 720 档下下来。同目录或同文件名前缀才算。
  function sameVideoCandidates(high, low, mp4s) {
    var bases = [high, low].filter(Boolean);
    if (!bases.length) return [];
    var keyOf = function (u) {
      try {
        var path = new URL(u).pathname;
        var dir = path.replace(/[^/]+$/, '');
        var stem = (path.split('/').pop() || '')
          .replace(/\.[a-z0-9]+$/i, '')
          .replace(/[-_.](2160|1440|1080|720|540|480|360|240)p?$/i, '')
          .replace(/[-_.](high|low|hd|sd)$/i, '');
        return { dir: dir, stem: stem };
      } catch (e) { return { dir: '', stem: '' }; }
    };
    var baseKeys = bases.map(keyOf);
    var out = [];
    bases.concat(mp4s || []).forEach(function (u) {
      if (!u || out.indexOf(u) !== -1) return;
      if (bases.indexOf(u) !== -1) { out.push(u); return; }
      var k = keyOf(u);
      var same = baseKeys.some(function (b) {
        return (b.dir && k.dir === b.dir) ||
          (b.stem && b.stem.length >= 6 && k.stem === b.stem);
      });
      if (same) out.push(u);
    });
    return out;
  }
  // 下载前大小预估：按时长 × 清晰度码率估，给区间不给假精确数。
  // 码率经验值（MB/分钟）：最高约 25、720p 约 15、低清约 8，
  // 实际随视频内容浮动，区间取 ±30%。
  function qualityPerMinuteMb(q) {
    return q === '720' ? 15 : (q === 'low' ? 8 : 25);
  }
  function qualityLabel(q) {
    return q === '720' ? '720p' : (q === 'low' ? '低清' : '最高');
  }
  function formatMb(mb) {
    if (!(mb > 0)) return '0 MB';
    return mb >= 1024 ? (mb / 1024).toFixed(1) + ' GB'
      : Math.max(1, Math.round(mb)) + ' MB';
  }
  // minutes 分钟在 q 清晰度下的预估文案，如「约 175–325 MB」
  function estimateSizeText(minutes, q) {
    if (!(minutes > 0)) return '';
    var mid = minutes * qualityPerMinuteMb(q);
    var lo = mid * 0.7;
    var hi = mid * 1.3;
    if (hi >= 1024) {
      return '约 ' + (lo / 1024).toFixed(1) + '–' + (hi / 1024).toFixed(1) + ' GB';
    }
    return '约 ' + Math.max(1, Math.round(lo)) + '–' + Math.round(hi) + ' MB';
  }
  function qualityRow(onChange, compact) {
    var cur = qualityChoice();
    var row = el('div', 'display:flex;align-items:center;gap:6px;margin-bottom:' +
      (compact ? '0' : '6px') + ';font-size:13px');
    row.appendChild(el('span', 'flex:none', '清晰度'));
    var btns = btnRow([['highest', '最高'], ['720', '720p'], ['low', '低清']].map(function (it) {
      var b = mkBtn(it[1], BTN + ';padding:' + (compact ? '6px' : '8px') + ' 6px;font-size:13px' +
        (cur === it[0] ? ';background:#2b7fff;font-weight:700' : ''), function () {
        saveQualityChoice(it[0]);
        Array.prototype.forEach.call(btns.children, function (n) {
          n.style.background = 'rgba(148,184,255,.14)';
          n.style.fontWeight = '';
        });
        b.style.background = '#2b7fff';
        b.style.fontWeight = '700';
        if (onChange) onChange(it[0]);
      });
      return b;
    }));
    btns.style.flex = '1';
    btns.style.marginTop = '0';
    row.appendChild(btns);
    return row;
  }

  function el(tag, css, text) {
    var e = document.createElement(tag);
    if (css) e.style.cssText = css;
    if (text != null) e.textContent = text;
    return e;
  }

  var BTN = 'border:0;border-radius:999px;padding:10px 14px;background:rgba(148,184,255,.14);' +
    'color:#fff;font-size:14px;cursor:pointer;text-align:center;-webkit-tap-highlight-color:transparent';
  var BTN_RED = BTN + ';background:#2b7fff;font-weight:700';

  function authorMainBtnText() {
    try {
      var partial = author ? loadScanPartial(authorSort()) : null;
      if (partial) {
        return '⬇ 继续上次扫描（已扫 ' + partial.videos.length + ' 个）';
      }
    } catch (e) {}
    return '⬇ 下载作者全部视频';
  }
  function buildUI() {
    if (!document.body) { setTimeout(buildUI, 300); return; }
    var oldWrap = document.getElementById('xv-dl-wrap');
    if (oldWrap) {
      // 外壳还在但按钮被网站重绘冲掉时，旧逻辑直接返回，脚本就像失效了
      if (oldWrap.querySelector('button')) return;
      oldWrap.remove();
    }
    mainBtn = null; blockBtn = null;
    panelMode = 'other'; // 新面板是空的，模式必须跟内容一致
    wrap = el('div', 'position:fixed;right:14px;bottom:calc(18px + env(safe-area-inset-bottom,0px));' +
      'z-index:2147483647;display:flex;flex-direction:column;align-items:flex-end;gap:8px;' +
      'font-family:system-ui,-apple-system,"PingFang SC","Microsoft YaHei",sans-serif');
    wrap.id = 'xv-dl-wrap';

    panel = el('div', 'display:none;position:relative;flex-direction:column;width:min(430px,calc(100vw - 24px));box-sizing:border-box;' +
      'background:rgba(15,23,38,.72) !important;backdrop-filter:blur(26px) saturate(160%);-webkit-backdrop-filter:blur(26px) saturate(160%);' +
      'border:1px solid rgba(255,255,255,.14);border-radius:32px;' +
      'padding:20px;color:#f2f6fc;box-shadow:0 24px 64px rgba(0,0,0,.55),inset 0 1px 0 rgba(255,255,255,.10);font-size:14px;line-height:1.55');
    wrap.appendChild(panel);

    blockBtn = el('button', 'border:1px solid rgba(120,170,255,.4);border-radius:999px;padding:7px 12px;' +
      'background:rgba(10,18,32,.78);backdrop-filter:blur(10px);-webkit-backdrop-filter:blur(10px);' +
      'color:#fff;font-size:12px;cursor:pointer;box-shadow:0 4px 16px rgba(0,0,0,.4);' +
      '-webkit-tap-highlight-color:transparent', '屏蔽设置');
    blockBtn.addEventListener('click', openBlockSettings);
    wrap.appendChild(blockBtn);

    if (isVideoPage || author) {
      mainBtn = el('button', 'border:0;border-radius:999px;padding:10px 16px;background:rgba(43,127,255,.94);color:#fff;' +
        'font-size:14px;font-weight:700;cursor:pointer;box-shadow:0 6px 22px rgba(0,0,0,.45);' +
        '-webkit-tap-highlight-color:transparent',
        isVideoPage ? '⬇ 下载这个视频' : authorMainBtnText());
      mainBtn.addEventListener('click', onMainClick);
      wrap.appendChild(mainBtn);
    }
    document.body.appendChild(wrap);
    applyBlocking();
  }

  function fitPanel() {
    // 面板高度按 visualViewport 算（键盘弹出时自动变矮），只扣底部悬浮按钮和安全区
    var h = window.visualViewport ? window.visualViewport.height : window.innerHeight;
    var avail = Math.max(280, h - 112);
    panel.style.maxHeight = avail + 'px';
    panel.style.height = panelMode === 'select' ? avail + 'px' : '';
    // 列表保底规则（写死）：正常屏高列表至少 35vh（约 4 条）；
    // 极矮（键盘弹出等）时保底让位于底部按钮不被切，顶部区先收缩滚动。
    var listMin = Math.min(Math.round(h * 0.35), Math.max(48, avail - 262));
    panel.style.setProperty('--xv-list-min', listMin + 'px');
  }
  function showPanel(htmlNodes, mode) {
    panelMode = mode || 'other';
    panel.innerHTML = '';
    htmlNodes.forEach(function (n) { panel.appendChild(n); });
    fitPanel();
    panel.style.overflowY = panelMode === 'settings' ? 'auto' : 'hidden';
    panel.style.overflowX = 'hidden';
    if (panelMode === 'settings') {
      Array.prototype.forEach.call(panel.children, function (child) {
        child.style.flexShrink = '0';
      });
    }
    if (panelMode === 'select') {
      // 固定三段：顶部控制区 / 中间列表（flex 占满）/ 底部统计按钮；抽屉绝对定位覆盖
      Array.prototype.forEach.call(panel.children, function (child) {
        if (child.dataset && child.dataset.xvList) {
          child.style.flex = '1 1 auto';
        } else if (child.dataset && child.dataset.xvDrawer) {
          // 覆盖式抽屉，不参与排版，展开不挤列表
        } else if (child.dataset && child.dataset.xvTop) {
          child.style.flex = '0 0 auto';
        } else {
          child.style.flex = '0 0 auto';
        }
      });
    }
    panel.style.display = 'flex';
  }
  if (window.visualViewport) {
    window.visualViewport.addEventListener('resize', function () {
      if (panel && panel.style.display !== 'none') fitPanel();
    });
  }
  function hidePanel() { panel.style.display = 'none'; }
  function line(text, bold) {
    return el('div', 'margin:0 0 8px' + (bold ? ';font-weight:700;font-size:15px' : ''), text);
  }
  function btnRow(buttons) {
    var row = el('div', 'display:flex;gap:8px;flex-wrap:wrap;margin-top:10px');
    buttons.forEach(function (b) { b.style.flex = '1 1 auto'; row.appendChild(b); });
    return row;
  }
  function mkBtn(text, css, fn) {
    var b = el('button', css || BTN, text);
    b.addEventListener('click', fn);
    return b;
  }

  /* ================= 屏蔽 AI / 动漫 ================= */

  // 设置缓存：以前每张卡片判定都重新读+解析一遍设置（几十张卡=几十次），
  // 是卡顿和屏蔽延迟的主因。按原始字符串缓存，保存时失效。
  var blockSettingsCache = null, blockSettingsRaw = null, settingsVersion = 0;
  var blockSettingsSavedRaw = null, blockSettingsSavedSnap = null, saveFailToastAt = 0;
  function blockSettings() {
    var rawNow = null;
    try { rawNow = localStorage.getItem('xvdl_block'); } catch (e) {}
    if (blockSettingsCache && rawNow === blockSettingsRaw) return blockSettingsCache;
    var s = { ai: true, anime: true, ads: true, elderly: true, fat: true, ebony: true, watchedMark: true, downloadedMark: true, dedupe: true, translate: true,
      onlyFav: false, hideDownloaded: true, hidePending: false, showHiddenAuthors: false, durationFilter: 'all',
      playerMemory: true, resume: true, maxQuality: true,
      infiniteScroll: true, onlyHD: false, onlyNew: false,
      viewsFilter: 'all', sortMode: 'default',
      onlyMode: false, categoryBlock: true, blockRed: true, blockCensored: false, hidePromoBar: true, hideMenuExtras: true, categorySyncV2: true,
      categories: ['ai', 'bbw', 'black_woman'], customCategories: [],
      onlyWords: ['白虎', 'shaved', 'bald', 'smooth', 'hairless', '无毛', '光滑'],
      custom: [] };
    try {
      var saved = JSON.parse(rawNow || '{}');
      if (typeof saved.ai === 'boolean') s.ai = saved.ai;
      if (typeof saved.anime === 'boolean') s.anime = saved.anime;
      if (typeof saved.ads === 'boolean') s.ads = saved.ads;
      if (typeof saved.elderly === 'boolean') s.elderly = saved.elderly;
      if (typeof saved.fat === 'boolean') s.fat = saved.fat;
      if (typeof saved.ebony === 'boolean') s.ebony = saved.ebony;
      ['watchedMark', 'downloadedMark', 'dedupe', 'translate', 'onlyFav',
       'playerMemory', 'resume', 'maxQuality',
       'infiniteScroll', 'onlyHD', 'onlyNew', 'hideDownloaded', 'hidePending', 'showHiddenAuthors', 'categoryBlock', 'blockRed', 'blockCensored', 'hidePromoBar', 'hideMenuExtras'].forEach(function (key) {
        if (typeof saved[key] === 'boolean') s[key] = saved[key];
      });
      if (typeof saved.durationFilter === 'string') s.durationFilter = saved.durationFilter;
      if (typeof saved.viewsFilter === 'string') s.viewsFilter = saved.viewsFilter;
      if (typeof saved.sortMode === 'string') s.sortMode = saved.sortMode;
      if (typeof saved.onlyMode === 'boolean') s.onlyMode = saved.onlyMode;
      if (Array.isArray(saved.onlyWords)) s.onlyWords = saved.onlyWords; // 空数组是用户清空的，别恢复默认词
      if (Array.isArray(saved.custom)) s.custom = saved.custom;
      if (typeof saved.categoryBlock === 'boolean') s.categoryBlock = saved.categoryBlock;
      if (Array.isArray(saved.categories)) s.categories = saved.categories;
      if (Array.isArray(saved.customCategories)) s.customCategories = saved.customCategories;
      // AI/肥胖/黑人与分类屏蔽是同一件事，只保留分类里的一个开关：
      // 旧版单独开关开着的，自动并进分类选择；之后标题判断跟分类选择同步。
      var syncMap = { ai: 'ai', bbw: 'fat', black_woman: 'ebony' };
      if (!saved.categorySyncV2) {
        Object.keys(syncMap).forEach(function (slug) {
          if (s[syncMap[slug]] && (s.categories || []).indexOf(slug) === -1) {
            s.categories = (s.categories || []).concat([slug]);
          }
        });
        s.categorySyncV2 = true;
      }
      // 标签屏蔽已删除：旧名单里是真分类名的并入分类，纯标签直接清掉
      var catsChanged = sanitizeCategorySettings(s);
      if (catsChanged || !saved.categorySyncV2) {
        try { localStorage.setItem('xvdl_block', JSON.stringify(s)); } catch (e2) {}
      }
    } catch (e) {}
    blockSettingsCache = s;
    try { blockSettingsRaw = localStorage.getItem('xvdl_block'); } catch (e) { blockSettingsRaw = rawNow; }
    // 记一份已落盘的快照：保存失败时靠它回滚缓存（调用方改的是缓存对象本身）
    blockSettingsSavedRaw = blockSettingsRaw;
    try { blockSettingsSavedSnap = JSON.parse(JSON.stringify(s)); } catch (e) { blockSettingsSavedSnap = null; }
    return s;
  }
  function saveBlockSettings(s) {
    try {
      var raw = JSON.stringify(s);
      localStorage.setItem('xvdl_block', raw);
      blockSettingsCache = s; blockSettingsRaw = raw; settingsVersion++;
      blockSettingsSavedRaw = raw;
      try { blockSettingsSavedSnap = JSON.parse(raw); } catch (e2) {}
      return true;
    } catch (e) {
      // 保存失败回滚缓存到上次落盘的样子，不然界面看着改了、刷新就变回去还不自知
      if (blockSettingsSavedSnap) {
        try { blockSettingsCache = JSON.parse(JSON.stringify(blockSettingsSavedSnap)); }
        catch (e3) { blockSettingsCache = null; }
        blockSettingsRaw = blockSettingsSavedRaw;
      } else {
        blockSettingsCache = null; blockSettingsRaw = null;
      }
      settingsVersion++;
      if (Date.now() - saveFailToastAt > 4000) {
        saveFailToastAt = Date.now();
        try { showToast('保存失败，存储满了，这次修改没存上'); } catch (e4) {}
      }
      return false;
    }
  }

  // 判断一个视频是不是 AI / 动漫：看标题、链接、作者名里的词
  var CLASSIFY_WORDS = null;
  function classifyVideo(text) {
    if (!CLASSIFY_WORDS) CLASSIFY_WORDS = buildClassifyWords();
    var aiWords = CLASSIFY_WORDS.ai, animeWords = CLASSIFY_WORDS.anime,
      elderlyWords = CLASSIFY_WORDS.elderly, fatWords = CLASSIFY_WORDS.fat,
      ebonyWords = CLASSIFY_WORDS.ebony;
    return classifyVideoBody(text, aiWords, animeWords, elderlyWords, fatWords, ebonyWords);
  }
  function buildClassifyWords() {
    var aiWords = ['deepfake', 'deep fake', 'faceswap', 'face swap', 'ai generated',
      'generated by ai', 'generated with ai', 'stable diffusion', 'midjourney',
      'ai art', 'ai porn', 'ai model', 'ai girl', 'ai woman', 'ai babe',
      'ai girlfriend', 'ai companion', 'ai influencer', 'virtual influencer',
      'virtual girlfriend', 'cgi girl', 'ai生成', '人工智能', '换脸', 'ai女友', '虚拟人'];
    var animeWords = ['hentai', 'anime', 'cartoon', 'animated', 'animation',
      '动漫', '动画', '二次元', '里番', '卡通', '同人', 'mmd', 'sfm', 'blender'];
    var elderlyWords = ['granny', 'grandma', 'grandmother', 'grandpa', 'grandfather',
      'old lady', 'old woman', 'old man', 'elderly', 'senior citizen',
      '老奶奶', '老太太', '老年人', '老妇', '老头', '大妈', 'おばあちゃん'];
    var fatWords = ['bbw', 'ssbbw', 'obese', 'obesity', 'chubby', 'plump',
      'plus size', '肥婆', '胖妹', '胖女人', '肥胖', '肥猪', '大码女', '胖妞', 'ぽっちゃり', 'デブ'];
    var ebonyWords = ['ebony', 'black girl', 'black woman', 'black female', 'black babe',
      'black teen', 'black lady', 'african girl', 'african woman', 'african queen',
      'chocolate girl', 'chocolate woman', 'dark skin', 'darkskin',
      '黑人', '黑妹', '非洲女', '黑珍珠'];
    return { ai: aiWords, anime: animeWords, elderly: elderlyWords,
      fat: fatWords, ebony: ebonyWords };
  }
  function classifyVideoBody(text, aiWords, animeWords, elderlyWords, fatWords, ebonyWords) {
    var t = ' ' + String(text || '').toLowerCase().replace(/[_-]+/g, ' ') + ' ';
    var i;
    var bs = blockSettings();
    // 自定义词是用户明确屏蔽，先判：不能被 AI/动漫等分类 kind 挡住，
    // 否则已看/待下豁免分类时会把自定义词命中的也放出来
    var custom = bs.custom;
    for (i = 0; i < custom.length; i++) {
      if (!custom[i]) continue;
      var cw = String(custom[i]).toLowerCase().replace(/[_-]+/g, ' ').trim();
      if (!cw) continue;
      if (/^[a-z0-9 ]+$/.test(cw)) {
        // 英文词按词边界判：屏蔽 ass 不能把 class / massage 一起藏了
        var esc = cw.replace(/[.*+?^${}()|[\]\\]/g, '\\$&').replace(/ +/g, '\\s+');
        if (new RegExp('(^|[^a-z0-9])' + esc + '([^a-z0-9]|$)').test(t)) return 'custom';
      } else if (t.indexOf(cw) !== -1) return 'custom';
    }
    // 逐项查开关：关了 AI 还开着动漫时，标题里两个词都有也要判动漫，
    // 不能先命中关掉的那项就把后面的判定全挡住。
    // AI/肥胖/黑人跟分类是同一个开关，还受分类总开关管。
    if (bs.ai && bs.categoryBlock) {
      for (i = 0; i < aiWords.length; i++) if (t.indexOf(aiWords[i]) !== -1) return 'ai';
      // 单独的 ai 这个词（maid、thai 这种不算）
      if (/[^a-z]a\.?i\.?[^a-z]/.test(t)) return 'ai';
    }
    if (bs.anime) {
      for (i = 0; i < animeWords.length; i++) if (t.indexOf(animeWords[i]) !== -1) return 'anime';
      if (/[^a-z0-9]3d[^a-z0-9]/.test(t)) return 'anime';
    }
    if (bs.elderly) {
      for (i = 0; i < elderlyWords.length; i++) if (t.indexOf(elderlyWords[i]) !== -1) return 'elderly';
      // 60 岁以上写在标题里的（70 year old / 65yo / 七十岁）
      if (/[^0-9](6[0-9]|7[0-9]|8[0-9]|9[0-9])\s*(yo|y o|year old|years old|岁|歳)/.test(t)) return 'elderly';
      if (/(六十|七十|八十|九十)[多几]?岁/.test(t)) return 'elderly';
      // 不认裸 old：old school / 18 years old 全是误伤，老年靠上面的词和年龄
    }
    if (bs.fat && bs.categoryBlock) {
      for (i = 0; i < fatWords.length; i++) if (t.indexOf(fatWords[i]) !== -1) return 'fat';
      if (/[^a-z]fat(ty|tie)?[^a-z]/.test(t)) return 'fat';
    }
    if (bs.ebony && bs.categoryBlock) {
      for (i = 0; i < ebonyWords.length; i++) if (t.indexOf(ebonyWords[i]) !== -1) return 'ebony';
      if (/[^a-z]afro[^a-z]/.test(t)) return 'ebony';
    }
    if (bs.categoryBlock) {
      var selCats = (bs.categories || []).map(normCategory);
      // 取向分区不在 /c/ 分类里，标题里写了的先按词判，分类查询再补
      var partitionWords = {
        transsexual: ['shemale', 'transsexual', 'transgender', 'tranny',
          'ladyboy', 'futanari', '变性', '跨性别'],
        gay: ['homosexual', '男同', '同性恋', '基佬']
      };
      for (var pk in partitionWords) {
        if (selCats.indexOf(pk) === -1) continue;
        var words = partitionWords[pk];
        for (i = 0; i < words.length; i++) {
          if (t.indexOf(words[i]) !== -1) return 'category';
        }
      }
      if (selCats.indexOf('gay') !== -1 && /[^a-z]gay[^a-z]/.test(t)) return 'category';
    }
    if (bs.blockCensored && isCensoredText(t)) return 'censored';
    return null;
  }


  // 网站分类（链接 /c/名字-编号，视频页内嵌 categories 字段用小写下划线名；
  // 2027-01-02 与首页菜单逐个核对：38 个 /c/ 分类与脚本一一对应，
  // 「变性」/trans、「男同」/gay 是取向分区不在 /c/ 里，之前漏了所以屏蔽不了；
  // 语言 /lang/*、标签 /tags/* 不是内容分类，不参与屏蔽判定）
  var SITE_CATEGORIES = [
    ['arab','阿拉伯'],['transsexual','变性'],['gay','男同'],['mature','成熟'],['cuckold','出轨背叛'],['femdom','调教'],
    ['anal','肛交'],['brunette','褐发'],['black_woman','黑人'],['redhead','红发'],
    ['fucked_up_family','家庭乱搞'],['blonde','金发'],['big_cock','巨屌'],['big_tits','巨乳'],
    ['big_ass','巨臀'],['blowjob','口交'],['latina','拉丁裔'],['milf','辣妈'],
    ['gapes','裂开'],['ass','美臀'],['lesbian','女同'],['bbw','肥胖'],
    ['squirting','喷出'],['fisting','拳交'],['gangbang','群交'],['teen','少女'],
    ['cumshot','射颜'],['cam_porn','摄像头'],['bi_sexual','双性恋'],['stockings','丝袜'],
    ['oiled','涂油'],['lingerie','性感内衣'],['asian_woman','亚洲'],['amateur','业余'],
    ['interracial','异族'],['indian','印度'],['creampie','中出'],
    ['solo_and_masturbation','自慰'],['ai','AI'],['asmr','ASMR']
  ];
  // 变性分区在视频页 categories 字段/标题里可能写作 shemale 等别名，统一归一
  var CATEGORY_ALIASES = {
    transsexual: ['shemale', 'transgender', 'trans', 'tranny', 'ladyboy', 'futanari'],
    gay: ['homosexual', 'gay_porn']
  };
  function normCategory(x) {
    var n = String(x || '').trim().toLowerCase().replace(/[\s-]+/g, '_');
    if (n === '变性' || n === '變性' || n === '跨性别' || n === '跨性別') return 'transsexual';
    if (n === '男同' || n === '同性恋' || n === '同性戀') return 'gay';
    for (var k in CATEGORY_ALIASES) {
      if (CATEGORY_ALIASES[k].indexOf(n) !== -1) return k;
    }
    return n;
  }
  function siteCategorySlugSet() {
    return new Set((SITE_CATEGORIES || []).map(function (item) { return item[0]; }));
  }
  // 只留网站真分类：旧版自定义/标签名单里与分类同名的并入，
  // 纯标签（按摩、cosplay 等）不再屏蔽。返回是否改动过。
  function sanitizeCategorySettings(settings) {
    var site = siteCategorySlugSet();
    var before = JSON.stringify([settings.categories || [],
      settings.customCategories || []]);
    var merged = [];
    (settings.categories || []).concat(settings.customCategories || [])
      .forEach(function (c) {
        var n = normCategory(c);
        if (site.has(n) && merged.indexOf(n) === -1) merged.push(n);
      });
    settings.categories = merged;
    settings.customCategories = [];
    settings.ai = merged.indexOf('ai') !== -1;
    settings.fat = merged.indexOf('bbw') !== -1;
    settings.ebony = merged.indexOf('black_woman') !== -1;
    return before !== JSON.stringify([settings.categories,
      settings.customCategories]);
  }
  function blockedCategorySet(settings) {
    var set = new Set();
    var site = siteCategorySlugSet();
    (settings.categories || []).forEach(function (c) {
      var n = normCategory(c);
      if (!site.has(n)) return;
      set.add(n);
      (CATEGORY_ALIASES[n] || []).forEach(function (a) { set.add(a); });
    });
    return set;
  }
  // 首页卡片本身不带分类（实测只有 id/eid/作者/标题），分类在视频页
  // 内嵌数据里（"categories":"asian_woman,milf,..."，约前 25KB 处）。
  // 后台逐个查、流式读到分类就停，结果按视频 id 缓存，下次秒判。
  var catCache = null;
  function loadCatCache() {
    if (catCache) return catCache;
    try { localStorage.removeItem('xvdl_video_cats4'); } catch (e0) {}
    try { catCache = JSON.parse(localStorage.getItem('xvdl_video_cats5') || '{}'); }
    catch (e) { catCache = {}; }
    if (!catCache || typeof catCache !== 'object' || Array.isArray(catCache)) catCache = {};
    return catCache;
  }
  var catSaveTimer = null;
  function saveCatCacheSoon() {
    if (catSaveTimer) return;
    catSaveTimer = setTimeout(function () { catSaveTimer = null; saveCatCache(); }, 1200);
  }
  try { window.addEventListener('pagehide', function () { if (catCache) saveCatCache(); }); } catch (e) {}
  function saveCatCache() {
    var keys = Object.keys(catCache);
    if (keys.length > 2000) {
      keys.slice(0, keys.length - 2000).forEach(function (k) { delete catCache[k]; });
    }
    try { localStorage.setItem('xvdl_video_cats5', JSON.stringify(catCache)); }
    catch (e) {
      // 存满了清掉一半再试，实在不行只用内存缓存
      var ks = Object.keys(catCache);
      ks.slice(0, Math.floor(ks.length / 2)).forEach(function (k) { delete catCache[k]; });
      try { localStorage.setItem('xvdl_video_cats5', JSON.stringify(catCache)); } catch (e2) {}
    }
  }
  function parseCategoriesFromHtml(html, complete) {
    var text = String(html || '');
    var m = text.match(/"categories"\s*:\s*"([^"]*)"/) ||
      text.match(/wpn_categories\s*=\s*"([^"]*)"/);
    if (!m) return null;
    // 只认 categories 真分类：keywords 是标题拆词、video-tags-list
    // 是标签，都不参与屏蔽判定（标签沾边就藏会误伤大量正常视频）。
    return Array.from(new Set(m[1].split(',').map(normCategory).filter(Boolean)));
  }
  // 有码识别：标题/分类里写了有码、马赛克、censored（uncensored
  // 是无码，不能误伤）。没写明的查不出来，只能靠这些标志。
  function isCensoredText(text) {
    var t = ' ' + String(text || '').toLowerCase().replace(/[_-]+/g, ' ') + ' ';
    if (t.indexOf('有码') !== -1 || t.indexOf('有碼') !== -1 ||
        t.indexOf('马赛克') !== -1 || t.indexOf('馬賽克') !== -1 ||
        t.indexOf('mosaic') !== -1) return true;
    if (/[^a-z]censored[^a-z]/.test(t) &&
        t.indexOf('uncensored') === -1 && t.indexOf('无码') === -1 &&
        t.indexOf('無碼') === -1) return true;
    return false;
  }
  var catQueue = [], catQueued = new Set(), catActive = 0;
  var catFailUntil = new Map(); // 查失败的负缓存退避，别每次重判都重新排队打网站
  function catCheckWanted() {
    var bs = blockSettings();
    return !!(bs.categoryBlock && bs.categories.length) ||
      bs.blockCensored;
  }
  function queueCategoryCheck(id, pageUrl, prio) {
    if (!id || catQueued.has(id) || loadCatCache()[id]) return;
    if (!catCheckWanted()) return;
    var until = catFailUntil.get(id) || 0;
    if (until > Date.now()) return;
    catQueued.add(id);
    // 离视口近的先查：屏蔽多时队列里几百张，按排队顺序查的话
    // 眼前这屏要等很久才判完，补页也跟着慢
    var job = { id: id, url: pageUrl, prio: prio == null ? 1e9 : prio };
    var at = catQueue.length;
    while (at > 0 && catQueue[at - 1].prio > job.prio) at--;
    catQueue.splice(at, 0, job);
    pumpCategoryQueue();
  }
  function pumpCategoryQueue() {
    while (catActive < 10 && catQueue.length) { // 并发 6->10，屏蔽多时分类判定跟得上补页
      var job = catQueue.shift();
      if (!catCheckWanted()) { catQueued.delete(job.id); continue; }
      catActive++;
      (function (job) {
        var settled = false;
        var finish = function (cats) {
          if (settled) return;
          settled = true;
          catActive--;
          if (cats) {
            catQueued.delete(job.id);
            catFailUntil.delete(job.id);
            loadCatCache()[job.id] = cats;
            saveCatCacheSoon();
            // 只有查出命中屏蔽/有码才需要立刻重判整页；没命中的卡片
            // 本来就显示着，不用为它全页重扫（以前每个结果都重扫）
            var bs = blockSettings();
            var blocked = bs.categoryBlock ? blockedCategorySet(bs) : null;
            if ((blocked && cats.some(function (c) { return blocked.has(c); })) ||
                (bs.blockCensored && isCensoredText(cats.join(' ')))) {
              scheduleApplyBlocking();
            }
          } else if ((job.tries = (job.tries || 0) + 1) < 3) {
            // 重试期间保留 catQueued 占位，不然重判又排一份进来重复查
            setTimeout(function () {
              catQueue.push(job); pumpCategoryQueue();
            }, 700 * job.tries); // 重试间隔缩短，别一张卡拖住整屏判定
          } else {
            catQueued.delete(job.id);
            // 负缓存退避 10 分钟起，连续失败越久（上限 1 小时）
            var fails = (job.fails = (job.fails || 0) + 1);
            catFailUntil.set(job.id,
              Date.now() + Math.min(3600000, 600000 * fails));
          }
          pumpCategoryQueue();
        };
        fetchVideoCategories(job.url).then(finish, function () { finish(null); });
      })(job);
    }
  }
  function fetchVideoCategories(url) {
    var ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
    var timer = ctrl ? setTimeout(function () { ctrl.abort(); }, 15000) : null;
    var clearTimer = function () { if (timer) { clearTimeout(timer); timer = null; } };
    return fetch(url, { credentials: 'same-origin',
      signal: ctrl ? ctrl.signal : undefined }).then(function (resp) {
      if (!resp.ok) { clearTimer(); return null; }
      if (!resp.body || !resp.body.getReader) {
        return resp.text().then(function (h) {
          clearTimer();
          return parseCategoriesFromHtml(h, true);
        });
      }
      var reader = resp.body.getReader();
      var decoder = new TextDecoder();
      var buf = '';
      function step() {
        return reader.read().then(function (r) {
          if (r.done) { clearTimer(); return parseCategoriesFromHtml(buf, true); }
          buf += decoder.decode(r.value, { stream: true });
          var cats = parseCategoriesFromHtml(buf);
          if (cats) {
            clearTimer();
            try { reader.cancel(); } catch (e) {}
            return cats;
          }
          if (buf.length > 262144) {
            clearTimer();
            try { reader.cancel(); } catch (e) {}
            // 读了 256KB 还没找到 categories：返回 null 不缓存，
            // 宁可退避后重查，也不能把不完整结果永久缓存住
            return parseCategoriesFromHtml(buf, false);
          }
          return step();
        });
      }
      return step();
    }).catch(function (e) { clearTimer(); throw e; });
  }
  function isBlockedKind(kind) {
    if (!kind) return false;
    var s = blockSettings();
    if (kind === 'ai') return s.ai && s.categoryBlock;
    if (kind === 'anime') return s.anime;
    if (kind === 'elderly') return s.elderly;
    if (kind === 'fat') return s.fat && s.categoryBlock;
    if (kind === 'ebony') return s.ebony && s.categoryBlock;
    if (kind === 'author' || kind === 'category' || kind === 'red' || kind === 'censored') return true;
    if (kind === 'duration' || kind === 'dup' || kind === 'notfav') return true;
    if (kind === 'quality' || kind === 'views' || kind === 'old') return true;
    if (kind === 'downloaded') return true;
    return true; // 自定义词一直生效
  }

  // 已看/待下只能豁免分类和筛选类 kind；作者屏蔽、RED、
  // 自定义词、隐藏已下载、重复是明确屏蔽，优先级更高，不豁免
  function isExemptibleKind(kind) {
    switch (kind) {
      case 'ai': case 'anime': case 'elderly': case 'fat': case 'ebony':
      case 'category': case 'censored':
      case 'notfav': case 'duration': case 'quality': case 'views':
      case 'old': case 'only':
        return true;
      default:
        return false;
    }
  }

  function matchesOnlyWords(text) {
    var s = blockSettings();
    if (!s.onlyMode || !s.onlyWords.length) return true;
    var t = String(text || '').toLowerCase().replace(/[_-]+/g, ' ');
    return s.onlyWords.some(function (w) {
      return w && t.indexOf(String(w).toLowerCase()) !== -1;
    });
  }

  function ensureHideCss() {
    if (document.getElementById('xvdl-hide-css')) return;
    var style = document.createElement('style');
    style.id = 'xvdl-hide-css';
    style.textContent = '[data-xv-blocked],[data-xv-held],[data-xv-ad-hidden],[data-xv-promo-hidden],[data-xv-red-promo-hidden],[data-xv-menu-hidden]{display:none !important;' +
      'height:0 !important;min-height:0 !important;margin:0 !important;padding:0 !important}' +
      '';
    (document.head || document.documentElement).appendChild(style);
  }
  function collapseAncestors(elm, key) {
    var node = elm.parentElement;
    var depth = 0;
    while (node && node !== document.body && depth < 4) {
      if (node.children.length !== 1) break;
      if (/^(MAIN|HEADER|FOOTER|NAV)$/.test(node.tagName)) break;
      if (node.querySelector && node.querySelector('video')) break;
      node.dataset[key] = 'ancestor';
      node = node.parentElement;
      depth++;
    }
  }
  function restoreAncestors(elm, key) {
    var node = elm.parentElement;
    var depth = 0;
    while (node && node !== document.body && depth < 4) {
      if (node.dataset[key] === 'ancestor') delete node.dataset[key];
      node = node.parentElement;
      depth++;
    }
  }

  var hiddenOnPage = 0;

  // 作者/频道页的卡片链接有时是 /prof-video-click/... 跳转地址，
  // 不是 /video.xxx；只认 /video 会整页找不到链接，封面控件全不出现。
  function findVideoLink(block) {
    return block.querySelector(
      'a[href*="/video."], a[href*="/video/"], a[href*="prof-video-click"]') ||
      block.querySelector('a[href*="/video"]');
  }
  function normalizeVideoUrl(href) {
    var h = String(href || '');
    var m = h.match(/\/prof-video-click\/[^/]+\/[^/]+\/([a-z0-9]+)\/(.+)$/i);
    if (m) return location.origin + '/video.' + m[1] + '/' + m[2];
    if (/^https?:\/\//i.test(h)) return h;
    return location.origin + (h.startsWith('/') ? h : '/' + h);
  }
  // 找视频卡片：优先 .thumb-block；站点换了卡片样式时，
  // 从视频链接往上找装着封面图的那一层，免得整页没控件。
  function findVideoBlocks() {
    var blocks = Array.prototype.slice.call(document.querySelectorAll('.thumb-block'));
    var seen = new Set(blocks);
    document.querySelectorAll('a[href*="/video."], a[href*="prof-video-click"]')
      .forEach(function (a) {
        if (a.closest && a.closest('#xv-dl-wrap')) return;
        if (a.closest && a.closest('.thumb-block')) return;
        var node = a, card = null;
        for (var i = 0; i < 5 && node && node !== document.body; i++) {
          if (node.querySelector && node.querySelector('img')) { card = node; break; }
          node = node.parentElement;
        }
        if (!card || seen.has(card)) return;
        var ids = new Set();
        card.querySelectorAll('a[href*="/video."], a[href*="prof-video-click"]')
          .forEach(function (x) { ids.add(videoIdFromHref(x.getAttribute('href'))); });
        if (ids.size > 1) return;
        seen.add(card);
        blocks.push(card);
      });
    return blocks;
  }


  // RED 名单：页面数据 xv.conf.data.premium_vids 里的 eid 集合（缓存一份，
  // 名单晚到时下次 applyBlocking 会重读，集合变大就更新）
  var redEidCache = null;
  function redEidSet() {
    var set = redEidCache || new Set();
    try {
      var w = (typeof unsafeWindow !== 'undefined' && unsafeWindow) || window;
      var data = w.xv && w.xv.conf && w.xv.conf.data;
      var list = (data && data.premium_vids) || [];
      list.forEach(function (v) { if (v && v.eid) set.add(String(v.eid)); });
    } catch (e) {}
    redEidCache = set;
    return set;
  }
  function isRedCard(block, videoUrl) {
    if (block.querySelector('.is-premium, .icf-ticket-red, .is-membership-mark')) return true;
    if (/[?&]premium=1(&|$)/.test(String(videoUrl || ''))) return true;
    var set = redEidSet();
    if (!set.size) return false;
    var eid = block.getAttribute('data-eid') || '';
    if (eid && set.has(eid)) return true;
    var idAttr = (block.id || '').replace(/^video[-_]/, '');
    if (idAttr && set.has(idAttr)) return true;
    var vid = videoIdFromHref(videoUrl);
    return !!(vid && set.has(vid));
  }

  var extrasLastRun = 0, extrasSettingsVersion = -1, lastRedPromoHidden = 0;
  var extrasTimer = null;
  var suppressInfiniteUntil = 0; // 锚点校正的程序滚动别触发加载下一页
  var homeVisibleTarget = 20; // 主页可见硬上限：补到20立刻停，用户滚到底才放行下一批20
  var cardTextCache = typeof WeakMap === 'function' ? new WeakMap() : new Map();
  var applyingBlocking = false, applyBlockingPending = false;
  function applyBlocking() {
    if (applyingBlocking) { applyBlockingPending = true; return; }
    applyingBlocking = true;
    try { applyBlockingInner(); }
    catch (e) { safe(function () { throw e; }, 'applyBlocking'); }
    finally {
      applyingBlocking = false;
      if (applyBlockingPending) {
        applyBlockingPending = false;
        setTimeout(applyBlocking, 60);
      }
    }
  }
  function applyBlockingInner() {
    safe(ensureHideCss, 'hideCss');
    // 滚动锚点必须在删重复卡/隐藏之前记：以前先删卡再记锚点，
    // 视口上方重复卡被删造成的跳位没人补偿。记前几张可见卡，
    // 处理完挑第一张还活着且没被屏蔽的对齐回去。
    var anchorCands = [];
    document.querySelectorAll('.thumb-block').forEach(function (b) {
      if (anchorCands.length >= 8) return;
      var r = b.getBoundingClientRect();
      if (r.bottom > 80 && r.height > 0 && !b.hasAttribute('data-xv-blocked')) {
        anchorCands.push({ block: b, top: r.top });
      }
    });
    // 重复卡清理：同视频 id 只留一份，优先留没被屏蔽的那份
    // （以前无条件留第一份，第一份被屏蔽时能看的第二份也被删）。
    // 非 .thumb-block 的卡片也算，免得换样式的重复卡漏网。
    var byId = new Map();
    findVideoBlocks().forEach(function (b) {
      if (b.closest && b.closest('#xv-dl-wrap')) return;
      var a = findVideoLink(b);
      var id = a ? videoIdFromHref(a.getAttribute('href')) : '';
      if (!id) return;
      if (!byId.has(id)) byId.set(id, []);
      byId.get(id).push(b);
    });
    byId.forEach(function (list) {
      if (list.length < 2) return;
      var keep = list.filter(function (b) {
        return !b.hasAttribute('data-xv-blocked');
      })[0] || list[0];
      list.forEach(function (b) { if (b !== keep) b.remove(); });
    });
    var blocks = findVideoBlocks();
    hiddenOnPage = 0;
    var hiddenIds = new Set(); // 已屏蔽数按视频 id 去重，重复卡不重复计数
    var settings = blockSettings();
    var seenTitles = new Set();
    var watched = watchedIds();
    var downloaded = loadGlobalDone();
    var unblocked = unblockedIds();
    var blockedCats = settings.categoryBlock ? blockedCategorySet(settings) : new Set();
    var catCacheNow = loadCatCache();
    // 作者身份：有 slug 只认 slug，显示名会重名/改名，不能拿名字误伤同名作者；
    // 没 slug 的旧记录才退回认名字
    var authorKeysOf = function (list, loose) {
      var keys = new Set();
      (Array.isArray(list) ? list : []).forEach(function (a) {
        if (typeof a === 'string') a = { slug: a, name: a };
        if (!a || typeof a !== 'object') return;
        if (loose) {
          // 待下：slug 和名字都进键、写法归一，任一对上就算
          if (a.slug) keys.add(normAuthorLoose(a.slug));
          if (a.name) keys.add(normAuthorLoose(a.name));
        } else if (a.slug) keys.add('s:' + normAuthor(a.slug));
        else if (a.name) keys.add('n:' + normAuthor(a.name));
      });
      return keys;
    };
    var authorKeyHit = function (keys, slug, name, loose) {
      if (!keys) return false;
      if (loose) {
        return !!((slug && keys.has(normAuthorLoose(slug))) ||
          (name && keys.has(normAuthorLoose(name))));
      }
      if (slug && keys.has('s:' + normAuthor(slug))) return true;
      // n: 键只来自没 slug 的旧记录；有 slug 的条目不会进 n:，
      // 所以同名不同 slug 的作者不会被名字误伤
      return !!(name && keys.has('n:' + normAuthor(name)));
    };
    var blockedAuthorKeys = authorKeysOf(blockedAuthors());
    var pendingAuthorKeys = authorKeysOf(pendingAuthors(), true);
    var hiddenAuthorKeys = authorKeysOf(hiddenAuthors());
    var favAuthorKeys = settings.onlyFav ? authorKeysOf(favoriteAuthors()) : null;
    // 用户决定（2027-01-02）：选了的分类全屏蔽，自己点进该分类页/
    // 变性/男同分区页也屏蔽，不再豁免；只有作者主页豁免保留
    // （下面 if (author) kind = null 统一放行）。
    lastBlockedList = [];
    document.querySelectorAll('.xv-masonry').forEach(function (n) {
      n.classList.remove('xv-masonry');
    });
    blocks.forEach(function (block) {
     try {
      if (block.closest && block.closest('#xv-dl-wrap')) return;
      var link = findVideoLink(block);
      if (!link) return;
      var videoUrl = link.getAttribute('href') || '';
      // 卡片文字缓存：链接没变就不重新读整卡文字（textContent 很贵，
      // 以前每次全页重扫每张卡都读好几遍）。网站原地换链接会失效重读。
      var cachedCard = cardTextCache.get(block);
      var text, authorSlug, authorName, videoTitle, classifyText;
      var authorLinkNow = findAuthorLink(block);
      var authorHrefNow = authorLinkNow
        ? (authorLinkNow.getAttribute('href') || '') : '';
      // 缓存时作者链接还没出来/后来换了作者：不能拿旧的空作者判，
      // 不然待下认不出来，视频被分类屏蔽藏掉
      if (cachedCard && cachedCard.href === videoUrl &&
          cachedCard.authorHref === authorHrefNow) {
        text = cachedCard.text; authorSlug = cachedCard.authorSlug;
        authorName = cachedCard.authorName; videoTitle = cachedCard.videoTitle;
        classifyText = cachedCard.classifyText || text;
      } else {
        var img = block.querySelector('img');
        var authorLink = authorLinkNow;
        text = [
          link.getAttribute('title') || '',
          link.textContent || '',
          videoUrl,
          img ? (img.getAttribute('alt') || '') : '',
          authorLink ? authorLink.textContent : '',
          block.textContent || ''
        ].join(' ');
        authorSlug = authorSlugOf(authorLink);
        authorName = authorLink ? (authorLink.textContent || '').trim() : '';
        videoTitle = (link.getAttribute('title') || link.textContent || '').trim();
        // 标题判定只看标题+链接+作者：整卡文字含封面条/译文/时长清晰度，
        // 拿它判 AI/动漫/老年会误伤（译文里出现动画、作者名带词等）
        classifyText = [videoTitle, videoUrl, authorName].join(' ');
        cardTextCache.set(block, { href: videoUrl, text: text,
          authorSlug: authorSlug, authorName: authorName, videoTitle: videoTitle,
          authorHref: authorHrefNow, classifyText: classifyText });
      }
      // 作者页卡片常没有作者链接：拿当前页作者兜底，
      // 待下/收藏/屏蔽入口在作者页才齐全
      if (!authorSlug && author) {
        authorSlug = author.slug;
        if (!authorName) authorName = author.slug;
      }
      var pageUrl = normalizeVideoUrl(videoUrl);
      var vidNow = videoIdFromHref(videoUrl);
      // 多重重复检测（链接/作者+标题/标题+时长/封面，批量面板另加
      // 大小+时长）：强命中先学到这张卡的 id，下面的已下载标/
      // 隐藏已下载同一次判定就生效；封面哈希是异步算的，算完会
      // 再重判一次。作者新视频没命中就正常显示，不受影响。
      var dupVerdictNow = { strong: false, suspect: false, reasons: [] };
      safe(function () {
        dupVerdictNow = duplicateVerdict({
          id: vidNow, url: pageUrl, authorSlug: authorSlug,
          authorName: authorName, title: videoTitle,
          duration: cardDurationSeconds(block, text),
          thumb: coverThumbUrl(block)
        }, {
          learn: true,
          asyncKey: 'card:' + vidNow,
          onAsync: function () { applyBlocking(); }
        });
      }, 'dupVerdict');
      safe(function () {
        addCoverBar(block, authorSlug, authorName, pageUrl, videoTitle);
      }, 'coverBar');
      var isWatchedNow = watched.has(vidNow);
      var isDoneNow = downloaded.has(vidNow) || dupVerdictNow.strong;
      // 只有封面像、时长和标题都对不上：疑似重复，橙标提醒但不隐藏
      var isSuspectNow = !isDoneNow && dupVerdictNow.suspect;
      block.dataset.xvDup = isDoneNow ? 'strong'
        : (isSuspectNow ? 'suspect' : '');
      block.dataset.xvDupReason = (dupVerdictNow.reasons || []).join('、');
      // 待下：作者被标待下且这条还没下过才露；已下载/疑似标优先，
      // 下过的不再显示待下（关了已下载开关也一样）
      var isPendingAuthorNow =
        authorKeyHit(pendingAuthorKeys, authorSlug, authorName, true);
      var isPendingNow = !isDoneNow && !isSuspectNow && isPendingAuthorNow;
      var isHiddenAuthorNow =
        authorKeyHit(hiddenAuthorKeys, authorSlug, authorName);
      // 豁免只对分类/标签/筛选：待下作者没下过的、看过的视频不被
      // 这类 kind 隐藏；作者被明确屏蔽（哪怕挂着已看标/待下）、RED、
      // 自定义词、隐藏已下载仍隐藏，见 isExemptibleKind
      var exemptShow = isWatchedNow || (isPendingNow && !settings.hidePending);
      safe(function () {
        markWatchedBadge(block, settings.watchedMark && isWatchedNow);
      }, 'watchedBadge');
      safe(function () {
        markDownloadedBadge(block, settings.downloadedMark && isDoneNow);
        markSuspectBadge(block, !!isSuspectNow);
        markPendingBadge(block, !!isPendingNow);
      }, 'downloadedBadge');
      safe(function () { highlightKeyword(block, videoTitle); }, 'highlight');
      safe(function () { markNewBadge(block, parseAgeDays(block, text)); }, 'newBadge');
      var kind = classifyVideo(classifyText || text);
      if (authorKeyHit(blockedAuthorKeys, authorSlug, authorName)) kind = 'author';
      // RED 识别（2027-01-01 实测搜索页 ?k=2d&top）：红框大卡是网站脚本
      // 后插的，静态 HTML 里没有 .is-premium；名单在页面数据
      // xv.conf.data.premium_vids（eid 数组），卡片 data-eid/链接 id 对得上。
      // 票标 .icf-ticket-red/.is-membership-mark/.is-premium 作第二重判断。
      // 作者主页不屏蔽（后面 author 统一放行）；RED 页自己点进去也屏蔽
      else if (settings.blockRed && isRedCard(block, videoUrl)) kind = 'red';
      else if (!isBlockedKind(kind) && settings.onlyFav &&
               !authorKeyHit(favAuthorKeys, authorSlug, authorName)) kind = 'notfav';
      else if (!isBlockedKind(kind) && !durationMatches(blockDurationMinutes(block, text))) kind = 'duration';
      else if (!isBlockedKind(kind) && settings.dedupe && videoTitle) {
        var titleKey = normalizeTitleKey(videoTitle, ''); // 只按标题：有的卡作者没解析出来，带作者的键对不上
        // 短标题（空/Part 1 这类）不去重，不然同名短标题全被当重复藏掉
        if (titleKey.length >= 12) {
          if (seenTitles.has(titleKey)) kind = 'dup';
          else seenTitles.add(titleKey);
        }
      }
      if (!isBlockedKind(kind) && settings.onlyHD && parseQuality(block, text) < 720) kind = 'quality';
      if (!isBlockedKind(kind) && settings.viewsFilter !== 'all') {
        var views = parseViews(block);
        var threshold = settings.viewsFilter === 'million' ? 1000000 : 100000;
        if (views && views < threshold) kind = 'views';
      }
      if (!isBlockedKind(kind) && settings.onlyNew) {
        var age = parseAgeDays(block, text);
        if (age > 7) kind = 'old';
      }
      if (!isBlockedKind(kind) && !matchesOnlyWords(text)) kind = 'only';
      // 隐藏已下载（用户 2027-01-02）：主页/列表去掉下过的，作者新更新
      // 没下过不在已下载记录里，正常显示；作者主页豁免（author 放行，
      // 这里也显式跳过）。下完 markDownloaded 会重判，卡片随即消失。
      if ((!isBlockedKind(kind) || isExemptibleKind(kind)) && settings.hideDownloaded && !author &&
          isDoneNow) kind = 'downloaded';
      if (!isBlockedKind(kind) && !author && !exemptShow &&
          (settings.showHiddenAuthors || !isHiddenAuthorNow) &&
          (blockedCats.size || settings.blockCensored)) {
        var vid = videoIdFromHref(videoUrl);
        var vcats = catCacheNow[vid];
        if (vcats) {
          delete block.dataset.xvCatPending;
          var hitCat = vcats.filter(function (c) { return blockedCats.has(c); })[0];
          if (hitCat) { kind = 'category'; block.dataset.xvHitCat = hitCat; }
          else if (settings.blockCensored &&
              isCensoredText(vcats.join(' '))) kind = 'censored';
        } else {
          // 作者/标题/自定义词/筛选已判隐藏的卡走不到这里（kind 已是
          // 屏蔽类），不浪费分类查询；剩下的按离视口远近排队
          block.dataset.xvCatPending = '1';
          var rectTop = 1e9;
          try {
            rectTop = Math.abs(block.getBoundingClientRect().top -
              window.innerHeight / 2);
          } catch (e) {}
          queueCategoryCheck(vid, pageUrl, rectTop);
        }
      }
      if (isBlockedKind(kind) || exemptShow) delete block.dataset.xvCatPending;
      if (exemptShow && isExemptibleKind(kind)) kind = null; // 已看只豁免分类筛选
      // 待下作者是用户明确要下的：默认不被任何屏蔽/筛选/隐藏已下载藏掉
      // （已下载的显示绿标、没下过的显示待下橙标），不然标记完视频就没了。
      // 一键屏蔽待下开着时反过来：没下过的待下视频全藏（名单不动），
      // 已下过的不再强豁免、回到普通规则（隐藏已下载照常）；点一键显示恢复。
      if (settings.hidePending) {
        if (isPendingNow) kind = 'pending';
      } else if (isPendingAuthorNow &&
          !(settings.hideDownloaded && isDoneNow && !author)) kind = null;
      // 强命中重复 + 开了隐藏已下载：待下作者也不放行，照常藏掉；
      // 疑似重复不隐藏，仍按待下作者的放行规则正常显示
      // 隐藏作者（不讨厌、只是主页不看）：和屏蔽作者分开名单，
      // 默认主页/列表不显示，一键显示后露出来（名单不动）；
      // 作者主页整页豁免、单条手动恢复优先，见下面两行
      if (!settings.showHiddenAuthors && isHiddenAuthorNow) kind = 'hidden-author';
      // 作者主页整页豁免、单条手动恢复优先于一键屏蔽待下
      if (unblocked.has(videoIdFromHref(videoUrl))) kind = null;
      if (author) kind = null;
      if (kind === 'only' || isBlockedKind(kind)) {
        block.dataset.xvBlocked = kind;
        collapseAncestors(block, 'xvBlocked');
        var hidId = videoIdFromHref(videoUrl);
        if (hidId && !hiddenIds.has(hidId)) {
          hiddenIds.add(hidId);
          lastBlockedList.push({
          id: videoIdFromHref(videoUrl),
          title: videoTitle,
          kind: kind,
          detail: kind === 'category' ? (block.dataset.xvHitCat || '') : '',
          url: pageUrl
          });
        }
      } else if (block.dataset.xvBlocked) {
        delete block.dataset.xvBlocked;
        restoreAncestors(block, 'xvBlocked');
      }
      if (!block.dataset.xvBlocked) {
        safe(function () { translateTitle(block, videoTitle); }, 'translate');
      }
     } catch (e) { safe(function () { throw e; }, 'oneCard'); }
    });
    safe(sortThumbBlocks, 'sort');
    // 广告/菜单/顶栏/标签页排版这些全页扫描很贵，以前每次重判都跑；
    // 现在最多约 1.2 秒跑一次，改了设置立刻跑。卡片屏蔽本身不延迟。
    var nowMs = Date.now();
    if (settingsVersion !== extrasSettingsVersion || nowMs - extrasLastRun > 1200) {
      extrasSettingsVersion = settingsVersion;
      extrasLastRun = nowMs;
      if (extrasTimer) { clearTimeout(extrasTimer); extrasTimer = null; }
      safe(applyAds, 'ads');
      safe(applyPromoBar, 'promoBar');
      safe(applyMenuLinks, 'menuLinks');
      safe(setupTagsPageLayout, 'tagsLayout');
      safe(translateTagsPage, 'translateTags');
      lastRedPromoHidden = safe(applyRedPromo, 'redPromo') || 0;
    } else if (!extrasTimer) {
      // 节流尾随补跑：这轮被节流挡下的 extras，1.2 秒到期后补跑一次，
      // 不然页面静下来后广告/菜单永远停在旧状态
      extrasTimer = setTimeout(function () {
        extrasTimer = null;
        applyBlocking();
      }, Math.max(60, 1250 - (nowMs - extrasLastRun)));
    }
    hiddenOnPage = hiddenIds.size;
    // 广告/RED 推广数每次按 DOM 现数：以前用节流扫描的旧值，
    // 和新算的视频数拼在一起总数就乱跳（179→279→202）
    hiddenAdsOnPage = document.querySelectorAll('[data-xv-ad-hidden="1"]').length;
    var redPromoHidden = document.querySelectorAll(
      '[data-xv-red-promo-hidden="1"]').length;
    lastRedPromoHidden = redPromoHidden;
    for (var ci = 0; ci < anchorCands.length; ci++) {
      var cand = anchorCands[ci];
      if (!cand.block.isConnected ||
          cand.block.hasAttribute('data-xv-blocked')) continue;
      var cr = cand.block.getBoundingClientRect();
      if (cr.height <= 0) continue;
      var delta = cr.top - cand.top;
      if (Math.abs(delta) > 2 && window.scrollY > 0) {
        suppressInfiniteUntil = Date.now() + 400;
        window.scrollBy(0, delta);
      }
      break;
    }
    // 主页硬上限20可见：整批插入/分类后判都会冲过20，
    // 超出的先暂存（data-xv-held），可见掉下来再放出来补齐
    safe(enforceHomeVisibleCap, 'homeCap');
    if (typeof infiniteNext === 'string') scheduleInfiniteCheck();
    if (blockBtn) {
      var totalHidden = hiddenOnPage + hiddenAdsOnPage + redPromoHidden;
      blockBtn.textContent = totalHidden > 0
        ? '屏蔽设置（已屏蔽 ' + totalHidden + '）'
        : '屏蔽设置';
    }
  }

  // 页面下滑加载新视频、站内切换标签时，自动接着处理。
  // 用节流不用防抖：广告和懒加载让页面一直变动时，防抖的计时会被
  // 一直清掉，处理永远等不到那 350ms，封面控件就一直不出现。
  var blockTimer = null;
  function scheduleApplyBlocking() {
    if (blockTimer) return;
    blockTimer = setTimeout(function () {
      blockTimer = null;
      applyBlocking();
    }, 90);
  }
  function isOwnNode(node) {
    if (!node || node.nodeType !== 1) return false;
    if (node.id === 'xv-dl-wrap') return true;
    var cls = typeof node.className === 'string' ? node.className : '';
    return /(^|\s)xv-/.test(cls) ||
      !!(node.closest && node.closest('#xv-dl-wrap'));
  }
  var blockObserver = new MutationObserver(function (records) {
    var relevant = records.some(function (r) {
      if (r.target && r.target.closest && r.target.closest('#xv-dl-wrap')) return false;
      if (r.type === 'attributes') return true;
      var nodes = [];
      r.addedNodes.forEach(function (n) { nodes.push(n); });
      r.removedNodes.forEach(function (n) { nodes.push(n); });
      if (!nodes.length) return true;
      return nodes.some(function (n) { return !isOwnNode(n); });
    });
    if (relevant) scheduleApplyBlocking();
  });
  try {
    blockObserver.observe(document.documentElement,
      { childList: true, subtree: true, attributes: true,
        attributeFilter: ['href'] });
  } catch (e) {}

  function openBlockSettings() {
    if (panelMode === 'settings' && panel.style.display === 'flex') {
      hidePanel();
      panelMode = 'other';
      return;
    }
    var prevMode = panelMode;
    var s = blockSettings();

    function toggleRow(label, key) {
      var row = el('div', 'display:flex;align-items:center;justify-content:space-between;' +
        'gap:10px;padding:10px 0;border-bottom:1px solid rgba(120,170,255,.14)');
      row.appendChild(el('span', 'font-size:15px', label));
      var b = mkBtn(s[key] ? '已开启' : '已关闭',
        BTN + ';min-width:92px;' + (s[key] ? 'background:#2b7fff;font-weight:700' : ''),
        function () {
          s[key] = !s[key];
          saveBlockSettings(s);
          applyBlocking();
          openBlockSettingsRefresh(prevMode);
        });
      row.appendChild(b);
      return row;
    }

    var customInput = el('input', 'width:100%;box-sizing:border-box;border:1px solid rgba(255,255,255,.10);' +
      'border-radius:16px;background:rgba(148,184,255,.10);color:#fff;padding:10px 12px;' +
      'font-size:14px;outline:none;margin-top:6px');
    customInput.type = 'text';
    customInput.placeholder = '自定义屏蔽词，逗号分开，如：cosplay, vr';
    customInput.value = s.custom.join(', ');

    var onlyInput = el('input', 'width:100%;box-sizing:border-box;border:1px solid rgba(255,255,255,.10);' +
      'border-radius:16px;background:rgba(148,184,255,.10);color:#fff;padding:10px 12px;' +
      'font-size:14px;outline:none;margin-top:6px');
    onlyInput.type = 'text';
    onlyInput.placeholder = '只看这些词，逗号分开';
    onlyInput.value = s.onlyWords.join(', ');

    var backLabel = prevMode === 'select' ? '返回勾选列表'
      : prevMode === 'download' ? '返回下载进度' : '关闭';
    var goBack = function () {
      if (prevMode === 'select' && allVideos.length) openSelectPanel();
      else if (prevMode === 'download' && downloadPanelNodes) {
        showPanel(downloadPanelNodes, 'download');
      } else {
        hidePanel();
        panelMode = 'other';
      }
    };

    // 顶部：标题 + 本页计数 + 关闭
    var header = el('div', 'display:flex;align-items:center;justify-content:space-between;gap:10px');
    header.appendChild(el('span', 'font-size:20px;font-weight:700;letter-spacing:.2px', '屏蔽设置'));
    header.appendChild(mkBtn(backLabel, BTN + ';padding:7px 14px;font-size:13px;flex:none', goBack));
    var reasonCount = {};
    lastBlockedList.forEach(function (v) {
      var rk = (KIND_LABELS[v.kind] || v.kind || '其他') +
        (v.detail ? '：' + v.detail : '');
      reasonCount[rk] = (reasonCount[rk] || 0) + 1;
    });
    var reasonTop = Object.keys(reasonCount)
      .sort(function (a, b) { return reasonCount[b] - reasonCount[a]; })
      .slice(0, 5)
      .map(function (k) { return k + ' ' + reasonCount[k]; }).join('、');
    var countLine = el('div', 'color:#8fa3bf;font-size:13px;margin:4px 0 14px',
      '本页已屏蔽 ' + hiddenOnPage + ' 个视频、' + hiddenAdsOnPage + ' 处广告' +
      (popupsBlocked ? '，拦弹窗 ' + popupsBlocked + ' 次' : '') +
      (reasonTop ? '。主要原因：' + reasonTop : ''));

    // 开关做成胶囊小格子，点一下切换，蓝色是开（菜单蓝色布局，封面条不动）
    function chip(label, key) {
      var on = s[key];
      var b = mkBtn(label,
        'border:0;border-radius:999px;padding:8px 4px;font-size:13px;cursor:pointer;' +
        '-webkit-tap-highlight-color:transparent;color:#fff;' +
        (on ? 'background:#2b7fff;font-weight:700' : 'background:rgba(148,184,255,.14)'),
        function () {
          s[key] = !s[key];
          saveBlockSettings(s);
          applyBlocking();
          openBlockSettingsRefresh(prevMode);
        });
      b.title = label + (on ? '：已开' : '：已关');
      return b;
    }
    function groupTitle(text) {
      return el('div', 'color:#8fa3bf;font-size:13px;margin:16px 0 8px', text);
    }
    function chipRow(items) {
      var row = el('div', 'display:grid;grid-template-columns:repeat(' + items.length + ',1fr);gap:6px');
      items.forEach(function (item) { row.appendChild(chip(item[0], item[1])); });
      return row;
    }
    var blockRow = chipRow([['动漫', 'anime'], ['老年', 'elderly'], ['广告', 'ads'], ['RED', 'blockRed'],
      ['有码', 'blockCensored'], ['顶栏', 'hidePromoBar'], ['菜单', 'hideMenuExtras']]);
    var markRow = chipRow([['已看', 'watchedMark'], ['已下载', 'downloadedMark'],
      ['去重复', 'dedupe'], ['标题翻译', 'translate']]);
    var filterRow = chipRow([['只看模式', 'onlyMode'], ['只看收藏', 'onlyFav'],
      ['只看高清', 'onlyHD'], ['只看新视频', 'onlyNew']]);
    var hideDownloadedRow = el('div', 'display:grid;grid-template-columns:1fr;gap:6px;margin-top:8px');
    hideDownloadedRow.appendChild(chip('隐藏已下载（作者主页不藏）', 'hideDownloaded'));

    var durationRow = el('div', 'display:flex;align-items:center;gap:6px;margin-top:8px');
    durationRow.appendChild(el('span', 'color:#8fa3bf;font-size:13px;flex:none', '时长'));
    [['all', '全部'], ['short', '10分钟内'], ['mid', '10-20分'], ['long', '20分以上']]
      .forEach(function (item) {
        var active = (s.durationFilter || 'all') === item[0];
        var b = mkBtn(item[1],
          'border:0;border-radius:999px;padding:8px 4px;font-size:13px;cursor:pointer;flex:1;' +
          '-webkit-tap-highlight-color:transparent;color:#fff;' +
          (active ? 'background:#2b7fff;font-weight:700' : 'background:rgba(148,184,255,.14)'),
          function () {
            s.durationFilter = item[0];
            saveBlockSettings(s);
            applyBlocking();
            openBlockSettingsRefresh(prevMode);
          });
        durationRow.appendChild(b);
      });

    function segmentedRow(label, options, current, onPick) {
      var row = el('div', 'display:flex;align-items:center;gap:6px;margin-top:8px');
      row.appendChild(el('span', 'color:#8fa3bf;font-size:13px;flex:none', label));
      options.forEach(function (item) {
        var active = current === item[0];
        row.appendChild(mkBtn(item[1],
          'border:0;border-radius:999px;padding:8px 4px;font-size:13px;cursor:pointer;flex:1;' +
          '-webkit-tap-highlight-color:transparent;color:#fff;' +
          (active ? 'background:#2b7fff;font-weight:700' : 'background:rgba(148,184,255,.14)'),
          function () { onPick(item[0]); }));
      });
      return row;
    }
    var viewsRow = segmentedRow('热门',
      [['all', '全部'], ['100k', '10万+'], ['million', '100万+']],
      s.viewsFilter || 'all',
      function (v) {
        s.viewsFilter = v;
        saveBlockSettings(s);
        applyBlocking();
        openBlockSettingsRefresh(prevMode);
      });
    var sortRow = segmentedRow('排序',
      [['default', '默认'], ['duration', '时长'], ['views', '观看量'],
       ['newest', '最新'], ['rating', '评分']],
      s.sortMode || 'default',
      function (v) {
        s.sortMode = v;
        saveBlockSettings(s);
        if (v === 'default') location.reload();
        else { applyBlocking(); openBlockSettingsRefresh(prevMode); }
      });
    var browseRow = el('div', 'display:grid;grid-template-columns:1fr 1fr 1fr;gap:6px');
    browseRow.appendChild(chip('无限滚动', 'infiniteScroll'));
    browseRow.appendChild(mkBtn('随机看一个',
      'border:0;border-radius:10px;padding:9px 2px;font-size:13px;cursor:pointer;color:#fff;' +
      '-webkit-tap-highlight-color:transparent;background:rgba(148,184,255,.14)', randomVideo));
    browseRow.appendChild(mkBtn('批量屏蔽作者',
      'border:0;border-radius:10px;padding:9px 2px;font-size:13px;cursor:pointer;color:#fff;' +
      '-webkit-tap-highlight-color:transparent;background:rgba(148,184,255,.14)', enterBatchMode));

    // 可折叠分组
    function section(title, bodyNodes, openDefault) {
      var wrap = el('div', 'margin-top:12px;background:rgba(148,184,255,.07);' +
        'border:1px solid rgba(255,255,255,.09);border-radius:24px;padding:6px 16px 16px');
      var body = el('div', 'padding-top:8px');
      body.style.display = openDefault ? 'block' : 'none';
      bodyNodes.forEach(function (n) { body.appendChild(n); });
      var head = mkBtn(title + (openDefault ? '  ▾' : '  ▸'),
        'border:0;background:none;color:#fff;font-size:15px;font-weight:700;' +
        'padding:10px 0 2px;cursor:pointer;text-align:left;width:100%;' +
        '-webkit-tap-highlight-color:transparent',
        function () {
          var open = body.style.display !== 'block';
          body.style.display = open ? 'block' : 'none';
          head.textContent = title + (open ? '  ▾' : '  ▸');
        });
      wrap.appendChild(head);
      wrap.appendChild(body);
      return wrap;
    }

    // 屏蔽作者分组
    var pageAuthor = currentPageAuthor();
    var authorNodes = [];
    if (pageAuthor) {
      var blockedNow = isAuthorBlocked(pageAuthor.slug, pageAuthor.name);
      var authorRow = el('div', 'display:flex;align-items:center;justify-content:space-between;gap:10px;margin-bottom:8px');
      authorRow.appendChild(el('span', 'overflow:hidden;text-overflow:ellipsis;white-space:nowrap',
        '当前作者：' + pageAuthor.name));
      var pendingNow = isPendingAuthor(pageAuthor.slug, pageAuthor.name);
      authorRow.appendChild(mkBtn(pendingNow ? '取消待下' : '标为待下',
        BTN + ';flex:none;padding:8px 12px;' +
        (pendingNow ? 'background:#f59e0b;color:#111;font-weight:700' : ''),
        function () {
          togglePendingAuthor(pageAuthor.slug, pageAuthor.name);
          applyBlocking();
          openBlockSettingsRefresh(prevMode);
        }));
      authorRow.appendChild(mkBtn(blockedNow ? '取消屏蔽' : '屏蔽这个作者',
        BTN + ';flex:none;padding:8px 12px;' + (blockedNow ? '' : 'background:#2b7fff;font-weight:700'),
        function () {
          if (blockedNow) unblockAuthor(pageAuthor.slug, pageAuthor.name);
          else blockAuthor(pageAuthor.slug, pageAuthor.name);
          applyBlocking();
          openBlockSettingsRefresh(prevMode);
        }));
      authorNodes.push(authorRow);
    }
    var authors = blockedAuthors();
    if (authors.length) {
      var authorList = el('div', 'max-height:190px;overflow-y:auto;-webkit-overflow-scrolling:touch;' +
        'border:1px solid rgba(120,170,255,.18);border-radius:18px;padding:2px 10px;margin-bottom:8px');
      authors.forEach(function (a) {
        var row = el('div', 'display:flex;align-items:center;justify-content:space-between;gap:10px;' +
          'padding:8px 0;border-bottom:1px solid rgba(120,170,255,.10)');
        row.appendChild(el('span', 'overflow:hidden;text-overflow:ellipsis;white-space:nowrap',
          a.name || a.slug));
        row.appendChild(mkBtn('取消', BTN + ';padding:6px 12px;font-size:13px;flex:none', function () {
          unblockAuthor(a.slug, a.name);
          applyBlocking();
          openBlockSettingsRefresh(prevMode);
        }));
        authorList.appendChild(row);
      });
      authorNodes.push(authorList);
    } else {
      authorNodes.push(line('还没有屏蔽的作者。点视频封面左上角的「屏蔽作者」就能加进来。'));
    }
    var manualInput = el('input', 'flex:1;min-width:0;box-sizing:border-box;' +
      'border:1px solid rgba(255,255,255,.10);border-radius:18px;' +
      'background:rgba(148,184,255,.10);color:#fff;padding:10px 12px;font-size:14px;outline:none');
    manualInput.type = 'text';
    manualInput.placeholder = '手动输入作者名';
    var manualRow = el('div', 'display:flex;gap:8px');
    manualRow.appendChild(manualInput);
    manualRow.appendChild(mkBtn('屏蔽', BTN, function () {
      var name = manualInput.value.trim();
      if (!name) return;
      blockAuthor(name.toLowerCase(), name);
      applyBlocking();
      openBlockSettingsRefresh(prevMode);
    }));
    authorNodes.push(manualRow);
    var favs = favoriteAuthors();
    var favHead = el('div', 'display:flex;align-items:center;gap:8px;margin-top:12px');
    favHead.appendChild(el('span', 'font-weight:700;flex:1',
      '收藏作者（' + favs.length + ' 个）'));
    if (favs.length) {
      favHead.appendChild(mkBtn('检查更新', BTN + ';padding:6px 12px;font-size:13px;flex:none',
        function () {
          showToast('正在检查收藏作者更新…');
          checkFavoriteUpdates(true, function (msg) {
            showToast(msg);
            openBlockSettingsRefresh(prevMode);
          });
        }));
    }
    authorNodes.push(favHead);
    // 待看更新：查到有新视频的作者列在这里，点开直达并消掉
    var favPending = favUpdatesPending();
    var favPendingSlugs = Object.keys(favPending);
    if (favPendingSlugs.length) {
      var pendingBox = el('div', 'border:1px solid rgba(43,127,255,.45);' +
        'border-radius:18px;padding:2px 10px;margin-top:8px;' +
        'background:rgba(43,127,255,.10)');
      favPendingSlugs.forEach(function (slugKey) {
        var u = favPending[slugKey];
        var row = el('div', 'display:flex;align-items:center;gap:10px;' +
          'padding:8px 0;border-bottom:1px solid rgba(120,170,255,.10)');
        var link = el('a', 'color:#9ecbff;text-decoration:none;flex:1;' +
          'overflow:hidden;text-overflow:ellipsis;white-space:nowrap',
          u.name + ' 更新了 ' + u.newCount + ' 个新视频' +
          (u.title ? ' · ' + u.title : ''));
        link.href = location.origin + (u.base || '/channels/') +
          encodeURIComponent(slugKey);
        link.addEventListener('click', function () {
          clearFavUpdate(slugKey);
        });
        row.appendChild(link);
        row.appendChild(mkBtn('知道了', BTN + ';padding:6px 12px;font-size:13px;flex:none',
          function () {
            clearFavUpdate(slugKey);
            openBlockSettingsRefresh(prevMode);
          }));
        pendingBox.appendChild(row);
      });
      authorNodes.push(pendingBox);
    }
    if (favs.length) {
      var favList = el('div', 'max-height:150px;overflow-y:auto;-webkit-overflow-scrolling:touch;' +
        'border:1px solid rgba(120,170,255,.18);border-radius:18px;padding:2px 10px;margin-top:8px');
      favs.forEach(function (a) {
        var row = el('div', 'display:flex;align-items:center;justify-content:space-between;gap:10px;' +
          'padding:8px 0;border-bottom:1px solid rgba(120,170,255,.10)');
        var nameLink = el('a', 'color:#9ecbff;text-decoration:none;overflow:hidden;' +
          'text-overflow:ellipsis;white-space:nowrap', '★ ' + (a.name || a.slug));
        nameLink.href = location.origin + '/channels/' + encodeURIComponent(a.slug || a.name);
        row.appendChild(nameLink);
        row.appendChild(mkBtn('取消收藏', BTN + ';padding:6px 12px;font-size:13px;flex:none', function () {
          toggleFavoriteAuthor(a.slug, a.name);
          applyBlocking();
          openBlockSettingsRefresh(prevMode);
        }));
        favList.appendChild(row);
      });
      authorNodes.push(favList);
    } else {
      authorNodes.push(line('还没有收藏的作者。点封面右上角的「☆ 收藏作者」就能加进来。'));
    }

    // 待下作者分组：名单可逐个取消，点名字进作者页
    var pendingNodes = [];
    var pendings = pendingAuthors();
    // 一键显示/屏蔽待下：只切换显隐，不动待下名单
    var pendingToggleRow = el('div', 'display:grid;grid-template-columns:1fr 1fr;gap:6px;margin-bottom:8px');
    [[false, '一键显示待下'], [true, '一键屏蔽待下']].forEach(function (item) {
      var active = !!s.hidePending === item[0];
      pendingToggleRow.appendChild(mkBtn(item[1],
        'border:0;border-radius:999px;padding:9px 4px;font-size:14px;cursor:pointer;' +
        '-webkit-tap-highlight-color:transparent;color:#fff;' +
        (active ? 'background:#2b7fff;font-weight:700' : 'background:rgba(148,184,255,.14)'),
        function () {
          if (!!s.hidePending === item[0]) return;
          s.hidePending = item[0];
          saveBlockSettings(s);
          applyBlocking();
          showToast(item[0] ? '已屏蔽待下视频，名单还在' : '待下视频已显示');
          openBlockSettingsRefresh(prevMode);
        }));
    });
    pendingNodes.push(pendingToggleRow);
    if (pendings.length) {
      var pendingList = el('div', 'max-height:190px;overflow-y:auto;-webkit-overflow-scrolling:touch;' +
        'border:1px solid rgba(120,170,255,.18);border-radius:18px;padding:2px 10px;margin-bottom:8px');
      pendings.forEach(function (a) {
        var row = el('div', 'display:flex;align-items:center;justify-content:space-between;gap:10px;' +
          'padding:8px 0;border-bottom:1px solid rgba(120,170,255,.10)');
        var nameLink = el('a', 'color:#fbbf24;text-decoration:none;overflow:hidden;' +
          'text-overflow:ellipsis;white-space:nowrap', '待下 · ' + (a.name || a.slug));
        nameLink.href = location.origin + '/channels/' + encodeURIComponent(a.slug || a.name);
        row.appendChild(nameLink);
        row.appendChild(mkBtn('取消待下', BTN + ';padding:6px 12px;font-size:13px;flex:none', function () {
          togglePendingAuthor(a.slug, a.name);
          applyBlocking();
          openBlockSettingsRefresh(prevMode);
        }));
        pendingList.appendChild(row);
      });
      pendingNodes.push(pendingList);
    } else {
      pendingNodes.push(line('还没有待下的作者。点封面条的「待下」，这个作者没下过的视频封面都会带待下标记，下过的自动去掉。'));
    }

    // 隐藏作者分组：不讨厌、只是主页不看，和屏蔽作者分开
    var hiddenNodes = [];
    var hiddens = hiddenAuthors();
    var hiddenToggleRow = el('div', 'display:grid;grid-template-columns:1fr 1fr;gap:6px;margin-bottom:8px');
    [[true, '一键显示隐藏作者'], [false, '一键隐藏作者']].forEach(function (item) {
      var active = !!s.showHiddenAuthors === item[0];
      hiddenToggleRow.appendChild(mkBtn(item[1],
        'border:0;border-radius:999px;padding:9px 4px;font-size:14px;cursor:pointer;' +
        '-webkit-tap-highlight-color:transparent;color:#fff;' +
        (active ? 'background:#2b7fff;font-weight:700' : 'background:rgba(148,184,255,.14)'),
        function () {
          if (!!s.showHiddenAuthors === item[0]) return;
          s.showHiddenAuthors = item[0];
          saveBlockSettings(s);
          applyBlocking();
          showToast(item[0] ? '隐藏作者已显示，名单还在' : '隐藏作者已隐藏');
          openBlockSettingsRefresh(prevMode);
        }));
    });
    hiddenNodes.push(hiddenToggleRow);
    if (pageAuthor) {
      var hiddenNow = isHiddenAuthor(pageAuthor.slug, pageAuthor.name);
      var hiddenAuthorRow = el('div', 'display:flex;align-items:center;justify-content:space-between;gap:10px;margin-bottom:8px');
      hiddenAuthorRow.appendChild(el('span', 'overflow:hidden;text-overflow:ellipsis;white-space:nowrap',
        '当前作者：' + pageAuthor.name));
      hiddenAuthorRow.appendChild(mkBtn(hiddenNow ? '取消隐藏' : '隐藏这个作者',
        BTN + ';flex:none;padding:8px 12px;' +
        (hiddenNow ? '' : 'background:#2b7fff;font-weight:700'),
        function () {
          toggleHiddenAuthor(pageAuthor.slug, pageAuthor.name);
          applyBlocking();
          openBlockSettingsRefresh(prevMode);
        }));
      hiddenNodes.push(hiddenAuthorRow);
    }
    if (hiddens.length) {
      var hiddenList = el('div', 'max-height:190px;overflow-y:auto;-webkit-overflow-scrolling:touch;' +
        'border:1px solid rgba(120,170,255,.18);border-radius:18px;padding:2px 10px;margin-bottom:8px');
      hiddens.forEach(function (a) {
        var row = el('div', 'display:flex;align-items:center;justify-content:space-between;gap:10px;' +
          'padding:8px 0;border-bottom:1px solid rgba(120,170,255,.10)');
        var nameLink = el('a', 'color:#9ecbff;text-decoration:none;overflow:hidden;' +
          'text-overflow:ellipsis;white-space:nowrap', '隐藏 · ' + (a.name || a.slug));
        nameLink.href = location.origin + '/channels/' + encodeURIComponent(a.slug || a.name);
        row.appendChild(nameLink);
        row.appendChild(mkBtn('取消隐藏', BTN + ';padding:6px 12px;font-size:13px;flex:none', function () {
          toggleHiddenAuthor(a.slug, a.name);
          applyBlocking();
          openBlockSettingsRefresh(prevMode);
        }));
        hiddenList.appendChild(row);
      });
      hiddenNodes.push(hiddenList);
    } else {
      hiddenNodes.push(line('还没有隐藏的作者。点封面条的「隐藏」，这个作者主页就不显示了，作者主页还能进。'));
    }

    function videoListNodes(list, opts) {
      var nodes = [];
      if (!list.length) {
        nodes.push(line(opts.emptyText));
        return nodes;
      }
      if (opts.searchable) {
        var searchInput = el('input', 'width:100%;box-sizing:border-box;margin-bottom:8px;' +
          'border:1px solid rgba(255,255,255,.10);border-radius:18px;' +
          'background:rgba(148,184,255,.10);color:#fff;padding:10px 12px;font-size:14px;outline:none');
        searchInput.type = 'text';
        searchInput.placeholder = '搜索标题';
        nodes.push(searchInput);
        var listWrap = el('div');
        nodes.push(listWrap);
        var renderList = function (keyword) {
          listWrap.innerHTML = '';
          var filtered = list.filter(function (v) {
            return !keyword ||
              (v.title || '').toLowerCase().indexOf(keyword.toLowerCase()) !== -1;
          });
          buildRows(filtered).forEach(function (n) { listWrap.appendChild(n); });
        };
        searchInput.addEventListener('input', function () {
          renderList(searchInput.value.trim());
        });
        renderList('');
      } else {
        buildRows(list).forEach(function (n) { nodes.push(n); });
      }
      function buildRows(items) {
        var wrap = el('div', 'max-height:220px;overflow-y:auto;-webkit-overflow-scrolling:touch;' +
          'border:1px solid rgba(120,170,255,.18);border-radius:18px;padding:2px 10px');
        if (!items.length) wrap.appendChild(line('没有符合的'));
        items.slice(0, 200).forEach(function (v) {
          var row = el('div', 'display:flex;align-items:center;gap:8px;' +
            'padding:8px 0;border-bottom:1px solid rgba(120,170,255,.10)');
          var link = el('a', 'color:#fff;text-decoration:none;flex:1;min-width:0;' +
            'overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:14px',
            (v.title || v.url) + (v.kind ? '（' + (KIND_LABELS[v.kind] || v.kind) + (v.detail ? '：' + v.detail : '') + '）' : ''));
          link.href = v.url;
          row.appendChild(link);
          if (opts.onDownload) {
            row.appendChild(mkBtn('下载', BTN + ';padding:6px 10px;font-size:13px;flex:none',
              function () { enqueueDownload(v.url, v.title); }));
          }
          if (opts.onRestore) {
            row.appendChild(mkBtn('恢复', BTN + ';padding:6px 10px;font-size:13px;flex:none',
              function () {
                restoreBlockedVideo(v.id);
                openBlockSettingsRefresh(prevMode);
              }));
          }
          if (opts.onRemove) {
            row.appendChild(mkBtn('删除', BTN + ';padding:6px 10px;font-size:13px;flex:none',
              function () {
                opts.onRemove(v);
                openBlockSettingsRefresh(prevMode);
              }));
          }
          wrap.appendChild(row);
        });
        return [wrap];
      }
      if (opts.onDownloadAll && list.length) {
        nodes.push(btnRow([
          mkBtn('一键下载全部（' + list.length + ' 个）', BTN, function () {
            if (!confirm('把这 ' + list.length + ' 个视频全部加入下载队列？')) return;
            // 强命中整批跳过、疑似整批确认一次，不逐个弹窗
            dupDownloadGateBatch(list.map(function (v) {
              return { url: v.url, title: v.title, _v: v };
            })).forEach(function (c) {
              enqueueDownload(c._v.url, c._v.title, null,
                { prechecked: true });
            });
          })
        ]));
      }
      if (opts.onClear && list.length) {
        nodes.push(btnRow([
          mkBtn(opts.clearLabel || '清空', BTN, function () {
            if (!confirm('确定清空吗？')) return;
            opts.onClear();
            openBlockSettingsRefresh(prevMode);
          })
        ]));
      }
      return nodes;
    }

    // 导入导出分组
    var fileInput = el('input');
    fileInput.type = 'file';
    fileInput.accept = '.json,application/json,text/plain';
    fileInput.style.display = 'none';
    fileInput.addEventListener('change', function () {
      var file = fileInput.files && fileInput.files[0];
      if (!file) return;
      var reader = new FileReader();
      reader.onload = function () { importSettingsFromText(String(reader.result || ''), prevMode); };
      reader.readAsText(file);
    });
    var pasteInput = el('textarea', 'width:100%;box-sizing:border-box;min-height:56px;margin-top:8px;' +
      'border:1px solid rgba(255,255,255,.10);border-radius:18px;' +
      'background:rgba(148,184,255,.10);color:#fff;padding:10px 12px;font-size:13px;outline:none');
    pasteInput.placeholder = '或者把导出的设置粘贴到这里，再点「粘贴导入」';


    // 屏蔽分类分组：只留网站真分类多选
    var catNodes = [];
    var catGrid = el('div', 'display:grid;grid-template-columns:1fr 1fr 1fr 1fr;gap:6px');
    catGrid.appendChild(chip('总开关', 'categoryBlock'));
    function catBtn(item) {
      var slug = item[0];
      var on = (s.categories || []).indexOf(slug) !== -1;
      return mkBtn(item[1],
        'border:0;border-radius:999px;padding:8px 4px;font-size:13px;cursor:pointer;' +
        '-webkit-tap-highlight-color:transparent;color:#fff;' +
        (on ? 'background:#2b7fff;font-weight:700' : 'background:rgba(148,184,255,.14)'),
        function () {
          var list = (s.categories || []).slice();
          var idx = list.indexOf(slug);
          if (idx === -1) list.push(slug); else list.splice(idx, 1);
          s.categories = list;
          var syncMap = { ai: 'ai', bbw: 'fat', black_woman: 'ebony' };
          if (syncMap[slug]) {
            s[syncMap[slug]] = list.indexOf(slug) !== -1;
          }
          saveBlockSettings(s);
          applyBlocking();
          openBlockSettingsRefresh(prevMode);
        });
    }
    SITE_CATEGORIES.forEach(function (item) { catGrid.appendChild(catBtn(item)); });
    catNodes.push(catGrid);
    // B 抽屉标签式（用户 2027-01-02 选定）：屏蔽/标记/筛选/名单四页，
    // 一页只露一组，不再一长页滚到底；切页和开关刷新都留在当前页。
    var tabDefs = [['block', '屏蔽'], ['mark', '标记'],
      ['filter', '筛选'], ['list', '名单']];
    if (!tabDefs.some(function (d) { return d[0] === settingsTab; })) {
      settingsTab = 'block';
    }
    var tabRow = el('div', 'display:grid;grid-template-columns:repeat(4,1fr);gap:6px;' +
      'background:rgba(148,184,255,.10);border:1px solid rgba(255,255,255,.07);' +
      'border-radius:999px;padding:4px;margin-bottom:4px');
    tabDefs.forEach(function (d) {
      var active = settingsTab === d[0];
      tabRow.appendChild(mkBtn(d[1],
        'border:0;border-radius:999px;padding:9px 2px;font-size:14px;cursor:pointer;' +
        '-webkit-tap-highlight-color:transparent;color:#fff;' +
        (active ? 'background:#2b7fff;font-weight:700' : 'background:none'),
        function () {
          if (settingsTab === d[0]) return;
          settingsTab = d[0];
          openBlockSettingsRefresh(prevMode);
        }));
    });
    var tabBody = [];
    if (settingsTab === 'block') {
      tabBody = [
        groupTitle('一键屏蔽'),
        blockRow,
    section('分类（已选 ' + (s.categories || []).length + ' 个）',
      catNodes, true),
    section('词表', [
      line('自定义屏蔽词，逗号分开：'),
      customInput,
      line('只看模式的词：'),
      onlyInput,
      btnRow([
        mkBtn('保存词表', BTN_RED, function () {
          s.custom = customInput.value.split(/[,，]/)
            .map(function (x) { return x.trim(); })
            .filter(Boolean);
          s.onlyWords = onlyInput.value.split(/[,，]/)
            .map(function (x) { return x.trim(); })
            .filter(Boolean);
          saveBlockSettings(s);
          applyBlocking();
          openBlockSettingsRefresh(prevMode);
        })
      ])
    ], false)
      ];
    } else if (settingsTab === 'mark') {
      tabBody = [
        groupTitle('标记'),
        markRow,
    section('播放设置', [
      (function () {
        var grid = el('div', 'display:grid;grid-template-columns:1fr 1fr 1fr;gap:8px');
        [['播放器记忆', 'playerMemory'], ['断点续播', 'resume'], ['最高画质', 'maxQuality']]
          .forEach(function (item) { grid.appendChild(chip(item[0], item[1])); });
        return grid;
      })(),
      btnRow([
        mkBtn('清除已看标记', BTN, function () {
          saveJsonList('xvdl_watched', []);
          applyBlocking();
          showToast('已看标记已清除');
        }),
        mkBtn('清除续播记录', BTN, function () {
          try { localStorage.removeItem('xvdl_resume'); } catch (e) {}
          showToast('续播记录已清除');
        })
      ])
    ], false)
      ];
    } else if (settingsTab === 'filter') {
      tabBody = [
        groupTitle('筛选'),
        filterRow,
        hideDownloadedRow,
        durationRow,
        viewsRow,
        sortRow,
        groupTitle('浏览'),
        browseRow
      ];
    } else {
      tabBody = [
    section('屏蔽作者（' + authors.length + ' 个）', authorNodes, false),
    section('待下作者（' + pendings.length + ' 个）', pendingNodes, false),
    section('隐藏作者（' + hiddens.length + ' 个）', hiddenNodes, false),
    section('本页被屏蔽（' + lastBlockedList.length + ' 个）',
      videoListNodes(lastBlockedList, {
        emptyText: '这一页没有被屏蔽的视频。',
        onRestore: true
      }), false),
    section('收藏视频（' + favoriteVideos().length + ' 个）',
      videoListNodes(favoriteVideos(), {
        emptyText: '还没有收藏的视频。点封面右下角的「☆ 收藏」就能加进来。',
        onDownload: true,
        onDownloadAll: true,
        onRemove: function (v) { toggleFavoriteVideo(v.id, v.title, v.url); }
      }), false),
    section('观看历史（' + watchHistory().length + ' 个）',
      videoListNodes(watchHistory(), {
        emptyText: '还没有观看记录。',
        searchable: true,
        onDownload: true,
        onRemove: function (v) {
          saveJsonList('xvdl_history',
            watchHistory().filter(function (x) { return x.id !== v.id; }));
        },
        onClear: function () { saveJsonList('xvdl_history', []); },
        clearLabel: '清空历史'
      }), false),
    section('下载队列', [
      (function () {
        var status = line(queueStatusText());
        status.id = 'xv-queue-status';
        return status;
      })(),
      btnRow([
        mkBtn(queuePaused ? '继续下载' : '暂停下载', BTN, function () {
          queuePaused = !queuePaused;
          refreshQueueStatus();
          if (!queuePaused) pumpDownloadQueue();
          openBlockSettingsRefresh(prevMode);
        }),
        mkBtn('清空排队', BTN, function () {
          downloadQueue.forEach(function (job) {
            if (job.btn) setCoverBtnText(job.btn, '⬇', '下载', '⬇ 下载');
          });
          downloadQueue = [];
          refreshQueueStatus();
          openBlockSettingsRefresh(prevMode);
        })
      ])
    ], false),
    section('设置导入导出', [
      btnRow([
        mkBtn('导出设置文件', BTN, exportSettings),
        mkBtn('复制设置', BTN, copySettings)
      ]),
      btnRow([
        mkBtn('从文件导入', BTN, function () { fileInput.click(); }),
        mkBtn('粘贴导入', BTN, function () {
          if (!pasteInput.value.trim()) { alert('先把导出的设置粘贴到下面的框里'); return; }
          importSettingsFromText(pasteInput.value, prevMode);
        })
      ]),
      pasteInput,
      fileInput
    ], false)
      ];
    }
    showPanel([header, countLine, tabRow].concat(tabBody), 'settings');
  }
  // 开关切换后刷新设置面板（不把 prevMode 弄丢）
  function openBlockSettingsRefresh(prevMode) {
    panelMode = prevMode;
    panel.style.display = 'none';
    openBlockSettings();
  }

  /* ================= 屏蔽广告 ================= */

  var AD_DOMAINS = ['exoclick', 'juicyads', 'trafficjunky', 'popads', 'popcash',
    'adsterra', 'hilltopads', 'clickadu', 'propellerads', 'adcash', 'ero-advertising',
    'chaturbate', 'livejasmin', 'bongacams', 'stripchat', 'camsoda', 'myfreecams',
    'cam4', 'flirt4free', 'xlovecam', 'dirtyroulette', 'dating', 'fuckbook',
    'adultfriendfinder', 'ashleymadison', 'benaughty', 'meetcrunch', 'trafficstars',
    'realsrv', 'tsyndicate', 'adxxx', 'clickaine', 'pushground', 'richads'];

  var hiddenAdsOnPage = 0;
  var popupsBlocked = 0;

  function hostOf(url) {
    try { return new URL(url, location.href).hostname.toLowerCase(); }
    catch (e) { return ''; }
  }
  function isAdHost(host) {
    if (!host) return false;
    return AD_DOMAINS.some(function (d) { return host.indexOf(d) !== -1; });
  }
  function isOwnHost(host) {
    return !host || host === location.hostname ||
      /(^|\.)xvideos\d*\.(com|es)$/.test(host) ||
      host.indexOf('google.') !== -1 || host.indexOf('hcaptcha') !== -1 ||
      host.indexOf('cloudflare') !== -1 || host.indexOf('gstatic') !== -1;
  }

  var AD_CSS = [
    'ins.adsbygoogle', '.adsbygoogle',
    '[class*="banner-ad"]', '[id*="banner-ad"]',
    '[class*="ad-container"]', '[id*="ad-container"]',
    '[class*="ads-container"]', '[class*="advertisement"]',
    '[class*="sponsored"]', '[id*="sponsored"]',
    '[class*="promo-block"]', '[class*="promo-banner"]',
    '.exo-native-widget', '[class*="exo-"]', '[id^="exo"]',
    '[class*="juicy"]', '[id*="juicy"]',
    '[class*="trafficjunky"]', '[id*="trafficjunky"]',
    'iframe[src*="exoclick"]', 'iframe[src*="juicyads"]',
    'iframe[src*="trafficjunky"]', 'iframe[src*="adsterra"]',
    'iframe[src*="popads"]', 'iframe[src*="hilltopads"]',
    'a[href*="exoclick"]', 'a[href*="juicyads"]', 'a[href*="trafficjunky"]'
  ].join(',') + '{display:none !important}' +
    '#html5video [class*="skip" i],#html5video [id*="skip" i],' +
    '.video-player [class*="skip" i],[class*="player"] [class*="skip" i],' +
    '#html5video [class*="countdown" i]{display:block !important;' +
    'visibility:visible !important;opacity:1 !important;pointer-events:auto !important}';

  function ensureAdCss(enabled) {
    var style = document.getElementById('xvdl-ad-css');
    if (!style) {
      style = document.createElement('style');
      style.id = 'xvdl-ad-css';
      style.textContent = AD_CSS;
      (document.head || document.documentElement).appendChild(style);
    }
    style.disabled = !enabled;
  }

  function hideAsAd(elm) {
    if (elm.dataset.xvAdHidden) return;
    // 相关视频容器带 with-ad 类名，整块藏会把相关视频全没了：
    // 装着真视频卡片的容器不整藏，只藏里面单个广告卡
    if (!elm.classList.contains('thumb-block') &&
        elm.querySelector && elm.querySelector('.thumb-block')) return;
    if (elm.id === 'related-videos' || elm.id === 'related-playlists' ||
        (elm.classList && elm.classList.contains('related-content'))) return;
    elm.dataset.xvAdHidden = '1';
    collapseAncestors(elm, 'xvAdHidden');
    hiddenAdsOnPage++;
  }
  function unhideAds() {
    document.querySelectorAll('[data-xv-ad-hidden]').forEach(function (elm) {
      delete elm.dataset.xvAdHidden;
    });
    hiddenAdsOnPage = 0;
  }
  // 注：祖先的 ancestor 标记也在上面一并清掉（同名 dataset）

  var PLAYER_SELECTOR = '#html5video, .html5video, #player, .video-player, .xv-player';
  function inPlayer(elm) {
    return !!(elm.closest && elm.closest(PLAYER_SELECTOR));
  }

  // 分类/搜索页的 RED 红框推广块（2027-01-02 实测站点 JS）：
  // 网站脚本把 premium_vids 做成卡片，塞进 .premium-results-line
  // 容器（标题 .premium-results-line-title「在XVIDEOS RED上找到…」
  // + 卡片 + .premium-results-line-see-more「查看RED高级内容」），
  // 插在普通卡片中间，窗口尺寸变了还会重新插入克隆。
  // 只藏卡片的话标题和红框还留着，所以屏蔽 RED 时整块藏掉；
  // 作者主页不藏，RED 页自己点进去也藏，关开关恢复。
  function applyRedPromo() {
    document.querySelectorAll('[data-xv-red-promo-hidden]').forEach(function (elm) {
      delete elm.dataset.xvRedPromoHidden;
    });
    var on = blockSettings().blockRed && !author;
    var hidden = 0;
    var lines = document.querySelectorAll('.premium-results-line');
    if (lines.length) {
      lines.forEach(function (line) {
        if (on) { line.dataset.xvRedPromoHidden = '1'; hidden++; }
        else delete line.dataset.xvRedPromoHidden;
      });
    } else {
      // 容器类名若被网站改掉，至少把标题和「查看高级内容」藏掉
      document.querySelectorAll(
        '.premium-results-line-title, .premium-results-line-see-more')
        .forEach(function (elm) {
          if (on) { elm.dataset.xvRedPromoHidden = '1'; hidden++; }
          else delete elm.dataset.xvRedPromoHidden;
        });
    }
    return hidden;
  }

  // 顶部推广栏（RED 加入/直播/约会/女友那一排）：实测容器
  // #mobile-header-links，横屏同款在底部 #mobile-footer-links，
  // 里面是 mobile-slogan-red / live-cams / mobile-slogan-dating /
  // mobile-slogan-ai-gf 四个链接。整栏藏掉不留空白，关开关恢复。
  // 兜底：容器 id 变了时按链接 class 找共同父栏，只藏装着至少两个
  // 推广链接、不含视频卡片的小容器，避免误伤页头和正文。
  function applyPromoBar() {
    document.querySelectorAll('[data-xv-promo-hidden]').forEach(function (elm) {
      delete elm.dataset.xvPromoHidden;
    });
    var on = blockSettings().hidePromoBar;
    var bars = [];
    ['mobile-header-links', 'mobile-footer-links'].forEach(function (id) {
      var n = document.getElementById(id);
      if (n) bars.push(n);
    });
    if (!bars.length) {
      var parents = [];
      document.querySelectorAll(
        '.mobile-slogan-red, .mobile-slogan-dating, .mobile-slogan-ai-gf')
        .forEach(function (a) {
          var p = a.parentElement;
          if (!p || p === document.body) return;
          if (/^(HEADER|NAV|MAIN|FOOTER)$/.test(p.tagName)) return;
          var hit = null;
          parents.forEach(function (item) { if (item.node === p) hit = item; });
          if (hit) hit.count++;
          else parents.push({ node: p, count: 1 });
        });
      parents.forEach(function (item) {
        if (item.count < 2) return;
        if (item.node.querySelector('video, .thumb-block')) return;
        if (item.node.querySelectorAll('a').length > 6) return;
        bars.push(item.node);
      });
    }
    bars.forEach(function (bar) {
      if (on) bar.dataset.xvPromoHidden = '1';
      else delete bar.dataset.xvPromoHidden;
    });
  }


  // 网站主菜单：已选屏蔽的分类入口也藏掉整行（实测菜单在 #nav，
  // 分类是 li.dyntop-cat > a[href="/c/Arab-159"]，变性/男同是
  // li.dyn > a[href="/trans?fmc=1"] / a[href="/gay?fmc=1"]）。
  // 另有「菜单」开关（默认开）藏 RED视频/简介/女友/游戏/色情明星/频道。
  // 设置一改 applyBlocking 就重跑，这里每次按当前选择重判，取消即恢复。
  function menuLinkSlug(pathname) {
    var dec = function (x) {
      try { return decodeURIComponent(x); } catch (e) { return x; }
    };
    var m = pathname.match(/^\/c\/([^/]+?)(?:-\d+)?\/?$/i);
    if (m) return normCategory(dec(m[1]));
    if (/^\/trans(?:\/|$)/i.test(pathname)) return 'transsexual';
    if (/^\/gay(?:\/|$)/i.test(pathname)) return 'gay';
    m = pathname.match(/^\/switch-sexual-orientation\/([^/]+)\//i);
    if (m) return normCategory(dec(m[1]));
    return '';
  }
  function isMenuLink(a) {
    if (!a.closest || a.closest('#xv-dl-wrap, .thumb-block')) return false;
    if (a.closest('#nav, #main-cats-sub-list, .head__menu-line__main-menu, nav, header')) return true;
    var li = a.closest('li');
    if (li && /(^|\s)(dyn|dyntop-cat)(\s|$)/.test(li.className || '')) return true;
    // 移动端菜单若被网站克隆到别处：装着多个分类链接的列表也算菜单
    var list = a.closest('ul, ol');
    if (!list) return false;
    var count = 0;
    list.querySelectorAll('a[href]').forEach(function (x) {
      var href = x.getAttribute('href') || '';
      if (/^\/(c\/|trans(?:[/?#]|$)|gay(?:[/?#]|$))/.test(href)) count++;
    });
    return count >= 5;
  }
  function isMenuExtraLink(a, url) {
    var path = url.pathname.replace(/\/+$/, '') || '/';
    var cls = typeof a.className === 'string' ? a.className : '';
    var text = (a.textContent || '').replace(/\s+/g, ' ').trim();
    if (/(^|\s)red-ticket(\s|$)/.test(cls)) return true;
    if (/^https?:\/\/([^/]+\.)?xvideos\.red(\/|$)/i.test(a.href || '')) return true;
    if (path === '/profileslist' || path === '/pornstars-index' ||
        path === '/channels-index') return true;
    if (/(^|\s)nutaku-games(\s|$)/.test(cls)) return true;
    if (/^(games?|游戏|遊戲)$/i.test(text)) return true;
    if (/^(girlfriend|ai girlfriend|女友|ai女友|ai 女友)$/i.test(text)) return true;
    // 女友/游戏是外站推广链接，网址参数固定，文字被翻译时靠这个兜底
    if (/[?&]z=(5925570|5907568)(&|$)/.test(url.search || '')) return true;
    return false;
  }
  function applyMenuLinks() {
    document.querySelectorAll('[data-xv-menu-hidden]').forEach(function (elm) {
      delete elm.dataset.xvMenuHidden;
    });
    var settings = blockSettings();
    var blockedCats = settings.categoryBlock
      ? blockedCategorySet(settings) : new Set();
    var menuLinks = document.querySelectorAll(
      '#nav a[href], nav a[href], header a[href], ' +
      'li.dyn > a[href], li.dyntop-cat > a[href], ' +
      '#main-cats-sub-list a[href], .head__menu-line__main-menu a[href]');
    if (menuLinks.length < 5) menuLinks = document.querySelectorAll('a[href]');
    menuLinks.forEach(function (a) {
      if (!isMenuLink(a)) return;
      var url;
      try { url = new URL(a.getAttribute('href'), location.href); }
      catch (e) { return; }
      var slug = menuLinkSlug(url.pathname);
      var hide = !!(slug && blockedCats.has(slug)) ||
        !!(settings.hideMenuExtras && isMenuExtraLink(a, url));
      var row = a.closest('li') || a;
      if (hide) row.dataset.xvMenuHidden = slug && blockedCats.has(slug)
        ? 'category' : 'extra';
      else if (row.dataset.xvMenuHidden) delete row.dataset.xvMenuHidden;
    });
  }

  function applyAds() {
    var enabled = blockSettings().ads;
    ensureAdCss(enabled);
    if (!enabled) { unhideAds(); return; }
    // 先清旧标记再按当前页面重标：网站换了内容/关了某个来源后，
    // 旧标记不清会把已经不该藏的东西一直藏着
    unhideAds();
    // 之前误藏进播放器里的东西先放出来
    document.querySelectorAll(PLAYER_SELECTOR + ' [data-xv-ad-hidden]').forEach(function (elm) {
      delete elm.dataset.xvAdHidden;
    });
    // 旧版误藏的相关视频容器放出来
    document.querySelectorAll('#related-videos[data-xv-ad-hidden], #related-playlists[data-xv-ad-hidden], .related-content[data-xv-ad-hidden]').forEach(function (elm) {
      delete elm.dataset.xvAdHidden;
    });
    hiddenAdsOnPage = document.querySelectorAll('[data-xv-ad-hidden="1"]').length;

    // 1) 外站 iframe 基本都是广告（验证码之类的放行）
    document.querySelectorAll('iframe[src]').forEach(function (frame) {
      if (inPlayer(frame)) return;
      var host = hostOf(frame.getAttribute('src'));
      if (host && !isOwnHost(host)) hideAsAd(frame);
    });

    // 2) 名字里带广告字样的容器（按词段判断，不误伤 download/header）
    var adToken = /(^|[-_\s])(ad|ads|advert|advertisement|banner|promo|sponsor|sponsored|popup|popunder|exo|juicyads|trafficjunky|popads|adsterra)([-_\s]|$)/i;
    document.querySelectorAll('div[id], div[class], section[id], section[class], aside[id], aside[class]')
      .forEach(function (elm) {
        if (elm.closest && elm.closest('#xv-dl-wrap')) return;
        if (inPlayer(elm)) return;
        if (elm.querySelector('video')) return;
        if (elm.querySelector('.thumb-block')) return;
        var name = (elm.id || '') + ' ' + (typeof elm.className === 'string' ? elm.className : '');
        if (adToken.test(name)) hideAsAd(elm);
      });

    // 3) 混在视频列表里的推广块：点出去是外站的
    document.querySelectorAll('.thumb-block').forEach(function (block) {
      var link = block.querySelector('a[href]');
      if (!link) return;
      var host = hostOf(link.getAttribute('href'));
      if (host && !isOwnHost(host)) hideAsAd(block);
    });

    // 4) 指向广告站的链接，连同它所在的推广块一起藏
    document.querySelectorAll('a[href]').forEach(function (a) {
      if (a.closest && a.closest('#xv-dl-wrap')) return;
      if (inPlayer(a)) return;
      if (isAdHost(hostOf(a.getAttribute('href')))) {
        var block = a.closest ? (a.closest('.thumb-block') || a) : a;
        hideAsAd(block);
      }
    });

    // 5) 全屏透明遮罩（点哪都弹广告的那种）和底部贴边横幅
    var vw = window.innerWidth, vh = window.innerHeight;
    document.querySelectorAll('body > div, body > a, body > iframe').forEach(function (elm) {
      if (elm.id === 'xv-dl-wrap') return;
      var cs = window.getComputedStyle(elm);
      if (cs.position !== 'fixed' && cs.position !== 'absolute') return;
      var rect = elm.getBoundingClientRect();
      if (rect.width < vw * 0.7) return;
      var text = (elm.textContent || '').trim();
      if (elm.querySelector('video, form, input')) return;
      if (/cookie|隐私|同意|accept/i.test(text)) return;
      var hasExternal = false;
      elm.querySelectorAll('a[href], iframe[src]').forEach(function (n) {
        var host = hostOf(n.getAttribute('href') || n.getAttribute('src') || '');
        if (host && !isOwnHost(host)) hasExternal = true;
      });
      var coversScreen = rect.height > vh * 0.7;
      var bottomBanner = rect.height > 30 && rect.height < vh * 0.4 &&
        rect.bottom > vh - 4 && hasExternal;
      if ((coversScreen && (hasExternal || text.length < 30)) || bottomBanner) {
        hideAsAd(elm);
      }
    });
  }

  function autoSkipAd() {
    if (!blockSettings().ads) return;
    if (!document.getElementById('html5video') &&
        !document.querySelector('.video-player')) return;
    var candidates = document.querySelectorAll(
      '#html5video button, #html5video a, #html5video div, ' +
      '.video-player button, .video-player a, .video-player div');
    for (var i = 0; i < candidates.length; i++) {
      var elm = candidates[i];
      if (elm.dataset.xvSkipped) continue;
      var name = (elm.id || '') + ' ' +
        (typeof elm.className === 'string' ? elm.className : '');
      var text = (elm.textContent || '').trim();
      var looksSkip = /skip/i.test(name) ||
        /^(skip|跳过|跳過)/i.test(text) ||
        /skip ad|跳过广告|跳過廣告/i.test(text);
      if (!looksSkip) continue;
      var rect = elm.getBoundingClientRect();
      if (rect.width < 10 || rect.height < 10) continue;
      var cs = window.getComputedStyle(elm);
      if (cs.display === 'none' || cs.visibility === 'hidden' || cs.opacity === '0') continue;
      if (elm.disabled) continue;
      elm.dataset.xvSkipped = '1';
      elm.click();
      popupsBlocked++;
      break;
    }
  }
  setInterval(autoSkipAd, 700);

  // 拦弹窗广告：网页想打开外站新窗口直接挡下（本站的放行）
  (function guardPopups() {
    try {
      var pageWindow = (typeof unsafeWindow !== 'undefined') ? unsafeWindow : window;
      var originalOpen = pageWindow.open;
      if (!originalOpen || originalOpen.__xvGuarded) return;
      var guarded = function (url) {
        if (blockSettings().ads && url) {
          var host = hostOf(String(url));
          if (host && !isOwnHost(host)) {
            popupsBlocked++;
            return null;
          }
          if (!host && String(url).indexOf('about:') === 0) {
            popupsBlocked++;
            return null;
          }
        }
        return originalOpen.apply(pageWindow, arguments);
      };
      guarded.__xvGuarded = true;
      pageWindow.open = guarded;
    } catch (e) {}
  })();

  // 点到广告链接也不让它跳走
  document.addEventListener('click', function (e) {
    if (!blockSettings().ads) return;
    var a = e.target && e.target.closest ? e.target.closest('a[href]') : null;
    if (!a) return;
    if (a.closest && a.closest('#xv-dl-wrap')) return;
    if (isAdHost(hostOf(a.getAttribute('href')))) {
      e.preventDefault();
      e.stopPropagation();
    }
  }, true);

  /* ================= 屏蔽作者 ================= */

  var blockedAuthorsCache = null, blockedAuthorsRaw = null;
  function blockedAuthors() {
    var raw = null;
    try { raw = localStorage.getItem('xvdl_blocked_authors'); } catch (e) {}
    if (blockedAuthorsCache && raw === blockedAuthorsRaw) return blockedAuthorsCache;
    var list = [];
    try {
      list = JSON.parse(raw || '[]');
      if (!Array.isArray(list)) list = [];
    } catch (e) { list = []; }
    blockedAuthorsCache = list; blockedAuthorsRaw = raw;
    return list;
  }
  function saveBlockedAuthors(list) {
    try {
      var raw = JSON.stringify(list);
      localStorage.setItem('xvdl_blocked_authors', raw);
      blockedAuthorsCache = list; blockedAuthorsRaw = raw;
    } catch (e) { blockedAuthorsCache = null; }
  }
  function normAuthor(s) {
    return String(s || '').trim().toLowerCase();
  }
  // 待下是正向名单：slug 写法（下划线/连字符/空格）和显示名
  // 任一对上就算，免得作者链接换个写法待下就认不出来、视频被屏蔽没了
  function normAuthorLoose(s) {
    var v = String(s || '').trim().toLowerCase();
    try { v = decodeURIComponent(v); } catch (e) {}
    return v.replace(/^@+/, '').replace(/[\s_.-]+/g, '-')
      .replace(/^-+|-+$/g, '');
  }
  function pendingEntryMatches(a, slug, name) {
    if (typeof a === 'string') a = { slug: a, name: a };
    if (!a || typeof a !== 'object') return false;
    var s = normAuthorLoose(slug), n = normAuthorLoose(name);
    var as = normAuthorLoose(a.slug), an = normAuthorLoose(a.name);
    return !!((s && (s === as || s === an)) ||
      (n && (n === an || n === as)));
  }
  function authorEntryMatches(a, slug, name) {
    // 条目有 slug 只认 slug（同名不同人不能误伤）；
    // 没 slug 的旧记录才退回认名字
    if (typeof a === 'string') a = { slug: a, name: a };
    if (!a || typeof a !== 'object') return false;
    var s = normAuthor(slug), n = normAuthor(name);
    if (a.slug) return !!s && normAuthor(a.slug) === s;
    return !!(n && normAuthor(a.name) === n);
  }
  function isAuthorBlocked(slug, name) {
    if (!normAuthor(slug) && !normAuthor(name)) return false;
    return blockedAuthors().some(function (a) {
      return authorEntryMatches(a, slug, name);
    });
  }
  function blockAuthor(slug, name) {
    slug = normAuthor(slug);
    name = String(name || slug).trim();
    if (!slug && !name) return false;
    var list = blockedAuthors();
    if (list.some(function (a) { return authorEntryMatches(a, slug, name); })) return false;
    list.push({ slug: slug, name: name });
    saveBlockedAuthors(list);
    // 屏蔽和待下不能同时挂着：后点的算数，不然待下视频会被作者屏蔽藏掉
    try {
      saveJsonList('xvdl_pending_authors', pendingAuthors().filter(function (a) {
        return !pendingEntryMatches(a, slug, name);
      }));
      saveJsonList('xvdl_hidden_authors', hiddenAuthors().filter(function (a) {
        return !authorEntryMatches(a, slug, name);
      }));
    } catch (e) {}
    return true;
  }
  function unblockAuthor(slug, name) {
    saveBlockedAuthors(blockedAuthors().filter(function (a) {
      return !authorEntryMatches(a, slug, name);
    }));
  }
  function authorSlugFromHref(href) {
    if (!href) return '';
    var m = String(href).match(
      /\/(?:profiles|channels|amateur-channels|pornstar-channels|model-channels|pornstars|models|amateurs)\/([^/?#]+)/i);
    if (m) {
      try { return decodeURIComponent(m[1]).toLowerCase(); }
      catch (e) { return m[1].toLowerCase(); }
    }
    return '';
  }
  function findAuthorLink(block) {
    var known = block.querySelector(
      'a[href*="/profiles/"], a[href*="/channels/"], a[href*="/amateur-channels/"], a[href*="/pornstar-channels/"], a[href*="/model-channels/"], a[href*="/pornstars/"], a[href*="/models/"], a[href*="/amateurs/"]');
    if (known) return known;
    var links = block.querySelectorAll('a[href]');
    for (var i = 0; i < links.length; i++) {
      var href = links[i].getAttribute('href') || '';
      var text = (links[i].textContent || '').trim();
      if (!text || text.length > 40) continue;
      var m = href.match(/^\/([^/?#]+)\/?$/);
      if (!m) continue;
      var seg = m[1].toLowerCase();
      if (RESERVED.indexOf(seg) !== -1) continue;
      if (/^video\.?[a-z0-9]+$/i.test(seg)) continue;
      return links[i];
    }
    return null;
  }
  function authorSlugOf(link) {
    if (!link) return '';
    var href = link.getAttribute('href') || '';
    var slug = authorSlugFromHref(href);
    if (slug) return slug;
    var m = href.match(/^\/([^/?#]+)\/?$/);
    if (m) {
      try { return decodeURIComponent(m[1]).toLowerCase(); }
      catch (e) { return m[1].toLowerCase(); }
    }
    return '';
  }
  function currentPageAuthor() {
    if (author) return { slug: normAuthor(author.slug), name: author.slug };
    if (isVideoPage) {
      var links = document.querySelectorAll(
        '#video-actions a[href], .uploader a[href], a[href*="/profiles/"], a[href*="/channels/"], a[href*="/amateur-channels/"], a[href*="/pornstar-channels/"], a[href*="/model-channels/"], a[href*="/pornstars/"]');
      for (var i = 0; i < links.length; i++) {
        var slug = authorSlugFromHref(links[i].getAttribute('href'));
        if (slug) {
          return { slug: slug, name: (links[i].textContent || '').trim() || slug };
        }
      }
    }
    return null;
  }

  var toastEl = null, toastTimer = null;
  function showToast(text, undoFn, actionLabel) {
    if (toastEl) toastEl.remove();
    toastEl = el('div', 'position:fixed;left:50%;transform:translateX(-50%);' +
      'bottom:calc(86px + env(safe-area-inset-bottom,0px));z-index:2147483647;' +
      'display:flex;align-items:center;gap:12px;max-width:calc(100vw - 32px);box-sizing:border-box;' +
      'background:rgba(10,18,32,.92);backdrop-filter:blur(12px);-webkit-backdrop-filter:blur(12px);' +
      'border:1px solid rgba(255,255,255,.10);border-radius:999px;padding:10px 16px;color:#fff;' +
      'font-size:14px;box-shadow:0 8px 28px rgba(0,0,0,.5);' +
      'font-family:system-ui,-apple-system,"PingFang SC","Microsoft YaHei",sans-serif');
    toastEl.appendChild(el('span', 'overflow:hidden;text-overflow:ellipsis;white-space:nowrap;min-width:0', text));
    if (undoFn) {
      var undo = el('button', 'border:0;background:none;color:#7db3ff;font-size:14px;' +
        'font-weight:700;cursor:pointer;padding:2px 0;flex:none', actionLabel || '撤销');
      undo.addEventListener('click', function () {
        undoFn();
        if (toastEl) toastEl.remove();
        toastEl = null;
      });
      toastEl.appendChild(undo);
    }
    document.body.appendChild(toastEl);
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () {
      if (toastEl) toastEl.remove();
      toastEl = null;
    }, 6000);
  }

  // 每个视频封面左上角加一个小按钮，点一下屏蔽这个作者
  function addBlockAuthorButton(block, slug, name) {
    if (!slug || block.dataset.xvAuthorBtn) return;
    block.dataset.xvAuthorBtn = '1';
    var host = block.querySelector('.thumb-inside, .thumb') || block;
    if (window.getComputedStyle(host).position === 'static') {
      host.style.position = 'relative';
    }
    var b = el('button', 'position:absolute;top:6px;left:6px;z-index:30;border:0;' +
      'border-radius:999px;padding:5px 10px;background:rgba(0,0,0,.62);color:#fff;' +
      'font-size:12px;cursor:pointer;-webkit-tap-highlight-color:transparent', '屏蔽作者');
    b.addEventListener('click', function (e) {
      e.preventDefault();
      e.stopPropagation();
      blockAuthor(slug, name);
      applyBlocking();
      showToast('已屏蔽作者 ' + (name || slug), function () {
        unblockAuthor(slug, name);
        applyBlocking();
      }, '撤回');
    });
    host.appendChild(b);
  }

  /* ================= 设置导入导出 ================= */

  function settingsExportData() {
    return {
      app: 'xvideos-downloader',
      version: 1,
      exportedAt: new Date().toISOString(),
      block: blockSettings(),
      blockedAuthors: blockedAuthors(),
      favoriteAuthors: favoriteAuthors(),
      pendingAuthors: pendingAuthors(),
      hiddenAuthors: hiddenAuthors(),
      favoriteVideos: favoriteVideos()
    };
  }
  function downloadTextFile(name, text) {
    var blob = new Blob([text], { type: 'application/json;charset=utf-8' });
    var url = URL.createObjectURL(blob);
    var a = document.createElement('a');
    a.href = url;
    a.download = name;
    document.body.appendChild(a);
    a.click();
    setTimeout(function () {
      URL.revokeObjectURL(url);
      a.remove();
    }, 1000);
  }
  function exportSettings() {
    var d = new Date();
    var stamp = d.getFullYear() +
      String(d.getMonth() + 1).padStart(2, '0') +
      String(d.getDate()).padStart(2, '0');
    downloadTextFile('xvideos-屏蔽设置-' + stamp + '.json',
      JSON.stringify(settingsExportData(), null, 2));
    showToast('设置已导出，文件在下载文件夹里');
  }
  function copySettings() {
    var text = JSON.stringify(settingsExportData(), null, 2);
    var done = function () { showToast('设置已复制，可以粘贴保存或发到另一台设备'); };
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(done, function () { prompt('复制这段设置：', text); });
    } else {
      prompt('复制这段设置：', text);
    }
  }
  var lastImportTruncated = [];
  function cleanWordList(list, limit, label) {
    if (!Array.isArray(list)) return null;
    var cleaned = list.filter(function (x) { return typeof x === 'string'; })
      .map(function (x) { return x.trim().slice(0, 60); })
      .filter(Boolean);
    var cap = limit || 500;
    if (cleaned.length > cap && label) {
      lastImportTruncated.push(label + '只导入前 ' + cap + ' 个（共 ' +
        cleaned.length + ' 个）');
    }
    return cleaned.slice(0, cap);
  }
  function importSettingsData(data) {
    lastImportTruncated = [];
    if (!data || typeof data !== 'object' || Array.isArray(data)) {
      throw new Error('bad-format');
    }
    if (data.app != null && data.app !== 'xvideos-downloader') {
      throw new Error('bad-format');
    }
    if ((data.block != null && typeof data.block !== 'object') ||
        (data.settings != null && typeof data.settings !== 'object')) {
      throw new Error('bad-format');
    }
    ['blockedAuthors', 'favoriteAuthors', 'pendingAuthors', 'hiddenAuthors', 'favoriteVideos']
      .forEach(function (key) {
        if (data[key] != null && !Array.isArray(data[key])) {
          throw new Error('bad-format');
        }
      });
    var incoming = data.block || data.settings || data;
    if (!incoming || typeof incoming !== 'object' || Array.isArray(incoming)) {
      throw new Error('bad-format');
    }
    // 裸对象（没 app/block 包裹）至少要带一个认识的设置键，
    // 不然随便粘段 JSON 就把设置冲了
    if (!data.block && !data.settings && data.app == null) {
      var known = ['ai', 'anime', 'ads', 'custom', 'categories',
        'customCategories', 'onlyWords', 'onlyMode', 'categoryBlock'];
      if (!known.some(function (k) { return k in incoming; })) {
        throw new Error('bad-format');
      }
    }
    var current = blockSettings();
    ['ai', 'anime', 'ads', 'elderly', 'fat', 'ebony', 'onlyMode',
     'watchedMark', 'downloadedMark', 'dedupe', 'translate', 'onlyFav',
     'playerMemory', 'resume', 'maxQuality',
     'infiniteScroll', 'onlyHD', 'onlyNew', 'hideDownloaded', 'hidePending', 'showHiddenAuthors', 'categoryBlock', 'blockRed', 'blockCensored', 'hidePromoBar', 'hideMenuExtras'].forEach(function (key) {
      if (typeof incoming[key] === 'boolean') current[key] = incoming[key];
    });
    var custom = cleanWordList(incoming.custom, 500, '自定义词');
    if (custom) current.custom = custom;
    var cats = cleanWordList(incoming.categories, 5000, '分类');
    if (cats) current.categories = cats.map(normCategory);
    // 旧导出里的自定义标签：与真分类同名的并入，纯标签丢弃
    var customCats = cleanWordList(incoming.customCategories, 5000, '自定义分类');
    if (customCats) current.customCategories = customCats.map(normCategory);
    var syncMap = { ai: 'ai', bbw: 'fat', black_woman: 'ebony' };
    if (cats || customCats) {
      sanitizeCategorySettings(current);
    } else {
      Object.keys(syncMap).forEach(function (slug) {
        var idx = current.categories.indexOf(slug);
        if (current[syncMap[slug]] && idx === -1) current.categories.push(slug);
        if (!current[syncMap[slug]] && idx !== -1) current.categories.splice(idx, 1);
      });
    }
    current.categorySyncV2 = true;
    var onlyWords = cleanWordList(incoming.onlyWords, 500, '只看词');
    if (onlyWords) current.onlyWords = onlyWords; // 空数组也照导入（清空）
    ['durationFilter', 'viewsFilter', 'sortMode'].forEach(function (key) {
      if (typeof incoming[key] === 'string') current[key] = incoming[key];
    });
    if (!saveBlockSettings(current)) throw new Error('save-failed');
    if (Array.isArray(data.favoriteVideos)) {
      var favVideoMerged = favoriteVideos();
      var favVideoSeen = new Set(favVideoMerged.map(function (v) { return v.id; }));
      data.favoriteVideos.slice(0, 1000).forEach(function (v) {
        if (v && v.id && v.url && !favVideoSeen.has(v.id)) {
          favVideoSeen.add(v.id);
          favVideoMerged.push({
            id: String(v.id),
            title: String(v.title || '').slice(0, 200),
            url: String(v.url),
            t: v.t || Date.now()
          });
        }
      });
      saveJsonList('xvdl_fav_videos', favVideoMerged);
    }
    var favAuthors = data.favoriteAuthors;
    if (Array.isArray(favAuthors)) {
      var favMerged = favoriteAuthors();
      var favSeen = new Set(favMerged.map(function (a) {
        return normAuthor(a.slug) || normAuthor(a.name);
      }));
      favAuthors.slice(0, 5000).forEach(function (a) {
        if (!a || typeof a !== 'object') return;
        var slug = normAuthor(a.slug);
        var name = String(a.name || a.slug || '').trim().slice(0, 80);
        var key = slug || normAuthor(name);
        if (key && !favSeen.has(key)) {
          favSeen.add(key);
          favMerged.push({ slug: slug, name: name || slug });
        }
      });
      saveJsonList('xvdl_fav_authors', favMerged);
    }
    var pendingIn = data.pendingAuthors || incoming.pendingAuthors;
    if (Array.isArray(pendingIn)) {
      var pendingMerged = pendingAuthors();
      var pendingSeen = new Set(pendingMerged.map(function (a) {
        return normAuthor(a.slug) || normAuthor(a.name);
      }));
      pendingIn.slice(0, 5000).forEach(function (a) {
        var slug = '', name = '';
        if (typeof a === 'string') { slug = normAuthor(a); name = a; }
        else if (a && typeof a === 'object') {
          slug = normAuthor(a.slug);
          name = String(a.name || a.slug || '').trim().slice(0, 80);
        }
        var key = slug || normAuthor(name);
        if (key && !pendingSeen.has(key)) {
          pendingSeen.add(key);
          pendingMerged.push({ slug: slug, name: name || slug });
        }
      });
      saveJsonList('xvdl_pending_authors', pendingMerged);
    }
    var hiddenIn = data.hiddenAuthors || incoming.hiddenAuthors;
    if (Array.isArray(hiddenIn)) {
      var hiddenMerged = hiddenAuthors();
      var hiddenSeen = new Set(hiddenMerged.map(function (a) {
        return normAuthor(a.slug) || normAuthor(a.name);
      }));
      hiddenIn.slice(0, 5000).forEach(function (a) {
        var slug = '', name = '';
        if (typeof a === 'string') { slug = normAuthor(a); name = a; }
        else if (a && typeof a === 'object') {
          slug = normAuthor(a.slug);
          name = String(a.name || a.slug || '').trim().slice(0, 80);
        }
        var key = slug || normAuthor(name);
        if (key && !hiddenSeen.has(key)) {
          hiddenSeen.add(key);
          hiddenMerged.push({ slug: slug, name: name || slug });
        }
      });
      saveJsonList('xvdl_hidden_authors', hiddenMerged);
    }
    var authors = data.blockedAuthors || incoming.blockedAuthors;
    if (Array.isArray(authors)) {
      var merged = blockedAuthors();
      var seen = new Set(merged.map(function (a) { return normAuthor(a.slug) || normAuthor(a.name); }));
      authors.slice(0, 5000).forEach(function (a) {
        var slug = '', name = '';
        if (typeof a === 'string') { slug = normAuthor(a); name = a; }
        else if (a && typeof a === 'object') {
          slug = normAuthor(a.slug);
          name = String(a.name || a.slug || '').trim().slice(0, 80);
        }
        var key = slug || normAuthor(name);
        if (key && !seen.has(key)) {
          seen.add(key);
          merged.push({ slug: slug, name: name || slug });
        }
      });
      if (authors.length > 5000) {
        lastImportTruncated.push('屏蔽作者只导入前 5000 个（共 ' +
          authors.length + ' 个）');
      }
      saveBlockedAuthors(merged);
    }
    return { truncated: lastImportTruncated.slice() };
  }
  function importSettingsFromText(text, prevMode) {
    var data;
    try { data = JSON.parse(text); }
    catch (e) { alert('这段内容看不懂，没导入。确认粘贴的是导出的设置全文。'); return; }
    if (!confirm('导入会覆盖现在的开关和词表，屏蔽作者名单会和现在的合并。确定导入吗？')) return;
    var importResult;
    try {
      importResult = importSettingsData(data);
    } catch (e) {
      alert(e && e.message === 'save-failed'
        ? '保存失败，存储满了，设置没导入。'
        : '这个文件不是本脚本导出的设置，没导入。');
      return;
    }
    applyBlocking();
    openBlockSettingsRefresh(prevMode);
    if (importResult && importResult.truncated.length) {
      alert('设置已导入，但有截断：' + importResult.truncated.join('；'));
    } else {
      showToast('设置已导入');
    }
  }

  /* ================= 浏览增强：已看 / 收藏作者 / 预览 / 翻译 ================= */

  var jsonListCache = {};
  function loadJsonList(key) {
    var raw = null;
    try { raw = localStorage.getItem(key); } catch (e) {}
    var hit = jsonListCache[key];
    if (hit && hit.raw === raw) return hit.val;
    var v = [];
    try {
      v = JSON.parse(raw || '[]');
      if (!Array.isArray(v)) v = [];
    } catch (e) { v = []; }
    jsonListCache[key] = { raw: raw, val: v };
    return v;
  }
  function saveJsonList(key, list) {
    try {
      var raw = JSON.stringify(list);
      localStorage.setItem(key, raw);
      jsonListCache[key] = { raw: raw, val: list };
    } catch (e) { delete jsonListCache[key]; }
  }

  function watchedIds() { return new Set(loadJsonList('xvdl_watched')); }
  function markWatched(id) {
    if (!id) return;
    var list = loadJsonList('xvdl_watched');
    if (list.indexOf(id) === -1) {
      list.push(id);
      if (list.length > 5000) list = list.slice(list.length - 5000);
      saveJsonList('xvdl_watched', list);
    }
  }
  function videoIdFromHref(href) {
    var h = String(href || '');
    var m = h.match(/\/prof-video-click\/[^/]+\/[^/]+\/([a-z0-9]+)\//i);
    if (m) return m[1];
    m = h.match(/\/video\.?([a-z0-9]+)/i);
    return m ? m[1] : '';
  }

  function favoriteAuthors() { return loadJsonList('xvdl_fav_authors'); }
  function isFavoriteAuthor(slug, name) {
    return favoriteAuthors().some(function (a) {
      return authorEntryMatches(a, slug, name);
    });
  }
  function toggleFavoriteAuthor(slug, name) {
    slug = normAuthor(slug);
    name = String(name || slug).trim();
    var list = favoriteAuthors();
    var exists = list.some(function (a) {
      return authorEntryMatches(a, slug, name);
    });
    if (exists) {
      list = list.filter(function (a) {
        return !authorEntryMatches(a, slug, name);
      });
      saveJsonList('xvdl_fav_authors', list);
      return false;
    }
    list.push({ slug: slug, name: name });
    saveJsonList('xvdl_fav_authors', list);
    return true;
  }

  /* ---- 待下作者：标了之后该作者没下过的封面带「待下」标 ---- */
  function pendingAuthors() {
    var raw = loadJsonList('xvdl_pending_authors');
    var clean = [], dirty = false;
    (Array.isArray(raw) ? raw : []).forEach(function (a) {
      if (typeof a === 'string') a = { slug: a, name: a };
      if (!a || typeof a !== 'object') { dirty = true; return; }
      var slug = normAuthor(a.slug), name = String(a.name || a.slug || '').trim();
      if (!slug && !name) { dirty = true; return; }
      if (slug !== a.slug || name !== a.name) dirty = true;
      clean.push({ slug: slug, name: name || slug });
    });
    if (dirty) saveJsonList('xvdl_pending_authors', clean);
    return clean;
  }
  function isPendingAuthor(slug, name) {
    if (!normAuthor(slug) && !normAuthor(name)) return false;
    return pendingAuthors().some(function (a) {
      return pendingEntryMatches(a, slug, name);
    });
  }
  function togglePendingAuthor(slug, name) {
    slug = normAuthor(slug);
    name = String(name || slug).trim();
    if (!slug && !name) return false;
    var list = pendingAuthors();
    var exists = list.some(function (a) {
      return pendingEntryMatches(a, slug, name);
    });
    if (exists) {
      list = list.filter(function (a) {
        return !pendingEntryMatches(a, slug, name);
      });
      saveJsonList('xvdl_pending_authors', list);
      return false;
    }
    list.push({ slug: slug, name: name });
    saveJsonList('xvdl_pending_authors', list);
    // 标了待下就把作者屏蔽撤掉：以前两份名单同时挂着，
    // 作者屏蔽优先，待下视频直接没了；隐藏作者同理撤掉
    try { unblockAuthor(slug, name); } catch (e) {}
    try {
      saveJsonList('xvdl_hidden_authors', hiddenAuthors().filter(function (a) {
        return !authorEntryMatches(a, slug, name);
      }));
    } catch (e) {}
    return true;
  }

  /* ---- 隐藏作者：不讨厌、只是主页不看，和屏蔽作者分开名单 ---- */
  function hiddenAuthors() {
    var raw = loadJsonList('xvdl_hidden_authors');
    var clean = [], dirty = false;
    (Array.isArray(raw) ? raw : []).forEach(function (a) {
      if (typeof a === 'string') a = { slug: a, name: a };
      if (!a || typeof a !== 'object') { dirty = true; return; }
      var slug = normAuthor(a.slug), name = String(a.name || a.slug || '').trim();
      if (!slug && !name) { dirty = true; return; }
      if (slug !== a.slug || name !== a.name) dirty = true;
      clean.push({ slug: slug, name: name || slug });
    });
    if (dirty) saveJsonList('xvdl_hidden_authors', clean);
    return clean;
  }
  function isHiddenAuthor(slug, name) {
    if (!normAuthor(slug) && !normAuthor(name)) return false;
    return hiddenAuthors().some(function (a) {
      return authorEntryMatches(a, slug, name);
    });
  }
  function toggleHiddenAuthor(slug, name) {
    slug = normAuthor(slug);
    name = String(name || slug).trim();
    if (!slug && !name) return false;
    var list = hiddenAuthors();
    var exists = list.some(function (a) {
      return authorEntryMatches(a, slug, name);
    });
    if (exists) {
      list = list.filter(function (a) {
        return !authorEntryMatches(a, slug, name);
      });
      saveJsonList('xvdl_hidden_authors', list);
      return false;
    }
    list.push({ slug: slug, name: name });
    saveJsonList('xvdl_hidden_authors', list);
    // 后点的算数：隐藏了就撤掉屏蔽和待下，不然三份名单打架
    try { unblockAuthor(slug, name); } catch (e) {}
    try {
      saveJsonList('xvdl_pending_authors', pendingAuthors().filter(function (a) {
        return !pendingEntryMatches(a, slug, name);
      }));
    } catch (e) {}
    return true;
  }

  function blockDurationMinutes(block, cachedText) {
    var durEl = block.querySelector('.duration');
    if (durEl) return durationMinutes(durEl.textContent.trim());
    var m = (cachedText || block.textContent || '').match(
      /(\d+\s*小时\s*\d*\s*分钟?|\d+\s*分钟|\d+:\d{2}(?::\d{2})?)/);
    return m ? durationMinutes(m[1]) : 0;
  }
  function durationMatches(minutes) {
    var f = blockSettings().durationFilter || 'all';
    if (f === 'all' || !minutes) return true;
    if (f === 'short') return minutes < 10;
    if (f === 'mid') return minutes >= 10 && minutes <= 20;
    if (f === 'long') return minutes > 20;
    return true;
  }
  function normalizeTitleKey(title, authorName) {
    return (String(title || '').toLowerCase().replace(/[^a-z0-9\u4e00-\u9fff\u3040-\u30ff]+/g, '') +
      '|' + normAuthor(authorName));
  }

  /* ---- 封面预览：点封面条「预览」按钮播放，再点停 ----
     不用长按：长按会触发浏览器自己的菜单（用户 2027-01-02 选按钮） */
  var previewEl = null, previewBtn = null;
  // 封面条按钮是图标+小字两段，改状态时只换两段文字不冲掉结构；
  // 普通按钮（药丸式）没有 _xvSet，就整段换文字
  function setCoverBtnText(btn, icon, label, fallback) {
    if (!btn) return;
    if (btn._xvSet) btn._xvSet(icon, label);
    else btn.textContent = fallback;
  }
  function stopPreview() {
    if (previewEl) { previewEl.remove(); previewEl = null; }
    if (previewBtn) { setCoverBtnText(previewBtn, '▶', '预览', '▶ 预览'); previewBtn = null; }
  }
  function previewUrlOf(block) {
    var img = block.querySelector('img');
    if (!img) return '';
    var direct = img.getAttribute('data-pvv') || img.getAttribute('data-preview') ||
      img.getAttribute('data-videopreview') || '';
    if (direct) return direct.startsWith('//') ? 'https:' + direct : direct;
    var src = img.getAttribute('data-src') || img.getAttribute('src') || '';
    if (/\.jpg|\.jpeg|\.png|\.webp/i.test(src)) {
      return src.replace(/[^/]+$/, 'preview.mp4');
    }
    return '';
  }
  function startPreview(block, btn) {
    stopPreview();
    var url = previewUrlOf(block);
    var host = block.querySelector('.thumb-inside, .thumb') || block;
    if (!url) { showToast('这个视频没有预览'); return false; }
    var video = document.createElement('video');
    video.src = url;
    video.muted = true;
    video.loop = true;
    video.playsInline = true;
    video.setAttribute('playsinline', '');
    video.style.cssText = 'position:absolute;inset:0;width:100%;height:100%;' +
      'object-fit:cover;z-index:20;background:#000;pointer-events:none';
    if (window.getComputedStyle(host).position === 'static') {
      host.style.position = 'relative';
    }
    video.addEventListener('error', function () {
      if (previewEl === video) { stopPreview(); showToast('这个视频没有预览'); }
    });
    host.appendChild(video);
    previewEl = video;
    previewBtn = btn || null;
    if (previewBtn) setCoverBtnText(previewBtn, '■', '停', '■ 停');
    var playPromise = null;
    try { playPromise = video.play(); } catch (e) {}
    if (playPromise && playPromise.catch) {
      playPromise.catch(function () {
        // 播放失败撤掉黑屏遮罩，别留一块黑盖着封面
        if (previewEl === video) { stopPreview(); showToast('这个视频没有预览'); }
      });
    }
    return true;
  }
  function togglePreview(block, btn) {
    if (previewEl && previewBtn === btn) { stopPreview(); return; }
    startPreview(block, btn);
  }
  document.addEventListener('visibilitychange', function () {
    if (document.hidden) stopPreview();
  });

  /* ---- 封面按钮：收藏作者 / 直接下载 ---- */
  function coverButton(text, css, fn) {
    var b = el('button', 'position:absolute;z-index:30;border:0;border-radius:999px;' +
      'padding:5px 10px;background:rgba(0,0,0,.62);color:#fff;font-size:12px;' +
      'cursor:pointer;-webkit-tap-highlight-color:transparent;' + css, text);
    b.addEventListener('click', function (e) {
      e.preventDefault();
      e.stopPropagation();
      fn(b);
    });
    return b;
  }
  function addCoverButtons(block, slug, name, videoUrl, title) {
    if (block.dataset.xvCoverBtns && block.querySelector('button')) return;
    block.dataset.xvCoverBtns = '1';
    var host = block.querySelector('.thumb-inside, .thumb') || block;
    if (window.getComputedStyle(host).position === 'static') {
      host.style.position = 'relative';
    }
    if (slug) {
      var favBtn = coverButton(
        isFavoriteAuthor(slug, name) ? '★ 已收藏' : '☆ 收藏作者',
        'top:6px;right:6px',
        function (b) {
          var nowFav = toggleFavoriteAuthor(slug, name);
          b.textContent = nowFav ? '★ 已收藏' : '☆ 收藏作者';
          showToast(nowFav ? '已收藏作者 ' + (name || slug) : '已取消收藏 ' + (name || slug));
          applyBlocking();
        });
      host.appendChild(favBtn);
    }
    if (videoUrl) {
      var vid = videoIdFromHref(videoUrl);
      var favVideoBtn = coverButton(
        isFavoriteVideo(vid) ? '★ 已收藏' : '☆ 收藏',
        'bottom:6px;right:86px',
        function (b) {
          var nowFav = toggleFavoriteVideo(vid, title, videoUrl);
          b.textContent = nowFav ? '★ 已收藏' : '☆ 收藏';
          showToast(nowFav ? '已收藏这个视频' : '已取消收藏');
        });
      host.appendChild(favVideoBtn);
      var dlBtn = coverButton('⬇ 下载', 'bottom:6px;right:6px', function (b) {
        enqueueDownload(videoUrl, title, b, {
          authorSlug: slug, authorName: name,
          duration: cardDurationSeconds(block), thumb: coverThumbUrl(block)
        });
      });
      host.appendChild(dlBtn);
    }
  }

  /* ---- 已看标记 ---- */
  function markWatchedBadge(block, watched) {
    var img = block.querySelector('img');
    if (img) {
      img.style.filter = watched ? 'grayscale(70%) brightness(.65)' : '';
    }
    var badge = block.querySelector('.xv-watched-badge');
    if (watched && !badge) {
      var host = block.querySelector('.thumb-inside, .thumb') || block;
      if (window.getComputedStyle(host).position === 'static') {
        host.style.position = 'relative';
      }
      badge = el('span', 'position:absolute;bottom:54px;left:6px;z-index:25;' +
        'background:rgba(0,0,0,.68);color:#fff;border-radius:999px;' +
        'padding:3px 9px;font-size:12px;pointer-events:none', '✓ 已看');
      badge.className = 'xv-watched-badge';
      host.appendChild(badge);
    } else if (!watched && badge) {
      badge.remove();
    }
  }

  /* ---- 已下载标记（左上角小标，不挡底部控件和时长） ---- */
  function markDownloadedBadge(block, downloaded) {
    var badge = block.querySelector('.xv-downloaded-badge');
    if (downloaded && !badge) {
      var host = block.querySelector('.thumb-inside, .thumb') || block;
      if (window.getComputedStyle(host).position === 'static') {
        host.style.position = 'relative';
      }
      badge = el('span', 'position:absolute;top:6px;left:6px;z-index:26;' +
        'background:rgba(29,185,84,.92);color:#fff;border-radius:999px;' +
        'padding:2px 8px;font-size:11px;font-weight:700;pointer-events:none;' +
        'white-space:nowrap', '✓ 已下载');
      badge.className = 'xv-downloaded-badge';
      host.appendChild(badge);
    } else if (!downloaded && badge) {
      badge.remove();
    }
  }

  /* ---- 疑似重复标记（只有封面像，橙色；不隐藏，下载前先确认） ---- */
  function markSuspectBadge(block, suspect) {
    var badge = block.querySelector('.xv-suspect-badge');
    if (suspect && !badge) {
      var host = block.querySelector('.thumb-inside, .thumb') || block;
      if (window.getComputedStyle(host).position === 'static') {
        host.style.position = 'relative';
      }
      badge = el('span', 'position:absolute;top:6px;left:6px;z-index:26;' +
        'background:rgba(245,158,11,.95);color:#111;border-radius:999px;' +
        'padding:2px 8px;font-size:11px;font-weight:700;pointer-events:none;' +
        'white-space:nowrap', '疑似重复');
      badge.className = 'xv-suspect-badge';
      host.appendChild(badge);
    } else if (!suspect && badge) {
      badge.remove();
    }
  }

  /* ---- 待下标记（和已下载同一个位置，橙色；已下载优先不叠加） ---- */
  function markPendingBadge(block, pending) {
    var badge = block.querySelector('.xv-pending-badge');
    if (pending && !badge) {
      var host = block.querySelector('.thumb-inside, .thumb') || block;
      if (window.getComputedStyle(host).position === 'static') {
        host.style.position = 'relative';
      }
      badge = el('span', 'position:absolute;top:6px;left:6px;z-index:26;' +
        'background:rgba(245,158,11,.95);color:#111;border-radius:999px;' +
        'padding:2px 8px;font-size:11px;font-weight:700;pointer-events:none;' +
        'white-space:nowrap', '待下');
      badge.className = 'xv-pending-badge';
      host.appendChild(badge);
    } else if (!pending && badge) {
      badge.remove();
    }
  }

  /* ---- 标题翻译 ---- */
  var translateCache = null;
  var translateQueue = [];
  var translateBusy = 0;
  var myMemoryDisabledUntil = 0;
  try {
    myMemoryDisabledUntil = parseInt(
      localStorage.getItem('xvdl_mymemory_disabled_until') || '0', 10) || 0;
  } catch (e) {}
  // MyMemory 配额满时把警告全文塞进 translatedText，绝不能当译文显示/缓存
  function isTranslationWarning(s) {
    return typeof s === 'string' &&
      (/MYMEMORY WARNING|USED ALL AVAILABLE FREE TRANSLATIONS|NEXT AVAILABLE IN|USAGELIMITS/i.test(s) ||
       /^\s*(INVALID|QUERY LENGTH)\b/i.test(s));
  }
  function validTranslation(s) {
    s = typeof s === 'string' ? s.trim() : '';
    return (s && !isTranslationWarning(s)) ? s : '';
  }
  function disableMyMemory() {
    // 警告说 24 小时后恢复，期间只用谷歌/词典，不再反复请求
    myMemoryDisabledUntil = Date.now() + 24 * 60 * 60 * 1000;
    try {
      localStorage.setItem('xvdl_mymemory_disabled_until',
        String(myMemoryDisabledUntil));
    } catch (e) {}
  }
  function loadTranslateCache() {
    if (translateCache) return translateCache;
    try {
      translateCache = JSON.parse(localStorage.getItem('xvdl_translate') || '{}');
    } catch (e) { translateCache = {}; }
    // 清掉旧版已缓存的警告全文，避免更新后还插蓝字
    var dirty = false;
    Object.keys(translateCache).forEach(function (k) {
      if (!validTranslation(translateCache[k])) {
        delete translateCache[k];
        dirty = true;
      }
    });
    if (dirty) saveTranslateCache();
    return translateCache;
  }
  function saveTranslateCache() {
    try {
      var keys = Object.keys(translateCache);
      if (keys.length > 6000) {
        keys.slice(0, keys.length - 6000).forEach(function (k) { delete translateCache[k]; });
      }
      localStorage.setItem('xvdl_translate', JSON.stringify(translateCache));
    } catch (e) {}
  }
  function needsTranslation(title) {
    if (!title || title.length < 4) return false;
    var cjk = (title.match(/[\u4e00-\u9fff]/g) || []).length;
    return cjk / title.length < 0.3;
  }
  function fetchWithTimeout(url, ms) {
    var ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
    var timer = ctrl ? setTimeout(function () { ctrl.abort(); }, ms || 8000) : null;
    return fetch(url, { signal: ctrl ? ctrl.signal : undefined })
      .then(function (r) { if (timer) clearTimeout(timer); return r; })
      .catch(function (e) { if (timer) clearTimeout(timer); throw e; });
  }
  function requestTranslation(title, done) {
    var finished = false;
    var finish = function (v) {
      if (finished) return;
      finished = true;
      done(v);
    };
    var url = 'https://translate.googleapis.com/translate_a/single' +
      '?client=gtx&sl=auto&tl=zh-CN&dt=t&q=' + encodeURIComponent(title);
    var parse = function (text) {
      try {
        var data = JSON.parse(text);
        return validTranslation((data[0] || [])
          .map(function (part) { return part[0] || ''; }).join(''));
      } catch (e) { return ''; }
    };
    var fallback = function () {
      if (finished) return;
      // 配额满已停用：直接失败不插入，只靠谷歌/词典
      if (Date.now() < myMemoryDisabledUntil) { finish(''); return; }
      var url2 = 'https://api.mymemory.translated.net/get?q=' +
        encodeURIComponent(title) + '&langpair=en|zh-CN';
      var parse2 = function (text) {
        try {
          var d = JSON.parse(text);
          var t = d && d.responseData && d.responseData.translatedText;
          var detail = [t, d && d.responseDetails].join(' ');
          // 只有真配额用完才停用 24 小时；普通失败不能把备用翻译关一整天
          if ((d && d.quotaFinished) || isTranslationWarning(detail) ||
              /quota|used all|limit reached/i.test(String((d && d.responseDetails) || ''))) {
            disableMyMemory();
            return '';
          }
          // responseStatus 不是 200 的一律丢弃，不能把错误信息当译文
          if (d && d.responseStatus != null &&
              String(d.responseStatus) !== '200') return '';
          return validTranslation(t);
        } catch (e) { return ''; }
      };
      if (typeof GM_xmlhttpRequest === 'function') {
        GM_xmlhttpRequest({
          method: 'GET', url: url2, timeout: 8000,
          onload: function (res) {
            if (!(res.status >= 200 && res.status < 300)) { finish(''); return; }
            finish(parse2(res.responseText));
          },
          onerror: function () { finish(''); },
          ontimeout: function () { finish(''); }
        });
      } else {
        fetchWithTimeout(url2, 8000).then(function (r) {
          if (!r.ok) { finish(''); return null; }
          return r.text();
        }).then(function (t) { if (t != null) finish(parse2(t)); })
          .catch(function () { finish(''); });
      }
    };
    if (typeof GM_xmlhttpRequest === 'function') {
      GM_xmlhttpRequest({
        method: 'GET',
        url: url,
        timeout: 8000,
        onload: function (res) {
          if (!(res.status >= 200 && res.status < 300)) { fallback(); return; }
          var t = parse(res.responseText);
          if (t) finish(t); else fallback();
        },
        onerror: fallback,
        ontimeout: fallback
      });
    } else {
      fetchWithTimeout(url, 8000).then(function (r) {
        if (!r.ok) { fallback(); return null; }
        return r.text();
      }).then(function (t) {
        if (t == null) return;
        var parsed = parse(t);
        if (parsed) finish(parsed); else fallback();
      }).catch(fallback);
    }
  }
  // 翻译队列：同标题只发一次请求、结果分发给所有卡片；队列有上限，
  // 失败清掉标记让下次重判能重试，不会一张卡永久没翻译
  var translatePending = new Map();
  function enqueueTranslation(title, apply, onFail) {
    var entry = translatePending.get(title);
    if (entry) {
      entry.applies.push(apply);
      if (onFail) entry.onFails.push(onFail);
      return true;
    }
    if (translateQueue.length >= 300) {
      if (onFail) onFail();
      return false;
    }
    entry = { title: title, applies: [apply], onFails: onFail ? [onFail] : [] };
    translatePending.set(title, entry);
    translateQueue.push(entry);
    pumpTranslateQueue();
    return true;
  }
  function pumpTranslateQueue() {
    while (translateBusy < 3 && translateQueue.length) {
      var job = translateQueue.shift();
      translateBusy++;
      (function (job) {
        var finished = false;
        var done = function (translated) {
          if (finished) return;
          finished = true;
          try {
            translated = validTranslation(translated);
            translatePending.delete(job.title);
            if (translated && translated !== job.title) {
              loadTranslateCache()[job.title] = translated;
              saveTranslateCache();
              job.applies.forEach(function (fn) {
                try { fn(translated); } catch (e) {}
              });
            } else {
              job.onFails.forEach(function (fn) {
                try { fn(); } catch (e) {}
              });
            }
          } finally {
            translateBusy--;
            pumpTranslateQueue();
          }
        };
        try { requestTranslation(job.title, done); }
        catch (e) { done(''); }
      })(job);
    }
  }
  function translateTitle(block, title) {
    if (!blockSettings().translate || !needsTranslation(title)) return;
    // 被屏蔽/广告隐藏的卡不入队，免得队列被看不见的卡占满
    if (block.hasAttribute('data-xv-blocked') ||
        block.hasAttribute('data-xv-ad-hidden')) return;
    var oldLine = block.querySelector('.xv-translated-title');
    if (oldLine && isTranslationWarning(oldLine.textContent)) {
      oldLine.remove();
      delete block.dataset.xvTranslated;
    }
    if (block.dataset.xvTranslated) return;
    // 失败退避期内不重试，不然清标记+频繁重判会把翻译接口打爆
    if (Number(block.dataset.xvTranslateRetryAt || 0) > Date.now()) return;
    var titleEl = block.querySelector('.title, p.title, a[href*="/video"]');
    if (!titleEl) return;
    block.dataset.xvTranslated = '1';
    var apply = function (translated) {
      if (!document.contains(block) ||
          block.hasAttribute('data-xv-blocked')) return;
      if (block.querySelector('.xv-translated-title')) return;
      var lineEl = el('div', 'color:#9ecbff;font-size:13px;line-height:1.4;' +
        'margin-top:2px;word-break:break-all', translated);
      lineEl.className = 'xv-translated-title';
      var under = block.querySelector('.thumb-under') || titleEl.parentElement || block;
      under.appendChild(lineEl);
    };
    var cached = validTranslation(loadTranslateCache()[title]);
    if (cached) { apply(cached); return; }
    enqueueTranslation(title, apply, function () {
      delete block.dataset.xvTranslated; // 失败清标记，退避后重试
      block.dataset.xvTranslateRetryAt = String(Date.now() + 30000);
    });
  }

  /* ================= 浏览位置 / 播放器记忆 / 续播 ================= */

  // 点进视频前记下位置和是哪个视频，返回时滚回去
  document.addEventListener('click', function (e) {
    var a = e.target && e.target.closest ? e.target.closest('a[href*="/video"]') : null;
    if (!a) return;
    if (a.closest && a.closest('#xv-dl-wrap')) return;
    var id = videoIdFromHref(a.getAttribute('href'));
    if (id) {
      markWatched(id);
      recordHistory(id, a.getAttribute('title') || a.textContent, a.href);
    }
    try {
      sessionStorage.setItem('xvdl_scroll', JSON.stringify({
        path: location.pathname + location.search,
        y: window.scrollY,
        videoId: id,
        t: Date.now()
      }));
    } catch (err) {}
  }, true);

  var scrollSaveTimer = null;
  window.addEventListener('scroll', function () {
    clearTimeout(scrollSaveTimer);
    scrollSaveTimer = setTimeout(function () {
      try {
        sessionStorage.setItem('xvdl_scroll_pos', JSON.stringify({
          path: location.pathname + location.search,
          y: window.scrollY,
          t: Date.now()
        }));
      } catch (e) {}
    }, 400);
  }, { passive: true });

  function restoreScrollPosition() {
    if (isVideoPage) return;
    var saved = null;
    try { saved = JSON.parse(sessionStorage.getItem('xvdl_scroll') || 'null'); }
    catch (e) {}
    var navType = '';
    try {
      var entries = performance.getEntriesByType('navigation');
      navType = entries && entries[0] ? entries[0].type : '';
    } catch (e) {}
    if (!saved || saved.path !== location.pathname + location.search) {
      if (navType !== 'back_forward') return;
      try { saved = JSON.parse(sessionStorage.getItem('xvdl_scroll_pos') || 'null'); }
      catch (e) { saved = null; }
      if (!saved || saved.path !== location.pathname + location.search) return;
    }
    if (Date.now() - saved.t > 30 * 60 * 1000) return;
    setTimeout(function () {
      var target = null;
      if (saved.videoId) {
        var links = document.querySelectorAll('a[href*="/video"]');
        for (var i = 0; i < links.length; i++) {
          if (videoIdFromHref(links[i].getAttribute('href')) === saved.videoId) {
            target = links[i].closest('.thumb-block') || links[i];
            break;
          }
        }
      }
      if (target) {
        var rect = target.getBoundingClientRect();
        window.scrollTo(0, window.scrollY + rect.top - 90);
      } else if (saved.y) {
        window.scrollTo(0, saved.y);
      }
    }, 700);
  }

  function formatClock(sec) {
    sec = Math.floor(sec);
    var m = Math.floor(sec / 60), s = sec % 60;
    return m + ':' + String(s).padStart(2, '0');
  }

  function setupPlayer() {
    if (!isVideoPage) return;
    var videoId = videoIdFromHref(location.pathname);
    if (videoId) {
      markWatched(videoId);
      recordHistory(videoId, document.title, location.href);
    }
    var tries = 0;
    var timer = setInterval(function () {
      tries++;
      var video = document.querySelector('#html5video video, .video-player video, video');
      if (!video) {
        if (tries > 40) clearInterval(timer);
        return;
      }
      clearInterval(timer);
      initPlayerEnhancements(video, videoId);
    }, 500);
  }

  function initPlayerEnhancements(video, videoId) {
    var settings = blockSettings();

    // 播放器记忆：音量 / 倍速 / 静音
    if (settings.playerMemory) {
      try {
        var mem = JSON.parse(localStorage.getItem('xvdl_player') || '{}');
        if (typeof mem.volume === 'number') video.volume = mem.volume;
        if (typeof mem.muted === 'boolean') video.muted = mem.muted;
        if (typeof mem.rate === 'number' && mem.rate > 0) video.playbackRate = mem.rate;
      } catch (e) {}
      var saveMem = function () {
        try {
          localStorage.setItem('xvdl_player', JSON.stringify({
            volume: video.volume,
            muted: video.muted,
            rate: video.playbackRate
          }));
        } catch (e) {}
      };
      video.addEventListener('volumechange', saveMem);
      video.addEventListener('ratechange', saveMem);
    }

    // 自动最高画质：当前是低清 MP4 而有高清地址时切过去
    if (settings.maxQuality) {
      setTimeout(function () {
        try {
          var p = (typeof unsafeWindow !== 'undefined' && unsafeWindow.html5player) ||
            window.html5player;
          if (!p || !p.url_high || !p.url_low) return;
          var current = video.currentSrc || video.src || '';
          if (current && p.url_low && current.indexOf(p.url_low.split('?')[0]) !== -1) {
            var at = video.currentTime;
            var wasPaused = video.paused;
            video.src = p.url_high;
            video.addEventListener('loadedmetadata', function once() {
              video.removeEventListener('loadedmetadata', once);
              try { video.currentTime = at; } catch (e) {}
              if (!wasPaused) video.play().catch(function () {});
            });
          }
        } catch (e) {}
      }, 1200);
    }

    // 断点续播
    if (settings.resume && videoId) {
      var resumeKey = 'xvdl_resume';
      var loadResume = function () {
        try { return JSON.parse(localStorage.getItem(resumeKey) || '{}'); }
        catch (e) { return {}; }
      };
      var savedAt = loadResume()[videoId];
      if (savedAt && savedAt > 10) {
        var seekOnce = function () {
          if (video.duration && savedAt < video.duration - 15) {
            try { video.currentTime = savedAt; } catch (e) {}
            showToast('已从上次 ' + formatClock(savedAt) + ' 继续播放', function () {
              try { video.currentTime = 0; } catch (e) {}
            }, '从头看');
          }
        };
        if (video.readyState >= 1) seekOnce();
        else video.addEventListener('loadedmetadata', seekOnce, { once: true });
      }
      var lastSave = 0;
      video.addEventListener('timeupdate', function () {
        var now = Date.now();
        if (now - lastSave < 5000) return;
        lastSave = now;
        var all = loadResume();
        if (video.currentTime > 10 &&
            (!video.duration || video.currentTime < video.duration - 15)) {
          all[videoId] = Math.floor(video.currentTime);
        } else {
          delete all[videoId];
        }
        var keys = Object.keys(all);
        if (keys.length > 300) {
          keys.slice(0, keys.length - 300).forEach(function (k) { delete all[k]; });
        }
        try { localStorage.setItem(resumeKey, JSON.stringify(all)); } catch (e) {}
      });
    }
  }

  /* ================= 浏览增强第二批 ================= */

  function parseViews(block) {
    var under = block.querySelector('.thumb-under') || block;
    var matches = (under.textContent || '').match(/([\d.]+)\s*([kKmM万亿])/g) || [];
    var best = 0;
    matches.forEach(function (part) {
      var m = part.match(/([\d.]+)\s*([kKmM万亿])/);
      var n = parseFloat(m[1]) || 0;
      var unit = m[2].toLowerCase();
      var value = unit === 'k' ? n * 1000
        : unit === 'm' ? n * 1000000
        : unit === '万' ? n * 10000
        : unit === '亿' ? n * 100000000 : n;
      if (value > best) best = value;
    });
    return best;
  }
  function parseQuality(block, cachedText) {
    var allText = cachedText || block.textContent || '';
    var m = allText.match(/(2160|1440|1080|720|480|360)\s*p/i);
    if (m) return parseInt(m[1], 10);
    if (/\b4k\b/i.test(allText)) return 2160;
    return 0;
  }
  function parseAgeDays(block, cachedText) {
    var text = cachedText || (block && block.textContent) || '';
    var m = text.match(/(\d+)\s*(分钟|小时|天|周|个月|年)前/);
    if (m) {
      var n = parseInt(m[1], 10);
      if (m[2] === '分钟' || m[2] === '小时') return 0;
      if (m[2] === '天') return n;
      if (m[2] === '周') return n * 7;
      if (m[2] === '个月') return n * 30;
      return n * 365;
    }
    m = text.match(/(\d+)\s*(minute|hour|day|week|month|year)s?\s+ago/i);
    if (m) {
      var n2 = parseInt(m[1], 10);
      var u = m[2].toLowerCase();
      if (u === 'minute' || u === 'hour') return 0;
      if (u === 'day') return n2;
      if (u === 'week') return n2 * 7;
      if (u === 'month') return n2 * 30;
      return n2 * 365;
    }
    return -1;
  }
  function parseRating(block) {
    var m = (block.textContent || '').match(/(\d{1,3})\s*%/);
    return m ? parseInt(m[1], 10) : 0;
  }
  function blockNumericId(block) {
    var dataId = block.getAttribute('data-id') || '';
    if (/^\d+$/.test(dataId)) return parseInt(dataId, 10);
    var m = (block.id || '').match(/(\d+)/);
    return m ? parseInt(m[1], 10) : 0;
  }

  var lastBlockedList = [];
  var KIND_LABELS = {
    ai: 'AI', anime: '动漫', elderly: '老年', fat: '肥胖', ebony: '黑人',
    author: '已屏蔽作者', category: '屏蔽分类', censored: '有码', custom: '自定义词', only: '只看模式',
    duration: '时长不符', dup: '重复', notfav: '非收藏作者', 'hidden-author': '隐藏作者',
    quality: '非高清', views: '不够热门', old: '不是新视频', downloaded: '已下载', pending: '待下'
  };
  function unblockedIds() { return new Set(loadJsonList('xvdl_unblocked')); }
  function restoreBlockedVideo(id) {
    var list = loadJsonList('xvdl_unblocked');
    if (id && list.indexOf(id) === -1) {
      list.push(id);
      saveJsonList('xvdl_unblocked', list);
    }
    applyBlocking();
  }

  function highlightKeyword(block, title) {
    var words = blockSettings().onlyWords || [];
    var lower = ' ' + String(title || '').toLowerCase() + ' ';
    var hit = '';
    for (var i = 0; i < words.length; i++) {
      if (words[i] && lower.indexOf(String(words[i]).toLowerCase()) !== -1) {
        hit = words[i];
        break;
      }
    }
    var badge = block.querySelector('.xv-keyword-badge');
    if (!hit) { if (badge) badge.remove(); return; }
    var titleEl = block.querySelector('.title a, p.title a, .title, p.title');
    if (titleEl) titleEl.style.color = '#ffd54d';
    if (badge) { badge.textContent = '★ ' + hit; return; }
    var host = block.querySelector('.thumb-inside, .thumb') || block;
    if (window.getComputedStyle(host).position === 'static') {
      host.style.position = 'relative';
    }
    badge = el('span', 'position:absolute;top:6px;left:50%;transform:translateX(-50%);' +
      'z-index:25;background:#e62117;color:#fff;border-radius:999px;' +
      'padding:3px 10px;font-size:12px;font-weight:700;pointer-events:none;' +
      'white-space:nowrap', '★ ' + hit);
    badge.className = 'xv-keyword-badge';
    host.appendChild(badge);
  }
  function markNewBadge(block, ageDays) {
    var badge = block.querySelector('.xv-new-badge');
    if (ageDays < 0 || ageDays > 7) { if (badge) badge.remove(); return; }
    if (badge) return;
    var host = block.querySelector('.thumb-inside, .thumb') || block;
    if (window.getComputedStyle(host).position === 'static') {
      host.style.position = 'relative';
    }
    badge = el('span', 'position:absolute;bottom:66px;left:6px;z-index:25;' +
      'background:#1db954;color:#fff;border-radius:999px;padding:3px 9px;' +
      'font-size:12px;font-weight:700;pointer-events:none', '新');
    badge.className = 'xv-new-badge';
    host.appendChild(badge);
  }

  function sortThumbBlocks() {
    var mode = blockSettings().sortMode || 'default';
    if (mode === 'default') return;
    var parents = new Set();
    document.querySelectorAll('.thumb-block').forEach(function (b) {
      if (b.parentElement) parents.add(b.parentElement);
    });
    parents.forEach(function (parent) {
      var blocks = Array.prototype.slice.call(
        parent.querySelectorAll(':scope > .thumb-block'));
      if (blocks.length < 2) return;
      var valueOf = function (b) {
        if (mode === 'duration') return blockDurationMinutes(b);
        if (mode === 'views') return parseViews(b);
        if (mode === 'rating') return parseRating(b);
        if (mode === 'newest') return blockNumericId(b);
        return 0;
      };
      var sorted = blocks.slice().sort(function (a, b) {
        return valueOf(b) - valueOf(a);
      });
      // 顺序已经对了就不动 DOM：以前每次重判都 append 一遍，
      // 自己触发观察器 -> 再重判 -> 再 append，页面一直抖/耗电
      var same = sorted.every(function (b, i) { return b === blocks[i]; });
      if (!same) sorted.forEach(function (b) { parent.appendChild(b); });
    });
  }

  function randomVideo() {
    var links = [];
    document.querySelectorAll('.thumb-block').forEach(function (block) {
      if (block.hasAttribute('data-xv-blocked')) return;
      var a = block.querySelector('a[href*="/video"]');
      if (a) links.push(a.href);
    });
    if (!links.length) { showToast('这一页没有能看的视频'); return; }
    location.href = links[Math.floor(Math.random() * links.length)];
  }

  /* ---- 收藏视频 / 观看历史 ---- */
  function favoriteVideos() { return loadJsonList('xvdl_fav_videos'); }
  function isFavoriteVideo(id) {
    return favoriteVideos().some(function (v) { return v.id === id; });
  }
  function toggleFavoriteVideo(id, title, url) {
    var list = favoriteVideos();
    if (list.some(function (v) { return v.id === id; })) {
      saveJsonList('xvdl_fav_videos', list.filter(function (v) { return v.id !== id; }));
      return false;
    }
    list.unshift({ id: id, title: title || '', url: url, t: Date.now() });
    saveJsonList('xvdl_fav_videos', list.slice(0, 500));
    return true;
  }
  function watchHistory() { return loadJsonList('xvdl_history'); }
  function recordHistory(id, title, url) {
    if (!id || !url) return;
    var list = watchHistory().filter(function (v) { return v.id !== id; });
    list.unshift({
      id: id,
      title: String(title || '').replace(/\s*-\s*XVIDEOS\.COM\s*$/i, '').trim(),
      url: url,
      t: Date.now()
    });
    saveJsonList('xvdl_history', list.slice(0, 500));
  }

  /* ---- 下载队列 ---- */
  var downloadQueue = [];
  var queueRunning = false;
  var queuePaused = false;
  var queueCurrent = '';
  var queueCurrentId = '';
  function queueStatusText() {
    if (!queueRunning && !downloadQueue.length) return '队列是空的';
    return (queuePaused ? '已暂停' : '下载中') +
      (queueCurrent ? '：' + queueCurrent : '') +
      '，排队 ' + downloadQueue.length + ' 个';
  }
  function refreshQueueStatus() {
    var node = document.getElementById('xv-queue-status');
    if (node) node.textContent = queueStatusText();
  }
  function enqueueDownload(videoUrl, title, btn, meta) {
    // 重复检测闸门：强命中跳过并提示，疑似重复先确认。
    // meta 带作者/时长/封面时判得全；没带就靠链接+标题判。
    // 批量入口已整批判过时传 meta.prechecked，别逐个弹窗。
    if (!meta || !meta.prechecked) {
      var cand = { url: videoUrl, title: title || '' };
      if (meta) {
        cand.id = meta.id; cand.authorSlug = meta.authorSlug;
        cand.authorName = meta.authorName; cand.duration = meta.duration;
        cand.thumb = meta.thumb; cand.coverHash = meta.coverHash;
      }
      if (!dupDownloadGateSingle(cand)) return;
    }
    var vid = videoIdFromHref(videoUrl) || videoUrl;
    var dup = queueCurrentId === vid || downloadQueue.some(function (j) {
      return (videoIdFromHref(j.url) || j.url) === vid;
    });
    if (dup) { showToast('这个已经在下载队列里了'); return; }
    downloadQueue.push({ url: videoUrl, title: title || '', btn: btn || null });
    if (btn) setCoverBtnText(btn, '…', '排队', '排队中');
    showToast('已加入下载队列（共 ' + (downloadQueue.length + (queueRunning ? 1 : 0)) + ' 个）');
    refreshQueueStatus();
    pumpDownloadQueue();
  }
  function pumpDownloadQueue() {
    if (queueRunning || queuePaused) return;
    var job = downloadQueue.shift();
    if (!job) { refreshQueueStatus(); return; }
    queueRunning = true;
    queueCurrentId = videoIdFromHref(job.url) || job.url;
    queueCurrent = job.title || '视频';
    refreshQueueStatus();
    if (job.btn) setCoverBtnText(job.btn, '…', '取地址', '取地址…');
    fetchVideoInfo(job.url).then(function (info) {
      var url = pickQualityUrl(info, qualityChoice());
      if (!url) throw new Error('no-url');
      var name = sanitize(decodeEntities(info.title || job.title || 'video'), 100) + '.mp4';
      queueCurrent = name;
      refreshQueueStatus();
      if (job.btn) setCoverBtnText(job.btn, '⬇', '0%', '下载中 0%');
      return gmDownload(url, name, function (pct) {
        if (job.btn) setCoverBtnText(job.btn, '⬇', pct + '%', '下载中 ' + pct + '%');
      });
    }).then(function (result) {
      if (result === 'handed') {
        // 只是交给了浏览器下载器，没确认下完：不标已下载、不提示完成
        if (job.btn) {
          setCoverBtnText(job.btn, '⬇', '已交浏览器', '已交浏览器');
          setTimeout(function () { setCoverBtnText(job.btn, '⬇', '下载', '⬇ 下载'); }, 3000);
        }
        showToast('已交给浏览器下载，去浏览器下载列表看进度');
        return;
      }
      markDownloaded([videoIdFromHref(job.url)]);
      if (job.btn) {
        setCoverBtnText(job.btn, '✓', '已下载', '已下载 ✓');
        setTimeout(function () { setCoverBtnText(job.btn, '⬇', '下载', '⬇ 下载'); }, 3000);
      }
      showToast('下载完成：' + (job.title || '视频'));
      try { if (navigator.vibrate) navigator.vibrate(120); } catch (e) {}
    }).catch(function (err) {
      if (job.btn) setCoverBtnText(job.btn, '⬇', '下载', '⬇ 下载');
      showToast('下载失败：' + failureReason(err));
    }).then(function () {
      queueRunning = false;
      queueCurrent = '';
      queueCurrentId = '';
      refreshQueueStatus();
      pumpDownloadQueue();
    });
  }

  /* ---- 无限滚动 ---- */
  var infiniteLoading = false;
  var infinitePages = 0;
  var infiniteNext = '';
  var infiniteListenerOn = false;
  var infiniteStopped = false; // 真到最后就别被原页链接复活重抓
  var infiniteChain = 0; // 连翻计数放模块级，scheduleInfiniteCheck 不能重置它
  var infiniteVisited = new Set(); // 已抓过的下一页地址，防循环重抓
  var infiniteGeneration = 0; // 站内跳转代次，旧页的抓取结果回来直接丢弃
  var infiniteLoadToken = 0;
  var infinitePrefetch = null; // {url, gen, promise} 下一页预取，只抓不插
  var infiniteLastUrl = ''; // 最近抓过的页地址，停住后靠它推下一页复活
  var infiniteLoadingSince = 0; // 加载开始时间，卡死超时自愈
  var infiniteWatchdogOn = false;
  var infiniteCooldownUntil = 0;
  var infiniteBottomArmed = true; // 滚到底只加载一页，离开底部才重新武装 // 失败/真到末页后冷却，看门狗别无限重试
  // 下一页地址：实测首页是 a.next-page，分类/语言页是 .pagination a.dir.next，
  // 两者都在；再兜底用分页条 current 的 data-page+1 找对应链接。
  // baseUrl 必须是被抓那页的地址，拿当前页地址解析相对链接会解回原页，
  // 表现就是提示加载了下一页、内容还是原来的。
  // 按地址推下一页：实测首页分页是 /new/1、/new/2…（显示页码 N 对应
  // /new/{N-1}，首页本身是第 1 页），Show more 按钮没有 href。
  // 所以 / -> /new/1，/new/1 -> /new/2，搜索 ?p=1 -> ?p=2。
  // 以前推成 /1，抓回来不是下一页，无限滚动到底不加载。
  function deriveNextFromUrl(base) {
    try {
      var bu = new URL(base);
      var pm = bu.search.match(/([?&]p=)(\d+)/);
      if (pm) {
        bu.search = bu.search.replace(/([?&]p=)\d+/,
          '$1' + (parseInt(pm[2], 10) + 1));
        return bu.href;
      }
      var nm = bu.pathname.match(/^(.*\/)(\d+)\/?$/);
      if (nm) { bu.pathname = nm[1] + (parseInt(nm[2], 10) + 1); return bu.href; }
      if (bu.pathname === '/' || bu.pathname === '') {
        if (bu.search) { bu.search += '&p=1'; return bu.href; }
        bu.pathname = '/new/1'; return bu.href;
      }
      bu.pathname = bu.pathname.replace(/\/+$/, '') + '/1';
      return bu.href;
    } catch (e) { return ''; }
  }
  function usableHref(href, base) {
    // 下一页箭头有时是 href="#" / javascript:，以前直接拿它当下一页，
    // 解析回当前页后 validNextUrl 判无效、又堵死后面的兜底推导，
    // infiniteNext 永远为空，到底只剩 Show more 不自动加载
    if (!href || /^\s*(#|javascript:)/i.test(href)) return '';
    try {
      var u = new URL(href, base).href;
      return u.split('#')[0] === String(base).split('#')[0] ? '' : u;
    } catch (e) { return ''; }
  }
  function nextPageUrl(doc, baseUrl) {
    var base = baseUrl || location.href;
    var a = doc.querySelector('a.next-page, a[rel="next"], ' +
      '.pagination a.dir.next, .pagination a.next');
    var ah = a ? usableHref(a.getAttribute('href'), base) : '';
    if (ah) return ah;
    // 分页条真实链接优先：实测首页「最新 2 3 4 5 ... 1001」里
    // 页码 2 的 href 是 /new/1、页码 3 是 /new/2（页码 N = /new/{N-1}），
    // Show more 按钮没有 href。以前先按 Show more 推导、推成 /1 就返回，
    // 永远走不到真实链接，抓的不是下一页、到底不加载。
    try {
      var bp = new URL(base).pathname.replace(/\/+$/, '') || '/';
      var bm = bp.match(/^(.*)\/(\d+)$/);
      var curNum = bm ? parseInt(bm[2], 10) : 0;
      var parent = bm ? (bm[1] || '/') : bp;
      // 首页 / 的下一页是 /new/1；/new/1 的下一页是 /new/2；
      // 其它 /x/1 -> /x/2、/channels/x -> /channels/x/1 同理。
      var want = bp === '/' ? '/new/1'
        : (parent === '/' ? '' : parent) + '/' + (curNum + 1);
      var links = doc.querySelectorAll('.pagination a[href]');
      for (var li = 0; li < links.length; li++) {
        var lh = usableHref(links[li].getAttribute('href'), base);
        if (lh && new URL(lh).pathname.replace(/\/+$/, '') === want) return lh;
      }
    } catch (e) {}
    var cur = doc.querySelector('.pagination a.current[data-page]');
    if (cur) {
      var nextNum = parseInt(cur.getAttribute('data-page'), 10) + 1;
      var link = doc.querySelector(
        '.pagination a[data-page="' + nextNum + '"]');
      var lh2 = link ? usableHref(link.getAttribute('href'), base) : '';
      if (lh2) return lh2;
    }
    // 分页链接被网站藏起/改掉、只剩 Show more（无 href）时，
    // 按当前地址推下一页：/ -> /new/1，/new/1 -> /new/2，搜索 ?p=1 -> ?p=2。
    if (doc.querySelector('#load-more-button, .load-more-button, ' +
        'button[class*="load-more"], a[class*="load-more"]')) {
      var derived = deriveNextFromUrl(base);
      if (derived) return derived;
    }
    return '';
  }
  // 下一页地址必须属于当前页面（路径同前缀或搜索翻页参数），
  // 站内跳转后残留的旧地址直接丢弃重算，免得把别的页内容抓进来
  function validNextUrl(url) {
    if (!url) return false;
    try {
      var u = new URL(url, location.href);
      if (u.origin !== location.origin) return false;
      var cur = location.pathname.replace(/\/+$/, '') || '/';
      var p = u.pathname.replace(/\/+$/, '') || '/';
      var pageParam = function (search) {
        var m = String(search || '').match(/[?&]p=(\d+)/);
        return m ? parseInt(m[1], 10) : null;
      };
      if (p === cur) {
        // 搜索页 ?p=N 必须递增，不能原地打转
        var np = pageParam(u.search);
        if (np == null) return false;
        var cp = pageParam(location.search);
        return cp == null ? np >= 1 : np > cp;
      }
      var lastNum = function (path) {
        var m = path.match(/^(.*)\/(\d+)$/);
        return m ? { parent: m[1] || '/', num: parseInt(m[2], 10) } : null;
      };
      var pn = lastNum(p), cn = lastNum(cur);
      // 分页同级递增：/1 -> /2、/channels/x/1 -> /channels/x/2
      // （following 是相对被抓页算的，离当前地址可能已隔好几页，只要求更大）
      if (pn && cn && pn.parent === cn.parent) return pn.num > cn.num;
      // 首页分页在 /new/ 下面：/ -> /new/1 -> /new/2…（页码 N = /new/{N-1}）。
      // 以前只认 / -> /1，真实的 /new/1 被判无效，无限滚动到底不加载；
      // following 已翻到 /new/2 时当前地址还是 /，也要放行。
      if (cur === '/' && pn && pn.parent === '/new') return pn.num >= 1;
      // 子级页码：/channels/x -> /channels/x/1 或 /videos/1
      if (pn && cur !== '/' &&
          (pn.parent === cur || pn.parent === cur + '/videos')) return true;
      return false;
    } catch (e) { return false; }
  }
  function refreshInfiniteNext() {
    if (infiniteNext && infiniteVisited.has(infiniteNext)) infiniteNext = '';
    if (!validNextUrl(infiniteNext)) {
      infiniteNext = nextPageUrl(document, location.href);
      if (!validNextUrl(infiniteNext) || infiniteVisited.has(infiniteNext)) {
        // 原页链接推不出/已抓过时，按最近抓过的页地址往后推：
        // 以前 infiniteStopped 一置位就永久停住，用户滚到底也不再加载
        var cand = infiniteLastUrl ? deriveNextFromUrl(infiniteLastUrl) : '';
        var guard = 0;
        while (cand && infiniteVisited.has(cand) && guard++ < 10) {
          cand = deriveNextFromUrl(cand);
        }
        infiniteNext = (cand && validNextUrl(cand) &&
          !infiniteVisited.has(cand)) ? cand : '';
      }
    }
    if (infiniteNext) infiniteStopped = false;
    return infiniteNext;
  }
  // 用户决定（2027-01-02）：分类/语言/分区页不用无限滚动，
  // 用网站原分页；主页/搜索保留无限滚动。
  function isCategoryLikePage() {
    return /^\/(c|lang|trans|gay|red|premium)(\/|$)/.test(location.pathname);
  }
  var infiniteCheckTimer = null;
  function nearPageBottom() {
    var vh = (window.visualViewport && window.visualViewport.height) ||
      window.innerHeight;
    if (vh + window.scrollY >=
        document.documentElement.scrollHeight - 800) return true;
    // 网站 Show more / 分页条已经露出来就是到底了：
    // 页脚和悬浮按钮占高时，只按 scrollHeight 算会差一截不触发。
    // 查全部匹配：第一个可能是隐藏的旧按钮，只看它会误判没到底
    var btns = document.querySelectorAll(
      '#load-more-button, .load-more-button, .pagination');
    for (var i = 0; i < btns.length; i++) {
      var r = btns[i].getBoundingClientRect();
      if (r.height > 0 && r.top < vh + 800 && r.bottom > -800) return true;
    }
    return false;
  }
  function scheduleInfiniteCheck() {
    // 只排检查，不重置连翻计数：以前每次 applyBlocking 都排一次，
    // 计数被反复清零，连翻上限永远触发不了
    if (infiniteCheckTimer) return;
    infiniteCheckTimer = setTimeout(function () {
      infiniteCheckTimer = null;
      checkInfiniteScroll();
    }, 180); // 650->180：屏蔽后可见不足时别等大半秒才补页
  }
  // 恢复以前的抓取式无限滚动（v3.9.51 前）：脚本自己抓下一页
  // 把新卡片插入列表，不点网站 Show more 按钮。去重/锚点/计数
  // 修复保留在 applyBlocking 里，重复卡会被清掉且不重复计数。
  function settledVisibleCount(limit) {
    var n = 0;
    var all = document.querySelectorAll('.thumb-block');
    for (var i = 0; i < all.length && n < limit; i++) {
      var b = all[i];
      // 分类还没判完的卡也算可见：它就摆在屏幕上。以前不算，
      // 判定慢时明明满屏视频却以为不足20，无休止补页（用户报）
      if (!b.hasAttribute('data-xv-blocked') &&
          !b.hasAttribute('data-xv-held') &&
          !b.hasAttribute('data-xv-ad-hidden')) n++;
    }
    return n;
  }
  function isHomePage() {
    return location.pathname === '/' || /^\/new\/\d+\/?$/.test(location.pathname);
  }
  // 主页可见硬上限（用户 2027-01-02：有20个就停止，现在还是超）：
  // 一页整批插入、分类异步判定都会让可见冲过20，所以超出的卡
  // 先暂存隐藏；可见被屏蔽掉到上限以下时，先放暂存的补齐，
  // 不够才抓下一页。待下作者的卡优先保留显示，别被暂存藏掉。
  function enforceHomeVisibleCap() {
    var held = document.querySelectorAll('.thumb-block[data-xv-held]');
    if (!isHomePage() || !blockSettings().infiniteScroll) {
      held.forEach(function (b) { delete b.dataset.xvHeld; });
      return;
    }
    var candidates = [];
    document.querySelectorAll('.thumb-block').forEach(function (b, idx) {
      if (b.hasAttribute('data-xv-blocked') ||
          b.hasAttribute('data-xv-ad-hidden')) {
        delete b.dataset.xvHeld;
        return;
      }
      candidates.push({ b: b, idx: idx,
        pending: b.querySelector('.xv-pending-badge') ? 0 : 1 });
    });
    candidates.sort(function (x, y) {
      return x.pending - y.pending || x.idx - y.idx;
    });
    candidates.forEach(function (c, i) {
      if (i < homeVisibleTarget) delete c.b.dataset.xvHeld;
      else c.b.dataset.xvHeld = '1';
    });
  }
  function heldVisibleCount() {
    var n = 0;
    document.querySelectorAll('.thumb-block[data-xv-held]').forEach(function (b) {
      if (!b.hasAttribute('data-xv-blocked') &&
          !b.hasAttribute('data-xv-ad-hidden')) n++;
    });
    return n;
  }
  function checkInfiniteScroll(fromUserScroll) {
    if (isVideoPage || isCategoryLikePage() ||
        !blockSettings().infiniteScroll) return;
    if (Date.now() < suppressInfiniteUntil) {
      // 锚点校正抑制期内别把这次检查丢了：到期补跑，
      // 不然页面短/不能滚时没人再触发，无限滚动就停了
      if (!infiniteCheckTimer) {
        infiniteCheckTimer = setTimeout(function () {
          infiniteCheckTimer = null;
          checkInfiniteScroll();
        }, suppressInfiniteUntil - Date.now() + 30);
      }
      return;
    }
    // 硬上限：主页可见到20立刻停，补页和预取都停（用户 2027-01-02）。
    // 只有用户自己滚到底，才放行下一批20（上限+20，先放暂存卡，
    // 不够才抓页）；看门狗/自动检查永远不放行下一批。
    enforceHomeVisibleCap();
    var target = isHomePage() ? homeVisibleTarget : 20;
    var settledVisible = settledVisibleCount(target);
    if (!nearPageBottom()) infiniteBottomArmed = true;
    if (settledVisible >= target) {
      if (!fromUserScroll || !nearPageBottom()) return; // 满20停，不预取
      if (!infiniteBottomArmed) return; // 到底只放行一批，离开底部再武装
      infiniteBottomArmed = false;
      infiniteChain = 0;
      infiniteCooldownUntil = 0;
      if (isHomePage()) {
        homeVisibleTarget += 20;
        target = homeVisibleTarget;
        enforceHomeVisibleCap(); // 先放暂存的，不够下面才抓页
        settledVisible = settledVisibleCount(target);
        if (settledVisible >= target) return;
      }
    }
    if (Date.now() < infiniteCooldownUntil) return;
    if (infiniteLoading && infiniteLoadingSince &&
        Date.now() - infiniteLoadingSince > 25000) {
      // 加载卡死（请求挂起超过 fetch 超时还没回来）别永久停住
      infiniteLoading = false;
      infiniteLoadingSince = 0;
    }
    if (!refreshInfiniteNext()) return;
    // 自动连翻上限 8 页就停：以前看门狗每 1.5 秒把计数清零，
    // 屏蔽重时可见一直不足 20，就无休止抓页（用户报）。
    // 停下后只有用户滚到底放行下一批时才恢复额度（见上面）。
    if (infiniteChain >= 8 && !infiniteLoading) return;
    loadNextPage();
  }
  function setupInfiniteScroll() {
    infinitePrefetch = null; // 站内跳转后旧页预取作废
    infiniteStopped = false;
    infiniteLastUrl = '';
    infiniteLoadingSince = 0;
    infiniteChain = 0;
    homeVisibleTarget = 20; // 回主页重新从20可见算起
    infiniteBottomArmed = true;
    infiniteVisited = new Set([location.href.split('#')[0]]);
    if (isVideoPage || isCategoryLikePage()) { infiniteNext = ''; return; }
    infiniteNext = nextPageUrl(document, location.href);
    if (!validNextUrl(infiniteNext) || infiniteVisited.has(infiniteNext)) infiniteNext = '';
    if (!infiniteListenerOn) {
      infiniteListenerOn = true;
      var lastScrollCheck = 0;
      // 以前任意下滑/触摸都清零连翻额度：用户正常翻看时额度
      // 一直恢复，补页停不下来。现在额度只在滚到底放行
      // 下一批20时恢复（checkInfiniteScroll 里）。
      // 页面太短滑不动、已经到底时，手指滑动算到底意图。
      ['touchmove', 'wheel'].forEach(function (ev) {
        window.addEventListener(ev, function () {
          if (nearPageBottom()) checkInfiniteScroll(true);
        }, { passive: true });
      });
      window.addEventListener('scroll', function () {
        if (Date.now() < suppressInfiniteUntil) { scheduleInfiniteCheck(); return; }
        // 滚动事件一秒几十次、卡片上千张时每次全扫很卡，节流到 100ms
        var nowS = Date.now();
        if (nowS - lastScrollCheck < 100) return;
        lastScrollCheck = nowS;
        checkInfiniteScroll(true);
      }, { passive: true });
      document.addEventListener('scroll', function () {
        if (Date.now() < suppressInfiniteUntil) { scheduleInfiniteCheck(); return; }
        var nowS2 = Date.now();
        if (nowS2 - lastScrollCheck < 100) return;
        lastScrollCheck = nowS2;
        checkInfiniteScroll(true);
      }, { passive: true, capture: true });
    }
    // 页面太短（屏蔽太多）时不用等滚动，进页面就自动补
    setTimeout(checkInfiniteScroll, 900);
    // 看门狗：已到底静止时滚动事件不再来（滑不动了），
    // 上一轮检查若因加载中/抑制/链上限被吞掉，没人再触发就永久停。
    // 每 1.5 秒复查一次：没到底且可见够时 check 直接返回，不抓页。
    if (!infiniteWatchdogOn) {
      infiniteWatchdogOn = true;
      setInterval(function () {
        if (document.hidden) return;
        checkInfiniteScroll();
      }, 1500);
    }
  }
  function activateLazyImages(root) {
    (root || document).querySelectorAll('.thumb-block img').forEach(function (img) {
      if (img.dataset.xvImgFixed) return;
      if (img.complete && img.naturalWidth > 50) return;
      img.dataset.xvImgFixed = '1';
      img.style.width = '100%';
      img.style.height = 'auto';
      img.style.aspectRatio = '16 / 9';
      img.style.objectFit = 'cover';
      img.style.display = 'block';
      img.style.background = '#111';
      img.style.setProperty('opacity', '1', 'important');
      img.style.setProperty('visibility', 'visible', 'important');
      var node = img;
      while (node && !node.classList.contains('thumb-block')) {
        node.classList.remove('lazy', 'lazyload', 'lazy-load', 'loading');
        node.classList.add('loaded');
        node = node.parentElement;
      }
      var candidates = [];
      var push = function (url) {
        if (!url) return;
        url = String(url).trim();
        if (url.startsWith('//')) url = 'https:' + url;
        if (/^https?:\/\//.test(url) && candidates.indexOf(url) === -1) {
          candidates.push(url);
        }
      };
      var srcset = img.getAttribute('srcset') || img.getAttribute('data-srcset') || '';
      if (srcset) push(srcset.split(',')[0].trim().split(/\s+/)[0]);
      push(img.getAttribute('data-src'));
      push(img.getAttribute('data-original'));
      push(img.getAttribute('src'));
      var pvv = img.getAttribute('data-pvv') || '';
      if (pvv) {
        var folder = pvv.replace(/[^/]+$/, '');
        var folderName = folder.replace(/\/$/, '').split('/').pop();
        if (folderName) {
          push(folder + folderName + '.25.jpg');
          push(folder + folderName + '.15.jpg');
          push(folder + folderName + '.5.jpg');
        }
      }
      if (!candidates.length) return;
      var tryNext = function (index) {
        if (index >= candidates.length) {
          // 图片都加载不出时，用预览小视频的第一帧当封面
          if (pvv && img.parentElement &&
              !img.parentElement.querySelector('.xv-thumb-fallback')) {
            var fallback = document.createElement('video');
            fallback.className = 'xv-thumb-fallback';
            fallback.src = pvv.startsWith('//') ? 'https:' + pvv : pvv;
            fallback.muted = true;
            fallback.playsInline = true;
            fallback.preload = 'metadata';
            fallback.setAttribute('playsinline', '');
            fallback.style.cssText = 'width:100%;height:auto;aspect-ratio:16/9;' +
              'object-fit:cover;display:block;background:#111;pointer-events:none';
            fallback.addEventListener('loadedmetadata', function () {
              try { fallback.currentTime = Math.min(1, fallback.duration / 2 || 0); }
              catch (e) {}
            });
            img.style.display = 'none';
            img.parentElement.insertBefore(fallback, img);
          }
          return;
        }
        var tester = new Image();
        tester.onload = function () {
          if (tester.naturalWidth > 50) {
            img.setAttribute('src', candidates[index]);
          } else {
            tryNext(index + 1);
          }
        };
        tester.onerror = function () { tryNext(index + 1); };
        tester.src = candidates[index];
      };
      tryNext(0);
    });
  }
  function prefetchInfiniteNext() {
    // 主页不预取：到20补页和预取都停，没到20直接抓页补，
    // 预取只会让抓取跑到可见上限前面去
    if (isHomePage()) return;
    if (settledVisibleCount(20) >= 20) return;
    if (!infiniteNext || infiniteLoading || isCategoryLikePage() ||
        !blockSettings().infiniteScroll) return;
    if (infinitePrefetch && infinitePrefetch.url === infiniteNext &&
        infinitePrefetch.gen === infiniteGeneration) return;
    var url = infiniteNext, gen = infiniteGeneration;
    var promise = fetchText(url, true);
    promise.catch(function () {}); // 预取失败不报错，真加载时再抓
    infinitePrefetch = { url: url, gen: gen, promise: promise };
  }
  function loadNextPage() {
    // 以前最多加载 30 页就停：屏蔽多时（已屏蔽 1118 个约 29 页）
    // 正好撞上上限，到底只剩 Show more 不再加载。改成不设页数上限，
    // 靠连翻链上限（模块级 infiniteChain）和 visited 去重防失控。
    if (isCategoryLikePage() || infiniteLoading || !infiniteNext) return;
    if (!blockSettings().infiniteScroll) return;
    // 硬门：可见已到上限（主页20/下一批目标）就不抓页，
    // 连翻定时器/看门狗绕过检查直接调进来也挡住
    enforceHomeVisibleCap();
    var loadTarget = isHomePage() ? homeVisibleTarget : 20;
    if (settledVisibleCount(loadTarget) >= loadTarget) return;
    if (infiniteChain >= 8) return; // 自动连翻上限 8 页，滚到底放行下一批才重置
    if (infiniteVisited.has(infiniteNext)) {
      // 已抓过就往后推一页接着抓，别永久停住
      var skip = deriveNextFromUrl(infiniteNext);
      var sguard = 0;
      while (skip && infiniteVisited.has(skip) && sguard++ < 10) {
        skip = deriveNextFromUrl(skip);
      }
      if (!skip || !validNextUrl(skip)) { infiniteNext = ''; return; }
      infiniteNext = skip;
    }
    infiniteLoading = true;
    infiniteLoadingSince = Date.now();
    infiniteChain++; // 每次真加载都计数，schedule 触发的也算
    var url = infiniteNext;
    infiniteLastUrl = url;
    var gen = infiniteGeneration;
    var token = ++infiniteLoadToken;
    infiniteVisited.add(url);
    var pagePromise;
    if (infinitePrefetch && infinitePrefetch.url === url &&
        infinitePrefetch.gen === gen) {
      pagePromise = infinitePrefetch.promise; // 预取好的直接用
      infinitePrefetch = null;
    } else {
      pagePromise = fetchText(url, true);
    }
    pagePromise.then(function (html) {
      if (gen !== infiniteGeneration) return; // 站内已跳走，旧页结果丢弃
      var doc = new DOMParser().parseFromString(html, 'text/html');
      var following = nextPageUrl(doc, url);
      // 装视频的容器：选装着最多卡片的那个，别拿第一张卡的父级猜
      var container = null, containerCount = 0;
      document.querySelectorAll('.video-listing, .mozaique').forEach(function (c) {
        var n = c.querySelectorAll(':scope > .thumb-block').length;
        if (n > containerCount) { container = c; containerCount = n; }
      });
      if (!container) {
        var firstBlock = document.querySelector('.thumb-block');
        if (!firstBlock || !firstBlock.parentElement) return;
        container = firstBlock.parentElement;
      }
      var existing = new Set();
      document.querySelectorAll(
        '.thumb-block a[href*="/video"], .thumb-block a[href*="prof-video-click"]'
      ).forEach(function (a) {
        existing.add(videoIdFromHref(a.getAttribute('href')));
      });
      loadNextPage._fails = 0;
      var added = 0;
      var addedBlocks = [];
      doc.querySelectorAll('.thumb-block').forEach(function (block) {
        var a = block.querySelector(
          'a[href*="/video"], a[href*="prof-video-click"]');
        var id = a ? videoIdFromHref(a.getAttribute('href')) : '';
        if (!id || existing.has(id)) return;
        existing.add(id);
        var imported = document.importNode(block, true);
        // Show more/分页条若在容器里，新卡片插到它前面，
        // 别让按钮夹在列表中间挡着、看着像到底没加载
        var tailBtn = container.querySelector(
          ':scope > #load-more-button, :scope > .load-more-button, ' +
          ':scope > .pagination');
        if (tailBtn) container.insertBefore(imported, tailBtn);
        else container.appendChild(imported);
        addedBlocks.push(imported);
        added++;
      });
      if (added) {
        infinitePages++;
        infiniteNext = (following && following !== url &&
          !infiniteVisited.has(following) &&
          validNextUrl(following)) ? following : '';
        if (!infiniteNext) {
          // following 推不出（箭头是空锚点/链接被改）时按本页地址推，
          // 以前直接 stopped，滚到底只剩 Show more 不再自动加载
          var cand2 = deriveNextFromUrl(url);
          var g2 = 0;
          while (cand2 && infiniteVisited.has(cand2) && g2++ < 10) {
            cand2 = deriveNextFromUrl(cand2);
          }
          infiniteNext = (cand2 && validNextUrl(cand2)) ? cand2 : '';
        }
        if (!infiniteNext) infiniteStopped = true;
        addedBlocks.forEach(function (b) { activateLazyImages(b); });
        applyBlocking();
        setTimeout(function () {
          addedBlocks.forEach(function (b) { activateLazyImages(b); });
        }, 800);
        var visibleNew = addedBlocks.filter(function (b) {
          return !b.hasAttribute('data-xv-blocked') &&
            !b.hasAttribute('data-xv-held');
        }).length;
        var pageMatch = url.match(/\/(\d+)\/?(?:\?.*)?$/);
        showToast('已加载下一页' + (pageMatch
          ? '（第 ' + (parseInt(pageMatch[1], 10) + 1) + ' 页）' : '') +
          '，新增 ' + added + ' 个' +
          (visibleNew < added ? '（屏蔽了 ' + (added - visibleNew) + ' 个）' : ''));
        // 还没补到上限才连翻下一页；到20立刻停，预取也停。
        // 不提前清 infiniteLoading：以前提前放行，看门狗和连翻
        // 定时器会并行各抓一页，可见直接冲过20（实测36）。
        var chainTarget = isHomePage() ? homeVisibleTarget : 20;
        var settledTotal = settledVisibleCount(chainTarget);
        if (infiniteNext && infiniteChain < 8 && settledTotal < chainTarget) {
          setTimeout(function () {
            if (gen !== infiniteGeneration) return;
            // 执行前复查：这50ms里分类判定/暂存放行可能已补满
            enforceHomeVisibleCap();
            if (settledVisibleCount(chainTarget) < chainTarget) loadNextPage();
          }, 50);
        }
      } else if (doc.querySelectorAll('.thumb-block').length &&
          ((following && following !== url &&
          !infiniteVisited.has(following) && validNextUrl(following)) ||
          (following = deriveNextFromUrl(url),
           following && !infiniteVisited.has(following) &&
           validNextUrl(following))) && infiniteChain < 8 &&
          settledVisibleCount(isHomePage() ? homeVisibleTarget : 20) <
            (isHomePage() ? homeVisibleTarget : 20)) {
        // 整页都是已有的（首页排行变动、翻了上千张后重复页常见）：
        // 以前直接清掉 infiniteNext 永久停住，到底只剩 Show more。
        // 现在跳过这一页接着抓后面的，连跳也算进连翻计数防死循环。
        infinitePages++;
        infiniteNext = following;
        setTimeout(function () {
          if (gen === infiniteGeneration) loadNextPage();
        }, 50);
      } else {
        // 真没下一页了才停；冷却 60 秒防看门狗反复抓末页，
        // 用户再往下滚会清冷却重试
        infiniteStopped = true;
        infiniteNext = '';
        infiniteCooldownUntil = Date.now() + 60000;
        showToast('下一页没有新视频，已停止自动加载');
      }
    }).catch(function () {
      if (gen !== infiniteGeneration) return;
      // 失败把地址从 visited 拿掉，下次滚动还能重试这一页
      infiniteVisited.delete(url);
      var fails = (loadNextPage._fails = (loadNextPage._fails || 0) + 1);
      if (fails <= 5) {
        setTimeout(function () {
          if (gen === infiniteGeneration) {
            infiniteChain = Math.max(0, infiniteChain - 1);
            loadNextPage();
          }
        }, Math.min(15000, 2000 * fails));
      } else {
        loadNextPage._fails = 0;
        infiniteCooldownUntil = Date.now() + 60000;
        showToast('下一页加载失败，检查网络后往下滚重试');
      }
    }).then(function () {
      if (token === infiniteLoadToken) {
        infiniteLoading = false;
        infiniteLoadingSince = 0;
      }
      // 加载完复查一次：还到底/可见还不够就接着补，
      // 别等用户再滚（到底滑不动时滚动事件不会来）
      if (gen === infiniteGeneration) scheduleInfiniteCheck();
    });
  }

  /* ---- 收藏作者更新推送 ----
   * 每 6 小时查一次收藏作者的视频总数，有新增就汇总推送一条
   * （多个作者一起报，不刷屏），并记进「待看更新」列表：
   * 提示错过了也没关系，屏蔽设置里能看到谁更新了、点开直达，
   * 进过作者主页就自动消掉。设置里也能手动立即检查。
   */
  function favUpdatesPending() {
    try {
      var v = JSON.parse(localStorage.getItem('xvdl_fav_updates') || '{}');
      return (v && typeof v === 'object') ? v : {};
    } catch (e) { return {}; }
  }
  function saveFavUpdatesPending(map) {
    try {
      localStorage.setItem('xvdl_fav_updates', JSON.stringify(map));
    } catch (e) {}
  }
  function clearFavUpdate(slug) {
    if (!slug) return;
    var pending = favUpdatesPending();
    var key = String(slug).toLowerCase();
    if (pending[key]) {
      delete pending[key];
      saveFavUpdatesPending(pending);
    }
  }
  function checkFavoriteUpdates(force, onDone) {
    var favs = favoriteAuthors();
    if (!favs.length) {
      if (onDone) onDone('还没有收藏作者');
      return;
    }
    var last = 0;
    try { last = parseInt(localStorage.getItem('xvdl_fav_check_time') || '0', 10); }
    catch (e) {}
    if (!force && Date.now() - last < 6 * 60 * 60 * 1000) return;
    try { localStorage.setItem('xvdl_fav_check_time', String(Date.now())); } catch (e) {}
    var state = {};
    try { state = JSON.parse(localStorage.getItem('xvdl_fav_check') || '{}'); }
    catch (e) {}
    var pending = favUpdatesPending();
    var updates = [];
    var chain = Promise.resolve();
    favs.slice(0, 30).forEach(function (fav) {
      chain = chain.then(function () {
        var slug = fav.slug || normAuthor(fav.name);
        if (!slug) return null;
        var bases = ['/channels/', '/profiles/', '/'];
        var attempt = function (i) {
          if (i >= bases.length) return null;
          return fetchText(location.origin + bases[i] +
            encodeURIComponent(slug) + '/videos/best/0')
            .then(function (text) {
              var data = JSON.parse(text);
              if (!data || !Array.isArray(data.videos)) return attempt(i + 1);
              var count = data.nb_videos || data.videos.length;
              var prev = state[slug];
              if (prev && count > prev) {
                var first = data.videos[0] || {};
                var latestTitle = decodeEntities(
                  first.tf || first.title || '');
                updates.push({
                  slug: slug, name: fav.name || slug,
                  newCount: count - prev, base: bases[i],
                  title: latestTitle
                });
                pending[String(slug).toLowerCase()] = {
                  name: fav.name || slug, newCount: count - prev,
                  base: bases[i], title: latestTitle, at: Date.now()
                };
              }
              state[slug] = count;
              try {
                localStorage.setItem('xvdl_fav_check', JSON.stringify(state));
              } catch (e) {}
              return null;
            })
            .catch(function () { return attempt(i + 1); });
        };
        return attempt(0);
      });
    });
    chain.then(function () {
      saveFavUpdatesPending(pending);
      if (!updates.length) {
        if (onDone) onDone('检查完了，收藏作者暂时没有新视频');
        return;
      }
      var totalNew = updates.reduce(function (sum, u) {
        return sum + u.newCount;
      }, 0);
      var text = updates.length === 1
        ? '收藏作者 ' + updates[0].name + ' 更新了 ' + updates[0].newCount +
          ' 个新视频'
        : updates.length + ' 个收藏作者更新了，共 ' + totalNew + ' 个新视频';
      // 能用系统通知就推一条（油猴环境），随播里走应用提示
      try {
        if (typeof GM_notification === 'function') {
          GM_notification({ title: '收藏作者更新', text: text });
        }
      } catch (e) {}
      showToast(text, function () {
        var u = updates[0];
        location.href = location.origin + u.base +
          encodeURIComponent(u.slug);
      }, '去看看');
      if (onDone) onDone(text);
    });
  }

  /* ---- 视频页翻译 ---- */
  function translateVideoPage() {
    if (!isVideoPage || !blockSettings().translate) return;
    var titleEl = document.querySelector('h1, .page-title, #main h2');
    if (titleEl) {
      var title = (titleEl.textContent || '').trim();
      if (needsTranslation(title)) {
        var cached = loadTranslateCache()[title];
        var applyTitle = function (translated) {
          if (!translated || titleEl.dataset.xvTranslated) return;
          titleEl.dataset.xvTranslated = '1';
          var lineEl = el('div', 'color:#9ecbff;font-size:16px;margin:6px 0', translated);
          titleEl.parentElement.insertBefore(lineEl, titleEl.nextSibling);
        };
        if (cached) applyTitle(cached);
        else {
          enqueueTranslation(title, applyTitle, function () {
            delete titleEl.dataset.xvTranslated;
          });
        }
      }
    }
    document.querySelectorAll('a[href*="/tags/"]').forEach(function (a) {
      var tag = (a.textContent || '').trim();
      if (!needsTranslation(tag) || a.dataset.xvTagTranslated) return;
      a.dataset.xvTagTranslated = '1';
      var cachedTag = loadTranslateCache()[tag];
      var applyTag = function (translated) {
        if (translated) a.textContent = tag + '（' + translated + '）';
      };
      if (cachedTag) applyTag(cachedTag);
      else {
        enqueueTranslation(tag, applyTag, function () {
          delete a.dataset.xvTagTranslated;
        });
      }
    });
  }


  /* ---- 所有标签页翻译 ---- */
  // /tags 共 2000+ 标签：词典命中的立刻显示中文，其余只翻滑到可见区
  // 附近的（IntersectionObserver 预取 600px），走已有翻译队列限 3 并发
  // + 本地缓存，不一次性全翻卡住页面。跟随「标题翻译」开关。
  var TAG_ZH_EXTRA = {
    '18-year-old':'18岁','18yearsold':'18岁','18yo':'18岁','2-on-1':'二对一',
    '3-on-1':'三对一','3d-animation':'3D动漫','3d-hentai':'3D动漫','3some':'三人',
    '4some':'四人','pov':'第一视角','abs':'腹肌','adult':'成人','adult-toys':'成人玩具',
    'africa':'非洲','african':'非洲','ai-generated':'AI生成','all-natural':'纯天然',
    'alternative':'另类','amateur':'业余','amateur-blowjob':'业余口交',
    'amateur-couple':'业余情侣','amateur-milf':'业余辣妈','anal':'肛交','anime':'动漫',
    'asian':'亚洲','ass':'美臀','bbw':'肥胖','bdsm':'BDSM','big-ass':'巨臀',
    'big-tits':'巨乳','blonde':'金发','blowjob':'口交','bondage':'捆绑','brunette':'褐发',
    'cam':'摄像头','chinese':'中国','cosplay':'Cosplay','creampie':'中出','cuckold':'出轨背叛',
    'cumshot':'射颜','ebony':'黑人','femdom':'调教','fisting':'拳交','furry':'Furry',
    'gangbang':'群交','glasses':'眼镜','hairy':'多毛','hentai':'动漫','housewife':'人妻',
    'indian':'印度','interracial':'异族','japanese':'日本','korean':'韩国','latina':'拉丁裔',
    'lesbian':'女同','lingerie':'性感内衣','maid':'女仆','massage':'按摩','masturbation':'自慰',
    'mature':'成熟','milf':'辣妈','mmd':'MMD','nurse':'护士','office':'办公室','oiled':'涂油',
    'orgasm':'高潮','orgy':'群P','outdoor':'户外','pmv':'PMV','pregnant':'孕妇','redhead':'红发',
    'roblox':'Roblox','solo':'单人','squirting':'喷出','stockings':'丝袜','tattoo':'纹身',
    'teacher':'教师','teen':'少女','threesome':'三人','uniform':'制服','voyeur':'偷拍',
    'wife':'人妻','hotwife':'淫妻','arab':'阿拉伯','transsexual':'变性','gay':'男同',
    'uncensored':'无码','censored':'有码','mosaic':'马赛克','madou':'麻豆',
    '1-on-1':'一对一','adult-doll-fetish':'成人娃娃','airplane-position':'飞机式',
    'amateur-porn':'业余','amateur-teen':'业余少女','amateur-xxx':'业余',
    'amateurs':'业余','anal-3d':'3D肛交','anal-fuck':'肛交','anal-sex':'肛交',
    'asian-teen':'亚洲少女','big-boobs':'巨乳','boobs':'乳房','boob':'乳房',
    'pussy':'下体','cock':'阴茎','dick':'阴茎','sex':'性爱','porn':'色情',
    'hardcore':'硬核','fetish':'恋物','foot':'足','feet':'足','panties':'内裤',
    'thong':'丁字裤','bikini':'比基尼','swimsuit':'泳装','schoolgirl':'女学生',
    'college':'大学','dorm':'宿舍','shower':'淋浴','bath':'洗澡','pool':'泳池',
    'beach':'海滩','car':'车内','public':'公共场所','hidden-cam':'偷拍',
    'spy':'偷拍','casting':'试镜','interview':'采访','reality':'真人秀','and':'和','the':'这','with':'与'
  };

  var TAG_WORD_ZH = {
    amateur:'业余',anal:'肛交',ass:'屁股',asian:'亚洲',sex:'性爱',porn:'色情',
    video:'视频',videos:'视频',teen:'少女',milf:'辣妈',creampie:'中出',
    creampies:'中出',fuck:'操',fucking:'操',licking:'舔',fingering:'指交',
    orgasm:'高潮',masturbation:'自慰',slut:'荡妇',whore:'妓女',queen:'女王',
    play:'玩',machine:'机器',mouth:'嘴',pussy:'下体',eating:'吃',shaking:'抖',
    bouncing:'弹',clapping:'拍',drop:'落',spreading:'掰开',worship:'崇拜',
    natural:'天然',all:'全',girl:'女孩',girls:'女孩',woman:'女人',women:'女人',
    man:'男人',men:'男人',boy:'男孩',wife:'妻子',husband:'丈夫',mom:'妈妈',
    mother:'母亲',step:'继',sister:'姐妹',brother:'兄弟',daughter:'女儿',
    father:'父亲',family:'家庭',home:'家里',homemade:'自制',real:'真实',
    couple:'情侣',hot:'火辣',big:'大',small:'小',huge:'巨大',tight:'紧',
    wet:'湿',young:'年轻',old:'老',mature:'成熟',blonde:'金发',brunette:'褐发',
    redhead:'红发',black:'黑人',white:'白人',latina:'拉丁',japanese:'日本',
    chinese:'中国',korean:'韩国',indian:'印度',arab:'阿拉伯',ebony:'黑人',
    bbw:'肥胖',fat:'胖',chubby:'微胖',skinny:'瘦',slim:'苗条',tall:'高',
    short:'矮',long:'长',hair:'头发',hairy:'多毛',bald:'光滑',shaved:'剃毛',
    smooth:'光滑',fake:'假',boobs:'乳房',tits:'乳房',breasts:'乳房',
    nipples:'乳头',butt:'屁股',legs:'腿',feet:'脚',foot:'脚',toes:'脚趾',
    hands:'手',hand:'手',fingers:'手指',face:'脸',lips:'嘴唇',tongue:'舌头',
    throat:'喉咙',deep:'深',dick:'阴茎',cock:'阴茎',cum:'精液',cumshot:'射颜',
    swallow:'吞',sucking:'吸',suck:'吸',blowjob:'口交',handjob:'手交',
    footjob:'足交',titjob:'乳交',doggystyle:'后入',cowgirl:'女上',riding:'骑',
    missionary:'正常位',position:'姿势',hardcore:'硬核',softcore:'软色情',
    lesbian:'女同',gay:'男同',bisexual:'双性恋',trans:'变性',shemale:'变性',
    hentai:'动漫',anime:'动漫',cartoon:'卡通',animated:'动画',animation:'动画',
    cosplay:'Cosplay',maid:'女仆',nurse:'护士',teacher:'教师',student:'学生',
    school:'学校',schoolgirl:'女学生',college:'大学',office:'办公室',
    uniform:'制服',bikini:'比基尼',lingerie:'内衣',stockings:'丝袜',
    panties:'内裤',thong:'丁字裤',dress:'裙子',skirt:'短裙',heels:'高跟鞋',
    massage:'按摩',oil:'油',oiled:'涂油',shower:'淋浴',bath:'洗澡',pool:'泳池',
    beach:'海滩',car:'车里',public:'公共场所',outdoor:'户外',hotel:'酒店',
    bedroom:'卧室',kitchen:'厨房',bathroom:'浴室',sofa:'沙发',bed:'床',
    party:'派对',group:'群',threesome:'三人',orgy:'群P',gangbang:'群交',
    interracial:'异族',cuckold:'出轨',hotwife:'淫妻',housewife:'人妻',
    pregnant:'孕妇',tattoo:'纹身',glasses:'眼镜',piercing:'穿环',
    bondage:'捆绑',bdsm:'BDSM',femdom:'调教',spanking:'打屁股',whipping:'鞭打',
    voyeur:'偷拍',hidden:'隐藏',cam:'摄像头',webcam:'摄像头',casting:'试镜',
    interview:'采访',reality:'真人秀',solo:'单人',alone:'独自',toys:'玩具',
    toy:'玩具',dildo:'假阳具',vibrator:'振动棒',doll:'娃娃',fetish:'恋物',
    feet:'足',armpit:'腋下',belly:'肚子',navel:'肚脐',back:'背',neck:'脖子',
    kissing:'接吻',kiss:'吻',romantic:'浪漫',love:'爱',beautiful:'漂亮',
    sexy:'性感',cute:'可爱',pretty:'漂亮',gorgeous:'美艳',perfect:'完美',
    amazing:'惊艳',incredible:'惊艳',best:'最佳',top:'顶级',new:'新',
    first:'第一次',time:'次',virgin:'处女',innocent:'清纯',shy:'害羞',
    naughty:'调皮',dirty:'淫荡',filthy:'淫荡',nasty:'淫荡',kinky:'变态',
    extreme:'极端',rough:'粗暴',hard:'用力',slow:'慢',fast:'快',loud:'大声',
    moaning:'呻吟',screaming:'尖叫',crying:'哭',laughing:'笑',talking:'说话',
    pov:'第一视角',closeup:'特写',close:'近',up:'上',view:'视角',
    '3d':'3D','2d':'2D',hd:'高清',uhd:'超高清',vr:'VR',asmr:'ASMR',
    japan:'日本',china:'中国',korea:'韩国',india:'印度',thai:'泰国',
    thai:'泰国',vietnamese:'越南',filipina:'菲律宾',indonesian:'印尼',
    russian:'俄罗斯',ukrainian:'乌克兰',german:'德国',french:'法国',
    italian:'意大利',spanish:'西班牙',brazilian:'巴西',mexican:'墨西哥',
    american:'美国',british:'英国',canadian:'加拿大',australian:'澳洲',
    african:'非洲',egyptian:'埃及',turkish:'土耳其',iranian:'伊朗',
    pakistani:'巴基斯坦',bangladeshi:'孟加拉',sri:'斯里',lankan:'兰卡',
    tapes:'录像',tape:'录像',gape:'裂开',hook:'钩',clap:'拍',lick:'舔',
    atp:'肛转阴',airtight:'三洞齐入',angel:'天使',anus:'肛门',anytime:'随时',
    arabic:'阿拉伯语',argentina:'阿根廷',asia:'亚洲',movie:'电影',porno:'色情',
    xxx:'色情',asshole:'肛门',worshiping:'崇拜',worshipping:'崇拜',
    amazing:'惊艳',amiga:'朋友',amigo:'朋友',amante:'情人',amador:'业余',
    amadora:'业余',athletic:'健美',body:'身材',average:'普通',height:'身高',
    proportions:'比例',size:'尺寸',awkward:'尴尬',babe:'宝贝',babes:'宝贝',
    babysitter:'保姆',bareback:'无套',barefoot:'光脚',balls:'睾丸',
    deepthroat:'深喉',throatpie:'喉射',facial:'颜射',squirt:'喷水',
    squirting:'喷水',pissing:'尿',pee:'尿',golden:'黄金',shower:'淋浴',
    vomit:'呕吐',spit:'口水',saliva:'口水',sweat:'汗',smell:'气味',
    tickling:'挠痒',tickle:'挠痒',wrestling:'摔跤',fight:'打架',
    hypnotized:'催眠',hypnosis:'催眠',sleeping:'睡觉',sleep:'睡觉',
    drunk:'醉酒',drugged:'迷药',forced:'强迫',rape:'强奸',blackmail:'勒索',
    cheating:'出轨',caught:'被抓',secret:'秘密',hidden:'隐藏',spy:'偷拍',
    and:'',with:'',to:'',the:'',of:'',in:'',on:'',a:'',my:'',her:'她的',
    his:'他的',she:'她',he:'他',me:'我',you:'你',for:'',by:'',at:'',
    /* 离线补全：2027-01-02 对 /tags 真实2000标签缺词951个全翻 */
    "0":"零","1080p":"1080p","18":"18岁","amateursex":"业余性爱",
    "amatuer":"业余","amature":"业余","analfuck":"肛交","analfucking":"肛交",
    "analsex":"肛交","areolas":"乳晕","assfuck":"肛交","assfucking":"肛交",
    "asslick":"舔肛","asslicking":"舔肛","asstomouth":"肛到口","athetic":"运动型",
    "atm":"肛到口","atogm":"肛转她口","attraction":"吸引","audition":"试镜",
    "aunty":"阿姨","backshots":"后入镜头","baitbus":"诱骗巴士","ball":"球",
    "ballbusting":"踢蛋","balloon":"气球","bang":"猛干","bangbros":"BangBros",
    "barcelona":"巴塞罗那","bathtub":"浴缸","bbc":"黑人巨根","bear":"熊男",
    "beard":"胡子","beast":"野兽","beauty":"美女","beef":"牛肉",
    "beefy":"壮实","behind":"幕后","bhabhi":"嫂子","bigass":"大屁股",
    "bigboobs":"大胸","bigcock":"大鸡巴","bigdick":"大鸡巴","bigtits":"大奶",
    "bisex":"双性恋","bitch":"婊子","bizarre":"怪异","bj":"口交",
    "blackcock":"黑鸡巴","blackhair":"黑发","blacksonboys":"BlacksOnBoys","blackwoman":"黑女",
    "blindfold":"蒙眼","blond":"金发","blondhair":"金发","blow":"吹",
    "blowbang":"群口交","blowing":"口交中","blows":"口交","blue":"蓝色",
    "bodysuit":"连体衣","boots":"靴子","booty":"屁股","boquete":"口交",
    "boss":"老板","bottom":"受","bound":"捆绑","boyfriend":"男友",
    "boyporn":"男孩色情","boysporn":"男孩色情","bra":"胸罩","braces":"牙套",
    "branquinha":"白嫩妞","brasil":"巴西","brasileira":"巴西女","brasileiro":"巴西男",
    "bratty":"任性","brazil":"巴西","brazzers":"Brazzers","breath":"呼吸",
    "breeding":"内射繁育","bribe":"贿赂","bro":"兄弟","broken":"破碎",
    "brokenboys":"破碎男孩","bros":"兄弟","brown":"棕色","brownhair":"棕发",
    "bts":"幕后花絮","bubble":"泡泡","bubbles":"泡泡","buceta":"阴户",
    "buddies":"伙伴","buff":"健壮","bukkake":"群射","bunda":"屁股",
    "bus":"公交车","bush":"阴毛","busty":"丰胸","buttfucking":"肛交",
    "button":"按钮","bwc":"白人巨根","cachonda":"骚女","cage":"笼子",
    "caiu":"流出","calcinha":"内裤","caliente":"火辣","camel":"骆驼",
    "camera":"镜头","camgirl":"直播女","camisinha":"安全套","camporn":"直播黄片",
    "camshow":"直播秀","canada":"加拿大","casada":"已婚女","casal":"情侣",
    "caseiro":"自制","casero":"自制","caseros":"自制","cash":"现金",
    "caucasian":"白人","cbt":"阴囊折磨","cdzinha":"小伪娘","celeb":"名人",
    "celebrity":"名人","cellulite":"橘皮纹","certified":"认证","cfnm":"女穿男裸",
    "chastity":"贞操","chat":"聊天","chaturbate":"Chaturbate","cheat":"出轨",
    "cheerleader":"拉拉队","chick":"小妞","chicks":"小妞们","chile":"智利",
    "chilena":"智利女","christmas":"圣诞","chupada":"口交","chupando":"正在口交",
    "circular":"圆形","circumcised":"割包皮","class":"课堂","classic":"经典",
    "classroom":"教室","classy":"优雅","climax":"高潮","clinic":"诊所",
    "clips":"片段","clit":"阴蒂","clitty":"小阴蒂","clothed":"穿衣",
    "clothes":"衣服","club":"俱乐部","cocksucker":"口交者","cocksuckers":"口交者",
    "cocksucking":"口交","coed":"女学生","coeds":"女学生","cogiendo":"正在做爱",
    "colegiala":"女学生","collar":"项圈","colombia":"哥伦比亚","colombian":"哥伦比亚人",
    "colombiana":"哥伦比亚女","coming":"要射了","commented":"评论","compilation":"合集",
    "condom":"安全套","contest":"比赛","control":"控制","cop":"警察",
    "core":"硬核","corno":"绿帽男","cornudo":"绿帽男","coroa":"熟女",
    "corrida":"射精","corset":"束腰","costume":"服装","costumes":"服装",
    "couch":"沙发","cougar":"熟女","cougars":"熟女","country":"乡村",
    "covered":"戴套","crack":"臀缝","crazy":"疯狂","cream":"奶油",
    "creamy":"浓稠","creep":"猥琐男","crossdresser":"异装者","cub":"小熊男",
    "cuck":"绿帽男","cuckquean":"绿帽女","culo":"屁股","culona":"大臀女",
    "culonas":"大臀女","cuminmouth":"口内射精","cumload":"满精","cumming":"射精中",
    "cunnilingus":"舔阴","cunt":"阴户","cunts":"小穴","curious":"好奇",
    "curly":"卷发","curves":"曲线","curvy":"曲线丰满","cut":"割过",
    "cutie":"小可爱","cuzinho":"小屁眼","czech":"捷克","dad":"爸爸",
    "daddy":"干爹","dance":"舞蹈","dancing":"跳舞","dap":"双穴肛交",
    "daring":"大胆","dark":"黑暗","dating":"约会","ddf":"DDF",
    "defloration":"破处","deflowered":"已破处","degradation":"羞辱","delicia":"尤物",
    "denial":"禁高潮","depraved":"堕落","desi":"南亚人","destroyed":"操坏",
    "deutsch":"德语","deutsche":"德国女","dicksucking":"口交","dilf":"熟男爸爸",
    "doctor":"医生","doggie":"后入式","doggy":"狗爬式","dom":"主人",
    "domina":"女主人","dominant":"主导","dominated":"被主导","domination":"支配",
    "dominatrix":"女主人","door":"门","dotado":"大根男","double":"双",
    "doublepenetration":"双插","dp":"双插","dpp":"双插阴道","drinking":"喝",
    "dripping":"滴水","drooling":"流口水","dudes":"男人","duro":"硬的",
    "dyke":"女同","easy":"好上手","eater":"食者","ecchi":"轻色情",
    "edging":"寸止","ejaculation":"射精","emo":"Emo","en":"在",
    "encouragement":"鼓励","english":"英语","enhanced":"增强","enjoying":"享受",
    "enthusiastic":"热情","erogames":"色情游戏","eroge":"色情游戏","erotic":"情色",
    "erotica":"情色","espanol":"西班牙语","esposa":"妻子","euro":"欧洲",
    "eurobabe":"欧洲美女","european":"欧洲人","eurosex":"欧洲性爱","ever":"曾经",
    "ex":"前任","exercise":"锻炼","exgf":"前女友","exhibition":"露出",
    "exhibitionist":"露出癖","exotic":"异域","eyes":"眼睛","facefuck":"插嘴",
    "facesitting":"坐脸","fantasy":"幻想","farting":"放屁","farts":"屁",
    "fellatio":"口交","female":"女性","femboy":"伪娘","feminine":"女性化",
    "feminization":"女性化","ffm":"两女一男","filled":"灌满","filming":"拍摄",
    "financial":"金融","findom":"金融支配","finger":"手指","fingernails":"指甲",
    "fishnet":"渔网袜","fishnets":"渔网袜","fist":"拳头","fit":"健美",
    "fitness":"健身","flaca":"瘦女","flashing":"露出","flat":"平胸",
    "flexible":"柔韧","flogging":"鞭打","food":"食物","footfetish":"足控",
    "forbidden":"禁忌","foreplay":"前戏","foreskin":"包皮","forest":"森林",
    "foursome":"四人行","francaise":"法国女","france":"法国","freak":"怪癖者",
    "free":"免费","freeuse":"任意使用","friend":"朋友","friends":"朋友",
    "from":"来自","front":"前面","ftv":"FTV","fucked":"被操",
    "fun":"乐趣","funk":"放克","funny":"搞笑","futa":"扶她",
    "futanari":"扶她","gag":"堵嘴","gagging":"干呕","gal":"女孩",
    "game":"游戏","gameplay":"玩法","gang":"团伙","gaping":"张开",
    "gayclips":"男同片段","gaydudes":"男同男","gayemo":"男同emo","gayfuck":"男同性交",
    "gayhardcore":"男同硬核","gaypawn":"男同典当","gayporn":"男同色情","gaysex":"男同性爱",
    "geek":"宅男","gemendo":"呻吟","gemidos":"呻吟","germany":"德国",
    "get":"得到","gets":"得到","getting":"得到","ghetto":"贫民区",
    "giant":"巨大","giantess":"女巨人","gilf":"熟奶奶","ginger":"红发",
    "girlfriend":"女友","girlsfucking":"女孩性爱","girly":"少女","glam":"华丽",
    "glamcore":"魅惑风","glamour":"魅力","glass":"玻璃","glory":"荣耀",
    "gloryhole":"隔墙洞","gloryholes":"寻欢洞","gloves":"手套","goddess":"女神",
    "gonzo":"主观视角","gorda":"胖女","gordibuena":"丰满美女","gordinha":"小胖妹",
    "gordita":"小胖妹","gostosa":"性感女","gostoso":"性感男","goth":"哥特",
    "gozada":"射出","gozando":"高潮中","grande":"大","grandma":"祖母",
    "grandpa":"祖父","granny":"老奶奶","great":"很棒","green":"绿色",
    "groupsex":"群交","guru":"大师","guy":"男人","guys":"小伙们",
    "gym":"健身房","halloween":"万圣节","handcuffs":"手铐","handsfree":"不用手",
    "handsome":"帅哥","hardcoresex":"硬核性爱","hardon":"勃起","hardsex":"激烈性爱",
    "having":"正在","head":"头","heavily":"重重地","hermosa":"美女",
    "hetero":"异性恋","high":"高","highheels":"高跟鞋","hijab":"头巾",
    "hindi":"印地语","hips":"臀部","hispanic":"西语裔","hole":"洞",
    "homevideo":"家庭录像","hood":"兜帽","hooker":"妓女","horny":"发情",
    "hospital":"医院","hotfuck":"火辣性爱","hotporn":"火辣色情","hottie":"尤物",
    "hugecock":"巨根","humiliation":"羞辱","humiliatrix":"羞辱女王","hung":"大家伙",
    "hungarian":"匈牙利","hunk":"猛男","hunks":"猛男","hymen":"处女膜",
    "impregnation":"受孕","indonesia":"印尼","indoor":"室内","infiel":"出轨的",
    "ink":"纹身","inked":"有纹身","innie":"内陷穴","insane":"疯狂",
    "insertion":"插入","inside":"里面","intense":"激烈","interacial":"跨种族",
    "interactive":"互动","inverted":"内翻","italy":"意大利","jav":"日式AV",
    "jeans":"牛仔裤","jerk":"撸管","jerking":"撸管","jerkoff":"撸管",
    "jizz":"精液","job":"工作","jobs":"工作","jock":"体育男",
    "jocks":"运动男","jockstrap":"运动护裆","joi":"撸管指导","joven":"青年",
    "jovencita":"小姑娘","juicy":"多汁","kingdom":"王国","kink":"特殊癖好",
    "labia":"阴唇","lady":"女士","ladyboy":"人妖","large":"大",
    "largedick":"大屌","latex":"乳胶","latin":"拉丁","latino":"拉丁男",
    "leather":"皮革","leche":"精液","leggings":"紧身裤","les":"女同",
    "lesbiansex":"女同性爱","lesbo":"女同","lesbos":"女同们","lets":"让我们",
    "letsdoeit":"LetsDoeIt","lez":"女同","lezbi":"女同","lezdom":"女同调教",
    "light":"光","lima":"利马","linda":"美女","lines":"痕迹",
    "lipstick":"口红","liquid":"液体","little":"小的","live":"直播",
    "livecam":"网络直播","living":"生活","locations":"地点","loira":"金发女",
    "loose":"松","loser":"失败者","lover":"情人","lube":"润滑液",
    "macho":"猛男","madura":"熟女","magic":"魔法","making":"做",
    "male":"男性","maledom":"男主调教","mamada":"口交","mamadas":"口交",
    "mamando":"口交中","manga":"漫画","married":"已婚","mask":"面具",
    "masseur":"男按摩师","masseuse":"女按摩师","massive":"巨大","master":"主人",
    "masterbate":"自慰","masturbacion":"自慰","masturbate":"自慰","masturbating":"自慰",
    "meaty":"肉感","medic":"医护","medical":"医疗","medium":"中等",
    "menage":"三人行","messy":"脏乱","mexicana":"墨西哥女","mexico":"墨西哥",
    "miami":"迈阿密","milfporn":"熟女色情","military":"军人","milk":"奶",
    "miniskirt":"迷你裙","mistress":"女主","mmf":"两男一女","moan":"呻吟",
    "mobile":"手机","model":"模特","mofos":"MOFOS","mommy":"妈咪",
    "money":"钱","moneytalks":"金钱万能","monster":"巨物","monstercock":"巨根",
    "morena":"深肤女","moreno":"深肤男","motel":"汽车旅馆","mouthful":"满口",
    "mujer":"女人","multiple":"多个","muscle":"肌肉","muscles":"肌肉",
    "muscular":"肌肉男","music":"音乐","muslim":"穆斯林","na":"在",
    "nails":"指甲","naked":"裸体","nalgona":"大屁股女","namorada":"女朋友",
    "naturaltits":"原生胸","negao":"黑人壮汉","negra":"黑人女","negro":"黑人男",
    "nerd":"书呆子","net":"网络","netorare":"寝取","newbie":"新手",
    "next":"隔壁","nice":"不错","nigeria":"尼日利亚","ninfeta":"少女",
    "nipple":"乳头","no":"不","nose":"鼻子","novel":"小说",
    "novia":"女朋友","novice":"新手","novinha":"小姑娘","novinho":"小伙子",
    "nude":"裸体","nudes":"裸照","nuru":"凝胶按摩","nurugel":"滑溜凝胶",
    "nurumassage":"滑溜按摩","nylon":"尼龙","nylons":"尼龙袜","off":"脱下",
    "officer":"警官","older":"更年长","oldvsyoung":"老少对决","oldyoung":"老少",
    "one":"一个","onion":"洋葱","only":"仅","oppai":"巨乳",
    "oral":"口交","oralsex":"口交","orgame":"高潮","orgasmo":"高潮",
    "orgasmus":"高潮","oriental":"东方人","outfit":"服装","outie":"外翻穴",
    "outinpublic":"公开场所","outside":"户外","pain":"疼痛","paja":"手淫",
    "pale":"苍白","panty":"内裤","pantyhose":"连裤袜","pareja":"情侣",
    "park":"公园","parody":"戏仿","pasivo":"被动方","passion":"激情",
    "passionate":"热情","passivo":"被动方","pau":"鸡巴","pauzudo":"大屌男",
    "pawg":"大屁股白女","pawn":"典当","pawnshop":"当铺","pay":"付费",
    "pc":"电脑","pear":"梨","peeping":"偷窥","pegging":"反向肛交",
    "peituda":"大胸女","pendeja":"蠢货女","pene":"阴茎","penetration":"插入",
    "penis":"阴茎","people":"人们","perfil":"个人主页","perra":"母狗",
    "perrito":"后入式","peru":"秘鲁","peruana":"秘鲁女","pervert":"变态",
    "perverted":"变态的","petite":"娇小","phat":"翘臀","photo":"照片",
    "physicalexamination":"体检","physicals":"体检","pickup":"搭讪","pie":"派",
    "pierced":"穿孔","pig":"猪","pigtails":"双马尾","pija":"阴茎",
    "piledriver":"打桩式","pinay":"菲律宾女","pink":"粉嫩","piss":"尿",
    "playboy":"花花公子","plug":"肛塞","plump":"丰满","plumper":"丰满女",
    "point":"点","police":"警察","polla":"阴茎","pornstar":"色情明星",
    "pornstars":"色情明星","porra":"精液","pounding":"猛插","price":"价格",
    "prima":"表妹","princess":"公主","private":"私密","profile":"资料页",
    "prolapse":"脱垂","prostitute":"妓女","puba":"普巴","puffy":"肿胀",
    "puke":"呕吐","pump":"抽动","punheta":"手淫","punish":"惩罚",
    "punished":"受罚","punishing":"惩罚","punishment":"惩罚","punk":"朋克",
    "pussyfucking":"操小穴","pussylicking":"舔阴","pussysex":"阴道性交","puta":"婊子",
    "putinha":"小婊子","putita":"小婊子","rabuda":"大臀女","raw":"无套",
    "realamateur":"真素人","realsex":"真做","rebolando":"扭臀","red":"红色",
    "relationship":"关系","relax":"放松","republic":"共和国","retro":"复古",
    "reverse":"反向","reversecowgirl":"反向骑乘","rica":"性感女","rico":"有钱男",
    "ride":"骑乘","rimjob":"舔肛","rimming":"舔肛","risky":"危险",
    "rola":"鸡巴","role":"角色","roleplay":"角色扮演","rookie":"新手",
    "room":"房间","roommate":"室友","rope":"绳子","roughsex":"粗暴性爱",
    "round":"圆润","rub":"摩擦","rubbing":"摩擦","rubia":"金发女",
    "ruined":"毁掉","rule34":"34法则","safada":"淫荡女","safado":"淫荡男",
    "sagging":"下垂","saggy":"下垂","sapphic":"女同","sapphicerotica":"女同情色",
    "satin":"缎面","scenes":"场景","scissoring":"剪刀式","secretary":"秘书",
    "seduction":"诱惑","sem":"没有","semen":"精液","sensual":"性感",
    "sentando":"骑坐","sexo":"性爱","sextape":"性爱录像","sextoy":"情趣玩具",
    "sfm":"源氏动画","shape":"身材","shavedpussy":"无毛小穴","shaving":"剃毛",
    "shoes":"鞋子","shoot":"拍摄","shop":"店铺","shoplift":"商店盗窃",
    "shoplifter":"商店窃贼","shoplifting":"商店盗窃","shoplyfter":"商店窃贼","shorthair":"短发",
    "shot":"一发","show":"表演","side":"侧面","siririca":"女自慰",
    "sis":"姐妹","sissification":"娘化调教","sissy":"伪娘","sitting":"坐着",
    "sized":"尺寸","skin":"皮肤","slapping":"拍打","slave":"奴隶",
    "slimthick":"瘦而丰满","sloppy":"湿滑","slutty":"荡妇","smalltits":"小乳",
    "smoking":"抽烟","sneakers":"运动鞋","sniffing":"嗅闻","soapy":"肥皂泡",
    "socks":"袜子","soles":"脚底","soloboy":"独自男孩","son":"儿子",
    "southern":"南方","spa":"水疗","spacious":"宽敞","spain":"西班牙",
    "spank":"打屁股","special":"特别","speculum":"扩阴器","sperm":"精子",
    "spinner":"娇小女孩","spitting":"吐口水","spoon":"勺抱式","spooning":"勺式",
    "sports":"运动","spreadeagle":"大字张开","spycam":"针孔偷拍","squirter":"潮吹女",
    "squirters":"喷潮女","ssbbw":"超胖女","stallion":"种马","standing":"站立",
    "states":"州","stealing":"偷窃","stepbro":"继兄弟","stepbrother":"继兄弟",
    "stepdad":"继父","stepdaddy":"继父","stepdaughter":"继女","stepfamily":"重组家庭",
    "stepfantasy":"继亲幻想","stepfather":"继父","stepmom":"继母","stepmommy":"继母",
    "stepmother":"继母","stepsiblings":"继亲手足","stepsis":"继姐妹","stepsister":"继姐妹",
    "stepson":"继子","story":"故事","storyline":"剧情线","straight":"异性恋",
    "stranger":"陌生人","strap":"绑带","strapon":"穿戴假屌","straps":"吊带",
    "street":"街道","stretching":"拉伸","strip":"脱衣","stripper":"脱衣舞者",
    "stripping":"脱衣","striptease":"脱衣舞","stroking":"撸动","stud":"猛男",
    "studs":"种马","style":"风格","sub":"臣服者","submission":"臣服",
    "submissive":"顺从","suckers":"吸吮者","suckingcock":"吸鸡巴","suckingdick":"吸鸡巴",
    "super":"超级","suruba":"群交","swap":"交换","sweet":"甜美",
    "swimming":"游泳","swing":"秋千","swinger":"换偶者","swingers":"换偶人群",
    "swollen":"肿胀","symmetrical":"对称","t":"T","taboo":"禁忌",
    "talk":"谈话","talks":"谈话","tan":"古铜色","tanga":"丁字裤",
    "tanned":"晒黑","tantric":"密宗","tats":"纹身","tattooed":"纹身",
    "tease":"挑逗","teasing":"挑逗","teenage":"青少年","teenager":"青少年",
    "teenie":"少女","teenies":"少女们","teenporn":"少女色情","teensex":"少女做爱",
    "tesao":"性欲","tetas":"奶子","tetona":"大奶女","textual":"文字",
    "tgirl":"跨性别女","thailand":"泰国","thick":"丰满","thief":"小偷",
    "thot":"荡妇","threeway":"三人行","thug":"混混","thugs":"恶棍",
    "tied":"被绑","tiny":"娇小","tit":"奶子","titfuck":"乳交",
    "titties":"奶子","titty":"奶子","toe":"脚趾","toilet":"厕所",
    "tone":"色调","topless":"露胸","total":"全部","trade":"交易",
    "training":"调教","trannies":"跨性别者","tranny":"变性人","transexual":"变性者",
    "transgender":"跨性别","transvestite":"异装者","trap":"伪娘","travesti":"跨性别女",
    "tribbing":"磨豆腐","tribute":"致敬","tricked":"被骗","trimmed":"修剪",
    "trio":"三人组","ts":"变性人","tugging":"拉扯","twerk":"抖臀舞",
    "twerking":"抖臀","twink":"小鲜肉","twinks":"小鲜肉","twinkstudios":"小鲜肉片厂",
    "uncut":"未割包皮","underwear":"内衣","united":"联合","unshaved":"未剃毛",
    "upskirt":"裙底偷拍","usa":"美国","use":"使用","vagina":"阴道",
    "vaginal":"阴道","vecina":"女邻居","venezolana":"委内瑞拉女","verga":"鸡巴",
    "vergon":"大鸡巴","verificado":"已认证","verification":"验证","verified":"已验证",
    "very":"非常","vidz":"视频","vietnam":"越南","vintage":"复古",
    "virginity":"处子之身","visual":"视觉","voluptous":"丰满","vs":"对决",
    "waist":"腰部","walkthrough":"攻略","wand":"魔杖","wank":"手淫",
    "wanking":"手淫","water":"水","watersports":"尿戏","web":"网络",
    "webcamshow":"摄像头秀","weird":"奇怪","whatsapp":"WhatsApp","whip":"鞭子",
    "who":"谁","wide":"宽","wild":"狂野","workout":"健身",
    "xnxx":"XNXX","xvideo":"X视频","xvideos":"XVideos","yiff":"兽人色情",
    "yoga":"瑜伽","yummy":"诱人","zorra":"荡妇",
  };
  function tagWordZh(w) {
    if (Object.prototype.hasOwnProperty.call(TAG_WORD_ZH, w)) return TAG_WORD_ZH[w];
    return TAG_WORD_ZH[w.replace(/s$/, '')] ||
      TAG_WORD_ZH[w.replace(/ing$/, '')] ||
      TAG_WORD_ZH[w.replace(/ed$/, '')] || TAG_ZH_EXTRA[w];
  }
  function composeTagZh(slug) {
    var parts = slug.split('-').filter(Boolean);
    // 连写词拆分：blackwoman -> black+woman（最长匹配，递归）
    if (parts.length === 1 && tagWordZh(parts[0]) === undefined && parts[0].length > 5) {
      var w = parts[0];
      for (var cut = w.length - 3; cut >= 3; cut--) {
        var head = tagWordZh(w.slice(0, cut));
        if (head === undefined) continue;
        var tail = composeTagZh(w.slice(cut));
        if (tail) return head + tail;
        var tailZh = tagWordZh(w.slice(cut));
        if (tailZh !== undefined) return head + tailZh;
      }
      return '';
    }
    if (parts.length < 2) return '';
    var out = [], known = 0;
    for (var i = 0; i < parts.length; i++) {
      var zh = tagWordZh(parts[i]);
      if (zh === undefined) zh = composeTagZh(parts[i]);
      if (zh) { known++; out.push(zh); }
      else if (zh === '') { /* 已知空译（介词等）跳过 */ known++; }
      else out.push(parts[i]); // 未知词保留原文，其余照翻，不整条放弃
    }
    return known ? out.join('') : '';
  }
  function tagZhDict() {
    var dict = {};
    SITE_CATEGORIES.forEach(function (pair) {
      dict[pair[0].replace(/_/g, '-')] = pair[1];
      dict[pair[0]] = pair[1];
    });
    Object.keys(TAG_ZH_EXTRA).forEach(function (k) { dict[k] = TAG_ZH_EXTRA[k]; });
    return dict;
  }
  /* ---- 标签页排版（只配合翻译，不再屏蔽标签） ---- */
  // 只认标签列表 ul.tags-list 里的项：顶部字母索引是
  // .stripe 里的 /tags/a、/tags/09，不是标签，不能加按钮/翻译。
  function tagsListLinks() {
    return Array.prototype.slice.call(document.querySelectorAll(
      'ul.tags-list > li > a[href*="/tags/"]'));
  }
  function isTagIndexSlug(slug) {
    return /^[a-z]$/.test(slug) || slug === '09';
  }
  function setupTagsPageLayout() {
    if (!/^\/tags(?:\/(?:[a-z]|09))?\/?$/i.test(location.pathname)) return;
    // 清掉旧版的标签屏蔽按钮，恢复被它藏掉的整格
    document.querySelectorAll('.xv-tag-block-btn').forEach(function (btn) {
      var li = btn.parentElement;
      btn.remove();
      if (li && li.style.display === 'none') li.style.display = 'flex';
    });
    // 恢复网站两列，翻译中文跟在标签名后面完整显示不截断
    document.querySelectorAll('ul.tags-list').forEach(function (ul) {
      if (!ul.querySelector('a[href*="/tags/"]')) return;
      ul.style.display = 'grid';
      ul.style.gridTemplateColumns = 'minmax(0,1fr) minmax(0,1fr)';
      ul.style.columnGap = '10px';
      ul.style.rowGap = '2px';
    });
    tagsListLinks().forEach(function (a) {
      var slug = '';
      var m = (a.getAttribute('href') || '').match(/\/tags\/([^/?#]+)/i);
      if (m) {
        try { slug = decodeURIComponent(m[1]).toLowerCase(); }
        catch (e) { slug = m[1].toLowerCase(); }
      }
      if (!slug || isTagIndexSlug(slug) || !a.parentElement) return;
      var li = a.parentElement;
      if (li.style.display === 'none') li.style.display = 'flex';
      li.style.alignItems = 'flex-start';
      li.style.gap = '4px';
      li.style.minWidth = '0';
      li.style.width = 'auto';
      li.style.float = 'none';
      a.style.display = 'inline-flex';
      a.style.flexWrap = 'wrap';
      a.style.alignItems = 'center';
      a.style.gap = '2px 4px';
      a.style.flex = '1 1 auto';
      a.style.minWidth = '0';
      a.style.whiteSpace = 'normal';
      var b = a.querySelector('b');
      if (b) {
        b.style.overflow = 'visible';
        b.style.textOverflow = 'clip';
        b.style.whiteSpace = 'normal';
        b.style.overflowWrap = 'anywhere';
        b.style.minWidth = '0';
      }
      var zhSpan = a.querySelector('.xv-tag-zh');
      if (zhSpan) {
        zhSpan.style.whiteSpace = 'normal';
        zhSpan.style.flex = '0 1 auto';
      }
      var badge = a.querySelector('.navbadge');
      if (badge) badge.style.flex = 'none';
    });
  }
  /* 标签批量网络翻译：离线词典外的未知新标签攒一批(40个)一次请求，
     6 批并发，译完写持久缓存(上限6000)；失败按原重试逻辑。 */
  var tagBatchPending = [];
  var tagBatchBusy = 0;
  var tagBatchTimer = null;
  function flushTagBatch() {
    tagBatchTimer = null;
    while (tagBatchBusy < 6 && tagBatchPending.length) {
      var jobs = tagBatchPending.splice(0, 40);
      tagBatchBusy++;
      (function (jobs) {
        var q = jobs.map(function (j) { return j.slug.replace(/[-_]+/g, ' '); }).join('\n');
        var url = 'https://translate.googleapis.com/translate_a/single' +
          '?client=gtx&sl=en&tl=zh-CN&dt=t&q=' + encodeURIComponent(q);
        var done = function (text) {
          tagBatchBusy--;
          var lines = [];
          try {
            var data = JSON.parse(text);
            lines = (data[0] || []).map(function (p) { return p[0] || ''; })
              .join('').split('\n');
          } catch (e) {}
          if (lines.length === jobs.length) {
            jobs.forEach(function (j, idx) {
              var zh = validTranslation(lines[idx] || '');
              if (zh) { loadTranslateCache()['tag:' + j.slug] = zh; j.apply(zh); }
              else if (j.onFail) j.onFail();
            });
            saveTranslateCache();
          } else {
            jobs.forEach(function (j) { if (j.onFail) j.onFail(); });
          }
          flushTagBatch();
        };
        if (typeof GM_xmlhttpRequest === 'function') {
          GM_xmlhttpRequest({ method: 'GET', url: url, timeout: 10000,
            onload: function (res) {
              done(res.status >= 200 && res.status < 300 ? res.responseText : '');
            },
            onerror: function () { done(''); },
            ontimeout: function () { done(''); } });
        } else {
          fetchWithTimeout(url, 10000).then(function (r) {
            return r.ok ? r.text() : '';
          }).then(done).catch(function () { done(''); });
        }
      })(jobs);
    }
  }
  function queueTagBatch(job) {
    tagBatchPending.push(job);
    if (tagBatchPending.length >= 40) flushTagBatch();
    else if (!tagBatchTimer) tagBatchTimer = setTimeout(flushTagBatch, 60);
  }
  var tagsTranslateSig = '';
  function translateTagsPage() {
    if (!/^\/tags(?:\/(?:[a-z]|09))?\/?$/i.test(location.pathname)) return;
    if (!blockSettings().translate) return;
    var links = tagsListLinks();
    var sig = location.pathname + '|' + links.length;
    if (sig === tagsTranslateSig) return;
    tagsTranslateSig = sig;
    var dict = tagZhDict();
    function showZh(a, zh) {
      if (!zh || a.querySelector('.xv-tag-zh')) return;
      var b = a.querySelector('b');
      var name = ((b && b.textContent) || '').trim();
      if (zh.toLowerCase() === name.toLowerCase()) return;
      var span = el('span', 'color:#9ecbff;font-size:12px;font-weight:400;' +
        'white-space:normal;flex:0 1 auto', '（' + zh + '）');
      span.className = 'xv-tag-zh';
      var badge = a.querySelector('.navbadge');
      if (badge) a.insertBefore(span, badge);
      else a.appendChild(span);
    }
    function rawSlug(a) {
      var m = (a.getAttribute('href') || '').match(/\/tags\/([^/?#]+)/i);
      if (!m) return '';
      try { return decodeURIComponent(m[1]).toLowerCase(); }
      catch (e) { return m[1].toLowerCase(); }
    }
    function translateOne(a) {
      if (!blockSettings().translate) return;
      if (a.dataset.xvTagTranslated) return;
      var slug = rawSlug(a);
      if (!slug || isTagIndexSlug(slug) || !/[a-zA-Z]/.test(slug)) return;
      // 词典/缓存立即显示，不等观察器和网络（旧版取 a 首个文本节点，
      // 但标签名在 <b> 里、后面还带数量，词典永远对不上）
      var zh = dict[slug] || dict[slug.replace(/-/g, '_')] || tagWordZh(slug) || composeTagZh(slug);
      if (zh) { a.dataset.xvTagTranslated = '1'; showZh(a, zh); return; }
      var cached = loadTranslateCache()['tag:' + slug];
      if (cached) { a.dataset.xvTagTranslated = '1'; showZh(a, cached); return; }
      var retryAt = Number(a.dataset.xvTagRetryAt || 0);
      if (retryAt && Date.now() < retryAt) return;
      a.dataset.xvTagTranslated = '1';
      queueTagBatch({
        slug: slug,
        apply: function (translated) { showZh(a, translated); },
        onFail: function () {
          delete a.dataset.xvTagTranslated;
          var tries = Number(a.dataset.xvTagTries || 0) + 1;
          a.dataset.xvTagTries = String(tries);
          a.dataset.xvTagRetryAt = String(Date.now() + 15000);
          if (tries < 4) {
            setTimeout(function () {
              if (document.contains(a)) translateOne(a);
            }, 15000);
          }
        }
      });
    }
    // 词典/缓存命中的全部立即显示；其余可见区附近再走翻译队列
    links.forEach(function (a) {
      var slug = rawSlug(a);
      if (dict[slug] || dict[slug.replace(/-/g, '_')] || tagWordZh(slug) || composeTagZh(slug) ||
          loadTranslateCache()['tag:' + slug]) translateOne(a);
    });
    if (typeof IntersectionObserver === 'function') {
      if (!translateTagsPage._observer) {
        translateTagsPage._observer = new IntersectionObserver(function (entries) {
          entries.forEach(function (entry) {
            if (entry.isIntersecting) {
              translateTagsPage._observer.unobserve(entry.target);
              delete entry.target.dataset.xvTagObserved;
              translateOne(entry.target);
            }
          });
        }, { rootMargin: '1200px 0px' });
      }
      links.forEach(function (a) {
        if (a.dataset.xvTagTranslated || a.dataset.xvTagObserved) return;
        a.dataset.xvTagObserved = '1';
        translateTagsPage._observer.observe(a);
      });
    } else {
      links.slice(0, 80).forEach(translateOne);
    }
  }

  /* ---- 批量屏蔽作者 ---- */
  var batchMode = false;
  var batchSelected = new Map();
  var batchBar = null;
  function exitBatchMode() {
    batchMode = false;
    batchSelected.clear();
    document.querySelectorAll('.xv-batch-check').forEach(function (n) { n.remove(); });
    if (batchBar) { batchBar.remove(); batchBar = null; }
  }
  function enterBatchMode() {
    if (batchMode) { exitBatchMode(); return; }
    batchMode = true;
    batchSelected.clear();
    hidePanel();
    panelMode = 'other';
    document.querySelectorAll('.thumb-block').forEach(function (block) {
      if (block.hasAttribute('data-xv-blocked')) return;
      var authorLink = findAuthorLink(block);
      var slug = authorSlugOf(authorLink);
      var name = authorLink ? (authorLink.textContent || '').trim() : '';
      if (!slug && !name) return;
      var host = block.querySelector('.thumb-inside, .thumb') || block;
      if (window.getComputedStyle(host).position === 'static') {
        host.style.position = 'relative';
      }
      var check = el('button', 'position:absolute;inset:0;z-index:40;border:0;' +
        'background:rgba(0,0,0,.25);color:#fff;font-size:34px;cursor:pointer;' +
        '-webkit-tap-highlight-color:transparent', '○');
      check.className = 'xv-batch-check';
      check.addEventListener('click', function (e) {
        e.preventDefault();
        e.stopPropagation();
        var key = slug || normAuthor(name);
        if (batchSelected.has(key)) {
          batchSelected.delete(key);
          document.querySelectorAll('.xv-batch-check').forEach(function (n) {
            if (n.dataset.authorKey === key) {
              n.textContent = '○';
              n.style.background = 'rgba(0,0,0,.25)';
            }
          });
        } else {
          batchSelected.set(key, { slug: slug, name: name });
          document.querySelectorAll('.xv-batch-check').forEach(function (n) {
            if (n.dataset.authorKey === key) {
              n.textContent = '✓';
              n.style.background = 'rgba(43,127,255,.45)';
            }
          });
        }
        updateBatchBar();
      });
      check.dataset.authorKey = slug || normAuthor(name);
      host.appendChild(check);
    });
    batchBar = el('div', 'position:fixed;left:12px;right:12px;bottom:16px;z-index:2147483647;' +
      'background:rgba(10,18,32,.92);backdrop-filter:blur(14px);color:#fff;' +
      'border:1px solid rgba(255,255,255,.09);' +
      'border-radius:16px;padding:12px;display:flex;align-items:center;gap:10px;' +
      'box-shadow:0 12px 40px rgba(0,0,0,.5)');
    document.body.appendChild(batchBar);
    updateBatchBar();
    showToast('点封面选择要屏蔽的作者');
  }
  function updateBatchBar() {
    if (!batchBar) return;
    batchBar.innerHTML = '';
    batchBar.appendChild(el('span', 'flex:1;font-size:15px',
      '已选 ' + batchSelected.size + ' 个作者'));
    var cancel = el('button', 'border:0;border-radius:999px;padding:10px 16px;' +
      'background:rgba(148,184,255,.14);color:#fff;cursor:pointer', '取消');
    cancel.addEventListener('click', exitBatchMode);
    var confirm = el('button', 'border:0;border-radius:999px;padding:10px 16px;' +
      'background:#2b7fff;color:#fff;font-weight:700;cursor:pointer', '屏蔽所选');
    confirm.addEventListener('click', function () {
      var selected = Array.from(batchSelected.values());
      var newly = selected.filter(function (a) {
        return blockAuthor(a.slug, a.name);
      });
      exitBatchMode();
      applyBlocking();
      showToast('已屏蔽 ' + (newly.length || selected.length) + ' 个作者',
        newly.length ? function () {
          newly.forEach(function (a) { unblockAuthor(a.slug, a.name); });
          applyBlocking();
        } : null, '撤回');
    });
    batchBar.appendChild(cancel);
    batchBar.appendChild(confirm);
  }


  function addCoverBar(block, slug, name, videoUrl, title) {
    // 签名变了（网站回收卡片换了视频/作者）就重建，不然按钮还指向旧视频；
    // 签名没变只刷新收藏/待下图标（同作者在别处改了状态，这边要跟上）
    var sig = [slug || '', name || '', videoUrl || '', title || ''].join('|');
    var oldBar = block.querySelector('.xv-cover-bar');
    if (oldBar) {
      if (oldBar.dataset.xvSig === sig) {
        var favA = oldBar.querySelector('.xv-cover-fav-author');
        if (favA && favA._xvSet) {
          favA._xvSet(isFavoriteAuthor(slug, name) ? '★' : '☆', '作者');
        }
        var pend = oldBar.querySelector('.xv-cover-pending');
        if (pend && pend._xvSet) {
          var nowPend = isPendingAuthor(slug, name);
          pend._xvSet(nowPend ? '✓' : '+', '待下');
          pend.style.color = nowPend ? '#fbbf24' : '#fff';
          pend.style.fontWeight = nowPend ? '700' : '';
        }
        var hid = oldBar.querySelector('.xv-cover-hidden');
        if (hid && hid._xvSet) {
          var nowHid = isHiddenAuthor(slug, name);
          hid._xvSet(nowHid ? '✓' : '◐', '隐藏');
          hid.style.color = nowHid ? '#7db3ff' : '#fff';
          hid.style.fontWeight = nowHid ? '700' : '';
        }
        var favV = oldBar.querySelector('.xv-cover-fav-video');
        if (favV && favV._xvSet && videoUrl) {
          favV._xvSet(isFavoriteVideo(videoIdFromHref(videoUrl)) ? '♥' : '♡', '收藏');
        }
        return;
      }
      oldBar.remove();
    }
    block.dataset.xvCoverBar = '1';
    var host = block.querySelector('.thumb-inside, .thumb') || block;
    if (window.getComputedStyle(host).position === 'static') {
      host.style.position = 'relative';
    }
    var bar = el('div', 'position:absolute;left:0;right:0;bottom:0;z-index:30;' +
      'display:flex;align-items:stretch;' +
      'background:linear-gradient(180deg,rgba(5,10,20,0),rgba(5,10,20,.10) 45%,rgba(5,10,20,.20));' +
      'padding:2px 0;text-shadow:0 1px 4px rgba(0,0,0,.95),0 0 8px rgba(0,0,0,.75)');
    bar.className = 'xv-cover-bar';
    bar.dataset.xvSig = sig;
    // A 式：图标在上、小字在下，一行七格（隐藏作者加入后）
    var item = function (icon, label, fn, cls) {
      var b = el('button', 'flex:1;min-width:0;border:0;background:none;color:#fff;' +
        'display:flex;flex-direction:column;align-items:center;gap:1px;' +
        'padding:6px 0 7px;cursor:pointer;touch-action:manipulation;' +
        '-webkit-tap-highlight-color:transparent');
      var iconEl = el('span', 'font-size:16px;line-height:1.2', icon);
      var labelEl = el('span', 'font-size:11px;line-height:1.25;white-space:nowrap;color:#dbe5f2', label);
      b.appendChild(iconEl);
      b.appendChild(labelEl);
      if (cls) b.className = cls;
      b._xvSet = function (i, l) { iconEl.textContent = i; labelEl.textContent = l; };
      b.addEventListener('click', function (e) {
        e.preventDefault();
        e.stopPropagation();
        fn(b);
      });
      bar.appendChild(b);
      return b;
    };
    item('▶', '预览', function (b) { togglePreview(block, b); });
    if (slug) {
      item('⊘', '屏蔽', function () {
        blockAuthor(slug, name);
        applyBlocking();
        showToast('已屏蔽作者 ' + (name || slug), function () {
          unblockAuthor(slug, name);
          applyBlocking();
        }, '撤回');
      });
      var hiddenBtn = item(isHiddenAuthor(slug, name) ? '✓' : '◐', '隐藏',
        function (b) {
          var nowHidden = toggleHiddenAuthor(slug, name);
          b._xvSet(nowHidden ? '✓' : '◐', '隐藏');
          b.style.color = nowHidden ? '#7db3ff' : '#fff';
          b.style.fontWeight = nowHidden ? '700' : '';
          showToast(nowHidden
            ? '已隐藏作者 ' + (name || slug) + '，主页不看，作者主页还能进'
            : '已取消隐藏 ' + (name || slug), nowHidden ? function () {
              toggleHiddenAuthor(slug, name);
              applyBlocking();
            } : null, '撤回');
          applyBlocking();
        }, 'xv-cover-hidden');
      if (isHiddenAuthor(slug, name)) {
        hiddenBtn.style.color = '#7db3ff';
        hiddenBtn.style.fontWeight = '700';
      }
      item(isFavoriteAuthor(slug, name) ? '★' : '☆', '作者', function (b) {
        var nowFav = toggleFavoriteAuthor(slug, name);
        b._xvSet(nowFav ? '★' : '☆', '作者');
        showToast(nowFav ? '已收藏作者 ' + (name || slug) : '已取消收藏 ' + (name || slug));
        applyBlocking();
      }, 'xv-cover-fav-author');
      var pendingBtn = item(isPendingAuthor(slug, name) ? '✓' : '+', '待下',
        function (b) {
          var nowPending = togglePendingAuthor(slug, name);
          b._xvSet(nowPending ? '✓' : '+', '待下');
          b.style.color = nowPending ? '#fbbf24' : '#fff';
          b.style.fontWeight = nowPending ? '700' : '';
          showToast(nowPending
            ? '已标待下 ' + (name || slug) + '，没下过的封面带标记'
            : '已取消待下 ' + (name || slug));
          applyBlocking();
        }, 'xv-cover-pending');
      if (isPendingAuthor(slug, name)) {
        pendingBtn.style.color = '#fbbf24';
        pendingBtn.style.fontWeight = '700';
      }
    }
    if (videoUrl) {
      var vid = videoIdFromHref(videoUrl);
      item(isFavoriteVideo(vid) ? '♥' : '♡', '收藏', function (b) {
        var nowFav = toggleFavoriteVideo(vid, title, videoUrl);
        b._xvSet(nowFav ? '♥' : '♡', '收藏');
        showToast(nowFav ? '已收藏这个视频' : '已取消收藏');
      }, 'xv-cover-fav-video');
      item('⬇', '下载', function (b) {
        enqueueDownload(videoUrl, title, b, {
          authorSlug: slug, authorName: name,
          duration: cardDurationSeconds(block), thumb: coverThumbUrl(block)
        });
      });
    }
    host.appendChild(bar);
  }

  /* ================= 已下载记录（下次自动跳过） ================= */

  function doneKey() { return 'xvdl_done_' + (author ? author.slug.toLowerCase() : 'single'); }
  function loadDone() {
    try { return new Set(JSON.parse(localStorage.getItem(doneKey()) || '[]')); }
    catch (e) { return new Set(); }
  }
  function saveDone(set) {
    try { localStorage.setItem(doneKey(), JSON.stringify(Array.from(set))); } catch (e) {}
  }

  // 随播同步过来的已下载名单（注入脚本前 App 放进页面）：
  // 新版 window.__suiboDone = { v:2, items:[{id/page/url, author, title,
  //   duration(秒), size(字节), coverHash/dHash, source}], ids?, keys? }，
  //   items 是全部已下载成品（含在别的网站下的），供多重重复检测；
  // 旧版 window.__suiboXvDone = { ids, keys }：ids 是已完成任务 page
  //   链接里的视频 id，keys 是扫 Download/随播 文件名生成的「作者|标题」
  //   匹配键。两份都在时合并（新版为主、旧版补 ids/keys），只有旧版
  //   时照旧工作。没在随播里跑（油猴版）时都没有，整段自动跳过。
  var suiboSyncCache; // undefined=还没读，null=没有同步数据
  function suiboSync() {
    if (suiboSyncCache !== undefined) return suiboSyncCache;
    var datas = [];
    try {
      var w = (typeof unsafeWindow !== 'undefined' && unsafeWindow) || window;
      var v2 = w.__suiboDone || window.__suiboDone || null;
      var old = w.__suiboXvDone || window.__suiboXvDone || null;
      if (v2 && typeof v2 === 'object') datas.push(v2);
      if (old && typeof old === 'object' && old !== v2) datas.push(old);
    } catch (e) {}
    if (!datas.length) { suiboSyncCache = null; return null; }
    var byAuthor = new Map();
    var ids = [];
    var items = [];
    datas.forEach(function (data) {
      // 直接给数组时：对象数组当 items，字符串数组当 ids
      var rawItems = Array.isArray(data) ? data
        : (Array.isArray(data.items) ? data.items : []);
      rawItems.forEach(function (it) {
        if (it && typeof it === 'object') items.push(it);
        else if (it != null && it !== '') ids.push(it);
      });
      (Array.isArray(data.ids) ? data.ids : []).forEach(function (id) {
        if (id != null && id !== '') ids.push(id);
      });
      (Array.isArray(data.keys) ? data.keys : []).forEach(function (k) {
        if (typeof k !== 'string') return;
        var bar = k.indexOf('|');
        if (bar <= 0 || bar === k.length - 1) return;
        var a = k.slice(0, bar), t = k.slice(bar + 1);
        if (!byAuthor.has(a)) byAuthor.set(a, new Set());
        byAuthor.get(a).add(t);
      });
    });
    suiboSyncCache = { ids: ids, byAuthor: byAuthor, items: items };
    return suiboSyncCache;
  }
  // 归一化必须和随播 XvDoneSync.kt 的 normSyncText 一模一样：
  // 转小写，只留字母数字（文件名里的下划线/空格/标点全去掉）
  function normSyncText(s) {
    return String(s || '').toLowerCase().replace(
      /[^a-z0-9\u00e0-\u024f\u0400-\u04ff\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uac00-\ud7af]+/g, '');
  }
  function syncKeyHit(authorText, titleNorm) {
    var sync = suiboSync();
    if (!sync || !authorText || !titleNorm) return false;
    var titles = sync.byAuthor.get(normSyncText(authorText));
    if (!titles || !titles.size) return false;
    if (titles.has(titleNorm)) return true;
    // 文件名太长被截断（随播成品名有长度上限）或卡片标题被截断时，
    // 长前缀对上也算；门槛拉高，免得同作者的续集/上下集误认成已下载
    var hit = false;
    titles.forEach(function (t) {
      if (hit) return;
      if (t.length >= 60 && titleNorm.indexOf(t) === 0) hit = true;
      else if (titleNorm.length >= 50 && t.indexOf(titleNorm) === 0) hit = true;
    });
    return hit;
  }
  // 作者（slug 或显示名）+标题命中同步匹配键时，把视频 id 学进已下载
  // 记录并存好（xvdl_done_all），返回是否命中。只写记录、不重判页面：
  // 调用方同一次判定里用的就是同一份集合，标/隐藏立刻生效。
  function learnSyncDone(authorSlug, authorName, title, ids) {
    var sync = suiboSync();
    if (!sync || !sync.byAuthor.size) return false;
    var titleNorm = normSyncText(title);
    if (!titleNorm) return false;
    if (!syncKeyHit(authorSlug, titleNorm) &&
        !syncKeyHit(authorName, titleNorm)) return false;
    var set = loadGlobalDone();
    var changed = false;
    (Array.isArray(ids) ? ids : [ids]).forEach(function (id) {
      if (id != null && id !== '' && !set.has(String(id))) {
        set.add(String(id)); changed = true;
      }
    });
    if (changed) saveGlobalDone();
    return true;
  }

  /* ---- 跨站多重重复检测 ----
     随播 v2 名单 items 里是在任何网站下好的成品（比如在 Pornhub
     下的），拿它和当前 XVideos 卡片比五重，任一强命中就算已下载：
       1 链接 ID 相同
       2 作者 + 标题归一相同
       3 标题 + 时长：时长差 <=3 秒或 1%，且标题归一相同或
         词集 Jaccard >= 0.85
       4 大小 + 时长（仅批量面板）：面板预估大小区间和成品大小
         重叠，且时长差 <=3 秒
       5 封面 dHash：卡片封面画到 9x8 灰度算 64 位 dHash，汉明
         距离 <=8，且时长差 <=5 秒或标题词集 Jaccard >= 0.5
     只有封面像、时长和标题都对不上 = 疑似重复（橙标、不隐藏、
     下载前确认），不学 ID。强命中学 ID 存 xvdl_done_all，之后
     靠 ID 直接认。作者新视频没命中就正常显示。 */
  function dupStripTitleNoise(s) {
    return String(s || '')
      .replace(/\.(mp4|mkv|webm|mov|m4v|avi|flv|wmv|mpg|mpeg|ts|3gp)$/i, '')
      .replace(/\s*[-|]\s*(xvideos(\.com)?|pornhub(\.com)?)\s*$/i, '')
      .replace(/\b(2160|1440|1080|720|540|480|360|240)p\b/gi, ' ')
      .replace(/\b(hd|fhd|uhd|4k)\b/gi, ' ')
      .trim();
  }
  function dupTitleNorm(title) {
    return normSyncText(dupStripTitleNoise(title));
  }
  var DUP_TOKEN_NOISE = {
    hd: 1, fhd: 1, uhd: 1, '4k': 1, mp4: 1, xvideos: 1, pornhub: 1,
    com: 1, www: 1, video: 1, '2160p': 1, '1440p': 1, '1080p': 1,
    '720p': 1, '540p': 1, '480p': 1, '360p': 1, '240p': 1
  };
  function dupTitleTokens(title) {
    var s = dupStripTitleNoise(title).toLowerCase().replace(/[_-]+/g, ' ');
    var parts = s.match(/[a-z0-9\u00e0-\u024f\u0400-\u04ff]+|[\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uac00-\ud7af]/g) || [];
    var set = new Set();
    parts.forEach(function (t) { if (!DUP_TOKEN_NOISE[t]) set.add(t); });
    return set;
  }
  function dupJaccard(a, b) {
    if (!a || !b || !a.size || !b.size) return 0;
    var shared = 0;
    a.forEach(function (t) { if (b.has(t)) shared++; });
    return shared / (a.size + b.size - shared);
  }
  // 时长统一成秒：数字按秒，字符串认 1:02:03 / 12:34 / 12分钟34秒 /
  // 12m34s / PT1H2M3S / 纯数字秒。认不出返回 0（不参与时长判定）。
  function dupDurationSeconds(v) {
    if (v == null || v === '') return 0;
    if (typeof v === 'number') return v > 0 && isFinite(v) ? v : 0;
    var s = String(v).trim();
    if (!s) return 0;
    var iso = s.match(/^PT(?:(\d+(?:\.\d+)?)H)?(?:(\d+(?:\.\d+)?)M)?(?:(\d+(?:\.\d+)?)S)?$/i);
    if (iso && (iso[1] || iso[2] || iso[3])) {
      return (+(iso[1] || 0)) * 3600 + (+(iso[2] || 0)) * 60 + (+(iso[3] || 0));
    }
    var colon = s.match(/(?:^|\s)(\d+):([0-5]?\d)(?::([0-5]?\d))?(?=\s|$)/);
    if (colon) {
      return colon[3] != null
        ? (+colon[1]) * 3600 + (+colon[2]) * 60 + (+colon[3])
        : (+colon[1]) * 60 + (+colon[2]);
    }
    var h = s.match(/(\d+(?:\.\d+)?)\s*(?:小时|hours?|hrs?|h\b)/i);
    var m = s.match(/(\d+(?:\.\d+)?)\s*(?:分钟|minutes?|mins?|m\b)/i);
    var sec = s.match(/(\d+(?:\.\d+)?)\s*(?:秒钟?|seconds?|secs?|s\b)/i);
    if (h || m || sec) {
      return (h ? +h[1] * 3600 : 0) + (m ? +m[1] * 60 : 0) +
        (sec ? +sec[1] : 0);
    }
    if (/^\d+(?:\.\d+)?$/.test(s)) return parseFloat(s);
    return 0;
  }
  function dupPickDuration(o) {
    if (!o) return 0;
    var ms = o.durationMs != null ? o.durationMs
      : (o.durationMillis != null ? o.durationMillis : o.duration_ms);
    if (ms != null && +ms > 0) return +ms / 1000;
    var fields = ['durationSec', 'durationSeconds', 'duration_sec',
      'duration', 'dur', 'lengthSec', 'lengthSeconds', 'length', 'seconds'];
    for (var i = 0; i < fields.length; i++) {
      var d = dupDurationSeconds(o[fields[i]]);
      if (d > 0) return d;
    }
    return 0;
  }
  // 大小统一成字节：数字按字节，字符串认 350 MB / 1.2 GB 等
  function dupSizeBytes(v) {
    if (v == null || v === '') return 0;
    if (typeof v === 'number') return v > 0 && isFinite(v) ? v : 0;
    var s = String(v).trim();
    var m = s.match(/^(\d+(?:\.\d+)?)\s*(B|KB|MB|GB|TB|KIB|MIB|GIB|TIB)?$/i);
    if (!m) return 0;
    var mult = { B: 1, KB: 1024, MB: 1048576, GB: 1073741824,
      TB: 1099511627776, KIB: 1024, MIB: 1048576, GIB: 1073741824,
      TIB: 1099511627776 }[(m[2] || 'B').toUpperCase()] || 1;
    return parseFloat(m[1]) * mult;
  }
  function dupPickSize(o) {
    if (!o) return 0;
    var fields = ['size', 'sizeBytes', 'size_bytes', 'fileSize',
      'file_size', 'bytes'];
    for (var i = 0; i < fields.length; i++) {
      var n = dupSizeBytes(o[fields[i]]);
      if (n > 0) return n;
    }
    return 0;
  }
  // dHash 统一成 16 位小写 hex（64 位）：认 hex / 0x 前缀 / 64 位
  // 二进制串 / 十进制串 / 8 字节数组 / 64 个 0-1 数组
  function dupNormHash(v) {
    if (v == null || v === '') return '';
    if (Array.isArray(v)) {
      if (v.length === 8) {
        return v.map(function (b) {
          return ('0' + (Number(b) & 255).toString(16)).slice(-2);
        }).join('');
      }
      if (v.length === 64) {
        var hex = '';
        for (var i = 0; i < 64; i += 4) {
          var nib = 0;
          for (var j = 0; j < 4; j++) nib = nib * 2 + (v[i + j] ? 1 : 0);
          hex += nib.toString(16);
        }
        return hex;
      }
      return '';
    }
    var s = String(v).trim().toLowerCase();
    if (/^0x[0-9a-f]{1,16}$/.test(s)) {
      return ('0000000000000000' + s.slice(2)).slice(-16);
    }
    if (/^[0-9a-f]{16}$/.test(s)) return s;
    if (/^[01]{64}$/.test(s)) {
      var out = '';
      for (var k = 0; k < 64; k += 4) {
        out += parseInt(s.slice(k, k + 4), 2).toString(16);
      }
      return out;
    }
    if (/^\d+$/.test(s) && typeof BigInt === 'function') {
      try {
        var h = BigInt(s).toString(16);
        return h.length <= 16
          ? ('0000000000000000' + h).slice(-16) : '';
      } catch (e) { return ''; }
    }
    return '';
  }
  function dupPickHash(o) {
    if (!o) return '';
    var fields = ['coverHash', 'coverDHash', 'cover_dhash', 'dHash',
      'dhash', 'thumbHash', 'thumbnailHash', 'hash'];
    for (var i = 0; i < fields.length; i++) {
      var h = dupNormHash(o[fields[i]]);
      if (h) return h;
    }
    return '';
  }
  var DUP_POPCOUNT = [0, 1, 1, 2, 1, 2, 2, 3, 1, 2, 2, 3, 2, 3, 3, 4];
  function dupHamming(a, b) {
    if (!a || !b || a.length !== 16 || b.length !== 16) return 99;
    var d = 0;
    for (var i = 0; i < 16; i++) {
      d += DUP_POPCOUNT[parseInt(a[i], 16) ^ parseInt(b[i], 16)];
    }
    return d;
  }
  function dupUrlHost(u) {
    var m = String(u || '').match(/^https?:\/\/([^/?#]+)/i);
    return m ? m[1].toLowerCase() : '';
  }
  function dupIsXvideosUrl(u) {
    var host = dupUrlHost(u);
    if (host) return host === 'xvideos.com' || /\.xvideos\.com$/.test(host);
    return /^\/?(video\.?[a-z0-9]+|prof-video-click\/)/i.test(String(u || ''));
  }
  // 一条已下载成品归一：字段名尽量多认，App 那边改名也不至于全瞎
  function dupItemNorm(raw) {
    if (!raw || typeof raw !== 'object') return null;
    var title = raw.title || raw.name || '';
    var authorName = raw.author || raw.authorName || raw.uploader ||
      raw.channel || raw.creator || raw.authorSlug || raw.uploaderSlug ||
      raw.channelSlug || '';
    var fileName = raw.fileName || raw.filename || raw.file || '';
    if (!title && fileName) {
      var base = String(fileName).replace(
        /\.(mp4|mkv|webm|mov|m4v|avi|flv|wmv|mpg|mpeg|ts|3gp)$/i, '');
      var parts = base.split(' - ').map(function (p) { return p.trim(); })
        .filter(Boolean);
      if (parts.length >= 2) {
        if (!authorName) authorName = parts[0];
        var rest = parts.slice(1);
        if (rest.length >= 2 && /^\d{1,4}$/.test(rest[0])) rest = rest.slice(1);
        title = rest.join(' - ');
      } else title = base;
    }
    var url = raw.url || raw.page || raw.pageUrl || raw.link ||
      raw.sourceUrl || raw.href || raw.webUrl || '';
    var source = String(raw.source || raw.site || raw.platform ||
      raw.origin || '').toLowerCase();
    var linkIds = new Set();
    [raw.pageId, raw.videoId, raw.xvId].forEach(function (id) {
      if (id != null && id !== '') linkIds.add(String(id));
    });
    if (url && dupIsXvideosUrl(url)) {
      var fromUrl = videoIdFromHref(url);
      if (fromUrl) linkIds.add(fromUrl);
    }
    // 裸 id 只在没标来源或来源是 XVideos 时认：别的站的数字 id
    // 可能和 XVideos 的撞号，跨站靠作者/标题/时长/封面认，不靠 id
    if (raw.id != null && raw.id !== '' &&
        (!source || source.indexOf('xvideos') !== -1)) {
      linkIds.add(String(raw.id));
    }
    return {
      title: String(title || ''), authorName: String(authorName || ''),
      authorNorm: normSyncText(authorName),
      titleNorm: dupTitleNorm(title), tokens: dupTitleTokens(title),
      duration: dupPickDuration(raw), size: dupPickSize(raw),
      hash: dupPickHash(raw), url: String(url || ''), linkIds: linkIds
    };
  }
  var dupIndexCache = null;
  function dupIndex() {
    if (dupIndexCache) return dupIndexCache;
    var sync = suiboSync();
    var items = [];
    (sync && Array.isArray(sync.items) ? sync.items : []).forEach(
      function (raw) {
        var it = dupItemNorm(raw);
        if (it) items.push(it);
      });
    var byLinkId = new Map(), byAuthorTitle = new Map(),
      byTitle = new Map(), byToken = new Map(), byDuration = new Map(),
      withHash = [];
    var push = function (map, key, it) {
      if (!key && key !== 0) return;
      if (!map.has(key)) map.set(key, []);
      map.get(key).push(it);
    };
    items.forEach(function (it) {
      it.linkIds.forEach(function (id) { push(byLinkId, id, it); });
      if (it.authorNorm && it.titleNorm) {
        push(byAuthorTitle, it.authorNorm + '|' + it.titleNorm, it);
      }
      if (it.titleNorm) push(byTitle, it.titleNorm, it);
      it.tokens.forEach(function (t) { push(byToken, t, it); });
      if (it.duration > 0) push(byDuration, Math.floor(it.duration), it);
      if (it.hash) withHash.push(it);
    });
    dupIndexCache = {
      items: items, byLinkId: byLinkId, byAuthorTitle: byAuthorTitle,
      byTitle: byTitle, byToken: byToken, byDuration: byDuration,
      withHash: withHash
    };
    return dupIndexCache;
  }

  /* 封面 dHash：封面图画到 9x8，灰度后每行相邻像素左>右记 1，
     行优先、第一位是最高位，输出 16 位 hex。随播那边算成品
     封面哈希必须用同一套，不然汉明距离对不上。图片跨域读不到
     像素（canvas 被污染）时返回空，这重自动跳过，不误判。 */
  function coverDHashFromImage(img) {
    try {
      var canvas = document.createElement('canvas');
      canvas.width = 9; canvas.height = 8;
      var ctx = canvas.getContext('2d', { willReadFrequently: true }) ||
        canvas.getContext('2d');
      if (!ctx) return '';
      ctx.drawImage(img, 0, 0, 9, 8);
      var data = ctx.getImageData(0, 0, 9, 8).data;
      var gray = [];
      for (var i = 0; i < 72; i++) {
        gray.push(0.299 * data[i * 4] + 0.587 * data[i * 4 + 1] +
          0.114 * data[i * 4 + 2]);
      }
      var hex = '';
      for (var y = 0; y < 8; y++) {
        var byte = 0;
        for (var x = 0; x < 8; x++) {
          byte = byte * 2 + (gray[y * 9 + x] > gray[y * 9 + x + 1] ? 1 : 0);
        }
        hex += ('0' + byte.toString(16)).slice(-2);
      }
      return hex;
    } catch (e) { return ''; }
  }
  var coverHashCache = new Map(); // thumb url -> hex 或 ''（算不了）
  var coverHashPending = new Map(); // thumb url -> {callbacks:Map}
  var coverHashQueue = [];
  var coverHashRunning = 0;
  function pumpCoverHashQueue() {
    while (coverHashRunning < 4 && coverHashQueue.length) {
      var url = coverHashQueue.shift();
      coverHashRunning++;
      (function (u) {
        var finished = false;
        var done = function (hash) {
          if (finished) return;
          finished = true;
          coverHashRunning--;
          coverHashCache.set(u, hash || '');
          var pend = coverHashPending.get(u);
          coverHashPending.delete(u);
          if (pend) pend.callbacks.forEach(function (cb) {
            try { cb(hash || ''); } catch (e) {}
          });
          pumpCoverHashQueue();
        };
        // 封面 CDN 不给跨域许可时 anonymous 加载会失败/canvas 读不到
        // 像素，这时用 GM 请求把图拿成 blob 再算（blob 同源不污染）
        var tryGmBlob = function () {
          if (typeof GM_xmlhttpRequest !== 'function') { done(''); return; }
          try {
            GM_xmlhttpRequest({
              method: 'GET', url: u, timeout: 8000, responseType: 'blob',
              onload: function (res) {
                if (!(res.status >= 200 && res.status < 300) || !res.response) {
                  done(''); return;
                }
                var blob = res.response instanceof Blob
                  ? res.response : new Blob([res.response]);
                var objUrl = URL.createObjectURL(blob);
                var img2 = new Image();
                img2.onload = function () {
                  var h = coverDHashFromImage(img2);
                  URL.revokeObjectURL(objUrl);
                  done(h);
                };
                img2.onerror = function () {
                  URL.revokeObjectURL(objUrl);
                  done('');
                };
                img2.src = objUrl;
              },
              onerror: function () { done(''); },
              ontimeout: function () { done(''); }
            });
          } catch (e) { done(''); }
        };
        try {
          var img = new Image();
          img.crossOrigin = 'anonymous';
          img.onload = function () {
            var h = coverDHashFromImage(img);
            if (h) done(h); else tryGmBlob();
          };
          img.onerror = tryGmBlob;
          img.src = u;
        } catch (e) { tryGmBlob(); }
      })(url);
    }
  }
  function queueCoverHash(url, asyncKey, onAsync) {
    if (!url || coverHashCache.has(url)) return;
    var pend = coverHashPending.get(url);
    if (!pend) {
      pend = { callbacks: new Map() };
      coverHashPending.set(url, pend);
      coverHashQueue.push(url);
    }
    if (onAsync) pend.callbacks.set(asyncKey || url, onAsync);
    pumpCoverHashQueue();
  }
  function coverThumbUrl(block) {
    if (!block || !block.querySelector) return '';
    var img = block.querySelector('img');
    if (!img) return '';
    var src = img.getAttribute('data-src') || img.currentSrc ||
      img.getAttribute('src') || '';
    if (!src || /^data:/i.test(src)) return '';
    if (src.indexOf('//') === 0) return 'https:' + src;
    if (/^https?:/i.test(src)) return src;
    try { return new URL(src, location.href).href; } catch (e) { return ''; }
  }
  function cardDurationSeconds(block, cachedText) {
    if (block && block.querySelector) {
      var durEl = block.querySelector('.duration');
      if (durEl) {
        var d = dupDurationSeconds(durEl.textContent.trim());
        if (d > 0) return d;
      }
    }
    var text = cachedText || (block && block.textContent) || '';
    var m = String(text).match(/\b\d+:[0-5]\d(?::[0-5]\d)?\b/);
    return m ? dupDurationSeconds(m[0]) : 0;
  }

  var dupVerdictCache = new Map();
  // 判定一张卡/一个待下视频是不是已下载成品的重复。
  // cand: {id, pageId, url/page, authorSlug, authorName/author, title,
  //        duration(秒或时长串), thumb, coverHash}
  // opts: {batch: 批量面板才判大小+时长, learn: 强命中学 ID,
  //        asyncKey/onAsync: 封面哈希算完后回调重判}
  function duplicateVerdict(cand, opts) {
    opts = opts || {};
    cand = cand || {};
    var idx = dupIndex();
    var url = cand.url || cand.page || cand.pageUrl || '';
    var ids = [];
    [cand.id, cand.pageId, videoIdFromHref(url)].forEach(function (id) {
      if (id != null && id !== '' && ids.indexOf(String(id)) === -1) {
        ids.push(String(id));
      }
    });
    var title = cand.title || '';
    var titleNorm = dupTitleNorm(title);
    var tokens = dupTitleTokens(title);
    var authors = [];
    [cand.authorSlug, cand.authorName, cand.author].forEach(function (a) {
      var n = normSyncText(a);
      if (n && authors.indexOf(n) === -1) authors.push(n);
    });
    var duration = dupPickDuration(cand);
    var thumb = cand.thumb || cand.thumbnail || cand.cover || '';
    var hash = dupPickHash(cand) ||
      (thumb && coverHashCache.has(thumb) ? coverHashCache.get(thumb) : '');
    var doneSet = loadGlobalDone();
    var cacheKey = [ids.join(','), authors.join(','), titleNorm,
      Math.round(duration * 10), thumb, hash || (thumb ? 'pending' : ''),
      ids.some(function (id) { return doneSet.has(id); }) ? 'done' : '',
      opts.batch ? 'batch:' + qualityChoice() : 'card'].join('|');
    var cached = dupVerdictCache.get(cacheKey);
    if (cached) {
      if (cached.strong && opts.learn) learnDupIds(ids);
      return cached;
    }
    var strong = null; // {reason, item}
    var suspect = null;
    var hit = function (reason, item) {
      if (!strong) strong = { reason: reason, item: item || null };
    };
    // 本地已下载记录 / 随播同步 id（学过的 ID 也在这里）
    if (ids.some(function (id) { return doneSet.has(id); })) {
      hit('已下载记录', null);
    }
    // 1 链接 ID
    if (!strong) {
      for (var i = 0; i < ids.length && !strong; i++) {
        var byId = idx.byLinkId.get(ids[i]);
        if (byId && byId.length) hit('链接相同', byId[0]);
      }
    }
    // 2 作者 + 标题归一（v2 items + 旧 keys 文件名匹配键）
    if (!strong && titleNorm) {
      for (var a = 0; a < authors.length && !strong; a++) {
        var byAT = idx.byAuthorTitle.get(authors[a] + '|' + titleNorm);
        if (byAT && byAT.length) hit('作者和标题相同', byAT[0]);
      }
      if (!strong) {
        var syncTitleNorm = normSyncText(title);
        var rawAuthors = [cand.authorSlug, cand.authorName, cand.author];
        for (var r = 0; r < rawAuthors.length && !strong; r++) {
          if (rawAuthors[r] && syncKeyHit(rawAuthors[r], syncTitleNorm)) {
            hit('作者和标题相同', null);
          }
        }
      }
    }
    // 3 标题 + 时长（±3 秒或 1%；标题归一相同或词集 >=0.85）
    if (!strong && duration > 0 && titleNorm) {
      var durTol = function (other) {
        return Math.max(3, 0.01 * Math.max(duration, other));
      };
      var exact = idx.byTitle.get(titleNorm) || [];
      for (var e = 0; e < exact.length && !strong; e++) {
        if (exact[e].duration > 0 &&
            Math.abs(exact[e].duration - duration) <= durTol(exact[e].duration)) {
          hit('标题和时长相同', exact[e]);
        }
      }
      if (!strong && tokens.size) {
        var sharedCount = new Map();
        tokens.forEach(function (t) {
          (idx.byToken.get(t) || []).forEach(function (it) {
            sharedCount.set(it, (sharedCount.get(it) || 0) + 1);
          });
        });
        sharedCount.forEach(function (shared, it) {
          if (strong || !(it.duration > 0)) return;
          if (Math.abs(it.duration - duration) > durTol(it.duration)) return;
          var jac = shared / (tokens.size + it.tokens.size - shared);
          if (jac >= 0.85) hit('标题和时长相同', it);
        });
      }
    }
    // 4 大小 + 时长（仅批量面板：预估区间与成品大小重叠，时长 ±3 秒）
    if (!strong && opts.batch && duration > 0) {
      var midMb = duration / 60 * qualityPerMinuteMb(qualityChoice());
      var loBytes = midMb * 0.7 * 1048576;
      var hiBytes = midMb * 1.3 * 1048576;
      for (var b = Math.floor(duration) - 4;
           b <= Math.floor(duration) + 4 && !strong; b++) {
        (idx.byDuration.get(b) || []).forEach(function (it) {
          if (strong || !(it.size > 0)) return;
          if (Math.abs(it.duration - duration) <= 3 &&
              it.size >= loBytes && it.size <= hiBytes) {
            hit('大小和时长相同', it);
          }
        });
      }
    }
    // 5 封面 dHash（汉明 <=8；时长 ±5 秒或标题词集 >=0.5 才算强，
    //    都对不上只是疑似）
    if (!strong && hash && idx.withHash.length) {
      for (var h = 0; h < idx.withHash.length; h++) {
        var item = idx.withHash[h];
        if (dupHamming(hash, item.hash) > 8) continue;
        var durOk = duration > 0 && item.duration > 0 &&
          Math.abs(item.duration - duration) <= 5;
        var titleOk = dupJaccard(tokens, item.tokens) >= 0.5;
        if (durOk || titleOk) { hit('封面相同', item); break; }
        if (!suspect) suspect = { reason: '封面相似', item: item };
      }
    }
    // 封面哈希还没算：排队异步算，算完回调重判（强/疑似随即生效）
    if (!strong && !hash && thumb && idx.withHash.length &&
        !coverHashCache.has(thumb)) {
      queueCoverHash(thumb, opts.asyncKey, opts.onAsync);
    }
    var verdict = {
      strong: !!strong,
      suspect: !strong && !!suspect,
      reasons: strong ? [strong.reason]
        : (suspect ? [suspect.reason] : []),
      matchedTitle: (strong && strong.item && strong.item.title) ||
        (suspect && suspect.item && suspect.item.title) || ''
    };
    if (dupVerdictCache.size > 2000) dupVerdictCache.clear();
    dupVerdictCache.set(cacheKey, verdict);
    if (verdict.strong && opts.learn) learnDupIds(ids);
    return verdict;
  }
  function learnDupIds(ids) {
    if (!ids || !ids.length) return;
    var set = loadGlobalDone();
    var changed = false;
    ids.forEach(function (id) {
      if (id != null && id !== '' && !set.has(String(id))) {
        set.add(String(id)); changed = true;
      }
    });
    if (changed) saveGlobalDone(); // 存 xvdl_done_all，不重判页面
  }
  // 下载点击闸门（单个）：强命中跳过并提示，疑似先确认
  function dupDownloadGateSingle(cand, opts) {
    var verdict = duplicateVerdict(cand, {
      batch: !!(opts && opts.batch), learn: true
    });
    if (verdict.strong) {
      showToast('已经下载过了，已跳过（' +
        (verdict.reasons.join('、') || '重复') + '）');
      return false;
    }
    if (verdict.suspect) {
      return confirm('这个和已下载的封面很像，可能是重复的' +
        (verdict.matchedTitle
          ? '（已下载：' + verdict.matchedTitle + '）' : '') +
        '。确定还要下载吗？');
    }
    return true;
  }
  // 下载点击闸门（整批）：强命中整批跳过并提示个数，疑似整批
  // 确认一次；取消则跳过疑似、只下其余。返回放行的候选数组。
  function dupDownloadGateBatch(cands, opts) {
    var allowed = [], suspects = [], skipped = 0;
    (cands || []).forEach(function (cand) {
      var verdict = duplicateVerdict(cand, {
        batch: !!(opts && opts.batch), learn: true
      });
      if (verdict.strong) skipped++;
      else if (verdict.suspect) suspects.push(cand);
      else allowed.push(cand);
    });
    if (skipped) {
      showToast('已跳过 ' + skipped + ' 个已下载过的');
    }
    if (suspects.length) {
      var names = suspects.slice(0, 3).map(function (c) {
        return c.title || c.url || c.page || '';
      }).filter(Boolean).join('、');
      var ok = confirm('有 ' + suspects.length +
        ' 个疑似重复（封面和已下载的很像）' +
        (names ? '：' + names : '') +
        '。确定一起下载吗？取消则跳过疑似的，只下其余。');
      if (ok) allowed = allowed.concat(suspects);
    }
    return allowed;
  }
  /* ---- 跨站多重重复检测结束 ---- */

  // 全局已下载集合：列表页靠它标「已下载」。作者面板存的是数字 id、
  // 封面链接里是字符串 id，两种都存；旧的各作者键启动时合并进来，
  // 随播同步过来的 id 也在这里合并。
  var globalDoneCache = null;
  function loadGlobalDone() {
    if (globalDoneCache) return globalDoneCache;
    var set = new Set();
    try {
      for (var i = 0; i < localStorage.length; i++) {
        var key = localStorage.key(i);
        if (!key || key.indexOf('xvdl_done_') !== 0) continue;
        var list = JSON.parse(localStorage.getItem(key) || '[]');
        if (Array.isArray(list)) list.forEach(function (id) {
          if (id != null && id !== '') set.add(String(id));
        });
      }
    } catch (e) {}
    var sync = suiboSync();
    if (sync) sync.ids.forEach(function (id) {
      if (id != null && id !== '') set.add(String(id));
    });
    globalDoneCache = set;
    saveGlobalDone();
    return set;
  }
  function saveGlobalDone() {
    try {
      localStorage.setItem('xvdl_done_all',
        JSON.stringify(Array.from(loadGlobalDone())));
    } catch (e) {}
  }
  function markDownloaded(ids) {
    var set = loadGlobalDone();
    var changed = false;
    (ids || []).forEach(function (id) {
      if (id != null && id !== '' && !set.has(String(id))) {
        set.add(String(id)); changed = true;
      }
    });
    if (changed) { saveGlobalDone(); applyBlocking(); }
  }
  function videoDone(v, set) {
    set = set || loadGlobalDone();
    if (set.has(String(v.id)) ||
        (v.pageId && set.has(String(v.pageId))) ||
        set.has(videoIdFromHref(v.url))) return true;
    // 批量面板五重判定（含大小+时长、封面）：强命中算已下载，
    // 学到 id 后勾选自动跳过、列表标「已下过」都靠这里。
    // 疑似重复不算已下载，照常勾选，下载点击时再确认。
    return duplicateVerdict({
      id: v.id, pageId: v.pageId, url: v.url,
      authorSlug: author ? author.slug : '',
      authorName: author ? author.slug : '',
      title: v.title, duration: v.duration, thumb: v.thumb || ''
    }, { batch: true, learn: true }).strong;
  }
  // 批量面板单个视频的完整判定（强/疑似都要，标徽章用）
  function batchVideoVerdict(v, onAsync) {
    return duplicateVerdict({
      id: v.id, pageId: v.pageId, url: v.url,
      authorSlug: author ? author.slug : '',
      authorName: author ? author.slug : '',
      title: v.title, duration: v.duration, thumb: v.thumb || ''
    }, {
      batch: true, learn: true,
      asyncKey: 'batch:' + v.id, onAsync: onAsync
    });
  }

  /* ================= 扫作者的全部视频 ================= */

  function decodeEntities(text) {
    var ta = document.createElement('textarea');
    ta.innerHTML = String(text || '');
    return ta.value;
  }
  function entryToVideo(entry) {
    if (!entry || typeof entry !== 'object') return null;
    var id = entry.id != null ? String(entry.id) : '';
    var u = String(entry.u || entry.url || '');
    var url = '';
    var profClick = u.match(/\/prof-video-click\/[^/]+\/[^/]+\/([a-z0-9]+)\/(.+)$/i);
    if (profClick) {
      // 实测：u 是 /prof-video-click/upload/<作者>/<视频编号>/<标题> 跳转路径，
      // 真正的视频页是 /video.<视频编号>/<标题>
      url = location.origin + '/video.' + profClick[1] + '/' + profClick[2];
    } else if (/^https?:\/\//i.test(u)) {
      url = u;
    } else if (/^\/?video\.?[a-z0-9]+/i.test(u)) {
      url = location.origin + (u.startsWith('/') ? u : '/' + u);
    } else if (u.startsWith('/')) {
      url = location.origin + u;
    } else if (id) {
      var slug = u.split('/').filter(Boolean).pop() || '_';
      url = location.origin + '/video' + id + '/' + slug;
    }
    if (!url) return null;
    if (!id) {
      var m = url.match(/\/video\.?([a-z0-9]+)/i);
      id = m ? m[1] : url;
    }
    var title = decodeEntities(entry.tf || entry.title ||
      (/^\d+:\d{2}/.test(String(entry.t || '')) ? '' : entry.t) || '');
    var slugPart = url.split('/').filter(Boolean).pop() || '';
    var slugTitle = '';
    if (slugPart && slugPart !== '_') {
      try { slugTitle = decodeURIComponent(slugPart).replace(/[_-]+/g, ' '); }
      catch (e) { slugTitle = slugPart; }
    }
    if (!title || (/\.\.\.$/.test(title) && slugTitle.length > title.length)) {
      title = slugTitle || title;
    }
    var thumb = entry.i || entry.img || entry.thumb || entry.thumbnail || entry.image || '';
    return {
      id: id, pageId: videoIdFromHref(url), url: url, title: title,
      thumb: typeof thumb === 'string' && /^https?:/.test(thumb) ? thumb : '',
      duration: entry.d || entry.duration || entry.dur || '',
      uploaded: entry.ut ? String(entry.ut) : ''
    };
  }

  // 作者列表排序：new=按发布时间新到旧（带 ut 相对时间），best=热门（默认接口，ut 为 null）
  function authorSort() {
    try { return localStorage.getItem('xvdl_author_sort') === 'best' ? 'best' : 'new'; }
    catch (e) { return 'new'; }
  }
  function saveAuthorSort(sort) {
    try { localStorage.setItem('xvdl_author_sort', sort); } catch (e) {}
  }

  // 作者视频列表接口：<主页>/videos/<new|best>/<页码>，返回 JSON
  // 两个排序接口报的总数可能不一致（实测同一作者 new 报 70、best 报 71，
  // 且分页中途列表变动会让某页出现重复条目、实际条数少于报的总数）。
  // 所以：失败页重试一次；扫完还不够就多翻几页；再探一下另一排序的总数，
  // 对方更多或自己没扫满时把对方缺的条目按 id 补齐，保证两个排序看到同一批。
  function scanViaJson(base, onProgress, sort, onPhase, resume) {
    sort = sort === 'best' ? 'best' : 'new';
    var otherSort = sort === 'best' ? 'new' : 'best';

    function fetchSort(which, firstText) {
      var videos = [];
      var seen = new Set();
      var resumeHere = (which === sort && resume &&
        resume.base === base && resume.nextPage > 0) ? resume : null;
      if (resumeHere) {
        resumeHere.videos.forEach(function (v) {
          if (v && v.id != null && !seen.has(String(v.id))) {
            seen.add(String(v.id));
            videos.push(v);
          }
        });
      }
      var stats = { raw: 0, duplicates: 0, invalid: 0, failedPages: 0, failedPageNums: [], lastError: null };
      function addPage(list) {
        var added = 0;
        (list || []).forEach(function (entry) {
          stats.raw++;
          var v = entryToVideo(entry);
          if (!v) { stats.invalid++; return; }
          if (seen.has(String(v.id))) { stats.duplicates++; return; }
          seen.add(String(v.id)); videos.push(v); added++;
        });
        return added;
      }
      function getPage(p, triesLeft) {
        return fetchText(base + '/videos/' + which + '/' + p).then(function (t) {
          var d;
          try { d = JSON.parse(t); } catch (e) { d = null; }
          if (!d || !Array.isArray(d.videos)) throw new Error('not-json');
          return d;
        }).catch(function (e) {
          stats.lastError = e;
          if (triesLeft > 0) {
            // 退避重试：限流等久一点，普通失败短等；别一口气打满
            var wait = (e.status === 429 || e.status === 403)
              ? (triesLeft === 3 ? 3000 : 8000)
              : (triesLeft === 3 ? 800 : triesLeft === 2 ? 2000 : 5000);
            return sleep(wait).then(function () { return getPage(p, triesLeft - 1); });
          }
          throw e;
        });
      }
      var first = resumeHere
        ? Promise.resolve(null)
        : (firstText != null
          ? Promise.resolve().then(function () {
              var d;
              try { d = JSON.parse(firstText); } catch (e) { d = null; }
              if (!d || !Array.isArray(d.videos)) throw new Error('not-json');
              return d;
            })
          : getPage(0, 3));
      return first.then(function (data) {
        var total, pages, startPage;
        if (resumeHere) {
          total = resumeHere.total || videos.length;
          pages = resumeHere.pages || 1;
          startPage = resumeHere.nextPage;
        } else {
          addPage(data.videos);
          total = data.nb_videos || videos.length;
          var perPage = data.nb_per_page || data.videos.length || 0;
          pages = perPage > 0 ? Math.ceil(total / perPage) : 1;
          startPage = 1;
        }
        if (which === sort) {
          onProgress(videos.length, total);
          // 第一页扫完就存断点，中途关掉也能接着扫
          saveScanPartial(sort, {
            base: base, total: total, pages: pages,
            nextPage: startPage, videos: videos
          });
        }
        var chain = Promise.resolve();
        var fetchPage = function (p) {
          return function () {
            return getPage(p, 3).then(function (d) {
              addPage(d.videos);
              if (which === sort) {
                onProgress(videos.length, total);
                saveScanPartial(sort, {
                  base: base, total: total, pages: pages,
                  nextPage: p + 1, videos: videos
                });
              }
            }).catch(function () {
              stats.failedPages++; stats.failedPageNums.push(p + 1);
            }).then(function () { return sleep(450); });
          };
        };
        for (var p = startPage; p < pages && p < 500; p++) {
          chain = chain.then(fetchPage(p));
        }
        // 还没扫满报的总数：多翻几页（分页边界/列表变动时下一页可能补上）
        var extra = pages;
        var tryExtra = function () {
          if (videos.length >= total || extra >= pages + 3 || extra >= 500) {
            return Promise.resolve();
          }
          var before = videos.length;
          return fetchPage(extra++)().then(function () {
            if (videos.length === before) return;
            return tryExtra();
          });
        };
        return chain.then(tryExtra).then(function () {
          return { videos: videos, total: total, stats: stats };
        });
      });
    }

    return fetchSort(sort).then(function (main) {
      var stats = {
        sort: sort, endpointTotal: main.total, otherTotal: null,
        raw: main.stats.raw, duplicates: main.stats.duplicates,
        invalid: main.stats.invalid, failedPages: main.stats.failedPages,
        failedPageNums: main.stats.failedPageNums, lastError: main.stats.lastError,
        merged: 0
      };
      var finish = function () {
        return {
          videos: main.videos,
          total: Math.max(main.total, main.videos.length),
          stats: stats
        };
      };
      // 自己扫满报的总数就直接出面板，不再探另一排序：
      // 探查/补齐是静默的第二遍扫描，进度停在「已找到 X / 共 X」看着像卡死，
      // 请求一挂更是永不结束。只有自己没扫满才去另一排序补。
      if (main.videos.length >= main.total) return Promise.resolve(finish());
      if (onPhase) onPhase('已找到 ' + main.videos.length + ' / 共 ' + main.total +
        ' 个，正在去另一排序补齐…');
      return sleep(450).then(function () { return fetchText(base + '/videos/' + otherSort + '/0'); }).then(function (text) {
        var probe;
        try { probe = JSON.parse(text); } catch (e) { probe = null; }
        if (!probe || !Array.isArray(probe.videos)) return finish();
        stats.otherTotal = probe.nb_videos || null;
        var needMerge = main.videos.length < main.total ||
          (stats.otherTotal && stats.otherTotal > main.videos.length);
        if (!needMerge) return finish();
        return fetchSort(otherSort, text).then(function (other) {
          var otherById = {};
          other.videos.forEach(function (v) { otherById[v.id] = v; });
          main.videos.forEach(function (v) {
            if (!v.uploaded && otherById[v.id] && otherById[v.id].uploaded) {
              v.uploaded = otherById[v.id].uploaded;
            }
          });
          var have = new Set(main.videos.map(function (v) { return v.id; }));
          var missing = other.videos.filter(function (v) { return !have.has(v.id); });
          stats.merged = missing.length;
          if (missing.length) {
            if (sort === 'new') {
              // 最新发布按数字 id 从大到小近似发布时间，把补的插回对应位置
              main.videos = main.videos.concat(missing).sort(function (a, b) {
                return (parseInt(b.id, 10) || 0) - (parseInt(a.id, 10) || 0);
              });
            } else {
              main.videos = main.videos.concat(missing);
            }
          }
          return finish();
        }).catch(finish);
      }).catch(finish);
    });
  }

  // 接口不通时的兜底：顺着页面上的「下一页」一页页抓视频链接
  function safeThumbUrl(thumb, base) {
    try { return new URL(thumb, base).href; } catch (e) { return ''; }
  }
  function scanViaHtml(onProgress, resume) {
    var videos = [];
    var seen = new Set();
    var visited = new Set();
    var nextUrl = location.href.split('#')[0];
    if (resume && resume.htmlNext && resume.videos.length) {
      resume.videos.forEach(function (v) {
        if (v && v.id != null && !seen.has(String(v.id))) {
          seen.add(String(v.id));
          videos.push(v);
        }
      });
      nextUrl = resume.htmlNext;
      onProgress(videos.length, null);
    }

    function step() {
      if (!nextUrl || visited.has(nextUrl) || visited.size >= 200) {
        return Promise.resolve({ videos: videos, total: videos.length });
      }
      visited.add(nextUrl);
      // 续扫时第一站是上次的下一页地址，要真的去抓，不能拿当前页顶
      var isFirst = visited.size === 1 && !(resume && resume.htmlNext);
      var getHtml = isFirst
        ? Promise.resolve(document.documentElement.outerHTML)
        : fetchText(nextUrl);
      return getHtml.then(function (html) {
        var doc = new DOMParser().parseFromString(html, 'text/html');
        // 只认卡片容器里的链接：页面上到处是 /video 链接（相关/排行），
        // 不限定容器会把别人的视频扫进作者列表
        var links = doc.querySelectorAll(
          '.thumb-block a[href*="/video"], .thumb-block a[href*="prof-video-click"]');
        var added = 0;
        links.forEach(function (a) {
          var href = a.getAttribute('href') || '';
          var id = videoIdFromHref(href);
          if (!id || seen.has(String(id))) return;
          seen.add(String(id));
          var img = a.querySelector('img');
          var block = a.closest ? a.closest('.thumb-block') : null;
          var durEl = block ? block.querySelector('.duration') : null;
          var thumb = img
            ? (img.getAttribute('data-src') || img.getAttribute('src') || '') : '';
          videos.push({
            id: id,
            pageId: id,
            url: normalizeVideoUrl(href),
            title: a.getAttribute('title') || (img && img.getAttribute('alt')) || '',
            thumb: thumb ? safeThumbUrl(thumb, nextUrl) : '',
            duration: durEl ? durEl.textContent.trim() : '',
            uploaded: (function () {
              var m = block ? (block.textContent || '').match(
                /(\d+\s*(?:分钟|小时|天|周|个月|年)前|\d+\s*(?:minute|hour|day|week|month|year)s?\s+ago)/i) : null;
              return m ? m[1] : '';
            })()
          });
          added++;
        });
        onProgress(videos.length, null);
        var next = doc.querySelector('a.next-page, a[rel="next"]');
        var nextHref = next && next.getAttribute('href');
        nextUrl = (added > 0 && nextHref)
          ? new URL(nextHref, nextUrl).href
          : null;
        if (nextUrl) {
          saveScanPartial(authorSort(), {
            htmlNext: nextUrl, total: 0, videos: videos
          });
        }
        return sleep(300).then(step);
      }).catch(function () {
        return { videos: videos, total: videos.length };
      });
    }
    return step();
  }

  /* ---- 批量扫描断点续扫 ----
   * 扫描中途关掉页面/切走，进度存在本地：下次打开作者页点下载，
   * 从上次扫到的那一页接着扫，不从头来。扫完或手动重新扫描就清掉。
   * 断点超过 24 小时作废（作者可能更新了，旧列表不全）。
   */
  function scanPartialKey(sort) {
    return 'xvdl_scan_partial_' +
      (author ? author.slug.toLowerCase() : '') + '_' + sort;
  }
  function loadScanPartial(sort) {
    try {
      var c = JSON.parse(localStorage.getItem(scanPartialKey(sort)) || 'null');
      if (c && Array.isArray(c.videos) && c.videos.length &&
          c.t && Date.now() - c.t < 24 * 60 * 60 * 1000) {
        return c;
      }
    } catch (e) {}
    return null;
  }
  function saveScanPartial(sort, data) {
    try {
      localStorage.setItem(scanPartialKey(sort), JSON.stringify({
        t: Date.now(), sort: sort, base: data.base || '',
        total: data.total || 0, pages: data.pages || 0,
        nextPage: data.nextPage || 0, htmlNext: data.htmlNext || '',
        videos: data.videos
      }));
    } catch (e) {
      // 配额满就放弃断点，不影响本次扫描
    }
  }
  function clearScanPartial(sort) {
    try { localStorage.removeItem(scanPartialKey(sort)); } catch (e) {}
  }
  function scanCacheKey(sort) {
    return 'xvdl_scan_' + (author ? author.slug.toLowerCase() : '') + '_' + sort;
  }
  function loadScanCache(sort, allowStale) {
    try {
      var c = JSON.parse(localStorage.getItem(scanCacheKey(sort)) || 'null');
      if (c && Array.isArray(c.videos) && c.videos.length) {
        // 缓存超过 24 小时就过期重扫，作者新视频不能一直看不见；
        // 扫描失败兜底时 allowStale 还能用旧的
        if (!allowStale && c.t && Date.now() - c.t > 24 * 60 * 60 * 1000) {
          return null;
        }
        return c;
      }
    } catch (e) {}
    return null;
  }
  function saveScanCache(sort, result) {
    var payload = JSON.stringify({
      t: Date.now(), total: result.total, videos: result.videos
    });
    try {
      localStorage.setItem(scanCacheKey(sort), payload);
    } catch (e) {
      // 配额满：清掉其他作者的旧扫描缓存再试一次，还不行就放弃缓存（不影响面板）
      try {
        var mine = scanCacheKey(sort);
        var drop = [];
        for (var i = 0; i < localStorage.length; i++) {
          var k = localStorage.key(i);
          if (k && k.indexOf('xvdl_scan_') === 0 && k !== mine) drop.push(k);
        }
        drop.forEach(function (k) { localStorage.removeItem(k); });
        localStorage.setItem(mine, payload);
      } catch (e2) {}
    }
  }

  // 面板构建分段保护：构建抛错时给明确失败面板+重试，
  // 不能让进度弹窗停在「已找到 X / 共 X」装卡死
  function openSelectPanel(total, stats) {
    try {
      showSelectPanel(total, stats);
    } catch (e) {
      try { console.warn('[随播脚本] 选择面板构建失败', e); } catch (err) {}
      state = 'idle';
      if (mainBtn) mainBtn.textContent = '⬇ 下载作者全部视频';
      var errText = '';
      try {
        errText = (e && e.name ? e.name + '：' : '') +
          (e && e.message ? e.message : String(e || '未知错误'));
        var stackLine = e && e.stack ? String(e.stack).split('\n')[1] : '';
        if (stackLine) errText += '（' + stackLine.trim().slice(0, 120) + '）';
      } catch (err) {}
      showPanel([
        line('面板打开失败', true),
        line('视频已经扫到了，但选择面板没打开。点重试再试一次，还不行刷新页面。'),
        line('错误信息：' + errText),
        btnRow([mkBtn('重试', BTN_RED, function () { scanAuthor(true); }),
          mkBtn('关闭', BTN, hidePanel)])
      ]);
    }
  }

  function scanAuthor(force) {
    var sort = authorSort();
    if (force) clearScanPartial(sort);
    var resume = force ? null : loadScanPartial(sort);
    if (!force) {
      var cached = loadScanCache(sort);
      if (cached) {
        allVideos = cached.videos;
        lastScanStats = { sort: sort, cachedAt: cached.t };
        queue = allVideos;
        state = 'ready';
        mainBtn.textContent = '⬇ 下载作者全部视频';
        openSelectPanel(cached.total, lastScanStats);
        return;
      }
    }
    state = 'scanning';
    mainBtn.textContent = '正在数视频…';
    var status = line(resume
      ? '接着上次扫描（已扫 ' + resume.videos.length + ' 个），请稍等…'
      : '正在翻作者的全部视频，请稍等…');
    showPanel([line('下载作者全部视频', true), status]);

    var onProgress = function (found, total) {
      status.textContent = total
        ? '已找到 ' + found + ' / 共 ' + total + ' 个视频…'
        : '已找到 ' + found + ' 个视频…';
    };

    var onPhase = function (text) { status.textContent = text; };
    var bases = [author.base];
    if (author.vanity) bases.push(author.vanity);
    if (author.base.indexOf('/channels/') !== -1) {
      bases.push(location.origin + '/profiles/' + author.slug);
    }

    var lastErr = null;
    var attempt = function (i) {
      if (i >= bases.length) return scanViaHtml(onProgress, resume);
      return scanViaJson(bases[i], onProgress, sort, onPhase,
        i === 0 ? resume : null)
        .then(function (result) {
          // 这个 base 扫出 0 个不算成功，试下一个 base 再说
          if (!result.videos.length && i + 1 < bases.length) {
            return sleep(600).then(function () { return attempt(i + 1); });
          }
          return result;
        })
        .catch(function (e) {
          lastErr = e;
          return sleep(600).then(function () { return attempt(i + 1); });
        });
    };

    attempt(0).then(function (result) {
      if (result.videos.length && !(result.stats && result.stats.failedPages)) {
        saveScanCache(sort, result);
        clearScanPartial(sort); // 扫完了，断点不用留
      }
      if (!result.videos.length) {
        var cached2 = loadScanCache(sort, true);
        if (cached2) {
          result = { videos: cached2.videos, total: cached2.total,
            stats: { sort: sort, cachedAt: cached2.t, stale: true } };
        }
      }
      allVideos = result.videos;
      lastScanStats = result.stats || null;
      queue = allVideos;
      state = 'ready';
      mainBtn.textContent = '⬇ 下载作者全部视频';
      if (!allVideos.length) {
        showPanel([
          line('没找到视频', true),
          line(scanErrorReason(lastErr)),
          btnRow([mkBtn('重试', BTN_RED, function () { scanAuthor(true); }),
            mkBtn('关闭', BTN, hidePanel)])
        ]);
        return;
      }
      openSelectPanel(result.total, result.stats);
    }).catch(function (e) {
      state = 'idle';
      mainBtn.textContent = '⬇ 下载作者全部视频';
      var cached3 = loadScanCache(sort, true);
      if (cached3) {
        allVideos = cached3.videos; queue = allVideos; state = 'ready';
        lastScanStats = { sort: sort, cachedAt: cached3.t, stale: true };
        openSelectPanel(cached3.total, lastScanStats);
        showToast('这次没扫成，先用上次扫到的列表');
        return;
      }
      showPanel([
        line('扫描失败', true),
        line(scanErrorReason(e || lastErr)),
        btnRow([mkBtn('重试', BTN_RED, function () { scanAuthor(true); }),
          mkBtn('关闭', BTN, hidePanel)])
      ]);
    });
  }

  function durationMinutes(d) {
    if (!d) return 0;
    var s = String(d);
    var h = s.match(/(\d+)\s*(?:小时|h\b|hour)/i);
    var m = s.match(/(\d+)\s*(?:分钟|min)/i);
    var sec = s.match(/(\d+)\s*(?:秒|sec)/i);
    if (h || m || sec) {
      return (h ? +h[1] * 60 : 0) + (m ? +m[1] : 0) + (sec ? +sec[1] / 60 : 0);
    }
    var parts = s.split(':').map(function (x) { return parseInt(x, 10) || 0; });
    if (parts.length === 3) return parts[0] * 60 + parts[1] + parts[2] / 60;
    if (parts.length === 2) return parts[0] + parts[1] / 60;
    return 0;
  }

  /* ================= 勾选面板 ================= */

  function showSelectPanel(total, stats) {
    if (!stats) stats = lastScanStats;
    state = 'ready';
    var doneSet = loadGlobalDone();
    // 旧记录只有数字 id：把对应的链接 id 回填进全局，列表封面才能标上
    var backfill = [];
    allVideos.forEach(function (v) {
      if (doneSet.has(String(v.id)) && v.pageId) backfill.push(v.pageId);
    });
    if (backfill.length) markDownloaded(backfill);
    // 热门排序接口不给发布时间：拿最新发布排序的扫描缓存把时间补上，
    // 「忽略几年前的」在热门排序下也能判；补不到的没法判，不误伤
    try {
      var newCache = loadScanCache('new', true);
      if (newCache && Array.isArray(newCache.videos)) {
        var uploadedById = {};
        newCache.videos.forEach(function (v) {
          if (v && v.id != null && v.uploaded) uploadedById[String(v.id)] = v.uploaded;
        });
        allVideos.forEach(function (v) {
          if (!v.uploaded && uploadedById[String(v.id)]) {
            v.uploaded = uploadedById[String(v.id)];
          }
        });
      }
    } catch (e) {}
    // 忽略几年前的视频：年数自己填、记住；0 = 不忽略。
    // 批量勾选（默认勾/全选/反选/编号段/只选最近/只选没下过）都跳过太旧的，
    // 手动单勾不受影响，想下哪个旧的自己勾上就行
    var ignoreYears = 0;
    try {
      var parsedIgnore = parseFloat(localStorage.getItem('xvdl_ignore_years') || '0');
      if (parsedIgnore > 0) ignoreYears = Math.min(50, parsedIgnore);
    } catch (e) {}
    var videoAgeDays = function (v) {
      return v && v.uploaded ? parseAgeDays(null, String(v.uploaded)) : -1;
    };
    var isTooOld = function (v) {
      if (!(ignoreYears > 0)) return false;
      var days = videoAgeDays(v);
      return days >= 0 && days >= ignoreYears * 365;
    };
    var selKey = 'xvdl_sel_' + (author ? author.slug.toLowerCase() : 'single');
    var selected = new Set();
    var restored = false;
    var hasSavedSelection = false;
    var seenSelectionIds = null; // 上次面板里出现过的 id，区分「取消勾选」和「新视频」
    var saveSelection = function () {
      try {
        localStorage.setItem(selKey, JSON.stringify({
          selected: Array.from(selected),
          seen: allVideos.map(function (v) { return String(v.id); })
        }));
      } catch (e) {}
    };
    try {
      var savedRaw = localStorage.getItem(selKey);
      if (savedRaw != null) {
        var saved = JSON.parse(savedRaw);
        var savedList = Array.isArray(saved) ? saved
          : (saved && Array.isArray(saved.selected) ? saved.selected : null);
        if (savedList) {
          hasSavedSelection = true;
          if (saved && Array.isArray(saved.seen)) {
            seenSelectionIds = new Set(saved.seen.map(String));
          }
          var valid = new Set(allVideos.map(function (v) { return String(v.id); }));
          var byId = {};
          allVideos.forEach(function (v) { byId[String(v.id)] = v; });
          savedList.forEach(function (id) {
            if (valid.has(String(id)) && !isTooOld(byId[String(id)])) {
              selected.add(String(id));
            }
          });
          restored = selected.size > 0;
        }
      }
    } catch (e) {}
    var kindOf = {};
    var blockedInList = 0;
    var seenSelectTitles = new Set();
    var selectSettings = blockSettings();
    var selectBlockedCats = selectSettings.categoryBlock
      ? blockedCategorySet(selectSettings) : new Set();
    var selectCatCache = loadCatCache();
    allVideos.forEach(function (v) {
      // 真判定：标题分类/只看词/已缓存的真分类/时长，命中的默认不勾
      var kind = classifyVideo((v.title || '') + ' ' + (v.url || ''));
      if (!isBlockedKind(kind) && selectSettings.onlyMode &&
          !matchesOnlyWords(v.title || '')) kind = 'only';
      if (!isBlockedKind(kind) && kind !== 'only') {
        var vcats = selectCatCache[v.pageId] || selectCatCache[v.id];
        if (vcats && vcats.some(function (c) {
          return selectBlockedCats.has(c);
        })) kind = 'category';
        else if (vcats && selectSettings.blockCensored &&
            isCensoredText(vcats.join(' '))) kind = 'censored';
      }
      if (!isBlockedKind(kind) && kind !== 'only' &&
          !durationMatches(durationMinutes(v.duration))) kind = 'duration';
      if (selectSettings.dedupe && v.title) {
        var selectKey = normalizeTitleKey(v.title, author ? author.slug : '');
        if (seenSelectTitles.has(selectKey)) kind = 'dup';
        else seenSelectTitles.add(selectKey);
      }
      kindOf[v.id] = kind;
      if (kind === 'only' || isBlockedKind(kind)) blockedInList++;
    });
    var effectivelyBlocked = function (v) {
      return kindOf[v.id] === 'only' || isBlockedKind(kindOf[v.id]);
    };
    if (!hasSavedSelection) {
      // 从没记过才默认勾上没下过的（记过哪怕是空的也照记的来，不许变全选）（被屏蔽的默认不勾）；全都下过就全勾上
      allVideos.forEach(function (v) {
        if (!videoDone(v, doneSet) && !effectivelyBlocked(v) && !isTooOld(v)) {
          selected.add(v.id);
        }
      });
      if (!selected.size) {
        allVideos.forEach(function (v) {
          if (!effectivelyBlocked(v) && !isTooOld(v)) selected.add(v.id);
        });
      }
    } else if (seenSelectionIds) {
      // 重扫后新出现的视频默认勾上（没下过、没被屏蔽的）；
      // 上次见过但没勾的是用户取消的，不许重新勾回来
      allVideos.forEach(function (v) {
        if (!seenSelectionIds.has(String(v.id)) &&
            !videoDone(v, doneSet) && !effectivelyBlocked(v) && !isTooOld(v)) {
          selected.add(v.id);
        }
      });
    }

    var head = line('共 ' + allVideos.length + ' 个视频，勾选要下的' +
      (restored ? '（已恢复上次勾选）' : ''), true);
    head.style.margin = '0';
    head.style.whiteSpace = 'nowrap';
    head.style.overflow = 'hidden';
    head.style.textOverflow = 'ellipsis';
    var noteTexts = [];
    if (stats) {
      if (stats.otherTotal && stats.otherTotal !== stats.endpointTotal) {
        noteTexts.push('两接口报数不一（' +
          (stats.sort === 'new' ? '最新' : '热门') + ' ' + stats.endpointTotal +
          '，另一边 ' + stats.otherTotal + '）');
      }
      if (stats.duplicates) noteTexts.push(stats.duplicates + ' 条重复已去重');
      if (stats.cachedAt) {
        var agoMin = Math.max(1, Math.round((Date.now() - stats.cachedAt) / 60000));
        noteTexts.push((stats.stale ? '这次没扫成，用的是' : '缓存，') +
          (agoMin >= 60 ? Math.round(agoMin / 60) + ' 小时前' : agoMin + ' 分钟前') + '扫的');
      }
      if (stats.failedPages) {
        noteTexts.push(stats.failedPages + ' 页没拉下来' +
          (stats.failedPageNums && stats.failedPageNums.length
            ? '（第 ' + stats.failedPageNums.join('、') + ' 页）' : '') +
          '，扫到的先显示，可在更多里重新扫描补齐');
      }
      if (stats.merged) noteTexts.push('补齐 ' + stats.merged + ' 个');
    }
    if (total && total > allVideos.length) {
      noteTexts.push('有 ' + (total - allVideos.length) + ' 个没扫到（可能要登录或已删）');
    }
    if (blockedInList > 0) {
      noteTexts.push(blockedInList + ' 个被屏蔽/重复默认不勾');
    }
    if (ignoreYears > 0) {
      var tooOldCount = allVideos.filter(isTooOld).length;
      if (tooOldCount > 0) {
        noteTexts.push(tooOldCount + ' 个是 ' + ignoreYears + ' 年前的，已忽略');
      }
    }
    if (noteTexts.length) {
      var noteSpan = el('span', 'font-size:12px;font-weight:400;color:#8fa3bf;margin-left:6px',
        noteTexts.join('；'));
      head.appendChild(noteSpan);
      head.title = head.textContent;
    }

    // 排序选择：最新发布 / 热门，记住选择，切换后重新扫描
    var curSort = authorSort();
    var SORT_BTN = BTN + ';padding:6px;font-size:13px';
    var sortBtn = function (label, sort) {
      return mkBtn(label, curSort === sort ? SORT_BTN + ';background:#2b7fff;font-weight:700' : SORT_BTN,
        function () {
          if (authorSort() === sort) return;
          saveAuthorSort(sort);
          // 勾选按视频 id 留着，切过去还是那几个，绝不清空变全选
          saveSelection();
          scanAuthor();
        });
    };
    var sortRow = el('div', 'display:flex;align-items:center;gap:6px;font-size:13px');
    sortRow.appendChild(el('span', 'flex:none', '排序'));
    var sortBtns = btnRow([sortBtn('最新发布', 'new'), sortBtn('热门', 'best')]);
    sortBtns.style.flex = '1';
    sortBtns.style.marginTop = '0';
    sortRow.appendChild(sortBtns);
    var qualityEl = qualityRow(function () { refresh(); }, true);

    // 以下折叠进「更多」，默认只露排序/只选最近/列表/统计/下载
    var moreNodes = [];
    moreNodes.push(btnRow([mkBtn('重新扫描（不用缓存）', BTN, function () {
      saveSelection();
      scanAuthor(true);
    })]));
    // 搜索框
    var search = el('input', 'width:100%;box-sizing:border-box;border:1px solid rgba(255,255,255,.10);' +
      'border-radius:16px;background:rgba(148,184,255,.10);color:#fff;padding:8px 12px;' +
      'font-size:14px;outline:none;margin-bottom:6px');
    search.type = 'search';
    search.placeholder = '搜标题…';
    moreNodes.push(search);

    // 快捷选择（只作用于当前搜出来/看得见的）
    var SMALL = BTN + ';padding:8px 6px;font-size:13px';
    moreNodes.push(btnRow([
      mkBtn('全选', SMALL, function () { applyToVisible(function (v) { if (!effectivelyBlocked(v) && !isTooOld(v)) selected.add(v.id); }); }),
      mkBtn('清空', SMALL, function () { applyToVisible(function (v) { selected.delete(v.id); }); }),
      mkBtn('反选', SMALL, function () {
        applyToVisible(function (v) {
          if (selected.has(v.id)) selected.delete(v.id);
          else if (!effectivelyBlocked(v) && !isTooOld(v)) selected.add(v.id);
        });
      }),
      mkBtn('只选没下过的', SMALL, function () {
        selected.clear();
        allVideos.forEach(function (v) {
          if (!videoDone(v, doneSet) && !effectivelyBlocked(v) && !isTooOld(v)) {
            selected.add(v.id);
          }
        });
        refresh();
      })
    ]));

    // 按编号选一段
    var rangeRow = el('div', 'display:flex;align-items:center;gap:6px;margin-top:8px;font-size:13px');
    var numCss = 'width:64px;box-sizing:border-box;border:1px solid rgba(255,255,255,.10);' +
      'border-radius:8px;background:rgba(148,184,255,.10);color:#fff;padding:8px;font-size:14px;outline:none';
    var fromInput = el('input', numCss); fromInput.type = 'number'; fromInput.placeholder = '从第';
    fromInput.min = '1'; fromInput.max = String(allVideos.length);
    var toInput = el('input', numCss); toInput.type = 'number'; toInput.placeholder = '到第';
    toInput.min = '1'; toInput.max = String(allVideos.length);
    rangeRow.appendChild(el('span', '', '编号'));
    rangeRow.appendChild(fromInput);
    rangeRow.appendChild(el('span', '', '到'));
    rangeRow.appendChild(toInput);
    rangeRow.appendChild(mkBtn('勾上这段', SMALL + ';flex:1', function () {
      var a = parseInt(fromInput.value, 10) || 1;
      var b = parseInt(toInput.value, 10) || allVideos.length;
      if (a > b) { var t = a; a = b; b = t; }
      allVideos.forEach(function (v, i) {
        if (i + 1 >= a && i + 1 <= b && !effectivelyBlocked(v) && !isTooOld(v)) {
          selected.add(v.id);
        }
      });
      refresh();
    }));
    moreNodes.push(rangeRow);

    // 只选最近 N 个（按当前排序从前往后数，已下过/被屏蔽的跳过不占名额）
    var recentRow = el('div', 'display:flex;align-items:center;gap:6px;font-size:13px');
    var recentInput = el('input', numCss);
    recentInput.type = 'number';
    recentInput.min = '1';
    recentInput.max = String(allVideos.length);
    var savedRecent = 10;
    try {
      var parsedRecent = parseInt(localStorage.getItem('xvdl_recent_n') || '10', 10);
      if (parsedRecent > 0) savedRecent = parsedRecent;
    } catch (e) {}
    recentInput.value = String(savedRecent);
    recentRow.appendChild(el('span', '', '只选最近'));
    recentRow.appendChild(recentInput);
    recentRow.appendChild(el('span', '', '个'));
    recentRow.appendChild(mkBtn('选上', SMALL + ';flex:1', function () {
      var n = parseInt(recentInput.value, 10);
      if (!(n > 0)) n = 10;
      try { localStorage.setItem('xvdl_recent_n', String(n)); } catch (e) {}
      selected.clear();
      var picked = 0;
      for (var i = 0; i < allVideos.length && picked < n; i++) {
        var v = allVideos[i];
        if (videoDone(v, doneSet) || effectivelyBlocked(v) || isTooOld(v)) continue;
        selected.add(v.id);
        picked++;
      }
      refresh();
    }));

    // 忽略几年前的：填年数点应用，太旧的立刻取消勾选，之后批量勾选也跳过；
    // 填 0 应用就是关掉。手动单勾旧的仍然可以
    var ignoreRow = el('div', 'display:flex;align-items:center;gap:6px;font-size:13px');
    var ignoreInput = el('input', numCss);
    ignoreInput.type = 'number';
    ignoreInput.min = '0';
    ignoreInput.max = '50';
    ignoreInput.step = '1';
    ignoreInput.value = String(ignoreYears > 0 ? ignoreYears : 3);
    ignoreInput.title = '填 0 表示不忽略';
    var applyIgnore = function () {
      var y = parseFloat(ignoreInput.value);
      if (!(y >= 0)) y = 0;
      if (y > 50) y = 50;
      ignoreYears = y;
      try { localStorage.setItem('xvdl_ignore_years', String(y)); } catch (e) {}
      var removed = 0;
      var ignored = 0;
      allVideos.forEach(function (v) {
        if (isTooOld(v)) {
          ignored++;
          if (selected.delete(v.id)) removed++;
        }
      });
      refresh();
      showToast(y > 0
        ? '已忽略 ' + y + ' 年前的 ' + ignored + ' 个' +
          (removed ? '（取消勾选 ' + removed + ' 个）' : '')
        : '已关掉忽略旧视频');
    };
    ignoreInput.addEventListener('keydown', function (e) {
      if (e.key === 'Enter') applyIgnore();
    });
    ignoreRow.appendChild(el('span', '', '忽略'));
    ignoreRow.appendChild(ignoreInput);
    ignoreRow.appendChild(el('span', '', '年前的'));
    ignoreRow.appendChild(mkBtn('应用忽略', SMALL + ';flex:1', applyIgnore));

    // 视频列表
    // C 卡片折叠式（用户 2027-01-02 选定）：双列封面卡片勾选，
    // 搜索/全选/编号段等仍折叠在「更多」抽屉里，不挤列表。
    var list = el('div', 'margin-top:6px;flex:1 1 0;min-height:0;overflow-y:auto;' +
      '-webkit-overflow-scrolling:touch;display:grid;grid-template-columns:1fr 1fr;' +
      'gap:12px;align-content:start;padding:10px 2px');
    var rowById = {};
    allVideos.forEach(function (v, i) {
      var row = el('label', 'display:flex;flex-direction:column;gap:6px;padding:8px;' +
        'border:1.5px solid rgba(255,255,255,.09);border-radius:24px;cursor:pointer;' +
        'background:rgba(148,184,255,.08);min-width:0;' +
        'content-visibility:auto;contain-intrinsic-size:auto 190px');
      var coverWrap = el('div', 'position:relative;width:100%');
      if (v.thumb) {
        var img = el('img', 'width:100%;aspect-ratio:16/9;object-fit:cover;' +
          'border-radius:12px;display:block;background:rgba(148,184,255,.16)');
        img.src = v.thumb;
        img.loading = 'lazy';
        img.alt = '';
        coverWrap.appendChild(img);
      } else {
        coverWrap.appendChild(el('div', 'width:100%;aspect-ratio:16/9;' +
          'border-radius:12px;background:rgba(148,184,255,.16)'));
      }
      coverWrap.appendChild(el('span', 'position:absolute;left:6px;top:6px;' +
        'background:rgba(0,0,0,.62);color:#fff;font-size:11px;border-radius:999px;' +
        'padding:2px 7px', String(i + 1)));
      // 五重判定徽章：强命中绿「已下过」，只有封面像橙「疑似重复」
      // （不取消勾选，下载点击时确认），都没命中才露待下。
      // 封面哈希异步算完后 updateDupBadge 补标；强命中顺手取消勾选。
      var dupBadgeEl = null;
      var dupMetaEl = null;
      var dupMetaParts = null;
      var isPendingRow = !!(author && isPendingAuthor(author.slug, author.slug));
      var updateDupBadge = function (verdict) {
        var status = verdict.strong ? '已下过'
          : (verdict.suspect ? '疑似重复' : (isPendingRow ? '待下' : ''));
        if (dupBadgeEl) {
          dupBadgeEl.textContent = verdict.strong ? '✓ 已下过' : status;
          dupBadgeEl.style.display = status ? '' : 'none';
          dupBadgeEl.style.background = verdict.strong
            ? 'rgba(22,163,74,.92)' : 'rgba(245,158,11,.95)';
          dupBadgeEl.style.color = verdict.strong ? '#fff' : '#111';
        }
        if (dupMetaEl && dupMetaParts) {
          var parts = dupMetaParts.slice();
          if (status) parts.push(status);
          var entry = rowById[v.id];
          if (entry) entry.metaBase = parts.join(' · ');
          dupMetaEl.textContent = parts.join(' · ');
        }
        return status;
      };
      var dupVerdictRow = batchVideoVerdict(v, function () {
        var now = batchVideoVerdict(v);
        updateDupBadge(now);
        if (now.strong && selected.delete(v.id)) {
          try { refresh(); } catch (e) {}
        }
      });
      dupBadgeEl = el('span', 'position:absolute;left:6px;bottom:6px;' +
        'font-size:11px;font-weight:700;border-radius:999px;padding:2px 7px', '');
      coverWrap.appendChild(dupBadgeEl);
      var box = el('input', 'position:absolute;right:6px;top:6px;width:24px;height:24px;' +
        'margin:0;accent-color:#2b7fff;cursor:pointer;' +
        'filter:drop-shadow(0 1px 3px rgba(0,0,0,.7))');
      box.type = 'checkbox';
      box.checked = selected.has(v.id);
      box.dataset.vid = v.id;
      coverWrap.appendChild(box);
      row.appendChild(coverWrap);
      var textBox = el('div', 'flex:1;min-width:0');
      var titleEl = el('div', 'font-size:13px;line-height:1.4;display:-webkit-box;' +
        '-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;word-break:break-all',
        (v.title || ('视频 ' + v.id)));
      textBox.appendChild(titleEl);
      var meta = [];
      if (v.duration) meta.push(String(v.duration));
      if (v.uploaded) meta.push(String(v.uploaded));
      if (kindOf[v.id] === 'ai') meta.push('AI');
      if (kindOf[v.id] === 'anime') meta.push('动漫');
      if (kindOf[v.id] === 'custom') meta.push('自定义屏蔽');
      if (kindOf[v.id] === 'elderly') meta.push('老年');
      if (kindOf[v.id] === 'fat') meta.push('肥胖');
      if (kindOf[v.id] === 'ebony') meta.push('黑人');
      if (kindOf[v.id] === 'only') meta.push('不符合只看');
      if (kindOf[v.id] === 'author') meta.push('已屏蔽作者');
      if (kindOf[v.id] === 'duration') meta.push('时长不符');
      if (kindOf[v.id] === 'dup') meta.push('重复');
      dupMetaParts = meta;
      var metaEl = el('div', 'font-size:12px;color:#8fa3bf;margin-top:2px', '');
      dupMetaEl = metaEl;
      textBox.appendChild(metaEl);
      row.appendChild(textBox);
      rowById[v.id] = {
        row: row, box: box, video: v, metaEl: metaEl,
        metaBase: meta.join(' · '), dupBadgeEl: dupBadgeEl,
        dupMetaParts: dupMetaParts, isPendingRow: isPendingRow
      };
      updateDupBadge(dupVerdictRow);
      list.appendChild(row);
    });
    list.dataset.xvList = '1';

    var countLine = line('', true);
    countLine.style.margin = '0';
    countLine.style.fontSize = '13px';
    countLine.style.whiteSpace = 'normal';
    countLine.style.overflow = 'visible';
    countLine.style.wordBreak = 'break-all';
    countLine.style.lineHeight = '1.4';

    function visibleVideos() {
      var kw = search.value.trim().toLowerCase();
      return allVideos.filter(function (v) {
        return !kw || (v.title || '').toLowerCase().indexOf(kw) !== -1;
      });
    }
    function applyToVisible(fn) {
      visibleVideos().forEach(fn);
      refresh();
    }
    var lastDupQuality = null;
    function refresh() {
      var kw = search.value.trim().toLowerCase();
      var totalMin = 0;
      var unknownDur = 0;
      var q = qualityChoice();
      // 大小+时长判定跟当前清晰度的预估区间走：换清晰度重判徽章
      var dupQualityChanged = lastDupQuality !== q;
      lastDupQuality = q;
      allVideos.forEach(function (v) {
        var r = rowById[v.id];
        if (dupQualityChanged && r.dupBadgeEl) {
          var verdictNow = batchVideoVerdict(v);
          var statusNow = verdictNow.strong ? '已下过'
            : (verdictNow.suspect ? '疑似重复'
              : (r.isPendingRow ? '待下' : ''));
          r.dupBadgeEl.textContent = verdictNow.strong
            ? '✓ 已下过' : statusNow;
          r.dupBadgeEl.style.display = statusNow ? '' : 'none';
          r.dupBadgeEl.style.background = verdictNow.strong
            ? 'rgba(22,163,74,.92)' : 'rgba(245,158,11,.95)';
          r.dupBadgeEl.style.color = verdictNow.strong ? '#fff' : '#111';
          var partsNow = (r.dupMetaParts || []).slice();
          if (statusNow) partsNow.push(statusNow);
          r.metaBase = partsNow.join(' · ');
        }
        r.box.checked = selected.has(v.id);
        r.row.style.display = (!kw || (v.title || '').toLowerCase().indexOf(kw) !== -1) ? 'flex' : 'none';
        var isSel = selected.has(v.id);
        r.row.style.borderColor = isSel ? '#2b7fff' : 'rgba(255,255,255,.06)';
        r.row.style.background = isSel
          ? 'rgba(43,127,255,.16)' : 'rgba(148,184,255,.07)';
        // 每卡预估大小：时长 × 当前清晰度码率，换清晰度马上变
        var mins = durationMinutes(v.duration);
        var est = estimateSizeText(mins, q);
        var oldTag = isTooOld(v) ? '已忽略' : '';
        r.metaEl.textContent = r.metaBase +
          (oldTag ? (r.metaBase ? ' · ' : '') + oldTag : '') +
          (est ? ((r.metaBase || oldTag) ? ' · ' : '') + est : '');
        if (selected.has(v.id)) {
          totalMin += mins;
          if (!(mins > 0)) unknownDur++;
        }
      });
      var durText = '';
      if (totalMin >= 60) durText = '，总时长约 ' + (totalMin / 60).toFixed(1) + ' 小时';
      else if (totalMin > 0) durText = '，总时长约 ' + Math.round(totalMin) + ' 分钟';
      var sizeText = '';
      if (totalMin > 0) {
        sizeText = '；' + qualityLabel(q) + '预估 ' +
          estimateSizeText(totalMin, q).replace(/^约 /, '');
      }
      if (unknownDur > 0) {
        sizeText += '（另有 ' + unknownDur + ' 个没时长，没算进去）';
      }
      var ignoreText = '';
      if (ignoreYears > 0) {
        var ignoredNow = 0;
        var unknownAge = 0;
        allVideos.forEach(function (v) {
          if (isTooOld(v)) ignoredNow++;
          else if (videoAgeDays(v) < 0) unknownAge++;
        });
        ignoreText = '；忽略 ' + ignoreYears + ' 年前的 ' + ignoredNow + ' 个' +
          (unknownAge > 0 ? '（另有 ' + unknownAge + ' 个没时间，没法判）' : '');
      }
      countLine.textContent = '已选 ' + selected.size + ' / ' + allVideos.length +
        ' 个' + durText + sizeText + ignoreText;
      saveSelection();
    }
    list.addEventListener('change', function (e) {
      var box = e.target;
      if (!box.dataset || !box.dataset.vid) return;
      if (box.checked) selected.add(box.dataset.vid);
      else selected.delete(box.dataset.vid);
      refresh();
    });
    search.addEventListener('input', refresh);

    function chosenList() {
      var out = [];
      allVideos.forEach(function (v, i) {
        if (selected.has(v.id)) {
          out.push({ id: v.id, pageId: v.pageId || '', url: v.url, title: v.title, thumb: v.thumb || '', duration: v.duration, author: author ? author.slug : '', _num: i + 1 });
        }
      });
      return out;
    }
    function start(q) {
      // 下载点击闸门：强命中跳过并提示，疑似整批确认一次
      var chosen = dupDownloadGateBatch(chosenList(), { batch: true });
      if (!chosen.length) {
        countLine.textContent = '先勾选至少一个视频';
        return;
      }
      if (chosen.length > 100 &&
          !confirm('已选 ' + chosen.length + ' 个视频，会占很多存储空间，确定开始下载吗？')) {
        return;
      }
      startBatch(q, chosen);
    }

    var dlRow = btnRow([
      mkBtn('转到随播下载', BTN_RED + ';padding:12px 14px;font-size:15px', function () {
        var width = String(allVideos.length).length;
        // 下载点击闸门：强命中跳过并提示，疑似整批确认一次
        var gated = dupDownloadGateBatch(chosenList(), { batch: true });
        if (!gated.length) {
          showToast('没有要下载的（已下载过的都跳过了）');
          return;
        }
        sendToDownloaderApp(gated.map(function (v) {
          return {
            id: v.id, pageId: v.pageId || '',
            title: v.title || '',
            page: v.url,
            author: author ? author.slug : '',
            num: String(v._num).padStart(width, '0'),
            thumb: v.thumb || '',
            quality: qualityChoice(),
            targetHeight: qualityTargetHeight(qualityChoice())
          };
        }));
      })
    ]);
    dlRow.style.marginTop = '0';
    // 「更多」是覆盖式抽屉：绝对定位盖在面板下部，展开不挤列表、不溢出
    var moreBox = el('div', 'display:none;position:absolute;left:0;right:0;bottom:0;z-index:6;' +
      'max-height:72%;overflow-y:auto;-webkit-overflow-scrolling:touch;box-sizing:border-box;' +
      'background:rgba(15,23,38,.78);border-top:1px solid rgba(255,255,255,.08);' +
      'border-radius:32px 32px 0 0;padding:16px;box-shadow:0 -16px 48px rgba(0,0,0,.5);backdrop-filter:blur(26px) saturate(160%);-webkit-backdrop-filter:blur(26px) saturate(160%)');
    moreBox.dataset.xvDrawer = '1';
    var moreBtn;
    function setMore(open) {
      moreBox.style.display = open ? 'block' : 'none';
      if (moreBtn) moreBtn.textContent = open ? '更多 ▴' : '更多 ▸';
    }
    var drawerHead = btnRow([
      mkBtn('收起更多', BTN + ';padding:8px 14px', function () { setMore(false); })
    ]);
    drawerHead.style.marginTop = '0';
    drawerHead.style.marginBottom = '8px';
    moreBox.appendChild(drawerHead);
    moreNodes.forEach(function (n) { moreBox.appendChild(n); });
    moreBox.appendChild(btnRow([
      mkBtn('浏览器下载', BTN, function () { start(qualityChoice()); })
    ]));
    moreBox.appendChild(btnRow([
      mkBtn('复制已选链接', BTN, function () { copyLinks(chosenList()); })
    ]));
    moreBtn = mkBtn('更多 ▸', BTN + ';padding:8px 14px', function () {
      setMore(moreBox.style.display !== 'block');
    });
    var moreRow = btnRow([
      moreBtn,
      mkBtn('收起', BTN + ';padding:8px 14px', function () {
        hidePanel();
        mainBtn.textContent = '⬇ 继续勾选下载';
      })
    ]);
    moreRow.style.marginTop = '0';

    // 布局规则（写死，以后加功能照此办）：面板固定三段——
    // 顶部控制区（标题/排序/清晰度/只选最近/忽略旧视频，紧凑行）、中间列表（flex 占满，
    // 保底 35vh 见 fitPanel）、底部统计+下载+更多/收起。
    // 新增控件只能进顶部紧凑行或「更多」抽屉，禁止往面板里平铺新行挤列表。
    var topBox = el('div', 'flex:0 0 auto;' +
      'display:flex;flex-direction:column;gap:5px');
    topBox.dataset.xvTop = '1';
    [head, sortRow, qualityEl, recentRow, ignoreRow].forEach(function (n) { topBox.appendChild(n); });
    var bottomBox = el('div', 'flex:0 0 auto;display:flex;flex-direction:column;gap:5px;margin-top:6px');
    [countLine, dlRow, moreRow].forEach(function (n) { bottomBox.appendChild(n); });
    var nodes = [topBox, list, bottomBox, moreBox];
    showPanel(nodes, 'select');
    refresh();
  }

  function sendToDownloaderApp(items) {
    if (!items.length) { alert('先勾选至少一个视频'); return; }
    if (items.length > 100 &&
        !confirm('已选 ' + items.length + ' 个视频，会占很多存储空间，确定转到随播吗？')) {
      return;
    }
    var chunks = [];
    for (var i = 0; i < items.length; i += 100) chunks.push(items.slice(i, i + 100));
    var markIds = [];
    items.forEach(function (item) {
      markIds.push(item.id, item.pageId, videoIdFromHref(item.page));
    });
    markDownloaded(markIds);
    // 分块逐块发：上一块把 App 拉起来后页面变隐藏，定时器照发下一块
    // 容易丢。等页面重新可见（用户切回来）再发下一块。
    var sendChunk = function (index) {
      if (index >= chunks.length) return;
      if (document.hidden) {
        var onVis = function () {
          if (document.hidden) return;
          document.removeEventListener('visibilitychange', onVis);
          setTimeout(function () { sendChunk(index); }, 800);
        };
        document.addEventListener('visibilitychange', onVis);
        return;
      }
      var json = JSON.stringify(chunks[index]);
      var base64 = btoa(unescape(encodeURIComponent(json)))
        .replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
      location.href = 'videodl://add?data=' + base64;
      if (index + 1 < chunks.length) {
        setTimeout(function () { sendChunk(index + 1); }, 1500);
      }
    };
    sendChunk(0);
    showToast('已转到随播（' + items.length + ' 个），没装的话先装「随播」');
  }

  function copyLinks(list) {
    if (!list.length) { alert('先勾选至少一个视频'); return; }
    var text = list.map(function (v) { return v.url; }).join('\n');
    var done = function () { alert('已复制 ' + list.length + ' 个链接'); };
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(done, function () { prompt('复制这些链接：', text); });
    } else {
      prompt('复制这些链接：', text);
    }
  }

  /* ================= 逐个下载 ================= */

  function parseVideoPage(html) {
    var grab = function (name) {
      var m = html.match(new RegExp(name + "\\s*\\(\\s*'((?:[^'\\\\]|\\\\.)*)'")) ||
        html.match(new RegExp(name + '\\s*\\(\\s*"((?:[^"\\\\]|\\\\.)*)"'));
      return m ? m[1].replace(/\\'/g, "'").replace(/\\"/g, '"')
        .replace(/\\\\/g, '\\') : '';
    };
    var title = grab('setVideoTitle');
    if (!title) {
      var t = html.match(/<title>([^<]+)<\/title>/i);
      if (t) title = t[1].replace(/\s*-\s*XVIDEOS.*$/i, '').trim();
    }
    var high = cleanUrl(grab('setVideoUrlHigh'));
    var low = cleanUrl(grab('setVideoUrlLow'));
    if (!high || !low) {
      var assign = function (key) {
        var m = html.match(new RegExp(key + "\\s*[:=]\\s*['\"]([^'\"]+)['\"]"));
        return m ? cleanUrl(m[1]) : '';
      };
      high = high || assign('url_high');
      low = low || assign('url_low');
    }
    if (!high && !low) {
      var contentUrl = html.match(/"contentUrl"\s*:\s*"([^"]+)"/);
      if (contentUrl) low = cleanUrl(contentUrl[1]);
    }
    if (!high && !low) {
      var og = html.match(/property=["']og:video(?::url)?["'][^>]*content=["']([^"']+)["']/i) ||
        html.match(/content=["']([^"']+)["'][^>]*property=["']og:video/i);
      if (og) low = cleanUrl(og[1]);
    }
    if (!high && !low) {
      var mp4s = html.match(/https?:\/\/[^"'\s<>]+\.mp4[^"'\s<>]*/gi) || [];
      mp4s = mp4s.map(cleanUrl).filter(Boolean);
      if (mp4s.length) low = mp4s.sort(function (a, b) { return b.length - a.length; })[0];
    }
    var candMp4s = (html.match(/https?:\/\/[^"'\s<>]+\.mp4[^"'\s<>]*/gi) || [])
      .map(cleanUrl).filter(Boolean);
    var candidates = sameVideoCandidates(high, low, candMp4s);
    return { title: decodeEntities(title), high: high, low: low, candidates: candidates };
  }

  function alternateVideoUrls(url, videoId) {
    var out = [];
    var m = String(url).match(/\/video\.?([a-z0-9]+)\/(.*)$/i);
    if (m) {
      out.push(location.origin + '/video.' + m[1] + '/' + m[2]);
      out.push(location.origin + '/video' + m[1] + '/' + m[2]);
    }
    if (videoId && /^\d+$/.test(String(videoId))) {
      out.push(location.origin + '/embedframe/' + videoId);
    }
    return out.filter(function (u, i) {
      return u !== url && out.indexOf(u) === i;
    });
  }
  function fetchTextGm(url) {
    return new Promise(function (resolve, reject) {
      if (typeof GM_xmlhttpRequest !== 'function') {
        reject(new Error('no-gm-xhr'));
        return;
      }
      GM_xmlhttpRequest({
        method: 'GET',
        url: url,
        timeout: 20000,
        headers: { 'Accept': 'text/html,application/xhtml+xml' },
        onload: function (res) {
          if (res.status >= 200 && res.status < 300) resolve(res.responseText);
          else reject(new Error('HTTP ' + res.status));
        },
        onerror: function () { reject(new Error('network')); },
        ontimeout: function () { reject(new Error('timeout')); }
      });
    });
  }
  function parseOrThrow(html) {
    var info = parseVideoPage(html);
    if (!info.high && !info.low) {
      var t = String(html || '').match(/<title>([^<]*)<\/title>/i);
      throw new Error('no-url:' + (t ? t[1].trim().slice(0, 40) : '无标题') +
        '|' + String(html || '').length);
    }
    return info;
  }
  function fetchVideoInfoViaFrame(url) {
    return new Promise(function (resolve, reject) {
      var frame = document.createElement('iframe');
      frame.style.cssText = 'position:fixed;width:2px;height:2px;left:-10px;top:-10px;' +
        'opacity:0;pointer-events:none;border:0';
      frame.src = url;
      document.body.appendChild(frame);
      var started = Date.now();
      var timer = setInterval(function () {
        var info = null;
        try {
          var win = frame.contentWindow;
          var p = win && win.html5player;
          if (p && (p.url_high || p.url_low)) {
            info = {
              title: p.video_title || '',
              high: cleanUrl(p.url_high || ''),
              low: cleanUrl(p.url_low || '')
            };
          } else if (win && win.document) {
            var video = win.document.querySelector('video');
            var src = video && (video.currentSrc || video.src || '');
            if (src && /\.mp4/i.test(src)) {
              info = { title: win.document.title || '', high: '', low: cleanUrl(src) };
            }
          }
        } catch (e) {}
        if (info && (info.high || info.low)) {
          clearInterval(timer);
          frame.remove();
          resolve(info);
        } else if (Date.now() - started > 20000) {
          clearInterval(timer);
          frame.remove();
          reject(new Error('no-url'));
        }
      }, 500);
    });
  }
  function fetchVideoInfo(url, attempt, videoId) {
    attempt = attempt || 0;
    return fetchText(url).then(parseOrThrow).catch(function (err) {
      var msg = String((err && err.message) || '');
      if (/HTTP 404/.test(msg) && attempt === 0) {
        var alternates = alternateVideoUrls(url, videoId);
        var chain = Promise.reject(err);
        alternates.forEach(function (alt) {
          chain = chain.catch(function () {
            return fetchText(alt).then(function (html) {
              var info = parseVideoPage(html);
              if (!info.high && !info.low) throw new Error('no-url');
              return info;
            });
          });
        });
        return chain;
      }
      if (attempt >= 1) {
        return fetchTextGm(url).then(parseOrThrow)
          .catch(function () {
            if (videoId && /^\d+$/.test(String(videoId))) {
              return fetchTextGm(location.origin + '/embedframe/' + videoId)
                .then(parseOrThrow);
            }
            throw err;
          })
          .catch(function () { return fetchVideoInfoViaFrame(url); });
      }
      return sleep(1500).then(function () {
        return fetchVideoInfo(url, attempt + 1, videoId);
      });
    });
  }
  function failureReason(err) {
    var msg = String((err && err.message) || err || '');
    if (msg.indexOf('no-url:') === 0) {
      return '页面里没找到视频地址，网站返回的是「' +
        msg.slice(7).replace('|', '」，页面大小 ') + '」';
    }
    if (msg === 'no-url') return '页面里没找到视频地址（可能已删、要登录或是 RED 视频）';
    if (/HTTP 403|HTTP 429/.test(msg)) return '网站暂时限流了（' + msg + '）';
    if (/HTTP 404/.test(msg)) return '视频页不存在（404，可能已删或地址变了）';
    if (/HTTP/.test(msg)) return '打开视频页失败（' + msg + '）';
    if (/abort|cancel/i.test(msg)) return '已取消';
    if (msg === 'timeout') return '下载超时';
    return '下载被拦或网络问题';
  }

  function gmDownload(url, name, onProgress) {
    return new Promise(function (resolve, reject) {
      if (typeof GM_download !== 'function') {
        reject(new Error('no-gm-download'));
        return;
      }
      var settled = false;
      var lastProgressAt = Date.now();
      var sawProgress = false;
      function finish(fn, value) {
        if (settled) return;
        settled = true;
        clearInterval(watchdog);
        currentDownload = null;
        fn(value);
      }
      // 有些手机浏览器把下载交给自己的下载器，脚本收不到进度和完成通知。
      // 10 秒没收到任何进度，就当已经交出去了，继续下一个，不再死等。
      var watchdog = setInterval(function () {
        var silentMs = Date.now() - lastProgressAt;
        if ((!sawProgress && silentMs > 10000) || silentMs > 180000) {
          onProgress(-1);
          finish(resolve, 'handed');
        }
      }, 1000);
      try {
        currentDownload = GM_download({
          url: url,
          name: name,
          saveAs: false,
          onprogress: function (e) {
            sawProgress = true;
            lastProgressAt = Date.now();
            if (e && e.total > 0) onProgress(Math.floor(e.loaded / e.total * 100));
          },
          onload: function () { finish(resolve, 'done'); },
          onerror: function (e) { finish(reject, new Error((e && e.error) || 'download-error')); },
          ontimeout: function () { finish(reject, new Error('timeout')); }
        });
      } catch (e) { finish(reject, e); }
    });
  }

  function startBatch(q, chosen) {
    if (typeof GM_download !== 'function') {
      showPanel([
        line('这个浏览器不支持批量下载', true),
        line('可以先复制已选链接，粘到下载工具里下；或者换支持油猴的浏览器再试。'),
        btnRow([mkBtn('复制已选链接', BTN_RED, function () { copyLinks(chosen); }),
                mkBtn('关闭', BTN, hidePanel)])
      ]);
      return;
    }
    quality = q;
    queue = chosen;
    failed = [];
    doneCount = 0; handedCount = 0;
    skipCount = 0;
    currentIndex = 0;
    pauseAfterCurrent = false;
    stopRequested = false;
    runQueue(false);
  }

  function runQueue(skipDone) {
    state = 'downloading';
    var doneSet = loadGlobalDone();
    var authorDone = loadDone();
    var total = queue.length;
    var statusLine = line('', true);
    var detailLine = line('');
    var etaLine = el('div', 'margin:0 0 8px;color:#8fa3bf;font-size:13px', '');
    var batchStart = Date.now();
    var pauseBtn = mkBtn('暂停', BTN, function () {
      pauseAfterCurrent = !pauseAfterCurrent;
      pauseBtn.textContent = pauseAfterCurrent ? '继续' : '暂停';
      if (pauseAfterCurrent) detailLine.textContent = '当前这个下完就暂停…';
    });
    var stopBtn = mkBtn('停止', BTN, function () {
      stopRequested = true;
      if (currentDownload && currentDownload.abort) {
        try { currentDownload.abort(); } catch (e) {}
      }
    });
    downloadPanelNodes = [statusLine, detailLine, etaLine, btnRow([pauseBtn, stopBtn])];
    showPanel(downloadPanelNodes, 'download');
    mainBtn.textContent = '下载中…（点开看进度）';

    var authorName = sanitize(author ? author.slug : 'xvideos', 40);

    function finish(stopped) {
      state = 'done';
      mainBtn.textContent = '⬇ 下载作者全部视频';
      var nodes = [
        line(stopped ? '已停止' : '全部下完了 🎉', true),
        line('成功 ' + doneCount + ' 个' +
          (handedCount ? '，已交浏览器下载 ' + handedCount + ' 个（没确认下完，不算已下载）' : '') +
          (skipCount ? '，跳过已下过的 ' + skipCount + ' 个' : '') +
          (failed.length ? '，失败 ' + failed.length + ' 个' : ''))
      ];
      var buttons = [];
      if (stopped && currentIndex < total) {
        buttons.push(mkBtn('继续下载剩余', BTN_RED, function () {
          pauseAfterCurrent = false;
          stopRequested = false;
          runQueueFrom(currentIndex, skipDone);
        }));
      }
      if (failed.length) {
        buttons.push(mkBtn('重试失败的 ' + failed.length + ' 个', BTN_RED, function () {
          queue = failed.slice();
          failed = [];
          doneCount = 0; skipCount = 0; currentIndex = 0;
          stopRequested = false; pauseAfterCurrent = false;
          runQueue(false);
        }));
      }
      if (allVideos.length) {
        buttons.push(mkBtn('返回勾选列表', BTN, function () { openSelectPanel(); }));
      }
      buttons.push(mkBtn('关闭', BTN, hidePanel));
      nodes.push(btnRow(buttons));
      showPanel(nodes);
    }

    function runQueueFrom(startAt, skip) {
      state = 'downloading';
      downloadPanelNodes = [statusLine, detailLine, etaLine, btnRow([pauseBtn, stopBtn])];
      showPanel(downloadPanelNodes, 'download');
      mainBtn.textContent = '下载中…（点开看进度）';
      step(startAt, skip);
    }

    function step(i, skip) {
      currentIndex = i;
      if (stopRequested) { finish(true); return; }
      if (i >= total) { finish(false); return; }
      if (pauseAfterCurrent) {
        state = 'paused';
        statusLine.textContent = '已暂停（' + i + ' / ' + total + '）';
        detailLine.textContent = '点「继续」接着下，关掉页面下次会自动跳过下过的。';
        var wait = setInterval(function () {
          if (stopRequested) { clearInterval(wait); finish(true); }
          else if (!pauseAfterCurrent) {
            clearInterval(wait);
            state = 'downloading';
            step(i, skip);
          }
        }, 400);
        return;
      }

      var video = queue[i];
      if (skip && videoDone(video, doneSet)) {
        skipCount++;
        step(i + 1, skip);
        return;
      }

      statusLine.textContent = '正在下载第 ' + (i + 1) + ' / ' + total + ' 个';
      detailLine.textContent = '正在取视频地址…';
      if (doneCount >= 2 && i < total) {
        var avgMs = (Date.now() - batchStart) / Math.max(1, doneCount + failed.length);
        var remainMin = Math.round(avgMs * (total - i) / 60000);
        etaLine.textContent = remainMin >= 60
          ? '按现在的速度，预计还要约 ' + (remainMin / 60).toFixed(1) + ' 小时'
          : '按现在的速度，预计还要约 ' + Math.max(1, remainMin) + ' 分钟';
      }

      // 地址有过期时间，所以轮到哪个才取哪个
      fetchVideoInfo(video.url, 0, video.id)
        .then(function (info) {
          var url = pickQualityUrl(info, quality);
          if (!url) throw new Error('no-url');
          var title = sanitize(info.title || video.title || video.id, 90);
          var num = String(video._num || (i + 1)).padStart(String(allVideos.length || total).length, '0');
          var name = authorName + ' - ' + num + ' - ' + title + '.mp4';
          detailLine.textContent = title;
          return gmDownload(url, name, function (pct) {
            detailLine.textContent = pct < 0
              ? '已交给浏览器下载，继续下一个…'
              : title + '（' + pct + '%）';
          }).then(function (result) {
            if (result === 'handed') {
              handedCount++;
              return sleep(3000).then(function () { return 'handed'; });
            }
            return result;
          });
        })
        .then(function (result) {
          if (result === 'handed') return; // 没确认下完，不标已下载
          doneCount++;
          authorDone.add(video.id);
          saveDone(authorDone);
          markDownloaded([video.id, video.pageId, videoIdFromHref(video.url)]);
        })
        .catch(function (err) {
          if (stopRequested) return;
          failed.push(video);
          detailLine.textContent = '这个失败了：' + failureReason(err) + '，继续下一个…';
        })
        .then(function () {
          if (stopRequested) { finish(true); return; }
          return sleep(600).then(function () { step(i + 1, skip); });
        });
    }

    step(0, skipDone);
  }

  /* ================= 单个视频页 ================= */

  function singleVideoUrls() {
    var out = { high: '', low: '', candidates: [] };
    try {
      var p = (typeof unsafeWindow !== 'undefined' && unsafeWindow.html5player) || window.html5player;
      if (p) {
        out.high = cleanUrl(p.url_high);
        out.low = cleanUrl(p.url_low);
      }
    } catch (e) {}
    var pageInfo = parseVideoPage(document.documentElement.outerHTML);
    if (!out.high) out.high = pageInfo.high;
    if (!out.low) out.low = pageInfo.low;
    out.candidates = sameVideoCandidates(out.high, out.low,
      pageInfo.candidates || []);
    return out;
  }

  function downloadSingle(q) {
    var urls = singleVideoUrls();
    var url = pickQualityUrl(urls, q);
    if (!url) {
      showPanel([line('没找到视频地址，先播放一下再点。'),
        btnRow([mkBtn('关闭', BTN, hidePanel)])]);
      return;
    }
    var title = sanitize(document.title.replace(/\s*-\s*XVIDEOS.*$/i, ''), 100);
    var status = line('下载中… 0%', true);
    var cancelled = false;
    var cancelBtn = mkBtn('取消下载', BTN, function () {
      cancelled = true;
      if (currentDownload && currentDownload.abort) {
        try { currentDownload.abort(); } catch (e) {}
      }
      status.textContent = '已取消下载';
      cancelBtn.textContent = '关闭';
      cancelBtn.onclick = hidePanel;
      setTimeout(hidePanel, 1500);
    });
    showPanel([status, line(title), btnRow([cancelBtn])]);
    gmDownload(url, title + '.mp4', function (pct) {
      if (cancelled) return;
      status.textContent = pct < 0
        ? '已交给浏览器下载，去浏览器下载列表看进度'
        : '下载中… ' + pct + '%';
    }).then(function (result) {
      if (cancelled) return;
      if (result !== 'handed') markDownloaded([videoIdFromHref(location.pathname)]);
      status.textContent = result === 'handed'
        ? '已交给浏览器下载，去浏览器下载列表看进度'
        : '下载完成 ✓';
      setTimeout(hidePanel, 2500);
    }).catch(function (err) {
      if (cancelled || /abort|cancel/i.test(String((err && err.message) || ''))) {
        status.textContent = '已取消下载';
        setTimeout(hidePanel, 1500);
        return;
      }
      status.textContent = '直接下载被拦下了，已打开视频，长按选「保存视频」';
      window.open(url, '_blank');
    });
  }

  /* ================= 主按钮 ================= */

  function onMainClick() {
    if (isVideoPage) {
      if (panel.style.display === 'flex') { hidePanel(); return; }
      var singleEst = line('');
      var updateSingleEst = function () {
        var durEl = document.querySelector('.duration');
        var videoEl = document.querySelector('video');
        var mins = durationMinutes(durEl ? durEl.textContent : '');
        if (!(mins > 0) && videoEl && isFinite(videoEl.duration) &&
            videoEl.duration > 0) {
          mins = videoEl.duration / 60;
        }
        var q = qualityChoice();
        var est = estimateSizeText(mins, q);
        singleEst.textContent = est
          ? qualityLabel(q) + '预估 ' + est + '（按时长估，实际会有出入）'
          : '';
        singleEst.style.display = est ? '' : 'none';
      };
      updateSingleEst();
      // 单视频页重复判定候选；先判一次把封面哈希排上队，
      // 点下载时闸门就能用上（强命中跳过提示、疑似先确认）
      var singleCandidate = function () {
        var pageAuthor = currentPageAuthor();
        var durEl = document.querySelector('.duration');
        var videoEl = document.querySelector('video');
        var dur = dupDurationSeconds(durEl ? durEl.textContent.trim() : '');
        if (!(dur > 0) && videoEl && isFinite(videoEl.duration) &&
            videoEl.duration > 0) {
          dur = videoEl.duration;
        }
        return {
          id: videoIdFromHref(location.pathname),
          url: location.href,
          title: document.title.replace(/\s*-\s*XVIDEOS.*$/i, '').trim(),
          authorName: pageAuthor ? pageAuthor.name : '',
          authorSlug: pageAuthor ? pageAuthor.slug : '',
          duration: dur,
          thumb: (document.querySelector('meta[property="og:image"]') || {}).content || ''
        };
      };
      safe(function () {
        duplicateVerdict(singleCandidate(), { learn: true });
      }, 'dupSingleWarm');
      showPanel([
        line('下载这个视频', true),
        qualityRow(updateSingleEst),
        singleEst,
        btnRow([
          mkBtn('转到随播', BTN_RED, function () {
            var cand = singleCandidate();
            if (!dupDownloadGateSingle(cand)) return;
            sendToDownloaderApp([{
              id: cand.id,
              title: cand.title,
              page: location.href,
              author: cand.authorName,
              num: '',
              quality: qualityChoice(),
              targetHeight: qualityTargetHeight(qualityChoice()),
              thumb: cand.thumb
            }]);
          })
        ]),
        btnRow([
          mkBtn('浏览器下载', BTN, function () {
            if (!dupDownloadGateSingle(singleCandidate())) return;
            downloadSingle(qualityChoice());
          })
        ]),
        btnRow([mkBtn('关闭', BTN, hidePanel)])
      ]);
      return;
    }
    if (state === 'scanning') return;
    if (state === 'downloading' || state === 'paused' || state === 'ready' || state === 'done') {
      if (panel.style.display === 'flex') hidePanel(); else { fitPanel(); panel.style.display = 'flex'; }
      return;
    }
    scanAuthor();
  }

  safe(buildUI, 'buildUI');
  safe(restoreScrollPosition, 'restoreScroll');
  safe(setupPlayer, 'setupPlayer');
  safe(setupInfiniteScroll, 'infiniteScroll');
  safe(translateVideoPage, 'translatePage');
  safe(translateTagsPage, 'translateTags');
  safe(setupTagsPageLayout, 'tagsLayout');
  setTimeout(function () {
    safe(function () { checkFavoriteUpdates(false); }, 'favUpdates');
  }, 4000);
  // 正在看某个收藏作者的主页：他的更新提醒算看过了
  if (author) safe(function () { clearFavUpdate(author.slug); }, 'favClear');
  // 兜底复查：按钮被冲掉补回来；站内跳转（不刷新换页面）时重判
  // 页面类型并重建按钮；封面控件缺了就补处理一遍。
  var lastPath = location.pathname + location.search;
  function refreshPageState() {
    path = location.pathname.replace(/\/+$/, '') || '/';
    isVideoPage = /^\/video\.?[a-z0-9]+/i.test(path);
    author = isVideoPage ? null : authorInfo();
    var wrapEl = document.getElementById('xv-dl-wrap');
    if (wrapEl) wrapEl.remove();
    // 站内跳转重置扫描/面板状态：旧作者的列表和勾选不能带到新页面，
    // panelMode 跟新空面板一致，不然点主按钮开出空面板还以为在勾选
    state = 'idle';
    allVideos = [];
    queue = [];
    failed = [];
    lastScanStats = null;
    downloadPanelNodes = null;
    panelMode = 'other';
    safe(function () { if (batchMode) exitBatchMode(); }, 'exitBatch');
    safe(stopPreview, 'stopPreview');
    redEidCache = null; // RED 名单是上一页的，站内跳转清空重读
    tagsTranslateSig = '';
    extrasLastRun = 0;
    // 站内跳转后无限滚动的下一页地址还是旧页的，不重置就会抓回旧内容；
    // 代次+1 让还在飞的旧页抓取回来时直接丢弃
    infiniteGeneration++;
    infinitePages = 0;
    infiniteLoading = false;
    infiniteNext = '';
    infiniteChain = 0;
    infiniteVisited = new Set();
    safe(buildUI, 'buildUI');
    safe(setupInfiniteScroll, 'infiniteScroll');
      safe(translateVideoPage, 'translatePage');
    safe(translateTagsPage, 'translateTags');
    safe(setupTagsPageLayout, 'tagsLayout');
    safe(setupPlayer, 'setupPlayer');
    scheduleApplyBlocking();
  }
  window.addEventListener('popstate', function () {
    setTimeout(refreshPageState, 300);
  });
  window.addEventListener('hashchange', scheduleApplyBlocking);
  document.addEventListener('visibilitychange', function () {
    if (!document.hidden) scheduleApplyBlocking();
  });
  // 从浏览器缓存返回（后退/前进）时页面不重跑脚本，控件可能已被冲掉
  window.addEventListener('pageshow', function (e) {
    if (e.persisted) refreshPageState();
    else scheduleApplyBlocking();
  });
  setInterval(function () {
    try {
      // 只刷新自己的心跳：owner 被别的副本接管后别再抢写时间戳打架
      var ownerNow = document.documentElement.dataset.xvdlOwner;
      if (!ownerNow) {
        document.documentElement.dataset.xvdlOwner = xvdlOwnerToken;
        ownerNow = xvdlOwnerToken;
      }
      if (ownerNow === xvdlOwnerToken) {
        document.documentElement.dataset.xvdlLoaded = String(Date.now());
      }
    } catch (e) {}
    if (document.hidden) return;
    if (location.pathname + location.search !== lastPath) {
      lastPath = location.pathname + location.search;
      refreshPageState();
      return;
    }
    var wrapNow = document.getElementById('xv-dl-wrap');
    if ((!wrapNow || !wrapNow.querySelector('button') ||
         (blockBtn && !document.contains(blockBtn))) && document.body) {
      safe(buildUI, 'buildUI');
      return;
    }
    var cards = document.getElementsByClassName('thumb-block').length;
    if (cards > 0 &&
        document.getElementsByClassName('xv-cover-bar').length < cards) {
      scheduleApplyBlocking();
    }
  }, 2500);
})();
