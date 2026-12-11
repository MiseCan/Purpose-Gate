@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.purposegate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

internal enum class DashboardSection(val label: String, val icon: Int) {
    SUMMARY("使用时间", Symbols.Insights),
    ACTIVITY("今日活动", Symbols.Schedule),
    LEDGER("收支", Symbols.ShoppingBag),
    BEDTIME("睡前月历", Symbols.Timer),
    USAGE("应用用量", Symbols.Apps)
}

@Composable
internal fun DashboardSettingsPage(onBack: () -> Unit, onOpenLayout: () -> Unit) {
    val context = LocalContext.current
    var hidden by remember(context) { mutableStateOf(PurposeGateStore.hiddenDashboardSections(context)) }
    var order by remember(context) { mutableStateOf(PurposeGateStore.dashboardOrder(context)) }
    LifecycleResumeEffect(context) {
        order = PurposeGateStore.dashboardOrder(context)
        hidden = PurposeGateStore.hiddenDashboardSections(context)
        onPauseOrDispose { }
    }
    val listState = rememberLazyListState()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    PurposeScaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { PurposeTopBar("看板设置", scroll, listState, onBack) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().consumeWindowInsets(padding),
            state = listState,
            contentPadding = floatingBarListPadding(padding, contentPadding),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
        ) {
            item(key = "dashboard_layout_entry") {
                EntryCard(Symbols.Tune, "调整布局", "长按移动卡片，拖右下角按网格调大小", onOpenLayout)
            }
            itemsIndexed(order, key = { _, section -> section.name }) { index, section ->
                SwitchRow(
                    title = section.label,
                    subtitle = null,
                    checked = section !in hidden,
                    leadingContent = { SymbolBadge(section.icon) },
                    index = index,
                    count = order.size,
                    highlightCheckedRow = false
                ) { visible ->
                    hidden = if (visible) hidden - section else hidden + section
                    PurposeGateStore.setHiddenDashboardSections(context, hidden)
                }
            }
        }
    }
}
