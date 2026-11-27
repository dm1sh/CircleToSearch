/*
 *  * Copyright (C) 2026 dm1sh
 *  *
 *  * This program is free software: you can redistribute it and/or modify
 *  * it under the terms of the GNU General Public License as published by
 *  * the Free Software Foundation, either version 3 of the License, or
 *  * (at your option) any later version.
 */

package dm1sh.CircleToSearch.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dm1sh.CircleToSearch.data.SearchEngine
import dm1sh.CircleToSearch.data.SmartChipPreferences
import dm1sh.CircleToSearch.utils.UIPreferences

/**
 * The main app's single settings entry point.
 *
 * It replaces the split that existed before: the browser's dots menu carried a "Settings"
 * item (which only showed the search/engine sheet) while the launcher's gear icon opened the
 * overlay settings only. Now the gear opens everything - search method, smart chips, engine
 * order, overlay hot zones, browser behaviour and OCR language packs - and the browser menu
 * has no Settings item at all.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullSettingsScreen(onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    val context = LocalContext.current
    val uiPreferences = remember { UIPreferences(context) }
    val chipPreferences = remember { SmartChipPreferences(context) }

    var screen by remember { mutableStateOf(FullSettingsRoute.Root) }

    // Same ordering logic as the sheet, so both entries show one consistent order.
    val engineOrder = remember {
        val preferred = uiPreferences.getSearchEngineOrder()?.split(",") ?: emptyList()
        val all = SearchEngine.values()
        val ordered = preferred.mapNotNull { name -> all.find { it.name == name } }
            .toMutableList()
        all.forEach { engine -> if (engine !in ordered) ordered.add(engine) }
        mutableStateListOf(*ordered.toTypedArray())
    }

    when (screen) {
        FullSettingsRoute.Root -> Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Settings", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(),
                )
            },
        ) { padding ->
            SettingsContent(
                uiPreferences = uiPreferences,
                chipPreferences = chipPreferences,
                engineOrder = engineOrder,
                onOpenOverlay = { screen = FullSettingsRoute.Overlay },
                onOpenBrowser = { screen = FullSettingsRoute.Browser },
                onOpenOcr = { screen = FullSettingsRoute.Ocr },
                showHeading = false,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 32.dp),
            )
        }

        FullSettingsRoute.Overlay -> OverlaySettingsScreen(onBack = { screen = FullSettingsRoute.Root })
        FullSettingsRoute.Ocr -> OcrSettingsScreen(onBack = { screen = FullSettingsRoute.Root })
        FullSettingsRoute.Browser -> BrowserSettingsScreen(
            uiPreferences = uiPreferences,
            onBack = { screen = FullSettingsRoute.Root },
        )
    }
}

private enum class FullSettingsRoute { Root, Overlay, Browser, Ocr }

/** Browser behaviour that used to be reachable only from the results tab's dots menu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserSettingsScreen(
    uiPreferences: UIPreferences,
    onBack: () -> Unit,
) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    var darkMode by remember { mutableStateOf(uiPreferences.isDarkMode()) }
    var desktopMode by remember { mutableStateOf(uiPreferences.isDesktopMode()) }
    var gradientBorder by remember { mutableStateOf(uiPreferences.isShowGradientBorder()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Results browser", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(),
            )
        },
    ) { padding ->
        androidx.compose.foundation.layout.Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            BrowserToggleRow(
                title = "Dark mode",
                subtitle = "Invert result pages for dark environments",
                checked = darkMode,
                onChange = {
                    darkMode = it
                    uiPreferences.setDarkMode(it)
                },
            )
            BrowserToggleRow(
                title = "Desktop layout",
                subtitle = "Ask search engines for their desktop page",
                checked = desktopMode,
                onChange = {
                    desktopMode = it
                    uiPreferences.setDesktopMode(it)
                },
            )
            BrowserToggleRow(
                title = "Gesture border",
                subtitle = "Show the animated border around the screen edge",
                checked = gradientBorder,
                onChange = {
                    gradientBorder = it
                    uiPreferences.setShowGradientBorder(it)
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    androidx.compose.material3.ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = {
            androidx.compose.material3.Switch(checked = checked, onCheckedChange = onChange)
        },
        colors = androidx.compose.material3.ListItemDefaults.colors(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
        ),
    )
}
