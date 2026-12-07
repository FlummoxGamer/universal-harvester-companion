// -----------------------------------------------------------------------------
// UH Bridge FP Module 3F: Full Intl.* + Date + Number Locale Lockdown (en-US / UTC)
// Locks all 8 Intl constructors, Date locale/timezone formatting, and
// Number.prototype.toLocaleString to en-US + UTC when no explicit locale is passed.
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function installIntlLocaleGuard(fpState, utils) {
        const win = utils.win || window;
        const { cloak } = utils;

        const DEFAULT_LOCALE = "en-US";
        const DEFAULT_TZ = "UTC";
        const WEEKDAYS = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];
        const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
        const pad2 = (n) => (n < 10 ? "0" + n : String(n));
        const pad4 = (n) => {
            const abs = Math.abs(n);
            const s = abs < 10 ? "000" + abs : (abs < 100 ? "00" + abs : (abs < 1000 ? "0" + abs : String(abs)));
            return n < 0 ? "-" + s : s;
        };

        const isEmptyLocale = (loc) =>
            loc === undefined ||
            loc === null ||
            (typeof loc === "string" && loc.trim() === "") ||
            (Array.isArray(loc) && loc.length === 0);

        const explicitLocaleMap = new WeakMap();
        const explicitTzMap = new WeakMap();

        // 1) Wrap all 8 Intl constructors + resolvedOptions()
        try {
            if (win.Intl && typeof win.Intl === "object") {
                const wrapIntlCtor = (ctorName, opts) => {
                    const OrigCtor = win.Intl[ctorName];
                    if (typeof OrigCtor !== "function") return;
                    const allowNonNew = opts && opts.allowNonNew === true;
                    const lockTz = opts && opts.lockTz === true;
                    const lockNumSys = opts && opts.lockNumSys === true;
                    const lockCal = opts && opts.lockCal === true;

                    const prepareArgs = (argsList) => {
                        const args = Array.prototype.slice.call(argsList);
                        const locales = args[0];
                        const options = args[1];
                        const hasExplicitLocale = !isEmptyLocale(locales);
                        const hasExplicitTz = Boolean(options && typeof options === "object" && options.timeZone !== undefined);

                        if (!fpState.disabled) {
                            if (!hasExplicitLocale) {
                                args[0] = DEFAULT_LOCALE;
                            }
                            if (lockTz) {
                                const merged = (options && typeof options === "object")
                                    ? Object.assign({}, options)
                                    : {};
                                if (merged.timeZone === undefined) merged.timeZone = DEFAULT_TZ;
                                if (merged.calendar === undefined) merged.calendar = "gregory";
                                if (merged.numberingSystem === undefined) merged.numberingSystem = "latn";
                                args[1] = merged;
                            }
                        }
                        return { args, hasExplicitLocale, hasExplicitTz };
                    };

                    const tagInst = (inst, hasExplicitLocale, hasExplicitTz) => {
                        try {
                            if (inst && typeof inst === "object") {
                                explicitLocaleMap.set(inst, hasExplicitLocale);
                                if (lockTz) explicitTzMap.set(inst, hasExplicitTz);
                            }
                        } catch (_e) {}
                        return inst;
                    };

                    let Wrapped;
                    if (typeof win.Proxy === "function" && !utils.xray) {
                        Wrapped = new win.Proxy(OrigCtor, {
                            construct(target, argArray, newTarget) {
                                const prep = prepareArgs(argArray);
                                const inst = Reflect.construct(target, prep.args, newTarget === Wrapped ? target : newTarget);
                                return tagInst(inst, prep.hasExplicitLocale, prep.hasExplicitTz);
                            },
                            apply(target, thisArg, argArray) {
                                if (!allowNonNew) {
                                    throw new win.TypeError(`Constructor Intl.${ctorName} requires 'new'`);
                                }
                                const prep = prepareArgs(argArray);
                                const inst = Reflect.apply(target, thisArg, prep.args);
                                return tagInst(inst, prep.hasExplicitLocale, prep.hasExplicitTz);
                            }
                        });
                        cloak(Wrapped, ctorName, OrigCtor.length);
                    } else if (!utils.xray) {
                        Wrapped = cloak(function () {
                            const isNew = Boolean(new.target);
                            if (!isNew && !allowNonNew) {
                                throw new win.TypeError(`Constructor Intl.${ctorName} requires 'new'`);
                            }
                            const prep = prepareArgs(arguments);
                            const inst = isNew
                                ? Reflect.construct(OrigCtor, prep.args, new.target === Wrapped ? OrigCtor : new.target)
                                : OrigCtor.apply(this, prep.args);
                            return tagInst(inst, prep.hasExplicitLocale, prep.hasExplicitTz);
                        }, ctorName, OrigCtor.length);
                        try {
                            Wrapped.prototype = OrigCtor.prototype;
                            if (typeof OrigCtor.supportedLocalesOf === "function") {
                                Wrapped.supportedLocalesOf = OrigCtor.supportedLocalesOf;
                            }
                        } catch (_e) {}
                    }

                    if (OrigCtor.prototype && typeof OrigCtor.prototype.resolvedOptions === "function") {
                        const origResolved = OrigCtor.prototype.resolvedOptions;
                        OrigCtor.prototype.resolvedOptions = cloak(function resolvedOptions() {
                            const res = origResolved.apply(this, arguments);
                            if (fpState.disabled || !res || typeof res !== "object") return res;
                            const hasExplicitLoc = explicitLocaleMap.get(this) === true;
                            const hasExplicitTimeZone = explicitTzMap.get(this) === true;
                            try {
                                if (!hasExplicitLoc) {
                                    res.locale = DEFAULT_LOCALE;
                                }
                                if (lockTz && !hasExplicitTimeZone) {
                                    res.timeZone = DEFAULT_TZ;
                                }
                                if (lockCal && !hasExplicitLoc) {
                                    res.calendar = "gregory";
                                }
                                if (lockNumSys && !hasExplicitLoc && "numberingSystem" in res) {
                                    res.numberingSystem = "latn";
                                }
                            } catch (_e) {}
                            return res;
                        }, "resolvedOptions", 0);
                    }

                    if (Wrapped) {
                        try {
                            Object.defineProperty(win.Intl, ctorName, {
                                value: Wrapped,
                                writable: true,
                                enumerable: false,
                                configurable: true
                            });
                        } catch (_e) {}
                    }
                };

                wrapIntlCtor("DateTimeFormat", { allowNonNew: true, lockTz: true, lockNumSys: true, lockCal: true });
                wrapIntlCtor("NumberFormat", { allowNonNew: true, lockNumSys: true });
                wrapIntlCtor("Collator", { allowNonNew: true });
                wrapIntlCtor("PluralRules", { allowNonNew: false });
                wrapIntlCtor("RelativeTimeFormat", { allowNonNew: false, lockNumSys: true });
                wrapIntlCtor("ListFormat", { allowNonNew: false });
                wrapIntlCtor("DisplayNames", { allowNonNew: false });
                wrapIntlCtor("Segmenter", { allowNonNew: false });
            }
        } catch (_e) {}

        // 2) Date.prototype UTC + en-US normalization
        try {
            if (win.Date && win.Date.prototype) {
                const dp = win.Date.prototype;
                const origGetTime = dp.getTime;

                if (typeof dp.getTimezoneOffset === "function") {
                    const origGetTzOffset = dp.getTimezoneOffset;
                    dp.getTimezoneOffset = cloak(function getTimezoneOffset() {
                        if (fpState.disabled) return origGetTzOffset.apply(this, arguments);
                        return Number.isNaN(origGetTime.call(this)) ? NaN : 0;
                    }, "getTimezoneOffset", 0);
                }

                const formatUtcDatePart = (d) =>
                    `${WEEKDAYS[d.getUTCDay()]} ${MONTHS[d.getUTCMonth()]} ${pad2(d.getUTCDate())} ${pad4(d.getUTCFullYear())}`;

                const formatUtcTimePart = (d) =>
                    `${pad2(d.getUTCHours())}:${pad2(d.getUTCMinutes())}:${pad2(d.getUTCSeconds())} GMT+0000 (Coordinated Universal Time)`;

                if (typeof dp.toString === "function") {
                    const origToString = dp.toString;
                    dp.toString = cloak(function toString() {
                        if (fpState.disabled) return origToString.apply(this, arguments);
                        const ms = origGetTime.call(this);
                        if (Number.isNaN(ms)) return "Invalid Date";
                        return `${formatUtcDatePart(this)} ${formatUtcTimePart(this)}`;
                    }, "toString", 0);
                }

                if (typeof dp.toDateString === "function") {
                    const origToDateString = dp.toDateString;
                    dp.toDateString = cloak(function toDateString() {
                        if (fpState.disabled) return origToDateString.apply(this, arguments);
                        const ms = origGetTime.call(this);
                        if (Number.isNaN(ms)) return "Invalid Date";
                        return formatUtcDatePart(this);
                    }, "toDateString", 0);
                }

                if (typeof dp.toTimeString === "function") {
                    const origToTimeString = dp.toTimeString;
                    dp.toTimeString = cloak(function toTimeString() {
                        if (fpState.disabled) return origToTimeString.apply(this, arguments);
                        const ms = origGetTime.call(this);
                        if (Number.isNaN(ms)) return "Invalid Date";
                        return formatUtcTimePart(this);
                    }, "toTimeString", 0);
                }

                const wrapDateLocaleMethod = (methodName) => {
                    const orig = dp[methodName];
                    if (typeof orig !== "function") return;
                    dp[methodName] = cloak(function (locales, options) {
                        if (fpState.disabled) return orig.apply(this, arguments);
                        const effLoc = isEmptyLocale(locales) ? DEFAULT_LOCALE : locales;
                        const effOpts = (options && typeof options === "object")
                            ? Object.assign({ timeZone: DEFAULT_TZ }, options)
                            : { timeZone: DEFAULT_TZ };
                        return orig.call(this, effLoc, effOpts);
                    }, methodName, 0);
                };

                wrapDateLocaleMethod("toLocaleString");
                wrapDateLocaleMethod("toLocaleDateString");
                wrapDateLocaleMethod("toLocaleTimeString");
            }
        } catch (_e) {}

        // 3) Number.prototype.toLocaleString (blocks regional grouping leaks like 10,00,000)
        try {
            if (win.Number && win.Number.prototype && typeof win.Number.prototype.toLocaleString === "function") {
                const origNumLocale = win.Number.prototype.toLocaleString;
                win.Number.prototype.toLocaleString = cloak(function toLocaleString(locales, options) {
                    if (fpState.disabled) return origNumLocale.apply(this, arguments);
                    const effLoc = isEmptyLocale(locales) ? DEFAULT_LOCALE : locales;
                    return options !== undefined
                        ? origNumLocale.call(this, effLoc, options)
                        : origNumLocale.call(this, effLoc);
                }, "toLocaleString", 0);
            }
        } catch (_e) {}
    }

    const ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.installIntlLocaleGuard = installIntlLocaleGuard;
})(globalThis);
