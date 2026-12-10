package app.harvester.companion.settings.appearance

import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.harvester.companion.theme.UhIconId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryPickerSheet(
    onDismiss: () -> Unit,
    onMediaSelected: (uri: Uri, isVideo: Boolean) -> Unit,
    onBrowseFiles: () -> Unit,
) {
    val context = LocalContext.current
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val gridColumns = if (isLandscape) 5 else 3
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var accessLevel by remember { mutableStateOf(checkMediaAccess(context)) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var mediaItems by remember { mutableStateOf<List<GalleryMediaItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(accessLevel != MediaAccessLevel.NONE) }
    var activeFilter by remember { mutableStateOf<GalleryFilter>(GalleryFilter.All) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        accessLevel = checkMediaAccess(context)
        refreshNonce++
    }

    LaunchedEffect(accessLevel, refreshNonce) {
        if (accessLevel == MediaAccessLevel.NONE) {
            mediaItems = emptyList()
            isLoading = false
        } else {
            isLoading = true
            mediaItems = withContext(Dispatchers.IO) { queryDeviceMedia(context) }
            isLoading = false
        }
    }

    val albums = remember(mediaItems) {
        mediaItems
            .groupingBy { it.bucketName }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key to it.value }
            .take(12)
    }

    val filteredItems = remember(mediaItems, activeFilter) {
        when (val f = activeFilter) {
            GalleryFilter.All -> mediaItems
            GalleryFilter.Photos -> mediaItems.filter { !it.isVideo }
            GalleryFilter.Videos -> mediaItems.filter { it.isVideo }
            is GalleryFilter.Album -> mediaItems.filter { it.bucketName == f.name }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Choose Wallpaper",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (accessLevel != MediaAccessLevel.NONE && !isLoading) {
                        Text(
                            text = "${filteredItems.size} items",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .border(
                                0.8.dp,
                                MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(16.dp),
                            )
                            .clickable {
                                onDismiss()
                                onBrowseFiles()
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painter = uhIconPainter(id = UhIconId.UH_IC_FOLDER_24),
                                contentDescription = "Browse Files",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Browse Files",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            painter = uhIconPainter(id = R.drawable.uh_ic_close_24),
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            if (accessLevel == MediaAccessLevel.NONE) {
                GalleryPermissionGate(
                    onRequestPermissions = { permissionLauncher.launch(requiredMediaPermissions()) },
                    onBrowseFiles = {
                        onDismiss()
                        onBrowseFiles()
                    },
                )
            } else {
                if (accessLevel == MediaAccessLevel.PARTIAL) {
                    GalleryPartialAccessBanner(
                        onManageClick = { permissionLauncher.launch(requiredMediaPermissions()) },
                    )
                }

                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 10.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "filter_all") {
                        GalleryFilterChip(
                            label = "All",
                            selected = activeFilter == GalleryFilter.All,
                            onClick = { activeFilter = GalleryFilter.All },
                        )
                    }
                    item(key = "filter_photos") {
                        GalleryFilterChip(
                            label = "Photos",
                            selected = activeFilter == GalleryFilter.Photos,
                            onClick = { activeFilter = GalleryFilter.Photos },
                        )
                    }
                    item(key = "filter_videos") {
                        GalleryFilterChip(
                            label = "Videos",
                            selected = activeFilter == GalleryFilter.Videos,
                            onClick = { activeFilter = GalleryFilter.Videos },
                        )
                    }
                    items(albums, key = { (name, _) -> "album_$name" }) { (albumName, count) ->
                        GalleryFilterChip(
                            label = "$albumName ($count)",
                            selected = activeFilter == GalleryFilter.Album(albumName),
                            onClick = { activeFilter = GalleryFilter.Album(albumName) },
                        )
                    }
                }

                when {
                    isLoading -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 2.5.dp)
                        }
                    }
                    filteredItems.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "No media found here",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 14.sp,
                                )
                                TextButton(
                                    onClick = {
                                        onDismiss()
                                        onBrowseFiles()
                                    },
                                ) {
                                    Text("Browse Files")
                                }
                            }
                        }
                    }
                    else -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(gridColumns),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(filteredItems, key = { "${it.isVideo}_${it.id}" }) { item ->
                                GalleryMediaCell(
                                    item = item,
                                    onClick = {
                                        onDismiss()
                                        onMediaSelected(item.uri, item.isVideo)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
