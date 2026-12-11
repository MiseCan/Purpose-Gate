package com.purposegate

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import android.content.Context
import androidx.activity.enableEdgeToEdge

/** Each full-screen child owns a window, letting Android drive its back preview. */
class PageActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.hasExtra(EXTRA_PLACE_ID)) {
            val placeId = intent.getLongExtra(EXTRA_PLACE_ID, 0L)
            val places = PurposeGateStore.activityPlaces(this)
            val place = places.firstOrNull { it.id == placeId }
            if (placeId != 0L && place == null) {
                finish()
                return
            }
            enableEdgeToEdge()
            setContent {
                PurposeGateTheme {
                    ActivityPlaceMapPage(place, places.firstOrNull()?.location, ::finish)
                }
            }
            return
        }
        val picker = AppPickerContract.request(intent)
        if (picker != null) {
            enableEdgeToEdge()
            setContent {
                PurposeGateTheme {
                    CompositionLocalProvider(LocalPurposeGateViewModel provides viewModel<PurposeGateViewModel>()) {
                        AppsPage(onBack = ::finish, picker = picker, onPickerResult = { selected ->
                            setResult(Activity.RESULT_OK, AppPickerContract.result(picker.mode, selected))
                            finish()
                        })
                    }
                }
            }
            return
        }
        val page = destination(intent)
        if (page == null) {
            finish()
            return
        }
        enableEdgeToEdge()
        setContent {
            PurposeGateTheme {
                PurposeGateScreen(
                    page = page,
                    navigate = { open(this, it) },
                    onBack = ::finish,
                    rulePackage = if (page == Page.RULE_EDITOR) intent.getStringExtra(EXTRA_PACKAGE) else null,
                    onEditRule = { open(this, Page.RULE_EDITOR, it) }
                )
            }
        }
    }

    companion object {
        private const val EXTRA_PLACE_ID = "com.purposegate.extra.PLACE_ID"

        internal fun openPlaceEditor(activity: Activity, placeId: Long) {
            activity.startActivity(
                Intent(activity, PageActivity::class.java).putExtra(EXTRA_PLACE_ID, placeId)
            )
        }

        private const val EXTRA_PAGE = "com.purposegate.extra.PAGE"
        private const val EXTRA_PACKAGE = "com.purposegate.extra.RULE_PACKAGE"

        internal fun open(activity: Activity, target: Page, rulePackage: String? = null) {
            activity.startActivity(createIntent(activity, target, rulePackage))
        }

        internal fun createIntent(activity: android.content.Context, target: Page, rulePackage: String? = null): Intent {
            require(target.parent() != null)
            return Intent(activity, PageActivity::class.java)
                .putExtra(EXTRA_PAGE, target.name)
                .putExtra(EXTRA_PACKAGE, if (target == Page.RULE_EDITOR) rulePackage else null)
        }

        internal fun destination(intent: Intent): Page? =
            Page.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_PAGE) && it.parent() != null }
    }
}

internal enum class AppPickerMode { PLATFORM_PRESETS, PLATFORM, ACCOUNT, REHEARSAL }

internal data class AppPickerRequest(
    val mode: AppPickerMode,
    val title: String,
    val selected: Set<String> = emptySet(),
    val candidates: List<String> = emptyList()
)

internal data class AppPickerResult(val mode: AppPickerMode, val packages: Set<String>)

@Composable
internal fun rememberAppPickerLauncher(onResult: (AppPickerResult) -> Unit) =
    rememberLauncherForActivityResult(AppPickerContract) { result -> result?.let(onResult) }

private object AppPickerContract : ActivityResultContract<AppPickerRequest, AppPickerResult?>() {
    private const val MODE = "com.purposegate.extra.PICKER_MODE"
    private const val TITLE = "com.purposegate.extra.PICKER_TITLE"
    private const val SELECTED = "com.purposegate.extra.PICKER_SELECTED"
    private const val CANDIDATES = "com.purposegate.extra.PICKER_CANDIDATES"

    override fun createIntent(context: Context, input: AppPickerRequest): Intent =
        Intent(context, PageActivity::class.java)
            .putExtra(MODE, input.mode.name)
            .putExtra(TITLE, input.title)
            .putStringArrayListExtra(SELECTED, ArrayList(input.selected))
            .putStringArrayListExtra(CANDIDATES, ArrayList(input.candidates))

    fun request(intent: Intent): AppPickerRequest? {
        val mode = mode(intent) ?: return null
        val title = intent.getStringExtra(TITLE) ?: return null
        return AppPickerRequest(mode, title, selected(intent), intent.getStringArrayListExtra(CANDIDATES).orEmpty())
    }

    fun result(mode: AppPickerMode, packages: Set<String>): Intent =
        Intent().putExtra(MODE, mode.name).putStringArrayListExtra(SELECTED, ArrayList(packages))

    override fun parseResult(resultCode: Int, intent: Intent?): AppPickerResult? =
        if (resultCode == Activity.RESULT_OK && intent != null) {
            mode(intent)?.let { AppPickerResult(it, selected(intent)) }
        } else null

    private fun mode(intent: Intent): AppPickerMode? =
        AppPickerMode.entries.firstOrNull { it.name == intent.getStringExtra(MODE) }

    private fun selected(intent: Intent): Set<String> = intent.getStringArrayListExtra(SELECTED).orEmpty().toSet()
}
