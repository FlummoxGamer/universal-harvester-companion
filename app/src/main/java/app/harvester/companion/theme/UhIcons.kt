package app.harvester.companion.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import java.util.concurrent.ConcurrentHashMap

// --- Section: UhIconId ---

object UhIconId {
    const val AC_IC_ARROW_COUNTER_CLOCKWISE_24 = -1001
    const val IC_ADD = -1002
    const val IC_ADD_ROUNDED = -1003
    const val IC_ARROW_OUT = -1004
    const val IC_BACK = -1005
    const val IC_CLOSE = -1006
    const val IC_CODE = -1007
    const val IC_EDIT = -1008
    const val IC_GLOBE = -1009
    const val IC_HISTORY = -1010
    const val IC_HOME = -1011
    const val IC_IMAGE_FRAME = -1012
    const val IC_MENU = -1013
    const val IC_MIC = -1014
    const val IC_SHIELD = -1015
    const val IC_TOOLS = -1016
    const val IC_TRIANGLE_DOWN = -1017
    const val UH_IC_ACCESSIBILITY_24 = -1018
    const val UH_IC_APPEARANCE_24 = -1019
    const val UH_IC_AUTOPLAY_24 = -1020
    const val UH_IC_BACK_24 = -1021
    const val UH_IC_BOOKMARK_24 = -1022
    const val UH_IC_BOOKMARK_FILL_24 = -1023
    const val UH_IC_CAT_ADS_24 = -1024
    const val UH_IC_CAT_CUSTOM_RULES_24 = -1025
    const val UH_IC_CAT_MALWARE_24 = -1026
    const val UH_IC_CAT_NUCLEAR_24 = -1027
    const val UH_IC_CAT_PHISHING_24 = -1028
    const val UH_IC_CAT_REGIONAL_24 = -1029
    const val UH_IC_CAT_SOCIAL_24 = -1030
    const val UH_IC_CAT_TRACKERS_24 = -1031
    const val UH_IC_CHECK_24 = -1032
    const val UH_IC_CHEVRON_RIGHT_24 = -1033
    const val UH_IC_COOKIES_24 = -1034
    const val UH_IC_COPY_24 = -1035
    const val UH_IC_DELETE_24 = -1036
    const val UH_IC_DEVICE_DESKTOP_24 = -1037
    const val UH_IC_DEVICE_MOBILE_24 = -1038
    const val UH_IC_DEVTOOLS_24 = -1039
    const val UH_IC_DOWNLOADS_24 = -1040
    const val UH_IC_EDIT_24 = -1041
    const val UH_IC_EXTENSIONS_24 = -1042
    const val UH_IC_FILE_APK_24 = -1043
    const val UH_IC_FILE_ARCHIVE_24 = -1044
    const val UH_IC_FILE_AUDIO_24 = -1045
    const val UH_IC_FILE_DOCUMENT_24 = -1046
    const val UH_IC_FILE_GENERIC_24 = -1047
    const val UH_IC_FILE_IMAGE_24 = -1048
    const val UH_IC_FILE_VIDEO_24 = -1049
    const val UH_IC_FOLDER_24 = -1050
    const val UH_IC_FORWARD_24 = -1051
    const val UH_IC_FULLSCREEN_24 = -1052
    const val UH_IC_FULLSCREEN_EXIT_24 = -1053
    const val UH_IC_GLOBE_24 = -1054
    const val UH_IC_GOOGLE_LENS_24 = -1055
    const val UH_IC_INFO_24 = -1056
    const val UH_IC_LINK_24 = -1057
    const val UH_IC_LIST_VIEW_24 = -1058
    const val UH_IC_LOCAL_NETWORK_24 = -1059
    const val UH_IC_LOCATION_24 = -1060
    const val UH_IC_LOCK = -1061
    const val UH_IC_LOCK_OPEN = -1062
    const val UH_IC_LOGS_24 = -1063
    const val UH_IC_MICROPHONE_24 = -1064
    const val UH_IC_MORE_24 = -1065
    const val UH_IC_NOTIFICATION_24 = -1066
    const val UH_IC_OPEN_IN_APP_24 = -1067
    const val UH_IC_PAUSE_24 = -1068
    const val UH_IC_PG_ADVANCED_24 = -1069
    const val UH_IC_PG_APP_REDIRECT_24 = -1070
    const val UH_IC_PG_COOKIE_BANNER_24 = -1071
    const val UH_IC_PG_COOKIE_JAR_24 = -1072
    const val UH_IC_PG_DEAMP_24 = -1073
    const val UH_IC_PG_DNT_24 = -1074
    const val UH_IC_PG_DOH_DNS_24 = -1075
    const val UH_IC_PG_FILTER_LISTS_24 = -1076
    const val UH_IC_PG_FINGERPRINT_24 = -1077
    const val UH_IC_PG_GPC_24 = -1078
    const val UH_IC_PG_HTTPS_24 = -1079
    const val UH_IC_PG_JS_BLOCK_24 = -1080
    const val UH_IC_PG_POPUP_BLOCK_24 = -1081
    const val UH_IC_PG_SAFE_BROWSING_24 = -1082
    const val UH_IC_PG_SHIELD_LEVEL_24 = -1083
    const val UH_IC_PG_SITE_CONTROLS_24 = -1084
    const val UH_IC_PG_URL_CLEAN_24 = -1085
    const val UH_IC_PG_WEBRTC_24 = -1086
    const val UH_IC_PIN_24 = -1087
    const val UH_IC_PLAY_24 = -1088
    const val UH_IC_PLUS_24 = -1089
    const val UH_IC_PRINT_24 = -1090
    const val UH_IC_PRIVATE_MODE_24 = -1091
    const val UH_IC_QR_CODE_24 = -1092
    const val UH_IC_RELOAD_24 = -1093
    const val UH_IC_RETRY_24 = -1094
    const val UH_IC_SCRIPT_COMMANDS_24 = -1095
    const val UH_IC_SCRIPT_UPDATE_24 = -1096
    const val UH_IC_SCRIPT_UPDATE_ALL_24 = -1097
    const val UH_IC_SCRIPTS_24 = -1098
    const val UH_IC_SEARCH_24 = -1099
    const val UH_IC_SETTINGS_24 = -1100
    const val UH_IC_SHARE_24 = -1101
    const val UH_IC_SHIELD_CHECKMARK_24 = -1102
    const val UH_IC_SHIELD_LOCK_24 = -1103
    const val UH_IC_SHIELD_SLASH_24 = -1104
    const val UH_IC_SLEEP_MOON_24 = -1105
    const val UH_IC_SORT_24 = -1106
    const val UH_IC_STORAGE_24 = -1107
    const val UH_IC_TAB_GROUPS_24 = -1108
    const val UH_IC_TAB_MODERN_24 = -1109
    const val UH_IC_TRANSLATE_24 = -1110
    const val UH_IC_TRENDING_24 = -1111
    const val UH_IC_VIDEO_24 = -1112
    const val UH_IC_VOLUME_OFF_24 = -1113
    const val UH_IC_VOLUME_ON_24 = -1114
    const val UH_IC_WAITING_NETWORK_24 = -1115
    const val UH_IC_ZOOM_24 = -1116
    const val IC_FORWARD = -1117
    const val UH_IC_CAMERA_24 = -1118
    const val UH_IC_BOOKMARK_ADD_24 = -1119
    const val UH_IC_CLOSE_24 = -1120
    const val UH_IC_LIGHTNING_24 = -1121
    const val UH_IC_MEDIA_FORWARD10_24 = -1122
    const val UH_IC_MEDIA_NEXT_24 = -1123
    const val UH_IC_MEDIA_PAUSE_24 = -1124
    const val UH_IC_MEDIA_PLAY_24 = -1125
    const val UH_IC_MEDIA_PREV_24 = -1126
    const val UH_IC_MEDIA_REPLAY10_24 = -1127
    const val UH_IC_READER_MODE_24 = -1128
    const val UH_IC_UPDATE_24 = -1129
    const val UH_IC_DOWNLOAD_COMPLETE_24 = -1130
    const val UH_IC_DOWNLOAD_FAILED_24 = -1131
    const val UH_IC_DOWNLOAD_ONGOING_24 = -1132
    const val UH_IC_FILE_DOWNLOAD_24 = -1133
}

