package uk.usyless.usystop.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uk.usyless.usystop.service.ForceStopShortcutActivity
import uk.usyless.usystop.ui.theme.UsyStopTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            UsyStopTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                UsyStopScreen(
                    state = uiState,
                    iconLoader = viewModel.iconLoader,
                    onSearchQueryChange = viewModel::updateSearchQuery,
                    onSelectFilter = viewModel::selectFilter,
                    onToggleShowSystemApps = viewModel::toggleShowSystemApps,
                    onTogglePackage = viewModel::togglePackage,
                    onClearSelection = viewModel::clearSelection,
                    onRestoreSelection = viewModel::restoreSelection,
                    onForceStopNow = { triggerForceStopFromUi() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onResume()
    }

    private fun triggerForceStopFromUi() {
        viewModel.flushSelectionBeforeForceStop {
            val intent = Intent(this, ForceStopShortcutActivity::class.java).apply {
                action = ForceStopShortcutActivity.ACTION_FORCE_STOP
                putExtra(ForceStopShortcutActivity.EXTRA_RETURN_HOME, false)
                addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
            startActivity(intent)
        }
    }
}
