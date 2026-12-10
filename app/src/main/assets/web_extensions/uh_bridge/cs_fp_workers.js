// -----------------------------------------------------------------------------
// UH Bridge FP Module 3D: Classic Worker, Module Worker & SharedWorker Parity
// Injects a native-cloaked prelude mirroring per-domain UA, appVersion,
// Linux aarch64 platform, hardwareConcurrency, languages, WebGL GPU profile,
// OffscreenCanvas farbling, and UTC parity across Worker realms.
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function installWorkersGuard(fpState, utils, selectWebGlProfile) {
        const win = utils.win || window;
        if (utils.xray) return;
        const { fnv1a, createPrng, cloak, resolveDomainIdentity } = utils;

        const HARDWARE_CORE_POOL = [2, 4, 8];

        const buildWorkerPrelude = () => {
            const ident = resolveDomainIdentity(fpState.sessionKey, fpState.originBase, fpState.rawInitialUa || "");
            const effPlatform = ident.isDesktop ? "Linux x86_64" : "Linux aarch64";
            const effCores = HARDWARE_CORE_POOL[fnv1a(`${fpState.seed}:hwcores`) % HARDWARE_CORE_POOL.length];
            const gpu = typeof selectWebGlProfile === "function"
                ? selectWebGlProfile(fpState.seed, fnv1a, createPrng)
                : null;
            const gpuPayload = gpu ? {
                v: gpu.unmaskedVendor,
                r: gpu.unmaskedRenderer,
                e1: gpu.extensions1,
                e2: gpu.extensions2,
                mt: gpu.maxTex,
                mc: gpu.maxCube,
                mr: gpu.maxRb,
                mv: gpu.maxVp,
                va: gpu.maxVertAttribs,
                vu: gpu.maxVertUniforms,
                fu: gpu.maxFragUniforms,
                vy: gpu.maxVarying,
                ct: gpu.maxCombTex,
                vt: gpu.maxVertTex,
                ft: gpu.maxFragTex,
                pr: gpu.pointRange,
                lr: gpu.lineRange,
                an: gpu.aniso,
                m3: gpu.max3d,
                ml: gpu.maxLayers,
                ms: gpu.maxSamples,
                md: gpu.maxDrawBufs,
                mu: gpu.maxUboSize
            } : null;

            const timeOffset = ((fnv1a(`${fpState.seed}:time_j`) & 255) / 255) * 0.4;

            return `(function(){try{
const _cm=new WeakMap();
const _ots=Function.prototype.toString;
const _ts=function toString(){return _cm.has(this)?_cm.get(this):_ots.apply(this,arguments);};
_cm.set(_ts,"function toString() { [native code] }");
Object.defineProperty(Function.prototype,"toString",{value:_ts,writable:true,enumerable:false,configurable:true});
const _cl=(fn,nm)=>{try{_cm.set(fn,"function "+nm+"() { [native code] }");Object.defineProperty(fn,"name",{value:nm,configurable:true});}catch(_e){}return fn;};
const _dg=(o,k,v)=>{try{Object.defineProperty(o,k,{get:_cl(function(){return v;},"get "+k),enumerable:true,configurable:true});}catch(_e){}};
const np=self.navigator?Object.getPrototypeOf(self.navigator):null;
if(np){
_dg(np,"userAgent",${JSON.stringify(ident.ua)});
_dg(np,"appVersion",${JSON.stringify(ident.appVersion)});
_dg(np,"platform",${JSON.stringify(effPlatform)});
_dg(np,"productSub","20100101");
_dg(np,"hardwareConcurrency",${effCores});
_dg(np,"language","en-US");
_dg(np,"languages",Object.freeze(["en-US","en"]));
}
const _ie=(l)=>l===undefined||l===null||(typeof l==="string"&&l.trim()==="")||(Array.isArray(l)&&l.length===0);
if(typeof Date!=="undefined"&&Date.prototype){
const _dp=Date.prototype,_gt=_dp.getTime;
const _wd=["Sun","Mon","Tue","Wed","Thu","Fri","Sat"],_mo=["Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec"];
const _p2=(n)=>n<10?"0"+n:String(n);
const _p4=(n)=>{const a=Math.abs(n),s=a<10?"000"+a:(a<100?"00"+a:(a<1000?"0"+a:String(a)));return n<0?"-"+s:s;};
const _fd=(d)=>_wd[d.getUTCDay()]+" "+_mo[d.getUTCMonth()]+" "+_p2(d.getUTCDate())+" "+_p4(d.getUTCFullYear());
const _ft=(d)=>_p2(d.getUTCHours())+":"+_p2(d.getUTCMinutes())+":"+_p2(d.getUTCSeconds())+" GMT+0000 (Coordinated Universal Time)";
_dp.getTimezoneOffset=_cl(function getTimezoneOffset(){return Number.isNaN(_gt.call(this))?NaN:0;},"getTimezoneOffset");
_dp.toString=_cl(function toString(){return Number.isNaN(_gt.call(this))?"Invalid Date":(_fd(this)+" "+_ft(this));},"toString");
_dp.toDateString=_cl(function toDateString(){return Number.isNaN(_gt.call(this))?"Invalid Date":_fd(this);},"toDateString");
_dp.toTimeString=_cl(function toTimeString(){return Number.isNaN(_gt.call(this))?"Invalid Date":_ft(this);},"toTimeString");
["toLocaleString","toLocaleDateString","toLocaleTimeString"].forEach((m)=>{
const _om=_dp[m];if(typeof _om==="function"){
_dp[m]=_cl(function(l,o){return _om.call(this,_ie(l)?"en-US":l,Object.assign({timeZone:"UTC"},o&&typeof o==="object"?o:{}));},m);
}});
}
if(typeof Number!=="undefined"&&Number.prototype&&typeof Number.prototype.toLocaleString==="function"){
const _onl=Number.prototype.toLocaleString;
Number.prototype.toLocaleString=_cl(function toLocaleString(l,o){return o!==undefined?_onl.call(this,_ie(l)?"en-US":l,o):_onl.call(this,_ie(l)?"en-US":l);},"toLocaleString");
}
if(self.Intl&&typeof self.Intl==="object"){
const _lm=new WeakMap(),_tm=new WeakMap();
const _wi=(nm,an,tz)=>{const OC=self.Intl[nm];if(typeof OC!=="function")return;
const W=_cl(function(l,o){const nw=Boolean(new.target);if(!nw&&!an)throw new TypeError("Constructor Intl."+nm+" requires 'new'");
const a=Array.prototype.slice.call(arguments),hl=!_ie(l),ht=Boolean(o&&typeof o==="object"&&o.timeZone!==undefined);
if(!hl)a[0]="en-US";
if(tz){const mo=o&&typeof o==="object"?Object.assign({},o):{};if(mo.timeZone===undefined)mo.timeZone="UTC";if(mo.calendar===undefined)mo.calendar="gregory";if(mo.numberingSystem===undefined)mo.numberingSystem="latn";a[1]=mo;}
const inst=nw?Reflect.construct(OC,a,new.target===W?OC:new.target):OC.apply(this,a);
try{if(inst&&typeof inst==="object"){_lm.set(inst,hl);if(tz)_tm.set(inst,ht);}}catch(_e){}
return inst;},nm);
try{W.prototype=OC.prototype;Object.defineProperty(OC.prototype,"constructor",{value:W,writable:true,enumerable:false,configurable:true});}catch(_e){}
if(typeof OC.supportedLocalesOf==="function")W.supportedLocalesOf=_cl(function supportedLocalesOf(){return OC.supportedLocalesOf.apply(OC,arguments);},"supportedLocalesOf");
if(OC.prototype&&typeof OC.prototype.resolvedOptions==="function"){
const _or=OC.prototype.resolvedOptions;
OC.prototype.resolvedOptions=_cl(function resolvedOptions(){
const r=_or.apply(this,arguments);
if(r&&typeof r==="object"){try{if(!_lm.get(this)){r.locale="en-US";if("numberingSystem" in r)r.numberingSystem="latn";if(tz)r.calendar="gregory";}if(tz&&!_tm.get(this))r.timeZone="UTC";}catch(_e){}}
return r;},"resolvedOptions");
}
try{Object.defineProperty(self.Intl,nm,{value:W,writable:true,enumerable:false,configurable:true});}catch(_e){}
};
_wi("DateTimeFormat",true,true);_wi("NumberFormat",true,false);_wi("Collator",true,false);
_wi("PluralRules",false,false);_wi("RelativeTimeFormat",false,false);_wi("ListFormat",false,false);
_wi("DisplayNames",false,false);_wi("Segmenter",false,false);
}
if(self.performance&&typeof self.performance.now==="function"){
const _pp=Object.getPrototypeOf(self.performance),_opn=_pp&&_pp.now? _pp.now : self.performance.now;
let _lpn=0;
const _qpn=_cl(function now(){const r=_opn.apply(this,arguments);if(typeof r!=="number"||!Number.isFinite(r))return r;const q=Math.floor(r/2)*2+${timeOffset};if(q<_lpn)return _lpn;_lpn=q;return q;},"now");
try{if(_pp&&_pp.now)_pp.now=_qpn;else self.performance.now=_qpn;}catch(_e){}
}
const _g=${JSON.stringify(gpuPayload)};
if(_g){
const _pw=(pr,i2)=>{if(!pr)return;
if(typeof pr.getParameter==="function"){
const _op=pr.getParameter;
pr.getParameter=_cl(function getParameter(p){
switch(p){
case 0x1F00:case 0x9245:return _g.v;
case 0x1F01:case 0x9246:return _g.r;
case 0x1F02:return i2?"WebGL 2.0":"WebGL 1.0";
case 0x8B8C:return i2?"WebGL GLSL ES 3.00":"WebGL GLSL ES 1.0";
case 0x0D33:return _g.mt;case 0x851C:return _g.mc;case 0x84E8:return _g.mr;
case 0x0D3A:return new Int32Array(_g.mv);case 0x8869:return _g.va;
case 0x8DFB:return _g.vu;case 0x8DFD:return _g.fu;case 0x8DFC:return _g.vy;
case 0x8B4D:return _g.ct;case 0x8B4C:return _g.vt;case 0x8872:return _g.ft;
case 0x846E:return new Float32Array(_g.lr);case 0x846D:return new Float32Array(_g.pr);
case 0x84FF:return _g.an;case 0x8073:return _g.m3;case 0x88FF:return _g.ml;
case 0x8D57:return _g.ms;case 0x8CDF:case 0x8824:return _g.md;case 0x8A30:return _g.mu;
default:return _op.apply(this,arguments);
}},"getParameter");
}
if(typeof pr.getSupportedExtensions==="function"){
pr.getSupportedExtensions=_cl(function getSupportedExtensions(){return (i2?_g.e2:_g.e1).slice();},"getSupportedExtensions");
}
if(typeof pr.readPixels==="function"){
const _orp=pr.readPixels;
pr.readPixels=_cl(function readPixels(x,y,w,h,f,t,px){
const r=_orp.apply(this,arguments);
try{if(px&&(px instanceof Uint8Array||px instanceof Uint8ClampedArray)&&px.length>=16){
const idx=(((${fpState.seed}>>>0)%Math.max(1,px.length>>2))*4);
if(px[idx+3]>0){px[idx]=px[idx]>=255?254:(px[idx]^1);}
}}catch(_e){}
return r;
},"readPixels");
}
};
if(typeof OffscreenCanvas!=="undefined"&&OffscreenCanvas.prototype&&typeof OffscreenCanvas.prototype.convertToBlob==="function"){
const _ocb=OffscreenCanvas.prototype.convertToBlob;
OffscreenCanvas.prototype.convertToBlob=_cl(function convertToBlob(opts){
try{const w=this.width|0,h=this.height|0;if(w>0&&h>0&&w<=2048&&h<=2048){
const c=new OffscreenCanvas(w,h),x=c.getContext("2d");
if(x){x.drawImage(this,0,0);const im=x.getImageData(0,0,Math.min(w,8),Math.min(h,8));
if(im&&im.data&&im.data.length>=4){const i=(((${fpState.seed}>>>0)%Math.max(1,im.data.length>>2))*4);im.data[i]=im.data[i]>=255?254:(im.data[i]^1);x.putImageData(im,0,0);}
return _ocb.call(c,opts);}}}catch(_e){}
return _ocb.apply(this,arguments);
},"convertToBlob");
}
if(typeof WebGLRenderingContext!=="undefined")_pw(WebGLRenderingContext.prototype,false);
if(typeof WebGL2RenderingContext!=="undefined")_pw(WebGL2RenderingContext.prototype,true);
}
}catch(_e){}})();\n`;
        };

        const canWrapUrl = (urlStr) => {
            if (!urlStr) return false;
            return (
                urlStr.startsWith("blob:") ||
                urlStr.startsWith("/") ||
                urlStr.startsWith("./") ||
                urlStr.startsWith("../") ||
                urlStr.startsWith(win.location.origin)
            );
        };

        const createWrappedBlobUrl = (scriptURL, isModule) => {
            const absUrl = new win.URL(String(scriptURL), win.location.href).href;
            const prelude = buildWorkerPrelude();
            const loader = isModule
                ? `await import(${JSON.stringify(absUrl)});\n`
                : `importScripts(${JSON.stringify(absUrl)});\n`;
            const blob = new win.Blob([prelude + loader], { type: "application/javascript" });
            return win.URL.createObjectURL(blob);
        };

        // 1) Wrap Worker (supports both classic and type:"module" Workers)
        try {
            if (typeof win.Worker === "function") {
                const OrigWorker = win.Worker;
                const WrappedWorker = cloak(function Worker(scriptURL, options) {
                    try {
                        if (!fpState.disabled) {
                            const urlStr = String(scriptURL || "");
                            if (canWrapUrl(urlStr)) {
                                const isModule = Boolean(options && options.type === "module");
                                const blobUrl = createWrappedBlobUrl(urlStr, isModule);
                                const w = new OrigWorker(blobUrl, options);
                                try {
                                    if (typeof win.setTimeout === "function") {
                                        win.setTimeout(() => { try { win.URL.revokeObjectURL(blobUrl); } catch (_e) {} }, 15000);
                                    }
                                } catch (_e) {}
                                return w;
                            }
                        }
                    } catch (_e) {}
                    return new OrigWorker(scriptURL, options);
                }, "Worker", 1);
                WrappedWorker.prototype = OrigWorker.prototype;
                win.Worker = WrappedWorker;
            }
        } catch (_e) {}

        // 2) Wrap SharedWorker (classic + module)
        try {
            if (typeof win.SharedWorker === "function") {
                const OrigSharedWorker = win.SharedWorker;
                const WrappedSharedWorker = cloak(function SharedWorker(scriptURL, options) {
                    try {
                        if (!fpState.disabled) {
                            const urlStr = String(scriptURL || "");
                            if (canWrapUrl(urlStr)) {
                                const isModule = Boolean(options && typeof options === "object" && options.type === "module");
                                const blobUrl = createWrappedBlobUrl(urlStr, isModule);
                                const sw = new OrigSharedWorker(blobUrl, options);
                                try {
                                    if (typeof win.setTimeout === "function") {
                                        win.setTimeout(() => { try { win.URL.revokeObjectURL(blobUrl); } catch (_e) {} }, 15000);
                                    }
                                } catch (_e) {}
                                return sw;
                            }
                        }
                    } catch (_e) {}
                    return new OrigSharedWorker(scriptURL, options);
                }, "SharedWorker", 1);
                WrappedSharedWorker.prototype = OrigSharedWorker.prototype;
                win.SharedWorker = WrappedSharedWorker;
            }
        } catch (_e) {}
    }

    const ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installWorkersGuard = installWorkersGuard;
})(globalThis);
