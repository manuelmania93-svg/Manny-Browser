package app.mannybrowser.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.zIndex
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.mannybrowser.BrowserState
import app.mannybrowser.Overlay
import app.mannybrowser.R
import app.mannybrowser.Tab
import app.mannybrowser.TabGroup
import app.mannybrowser.TabGroups

val GroupColors = listOf(
    Color(0xFF2E6BF0), Color(0xFF8E44AD), Color(0xFF16A085),
    Color(0xFFD35400), Color(0xFFC0392B), Color(0xFF2C3E50)
)

/** Non-snapshot holder for a container's viewport rect: written from layout callbacks,
 * read only from drag callbacks, so it must NOT invalidate composition. */
private class ViewportHolder { var rect: Rect? = null }

private data class ListDrag(val key: String, val grabY: Float, val title: String)
private data class ListHit(val key: String, val fraction: Float)

/** A list-local hit against the most recent layout, never a retained offscreen rect. */
private fun listHit(layout: LazyListLayoutInfo, point: Offset, exclude: String? = null): ListHit? {
    if (point.x < 0f || point.x >= layout.viewportSize.width ||
        point.y < layout.viewportStartOffset || point.y >= layout.viewportEndOffset) return null
    val row = layout.visibleItemsInfo.firstOrNull {
        it.key != exclude && it.size > 0 && point.y >= it.offset && point.y < it.offset + it.size
    } ?: return null
    return ListHit(row.key as? String ?: return null, (point.y - row.offset) / row.size)
}

/** One card in the tab overview: a single tab, an automatic same-site group, or a manual group. */
private sealed class Card(val key: String) {
    class Single(val tab: Tab) : Card("tab:${tab.id}")
    class AutoGroup(val site: String, val tabIds: List<Long>) : Card("site:$site")
    class Manual(val group: TabGroup) : Card("group:${group.id}")
}

/**
 * Long-press-then-drag that survives real fingers. The library detectDragGesturesAfterLongPress
 * cancels when the finger drifts past touch slop DURING the long-press wait (injected CI touches
 * never drift, real ones do, so the emulator test passed while the drag never started on a phone).
 * Here the wait uses a generous 48dp wobble window WITHOUT consuming events, so a normal
 * scroll starting on a card is never blocked and a steady finger still grabs the card.
 */
private suspend fun PointerInputScope.detectDragGesturesAfterLongPressHeld(
    onDragStart: (Offset) -> Unit,
    onDrag: (PointerInputChange, Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val cancelSlop = 48.dp.toPx() // forgiving: real fingers wobble while holding
    var moved = 0f
    var last = down.position
    // While waiting for the long-press timeout NOTHING is consumed: the list/grid around the
    // card must see the same moves so a scroll gesture starting on a card works immediately.
    // (The old version consumed every move in this window and intermittently swallowed
    // scrolls - the "overview freezes, can't scroll" report.) We cancel instead when the
    // finger really travels, or when another handler (the scrollable) takes the stream.
    // awaitEachGesture's block already IS an AwaitPointerEventScope (restricted): call
    // awaitPointerEvent() directly; nesting awaitPointerEventScope{} is not allowed here.
    val cancelledEarly = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull
            if (!change.pressed) return@withTimeoutOrNull
            if (change.isConsumed) return@withTimeoutOrNull // scrollable took over: stand down
            moved += (change.position - last).getDistance()
            last = change.position
            if (moved > cancelSlop) return@withTimeoutOrNull // a real scroll: stop holding, the grid takes over
        }
    }
    if (cancelledEarly != null) return@awaitEachGesture
    onDragStart(down.position)
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == down.id }
        if (change == null || !change.pressed) {
            onDragEnd()
            break
        }
        val delta = change.position - change.previousPosition
        change.consume()
        onDrag(change, delta)
    }
}

