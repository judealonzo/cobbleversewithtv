/*
 * JudeTV early hook. The mod runs this in every frame of a website app as soon as the frame
 * starts loading, before the site's own scripts if it can. Ads hide their fake dialogs inside
 * "closed" shadow roots so page scripts can't see them; this makes every shadow root open so
 * kit/clean.js can find those dialogs and remove them.
 */
(function () {
  if (window.__jtvPre) return;
  window.__jtvPre = true;
  try {
    var orig = Element.prototype.attachShadow;
    if (!orig || orig.__jtv) return;
    var patched = function (init) {
      var o = {};
      if (init) for (var k in init) o[k] = init[k];
      o.mode = 'open';
      var root = orig.call(this, o);
      try { if (window.__jtvShadow) window.__jtvShadow(root); } catch (e) { }
      return root;
    };
    patched.__jtv = true;
    try { patched.toString = function () { return orig.toString(); }; } catch (e) { }
    Element.prototype.attachShadow = patched;
  } catch (e) { }
})();
