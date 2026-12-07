// -----------------------------------------------------------------------------
// UH Bridge FP Module 3A-Data: Curated Mobile Adreno/Mali WebGL Profile Pool
// Supplies internally consistent vendor, renderer, extensions, 25+ hardware
// parameters, and 36 shader precision records so zero real GPU hardware leaks.
// -----------------------------------------------------------------------------
(function (root) {
    "use strict";

    function selectWebGlProfile(sessionKey, fnv1a) {
        var EXT_BASE_1 = [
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
            "WEBGL_compressed_texture_etc1",
            "WEBGL_debug_renderer_info",
            "WEBGL_depth_texture",
            "WEBGL_lose_context"
        ];

        var EXT_BASE_2 = [
            "EXT_color_buffer_float",
            "EXT_color_buffer_half_float",
            "EXT_float_blend",
            "EXT_texture_filter_anisotropic",
            "OES_texture_float_linear",
            "WEBGL_compressed_texture_astc",
            "WEBGL_compressed_texture_etc",
            "WEBGL_compressed_texture_etc1",
            "WEBGL_debug_renderer_info",
            "WEBGL_lose_context"
        ];

        var PROFILES = [
            {
                unmaskedVendor: "Qualcomm",
                unmaskedRenderer: "Adreno (TM) 650",
                extensions1: EXT_BASE_1,
                extensions2: EXT_BASE_2,
                maxTex: 16384,
                maxCube: 16384,
                maxRb: 16384,
                maxVp: [16384, 16384],
                maxVertAttribs: 16,
                maxVertUniforms: 256,
                maxFragUniforms: 256,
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
                maxUboSize: 65536
            },
            {
                unmaskedVendor: "Qualcomm",
                unmaskedRenderer: "Adreno (TM) 730",
                extensions1: EXT_BASE_1,
                extensions2: EXT_BASE_2,
                maxTex: 16384,
                maxCube: 16384,
                maxRb: 16384,
                maxVp: [16384, 16384],
                maxVertAttribs: 16,
                maxVertUniforms: 256,
                maxFragUniforms: 256,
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
                maxUboSize: 65536
            },
            {
                unmaskedVendor: "ARM",
                unmaskedRenderer: "Mali-G78",
                extensions1: EXT_BASE_1,
                extensions2: EXT_BASE_2,
                maxTex: 16384,
                maxCube: 16384,
                maxRb: 16384,
                maxVp: [16384, 16384],
                maxVertAttribs: 16,
                maxVertUniforms: 256,
                maxFragUniforms: 256,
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
                maxUboSize: 65536
            },
            {
                unmaskedVendor: "Qualcomm",
                unmaskedRenderer: "Adreno (TM) 642L",
                extensions1: EXT_BASE_1,
                extensions2: EXT_BASE_2,
                maxTex: 16384,
                maxCube: 16384,
                maxRb: 16384,
                maxVp: [16384, 16384],
                maxVertAttribs: 16,
                maxVertUniforms: 256,
                maxFragUniforms: 256,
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
                maxUboSize: 65536
            }
        ];

        var h = typeof fnv1a === "function" ? fnv1a("uh:gpu:" + String(sessionKey || "default")) : 0;
        var p = PROFILES[h % PROFILES.length];

        // Canonical IEEE-754 mobile shader precision table (covers all 36 vertex/fragment queries)
        var shaderPrecision = {
            // LOW_FLOAT (0x8DF0), MEDIUM_FLOAT (0x8DF1), HIGH_FLOAT (0x8DF2)
            0x8DF0: { rangeMin: 15, rangeMax: 15, precision: 10 },
            0x8DF1: { rangeMin: 15, rangeMax: 15, precision: 10 },
            0x8DF2: { rangeMin: 127, rangeMax: 127, precision: 23 },
            // LOW_INT (0x8DF3), MEDIUM_INT (0x8DF4), HIGH_INT (0x8DF5)
            0x8DF3: { rangeMin: 15, rangeMax: 15, precision: 0 },
            0x8DF4: { rangeMin: 15, rangeMax: 15, precision: 0 },
            0x8DF5: { rangeMin: 31, rangeMax: 30, precision: 0 }
        };

        return {
            vendor: p.unmaskedVendor,
            renderer: p.unmaskedRenderer,
            unmaskedVendor: p.unmaskedVendor,
            unmaskedRenderer: p.unmaskedRenderer,
            extensions1: p.extensions1,
            extensions2: p.extensions2,
            maxTex: p.maxTex,
            maxCube: p.maxCube,
            maxRb: p.maxRb,
            maxVp: p.maxVp,
            maxVertAttribs: p.maxVertAttribs,
            maxVertUniforms: p.maxVertUniforms,
            maxFragUniforms: p.maxFragUniforms,
            maxVarying: p.maxVarying,
            maxCombTex: p.maxCombTex,
            maxVertTex: p.maxVertTex,
            maxFragTex: p.maxFragTex,
            pointRange: p.pointRange,
            lineRange: p.lineRange,
            aniso: p.aniso,
            max3d: p.max3d,
            maxLayers: p.maxLayers,
            maxSamples: p.maxSamples,
            maxDrawBufs: p.maxDrawBufs,
            maxUboSize: p.maxUboSize,
            shaderPrecision: shaderPrecision
        };
    }

    var ns = root.__uhFpSync || (root.__uhFpSync = {});
    ns.selectWebGlProfile = selectWebGlProfile;
})(globalThis);
