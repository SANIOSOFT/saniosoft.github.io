(function () {
  if (window.__tv) return;
  var ADS = /(^|\.)(doubleclick\.net|googlesyndication\.com|imasdk\.googleapis\.com|2mdn\.net|amazon-adsystem\.com|criteo\.com)$/;
  if (ADS.test(location.hostname)) return; // adverts are left alone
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
  /** The player's own box, so that its adverts and subtitles stay visible in full screen. */
  function shell(v) {
    var a = v.getBoundingClientRect(), best = v;
    for (var e = v.parentElement; e && e !== document.body; e = e.parentElement) {
      var b = e.getBoundingClientRect();
      if (Math.abs(b.width - a.width) > 8 || Math.abs(b.height - a.height) > 8) break;
      best = e;
    }
    return best;
  }
  function fill(v, on) {
    if (!document.getElementById('__tvstyle')) {
      var st = document.createElement('style'); st.id = '__tvstyle';
      st.textContent = '[data-tvfull]{width:100%!important;height:100%!important;max-width:none!important;max-height:none!important;' +
        'margin:0!important;padding:0!important;aspect-ratio:auto!important}video[data-tvfull]{object-fit:contain!important}';
      document.documentElement.appendChild(st);
    }
    if (on) { for (var e = v; e; e = e.parentElement) { e.setAttribute('data-tvfull', ''); if (e === on) break; } }
    else document.querySelectorAll('[data-tvfull]').forEach(function (e) { e.removeAttribute('data-tvfull'); });
  }
  function full(v) {
    if (document.fullscreenElement || !v.requestFullscreen) return;
    var box = shell(v), p = box.requestFullscreen();
    if (p && p.then) p.then(function () { fill(v, box); }, function () { ask(v); });
  }
  /** Full screen needs a real key press, and a long advert may have come between. The app then presses for us. */
  var asked = null;
  function ask(v) {
    if (!host || !top || asked === v.currentSrc || v.paused) return;
    var b = v.getBoundingClientRect(), x = b.left + b.width / 2, y = b.top + b.height / 2;
    if (x < 0 || y < 0 || x > W() || y > H()) { v.scrollIntoView({ block: 'center', behavior: 'instant' }); b = v.getBoundingClientRect(); x = b.left + b.width / 2; y = b.top + b.height / 2; }
    var hit = document.elementFromPoint(x, y);
    if (!hit || hit.tagName === 'IFRAME') return;
    asked = v.currentSrc;
    var q = window.visualViewport || { offsetLeft: 0, offsetTop: 0, width: W(), height: H() };
    host.postMessage(JSON.stringify({ want: 1, x: (x - q.offsetLeft) / q.width, y: (y - q.offsetTop) / q.height }));
  }
  function onMedia(e) {
    var v = e.target;
    if (!v || v.tagName !== 'VIDEO' || v.title === 'Advertisement') return;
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
    if (!document.fullscreenElement) fill(null, false);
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
  ['pointerdown', 'pointerup', 'touchstart', 'touchend', 'mousedown', 'mouseup'].forEach(function (t) {
    window.addEventListener(t, function (e) { if (Date.now() - armed < 2000) e.stopImmediatePropagation(); }, true);
  });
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

  // ---------- page size: TVs report a small screen, which makes everything huge ----------
  function fit() {
    var w = window.__tvWidth; if (!w || !document.head) return;
    var m = document.querySelector('meta[name=viewport]'), c = 'width=' + w;
    if (!m) { m = document.createElement('meta'); m.name = 'viewport'; document.head.appendChild(m); }
    if (m.content !== c) m.content = c;
  }
  new MutationObserver(fit).observe(document, { childList: true, subtree: true });
  fit();

  // ---------- tiles: main page only ----------
  var SEL = 'a[href],button,input:not([type=hidden]),select,textarea,summary,video,iframe,[onclick],[contenteditable=true],' +
    '[role=button],[role=link],[role=tab],[role=menuitem],[role=option],[role=checkbox],[role=switch],[tabindex]:not([tabindex="-1"])';
  var sliding = 0, moved = false, cur = null, last = null, ring = null, hidden = false;

  function box(el) {
    var r = el.getBoundingClientRect();
    if (r.width < 6 || r.height < 6) { // links that wrap only a floating poster have no size of their own
      var i = el.querySelector && el.querySelector('img,picture,svg,div,span');
      if (i) r = i.getBoundingClientRect();
    }
    return { l: r.left, t: r.top, r: r.right, b: r.bottom, w: r.width, h: r.height, x: r.left + r.width / 2, y: r.top + r.height / 2 };
  }
  function fixed(el) {
    for (var e = el; e && e !== document.body; e = e.parentElement) { var p = getComputedStyle(e).position; if (p === 'fixed' || p === 'sticky') return true; }
    return false;
  }
  function advert(el) {
    if (el.tagName !== 'IFRAME') return false;
    var h = ''; try { h = new URL(el.src, location.href).hostname; } catch (e) {}
    return el.title === 'Advertisement' || /^google_ads/.test(el.id) || ADS.test(h);
  }
  function shown(el) {
    if (el.checkVisibility) { if (!el.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true, opacityProperty: true, visibilityProperty: true })) return false; }
    else if (getComputedStyle(el).visibility === 'hidden') return false;
    var h = el.closest('[inert],[aria-hidden=true]');
    return !el.disabled && (!h || h.matches('.slick-slide,.swiper-slide,.splide__slide,.owl-item')); // slides just wait their turn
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
    var kids = [el];
    for (var p = el.parentElement; p && p !== document.body; kids.push(p), p = p.parentElement) {
      if (p.scrollWidth <= p.clientWidth + 2 && p.scrollHeight <= p.clientHeight + 2) continue;
      var o = getComputedStyle(p); if (o.overflowX === 'visible' && o.overflowY === 'visible') continue;
      var r = p.getBoundingClientRect();
      if (b.x < r.left || b.x > r.right || b.y < r.top || b.y > r.bottom) {
        // A banner that shows one slide at a time turns by itself: its other slides are not tiles.
        return /auto|scroll/.test(o.overflowX) || !kids.some(function (k) {
          var q = k.getBoundingClientRect();
          return q.width > r.width * 0.6 && q.width < r.width * 1.1 && (q.left > r.left + r.width * 0.5 || q.right < r.right - r.width * 0.5);
        });
      }
    }
    return false;
  }
  function tiles() {
    var out = [], byLink = {}, all = document.querySelectorAll(SEL);
    for (var i = 0; i < all.length; i++) {
      var el = all[i], b = box(el);
      if (b.w < 10 || b.h < 10 || b.b < -H() * 1.5 || b.t > H() * 2.5 || b.r < -W() * 1.5 || b.l > W() * 2.5) continue;
      var media = el.tagName === 'IFRAME' || el.tagName === 'VIDEO';
      if (b.w * b.h < 500) continue;
      if (media && (advert(el) || el.tagName === 'VIDEO' && el.muted)) continue;
      if (media ? b.w < 150 || b.h < 90 : b.w > W() * 0.9 && b.h > H() * 0.8) continue;
      if (!shown(el)) continue;
      // The poster and the title usually link to the same film: keep the bigger one.
      var outer = el.parentElement && el.parentElement.closest('a[href]');
      if (outer && outer.querySelector('img,picture')) continue; // small buttons drawn on a poster
      var pic = !!el.querySelector('img,picture');
      if (el.tagName === 'A') {
        var twin = byLink[el.href];
        if (twin && twin.pic !== pic && Math.abs(twin.b.x - b.x) < Math.max(twin.b.w, b.w) && Math.abs(twin.b.y - b.y) < Math.max(twin.b.h, b.h) + 80) {
          if (b.w * b.h > twin.b.w * twin.b.h) { twin.el = el; twin.b = b; twin.pic = pic; }
          continue;
        }
      }
      var o = { el: el, b: b, pic: pic };
      if (el.tagName === 'A') byLink[el.href] = o;
      out.push(o);
    }
    return out;
  }
  function reachable(o) {
    var b = o.b;
    if (b.x < 0 || b.x >= W()) return scrolledAway(o.el, b) || document.documentElement.scrollWidth > W() + 2;
    if (b.y < 0 || b.y >= H()) return true;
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
    var b = box(el), m = H() * 0.17, side = b.l < 0 || b.r > W() || scrolledAway(el, b);
    if (b.t < m || b.b > H() - m || side) el.scrollIntoView({ block: b.h > H() * 0.8 ? 'start' : 'center', inline: side ? 'center' : 'nearest', behavior: 'instant' });
    draw();
  }
  var PLAY = /^\s*(play\s*)?(watch|play|resume|continue)( now| all| full| episode| movie| film| video| trailer)?\s*$/i;
  function first(patient) {
    var list = tiles().filter(function (o) { return onScreen(o.b) && reachable(o); });
    var flow = list.filter(function (o) { return !fixed(o.el) && !o.el.closest('header,nav,footer'); });
    if (flow.length) list = flow; else if (patient) return false;
    if (!list.length) return false;
    var go = list.filter(function (o) { return PLAY.test(o.el.innerText || ''); });
    if (go.length) { cur = go[0].el; draw(); return true; }
    var other = list.filter(function (o) { return !/^\W*(go )?back\W*$/i.test(o.el.innerText || o.el.ariaLabel || ''); });
    if (other.length) list = other;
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
  var ROW = '.slick-slider,.swiper,.swiper-container,.owl-carousel,.splide,.flickity-enabled,[class*=carousel],[class*=slider]';
  function sameRow(el) { var a = cur && cur.closest && cur.closest(ROW); return !!a && a.contains(el); }
  function arrow(dir) {
    var word = dir === 'right' ? 'next' : 'prev', e = cur && cur.closest(ROW);
    for (var i = 0; e && i < 4; i++, e = e.parentElement) {
      var all = e.querySelectorAll('[class*=' + word + '],[aria-label*=' + word + ' i]');
      for (var k = 0; k < all.length; k++) {
        var b = all[k].getBoundingClientRect();
        if (b.width < 16 || b.width > 120 || b.height < 16 || cur.contains(all[k]) || all[k].closest('.slick-slide,.swiper-slide')) continue;
        if (/disabled|hidden/.test(all[k].className) || all[k].disabled || getComputedStyle(all[k]).display === 'none') continue;
        return all[k];
      }
    }
    return null;
  }
  window.__tv.move = function (dir) {
    moved = true;
    if (Date.now() < sliding) return 'ok'; // the row is still moving
    hidden = false;
    var f = cur && cur.isConnected ? box(cur) : last;
    if (!f) { if (first()) return 'ok'; return /up|down/.test(dir) && scrollPage(dir) ? 'ok' : dir === 'up' ? 'top' : 'none'; }
    if (!onScreen(f)) { // scrolled past it: carry on from the edge of the screen
      var y = dir === 'up' ? H() : 0; f = { l: f.l, r: f.r, x: f.x, w: f.w, t: y, b: y, y: y, h: 0 };
      if (dir === 'left' || dir === 'right') {
        var near = tiles().filter(function (o) { return sameRow(o.el) && o.b.x > 0 && o.b.x < W() && onScreen(o.b); })
          .sort(function (a, b) { return Math.abs(a.b.x - box(cur).x) - Math.abs(b.b.x - box(cur).x); })[0];
        if (near) { pick(near.el); return 'ok'; }
        return first() ? 'ok' : 'none';
      }
    }
    var list = tiles().filter(function (o) { return o.el !== cur; })
      .map(function (o) { o.s = score(dir, f, o.b); return o; })
      .filter(function (o) { return o.s >= 0; }).sort(function (a, b) { return a.s - b.s; });
    if (dir === 'left' || dir === 'right') {
      // Rows that slide with an arrow: press the arrow when the next poster is off the screen.
      var seen = list.filter(function (o) { return o.b.x >= 0 && o.b.x < W() && (reachable(o)); })[0];
      var hid = list.filter(function (o) { return (dir === 'right' ? o.b.r > W() || o.b.x > W() : o.b.l < 0) && sameRow(o.el); })[0];
      if (hid && !(seen && sameRow(seen.el))) {
        var a = arrow(dir);
        if (a) { a.click(); cur = hid.el; sliding = Date.now() + 550; draw(); return 'ok'; }
      }
    }
    // Bars that float over the page come last, unless the frame is on one or nothing else is there.
    var free = cur && cur.isConnected && fixed(cur) || !tiles().some(function (o) { return onScreen(o.b) && !fixed(o.el) && reachable(o); });
    var bar = null;
    for (var i = 0; i < list.length && i < 60; i++) {
      var o = list[i]; if (!reachable(o)) continue;
      if (!free && fixed(o.el)) { bar = bar || o; continue; }
      var gap = dir === 'down' ? o.b.t - H() : dir === 'up' ? -o.b.b : 0;
      if (gap > H() * 0.5 && scrollPage(dir)) return 'ok'; // text in between: let it be read
      pick(o.el); return 'ok';
    }
    if (/up|down/.test(dir) && scrollPage(dir)) return 'ok';
    if (bar) { pick(bar.el); return 'ok'; }
    return dir === 'up' ? 'top' : 'none';
  };
  /** True when a tap here would press an advert that covers the player. */
  function onAdvert(x, y) {
    return document.elementsFromPoint(x, y).slice(0, 6).some(function (e) {
      if (advert(e)) return true;
      return e.tagName === 'VIDEO' && e.title === 'Advertisement' && !e.paused;
    }) || Array.prototype.some.call(document.querySelectorAll('video[title=Advertisement]'), function (v) {
      var b = v.getBoundingClientRect(); return !v.paused && b.width > 100 && x > b.left && x < b.right && y > b.top && y < b.bottom;
    });
  }
  /** Where to tap for OK: "x,y,isMedia,outsideLink" with x and y as a share of the visible page, or "ad". */
  window.__tv.target = function () {
    if (!cur || !cur.isConnected || !onScreen(box(cur))) return first() ? 'wait' : '';
    var p = point(cur, box(cur));
    var out = cur.tagName === 'A' && cur.target && cur.target !== '_self' && /^https?:/.test(cur.href) ? encodeURIComponent(cur.href) : '';
    var t = box(cur);
    if (t.w > 200 && t.h > 110 && onAdvert(p ? p[0] : t.x, p ? p[1] : t.y)) return 'ad';
    var inside = p && p[0] > t.l + t.w * 0.2 && p[0] < t.r - t.w * 0.2;
    if (!inside && !/^(IFRAME|VIDEO|INPUT|SELECT|TEXTAREA)$/.test(cur.tagName)) { if (out) return 'open,' + out; cur.click(); return 'wait'; } // half covered, for example by an arrow
    if (!p) return '';
    var v = window.visualViewport || { offsetLeft: 0, offsetTop: 0, width: W(), height: H() };
    return (p[0] - v.offsetLeft) / v.width + ',' + (p[1] - v.offsetTop) / v.height + ',' + (/^(VIDEO|IFRAME)$/.test(cur.tagName) ? 1 : 0) + ',' + out;
  };
  window.__tv.page = function (n) { scrollBy({ top: n * 0.85 * H(), behavior: 'instant' }); cur = null; last = null; first(); };
  window.__tv.size = function (w) { window.__tvWidth = w; fit(); };
  window.__tv.show = function (on) { hidden = !on; draw(); };
  addEventListener('scroll', draw, { capture: true, passive: true });
  addEventListener('resize', draw);
  var place = location.href, since = Date.now();
  setInterval(function () {
    if (location.href !== place) { place = location.href; since = Date.now(); cur = null; last = null; moved = false; }
    // Until the first key press, the frame follows the page while it is still filling up.
    var early = !moved && Date.now() - since < 8000;
    if ((!cur || !cur.isConnected || early) && document.readyState !== 'loading') first(Date.now() - since < 8000);
    draw();
  }, 400);
})();
