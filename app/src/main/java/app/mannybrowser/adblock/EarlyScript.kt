package app.mannybrowser.adblock

/**
 * Script registered with addDocumentStartJavaScript: runs before the page's own scripts in every frame.
 * It talks to the MannyAB bridge (see BrowserState.EarlyBridge) to get the cosmetic selectors for the
 * frame's host and to learn whether popup blocking is on, so ads are hidden from the first paint
 * instead of after the page finished loading.
 *
 * It also reports the media each frame plays: a player inside a cross-origin iframe is invisible
 * to the top document, so without this the downloader sees nothing on those pages. The report goes
 * through the web message listener (MannyMedia) because that channel is documented to work in every
 * frame; the JS interface (MannyAB.media) stays as the fallback for WebViews without it.
 */
object EarlyScript {
    const val BRIDGE = "MannyAB"

    val JS: String = """
(function(){try{
if(window.__mannyEarly)return;window.__mannyEarly=1;
var B=window.MannyAB||null;
var M=(window.MannyMedia&&typeof window.MannyMedia.postMessage==='function')?window.MannyMedia:null;
if(!B&&!M)return;
// Media reporting must not depend on the ad-blocking bridge: a player frame may not expose it.
var mseen={};
var mrep=function(u,k){try{
 if(!u||mseen[u])return;mseen[u]=1;
 if(M){M.postMessage(JSON.stringify({u:u,k:k,f:location.href}));return;}
 if(B&&B.media)B.media(u,k,location.href);
}catch(e){}};
var mtag=function(t){try{if(!t||!t.tagName)return;var n=t.tagName;if(n!=='VIDEO'&&n!=='AUDIO')return;mrep(t.currentSrc||t.src,n==='AUDIO'?'audio':'video');}catch(e){}};
var mscan=function(){try{
 var vs=document.querySelectorAll('video');
 for(var i=0;i<vs.length;i++){mtag(vs[i]);var ss=vs[i].querySelectorAll('source');for(var j=0;j<ss.length;j++)mrep(ss[j].src,'video');}
 var au=document.querySelectorAll('audio');
 for(var x=0;x<au.length;x++){mtag(au[x]);var s2=au[x].querySelectorAll('source');for(var y=0;y<s2.length;y++)mrep(s2[y].src,'audio');}
}catch(e){}};
var msoon=(function(){var mt=0;return function(){if(mt)return;mt=setTimeout(function(){mt=0;mscan();},600);};})();
try{
 document.addEventListener('loadedmetadata',function(e){mtag(e.target);},true);
 document.addEventListener('play',function(e){mtag(e.target);},true);
 document.addEventListener('playing',function(e){mtag(e.target);},true);
 var mo2=new MutationObserver(function(){msoon();});
 var mstart=function(){try{mo2.observe(document.documentElement,{childList:true,subtree:true});}catch(e){}};
 if(document.documentElement)mstart();else document.addEventListener('DOMContentLoaded',mstart);
 setTimeout(function(){try{mo2.disconnect();}catch(e){}},20000);
}catch(e){}
setTimeout(mscan,800);setTimeout(mscan,2500);setTimeout(mscan,6000);setTimeout(mscan,14000);
if(!B)return;
var host=location.hostname;
var sel=B.css(host);
if(sel){
 var L=sel.split('\n'),ok=[];
 for(var i=0;i<L.length;i++){try{if(CSS.supports('selector('+L[i]+')'))ok.push(L[i]);}catch(e){}}
 var css='';for(var j=0;j<ok.length;j+=100){css+=ok.slice(j,j+100).join(',')+'{display:none !important;}\n';}
 if(css){
  var s=document.createElement('style');s.id='manny-adblock';s.textContent=css;
  var ins=function(){var p=document.head||document.documentElement;if(!p)return false;p.appendChild(s);return true;};
  if(!ins()){var mo=new MutationObserver(function(){if(ins())mo.disconnect();});mo.observe(document,{childList:true});}
 }
}
var vseen=false;
var vlook=function(){if(vseen)return;try{if(document.querySelector('video')){vseen=true;B.video(host);}}catch(e){}};
try{
 var vo=new MutationObserver(function(){vlook();});
 if(document.documentElement)vo.observe(document.documentElement,{childList:true,subtree:true});
 else document.addEventListener('DOMContentLoaded',function(){try{vo.observe(document.documentElement,{childList:true,subtree:true});}catch(e){}});
 setTimeout(function(){try{vo.disconnect();}catch(e){}},15000);
}catch(e){}
setTimeout(vlook,1200);setTimeout(vlook,4000);setTimeout(vlook,8000);
if(B.popups(host)==='1'){
 var oo=window.open,last=0;
 window.open=function(){
  var now=Date.now();
  var active=!(navigator.userActivation)||navigator.userActivation.isActive;
  if(!active||now-last<1500){try{B.blocked();}catch(e){}return null;}
  last=now;return oo.apply(this,arguments);
 };
 var VM=/you\s+have\s*\(?\d+\)?\s*(new\s+|unread\s+)?(voice\s+)?(messages?|voicemails?)|\d+\s+(new\s+)?voice\s*(messages?|mails?)|voice\s+messages?\s*[\u25B6\u25BA\u23F5]/i;
 var fixedAnc=function(n){for(var k=0;n&&n.nodeType===1&&k<10;k++,n=n.parentElement){var cs=getComputedStyle(n);if(cs.position==='fixed'||cs.position==='sticky')return n;}return null;};
 var vcheck=function(n){try{
  if(!n||n.nodeType!==1)return;
  var t=n.textContent||'';if(t.length>300||!VM.test(t))return;
  var f=fixedAnc(n);if(!f)return;
  var r=f.getBoundingClientRect();
  if(r.width>innerWidth*0.9&&r.height>innerHeight*0.6)return;
  f.style.setProperty('display','none','important');try{B.blocked();}catch(e){}
 }catch(x){}};
 var vscan=function(root){try{
  if(!root||!root.querySelectorAll)return;
  var els=root.querySelectorAll('div,span,a,p,section,aside');
  for(var i=0;i<els.length&&i<4000;i++){var e=els[i];if(e.children.length<=6&&(e.textContent||'').length<300)vcheck(e);}
 }catch(x){}};
 var vmo=new MutationObserver(function(ms){for(var i=0;i<ms.length&&i<50;i++){var a=ms[i].addedNodes;for(var j=0;j<a.length&&j<20;j++){var n=a[j];if(n.nodeType===1){vcheck(n);if(n.querySelectorAll){var q=n.querySelectorAll('*');for(var k=0;k<q.length&&k<60;k++)vcheck(q[k]);}}}}});
 var vstart=function(){try{vmo.observe(document.documentElement,{childList:true,subtree:true});}catch(e){}setTimeout(function(){vscan(document.body);},2500);setTimeout(function(){vscan(document.body);},7000);};
 vstart();
 document.addEventListener('click',function(e){
  try{
   var t=e.target;if(!t||!t.closest)return;
   var an=t.closest('a[href]');
   if(an){
    var h=an.hostname||'',a2=h.split('.').slice(-2).join('.'),p2=host.split('.').slice(-2).join('.');
    if(h&&a2!==p2){
     var ghost=false,n=an,eo=1;
     for(var k=0;k<4&&n&&n.nodeType===1;k++,n=n.parentElement){var o=parseFloat(getComputedStyle(n).opacity);if(o<eo)eo=o;}
     var ac=getComputedStyle(an);
     var empty=((an.innerText||'').trim()).length===0&&!an.querySelector('img,svg,video,canvas,picture,iframe,input')&&
      ac.backgroundImage==='none'&&(ac.backgroundColor==='rgba(0, 0, 0, 0)'||ac.backgroundColor==='transparent');
     if(eo<0.1||empty)ghost=true;
     if(ghost){e.preventDefault();e.stopImmediatePropagation();an.style.setProperty('display','none','important');B.blocked();return;}
    }
   }
   if(t.closest('a,button,input,select,textarea,label,summary,video,audio,[role=button]'))return;
   var cs=getComputedStyle(t);
   if(cs.position!=='fixed')return;
   var z=parseInt(cs.zIndex,10);if(!(z>=1000))return;
   var r=t.getBoundingClientRect();
   if(r.width<innerWidth*0.9||r.height<innerHeight*0.9)return;
   if(((t.innerText||'').trim()).length>0||t.children.length>3)return;
   var clear=parseFloat(cs.opacity)<0.1||(cs.backgroundColor==='rgba(0, 0, 0, 0)'&&cs.backgroundImage==='none');
   if(!clear)return;
   e.preventDefault();e.stopImmediatePropagation();
   t.style.setProperty('display','none','important');
   B.blocked();
  }catch(x){}
 },true);
}
}catch(e){}})();
""".trimIndent()
}
