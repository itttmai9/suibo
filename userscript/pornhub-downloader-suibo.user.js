// ==UserScript==
// @name         Pornhub 增强
// @namespace    local.pornhub.downloader
// @version      0.1.0
// @description  批量/单个下载转随播；分类/作者屏蔽、隐藏作者、待下标记、已下载标记；设置导入导出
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
    return {
      key: key, card: card, link: link, title: title, author: author,
      thumb: thumb, url: new URL(link.getAttribute('href'), location.href).href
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
  function ensureBar(info) {
    var card = info.card;
    if (getComputedStyle(card).position === 'static') card.style.position = 'relative';
    var old = $('.phdl-bar', card);
    if (old) old.remove();
    $$('.phdl-badge', card).forEach(function (n) { n.remove(); });
    var done = doneSet.has(info.key);
    var pending = inList(pendingAuthors, info.author);
    if (done || pending) {
      var badge = el('div',
        'position:absolute;top:6px;left:6px;z-index:6;padding:2px 8px;border-radius:99px;' +
        'font:700 11px sans-serif;color:#000;background:' + (done ? '#7ee787' : '#ff9000'),
        done ? '✓ 已下载' : '待下');
      badge.className = 'phdl-badge';
      card.appendChild(badge);
    }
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
        var done = doneSet.has(info.key);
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
        info.card.style.display = hide ? 'none' : '';
        if (hide) blockedCount++;
        else ensureBar(info);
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
      quality: quality, targetHeight: qualityTargetHeight(quality)
    };
  }
  function sendToSuibo(items) {
    if (!items.length) { toast('先勾选至少一个'); return; }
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
    toast('已转到随播（' + items.length + ' 个）');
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
      var img = $('img', a.parentElement || doc);
      out.push({
        key: key,
        title: (a.getAttribute('title') || (img && img.getAttribute('alt')) ||
          a.textContent || '').replace(/\s+/g, ' ').trim(),
        url: new URL(a.getAttribute('href'), baseUrl).href,
        thumb: img ? (img.getAttribute('data-src') || img.getAttribute('src') || '') : '',
        author: currentAuthor
      });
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
    var selected = new Set();
    all.forEach(function (v) { if (!doneSet.has(v.key)) selected.add(v.key); });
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
      if (doneSet.has(v.key)) {
        cover.appendChild(el('span',
          'position:absolute;bottom:6px;left:6px;background:#7ee787;color:#000;' +
          'border-radius:99px;padding:1px 8px;font-size:11px;font-weight:700', '已下过'));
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
        if (!doneSet.has(v.key)) selected.add(v.key);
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