@Composable
fun TabGridScreen(state: BrowserState) {
    // Layout choice (list vs grid) persists across restarts.
    val overviewContext = androidx.compose.ui.platform.LocalContext.current
    val overviewPrefs = remember { overviewContext.getSharedPreferences("manny", android.content.Context.MODE_PRIVATE) }
    var listMode by remember { mutableStateOf(overviewPrefs.getBoolean("tab_overview_list", true)) }
    var query by remember { mutableStateOf("") }
    var selecting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateOf(setOf<Long>()) }
    var expandedKey by remember { mutableStateOf<String?>(null) }
    var headerMenu by remember { mutableStateOf(false) }
    var groupMenuFor by remember { mutableStateOf<Long?>(null) }
    var autoMenuFor by remember { mutableStateOf<String?>(null) }
    var nameDialogFor by remember { mutableStateOf<Long?>(null) }
    var colorDialogFor by remember { mutableStateOf<Long?>(null) }
    var createDialogFor by remember { mutableStateOf<List<Long>?>(null) }
    var createInitial by remember { mutableStateOf("") }
    val bounds = remember { mutableStateMapOf<String, Rect>() }
    val overviewListState = rememberLazyListState()
    val overviewGridState = rememberLazyGridState()
    val dragScrollScope = rememberCoroutineScope()
    var listDrag by remember { mutableStateOf<ListDrag?>(null) }
    var listPointer by remember { mutableStateOf(Offset.Zero) }
    val gridViewport = remember { ViewportHolder() }
    val listDragViewport = remember { ViewportHolder() }
    val listSearchViewport = remember { ViewportHolder() }
    val searchOvershootPx = with(LocalDensity.current) { 24.dp.toPx() }
    val dragEdgePx = with(LocalDensity.current) { 48.dp.toPx() }
    val haptics = LocalHapticFeedback.current
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    var dragPointer by remember { mutableStateOf(Offset.Zero) }
    val dropTarget: String? = dragKey?.let { dk -> bounds.entries.firstOrNull { it.key != dk && it.value.contains(dragPointer) }?.key }

    val searching = query.isNotBlank()
    val matches: (Tab) -> Boolean = { tab ->
        query.isBlank() || tab.title.contains(query, true) || (tab.url?.contains(query, true) == true)
    }

    // Manual groups own their tabs; the rest falls back to automatic same-site grouping.
    val cards = mutableListOf<Card>()
    if (!searching) {
        state.tabGroups.forEach { g ->
            val alive = g.tabIds.filter { id -> state.tabs.any { it.id == id } }
            if (alive.isNotEmpty()) cards += Card.Manual(g)
        }
    }
    val manualIds = state.tabGroups.flatMap { it.tabIds }.toSet()
    val loose = state.tabs.filter { it.id !in manualIds && it.id !in state.autoGroupOptOut && matches(it) }
    TabGroups.group(loose.map { TabGroups.Entry(it.id, it.url) }).forEach { g ->
        if (g.tabIds.size > 1 && g.site != null) cards += Card.AutoGroup(g.site, g.tabIds)
        else g.tabIds.forEach { id -> state.tabs.firstOrNull { it.id == id }?.let { cards += Card.Single(it) } }
    }
    state.tabs.filter { it.id !in manualIds && it.id in state.autoGroupOptOut && matches(it) }.forEach { cards += Card.Single(it) }
    if (searching) {
        cards.clear()
        state.tabGroups.filter { it.name.contains(query, true) }.forEach { cards += Card.Manual(it) }
        state.tabs.filter { matches(it) }.forEach { cards += Card.Single(it) }
    }

    fun cardTabIds(c: Card): List<Long> = when (c) {
        is Card.Single -> listOf(c.tab.id)
        is Card.AutoGroup -> c.tabIds
        is Card.Manual -> c.group.tabIds.toList()
    }
    fun dropDragged() {
        val dk = dragKey
        val target = dropTarget
        dragKey = null; dragDelta = Offset.Zero
        if (dk == null || target == null) return
        val dragged = cards.firstOrNull { it.key == dk } ?: return
        val dest = cards.firstOrNull { it.key == target } ?: return
        if (dest is Card.Manual) {
            state.addToGroup(dest.group.id, cardTabIds(dragged))
        } else {
            createDialogFor = (cardTabIds(dest) + cardTabIds(dragged)).distinct()
        }
    }

    /** List mode drop for a dragged GROUP card: manual-group edges reorder the manual
     * section, a manual middle merges into it, a tab's middle combines them, and edges or
     * auto groups move the dragged tabs as one block (v0.4.36). */
    fun dropGroupCard(dragged: Card, hit: ListHit?) {
        val ids = cardTabIds(dragged)
        val dest = hit?.key?.let { tk -> cards.firstOrNull { it.key == tk } } ?: return
        if (ids.isEmpty() || dest.key == dragged.key) return
        when (dest) {
            is Card.Manual -> {
                val frac = hit.fraction
                if (dragged is Card.Manual && dragged.group.id != dest.group.id && frac < 0.30f) {
                    state.moveGroup(dragged.group.id, dest.group.id, before = true)
                } else if (dragged is Card.Manual && dragged.group.id != dest.group.id && frac > 0.70f) {
                    state.moveGroup(dragged.group.id, dest.group.id, before = false)
                } else {
                    state.addToGroup(dest.group.id, ids)
                }
            }
            is Card.AutoGroup -> state.moveTabs(ids, dest.tabIds.first(), before = true)
            is Card.Single -> {
                val frac = hit.fraction
                if (frac < 0.30f) {
                    state.moveTabs(ids, dest.tab.id, before = true)
                } else if (frac > 0.70f) {
                    state.moveTabs(ids, dest.tab.id, before = false)
                } else {
                    val gid = state.tabGroups.firstOrNull { dest.tab.id in it.tabIds }?.id
                    if (gid != null) state.addToGroup(gid, ids)
                    else state.createGroup(
                        app.mannybrowser.adblock.AdBlocker.hostOf(dest.tab.url) ?: "Group",
                        state.tabGroups.size % GroupColors.size,
                        (listOf(dest.tab.id) + ids).distinct())
                }
            }
        }
    }

    /** List mode drop: onto a manual group adds to it; onto a tab's middle groups them;
     * onto a tab's top/bottom edge reorders; an auto group accepts reorder next to it. */
    fun dropListDragged(dk: String, hit: ListHit?) {
        val draggedCard = cards.firstOrNull { it.key == dk } ?: return
        if (draggedCard !is Card.Single) {
            dropGroupCard(draggedCard, hit)
            return
        }
        val target = hit?.key
        val dragged = draggedCard
        val draggedId = dragged.tab.id
        fun moveNear(anchorId: Long, before: Boolean) {
            if (draggedId == anchorId) return
            val anchorIdx = state.tabs.indexOfFirst { it.id == anchorId }
            val fromIdx = state.tabs.indexOfFirst { it.id == draggedId }
            if (anchorIdx < 0 || fromIdx < 0) return
            var to = if (before) anchorIdx else anchorIdx + 1
            if (fromIdx < to) to -= 1
            state.moveTab(draggedId, to)
        }
        when (val dest = target?.let { tk -> cards.firstOrNull { it.key == tk } }) {
            is Card.Manual -> state.addToGroup(dest.group.id, listOf(draggedId))
            is Card.AutoGroup -> moveNear(dest.tabIds.first(), before = true)
            is Card.Single -> {
                val frac = hit?.fraction ?: return
                if (frac < 0.30f) moveNear(dest.tab.id, before = true)
                else if (frac > 0.70f) moveNear(dest.tab.id, before = false)
                else {
                    val gid = state.tabGroups.firstOrNull { dest.tab.id in it.tabIds }?.id
                    if (gid != null) state.addToGroup(gid, listOf(draggedId))
                    else state.createGroup(
                        app.mannybrowser.adblock.AdBlocker.hostOf(dest.tab.url) ?: "Group",
                        state.tabGroups.size % GroupColors.size,
                        listOf(dest.tab.id, draggedId))
                }
            }
            null -> {}
        }
    }

    // Auto-scroll the container while a dragged card nears its top/bottom edge, so long
    // lists stay reachable during a drag. Velocity scales with how deep the finger is in the zone.
    fun autoScrollDrag(viewport: ViewportHolder, scroll: (Float) -> Unit) {
        val r = viewport.rect ?: return
        val dy = when {
            dragPointer.y > r.bottom - dragEdgePx -> ((dragPointer.y - (r.bottom - dragEdgePx)) / dragEdgePx).coerceIn(0f, 1f) * 26f
            dragPointer.y < r.top + dragEdgePx -> -(((r.top + dragEdgePx) - dragPointer.y) / dragEdgePx).coerceIn(0f, 1f) * 26f
            else -> 0f
        }
        if (dy != 0f) scroll(dy)
    }

    // pointerInput blocks outlive recompositions: they must call the newest dropDragged, not the first one they captured.
    val dropDraggedNow by androidx.compose.runtime.rememberUpdatedState<() -> Unit>({ dropDragged() })
    val dropListDraggedNow by androidx.compose.runtime.rememberUpdatedState<(String, ListHit?) -> Unit>({ key, hit -> dropListDragged(key, hit) })
    val listCardsNow by androidx.compose.runtime.rememberUpdatedState(cards)
    LaunchedEffect(listDrag?.key, dragEdgePx, searchOvershootPx) {
        if (listDrag == null) return@LaunchedEffect
        var lastFrame = 0L
        while (listDrag != null) {
            val frame = withFrameNanos { it }
            val deltaMs = if (lastFrame == 0L) 16f else ((frame - lastFrame) / 1_000_000f).coerceIn(0f, 32f)
            lastFrame = frame
            val layout = overviewListState.layoutInfo
            val pointer = listPointer
            if (pointer.x < 0f || pointer.x >= layout.viewportSize.width) continue
            val y = pointer.y
            val top = layout.viewportStartOffset.toFloat()
            val bottom = layout.viewportEndOffset.toFloat()
            // Scroll through the full pinned search field. Only the list accepts drops.
            val searchTop = listSearchViewport.rect?.top
            val listTop = listDragViewport.rect?.top
            val upperHoldLimit = if (searchTop != null && listTop != null)
                minOf(top - dragEdgePx, searchTop - listTop - searchOvershootPx) else top - dragEdgePx
            if (y < upperHoldLimit || y >= bottom + dragEdgePx) continue
            val edge = dragEdgePx.coerceAtMost((bottom - top) / 2f).coerceAtLeast(1f)
            val strength = if (y < top + edge) -((top + edge - y) / edge).coerceIn(0f, 1f)
                else if (y > bottom - edge) ((y - bottom + edge) / edge).coerceIn(0f, 1f) else 0f
            if (strength != 0f) overviewListState.scroll { scrollBy(strength * edge * deltaMs / 36f) }
        }
    }
    val expanded = cards.firstOrNull { it.key == expandedKey }
    BackHandlerCompat(enabled = expanded != null || selecting) {
        when {
            expanded != null -> expandedKey = null
            selecting -> { selecting = false; selected.value = emptySet() }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            if (expanded != null) {
                ExpandedHeader(state, expanded, onBack = { expandedKey = null })
            } else if (selecting) {
                SelectionHeader(
                    count = selected.value.size,
                    onNewGroup = { createDialogFor = selected.value.toList() },
                    onClose = {
                        selected.value.sortedDescending().forEach { id ->
                            val index = state.tabs.indexOfFirst { it.id == id }
                            if (index >= 0) state.closeTab(index)
                        }
                        selecting = false; selected.value = emptySet()
                    },
                    onCancel = { selecting = false; selected.value = emptySet() }
                )
            } else {
                OverviewHeader(
                    tabCount = state.tabs.size,
                    listMode = listMode,
                    menuOpen = headerMenu,
                    onMenu = { headerMenu = it },
                    onNewTab = { state.newTab(); state.overlay = Overlay.NONE },
                    onToggleLayout = {
                        listMode = !listMode
                        overviewPrefs.edit().putBoolean("tab_overview_list", listMode).apply()
                    },
                    onNewGroup = { selecting = true },
                    onCloseAll = { state.closeAllTabs(); state.overlay = Overlay.NONE },
                    onTabHistory = { state.showTabHistory() },
                    onSelect = { selecting = true }
                )
                SearchBar(query, Modifier.onGloballyPositioned { listSearchViewport.rect = it.boundsInRoot() }) { query = it }
            }

            val expandMembers: List<Tab>? = when (expanded) {
                is Card.Single -> listOf(expanded.tab)
                is Card.AutoGroup -> expanded.tabIds.mapNotNull { id -> state.tabs.firstOrNull { it.id == id } }
                is Card.Manual -> expanded.group.tabIds.mapNotNull { id -> state.tabs.firstOrNull { it.id == id } }
                null -> null
            }

            if (expanded != null && expandMembers != null) {
                MemberGrid(state, expandMembers, selecting, selected.value,
                    onUngroup = { id -> state.removeFromGroup(id) },
                    onSelect = { id ->
                        selected.value = selected.value.let { if (id in it) it - id else it + id }
                    },
                    onOpen = { tab ->
                        val index = state.tabs.indexOfFirst { it.id == tab.id }
                        if (index >= 0) { state.activateTab(index); state.overlay = Overlay.NONE }
                    },
                    onAddTab = (expanded as? Card.Manual)?.let { card ->
                        { state.newTabInGroup(card.group.id); state.overlay = Overlay.NONE }
                    })
            } else if (listMode && !selecting) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp).clipToBounds()
                    .onGloballyPositioned { listDragViewport.rect = it.boundsInRoot() }
                    .pointerInput(overviewListState) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val start = listHit(overviewListState.layoutInfo, down.position) ?: return@awaitEachGesture
                            val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                            val hit = listHit(overviewListState.layoutInfo, held.position) ?: return@awaitEachGesture
                            if (hit.key != start.key) return@awaitEachGesture
                            val card = listCardsNow.firstOrNull { it.key == hit.key } ?: return@awaitEachGesture
                            val row = overviewListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == hit.key }
                                ?: return@awaitEachGesture
                            held.consume()
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            listPointer = held.position
                            val dragTitle = when (card) {
                                is Card.Single -> card.tab.title.ifBlank { card.tab.url.orEmpty() }
                                is Card.AutoGroup -> card.site
                                is Card.Manual -> card.group.name
                            }
                            listDrag = ListDrag(card.key, held.position.y - row.offset, dragTitle)
                            try {
                                while (true) {
                                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                                        ?: break
                                    if (change.isConsumed) break
                                    listPointer = change.position
                                    change.consume()
                                    if (!change.pressed) {
                                        val drop = listHit(overviewListState.layoutInfo, change.position, card.key)
                                        listDrag = null
                                        dropListDraggedNow(card.key, drop)
                                        break
                                    }
                                }
                            } finally {
                                listDrag = null
                            }
                        }
                    }) {
                    val dragging = listDrag
                    val target = dragging?.let { listHit(overviewListState.layoutInfo, listPointer, it.key)?.key }
                    LazyColumn(state = overviewListState, modifier = Modifier.fillMaxSize()) {
                    items(cards, key = { it.key }, contentType = { it.javaClass }) { card ->
                      Box(
                        Modifier
                            .graphicsLayer { if (dragging?.key == card.key) alpha = 0.30f }
                            .then(if (target == card.key) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp)) else Modifier)
                      ) {
                        when (card) {
                            is Card.Single -> SingleListCard(state, card.tab,
                                onOpen = { openTab(state, card.tab) })
                            is Card.AutoGroup -> {
                                val members = card.tabIds.mapNotNull { id -> state.tabs.firstOrNull { it.id == id } }
                                GroupListCard(
                                    members = members,
                                    color = GroupColors[kotlin.math.abs(card.site.hashCode()) % GroupColors.size],
                                    title = stringResource(R.string.tab_count, card.tabIds.size),
                                    site = card.site,
                                    count = null,
                                    updatedAt = members.maxOfOrNull { it.updatedAt } ?: 0L,
                                    menuOpen = autoMenuFor == card.key,
                                    onMenu = { open -> autoMenuFor = if (open) card.key else null },
                                    onOpen = { expandedKey = card.key },
                                    onTitleClick = { createInitial = card.site; createDialogFor = card.tabIds }
                                ) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.rename_group)) },
                                        onClick = { autoMenuFor = null; createInitial = card.site; createDialogFor = card.tabIds })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.new_tab_group)) },
                                        onClick = { autoMenuFor = null; createInitial = ""; createDialogFor = card.tabIds })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.close_group)) },
                                        onClick = {
                                            autoMenuFor = null
                                            card.tabIds.sortedDescending().forEach { id ->
                                                val index = state.tabs.indexOfFirst { it.id == id }
                                                if (index >= 0) state.closeTab(index)
                                            }
                                        })
                                }
                            }
                            is Card.Manual -> {
                                val members = card.group.tabIds.mapNotNull { id -> state.tabs.firstOrNull { it.id == id } }
                                GroupListCard(
                                    members = members,
                                    color = GroupColors[card.group.colorIndex % GroupColors.size],
                                    title = card.group.name,
                                    site = null,
                                    count = members.size,
                                    updatedAt = maxOf(card.group.updatedAt, members.maxOfOrNull { it.updatedAt } ?: 0L),
                                    menuOpen = groupMenuFor == card.group.id,
                                    onMenu = { open -> groupMenuFor = if (open) card.group.id else null },
                                    onOpen = { expandedKey = card.key },
                                    onTitleClick = { nameDialogFor = card.group.id },
                                    onAddTab = { state.newTabInGroup(card.group.id); state.overlay = Overlay.NONE }
                                ) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.new_tab_in_group)) },
                                        onClick = { groupMenuFor = null; state.newTabInGroup(card.group.id); state.overlay = Overlay.NONE })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.select_tabs)) },
                                        onClick = { groupMenuFor = null; selecting = true })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.edit_group_name)) },
                                        onClick = { groupMenuFor = null; nameDialogFor = card.group.id })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.edit_group_color)) },
                                        onClick = { groupMenuFor = null; colorDialogFor = card.group.id })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.close_group)) },
                                        onClick = { groupMenuFor = null; state.closeGroup(card.group.id) })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.delete_group)) },
                                        onClick = { groupMenuFor = null; state.deleteGroup(card.group.id) })
                                }
                            }
                        }
                      }
                    }
                }
                    if (dragging != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().offset { IntOffset(0, (listPointer.y - dragging.grabY).coerceAtLeast(0f).toInt()) }
                                .clearAndSetSemantics { }.zIndex(1f),
                            shape = RoundedCornerShape(16.dp), tonalElevation = 6.dp, shadowElevation = 6.dp
                        ) {
                            Text(dragging.title, Modifier.padding(20.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    state = overviewGridState,
                    modifier = Modifier.weight(1f).padding(12.dp)
                        .onGloballyPositioned { gridViewport.rect = it.boundsInRoot() },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(cards, key = { it.key }, contentType = { it.javaClass }) { card ->
                      val isDragged = dragKey == card.key
                      val isTarget = dropTarget == card.key
                      Box(
                        Modifier
                            .zIndex(if (isDragged) 1f else 0f)
                            .onGloballyPositioned { bounds[card.key] = it.boundsInRoot() }
                            .graphicsLayer {
                                if (isDragged) { translationX = dragDelta.x; translationY = dragDelta.y; scaleX = 0.92f; scaleY = 0.92f; alpha = 0.9f }
                            }
                            .then(if (isTarget) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)) else Modifier)
                            .then(if (!selecting && card !is Card.Manual) Modifier.pointerInput(card.key) {
                                detectDragGesturesAfterLongPressHeld(
                                    onDragStart = { off ->
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        dragKey = card.key; dragDelta = Offset.Zero
                                        dragPointer = (bounds[card.key]?.topLeft ?: Offset.Zero) + off
                                    },
                                    onDrag = { change, delta ->
                                        change.consume()
                                        dragDelta += delta; dragPointer += delta
                                        autoScrollDrag(gridViewport) { dy -> dragScrollScope.launch { overviewGridState.scroll { scrollBy(dy) } } }
                                    },
                                    onDragEnd = { dropDraggedNow() },
                                    onDragCancel = { dragKey = null; dragDelta = Offset.Zero }
                                )
                            } else Modifier)
                      ) {
                        when (card) {
                            is Card.Single -> TabCard(state, card.tab, selecting,
                                checked = card.tab.id in selected.value,
                                onToggleSelect = {
                                    selected.value = selected.value.let {
                                        if (card.tab.id in it) it - card.tab.id else it + card.tab.id
                                    }
                                },
                                onOpen = { openTab(state, card.tab) })
                            is Card.AutoGroup -> AutoGroupCard(state, card, selecting,
                                checked = card.tabIds.all { it in selected.value },
                                onToggleSelect = {
                                    selected.value = if (card.tabIds.all { it in selected.value })
                                        selected.value - card.tabIds.toSet()
                                    else selected.value + card.tabIds.toSet()
                                },
                                onOpen = { expandedKey = card.key },
                                onRename = { createInitial = card.site; createDialogFor = card.tabIds })
                            is Card.Manual -> ManualGroupCard(state, card, selecting,
                                checked = card.group.tabIds.all { it in selected.value },
                                menuOpen = groupMenuFor == card.group.id,
                                onMenu = { open -> groupMenuFor = if (open) card.group.id else null },
                                onToggleSelect = {
                                    val ids = card.group.tabIds.toSet()
                                    selected.value = if (ids.all { it in selected.value })
                                        selected.value - ids else selected.value + ids
                                },
                                onEditName = { nameDialogFor = card.group.id },
                                onEditColor = { colorDialogFor = card.group.id },
                                onCloseGroup = { state.closeGroup(card.group.id) },
                                onDeleteGroup = { state.deleteGroup(card.group.id) },
                                onSelectTabs = { selecting = true },
                                onNewTabInGroup = { state.newTabInGroup(card.group.id); state.overlay = Overlay.NONE },
                                onOpen = { expandedKey = card.key })
                        }
                      }
                    }
                }
            }
        }
    }

    nameDialogFor?.let { groupId ->
        val group = state.tabGroups.firstOrNull { it.id == groupId }
        if (group != null) GroupNameDialog(group.name, onDismiss = { nameDialogFor = null },
            onSave = { state.renameGroup(groupId, it); nameDialogFor = null })
        else nameDialogFor = null
    }
    colorDialogFor?.let { groupId ->
        val group = state.tabGroups.firstOrNull { it.id == groupId }
        if (group != null) GroupColorDialog(group.colorIndex, onDismiss = { colorDialogFor = null },
            onPick = { state.recolorGroup(groupId, it); colorDialogFor = null })
        else colorDialogFor = null
    }
    createDialogFor?.let { members ->
        GroupNameDialog(createInitial, onDismiss = { createDialogFor = null; createInitial = "" },
            onSave = { name ->
                state.createGroup(name, members.size % GroupColors.size, members)
                createInitial = ""
                createDialogFor = null; selecting = false; selected.value = emptySet()
            })
    }
}

