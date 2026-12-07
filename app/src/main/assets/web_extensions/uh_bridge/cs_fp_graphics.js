// -----------------------------------------------------------------------------
// UH Bridge FP Module 3A: WebGPU Adapter Info Masking
// Canvas 2D and WebGL/WebGL2 protection are handled natively by GeckoView's
// C++ nsRFPService so JS hooks never conflict or cause cross-context leaks.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function installGraphicsGuard(fpState, utils) {
        var win = utils.win || window;
        var cloak = utils.cloak;
        var toPageVal = utils.toPageVal;

        try {
            if (typeof win.GPU !== "undefined" && win.GPU.prototype && typeof win.GPU.prototype.requestAdapter === "function") {
                var origReqAdapter = win.GPU.prototype.requestAdapter;
                win.GPU.prototype.requestAdapter = cloak(function requestAdapter() {
                    var promise = origReqAdapter.apply(this, arguments);
                    if (!promise || typeof promise.then !== "function") return promise;
                    return promise.then(cloak(function (adapter) {
                        if (!adapter || fpState.disabled) return adapter;
                        var maskedInfo = toPageVal({
                            vendor: "",
                            architecture: "",
                            device: "",
                            description: ""
                        });
                        try {
                            if (typeof Object.freeze === "function") Object.freeze(maskedInfo);
                        } catch (_e) {}
                        try {
                            Object.defineProperty(adapter, "info", {
                                get: cloak(function () { return maskedInfo; }, "get info"),
                                enumerable: true,
                                configurable: true
                            });
                        } catch (_e) {}
                        try {
                            if (typeof adapter.requestAdapterInfo === "function") {
                                Object.defineProperty(adapter, "requestAdapterInfo", {
                                    value: cloak(function requestAdapterInfo() {
                                        return win.Promise.resolve(maskedInfo);
                                    }, "requestAdapterInfo"),
                                    writable: true,
                                    enumerable: true,
                                    configurable: true
                                });
                            }
                        } catch (_e) {}
                        return adapter;
                    }, ""));
                }, "requestAdapter");
            }
        } catch (_e) {}
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installGraphicsGuard = installGraphicsGuard;
})(globalThis);
