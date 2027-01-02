// ==UserScript==
// @name         Pornhub 增强
// @namespace    local.pornhub.downloader
// @version      0.2.10
// @description  作者批量只下他上传的（不含标记/出演）；批量/单个下载转随播；分类全量自动识别/作者屏蔽、单视频屏蔽、隐藏作者、待下标记；跨站多重重复检测（强命中隐藏、疑似橙标）；广告屏蔽、短片/VR/付费开关、关键词过滤；设置导入导出
// @author       itttmai
// @match        *://*.pornhub.com/*
// @match        *://pornhub.com/*
// @run-at       document-idle
// @grant        GM_xmlhttpRequest
// @grant        unsafeWindow
// @updateURL    https://raw.githubusercontent.com/itttmai9/suibo/main/userscript/pornhub-downloader-suibo.user.js
// @downloadURL  https://raw.githubusercontent.com/itttmai9/suibo/main/userscript/pornhub-downloader-suibo.user.js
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
  if (settings.hideShorts == null) settings.hideShorts = true;
  if (settings.hideVR == null) settings.hideVR = false;
  if (settings.hidePaid == null) settings.hidePaid = false;
  if (!Array.isArray(settings.keywords)) settings.keywords = [];
  settings.keywords = settings.keywords.map(function (x) {
    return String(x || '').trim();
  }).filter(Boolean);
  var blockedAuthors = cleanList(load('phdl_blocked_authors', []));
  var pendingAuthors = cleanList(load('phdl_pending_authors', []));
  var hiddenAuthors = cleanList(load('phdl_hidden_authors', []));
  /* 单视频屏蔽：一集一个女配时只藏这一集，不动作者其他视频 */
  var blockedVideos = (function () {
    var v = load('phdl_blocked_videos', []);
    if (!Array.isArray(v)) return [];
    var seen = {}, out = [];
    v.forEach(function (x) {
      var key = x && typeof x === 'object' ? String(x.key || x.id || '') : String(x || '');
      if (!key || seen[key]) return;
      seen[key] = 1;
      out.push({ key: key,
        title: x && x.title ? String(x.title) : '',
        author: x && x.author ? String(x.author) : '',
        url: x && x.url ? String(x.url) : '' });
    });
    return out;
  })();
  function isVideoBlocked(key) {
    key = String(key || '');
    return blockedVideos.some(function (x) { return x.key === key; });
  }
  function saveBlockedVideos() { save('phdl_blocked_videos', blockedVideos); }
  var doneSet = new Set((load('phdl_done_all', []) || []).map(String));
  // 本次页面已转到随播的（只记内存不存盘）：随播真收下后下次打开
  // 靠已下载名单同步认；没收下（被误跳过）刷新后还能重下，
  // 不会像以前那样一转就永久记成已下载。
  var sessionDone = new Set();
  var catNames = load('phdl_catnames', {}) || {};
  var catCache = load('phdl_video_cats', {}) || {};
  /* 内置常见分类兜底（编号为官网 /video?c= 编号）；全量靠运行时拉官网补齐 */
  var BUILTIN_CATS = {
    '1':'亚洲人 Asian','2':'群交 Orgy','3':'素人 Amateur','4':'大屁股 Big Ass',
    '5':'宝贝 Babe','6':'胖女人 BBW','7':'大鸡鸡 Big Dick','8':'大奶 Big Tits',
    '9':'金发 Blonde','10':'BDSM/捆绑','11':'褐发 Brunette','12':'专业 Professional',
    '13':'口交 Blowjob','14':'颜射群 Bukkake','15':'中出 Creampie','16':'射精 Cumshot',
    '17':'黑人 Ebony','18':'恋物 Fetish','19':'拳交 Fisting','20':'手交 Handjob',
    '21':'硬核 Hardcore','22':'自慰 Masturbation','23':'玩具 Toys','24':'户外 Outdoor',
    '25':'跨种族 Interracial','26':'拉丁 Latina','27':'女同 Lesbian','28':'熟女 Mature',
    '29':'MILF 熟女','30':'色情明星 Pornstar','31':'真人秀 Reality','32':'搞笑 Funny',
    '33':'脱衣舞 Striptease','34':'跳舞 Dancing','35':'肛交 Anal','36':'动漫 Hentai',
    '37':'青少年18+ Teen','38':'高清 HD','41':'第一人称 POV','42':'红发 Red Head',
    '43':'复古 Vintage','53':'派对 Party','55':'欧洲 Euro','57':'合集 Compilation',
    '59':'小奶 Small Tits','61':'摄像头 Webcam','65':'三人行 Threesome',
    '67':'粗暴 Rough Sex','69':'潮吹 Squirt','72':'双插 Double Penetration',
    '73':'女性向 Female Friendly','74':'骆驼趾 Camel Toe','78':'按摩 Massage',
    '79':'大学 College','86':'动画 Animated','88':'校园 School','95':'德国人 German',
    '98':'阿拉伯 Arabic','99':'俄罗斯 Russian','102':'巴西 Brazilian',
    '111':'日本人 Japanese','241':'Cosplay 角色扮演'
  };
  /* 官网接口返回英文名时的中文对照（没对照的保留英文原名） */
  var CAT_ZH = {
    'asian':'亚洲人','anal':'肛交','amateur':'素人','big ass':'大屁股','big tits':'大奶',
    'big dick':'大鸡鸡','blonde':'金发','brunette':'褐发','bdsm':'BDSM','bondage':'捆绑',
    'blowjob':'口交','creampie':'中出','cumshot':'射精','ebony':'黑人','fetish':'恋物',
    'fisting':'拳交','handjob':'手交','hardcore':'硬核','masturbation':'自慰','toys':'玩具',
    'outdoor':'户外','interracial':'跨种族','latina':'拉丁','lesbian':'女同','mature':'熟女',
    'milf':'MILF 熟女','pornstar':'色情明星','reality':'真人秀','funny':'搞笑','dancing':'跳舞',
    'hentai':'动漫','teen':'青少年18+','hd':'高清','pov':'第一人称','red head':'红发',
    'vintage':'复古','party':'派对','euro':'欧洲','compilation':'合集','small tits':'小奶',
    'webcam':'摄像头','threesome':'三人行','rough sex':'粗暴','squirt':'潮吹','massage':'按摩',
    'college':'大学','animated':'动画','german':'德国人','arabic':'阿拉伯','russian':'俄罗斯',
    'brazilian':'巴西','japanese':'日本人','cosplay':'Cosplay','homemade':'自制',
    'couples':'情侣','solo female':'单人女','solo male':'单人男','gangbang':'群交',
    'orgy':'群交','bbw':'胖女人','babe':'宝贝','professional':'专业','bukkake':'颜射群',
    'striptease':'脱衣舞','double penetration':'双插','female friendly':'女性向',
    'camel toe':'骆驼趾','school':'校园','korean':'韩国人','indian':'印度','thai':'泰国',
    'chinese':'中国','filipina':'菲律宾','vietnamese':'越南','indonesian':'印尼',
    'french':'法国','italian':'意大利','spanish':'西班牙','british':'英国','czech':'捷克',
    'polish':'波兰','turkish':'土耳其','mexican':'墨西哥','colombian':'哥伦比亚',
    'argentinian':'阿根廷','romantic':'浪漫','role play':'角色扮演','gaming':'电玩',
    'virtual reality':'VR','60fps':'60帧','4k':'4K','closed captions':'字幕',
    'described video':'解说','transgender':'变性','gay':'男同','bisexual':'双性',
    'bareback':'无套','fingering':'指交','female orgasm':'女性高潮','kissing':'接吻',
    'lingerie':'内衣','stockings':'丝袜','pantyhose':'连裤袜','heels':'高跟鞋',
    'tattoo':'纹身','piercing':'穿孔','hairy':'多毛','shaved':'剃毛','natural':'天然',
    'pregnant':'怀孕','lactating':'哺乳','old/young':'老少','cougar':'熟女','gilf':'老年熟女',
    'step fantasy':'继亲幻想','family':'家庭','casting':'选角','public':'公共场所',
    'shower':'淋浴','bath':'浴缸','kitchen':'厨房','office':'办公室','car':'车里',
    'beach':'海滩','pool':'泳池','gym':'健身房','hotel':'酒店','bedroom':'卧室',
    'voyeur':'偷窥','hidden cam':'隐藏摄像头','spy':'偷拍','upskirt':'裙底',
    'foot fetish':'恋足','feet':'脚','smoking':'抽烟','pissing':'尿','shemale':'人妖',
    'muscular':'肌肉','skinny':'瘦','petite':'娇小','curvy':'丰满','tall':'高个',
    'short hair':'短发','long hair':'长发','glasses':'眼镜','nerdy':'书呆子',
    'uniform':'制服','nurse':'护士','teacher':'老师','maid':'女仆','secretary':'秘书',
    'babysitter':'保姆','cheerleader':'啦啦队','goth':'哥特','emo':'非主流',
    'cartoon':'卡通','3d':'3D','ai':'AI','asmr':'ASMR','joi':'JOI','femdom':'女王',
    'humiliation':'羞辱','spanking':'打屁股','whipping':'鞭打','latex':'乳胶',
    'leather':'皮革','pvc':'PVC','nylon':'尼龙','satin':'缎面','velvet':'天鹅绒'
  };
  function catDisplayName(id, name) {
    var n = String(name || '').trim();
    if (!n) return BUILTIN_CATS[id] || ('分类 ' + id);
    if (/[\u4e00-\u9fff]/.test(n)) return n;
    var zh = CAT_ZH[n.toLowerCase()];
    return zh ? (zh + ' ' + n) : n;
  }
  Object.keys(BUILTIN_CATS).forEach(function (id) {
    if (!catNames[id]) catNames[id] = BUILTIN_CATS[id];
  });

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
   * 下载时要确认；强命中绿标 + 隐藏（作者主页也一样藏，用户要求），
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
      (Array.isArray(it.ids)?it.ids:[]).concat([it.id, it.viewkey, it.key, it.videoId, it.pageId]).forEach(function (x) {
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
    if (raw && raw.v === 2 && Array.isArray(raw.keys)) raw.keys.forEach(function(k){ var id=String(k).toLowerCase(); if(id && !byId.has(id)) byId.set(id,{ids:new Set([id])}); });
    suiboDoneCache = {
      items: norm, byId: byId, byAuthorTitle: byAuthorTitle, byTitle: byTitle,
      tokenIndex: tokenIndex, sizeItems: sizeItems, hashItems: hashItems
    };
    pruneFalseDone(suiboDoneCache);
    return suiboDoneCache;
  }
  // 一次性清理误记的已下载：旧版随播把 Pornhub 链接问号后的
  // viewkey 砍掉查重，批量 64 个只收 1 个、跳过 63 个，但脚本
  // 转出时已把 64 个全记进 phdl_done_all，之后再下也被脚本跳过。
  // 随播名单在手时，只留名单里真有的编号，其余误记清掉；
  // 名单为空（可能还没同步好）先不清，下次打开再清。
  var pruneTried = false;
  function pruneFalseDone(done) {
    if (pruneTried || !done.byId.size) return;
    pruneTried = true;
    if (load('phdl_done_pruned_v0210', 0)) return;
    var before = doneSet.size;
    doneSet = new Set(Array.from(doneSet).filter(function (k) {
      return done.byId.has(String(k).toLowerCase());
    }));
    if (doneSet.size !== before) saveDone();
    save('phdl_done_pruned_v0210', 1);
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
    if (key && sessionDone.has(key)) return { level: 'strong', reason: '刚转到随播' };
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
    var key = link ? viewkeyOf(link.getAttribute('href')) : '';
    if (!key) {
      // 选择器兜底：有些卡片链接不带 viewkey，编号在 data 属性里
      var vkEl = card.hasAttribute && card.hasAttribute('data-video-vkey')
        ? card : $('[data-video-vkey], [data-vkey]', card);
      key = vkEl ? (vkEl.getAttribute('data-video-vkey') ||
        vkEl.getAttribute('data-vkey') || '') : '';
      if (!link) link = $('a[href*="view_video"]', card);
    }
    if (!key) return null;
    var img = $('img', card);
    var title = (link && link.getAttribute('title')) ||
      (img && (img.getAttribute('alt') || '')) ||
      (link ? link.textContent.trim() : '');
    title = String(title || '').replace(/\s+/g, ' ').trim();
    var author = null;
    $$('a[href]', card).some(function (a) {
      var au = authorOfHref(a.getAttribute('href'));
      if (au) { au.name = a.textContent.trim() || au.slug; author = au; return true; }
      return false;
    });
    var authorRaw = author;
    if (!author && isAuthorPage) author = currentAuthor;
    var thumb = img ? (lazyUrlOf(img) || img.getAttribute('src') || '') : '';
    if (/^data:/.test(thumb)) thumb = '';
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
      authorRaw: authorRaw,
      thumb: thumb, durationSec: durationSec, sizeBytes: sizeBytes,
      url: link && link.getAttribute('href')
        ? new URL(link.getAttribute('href'), location.href).href
        : location.origin + '/view_video.php?viewkey=' + key
    };
  }
  function allCards() {
    // 同一视频会在推荐区、短片区、列表里重复出现：按卡片元素去重，
    // 不能按 viewkey 去重，否则后面那张没封面条、也不判屏蔽（截图问题）
    var seen = [], out = [];
    $$('a[href*="viewkey="]').forEach(function (a) {
      if (!viewkeyOf(a.getAttribute('href'))) return;
      var card = cardContainer(a);
      if (seen.indexOf(card) !== -1) return;
      seen.push(card);
      var info = cardInfo(card);
      if (info) out.push(info);
    });
    // 链接不带 viewkey 的卡片：按 data-video-vkey 补扫
    $$('[data-video-vkey]').forEach(function (n) {
      var card = n.querySelector && n.querySelector('img') ? n : cardContainer(n);
      if (seen.indexOf(card) !== -1) return;
      var info = cardInfo(card);
      if (!info) return;
      seen.push(card);
      out.push(info);
    });
    return out;
  }

  /* ---------- 封面懒加载兜底（黑块封面） ---------- */
  // 网站封面是懒加载：真图在 data-src 等属性里，src 是占位/空。
  // 滚动没触发或被我们的重判打断时封面一直黑。主动把真图填回 src。
  function lazyUrlOf(img) {
    // 注意 data-mediabook 是预览视频(mp4)不是封面图，绝不能填进 img.src，
    // 填了封面就碎、预览也出不来
    var attrs = ['data-src', 'data-thumb_url', 'data-thumb-url', 'data-image',
      'data-original', 'data-lazy-src'];
    for (var i = 0; i < attrs.length; i++) {
      var v = img.getAttribute(attrs[i]);
      if (v && /^https?:\/\//.test(v) && !/\.(mp4|webm|m3u8)(\?|$)/i.test(v)) return v;
    }
    var ss = img.getAttribute('data-srcset') || img.getAttribute('srcset') || '';
    var m = ss.match(/https?:\/\/[^\s,]+/);
    return m ? m[0] : '';
  }
  function forceThumbs(card) {
    $$('img', card).forEach(function (img) {
      var real = lazyUrlOf(img);
      var cur = img.getAttribute('src') || '';
      var placeholder = !cur || /^data:/.test(cur) ||
        /placeholder|blank|loading|1x1|spacer/i.test(cur) ||
        (img.complete && img.naturalWidth === 0);
      // 同一张图只填一次：反复重设 src 会让封面反复重载闪烁，
      // 也会跟网站自己的预览图切换打架（画面闪）
      if (real && placeholder && cur !== real &&
          (img.dataset.phdlThumb !== real ||
           Date.now() - (+img.dataset.phdlThumbAt || 0) > 5000)) {
        img.dataset.phdlThumb = real;
        img.dataset.phdlThumbAt = String(Date.now());
        img.removeAttribute('loading');
        img.src = real;
      }
      if ((real || cur) && img.style.opacity !== '1') {
        // 懒加载淡入没触发时 opacity 会一直是 0，看着就是黑块
        if (getComputedStyle(img).opacity === '0') img.style.opacity = '1';
        if (img.style.visibility !== 'visible' &&
            getComputedStyle(img).visibility === 'hidden') {
          img.style.visibility = 'visible';
        }
      }
    });
    $$('video', card).forEach(function (v) {
      var poster = v.getAttribute('data-poster') || v.getAttribute('data-src') || '';
      if (poster && !v.getAttribute('poster')) v.setAttribute('poster', poster);
    });
  }

  /* ---------- 分类发现（自动识别） ----------
     1) 页面上任何 /video?c=编号 链接、data-category-id 元素出现新分类，自动收录；
     2) 运行时向官网拉全量：/webmasters/categories（官方分类表）+ /categories 分类页，
        合并进设置，缓存 7 天；页面语言名（中文）优先，不被英文名覆盖。 */
  var CAT_GENERIC = { '视频':1,'分类':1,'全部':1,'热门':1,'最新':1,'更多':1,
    'videos':1,'categories':1,'all':1,'more':1,'home':1,'首页':1 };
  function cleanCatName(raw) {
    var name = String(raw || '').replace(/\s+/g, ' ').trim()
      .replace(/[\d,.]+\s*(个)?\s*(视频|videos?)$/i, '').trim()
      .replace(/\s*[（(][\d,.]+[)）]$/, '').trim();
    if (!name || name.length > 40) return '';
    if (CAT_GENERIC[name.toLowerCase()]) return '';
    if (/^[\d\s,.%]+$/.test(name)) return '';
    return name;
  }
  function addCatName(id, rawName, overwrite) {
    id = String(id || '');
    if (!/^\d+$/.test(id)) return false;
    var name = cleanCatName(rawName);
    if (!name) return false;
    var cur = catNames[id];
    var disp = catDisplayName(id, name);
    /* 中文名不被英文名覆盖；英文名可被页面中文名升级 */
    if (cur && !overwrite) {
      var curZh = /[\u4e00-\u9fff]/.test(cur), newZh = /[\u4e00-\u9fff]/.test(disp);
      if (curZh && !newZh) return false;
      if (cur === disp) return false;
    }
    if (cur === disp) return false;
    catNames[id] = disp;
    return true;
  }
  function discoverCategories(root) {
    var changed = false;
    $$('a[href*="c="]', root || document).forEach(function (a) {
      var href = a.getAttribute('href') || '';
      var m = href.match(/[?&]c=(\d+)/);
      if (!m) return;
      var img = a.querySelector && a.querySelector('img');
      var name = a.textContent || a.getAttribute('title') ||
        a.getAttribute('aria-label') || (img && img.getAttribute('alt')) || '';
      if (addCatName(m[1], name)) changed = true;
    });
    $$('[data-category-id], [data-cat-id]', root || document).forEach(function (n) {
      var id = n.getAttribute('data-category-id') || n.getAttribute('data-cat-id');
      if (addCatName(id, n.textContent || n.getAttribute('title'))) changed = true;
    });
    if (changed) save('phdl_catnames', catNames);
    return changed;
  }
  var catFetchBusy = false;
  function fetchAllCategories(force) {
    if (catFetchBusy) return Promise.resolve(false);
    var at = load('phdl_catnames_at', 0) || 0;
    var count = Object.keys(catNames).length;
    if (!force && count >= 100 && Date.now() - at < 7 * 24 * 3600 * 1000) {
      return Promise.resolve(false);
    }
    catFetchBusy = true;
    var changed = false;
    var jobs = [];
    /* 官方分类表：id + 英文名，全量 */
    jobs.push(fetchText(location.origin + '/webmasters/categories').then(function (t) {
      var d = JSON.parse(t);
      var list = (d && (d.categories || d.data)) || [];
      list.forEach(function (c) {
        if (c && addCatName(c.id, c.category || c.name)) changed = true;
      });
    }).catch(function () {}));
    /* 分类页：页面语言（中文）名，覆盖英文名 */
    jobs.push(fetchText(location.origin + '/categories').then(function (html) {
      var doc = new DOMParser().parseFromString(html, 'text/html');
      $$('a[href*="c="]', doc).forEach(function (a) {
        var m = (a.getAttribute('href') || '').match(/[?&]c=(\d+)/);
        if (!m) return;
        var img = a.querySelector && a.querySelector('img');
        var name = a.getAttribute('alt') || a.getAttribute('title') ||
          (img && img.getAttribute('alt')) || a.textContent || '';
        if (addCatName(m[1], name, /[\u4e00-\u9fff]/.test(name))) changed = true;
      });
    }).catch(function () {}));
    return Promise.all(jobs).then(function () {
      catFetchBusy = false;
      if (changed) save('phdl_catnames', catNames);
      save('phdl_catnames_at', Date.now());
      if (changed && panel && panel.isConnected) openSettings();
      return changed;
    });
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
    verdict = verdict || dupVerdict(info);
    var done = doneSet.has(info.key) || verdict.level === 'strong';
    var suspect = !done && verdict.level === 'suspect';
    var pending = inList(pendingAuthors, info.author);
    // 封面条挂在封面图所在的容器上，不挂整张卡片底部：
    // 卡片含标题/作者时条会沉到标题下面，看着就像没出现
    // 预览时卡片里会多一个 video，封面条仍按封面图定位，别跟着预览跑
    var img = $('img', card) || $('video', card);
    var wrap = card;
    if (img && img.parentElement && img.parentElement !== card &&
        card.contains(img.parentElement)) wrap = img.parentElement;
    if (getComputedStyle(wrap).position === 'static') wrap.style.position = 'relative';
    var sig = [done ? 1 : 0, suspect ? 1 : 0, pending ? 1 : 0,
      inList(blockedAuthors, info.author) ? 1 : 0,
      inList(hiddenAuthors, info.author) ? 1 : 0,
      isVideoBlocked(info.key) ? 1 : 0,
      info.author ? info.author.slug : ''].join('|');
    // 贴封面图底部：按图在容器里的实际位置算偏移，
    // 容器下面还有标题时条往上抬，不压标题（用户截图纠正）
    function stickToThumb(bar, badges) {
      if (!img || !bar) return;
      try {
        var ir = img.getBoundingClientRect(), wr = wrap.getBoundingClientRect();
        if (!ir.height || !wr.height) return;
        // 值没变就不写 style：每轮重写会逼浏览器反复排版，画面闪
        function setPx(elm, prop, val) {
          val = Math.round(val);
          if (Math.abs((parseFloat(elm.style[prop]) || 0) - val) > 1) {
            elm.style[prop] = val + 'px';
          }
        }
        setPx(bar, 'bottom', Math.max(0, wr.bottom - ir.bottom));
        setPx(bar, 'left', Math.max(0, ir.left - wr.left));
        setPx(bar, 'right', Math.max(0, wr.right - ir.right));
        (badges || []).forEach(function (b, i) {
          setPx(b, 'top', Math.max(0, ir.top - wr.top) + 6 + i * 26);
          setPx(b, 'left', Math.max(0, ir.left - wr.left) + 6);
        });
      } catch (e) {}
    }
    var old = $('.phdl-bar', card);
    if (old && old.dataset.sig === sig && old.parentElement === wrap) {
      stickToThumb(old, $$('.phdl-badge', card));
      return;
    }
    if (old) old.remove();
    $$('.phdl-badge', card).forEach(function (n) { n.remove(); });
    var badgeTop = 6, badges = [];
    function addBadge(text, bg, title) {
      var badge = el('div',
        'position:absolute;top:' + badgeTop + 'px;left:6px;z-index:6;' +
        'padding:2px 8px;border-radius:99px;font:700 11px sans-serif;' +
        'color:#000;background:' + bg, text);
      badge.className = 'phdl-badge';
      badge.dataset.phdlOwn = '1';
      if (title) badge.title = title;
      wrap.appendChild(badge);
      badges.push(badge);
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
    bar.dataset.phdlOwn = '1';
    bar.appendChild(barBtn('✕', '屏蔽此片', isVideoBlocked(info.key), function () {
      toggleVideoBlock(info);
    }));
    if (info.author) {
      bar.appendChild(barBtn('⊘', '屏蔽作者', inList(blockedAuthors, info.author), function () {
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
    bar.dataset.sig = sig;
    wrap.appendChild(bar);
    stickToThumb(bar, badges);
    if (img && img.tagName === 'IMG' && !img.dataset.phdlStick) {
      img.dataset.phdlStick = '1';
      img.addEventListener('load', function () { scheduleApply(); });
    }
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


  function toggleVideoBlock(info) {
    if (!info || !info.key) return;
    var key = String(info.key);
    var title = info.title || key;
    if (isVideoBlocked(key)) {
      blockedVideos = blockedVideos.filter(function (x) { return x.key !== key; });
      toast('已取消屏蔽此片');
    } else {
      blockedVideos.push({ key: key, title: title,
        author: info.author ? (info.author.name || info.author.slug || '') :
          (typeof info.author === 'string' ? info.author : ''),
        url: info.url || info.page || '' });
      toast('已屏蔽此片（只藏这一集）', function () {
        blockedVideos = blockedVideos.filter(function (x) { return x.key !== key; });
        saveBlockedVideos(); applyBlocking();
      });
    }
    saveBlockedVideos(); applyBlocking();
  }

  /* ---------- 广告屏蔽 / 短片 / 空区收起 ---------- */
  // 之前脚本完全没拦广告：截图里 ourdream.ai 视频广告、去广告灰块都在。
  // 原则照 XVideos 版：装着真视频卡片（viewkey 链接）的容器不整藏，
  // 只藏里面单个广告节点，免得把推荐区整块藏成空白。
  function ensureHideCss() {
    if (document.getElementById('phdl-hide-css')) return;
    var st = document.createElement('style');
    st.id = 'phdl-hide-css';
    st.textContent = '[data-phdl-ad-hidden],[data-phdl-shorts-hidden],' +
      '[data-phdl-empty-hidden],[data-phdl-cell-hidden]' +
      '{display:none !important}';
    (document.head || document.documentElement).appendChild(st);
  }
  function hasViewkey(elm) {
    return !!(elm.querySelector && elm.querySelector('a[href*="viewkey="]'));
  }
  /* 卡片封面预览：点/摸封面时网站在卡片里塞一个预览 <video>
     （mediabook），藏掉封面图只播预览。旧版广告规则把这个 video
     当视频广告：它在 viewkey 链接里面/旁边，hasViewkey 只查子孙
     查不到祖先链接，于是整块封面被藏，只剩下面标题。
     判定：在 viewkey 链接内，或近旁祖先只装这一个视频的卡片里，
     或带 mediabook/preview 标记的，都是预览不是广告 */
  function isCardPreviewVideo(v) {
    if (!v || v.tagName !== 'VIDEO') return false;
    var mark = (v.className && typeof v.className === 'string' ? v.className : '') +
      ' ' + (v.id || '');
    if (/mediabook|preview/i.test(mark)) return true;
    if (v.closest && v.closest('a[href*="viewkey="]')) return true;
    var node = v;
    for (var i = 0; i < 5 && node.parentElement; i++) {
      node = node.parentElement;
      if (node === document.body) break;
      var keys = {};
      $$('a[href*="viewkey="]', node).forEach(function (a) {
        var k = viewkeyOf(a.getAttribute('href'));
        if (k) keys[k] = 1;
      });
      var n = Object.keys(keys).length;
      if (n === 1) return true;
      if (n > 1) return false;
    }
    return false;
  }
  function hostOf(url) {
    try { return new URL(url, location.href).hostname.toLowerCase(); }
    catch (e) { return ''; }
  }
  function isOwnHost(host) {
    return !host || /(^|\.)pornhub\.com$/.test(host) ||
      host.indexOf('google.') !== -1 || host.indexOf('hcaptcha') !== -1 ||
      host.indexOf('cloudflare') !== -1 || host.indexOf('gstatic') !== -1;
  }
  var AD_TOKEN = /(^|[-_\s])(ad|ads|advert|advertisement|banner|promo|sponsored|popup|popunder|exo|juicyads|trafficjunky)([-_\s]|$)/i;
  // 从广告标记往上找要藏的块：不含真视频、链接不多、不是页头页脚正文
  function adBlockOf(elm) {
    var best = elm, node = elm;
    for (var i = 0; i < 6 && node.parentElement; i++) {
      node = node.parentElement;
      if (node === document.body || /^(HEADER|NAV|MAIN|FOOTER)$/.test(node.tagName)) break;
      if (hasViewkey(node)) break;
      if (node.querySelectorAll('a[href]').length > 6) break;
      if ((node.textContent || '').length > 400) break;
      best = node;
    }
    return best;
  }
  /* 差分打标：只增删真正变化的标记。旧版每轮先全部取消再重新打，
     广告/短片/空区在两轮之间反复显隐，就是画面闪的来源之一 */
  var railExpansions = (typeof WeakMap !== 'undefined') ? new WeakMap() : null;
  function widthOf(elm) {
    try {
      var r = elm.getBoundingClientRect();
      if (r && r.width) return r.width;
    } catch (e) {}
    return elm.offsetWidth || 0;
  }
  /* 藏掉的是右侧广告栏这类布局列时，主内容列还是原来的一半宽，
     右边就剩一大块黑（卡片只占左半边）。把主列撑满，取消隐藏时还原 */
  function expandSiblings(hiddenEl) {
    var parent = hiddenEl.parentElement;
    if (!parent || parent === document.body || !railExpansions) return;
    if (railExpansions.has(hiddenEl)) return;
    var kids = Array.prototype.slice.call(parent.children);
    if (kids.length < 2 || kids.length > 4) return;
    // 只处理布局列（广告栏），不碰卡片网格的格子，免得把卡片撑乱
    if (/^(UL|OL)$/.test(parent.tagName) || hiddenEl.tagName === 'LI') return;
    var pw = widthOf(parent), hw = widthOf(hiddenEl);
    if (!pw || !hw || hw < pw * 0.25) return;
    var pd = '';
    try { pd = getComputedStyle(parent).display || ''; } catch (e) {}
    var saved = [];
    kids.forEach(function (kid) {
      if (kid === hiddenEl) return;
      if (kid.dataset && (kid.dataset.phdlAdHidden ||
          kid.dataset.phdlShortsHidden || kid.dataset.phdlEmptyHidden)) return;
      if (kid.tagName === 'LI' || !hasViewkey(kid)) return;
      var kw = widthOf(kid);
      if (!kw || kw >= pw * 0.82) return;
      saved.push({ elm: kid, css: kid.style.cssText });
      if (/grid/.test(pd)) {
        saved.push({ elm: parent, css: parent.style.cssText });
        parent.style.gridTemplateColumns = '1fr';
      }
      kid.style.flex = '1 1 auto';
      kid.style.width = '100%';
      kid.style.maxWidth = '100%';
      kid.style.float = 'none';
    });
    if (saved.length) railExpansions.set(hiddenEl, saved);
  }
  function restoreSiblings(hiddenEl) {
    if (!railExpansions || !railExpansions.has(hiddenEl)) return;
    railExpansions.get(hiddenEl).forEach(function (x) {
      if (x.elm && x.elm.isConnected) x.elm.style.cssText = x.css;
    });
    railExpansions.delete(hiddenEl);
  }
  function applyHiddenMarks(attr, dataKey, desired, expand) {
    var want = [];
    (desired || []).forEach(function (n) {
      if (n && want.indexOf(n) === -1) want.push(n);
    });
    $$('[' + attr + ']').forEach(function (n) {
      if (want.indexOf(n) === -1) {
        delete n.dataset[dataKey];
        restoreSiblings(n);
      }
    });
    want.forEach(function (n) {
      if (!n.dataset[dataKey]) {
        if (expand) expandSiblings(n);
        n.dataset[dataKey] = '1';
      }
    });
  }
  function hideAds() {
    ensureHideCss();
    var desired = [];
    function mark(elm) {
      if (!elm || elm === document.body) return;
      if (hasViewkey(elm)) return;
      if (desired.indexOf(elm) === -1) desired.push(elm);
    }
    // 1) 外站 iframe 基本都是广告
    $$('iframe[src]').forEach(function (f) {
      if (!isOwnHost(hostOf(f.getAttribute('src')))) mark(adBlockOf(f));
    });
    // 2) id/class 带广告字样的容器（不含真视频才藏）
    $$('div[id], div[class], section[id], section[class], aside[id], aside[class]')
      .forEach(function (elm) {
        if (elm.closest('[class*="phdl-"]')) return;
        var name = (elm.id || '') + ' ' +
          (typeof elm.className === 'string' ? elm.className : '');
        if (AD_TOKEN.test(name)) mark(elm);
      });
    // 3) 「Ad - 00:15」视频广告浮标 / 「去广告」按钮所在的块
    $$('span, div, a, button').forEach(function (n) {
      if (n.children.length) return;
      var t = (n.textContent || '').trim();
      if (/^Ad\s*[-·]/i.test(t) || t === '去广告' || /^remove ads$/i.test(t)) {
        mark(adBlockOf(n));
      }
    });
    // 4) 指向外站的推广链接（ourdream.ai 这类），连块一起藏；
    //    页脚普通外链链接太多，adBlockOf 会在链接数上停住
    $$('a[href]').forEach(function (a) {
      if (a.closest('[class*="phdl-"]')) return;
      var host = hostOf(a.getAttribute('href'));
      if (host && !isOwnHost(host) && (a.querySelector('img, video') ||
          AD_TOKEN.test((a.id || '') + ' ' +
            (typeof a.className === 'string' ? a.className : '')))) {
        mark(adBlockOf(a));
      }
    });
    // 5) 不在播放器里、旁边没有真视频链接的自动播放视频 = 视频广告
    //    卡片封面预览 video 不是广告，绝不能藏（藏了只剩标题）
    if (!isVideoPage) {
      $$('video').forEach(function (v) {
        if (isCardPreviewVideo(v)) return;
        var block = adBlockOf(v);
        if (!hasViewkey(block)) mark(block);
      });
    }
    applyHiddenMarks('data-phdl-ad-hidden', 'phdlAdHidden', desired, true);
  }
  // 短片区：标题「短片/Shorties」所在的整块，或 /shorties/ 链接的卡片
  function applyShorts() {
    ensureHideCss();
    var desired = [];
    if (!settings.hideShorts) {
      applyHiddenMarks('data-phdl-shorts-hidden', 'phdlShortsHidden', desired);
      return;
    }
    $$('h1, h2, h3, div, span, a').forEach(function (n) {
      if (n.children.length > 2) return;
      var t = (n.textContent || '').replace(/\s+/g, ' ').trim();
      if (!/^(短片|shorties|shorts)$/i.test(t)) return;
      // 往上找装着标题+卡片、但不装其他大标题的块
      var best = null, node = n;
      for (var i = 0; i < 6 && node.parentElement; i++) {
        node = node.parentElement;
        if (node === document.body || /^(HEADER|NAV|MAIN|FOOTER)$/.test(node.tagName)) break;
        var heads = $$('h1, h2', node).filter(function (h) {
          return !/^(短片|shorties|shorts)$/i.test(
            (h.textContent || '').replace(/\s+/g, ' ').trim());
        });
        if (heads.length) break;
        if (hasViewkey(node) || node.querySelector('a[href*="/shorties/"]')) best = node;
      }
      if (best && desired.indexOf(best) === -1) desired.push(best);
    });
    $$('a[href*="/shorties/"]').forEach(function (a) {
      var card = cardContainer(a);
      if (card && card !== document.body &&
          desired.indexOf(card) === -1) desired.push(card);
    });
    applyHiddenMarks('data-phdl-shorts-hidden', 'phdlShortsHidden', desired);
  }
  // 推荐区这类整块卡片都被屏蔽时，把整块收起，不留一大片空白
  function collapseEmptySections(infos) {
    var desired = [];
    var byAncestor = [];
    infos.forEach(function (info) {
      var node = info.card;
      for (var i = 0; i < 5 && node.parentElement; i++) {
        node = node.parentElement;
        if (node === document.body || /^(HEADER|NAV|MAIN|FOOTER)$/.test(node.tagName)) break;
        var hit = null;
        byAncestor.forEach(function (x) { if (x.node === node) hit = x; });
        if (!hit) { hit = { node: node, total: 0, hidden: 0 }; byAncestor.push(hit); }
        hit.total++;
        if (info.card.style.display === 'none') hit.hidden++;
      }
    });
    byAncestor.forEach(function (x) {
      if (x.total >= 2 && x.hidden === x.total &&
          x.node.querySelector('h1, h2, h3') &&
          desired.indexOf(x.node) === -1) {
        desired.push(x.node);
      }
    });
    applyHiddenMarks('data-phdl-empty-hidden', 'phdlEmptyHidden', desired);
  }
  /* 卡片藏了但它所在的格子（li / 网格格）还留着，就会占着半边
     空位、后面的卡片补不上来，看着像只剩左半边。格子里没有
     其他可见视频时，连格子一起藏 */
  function hideCellsOfHiddenCards(infos) {
    ensureHideCss();
    var desired = [];
    var hiddenCards = infos.filter(function (i) {
      return i.card.style.display === 'none';
    }).map(function (i) { return i.card; });
    hiddenCards.forEach(function (card) {
      var node = card;
      for (var i = 0; i < 5 && node.parentElement; i++) {
        node = node.parentElement;
        if (node === document.body) break;
        var parent = node.parentElement;
        if (!parent) break;
        var pd = '';
        try { pd = getComputedStyle(parent).display || ''; } catch (e) {}
        var isCell = node.tagName === 'LI' || /grid/.test(pd) ||
          (/flex/.test(pd) &&
            getComputedStyle(parent).flexWrap === 'wrap');
        if (!isCell) continue;
        var otherVisible = $$('a[href*="viewkey="]', node).some(function (a) {
          return !hiddenCards.some(function (c) { return c.contains(a); });
        });
        if (!otherVisible && desired.indexOf(node) === -1) desired.push(node);
        break;
      }
    });
    applyHiddenMarks('data-phdl-cell-hidden', 'phdlCellHidden', desired);
  }

  /* VR / 付费 / 关键词判定（借鉴同类脚本的过滤思路，自己实现）：
     VR 只认标题里的独立 VR/360/Virtual Reality 或 VR 徽标，
     不认单词中间的 vr，避免误伤；付费只认徽标/类名，不猜标题 */
  function cardBadgeText(card) {
    var out = [];
    $$('[class*="badge" i], [class*="premium" i], [class*="paid" i], ' +
       '[class*="vr" i]', card).forEach(function (n) {
      if (n.closest('.phdl-bar, .phdl-badge')) return;
      out.push((n.className || '') + ' ' + (n.textContent || ''));
    });
    return out.join(' ');
  }
  function isVRCard(info) {
    if (/\bVR\b|360\s*°|virtual\s*reality/i.test(info.title || '')) return true;
    return /\bvr\b|virtual/i.test(cardBadgeText(info.card));
  }
  function isPaidCard(info) {
    if (info.card.querySelector &&
        info.card.querySelector('[class*="premium" i], [class*="paid" i]')) {
      return true;
    }
    return /premium|付费|会员专享/i.test(cardBadgeText(info.card));
  }
  function keywordHit(info) {
    if (!settings.keywords.length) return '';
    var hay = ((info.title || '') + ' ' +
      (info.author ? (info.author.name || info.author.slug || '') : ''))
      .toLowerCase();
    for (var i = 0; i < settings.keywords.length; i++) {
      var k = settings.keywords[i].toLowerCase();
      if (k && hay.indexOf(k) >= 0) return settings.keywords[i];
    }
    return '';
  }

  /* ---------- 屏蔽判定 ---------- */
  var blockedCount = 0;
  function applyBlocking() {
    discoverCategories();
    safe(hideAds);
    safe(applyShorts);
    blockedCount = 0;
    var infos = allCards();
    infos.forEach(function (info) {
      safe(function () {
        var hide = false;
        var verdict = dupVerdict(info); // 强命中会在这里学 viewkey
        info._dup = verdict;
        var done = doneSet.has(info.key) || verdict.level === 'strong';
        var pending = inList(pendingAuthors, info.author);
        // 作者主页也屏蔽（用户要求：有些作者一集一个女配，
        // 进主页也要按分类/作者过滤），不再整页豁免
        // 单视频屏蔽最优先：明确点过此片，待下/已下载也不放行
        if (isVideoBlocked(info.key)) hide = true;
        else if (inList(blockedAuthors, info.author)) hide = true;
        else if (keywordHit(info)) hide = true;
        else if (settings.hideVR && isVRCard(info)) hide = true;
        else if (settings.hidePaid && isPaidCard(info)) hide = true;
        else if (pending && !done) {
          hide = !!settings.hidePending;
        }
        else if (inList(hiddenAuthors, info.author) && !settings.showHidden) hide = true;
        else if (done && settings.hideDone) hide = true;
        else if (settings.cats.length) {
          var cats = catCache[info.key];
          if (cats) hide = cats.some(function (c) { return settings.cats.indexOf(c) >= 0; });
          else queueCatCheck(info);
        }
        // 疑似重复不隐藏；强命中按上面的 done 规则隐藏（作者主页也藏）
        // 只在变化时写 display，反复写会逼排版闪烁
        var wantDisplay = hide ? 'none' : '';
        if (info.card.style.display !== wantDisplay) {
          info.card.style.display = wantDisplay;
        }
        if (hide) blockedCount++;
        else {
          forceThumbs(info.card);
          ensureBar(info, verdict);
          if (!done) queueHashCheck(info);
        }
      });
    });
    safe(function () { hideCellsOfHiddenCards(infos); });
    safe(function () { collapseEmptySections(infos); });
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
    var blockedSkipped = 0;
    items.forEach(function (it) {
      if (isVideoBlocked(it.id)) { blockedSkipped++; return; }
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
        toast(blockedSkipped ? '已屏蔽此片，跳过 ' + blockedSkipped + ' 个' :
          skipped ? '已下载过，跳过 ' + skipped + ' 个' : '已取消下载');
        applyBlocking();
        return;
      }
    }
    if (!kept.length) {
      toast(blockedSkipped && !skipped ?
        '已屏蔽此片，跳过 ' + blockedSkipped + ' 个' :
        '已下载过，跳过 ' + skipped + ' 个' +
        (blockedSkipped ? '，屏蔽跳过 ' + blockedSkipped + ' 个' : ''));
      applyBlocking();
      return;
    }
    items = kept;
    // 在随播里跑时不提前记已下载：随播真收下后靠名单同步认，
    // 被跳过的刷新后还能重下。外部浏览器没名单同步，才照旧记。
    items.forEach(function (it) { sessionDone.add(String(it.id)); });
    if (!suiboDoneRaw) {
      items.forEach(function (it) { doneSet.add(String(it.id)); });
      saveDone();
    }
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
    var estMin = 0;
    items.forEach(function (it) { if (it.durationSec > 0) estMin += it.durationSec / 60; });
    var estTxt = estimateSizeText(estMin, quality);
    toast('已转到随播（' + items.length + ' 个' +
      (estTxt ? '，' + qualityLabel(quality) + '预估 ' + estTxt.replace(/^约 /, '') : '') + '）' +
      (skipped ? '，已下载跳过 ' + skipped + ' 个' : '') +
      (blockedSkipped ? '，屏蔽跳过 ' + blockedSkipped + ' 个' : ''));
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
    t.dataset.phdlOwn = '1';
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
    panel.dataset.phdlOwn = '1';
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
  // 下载前大小预估（照 XVideos 那套）：按时长 × 清晰度码率估，
  // 给区间不给假精确数。码率经验值 MB/分钟：最高约 25、720p 约 15、
  // 低清约 8，区间 ±30%。Pornhub 720p 码率相近，直接沿用。
  function qualityPerMinuteMb(q) {
    return q === '720' ? 15 : (q === 'low' ? 8 : 25);
  }
  function qualityLabel(q) {
    return q === '720' ? '720p' : (q === 'low' ? '低清' : '最高');
  }
  function estimateSizeText(minutes, q) {
    if (!(minutes > 0)) return '';
    var mid = minutes * qualityPerMinuteMb(q);
    var lo = mid * 0.7, hi = mid * 1.3;
    if (hi >= 1024) {
      return '约 ' + (lo / 1024).toFixed(1) + '–' + (hi / 1024).toFixed(1) + ' GB';
    }
    return '约 ' + Math.max(1, Math.round(lo)) + '–' + Math.round(hi) + ' MB';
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
    fetchAllCategories(false);
    var head = el('div', 'display:flex;align-items:center;gap:10px');
    head.appendChild(el('div', 'font-size:17px;font-weight:800;flex:1',
      '屏蔽设置（已屏蔽 ' + blockedCount + '）'));
    head.appendChild(chip('关闭', false, closePanel));
    var body = el('div', 'overflow-y:auto;-webkit-overflow-scrolling:touch');
    body.appendChild(sectionTitle('屏蔽分类（共 ' + Object.keys(catNames).length +
      ' 个，已选 ' + settings.cats.length + ' 个）'));
    var catSearch = el('input',
      'width:100%;box-sizing:border-box;background:#222;color:#fff;border:1px solid #444;' +
      'border-radius:99px;padding:9px 14px;font:13px sans-serif;outline:none;margin-bottom:8px');
    catSearch.type = 'search';
    catSearch.placeholder = '搜分类，中英文都能搜';
    catSearch.value = settings._catQuery || '';
    body.appendChild(catSearch);
    var catRow = el('div',
      'display:flex;gap:8px;flex-wrap:wrap;max-height:38vh;overflow-y:auto;' +
      '-webkit-overflow-scrolling:touch;padding:2px');
    function renderCats() {
      catRow.innerHTML = '';
      var q = (catSearch.value || '').trim().toLowerCase();
      var ids = Object.keys(catNames).filter(function (id) {
        return !q || catNames[id].toLowerCase().indexOf(q) >= 0 || id === q;
      });
      ids.sort(function (a, b) {
        var sa = settings.cats.indexOf(a) >= 0 ? 0 : 1;
        var sb = settings.cats.indexOf(b) >= 0 ? 0 : 1;
        if (sa !== sb) return sa - sb;
        return catNames[a].localeCompare(catNames[b], 'zh');
      });
      if (!ids.length) {
        catRow.appendChild(el('span', 'color:#888',
          q ? '没这个分类' : '分类加载中，稍等再打开'));
      }
      ids.forEach(function (id) {
        catRow.appendChild(chip(catNames[id], settings.cats.indexOf(id) >= 0, function () {
          var i = settings.cats.indexOf(id);
          if (i >= 0) settings.cats.splice(i, 1); else settings.cats.push(id);
          settings._catQuery = catSearch.value;
          saveSettings(); applyBlocking(); openSettings();
        }));
      });
    }
    catSearch.addEventListener('input', renderCats);
    renderCats();
    body.appendChild(catRow);
    var catBtns = el('div', 'display:flex;gap:8px;flex-wrap:wrap;margin-top:8px');
    catBtns.appendChild(chip('重新拉全部分类', false, function () {
      fetchAllCategories(true).then(function () { openSettings(); });
    }));
    if (settings.cats.length) {
      catBtns.appendChild(chip('清空已选分类', false, function () {
        settings.cats = []; saveSettings(); applyBlocking(); openSettings();
      }));
    }
    body.appendChild(catBtns);

    body.appendChild(sectionTitle('开关'));
    var sw = el('div', 'display:flex;gap:8px;flex-wrap:wrap');
    sw.appendChild(chip('隐藏已下载', settings.hideDone, function () {
      settings.hideDone = !settings.hideDone; saveSettings(); applyBlocking(); openSettings();
    }));
    sw.appendChild(chip('隐藏短片', settings.hideShorts, function () {
      settings.hideShorts = !settings.hideShorts; saveSettings(); applyBlocking(); openSettings();
    }));
    sw.appendChild(chip('隐藏VR', settings.hideVR, function () {
      settings.hideVR = !settings.hideVR; saveSettings(); applyBlocking(); openSettings();
    }));
    sw.appendChild(chip('隐藏付费', settings.hidePaid, function () {
      settings.hidePaid = !settings.hidePaid; saveSettings(); applyBlocking(); openSettings();
    }));
    body.appendChild(sw);

    body.appendChild(sectionTitle('关键词过滤（标题/作者含词就藏，' +
      settings.keywords.length + ' 个）'));
    var kwRow = el('div', 'display:flex;gap:8px;align-items:center');
    var kwInput = el('input',
      'flex:1;box-sizing:border-box;background:#222;color:#fff;border:1px solid #444;' +
      'border-radius:99px;padding:9px 14px;font:13px sans-serif;outline:none');
    kwInput.type = 'text';
    kwInput.placeholder = '输入关键词，如某个词/名字';
    kwRow.appendChild(kwInput);
    kwRow.appendChild(chip('添加', false, function () {
      var k = (kwInput.value || '').trim();
      if (!k) return;
      if (settings.keywords.indexOf(k) < 0) settings.keywords.push(k);
      saveSettings(); applyBlocking(); openSettings();
    }));
    body.appendChild(kwRow);
    if (settings.keywords.length) {
      var kwList = el('div', 'display:flex;gap:8px;flex-wrap:wrap;margin-top:8px');
      settings.keywords.forEach(function (k) {
        kwList.appendChild(chip(k + ' ✕', true, function () {
          settings.keywords = settings.keywords.filter(function (x) { return x !== k; });
          saveSettings(); applyBlocking(); openSettings();
        }));
      });
      body.appendChild(kwList);
    }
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

    body.appendChild(sectionTitle('屏蔽的单个视频（' + blockedVideos.length + ' 个）'));
    if (!blockedVideos.length) {
      body.appendChild(el('div', 'color:#888',
        '还没有。封面条点「屏蔽此片」只藏这一集，作者其他视频照常显示'));
    }
    blockedVideos.slice().reverse().forEach(function (v) {
      var row = el('div', 'display:flex;align-items:center;gap:10px;padding:7px 0;' +
        'border-bottom:1px solid #262626');
      var label = el('a', 'color:#fff;flex:1;text-decoration:none;overflow:hidden;' +
        'text-overflow:ellipsis;white-space:nowrap',
        (v.title || v.key) + (v.author ? ' · ' + v.author : ''));
      label.href = v.url || ('/view_video.php?viewkey=' + v.key);
      row.appendChild(label);
      row.appendChild(chip('取消', false, function () {
        toggleVideoBlock({ key: v.key, title: v.title, url: v.url });
        openSettings();
      }));
      body.appendChild(row);
    });
    if (blockedVideos.length) {
      var bvBtns = el('div', 'display:flex;gap:8px;margin-top:8px');
      bvBtns.appendChild(chip('一键显示全部', false, function () {
        blockedVideos = []; saveBlockedVideos(); applyBlocking(); openSettings();
      }));
      body.appendChild(bvBtns);
    }

    body.appendChild(sectionTitle('设置备份'));
    var bk = el('div', 'display:flex;gap:8px;flex-wrap:wrap');
    bk.appendChild(chip('导出', false, function () {
      var data = JSON.stringify({
        settings: settings, blocked: blockedAuthors, pending: pendingAuthors,
        hidden: hiddenAuthors, done: Array.from(doneSet), catNames: catNames,
        blockedVideos: blockedVideos
      });
      if (navigator.clipboard) navigator.clipboard.writeText(data);
      prompt('复制这份设置：', data);
    }));
    bk.appendChild(chip('导入', false, function () {
      var raw = prompt('粘贴导出的设置：', '');
      if (!raw) return;
      try {
        var d = JSON.parse(raw);
        if (d.settings) {
          settings = d.settings;
          if (!Array.isArray(settings.cats)) settings.cats = [];
          if (!Array.isArray(settings.keywords)) settings.keywords = [];
          if (settings.hideDone == null) settings.hideDone = true;
          if (settings.hideShorts == null) settings.hideShorts = true;
        }
        blockedAuthors = cleanList(d.blocked);
        pendingAuthors = cleanList(d.pending);
        hiddenAuthors = cleanList(d.hidden);
        if (Array.isArray(d.done)) d.done.forEach(function (x) { doneSet.add(String(x)); });
        if (d.catNames) catNames = d.catNames;
        if (Array.isArray(d.blockedVideos)) {
          d.blockedVideos.forEach(function (x) {
            var key = x && typeof x === 'object' ? String(x.key || x.id || '') : String(x || '');
            if (key && !isVideoBlocked(key)) {
              blockedVideos.push({ key: key,
                title: x && x.title ? String(x.title) : '',
                author: x && x.author ? String(x.author) : '',
                url: x && x.url ? String(x.url) : '' });
            }
          });
        }
        saveSettings(); saveLists(); saveDone(); saveBlockedVideos();
        save('phdl_catnames', catNames);
        applyBlocking(); openSettings(); toast('导入完成');
      } catch (e) { toast('这份设置读不了'); }
    }));
    body.appendChild(bk);
    openPanel([head, body]);
  }

  /* ---------- 作者批量（只下他上传的，不下标记/出演的） ----------
     pornstar 主页分两块：「上传的视频」和「标记的视频」（别人上传、
     他出演被标记）。地址也不一样：/videos/upload 才是上传的，
     /videos 是标记/出演的。旧版扫 /videos + 主页混排，180 个里
     大半是标记的（真机截图：上传共 63 个）。
     model 的 /videos、users 的 /videos/public、channels 的 /videos
     本身就是上传列表。 */
  function isOwnUpload(info) {
    // 卡片上写明的上传者不是本人 = 标记/出演的，排除；
    // 没写上传者时靠来源页/区块判定，不在这里误杀
    if (!info || !currentAuthor) return true;
    var raw = info.authorRaw;
    if (!raw || !raw.slug) return true;
    return normSlug(raw.slug) === normSlug(currentAuthor.slug);
  }
  var UPLOAD_HEAD_RE = /上传的视频|Uploaded Videos/i;
  var TAGGED_HEAD_RE = /标记的视频|出演的视频|Tagged Videos|Featured Videos/i;
  function sectionKindOf(node, root) {
    // 卡片属于它前面最近的区块标题：上传区 / 标记区 / 不知道
    if (!node || !node.ownerDocument) return '';
    var kind = '';
    $$('h1,h2,h3,h4', root || node.ownerDocument).forEach(function (h) {
      var t = (h.textContent || '').replace(/\s+/g, ' ').trim();
      if (t.length > 80) return;
      var k = TAGGED_HEAD_RE.test(t) ? 'tagged'
        : UPLOAD_HEAD_RE.test(t) ? 'upload' : '';
      if (!k) return;
      // 标题在卡片前面（文档顺序）才算数，后面的不算
      if (h.compareDocumentPosition(node) & 4) kind = k;
    });
    return kind;
  }
  function keepForBatch(info, root) {
    if (!info) return false;
    if (info.card && sectionKindOf(info.card, root) === 'tagged') return false;
    return isOwnUpload(info);
  }
  function parseCardsFromHtml(html, baseUrl) {
    var doc = new DOMParser().parseFromString(html, 'text/html');
    var seen = {}, out = [], excluded = 0;
    $$('a[href*="viewkey="]', doc).forEach(function (a) {
      var key = viewkeyOf(a.getAttribute('href'));
      if (!key || seen[key]) return;
      seen[key] = 1;
      // 复用卡片解析，时长/大小/封面一起带出来给重复判定
      var info = cardInfo(cardContainer(a));
      if (!info) return;
      if (!keepForBatch(info, doc)) { excluded++; return; }
      info.url = new URL(a.getAttribute('href'), baseUrl).href;
      if (!info.author) info.author = currentAuthor;
      out.push(info);
    });
    $$('[data-video-vkey]', doc).forEach(function (n) {
      var key = n.getAttribute('data-video-vkey');
      if (!key || seen[key]) return;
      var info = cardInfo(n.querySelector && n.querySelector('img')
        ? n : cardContainer(n));
      if (!info) return;
      if (!keepForBatch(info, doc)) { excluded++; return; }
      seen[key] = 1;
      info.url = new URL('/view_video.php?viewkey=' + key, baseUrl).href;
      if (!info.author) info.author = currentAuthor;
      out.push(info);
    });
    if (!out.length && !excluded) {
      // 最后一道兜底：整页标记都对不上时，从页面数据里认 viewkey。
      // 只在正常解析为 0 时用，避免把推荐区视频混进来；
      // 本页明明有卡片但全被判为标记/出演时绝不走兜底，
      // 不然刚排除的又会被 viewkey 全捞回来
      var re = /viewkey=([a-z0-9]+)/gi, m;
      while ((m = re.exec(html)) && out.length < 60) {
        if (seen[m[1]]) continue;
        seen[m[1]] = 1;
        out.push({ key: m[1], card: null, link: null, title: '',
          author: currentAuthor, thumb: '', durationSec: 0, sizeBytes: 0,
          url: new URL('/view_video.php?viewkey=' + m[1], baseUrl).href });
      }
    }
    out.excluded = excluded;
    return out;
  }

  var scanning = false;
  function scanAuthor() {
    if (scanning || !currentAuthor) return;
    scanning = true;
    var status = el('div', 'color:#ffb84d', '正在扫描…');
    var cancelBtn = chip('取消', false, function () { scanning = false; closePanel(); });
    openPanel([el('div', 'font-size:17px;font-weight:800', '下载作者上传的视频'), status, cancelBtn]);
    var all = [], seen = {}, note = '', excludedTagged = 0;
    function addFresh(list) {
      var n = 0;
      (list || []).forEach(function (v) {
        if (!v || !v.key || seen[v.key]) return;
        seen[v.key] = 1;
        if (!v.author) v.author = currentAuthor;
        all.push(v); n++;
      });
      return n;
    }
    /* 先收当前页已经显示的视频：pornstar 主页只露 1-9 个，
       后台抓取被维护/验证页拦住时，至少这几个能下，
       不再直接报「没扫到视频」（真机截图问题） */
    var seedCount = 0;
    try {
      var seedAll = allCards();
      var seedKeep = seedAll.filter(function (v) { return keepForBatch(v); });
      excludedTagged += seedAll.length - seedKeep.length;
      seedCount = addFresh(seedKeep);
    } catch (e) {}
    /* 候选地址只认「上传的」列表，绝不退回标记/出演页或主页混排：
       pornstar /videos/upload（/videos 是标记的，不能用）、
       users /videos/public、model/channels /videos。
       页面上现成的上传列表链接优先，其次按类型拼地址 */
    var profileBase = location.origin + '/' + currentAuthor.type + '/' +
      encodeURIComponent(currentAuthor.slug);
    var uploadSuffix = currentAuthor.type === 'pornstar' ? '/videos/upload'
      : currentAuthor.type === 'users' ? '/videos/public' : '/videos';
    var candidates = [];
    function addCand(u) {
      try {
        u = new URL(u, location.href).href.replace(/\/$/, '');
        if (candidates.indexOf(u) < 0) candidates.push(u);
      } catch (e) {}
    }
    $$('a[href]').forEach(function (a) {
      var href = a.getAttribute('href') || '';
      var au = authorOfHref(href);
      if (au && normSlug(au.slug) === normSlug(currentAuthor.slug) &&
          href.indexOf(uploadSuffix) !== -1) addCand(href);
    });
    addCand(profileBase + uploadSuffix);
    var candIdx = 0, chosenBase = '', page = 1;
    function finish() {
      scanning = false;
      if (!all.length) {
        status.textContent = '没扫到视频：网站没返回视频列表（可能维护/验证拦截），' +
          '刷新页面能正常看视频后再点一次';
        return;
      }
      if (excludedTagged) {
        note = (note ? note + '；' : '') +
          '已排除标记/出演的 ' + excludedTagged + ' 个';
      }
      showBatch(all, note);
    }
    function paginate() {
      if (!scanning) return;
      if (page > 60) return finish();
      var url = chosenBase + (chosenBase.indexOf('?') === -1 ? '?' : '&') +
        'page=' + page;
      status.textContent = '正在扫描第 ' + page + ' 页，已找到 ' + all.length + ' 个…';
      fetchText(url).then(function (html) {
        var parsed = parseCardsFromHtml(html, url);
        excludedTagged += parsed.excluded || 0;
        var fresh = addFresh(parsed);
        if (!fresh) return finish();
        page++;
        setTimeout(paginate, 350);
      }).catch(function () {
        if (all.length > seedCount) return finish();
        note = '网站没返回更多，先显示当前页的 ' + all.length + ' 个';
        finish();
      });
    }
    function probe() {
      if (!scanning) return;
      if (candIdx >= candidates.length) {
        if (seedCount) {
          note = '网站没返回更多，先显示当前页的 ' + all.length + ' 个';
        }
        return finish();
      }
      var url = candidates[candIdx++];
      status.textContent = '正在扫描，已找到 ' + all.length + ' 个…';
      fetchText(url).then(function (html) {
        var list = parseCardsFromHtml(html, url);
        excludedTagged += list.excluded || 0;
        if (!list.length) return probe();
        chosenBase = url;
        addFresh(list);
        page = 2;
        paginate();
      }).catch(function () { probe(); });
    }
    probe();
  }

  function showBatch(all, note) {
    // 先逐个判重复：强命中不默认勾选（下载时也会跳过），
    // 疑似默认勾选但带橙标，点下载时会再确认一次
    all.forEach(function (v) { v._dup = dupVerdict(v); });
    var selected = new Set();
    all.forEach(function (v) {
      if (!doneSet.has(v.key) && v._dup.level !== 'strong' &&
          !isVideoBlocked(v.key)) selected.add(v.key);
    });
    var head = el('div', 'font-size:16px;font-weight:800',
      '共 ' + all.length + ' 个上传的视频，勾选要下的' +
      (note ? '（' + note + '）' : ''));
    var recentInput = el('input',
      'width:56px;background:#222;color:#fff;border:1px solid #444;border-radius:10px;' +
      'padding:7px;text-align:center');
    recentInput.type = 'number'; recentInput.value = '10';
    var list = el('div',
      // 行高必须给下限：不给的话 180 张卡会被网格硬塞进面板高度里，
      // 每张压成一条橙线（真机截图）。align-content:start 让卡片
      // 按正常高度往下排、列表内部滚动，不许压缩行高
      'flex:1 1 auto;min-height:35vh;overflow-y:auto;display:grid;' +
      'grid-template-columns:1fr 1fr;grid-auto-rows:minmax(150px,max-content);' +
      'align-content:start;gap:10px;margin-top:10px;' +
      '-webkit-overflow-scrolling:touch');
    var countLine = el('div', 'margin-top:8px;color:#ffb84d');
    function refresh() {
      var totalMin = 0, unknownDur = 0;
      all.forEach(function (v) {
        if (!selected.has(v.key)) return;
        if (v.durationSec > 0) totalMin += v.durationSec / 60;
        else unknownDur++;
      });
      var durText = '';
      if (totalMin >= 60) durText = '，总时长约 ' + (totalMin / 60).toFixed(1) + ' 小时';
      else if (totalMin > 0) durText = '，总时长约 ' + Math.round(totalMin) + ' 分钟';
      var sizeText = '';
      if (totalMin > 0) {
        sizeText = '；' + qualityLabel(quality) + '预估 ' +
          estimateSizeText(totalMin, quality).replace(/^约 /, '');
      }
      if (unknownDur > 0) sizeText += '（另有 ' + unknownDur + ' 个没时长，没算进去）';
      countLine.textContent = '已选 ' + selected.size + ' / ' + all.length + ' 个' +
        durText + sizeText;
      // 每卡预估跟当前清晰度走，换清晰度马上变
      $$('.phdl-est', list).forEach(function (n) {
        var mins = parseFloat(n.dataset.minutes) || 0;
        n.textContent = estimateSizeText(mins, quality);
      });
      $$('.phdl-batch-card', list).forEach(function (card) {
        var on = selected.has(card.dataset.key);
        card.style.borderColor = on ? '#ff9000' : '#333';
        $('.phdl-check', card).textContent = on ? '✓' : '';
        $('.phdl-check', card).style.background = on ? '#ff9000' : 'rgba(0,0,0,.55)';
      });
    }
    all.forEach(function (v, i) {
      var card = el('div',
        'border:2px solid #333;border-radius:14px;overflow:hidden;background:#1a1a1a;' +
        'cursor:pointer;display:flex;flex-direction:column;min-height:150px;' +
        'box-sizing:border-box');
      card.className = 'phdl-batch-card';
      card.dataset.key = v.key;
      var cover = el('div', 'position:relative;aspect-ratio:16/9;background:#000;flex:0 0 auto;width:100%');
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
      if (isVideoBlocked(v.key)) {
        cover.appendChild(el('span',
          'position:absolute;bottom:6px;left:6px;background:#ff5c5c;color:#000;' +
          'border-radius:99px;padding:1px 8px;font-size:11px;font-weight:700', '✕ 已屏蔽此片'));
      } else if (doneSet.has(v.key) || v._dup.level === 'strong') {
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
        'padding:8px 8px 0;font-size:12px;line-height:1.35;height:34px;flex:0 0 auto;' +
        'box-sizing:content-box;overflow:hidden', v.title));
      var estLine = el('div',
        'padding:2px 8px 8px;font-size:11px;color:#ffb84d;flex:0 0 auto');
      estLine.className = 'phdl-est';
      estLine.dataset.minutes = String((v.durationSec || 0) / 60);
      estLine.textContent = estimateSizeText((v.durationSec || 0) / 60, quality);
      card.appendChild(estLine);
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
        if (!doneSet.has(v.key) && v._dup.level !== 'strong' &&
            !isVideoBlocked(v.key)) selected.add(v.key);
      });
      refresh();
    }));
    controls.appendChild(chip('全选', false, function () {
      all.forEach(function (v) {
        if (!isVideoBlocked(v.key)) selected.add(v.key);
      });
      refresh();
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
    var qWrap = el('div', '');
    var renderQ = function () {
      qWrap.innerHTML = '';
      qWrap.appendChild(qualityRow(function () { renderQ(); refresh(); }));
    };
    renderQ();
    openPanel([head, qWrap, controls, list, countLine, dlBtn, closeBtn]);
    refresh();
  }

  /* ---------- 悬浮按钮 ---------- */
  var floatBtn = null, authorBtn = null, blockBtn = null;
  function mkFloat(text, bottom, fn) {
    // 悬浮按钮是自己的节点，MutationObserver 要认得，别自己触发自己
    var b = el('button',
      'position:fixed;right:14px;bottom:' + bottom + 'px;z-index:2147483645;' +
      'background:#ff9000;color:#000;border:0;border-radius:99px;padding:11px 18px;' +
      'font:800 14px sans-serif;cursor:pointer;box-shadow:0 8px 26px rgba(0,0,0,.55)', text);
    b.onclick = fn;
    b.dataset.phdlOwn = '1';
    document.body.appendChild(b);
    return b;
  }
  function updateFloatBtn() {
    if (!document.body) return;
    if (!floatBtn || !floatBtn.isConnected) {
      floatBtn = mkFloat('', 76, openSettings);
    }
    var floatText = '屏蔽设置（已屏蔽 ' + blockedCount + '）';
    if (floatBtn.textContent !== floatText) floatBtn.textContent = floatText;
    if (isAuthorPage && (!authorBtn || !authorBtn.isConnected)) {
      authorBtn = mkFloat('⬇ 下载作者上传的视频', 132, scanAuthor);
    }
    if (isVideoPage && (!blockBtn || !blockBtn.isConnected)) {
      var curKey = viewkeyOf(location.href);
      blockBtn = mkFloat(isVideoBlocked(curKey) ? '✕ 已屏蔽此片' : '✕ 屏蔽这个视频',
        188, function () {
          toggleVideoBlock({ key: curKey,
            title: document.title.replace(/\s*-\s*Pornhub.*$/i, '').trim(),
            url: location.href });
          blockBtn.textContent = isVideoBlocked(curKey)
            ? '✕ 已屏蔽此片' : '✕ 屏蔽这个视频';
        });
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
    // 防抖合并：网站滚动/广告轮换时 DOM 一直变，旧版每 250ms 全页
    // 重判一次（扫全部 div/span/a + 逐卡量尺寸），就是画面闪+卡
    if (applyTimer) clearTimeout(applyTimer);
    applyTimer = setTimeout(function () {
      applyTimer = null; safe(applyBlocking);
    }, 600);
  }
  function isOwnNode(n) {
    if (!n || n.nodeType !== 1) return true;
    if (n.dataset && n.dataset.phdlOwn) return true;
    return !!(n.closest && n.closest('[data-phdl-own]'));
  }
  function mutationRelevant(muts) {
    for (var i = 0; i < muts.length; i++) {
      var nodes = [];
      Array.prototype.forEach.call(muts[i].addedNodes, function (n) {
        nodes.push(n);
      });
      for (var j = 0; j < nodes.length; j++) {
        var n = nodes[j];
        if (isOwnNode(n)) continue;
        // 封面预览 video 塞进来不算新内容，别触发重判打断预览
        if (n.tagName === 'VIDEO' && isCardPreviewVideo(n)) continue;
        if (n.matches && n.matches('a[href*="viewkey="], iframe, video')) {
          return true;
        }
        if (n.querySelector && n.querySelector(
            'a[href*="viewkey="], iframe, video, a[href*="/shorties/"]')) {
          return true;
        }
        var t = (n.textContent || '').replace(/\s+/g, ' ').trim();
        if (/^(短片|shorties|shorts)$/i.test(t) || /^Ad\s*[-·]/i.test(t) ||
            t === '去广告') return true;
      }
    }
    return false;
  }
  function start() {
    safe(applyBlocking);
    setTimeout(function () { safe(function () { fetchAllCategories(false); }); }, 1500);
    var mo = new MutationObserver(function (muts) {
      // 只对真正新增了视频卡片/广告/短片的变动重判；自己插入的
      // 封面条/按钮/面板不算，免得自己触发自己、越跑越闪
      if (mutationRelevant(muts)) scheduleApply();
    });
    mo.observe(document.body, { childList: true, subtree: true });
    setInterval(function () { safe(updateFloatBtn); }, 2500);
  }
  if (document.body) start();
  else document.addEventListener('DOMContentLoaded', start);
})();