@Composable
private fun BackHandlerCompat(enabled: Boolean, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(enabled = enabled, onBack = onBack)
}

private fun openTab(state: BrowserState, tab: Tab) {
    val index = state.tabs.indexOfFirst { it.id == tab.id }
    if (index >= 0) { state.activateTab(index); state.overlay = Overlay.NONE }
}

@Composable
private fun OverviewHeader(
    tabCount: Int, listMode: Boolean, menuOpen: Boolean,
    onMenu: (Boolean) -> Unit, onNewTab: () -> Unit, onToggleLayout: () -> Unit,
    onNewGroup: () -> Unit, onCloseAll: () -> Unit, onTabHistory: () -> Unit, onSelect: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.size(56.dp).clickable(onClick = onNewTab)
                .semantics { contentDescription = "new_tab_tile" }
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.new_tab),
                    tint = MaterialTheme.colorScheme.primary)
            }
        }
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.padding(start = 12.dp)
        ) {
            Text("$tabCount", Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.titleMedium)
        }
        Box(Modifier.weight(1f))
        IconButton(onClick = onToggleLayout) {
            Icon(
                if (listMode) Icons.Filled.GridView else Icons.AutoMirrored.Filled.ViewList,
                contentDescription = stringResource(R.string.toggle_layout)
            )
        }
        Box {
            IconButton(onClick = { onMenu(true) }) {
                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.tab_options))
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenu(false) }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.new_tab)) },
                    onClick = { onMenu(false); onNewTab() })
                DropdownMenuItem(text = { Text(stringResource(R.string.new_tab_group)) },
                    onClick = { onMenu(false); onNewGroup() })
                DropdownMenuItem(text = { Text(stringResource(R.string.close_all)) },
                    onClick = { onMenu(false); onCloseAll() })
                DropdownMenuItem(text = { Text(stringResource(R.string.tab_history)) },
                    onClick = { onMenu(false); onTabHistory() })
                DropdownMenuItem(text = { Text(stringResource(R.string.select_tabs)) },
                    onClick = { onMenu(false); onSelect() })
            }
        }
    }
}

