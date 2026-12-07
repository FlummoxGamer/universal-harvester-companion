// -----------------------------------------------------------------------------
// UH Bridge FP Module 3A-Data: Universal Generic WebGL Identity Profile
// Masks WebGL vendor/renderer to universal Gecko crowd ("Mozilla" / "Mozilla")
// with consistent hardware limits, canonical IEEE-754 shader precisions, and
// per-domain shuffled safe WebGL1/WebGL2 extension lists.
// -----------------------------------------------------------------------------
((root) => {
    "use strict";

    function selectWebGlProfile(domainSeed, fnv1a, createPrng) {
        const hash = typeof fnv1a === "function"
            ? fnv1a
            : (s) => {
                let h = 0x811c9dc5;
                const str = String(s || "");
                for (let i = 0; i < str.length; i++) {
                    h ^= str.charCodeAt(i);
                    h = Math.imul(h, 0x01000193);
                }
                return h >>> 0;
            };

        const makePrng = typeof createPrng === "function"
            ? createPrng
            : (seed) => {
                let a = seed >>> 0;
                return () => {
                    a = (a + 0x6d2b79f5) >>> 0;
                    let t = Math.imul(a ^ (a >>> 15), 1 | a);
                    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
                    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
                };
            };

        const CORE_EXT_1 = [
            "ANGLE_instanced_arrays",
            "EXT_blend_minmax",
            "EXT_color_buffer_half_float",
            "EXT_float_blend",
            "EXT_frag_depth",
            "EXT_shader_texture_lod",
            "EXT_sRGB",
            "EXT_texture_filter_anisotropic",
            "OES_element_index_uint",
            "OES_fbo_render_mipmap",
            "OES_standard_derivatives",
            "OES_texture_float",
            "OES_texture_float_linear",
            "OES_texture_half_float",
            "OES_texture_half_float_linear",
            "OES_vertex_array_object",
            "WEBGL_color_buffer_float",
            "WEBGL_compressed_texture_astc",
            "WEBGL_compressed_texture_etc",
            "WEBGL_debug_renderer_info",
            "WEBGL_depth_texture",
            "WEBGL_lose_context"
        ];

        const OPT_EXT_1 = [
            "WEBGL_compressed_texture_etc1",
            "WEBGL_draw_buffers",
            "EXT_disjoint_timer_query"
        ];

        const CORE_EXT_2 = [
            "EXT_color_buffer_float",
            "EXT_color_buffer_half_float",
            "EXT_float_blend",
            "EXT_texture_filter_anisotropic",
            "OES_texture_float_linear",
            "WEBGL_compressed_texture_astc",
            "WEBGL_compressed_texture_etc",
            "WEBGL_debug_renderer_info",
            "WEBGL_lose_context"
        ];

        const OPT_EXT_2 = [
            "WEBGL_compressed_texture_etc1",
            "OVR_multiview2",
            "EXT_texture_norm16"
        ];

        const seedStr = String(domainSeed || "default");

        const buildShuffledExts = (coreList, optList, tag) => {
            const list = coreList.slice();
            const rand = makePrng(hash(`uh:glext:${seedStr}:${tag}`));
            for (let i = 0; i < optList.length; i++) {
                if (rand() >= 0.45) {
                    list.push(optList[i]);
                }
            }
            for (let i = list.length - 1; i > 0; i--) {
                const j = Math.floor(rand() * (i + 1));
                const tmp = list[i];
                list[i] = list[j];
                list[j] = tmp;
            }
            return list;
        };

        // Canonical IEEE-754 mobile shader precision table (covers all 36 vertex/fragment queries)
        const shaderPrecision = {
            0x8DF0: { rangeMin: 15, rangeMax: 15, precision: 10 },
            0x8DF1: { rangeMin: 15, rangeMax: 15, precision: 10 },
            0x8DF2: { rangeMin: 127, rangeMax: 127, precision: 23 },
            0x8DF3: { rangeMin: 15, rangeMax: 15, precision: 0 },
            0x8DF4: { rangeMin: 15, rangeMax: 15, precision: 0 },
            0x8DF5: { rangeMin: 31, rangeMax: 30, precision: 0 }
        };

        // Universal generic Gecko crowd GPU identity (zero real GPU model leakage)
        return {
            vendor: "Mozilla",
            renderer: "Mozilla",
            unmaskedVendor: "Mozilla",
            unmaskedRenderer: "Mozilla",
            extensions1: buildShuffledExts(CORE_EXT_1, OPT_EXT_1, "w1"),
            extensions2: buildShuffledExts(CORE_EXT_2, OPT_EXT_2, "w2"),
            maxTex: 16384,
            maxCube: 16384,
            maxRb: 16384,
            maxVp: [16384, 16384],
            maxVertAttribs: 16,
            maxVertUniforms: 512,
            maxFragUniforms: 512,
            maxVarying: 15,
            maxCombTex: 32,
            maxVertTex: 16,
            maxFragTex: 16,
            pointRange: [1, 1024],
            lineRange: [1, 1],
            aniso: 16,
            max3d: 2048,
            maxLayers: 2048,
            maxSamples: 4,
            maxDrawBufs: 8,
            maxUboSize: 65536,
            shaderPrecision
        };
    }

    const ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.selectWebGlProfile = selectWebGlProfile;
})(globalThis);
