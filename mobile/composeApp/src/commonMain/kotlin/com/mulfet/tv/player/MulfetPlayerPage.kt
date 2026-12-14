package com.mulfet.tv.player

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Builds the page the player web view loads: one iframe for the current server, a branded
 * loading screen over it, and a script that moves to the next server on its own when one fails.
 * The page talks to the app through [MULFET_NATIVE_HANDLER] with JSON strings:
 * `{type:"progress",t,d}`, `{type:"ended"}`, `{type:"episode",s,e}`, `{type:"close",t,d}`.
 */
internal fun buildMulfetPlayerHtml(
    sources: List<MulfetSource>,
    title: String,
    backdropUrl: String?,
    resumeSeconds: Long,
): String {
    val config = buildJsonObject {
        put("title", title)
        put("backdrop", backdropUrl?.takeIf { it.startsWith("https://") }.orEmpty())
        put("resume", resumeSeconds)
        put(
            "sources",
            buildJsonArray {
                sources.forEach { source ->
                    add(
                        buildJsonObject {
                            put("kind", source.kind)
                            put("url", source.url)
                            put("timeout", source.loadTimeoutMs)
                            put("reveal", source.revealAfterMs)
                        },
                    )
                }
            },
        )
    }.toString()
        // Keep the JSON from closing the <script> element it sits in.
        .replace("<", "\\u003c")
        .replace(">", "\\u003e")
    return MULFET_PLAYER_TEMPLATE.replace("__MULFET_CONFIG__", config)
}

internal const val MULFET_NATIVE_HANDLER = "mulfet"

