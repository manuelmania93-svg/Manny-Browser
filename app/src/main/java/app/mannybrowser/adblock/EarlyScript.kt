package app.mannybrowser.adblock

/**
 * Script registered with addDocumentStartJavaScript: runs before the page's own scripts in every frame.
 * It talks to the MannyAB bridge (see BrowserState.EarlyBridge) to get the cosmetic selectors for the
 * frame's host and to learn whether popup blocking is on, so ads are hidden from the first paint
 * instead of after the page finished loading.
 */
object EarlyScript {
    const val BRIDGE = "MannyAB"

    val JS: String = """
(function(){try{
if(window.__mannyEarly)return;window.__mannyEarly=1;
var B=window.MannyAB;if(!B)return;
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
if(B.popups(host)==='1'){
 var oo=window.open,last=0;
 window.open=function(){
  var now=Date.now();
  var active=!(navigator.userActivation)||navigator.userActivation.isActive;
  if(!active||now-last<1500){try{B.blocked();}catch(e){}return null;}
  last=now;return oo.apply(this,arguments);
 };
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
