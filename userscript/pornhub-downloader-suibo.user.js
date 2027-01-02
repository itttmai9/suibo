// ==UserScript==
// @name         Pornhub 增强
// @namespace    local.pornhub.downloader
// @version      0.2.0
// @description  批量/单个下载转随播；分类/作者屏蔽、隐藏作者、待下标记；跨站多重重复检测（强命中隐藏、疑似橙标）；设置导入导出
// @author       itttmai
// @match        *://*.pornhub.com/*
// @match        *://pornhub.com/*
// @run-at       document-idle
// @grant        GM_xmlhttpRequest
// @grant        unsafeWindow
// @connect      *
// ==/UserScript==

(function () {
  'use strict';

  var ownerToken = Math.random().toString(36).slice(2) + Date.now().toString(36);
  try {
    var prev = parseInt(document.documentElement.dataset.phdlLoaded || '0', 10);
    var age = Date.now() - prev;
    if (prev && age >= 0 && age < 6000) return;
    document.documentElement.dataset.phdlLoaded = String(Date.now());
    document.documentElement.dataset.phdlOwner = ownerToken;
  } catch (e) {}
  setInterval(function () {
    try {
      if (document.documentElement.dataset.phdlOwner === ownerToken) {
        document.documentElement.dataset.phdlLoaded = String(Date.now());
      }
    } catch (e) {}
  }, 2500);

  /* ---------- 工具 ---------- */
  function $(s, r) { return (r || document).querySelector(s); }
  function $$(s, r) { return Array.prototype.slice.call((r || document).querySelectorAll(s)); }
  function el(tag, css, text) {
    var n = document.createElement(tag);
    if (css) n.style.cssText = css;
    if (text != null) n.textContent = text;
    return n;
  }
  function safe(fn) { try { return fn(); } catch (e) { return undefined; } }
  function load(key, def) {
    try {
      var v = JSON.parse(localStorage.getItem(key) || 'null');
      return v == null ? def : v;
    } catch (e) { return def; }
  }
  function save(key, v) { try { localStorage.setItem(key, JSON.stringify(v)); } catch (e) {} }
  function cleanList(v) {
    if (!Array.isArray(v)) return [];
    return v.filter(function (x) { return x && typeof x === 'object' && x.slug; });
  }

  /* ---------- 状态 ---------- */
  var settings = load('phdl_block', {});
  if (!Array.isArray(settings.cats)) settings.cats = [];
  if (settings.hideDone == null) settings.hideDone = true;
  if (settings.hidePending == null) settings.hidePending = false;
  if (settings.showHidden == null) settings.showHidden = false;
  var blockedAuthors = cleanList(load('phdl_blocked_authors', []));
  var pendingAuthors = cleanList(load('phdl_pending_authors', []));
  var hiddenAuthors = cleanList(load('phdl_hidden_authors', []));
  var doneSet = new Set((load('phdl_done_all', []) || []).map(String));
  var catNames = load('phdl_catnames', {}) || {};
  var catCache = load('phdl_video_cats', {}) || {};
  var quality = load('phdl_quality', '720') || '720';

  function saveSettings() { save('phdl_block', settings); }
  function saveLists() {
    save('phdl_blocked_authors', blockedAuthors);
    save('phdl_pending_authors', pendingAuthors);
    save('phdl_hidden_authors', hiddenAuthors);
  }
  function saveDone() { save('phdl_done_all', Array.from(doneSet)); }
  function normSlug(s) { return String(s || '').toLowerCase().replace(/[\s_-]+/g, ''); }
  function inList(list, author) {
    if (!author) return false;
    var slug = normSlug(author.slug), name = normSlug(author.name);
    return list.some(function (x) {
      return normSlug(x.slug) === slug || (name && normSlug(x.name) === name);
    });
  }
  function removeFrom(list, author) {
    var slug = normSlug(author.slug), name = normSlug(author.name);
    return list.filter(function (x) {
      return normSlug(x.slug) !== slug && !(name && normSlug(x.name) === name);
    });
  }

  /* ---------- 跨站多重重复检测 ----------
   * 随播注入脚本前把已下载名单放进 window.__suiboDone（v2）：
   *   { v: 2, items: [{ id, page, title, author, durationSec,
   *                     sizeBytes, thumb, dhash }, ...] }
   * 字段名尽量兼容（url/href、duration、size、cover、dHash 等），
   * 没在随播里跑时没有这个变量，整段自动跳过，只靠本地记录。
   * 五重判定（任一强命中即已下载）：
   *   1 viewkey / 链接里的视频 ID 相同
   *   2 作者 + 标题归一后相同
   *   3 标题（归一相同或词集 Jaccard>=0.85）+ 时长接近（±3 秒或 1%）
   *   4 大小 + 时长（卡片/批量面板有大小或预估时才用；没有就只留函数）
   *   5 封面 dHash 汉明距离<=8，且时长±5 秒或标题词集>=0.5
   * 只沾边（标题像但时长对不上、封面像但没旁证等）判疑似：橙标不隐藏，
   * 下载时要确认；强命中绿标 + 隐藏（作者主页只标不藏，和原来一致），
   * 并把 viewkey 学进 phdl_done_all。作者相同本身永远不算重复，
   * 作者的新视频照常显示。 */
  function normText(s) {
    return String(s || '').toLowerCase().replace(
      /[^a-z0-9\u00e0-\u024f\u0400-\u04ff\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uac00-\ud7af]+/g, '');
  }
  function titleTokens(s) {
    var set = new Set();
    String(s || '').toLowerCase().split(/[^a-z0-9\u00e0-\u024f\u0400-\u04ff]+/)
      .forEach(function (w) { if (w.length >= 2) set.add(w); });
    // 中日韩标题没空格：用双字片段当词
    var cjk = String(s || '').match(/[\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uac00-\ud7af]+/g) || [];
    cjk.forEach(function (run) {
      if (run.length === 1) set.add(run);
      for (var i = 0; i + 1 < run.length; i++) set.add(run.slice(i, i + 2));
    });
    return set;
  }
  function jaccard(a, b) {
    if (!a.size || !b.size) return 0;
    var inter = 0;
    a.forEach(function (t) { if (b.has(t)) inter++; });
    return inter / (a.size + b.size - inter);
  }
  function parseDurationText(text) {
    var m = String(text || '').match(/(?:^|[^\d:])(\d{1,3}):([0-5]\d)(?::([0-5]\d))?(?![\d:])/);
    if (!m) return 0;
    return m[3] != null
      ? (+m[1]) * 3600 + (+m[2]) * 60 + (+m[3])
      : (+m[1]) * 60 + (+m[2]);
  }
  function durationValue(v) {
    if (v == null || v === '') return 0;
    if (typeof v === 'number') return v > 0 ? Math.round(v) : 0;
    var s = String(v).trim();
    if (/^\d+(\.\d+)?$/.test(s)) return Math.round(parseFloat(s)) || 0;
    return parseDurationText(s);
  }
  function sizeValue(v) {
    if (v == null || v === '') return 0;
    if (typeof v === 'number') return v > 0 ? v : 0;
    var m = String(v).replace(/,/g, '').match(/([\d.]+)\s*(TB|GB|MB|KB|B)\b/i);
    if (!m) return 0;
    var mult = { B: 1, KB: 1024, MB: 1048576, GB: 1073741824, TB: 1099511627776 };
    return Math.round(parseFloat(m[1]) * mult[m[2].toUpperCase()]);
  }
  function fmtDuration(sec) {
    sec = Math.round(sec || 0);
    if (!sec) return '';
    var h = Math.floor(sec / 3600), m = Math.floor(sec % 3600 / 60), s = sec % 60;
    var mm = h ? String(m).padStart(2, '0') : String(m);
    return (h ? h + ':' : '') + mm + ':' + String(s).padStart(2, '0');
  }
  function idFromUrl(url) {
    var s = String(url || '');
    var m = s.match(/viewkey=([a-z0-9]+)/i) ||
      s.match(/\/video\.([a-z0-9]+)(?:\/|$)/i) ||
      s.match(/\/video([a-z0-9]+)(?:\/|$)/i);
    return m ? m[1].toLowerCase() : '';
  }
  function normDHash(v) {
    if (Array.isArray(v) && v.length === 8) {
      return v.map(function (b) {
        return ('0' + (b & 255).toString(16)).slice(-2);
      }).join('');
    }
    var s = String(v == null ? '' : v).trim().toLowerCase().replace(/^0x/, '');
    if (/^[0-9a-f]{16}$/.test(s)) return s;
    if (/^[01]{64}$/.test(s)) {
      var out = '';
      for (var i = 0; i < 64; i += 4) out += parseInt(s.slice(i, i + 4), 2).toString(16);
      return out;
    }
    return '';
  }
  function hammingHex(a, b) {
    if (!a || !b || a.length !== b.length) return 99;
    var d = 0;
    for (var i = 0; i < a.length; i++) {
      var x = parseInt(a[i], 16) ^ parseInt(b[i], 16);
      while (x) { d += x & 1; x >>= 1; }
    }
    return d;
  }
  function authorNorms(author) {
    var out = new Set();
    if (!author) return out;
    if (typeof author === 'string') {
      var n = normText(author); if (n) out.add(n);
    } else {
      [author.slug, author.name].forEach(function (x) {
        var n = normText(x); if (n) out.add(n);
      });
    }
    return out;
  }

  var suiboDoneRaw, suiboDoneCache = null;
  function suiboDone() {
    var raw = null;
    try {
      var w = (typeof unsafeWindow !== 'undefined' && unsafeWindow) || window;
      raw = w.__suiboDone || window.__suiboDone || null;
      if (!raw) raw = w.__suiboXvDone || window.__suiboXvDone || null;
    } catch (e) {}
    if (raw === suiboDoneRaw && suiboDoneCache) return suiboDoneCache;
    suiboDoneRaw = raw;
    var items = [];
    if (raw && Array.isArray(raw.items)) items = raw.items;
    else if (Array.isArray(raw)) items = raw;
    else if (raw && (Array.isArray(raw.ids) || Array.isArray(raw.keys))) {
      // 旧版 __suiboXvDone：ids + 「作者|标题」匹配键，拆成条目凑合用
      (raw.ids || []).forEach(function (id) { items.push({ id: id }); });
      (raw.keys || []).forEach(function (k) {
        var bar = String(k).indexOf('|');
        if (bar > 0) items.push({
          author: String(k).slice(0, bar), title: String(k).slice(bar + 1),
          _preNormed: true
        });
      });
    }
    var norm = [], byId = new Map(), byAuthorTitle = new Map(),
      byTitle = new Map(), tokenIndex = new Map(), sizeItems = [], hashItems = [];
    items.forEach(function (it) {
      if (!it || typeof it !== 'object') return;
      var page = it.page || it.url || it.href || it.link || '';
      var ids = new Set();
      [it.id, it.viewkey, it.key, it.videoId, it.pageId].forEach(function (x) {
        if (x != null && x !== '') ids.add(String(x).toLowerCase());
      });
      var urlId = idFromUrl(page);
      if (urlId) ids.add(urlId);
      var title = String(it.title || it.name || '');
      var titleNorm = normText(title);
      var entry = {
        ids: ids, page: page, title: title, titleNorm: titleNorm,
        tokens: titleTokens(title),
        authorNorms: authorNorms(it.author || it.authorName || it.uploader || it.channel),
        durationSec: durationValue(
          it.durationSec != null ? it.durationSec :
          it.durationSeconds != null ? it.durationSeconds :
          it.duration != null ? it.duration :
          it.dur != null ? it.dur : it.length),
        sizeBytes: sizeValue(
          it.sizeBytes != null ? it.sizeBytes :
          it.fileSize != null ? it.fileSize : it.size),
        thumb: it.thumb || it.thumbnail || it.cover || it.coverUrl || '',
        dhash: normDHash(it.dhash || it.dHash || it.coverHash || it.thumbHash || it.cover) ||
          normDHash(hashCache[it.thumb || it.thumbnail || it.cover || it.coverUrl || ''])
      };
      if (!entry.ids.size && !entry.titleNorm && !entry.dhash) return;
      var idx = norm.length;
      norm.push(entry);
      entry.ids.forEach(function (id) { if (!byId.has(id)) byId.set(id, entry); });
      if (entry.titleNorm) {
        if (!byTitle.has(entry.titleNorm)) byTitle.set(entry.titleNorm, []);
        byTitle.get(entry.titleNorm).push(entry);
        entry.authorNorms.forEach(function (a) {
          var k = a + '|' + entry.titleNorm;
          if (!byAuthorTitle.has(k)) byAuthorTitle.set(k, entry);
        });
      }
      entry.tokens.forEach(function (t) {
        if (!tokenIndex.has(t)) tokenIndex.set(t, []);
        tokenIndex.get(t).push(idx);
      });
      if (entry.sizeBytes && entry.durationSec) sizeItems.push(entry);
      if (entry.dhash) hashItems.push(entry);
    });
    suiboDoneCache = {
      items: norm, byId: byId, byAuthorTitle: byAuthorTitle, byTitle: byTitle,
      tokenIndex: tokenIndex, sizeItems: sizeItems, hashItems: hashItems
    };
    return suiboDoneCache;
  }

  function durationClose(a, b) { // ±3 秒或 1%
    if (!a || !b) return false;
    var d = Math.abs(a - b);
    return d <= 3 || d <= Math.max(a, b) * 0.01;
  }
  // 第 4 重：大小 + 时长。批量面板/卡片有大小（或预估）才传得进来，
  // 没有时 sizeBytes 为 0，这里直接不判——函数先留好，数据到了就生效。
  function sizeDurationVerdict(sizeBytes, durationSec, item) {
    if (!sizeBytes || !item.sizeBytes) return '';
    var sizeDiff = Math.abs(sizeBytes - item.sizeBytes) /
      Math.max(sizeBytes, item.sizeBytes);
    if (durationClose(durationSec, item.durationSec)) {
      if (sizeDiff <= 0.01) return 'strong';
      if (sizeDiff <= 0.05) return 'suspect';
    }
    if (!durationSec && sizeDiff <= 0.01) return 'suspect';
    return '';
  }

  var hashCache = load('phdl_dhash_cache', {}) || {};
  function infoDHash(info) {
    return normDHash(info.dhash) ||
      (info.thumb ? normDHash(hashCache[info.thumb]) : '');
  }
  function learnDoneKey(key) {
    if (key && !doneSet.has(String(key))) {
      doneSet.add(String(key));
      saveDone();
    }
  }
  // info: {key,title,author,durationSec,sizeBytes,thumb,url}
  // 返回 {level:'strong'|'suspect'|'', reason, item}
  function dupVerdict(info) {
    var key = String(info.key || '');
    if (key && doneSet.has(key)) return { level: 'strong', reason: '本地已下载记录' };
    var done = suiboDone();
    if (!done.items.length) return { level: '' };
    var titleNorm = normText(info.title);
    var tokens = titleTokens(info.title);
    var aNorms = authorNorms(info.author);
    var dur = info.durationSec || 0;
    var hash = infoDHash(info);
    // 1) viewkey / 链接 ID
    var ids = [key.toLowerCase(), idFromUrl(info.url)].filter(Boolean);
    for (var i = 0; i < ids.length; i++) {
      if (done.byId.has(ids[i])) {
        learnDoneKey(key);
        return { level: 'strong', reason: '视频 ID 相同', item: done.byId.get(ids[i]) };
      }
    }
    // 2) 作者 + 标题归一相同
    if (titleNorm.length >= 4) {
      var hit2 = null;
      aNorms.forEach(function (a) {
        if (!hit2 && done.byAuthorTitle.has(a + '|' + titleNorm)) {
          hit2 = done.byAuthorTitle.get(a + '|' + titleNorm);
        }
      });
      if (hit2) {
        learnDoneKey(key);
        return { level: 'strong', reason: '作者和标题都相同', item: hit2 };
      }
    }
    // 候选：标题相同 / 共享词 / 有大小可比 / 有封面哈希可比
    var cand = new Map();
    (done.byTitle.get(titleNorm) || []).forEach(function (e) { cand.set(e, 1); });
    tokens.forEach(function (t) {
      var list = done.tokenIndex.get(t) || [];
      // 太常见的词（名单里上千条都有）不拿来找候选，靠其它词也能找到
      if (list.length > 1000) return;
      list.forEach(function (idx) { cand.set(done.items[idx], 1); });
    });
    // 大小/封面候选不进上面的循环（名单大时逐条算标题太费），下面单独扫
    var suspect = null;
    var strong = null;
    cand.forEach(function (_, item) {
      if (strong) return;
      var titleEq = !!titleNorm && titleNorm === item.titleNorm;
      var jac = jaccard(tokens, item.tokens);
      var authorEq = false;
      aNorms.forEach(function (a) { if (item.authorNorms.has(a)) authorEq = true; });
      var durOk = durationClose(dur, item.durationSec);
      var dur5 = !!(dur && item.durationSec &&
        Math.abs(dur - item.durationSec) <= 5);
      // 3) 标题 + 时长
      if (titleNorm.length >= 4 && durOk && (titleEq || jac >= 0.85)) {
        strong = { level: 'strong', item: item,
          reason: '标题' + (titleEq ? '相同' : '很像') + '且时长接近' };
        return;
      }
      // 4) 大小 + 时长
      var sv = sizeDurationVerdict(info.sizeBytes || 0, dur, item);
      if (sv === 'strong') {
        strong = { level: 'strong', item: item, reason: '大小和时长都对上' };
        return;
      }
      // 5) 封面 dHash + 旁证
      var dist = hash && item.dhash ? hammingHex(hash, item.dhash) : 99;
      if (dist <= 8 && (dur5 || jac >= 0.5)) {
        strong = { level: 'strong', item: item,
          reason: '封面几乎一样（距离 ' + dist + '）且' +
            (dur5 ? '时长接近' : '标题相像') };
        return;
      }
      if (suspect) return;
      // 疑似：沾边但证据不够，不隐藏、下载要确认
      if (titleEq && titleNorm.length >= 6) {
        suspect = { level: 'suspect', item: item,
          reason: dur && item.durationSec && !durOk
            ? '标题相同但时长对不上' : '标题相同' };
      } else if (jac >= 0.85 && titleNorm.length >= 4) {
        suspect = { level: 'suspect', item: item, reason: '标题很像' };
      } else if (jac >= 0.65 && (durOk || authorEq)) {
        suspect = { level: 'suspect', item: item,
          reason: '标题相像且' + (durOk ? '时长接近' : '作者相同') };
      } else if (authorEq && durOk && jac >= 0.5) {
        suspect = { level: 'suspect', item: item, reason: '同作者、时长接近、标题相像' };
      } else if (dist <= 8) {
        suspect = { level: 'suspect', item: item,
          reason: '封面几乎一样（距离 ' + dist + '）但时长/标题对不上' };
      } else if (dist <= 12 && (dur5 || jac >= 0.5)) {
        suspect = { level: 'suspect', item: item,
          reason: '封面相像（距离 ' + dist + '）' };
      } else if (sv === 'suspect') {
        suspect = { level: 'suspect', item: item, reason: '大小和时长接近' };
      }
    });
    // 4) 大小 + 时长（标题完全不沾边的也算，只做便宜的数字比较）
    if (!strong && info.sizeBytes) {
      for (var si = 0; si < done.sizeItems.length && !strong; si++) {
        var sItem = done.sizeItems[si];
        if (cand.has(sItem)) continue;
        var sv2 = sizeDurationVerdict(info.sizeBytes, dur, sItem);
        if (sv2 === 'strong') {
          strong = { level: 'strong', item: sItem, reason: '大小和时长都对上' };
        } else if (sv2 === 'suspect' && !suspect) {
          suspect = { level: 'suspect', item: sItem, reason: '大小和时长接近' };
        }
      }
    }
    // 5) 封面 dHash（先比汉明距离，接近的才算标题词集）
    if (!strong && hash) {
      for (var hi = 0; hi < done.hashItems.length && !strong; hi++) {
        var hItem = done.hashItems[hi];
        if (cand.has(hItem)) continue;
        var dist2 = hammingHex(hash, hItem.dhash);
        if (dist2 > 12) continue;
        var dur52 = !!(dur && hItem.durationSec &&
          Math.abs(dur - hItem.durationSec) <= 5);
        var jac2 = jaccard(tokens, hItem.tokens);
        if (dist2 <= 8 && (dur52 || jac2 >= 0.5)) {
          strong = { level: 'strong', item: hItem,
            reason: '封面几乎一样（距离 ' + dist2 + '）且' +
              (dur52 ? '时长接近' : '标题相像') };
        } else if (!suspect && dist2 <= 8) {
          suspect = { level: 'suspect', item: hItem,
            reason: '封面几乎一样（距离 ' + dist2 + '）但时长/标题对不上' };
        } else if (!suspect && (dur52 || jac2 >= 0.5)) {
          suspect = { level: 'suspect', item: hItem,
            reason: '封面相像（距离 ' + dist2 + '）' };
        }
      }
    }
    if (strong) { learnDoneKey(key); return strong; }
    return suspect || { level: '' };
  }

  /* ---------- 封面 dHash（canvas 9x8，异步补判） ---------- */
  var hashPending = {}, hashTried = {};
  function loadThumbImage(url) {
    function viaBlob(blob) {
      return new Promise(function (resolve, reject) {
        var obj = URL.createObjectURL(blob);
        var img = new Image();
        img.onload = function () { URL.revokeObjectURL(obj); resolve(img); };
        img.onerror = function () { URL.revokeObjectURL(obj); reject(new Error('img')); };
        img.src = obj;
      });
    }
    function direct() {
      return new Promise(function (resolve, reject) {
        var img = new Image();
        img.crossOrigin = 'anonymous';
        img.onload = function () { resolve(img); };
        img.onerror = function () { reject(new Error('img')); };
        img.src = url;
      });
    }
    // 跨站封面直接画 canvas 会被跨域污染，先拿字节再画
    if (typeof GM_xmlhttpRequest === 'function') {
      return new Promise(function (resolve, reject) {
        GM_xmlhttpRequest({
          method: 'GET', url: url, responseType: 'blob', timeout: 15000,
          onload: function (r) {
            if (r.response) viaBlob(r.response).then(resolve, reject);
            else reject(new Error('gm'));
          },
          onerror: reject, ontimeout: reject
        });
      }).catch(direct);
    }
    if (typeof fetch === 'function') {
      return fetch(url).then(function (r) {
        if (!r.ok) throw new Error('http');
        return r.blob();
      }).then(viaBlob).catch(direct);
    }
    return direct();
  }
  var hashActive = 0, hashWaiters = [];
  function computeDHash(url) {
    if (!url) return Promise.resolve('');
    if (hashCache[url]) return Promise.resolve(hashCache[url]);
    if (hashPending[url]) return hashPending[url];
    // 最多同时算 4 张封面，别一页卡片一起抢网络
    hashPending[url] = new Promise(function (resolve) {
      var run = function () {
        hashActive++;
        doComputeDHash(url).then(function (h) {
          hashActive--;
          delete hashPending[url];
          resolve(h);
          var next = hashWaiters.shift();
          if (next) next();
        });
      };
      if (hashActive < 4) run(); else hashWaiters.push(run);
    });
    return hashPending[url];
  }
  function doComputeDHash(url) {
    return loadThumbImage(url).then(function (img) {
      var canvas = document.createElement('canvas');
      canvas.width = 9; canvas.height = 8;
      var ctx = canvas.getContext('2d');
      if (!ctx) return '';
      ctx.drawImage(img, 0, 0, 9, 8);
      var px = ctx.getImageData(0, 0, 9, 8).data;
      var gray = [];
      for (var i = 0; i < 72; i++) {
        gray.push(0.299 * px[i * 4] + 0.587 * px[i * 4 + 1] + 0.114 * px[i * 4 + 2]);
      }
      var hex = '';
      for (var y = 0; y < 8; y++) {
        var byte = 0;
        for (var x = 0; x < 8; x++) {
          byte = (byte << 1) | (gray[y * 9 + x] > gray[y * 9 + x + 1] ? 1 : 0);
        }
        hex += ('0' + byte.toString(16)).slice(-2);
      }
      var keys = Object.keys(hashCache);
      if (keys.length > 500) keys.slice(0, keys.length - 500)
        .forEach(function (k) { delete hashCache[k]; });
      hashCache[url] = hex;
      save('phdl_dhash_cache', hashCache);
      return hex;
    }).catch(function () { return ''; });
  }
  // 卡片还没判强、且有可比的已下载封面时，异步算封面哈希再重判一次。
  // 已下载条目只有封面链接没哈希的，只补算时长/标题沾边的那几条，
  // 不把整个名单的封面全下载一遍。
  function queueHashCheck(info) {
    if (!info.thumb || infoDHash(info)) return;
    var done = suiboDone();
    if (!done.items.length) return;
    var targets = [];
    if (done.hashItems.length) targets = done.hashItems;
    else {
      var tokens = titleTokens(info.title);
      targets = done.items.filter(function (item) {
        if (!item.thumb || normDHash(hashCache[item.thumb])) return false;
        var dur5 = info.durationSec && item.durationSec &&
          Math.abs(info.durationSec - item.durationSec) <= 5;
        return dur5 || jaccard(tokens, item.tokens) >= 0.5;
      });
      if (!targets.length) return;
    }
    var stamp = info.key + '|' + info.thumb;
    if (hashTried[stamp]) return;
    hashTried[stamp] = 1;
    var jobs = [computeDHash(info.thumb)];
    if (!done.hashItems.length) {
      targets.slice(0, 20).forEach(function (item) {
        jobs.push(computeDHash(item.thumb).then(function (h) {
          if (h && !item.dhash) { item.dhash = h; done.hashItems.push(item); }
        }));
      });
    }
    Promise.all(jobs).then(function () { safe(applyBlocking); });
  }

  /* ---------- 页面识别（实测结构） ---------- */
  // 卡片链接 /view_video.php?viewkey=xxx；作者 /channels|model|users|pornstar/xxx
  // 分页 /video?page=n；分类 /video?c=数字
  var AUTHOR_RE = /\/(channels|model|users|pornstar)\/([^/?#]+)/i;
  function viewkeyOf(href) {
    var m = String(href || '').match(/viewkey=([a-z0-9]+)/i);
    return m ? m[1] : '';
  }
  function authorOfHref(href) {
    var m = String(href || '').match(AUTHOR_RE);
    if (!m) return null;
    return { type: m[1].toLowerCase(), slug: decodeURIComponent(m[2]) };
  }
  function pageAuthor() {
    var a = authorOfHref(location.pathname);
    if (!a) return null;
    var h = $('h1');
    a.name = h ? h.textContent.trim() : a.slug;
    return a;
  }
  var currentAuthor = pageAuthor();
  var isAuthorPage = !!currentAuthor;
  var isVideoPage = /view_video\.php/.test(location.pathname);

  function cardContainer(anchor) {
    var node = anchor, best = anchor.parentElement || anchor;
    for (var i = 0; i < 7 && node.parentElement; i++) {
      node = node.parentElement;
      var keys = {};
      $$('a[href*="viewkey="]', node).forEach(function (a) {
        var k = viewkeyOf(a.getAttribute('href'));
        if (k) keys[k] = 1;
      });
      if (Object.keys(keys).length === 1) best = node;
      else break;
    }
    return best;
  }
  function cardInfo(card) {
    var link = $('a[href*="viewkey="]', card);
    if (!link) return null;
    var key = viewkeyOf(link.getAttribute('href'));
    if (!key) return null;
    var img = $('img', card);
    var title = link.getAttribute('title') ||
      (img && (img.getAttribute('alt') || '')) || link.textContent.trim();
    title = String(title || '').replace(/\s+/g, ' ').trim();
    var author = null;
    $$('a[href]', card).some(function (a) {
      var au = authorOfHref(a.getAttribute('href'));
      if (au) { au.name = a.textContent.trim() || au.slug; author = au; return true; }
      return false;
    });
    if (!author && isAuthorPage) author = currentAuthor;
    var thumb = img ? (img.getAttribute('data-src') || img.getAttribute('data-thumb_url') ||
      img.getAttribute('src') || '') : '';
    // 时长：先找专门的时长元素，没有再从卡片文字里认 mm:ss / hh:mm:ss
    var durationSec = 0;
    var durEl = $('.duration, .videoDuration, [class*="duration" i]', card);
    if (durEl) durationSec = parseDurationText(durEl.textContent);
    if (!durationSec) {
      durationSec = durationValue(card.getAttribute &&
        (card.getAttribute('data-duration') || card.getAttribute('data-duration-sec')));
    }
    if (!durationSec) {
      var cloneText = '';
      $$('span, div, var', card).forEach(function (n) {
        if (durationSec || n.closest('.phdl-bar, .phdl-badge')) return;
        if (!n.children.length) durationSec = parseDurationText(n.textContent);
      });
      if (!durationSec) {
        cloneText = card.textContent || '';
        durationSec = parseDurationText(cloneText);
      }
    }
    // 大小：卡片一般没有，有 data-size 或文字里写了 MB/GB 才认（第 4 重用）
    var sizeBytes = sizeValue(card.getAttribute &&
      (card.getAttribute('data-size-bytes') || card.getAttribute('data-size')));
    if (!sizeBytes) {
      var sizeM = String(card.textContent || '').match(/([\d.]+\s*(?:GB|MB))\b/i);
      if (sizeM) sizeBytes = sizeValue(sizeM[1]);
    }
    return {
      key: key, card: card, link: link, title: title, author: author,
      thumb: thumb, durationSec: durationSec, sizeBytes: sizeBytes,
      url: new URL(link.getAttribute('href'), location.href).href
    };
  }
  function allCards() {
    var seen = {}, out = [];
    $$('a[href*="viewkey="]').forEach(function (a) {
      var key = viewkeyOf(a.getAttribute('href'));
      if (!key || seen[key]) return;
      seen[key] = 1;
      var info = cardInfo(cardContainer(a));
      if (info) out.push(info);
    });
    return out;
  }

  /* ---------- 分类发现 ---------- */
  function discoverCategories(root) {
    var changed = false;
    $$('a[href*="c="]', root || document).forEach(function (a) {
      var href = a.getAttribute('href') || '';
      var m = href.match(/[?&]c=(\d+)/);
      if (!m) return;
      var name = a.textContent.replace(/\s+/g, ' ').trim();
      if (name && name.length < 40 && catNames[m[1]] !== name) {
        catNames[m[1]] = name; changed = true;
      }
    });
    if (changed) save('phdl_catnames', catNames);
  }

  /* ---------- 分类判定（后台查视频页分类 chip） ---------- */
  var catQueue = [], catRunning = 0, catQueued = {};
  function fetchText(url) {
    return new Promise(function (resolve, reject) {
      var done = false;
      var timer = setTimeout(function () { if (!done) { done = true; reject(new Error('timeout')); } }, 20000);
      fetch(url, { credentials: 'include' }).then(function (r) { return r.text(); })
        .then(function (t) { if (!done) { done = true; clearTimeout(timer); resolve(t); } })
        .catch(function (e) { if (!done) { done = true; clearTimeout(timer); reject(e); } });
    });
  }
  function catsFromHtml(html) {
    var cats = {}, re = /[?&]c=(\d+)/g, m;
    while ((m = re.exec(html))) cats[m[1]] = 1;
    return Object.keys(cats);
  }
  function queueCatCheck(info) {
    if (!settings.cats.length) return;
    if (catCache[info.key] || catQueued[info.key]) return;
    catQueued[info.key] = 1;
    catQueue.push(info);
    pumpCats();
  }
  function pumpCats() {
    while (catRunning < 6 && catQueue.length) {
      var info = catQueue.shift();
      catRunning++;
      (function (info) {
        fetchText(info.url).then(function (html) {
          catCache[info.key] = catsFromHtml(html);
          var keys = Object.keys(catCache);
          if (keys.length > 2000) keys.slice(0, keys.length - 2000)
            .forEach(function (k) { delete catCache[k]; });
          save('phdl_video_cats', catCache);
        }).catch(function () {}).then(function () {
          catRunning--; delete catQueued[info.key];
          applyBlocking(); pumpCats();
        });
      })(info);
    }
  }

  /* ---------- 封面条 / 徽标 ---------- */
  var BAR_CSS = 'position:absolute;left:0;right:0;bottom:0;z-index:5;display:flex;' +
    'background:linear-gradient(transparent,rgba(0,0,0,.55));padding:14px 2px 3px;' +
    'font:11px/1.2 sans-serif;color:#fff';
  function barBtn(icon, label, active, fn) {
    var b = el('button', 'flex:1;background:none;border:0;color:' +
      (active ? '#ff9000' : '#fff') + ';cursor:pointer;padding:2px 0;' +
      'text-shadow:0 1px 3px #000;font:11px/1.2 sans-serif');
    b.innerHTML = '<div style="font-size:15px">' + icon + '</div>' + label;
    b.addEventListener('click', function (e) {
      e.preventDefault(); e.stopPropagation(); fn(b);
    });
    return b;
  }
  function ensureBar(info, verdict) {
    var card = info.card;
    if (getComputedStyle(card).position === 'static') card.style.position = 'relative';
    var old = $('.phdl-bar', card);
    if (old) old.remove();
    $$('.phdl-badge', card).forEach(function (n) { n.remove(); });
    verdict = verdict || dupVerdict(info);
    var done = doneSet.has(info.key) || verdict.level === 'strong';
    var suspect = !done && verdict.level === 'suspect';
    var pending = inList(pendingAuthors, info.author);
    var badgeTop = 6;
    function addBadge(text, bg, title) {
      var badge = el('div',
        'position:absolute;top:' + badgeTop + 'px;left:6px;z-index:6;' +
        'padding:2px 8px;border-radius:99px;font:700 11px sans-serif;' +
        'color:#000;background:' + bg, text);
      badge.className = 'phdl-badge';
      if (title) badge.title = title;
      card.appendChild(badge);
      badgeTop += 26;
    }
    if (done) {
      addBadge('✓ 已下载', '#7ee787',
        verdict.reason ? '重复判定：' + verdict.reason : '');
    } else if (suspect) {
      addBadge('⚠ 疑似重复', '#ffb84d',
        '疑似重复：' + (verdict.reason || '') +
        (verdict.item && verdict.item.title
          ? '（已下载《' + verdict.item.title + '》）' : ''));
    }
    if (pending && !done) addBadge('待下', '#ff9000');
    var bar = el('div', BAR_CSS);
    bar.className = 'phdl-bar';
    if (info.author) {
      bar.appendChild(barBtn('⊘', '屏蔽', inList(blockedAuthors, info.author), function () {
        toggleAuthor('block', info.author);
      }));
      bar.appendChild(barBtn('◐', '隐藏', inList(hiddenAuthors, info.author), function () {
        toggleAuthor('hide', info.author);
      }));
      bar.appendChild(barBtn(pending ? '✓' : '+', '待下', pending, function () {
        toggleAuthor('pending', info.author);
      }));
    }
    bar.appendChild(barBtn('⬇', '下载', false, function () {
      sendToSuibo([itemOf(info)]);
    }));
    card.appendChild(bar);
  }

  function toggleAuthor(kind, author) {
    if (!author) return;
    var name = author.name || author.slug;
    if (kind === 'block') {
      if (inList(blockedAuthors, author)) {
        blockedAuthors = removeFrom(blockedAuthors, author);
        toast('已取消屏蔽 ' + name);
      } else {
        blockedAuthors.push({ slug: author.slug, name: name, type: author.type });
        pendingAuthors = removeFrom(pendingAuthors, author);
        hiddenAuthors = removeFrom(hiddenAuthors, author);
        toast('已屏蔽 ' + name, function () {
          blockedAuthors = removeFrom(blockedAuthors, author); saveLists(); applyBlocking();
        });
      }
    } else if (kind === 'hide') {
      if (inList(hiddenAuthors, author)) {
        hiddenAuthors = removeFrom(hiddenAuthors, author);
        toast('已取消隐藏 ' + name);
      } else {
        hiddenAuthors.push({ slug: author.slug, name: name, type: author.type });
        blockedAuthors = removeFrom(blockedAuthors, author);
        pendingAuthors = removeFrom(pendingAuthors, author);
        toast('已隐藏 ' + name + '（不讨厌，主页不看）', function () {
          hiddenAuthors = removeFrom(hiddenAuthors, author); saveLists(); applyBlocking();
        });
      }
    } else {
      if (inList(pendingAuthors, author)) {
        pendingAuthors = removeFrom(pendingAuthors, author);
        toast('已取消待下 ' + name);
      } else {
        pendingAuthors.push({ slug: author.slug, name: name, type: author.type });
        blockedAuthors = removeFrom(blockedAuthors, author);
        hiddenAuthors = removeFrom(hiddenAuthors, author);
        toast('已标待下 ' + name, function () {
          pendingAuthors = removeFrom(pendingAuthors, author); saveLists(); applyBlocking();
        });
      }
    }
    saveLists(); applyBlocking();
  }

  /* ---------- 屏蔽判定 ---------- */
  var blockedCount = 0;
  function applyBlocking() {
    discoverCategories();
    blockedCount = 0;
    allCards().forEach(function (info) {
      safe(function () {
        var hide = false;
        var verdict = dupVerdict(info); // 强命中会在这里学 viewkey
        info._dup = verdict;
        var done = doneSet.has(info.key) || verdict.level === 'strong';
        var pending = inList(pendingAuthors, info.author);
        if (!isAuthorPage) {
          if (pending && !done) {
            hide = !!settings.hidePending;
          } else if (inList(blockedAuthors, info.author)) hide = true;
          else if (inList(hiddenAuthors, info.author) && !settings.showHidden) hide = true;
          else if (done && settings.hideDone) hide = true;
          else if (settings.cats.length) {
            var cats = catCache[info.key];
            if (cats) hide = cats.some(function (c) { return settings.cats.indexOf(c) >= 0; });
            else queueCatCheck(info);
          }
        }
        // 疑似重复不隐藏；强命中按上面的 done 规则隐藏（作者主页只标不藏）
        info.card.style.display = hide ? 'none' : '';
        if (hide) blockedCount++;
        else {
          ensureBar(info, verdict);
          if (!done) queueHashCheck(info);
        }
      });
    });
    updateFloatBtn();
  }

  /* ---------- 转随播 ---------- */
  function qualityTargetHeight(q) { return q === '720' ? 720 : q === 'low' ? 360 : 0; }
  function itemOf(info, num) {
    return {
      id: info.key, pageId: '', title: info.title || '', page: info.url,
      author: info.author ? (info.author.name || info.author.slug) : '',
      num: num || '', thumb: info.thumb || '',
      durationSec: info.durationSec || 0, sizeBytes: info.sizeBytes || 0,
      quality: quality, targetHeight: qualityTargetHeight(quality)
    };
  }
  // 下载前最后一道：强命中跳过，疑似先确认（取消则只下其余的）
  function sendToSuibo(items) {
    if (!items.length) { toast('先勾选至少一个'); return; }
    var kept = [], suspects = [], skipped = 0;
    items.forEach(function (it) {
      var verdict = dupVerdict({
        key: it.id, title: it.title, author: it.author,
        durationSec: it.durationSec || 0, sizeBytes: it.sizeBytes || 0,
        thumb: it.thumb || '', url: it.page || ''
      });
      if (verdict.level === 'strong') skipped++;
      else if (verdict.level === 'suspect') suspects.push({ it: it, verdict: verdict });
      else kept.push(it);
    });
    if (suspects.length) {
      var lines = suspects.slice(0, 5).map(function (s) {
        return '· ' + (s.it.title || s.it.id) + '（' + s.verdict.reason + '）';
      });
      if (suspects.length > 5) lines.push('· 还有 ' + (suspects.length - 5) + ' 个…');
      var ok = false;
      try {
        ok = confirm('有 ' + suspects.length + ' 个疑似已经下载过：\n' +
          lines.join('\n') + '\n\n还是要下载吗？');
      } catch (e) { ok = false; }
      if (ok) suspects.forEach(function (s) { kept.push(s.it); });
      else if (!kept.length) {
        toast(skipped ? '已下载过，跳过 ' + skipped + ' 个' : '已取消下载');
        applyBlocking();
        return;
      }
    }
    if (!kept.length) {
      toast('已下载过，跳过 ' + skipped + ' 个');
      applyBlocking();
      return;
    }
    items = kept;
    items.forEach(function (it) { doneSet.add(String(it.id)); });
    saveDone();
    var chunks = [];
    for (var i = 0; i < items.length; i += 100) chunks.push(items.slice(i, i + 100));
    var sendChunk = function (idx) {
      if (idx >= chunks.length) return;
      if (document.hidden) {
        var onVis = function () {
          if (document.hidden) return;
          document.removeEventListener('visibilitychange', onVis);
          setTimeout(function () { sendChunk(idx); }, 800);
        };
        document.addEventListener('visibilitychange', onVis);
        return;
      }
      var json = JSON.stringify(chunks[idx]);
      var b64 = btoa(unescape(encodeURIComponent(json)))
        .replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
      location.href = 'videodl://add?data=' + b64;
      if (idx + 1 < chunks.length) setTimeout(function () { sendChunk(idx + 1); }, 1500);
    };
    sendChunk(0);
    toast('已转到随播（' + items.length + ' 个）' +
      (skipped ? '，已下载跳过 ' + skipped + ' 个' : ''));
    applyBlocking();
  }

  /* ---------- 提示 ---------- */
  var toastTimer = null;
  function toast(text, undoFn) {
    var old = $('#phdl-toast'); if (old) old.remove();
    var t = el('div',
      'position:fixed;left:50%;bottom:86px;transform:translateX(-50%);z-index:2147483647;' +
      'background:#1a1a1a;color:#fff;border:1px solid #ff9000;border-radius:99px;' +
      'padding:9px 16px;font:13px sans-serif;display:flex;gap:12px;align-items:center;' +
      'max-width:88vw;box-shadow:0 8px 30px rgba(0,0,0,.6)');
    t.id = 'phdl-toast';
    t.appendChild(el('span', 'overflow:hidden;text-overflow:ellipsis;white-space:nowrap', text));
    if (undoFn) {
      var u = el('button', 'background:#ff9000;color:#000;border:0;border-radius:99px;' +
        'padding:4px 12px;font:700 13px sans-serif;cursor:pointer;flex:0 0 auto', '撤回');
      u.onclick = function () { t.remove(); undoFn(); };
      t.appendChild(u);
    }
    document.body.appendChild(t);
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { t.remove(); }, 3500);
  }

  /* ---------- 面板（黑橙） ---------- */
  var PANEL_CSS = 'position:fixed;left:0;right:0;bottom:0;z-index:2147483646;' +
    'background:rgba(13,13,13,.96);color:#fff;border-top:2px solid #ff9000;' +
    'border-radius:22px 22px 0 0;padding:16px;max-height:82vh;display:flex;' +
    'flex-direction:column;font:14px sans-serif;box-shadow:0 -12px 44px rgba(0,0,0,.7)';
  var panel = null;
  function closePanel() { if (panel) { panel.remove(); panel = null; } }
  function openPanel(nodes) {
    closePanel();
    panel = el('div', PANEL_CSS);
    nodes.forEach(function (n) { panel.appendChild(n); });
    document.body.appendChild(panel);
    return panel;
  }
  function chip(label, active, fn) {
    var b = el('button',
      'border:1px solid ' + (active ? '#ff9000' : '#444') + ';border-radius:99px;' +
      'padding:7px 14px;cursor:pointer;font:13px sans-serif;' +
      (active ? 'background:#ff9000;color:#000;font-weight:700' : 'background:#222;color:#fff'),
      label);
    b.onclick = fn;
    return b;
  }
  function sectionTitle(t) {
    return el('div', 'font-weight:700;margin:14px 0 8px;color:#ff9000', t);
  }
  function qualityRow(onChange) {
    var row = el('div', 'display:flex;gap:8px;align-items:center;flex-wrap:wrap');
    row.appendChild(el('span', 'color:#aaa', '清晰度'));
    [['high', '最高'], ['720', '720p'], ['low', '低清']].forEach(function (q) {
      row.appendChild(chip(q[1], quality === q[0], function () {
        quality = q[0]; save('phdl_quality', quality);
        if (onChange) onChange(); else openSettings();
      }));
    });
    return row;
  }

  function authorListSection(title, list, kind, extraBtns) {
    var box = el('div', '');
    box.appendChild(sectionTitle(title + '（' + list.length + ' 个）'));
    if (extraBtns) {
      var row = el('div', 'display:flex;gap:8px;margin-bottom:8px;flex-wrap:wrap');
      extraBtns.forEach(function (b) { row.appendChild(b); });
      box.appendChild(row);
    }
    if (!list.length) box.appendChild(el('div', 'color:#888', '还没有'));
    list.forEach(function (a) {
      var row = el('div', 'display:flex;align-items:center;gap:10px;padding:7px 0;' +
        'border-bottom:1px solid #262626');
      var link = el('a', 'color:#fff;flex:1;text-decoration:none', a.name || a.slug);
      link.href = '/' + (a.type || 'channels') + '/' + a.slug;
      row.appendChild(link);
      row.appendChild(chip('取消', false, function () {
        toggleAuthor(kind, a); openSettings();
      }));
      box.appendChild(row);
    });
    return box;
  }

  function openSettings() {
    discoverCategories();
    var head = el('div', 'display:flex;align-items:center;gap:10px');
    head.appendChild(el('div', 'font-size:17px;font-weight:800;flex:1',
      '屏蔽设置（已屏蔽 ' + blockedCount + '）'));
    head.appendChild(chip('关闭', false, closePanel));
    var body = el('div', 'overflow-y:auto;-webkit-overflow-scrolling:touch');
    body.appendChild(sectionTitle('屏蔽分类'));
    var catRow = el('div', 'display:flex;gap:8px;flex-wrap:wrap');
    var ids = Object.keys(catNames);
    if (!ids.length) {
      catRow.appendChild(el('span', 'color:#888', '先打开一个视频页或分类页，这里会出现分类'));
    }
    ids.sort(function (a, b) { return catNames[a].localeCompare(catNames[b]); })
      .forEach(function (id) {
        catRow.appendChild(chip(catNames[id], settings.cats.indexOf(id) >= 0, function () {
          var i = settings.cats.indexOf(id);
          if (i >= 0) settings.cats.splice(i, 1); else settings.cats.push(id);
          saveSettings(); applyBlocking(); openSettings();
        }));
      });
    body.appendChild(catRow);

    body.appendChild(sectionTitle('开关'));
    var sw = el('div', 'display:flex;gap:8px;flex-wrap:wrap');
    sw.appendChild(chip('隐藏已下载', settings.hideDone, function () {
      settings.hideDone = !settings.hideDone; saveSettings(); applyBlocking(); openSettings();
    }));
    body.appendChild(sw);
    body.appendChild(qualityRow());

    body.appendChild(authorListSection('待下作者', pendingAuthors, 'pending', [
      chip('一键显示待下', !settings.hidePending, function () {
        settings.hidePending = false; saveSettings(); applyBlocking(); openSettings();
      }),
      chip('一键屏蔽待下', settings.hidePending, function () {
        settings.hidePending = true; saveSettings(); applyBlocking(); openSettings();
      })
    ]));
    body.appendChild(authorListSection('隐藏作者', hiddenAuthors, 'hide', [
      chip('一键显示隐藏作者', settings.showHidden, function () {
        settings.showHidden = true; saveSettings(); applyBlocking(); openSettings();
      }),
      chip('一键隐藏作者', !settings.showHidden, function () {
        settings.showHidden = false; saveSettings(); applyBlocking(); openSettings();
      })
    ]));
    body.appendChild(authorListSection('屏蔽作者', blockedAuthors, 'block'));

    body.appendChild(sectionTitle('设置备份'));
    var bk = el('div', 'display:flex;gap:8px;flex-wrap:wrap');
    bk.appendChild(chip('导出', false, function () {
      var data = JSON.stringify({
        settings: settings, blocked: blockedAuthors, pending: pendingAuthors,
        hidden: hiddenAuthors, done: Array.from(doneSet), catNames: catNames
      });
      if (navigator.clipboard) navigator.clipboard.writeText(data);
      prompt('复制这份设置：', data);
    }));
    bk.appendChild(chip('导入', false, function () {
      var raw = prompt('粘贴导出的设置：', '');
      if (!raw) return;
      try {
        var d = JSON.parse(raw);
        if (d.settings) settings = d.settings;
        blockedAuthors = cleanList(d.blocked);
        pendingAuthors = cleanList(d.pending);
        hiddenAuthors = cleanList(d.hidden);
        if (Array.isArray(d.done)) d.done.forEach(function (x) { doneSet.add(String(x)); });
        if (d.catNames) catNames = d.catNames;
        saveSettings(); saveLists(); saveDone(); save('phdl_catnames', catNames);
        applyBlocking(); openSettings(); toast('导入完成');
      } catch (e) { toast('这份设置读不了'); }
    }));
    body.appendChild(bk);
    openPanel([head, body]);
  }

  /* ---------- 作者批量 ---------- */
  function parseCardsFromHtml(html, baseUrl) {
    var doc = new DOMParser().parseFromString(html, 'text/html');
    var seen = {}, out = [];
    $$('a[href*="viewkey="]', doc).forEach(function (a) {
      var key = viewkeyOf(a.getAttribute('href'));
      if (!key || seen[key]) return;
      seen[key] = 1;
      // 复用卡片解析，时长/大小/封面一起带出来给重复判定
      var info = cardInfo(cardContainer(a));
      if (!info) return;
      info.url = new URL(a.getAttribute('href'), baseUrl).href;
      if (!info.author) info.author = currentAuthor;
      out.push(info);
    });
    return out;
  }

  var scanning = false;
  function scanAuthor() {
    if (scanning || !currentAuthor) return;
    scanning = true;
    var status = el('div', 'color:#ffb84d', '正在扫描…');
    var cancelBtn = chip('取消', false, function () { scanning = false; closePanel(); });
    openPanel([el('div', 'font-size:17px;font-weight:800', '下载作者全部视频'), status, cancelBtn]);
    var all = [], seen = {};
    var base = location.origin + location.pathname.replace(/\/$/, '');
    var page = 1;
    function next() {
      if (!scanning) return;
      if (page > 60) return finish();
      var url = base + (page === 1 ? '' : '?page=' + page);
      status.textContent = '正在扫描第 ' + page + ' 页，已找到 ' + all.length + ' 个…';
      fetchText(url).then(function (html) {
        var fresh = parseCardsFromHtml(html, url).filter(function (v) {
          if (seen[v.key]) return false;
          seen[v.key] = 1; return true;
        });
        if (!fresh.length) return finish();
        all = all.concat(fresh);
        page++;
        setTimeout(next, 350);
      }).catch(function () { finish(); });
    }
    function finish() {
      scanning = false;
      if (!all.length) { status.textContent = '没扫到视频'; return; }
      showBatch(all);
    }
    next();
  }

  function showBatch(all) {
    // 先逐个判重复：强命中不默认勾选（下载时也会跳过），
    // 疑似默认勾选但带橙标，点下载时会再确认一次
    all.forEach(function (v) { v._dup = dupVerdict(v); });
    var selected = new Set();
    all.forEach(function (v) {
      if (!doneSet.has(v.key) && v._dup.level !== 'strong') selected.add(v.key);
    });
    var head = el('div', 'font-size:16px;font-weight:800',
      '共 ' + all.length + ' 个视频，勾选要下的');
    var recentInput = el('input',
      'width:56px;background:#222;color:#fff;border:1px solid #444;border-radius:10px;' +
      'padding:7px;text-align:center');
    recentInput.type = 'number'; recentInput.value = '10';
    var list = el('div',
      'flex:1 1 0;min-height:35vh;overflow-y:auto;display:grid;' +
      'grid-template-columns:1fr 1fr;gap:10px;margin-top:10px');
    var countLine = el('div', 'margin-top:8px;color:#ffb84d');
    function refresh() {
      countLine.textContent = '已选 ' + selected.size + ' / ' + all.length + ' 个';
      $$('.phdl-batch-card', list).forEach(function (card) {
        var on = selected.has(card.dataset.key);
        card.style.borderColor = on ? '#ff9000' : '#333';
        $('.phdl-check', card).textContent = on ? '✓' : '';
        $('.phdl-check', card).style.background = on ? '#ff9000' : 'rgba(0,0,0,.55)';
      });
    }
    all.forEach(function (v, i) {
      var card = el('div',
        'border:2px solid #333;border-radius:14px;overflow:hidden;background:#1a1a1a;cursor:pointer');
      card.className = 'phdl-batch-card';
      card.dataset.key = v.key;
      var cover = el('div', 'position:relative;aspect-ratio:16/9;background:#000');
      if (v.thumb) {
        var img = el('img', 'width:100%;height:100%;object-fit:cover;display:block');
        img.src = v.thumb; img.loading = 'lazy';
        cover.appendChild(img);
      }
      cover.appendChild(el('span',
        'position:absolute;top:6px;left:6px;background:rgba(0,0,0,.65);border-radius:99px;' +
        'padding:1px 8px;font-size:11px', String(i + 1)));
      var check = el('span',
        'position:absolute;top:6px;right:6px;width:24px;height:24px;border-radius:8px;' +
        'background:rgba(0,0,0,.55);color:#000;font-weight:800;text-align:center;line-height:24px');
      check.className = 'phdl-check';
      cover.appendChild(check);
      if (doneSet.has(v.key) || v._dup.level === 'strong') {
        cover.appendChild(el('span',
          'position:absolute;bottom:6px;left:6px;background:#7ee787;color:#000;' +
          'border-radius:99px;padding:1px 8px;font-size:11px;font-weight:700', '✓ 已下载'));
      } else if (v._dup.level === 'suspect') {
        var sb = el('span',
          'position:absolute;bottom:6px;left:6px;background:#ffb84d;color:#000;' +
          'border-radius:99px;padding:1px 8px;font-size:11px;font-weight:700', '⚠ 疑似重复');
        sb.title = '疑似重复：' + (v._dup.reason || '');
        cover.appendChild(sb);
      }
      if (v.durationSec) {
        cover.appendChild(el('span',
          'position:absolute;bottom:6px;right:6px;background:rgba(0,0,0,.65);' +
          'border-radius:99px;padding:1px 8px;font-size:11px',
          fmtDuration(v.durationSec)));
      }
      card.appendChild(cover);
      card.appendChild(el('div',
        'padding:8px;font-size:12px;line-height:1.35;max-height:34px;overflow:hidden', v.title));
      card.onclick = function () {
        if (selected.has(v.key)) selected.delete(v.key); else selected.add(v.key);
        refresh();
      };
      list.appendChild(card);
    });
    var controls = el('div', 'display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin-top:8px');
    controls.appendChild(el('span', 'color:#aaa', '只选最近'));
    controls.appendChild(recentInput);
    controls.appendChild(el('span', 'color:#aaa', '个'));
    controls.appendChild(chip('选上', false, function () {
      var n = parseInt(recentInput.value, 10) || 0;
      selected.clear();
      all.slice(0, n).forEach(function (v) {
        if (!doneSet.has(v.key) && v._dup.level !== 'strong') selected.add(v.key);
      });
      refresh();
    }));
    controls.appendChild(chip('全选', false, function () {
      all.forEach(function (v) { selected.add(v.key); }); refresh();
    }));
    controls.appendChild(chip('反选', false, function () {
      all.forEach(function (v) {
        if (selected.has(v.key)) selected.delete(v.key); else selected.add(v.key);
      });
      refresh();
    }));
    var dlBtn = el('button',
      'background:#ff9000;color:#000;border:0;border-radius:99px;padding:13px;' +
      'font:800 15px sans-serif;cursor:pointer;width:100%;margin-top:8px', '转到随播下载');
    dlBtn.onclick = function () {
      var width = String(all.length).length;
      var items = [];
      all.forEach(function (v, i) {
        if (selected.has(v.key)) {
          items.push(itemOf(v, String(i + 1).padStart(width, '0')));
        }
      });
      sendToSuibo(items);
    };
    var closeBtn = chip('收起', false, closePanel);
    openPanel([head, qualityRow(function () { showBatch(all); }), controls, list,
      countLine, dlBtn, closeBtn]);
    refresh();
  }

  /* ---------- 悬浮按钮 ---------- */
  var floatBtn = null, authorBtn = null;
  function mkFloat(text, bottom, fn) {
    var b = el('button',
      'position:fixed;right:14px;bottom:' + bottom + 'px;z-index:2147483645;' +
      'background:#ff9000;color:#000;border:0;border-radius:99px;padding:11px 18px;' +
      'font:800 14px sans-serif;cursor:pointer;box-shadow:0 8px 26px rgba(0,0,0,.55)', text);
    b.onclick = fn;
    document.body.appendChild(b);
    return b;
  }
  function updateFloatBtn() {
    if (!document.body) return;
    if (!floatBtn || !floatBtn.isConnected) {
      floatBtn = mkFloat('', 76, openSettings);
    }
    floatBtn.textContent = '屏蔽设置（已屏蔽 ' + blockedCount + '）';
    if (isAuthorPage && (!authorBtn || !authorBtn.isConnected)) {
      authorBtn = mkFloat('⬇ 下载作者全部视频', 132, scanAuthor);
    }
    if (isVideoPage && (!authorBtn || !authorBtn.isConnected)) {
      authorBtn = mkFloat('⬇ 下载这个视频', 132, function () {
        var key = viewkeyOf(location.href);
        var author = null;
        $$('a[href]').some(function (a) {
          var au = authorOfHref(a.getAttribute('href'));
          if (au) { au.name = a.textContent.trim() || au.slug; author = au; return true; }
          return false;
        });
        sendToSuibo([{
          id: key, pageId: '',
          title: document.title.replace(/\s*-\s*Pornhub.*$/i, '').trim(),
          page: location.href, author: author ? author.name : '', num: '',
          thumb: (document.querySelector('meta[property="og:image"]') || {}).content || '',
          durationSec: parseDurationText(
            ($('.duration, .videoDuration, [class*="duration" i]') || {}).textContent || ''),
          sizeBytes: 0,
          quality: quality, targetHeight: qualityTargetHeight(quality)
        }]);
      });
    }
  }

  /* ---------- 启动 ---------- */
  var applyTimer = null;
  function scheduleApply() {
    if (applyTimer) return;
    applyTimer = setTimeout(function () { applyTimer = null; safe(applyBlocking); }, 250);
  }
  function start() {
    safe(applyBlocking);
    var mo = new MutationObserver(function (muts) {
      var ours = muts.every(function (m) {
        return m.target && m.target.closest &&
          (m.target.closest('.phdl-bar') || m.target.closest('.phdl-badge'));
      });
      if (!ours) scheduleApply();
    });
    mo.observe(document.body, { childList: true, subtree: true });
    setInterval(function () { safe(updateFloatBtn); }, 2500);
  }
  if (document.body) start();
  else document.addEventListener('DOMContentLoaded', start);
})();
