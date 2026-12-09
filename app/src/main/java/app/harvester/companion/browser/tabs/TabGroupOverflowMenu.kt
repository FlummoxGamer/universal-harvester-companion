package app.harvester.companion.browser.tabs

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R

@Composable
internal fun GroupCardOverflowMenu(
    expanded: Boolean,
    isPrivate: Boolean,
    onDismiss: () -> Unit,
    onOpenGroup: () -> Unit,
    onAddNewTabInGroup: () -> Unit,
    onEditGroup: () -> Unit,
    onBookmarkGroup: () -> Unit,
    onShareGroup: () -> Unit,
    onUngroup: () -> Unit,
    onCloseGroup: () -> Unit,
) {
    val menuBg = if (isPrivate) Color(0xFF1A142D) else MaterialTheme.colorScheme.background
    val itemColor = if (isPrivate) Color(0xFFF3EEFF) else MaterialTheme.colorScheme.onSurface
    val dangerColor = if (isPrivate) Color(0xFFF87171) else MaterialTheme.colorScheme.error

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = menuBg,
        shape = RoundedCornerShape(18.dp),
    ) {
        DropdownMenuItem(
            text = { Text("Open group", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = { Icon(painterResource(id = R.drawable.uh_ic_tab_groups_24), null, tint = itemColor, modifier = Modifier.size(18.dp)) },
            onClick = {
                onDismiss()
                onOpenGroup()
            },
        )
        DropdownMenuItem(
            text = { Text("Add new tab", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = { Icon(painterResource(id = R.drawable.uh_ic_plus_24), null, tint = itemColor, modifier = Modifier.size(18.dp)) },
            onClick = {
                onDismiss()
                onAddNewTabInGroup()
            },
        )
        DropdownMenuItem(
            text = { Text("Edit name & color", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = { Icon(painterResource(id = R.drawable.uh_ic_edit_24), null, tint = itemColor, modifier = Modifier.size(18.dp)) },
            onClick = {
                onDismiss()
                onEditGroup()
            },
        )
        if (!isPrivate) {
            DropdownMenuItem(
                text = { Text("Bookmark group", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                leadingIcon = { Icon(painterResource(id = R.drawable.uh_ic_bookmark_24), null, tint = itemColor, modifier = Modifier.size(18.dp)) },
                onClick = {
                    onDismiss()
                    onBookmarkGroup()
                },
            )
        }
        DropdownMenuItem(
            text = { Text("Share group", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = { Icon(painterResource(id = R.drawable.uh_ic_share_24), null, tint = itemColor, modifier = Modifier.size(18.dp)) },
            onClick = {
                onDismiss()
                onShareGroup()
            },
        )
        DropdownMenuItem(
            text = { Text("Ungroup tabs", color = itemColor, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = { Icon(painterResource(id = R.drawable.ic_arrow_out), null, tint = itemColor, modifier = Modifier.size(18.dp)) },
            onClick = {
                onDismiss()
                onUngroup()
            },
        )
        HorizontalDivider(modifier = Modifier.padding(vertical = 3.dp))
        DropdownMenuItem(
            text = {
                Text(
                    "Close group",
                    color = dangerColor,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            leadingIcon = {
                Icon(
                    painterResource(id = R.drawable.uh_ic_delete_24),
                    null,
                    tint = dangerColor,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                onDismiss()
                onCloseGroup()
            },
        )
    }
}