@Composable
private fun SearchBar(query: String, modifier: Modifier = Modifier, onQuery: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp),
        placeholder = { Text(stringResource(R.string.search_tabs)) },
        singleLine = true,
        shape = RoundedCornerShape(26.dp)
    )
}

@Composable
private fun SelectionHeader(count: Int, onNewGroup: () -> Unit, onClose: () -> Unit, onCancel: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        Text(stringResource(R.string.tabs_selected, count), Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = onNewGroup, enabled = count > 0) {
            Text(stringResource(R.string.new_group_action, count))
        }
        TextButton(onClick = onClose, enabled = count > 0) {
            Text(stringResource(R.string.close_selected, count))
        }
    }
}

@Composable
private fun ExpandedHeader(state: BrowserState, card: Card, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.all_tabs)) }
        val label = when (card) {
            is Card.Single -> card.tab.title.ifBlank { card.tab.url.orEmpty() }
            is Card.AutoGroup -> card.site
            is Card.Manual -> card.group.name
        }
        val count = when (card) {
            is Card.Single -> 1
            is Card.AutoGroup -> card.tabIds.size
            is Card.Manual -> card.group.tabIds.size
        }
        Text(label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(stringResource(R.string.tab_count, count))
    }
}

@Composable
private fun MemberGrid(
    state: BrowserState, members: List<Tab>, selecting: Boolean, selected: Set<Long>,
    onUngroup: (Long) -> Unit, onSelect: (Long) -> Unit, onOpen: (Tab) -> Unit,
    onAddTab: (() -> Unit)? = null
) {
    val bounds = remember { mutableStateMapOf<Long, Rect>() }
    var dragId by remember { mutableStateOf<Long?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    var dragPointer by remember { mutableStateOf(Offset.Zero) }
    var stripBounds by remember { mutableStateOf<Rect?>(null) }
    val overStrip = dragId != null && stripBounds?.contains(dragPointer) == true
    val memberGridState = rememberLazyGridState()
    val dragScrollScope = rememberCoroutineScope()
    val viewport = remember { ViewportHolder() }
    val dragEdgePx = with(LocalDensity.current) { 48.dp.toPx() }
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = memberGridState,
            modifier = Modifier.fillMaxSize().padding(12.dp)
                .onGloballyPositioned { viewport.rect = it.boundsInRoot() },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(members, key = { it.id }) { tab ->
                val isDragged = dragId == tab.id
                Box(
                    Modifier
                        .zIndex(if (isDragged) 1f else 0f)
                        .onGloballyPositioned { bounds[tab.id] = it.boundsInRoot() }
                        .graphicsLayer {
                            if (isDragged) { translationX = dragDelta.x; translationY = dragDelta.y; scaleX = 0.92f; scaleY = 0.92f; alpha = 0.9f }
                        }
                        .then(if (!selecting) Modifier.pointerInput(tab.id) {
                            detectDragGesturesAfterLongPressHeld(
                                onDragStart = { off ->
                                    dragId = tab.id; dragDelta = Offset.Zero
                                    dragPointer = (bounds[tab.id]?.topLeft ?: Offset.Zero) + off
                                },
                                onDrag = { change, delta ->
                                    change.consume()
                                    dragDelta += delta; dragPointer += delta
                                    viewport.rect?.let { r ->
                                        val dy = when {
                                            dragPointer.y > r.bottom - dragEdgePx -> ((dragPointer.y - (r.bottom - dragEdgePx)) / dragEdgePx).coerceIn(0f, 1f) * 26f
                                            dragPointer.y < r.top + dragEdgePx -> -(((r.top + dragEdgePx) - dragPointer.y) / dragEdgePx).coerceIn(0f, 1f) * 26f
                                            else -> 0f
                                        }
                                        if (dy != 0f) dragScrollScope.launch { memberGridState.scroll { scrollBy(dy) } }
                                    }
                                },
                                onDragEnd = {
                                    val id = dragId
                                    val drop = stripBounds?.contains(dragPointer) == true
                                    dragId = null; dragDelta = Offset.Zero
                                    if (id != null && drop) onUngroup(id)
                                },
                                onDragCancel = { dragId = null; dragDelta = Offset.Zero }
                            )
                        } else Modifier)
                ) {
                    TabCard(state, tab, selecting, checked = tab.id in selected,
                        onToggleSelect = { onSelect(tab.id) }, onOpen = { onOpen(tab) },
                        onRemove = { onUngroup(tab.id) })
                }
            }
            if (onAddTab != null && !selecting) {
                item(key = "add-tab-in-group") {
                    Column(
                        Modifier.clip(RoundedCornerShape(12.dp))
                            .border(2.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                            .clickable(onClick = onAddTab)
                            .padding(vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.new_tab_in_group),
                            modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.new_tab_in_group),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        if (dragId != null) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp).height(72.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (overStrip) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer)
                    .onGloballyPositioned { stripBounds = it.boundsInRoot() }
                    .semantics { contentDescription = "Remove from group drop zone" },
                contentAlignment = Alignment.Center
            ) {
                Text(stringResource(R.string.drop_to_ungroup),
                    color = if (overStrip) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
private fun SelectBadge(checked: Boolean, label: String) {
    Icon(
        Icons.Filled.CheckCircle,
        contentDescription = stringResource(R.string.select_tab, label),
        tint = if (checked) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
        modifier = Modifier.size(26.dp)
    )
}

@Composable
private fun TabCard(
    state: BrowserState, tab: Tab, selecting: Boolean, checked: Boolean,
    onToggleSelect: () -> Unit, onOpen: () -> Unit, onRemove: (() -> Unit)? = null
) {
    val label = tab.title.ifBlank { tab.url ?: stringResource(R.string.new_tab) }
    val active = state.currentTab?.id == tab.id
    Column(
        Modifier.clip(RoundedCornerShape(12.dp))
            .background(if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .clickable(onClick = if (selecting) onToggleSelect else onOpen)
    ) {
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tab.favicon?.let { icon ->
                Image(icon.asImageBitmap(), contentDescription = null, modifier = Modifier.size(22.dp))
            } ?: Text(label.take(1).uppercase(), Modifier.size(22.dp), color = MaterialTheme.colorScheme.primary)
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (selecting) {
                SelectBadge(checked, label)
            } else {
                if (onRemove != null) {
                    Text(stringResource(R.string.ungroup_tab), Modifier.clickable(onClick = onRemove).padding(horizontal = 6.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = {
                    val index = state.tabs.indexOfFirst { it.id == tab.id }
                    if (index >= 0) state.closeTab(index)
                }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.close_tab),
                        modifier = Modifier.size(20.dp))
                }
            }
        }
        PreviewBox(tab, 240.dp)
    }
}

@Composable
private fun PreviewBox(tab: Tab, height: androidx.compose.ui.unit.Dp) {
    Box(Modifier.fillMaxWidth().height(height).background(MaterialTheme.colorScheme.surface)) {
        tab.preview?.let { bitmap ->
            Image(bitmap.asImageBitmap(), contentDescription = "Page preview",
                contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize())
        } ?: if (tab.url == null) {
            Text(stringResource(R.string.new_tab),
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.Center))
        } else {
            // No snapshot (tab never foregrounded since restore/open): show a static card
            // instead of a perpetual "loading" label - nothing is loading in this view.
            val label = tab.title.ifBlank { app.mannybrowser.adblock.AdBlocker.hostOf(tab.url) ?: tab.url!! }
            Column(Modifier.align(Alignment.Center).padding(horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                tab.favicon?.let { icon ->
                    Image(icon.asImageBitmap(), contentDescription = null, modifier = Modifier.size(28.dp))
                } ?: Text(label.take(1).uppercase(), color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleLarge)
                Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun AutoGroupCard(
    state: BrowserState, card: Card.AutoGroup, selecting: Boolean, checked: Boolean,
    onToggleSelect: () -> Unit, onOpen: () -> Unit, onRename: () -> Unit = {}
) {
    val tab = card.tabIds.mapNotNull { id -> state.tabs.firstOrNull { it.id == id } }.firstOrNull()
    Column(
        Modifier.clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = if (selecting) onToggleSelect else onOpen)
    ) {
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tab?.favicon?.let { icon ->
                Image(icon.asImageBitmap(), contentDescription = null, modifier = Modifier.size(22.dp))
            } ?: Text(card.site.take(1).uppercase(), Modifier.size(22.dp), color = MaterialTheme.colorScheme.primary)
            Text(card.site, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (selecting) {
                SelectBadge(checked, card.site)
            } else {
                Text(stringResource(R.string.tab_count, card.tabIds.size),
                    Modifier.tapNoTarget(onRename).padding(horizontal = 8.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.labelMedium)
            }
        }
        Box(Modifier.fillMaxWidth().height(240.dp).background(MaterialTheme.colorScheme.surface)) {
            tab?.preview?.let { bitmap ->
                Image(bitmap.asImageBitmap(), contentDescription = "Page preview",
                    contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize())
            }
            Text(stringResource(R.string.open_tab_group),
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
                style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun ManualGroupCard(
    state: BrowserState, card: Card.Manual, selecting: Boolean, checked: Boolean,
    menuOpen: Boolean, onMenu: (Boolean) -> Unit, onToggleSelect: () -> Unit,
    onEditName: () -> Unit, onEditColor: () -> Unit, onCloseGroup: () -> Unit,
    onDeleteGroup: () -> Unit, onSelectTabs: () -> Unit, onNewTabInGroup: () -> Unit, onOpen: () -> Unit
) {
    val group = card.group
    val color = GroupColors[group.colorIndex % GroupColors.size]
    val members = group.tabIds.mapNotNull { id -> state.tabs.firstOrNull { it.id == id } }
    Column(
        Modifier.clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = 0.25f))
            .border(2.dp, color, RoundedCornerShape(12.dp))
            .clickable(onClick = if (selecting) onToggleSelect else onOpen)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(16.dp).clip(CircleShape).background(color))
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(group.name, Modifier.then(if (selecting) Modifier else Modifier.tapNoTarget(onEditName)), style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.tab_count, members.size),
                    style = MaterialTheme.typography.labelSmall)
            }
            if (selecting) {
                SelectBadge(checked, group.name)
            } else {
                IconButton(onClick = onNewTabInGroup, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.new_tab_in_group),
                        modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Box {
                    IconButton(onClick = { onMenu(true) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.group_options),
                            modifier = Modifier.size(20.dp))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenu(false) }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.new_tab_in_group)) },
                            onClick = { onMenu(false); onNewTabInGroup() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.select_tabs)) },
                            onClick = { onMenu(false); onSelectTabs() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.edit_group_name)) },
                            onClick = { onMenu(false); onEditName() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.edit_group_color)) },
                            onClick = { onMenu(false); onEditColor() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.close_group)) },
                            onClick = { onMenu(false); onCloseGroup() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.delete_group)) },
                            onClick = { onMenu(false); onDeleteGroup() })
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            members.take(2).forEach { tab -> MiniPreview(tab, Modifier.weight(1f)) }
            if (members.size < 2) Box(Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            members.drop(2).take(2).forEach { tab -> MiniPreview(tab, Modifier.weight(1f)) }
            if (members.size < 4) Box(Modifier.weight(1f))
        }
    }
}

