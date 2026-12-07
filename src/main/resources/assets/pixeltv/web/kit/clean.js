/*
 * JudeTV website clean-up. The mod runs this in every frame of a website app (it sets itself up
 * once per page, as early as it can). It removes the fake "Please install Ad Blocker Pro /
 * Unlimited to unlock the content" dialogs that ads put over the episode: they're scams (the
 * button tries to open an extension page), and closing them by hand on every episode is annoying.
 *
 * How the Anime Nexus one is built (from the log): a box pinned on top of everything
 * (position: fixed, z-index 2147483647) straight under <html>, holding a blank frame
 * (about:blank) with the dialog written into it. So:
 * - A message asking you to install an ad blocker / extension / add-on to unlock, continue or
 *   watch is found anywhere: in the page, in shadow roots (kit/pre.js opens closed ones), and in
 *   blank frames, the moment they're added.
 * - Then the whole thing goes: the dialog, and if it lives in a frame of its own, that frame and
 *   the box pinned over the page that holds it (it would otherwise keep catching your clicks).
 * - Empty boxes / blank frames pinned over the page with a huge z-index (click catchers) go too.
 * - Never anything holding a video or the site's player, and never the page itself.
 *
 * It writes short notes to the Minecraft log ("JudeTV web: ...") about what it removed.
 */
