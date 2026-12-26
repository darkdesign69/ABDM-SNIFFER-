package com.abdownloadmanager.android.pages.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.android.ui.SheetHeader
import com.abdownloadmanager.android.ui.SheetTitle
import com.abdownloadmanager.android.ui.SheetUI
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.ui.widget.TransparentIconActionButton
import com.abdownloadmanager.shared.util.ResponsiveDialog
import com.abdownloadmanager.shared.util.rememberResponsiveDialogState
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.resources.myStringResource

@Composable
fun SniffedList(
    visible: Boolean,
    items: List<SniffedItem>,
    onDismissRequest: () -> Unit,
    onItemClick: (SniffedItem) -> Unit,
    onDownloadAll: () -> Unit,
) {
    val responsiveState = rememberResponsiveDialogState(visible)
    LaunchedEffect(visible) {
        if (visible) responsiveState.show() else responsiveState.hide()
    }
    ResponsiveDialog(state = responsiveState, onDismiss = onDismissRequest) {
        SheetUI(
            header = {
                SheetHeader(
                    headerTitle = {
                        SheetTitle("Detected files (${items.size})")
                    },
                    headerActions = {
                        TransparentIconActionButton(MyIcons.download, "Download all".asStringSource()) {
                            onDownloadAll()
                        }
                        TransparentIconActionButton(MyIcons.close, Res.string.close.asStringSource()) {
                            onDismissRequest()
                        }
                    }
                )
            }
        ) {
            if (items.isEmpty()) {
                Text(
                    "Nothing found yet. Play the video or open the download page, then check again.",
                    modifier = Modifier.padding(16.dp),
                )
            }
            LazyColumn {
                items(items) { item ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onItemClick(item) }
                            .padding(vertical = 8.dp, horizontal = 16.dp)
                    ) {
                        val name = item.url.substringBefore('?').trimEnd('/').substringAfterLast('/')
                        val details = listOfNotNull(
                            item.kind.name,
                            item.label,
                            item.size?.let { "%.1f MB".format(it / 1_048_576.0) },
                        ).joinToString(" · ")
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                        Text(details, maxLines = 1)
                        WithContentAlpha(0.5f) {
                            Text(item.url, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
