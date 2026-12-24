/*
 * 内置浏览器：网页视频多线加速 + 视频诊断的取数（VideoDiag.kt 在网页一开始就塞进每一个页面和内嵌窗口）。
 * 加速只管点播的 m3u8：看见播放列表就提前取后面几段；播放器急着要的那段先一条线下 250ms 量出单线多快，再把剩下的用 Range 切块一起下。
 * 直播、按字节切的列表、播放器自己带了请求头的分段一律不碰；任何一步不成都退回网页自己原来的请求。
 * 网速本来就满时多开线只会互相抢（首帧 3.3 秒变 16.7 秒），所以多线的总速度没比单线快三成就只开一条。
 */
(function () {
  if (window.__amorV || !window.fetch || !window.XMLHttpRequest || !window.ReadableStream) return;
  var MAX = 5, WINDOW = 60, CAP = 64 * 1048576;
  var X = XMLHttpRequest.prototype, xo = X.open, xs = X.send, xa = X.abort, F = window.fetch;
  var now = function () { return performance.now() };
  var segs = new Map(), lists = [], kids = new Set(), hot = 0, held = 0, blind = false, bad = {}, noRange = {}, multi = false, cap = MAX;
  var conns = 0, one = 0, many = 0, tap = 0, probe = null;
  var D = window.__amorV = { on: window.__amorBoost !== 0, kind: '', list: 0, seg0: 0, ttfb: 0, seg1: 0, frame: 0, t0: 0, br: 0, stalls: 0, stallMs: 0, seekMs: 0, no: '', hit: 0, wait: 0, direct: 0, split: 0, err: [] };

  function abs(u, b) { try { return new URL(u, b).href } catch (e) { return '' } }
  function host(u) { try { return new URL(u).host } catch (e) { return '' } }
  function oops(s) { if (D.err.length < 8) D.err.push(String(s && (s.message || s.name) || s).slice(0, 60)) }
  function fresh(kind) { D.kind = kind; D.list = now(); D.seg0 = D.ttfb = D.seg1 = D.frame = D.t0 = D.br = D.stalls = D.stallMs = D.seekMs = 0; base = null; stall = 0 }

  // ---- 主视频：不是静音循环的里面最大的那个 ----
  function main() {
    var b = null, a = -1;
    document.querySelectorAll('video').forEach(function (v) { var n = v.clientWidth * v.clientHeight; if (v.muted && v.loop) n = 0; if (n > a) { a = n; b = v } });
    return b;
  }
  function ahead(v) {
    if (!v) return 0;
    for (var t = v.currentTime, i = 0; i < v.buffered.length; i++) if (v.buffered.start(i) <= t + .3 && v.buffered.end(i) > t) return v.buffered.end(i) - t;
    return 0;
  }
  function low() { return ahead(main()) < 8 }

  // ---- 播放列表 ----
  function plan(text, url, cred) {
    if (text.slice(0, 7) !== '#EXTM3U') return;
    if (text.indexOf('#EXT-X-STREAM-INF') >= 0) {
      multi = text.split('#EXT-X-STREAM-INF').length > 2;
      text.split(/\r?\n/).forEach(function (s) { var m = /URI="([^"]+)"/.exec(s); if (m) kids.add(abs(m[1], url)); else if (s && s[0] !== '#') kids.add(abs(s, url)) });
      if (!D.list || D.frame) fresh('hls');
      return;
    }
    var live = text.indexOf('#EXT-X-ENDLIST') < 0, br = text.indexOf('#EXT-X-BYTERANGE') >= 0, seen = lists.some(function (L) { return L.url === url });
    if (!D.list || (D.frame && !seen && !kids.has(url))) fresh('hls');
    D.kind = live ? 'live' : br ? 'range' : 'hls';
    if (live || br || seen) return;
    var L = [], extra = [], dur = 0;
    text.split(/\r?\n/).forEach(function (s) {
      var m;
      if (m = /^#EXTINF:([\d.]+)/.exec(s)) dur = +m[1];
      else if (m = /^#EXT-X-(?:KEY|MAP):.*URI="([^"]+)"/.exec(s)) { var k = abs(m[1], url); if (/^http/.test(k) && extra.indexOf(k) < 0) extra.push(k) }
      else if (s && s[0] !== '#') { var u = abs(s, url); if (/^http/.test(u)) L.push({ u: u, d: dur, i: L.length, L: L, st: 0, cred: cred }) }
    });
    if (!L.length) return;
    L.url = url; L.at = 0; L.last = now(); lists.push(L);
    L.forEach(function (s) { if (!segs.has(s.u)) segs.set(s.u, s) });
    if (!probe) probe = F.call(window, URL.createObjectURL(new Blob(['1']))).then(function (r) { return r.text() });   // 有的网站不许读 blob:，那就不接手
    probe.catch(function () { if (!D.no) { D.no = 'blob'; D.set(false); oops('blob') } });
    if (!D.on) return;
    extra.slice(0, 2).forEach(function (u) { if (!segs.has(u)) { var s = { u: u, d: 0, i: -1, L: L, st: 0, cred: cred, keep: 1 }; segs.set(u, s); get(s) } });
    fill(L);
  }

  // ---- 量速度：同时 1 条、3 条以上时各是多快（字节 / 毫秒）----
  // 只算真有字节在走的那段时间。原来每 250ms 看一次总量，小段（360P 一段一两百 KB）没等看就下完了，单线量低、多线永远量不到
  var tries = 0, at = 0, sum = { a: [0, 0], b: [0, 0], c: [0, 0] };
  function add(k, n, t) { var x = sum[k]; x[0] += n; x[1] += t; if (x[1] > 4000) { x[0] /= 2; x[1] /= 2 } }
  function tick(n) {
    var t = now(), d = t - at; at = t;
    if (!conns || d > 3000) return;
    add('c', n, d); if (conns === 1) add('a', n, d); else if (conns > 2) add('b', n, d);
    if (sum.a[1] > 120) one = sum.a[0] / sum.a[1];
    if (sum.b[1] > 120) many = sum.b[0] / sum.b[1];
    // 小段只能靠多取几段来试；试出来没更快，就只留最急的，别互相抢
    if (blind && !tries && one && many && sum.b[1] > 1200 && !gain()) { tries = 1; lists.forEach(function (L) { var k = 0; L.forEach(function (s) { if (s.st === 1 && k++ > 1 && !s.want) s.ac.abort() }) }) }
  }
  function speed() { return sum.c[1] > 120 ? sum.c[0] / sum.c[1] : 0 }
  function full() { return one && many && !gain() }
  function gain() { return one && many > one * 1.3 }
  // 没更快也留两条接力：这条快下完时才去要下一条，省掉等对方回话的几百毫秒，又不分走它的速度。存得多了偶尔开三条再量一次，网况会变
  function limit() { return Math.min(cap, gain() ? MAX : one && many ? (ahead(main()) > 20 ? 3 : 2) : !D.seg1 || (low() && !blind) ? 1 : 3) }

  // ---- 取一段 ----
  function get(s) {
    if (s.st) return s.p;
    s.st = 1; hot++; s.ac = new AbortController(); s.n = 0; s.N = 0; s.free = 0;
    var t = now();
    if (s.i >= 0 && !D.seg0) D.seg0 = t;
    s.p = load(s, t).then(function (b) {
      note(s, t, b.byteLength); s.st = 2; s.b = b; held += b.byteLength; hot--; fill(s.L); return b;
    }, function (e) {
      hot--; s.st = 0; s.p = null;
      if (!s.ac.signal.aborted) { var h = host(s.u); bad[h] = (bad[h] || 0) + (e === 'long' ? 9 : 1); if (hot) cap = 1; oops(e) }
      fill(s.L); throw e;
    });
    s.p.catch(function () { });
    return s.p;
  }
  function note(s, t, n) { if (s.i < 0) return; if (!D.seg1) D.seg1 = now(); if (s.d) { var v = n * 8 / s.d; D.br = D.br ? D.br * .8 + v * .2 : v } }
  function req(s, range, sig) {
    var o = { credentials: s.cred ? 'include' : 'same-origin', signal: sig || s.ac.signal };
    // 同一个网址同时要好几块，不绕开缓存会被内核排成一个一个来
    if (range) { o.headers = { Range: range }; o.cache = 'no-store' }
    return F.call(window, s.u, o);
  }
  // 从 pos 读到 end()；end() 是 Infinity 就一直读到对方说完，长度对不上就报错（压缩过的会比报的长）
  function pump(s, rd, buf, pos, end) {
    var p = pos, me = { pos: pos, done: 0 };
    tick(0); conns++;
    var body = 0;
    function out() { tick(0); conns--; me.done = 1; rd.cancel().catch(function () { }) }
    function step() {
      return rd.read().then(function (x) {
        var z = end();
        if (x.done) { if (p < Math.min(z, buf.length)) throw 'short'; return }
        if (z === Infinity && p + x.value.length > buf.length) throw 'long';
        var n = Math.min(x.value.length, Math.min(z, buf.length) - p);
        if (n > 0) { buf.set(n < x.value.length ? x.value.subarray(0, n) : x.value, p); p += n; tick(body++ ? n : 0); s.n += n; me.pos = p }
        if (p < z) return step();
      });
    }
    me.p = step().then(out, function (e) { out(); throw e });
    return me;
  }
  function load(s, t) {
    return req(s).then(function (q) {
      if (!q.ok) throw q.status;
      var first = now(), h = host(s.u), N = +q.headers.get('content-length') || 0;
      if (s.i >= 0 && !D.ttfb) D.ttfb = first;
      if (!N || !q.body || q.headers.get('content-encoding')) return q.arrayBuffer();
      s.N = N; if (N < 3e5) blind = true;
      var buf = new Uint8Array(N), end = Infinity, m = pump(s, q.body.getReader(), buf, 0, function () { return end });
      function whole() { return buf.buffer }
      // 急的那段已经在来了，后面的可以排上；网速已满时卡着点排，等对方回话的工夫正好把急的下完，不分它的速度
      if (s.want || full()) setTimeout(function () { s.free = 1; fill(s.L) }, full() ? Math.max(0, N / one - (first - t)) : 0);
      if (noRange[h] || cap < 2 || N < 1e5 || (N % 188 && N % 16)) return m.p.then(whole);
      return Promise.race([m.p, new Promise(function (k) { setTimeout(k, gain() ? 0 : 250) })]).then(function () {
        var left = N - m.pos, room = MAX + 1 - conns, v = gain() ? one : m.pos / 250, parts = [], pc = new AbortController();
        if (s.i >= 0 && (s.want || s.i === s.L.at) && low() && room > 0 && !full() && left > 6e4 && left / Math.max(v, 1) > 2 * (first - t)) {
          var P = Math.min(4, room + 1), w = Math.ceil(left / P), a = m.pos + w;
          end = a; D.split++;
          s.ac.signal.addEventListener('abort', function () { pc.abort() });
          for (; a < N; a += w) parts.push(part(s, buf, a, Math.min(N, a + w), pc.signal));
        }
        // 切块不成：第一条还没到头就让它一条下完，已经停了才重下
        var rest = Promise.all(parts).catch(function (e) {
          if (s.ac.signal.aborted) throw e;
          noRange[h] = 1; blind = true; pc.abort(); oops(e);
          if (!m.done) { end = Infinity; return }
          return req(s, null).then(function (q) { if (!q.ok) throw q.status; return pump(s, q.body.getReader(), buf, 0, function () { return Infinity }).p });
        });
        return Promise.all([m.p, rest]).then(whole);
      });
    });
  }
  function part(s, buf, a, z, sig) {
    return req(s, 'bytes=' + a + '-' + (z - 1), sig).then(function (q) {
      if (q.status !== 206 || +q.headers.get('content-length') !== z - a) throw 'range ' + q.status;
      return pump(s, q.body.getReader(), buf, a, function () { return z }).p;
    });
  }

  // ---- 往后备着：还没开始播只备头两段，播起来往后备 60 秒 ----
  function drop(s) { if (s.st === 2) { held -= s.b.byteLength; s.b = null; s.p = null; s.st = 0 } else if (s.st === 1 && !s.want) s.ac.abort() }
  function fill(L) {
    if (!L || L.at == null || !D.on) return;
    var i, s, sec = 0, far = L.at, v = main(), started = !v || !v.paused || D.frame;
    for (i = L.at; i < L.length && i < L.at + 20; i++) { if (started ? sec >= WINDOW : i >= L.at + 2) break; sec += L[i].d || 4; far = i }
    for (i = 0; i < L.length; i++) { s = L[i]; if (s.st && (i < L.at - 1 || i > far)) drop(s) }
    var relay = full() && ahead(v) <= 20;
    if (!gain() && L.some(function (x) { return x.st === 1 && !x.free && (x.want || relay) })) return;
    for (i = L.at; i <= far && hot < limit() && held < CAP; i++) { s = L[i]; if (!s.st && !s.used && !(bad[host(s.u)] > 2)) get(s) }
  }
  // 播放器来要一段：手里有就给，正在下就等，没有就现下。不接手返回 null
  function serve(u) {
    var s = segs.get(u);
    if (!s || !D.on || bad[host(u)] > 2) return null;
    s.want = 1; s.L.last = now();
    if (s.i >= 0) {
      if (s.st === 2) D.hit++; else if (s.st === 1) D.wait++; else D.direct++;
      var jump = s.i < s.L.at || s.i > s.L.at + 1;
      s.L.at = s.i;
      if (jump) s.L.forEach(function (x) { x.used = 0; if (x !== s && x.st === 1 && x.i !== s.i + 1) x.ac.abort() });
      lists.forEach(function (L) { if (L !== s.L && now() - L.last > 20000) L.forEach(drop) });   // 换过清晰度，旧的那一档扔掉
    }
    var t = now(), p = s.st === 2 ? Promise.resolve(s.b) : get(s);
    fill(s.L);
    return p.then(function (b) { return probe.then(function () { return b }) }).then(function (b) {
      s.want = 0;
      // 有几档清晰度时按真实的总速度交货，不让播放器以为网速没有上限、一口气跳到最高档
      var w = multi && s.i > 2 && !low() && speed() ? Math.min(1500, b.byteLength / speed() - (now() - t)) : 0;
      if (!s.keep) { s.used = 1; setTimeout(function () { drop(s); fill(s.L) }, Math.max(0, w) + 50) }
      return w > 0 ? new Promise(function (r) { setTimeout(function () { r(b) }, w) }) : b;
    }, function (e) { s.want = 0; throw e });
  }

  // ---- 接住网页的请求。都用 Proxy 包，名字、toString 和原来一样 ----
  function wrap(f, g) { return new Proxy(f, { apply: function (T, me, a) { return g(me, a) } }) }
  // 播放器一收到列表当场就去要第一段，必须赶在它前面登记，所以监听在对象一造出来就挂上
  window.XMLHttpRequest = new Proxy(window.XMLHttpRequest, {
    construct: function (T, g, N) {
      var x = Reflect.construct(T, g, N);
      x.addEventListener('readystatechange', function () {
        var a = x.__a;
        if (x.readyState !== 4 || !a || a.seen || x.status !== 200 || !/m3u8/i.test(a.u)) return;
        a.seen = 1;
        try { if (x.responseType === '' || x.responseType === 'text') plan(x.responseText, x.responseURL || a.u, x.withCredentials) } catch (e) { oops(e) }
      });
      return x;
    }
  });
  function keep(x, a) { Object.defineProperty(x, '__a', { value: a, configurable: true, enumerable: false }) }
  X.open = wrap(xo, function (x, g) { keep(x, { m: String(g[0]).toUpperCase(), u: abs(g[1], document.baseURI), as: g.length < 3 || g[2] !== false, h: 0 }); return Reflect.apply(xo, x, g) });
  X.setRequestHeader = wrap(X.setRequestHeader, (function (f) { return function (x, g) { if (x.__a) x.__a.h++; return Reflect.apply(f, x, g) } })(X.setRequestHeader));
  X.abort = wrap(xa, function (x, g) { if (x.__a) x.__a.gone = 1; return Reflect.apply(xa, x, g) });
  X.send = wrap(xs, function (x, g) {
    var a = x.__a, s = a && a.m === 'GET' && a.as && segs.get(a.u);
    if (!s) return Reflect.apply(xs, x, g);
    var p = a.h ? null : serve(a.u);
    if (!p) { watch(x, s); return Reflect.apply(xs, x, g) }
    // 等的时候隔一会儿报一次进度：播放器（hls.js）10 秒没见第一个字节就当超时
    var tick = setInterval(function () {
      if (a.gone || x.__a !== a) return clearInterval(tick);
      if (!s.n) return;
      try {
        if (!a.told) {
          a.told = 1;
          Object.defineProperty(x, 'readyState', { configurable: true, value: 3 }); Object.defineProperty(x, 'status', { configurable: true, value: 200 });
          x.dispatchEvent(new Event('readystatechange'));
          delete x.readyState; delete x.status;
        }
        x.dispatchEvent(new ProgressEvent('progress', { lengthComputable: s.N > 0, loaded: s.n, total: s.N }));
      } catch (e) { delete x.readyState; delete x.status }
    }, 400);
    p.then(function (b) {
      clearInterval(tick);
      if (a.gone || x.__a !== a) return;
      var o = URL.createObjectURL(new Blob([b])), type = x.responseType;
      xo.call(x, 'GET', o, true); x.responseType = type;
      Object.defineProperty(x, 'responseURL', { configurable: true, value: a.u });
      x.addEventListener('loadend', function () { URL.revokeObjectURL(o); delete x.responseURL }, { once: true });
      xs.call(x);
    }, function () { clearInterval(tick); if (!a.gone && x.__a === a) Reflect.apply(xs, x, g) });
  });
  // 没接手的分段：只看它多快
  function watch(x, s) {
    var t = now(), n = 0, on = 0;
    if (s.i < 0) return;
    if (!D.seg0) D.seg0 = t;
    x.addEventListener('progress', function (e) { if (!on) { on = 1; tick(0); conns++; if (!D.ttfb) D.ttfb = now(); n = e.loaded } if (e.loaded > n) { tick(e.loaded - n); n = e.loaded } });
    x.addEventListener('loadend', function () { if (on) { tick(0); conns-- } if (n && x.status === 200) note(s, t, n) }, { once: true });
  }
  window.fetch = wrap(F, function (me, g) {
    var q = g[0], o = g[1], str = typeof q === 'string', u = str ? abs(q, document.baseURI) : q && q.url || String(q), m = (o && o.method || !str && q && q.method || 'GET').toUpperCase();
    if (m === 'GET' && str && segs.has(u) && !(o && o.headers)) {
      var p = serve(u), sig = o && o.signal;
      if (p) return new Promise(function (ok, no) {
        function quit() { no(sig.reason || new DOMException('Aborted', 'AbortError')) }
        if (sig) { if (sig.aborted) return quit(); sig.addEventListener('abort', quit, { once: true }) }
        p.then(function (b) { var r = new Response(b.slice(0), { status: 200, headers: { 'content-length': b.byteLength } }); Object.defineProperty(r, 'url', { value: u }); ok(r) },
          function () { Reflect.apply(F, me, g).then(ok, no) });
      });
    }
    var r = Reflect.apply(F, me, g);
    if (m !== 'GET' || !/m3u8/i.test(u)) return r;
    // 先登记再交给网页
    return r.then(function (z) { return z.ok ? z.clone().text().then(function (t) { try { plan(t, z.url || u, (o && o.credentials || !str && q.credentials) === 'include') } catch (e) { oops(e) } return z }, function () { return z }) : z });
  });

  // ---- 诊断：出画面、卡住、掉帧 ----
  var stall = 0, seekAt = 0, base = null, q0 = null, port = window.amorVideo, id = Math.random().toString(36).slice(2);
  function hi() { if (port) try { port.postMessage(JSON.stringify({ hi: 1, id: id })) } catch (e) { } }
  // 真点了一下（滑动不算）。最近二十下留着：播放器常在内嵌窗口里，点选集却是在外面那一层
  var px = 0, py = 0;
  D.taps = [];
  addEventListener('pointerdown', function (e) { px = e.clientX; py = e.clientY }, { capture: true, passive: true });
  addEventListener('pointerup', function (e) {
    if (!e.isTrusted || Math.abs(e.clientX - px) > 12 || Math.abs(e.clientY - py) > 12) return;
    tap = now(); D.taps.push(Math.round(performance.timeOrigin + tap)); if (D.taps.length > 20) D.taps.shift();
  }, { capture: true, passive: true });
  addEventListener('pageshow', function (e) { if (e.persisted && document.querySelector('video')) hi() });
  function on(n, f) { document.addEventListener(n, function (e) { var v = e.target; if (v && v.tagName === 'VIDEO' && !(v.muted && v.loop)) f(v) }, { capture: true, passive: true }) }
  on('loadstart', function (v) {
    hi();
    var s = v.currentSrc || v.src || '';
    if (/^http/.test(s)) fresh(/m3u8/i.test(s) ? 'native' : 'file'); else if (!D.list) fresh('mse');
  });
  on('loadedmetadata', function () { if (D.kind !== 'hls' && !D.ttfb) D.ttfb = now() });
  on('loadeddata', function () { if (D.kind !== 'hls' && !D.seg1) D.seg1 = now() });
  on('play', function () { hi(); lists.forEach(function (L) { if (now() - L.last < 600000) fill(L) }) });
  on('seeking', function () { if (D.frame) { if (stall) { D.stalls++; D.stallMs += now() - stall; stall = 0 } if (!seekAt) { seekAt = now(); q0 = quality(main()) } } });
  on('waiting', function (v) { if (D.frame && !v.seeking && !seekAt) stall = now() });
  on('playing', function (v) {
    if (v !== main()) return;
    if (seekAt) {
      D.seekMs = now() - seekAt; seekAt = 0;
      // 拖动落点前面那几帧本来就要扔，不算掉帧
      setTimeout(function () { var q = quality(v); if (q && q0 && base) { base[0] += q[0] - q0[0]; base[1] += q[1] - q0[1] } q0 = null }, 500);
    } else if (stall) { D.stalls++; D.stallMs += now() - stall; stall = 0 }
    if (D.frame) return;
    D.t0 = tap && tap > (D.last || 0) ? tap : 0;
    D.frame = D.last = now();
    if (v.requestVideoFrameCallback) v.requestVideoFrameCallback(function () { D.frame = now() });
    base = quality(v);
  });
  function quality(v) { var q = v && v.getVideoPlaybackQuality && v.getVideoPlaybackQuality(); return q ? [q.totalVideoFrames, q.droppedVideoFrames] : null }
  function snap() {
    var v = main(), q = v && base && v.getVideoPlaybackQuality(), T = performance.timeOrigin, wait = stall && v && !v.paused ? now() - stall : 0;
    function at(t) { return t ? Math.round(T + t) : 0 }
    return {
      id: id, kind: D.kind, on: D.on ? 1 : 0, no: D.no || '', area: v ? v.clientWidth * v.clientHeight : 0, playing: v && !v.paused ? 1 : 0, now: at(now()), nav: Math.round(T),
      t0: at(D.frame ? D.t0 : tap > (D.last || 0) ? tap : 0), list: at(D.list), seg0: at(D.seg0), ttfb: at(D.ttfb), seg1: at(D.seg1), frame: at(D.frame),
      br: Math.round(D.br), one: Math.round(one * 8000), many: Math.round(many * 8000), all: Math.round(speed() * 8000), ahead: +ahead(v).toFixed(1),
      stalls: D.stalls + (wait > 300 ? 1 : 0), stallMs: Math.round(D.stallMs + wait), seekMs: Math.round(D.seekMs), frames: q ? q.totalVideoFrames - base[0] : 0, drops: q ? q.droppedVideoFrames - base[1] : 0,
      w: v ? v.videoWidth : 0, h: v ? v.videoHeight : 0, hit: D.hit, wait: D.wait, direct: D.direct, split: D.split, conns: conns, held: held >> 20, err: D.err
    };
  }
  D.snap = snap;
  D.set = function (yes) { D.on = !!yes && !D.no; if (!D.on) lists.forEach(function (L) { L.forEach(drop) }); else lists.forEach(function (L) { if (now() - L.last < 60000) fill(L) }) };
  if (port) port.onmessage = function (e) { if (e.data === 'ask') port.postMessage(JSON.stringify(snap())); else if (e.data === 'on' || e.data === 'off') D.set(e.data === 'on') };
})();