// --- Section: UhIconPainter ---

internal data class UhIconPathSpec(
    val data: String,
    val fillArgb: Long? = 0xFFFFFFFFL,
    val strokeArgb: Long? = null,
    val strokeWidth: Float = 0f,
    val roundCap: Boolean = false,
    val roundJoin: Boolean = false,
    val evenOdd: Boolean = false,
)

internal data class UhIconSpec(
    val autoMirror: Boolean = false,
    val viewportSize: Float = 24f,
    val paths: List<UhIconPathSpec>,
)

private val uhIconVectorCache = ConcurrentHashMap<Int, ImageVector>()

internal fun findUhIconSpec(id: Int): UhIconSpec? =
    findUhIconSpecPart1(id) ?: findUhIconSpecPart2(id)

internal fun resolveUhIconVector(id: Int): ImageVector? {
    if (id >= 0) return null
    uhIconVectorCache[id]?.let { return it }
    val spec = findUhIconSpec(id) ?: return null
    return uhIconVectorCache.computeIfAbsent(id) { buildUhIconVector(id, spec) }
}

private fun buildUhIconVector(id: Int, spec: UhIconSpec): ImageVector {
    val builder = ImageVector.Builder(
        name = "uh_icon_$id",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = spec.viewportSize,
        viewportHeight = spec.viewportSize,
        autoMirror = spec.autoMirror,
    )
    for (p in spec.paths) {
        builder.addPath(
            pathData = PathParser().parsePathString(p.data).toNodes(),
            pathFillType = if (p.evenOdd) androidx.compose.ui.graphics.PathFillType.EvenOdd else androidx.compose.ui.graphics.PathFillType.NonZero,
            fill = p.fillArgb?.let { SolidColor(Color(it)) },
            stroke = p.strokeArgb?.let { SolidColor(Color(it)) },
            strokeLineWidth = p.strokeWidth,
            strokeLineCap = if (p.roundCap) StrokeCap.Round else StrokeCap.Butt,
            strokeLineJoin = if (p.roundJoin) StrokeJoin.Round else StrokeJoin.Miter,
        )
    }
    return builder.build()
}

@Composable
fun uhIconPainter(id: Int): Painter {
    if (id >= 0) return painterResource(id = id)
    val vector = remember(id) { resolveUhIconVector(id) }
    return if (vector != null) {
        rememberVectorPainter(image = vector)
    } else {
        painterResource(id = id)
    }
}
