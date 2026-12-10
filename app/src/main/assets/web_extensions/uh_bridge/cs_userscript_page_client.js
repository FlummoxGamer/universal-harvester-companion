// -----------------------------------------------------------------------------
// UH Bridge Content Module: Page-World GM_* Client Source Builder
// Generates the self-contained GM_* / GM.* client stub injected into page world
// and synchronized with the content-script nonce bridge in cs_userscript_page_bridge.js.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    const Core = root.__uhUsCore;
    if (!Core || Core.buildPageBridgeClientSource) return;

    function buildPageBridgeClientSource(session) {
        const transportInit = session.useDirectBridge
            ? [
                "var __bootKey = " + JSON.stringify(session.bootKey) + ";",
                "var __directSend = null;",
                "function __handleBridgeReply(raw){",
                "  var msg; try{ msg = typeof raw === 'string' ? JSON.parse(raw) : raw; }catch(_e){ return; }",
                "  __dispatchBridgeReply(msg);",
                "}",
                "try {",
                "  var __claim = window[__bootKey];",
                "  if (typeof __claim === 'function') { __directSend = __claim(__handleBridgeReply); }",
                "  delete window[__bootKey];",
                "} catch(_e) {}",
                "function __send(obj){ try{ if (typeof __directSend === 'function') __directSend(JSON.stringify(obj)); }catch(_e){} }"
            ]
            : [
                "var __reqEv = " + JSON.stringify(session.reqEvent) + ";",
                "var __resEv = " + JSON.stringify(session.resEvent) + ";",
                "var __tok = " + JSON.stringify(session.sessionToken) + ";",
                "function __send(obj){ try{ var w = Object.assign({}, obj, { _tok: __tok }); document.dispatchEvent(new CustomEvent(__reqEv, { detail: JSON.stringify(w) })); }catch(_e){} }",
                "document.addEventListener(__resEv, function(ev){",
                "  var msg; try{ msg = typeof ev.detail === 'string' ? JSON.parse(ev.detail) : ev.detail; }catch(_e){ return; }",
                "  __dispatchBridgeReply(msg);",
                "});"
            ];

        return [
            "var __gmData = " + JSON.stringify(session.gmDataBucket) + ";",
            "var __resData = " + JSON.stringify(session.resBucket) + ";",
            "var GM_info = " + JSON.stringify(session.gmInfo) + ";",
            "var __rawGrants = " + JSON.stringify(session.grants) + ";",
            "var __grantSet = new Set(__rawGrants.map(function(g){return String(g||'').trim().toLowerCase();}));",
            "var __enforceGrants = __grantSet.size > 0 && !(__grantSet.size === 1 && __grantSet.has('none'));",
            "function __hasGrant(){",
            "  if(!__enforceGrants) return true;",
            "  for(var i=0;i<arguments.length;i++){ if(__grantSet.has(String(arguments[i]).toLowerCase())) return true; }",
            "  return false;",
            "}",
            "var __seq = 1;",
            "var __xhrCbs = new Map();",
            "var __pending = new Map();",
            "var __menuFns = new Map();",
            "var __valListeners = new Map();",
            "var __urlListeners = new Set();",
            "var __lastPageUrl = window.location.href || '';",
            "var __urlHooked = false;",
            "function __fireUrlChange(){ var c=window.location.href||''; if(!c||c===__lastPageUrl)return; __lastPageUrl=c; __urlListeners.forEach(function(fn){ try{fn({url:c});}catch(_e){} }); }",
            "function __hookUrlEvents(){ if(__urlHooked)return; __urlHooked=true; try{ window.addEventListener('popstate',__fireUrlChange); window.addEventListener('hashchange',__fireUrlChange); var h=window.history; if(h&&h.pushState){var op=h.pushState; h.pushState=function(){var r=op.apply(this,arguments);__fireUrlChange();return r;};} if(h&&h.replaceState){var orp=h.replaceState; h.replaceState=function(){var r=orp.apply(this,arguments);__fireUrlChange();return r;};} }catch(_e){} }",
            "var __onUrlFn = null;",
            "try{ Object.defineProperty(window, 'onurlchange', { configurable: true, get: function(){ return __onUrlFn; }, set: function(fn){ if(__onUrlFn) __urlListeners.delete(__onUrlFn); __onUrlFn = typeof fn==='function'?fn:null; if(__onUrlFn){ __hookUrlEvents(); __urlListeners.add(__onUrlFn); } } }); }catch(_e){}",
            "function __b64ToBytes(b64){ var bin=atob(b64||''), out=new Uint8Array(bin.length); for(var i=0;i<bin.length;i++) out[i]=bin.charCodeAt(i); return out; }",
            "function __notifyVal(k, oldVal, newVal){ __valListeners.forEach(function(e){ if(e.k===k){ try{e.cb(k, oldVal, newVal, false);}catch(_e){} } }); }",
            "function __dispatchBridgeReply(msg){",
            "  if(!msg) return;",
            "  if(msg.kind === 'menu'){ var fn = __menuFns.get(msg.id); if(typeof fn === 'function'){ try{fn();}catch(e){__emit('ERROR', e && (e.stack||e.message) || e);} } return; }",
            "  if(msg.kind === 'xhr'){",
            "    var d = __xhrCbs.get(msg.callId); if(!d) return;",
            "    var res = msg.arg || {};",
            "    if(msg.event === 'onload'){",
            "      if(res._b64 && d.responseType === 'blob'){ res.response = new Blob([__b64ToBytes(res._b64)], { type: res._mime || 'application/octet-stream' }); delete res._b64; delete res._mime; }",
            "      else if(res._b64 && d.responseType === 'arraybuffer'){ res.response = __b64ToBytes(res._b64).buffer; delete res._b64; }",
            "      else if(d.responseType === 'json'){ try{res.response = JSON.parse(res.responseText||'');}catch(_e){res.response=null;} }",
            "      else if(d.responseType === 'document'){ try{res.response = res.responseXML = new DOMParser().parseFromString(res.responseText||'', 'text/html');}catch(_e){res.response=null;} }",
            "      else if(res.response === undefined){ res.response = res.responseText; }",
            "    }",
            "    var fn = d[msg.event]; if(typeof fn === 'function'){ try{ fn(res); }catch(e){ __emit('ERROR', e && (e.stack||e.message) || e); } }",
            "    if(msg.event === 'onloadend'){ __xhrCbs.delete(msg.callId); }",
            "    return;",
            "  }",
            "  if(msg.kind === 'cb' || msg.kind === 'cookie' || msg.kind === 'resolve'){",
            "    var p = __pending.get(msg.callId); if(!p) return;",
            "    if(msg.kind === 'resolve'){ __pending.delete(msg.callId); p(msg.val); }",
            "    else if(msg.kind === 'cookie'){ __pending.delete(msg.callId); p(msg.arg1, msg.arg2); }",
            "    else if(msg.kind === 'cb'){ var fn = p[msg.event]; if(typeof fn === 'function'){ try{fn(msg.arg);}catch(_e){} } if(msg.event === 'onload' || msg.event === 'onerror'){ __pending.delete(msg.callId); } }",
            "  }",
            "}"
        ].concat(transportInit).concat([
            "function GM_getValue(k, defVal){ if(!__hasGrant('GM_getValue','GM.getValue','GM_getValues','GM.getValues')) return defVal; if(!Object.prototype.hasOwnProperty.call(__gmData, String(k))) return defVal; try{ var r = __gmData[String(k)]; return (r === undefined || r === null || r === '') ? defVal : JSON.parse(r); }catch(_e){ return defVal; } }",
            "function GM_setValue(k, v){ if(!__hasGrant('GM_setValue','GM.setValue','GM_setValues','GM.setValues')) return; var sk=String(k), oldV=GM_getValue(sk, undefined), enc; try{enc=JSON.stringify(v);}catch(_e){enc=JSON.stringify(String(v));} if(enc===undefined)enc='null'; __gmData[sk]=enc; __send({op:'setValue', key:sk, value:v}); __notifyVal(sk, oldV, v); }",
            "function GM_deleteValue(k){ if(!__hasGrant('GM_deleteValue','GM.deleteValue','GM_deleteValues','GM.deleteValues')) return; var sk=String(k), oldV=GM_getValue(sk, undefined); delete __gmData[sk]; __send({op:'deleteValue', key:sk}); __notifyVal(sk, oldV, undefined); }",
            "function GM_listValues(){ if(!__hasGrant('GM_listValues','GM.listValues')) return []; return Object.keys(__gmData); }",
            "function GM_getValues(kd){ var out={}; if(!__hasGrant('GM_getValues','GM.getValues','GM_getValue','GM.getValue')) return out; if(Array.isArray(kd)){ kd.forEach(function(k){ var v=GM_getValue(String(k), undefined); if(v!==undefined) out[String(k)]=v; }); } else if(kd && typeof kd === 'object'){ Object.keys(kd).forEach(function(k){ out[k]=GM_getValue(k, kd[k]); }); } return out; }",
            "function GM_setValues(entries){ if(!entries||typeof entries!=='object'||!__hasGrant('GM_setValues','GM.setValues','GM_setValue','GM.setValue')) return; Object.keys(entries).forEach(function(k){ var oldV=GM_getValue(k,undefined), v=entries[k], enc; try{enc=JSON.stringify(v);}catch(_e){enc=JSON.stringify(String(v));} if(enc===undefined)enc='null'; __gmData[k]=enc; __notifyVal(k, oldV, v); }); __send({op:'setValues', entries:entries}); }",
            "function GM_deleteValues(keys){ if(!Array.isArray(keys)||!__hasGrant('GM_deleteValues','GM.deleteValues','GM_deleteValue','GM.deleteValue')) return; keys.forEach(function(k){ var sk=String(k), oldV=GM_getValue(sk,undefined); delete __gmData[sk]; __notifyVal(sk, oldV, undefined); }); __send({op:'deleteValues', keys:keys}); }",
            "function GM_addValueChangeListener(k, cb){ var id='pvcl_'+(++__seq); if(typeof cb==='function') __valListeners.set(id,{k:String(k),cb:cb}); return id; }",
            "function GM_removeValueChangeListener(id){ __valListeners.delete(id); }",
            "function GM_addStyle(css){ var t=String(css==null?'':css); var s=document.createElement('style'); try{ s.textContent=t; (document.head||document.documentElement).appendChild(s); }catch(_e){} __send({op:'addStyle', css:t}); return s; }",
            "function GM_addElement(a, b, c){ var p=null, tag='', attrs=null; if(typeof a==='string' && (b==null||typeof b==='object')){tag=a;attrs=b||null;}else{p=typeof a==='string'?document.querySelector(a):a;tag=String(b||'div');attrs=c||null;} var el=document.createElement(tag); if(attrs&&typeof attrs==='object'){Object.keys(attrs).forEach(function(k){var v=attrs[k]; if(v==null)return; if(k==='textContent')el.textContent=String(v);else if(k==='innerHTML')el.innerHTML=String(v);else if(k==='className')el.className=String(v);else if(k==='style'&&typeof v==='object')Object.assign(el.style,v);else if(k.startsWith('on')&&typeof v==='function')el.addEventListener(k.slice(2).toLowerCase(),v);else try{el.setAttribute(k,String(v));}catch(_e){}});} if(!p){var l=tag.toLowerCase();p=(l==='style'||l==='link'||l==='meta'||l==='script')?(document.head||document.documentElement):(document.body||document.documentElement);} if(p&&p.appendChild)p.appendChild(el); return el; }",
            "function GM_xmlhttpRequest(d){ var copy=Object.assign({},d||{}); var cid=__seq++; __xhrCbs.set(cid, copy); var wire=Object.assign({},copy); ['onload','onerror','ontimeout','onprogress','onreadystatechange','onloadstart','onloadend','onabort'].forEach(function(k){ delete wire[k]; }); __send({op:'xhr', callId:cid, details:wire}); return { abort:function(){ __send({op:'xhrAbort', callId:cid}); if(typeof copy.onabort==='function') try{copy.onabort({readyState:4,status:0,context:copy.context});}catch(_e){} __xhrCbs.delete(cid); } }; }",
            "function GM_download(a, b){ var d=typeof a==='string'?{url:a,name:typeof b==='string'?b:''}:(a||{}); var cid=__seq++; __pending.set(cid, d); __send({op:'download', callId:cid, url:String(d.url||''), name:String(d.name||'')}); }",
            "function GM_openInTab(u, o){ __send({op:'openInTab', url:String(u||''), opts:o}); return {closed:false,close:function(){},onclose:null}; }",
            "function GM_setClipboard(t){ __send({op:'setClipboard', text:String(t==null?'':t)}); }",
            "function GM_notification(a, b){ __send({op:'notification', arg1:a, arg2:b}); }",
            "function GM_registerMenuCommand(n, fn, o){ var id='pm_'+(__seq++); if(typeof fn==='function') __menuFns.set(id, fn); __send({op:'registerMenuCommand', id:id, name:String(n||'Action'), opts:(o&&typeof o==='object')?o:{accessKey:typeof o==='string'?o:''}}); return id; }",
            "function GM_unregisterMenuCommand(id){ __menuFns.delete(id); __send({op:'unregisterMenuCommand', id:String(id||'')}); }",
            "function GM_cookieOp(subOp, d, cb){ var cid=__seq++; if(subOp==='list'){ return new Promise(function(resolve){ __pending.set(cid, function(l,err){ if(typeof cb==='function')try{cb(l,err);}catch(_e){} resolve(l||[]); }); __send({op:'cookie', subOp:'list', callId:cid, details:d||{}}); }); } return new Promise(function(resolve, reject){ __pending.set(cid, function(err){ if(typeof cb==='function')try{cb(err);}catch(_e){} if(err) reject(new Error(err)); else resolve(); }); __send({op:'cookie', subOp:subOp, callId:cid, details:d||{}}); }); }",
            "var GM_cookie = { list:function(d,c){return GM_cookieOp('list',d,c);}, set:function(d,c){return GM_cookieOp('set',d,c);}, delete:function(d,c){return GM_cookieOp('delete',d,c);} };",
            "function GM_getResourceText(n){ var e=__resData[n]; return (e&&typeof e.text==='string')?e.text:null; }",
            "function GM_getResourceURL(n){ var e=__resData[n]; return (e&&typeof e.url==='string')?e.url:null; }",
            "function GM_getTab(cb){ var cid=__seq++; return new Promise(function(resolve){ __pending.set(cid, function(t){ if(typeof cb==='function')try{cb(t||{});}catch(_e){} resolve(t||{}); }); __send({op:'getTab', callId:cid}); }); }",
            "function GM_saveTab(tabObj){ var cid=__seq++; return new Promise(function(resolve){ __pending.set(cid, function(r){ resolve(r); }); __send({op:'saveTab', callId:cid, tabObj:tabObj||{}}); }); }",
            "function GM_getTabs(cb){ var cid=__seq++; return new Promise(function(resolve){ __pending.set(cid, function(ts){ if(typeof cb==='function')try{cb(ts||{});}catch(_e){} resolve(ts||{}); }); __send({op:'getTabs', callId:cid}); }); }",
            "function GM_log(){ var parts=[]; for(var i=0;i<arguments.length;i++){ try{parts.push(typeof arguments[i]==='object'?JSON.stringify(arguments[i]):String(arguments[i]));}catch(_e){parts.push(String(arguments[i]));} } __send({op:'log', level:'INFO', message:parts.join(' ')}); }",
            "var GM = { info:GM_info, getValue:function(k,d){return Promise.resolve(GM_getValue(k,d));}, setValue:function(k,v){GM_setValue(k,v);return Promise.resolve();}, deleteValue:function(k){GM_deleteValue(k);return Promise.resolve();}, listValues:function(){return Promise.resolve(GM_listValues());}, getValues:function(k){return Promise.resolve(GM_getValues(k));}, setValues:function(e){GM_setValues(e);return Promise.resolve();}, deleteValues:function(k){GM_deleteValues(k);return Promise.resolve();}, addValueChangeListener:function(k,cb){return Promise.resolve(GM_addValueChangeListener(k,cb));}, removeValueChangeListener:function(i){GM_removeValueChangeListener(i);return Promise.resolve();}, addStyle:function(c){return Promise.resolve(GM_addStyle(c));}, addElement:function(a,b,c){return Promise.resolve(GM_addElement(a,b,c));}, xmlHttpRequest:function(d){var __h=null; var __p=new Promise(function(resolve,reject){var cp=Object.assign({},d||{});var ul=cp.onload,ue=cp.onerror,ua=cp.onabort;cp.onload=function(r){if(typeof ul==='function')try{ul(r);}catch(_e){}resolve(r);};cp.onerror=function(e){if(typeof ue==='function')try{ue(e);}catch(_e){}reject(e);};cp.onabort=function(e){if(typeof ua==='function')try{ua(e);}catch(_e){}reject(e);};__h=GM_xmlhttpRequest(cp);}); __p.abort=function(){if(__h&&typeof __h.abort==='function')__h.abort();}; return __p;}, download:function(a,b){return new Promise(function(resolve,reject){var d=typeof a==='string'?{url:a,name:typeof b==='string'?b:''}:Object.assign({},a||{});var ul=d.onload,ue=d.onerror;d.onload=function(r){if(typeof ul==='function')try{ul(r);}catch(_e){}resolve(r);};d.onerror=function(e){if(typeof ue==='function')try{ue(e);}catch(_e){}reject(e);};GM_download(d);});}, openInTab:function(u,o){return Promise.resolve(GM_openInTab(u,o));}, setClipboard:function(t){GM_setClipboard(t);return Promise.resolve();}, notification:function(a,b){GM_notification(a,b);return Promise.resolve();}, registerMenuCommand:function(n,f,o){return Promise.resolve(GM_registerMenuCommand(n,f,o));}, unregisterMenuCommand:function(i){GM_unregisterMenuCommand(i);return Promise.resolve();}, cookie:GM_cookie, getResourceText:function(n){return Promise.resolve(GM_getResourceText(n));}, getResourceURL:function(n){return Promise.resolve(GM_getResourceURL(n));}, getTab:GM_getTab, saveTab:GM_saveTab, getTabs:GM_getTabs };"
        ]).join("\n");
    }

    Core.buildPageBridgeClientSource = buildPageBridgeClientSource;
})(globalThis);
