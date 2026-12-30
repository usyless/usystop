package uk.usyless.usystop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import uk.usyless.usystop.R
import uk.usyless.usystop.system.LaunchableApp
import uk.usyless.usystop.system.SetupChecker

@Composable
fun UsyStopScreen(
    state: UsyStopUiState,
    iconLoader: AppIconLoader,
    onSearchQueryChange: (String) -> Unit,
    onSelectFilter: (AppListFilter) -> Unit,
    onToggleShowSystemApps: () -> Unit,
    onTogglePackage: (String) -> Unit,
    onClearSelection: () -> Unit,
    onRestoreSelection: (Set<String>) -> Unit,
    onForceStopNow: () -> Unit,
) {
    val context = LocalContext.current
    val layoutDirection = LocalLayoutDirection.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var showSetupGuide by rememberSaveable { mutableStateOf(false) }

    val visibleApps = remember(
        state.apps,
        state.selectedPackages,
        state.searchQuery,
        state.filter,
        state.showSystemApps,
    ) {
        state.visibleApps
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        val contentPadding = PaddingValues(
            start = innerPadding.calculateStartPadding(layoutDirection) + 20.dp,
            top = innerPadding.calculateTopPadding() + 16.dp,
            end = innerPadding.calculateEndPadding(layoutDirection) + 20.dp,
            bottom = innerPadding.calculateBottomPadding() + 16.dp,
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(innerPadding)
                .imePadding(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Header
            item(key = "header", contentType = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "UsyStop",
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = state.setupStatus.deviceSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Hero action card
            item(key = "hero", contentType = "hero") {
                HeroForceStopCard(
                    selectedCount = state.selectedCount,
                    accessibilityReady = state.setupStatus.hasAccessibility,
                    onForceStopNow = onForceStopNow,
                    onClearSelection = {
                        val previousSelection = state.selectedPackages.toSet()
                        if (previousSelection.isEmpty()) return@HeroForceStopCard
                        onClearSelection()
                        coroutineScope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            val label = if (previousSelection.size == 1) {
                                "Cleared 1 app"
                            } else {
                                "Cleared ${previousSelection.size} apps"
                            }
                            val result = snackbarHostState.showSnackbar(
                                message = label,
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Short,
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                onRestoreSelection(previousSelection)
                            }
                        }
                    },
                )
            }

            // Accessibility setup card (auto-collapsed once enabled)
            if (!state.setupStatus.hasAccessibility || showSetupGuide) {
                item(key = "setup_card", contentType = "setup_card") {
                    AccessibilitySetupCard(
                        isEnabled = state.setupStatus.hasAccessibility,
                        isStuck = state.setupStatus.isAccessibilityStuck,
                        onOpenAppInfo = {
                            try {
                                context.startActivity(SetupChecker.appDetailsIntent(context))
                            } catch (_: Exception) {
                            }
                        },
                        onOpenAccessibility = {
                            try {
                                context.startActivity(SetupChecker.accessibilitySettingsIntent())
                            } catch (_: Exception) {
                            }
                        },
                        onDismissGuide = if (state.setupStatus.hasAccessibility) {
                            { showSetupGuide = false }
                        } else {
                            null
                        },
                    )
                }
            } else {
                item(key = "setup_done", contentType = "setup_done") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check_circle),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Accessibility service enabled · 0 idle events",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { showSetupGuide = true }) {
                            Text("Guide")
                        }
                    }
                }
            }

            // Search box
            item(key = "search", contentType = "search") {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchQueryChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    placeholder = { Text("Search apps or packages") },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_search),
                            contentDescription = null,
                        )
                    },
                    trailingIcon = if (state.searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { onSearchQueryChange("") }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_close),
                                    contentDescription = "Clear search",
                                )
                            }
                        }
                    } else {
                        null
                    },
                )
            }

            // Filter chips
            item(key = "filters", contentType = "filters") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = state.filter == AppListFilter.ALL,
                        onClick = { onSelectFilter(AppListFilter.ALL) },
                        label = { Text("All") },
                    )
                    FilterChip(
                        selected = state.filter == AppListFilter.SELECTED,
                        onClick = { onSelectFilter(AppListFilter.SELECTED) },
                        label = { Text("Selected (${state.selectedCount})") },
                    )
                    FilterChip(
                        selected = state.showSystemApps,
                        onClick = onToggleShowSystemApps,
                        label = { Text("System") },
                    )
                }
            }

            // App picker list
            when {
                state.isLoadingApps -> {
                    item(key = "loading", contentType = "status") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                }

                visibleApps.isEmpty() -> {
                    item(key = "empty", contentType = "status") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_apps),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(28.dp),
                                )
                                Text(
                                    text = if (state.filter == AppListFilter.SELECTED && state.selectedCount == 0) {
                                        "No apps selected yet"
                                    } else {
                                        "No matching apps"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = if (state.filter == AppListFilter.SELECTED && state.selectedCount == 0) {
                                        "Switch to All and tap apps to add them to your force-stop list."
                                    } else {
                                        "Try another search term or enable the System filter."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                else -> {
                    items(
                        items = visibleApps,
                        key = { it.packageName },
                        contentType = { "app_row" },
                    ) { app ->
                        AppPickerRow(
                            app = app,
                            selected = app.packageName in state.selectedPackages,
                            iconLoader = iconLoader,
                            onToggle = { onTogglePackage(app.packageName) },
                        )
                    }
                }
            }

            item(key = "bottom_spacer", contentType = "spacer") {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun HeroForceStopCard(
    selectedCount: Int,
    accessibilityReady: Boolean,
    onForceStopNow: () -> Unit,
    onClearSelection: () -> Unit,
) {
    val containerColor by animateColorAsState(
        targetValue = if (accessibilityReady && selectedCount > 0) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        label = "heroContainer",
    )
    val contentColor by animateColorAsState(
        targetValue = if (accessibilityReady && selectedCount > 0) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        label = "heroContent",
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_stop),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (selectedCount) {
                            0 -> "No apps queued"
                            1 -> "1 app queued"
                            else -> "$selectedCount apps queued"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Long-press UsyStop icon → Force stop",
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor.copy(alpha = 0.8f),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onForceStopNow,
                    enabled = accessibilityReady && selectedCount > 0,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_stop),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Force Stop Now")
                }

                if (selectedCount > 0) {
                    FilledTonalButton(onClick = onClearSelection) {
                        Icon(
                            painter = painterResource(R.drawable.ic_delete),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Clear")
                    }
                }
            }
        }
    }
}

