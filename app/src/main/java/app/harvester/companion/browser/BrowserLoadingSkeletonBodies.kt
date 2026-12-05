package app.harvester.companion.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
internal fun SearchSkeletonBody(
    blockColor: Color,
    subtleBlockColor: Color,
    accentSubtle: Color,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(subtleBlockColor),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(54.dp, 68.dp, 60.dp, 52.dp).forEach { w ->
            Box(
                modifier = Modifier
                    .width(w)
                    .height(24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(subtleBlockColor),
            )
        }
    }
    Spacer(modifier = Modifier.height(2.dp))
    repeat(3) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.44f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(subtleBlockColor),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.82f)
                    .height(18.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(accentSubtle),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(blockColor),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(subtleBlockColor),
            )
        }
    }
}

@Composable
internal fun VideoSkeletonBody(
    blockColor: Color,
    subtleBlockColor: Color,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(16.dp))
            .background(blockColor),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth(0.90f)
            .height(20.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(blockColor),
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(subtleBlockColor),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.48f)
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(blockColor),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.30f)
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(subtleBlockColor),
            )
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(4) {
            Box(
                modifier = Modifier
                    .width(66.dp)
                    .height(28.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(subtleBlockColor),
            )
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(2) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(92.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(subtleBlockColor),
            )
        }
    }
}

@Composable
internal fun ArticleSkeletonBody(
    blockColor: Color,
    subtleBlockColor: Color,
    accentSubtle: Color,
) {
    Box(
        modifier = Modifier
            .width(88.dp)
            .height(14.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(accentSubtle),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .height(22.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(blockColor),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(0.68f)
                .height(22.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(blockColor),
        )
    }
    Box(
        modifier = Modifier
            .fillMaxWidth(0.45f)
            .height(12.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(subtleBlockColor),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(132.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(subtleBlockColor),
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(1f, 0.95f, 0.91f, 0.72f, 0.96f, 0.84f).forEach { w ->
            Box(
                modifier = Modifier
                    .fillMaxWidth(w)
                    .height(13.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (w == 1f) blockColor else subtleBlockColor),
            )
        }
    }
}

@Composable
internal fun DefaultSkeletonBody(
    blockColor: Color,
    subtleBlockColor: Color,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth(0.72f)
            .height(22.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(blockColor),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(148.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(subtleBlockColor),
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(13.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(blockColor),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .height(13.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(subtleBlockColor),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(0.64f)
                .height(13.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(subtleBlockColor),
        )
    }
    Spacer(modifier = Modifier.height(6.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(78.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(subtleBlockColor),
        )
        Spacer(modifier = Modifier.width(2.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(78.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(subtleBlockColor),
        )
    }
}
