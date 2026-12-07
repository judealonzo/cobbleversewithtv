/*
 * JudeTV OS — the page shown on the TV.
 *
 * This page has NO logic of its own about what is selected or playing. The Minecraft server
 * owns the TV state; the mod pushes it here with pixeltv.setState(json) whenever it changes.
 * Everything below just draws that state, and every animation depends only on the state
 * (never on what happened before), so every player sees the same picture.
 */
(function () {
  'use strict';

  var $ = function (s, r) { return (r || document).querySelector(s); };
  var $$ = function (s, r) { return Array.prototype.slice.call((r || document).querySelectorAll(s)); };
  function el(tag, cls, html) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (html != null) e.innerHTML = html;
    return e;
  }
  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  }
  function icon(id) { return '<svg><use href="#' + id + '"/></svg>'; }
  function report(obj) { try { console.log('PIXELTV:' + JSON.stringify(obj)); } catch (e) { } }

  // App tiles keep their own colours in every theme.
  var APP_STYLE = {
    youtube: { bg: '#ffffff', img: 'icons/youtube-logo.png' },
    weather: { bg: '#2f80dd', img: 'icons/weather.png' },
    animenexus: { bg: '#000000', img: 'icons/animenexus.png', full: true },
    arcade:  { bg: '#f0941f', img: 'icons/arcade.png' },
    web:     { bg: '#5b5fe0', img: 'icons/web.png' }
  };
  function appStyle(id) { return APP_STYLE[id] || { bg: '#4b5058', img: '' }; }

  // ----------------------------------------------------------------- scale the 1280x720 design to the browser
  var tv = $('#tv'), root = $('#root');
  function fit() {
    var z = Math.min(window.innerWidth / 1280, window.innerHeight / 720) || 1;
    tv.style.zoom = z;
  }
  window.addEventListener('resize', fit);
  fit();

  // ----------------------------------------------------------------- clock (server time)
  var clockBase = { server: Date.now(), local: performance.now() };
  function serverNow() { return clockBase.server + (performance.now() - clockBase.local); }

  function fmtTime(sec) {
    sec = Math.max(0, Math.floor(sec || 0));
    var h = Math.floor(sec / 3600), m = Math.floor((sec % 3600) / 60), s = sec % 60;
    var ss = (s < 10 ? '0' : '') + s;
    return h > 0 ? h + ':' + (m < 10 ? '0' : '') + m + ':' + ss : m + ':' + ss;
  }

  // ----------------------------------------------------------------- state
  var S = null;           // latest state from the server
  var shown = null;       // which screen is on display ('launcher' | 'yt' | 'wx' | 'ph')
  var switchTimer = 0;
  var videoErr = '';

  window.pixeltv = {
    ready: true,
    setState: function (st) {
      if (typeof st === 'string') st = JSON.parse(st);
      var prev = S;
      S = st;
      clockBase = { server: st.serverNow, local: performance.now() };
      try { render(prev, st); } catch (e) { report({ k: 'jsError', msg: String(e && e.stack || e) }); }
    },
    clock: function (ms) {
      clockBase = { server: ms, local: performance.now() };
      report({ k: 'pong' }); // the mod restarts the page if it stops answering (a crashed or frozen tab)
      // ...or if its picture stops updating: flip a 1-pixel dot so there's always something new to draw.
      var beat = document.getElementById('beat');
      if (beat) beat.className = beat.className === 'on' ? '' : 'on';
    },
    videoError: function (msg) {
      videoErr = msg || '';
      renderPlayer();
    },
    videoSync: function (T, P, V, CC) { fallbackSync(T, P, V, CC); },
    /** The mod says whether the website app has drawn its first picture yet. */
    webReady: function (ready) {
      $('#webStatus').textContent = ready ? 'Ready' : 'Opening…';
    }
  };

  function screenFor(st) {
    if (st.screen === 'LAUNCHER') return 'launcher';
    if (st.appId === 'youtube') return 'yt';
    if (st.appId === 'weather') return 'wx';
    var app = st.apps.filter(function (a) { return a.id === st.appId; })[0];
    if (app && app.url) return 'web';
    return 'ph';
  }

  // ----------------------------------------------------------------- top-level render
  function render(prev, st) {
    tv.className = tv.className.replace(/\b(theme|layout)-\S+/g, '').trim();
    tv.classList.add('theme-' + st.theme, 'layout-' + st.layout);
    tv.classList.toggle('no-history', !(st.history && st.history.length));

    if (!st.powered) {
      if (prev && prev.powered) crtOff();
      else if (!root.classList.contains('crt-off')) tv.classList.add('is-off');
      ensureVideo(null);
      renderVolume();
      return;
    }
    tv.classList.remove('is-off');
    root.classList.remove('crt-off');
    document.body.classList.remove('crt-glow');
    if ((!prev || !prev.powered) && serverNow() - st.poweredAt < 2500) boot();

    var target = screenFor(st);
    if (shown === null) {
      showScreen(target);
    } else if (target !== shown && !switchTimer) {
      var fromLauncher = shown === 'launcher';
      if (fromLauncher) {
        // "Fade into the app": the chosen tile grows, the screen dips to black, the app fades in.
        var t = $('.app.sel', layoutRoot());
        if (t) t.classList.add('launching');
      }
      $('#fade').classList.add('on');
      switchTimer = setTimeout(function () {
        switchTimer = 0;
        showScreen(screenFor(S));
        $$('.app.launching').forEach(function (x) { x.classList.remove('launching'); });
        $('#fade').classList.remove('on');
        renderAll();
      }, fromLauncher ? 340 : 180);
    }
    renderAll();
  }

  function renderAll() {
    if (!S) return;
    var inPlayer = shown === 'yt' && S.yt.page === 'PLAYER';
    tv.classList.toggle('in-app', shown !== 'launcher');
    tv.dataset.shown = shown || '';
    tv.classList.toggle('in-player', inPlayer);
    tv.classList.toggle('tab-settings', shown === 'launcher' && S.railIndex === 1);
    renderLauncher();
    renderYouTube();
    renderWeather();
    renderPlaceholder();
    renderWebApp();
    renderHints();
    renderToasts();
    renderVolume();
  }

  function showScreen(name) {
    shown = name;
    $('#launcher').classList.toggle('active', name === 'launcher');
    $('#ytApp').classList.toggle('active', name === 'yt');
    $('#weatherApp').classList.toggle('active', name === 'wx');
    $('#placeholderApp').classList.toggle('active', name === 'ph');
    $('#webApp').classList.toggle('active', name === 'web');
  }

  function layoutRoot() { return S && S.layout === 'jude' ? $('#dockRow') : $('#appsRow'); }

  // ----------------------------------------------------------------- boot + CRT power-off
  function boot() {
    var b = $('#boot');
    b.classList.remove('on');
    void b.offsetWidth; // restart the animation
    b.classList.add('on');
    setTimeout(function () { b.classList.remove('on'); }, 2200);
  }

  function crtOff() {
    tv.classList.remove('is-off');
    root.classList.add('crt-off');
    setTimeout(function () { document.body.classList.add('crt-glow'); }, 520);
    setTimeout(function () {
      if (S && !S.powered) tv.classList.add('is-off');
      root.classList.remove('crt-off');
      document.body.classList.remove('crt-glow');
    }, 1450);
  }

  // ----------------------------------------------------------------- list helper
  // Rebuilds a container's children only when the set of items changes; returns the children.
  function syncList(container, items, keyFn, build) {
    var key = items.map(keyFn).join('|');
    if (container.dataset.key !== key) {
      container.dataset.key = key;
      container.innerHTML = '';
      items.forEach(function (it, i) { container.appendChild(build(it, i)); });
    }
    return Array.prototype.slice.call(container.children);
  }

  function setSel(children, index, active) {
    children.forEach(function (c, i) { c.classList.toggle('sel', active && i === index); });
  }

  /** Horizontal scroll that depends only on the focused index (identical on every client). */
  function rowOffset(index, count, pitch, viewport, keepSlots) {
    var maxScroll = Math.max(0, count * pitch - viewport + 40);
    return Math.max(0, Math.min(maxScroll, index * pitch - keepSlots * pitch));
  }

  function tileHtml(app) {
    var st = appStyle(app.id);
    return '<div class="tile app-' + esc(app.id) + (st.full ? ' full' : '') + '" style="--tile-bg:' + st.bg + '">'
      + (st.img ? '<img src="' + st.img + '" alt="">' : '')
      + (app.placeholder ? '<div class="soon">Soon</div>' : '') + '</div>';
  }

  function appTile(app) {
    return el('div', 'app', tileHtml(app) + '<div class="name">' + esc(app.name) + '</div>');
  }

  function thumbUrl(id, q) { return 'https://i.ytimg.com/vi/' + encodeURIComponent(id) + '/' + (q || 'mqdefault') + '.jpg'; }

  function videoCard(v, opts) {
    opts = opts || {};
    var c = el('div', 'vcard');
    var badge = v.live ? '<div class="dur live">LIVE</div>' : (v.duration ? '<div class="dur">' + fmtTime(v.duration) + '</div>' : '');
    var resume = (opts.resume && v.duration) ? '<div class="resume" style="width:' + Math.min(100, 100 * v.resume / v.duration).toFixed(1) + '%"></div>' : '';
    c.innerHTML = '<div class="thumb" style="background-image:url(\'' + thumbUrl(v.id) + '\')">' + badge + resume + '</div>'
      + '<div class="vtitle">' + esc(v.title) + '</div>';
    return c;
  }

  function skeletonCard() {
    return el('div', 'vcard skeleton', '<div class="thumb"></div><div class="vtitle"></div>');
  }

  // ----------------------------------------------------------------- launcher
  function renderLauncher() {
    var st = S;
    var railFocused = st.railFocused;
    $('#tabTitle').textContent = st.railIndex === 1 ? 'Settings' : 'Home';
    var rail = $('#rail');
    rail.classList.toggle('focused', railFocused);
    $$('.rail-item', rail).forEach(function (it, i) {
      it.classList.toggle('sel', railFocused && i === st.railIndex);
      it.classList.toggle('current', i === st.railIndex);
    });
    $('#homeTab').classList.toggle('active', st.railIndex === 0);
    $('#settingsTab').classList.toggle('active', st.railIndex === 1);
    var contentFocused = !railFocused;
    var appsActive = contentFocused && st.railIndex === 0 && st.homeRow === 0;

    // Claude's version: app row + continue watching
    var appsTrack = $('#appsRow .track');
    var tiles = syncList(appsTrack, st.apps, function (a) { return a.id; }, appTile);
    if (st.layout !== 'jude') {
      setSel(tiles, st.appIndex, appsActive);
      appsTrack.style.transform = 'translateX(' + (-rowOffset(st.appIndex, tiles.length, 186, 1112, 2)) + 'px)';
    }

    var hTrack = $('#historyRow .track');
    var hist = st.history || [];
    var cards = syncList(hTrack, hist, function (v) { return v.id + ':' + Math.round(v.resume || 0); }, function (v) { return videoCard(v, { resume: true }); });
    var histActive = contentFocused && st.railIndex === 0 && st.homeRow === 1;
    setSel(cards, st.historyIndex, histActive);
    hTrack.style.transform = 'translateX(' + (-rowOffset(st.historyIndex, cards.length, 262, 1112, 1)) + 'px)';

    // Jude's version: preview + dock
    var dockTrack = $('#dockRow .track');
    var dock = syncList(dockTrack, st.apps, function (a) { return a.id; }, appTile);
    if (st.layout === 'jude') {
      setSel(dock, st.appIndex, appsActive);
      // Unselected apps take 152px, the popped-out one 228px; keep the selected one centred
      // in the space right of the side menu.
      var centre = st.appIndex * 152 + 114;
      dockTrack.style.transform = 'translateX(' + (684 - centre) + 'px)';
      var app = st.apps[Math.max(0, Math.min(st.apps.length - 1, st.appIndex))];
      var preview = $('#judePreview');
      if (preview.dataset.app !== app.id) {
        preview.dataset.app = app.id;
        var as = appStyle(app.id);
        preview.className = 'jude-preview app-' + app.id + (as.full ? ' full' : '');
        preview.style.setProperty('--tile-bg', as.bg);
        var pimg = as.big || as.img;
        preview.innerHTML = pimg ? '<img src="' + pimg + '" alt="">' : '';
        var n = $('#judeName'), d = $('#judeDesc');
        n.textContent = app.name; d.textContent = app.description || '';
        // replay the slide-in
        [n, d].forEach(function (x) { x.style.animation = 'none'; void x.offsetWidth; x.style.animation = ''; });
      }
      $('#judeTag').innerHTML = app.placeholder ? 'Coming soon' : '<span class="kc">OK</span> Open';
    }

    renderSettings(contentFocused && st.railIndex === 1);
  }

  var CONTROLS = [
    ['Arrows/WASD', 'Move'], ['Enter', 'OK'],
    ['Backspace', 'Back'], ['Space', 'Play/pause'],
    ['H', 'Home'], ['J / L', '−10s / +10s'],
    ['+ / −', 'Volume'], ['Scroll', 'Volume'],
    ['M', 'Mute'], ['C', 'Captions'],
    ['X', 'Hide player bar'], ['T or /', 'Search'],
    ['Z', 'Zoom to TV'], ['F', 'Fullscreen'],
    ['Tab', 'Show remote'], ['Esc', 'Close']
  ];
  // Anime Nexus is browsed with the mouse and keyboard in fullscreen.
  var WEB_CONTROLS = [
    ['Alt + \u2190', 'Back a page'], ['Alt + \u2192', 'Forward a page'],
    ['Esc', 'Leave fullscreen'], ['F', 'Browse again'],
    ['Mouse side buttons', 'Back / forward a page', true]
  ];

  function layoutPreviews(st) {
    return '<div class="layout-preview">'
      + '<div class="' + (st.layout === 'claude' ? 'on' : '') + '"><i style="left:8px;top:10px;width:10px;height:70px"></i><i style="left:26px;top:28px;width:22px;height:22px"></i><i class="hi" style="left:54px;top:24px;width:28px;height:28px"></i><i style="left:88px;top:28px;width:22px;height:22px"></i><i style="left:26px;top:66px;width:90px;height:16px;opacity:.5"></i></div>'
      + '<div class="' + (st.layout === 'jude' ? 'on' : '') + '"><i style="left:8px;top:10px;width:10px;height:70px"></i><i class="hi" style="left:26px;top:10px;width:46px;height:34px"></i><i style="left:78px;top:14px;width:50px;height:8px"></i><i style="left:78px;top:28px;width:40px;height:5px;opacity:.6"></i><i style="left:26px;top:66px;width:16px;height:16px"></i><i class="hi" style="left:48px;top:56px;width:26px;height:26px"></i><i style="left:80px;top:66px;width:16px;height:16px"></i></div>'
      + '</div><div class="layout-names"><span>Claude\'s version</span><span>Jude\'s version</span></div>'
      + '<div class="disclaimer">Jude\'s version was made with no help by AI.</div>';
  }

  var SETTING_HELP = {
    THEME: function () { return '<h3>Theme</h3>Changes the colors of the TV OS for everyone watching'; },
    LAYOUT: function (st) { return '<h3>Layout</h3>How the Home screen is arranged.' + layoutPreviews(st); },
    VOLUME: function () { return '<h3>Volume</h3>The TV\'s volume for everyone nearby. It gets quieter the further you walk away, and your own Minecraft volume sliders still apply.<br><br>Want it louder or quieter just for you? Right-click the TV and turn on <b>My own volume</b>.'; },
    TILT: function (st) {
      return '<h3>Screen tilt</h3>Tips the screen toward the couch. Positive tilts the top forward, negative tilts it up.'
        + '<div class="tilt-demo"><div class="mini-tv" style="transform: rotateX(' + (st.tilt) + 'deg)"></div></div>';
    },
    DIM: function (st) {
      return '<h3>Zoom dimming</h3>How dark everything around the TV gets when someone uses <b>Zoom to TV</b>. Only that player\'s view changes.'
        + '<div class="dim-demo"><div class="shade" style="opacity:' + (st.dim / 100) + '"></div><div class="set"></div></div>';
    },
    CLEAN: function (st) {
      return '<h3>Shader picture fix</h3>With a shader pack on, the pack recolours the TV and can make video look choppy. '
        + 'While someone watches with the remote open or in <b>Zoom to TV</b>, this draws the picture on top with its real colours and frame rate.'
        + '<br><br>Turn it off if the picture ever looks misplaced. It does nothing without shaders.';
    },
    LOCK: function (st) {
      return '<h3>Remote access</h3>' + (st.ownerName ? 'Owner: <b>' + esc(st.ownerName) + '</b><br><br>' : '')
        + 'When set to <b>Owner only</b>, other players can still watch but only the owner and server operators can use the remote.';
    },
    ABOUT: function (st) {
      function rows(list) {
        return list.map(function (r) {
          return '<div' + (r[2] ? ' class="wide"' : '') + '><span class="k">' + esc(r[0]) + '</span>' + esc(r[1]) + '</div>';
        }).join('');
      }
      return '<h3>' + esc(st.osName || 'JudeTV OS') + ' ' + esc(st.osVersion || '') + '</h3>'
        + 'Everything on this screen is shared: what you see is exactly what everyone near this TV sees, down to the second of the video. Made for Minecraft 1.21.1.'
        + '<div class="controls">' + rows(CONTROLS) + '</div>'
        + '<div class="controls-head">On Anime Nexus</div>'
        + '<div class="controls">' + rows(WEB_CONTROLS) + '</div>';
    }
  };

  function renderSettings(active) {
    var st = S;
    var list = $('#settingsList');
    var rows = syncList(list, st.settings, function (s) { return s.id; }, function (s) {
      var r = el('div', 'srow' + (s.adjustable ? ' adj' : ''));
      r.innerHTML = '<span class="lbl"></span><span class="edit-tag">Editing</span><span class="val"><span class="arrow">◀</span><span class="v"></span><span class="arrow">▶</span></span>';
      return r;
    });
    st.settings.forEach(function (s, i) {
      $('.lbl', rows[i]).textContent = s.label;
      $('.v', rows[i]).textContent = s.value;
      rows[i].classList.toggle('editing', !!st.settingsEditing && i === st.settingsIndex);
    });
    setSel(rows, st.settingsIndex, active);
    var cur = st.settings[Math.max(0, Math.min(st.settings.length - 1, st.settingsIndex))];
    var help = SETTING_HELP[cur.id];
    var html = help ? help(st) : '';
    var box = $('#settingsHelp');
    if (box.dataset.html !== html) { box.dataset.html = html; box.innerHTML = html; }
  }

  // ----------------------------------------------------------------- YouTube
  function renderYouTube() {
    var st = S, yt = st.yt;
    var rail = $('#ytRail');
    rail.classList.toggle('focused', yt.railFocused);
    var currentRail = yt.page === 'SEARCH' ? 0 : yt.page === 'SETTINGS' ? 3 : (yt.view === 'HISTORY' ? 2 : 1);
    $$('.rail-item', rail).forEach(function (it, i) {
      it.classList.toggle('sel', yt.railFocused && i === yt.railIndex);
      it.classList.toggle('current', i === currentRail);
    });
    rail.style.display = yt.page === 'PLAYER' ? 'none' : '';
    $('#ytBrowse').classList.toggle('active', yt.page === 'BROWSE');
    $('#ytSearch').classList.toggle('active', yt.page === 'SEARCH');
    $('#ytSettings').classList.toggle('active', yt.page === 'SETTINGS');
    $('#ytPlayer').classList.toggle('active', yt.page === 'PLAYER');

    if (yt.page === 'BROWSE') renderBrowse();
    if (yt.page === 'SEARCH') renderSearch();
    if (yt.page === 'SETTINGS') renderYtSettings();
    renderPlayer();
  }

  function renderBrowse() {
    var yt = S.yt;
    var active = !yt.railFocused;
    var inner = $('#shelves .shelves-inner');
    var shelfEls = syncList(inner, yt.shelves, function (s, i) { return i + ':' + s.title; }, function () {
      return el('div', 'shelf', '<h3></h3><div class="carousel"><div class="track"></div></div>');
    });
    var empty = $('#browseEmpty');
    empty.style.display = yt.shelves.length && yt.shelves.some(function (s) { return s.items.length || s.status === 'loading'; }) ? 'none' : 'block';
    empty.textContent = yt.view === 'HISTORY' ? 'Nothing watched yet. Videos you play show up here.' : 'No videos to show. Is the server connected to the internet?';

    var focused = null;
    yt.shelves.forEach(function (shelf, si) {
      var d = shelfEls[si];
      $('h3', d).innerHTML = esc(shelf.title) + (shelf.status === 'error' ? '<span class="err">Couldn\'t load</span>' : '');
      var track = $('.track', d);
      var items = shelf.items.length ? shelf.items : (shelf.status === 'loading' ? [0, 1, 2, 3, 4] : []);
      var cards = syncList(track, items, function (v, i) { return v && v.id ? v.id : 'sk' + i; }, function (v) {
        return v && v.id ? videoCard(v) : skeletonCard();
      });
      var idx = yt.shelfItem[Math.min(si, yt.shelfItem.length - 1)] || 0;
      var isCur = si === yt.shelfIndex;
      d.classList.toggle('cur', isCur);
      setSel(cards, idx, active && isCur && shelf.items.length > 0);
      track.style.transform = 'translateX(' + (-rowOffset(idx, cards.length, 262, 1140, 1)) + 'px)';
      if (isCur && shelf.items.length) focused = { v: shelf.items[Math.min(idx, shelf.items.length - 1)], shelf: shelf.title };
    });
    inner.style.transform = 'translateY(' + (-yt.shelfIndex * 230) + 'px)';

    var heroImg = $('#heroImg');
    if (focused) {
      var url = thumbUrl(focused.v.id, 'hqdefault');
      if (heroImg.dataset.url !== url) { heroImg.dataset.url = url; heroImg.style.backgroundImage = "url('" + url + "')"; }
      $('#heroKicker').textContent = focused.shelf;
      $('#heroTitle').textContent = focused.v.title;
      var meta = [focused.v.channel, focused.v.views, focused.v.age].filter(Boolean).join('  •  ');
      if (focused.v.live) meta = 'LIVE  •  ' + meta;
      else if (focused.v.duration) meta += '  •  ' + fmtTime(focused.v.duration);
      $('#heroMeta').textContent = meta;
    } else {
      heroImg.style.backgroundImage = 'none'; heroImg.dataset.url = '';
      $('#heroKicker').textContent = yt.view === 'HISTORY' ? 'History' : 'YouTube';
      $('#heroTitle').textContent = yt.shelves.some(function (s) { return s.status === 'loading'; }) ? 'Loading videos…' : 'Pick something to watch';
      $('#heroMeta').textContent = '';
    }
  }

  function renderSearch() {
    var yt = S.yt, se = yt.search;
    var text = se.text || '';
    $('#searchText').innerHTML = text ? esc(text) : '<span class="placeholder">Search YouTube</span>';
    var kb = $('#keyboard');
    var flat = [];
    se.keyboard.forEach(function (row, r) {
      row.forEach(function (k) { flat.push({ k: k, special: r === se.keyboard.length - 1 }); });
    });
    var keys = syncList(kb, flat, function (x) { return x.k; }, function (x) {
      var labels = { SPACE: 'SPACE', DEL: '⌫ DEL', CLEAR: 'CLEAR', SEARCH: 'SEARCH' };
      return el('div', 'key' + (x.special ? ' wide' : ''), x.special ? labels[x.k] : esc(x.k));
    });
    // the special row: 4 keys spread over 7 columns
    var spans = [2, 2, 1, 2];
    keys.slice(se.cols * (se.keyboard.length - 1)).forEach(function (k, i) { k.style.gridColumn = 'span ' + spans[i]; });
    var kbActive = !yt.railFocused && !se.inResults;
    setSel(keys, se.keyIndex, !yt.railFocused && !se.inResults);
    kb.classList.toggle('dim', !kbActive);

    var status;
    if (se.status === 'loading') status = 'Searching for “' + esc(se.query) + '”…';
    else if (se.status === 'error') status = 'Search failed. The server couldn\'t reach YouTube.';
    else if (se.status === 'done' && !se.results.length) status = 'No results for “' + esc(se.query) + '”.';
    else if (se.results.length) status = 'Results for “' + esc(se.query) + '”';
    else status = 'Start typing to search.';
    $('#searchStatus').innerHTML = status;

    var inner = $('#results .results-inner');
    var cards = syncList(inner, se.results, function (v) { return v.id; }, function (v) { return videoCard(v); });
    var resActive = !yt.railFocused && se.inResults;
    setSel(cards, se.resultIndex, true);
    $('#results').classList.toggle('dim', !resActive);
    var row = Math.floor(se.resultIndex / 3);
    inner.style.transform = 'translateY(' + (-Math.max(0, row - 1) * 164) + 'px)';
  }

  var YT_SETTING_DESC = [
    'When a video ends, the next one in the list starts for everyone watching.',
    'Shows subtitles on the video for everyone watching (when the video has them). You can also press CC on the remote or in the player.'
  ];

  function renderYtSettings() {
    var yt = S.yt;
    var list = $('#ytsList');
    var rows = syncList(list, yt.settings, function (r) { return r.label; }, function () {
      return el('div', 'yts-row', '<span class="l"></span><span class="st"></span><span class="sw"></span>');
    });
    yt.settings.forEach(function (r, i) {
      $('.l', rows[i]).textContent = r.label;
      $('.st', rows[i]).textContent = r.value;
      rows[i].classList.toggle('on', /^on$/i.test(r.value));
    });
    setSel(rows, yt.settingsIndex, !yt.railFocused);
    $('#ytsDesc').textContent = YT_SETTING_DESC[yt.settingsIndex] || '';
  }

  // ----------------------------------------------------------------- player
  var frame = null, frameId = '', fallback = { t: 0, at: 0 }, lastCC = null;

  function embedUrl(id, start) {
    return 'https://www.youtube.com/embed/' + encodeURIComponent(id)
      // mute=1: the player starts silent and the mod sets the right volume a moment later (it
      // used to start at full volume for a split second).
      + '?autoplay=1&mute=1&controls=0&disablekb=1&fs=0&rel=0&iv_load_policy=3&modestbranding=1&playsinline=1&cc_load_policy=0'
      + '&enablejsapi=1&origin=' + encodeURIComponent(location.origin) + '&start=' + Math.max(0, Math.floor(start || 0));
  }

  function ensureVideo(video, start) {
    var wrap = $('#videoLayer');
    if (!video) {
      if (frame) { wrap.innerHTML = ''; frame = null; frameId = ''; lastCC = null; }
      return;
    }
    if (frameId === video.id && frame) return;
    videoErr = '';
    lastCC = null;
    wrap.innerHTML = '';
    frame = document.createElement('iframe');
    frame.name = 'ptv-yt';
    frame.id = 'ptv-yt';
    frame.allow = 'autoplay; encrypted-media';
    frame.referrerPolicy = 'strict-origin-when-cross-origin';
    frame.src = embedUrl(video.id, start);
    frame.addEventListener('load', function () {
      try { frame.contentWindow.postMessage(JSON.stringify({ event: 'listening', id: 1, channel: 'widget' }), '*'); } catch (e) { }
    });
    wrap.appendChild(frame);
    frameId = video.id;
    report({ k: 'frame', id: video.id });
  }

  function currentPos() {
    var p = S.yt.player;
    if (!p.video) return 0;
    var pos = p.anchorPos;
    var now = serverNow();
    if (p.playing && now > p.anchorMs) pos += (now - p.anchorMs) / 1000;
    if (p.video.duration > 0) pos = Math.min(pos, p.video.duration);
    return Math.max(0, pos);
  }

  function overlayVisible() {
    var p = S.yt.player;
    return !p.overlayHidden && (serverNow() < p.overlayUntil || !p.playing);
  }

  function renderPlayer() {
    if (!S) return;
    var yt = S.yt, p = yt.player;
    var inPlayer = S.powered && S.screen === 'APP' && S.appId === 'youtube' && yt.page === 'PLAYER' && p.video;
    ensureVideo(inPlayer ? p.video : null, inPlayer ? currentPos() : 0);
    if (!inPlayer) return;
    var now = serverNow();
    $('#poTitle').textContent = p.video.title;
    $('#poChannel').textContent = p.video.channel;
    $('#playerWait').classList.toggle('on', p.playing && now < p.anchorMs - 50);
    var err = $('#playerError');
    err.classList.toggle('on', !!videoErr);
    err.textContent = videoErr;
    var overlayOn = overlayVisible();
    var ov = $('#playerOverlay');
    ov.classList.toggle('on', overlayOn);
    ov.classList.toggle('paused', !p.playing);
    $('#poControls .pp use').setAttribute('href', p.playing ? '#i-pause' : '#i-play');
    $$('#poControls .po-btn').forEach(function (b, i) { b.classList.toggle('sel', overlayOn && p.row === 0 && i === p.controlIndex); });
    $('#poControls .cc').classList.toggle('on', !!p.captions);
    var up = $('#poUpNext');
    up.classList.toggle('on', overlayOn && p.row === 1);
    var track = $('#upNextRow .track');
    var cards = syncList(track, p.queue, function (v) { return v.id; }, function (v) { return videoCard(v); });
    cards.forEach(function (c, i) { c.classList.toggle('now', i === p.queueIndex); });
    setSel(cards, p.upNextIndex, p.row === 1);
    track.style.transform = 'translateX(' + (-rowOffset(p.upNextIndex, cards.length, 216, 1160, 1)) + 'px)';
    updateProgress();
  }

  function updateProgress() {
    if (!S || !S.yt.player.video) return;
    var p = S.yt.player;
    var pos = currentPos(), dur = p.video.duration;
    var pct = dur > 0 ? Math.min(100, 100 * pos / dur) : (p.video.live ? 100 : 0);
    $('#poFill').style.width = pct + '%';
    $('#poKnob').style.left = pct + '%';
    $('#poTime').textContent = p.video.live ? 'LIVE' : fmtTime(pos);
    $('#poDur').textContent = dur > 0 ? fmtTime(dur) : (p.video.live ? '' : '--:--');
  }

  // Backup sync used only if the mod can't reach inside the YouTube frame directly.
  window.addEventListener('message', function (ev) {
    if (!frame || ev.source !== frame.contentWindow) return;
    var d;
    try { d = typeof ev.data === 'string' ? JSON.parse(ev.data) : ev.data; } catch (e) { return; }
    if (!d) return;
    if (d.event === 'infoDelivery' && d.info && typeof d.info.currentTime === 'number') {
      fallback.t = d.info.currentTime; fallback.at = performance.now();
      if (d.info.duration) report({ k: 'dur', id: frameId, dur: d.info.duration });
    }
    if (d.event === 'onError') report({ k: 'err', id: frameId, code: d.info });
  });

  function ytCommand(func, args) {
    if (!frame) return;
    try { frame.contentWindow.postMessage(JSON.stringify({ event: 'command', func: func, args: args || [], id: 1, channel: 'widget' }), '*'); } catch (e) { }
  }

  function fallbackSync(T, P, V, CC) {
    if (!frame) return;
    if (V <= 0.001) ytCommand('mute');
    else { ytCommand('unMute'); ytCommand('setVolume', [Math.round(V * 100)]); }
    var est = fallback.t + (P ? (performance.now() - fallback.at) / 1000 : 0);
    if (T >= 0 && (fallback.at === 0 || Math.abs(est - T) > 1.5)) ytCommand('seekTo', [Math.max(0, T), true]);
    ytCommand(P ? 'playVideo' : 'pauseVideo');
    if (CC !== undefined && CC !== lastCC) {
      lastCC = CC;
      if (CC) { ytCommand('loadModule', ['captions']); ytCommand('setOption', ['captions', 'reload', true]); }
      else ytCommand('unloadModule', ['captions']);
    }
  }

  // ----------------------------------------------------------------- weather
  var WX_NAME = { clear: 'Clear', rain: 'Rain', thunder: 'Thunderstorm', snow: 'Snow', dry: 'Dry' };

  function wxNight(tod) { tod = ((tod % 24000) + 24000) % 24000; return tod >= 12600 && tod < 23400; }
  function wxDusk(tod) { tod = ((tod % 24000) + 24000) % 24000; return (tod >= 11800 && tod < 13000) || (tod >= 22800 && tod < 23600); }
  function wxIcon(cond, night) {
    if (cond === 'clear') return night ? 'wx-moon' : 'wx-sun';
    if (cond === 'rain') return 'wx-rain';
    if (cond === 'thunder') return 'wx-thunder';
    if (cond === 'snow') return 'wx-snow';
    return 'wx-cloud';
  }
  function mcClock(tod) {
    tod = ((tod % 24000) + 24000) % 24000;
    var hours = Math.floor(tod / 1000 + 6) % 24, mins = Math.floor((tod % 1000) * 60 / 1000);
    return ((hours % 12) || 12) + ':' + (mins < 10 ? '0' : '') + mins + (hours < 12 ? ' AM' : ' PM');
  }
  function mcHour(tod) {
    tod = ((tod % 24000) + 24000) % 24000;
    var hours = Math.floor(tod / 1000 + 6) % 24;
    return ((hours % 12) || 12) + (hours < 12 ? ' AM' : ' PM');
  }

  /**
   * Cobblemon's Moon Ball: x4 on a full moon, x2.5 on the gibbous moons, x1.5 on the quarter moons,
   * x1 otherwise, and only at night (from 6 PM, time 12000, until 6 AM). Minecraft's moon phase
   * changes at 6 AM, so in the daytime "tonight" uses today's phase.
   */
  function moonBall(phase) {
    phase = ((phase % 8) + 8) % 8;
    return phase === 0 ? 4 : (phase === 1 || phase === 7) ? 2.5 : (phase === 2 || phase === 6) ? 1.5 : 1;
  }

  function renderWeather() {
    var app = $('#weatherApp');
    var w = S.weather;
    if (!w) {
      app.className = 'screen app-screen' + (shown === 'wx' ? ' active' : '') + ' day clear';
      $('#wxCond').textContent = 'Checking the sky…';
      $('#wxTemp').textContent = '--';
      return;
    }
    // The in-game clock keeps moving between snapshots (20 ticks per second).
    var elapsedTicks = w.daylightCycle ? Math.max(0, (serverNow() - w.capturedAt) / 50) : 0;
    var tod = w.timeOfDay + elapsedTicks;
    var day = w.day + Math.floor(tod / 24000);
    var night = wxNight(tod);
    app.className = 'screen app-screen' + (shown === 'wx' ? ' active' : '') + ' ' + w.condition
      + (night ? ' night' : (wxDusk(tod) ? ' dusk' : ' day'));
    $('#wxBiome').textContent = w.biome;
    $('#wxIcon use').setAttribute('href', '#' + wxIcon(w.condition, night));
    $('#wxTemp').textContent = w.tempF;
    $('#wxTempC').textContent = w.tempC + '°C';
    $('#wxCond').textContent = w.condition === 'dry' ? 'Dry (it\'s raining elsewhere)' : (WX_NAME[w.condition] || w.condition);
    $('#wxTime').textContent = mcClock(tod);
    $('#wxDay').textContent = 'Day ' + day + (w.daylightCycle ? '' : ' (time stopped)');
    var dayTime = ((tod % 24000) + 24000) % 24000;
    var isNight = dayTime >= 12000; // Cobblemon's own day/night check for the Moon Ball
    var mult = moonBall(w.moonPhase);
    var ball = $('#wxBall');
    var active = isNight && mult > 1;
    ball.classList.toggle('active', active);
    ball.classList.toggle('none', mult === 1);
    $('#wxBallWhen').textContent = active ? 'Active' : 'Tonight';
    $('#wxBallPhase').textContent = w.moon;
    $('#wxBallVal').textContent = mult + '\u00d7';
    var level = mult >= 4 ? 3 : mult >= 2.5 ? 2 : mult >= 1.5 ? 1 : 0;
    $$('#wxBallMeter i').forEach(function (b, i) { b.classList.toggle('on', i < level); });
    $('#wxBallNote').textContent = mult === 1 ? 'No catch bonus tonight' : isNight ? 'Catch bonus until 6 AM' : 'Catch bonus from 6 PM';
    $('#wxNext').textContent = w.nextChange;
    var fc = $('#wxForecast');
    var key = w.capturedAt + ':' + w.forecast.join(',');
    if (fc.dataset.key !== key) {
      fc.dataset.key = key;
      fc.innerHTML = w.forecast.map(function (c, i) {
        var t = w.timeOfDay + (i + 1) * 1000;
        return '<div class="wx-hour"><div class="t">' + mcHour(t) + '</div><svg><use href="#' + wxIcon(c, wxNight(t)) + '"/></svg><div class="c">'
          + esc(WX_NAME[c] || c) + '</div></div>';
      }).join('');
    }
  }

  // ----------------------------------------------------------------- website apps
  function renderWebApp() {
    var app = S.apps.filter(function (a) { return a.id === S.appId; })[0];
    if (!app || !app.url) return;
    var st = appStyle(app.id);
    var logo = $('#webLogo');
    var src = st.big || st.img || '';
    if (logo.getAttribute('src') !== src) logo.setAttribute('src', src);
    $('#webName').textContent = app.name;
  }

  // ----------------------------------------------------------------- placeholder app
  function renderPlaceholder() {
    var app = S.apps.filter(function (a) { return a.id === S.appId; })[0];
    if (!app || !app.placeholder) return;
    var st = appStyle(app.id);
    var ic = $('#phIcon');
    if (ic.dataset.app !== app.id) {
      ic.dataset.app = app.id;
      ic.style.setProperty('--tile-bg', st.bg);
      ic.innerHTML = st.img ? '<img src="' + st.img + '" alt="">' : '';
    }
    $('#phName').textContent = app.name;
  }

  // ----------------------------------------------------------------- hints (OK / Back keycaps)
  function kc(t) { return '<span class="kc">' + t + '</span>'; }
  function hint(key, text) { return '<div class="h">' + kc(key) + esc(text) + '</div>'; }
  var OK = 'OK', BACK = 'Back', LR = '◀ ▶', UD = '▲ ▼';

  function renderHints() {
    var st = S, h = '';
    var hints = $('#hints');
    if (shown === 'launcher') {
      if (st.railFocused) h = hint(UD, 'Switch') + hint(OK, 'Open');
      else if (st.railIndex === 1) {
        var cur = st.settings[st.settingsIndex] || {};
        if (st.settingsEditing) h = hint(LR, 'Change') + hint(OK, 'Done');
        else h = (cur.adjustable ? hint(OK, 'Edit') : '') + hint(BACK, 'Menu');
      } else h = hint(LR, 'Browse') + hint(OK, 'Open') + hint(BACK, 'Menu');
    } else if (shown === 'yt') {
      var yt = st.yt;
      if (yt.page === 'PLAYER') h = hint(OK, yt.player.playing ? 'Pause' : 'Play') + hint(LR, '10s') + hint(BACK, 'Exit');
      else if (yt.railFocused) h = hint(OK, 'Open') + hint(BACK, 'Exit YouTube');
      else if (yt.page === 'SETTINGS') h = hint(OK, 'Change') + hint(BACK, 'Menu');
      else if (yt.page === 'SEARCH' && !yt.search.inResults) h = hint(OK, 'Type') + hint(BACK, 'Menu');
      else h = hint(OK, 'Play') + hint(BACK, 'Menu');
    } else if (shown === 'web') {
      h = hint('Home', 'Leave');
    } else if (shown === 'wx') {
      h = hint(OK, 'Refresh') + hint(BACK, 'Home');
    } else if (shown === 'ph') {
      h = hint(BACK, 'Home');
    }
    if (hints.dataset.h !== h) { hints.dataset.h = h; hints.innerHTML = h; }
    var hide = shown === 'yt' && st.yt.page === 'PLAYER' && !overlayVisible();
    hints.classList.toggle('hidden', hide || !st.powered);
  }

  // ----------------------------------------------------------------- notifications
  // Switch-style cards in the top-right corner. A new one slides in from the right under the ones
  // already up (three at most; the server drops the oldest), and each slides back out to the right
  // when its time is up. The remote's hide button clears them for everyone, and then they leave fast.
  var TOAST_ICON = { power: 'i-power', play: 'i-play', resume: 'i-play', pause: 'i-pause', search: 'i-search',
    lock: 'i-lock', denied: 'i-lock', unlock: 'i-unlock', cc: 'i-cc', autoplay: 'i-autoplay', error: 'i-alert' };
  var TOAST_GAP = 10, toastEls = {};
  function renderToasts() {
    var box = $('#toasts');
    var now = serverNow();
    var live = (S && S.powered ? S.toasts : []).filter(function (t) { return t.until > now; }).slice(-3);
    var keep = {};
    live.forEach(function (t) { keep[t.id] = true; });
    var fast = !!(S && S.toastsClearedAt && now - S.toastsClearedAt < 1500);
    Object.keys(toastEls).forEach(function (id) {
      if (keep[id]) return;
      var n = toastEls[id];
      delete toastEls[id];
      n.classList.remove('in');
      n.classList.add('gone');
      n.classList.toggle('fast', fast);
      setTimeout(function () { n.remove(); }, 600);
    });
    var y = 0;
    live.forEach(function (t) {
      var n = toastEls[t.id], fresh = !n;
      if (fresh) {
        n = el('div', 'toast');
        n.innerHTML = '<div class="ti"><svg><use/></svg></div><div class="tt"><div class="tx"></div><div class="ts"></div></div>';
        box.appendChild(n);
        toastEls[t.id] = n;
      }
      var kind = 'toast k-' + (t.kind || 'info') + (fresh ? '' : ' in');
      if (n.className !== kind) n.className = kind;
      var icon = '#' + (TOAST_ICON[t.kind] || 'i-judetv');
      var use = $('use', n);
      if (use.getAttribute('href') !== icon) use.setAttribute('href', icon);
      var tx = $('.tx', n), ts = $('.ts', n);
      if (tx.textContent !== t.text) tx.textContent = t.text;
      if (ts.textContent !== (t.sub || '')) ts.textContent = t.sub || '';
      n.style.setProperty('--y', y + 'px');
      if (fresh) { void n.offsetWidth; n.classList.add('in'); }   // start off to the right, then slide in
      y += n.offsetHeight + TOAST_GAP;
    });
  }

  // ----------------------------------------------------------------- volume bar
  // Slides down when the volume changes and stays out while it keeps changing (the class just
  // stays on), then slides back up once nobody has touched it for a moment.
  var VOL_SHOW_MS = 1800, volTimer = 0;
  function renderVolume() {
    var osd = $('#volOsd');
    var visible = !!(S && S.powered && S.volumeAt && serverNow() < S.volumeAt + VOL_SHOW_MS);
    if (S) {
      var v = Math.max(0, Math.min(100, S.volume));
      $('#volFill').style.width = (S.muted ? 0 : v) + '%';
      $('#volNum').textContent = S.muted ? '0' : String(v);
      var ic = S.muted || v === 0 ? 'i-mute' : v < 34 ? 'i-vol1' : v < 67 ? 'i-vol2' : 'i-vol3';
      $('use', osd).setAttribute('href', '#' + ic);
      osd.classList.toggle('muted', !!S.muted);
    }
    osd.classList.toggle('show', visible);
    clearTimeout(volTimer);
    if (visible) volTimer = setTimeout(renderVolume, Math.max(30, S.volumeAt + VOL_SHOW_MS - serverNow() + 10));
  }

  // ----------------------------------------------------------------- clock
  function tickClock() {
    var d = new Date(serverNow());
    var h = d.getHours(), m = d.getMinutes();
    var txt = ((h % 12) || 12) + ':' + (m < 10 ? '0' : '') + m + (h < 12 ? ' am' : ' pm');
    var c = $('#clock');
    if (c.textContent !== txt) c.textContent = txt;
  }

  setInterval(function () {
    if (!S) return;
    tickClock();
    renderToasts();
    if (S.yt && S.yt.page === 'PLAYER') { renderPlayer(); renderHints(); }
    if (shown === 'wx') renderWeather();
  }, 250);
  tickClock();
  report({ k: 'ready' });
})();
