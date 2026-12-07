/*
 * JudeTV YouTube sync. The mod runs this inside the YouTube player frame ~4 times a second, with
 * (T = where the video should be now in seconds or -1 for live, P = playing, V = volume 0..1,
 * CC = captions on, ID = video id). It hides YouTube's own on-screen chrome (the TV OS draws its
 * own controls), keeps the volume where the mod says (YouTube's own volume too, so it never jumps
 * back up), and nudges the video onto the shared timeline: big gaps are fixed with a seek, small
 * ones by playing a little faster or slower so nobody sees a jump. Ads are left alone.
 *
 * Sent by the server along with the rest of the TV's web files, so fixes here reach every player
 * without a new mod jar.
 */
(function(T,P,V,CC,ID){
 var w=window;
 if(!document.getElementById('ptvcss')){var s=document.createElement('style');s.id='ptvcss';
  s.textContent='.ytp-chrome-top,.ytp-chrome-bottom,.ytp-gradient-top,.ytp-gradient-bottom,.ytp-pause-overlay,.ytp-watermark,.ytp-show-cards-title,.ytp-ce-element,.ytp-endscreen-content,.ytp-cued-thumbnail-overlay,.ytp-paid-content-overlay,.ytp-impression-link,.ytp-large-play-button,.ytp-spinner,.ytp-contextmenu,.ytp-tooltip,.iv-branding,.ytp-unmute{display:none!important}html,body,.html5-video-player{background:#000!important;cursor:none!important}';
  (document.head||document.documentElement).appendChild(s);}
 function rep(o){o.id=ID;console.log('PIXELTV:'+JSON.stringify(o));}
 var err=document.querySelector('.ytp-error');
 if(err&&err.offsetParent!==null&&!w.__ptvErr){w.__ptvErr=1;rep({k:'err',msg:(err.innerText||'').replace(/\s+/g,' ').slice(0,160)});}
 var v=document.querySelector('video.html5-main-video')||document.querySelector('video');if(!v)return;
 var pl=document.querySelector('.html5-video-player');var ad=!!(pl&&pl.classList.contains('ad-showing'));
 var VV=Math.max(0,Math.min(1,V));w.__ptvV=VV;
 if(!v.__ptvGuard){v.__ptvGuard=1;v.addEventListener('volumechange',function(){
  var t=w.__ptvV,n=Date.now();if(t==null||(v.__ptvGA&&n-v.__ptvGA<80))return;
  if(v.volume>t+0.04||(t<=0.001)!==v.muted){v.__ptvGA=n;v.volume=t;v.muted=t<=0.001;}});}
 var ap=document.getElementById('movie_player')||pl;
 if(ap&&typeof ap.setVolume==='function'){try{var iv=Math.round(VV*100);
  if(iv<=0){if(ap.isMuted&&!ap.isMuted())ap.mute();}
  else{if(ap.isMuted&&ap.isMuted())ap.unMute();if(ap.getVolume&&ap.getVolume()!==iv)ap.setVolume(iv);}}catch(e){}}
 if(Math.abs(v.volume-VV)>0.003)v.volume=VV;if(v.muted!==(VV<=0.001))v.muted=VV<=0.001;
 if(ad){if(v.playbackRate!==1)v.playbackRate=1;if(v.paused)v.play().catch(function(){});return;}
 var mp=document.getElementById('movie_player')||pl;
 if(mp&&(!w.__ptvCCAt||Date.now()-w.__ptvCCAt>2000)){try{
  if(typeof mp.isSubtitlesOn==='function'&&typeof mp.toggleSubtitles==='function'){
   if(mp.isSubtitlesOn()!==CC){w.__ptvCCAt=Date.now();mp.toggleSubtitles();}
  }else if(w.__ptvCC!==CC){w.__ptvCCAt=Date.now();if(CC){mp.loadModule&&mp.loadModule('captions');}else{mp.unloadModule&&mp.unloadModule('captions');}}
  w.__ptvCC=CC;}catch(e){}}
 if(!w.__ptvDur&&v.duration&&isFinite(v.duration)){w.__ptvDur=1;rep({k:'dur',dur:v.duration});}
 if(!w.__ptvLive&&v.duration===Infinity){w.__ptvLive=1;rep({k:'dur',dur:0,live:true});}
 if(T<0){if(P&&v.paused)v.play().catch(function(){});if(!P&&!v.paused)v.pause();return;}
 var d=T-v.currentTime;
 if(P){
  if(Math.abs(d)>1.0){v.currentTime=T;v.playbackRate=1;}
  else if(Math.abs(d)>0.06){v.playbackRate=Math.max(0.9,Math.min(1.1,1+d*0.6));}
  else if(v.playbackRate!==1){v.playbackRate=1;}
  if(v.paused)v.play().catch(function(){});
 }else{
  if(!v.paused)v.pause();if(v.playbackRate!==1)v.playbackRate=1;
  if(Math.abs(d)>0.2)v.currentTime=T;
 }
})
