/*
 *
 *  * Copyright (C) 2025 AKS-Labs (original author)
 *  *
 *  * This program is free software: you can redistribute it and/or modify
 *  * it under the terms of the GNU General Public License as published by
 *  * the Free Software Foundation, either version 3 of the License, or
 *  * (at your option) any later version.
 *  *
 *  * This program is distributed in the hope that it will be useful,
 *  * but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  * GNU General Public License for more details.
 *  *
 *  * You should have received a copy of the GNU General Public License
 *  * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 */

package dm1sh.CircleToSearch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dm1sh.CircleToSearch.data.SearchEngine
import dm1sh.CircleToSearch.data.SmartChipKind
import dm1sh.CircleToSearch.data.SmartChipPreferences
import dm1sh.CircleToSearch.utils.UIPreferences
import dm1sh.CircleToSearch.ui.components.UnifiedSearchMethodSelector

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    uiPreferences: UIPreferences,
    chipPreferences: SmartChipPreferences,
    onDismissRequest: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    
    val engineOrder = rememberEngineOrder(uiPreferences)

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        SettingsContent(
        uiPreferences = uiPreferences,
        chipPreferences = chipPreferences,
        engineOrder = engineOrder,
        onOpenOverlay = null,
        onOpenBrowser = null,
        onOpenOcr = null,
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
        )
    }
}

/**
 * Everything that belongs to a "Settings" entry: search method, smart chips, engine order,
 * and - on the standalone screen - links to the overlay, browser and OCR settings.
 */
@Composable
fun SettingsContent(
    uiPreferences: UIPreferences,
    chipPreferences: SmartChipPreferences,
    engineOrder: androidx.compose.runtime.snapshots.SnapshotStateList<SearchEngine>,
    onOpenOverlay: (() -> Unit)?,
    onOpenBrowser: (() -> Unit)?,
    onOpenOcr: (() -> Unit)?,
    modifier: Modifier = Modifier,
    showHeading: Boolean = true,
) {
    Column(modifier = modifier) {
            if (showHeading) {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.5).sp
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(24.dp))
            }

            // General Section
            SettingsSectionHeader(title = "General")
            
            

            UnifiedSearchMethodSelector(uiPreferences = uiPreferences)

            Spacer(modifier = Modifier.height(24.dp))
            
            // Explanatory Note
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.3f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Lens mode needs the Google App to work its magic! 🪄 Degoogled? Multi-Search mode has your back! 🚀",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        lineHeight = 16.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Smart Chips Section
            SettingsSectionHeader(title = "Smart chips")
            SmartChipSettingsCard(chipPreferences = chipPreferences)

            Spacer(modifier = Modifier.height(24.dp))

            // Search Engines Section
            SettingsSectionHeader(title = "Search Engines")
            Text(
                text = "Tap arrows to change tab sequence",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp)),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
            ) {
                Column {
                    engineOrder.forEachIndexed { index, engine ->
                        EngineOrderItem(
                            engine = engine,
                            isFirst = index == 0,
                            isLast = index == engineOrder.size - 1,
                            onMoveUp = {
                                if (index > 0) {
                                    val temp = engineOrder[index]
                                    engineOrder[index] = engineOrder[index - 1]
                                    engineOrder[index - 1] = temp
                                }
                            },
                            onMoveDown = {
                                if (index < engineOrder.size - 1) {
                                    val temp = engineOrder[index]
                                    engineOrder[index] = engineOrder[index + 1]
                                    engineOrder[index + 1] = temp
                                }
                            }
                        )
                        if (index < engineOrder.size - 1) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.1f)
                            )
                        }
                    }
                }
            }

            if (onOpenOverlay != null || onOpenBrowser != null || onOpenOcr != null) {
                Spacer(modifier = Modifier.height(24.dp))
                SettingsSectionHeader(title = "More")
                onOpenOverlay?.let {
                    SettingsLinkRow(
                        title = "Hot zones & gestures",
                        subtitle = "Edge segments and their actions",
                        onClick = it,
                    )
                }
                onOpenBrowser?.let {
                    SettingsLinkRow(
                        title = "Results browser",
                        subtitle = "Desktop mode, dark mode, gesture border",
                        onClick = it,
                    )
                }
                onOpenOcr?.let {
                    SettingsLinkRow(
                        title = "Download languages",
                        subtitle = "Add or remove languages for text recognition",
                        onClick = it,
                    )
                }
            }
    }
}

