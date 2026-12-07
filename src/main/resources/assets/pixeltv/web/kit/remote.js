/*
 * JudeTV remote kit. The mod runs this inside website apps (like anime.nexus) so the TV remote
 * can drive a normal website: the arrows move a white highlight between the things you can
 * click, OK clicks the highlighted thing (with a real mouse click), and the page reports what
 * it did back to the mod ("PIXELTV:" console messages).
 *
 * Every player's TV runs this on the same page with the same presses, and the page is always
 * laid out 1280 CSS pixels wide, so everyone's highlight lands on the same thing.
 */
(function () {
  if (window.__jtv) return;
  var J = window.__jtv = { cur: null };
  function send(o) { try { console.log('PIXELTV:' + JSON.stringify(o)); } catch (e) { } }
  function vw() { return window.innerWidth; }
  function vh() { return window.innerHeight; }

  var css = document.createElement('style');
  css.textContent = 'html{scrollbar-width:none!important}::-webkit-scrollbar{width:0!important;height:0!important}'
    + '#__jtvring{position:fixed;z-index:2147483647;pointer-events:none;border:3px solid #fff;border-radius:10px;'
    + 'box-shadow:0 0 0 3px rgba(0,0,0,.6),0 0 24px rgba(255,255,255,.45);'
    + 'transition:left .12s ease,top .12s ease,width .12s ease,height .12s ease;display:none;box-sizing:border-box}';
  var ring = document.createElement('div');
  ring.id = '__jtvring';
  function attach() {
    var root = document.documentElement;
    if (!root) return;
    if (!css.isConnected) root.appendChild(css);
    if (!ring.isConnected) root.appendChild(ring);
  }
  attach();

  var SEL = 'a[href],button,input:not([type=hidden]),select,textarea,summary,video,iframe,'
    + '[role=button],[role=link],[role=tab],[role=menuitem],[role=option],[role=checkbox],[role=switch],'
    + '[tabindex]:not([tabindex="-1"]),[onclick]';

  function box(el) {
    if (!el || el === ring || !el.getBoundingClientRect) return null;
    var r = el.getBoundingClientRect();
    if (r.width < 6 || r.height < 6) return null;
    var cs = getComputedStyle(el);
    if (cs.visibility === 'hidden' || cs.display === 'none' || parseFloat(cs.opacity) < 0.05) return null;
    if (el.disabled || el.getAttribute('aria-disabled') === 'true') return null;
    if (el.closest('[aria-hidden="true"],[inert]') && el.tagName !== 'VIDEO') return null;
    return r;
  }
  function isBig(r) { return r.width * r.height > vw() * vh() * 0.6; }

  /** Everything you could click, outermost first (a card link rather than the bits inside it). */
  function candidates() {
    var scope = document;
    var dlg = document.querySelector('dialog[open],[role=dialog][aria-modal="true"],[role=alertdialog]');
    if (dlg && box(dlg)) scope = dlg;
    var all = scope.querySelectorAll(SEL), out = [];
    for (var i = 0; i < all.length; i++) {
      var el = all[i];
      var r = box(el);
      if (!r) continue;
      var anc = el.parentElement ? el.parentElement.closest(SEL) : null;
      if (anc && anc !== document.body && anc.tagName !== 'IFRAME') {
        var ar = box(anc);
        if (ar && !isBig(ar)) continue;
      }
      if (isBig(r) && el.tagName !== 'VIDEO' && el.tagName !== 'IFRAME' && el.querySelector(SEL)) continue;
      out.push({ el: el, r: r });
    }
    return out;
  }

  function inView(r) { return r.bottom > 0 && r.top < vh() && r.right > 0 && r.left < vw(); }

  /** How far "r" is from "c" going in direction d (lower is better), or -1 if it isn't that way. */
  function score(d, c, r) {
    var ccx = c.left + c.width / 2, ccy = c.top + c.height / 2;
    var rcx = r.left + r.width / 2, rcy = r.top + r.height / 2;
    var primary, cross, overlap;
    if (d === 'DOWN') {
      if (!(rcy > ccy + 2 && r.top >= c.top + 2)) return -1;
      primary = Math.max(0, r.top - c.bottom) + (rcy - ccy) * 0.05;
      overlap = Math.min(r.right, c.right) - Math.max(r.left, c.left);
      cross = Math.abs(rcx - ccx);
    } else if (d === 'UP') {
      if (!(rcy < ccy - 2 && r.bottom <= c.bottom - 2)) return -1;
      primary = Math.max(0, c.top - r.bottom) + (ccy - rcy) * 0.05;
      overlap = Math.min(r.right, c.right) - Math.max(r.left, c.left);
      cross = Math.abs(rcx - ccx);
    } else if (d === 'RIGHT') {
      if (!(rcx > ccx + 2 && r.left >= c.left + 2)) return -1;
      primary = Math.max(0, r.left - c.right) + (rcx - ccx) * 0.05;
      overlap = Math.min(r.bottom, c.bottom) - Math.max(r.top, c.top);
      cross = Math.abs(rcy - ccy);
    } else {
      if (!(rcx < ccx - 2 && r.right <= c.right - 2)) return -1;
      primary = Math.max(0, c.left - r.right) + (ccx - rcx) * 0.05;
      overlap = Math.min(r.bottom, c.bottom) - Math.max(r.top, c.top);
      cross = Math.abs(rcy - ccy);
    }
    // Left/right stay on the same row (a header button never jumps into the content below).
    if ((d === 'LEFT' || d === 'RIGHT') && overlap < -12) return -1;
    return primary + (overlap > 0 ? cross * 0.4 : cross * 2 + 40);
  }

  function firstVisible(list) {
    var best = null, bs = 1e18;
    for (var i = 0; i < list.length; i++) {
      var r = list[i].r;
      if (!inView(r)) continue;
      var s = Math.max(0, r.top) * 4 + Math.max(0, r.left);
      if (s < bs) { bs = s; best = list[i].el; }
    }
    return best || (list[0] && list[0].el) || null;
  }

  function set(el) {
    J.cur = el;
    if (!el) { draw(); return; }
    try { el.focus({ preventScroll: true }); } catch (e) { }
    var r = el.getBoundingClientRect();
    if (r.top < vh() * 0.12 || r.bottom > vh() * 0.88) {
      try { el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' }); } catch (e) { }
    }
    r = el.getBoundingClientRect();
    if (r.left < 0 || r.right > vw()) {
      try { el.scrollIntoView({ block: 'nearest', inline: 'center', behavior: 'instant' }); } catch (e) { }
    }
    draw();
  }

  function draw() {
    attach();
    if (J.mouseMode) { ring.style.display = 'none'; return; }
    var el = J.cur;
    if (!el || !el.isConnected) { ring.style.display = 'none'; return; }
    var r = el.getBoundingClientRect();
    if (r.width < 1 || r.height < 1) { ring.style.display = 'none'; return; }
    ring.style.display = 'block';
    ring.style.left = (r.left - 5) + 'px';
    ring.style.top = (r.top - 5) + 'px';
    ring.style.width = (r.width + 10) + 'px';
    ring.style.height = (r.height + 10) + 'px';
  }
  (function loop() { try { draw(); } catch (e) { } requestAnimationFrame(loop); })();

  function isText(el) {
    if (!el || el.nodeType !== 1) return false;
    var tag = el.tagName, type = el.type ? String(el.type).toLowerCase() : '';
    return (tag === 'INPUT' && !/^(button|submit|checkbox|radio|range|color|file|image|reset)$/.test(type))
      || tag === 'TEXTAREA' || el.isContentEditable;
  }

  // If the site puts the cursor in a text box by itself (e.g. after opening its search),
  // move the highlight there so the keyboard types into it.
  var lastActive = null;
  setInterval(function () {
    var a = document.activeElement;
    if (a === lastActive) return;
    lastActive = a;
    if (J.mouseMode) {
      // Mouse & keyboard mode: just say whether keys would go into a password box. Anything typed
      // inside an embedded frame (sign-in widgets) counts as private too.
      var t = a && a.type ? String(a.type).toLowerCase() : '';
      send({ k: 'webfocus', seq: -1, path: '', input: isText(a), pw: t === 'password' || (!!a && a.tagName === 'IFRAME') });
      return;
    }
    if (isText(a) && a !== J.cur && box(a)) { J.cur = a; draw(); J.report(-1); }
  }, 100);

  // Captchas are personal to each player (the mod doesn't relay clicks on them, or play anyone
  // else's clicks onto ours), so say where any are on screen. Invisible ones and reCAPTCHA's
  // corner badge don't count. A whole-page check (Cloudflare) makes the whole page personal.
  var CAPTCHA = /challenges\.cloudflare\.com|hcaptcha\.com|\/recaptcha\/|recaptcha\.net|arkoselabs\.com|funcaptcha\.com|captcha-delivery\.com|geetest\.com|\/cdn-cgi\/challenge-platform\//i;
  function captchas() {
    // Cloudflare's whole-page check ("Just a moment..." / "Verify you are human").
    var page = !!(window._cf_chl_opt || document.getElementById('challenge-form') || document.getElementById('challenge-stage')
      || document.getElementById('challenge-running') || document.getElementById('challenge-body-text')
      || /^(just a moment|attention required|un instant|einen moment)/i.test(document.title || ''));
    var rects = [], focus = false, wait = false;
    var fr = document.getElementsByTagName('iframe');
    for (var i = 0; i < fr.length && rects.length < 8; i++) {
      var f = fr[i], src = f.src || '';
      if (!CAPTCHA.test(src) || /size=invisible/.test(src) || (f.closest && f.closest('.grecaptcha-badge'))) continue;
      if (document.activeElement === f) focus = true;
      var r = f.getBoundingClientRect();
      if (r.width < 30 || r.height < 30 || r.bottom < 0 || r.right < 0 || r.top > vh() || r.left > vw()) continue;
      var cs = getComputedStyle(f);
      if (cs.visibility === 'hidden' || cs.display === 'none' || parseFloat(cs.opacity) < 0.05) continue;
      rects.push([Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)]);
      // Still waiting for a human? A passed widget puts its token in a hidden field next to it.
      var box = f.parentElement, resp = null;
      for (var k = 0; box && k < 6 && !resp; k++, box = box.parentElement) {
        resp = box.querySelector('input[name="cf-turnstile-response"],textarea[name="h-captcha-response"],textarea[name="g-recaptcha-response"]');
      }
      if (resp && !resp.value) wait = true;
    }
    return { k: 'webcaptcha', page: page, focus: focus, rects: rects, wait: wait };
  }
  var lastCaptcha = '';
  setInterval(function () {
    if (!J.mouseMode) return;
    var c = captchas(), key = JSON.stringify(c);
    if (key !== lastCaptcha) { lastCaptcha = key; send(c); }
  }, 250);

  // Mouse & keyboard mode: report where the page is scrolled (the mod relays it so everyone's
  // copy stays on the same part of the page).
  var scrollTimer = 0;
  window.addEventListener('scroll', function () {
    if (!J.mouseMode) return;
    clearTimeout(scrollTimer);
    scrollTimer = setTimeout(function () {
      send({ k: 'webscroll', x: Math.round(window.scrollX), y: Math.round(window.scrollY) });
    }, 120);
  }, { passive: true });

  J.path = function (el) {
    var parts = [];
    while (el && el.nodeType === 1 && el !== document.documentElement) {
      if (el.id && /^[A-Za-z][\w-]*$/.test(el.id) && document.querySelectorAll('#' + el.id).length === 1) {
        parts.unshift('#' + el.id);
        break;
      }
      var i = 1, sib = el;
      while ((sib = sib.previousElementSibling)) i++;
      parts.unshift(el.tagName.toLowerCase() + ':nth-child(' + i + ')');
      el = el.parentElement;
    }
    return parts.join('>');
  };

  J.report = function (seq) {
    var el = J.cur && J.cur.isConnected ? J.cur : null;
    var type = el && el.type ? String(el.type).toLowerCase() : '';
    send({ k: 'webfocus', seq: seq, path: el ? J.path(el) : '', input: isText(el), pw: type === 'password' });
  };

  J.move = function (d, seq) {
    var list = candidates();
    var cur = J.cur && J.cur.isConnected && box(J.cur) ? J.cur : null;
    if (!cur) {
      set(firstVisible(list));
      J.report(seq);
      return;
    }
    var c = cur.getBoundingClientRect(), best = null, bs = 1e18;
    for (var i = 0; i < list.length; i++) {
      var el = list[i].el;
      if (el === cur || el.contains(cur) || cur.contains(el)) continue;
      var s = score(d, c, list[i].r);
      if (s >= 0 && s < bs) { bs = s; best = el; }
    }
    if (best) {
      set(best);
    } else if (d === 'DOWN' || d === 'UP') {
      // Nothing further that way: scroll the page instead (loads more on long lists).
      window.scrollBy({ top: (d === 'DOWN' ? 1 : -1) * vh() * 0.55, behavior: 'instant' });
      if (!inView(cur.getBoundingClientRect())) set(firstVisible(candidates()));
    }
    J.report(seq);
  };

  J.ok = function (seq) {
    var el = J.cur && J.cur.isConnected ? J.cur : null;
    if (!el) { J.move('DOWN', seq); return; }
    var r = el.getBoundingClientRect();
    if (!inView(r)) { set(el); r = el.getBoundingClientRect(); }
    var x = Math.min(vw() - 2, Math.max(1, r.left + r.width / 2));
    var y = Math.min(vh() - 2, Math.max(1, r.top + r.height / 2));
    var k = window.devicePixelRatio || 1;
    send({ k: 'webclick', seq: seq, x: Math.round(x * k), y: Math.round(y * k) });
    J.report(seq);
  };

  // ---------------------------------------------------------------- volume bar + hint
  // The same volume bar as the TV OS: slides down once, stays while the volume keeps changing,
  // slides back up when it stops.
  var osd = null, osdTimer = 0, hintEl = null;
  var SPK = '<path fill="currentColor" d="M3 9h4l5-4.2v14.4L7 15H3z"/>';
  var WAVES = ['', '<path fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" d="M15 9.5a3.5 3.5 0 0 1 0 5"/>',
    '<path fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" d="M15 9.5a3.5 3.5 0 0 1 0 5M17.5 7a7 7 0 0 1 0 10"/>',
    '<path fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" d="M15 9.5a3.5 3.5 0 0 1 0 5M17.5 7a7 7 0 0 1 0 10M20 4.6a10.5 10.5 0 0 1 0 14.8"/>'];
  var MUTE = '<path fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" d="M15.5 9.5l5 5M20.5 9.5l-5 5"/>';
  var BASE = 'position:fixed;z-index:2147483647;pointer-events:none;font:700 17px/1 "Segoe UI",Arial,sans-serif;color:#fff;'
    + 'background:rgba(16,17,20,.6);border:1px solid rgba(255,255,255,.14);backdrop-filter:blur(10px);';
  J.osd = function (v, muted) {
    if (!osd) {
      osd = document.createElement('div');
      osd.style.cssText = BASE + 'left:50%;top:22px;width:460px;height:52px;margin-left:-230px;border-radius:14px;display:flex;'
        + 'align-items:center;gap:16px;padding:0 20px 0 16px;box-sizing:border-box;transform:translateY(-150%);opacity:0;'
        + 'transition:transform .34s cubic-bezier(.2,.8,.25,1),opacity .25s ease;';
      osd.innerHTML = '<svg viewBox="0 0 24 24" style="width:28px;height:28px;flex:none"></svg>'
        + '<div style="flex:1;height:8px;border-radius:4px;background:rgba(255,255,255,.22);overflow:hidden"><div style="height:100%;width:0;background:#fff;border-radius:4px;transition:width .12s"></div></div>'
        + '<span style="width:40px;text-align:right;font-size:22px;font-weight:900"></span>';
    }
    if (!osd.isConnected && document.documentElement) document.documentElement.appendChild(osd);
    v = Math.max(0, Math.min(100, v | 0));
    var level = muted || v === 0 ? -1 : v < 34 ? 1 : v < 67 ? 2 : 3;
    osd.firstChild.innerHTML = SPK + (level < 0 ? MUTE : WAVES[level]);
    osd.children[1].firstChild.style.width = (muted ? 0 : v) + '%';
    osd.children[2].textContent = muted ? '0' : String(v);
    osd.style.transform = 'translateY(0)';
    osd.style.opacity = '1';
    clearTimeout(osdTimer);
    osdTimer = setTimeout(function () { osd.style.transform = 'translateY(-150%)'; osd.style.opacity = '0'; }, 1800);
  };
  J.hint = function (text) {
    if (!hintEl) {
      hintEl = document.createElement('div');
      hintEl.style.cssText = BASE + 'left:50%;bottom:26px;transform:translateX(-50%);padding:12px 22px;border-radius:12px;'
        + 'white-space:nowrap;transition:opacity .4s ease;opacity:0;';
    }
    if (!hintEl.isConnected && document.documentElement) document.documentElement.appendChild(hintEl);
    hintEl.textContent = text;
    hintEl.style.opacity = '1';
    setTimeout(function () { hintEl.style.opacity = '0'; }, 6000);
  };

  /** Followers: put the highlight where the leader's is. */
  J.focusPath = function (p) {
    if (!p) return;
    var el = null;
    try { el = document.querySelector(p); } catch (e) { }
    if (el && el !== J.cur) set(el);
  };
})();
