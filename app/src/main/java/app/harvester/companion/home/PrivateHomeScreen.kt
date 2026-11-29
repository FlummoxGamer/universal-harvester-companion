package app.harvester.companion.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.SettingsPrefs

/**
 * Ultra-clean minimal Private Home screen shown when a new Private tab is opened.
 * Relies on the browser's main address bar for search and places a custom icon-only
 * Clear Private Session control in the top-right corner.
 */
@Composable
fun PrivateHomeScreen(
    privateTabCount: Int,
    hasTempSearches: Boolean,
    onClearPrivateSession: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isAddressBarBottom by SettingsPrefs.addressBarBottomFlow(context).collectAsState()

    val bgObsidian = Color(0xFF090712)
    val violetGlow = Color(0xFF7C3AED)
    val violetSoft = Color(0xFFB794F4)
    val cardSurface = Color(0xFF141024)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgObsidian)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        violetGlow.copy(alpha = 0.22f),
                        Color.Transparent,
                    ),
                    radius = 950f,
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .displayCutoutPadding(),
    ) {
        if (privateTabCount > 0 || hasTempSearches) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        top = if (!isAddressBarBottom) 62.dp else 14.dp,
                        end = 16.dp,
                    )
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                violetGlow.copy(alpha = 0.26f),
                                cardSurface.copy(alpha = 0.92f),
                            )
                        )
                    )
                    .border(1.dp, violetSoft.copy(alpha = 0.34f), CircleShape)
                    .semantics { contentDescription = "Clear private session" }
                    .clickable(
                        role = Role.Button,
                        onClick = onClearPrivateSession,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                PrivateSweepFlameIcon(
                    primaryTint = Color(0xFFEDE9FE),
                    glowTint = violetSoft,
                    modifier = Modifier.size(21.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .widthIn(max = 380.dp)
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                violetGlow.copy(alpha = 0.28f),
                                cardSurface,
                            )
                        )
                    )
                    .border(1.2.dp, violetSoft.copy(alpha = 0.36f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.uh_ic_private_vibe_24),
                    contentDescription = "Private Browsing",
                    tint = Color.White,
                    modifier = Modifier.size(38.dp),
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "Private Browsing",
                color = Color(0xFFF4F1FF),
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Cookies, site data, and history stay isolated and vanish when you close your private tabs.",
                color = Color(0xFFA79EC2),
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}
