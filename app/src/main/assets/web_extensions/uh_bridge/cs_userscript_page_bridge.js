// -----------------------------------------------------------------------------
// UH Bridge Content Module: Userscript True Page-World Runner & Nonce GM Bridge
// Executes scripts in the real page context while securely bridging full GM_* /
// GM.* APIs via per-injection nonce-isolated CustomEvents, falling back cleanly
// to the sandbox if page CSP blocks inline script injection.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    const Core = root.__uhUsCore;
    if (!Core || Core.tryRunInPageWorld) return;

    function clonePlain(val) {
        if (val == null || typeof val !== "object") return val;
        try {
            return JSON.parse(JSON.stringify(val));
        } catch (_e) {
            return null;
        }
    }

    function registerPageBridgeSession(packetMeta, env) {
        const nonce = Math.random().toString(36).slice(2) + Date.now().toString(36);
        const reqEvent = "__uh_us_req_" + nonce;
        const resEvent = "__uh_us_res_" + nonce;
        const sn = (packetMeta && packetMeta.name) || "userscript";
        const gm = env.gm || {};
        const gmDataBucket = clonePlain(Core.gmDataStore[sn] || {}) || {};
        const resBucket = clonePlain(Core.resDataStore[sn] || {}) || {};
        const activeXhrs = new Map();
        const registeredMenuCbs = new Set();

        function sendToPage(payload) {
            try {
                document.dispatchEvent(new CustomEvent(resEvent, { detail: JSON.stringify(payload) }));
            } catch (_e) {}
        }

        function handleRequest(rawDetail) {
            let msg;
            try {
                msg = typeof rawDetail === "string" ? JSON.parse(rawDetail) : rawDetail;
            } catch (_e) {
                return;
            }
            if (!msg || typeof msg !== "object") return;
            const op = msg.op;
            const callId = msg.callId;

            if (op === "log") {
                Core.reportLog(sn, msg.level || "INFO", msg.message || "");
                return;
            }
            if (op === "setValue" && typeof gm.GM_setValue === "function") {
                gm.GM_setValue(msg.key, msg.value);
                return;
            }
            if (op === "deleteValue" && typeof gm.GM_deleteValue === "function") {
                gm.GM_deleteValue(msg.key);
                return;
            }
            if (op === "setValues" && typeof gm.GM_setValues === "function") {
                gm.GM_setValues(msg.entries || {});
                return;
            }
            if (op === "deleteValues" && typeof gm.GM_deleteValues === "function") {
                gm.GM_deleteValues(msg.keys || []);
                return;
            }
            if (op === "addStyle") {
                Core.api.runtime.sendMessage({ type: "UH_INSERT_CSS", css: String(msg.css || "") }).catch(() => {});
                return;
            }
            if (op === "openInTab" && typeof gm.GM_openInTab === "function") {
                gm.GM_openInTab(msg.url || "", msg.opts);
                return;
            }
            if (op === "setClipboard" && typeof gm.GM_setClipboard === "function") {
                gm.GM_setClipboard(msg.text || "");
                return;
            }
            if (op === "notification" && typeof gm.GM_notification === "function") {
                gm.GM_notification(msg.arg1, msg.arg2);
                return;
            }
            if (op === "download" && typeof gm.GM_download === "function") {
                Promise.resolve(gm.GM_download({
                    url: msg.url,
                    name: msg.name,
                    onload: function () { sendToPage({ kind: "cb", callId, event: "onload", arg: null }); },
                    onerror: function (err) { sendToPage({ kind: "cb", callId, event: "onerror", arg: clonePlain(err) }); }
                }));
                return;
            }
            if (op === "registerMenuCommand" && typeof gm.GM_registerMenuCommand === "function") {
                const cmdId = msg.id;
                registeredMenuCbs.add(cmdId);
                gm.GM_registerMenuCommand(
                    msg.name,
                    function () { sendToPage({ kind: "menu", id: cmdId }); },
                    Object.assign({}, msg.opts || {}, { id: cmdId })
                );
                return;
            }
            if (op === "unregisterMenuCommand" && typeof gm.GM_unregisterMenuCommand === "function") {
                registeredMenuCbs.delete(msg.id);
                gm.GM_unregisterMenuCommand(msg.id);
                return;
            }
            if (op === "xhr") {
                if (typeof gm.GM_xmlhttpRequest !== "function") {
                    sendToPage({ kind: "xhr", callId, event: "onerror", arg: { readyState: 4, status: 0, error: "Unavailable" } });
                    return;
                }
                const details = Object.assign({}, msg.details || {});
                const wantsBinary = details.responseType === "arraybuffer" || details.responseType === "blob";
                if (wantsBinary) {
                    // Request raw text fallback or base64 through content GM layer
                    details.onload = function (res) {
                        const out = {
                            readyState: res.readyState,
                            status: res.status,
                            statusText: res.statusText,
                            responseText: res.responseText,
                            responseHeaders: res.responseHeaders,
                            finalUrl: res.finalUrl,
                            lengthComputable: res.lengthComputable,
                            loaded: res.loaded,
                            total: res.total,
                            context: res.context
                        };
                        if (details.responseType === "blob" && res.response instanceof Blob) {
                            const r = new FileReader();
                            r.onload = function () {
                                const s = String(r.result || "");
                                const i = s.indexOf(",");
                                out._b64 = i >= 0 ? s.slice(i + 1) : s;
                                out._mime = res.response.type || "application/octet-stream";
                                sendToPage({ kind: "xhr", callId, event: "onload", arg: out });
                            };
                            r.readAsDataURL(res.response);
                            return;
                        }
                        if (details.responseType === "arraybuffer" && res.response instanceof ArrayBuffer) {
                            const bytes = new Uint8Array(res.response);
                            let bin = "";
                            for (let i = 0; i < bytes.length; i += 0x8000) {
                                bin += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
                            }
                            out._b64 = btoa(bin);
                            sendToPage({ kind: "xhr", callId, event: "onload", arg: out });
                            return;
                        }
                        sendToPage({ kind: "xhr", callId, event: "onload", arg: out });
                    };
                } else {
                    details.onload = function (res) {
                        sendToPage({ kind: "xhr", callId, event: "onload", arg: clonePlain(res) });
                    };
                }
                ["onerror", "ontimeout", "onprogress", "onreadystatechange", "onloadstart", "onloadend", "onabort"].forEach((evKey) => {
                    if (evKey === "onload") return;
                    details[evKey] = function (res) {
                        sendToPage({ kind: "xhr", callId, event: evKey, arg: clonePlain(res) });
                    };
                });
                const handle = gm.GM_xmlhttpRequest(details);
                if (handle) activeXhrs.set(callId, handle);
                return;
            }
            if (op === "xhrAbort") {
                const handle = activeXhrs.get(callId);
                if (handle && typeof handle.abort === "function") handle.abort();
                activeXhrs.delete(callId);
                return;
            }
            if (op === "cookie" && gm.GM_cookie && typeof gm.GM_cookie[msg.subOp] === "function") {
                gm.GM_cookie[msg.subOp](msg.details || {}, function (arg1, arg2) {
                    sendToPage({ kind: "cookie", callId, arg1: clonePlain(arg1), arg2: clonePlain(arg2) });
                });
                return;
            }
            if (op === "getTab" && typeof gm.GM_getTab === "function") {
                gm.GM_getTab(function (tab) { sendToPage({ kind: "resolve", callId, val: clonePlain(tab) }); });
                return;
            }
            if (op === "saveTab" && typeof gm.GM_saveTab === "function") {
                Promise.resolve(gm.GM_saveTab(msg.tabObj || {})).then(function (r) {
                    sendToPage({ kind: "resolve", callId, val: clonePlain(r) });
                });
                return;
            }
            if (op === "getTabs" && typeof gm.GM_getTabs === "function") {
                gm.GM_getTabs(function (tabs) { sendToPage({ kind: "resolve", callId, val: clonePlain(tabs) }); });
            }
        }

        document.addEventListener(reqEvent, function (ev) {
            handleRequest(ev && ev.detail);
        });

        return {
            reqEvent,
            resEvent,
            gmInfo: clonePlain(gm.GM_info || {}),
            gmDataBucket,
            resBucket,
            grants: Array.isArray(packetMeta && packetMeta.grants) ? packetMeta.grants : []
        };
    }

    function buildPageBridgeClientSource(session) {
        return [
            "var __reqEv = " + JSON.stringify(session.reqEvent) + ";",
            "var __resEv = " + JSON.stringify(session.resEvent) + ";",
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
            "function __send(obj){ try{ document.dispatchEvent(new CustomEvent(__reqEv, { detail: JSON.stringify(obj) })); }catch(_e){} }",
            "function __b64ToBytes(b64){ var bin=atob(b64||''), out=new Uint8Array(bin.length); for(var i=0;i<bin.length;i++) out[i]=bin.charCodeAt(i); return out; }",
            "function __notifyVal(k, oldVal, newVal){ __valListeners.forEach(function(e){ if(e.k===k){ try{e.cb(k, oldVal, newVal, false);}catch(_e){} } }); }",
            "document.addEventListener(__resEv, function(ev){",
            "  var msg; try{ msg = typeof ev.detail === 'string' ? JSON.parse(ev.detail) : ev.detail; }catch(_e){ return; }",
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
            "});",
            "function GM_getValue(k, defVal){ if(!__hasGrant('GM_getValue','GM.getValue','GM_getValues','GM.getValues')) return defVal; if(!Object.prototype.hasOwnProperty.call(__gmData, String(k))) return defVal; try{ var r = __gmData[String(k)]; return (r === undefined || r === null || r === '') ? defVal : JSON.parse(r); }catch(_e){ return defVal; } }",
            "function GM_setValue(k, v){ if(!__hasGrant('GM_setValue','GM.setValue','GM_setValues','GM.setValues')) return; var sk=String(k), oldV=GM_getValue(sk, undefined), enc; try{enc=JSON.stringify(v);}catch(_e){enc=JSON.stringify(String(v));} if(enc===undefined)enc='null'; __gmData[sk]=enc; __send({op:'setValue', key:sk, value:v}); __notifyVal(sk, oldV, v); }",
            "function GM_deleteValue(k){ if(!__hasGrant('GM_deleteValue','GM.deleteValue','GM_deleteValues','GM.deleteValues')) return; var sk=String(k), oldV=GM_getValue(sk, undefined); delete __gmData[sk]; __send({op:'deleteValue', key:sk}); __notifyVal(sk, oldV, undefined); }",
            "function GM_listValues(){ if(!__hasGrant('GM_listValues','GM.listValues')) return []; return Object.keys(__gmData); }",
            "function GM_getValues(kd){ var out={}; if(!__hasGrant('GM_getValues','GM.getValues','GM_getValue','GM.getValue')) return out; if(Array.isArray(kd)){ kd.forEach(function(k){ var v=GM_getValue(String(k), undefined); if(v!==undefined) out[String(k)]=v; }); } else if(kd && typeof kd === 'object'){ Object.keys(kd).forEach(function(k){ out[k]=GM_getValue(k, kd[k]); }); } return out; }",
            "function GM_setValues(entries){ if(!entries||typeof entries!=='object'||!__hasGrant('GM_setValues','GM.setValues','GM_setValue','GM.setValue')) return; Object.keys(entries).forEach(function(k){ var oldV=GM_getValue(k,undefined), v=entries[k], enc; try{enc=JSON.stringify(v);}catch(_e){enc=JSON.stringify(String(v));} if(enc===undefined)enc='null'; __gmData[k]=enc; __notifyVal(k, oldV, v); }); __send({op:'setValues', entries:entries}); }",
            "function GM_deleteValues(keys){ if(!Array.isArray(keys)||!__hasGrant('GM_deleteValues','GM.deleteValues','GM_deleteValue','GM.deleteValue')) return; keys.forEach(function(k){ var sk=String(k), oldV=GM_getValue(sk,undefined); delete __gmData[sk]; __notifyVal(sk, oldV, undefined); }); __send({op:'deleteValues', keys:keys}); }",
            "function GM_addValueChangeListener(k, cb){ var id='pvcl_'+(++__seq); if(typeof cb==='function') __valListeners.set(id,{k:String(k),cb:cb}); return id; }",
            "function GM_removeValueChangeListener(id){ __valListeners.delete(id); }",
            "function GM_addStyle(css){ var t=String(css==null?'':css); var s=document.createElement('style'); s.textContent=t; (document.head||document.documentElement).appendChild(s); __send({op:'addStyle', css:t}); return s; }",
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
            "var GM = { info:GM_info, getValue:function(k,d){return Promise.resolve(GM_getValue(k,d));}, setValue:function(k,v){GM_setValue(k,v);return Promise.resolve();}, deleteValue:function(k){GM_deleteValue(k);return Promise.resolve();}, listValues:function(){return Promise.resolve(GM_listValues());}, getValues:function(k){return Promise.resolve(GM_getValues(k));}, setValues:function(e){GM_setValues(e);return Promise.resolve();}, deleteValues:function(k){GM_deleteValues(k);return Promise.resolve();}, addValueChangeListener:function(k,cb){return Promise.resolve(GM_addValueChangeListener(k,cb));}, removeValueChangeListener:function(i){GM_removeValueChangeListener(i);return Promise.resolve();}, addStyle:function(c){return Promise.resolve(GM_addStyle(c));}, addElement:function(a,b,c){return Promise.resolve(GM_addElement(a,b,c));}, xmlHttpRequest:function(d){return new Promise(function(resolve,reject){var cp=Object.assign({},d||{});var ul=cp.onload,ue=cp.onerror;cp.onload=function(r){if(typeof ul==='function')try{ul(r);}catch(_e){}resolve(r);};cp.onerror=function(e){if(typeof ue==='function')try{ue(e);}catch(_e){}reject(e);};GM_xmlhttpRequest(cp);});}, download:function(a,b){GM_download(a,b);return Promise.resolve();}, openInTab:function(u,o){return Promise.resolve(GM_openInTab(u,o));}, setClipboard:function(t){GM_setClipboard(t);return Promise.resolve();}, notification:function(a,b){GM_notification(a,b);return Promise.resolve();}, registerMenuCommand:function(n,f,o){return Promise.resolve(GM_registerMenuCommand(n,f,o));}, unregisterMenuCommand:function(i){GM_unregisterMenuCommand(i);return Promise.resolve();}, cookie:GM_cookie, getResourceText:function(n){return Promise.resolve(GM_getResourceText(n));}, getResourceURL:function(n){return Promise.resolve(GM_getResourceURL(n));}, getTab:GM_getTab, saveTab:GM_saveTab, getTabs:GM_getTabs };"
        ].join("\n");
    }

    function tryRunInPageWorld(packetMeta, combinedBody, env, unwrap) {
        try {
            const parent = document.head || document.documentElement;
            if (!parent) return false;
            const scriptName = String((packetMeta && packetMeta.name) || "userscript");
            const markerAttr = "data-uh-us-ran-" + Math.random().toString(36).slice(2, 10);
            const session = registerPageBridgeSession(packetMeta, env);
            const reqEv = session.reqEvent;

            const wrapped = unwrap
                ? [
                    "(function(){var r=document.documentElement;if(r)r.setAttribute(" + JSON.stringify(markerAttr) + ",'1');})();",
                    String(combinedBody || ""),
                    "//# sourceURL=uh-userscript-page://" + encodeURIComponent(scriptName) + ".user.js"
                ].join("\n")
                : [
                    "(function(){",
                    "  var __root = document.documentElement;",
                    "  if (__root) __root.setAttribute(" + JSON.stringify(markerAttr) + ", '1');",
                    "  var __emit = function(lvl, msg){",
                    "    try { document.dispatchEvent(new CustomEvent(" + JSON.stringify(reqEv) + ", { detail: JSON.stringify({ op: 'log', level: lvl, message: String(msg || '') }) })); } catch(_e) {}",
                    "  };",
                    "  var __fmt = function(args){",
                    "    var out = [];",
                    "    for (var i = 0; i < args.length; i++) {",
                    "      var a = args[i];",
                    "      if (a instanceof Error) out.push((a.name || 'Error') + ': ' + a.message);",
                    "      else if (typeof a === 'object' && a !== null) { try { out.push(JSON.stringify(a)); } catch(_e) { out.push(String(a)); } }",
                    "      else out.push(String(a));",
                    "    }",
                    "    return out.join(' ');",
                    "  };",
                    "  var __baseCon = window.console || console;",
                    "  var __con = {",
                    "    log: function(){ try{__baseCon.log.apply(__baseCon, arguments);}catch(_e){} __emit('INFO', __fmt(arguments)); },",
                    "    info: function(){ try{__baseCon.info.apply(__baseCon, arguments);}catch(_e){} __emit('INFO', __fmt(arguments)); },",
                    "    debug: function(){ try{__baseCon.debug.apply(__baseCon, arguments);}catch(_e){} __emit('INFO', __fmt(arguments)); },",
                    "    warn: function(){ try{__baseCon.warn.apply(__baseCon, arguments);}catch(_e){} __emit('WARN', __fmt(arguments)); },",
                    "    error: function(){ try{__baseCon.error.apply(__baseCon, arguments);}catch(_e){} __emit('ERROR', __fmt(arguments)); }",
                    "  };",
                    buildPageBridgeClientSource(session),
                    "  try {",
                    "    (function(",
                    "      window, self, globalThis, unsafeWindow, console,",
                    "      GM, GM_info,",
                    "      GM_getValue, GM_setValue, GM_deleteValue, GM_listValues,",
                    "      GM_getValues, GM_setValues, GM_deleteValues,",
                    "      GM_addValueChangeListener, GM_removeValueChangeListener,",
                    "      GM_addStyle, GM_addElement, GM_xmlhttpRequest,",
                    "      GM_download, GM_openInTab, GM_setClipboard, GM_notification,",
                    "      GM_registerMenuCommand, GM_unregisterMenuCommand,",
                    "      GM_cookie, GM_getResourceText, GM_getResourceURL,",
                    "      GM_getTab, GM_saveTab, GM_getTabs, GM_log",
                    "    ){",
                    String(combinedBody || ""),
                    "\n    }).call(",
                    "      window, window, window, window, window, __con,",
                    "      GM, GM_info,",
                    "      GM_getValue, GM_setValue, GM_deleteValue, GM_listValues,",
                    "      GM_getValues, GM_setValues, GM_deleteValues,",
                    "      GM_addValueChangeListener, GM_removeValueChangeListener,",
                    "      GM_addStyle, GM_addElement, GM_xmlhttpRequest,",
                    "      GM_download, GM_openInTab, GM_setClipboard, GM_notification,",
                    "      GM_registerMenuCommand, GM_unregisterMenuCommand,",
                    "      GM_cookie, GM_getResourceText, GM_getResourceURL,",
                    "      GM_getTab, GM_saveTab, GM_getTabs, GM_log",
                    "    );",
                    "  } catch (__err) {",
                    "    __emit('ERROR', (__err && (__err.stack || __err.message)) ? String(__err.stack || __err.message) : String(__err));",
                    "  }",
                    "})();",
                    "//# sourceURL=uh-userscript-page://" + encodeURIComponent(scriptName) + ".user.js"
                ].join("\n");

            const scriptEl = document.createElement("script");
            scriptEl.textContent = wrapped;
            parent.appendChild(scriptEl);
            scriptEl.remove();

            const rootEl = document.documentElement;
            const didRun = Boolean(rootEl && rootEl.getAttribute(markerAttr) === "1");
            if (rootEl && didRun) {
                rootEl.removeAttribute(markerAttr);
            }
            return didRun;
        } catch (_e) {
            return false;
        }
    }

    Core.tryRunInPageWorld = tryRunInPageWorld;
})(globalThis);