/** A tappable settings row that opens a sub-screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsLinkRow(title: String, subtitle: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        },
        trailingContent = {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
fun SettingsSectionHeader(title: String) {
    Text(
        text = title.uppercase(),
        style = MaterialTheme.typography.labelLarge.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp
        ),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 12.dp)
    )
}

@Composable
fun SettingsToggleItem(
    title: String,
    subtitle: String,
    icon: ImageVector,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier.size(48.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier
                    .padding(12.dp)
                    .size(24.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        
        Spacer(modifier = Modifier.width(16.dp))
        
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.primary,
                checkedTrackColor = MaterialTheme.colorScheme.primaryContainer
            )
        )
    }
}

@Composable
fun EngineOrderItem(
    engine: SearchEngine,
    isFirst: Boolean,
    isLast: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = engine.displayName,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            modifier = Modifier.weight(1f)
        )
        
        IconButton(
            onClick = onMoveUp,
            enabled = !isFirst
        ) {
            Icon(
                Icons.Default.KeyboardArrowUp,
                contentDescription = "Move Up",
                tint = if (!isFirst) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
            )
        }
        
        IconButton(
            onClick = onMoveDown,
            enabled = !isLast
        ) {
            Icon(
                Icons.Default.KeyboardArrowDown,
                contentDescription = "Move Down",
                tint = if (!isLast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
            )
        }
    }
}


/**
 * Chips display preferences: which kinds of detected entity get a tappable chip over the
 * selection, how large that chip is, and whether it vibrates when pressed.
 */
@Composable
fun SmartChipSettingsCard(chipPreferences: SmartChipPreferences) {
    val enabledKinds = chipPreferences.settings.collectAsState().value.enabledKinds
    var chipSize by remember { mutableStateOf(chipPreferences.chipSizeDp()) }
    var haptics by remember { mutableStateOf(chipPreferences.isHapticFeedbackEnabled()) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp)),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Chips appear on top of what you select - a link, a phone number, a QR code. " +
                    "Turn off the kinds you never use to keep the screen clear.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            SmartChipKind.values().forEach { kind ->
                val checked = enabledKinds.contains(kind)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { chipPreferences.setEnabled(kind, !checked) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = chipKindTitle(kind),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = checked,
                        onCheckedChange = { chipPreferences.setEnabled(kind, it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MaterialTheme.colorScheme.primary,
                            checkedTrackColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.1f)
            )

            Text(
                text = "Chip size: ${chipSize}dp",
                style = MaterialTheme.typography.bodyLarge
            )
            Slider(
                value = chipSize.toFloat(),
                onValueChange = { chipSize = it.toInt() },
                onValueChangeFinished = { chipPreferences.setChipSizeDp(chipSize) },
                valueRange = SmartChipPreferences.MIN_CHIP_SIZE_DP.toFloat()..
                    SmartChipPreferences.MAX_CHIP_SIZE_DP.toFloat(),
                steps = (SmartChipPreferences.MAX_CHIP_SIZE_DP - SmartChipPreferences.MIN_CHIP_SIZE_DP) / 4 - 1,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        haptics = !haptics
                        chipPreferences.setHapticFeedbackEnabled(haptics)
                    }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Vibrate on tap", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = "Confirm a chip press without looking",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = haptics,
                    onCheckedChange = {
                        haptics = it
                        chipPreferences.setHapticFeedbackEnabled(it)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.primary,
                        checkedTrackColor = MaterialTheme.colorScheme.primaryContainer
                    )
                )
            }
        }
    }
}

private fun chipKindTitle(kind: SmartChipKind): String = when (kind) {
    SmartChipKind.Qr -> "QR codes & barcodes"
    SmartChipKind.Link -> "Links"
    SmartChipKind.Email -> "Email addresses"
    SmartChipKind.Phone -> "Phone numbers"
    SmartChipKind.Upi -> "UPI IDs"
}

/**
 * Engine order shared by every settings entry point.
 *
 * This composable owns the list and persists real changes. It must not be rebuilt from
 * preferences while it is alive, and preferences must never be written from a value derived
 * from a stale snapshot: the old sheet rebuilt the list in remember{} and wrote it from a
 * LaunchedEffect, so a recomposition could store the default order over the user's
 * arrangement - which is why the overlay (re-reading on resume) always showed the defaults.
 */
@Composable
fun rememberEngineOrder(
    uiPreferences: UIPreferences,
): androidx.compose.runtime.snapshots.SnapshotStateList<SearchEngine> {
    val allEngines = SearchEngine.values()
    val engineOrder = remember {
        val preferredNames = uiPreferences.getSearchEngineOrder()?.split(",") ?: emptyList()
        val ordered = preferredNames.mapNotNull { name -> allEngines.find { it.name == name } }
            .toMutableList()
        allEngines.forEach { engine -> if (engine !in ordered) ordered.add(engine) }
        mutableStateListOf(*ordered.toTypedArray())
    }
    LaunchedEffect(engineOrder.toList()) {
        val serialized = engineOrder.joinToString(",") { it.name }
        if (serialized != uiPreferences.getSearchEngineOrder()) {
            uiPreferences.setSearchEngineOrder(serialized)
        }
    }
    return engineOrder
}
