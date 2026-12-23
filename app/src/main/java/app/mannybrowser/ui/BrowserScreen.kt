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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.mannybrowser.BrowserState
import app.mannybrowser.Overlay
import app.mannybrowser.R

@Composable
fun BrowserScreen(state: BrowserState) {
    val tab = state.currentTab
    val currentAddress = tab?.url.orEmpty()
    var address by remember(tab?.id, currentAddress) { mutableStateOf(TextFieldValue(currentAddress)) }
    var addressFocused by remember { mutableStateOf(false) }
    var urlMenuOpen by remember(tab?.id, currentAddress) { mutableStateOf(false) }
    val addressFocusRequester = remember { FocusRequester() }
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var findText by remember { mutableStateOf("") }

    BackHandler {
        when {
            state.fullscreen -> state.fullscreen = false
            state.mediaSheetOpen -> state.mediaSheetOpen = false
            state.siteInfoOpen -> state.siteInfoOpen = false
            state.menuOpen -> state.menuOpen = false
            state.findBarOpen -> state.findBarOpen = false
            state.overlay == Overlay.TAB_HISTORY -> state.overlay = Overlay.TABS
            state.overlay != Overlay.NONE -> state.overlay = Overlay.NONE
            urlMenuOpen -> urlMenuOpen = false
            // Back while editing the URL cancels the edit without navigating away.
            addressFocused -> focusManager.clearFocus()
            tab?.webView?.canGoBack() == true && tab.url != null -> state.stepHistory(-1)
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
                    // The collapsed pill starts at the domain; editing and actions use the full text.
                    Box(Modifier.weight(1f)) {
                        AddressPill(
                            value = address,
                            visualTransformation = if (addressFocused) VisualTransformation.None else DomainFirstAddress,
                            onValueChange = { next ->
                                if (addressFocused && (!urlMenuOpen || next.text != address.text)) {
                                    urlMenuOpen = false
                                    address = next
                                }
                            },
                            imeAction = ImeAction.Go,
                            onSubmit = {
                                val input = address.text
                                if (input.isNotBlank()) {
                                    urlMenuOpen = false
                                    focusManager.clearFocus()
                                    state.navigate(input)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                                .focusRequester(addressFocusRequester)
                                .onFocusChanged { focus ->
                                    if (addressFocused && !focus.isFocused) {
                                        address = TextFieldValue(currentAddress)
                                        urlMenuOpen = false
                                    }
                                    addressFocused = focus.isFocused
                                }
                                .addressDoubleTap {
                                    if (address.text.isNotBlank()) {
                                        addressFocusRequester.requestFocus()
                                        keyboard?.hide()
                                        address = address.copy(selection = TextRange(0, address.text.length), composition = null)
                                        urlMenuOpen = true
                                    }
                                },
                            secure = tab?.url?.startsWith("https://"),
                            onSecureClick = { state.siteInfoOpen = true }
                        )
                        // Keep focus in the editor so it can paint the full-address highlight.
                        DropdownMenu(
                            expanded = urlMenuOpen,
                            onDismissRequest = { urlMenuOpen = false },
                            properties = PopupProperties(focusable = false)
                        ) {
                            val selectedText = address.text
                            val url = BrowserState.webAddressOrNull(selectedText)
                            DropdownMenuItem(text = { Text(stringResource(R.string.delete)) },
                                onClick = {
                                    urlMenuOpen = false
                                    address = TextFieldValue()
                                    keyboard?.show()
                                })
                            DropdownMenuItem(text = { Text(stringResource(R.string.copy_url)) },
                                onClick = {
                                    urlMenuOpen = false
                                    clipboard.setText(AnnotatedString(selectedText))
                                })
                            DropdownMenuItem(text = { Text(stringResource(R.string.open_in_new_tab)) },
                                enabled = url != null,
                                onClick = {
                                    urlMenuOpen = false
                                    focusManager.clearFocus()
                                    url?.let(state::openInNewTab)
                                })
                            DropdownMenuItem(text = { Text(stringResource(R.string.search_in_google_new_tab)) },
                                onClick = {
                                    urlMenuOpen = false
                                    focusManager.clearFocus()
                                    state.openInNewTab(BrowserState.googleSearchUrl(selectedText))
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
                    IconButton(onClick = { state.stepHistory(-1) }, enabled = tab?.webView?.canGoBack() == true) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    IconButton(onClick = { state.stepHistory(1) }, enabled = tab?.webView?.canGoForward() == true) {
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

/** Lead with the domain while unfocused without swapping out the editor's actual text. */
private val DomainFirstAddress = VisualTransformation { address ->
    val prefix = when {
        address.text.startsWith("https://") -> 8
        address.text.startsWith("http://") -> 7
        else -> 0
    }
    if (prefix == 0 || prefix == address.length) TransformedText(address, OffsetMapping.Identity)
    else TransformedText(address.subSequence(prefix, address.length), object : OffsetMapping {
        override fun originalToTransformed(offset: Int): Int = (offset - prefix).coerceAtLeast(0)
        override fun transformedToOriginal(offset: Int): Int = offset + prefix
    })
}

/** Leave a single touch to the text field. Take the second tap before word selection can. */
@Composable
private fun Modifier.addressDoubleTap(onDouble: () -> Unit): Modifier {
    val currentAction by rememberUpdatedState(onDouble)
    return pointerInput(Unit) {
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                waitForUpOrCancellation(PointerEventPass.Initial)
            } ?: return@awaitEachGesture
            val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            } ?: return@awaitEachGesture
            if (second.uptimeMillis - up.uptimeMillis < viewConfiguration.doubleTapMinTimeMillis ||
                (second.position - first.position).getDistance() > viewConfiguration.touchSlop * 2) {
                return@awaitEachGesture
            }
            second.consume()
            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == second.id } ?: break
                    if ((change.position - second.position).getDistance() > viewConfiguration.touchSlop) break
                    change.consume()
                    if (change.changedToUpIgnoreConsumed()) {
                        currentAction()
                        break
                    }
                }
            }
        }
    }
}
