/* 🌱 Life data → BeyondStride's own copy (stage 1 of making the Life tab independent of the Command Center code, Dec 4 2026).
 * Every save the Command Center makes to its storage is also sent to BeyondStride (BSNative.lsPut), which keeps its own
 * copy on the phone (LifeStore.kt). Nothing here changes or removes anything in the Command Center: it only listens.
 * Never the AI key or other secrets (same rule as the Life backup). */
(function(){
  if(window.__bsm)return 'already';
  if(!window.BSNative||!BSNative.lsPut)return 'nobridge';
  window.__bsm=1;
  // 🔐 The page load's token (given to the main frame only by BeyondStride), read at each call.
  function T(){return String(window.__bsTok||'');}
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
    function out(){if(any)BSNative.lsPut(T(),JSON.stringify(cur));cur={};size=0;any=false;}
    Object.keys(o).forEach(function(k){var v=o[k];var n=(v?v.length:0)+k.length;
      if(v&&n>MAX){out();BSNative.lsBigStart(T(),k);for(var i=0,e;i<v.length;i=e){e=cutAt(v,i);BSNative.lsBigPart(T(),v.substring(i,e));}BSNative.lsBigEnd(T(),hc(v));return;}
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
  // Queued saves (700 ms) go first, so a removal made just before the check isn't seen as "the page lost it".
  window.__bsmManifest=function(){if(t){clearTimeout(t);flush();}var m={};for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);if(safe(k)){var v=localStorage.getItem(k)||'';if(okV(v))m[k]=hc(v);}}return JSON.stringify(m);};
  window.__bsmSend=function(keys){var o={};JSON.parse(keys).forEach(function(k){if(safe(k)){var v=localStorage.getItem(k);o[k]=okV(v)?v:null;}});send(o);return 'ok';};
  // ── Stage 1b: the picture/file and journal stores (IndexedDB). Read only: a store that doesn't exist yet is never created. ──
  // Each record becomes one item "\u0001idb|<db>|<store>|<key as JSON>" whose value is JSON [key, value]; pictures kept as
  // Blobs are turned into data: links ({__blob:type,data}). BeyondStride compares by length+hash and asks only for the rest.
  // Audit fix #14 (Dec 7 2026): the 30-minute check no longer reads every picture/file. The list hashes a stand-in where a
  // Blob counts by type + size (+ name/date for a File); a Blob is read only when its record is actually sent, and nothing
  // is kept in memory between the list and the send (the records are read again). The list also says which stores were
  // read completely, so BeyondStride only drops missing records from those (a store that timed out is left alone).
  var IDBS=['my_life_command_center_large_storage','BookCoversDB','BookDocumentsDB','BibleImagesDB','OtherUploadsDB','JournalArchiveDB'];
  var IDBP='\u0001idb|';
  // Real deletions in these stores (a file, cover or archive record removed on purpose) are told to BeyondStride, so it
  // doesn't put back the last record of a store as "lost". A key range or clear() counts for the whole store.
  if(typeof IDBObjectStore!=='undefined'&&BSNative.lsIdbGone){(function(){var OS=IDBObjectStore.prototype,odel=OS['delete'],ocl=OS.clear;
    function gone(st,key,all){try{var db=st.transaction.db.name;if(IDBS.indexOf(db)<0)return;BSNative.lsIdbGone(T(),db,st.name,all?'':JSON.stringify(key));}catch(e){}}
    OS['delete']=function(key){var r=odel.apply(this,arguments),st=this,all=(typeof IDBKeyRange!=='undefined'&&key instanceof IDBKeyRange);
      try{r.addEventListener('success',function(){gone(st,key,all);});}catch(e){}return r;};
    OS.clear=function(){var r=ocl.apply(this,arguments),st=this;try{r.addEventListener('success',function(){gone(st,null,true);});}catch(e){}return r;};})();}
  function isBlob(x){return typeof Blob!=='undefined'&&x instanceof Blob;}
  function blob2(b){return new Promise(function(res){try{var fr=new FileReader();fr.onload=function(){res({__blob:b.type||'',data:fr.result});};fr.onerror=function(){res(null);};fr.readAsDataURL(b);}catch(e){res(null);}});}
  async function plain(v){
    if(isBlob(v))return await blob2(v);
    if(v&&typeof v==='object'&&!Array.isArray(v)){var o={},ks=Object.keys(v);for(var i=0;i<ks.length;i++){var x=v[ks[i]];o[ks[i]]=isBlob(x)?await blob2(x):x;}return o;}
    return v;}
  // Same shape as plain() (so records without Blobs hash exactly like their saved value), but Blobs aren't read.
  function bsig(b){return {__blob:b.type||'',size:b.size,name:b.name||undefined,mod:b.lastModified||undefined};}
  function sig(v){
    if(isBlob(v))return bsig(v);
    if(v&&typeof v==='object'&&!Array.isArray(v)){var o={},ks=Object.keys(v);for(var i=0;i<ks.length;i++){var x=v[ks[i]];o[ks[i]]=isBlob(x)?bsig(x):x;}return o;}
    return v;}
  function rk(name,st,key){return IDBP+name+'|'+st+'|'+JSON.stringify(key);}
  // Opens a store database without ever creating it: null = doesn't exist, false = couldn't open.
  function openRO(name){return new Promise(function(res){var made=false,r;try{r=indexedDB.open(name);}catch(e){res(false);return;}
    r.onupgradeneeded=function(){made=true;try{r.transaction.abort();}catch(e){}};r.onerror=function(){res(made?null:false);};
    r.onsuccess=function(){var db=r.result;if(made){db.close();res(null);return;}res(db);};});}
  // Walks one store with a cursor, calling each(key,value) as it goes (nothing collected). true = read to the end.
  function walk(db,st,each){return new Promise(function(res){var tx;try{tx=db.transaction(st,'readonly');}catch(e){res(false);return;}
    var c;try{c=tx.objectStore(st).openCursor();}catch(e){res(false);return;}
    c.onsuccess=function(){var cur=c.result;if(cur){try{each(cur.key,cur.value);}catch(e){}cur.continue();}else res(true);};c.onerror=function(){res(false);};});}
  // One database for the list: adds key → hash to m; {names, ok} when it was opened (ok = stores read completely), or null.
  function listDb(name,m){return new Promise(function(res0){var fin=false,res=function(v){if(!fin){fin=true;res0(v);}};
    var info={names:[],ok:[]};setTimeout(function(){res(null);},8000);
    openRO(name).then(function(db){if(db===null){res(info);return;}if(!db){res(null);return;}
      var names=info.names=[].slice.call(db.objectStoreNames);
      Promise.all(names.map(function(st){return walk(db,st,function(key,value){var v=JSON.stringify([key,sig(value)]);if(okV(v))m[rk(name,st,key)]=hc(v);})
        .then(function(ok){if(ok)info.ok.push(st);});})).then(function(){db.close();res(info);});});});}
  window.__bsmIdb=function(){(async function(){try{
    var m={},dbs={};
    for(var j=0;j<IDBS.length;j++){var d=await listDb(IDBS[j],m);if(d)dbs[IDBS[j]]=d;}
    BSNative.lsIdbManifest(T(),JSON.stringify({v:2,m:m,dbs:dbs}));
  }catch(e){try{BSNative.lsIdbManifest(T(),'error: '+e);}catch(x){}}})();return 'started';};
  // Sends the records BeyondStride asked for, read again now (a Blob is read only here), a few at a time.
  window.__bsmIdbSend=function(keys){(async function(){try{
    var want={},by={};JSON.parse(keys).forEach(function(k){if(String(k).indexOf(IDBP)!==0)return;var p=k.slice(IDBP.length).split('|');if(p.length<3)return;
      want[k]=1;(by[p[0]]=by[p[0]]||{})[p[1]]=1;});
    for(var name in by){if(IDBS.indexOf(name)<0)continue;var db=await openRO(name);if(!db)continue;
      for(var st in by[name]){if(!db.objectStoreNames.contains(st))continue;var rows=[];
        await walk(db,st,function(key,value){var k=rk(name,st,key);if(want[k])rows.push([k,key,value]);});
        var o={},size=0;
        for(var i=0;i<rows.length;i++){var k=rows[i][0],v=JSON.stringify([rows[i][1],await plain(rows[i][2])]);rows[i]=null;if(!okV(v))continue;
          o[k]=v;size+=v.length+k.length;if(size>MAX){send(o);o={};size=0;}}
        send(o);
      }
      db.close();}
  }catch(e){}})();return 'ok';};
  // Step 1 of reading from BeyondStride's copy (Dec 6 2026): send any queued saves now, before a screen reads the copy.
  window.__bsmFlush=function(){if(t){clearTimeout(t);flush();}return 1;};
  window.addEventListener('pagehide',function(){if(t){clearTimeout(t);flush();}});
  document.addEventListener('visibilitychange',function(){if(document.hidden&&t){clearTimeout(t);flush();}});
  return 'ok';
})()
