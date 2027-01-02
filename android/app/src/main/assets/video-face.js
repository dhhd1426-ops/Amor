/*
 * 内置浏览器：网页里的视频原地换上 Amor 的按钮和手势（原型 WhbwZjY2bzUwZxYj878pJU 的「嵌在网页里」）。
 * WebPool.arm 在网页一开始就把它塞进每个页面和内嵌窗口。画面还是网页那个 <video>，不重新加载；外面盖一层自己的，网站那条控制条藏起来。
 * - 左右滑跳进度（滑满一个画面宽 = 90 秒）、点两下左右跳 10 秒 / 中间暂停、按住 2 倍速、点一下显隐；竖着滑归网页（touch-action）。
 * - 正片开始放了才接手：之前网站自己的封面和播放键照旧。列表里的小预览、竖着翻的短视频流、片头广告、弹出来要登录要买的，都让给网站。
 * - 全屏时按钮由 App 画（FullPlayer.kt），靠 amorFace 这个口子报进度、收命令；内嵌窗口里的也一样。
 * 网站可能不许行内样式、不许 innerHTML（CSP / Trusted Types）：样式用 adoptedStyleSheets，元素一个个建。
 */
(function () {
  if (window.__amorFace) return;
  var TOP = window === window.top, port = window.amorFace, cur = null, off = new WeakSet(), last = 0;
  var N = window.__fgN = { seek: 0, tap: 0, hold: 0 };
  var DT = 280, LONG = 380, SWEEP = 90;
  var AD = /跳过|关闭广告|广告\s*[:：]?\s*\d|\d+\s*[秒s]?\s*后|skip\s*(ad|in)|advertisement/i;
  var ASK = /登录|登陆|注册|会员|购买|试看|开通|付费|解锁|充值|下载\s*app|log\s?in|sign\s?(in|up)|subscribe/i;
  var KEEP = /subtitle|caption|text-track|danmaku|danmu|cc-/i;

  function dur(v) { return isFinite(v.duration) ? v.duration : 0 }
  function clamp(x, a, b) { return Math.min(b, Math.max(a, x)) }
  function fmt(t) { t = Math.max(0, Math.floor(t || 0)); var h = Math.floor(t / 3600), m = Math.floor(t % 3600 / 60), s = t % 60; return (h ? h + ':' + (m < 10 ? '0' : '') : '') + m + ':' + (s < 10 ? '0' : '') + s }
  function go(v) { var p = v.play(); if (p && p.catch) p.catch(function () { }) }
  function full() { return document.fullscreenElement || document.webkitFullscreenElement }

  // ---- 哪些不接 ----
  /** 小预览：静音循环没按钮的、包在链接里的、只占一小格又不长的。 */
  function preview(v, r) {
    if (v.controls || v.__afC || full()) return false; r = r || v.getBoundingClientRect();
    return (v.muted && v.loop) || !!(v.closest && v.closest('a[href]')) || (r.width < innerWidth * .6 && !(v.duration > 60));
  }
  window.__fgPre = function () { var n = 0, a = document.querySelectorAll('video'); a.forEach(function (v) { if (preview(v)) n++ }); return [a.length, n] };
  /** 一屏一个、竖着翻的短视频：点赞评论都盖在画面上，翻页靠它自己的手势。 */
  function feed(v, r) { return TOP && v.videoHeight > v.videoWidth && r.height > innerHeight * .8 }
  function fits(v, r) { return v.isConnected && !v.error && !off.has(v) && r.width >= 200 && r.height >= 110 && !preview(v, r) && !feed(v, r) }

  /** 播放器的外壳：从视频往上，和画面差不多大的最外层。 */
  function shell(v, r) {
    var top = null;
    for (var i = 0, e = v.parentElement; e && e !== document.body && e !== document.documentElement && i < 8; i++, e = e.parentElement) {
      var q = e.getBoundingClientRect(); if (q.width > r.width * 1.05 + 4 || q.height > r.height * 1.35 + 4) break; top = e;
    }
    return top;
  }
  /** 外壳里除了视频以外的那些（网站的按钮、遮罩）；字幕、弹幕留着。 */
  function extras(box, v, host) {
    var out = [];
    (function walk(e) {
      for (var c = e.firstElementChild; c; c = c.nextElementSibling) {
        if (c === host || c === v || /^(STYLE|SCRIPT|LINK|SOURCE)$/.test(c.tagName)) continue;
        if (KEEP.test(c.getAttribute('class') || '')) continue;
        if (c.contains(v) || c.querySelector('[class*="subtitle"],[class*="caption"],[class*="text-track"],[class*="danmaku"],[class*="danmu"]')) walk(c); else out.push(c);
      }
    })(box);
    return out;
  }
  /** 这些里面有没有正露着的字对得上。藏它们用的是 filter，不影响这里看它们自己露没露。 */
  function says(list, re) {
    for (var i = 0, seen = 0; i < list.length; i++) {
      var w = document.createTreeWalker(list[i], 4), n;
      while ((n = w.nextNode()) && seen++ < 400) {
        var s = n.nodeValue; if (!s || s.length > 80 || !re.test(s)) continue;
        for (var e = n.parentElement, ok = true; e; e = e.parentElement) { var c = getComputedStyle(e); if (c.display === 'none' || c.visibility === 'hidden' || +c.opacity < .1) { ok = false; break } if (e === list[i]) break }
        if (!ok) continue;
        var q = n.parentElement.getBoundingClientRect(); if (q.width > 4 && q.height > 4) return true;
      }
    }
    return false;
  }

  // ---- 画出来的那一层 ----
  var CSS = ':host{all:initial}*{box-sizing:border-box;-webkit-tap-highlight-color:transparent;user-select:none;-webkit-user-select:none}' +
    '#r{position:absolute;left:0;top:0;transform-origin:0 0;overflow:hidden;color:#ece7e1;font:13px/1.4 system-ui,sans-serif;font-variant-numeric:tabular-nums;contain:strict}' +
    'button{all:unset;cursor:pointer;display:flex;align-items:center;justify-content:center;touch-action:manipulation;transition:transform 180ms cubic-bezier(.2,0,0,1)}button:active{transform:scale(.93)}svg{display:block;fill:none;stroke:currentColor;stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round}.fill{fill:currentColor;stroke:none}' +
    '#g{position:absolute;inset:0;touch-action:pan-y pinch-zoom}' +
    '#c{position:absolute;inset:0;opacity:0;visibility:hidden;pointer-events:none;transition:opacity 220ms cubic-bezier(.2,0,0,1),visibility 0s 220ms}.ui #c{opacity:1;visibility:visible;transition:opacity 220ms cubic-bezier(.2,0,0,1)}.ui #c button,.ui #b{pointer-events:auto}' +
    '#s{position:absolute;left:0;right:0;bottom:0;height:min(50%,120px);background:linear-gradient(transparent,rgba(10,11,14,.68))}' +
    '#m{position:absolute;left:50%;top:50%;width:54px;height:54px;margin:-27px;border-radius:50%;background:rgba(26,29,35,.6)}.seek #m,.wait #m{opacity:0;transition:opacity 160ms}' +
    '#l{position:absolute;left:12px;right:12px;bottom:6px}#w{display:flex;align-items:center;gap:8px}#t{margin-right:auto;white-space:nowrap}' +
    '.k{height:34px;min-width:38px;padding:0 10px;border-radius:17px;background:rgba(26,29,35,.6);box-sizing:border-box}[hidden]{display:none!important}' +
    '#b{position:relative;height:28px;touch-action:pan-y;cursor:pointer}#b i{position:absolute;left:0;top:12px;height:3px;border-radius:3px;background:rgba(236,231,225,.24);transition:height 160ms,top 160ms}#b i:first-child{right:0}#b #p{background:#e9b48e}#b u{position:absolute;top:13.5px;width:12px;height:12px;margin:-6px;border-radius:50%;background:#e9b48e;box-shadow:0 0 0 4px rgba(233,180,142,.18);transition:transform 160ms}#b.d i{height:5px;top:11px}#b.d u{transform:scale(1.25)}' +
    '#n{position:absolute;left:0;bottom:0;height:2px;background:#e9b48e;opacity:.85;transition:opacity 220ms}.ui #n{opacity:0}' +
    '#v{position:absolute;right:12px;bottom:46px;padding:5px;border-radius:14px;background:#262a32;display:none;max-width:calc(100% - 24px);overflow:auto;scrollbar-width:none}#v.on{display:flex}#v button{flex:none;height:34px;padding:0 10px;border-radius:9px}#v .on{background:rgba(233,180,142,.12);color:#e9b48e}' +
    '#h,#x{position:absolute;left:50%;background:rgba(26,29,35,.7);pointer-events:none;opacity:0;text-align:center;white-space:nowrap}' +
    '#h{top:50%;min-width:120px;padding:8px 14px;border-radius:14px;transform:translate(-50%,-50%) scale(.9);transition:opacity 160ms,transform 200ms cubic-bezier(.05,.7,.1,1)}#h b{display:block;font:500 20px/1.35 serif;color:#e9b48e}.seek #h{opacity:1;transform:translate(-50%,-50%)}' +
    '#x{top:12px;padding:5px 11px;border-radius:12px;color:#e9b48e;font-size:12px;transform:translate(-50%,-6px);transition:opacity 160ms,transform 220ms cubic-bezier(.05,.7,.1,1)}.fast #x{opacity:1;transform:translate(-50%,0)}' +
    '.q{position:absolute;top:0;bottom:0;left:0;width:36%;display:grid;place-items:center;background:rgba(236,231,225,.12);border-radius:0 50% 50% 0/0 100% 100% 0;opacity:0;pointer-events:none}.q+.q{left:auto;right:0;border-radius:50% 0 0 50%/100% 0 0 100%}' +
    '#o{position:absolute;left:50%;top:50%;width:30px;height:30px;margin:-15px;border-radius:50%;border:2.5px solid rgba(233,180,142,.25);border-top-color:#e9b48e;opacity:0;pointer-events:none}.wait #o{opacity:1;animation:o 900ms linear infinite}@keyframes o{to{transform:rotate(360deg)}}';
  var sheet = null;
  function el(tag, id, into, text) { var e = document.createElement(tag); if (id) e.id = id; if (text) e.textContent = text; if (into) into.appendChild(e); return e }
  function icon(into, d, size, fill) {
    while (into.firstChild) into.removeChild(into.firstChild);
    var NS = 'http://www.w3.org/2000/svg', s = document.createElementNS(NS, 'svg'), p = document.createElementNS(NS, 'path');
    s.setAttribute('viewBox', '0 0 24 24'); s.setAttribute('width', size); s.setAttribute('height', size); if (fill) s.setAttribute('class', 'fill'); p.setAttribute('d', d); s.appendChild(p); into.appendChild(s);
  }
  var PLAY = 'M8 5.500v13l11-6.500z', PAUSE = 'M7 5h3.600v14H7zM13.400 5H17v14h-3.600z';
  function rt(r) { return (r === 1 ? '1.0' : String(Math.round(r * 100) / 100)) + '×' }

  function Face(v) {
    var F = this, host = document.createElement('div'), sh = host.attachShadow({ mode: 'closed' });
    if (!sheet) { sheet = new CSSStyleSheet(); sheet.replaceSync(CSS) }
    sh.adoptedStyleSheets = [sheet];
    host.style.cssText = 'position:absolute!important;left:0;top:0;width:0;height:0;margin:0!important;padding:0!important;border:0!important;z-index:2147483000!important;display:block!important;pointer-events:auto!important;transform:none;float:none';
    var r = el('div', 'r', sh), g = el('div', 'g', r), q1 = el('div', '', r, '−10 秒'), q2 = el('div', '', r, '+10 秒');
    q1.className = q2.className = 'q';
    var h = el('div', 'h', r), hb = el('b', '', h), hs = el('span', '', h); el('div', 'x', r, '▶▶ 2 倍速'); el('div', 'o', r);
    var n = el('div', 'n', r), c = el('div', 'c', r); el('div', 's', c);
    var m = el('button', 'm', c), l = el('div', 'l', c), b = el('div', 'b', l), bg = el('i', '', b), bb = el('i', '', b), bp = el('i', 'p', b), bk = el('u', '', b), w = el('div', 'w', l), t = el('span', 't', w);
    var mu = el('button', '', w), ra = el('button', 'ra', w), big = el('button', 'big', w), menu = el('div', 'v', c); void bg;
    mu.className = ra.className = big.className = 'k'; mu.setAttribute('aria-label', '打开声音'); m.setAttribute('aria-label', '播放或暂停'); ra.setAttribute('aria-label', '倍速'); big.setAttribute('aria-label', '全屏');
    icon(mu, 'M4.500 9.500v5h3l4.500 4v-13l-4.500 4zM16 9.500l5 5M21 9.500l-5 5', 17); icon(big, 'M13.500 5H19v5.500M10.500 19H5v-5.500M19 5l-5.800 5.800M5 19l5.800-5.800', 17);
    big.hidden = !document.fullscreenEnabled;
    [2, 1.5, 1.25, 1, .75].forEach(function (x) { var o = el('button', '', menu, rt(x)); o.__r = x });
    el('button', '', menu, '网页按钮').__r = 0;

    var pre = null, hideT = 0, waitT = 0, icn = null, hid = [], box = null, sized = '', native = v.controls, scrubAt = 0;
    F.v = v; F.host = host;
    function cls(k, on) { r.classList.toggle(k, on) }
    function ui(on) { cls('ui', on); clearTimeout(hideT); if (on) { draw(); hideT = setTimeout(function () { ui(v.paused || pre !== null || menu.classList.contains('on')) }, 2600) } else menu.classList.remove('on') }
    function draw() {
      var d = dur(v), x = pre === null ? v.currentTime : pre, f = (d ? clamp(x / d, 0, 1) * 100 : 0) + '%', e = 0;
      bp.style.width = bk.style.left = n.style.width = f; b.style.visibility = d ? '' : 'hidden';
      for (var i = 0; i < v.buffered.length; i++) if (v.buffered.start(i) <= x + 1) e = v.buffered.end(i);
      bb.style.width = (d ? clamp(e / d, 0, 1) * 100 : 0) + '%';
      t.textContent = d ? fmt(x) + ' / ' + fmt(d) : '直播'; ra.textContent = rt(hold ? hold : v.playbackRate); mu.hidden = !(v.muted || v.volume === 0);
      var p = v.paused; if (p !== icn) { icn = p; icon(m, p ? PLAY : PAUSE, 24, true) }
    }
    /** 贴在视频上：挂在外壳里跟着滚，差多少补多少。 */
    F.place = function () {
      var a = v.getBoundingClientRect(), z = TOP ? Math.max(1, innerWidth / (screen.width || innerWidth)) : 1;
      if (!a.width) return; if (z < 1.15) z = 1;
      var k = host.getBoundingClientRect(), x = (parseFloat(host.style.left) || 0) + a.left - k.left, y = (parseFloat(host.style.top) || 0) + a.top - k.top;
      if (Math.abs(a.left - k.left) > .5 || Math.abs(a.top - k.top) > .5) { host.style.left = x + 'px'; host.style.top = y + 'px' }
      var s = a.width + ',' + a.height + ',' + z; if (s === sized) return; sized = s;
      host.style.width = a.width + 'px'; host.style.height = a.height + 'px';
      r.style.width = a.width / z + 'px'; r.style.height = a.height / z + 'px'; r.style.transform = z > 1 ? 'scale(' + z + ')' : '';
    };
    function hide(list) { list.forEach(function (e) { if (hid.indexOf(e) < 0) { hid.push(e); e.__af = e.style.getPropertyValue('filter'); e.style.setProperty('filter', 'opacity(0)', 'important') } }) }
    function back() { hid.forEach(function (e) { e.style.removeProperty('filter'); if (e.__af) e.style.setProperty('filter', e.__af) }); hid = [] }
    /** 有没有该让给网站的：片头广告、要登录要买的提示。 */
    F.yields = function () { var list = box ? extras(box, v, host) : []; return says(list, AD) || (v.paused && pre === null && says(list, ASK)) };
    F.on = function () {
      var a = v.getBoundingClientRect(); box = shell(v, a);
      (box || v.parentElement).appendChild(host); if (v.controls) { native = v.__afC = true; v.controls = false }
      if (box) hide(extras(box, v, host)); sized = ''; F.place(); ui(true); F.shown = true;
    };
    F.out = function () { F.shown = false; clearTimeout(hideT); clearTimeout(waitT); if (hold) fast(false); pre = null; cls('seek', false); back(); host.remove(); if (native) { v.controls = true; v.__afC = false } };
    F.tick = function () { if (!host.isConnected) { F.on(); return } if (v.controls) { native = v.__afC = true; v.controls = false } if (box) hide(extras(box, v, host)); F.place(); draw() };
    F.see = function (on) { host.style.setProperty('display', on ? 'block' : 'none', 'important'); if (on) { F.place(); ui(true) } };

    // ---- 手势 ----
    var hold = 0, rate = 1, t0 = 0, st = null, tapAt = 0, tapX = 0, one = 0, drag = false;
    function at(e) { var k = v.getBoundingClientRect(); return [(e.clientX - k.left) / k.width, e.clientX, e.clientY] }
    function aim(x) {
      pre = clamp(x, 0, dur(v)); cls('seek', true); hb.textContent = fmt(pre); var d = Math.round(pre - t0); hs.textContent = (d < 0 ? '−' : '+') + Math.abs(d) + ' 秒 · 共 ' + fmt(dur(v)); draw();
      // 已经下好的那截，画面跟着手指走
      var now = Date.now(); if (now - scrubAt < 150) return;
      for (var i = 0; i < v.buffered.length; i++) if (pre >= v.buffered.start(i) && pre < v.buffered.end(i) - .2) { scrubAt = now; v.currentTime = pre; break }
    }
    function land(keep) { if (pre !== null) v.currentTime = keep ? pre : t0; pre = null; cls('seek', false); ui(true) }
    function fast(on) { if (on) { hold = 2; rate = v.playbackRate; v.playbackRate = 2; if (v.paused) go(v); ui(false); try { navigator.vibrate(8) } catch (e) { } } else { hold = 0; v.playbackRate = rate } cls('fast', on) }
    function flip() { if (v.paused) go(v); else v.pause() }
    g.addEventListener('pointerdown', function (e) {
      if (!e.isPrimary) return; var a = at(e); st = { f: a[0], x: a[1], y: a[2], m: '' }; t0 = v.currentTime; try { g.setPointerCapture(e.pointerId) } catch (_) { }
      st.h = setTimeout(function () { if (st && !st.m) { st.m = 'hold'; N.hold++; fast(true) } }, LONG);
    });
    g.addEventListener('pointermove', function (e) {
      if (!st || !e.isPrimary || st.m === 'hold') return; var dx = e.clientX - st.x, dy = e.clientY - st.y;
      if (!st.m) { if (Math.hypot(dx, dy) < 10) return; clearTimeout(st.h); st.m = Math.abs(dx) > Math.abs(dy) && dur(v) > 0 ? 'seek' : 'no'; if (st.m === 'seek') N.seek++ }
      if (st.m === 'seek') aim(t0 + dx / v.getBoundingClientRect().width * SWEEP);
    });
    function end(e) {
      if (!st || !e.isPrimary) return; var s = st; st = null; clearTimeout(s.h);
      if (s.m === 'hold') return fast(false);
      if (s.m === 'seek') return land(true);
      if (s.m || e.type === 'pointercancel') return;
      N.tap++; var f = at(e)[0], now = Date.now();
      if (now - tapAt < DT && Math.abs(e.clientX - tapX) < 60) {
        clearTimeout(one); tapAt = 0; var d = dur(v);
        if (d > 0 && (f < 1 / 3 || f > 2 / 3)) { v.currentTime = clamp(v.currentTime + (f < .5 ? -10 : 10), 0, d); draw(); (f < .5 ? q1 : q2).animate([{ opacity: 0 }, { opacity: 1, offset: .15 }, { opacity: 1, offset: .7 }, { opacity: 0 }], 520) } else flip();
      } else { tapAt = now; tapX = e.clientX; one = setTimeout(function () { if (menu.classList.contains('on')) menu.classList.remove('on'); else ui(!r.classList.contains('ui')) }, DT) }
    }
    g.addEventListener('pointerup', end); g.addEventListener('pointercancel', end);
    function bar(e) { var k = b.getBoundingClientRect(); aim(clamp((e.clientX - k.left) / k.width, 0, 1) * dur(v)) }
    b.addEventListener('pointerdown', function (e) { if (!dur(v)) return; drag = true; t0 = v.currentTime; try { b.setPointerCapture(e.pointerId) } catch (_) { } b.classList.add('d'); N.seek++; bar(e) });
    b.addEventListener('pointermove', function (e) { if (drag) bar(e) });
    function drop(e) { if (!drag) return; drag = false; b.classList.remove('d'); land(e.type === 'pointerup') }
    b.addEventListener('pointerup', drop); b.addEventListener('pointercancel', drop);
    m.addEventListener('click', function () { flip(); ui(true) });
    mu.addEventListener('click', function () { v.muted = false; if (!v.volume) v.volume = 1; ui(true) });
    ra.addEventListener('click', function () { var on = menu.classList.toggle('on'); [].forEach.call(menu.children, function (o) { o.className = o.__r === v.playbackRate ? 'on' : '' }); menu.classList.toggle('on', on); ui(true) });
    menu.addEventListener('click', function (e) { var x = e.target.__r; if (x === undefined) return; menu.classList.remove('on'); if (!x) { off.add(v); drop1(); return } v.playbackRate = x; ui(true) });
    big.addEventListener('click', function () { var k = v.getBoundingClientRect(); window.__fgLast = { l: k.left, t: k.top, w: k.width, h: k.height }; var p = v.requestFullscreen ? v.requestFullscreen() : v.webkitRequestFullscreen(); if (p && p.catch) p.catch(function () { big.hidden = true }) });
    // 别传给网站：它的外壳点一下就暂停、滑一下就换集
    ['pointerdown', 'pointermove', 'pointerup', 'pointercancel', 'touchstart', 'touchmove', 'touchend', 'touchcancel', 'mousedown', 'mousemove', 'mouseup', 'click', 'dblclick', 'contextmenu'].forEach(function (k) { host.addEventListener(k, function (e) { e.stopPropagation(); if (k === 'contextmenu') e.preventDefault() }, { passive: k !== 'contextmenu' }) });

    F.note = function (k) {
      if (!F.shown) return;
      if (k === 'waiting' || k === 'seeking') { clearTimeout(waitT); waitT = setTimeout(function () { cls('wait', v.readyState < 3 && !v.ended) }, 300) }
      else if (k === 'playing' || k === 'canplay' || k === 'seeked' || k === 'error') { clearTimeout(waitT); cls('wait', false) }
      if (k === 'pause' && !v.seeking || k === 'ended') ui(true); if (k === 'play') ui(r.classList.contains('ui')); draw();
    };
  }

  // ---- 接手、让开 ----
  function drop1() { if (cur) { cur.out(); cur = null } }
  function take(v) {
    if (cur && cur.v === v || full()) return; var r = v.getBoundingClientRect();
    if (!fits(v, r)) return;
    if (cur) { var o = cur.v.getBoundingClientRect(); if (fits(cur.v, o) && !cur.v.paused && o.width * o.height > r.width * r.height) return; drop1() }
    cur = new Face(v); cur.on(); if (cur.yields()) cur.out();
  }
  function main() {
    var b = null, a = 0;
    document.querySelectorAll('video').forEach(function (v) { var r = v.getBoundingClientRect(), n = r.width * r.height; if (n > a) { a = n; b = v } });
    return b;
  }
  /** 每半秒看一眼：换了视频、网站又补了按钮、广告来了走了、位置变了。 */
  function tick() {
    if (!cur || document.hidden || full()) return; var v = cur.v;
    if (!fits(v, v.getBoundingClientRect())) { if (cur.shown) cur.out(); if (!v.isConnected || off.has(v)) cur = null; return }
    var y = cur.yields(); if (y) { if (cur.shown) cur.out() } else if (!cur.shown) cur.on(); else cur.tick();
  }
  setInterval(tick, 500);
  ['playing', 'play', 'pause', 'ended', 'waiting', 'seeking', 'seeked', 'canplay', 'timeupdate', 'volumechange', 'ratechange', 'progress', 'error', 'loadedmetadata'].forEach(function (k) {
    document.addEventListener(k, function (e) {
      var v = e.target; if (!v || v.tagName !== 'VIDEO') return;
      try { if (k === 'playing' || k === 'loadedmetadata' && v.controls) take(v); if (cur && cur.v === v) cur.note(k); if (io && preview(v)) io.observe(v) } catch (x) { window.__amorFace.err = String(x) }
    }, { capture: true, passive: true });
  });
  addEventListener('resize', function () { if (cur && cur.shown && !full()) cur.place() }, { passive: true });
  // 外壳不带定位时，里面自己滚的那一块会和它错开：滚的时候补上
  document.addEventListener('scroll', function (e) { if (cur && cur.shown && e.target !== document && !full()) cur.place() }, { capture: true, passive: true });
  // 滑出屏幕的小预览暂停，滑回来接着放
  var io = window.IntersectionObserver ? new IntersectionObserver(function (l) {
    l.forEach(function (x) {
      var v = x.target;
      if (!x.isIntersecting) { if (v.isConnected && !v.paused && v.muted && preview(v)) { v.__fgOff = 1; v.pause() } } else if (v.__fgOff) { v.__fgOff = 0; go(v) }
    });
  }) : null;
  // 全屏从哪里长出来：记着最近点到的那个视频在哪
  addEventListener('pointerdown', function (e) {
    var b = null, a = 0;
    document.querySelectorAll('video').forEach(function (v) { var r = v.getBoundingClientRect(); if (e.clientX >= r.left && e.clientX <= r.right && e.clientY >= r.top && e.clientY <= r.bottom && r.width * r.height > a) { a = r.width * r.height; b = r } });
    if (b) window.__fgLast = { l: b.left, t: b.top, w: b.width, h: b.height };
  }, { capture: true, passive: true });

  // ---- 全屏：报给 App，听 App 的 ----
  var fv = null, ft = 0, turned = false;
  function say() {
    if (!fv || !port) return; var b = 0, v = fv; for (var i = 0; i < v.buffered.length; i++) if (v.buffered.start(i) <= v.currentTime + 1) b = v.buffered.end(i);
    try { port.postMessage(JSON.stringify({ t: v.currentTime, d: dur(v), p: v.paused, r: v.playbackRate, b: b, vw: v.videoWidth, vh: v.videoHeight })) } catch (e) { }
  }
  /** 大屏上转九十度：系统不理会 App 要的方向，只好把画面自己转过去。 */
  function turn(on) {
    var e = full(); if (!e || !fv) return; turned = on;
    var W = innerWidth, H = innerHeight, k = (fv.videoWidth || 16) / (fv.videoHeight || 9), w = Math.min(W, H * k), h = w / k;
    e.style.setProperty('transition', 'rotate 420ms cubic-bezier(.2,0,0,1),scale 420ms cubic-bezier(.2,0,0,1)'); e.style.setProperty('rotate', on ? '90deg' : '0deg'); e.style.setProperty('scale', on ? String(Math.min(W / h, H / w)) : '1');
  }
  var spun = null;
  function onFull() {
    var e = full(); clearInterval(ft);
    if (spun && spun !== e) { ['transition', 'rotate', 'scale'].forEach(function (k) { spun.style.removeProperty(k) }); spun = null; turned = false }
    fv = !e || /^I?FRAME$/.test(e.tagName) ? null : e.tagName === 'VIDEO' ? e : e.querySelector('video') || (cur && cur.v) || main();
    if (cur && cur.shown) cur.see(!e);
    if (fv) { spun = e; say(); ft = setInterval(say, 250) } else if (!e && port) { try { port.postMessage('{"bye":1}') } catch (x) { } if (!cur) { var v = main(); if (v && !v.paused) take(v) } }
  }
  document.addEventListener('fullscreenchange', onFull);
  addEventListener('resize', function () { if (turned) turn(true) }, { passive: true });
  function op(k, x) {
    var v = fv; if (!v) return;
    if (k === 'toggle') { if (v.paused) go(v); else v.pause() } else if (k === 'seek') v.currentTime = x; else if (k === 'by') v.currentTime = clamp(v.currentTime + x, 0, v.duration || 1e9);
    else if (k === 'rate') v.playbackRate = x; else if (k === 'hold') { if (x) { last = v.playbackRate; v.playbackRate = 2; if (v.paused) go(v) } else v.playbackRate = last || 1 } else if (k === 'turn') turn(!!x);
    say();
  }
  if (port) port.onmessage = function (e) { var a = String(e.data).split(' '); op(a[0], +a[1] || 0) };
  window.__amorFace = { op: op, state: function () { return cur ? { shown: !!cur.shown } : null } };
  // 来晚了（不支持一开始就塞的老内核）：已经在放的也接
  var late = document.readyState !== 'loading' && main(); if (late && !late.paused) take(late);
})();
