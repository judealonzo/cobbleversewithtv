/*
 * JudeTV website video sync. The mod runs this in every frame of a website app ~4 times a
 * second. It sets the TV volume on everything that plays sound, and for the episode player
 * (the biggest video longer than 90 seconds):
 *   L (leader): report play/pause and the time whenever they change, and run remote commands;
 *   F (follower): stay on the shared clock (P = playing, T = where it should be now).
 */
(function (V, L, F, P, T, CMD) {
  var w0 = window;
  V = Math.max(0, Math.min(1, V));
  w0.__jtvV = V;
  // If the site's own player puts the volume back up (some do when they buffer, seek or switch
  // quality), put it straight back down instead of waiting for the next run: that used to blast
  // full volume for a moment.
  if (!w0.__jtvVolGuard) {
    w0.__jtvVolGuard = true;
    var fix = function (e) {
      var m = e.target, t = w0.__jtvV, n = Date.now();
      if (t == null || !m || !('volume' in m) || (m.__jtvVolAt && n - m.__jtvVolAt < 80)) return;
      if (m.volume > t + 0.04 || (t <= 0.001) !== m.muted) { m.__jtvVolAt = n; m.volume = t; m.muted = t <= 0.001; }
    };
    document.addEventListener('volumechange', fix, true);
    document.addEventListener('play', fix, true);
    document.addEventListener('loadedmetadata', fix, true);
  }
  var media = document.querySelectorAll('video,audio');
  var best = null, area = 0;
  for (var i = 0; i < media.length; i++) {
    var m = media[i];
    try {
      if (Math.abs(m.volume - V) > 0.003) m.volume = V;
      if (m.muted !== (V <= 0.001)) m.muted = V <= 0.001;
    } catch (e) { }
    if (m.tagName !== 'VIDEO') continue;
    var d = m.duration;
    if (!(d > 90 || d === Infinity)) continue;
    var r = m.getBoundingClientRect(), a = r.width * r.height;
    if (a > area) { area = a; best = m; }
  }
  if (!best) return;
  var w = window;
  if (CMD) {
    if (CMD === 'PLAY_PAUSE') { if (best.paused) best.play().catch(function () { }); else best.pause(); }
    else if (CMD === 'REWIND') best.currentTime = Math.max(0, best.currentTime - 10);
    else if (CMD === 'FAST_FORWARD') best.currentTime = Math.min(isFinite(best.duration) ? best.duration - 1 : 1e9, best.currentTime + 10);
    w.__jtvRep = null;
    return;
  }
  if (L) {
    // Buffering counts as paused, so everyone waits for the leader.
    var pos = best.currentTime, pl = !best.paused && !best.ended && best.readyState >= 3;
    var now = performance.now(), last = w.__jtvRep;
    var pred = last ? last.pos + (last.pl ? (now - last.at) / 1000 : 0) : -99;
    if (!last || last.pl !== pl || Math.abs(pred - pos) > 0.75 || now - last.at > 15000) {
      w.__jtvRep = { pos: pos, pl: pl, at: now };
      console.log('PIXELTV:' + JSON.stringify({ k: 'webvideo', pos: pos, playing: pl, dur: isFinite(best.duration) ? best.duration : 0 }));
    }
    return;
  }
  if (!F) return;
  var dt = T - best.currentTime;
  if (P) {
    if (Math.abs(dt) > 1.0) { best.currentTime = T; best.playbackRate = 1; }
    else if (Math.abs(dt) > 0.08) best.playbackRate = Math.max(0.9, Math.min(1.1, 1 + dt * 0.6));
    else if (best.playbackRate !== 1) best.playbackRate = 1;
    if (best.paused) best.play().catch(function () { });
  } else {
    if (!best.paused) best.pause();
    if (best.playbackRate !== 1) best.playbackRate = 1;
    if (Math.abs(dt) > 0.25) best.currentTime = T;
  }
})
