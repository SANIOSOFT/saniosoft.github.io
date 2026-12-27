(function () {
  if (window.__tv) return;
  var top = false; try { top = window.top === window; } catch (e) {}
  var W = function () { return innerWidth; }, H = function () { return innerHeight; };

  // ---------- video: runs in every frame ----------
  var host = window.tvHost, video = null, armed = 0, tried = null;
  function big(v) { var r = v.getBoundingClientRect(); return r.width >= W() * 0.3 && r.height > 100; }
  function tell(v) {
    if (!host) return;
    var d = isFinite(v.duration) ? v.duration : 0;
    host.postMessage(JSON.stringify({ c: v.currentTime || 0, d: d || 0, p: !v.paused && !v.ended, e: v.ended,
      f: !!document.fullscreenElement }));
  }
  function full(v) {
    if (document.fullscreenElement || !v.requestFullscreen) return;
    var p = v.requestFullscreen(); if (p && p.catch) p.catch(function () {});
  }
  function onMedia(e) {
    var v = e.target;
    if (!v || v.tagName !== 'VIDEO') return;
    if (e.type === 'playing' || e.type === 'volumechange') {
      if (v.paused || v.muted || !(big(v) || document.fullscreenElement)) return;
      video = v;
      // A film the viewer has left is not forced back to full screen.
      if (tried !== v.currentSrc) full(v);
    }
    if (v === video) tell(v);
  }
  ['playing', 'volumechange', 'pause', 'ended', 'seeked', 'timeupdate', 'durationchange'].forEach(function (t) {
    document.addEventListener(t, onMedia, true);
  });
  document.addEventListener('fullscreenchange', function () {
    if (video) { if (!document.fullscreenElement) tried = video.currentSrc; tell(video); }
  }, true);
  window.addEventListener('click', function (e) {
    if (!video || !video.isConnected || document.fullscreenElement) return;
    var r = video.getBoundingClientRect();
    if (e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom) return;
    if (Date.now() - armed < 2000) {
      e.preventDefault(); e.stopImmediatePropagation();
      armed = 0; if (video.paused) video.play(); full(video);
    } else if (!video.paused && tried !== video.currentSrc) full(video);
  }, true);
  function command(m) {
    if (!video) return;
    if (m === 'toggle') { if (video.paused) video.play(); else video.pause(); }
    else if (m === 'pause') video.pause();
    else if (m === 'arm') armed = Date.now();
    else if (m.indexOf('by:') === 0 || m.indexOf('to:') === 0) {
      var t = parseFloat(m.slice(3)) + (m[0] === 'b' ? video.currentTime : 0);
      if (isFinite(t)) video.currentTime = Math.max(0, isFinite(video.duration) ? Math.min(t, video.duration - 1) : t);
    }
  }
  if (host) host.onmessage = function (e) { command(String(e.data)); };
  window.__tv = { command: command };
  if (!top) return;

  // ---------- tiles: main page only ----------
  var SEL = 'a[href],button,input:not([type=hidden]),select,textarea,summary,video,iframe,[onclick],[contenteditable=true],' +
    '[role=button],[role=link],[role=tab],[role=menuitem],[role=option],[role=checkbox],[role=switch],[tabindex]:not([tabindex="-1"])';
  var cur = null, last = null, ring = null, hidden = false;

  function box(el) {
    var r = el.getBoundingClientRect();
    if (r.width < 6 || r.height < 6) { // links that wrap only a floating poster have no size of their own
      var i = el.querySelector && el.querySelector('img,picture,svg,div,span');
      if (i) r = i.getBoundingClientRect();
    }
    return { l: r.left, t: r.top, r: r.right, b: r.bottom, w: r.width, h: r.height, x: r.left + r.width / 2, y: r.top + r.height / 2 };
  }
  function shown(el) {
    if (el.checkVisibility) { if (!el.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true, opacityProperty: true, visibilityProperty: true })) return false; }
    else if (getComputedStyle(el).visibility === 'hidden') return false;
    return !el.disabled && !el.closest('[inert],[aria-hidden=true]');
  }
  function related(el, hit) { return hit && (el === hit || el.contains(hit) || hit.contains(el) && hit !== document.body && hit !== document.documentElement && hit.childElementCount < 3); }
  /** A point where a tap really lands on the element. */
  function point(el, b) {
    var p = [[.5, .5], [.5, .25], [.25, .5], [.75, .5], [.5, .75], [.1, .1], [.9, .9]];
    for (var i = 0; i < p.length; i++) {
      var x = b.l + b.w * p[i][0], y = b.t + b.h * p[i][1];
      if (x < 0 || y < 0 || x >= W() || y >= H()) continue;
      if (related(el, document.elementFromPoint(x, y))) return [x, y];
    }
    return null;
  }
  /** Hidden only because a row or list has to scroll first. */
  function scrolledAway(el, b) {
    for (var p = el.parentElement; p && p !== document.body; p = p.parentElement) {
      if (p.scrollWidth <= p.clientWidth + 2 && p.scrollHeight <= p.clientHeight + 2) continue;
      var o = getComputedStyle(p); if (o.overflowX === 'visible' && o.overflowY === 'visible') continue;
      var r = p.getBoundingClientRect();
      if (b.x < r.left || b.x > r.right || b.y < r.top || b.y > r.bottom) return true;
    }
    return false;
  }
  function tiles() {
    var out = [], byLink = {}, all = document.querySelectorAll(SEL);
    for (var i = 0; i < all.length; i++) {
      var el = all[i], b = box(el);
      if (b.w < 10 || b.h < 10 || b.b < -H() * 1.5 || b.t > H() * 2.5 || b.r < -W() * 1.5 || b.l > W() * 2.5) continue;
      var media = el.tagName === 'IFRAME' || el.tagName === 'VIDEO';
      if (media ? b.w < 150 || b.h < 90 : b.w > W() * 0.9 && b.h > H() * 0.8) continue;
      if (!shown(el)) continue;
      // The poster and the title usually link to the same film: keep the bigger one.
      if (el.tagName === 'A') {
        var twin = byLink[el.href];
        if (twin && Math.abs(twin.b.x - b.x) < Math.max(twin.b.w, b.w) && Math.abs(twin.b.y - b.y) < Math.max(twin.b.h, b.h) + 80) {
          if (b.w * b.h > twin.b.w * twin.b.h) { twin.el = el; twin.b = b; }
          continue;
        }
      }
      var o = { el: el, b: b };
      if (el.tagName === 'A') byLink[el.href] = o;
      out.push(o);
    }
    return out;
  }
  function reachable(o) {
    var b = o.b;
    if (b.x < 0 || b.y < 0 || b.x >= W() || b.y >= H()) return true;
    return !!point(o.el, b) || scrolledAway(o.el, b);
  }
  function score(dir, f, b) {
    var ahead, side, off;
    if (dir === 'left' || dir === 'right') {
      if (dir === 'right' ? b.x <= f.x + 4 || b.l < f.l + 2 : b.x >= f.x - 4 || b.r > f.r - 2) return -1;
      side = Math.max(0, b.t - f.b, f.t - b.b);
      if (side > 0 || Math.min(b.b, f.b) - Math.max(b.t, f.t) < Math.min(b.h, f.h) * 0.2) return -1;
      ahead = Math.max(0, dir === 'right' ? b.l - f.r : f.l - b.r); off = Math.abs(b.y - f.y);
    } else {
      if (dir === 'down' ? b.y <= f.y + 4 || b.t < f.t + 2 : b.y >= f.y - 4 || b.b > f.b - 2) return -1;
      side = Math.max(0, b.l - f.r, f.l - b.r);
      ahead = Math.max(0, dir === 'down' ? b.t - f.b : f.t - b.b); off = Math.abs(b.x - f.x);
    }
    return ahead + side * 1.5 + off * 0.3;
  }
  function onScreen(b) { return b.b > 20 && b.t < H() - 20 && b.r > 5 && b.l < W() - 5; }

  function draw() {
    if (!ring) {
      ring = document.createElement('div');
      ring.style.cssText = 'all:initial;position:fixed;pointer-events:none;z-index:2147483647;box-sizing:border-box;' +
        'border:4px solid #4C9BFF;border-radius:10px;box-shadow:0 0 0 2px #fff,0 0 22px 6px rgba(76,155,255,.75);display:none';
    }
    if (!ring.isConnected && document.documentElement) document.documentElement.appendChild(ring);
    if (!cur || !cur.isConnected || hidden) { ring.style.display = 'none'; return; }
    var b = box(cur); last = b;
    ring.style.display = onScreen(b) ? 'block' : 'none';
    var k = W() / (window.outerWidth || W()); k = k > 0.5 && k < 6 ? Math.max(1, k * 0.9) : 1;
    ring.style.borderWidth = 4 * k + 'px';
    ring.style.left = b.l - 5 * k + 'px'; ring.style.top = b.t - 5 * k + 'px';
    ring.style.width = b.w + 10 * k + 'px'; ring.style.height = b.h + 10 * k + 'px';
  }
  function pick(el) {
    cur = el;
    var a = document.activeElement;
    if (a && a !== el && /^(INPUT|TEXTAREA)$/.test(a.tagName)) a.blur();
    var b = box(el), m = H() * 0.12;
    if (b.t < m || b.b > H() - m || b.l < 0 || b.r > W()) el.scrollIntoView({ block: b.h > H() * 0.8 ? 'start' : 'center', inline: 'center', behavior: 'instant' });
    draw();
  }
  function first() {
    var list = tiles().filter(function (o) { return onScreen(o.b) && reachable(o); });
    if (!list.length) return false;
    var posters = list.filter(function (o) { return o.b.w * o.b.h > 9000 && (o.el.querySelector('img,picture') || /^(VIDEO|IFRAME)$/.test(o.el.tagName)); });
    var from = posters.length ? posters : list;
    from.sort(function (a, b) { return Math.abs(a.b.t - b.b.t) > 30 ? a.b.t - b.b.t : a.b.l - b.b.l; });
    cur = from[0].el; draw();
    return true;
  }
  function scrollPage(dir) {
    var y = scrollY; scrollBy({ top: (dir === 'down' ? 0.6 : -0.6) * H(), behavior: 'instant' }); draw();
    return Math.abs(scrollY - y) > 2;
  }
  window.__tv.move = function (dir) {
    hidden = false;
    var f = cur && cur.isConnected ? box(cur) : last;
    if (!f) { if (first()) return 'ok'; return /up|down/.test(dir) && scrollPage(dir) ? 'ok' : dir === 'up' ? 'top' : 'none'; }
    if (!onScreen(f)) { // scrolled past it: carry on from the edge of the screen
      var y = dir === 'up' ? H() : 0; f = { l: f.l, r: f.r, x: f.x, w: f.w, t: y, b: y, y: y, h: 0 };
      if (dir === 'left' || dir === 'right') return first() ? 'ok' : 'none';
    }
    var list = tiles().filter(function (o) { return o.el !== cur; })
      .map(function (o) { o.s = score(dir, f, o.b); return o; })
      .filter(function (o) { return o.s >= 0; }).sort(function (a, b) { return a.s - b.s; });
    for (var i = 0; i < list.length && i < 60; i++) {
      var o = list[i]; if (!reachable(o)) continue;
      var gap = dir === 'down' ? o.b.t - H() : dir === 'up' ? -o.b.b : 0;
      if (gap > H() * 0.5 && scrollPage(dir)) return 'ok'; // text in between: let it be read
      pick(o.el); return 'ok';
    }
    if (/up|down/.test(dir) && scrollPage(dir)) return 'ok';
    return dir === 'up' ? 'top' : 'none';
  };
  /** Where to tap for OK: "x,y,isMedia" as a share of the visible page. */
  window.__tv.target = function () {
    if (!cur || !cur.isConnected || !onScreen(box(cur))) return first() ? 'wait' : '';
    var p = point(cur, box(cur));
    if (!p) { cur.click(); return 'wait'; }
    var v = window.visualViewport || { offsetLeft: 0, offsetTop: 0, width: W(), height: H() };
    return (p[0] - v.offsetLeft) / v.width + ',' + (p[1] - v.offsetTop) / v.height + ',' + (/^(VIDEO|IFRAME)$/.test(cur.tagName) ? 1 : 0);
  };
  window.__tv.page = function (n) { scrollBy({ top: n * 0.85 * H(), behavior: 'instant' }); cur = null; last = null; first(); };
  window.__tv.show = function (on) { hidden = !on; draw(); };
  addEventListener('scroll', draw, { capture: true, passive: true });
  addEventListener('resize', draw);
  setInterval(function () { if ((!cur || !cur.isConnected) && !last && document.readyState !== 'loading') first(); draw(); }, 400);
})();
