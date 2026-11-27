/*
 *  * Copyright (C) 2026 dm1sh
 *  *
 *  * This program is free software: you can redistribute it and/or modify
 *  * it under the terms of the GNU General Public License as published by
 *  * the Free Software Foundation, either version 3 of the License, or
 *  * (at your option) any later version.
 */

package dm1sh.CircleToSearch.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.unit.dp

/**
 * Long-press handling for the results WebView.
 *
 * The stock WebView menu is mostly useless here (it offers image download and clipboard
 * actions for text the user cannot select). Instead the pressed link is captured with
 * [WebView.HitTestResult] and shown in a small Compose dialog with "Copy link" and
 * "Open in browser", so a result can leave the in-app tab without losing the selection.
 */
data class WebViewLinkTarget(
    val url: String,
    val label: String?,
)

/** Returns the link under [result], if the long press landed on one. */
fun parseLinkHit(result: WebView.HitTestResult?): WebViewLinkTarget? {
    val url = result?.extra ?: return null
    val isLink = result.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
        result.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
    if (!isLink) return null
    val normalized = when {
        url.startsWith("http://") || url.startsWith("https://") -> url
        // Relative links are resolved by the caller's page, so refuse them rather than
        // guessing an origin.
        else -> return null
    }
    return WebViewLinkTarget(url = normalized, label = null)
}

/** Copies [url] and confirms it, so the user knows the tap worked. */
fun copyLink(context: Context, url: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Link", url))
    Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
}

/** Opens [url] in the user's default browser, leaving the overlay untouched. */
fun openLinkInBrowser(context: Context, url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (error: Exception) {
        android.util.Log.e("CircleToSearch", "No browser available for link", error)
        Toast.makeText(context, "No app can open this link", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Hooks a [WebView] so that a long press on a link calls [onLink].
 *
 * `setOnLongClickListener` is used rather than a custom `MotionEvent` pipeline: it fires
 * after WebView's own hit testing, so [WebView.getHitTestResult] is already populated, and
 * it does not interfere with scrolling or with the overlay's touch handling.
 */
fun WebView.enableLinkLongPress(onLink: (WebViewLinkTarget) -> Unit) {
    isLongClickable = true
    setOnLongClickListener { view ->
        val webView = view as? WebView ?: return@setOnLongClickListener false
        val target = parseLinkHit(webView.hitTestResult)
        if (target != null) {
            onLink(target)
            true
        } else {
            // Not a link: keep the default behaviour (text selection, image menu, ...).
            false
        }
    }
}

/** Bottom sheet shown after a long press on a result link. */
@OptIn(ExperimentalMaterial3Api::class)
@androidx.compose.runtime.Composable
fun WebViewLinkSheet(
    target: WebViewLinkTarget,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss) {
        androidx.compose.foundation.layout.Column(
            modifier = androidx.compose.ui.Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            androidx.compose.material3.Text(
                text = target.url,
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                maxLines = 3,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
            )
            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(12.dp))
            androidx.compose.material3.ListItem(
                headlineContent = { androidx.compose.material3.Text("Copy link") },
                leadingContent = {
                    androidx.compose.material3.Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = null,
                    )
                },
                modifier = androidx.compose.ui.Modifier.clickable {
                    copyLink(context, target.url)
                    onDismiss()
                },
                colors = androidx.compose.material3.ListItemDefaults.colors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
            )
            androidx.compose.material3.ListItem(
                headlineContent = { androidx.compose.material3.Text("Open in browser") },
                leadingContent = {
                    androidx.compose.material3.Icon(
                        Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                    )
                },
                modifier = androidx.compose.ui.Modifier.clickable {
                    openLinkInBrowser(context, target.url)
                    onDismiss()
                },
                colors = androidx.compose.material3.ListItemDefaults.colors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
            )
            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(16.dp))
        }
    }
}