@Composable
private fun AccessibilitySetupCard(
    isEnabled: Boolean,
    isStuck: Boolean,
    onOpenAppInfo: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onDismissGuide: (() -> Unit)?,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isEnabled) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.errorContainer
            },
            contentColor = if (isEnabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onErrorContainer
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(
                            if (isEnabled) R.drawable.ic_check_circle else R.drawable.ic_warning,
                        ),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = when {
                            isEnabled -> "Accessibility Setup"
                            isStuck -> "Restart Accessibility Service"
                            else -> "Enable Accessibility Service"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (onDismissGuide != null) {
                    TextButton(onClick = onDismissGuide) {
                        Text("Hide")
                    }
                }
            }

            Text(
                text = if (!isEnabled && isStuck) {
                    "UsyStop is turned on in Accessibility settings, but Android stopped running the service. Open Accessibility → Downloaded apps → UsyStop Force Stop and toggle it off and back on."
                } else {
                    "1. For sideloaded APKs, open App Info → ⋮ (top right) → Allow restricted settings.\n" +
                        "2. Open Accessibility → Downloaded apps → UsyStop Force Stop and turn it on."
                },
                style = MaterialTheme.typography.bodySmall,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenAppInfo,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_open_in_new),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("App Info")
                }

                Button(
                    onClick = onOpenAccessibility,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Accessibility")
                }
            }
        }
    }
}

@Composable
private fun AppPickerRow(
    app: LaunchableApp,
    selected: Boolean,
    iconLoader: AppIconLoader,
    onToggle: () -> Unit,
) {
    val iconSizeDp = 40.dp
    val iconSizePx = with(LocalDensity.current) { iconSizeDp.roundToPx() }
    var iconBitmap by remember(app.packageName, iconSizePx) {
        mutableStateOf<ImageBitmap?>(iconLoader.peek(app.packageName, iconSizePx))
    }

    LaunchedEffect(app.packageName, iconSizePx) {
        if (iconBitmap == null) {
            iconBitmap = iconLoader.load(app.packageName, iconSizePx)
        }
    }

    val rowColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        label = "appRowColor",
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .toggleable(
                value = selected,
                role = Role.Checkbox,
                onValueChange = { onToggle() },
            ),
        shape = RoundedCornerShape(20.dp),
        color = rowColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val loaded = iconBitmap
            if (loaded != null) {
                Image(
                    bitmap = loaded,
                    contentDescription = null,
                    modifier = Modifier
                        .size(iconSizeDp)
                        .clip(RoundedCornerShape(12.dp)),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(iconSizeDp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_apps),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Checkbox(
                checked = selected,
                onCheckedChange = null,
            )
        }
    }
}