@Composable
private fun MiniPreview(tab: Tab, modifier: Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(8.dp))
            .height(104.dp)
            .background(MaterialTheme.colorScheme.surface)
    ) {
        tab.preview?.let { bitmap ->
            Image(bitmap.asImageBitmap(), contentDescription = "Page preview",
                contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize())
        } ?: tab.favicon?.let { icon ->
            Image(icon.asImageBitmap(), contentDescription = null,
                modifier = Modifier.size(28.dp).align(Alignment.Center))
        } ?: Text(tab.title.ifBlank { tab.url.orEmpty() }.take(1).uppercase(),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.align(Alignment.Center))
    }
}

@Composable
private fun updatedLabel(ts: Long): String {
    if (ts <= 0L) return stringResource(R.string.updated_just_now)
    val mins = (System.currentTimeMillis() - ts) / 60000
    return when {
        mins < 1 -> stringResource(R.string.updated_just_now)
        mins < 60 -> stringResource(R.string.updated_minutes_ago, mins)
        mins < 60 * 24 -> stringResource(R.string.updated_hours_ago, mins / 60)
        else -> stringResource(R.string.updated_days_ago, mins / (60 * 24))
    }
}

@Composable
private fun MosaicCell(tab: Tab?, modifier: Modifier) {
    Box(
        modifier.fillMaxSize().clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.Center
    ) {
        val icon = tab?.favicon
        if (icon != null) {
            Image(icon.asImageBitmap(), contentDescription = null,
                contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(2.dp))
        } else if (tab != null) {
            Text(tab.title.ifBlank { tab.url.orEmpty() }.ifBlank { "?" }.take(1).uppercase(),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Rounded 2x2 favicon mosaic: up to 3 favicons plus a "+N" overflow tile, like Chrome's tab collections. */
@Composable
private fun GroupMosaic(members: List<Tab>) {
    Box(
        Modifier.size(64.dp).clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant).padding(6.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                MosaicCell(members.getOrNull(0), Modifier.weight(1f))
                MosaicCell(members.getOrNull(1), Modifier.weight(1f))
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                MosaicCell(members.getOrNull(2), Modifier.weight(1f))
                if (members.size > 3) {
                    Box(
                        Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surface),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("+${members.size - 3}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    MosaicCell(members.getOrNull(3), Modifier.weight(1f))
                }
            }
        }
    }
}

/** One group card in the collection list: mosaic, colored dot, title, updated line, overflow menu. */
@Composable
private fun GroupListCard(
    members: List<Tab>, color: Color, title: String, site: String?, count: Int?, updatedAt: Long,
    menuOpen: Boolean, onMenu: (Boolean) -> Unit, onOpen: () -> Unit,
    onTitleClick: (() -> Unit)? = null,
    onAddTab: (() -> Unit)? = null,
    menuItems: @Composable ColumnScope.() -> Unit
) {
    Surface(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GroupMosaic(members)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                    Text(title,
                        Modifier.padding(start = 8.dp).then(if (onTitleClick != null) Modifier.tapNoTarget(onTitleClick) else Modifier),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(Modifier.padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (count != null) {
                        Text(stringResource(R.string.tab_count, count),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("  ·  ", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (site != null) {
                        // Keep the host as its own exact text node: the smoke test locates the card by it.
                        Text(site, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("  ·  ", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(updatedLabel(updatedAt), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            if (onAddTab != null) {
                IconButton(onClick = onAddTab, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.new_tab_in_group),
                        modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
            Box {
                IconButton(onClick = { onMenu(true) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.group_options),
                        modifier = Modifier.size(20.dp))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenu(false) }) {
                    menuItems()
                }
            }
        }
    }
}

/** One loose tab in the collection list: favicon, title, URL, close. */
@Composable
private fun SingleListCard(state: BrowserState, tab: Tab, onOpen: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                tab.favicon?.let { Image(it.asImageBitmap(), null, Modifier.size(24.dp)) }
                    ?: Text(tab.title.ifBlank { tab.url.orEmpty() }.ifBlank { "?" }.take(1).uppercase(),
                        color = MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(tab.title.ifBlank { stringResource(R.string.new_tab) },
                    style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                tab.url?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = {
                val index = state.tabs.indexOfFirst { it.id == tab.id }
                if (index >= 0) state.closeTab(index)
            }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.close_tab),
                    modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun GroupNameDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_group_name)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text(stringResource(R.string.group_name_hint)) },
                singleLine = true
            )
        },
        confirmButton = { TextButton(onClick = { onSave(name) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun GroupColorDialog(current: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_group_color)) },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GroupColors.forEachIndexed { index, color ->
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(color)
                            .border(
                                width = if (index == current) 3.dp else 0.dp,
                                color = Color.White,
                                shape = CircleShape
                            )
                            .clickable { onPick(index) }
                            .semantics { contentDescription = "color_$index" }
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}


/**
 * Tap handler for a title that must not grow its touch/accessibility bounds (Modifier.clickable
 * enlarges them to 48 dp and would swallow taps meant for the line under the title).
 */
private fun Modifier.tapNoTarget(onTap: () -> Unit): Modifier =
    this.pointerInput(Unit) {
        // Compose widens pointer hit areas to 48 dp; only act (and consume) for touches inside the real bounds
        // so taps meant for the line under the title still reach the card.
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            val inside = down.position.x >= 0f && down.position.y >= 0f &&
                down.position.x <= size.width && down.position.y <= size.height
            if (inside) {
                val up = waitForUpOrCancellation()
                if (up != null) { up.consume(); onTap() }
            }
        }
    }
