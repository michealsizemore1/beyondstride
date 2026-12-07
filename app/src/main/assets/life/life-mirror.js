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
  // An Anthropic key inside a value (e.g. a settings object) is never copied either (audit fix N14).
  function okV(v){return !(v&&String(v).indexOf('sk-ant-')>=0);}
  function hc(s){var h=0;for(var i=0;i<s.length;i++)h=(Math.imul(h,31)+s.charCodeAt(i))|0;return s.length+':'+h;}
  var MAX=400000;
  // Where a part that starts at i ends: never between the two halves of an emoji (a UTF-16 surrogate pair), or that
  // character arrives broken, the hash check fails and the item is never copied (audit fix #13).
  function cutAt(v,i){var e=Math.min(v.length,i+MAX);if(e<v.length){var c=v.charCodeAt(e-1);if(c>=0xD800&&c<=0xDBFF)e--;}return e;}
  function send(o){
    var cur={},size=0,any=false;
    function out(){if(any)BSNative.lsPut(JSON.stringify(cur));cur={};size=0;any=false;}
    Object.keys(o).forEach(function(k){var v=o[k];var n=(v?v.length:0)+k.length;
      if(v&&n>MAX){out();BSNative.lsBigStart(k);for(var i=0,e;i<v.length;i=e){e=cutAt(v,i);BSNative.lsBigPart(v.substring(i,e));}BSNative.lsBigEnd(hc(v));return;}
      cur[k]=v;size+=n;any=true;if(size>MAX)out();});
    out();
  }
  var q={},t=0;
  function flush(){t=0;var o=q;q={};try{send(o);}catch(e){}}
  function mark(k,v){if(!safe(k))return;q[k]=okV(v)?v:null;if(!t)t=setTimeout(flush,700);}
  var P=Storage.prototype,si=P.setItem,ri=P.removeItem,cl=P.clear;
  P.setItem=function(k,v){si.call(this,k,v);try{if(this===window.localStorage)mark(String(k),this.getItem(String(k)));}catch(e){}};
  P.removeItem=function(k){ri.call(this,k);try{if(this===window.localStorage)mark(String(k),null);}catch(e){}};
  P.clear=function(){var ks=[];try{if(this===window.localStorage)for(var i=0;i<this.length;i++)ks.push(this.key(i));}catch(e){}cl.call(this);ks.forEach(function(k){mark(k,null);});};
  // For the check: every key with its length and hash; BeyondStride asks again for any that differ.
  window.__bsmManifest=function(){var m={};for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);if(safe(k)){var v=localStorage.getItem(k)||'';if(okV(v))m[k]=hc(v);}}return JSON.stringify(m);};
  window.__bsmSend=function(keys){var o={};JSON.parse(keys).forEach(function(k){if(safe(k)){var v=localStorage.getItem(k);o[k]=okV(v)?v:null;}});send(o);return 'ok';};
  // ── Stage 1b: the picture/file and journal stores (IndexedDB). Read only: a store that doesn't exist yet is never created. ──
  // Each record becomes one item "\u0001idb|<db>|<store>|<key as JSON>" whose value is JSON [key, value]; pictures kept as
  // Blobs are turned into data: links ({__blob:type,data}). BeyondStride compares by length+hash and asks only for the rest.
  var IDBS=['my_life_command_center_large_storage','BookCoversDB','BookDocumentsDB','BibleImagesDB','OtherUploadsDB','JournalArchiveDB'];
  var idbCache=null;
  function blob2(b){return new Promise(function(res){try{var fr=new FileReader();fr.onload=function(){res({__blob:b.type||'',data:fr.result});};fr.onerror=function(){res(null);};fr.readAsDataURL(b);}catch(e){res(null);}});}
  async function plain(v){
    if(typeof Blob!=='undefined'&&v instanceof Blob)return await blob2(v);
    if(v&&typeof v==='object'&&!Array.isArray(v)){var o={},ks=Object.keys(v);for(var i=0;i<ks.length;i++){var x=v[ks[i]];o[ks[i]]=(typeof Blob!=='undefined'&&x instanceof Blob)?await blob2(x):x;}return o;}
    return v;}
  function dump(name){return new Promise(function(res0){var fin=false,res=function(v){if(!fin){fin=true;res0(v);}};setTimeout(function(){res(null);},8000);var made=false,r;
    try{r=indexedDB.open(name);}catch(e){res(null);return;}
    r.onupgradeneeded=function(){made=true;try{r.transaction.abort();}catch(e){}};r.onerror=function(){res(null);};
    r.onsuccess=function(){var db=r.result,out={};if(made){db.close();res(null);return;}var names=[].slice.call(db.objectStoreNames);if(!names.length){db.close();res(null);return;}
      var left=names.length;names.forEach(function(st){var rows=[],tx;try{tx=db.transaction(st,'readonly');}catch(e){if(--left===0){db.close();res(out);}return;}
        var c=tx.objectStore(st).openCursor();c.onsuccess=function(){var cur=c.result;if(cur){rows.push([cur.key,cur.value]);cur.continue();}else{out[st]=rows;if(--left===0){db.close();res(out);}}};
        c.onerror=function(){if(--left===0){db.close();res(out);}};});};});}
  window.__bsmIdb=function(){(async function(){try{
    var m={},cache={};
    for(var j=0;j<IDBS.length;j++){var d=await dump(IDBS[j]);if(!d)continue;
      for(var st in d){for(var i=0;i<d[st].length;i++){var kv=d[st][i],k='\u0001idb|'+IDBS[j]+'|'+st+'|'+JSON.stringify(kv[0]);
        var v=JSON.stringify([kv[0],await plain(kv[1])]);if(!okV(v))continue;cache[k]=v;m[k]=hc(v);}}}
    idbCache=cache;BSNative.lsIdbManifest(JSON.stringify(m));
  }catch(e){try{BSNative.lsIdbManifest('error: '+e);}catch(x){}}})();return 'started';};
  window.__bsmIdbSend=function(keys){var o={};if(idbCache)JSON.parse(keys).forEach(function(k){if(k in idbCache)o[k]=idbCache[k];});idbCache=null;send(o);return 'ok';};
  // Step 1 of reading from BeyondStride's copy (Dec 6 2026): send any queued saves now, before a screen reads the copy.
  window.__bsmFlush=function(){if(t){clearTimeout(t);flush();}return 1;};
  window.addEventListener('pagehide',function(){if(t){clearTimeout(t);flush();}});
  document.addEventListener('visibilitychange',function(){if(document.hidden&&t){clearTimeout(t);flush();}});
  return 'ok';
})()