private const val MULFET_PLAYER_TEMPLATE = """<!doctype html>
<html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no,viewport-fit=cover">
<style>
html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden;-webkit-user-select:none;user-select:none;-webkit-tap-highlight-color:transparent}
#stage{position:fixed;top:0;left:0;right:0;bottom:0;background:#000}
#stage iframe{position:absolute;top:0;left:0;width:100%;height:100%;border:0;background:#000}
#veil{position:fixed;top:0;left:0;right:0;bottom:0;z-index:5;display:flex;flex-direction:column;align-items:center;justify-content:center;background:#000 center/cover no-repeat;transition:opacity .35s ease}
#veil.off{opacity:0;pointer-events:none}
#veil .shade{position:absolute;top:0;left:0;right:0;bottom:0;background:radial-gradient(ellipse at center,rgba(12,6,24,.62),rgba(0,0,0,.94))}
#veil .box{position:relative;display:flex;flex-direction:column;align-items:center;gap:16px;padding:0 24px}
.brand{font:800 30px/1 -apple-system,system-ui,sans-serif;letter-spacing:1px;background:linear-gradient(90deg,#c4b5fd,#8b5cf6 50%,#ec4899);-webkit-background-clip:text;background-clip:text;color:transparent}
.ttl{color:#e5e7eb;font:600 15px/1.4 -apple-system,system-ui,sans-serif;max-width:78vw;text-align:center;opacity:.92}
.spin{width:36px;height:36px;border-radius:50%;border:3px solid rgba(139,92,246,.25);border-top-color:#8b5cf6;animation:sp .9s linear infinite}
@keyframes sp{to{transform:rotate(360deg)}}
.msg{color:#cbd5e1;font:500 14px/1.6 -apple-system,system-ui,sans-serif;text-align:center;max-width:78vw}
.btn{border:0;border-radius:999px;padding:10px 24px;font:600 14px -apple-system,system-ui,sans-serif;color:#fff;background:#8b5cf6}
#back{position:fixed;z-index:10;top:calc(env(safe-area-inset-top,0px) + 12px);left:calc(env(safe-area-inset-left,0px) + 12px);width:40px;height:40px;padding:0;border-radius:50%;border:0;background:rgba(0,0,0,.5);color:#fff;display:flex;align-items:center;justify-content:center;transition:opacity .4s}
#back.dim{opacity:.35}
[hidden]{display:none!important}
</style></head><body>
<div id="stage"></div>
<div id="veil"><div class="shade"></div><div class="box">
<div class="brand">MULFET TV</div>
<div class="ttl" id="ttl"></div>
<div class="spin" id="spin"></div>
<div class="msg" id="msg" hidden>تعذّر تشغيل هذا العنوان الآن. حاول مرة أخرى بعد قليل.</div>
<button class="btn" id="retry" hidden>إعادة المحاولة</button>
</div></div>
<button id="back" aria-label="Back"><svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M15 18l-6-6 6-6"/></svg></button>
<script>
(function(){
var CFG = __MULFET_CONFIG__;
var S = CFG.sources || [];
var VR = ['https://embed.vidrift.net','https://embed.vidrift.in'];
var i = -1, frame = null, playing = false, resumed = false, unmuted = false;
var tLoad = 0, tReveal = 0, tWatch = 0, tDim = 0;
var lastT = 0, lastD = 0, lastSent = 0, vrOrigin = VR[0];
var stage = document.getElementById('stage'), veil = document.getElementById('veil');
var back = document.getElementById('back'), spin = document.getElementById('spin');
var msg = document.getElementById('msg'), retry = document.getElementById('retry');
document.getElementById('ttl').textContent = CFG.title || '';
if (CFG.backdrop) { veil.style.backgroundImage = 'url("' + String(CFG.backdrop).replace(/["\\]/g, '') + '")'; }

function nativePost(o) {
  var s = JSON.stringify(o);
  try { if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.mulfet) { window.webkit.messageHandlers.mulfet.postMessage(s); return; } } catch (e) {}
  try { if (window.MulfetBridge) { window.MulfetBridge.postMessage(s); } } catch (e) {}
}
function cur() { return S[i] || null; }
function clearTimers() { clearTimeout(tLoad); clearTimeout(tReveal); clearTimeout(tWatch); }
function veilOn() { veil.classList.remove('off'); refreshBack(); }
function veilOff() { veil.classList.add('off'); refreshBack(); }
function refreshBack() {
  var c = cur();
  back.hidden = veil.classList.contains('off') && !!c && c.kind === 'vidrift';
  back.classList.remove('dim');
  clearTimeout(tDim);
  tDim = setTimeout(function () { back.classList.add('dim'); }, 3500);
}
back.addEventListener('click', function () { nativePost({ type: 'close', t: lastT, d: lastD }); });
retry.addEventListener('click', function () { msg.hidden = true; retry.hidden = true; spin.hidden = false; i = -1; next(); });

function next() {
  clearTimers();
  if (frame) { try { frame.src = 'about:blank'; } catch (e) {} if (frame.parentNode) frame.parentNode.removeChild(frame); frame = null; }
  i++;
  playing = false; resumed = false; unmuted = false;
  if (i >= S.length) { failAll(); return; }
  veilOn();
  var src = S[i];
  var f = document.createElement('iframe');
  f.setAttribute('allow', 'autoplay; fullscreen; encrypted-media; picture-in-picture');
  f.setAttribute('allowfullscreen', '');
  f.setAttribute('frameborder', '0');
  f.addEventListener('load', function () { if (f === frame) onFrameLoad(); });
  frame = f;
  f.src = src.url;
  stage.appendChild(f);
  tLoad = setTimeout(function () { if (!playing) next(); }, src.timeout);
}
function failAll() {
  frame = null;
  veilOn();
  back.hidden = false;
  spin.hidden = true; msg.hidden = false; retry.hidden = false;
  nativePost({ type: 'failed' });
}
function onFrameLoad() {
  var src = cur();
  if (!src) return;
  if (src.kind === 'vidrift') {
    if (!resumed && CFG.resume > 30) { resumed = true; toVidrift({ type: 'vidrift:resume', currentTime: CFG.resume }); }
  }
  if (playing) return;
  clearTimeout(tLoad);
  clearTimeout(tReveal);
  tReveal = setTimeout(function () {
    if (playing) return;
    veilOff();
    watch(src.kind === 'vidrift' ? 25000 : 30000);
  }, src.reveal);
  // The page loaded but nothing starts: give it a little longer before moving on.
  tLoad = setTimeout(function () { if (!playing && !veil.classList.contains('off')) next(); }, src.reveal + 15000);
}
function watch(ms) {
  clearTimeout(tWatch);
  tWatch = setTimeout(function () { if (!playing) next(); }, ms);
}
function started() {
  if (playing) return;
  playing = true;
  clearTimers();
  veilOff();
  var src = cur();
  if (src && src.kind !== 'vidrift' && !resumed && CFG.resume > 30) {
    resumed = true;
    try { frame.contentWindow.postMessage({ __mulfetCmd: 'seek', t: CFG.resume }, '*'); } catch (e) {}
  }
  nativePost({ type: 'started', kind: src ? src.kind : '' });
}
function failed() { if (!playing) next(); }
function time(t, d) {
  t = +t; d = +d;
  if (!(t >= 0) || !(d > 0) || !isFinite(d) || !isFinite(t)) return;
  lastT = t; lastD = d;
  var now = Date.now();
  if (now - lastSent > 10000) { lastSent = now; nativePost({ type: 'progress', t: t, d: d }); }
}
function ended() { nativePost({ type: 'ended', t: lastD || lastT, d: lastD }); }
function toVidrift(m) { try { frame.contentWindow.postMessage(m, vrOrigin); } catch (e) {} }

function fromCurrent(w) {
  if (!frame || !w) return false;
  var target = frame.contentWindow;
  for (var k = 0; k < 8 && w; k++) {
    if (w === target) return true;
    var p = null;
    try { p = w.parent; } catch (e) { return false; }
    if (!p || p === w) return false;
    w = p;
  }
  return false;
}

window.addEventListener('message', function (e) {
  if (!fromCurrent(e.source)) return;
  var d = e.data;
  if (typeof d === 'string') { try { d = JSON.parse(d); } catch (x) { return; } }
  if (!d || typeof d !== 'object') return;
  if (d.__mulfet) { onFrameEvent(d); return; }
  var type = typeof d.type === 'string' ? d.type : '';
  if (type.indexOf('vidrift:') === 0) {
    if (VR.indexOf(e.origin) < 0) return;
    vrOrigin = e.origin;
    onVidrift(type.substring(8), d);
    return;
  }
  if (type === 'PLAYER_EVENT' && d.data && typeof d.data === 'object') {
    var p = d.data, ev = p.event;
    if (ev === 'play' || ev === 'playing' || (ev === 'timeupdate' && +p.currentTime > 0)) started();
    if (ev === 'timeupdate' || ev === 'pause' || ev === 'seeked') time(p.currentTime, p.duration);
    if (ev === 'ended') ended();
    return;
  }
  if (cur() && cur().kind === 'videasy' && d.timestamp !== undefined && d.duration !== undefined) {
    if (+d.timestamp > 0) started();
    time(d.timestamp, d.duration);
  }
});

function onVidrift(t, d) {
  if (t === 'unpaused' || t === 'progress') {
    started();
    if (!unmuted) { unmuted = true; toVidrift({ type: 'vidrift:set', muted: false, volume: 1 }); }
  }
  if (t === 'progress' || t === 'paused') time(d.currentTime, d.duration || lastD);
  else if (t === 'wont-play') failed();
  else if (t === 'ended') ended();
  else if (t === 'exit') nativePost({ type: 'close', t: lastT, d: lastD });
  else if (t === 'episode') { lastT = 0; lastD = 0; nativePost({ type: 'episode', s: d.season, e: d.episode }); }
}

function onFrameEvent(d) {
  if (d.ev === 'playing') { started(); time(d.t, d.d); }
  else if (d.ev === 'time') { if (playing) time(d.t, d.d); }
  else if (d.ev === 'alive') { if (!playing) { clearTimeout(tLoad); watch(45000); } }
  else if (d.ev === 'touch') { if (!playing && veil.classList.contains('off')) watch(60000); }
  else if (d.ev === 'dead') { failed(); }
  else if (d.ev === 'ended') { var c = cur(); if (c && c.kind !== 'vidrift') ended(); }
}

if (!S.length) { failAll(); } else { next(); }
})();
</script>
</body></html>"""

