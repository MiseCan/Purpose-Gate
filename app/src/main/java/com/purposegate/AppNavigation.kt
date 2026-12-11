package com.purposegate

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

internal val LocalPurposeGateViewModel = staticCompositionLocalOf<PurposeGateViewModel> {
    error("PurposeGateViewModel must be provided by PurposeGateScreen")
}

@Composable
internal fun PurposeGateScreen(
    page: Page,
    navigate: (Page) -> Unit,
    onBack: () -> Unit,
    rulePackage: String? = null,
    onEditRule: (String?) -> Unit = {},
    model: PurposeGateViewModel = viewModel(),
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            model.onResume()
        }
    }
    CompositionLocalProvider(LocalPurposeGateViewModel provides model) {
        PageHost(page, navigate, onBack, rulePackage, onEditRule)
    }
}