(function () {
  if (window.__jtvClean) return;

  var BAD = /install[\s\S]{0,60}?(ad\s*-?\s*block|extension|add-?on)[\s\S]{0,80}?(unlock|continue|watch|access|view|proceed|content)/i;
  var MEDIA = 'video,iframe,canvas,embed,object';
  var MEDIA_TAG = /^(VIDEO|IFRAME|CANVAS|EMBED|OBJECT|IMG|PICTURE|svg)$/i;
  var CODE = /^(SCRIPT|STYLE|NOSCRIPT|TEMPLATE|TEXTAREA|TITLE|INPUT)$/;
  var notes = 0;

  function note(what, text) {
    if (notes++ > 30) return;
    try {
      console.log('PIXELTV:' + JSON.stringify({ k: 'webdiag', what: what, frame: String(location.host),
        text: String(text || '').replace(/\s+/g, ' ').trim().slice(0, 160) }));
    } catch (e) { }
  }

  function up(n) { return n.parentElement || (n.parentNode && n.parentNode.host) || null; }
  function css(n) {
    var w = (n.ownerDocument && n.ownerDocument.defaultView) || window;
    try { return w.getComputedStyle(n); } catch (e) { return { position: '', zIndex: '' }; }
  }

  /**
   * From el, the outermost floating box (fixed / absolute) around it that's still only the popup:
   * short text and no other video or frame inside (`self` is the popup's own frame, allowed).
   */
  function popupBox(el, self) {
    var doc = el.ownerDocument, root = el, n = el;
    while (n && n !== doc.body && n !== doc.documentElement) {
      if ((n.textContent || '').length > 900) break;
      if (n !== self && n.querySelectorAll) {
        var m = n.querySelectorAll(MEDIA), other = false;
        for (var i = 0; i < m.length; i++) if (m[i] !== self) { other = true; break; }
        if (other || (n !== el && MEDIA_TAG.test(n.tagName))) break;
      }
      var cs = css(n);
      if (cs.position === 'fixed' || cs.position === 'absolute' || n.tagName === 'DIALOG') root = n;
      n = up(n);
    }
    return root;
  }

  /** A frame whose page is now basically empty (no video, hardly any text). */
  function emptyDoc(d) {
    try {
      if (!d || !d.body) return true;
      if (d.querySelector(MEDIA)) return false;
      return (d.body.innerText || d.body.textContent || '').trim().length < 40;
    } catch (e) { return false; }
  }

  function remove(hit, why) {
    var text = hit.textContent;
    var doc = hit.ownerDocument;
    try { popupBox(hit, null).remove(); } catch (e) { return; }
    note('removed ' + why, text);
    // The popup had a frame of its own: take the frame, and the box pinned over the page that holds
    // it, away as well. Blank frames belong to the page, so we can reach them directly...
    var fw = doc && doc.defaultView, fe = null;
    try { fe = fw && fw.frameElement; } catch (e) { fe = null; }
    if (fe && fe.isConnected && emptyDoc(doc)) {
      try {
        var box = popupBox(fe, fe);
        box.remove();
        note('removed popup frame', '<' + box.tagName.toLowerCase() + '>');
      } catch (e) { }
    } else if (fw && fw !== fw.top && !fe && emptyDoc(doc)) {
      // ...a frame from another site can't touch the page, so ask the mod to remove it.
      try { console.log('PIXELTV:' + JSON.stringify({ k: 'webadframe', url: String(fw.location.href) })); } catch (e) { }
    }
  }

  function fromText(t) {
    if (!t || !/install/i.test(t.nodeValue || '')) return;
    var el = t.parentElement || (t.parentNode && t.parentNode.host);
    if (!el || CODE.test(el.tagName)) return; // page code and data, not something on screen
    // The words can be split across tags ("install <b>Ad Blocker Pro</b> to unlock").
    for (var i = 0; el && i < 6; i++, el = up(el)) {
      var s = el.textContent || '';
      if (s.length > 700 || (el.querySelector && el.querySelector('video,canvas,embed,object'))) return;
      if (BAD.test(s)) { remove(el, 'install dialog'); return; }
    }
  }

  // Something pinned straight under <body> / <html> with a huge z-index that shows nothing of its
  // own: an empty box whose content is hidden (a closed shadow root), or a blank frame laid over
  // the page. Ads use these to catch clicks.
  function ghost(el) {
    if (!el || el.nodeType !== 1 || !el.isConnected || el.id === '__jtvring' || el.id === 'beat') return;
    var doc = el.ownerDocument, parent = el.parentNode;
    if (parent !== doc.body && parent !== doc.documentElement) return;
    if (el.shadowRoot || (el.textContent || '').trim()) return;
    var cs = css(el);
    if (cs.position !== 'fixed' && cs.position !== 'absolute') return;
    var z = parseInt(cs.zIndex, 10);
    if (!(z >= 99999)) return;
    var w = doc.defaultView || window, r = el.getBoundingClientRect();
    if (r.width * r.height < w.innerWidth * w.innerHeight * 0.15) return;
    var frames = el.tagName === 'IFRAME' ? [el] : [].slice.call(el.querySelectorAll('iframe'));
    if (el.querySelector('video,canvas,embed,object,img,picture')) return;
    if (frames.length) {
      // Only blank frames we can look into, with nothing in them.
      for (var i = 0; i < frames.length; i++) {
        var src = frames[i].getAttribute('src') || '';
        if (src && src !== 'about:blank') return;
        var d = null;
        try { d = frames[i].contentDocument; } catch (e) { return; }
        if (!emptyDoc(d)) return;
      }
    } else if (el.childElementCount > 0) {
      return;
    }
    var what = '<' + el.tagName.toLowerCase() + '> z=' + cs.zIndex + (frames.length ? ' with a blank frame' : '');
    try { el.remove(); } catch (e) { return; }
    note('removed ghost overlay', what);
  }

  var observing = typeof WeakSet === 'function' ? new WeakSet() : null;
  function observe(root) {
    if (!root || (observing && observing.has(root))) return;
    if (observing) observing.add(root);
    try {
      new MutationObserver(function (ms) {
        for (var i = 0; i < ms.length; i++) {
          var m = ms[i];
          if (m.type === 'characterData') fromText(m.target);
          else for (var j = 0; j < m.addedNodes.length; j++) {
            var a = m.addedNodes[j];
            scan(a, false);
            var p = a.parentNode;
            if (a.nodeType === 1 && p && (p === a.ownerDocument.body || p === a.ownerDocument.documentElement)) {
              setTimeout(ghost.bind(null, a), 150);
              setTimeout(ghost.bind(null, a), 1200); // blank frames get their content a moment later
            }
          }
        }
      }).observe(root, { childList: true, subtree: true, characterData: true });
    } catch (e) { }
  }

  // A blank (same-site) frame: watch its page from here, the moment it's added (no waiting for
  // the mod to reach it), and again whenever it loads something new.
  function frame(f) {
    if (!f || f.__jtvFrame) return;
    f.__jtvFrame = true;
    var hook = function () {
      var d = null;
      try { d = f.contentDocument; } catch (e) { return; }
      if (!d) return;
      observe(d);
      scan(d, true);
    };
    hook();
    try { f.addEventListener('load', hook); } catch (e) { }
  }

  /** Look through node for the dialog. deep: also look for shadow roots (only needed once per page). */
  function scan(node, deep) {
    if (!node) return;
    if (node.nodeType === 3) { fromText(node); return; }
    if (node.nodeType !== 1 && node.nodeType !== 11 && node.nodeType !== 9) return;
    var doc = node.nodeType === 9 ? node : node.ownerDocument;
    var w = doc.createTreeWalker(node, 4 /* text */), t, list = [];
    while ((t = w.nextNode())) if (/install/i.test(t.nodeValue || '')) list.push(t);
    for (var i = 0; i < list.length; i++) if (list[i].isConnected) fromText(list[i]);
    if (node.tagName === 'IFRAME') frame(node);
    if (node.shadowRoot) shadow(node.shadowRoot);
    if (node.querySelectorAll) {
      var fr = node.querySelectorAll('iframe');
      for (var f = 0; f < fr.length; f++) frame(fr[f]);
      if (deep) {
        var all = node.querySelectorAll('*');
        for (var k = 0; k < all.length; k++) if (all[k].shadowRoot) shadow(all[k].shadowRoot);
      }
    }
  }

  function shadow(root) {
    observe(root);
    scan(root, true);
  }
  window.__jtvShadow = function (root) {
    observe(root);
    setTimeout(function () { scan(root, true); }, 0);
  };

  observe(document);
  scan(document, true);
  window.__jtvClean = true;
  // Anything already pinned under <body> / <html> when we arrived (checked a few times, since
  // blank frames are filled in after they're added).
  function sweep() {
    var kids = [].concat([].slice.call(document.body ? document.body.children : []),
      [].slice.call(document.documentElement ? document.documentElement.children : []));
    for (var i = 0; i < kids.length; i++) ghost(kids[i]);
  }
  setTimeout(sweep, 300);
  setTimeout(sweep, 1500);
  setInterval(sweep, 5000);

  // A short list of the frames on the page, for the log (helps identify where ads come from).
  if (window === window.top) {
    setTimeout(function () {
      var f = document.querySelectorAll('iframe'), hosts = [];
      for (var i = 0; i < f.length && hosts.length < 12; i++) {
        try { hosts.push(new URL(f[i].src, location.href).host || f[i].src.slice(0, 30) || 'blank'); } catch (e) { hosts.push('?'); }
      }
      note('frames', hosts.join(', ') || 'none');
    }, 6000);
  }
})();
