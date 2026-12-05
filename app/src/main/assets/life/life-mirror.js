/* 🌱 Life data → BeyondStride's own copy (stage 1 of making the Life tab independent of the Command Center code, Dec 4 2026).
 * Every save the Command Center makes to its storage is also sent to BeyondStride (BSNative.lsPut), which keeps its own
 * copy on the phone (LifeStore.kt). Nothing here changes or removes anything in the Command Center: it only listens.
 * Never the AI key or other secrets (same rule as the Life backup). */
(function(){
  if(window.__bsm)return 'already';
  if(!window.BSNative||!BSNative.lsPut)return 'nobridge';
  window.__bsm=1;
  function safe(k){var l=String(k||'').toLowerCase();if(!l)return false;if(l==='ai_key'||l.indexOf('sb-')===0||l.indexOf('journal_cloud_')===0||l.indexOf('journal_google_')===0)return false;
    return !/api[_-]?key|apikey|secret|token|password|service_role/.test(l);}
  function hc(s){var h=0;for(var i=0;i<s.length;i++)h=(Math.imul(h,31)+s.charCodeAt(i))|0;return s.length+':'+h;}
  var MAX=400000;
  function send(o){
    var cur={},size=0,any=false;
    function out(){if(any)BSNative.lsPut(JSON.stringify(cur));cur={};size=0;any=false;}
    Object.keys(o).forEach(function(k){var v=o[k];var n=(v?v.length:0)+k.length;
      if(v&&n>MAX){out();BSNative.lsBigStart(k);for(var i=0;i<v.length;i+=MAX)BSNative.lsBigPart(v.substring(i,i+MAX));BSNative.lsBigEnd(hc(v));return;}
      cur[k]=v;size+=n;any=true;if(size>MAX)out();});
    out();
  }
  var q={},t=0;
  function flush(){t=0;var o=q;q={};try{send(o);}catch(e){}}
  function mark(k,v){if(!safe(k))return;q[k]=v;if(!t)t=setTimeout(flush,700);}
  var P=Storage.prototype,si=P.setItem,ri=P.removeItem,cl=P.clear;
  P.setItem=function(k,v){si.call(this,k,v);try{if(this===window.localStorage)mark(String(k),this.getItem(String(k)));}catch(e){}};
  P.removeItem=function(k){ri.call(this,k);try{if(this===window.localStorage)mark(String(k),null);}catch(e){}};
  P.clear=function(){var ks=[];try{if(this===window.localStorage)for(var i=0;i<this.length;i++)ks.push(this.key(i));}catch(e){}cl.call(this);ks.forEach(function(k){mark(k,null);});};
  // For the check: every key with its length and hash; BeyondStride asks again for any that differ.
  window.__bsmManifest=function(){var m={};for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);if(safe(k))m[k]=hc(localStorage.getItem(k)||'');}return JSON.stringify(m);};
  window.__bsmSend=function(keys){var o={};JSON.parse(keys).forEach(function(k){if(safe(k))o[k]=localStorage.getItem(k);});send(o);return 'ok';};
  window.addEventListener('pagehide',function(){if(t){clearTimeout(t);flush();}});
  document.addEventListener('visibilitychange',function(){if(document.hidden&&t){clearTimeout(t);flush();}});
  return 'ok';
})()