/**
 * Runs at document start in every frame of the player page (iOS). In the server frames it
 * reports real playback to the page, keeps video inline, blocks pop-ups, seeks on request and
 * flags error pages, which is what lets the page tell a working server from a broken one.
 */
internal const val MULFET_FRAME_SCRIPT = """(function(){
if (window.__mulfetInjected) return;
window.__mulfetInjected = true;
try { window.open = function () { return null; }; } catch (e) {}
var topWin = window.top;
if (topWin === window) return;
function post(o) { try { o.__mulfet = 1; topWin.postMessage(o, '*'); } catch (e) {} }
try {
  var origPlay = HTMLMediaElement.prototype.play;
  HTMLMediaElement.prototype.play = function () {
    try { this.playsInline = true; this.setAttribute('playsinline', ''); this.setAttribute('webkit-playsinline', ''); } catch (e) {}
    return origPlay.apply(this, arguments);
  };
} catch (e) {}
var main = null, sentPlaying = false, lastTick = 0, lastTouch = 0;
function isMain(v) { var d = v.duration; return d === Infinity || (isFinite(d) && d > 150); }
function isVideo(v) { return v && v.tagName === 'VIDEO'; }
document.addEventListener('playing', function (ev) {
  var v = ev.target;
  if (!isVideo(v)) return;
  if (isMain(v)) { main = v; if (!sentPlaying) { sentPlaying = true; post({ ev: 'playing', t: v.currentTime, d: v.duration }); } }
  else { post({ ev: 'alive' }); }
}, true);
document.addEventListener('timeupdate', function (ev) {
  var v = ev.target;
  if (!isVideo(v) || !isMain(v)) return;
  main = v;
  if (!sentPlaying && v.currentTime > 0.3 && !v.paused) { sentPlaying = true; post({ ev: 'playing', t: v.currentTime, d: v.duration }); }
  var now = Date.now();
  if (now - lastTick > 5000) { lastTick = now; post({ ev: 'time', t: v.currentTime, d: v.duration }); }
}, true);
document.addEventListener('ended', function (ev) {
  var v = ev.target;
  if (isVideo(v) && isMain(v)) post({ ev: 'ended', t: v.currentTime, d: v.duration });
}, true);
document.addEventListener('pointerdown', function () {
  var now = Date.now();
  if (now - lastTouch > 1000) { lastTouch = now; post({ ev: 'touch' }); }
}, true);
window.addEventListener('message', function (e) {
  var m = e.data;
  if (!m || typeof m !== 'object' || m.__mulfetCmd !== 'seek') return;
  var v = main;
  if (!v) {
    var vs = document.getElementsByTagName('video');
    for (var k = 0; k < vs.length; k++) { if (isMain(vs[k])) { v = vs[k]; break; } }
  }
  if (v && isFinite(v.duration) && v.duration > m.t + 30) { try { v.currentTime = m.t; } catch (x) {} }
  var fs = document.getElementsByTagName('iframe');
  for (var j = 0; j < fs.length; j++) { try { fs[j].contentWindow.postMessage(m, '*'); } catch (x) {} }
});
if (window.parent === topWin) {
  window.addEventListener('load', function () {
    setTimeout(function () {
      try {
        if (sentPlaying) return;
        if (document.getElementsByTagName('video').length || document.getElementsByTagName('iframe').length) return;
        var txt = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').trim();
        if (txt.length && txt.length < 400 && /(404|not found|unavailable|no (sources?|streams?|results|video)|could not|cannot be (played|found)|isn.t available|not available|error)/i.test(txt)) post({ ev: 'dead' });
      } catch (e) {}
    }, 3500);
  });
}
})();"""
