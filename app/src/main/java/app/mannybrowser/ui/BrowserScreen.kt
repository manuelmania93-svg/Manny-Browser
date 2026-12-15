package app.mannybrowser.ui

import android.view.ViewGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.mannybrowser.BrowserState
import app.mannybrowser.Overlay
import app.mannybrowser.R

@Composable
fun BrowserScreen(state: BrowserState) {
    var urlText by remember(state.currentTab?.id, state.currentTab?.url) { mutableStateOf(state.currentTab?.url.orEmpty()) }
    var addressFocused by remember { mutableStateOf(false) }
    var urlMenuOpen by remember { mutableStateOf(false) }
    val addressFocusRequester = remember { FocusRequester() }
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    var findText by remember { mutableStateOf("") }
    val tab = state.currentTab

    BackHandler {
        when {
            state.fullscreen -> state.fullscreen = false
            state.mediaSheetOpen -> state.mediaSheetOpen = false
            state.siteInfoOpen -> state.siteInfoOpen = false
            state.menuOpen -> state.menuOpen = false
            state.findBarOpen -> state.findBarOpen = false
            state.overlay == Overlay.TAB_HISTORY -> state.overlay = Overlay.TABS
            state.overlay != Overlay.NONE -> state.overlay = Overlay.NONE
            // Back while editing the URL cancels the edit (Chrome-style) instead of
            // navigating the page away - Delete in the double-tap menu focuses the field.
            addressFocused -> focusManager.clearFocus()
            tab?.webView?.canGoBack() == true && tab.url != null -> tab.webView.goBack()
            tab?.url != null -> state.goHome()
            state.tabs.size > 1 -> state.closeTab(state.currentTabIndex)
        }
    }

    // Leaving the tab overview (any path: open tab, new tab, Back) resumes the WebViews
    // showTabs() paused. onResume on an unpaused WebView is a no-op.
    LaunchedEffect(state.overlay) {
        if (state.overlay != Overlay.TABS && state.overlay != Overlay.TAB_HISTORY) {
            state.tabs.forEach { it.webView.onResume() }
            state.tabs.firstOrNull()?.webView?.resumeTimers() // global effect, any instance issues it
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (!state.fullscreen) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { state.goHome() }) {
                        Icon(Icons.Filled.Home, contentDescription = "Home")
                    }
                    // Unfocused the pill shows the address without the scheme, so it always leads
                    // with the domain (a squeezed full URL used to render as just "ht"). On focus
                    // the field swaps to the full URL for editing, Chrome-style. Double-tap opens
                    // a small menu: Copy URL / Delete (clears the field) / Search in Google.
                    Box(Modifier.weight(1f)) {
                        AddressPill(
                            value = if (addressFocused) urlText else tab?.url?.let { shortUrl(it) } ?: urlText,
                            onValueChange = { urlText = it },
                            imeAction = ImeAction.Go,
                            onSubmit = { if (urlText.isNotBlank()) state.navigate(urlText) },
                            modifier = Modifier.fillMaxWidth()
                                .focusRequester(addressFocusRequester)
                                .onFocusChanged { f ->
                                    if (f.isFocused && !addressFocused && urlText.isNotBlank()) urlText = state.currentTab?.url.orEmpty()
                                    addressFocused = f.isFocused
                                }
                                .doubleTapOpens { urlMenuOpen = true },
                            secure = tab?.url?.startsWith("https://"),
                            onSecureClick = { state.siteInfoOpen = true }
                        )
                        DropdownMenu(expanded = urlMenuOpen, onDismissRequest = { urlMenuOpen = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.copy_url)) },
                                onClick = {
                                    urlMenuOpen = false
                                    state.currentTab?.url?.let { clipboard.setText(androidx.compose.ui.text.AnnotatedString(it)) }
                                })
                            DropdownMenuItem(text = { Text(stringResource(R.string.delete)) },
                                onClick = {
                                    urlMenuOpen = false
                                    urlText = ""
                                    addressFocusRequester.requestFocus()
                                })
                            DropdownMenuItem(text = { Text(stringResource(R.string.search_in_google)) },
                                onClick = {
                                    urlMenuOpen = false
                                    val q = urlText.ifBlank { state.currentTab?.url.orEmpty() }
                                    if (q.isNotBlank()) state.navigate("https://www.google.com/search?q=" + android.net.Uri.encode(q))
                                })
                        }
                    }
                    if (tab != null && tab.foundMedia.isNotEmpty()) {
                        IconButton(
                            onClick = { state.mediaSheetOpen = true },
                            modifier = Modifier.semantics { contentDescription = "Download media" }
                        ) {
                            androidx.compose.material3.BadgedBox(badge = {
                                androidx.compose.material3.Badge { Text("${tab.foundMedia.size}") }
                            }) {
                                Icon(Icons.Filled.Download, contentDescription = null)
                            }
                        }
                    }
                    IconButton(onClick = { state.showTabs() }, modifier = Modifier.semantics { contentDescription = "Tabs" }) {
                        Box(
                            // Grows with the digit count: real counts up to 9999+ stay readable.
                            Modifier.height(26.dp).widthIn(min = 26.dp).border(
                                2.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(7.dp)
                            ).padding(horizontal = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            // Capped at 999 by user request; the box still grows with the digits.
                            Text(if (state.tabs.size > 999) "999+" else "${state.tabs.size}",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1, softWrap = false)
                        }
                    }
                    IconButton(onClick = { state.overlay = Overlay.NONE; state.menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Menu")
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (tab == null || tab.url == null) {
                    StartPage(state)
                } else {
                    androidx.compose.runtime.key(tab.id) {
                        AndroidView(
                            factory = { ctx ->
                                val wv = tab.webView
                                (wv.parent as? ViewGroup)?.removeView(wv)
                                // Pull-to-refresh: swipe down at scroll top reloads the page.
                                // SwipeRefreshLayout only triggers when the WebView cannot
                                // scroll up further, so normal page scrolling is untouched.
                                androidx.swiperefreshlayout.widget.SwipeRefreshLayout(ctx).apply {
                                    addView(wv, ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    ))
                                    setOnRefreshListener {
                                        tab.refreshDoneListener = { isRefreshing = false }
                                        wv.reload()
                                        // Failsafe so a failed load never leaves the spinner stuck.
                                        postDelayed({ isRefreshing = false }, 12000)
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            if (state.findBarOpen) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextField(
                        value = findText,
                        onValueChange = {
                            findText = it
                            tab?.webView?.findAllAsync(it)
                        },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text(stringResource(R.string.find_in_page)) },
                        singleLine = true
                    )
                    IconButton(onClick = { tab?.webView?.findNext(false) }) {
                        Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null)
                    }
                    IconButton(onClick = { tab?.webView?.findNext(true) }) {
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null)
                    }
                    IconButton(onClick = {
                        state.findBarOpen = false
                        tab?.webView?.clearMatches()
                    }) {
                        Icon(Icons.Filled.Close, contentDescription = null)
                    }
                }
            }

            if (!state.fullscreen) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { tab?.webView?.goBack() }, enabled = tab?.webView?.canGoBack() == true) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    IconButton(onClick = { tab?.webView?.goForward() }, enabled = tab?.webView?.canGoForward() == true) {
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Forward")
                    }
                    IconButton(onClick = { state.goHome() }) {
                        Icon(Icons.Filled.Home, contentDescription = "Home")
                    }
                    IconButton(onClick = { state.overlay = Overlay.BOOKMARKS }) {
                        Icon(Icons.Filled.Star, contentDescription = stringResource(R.string.bookmarks))
                    }
                    Box(Modifier.weight(1f)) {}
                }
            }
        }

        when (state.overlay) {
            Overlay.TABS -> TabGridScreen(state)
            Overlay.TAB_HISTORY -> TabHistoryScreen(state)
            Overlay.BOOKMARKS -> BookmarksScreen(state)
            Overlay.HISTORY -> HistoryScreen(state)
            Overlay.DOWNLOADS -> DownloadsScreen(state)
            Overlay.UPDATE -> UpdateOverlay(state)
            Overlay.SETTINGS -> SettingsScreen(state)
            Overlay.ADDRESS -> AddressView(state)
            Overlay.NONE -> { }
        }

        if (state.menuOpen) MenuSheet(state)
        // Long-press on a link: offer to open it in a new tab.
        state.linkMenuUrl?.let { linkUrl ->
            AlertDialog(
                onDismissRequest = { state.linkMenuUrl = null },
                title = { Text(linkUrl, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall) },
                confirmButton = {
                    TextButton(onClick = { state.linkMenuUrl = null; state.openInNewTab(linkUrl) }) {
                        Text(stringResource(R.string.open_in_new_tab))
                    }
                }
            )
        }
        if (state.siteInfoOpen) SiteInfoSheet(state)
        if (state.mediaSheetOpen) MediaSheet(state)
        if (state.overlay == Overlay.NONE) RedirectBar(state, Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp))
        if (state.overlay == Overlay.NONE) PopupAskBar(state, Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp))
        if (state.overlay == Overlay.NONE && state.pendingPopup == null) StrictVideoAskBar(state, Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp))
    }
}
}

/** Opens [onDouble] on two quick taps without consuming the events, so the text field still works. */
/** Display form of a URL in the collapsed bar: scheme stripped so the domain leads. */
private fun shortUrl(url: String): String =
    url.removePrefix("https://").removePrefix("http://").ifBlank { url }

private fun Modifier.doubleTapOpens(onDouble: () -> Unit): Modifier = this.pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val up1 = withTimeoutOrNull(250) { waitForUpOrCancellation(PointerEventPass.Initial) }
        if (up1 != null) {
            val down2 = withTimeoutOrNull(350) { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial) }
            if (down2 != null) onDouble()
        }
    }
}
