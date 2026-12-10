package app.harvester.companion.browser.reader

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import app.harvester.companion.theme.UhIconId

@Composable
internal fun ReaderVoiceSection(
    context: Context,
    state: ReaderUiState,
    detectedLangDisplay: String,
) {
    val prefs = state.prefs
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Listen / Read Aloud",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    val progressLabel = when {
                        state.sentences.isEmpty() -> "Preparing narration · Tap ▶ to load"
                        state.ttsIndex >= 0 -> "Sentence ${state.ttsIndex + 1} of ${state.sentences.size}"
                        else -> "Tap any voice to hear a live sample"
                    }
                    Text(
                        text = progressLabel,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.5.sp
                    )
                }

                IconButton(
                    onClick = { ReaderModeManager.skipTts(context, -1) },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_BACK_24),
                        contentDescription = "Previous sentence",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .clickable { ReaderModeManager.togglePlayPauseTts(context) }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (state.ttsPlaying) "❚❚" else "▶",
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                IconButton(
                    onClick = { ReaderModeManager.skipTts(context, 1) },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_FORWARD_24),
                        contentDescription = "Next sentence",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Speed options
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                    val selected = abs(prefs.ttsSpeed - spd) < 0.05f
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.background
                            )
                            .border(
                                width = if (selected) 0.dp else 1.dp,
                                color = if (selected) Color.Transparent
                                else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable { ReaderModeManager.setTtsSpeed(spd) }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${spd}×",
                            color = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }

            // Voice gender lock
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    ReaderVoiceGender.MALE,
                    ReaderVoiceGender.FEMALE,
                    ReaderVoiceGender.AUTO
                ).forEach { gender ->
                    val selected = prefs.voiceGender == gender
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.background
                            )
                            .border(
                                width = 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable { ReaderModeManager.setVoiceGender(gender) }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = gender.label,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }

            val onlineVoices = remember(state.availableVoices, prefs.voiceGender) {
                val allOnline = state.availableVoices.filter { it.isNeural }
                when (prefs.voiceGender) {
                    ReaderVoiceGender.AUTO -> allOnline
                    else -> allOnline.filter { it.gender == prefs.voiceGender }.ifEmpty { allOnline }
                }
            }
            val offlineVoices = remember(state.availableVoices, prefs.voiceGender) {
                val allOffline = state.availableVoices.filter { !it.isNeural }
                when (prefs.voiceGender) {
                    ReaderVoiceGender.AUTO -> allOffline
                    else -> allOffline.filter {
                        it.gender == prefs.voiceGender || it.gender == ReaderVoiceGender.AUTO
                    }.ifEmpty { allOffline }
                }
            }

            if (onlineVoices.isNotEmpty()) {
                Text(
                    text = "ONLINE VOICES · $detectedLangDisplay",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    onlineVoices.forEach { voice ->
                        val isChosen = prefs.voiceName == voice.name ||
                            (prefs.voiceName.isBlank() && voice == onlineVoices.first())
                        val isDemoPlaying = state.previewingVoiceName == voice.name
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isChosen) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.background
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isChosen) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { ReaderModeManager.selectVoiceOption(voice) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isDemoPlaying) "${voice.label} ♪" else voice.label,
                                color = if (isChosen) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp,
                                fontWeight = if (isChosen) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Text(
                text = "OFFLINE VOICES",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp
            )
            if (offlineVoices.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    offlineVoices.forEach { voice ->
                        val isChosen = prefs.voiceName == voice.name
                        val isDemoPlaying = state.previewingVoiceName == voice.name
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isChosen) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.background
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isChosen) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { ReaderModeManager.selectVoiceOption(voice) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isDemoPlaying) "${voice.label} ♪" else voice.label,
                                color = if (isChosen) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface,
                                fontSize = 11.5.sp,
                                fontWeight = if (isChosen) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(MaterialTheme.colorScheme.background)
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
                            RoundedCornerShape(11.dp)
                        )
                        .clickable {
                            runCatching {
                                val installIntent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
                                installIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(installIntent)
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "No offline $detectedLangDisplay voice installed",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Install system speech pack for offline reading",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.5.sp
                        )
                    }
                    Text(
                        text = "Install",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
        }
    }
}
